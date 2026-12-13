package io.github.dengmeiluan.infra.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 线程安全、零 DNS 阻塞的 IP / CIDR 白名单匹配器与字面 IP 规范化工具。
 *
 * <p>设计原则：
 * <ul>
 *   <li><b>零 DNS 阻塞</b>：纯字面量解析 IPv4 / IPv6，绝不调用 {@code InetAddress.getByName}，
 *       域名或主机名直接判定为非法并拒绝；</li>
 *   <li><b>Fail-Closed</b>：白名单为空、全空白、全非法条目，或待检验 IP 为 null/空/不可解析时，
 *       {@link #matches(String)} 一律返回 {@code false}；</li>
 *   <li><b>IPv4/IPv6 统一规范</b>：自动剥离外层方括号 {@code [...]}、可选 IPv6 scope {@code %...}、
 *       IPv4 末尾 {@code :port}（及 {@code [v6]:port}），并将 IPv4-mapped IPv6（{@code ::ffff:a.b.c.d}）
 *       展开为 4 字节 IPv4，IPv6 按 RFC 5952 压缩格式规范化（如 {@code 0:0:0:0:0:0:0:1} → {@code ::1}）。</li>
 * </ul>
 */
public final class IpAllowlistMatcher {

    private static final Logger log = LoggerFactory.getLogger(IpAllowlistMatcher.class);

    private static final IpAllowlistMatcher EMPTY = new IpAllowlistMatcher(Collections.<CidrRule>emptyList());

    private final List<CidrRule> rules;

    private IpAllowlistMatcher(List<CidrRule> rules) {
        this.rules = rules;
    }

    /** 返回空（fail-closed 全拒绝）匹配器。 */
    public static IpAllowlistMatcher empty() {
        return EMPTY;
    }

    /**
     * 解析 IP / CIDR 集合（支持单条内含逗号分隔，如 {@code "127.0.0.1, ::1"}）。
     *
     * <p>空条目静默忽略；非法条目记录 {@code WARN} 日志并跳过（不抛异常）；
     * 若全部条目均无效，返回空匹配器（fail-closed）。
     */
    public static IpAllowlistMatcher of(Collection<String> cidrsOrIps) {
        if (cidrsOrIps == null || cidrsOrIps.isEmpty()) {
            return EMPTY;
        }
        Set<CidrRule> parsed = new LinkedHashSet<CidrRule>();
        for (String entry : cidrsOrIps) {
            if (entry == null) {
                continue;
            }
            String[] tokens = entry.split(",", -1);
            for (String rawToken : tokens) {
                String token = rawToken.trim();
                if (token.isEmpty()) {
                    continue;
                }
                CidrRule rule = parseCidrRule(token);
                if (rule == null) {
                    log.warn("忽略非法 IP/CIDR 白名单条目: {}", sanitizeForLog(token));
                    continue;
                }
                parsed.add(rule);
            }
        }
        if (parsed.isEmpty()) {
            return EMPTY;
        }
        return new IpAllowlistMatcher(Collections.unmodifiableList(new ArrayList<CidrRule>(parsed)));
    }

    /**
     * 判断给定字面 IP 是否命中当前白名单（fail-closed：空规则或非法/非字面输入一律返回 {@code false}）。
     */
    public boolean matches(String ip) {
        if (rules.isEmpty() || ip == null) {
            return false;
        }
        byte[] target = parseLiteralBytes(ip, true, true);
        if (target == null) {
            return false;
        }
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).matches(target)) {
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return rules.isEmpty();
    }

    public int size() {
        return rules.size();
    }

    /**
     * 将字面 IP 规范化为标准文本形式，非法输入或主机名返回 {@code null}（绝不触发 DNS）。
     *
     * <ul>
     *   <li>去除首尾空白、外层 {@code [...]}、可选 IPv6 scope {@code %...}、明确形如 {@code a.b.c.d:port}
     *       或 {@code [ipv6]:port} 的端口；</li>
     *   <li>将 {@code ::ffff:a.b.c.d}（含纯十六进制或大写形式）规范化为 {@code a.b.c.d}；</li>
     *   <li>将 IPv6 规范化为 RFC 5952 小写压缩形式（如 {@code 0:0:0:0:0:0:0:1} → {@code ::1}）。</li>
     * </ul>
     */
    public static String normalizeLiteralIp(String raw) {
        byte[] bytes = parseLiteralBytes(raw, true, true);
        if (bytes == null) {
            return null;
        }
        if (bytes.length == 4) {
            return formatIpv4(bytes);
        }
        return formatIpv6(bytes);
    }

    // ───────────────────────── CIDR / 字面 IP 解析 ─────────────────────────

    private static CidrRule parseCidrRule(String token) {
        int slash = token.indexOf('/');
        if (slash >= 0) {
            if (token.indexOf('/', slash + 1) >= 0) {
                return null;
            }
            String addrPart = token.substring(0, slash).trim();
            String prefixPart = token.substring(slash + 1).trim();
            if (addrPart.isEmpty() || prefixPart.isEmpty()) {
                return null;
            }
            int prefix = parsePrefix(prefixPart);
            if (prefix < 0) {
                return null;
            }
            byte[] rawAddr = parseLiteralBytes(addrPart, false, false);
            if (rawAddr == null) {
                return null;
            }
            if (rawAddr.length == 4) {
                if (prefix > 32) {
                    return null;
                }
                return new CidrRule(rawAddr, prefix);
            }
            if (prefix > 128) {
                return null;
            }
            if (isIpv4MappedIpv6(rawAddr) && prefix >= 96) {
                return new CidrRule(extractMappedIpv4(rawAddr), prefix - 96);
            }
            return new CidrRule(rawAddr, prefix);
        }

        byte[] addr = parseLiteralBytes(token, false, true);
        if (addr == null) {
            return null;
        }
        return new CidrRule(addr, addr.length * 8);
    }

    private static byte[] parseLiteralBytes(String raw, boolean allowPort, boolean unwrapMappedIpv4) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        if (s.charAt(0) == '[') {
            int close = s.indexOf(']');
            if (close <= 1) {
                return null;
            }
            String inside = s.substring(1, close);
            String remainder = s.substring(close + 1);
            if (!remainder.isEmpty()) {
                if (!allowPort || remainder.charAt(0) != ':') {
                    return null;
                }
                if (!isValidPort(remainder.substring(1))) {
                    return null;
                }
            }
            String addrPart = stripValidIpv6Scope(inside);
            if (addrPart == null || addrPart.indexOf(':') < 0) {
                return null;
            }
            byte[] v6 = parseIpv6Raw(addrPart);
            if (v6 == null) {
                return null;
            }
            return (unwrapMappedIpv4 && isIpv4MappedIpv6(v6)) ? extractMappedIpv4(v6) : v6;
        }

        if (s.indexOf('[') >= 0 || s.indexOf(']') >= 0) {
            return null;
        }
        if (s.indexOf('%') >= 0) {
            String addrPart = stripValidIpv6Scope(s);
            if (addrPart == null || addrPart.indexOf(':') < 0) {
                return null;
            }
            byte[] v6 = parseIpv6Raw(addrPart);
            if (v6 == null) {
                return null;
            }
            return (unwrapMappedIpv4 && isIpv4MappedIpv6(v6)) ? extractMappedIpv4(v6) : v6;
        }

        int firstColon = s.indexOf(':');
        if (firstColon < 0) {
            return parseIpv4(s);
        }
        int lastColon = s.lastIndexOf(':');
        if (firstColon == lastColon) {
            if (!allowPort) {
                return null;
            }
            String ipPart = s.substring(0, firstColon);
            String portPart = s.substring(firstColon + 1);
            if (!isValidPort(portPart)) {
                return null;
            }
            return parseIpv4(ipPart);
        }

        byte[] v6 = parseIpv6Raw(s);
        if (v6 == null) {
            return null;
        }
        return (unwrapMappedIpv4 && isIpv4MappedIpv6(v6)) ? extractMappedIpv4(v6) : v6;
    }

    private static String stripValidIpv6Scope(String s) {
        int pct = s.indexOf('%');
        if (pct < 0) {
            return s;
        }
        if (pct == 0 || pct == s.length() - 1) {
            return null;
        }
        String addr = s.substring(0, pct);
        String scope = s.substring(pct + 1);
        for (int i = 0; i < scope.length(); i++) {
            char c = scope.charAt(i);
            boolean valid = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || c == '.'
                    || c == '_'
                    || c == '-';
            if (!valid) {
                return null;
            }
        }
        return addr;
    }

    private static boolean isValidPort(String portStr) {
        if (portStr == null || portStr.isEmpty() || portStr.length() > 5) {
            return false;
        }
        if (portStr.charAt(0) == '0') {
            return false;
        }
        int val = 0;
        for (int i = 0; i < portStr.length(); i++) {
            char c = portStr.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            val = val * 10 + (c - '0');
        }
        return val >= 1 && val <= 65535;
    }

    private static int parsePrefix(String prefixStr) {
        if (prefixStr.isEmpty() || prefixStr.length() > 3) {
            return -1;
        }
        if (prefixStr.length() > 1 && prefixStr.charAt(0) == '0') {
            return -1;
        }
        int val = 0;
        for (int i = 0; i < prefixStr.length(); i++) {
            char c = prefixStr.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            val = val * 10 + (c - '0');
        }
        return val <= 128 ? val : -1;
    }

    private static byte[] parseIpv4(String s) {
        if (s == null || s.length() < 7 || s.length() > 15) {
            return null;
        }
        byte[] out = new byte[4];
        int octetIndex = 0;
        int current = 0;
        int digits = 0;
        char firstDigit = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                if (digits == 1 && firstDigit == '0') {
                    // 拒绝前导零（如 010.0.0.1），消除八进制/十进制解析歧义
                    return null;
                }
                if (digits == 0) {
                    firstDigit = c;
                }
                current = current * 10 + (c - '0');
                digits++;
                if (digits > 3 || current > 255) {
                    return null;
                }
            } else if (c == '.') {
                if (digits == 0 || octetIndex >= 3) {
                    return null;
                }
                out[octetIndex++] = (byte) current;
                current = 0;
                digits = 0;
                firstDigit = 0;
            } else {
                return null;
            }
        }
        if (octetIndex != 3 || digits == 0) {
            return null;
        }
        out[3] = (byte) current;
        return out;
    }

    private static byte[] parseIpv6Raw(String s) {
        if (s == null || s.length() < 2 || s.length() > 45 || s.indexOf(':') < 0) {
            return null;
        }
        int dc = s.indexOf("::");
        int[] groups = new int[8];
        if (dc >= 0) {
            if (s.indexOf("::", dc + 1) >= 0) {
                return null;
            }
            String left = s.substring(0, dc);
            String right = s.substring(dc + 2);
            int[] leftGroups = parseIpv6Part(left, false);
            int[] rightGroups = parseIpv6Part(right, true);
            if (leftGroups == null || rightGroups == null) {
                return null;
            }
            if (leftGroups.length + rightGroups.length >= 8) {
                return null;
            }
            System.arraycopy(leftGroups, 0, groups, 0, leftGroups.length);
            System.arraycopy(rightGroups, 0, groups, 8 - rightGroups.length, rightGroups.length);
        } else {
            int[] allGroups = parseIpv6Part(s, true);
            if (allGroups == null || allGroups.length != 8) {
                return null;
            }
            groups = allGroups;
        }

        byte[] out = new byte[16];
        for (int i = 0; i < 8; i++) {
            out[2 * i] = (byte) (groups[i] >> 8);
            out[2 * i + 1] = (byte) (groups[i] & 0xFF);
        }
        return out;
    }

    private static int[] parseIpv6Part(String part, boolean allowTrailingIpv4) {
        if (part.isEmpty()) {
            return new int[0];
        }
        String[] tokens = part.split(":", -1);
        if (tokens.length > 8) {
            return null;
        }
        int[] buf = new int[8];
        int count = 0;
        for (int i = 0; i < tokens.length; i++) {
            String tok = tokens[i];
            if (tok.isEmpty()) {
                return null;
            }
            if (tok.indexOf('.') >= 0) {
                if (!allowTrailingIpv4 || i != tokens.length - 1) {
                    return null;
                }
                byte[] v4 = parseIpv4(tok);
                if (v4 == null || count + 2 > 8) {
                    return null;
                }
                buf[count++] = ((v4[0] & 0xFF) << 8) | (v4[1] & 0xFF);
                buf[count++] = ((v4[2] & 0xFF) << 8) | (v4[3] & 0xFF);
            } else {
                int group = parseHexGroup(tok);
                if (group < 0 || count + 1 > 8) {
                    return null;
                }
                buf[count++] = group;
            }
        }
        return Arrays.copyOf(buf, count);
    }

    private static int parseHexGroup(String token) {
        if (token.isEmpty() || token.length() > 4) {
            return -1;
        }
        int val = 0;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            int digit;
            if (c >= '0' && c <= '9') {
                digit = c - '0';
            } else if (c >= 'a' && c <= 'f') {
                digit = 10 + (c - 'a');
            } else if (c >= 'A' && c <= 'F') {
                digit = 10 + (c - 'A');
            } else {
                return -1;
            }
            val = (val << 4) | digit;
        }
        return val;
    }

    private static boolean isIpv4MappedIpv6(byte[] addr16) {
        if (addr16 == null || addr16.length != 16) {
            return false;
        }
        for (int i = 0; i < 10; i++) {
            if (addr16[i] != 0) {
                return false;
            }
        }
        return (addr16[10] & 0xFF) == 0xFF && (addr16[11] & 0xFF) == 0xFF;
    }

    private static byte[] extractMappedIpv4(byte[] addr16) {
        return new byte[]{addr16[12], addr16[13], addr16[14], addr16[15]};
    }

    private static String formatIpv4(byte[] addr4) {
        return (addr4[0] & 0xFF) + "."
                + (addr4[1] & 0xFF) + "."
                + (addr4[2] & 0xFF) + "."
                + (addr4[3] & 0xFF);
    }

    /** 按 RFC 5952 格式化 16 字节 IPv6：压缩最长连续零段（长度 ≥ 2，等长取最左），小写十六进制。 */
    private static String formatIpv6(byte[] addr16) {
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = ((addr16[2 * i] & 0xFF) << 8) | (addr16[2 * i + 1] & 0xFF);
        }
        int bestStart = -1;
        int bestLen = 0;
        int curStart = -1;
        int curLen = 0;
        for (int i = 0; i < 8; i++) {
            if (groups[i] == 0) {
                if (curStart < 0) {
                    curStart = i;
                    curLen = 1;
                } else {
                    curLen++;
                }
                if (curLen > bestLen) {
                    bestStart = curStart;
                    bestLen = curLen;
                }
            } else {
                curStart = -1;
                curLen = 0;
            }
        }
        if (bestLen < 2) {
            bestStart = -1;
        }
        StringBuilder sb = new StringBuilder(39);
        for (int i = 0; i < 8; i++) {
            if (bestStart >= 0 && i == bestStart) {
                sb.append("::");
                i += bestLen - 1;
                continue;
            }
            if (i > 0 && !(bestStart >= 0 && i == bestStart + bestLen)) {
                sb.append(':');
            }
            sb.append(Integer.toHexString(groups[i]));
        }
        return sb.toString();
    }

    private static String sanitizeForLog(String raw) {
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), 64));
        for (int i = 0; i < raw.length() && sb.length() < 64; i++) {
            char c = raw.charAt(i);
            sb.append(c < 0x20 || c == 0x7F ? '?' : c);
        }
        return sb.toString();
    }

    private static final class CidrRule {
        private final byte[] maskedNetwork;
        private final int prefixLength;

        private CidrRule(byte[] rawAddress, int prefixLength) {
            this.maskedNetwork = applyMask(rawAddress, prefixLength);
            this.prefixLength = prefixLength;
        }

        private static byte[] applyMask(byte[] raw, int prefix) {
            byte[] copy = Arrays.copyOf(raw, raw.length);
            int fullBytes = prefix / 8;
            int remBits = prefix % 8;
            if (fullBytes < copy.length) {
                if (remBits > 0) {
                    int mask = (0xFF << (8 - remBits)) & 0xFF;
                    copy[fullBytes] = (byte) (copy[fullBytes] & mask);
                    fullBytes++;
                }
                for (int i = fullBytes; i < copy.length; i++) {
                    copy[i] = 0;
                }
            }
            return copy;
        }

        private boolean matches(byte[] target) {
            if (target == null || target.length != maskedNetwork.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (maskedNetwork[i] != target[i]) {
                    return false;
                }
            }
            int remBits = prefixLength % 8;
            if (remBits > 0) {
                int mask = (0xFF << (8 - remBits)) & 0xFF;
                return (maskedNetwork[fullBytes] & mask) == (target[fullBytes] & mask);
            }
            return true;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof CidrRule)) {
                return false;
            }
            CidrRule other = (CidrRule) o;
            return prefixLength == other.prefixLength && Arrays.equals(maskedNetwork, other.maskedNetwork);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(maskedNetwork) + prefixLength;
        }
    }
}

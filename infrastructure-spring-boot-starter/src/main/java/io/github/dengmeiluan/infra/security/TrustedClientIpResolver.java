package io.github.dengmeiluan.infra.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * 抗伪造客户端真实来源 IP 解析器（Right-to-Left 可信反代链回溯）。
 *
 * <p>核心安全契约：
 * <ol>
 *   <li>仅当 TCP 直连对端 {@code remoteAddr} 命中 {@code trustedProxies} 时才读取 {@code X-Forwarded-For} /
 *       {@code X-Real-IP}；否则 100% 忽略一切代理头，只认规范化后的 {@code remoteAddr}，并记伪造嫌疑；</li>
 *   <li>解析 {@code X-Forwarded-For} 时严格<b>从右向左（Right-to-Left）</b>剥离可信反代跳：
 *       <ul>
 *         <li>遇到空白或不可解析跳（fail-closed）立即置 {@code clientIp = null} 停止，防止畸形最右跳绕过；</li>
 *         <li>遇到首个不在 {@code trustedProxies} 内的合法跳即定案为 {@code clientIp}；</li>
 *         <li>全部跳均在 {@code trustedProxies} 内时取最左合法规范化跳。</li>
 *       </ul>
 *   </li>
 *   <li>绝不因公司正常多跳代理（如 {@code XFF: 10.20.30.40, 116.231.5.6}）误报伪造；仅在非可信直连携带代理头，
 *       或经可信反代且最终客户端非特权 IP 但左侧跳含回环/可信反代/特权白名单 IP 时返回 {@code isSpoofSuspected=true}。</li>
 * </ol>
 */
public final class TrustedClientIpResolver {

    public static final List<String> DEFAULT_TRUSTED_PROXIES =
            Collections.unmodifiableList(Arrays.asList("127.0.0.1", "::1"));

    private static final IpAllowlistMatcher LOOPBACK_MATCHER = IpAllowlistMatcher.of(DEFAULT_TRUSTED_PROXIES);
    private static final TrustedClientIpResolver DEFAULT_LOCAL_PROXY =
            new TrustedClientIpResolver(DEFAULT_TRUSTED_PROXIES);
    private static final TrustedClientIpResolver DIRECT_ONLY =
            new TrustedClientIpResolver(Collections.<String>emptyList());

    private static final int MAX_CLAIMED_HOP_LENGTH = 64;

    private final IpAllowlistMatcher trustedProxies;

    public TrustedClientIpResolver(Collection<String> trustedProxies) {
        this.trustedProxies = IpAllowlistMatcher.of(trustedProxies);
    }

    /** 仅信任本机环回反代（{@code 127.0.0.1} / {@code ::1}）的默认解析器。 */
    public static TrustedClientIpResolver defaultLocalProxy() {
        return DEFAULT_LOCAL_PROXY;
    }

    /** 可信反代集合为空的直连解析器：永远忽略一切代理头，只认 {@code remoteAddr}。 */
    public static TrustedClientIpResolver directOnly() {
        return DIRECT_ONLY;
    }

    /** 从 {@link HttpServletRequest} 解析客户端来源信息；{@code request == null} 返回空对象。 */
    public ResolvedClientIp resolve(HttpServletRequest request) {
        if (request == null) {
            return ResolvedClientIp.EMPTY;
        }
        String remoteAddr = request.getRemoteAddr();
        String xff = extractJoinedHeaders(request, "X-Forwarded-For");
        String xRealIp = extractJoinedHeaders(request, "X-Real-IP");
        return resolve(remoteAddr, xff, xRealIp);
    }

    /** 从显式参数解析客户端来源信息。 */
    public ResolvedClientIp resolve(String remoteAddr, String xForwardedFor, String xRealIp) {
        String remoteIp = IpAllowlistMatcher.normalizeLiteralIp(remoteAddr);
        boolean hasXff = hasText(xForwardedFor);
        boolean hasXRealIp = hasText(xRealIp);

        String[] rawHops = null;
        String claimedFirstHop = null;
        if (hasXff) {
            rawHops = xForwardedFor.split(",", -1);
            claimedFirstHop = sanitizeClaimedHop(rawHops[0]);
        }

        // 规则 2：直连对端不可解析或不在可信反代集合内，100% 忽略所有代理头
        if (remoteIp == null || !trustedProxies.matches(remoteIp)) {
            boolean untrustedHeaderSent = hasXff || hasXRealIp;
            return new ResolvedClientIp(
                    remoteIp,
                    remoteIp,
                    false,
                    claimedFirstHop,
                    untrustedHeaderSent,
                    Collections.<String>emptyList(),
                    -1,
                    trustedProxies
            );
        }

        // 规则 3：来自可信反代
        if (hasXff) {
            String[] normalizedHops = new String[rawHops.length];
            String clientIp = null;
            int selectedIndex = -1;
            boolean failedClosed = false;

            for (int i = rawHops.length - 1; i >= 0; i--) {
                String rawHop = rawHops[i] == null ? "" : rawHops[i].trim();
                if (rawHop.isEmpty()) {
                    clientIp = null;
                    failedClosed = true;
                    break;
                }
                String normHop = IpAllowlistMatcher.normalizeLiteralIp(rawHop);
                if (normHop == null) {
                    clientIp = null;
                    failedClosed = true;
                    break;
                }
                normalizedHops[i] = normHop;
                if (!trustedProxies.matches(normHop)) {
                    clientIp = normHop;
                    selectedIndex = i;
                    break;
                }
            }

            if (!failedClosed && selectedIndex < 0) {
                selectedIndex = 0;
                clientIp = normalizedHops[0];
            }

            // 预规范化选中跳左侧的各跳，供 isSpoofSuspected 检测左侧特权 IP 注入
            if (!failedClosed && selectedIndex > 0) {
                for (int i = 0; i < selectedIndex; i++) {
                    String rawLeft = rawHops[i] == null ? "" : rawHops[i].trim();
                    normalizedHops[i] = rawLeft.isEmpty() ? null : IpAllowlistMatcher.normalizeLiteralIp(rawLeft);
                }
            }

            return new ResolvedClientIp(
                    clientIp,
                    remoteIp,
                    true,
                    claimedFirstHop,
                    false,
                    Collections.unmodifiableList(Arrays.asList(normalizedHops)),
                    selectedIndex,
                    trustedProxies
            );
        }

        if (hasXRealIp) {
            String clientIp = IpAllowlistMatcher.normalizeLiteralIp(xRealIp);
            return new ResolvedClientIp(
                    clientIp,
                    remoteIp,
                    true,
                    null,
                    false,
                    Collections.<String>emptyList(),
                    -1,
                    trustedProxies
            );
        }

        return new ResolvedClientIp(
                remoteIp,
                remoteIp,
                true,
                null,
                false,
                Collections.<String>emptyList(),
                -1,
                trustedProxies
        );
    }

    private static String extractJoinedHeaders(HttpServletRequest request, String headerName) {
        Enumeration<String> headers = request.getHeaders(headerName);
        if (headers == null || !headers.hasMoreElements()) {
            return request.getHeader(headerName);
        }
        String first = headers.nextElement();
        if (!headers.hasMoreElements()) {
            return first;
        }
        StringBuilder sb = new StringBuilder();
        if (first != null) {
            sb.append(first);
        }
        while (headers.hasMoreElements()) {
            String next = headers.nextElement();
            if (next != null) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(next);
            }
        }
        return sb.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String sanitizeClaimedHop(String rawFirstHop) {
        if (rawFirstHop == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(rawFirstHop.length(), MAX_CLAIMED_HOP_LENGTH));
        for (int i = 0; i < rawFirstHop.length(); i++) {
            char c = rawFirstHop.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                continue;
            }
            sb.append(c);
        }
        String cleaned = sb.toString().trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > MAX_CLAIMED_HOP_LENGTH
                ? cleaned.substring(0, MAX_CLAIMED_HOP_LENGTH)
                : cleaned;
    }

    /** 不可变来源 IP 解析结果。 */
    public static final class ResolvedClientIp {

        private static final ResolvedClientIp EMPTY = new ResolvedClientIp(
                null,
                null,
                false,
                null,
                false,
                Collections.<String>emptyList(),
                -1,
                IpAllowlistMatcher.empty()
        );

        private final String clientIp;
        private final String remoteIp;
        private final boolean viaTrustedProxy;
        private final String claimedFirstHop;
        private final boolean untrustedProxyHeaderSent;
        private final List<String> normalizedXffHops;
        private final int selectedHopIndex;
        private final IpAllowlistMatcher trustedProxies;

        private ResolvedClientIp(String clientIp,
                                 String remoteIp,
                                 boolean viaTrustedProxy,
                                 String claimedFirstHop,
                                 boolean untrustedProxyHeaderSent,
                                 List<String> normalizedXffHops,
                                 int selectedHopIndex,
                                 IpAllowlistMatcher trustedProxies) {
            this.clientIp = clientIp;
            this.remoteIp = remoteIp;
            this.viaTrustedProxy = viaTrustedProxy;
            this.claimedFirstHop = claimedFirstHop;
            this.untrustedProxyHeaderSent = untrustedProxyHeaderSent;
            this.normalizedXffHops = normalizedXffHops;
            this.selectedHopIndex = selectedHopIndex;
            this.trustedProxies = trustedProxies;
        }

        public String getClientIp() {
            return clientIp;
        }

        public String getRemoteIp() {
            return remoteIp;
        }

        public boolean isViaTrustedProxy() {
            return viaTrustedProxy;
        }

        public String getClaimedFirstHop() {
            return claimedFirstHop;
        }

        /**
         * 判定是否存在高置信源 IP 伪造特征：
         * <ul>
         *   <li>特征 A：直连对端非可信反代，却主动发送了 {@code X-Forwarded-For} 或 {@code X-Real-IP}；</li>
         *   <li>特征 B：经可信反代且 XFF 至少 2 跳、{@code clientIp != null} 且本身非特权 IP，
         *       同时位于选中跳左侧的某跳命中回环 / 可信反代 / {@code privilegedAllowlist}。</li>
         * </ul>
         */
        public boolean isSpoofSuspected(IpAllowlistMatcher privilegedAllowlist) {
            if (!viaTrustedProxy && untrustedProxyHeaderSent) {
                return true;
            }
            if (viaTrustedProxy
                    && normalizedXffHops.size() >= 2
                    && selectedHopIndex > 0
                    && clientIp != null
                    && !isPrivileged(clientIp, privilegedAllowlist)) {
                for (int i = 0; i < selectedHopIndex; i++) {
                    String leftHop = normalizedXffHops.get(i);
                    if (leftHop != null && isPrivileged(leftHop, privilegedAllowlist)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean isPrivileged(String ip, IpAllowlistMatcher privilegedAllowlist) {
            if (ip == null) {
                return false;
            }
            if (LOOPBACK_MATCHER.matches(ip)) {
                return true;
            }
            if (trustedProxies != null && trustedProxies.matches(ip)) {
                return true;
            }
            return privilegedAllowlist != null
                    && !privilegedAllowlist.isEmpty()
                    && privilegedAllowlist.matches(ip);
        }
    }
}

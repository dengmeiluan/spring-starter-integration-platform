package io.github.dengmeiluan.infra.security;

import inet.ipaddr.IPAddress;
import inet.ipaddr.IPAddressString;
import inet.ipaddr.IPAddressStringParameters;
import inet.ipaddr.format.util.DualIPv4v6Tries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;

/** Literal IPv4/IPv6 allowlist matcher with CIDR support and no DNS lookups. */
public final class IpAllowlistMatcher {

    private static final Logger log = LoggerFactory.getLogger(IpAllowlistMatcher.class);
    private static final IPAddressStringParameters STRICT = strictParameters();
    private static final IpAllowlistMatcher EMPTY = new IpAllowlistMatcher(new DualIPv4v6Tries(), 0);

    private final DualIPv4v6Tries rules;
    private final int ruleCount;

    private IpAllowlistMatcher(DualIPv4v6Tries rules, int ruleCount) {
        this.rules = rules;
        this.ruleCount = ruleCount;
    }

    public static IpAllowlistMatcher empty() {
        return EMPTY;
    }

    public static IpAllowlistMatcher of(Collection<String> cidrsOrIps) {
        if (cidrsOrIps == null || cidrsOrIps.isEmpty()) {
            return EMPTY;
        }
        DualIPv4v6Tries parsed = new DualIPv4v6Tries();
        int count = 0;
        for (String entry : cidrsOrIps) {
            if (entry == null) {
                continue;
            }
            for (String raw : entry.split(",", -1)) {
                String token = raw.trim();
                if (token.isEmpty()) {
                    continue;
                }
                IPAddress address = parseRule(token);
                if (address == null) {
                    log.warn("忽略非法 IP/CIDR 白名单条目: {}", sanitizeForLog(token));
                    continue;
                }
                if (parsed.add(address)) {
                    count++;
                }
            }
        }
        return count == 0 ? EMPTY : new IpAllowlistMatcher(parsed, count);
    }

    public boolean matches(String ip) {
        if (ruleCount == 0) {
            return false;
        }
        IPAddress target = parseAddress(ip, true, true);
        return target != null && rules.elementContains(target);
    }

    public boolean isEmpty() {
        return ruleCount == 0;
    }

    public int size() {
        return ruleCount;
    }

    public static String normalizeLiteralIp(String raw) {
        IPAddress address = parseAddress(raw, true, true);
        if (address == null) {
            return null;
        }
        return withoutPrefix(address).toCanonicalString();
    }

    private static IPAddress parseRule(String token) {
        if (token.indexOf('/') >= 0 && (token.indexOf('[') >= 0 || token.indexOf(']') >= 0
                || token.indexOf('%') >= 0)) {
            return null;
        }
        IPAddress address = parseAddress(token, false, false);
        if (address == null) {
            return null;
        }
        Integer prefix = address.getNetworkPrefixLength();
        if (prefix == null) {
            prefix = address.isIPv4() ? 32 : 128;
        }
        if (address.toAddressString().isIPv4Mapped()) {
            if (prefix < 96) {
                return null;
            }
            address = address.toIPv4();
            prefix -= 96;
        }
        try {
            return address.toPrefixBlock(prefix);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static IPAddress parseAddress(String raw, boolean allowPort, boolean unwrapMapped) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.charAt(0) == '[') {
            int end = value.indexOf(']');
            if (end <= 1) {
                return null;
            }
            String rest = value.substring(end + 1);
            if (!rest.isEmpty()) {
                if (!allowPort || rest.charAt(0) != ':' || !validPort(rest.substring(1))) {
                    return null;
                }
            }
            value = value.substring(1, end);
            if (value.indexOf(':') < 0) {
                return null;
            }
        } else if (value.indexOf('[') >= 0 || value.indexOf(']') >= 0) {
            return null;
        } else if (allowPort && value.indexOf(':') >= 0 && value.indexOf(':') == value.lastIndexOf(':')) {
            int colon = value.indexOf(':');
            if (!validPort(value.substring(colon + 1))) {
                return null;
            }
            value = value.substring(0, colon);
        }
        int scope = value.indexOf('%');
        if (scope >= 0) {
            if (scope == 0 || value.indexOf(':') < 0
                    || !validScope(value.substring(scope + 1))) {
                return null;
            }
            value = value.substring(0, scope);
        }
        IPAddressString parsed = new IPAddressString(value, STRICT);
        if (!parsed.isValid() || !parsed.isIPAddress()) {
            return null;
        }
        IPAddress address = parsed.getAddress();
        return unwrapMapped && address.toAddressString().isIPv4Mapped() ? address.toIPv4() : address;
    }

    private static IPAddress withoutPrefix(IPAddress address) {
        return address.getNetworkPrefixLength() == null ? address : address.withoutPrefixLength();
    }

    private static IPAddressStringParameters strictParameters() {
        IPAddressStringParameters.Builder builder = new IPAddressStringParameters.Builder();
        builder.allow_inet_aton(false);
        builder.getIPv4AddressParametersBuilder()
                .allowLeadingZeros(false)
                .allow_inet_aton(false)
                .allow_inet_aton_leading_zeros(false);
        builder.getIPv6AddressParametersBuilder().allowZone(false);
        return builder.toParams();
    }

    private static boolean validPort(String value) {
        if (value == null || value.isEmpty() || value.length() > 5) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        int port;
        try {
            port = Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return false;
        }
        return port >= 1 && port <= 65_535;
    }

    private static boolean validScope(String scope) {
        if (scope.isEmpty()) {
            return false;
        }
        for (int i = 0; i < scope.length(); i++) {
            char c = scope.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '_' || c == '-')) {
                return false;
            }
        }
        return true;
    }

    private static String sanitizeForLog(String raw) {
        StringBuilder result = new StringBuilder(Math.min(raw.length(), 64));
        for (int i = 0; i < raw.length() && result.length() < 64; i++) {
            char c = raw.charAt(i);
            result.append(c < 0x20 || c == 0x7f ? '?' : c);
        }
        return result.toString();
    }
}

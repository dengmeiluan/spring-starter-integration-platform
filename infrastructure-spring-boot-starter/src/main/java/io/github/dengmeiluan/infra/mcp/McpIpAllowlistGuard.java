package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.security.IpAllowlistMatcher;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 网关 Fail-Closed 来源 IP 白名单守卫（W4）。
 *
 * <p>核心契约：
 * <ul>
 *   <li>当 {@code ipAllowlistEnabled=false} 时放行（仍解析可信来源 IP）；</li>
 *   <li>当 {@code ipAllowlistEnabled=true} 时严格 fail-closed：{@code allowedCidrs} 为空、全非法
 *       或客户端真实 IP 不可解析/未命中时一律返回 {@code allowed=false}，{@code reasonCode="MCP_IP_DENIED"}；</li>
 *   <li>统一消费 {@link TrustedClientIpResolver}（Right-to-Left）与 {@link IpAllowlistMatcher}，
 *       根治 {@code X-Forwarded-For} 伪造绕过；</li>
 *   <li>态势摘要 {@link #posture()} 与 {@link #postureOf(McpProperties)} 严禁回显具体 IP / CIDR 清单。</li>
 * </ul>
 */
public final class McpIpAllowlistGuard {

    public static final String REASON_IP_DENIED = "MCP_IP_DENIED";
    public static final String MODE_DISABLED = "DISABLED";
    public static final String MODE_FAIL_CLOSED_EMPTY = "FAIL_CLOSED_EMPTY";
    public static final String MODE_ENFORCED = "ENFORCED";

    private final boolean enabled;
    private final IpAllowlistMatcher allowedMatcher;
    private final TrustedClientIpResolver clientIpResolver;

    public McpIpAllowlistGuard(McpProperties properties) {
        if (properties == null) {
            this.enabled = false;
            this.allowedMatcher = IpAllowlistMatcher.empty();
            this.clientIpResolver = TrustedClientIpResolver.defaultLocalProxy();
        } else {
            this.enabled = properties.isIpAllowlistEnabled();
            this.allowedMatcher = IpAllowlistMatcher.of(properties.getAllowedCidrs());
            this.clientIpResolver = new TrustedClientIpResolver(properties.getTrustedProxies());
        }
    }

    /** 在 Bearer Key 认证与服务卡返回之前执行前置来源 IP 校验。 */
    public Decision evaluate(HttpServletRequest request) {
        TrustedClientIpResolver.ResolvedClientIp resolved = clientIpResolver.resolve(request);
        boolean spoofSuspected = resolved.isSpoofSuspected(allowedMatcher);
        if (!enabled) {
            return new Decision(true, resolved, spoofSuspected, null);
        }
        boolean allowed = !allowedMatcher.isEmpty() && allowedMatcher.matches(resolved.getClientIp());
        return new Decision(allowed, resolved, spoofSuspected, allowed ? null : REASON_IP_DENIED);
    }

    public TrustedClientIpResolver.ResolvedClientIp resolveClientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }

    public TrustedClientIpResolver getClientIpResolver() {
        return clientIpResolver;
    }

    public IpAllowlistMatcher getAllowedMatcher() {
        return allowedMatcher;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 态势摘要：{@code {enabled, mode, allowedCount, failClosed}}，绝不含任何 IP 字符串。 */
    public Map<String, Object> posture() {
        return buildPosture(enabled, allowedMatcher.size());
    }

    /** 从配置构建态势摘要（供 {@link McpAdminOverview} 使用），绝不含任何 IP 字符串。 */
    public static Map<String, Object> postureOf(McpProperties properties) {
        boolean enabled = properties != null && properties.isIpAllowlistEnabled();
        IpAllowlistMatcher matcher = properties == null
                ? IpAllowlistMatcher.empty()
                : IpAllowlistMatcher.of(properties.getAllowedCidrs());
        return buildPosture(enabled, matcher.size());
    }

    private static Map<String, Object> buildPosture(boolean enabled, int allowedCount) {
        String mode;
        if (!enabled) {
            mode = MODE_DISABLED;
        } else if (allowedCount <= 0) {
            mode = MODE_FAIL_CLOSED_EMPTY;
        } else {
            mode = MODE_ENFORCED;
        }
        Map<String, Object> posture = new LinkedHashMap<String, Object>();
        posture.put("enabled", Boolean.valueOf(enabled));
        posture.put("mode", mode);
        posture.put("allowedCount", Integer.valueOf(allowedCount));
        posture.put("failClosed", Boolean.valueOf(enabled && allowedCount == 0));
        return posture;
    }

    /** 来源 IP 门禁决策结果。 */
    public static final class Decision {

        public final boolean allowed;
        public final TrustedClientIpResolver.ResolvedClientIp resolvedIp;
        public final boolean spoofSuspected;
        public final String reasonCode;

        public Decision(boolean allowed,
                        TrustedClientIpResolver.ResolvedClientIp resolvedIp,
                        boolean spoofSuspected,
                        String reasonCode) {
            this.allowed = allowed;
            this.resolvedIp = resolvedIp;
            this.spoofSuspected = spoofSuspected;
            this.reasonCode = reasonCode;
        }

        public boolean isAllowed() {
            return allowed;
        }

        public TrustedClientIpResolver.ResolvedClientIp getResolvedIp() {
            return resolvedIp;
        }

        public boolean isSpoofSuspected() {
            return spoofSuspected;
        }

        public String getReasonCode() {
            return reasonCode;
        }
    }
}

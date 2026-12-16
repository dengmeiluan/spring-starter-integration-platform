package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 领域 Handler 1：{@code infra_session}（会话身份、配额与统一安全审计查询）。
 */
public class McpSessionHandler {

    private final McpToolInvoker invoker;

    public McpSessionHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handle(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("session".equals(action)) {
            Object raw = invoker.invokeDomainAction("infra_session", "session", principal, args);
            if (raw instanceof Map) {
                Map<String, Object> map = new LinkedHashMap<String, Object>((Map<String, Object>) raw);
                map.put("scopeSummary", McpScopeEnforcer.scopeSummary(principal));
                return map;
            }
            return raw;
        }
        if ("security-audit".equals(action)) {
            return invoker.invokeDomainAction("infra_session", "security-audit", principal, args);
        }
        throw McpException.actionUnsupported("infra_session", action);
    }
}

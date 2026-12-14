package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 领域 Handler 3：{@code infra_topology}（基于 PG 依赖图的一跳应用全栈依赖与连接逆向影响面分析）。
 */
public class McpTopologyHandler {

    private final McpToolInvoker invoker;

    public McpTopologyHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handle(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("app-dependencies".equals(action)) {
            if (!principal.hasPermission("infra:connection:view") && !principal.hasPermission("infra:config:view")) {
                throw McpException.forbidden("infra_topology.app-dependencies 需要 infra:connection:view 或 infra:config:view");
            }
            String appName = McpArgumentValidator.string(args, "appName");
            if (appName == null) {
                throw McpException.invalidParams("参数 appName 必填（如 quotehub-backend）");
            }
            List<String> reqEnvs = McpArgumentValidator.strings(args, "environments");
            List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
            List<String> effectiveNs = McpScopeEnforcer.intersectNamespaces(principal, null);

            InfrastructureTopologyQueryService topo = invoker.getTopologyQueryService();
            if (topo == null) {
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("appName", appName);
                unavailable.put("reason", "PG 依赖拓扑图服务未装配，请确认 Infra PG 数据源已开启");
                return unavailable;
            }
            Map<String, Object> raw = topo.appDependencies(appName, effectiveEnvs, effectiveNs);
            return applyCredentialPolicyToTopology(principal, raw);
        }

        if ("connection-impact".equals(action)) {
            if (!principal.hasPermission("infra:connection:view")) {
                throw McpException.forbidden("infra_topology.connection-impact 需要 infra:connection:view");
            }
            String connectionId = McpArgumentValidator.string(args, "connectionId");
            if (connectionId == null) {
                throw McpException.invalidParams("参数 connectionId 必填");
            }
            List<String> reqEnvs = McpArgumentValidator.strings(args, "environments");
            List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
            List<String> effectiveNs = McpScopeEnforcer.intersectNamespaces(principal, null);

            InfrastructureTopologyQueryService topo = invoker.getTopologyQueryService();
            if (topo != null) {
                Map<String, Object> graphImpact = topo.connectionReverseImpact(connectionId, effectiveEnvs, effectiveNs);
                Map<String, Object> out = new LinkedHashMap<String, Object>(graphImpact);
                out.put("source", "pg-dependency-graph");
                out.put("credentialScope", principal.getCredentialScope().wireName());
                if (!principal.hasPermission("infra:config:view")) {
                    out.put("definingConfigs", Collections.emptyList());
                    out.put("referencingConfigs", Collections.emptyList());
                    out.put("configRefsRedacted", Boolean.TRUE);
                }
                return out;
            }
            // 回落既有关系服务实现（单测未装配 PG 依赖图时）
            Map<String, Object> legacyArgs = new LinkedHashMap<String, Object>();
            legacyArgs.put("connectionId", connectionId);
            if (args.get("includeConfigRefs") != null) {
                legacyArgs.put("includeConfigRefs", args.get("includeConfigRefs"));
            }
            if (args.get("limit") != null) {
                legacyArgs.put("limit", args.get("limit"));
            }
            return invoker.invokeDomainAction("infra_connections", "connection-impact", principal, legacyArgs);
        }

        throw McpException.actionUnsupported("infra_topology", action);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> applyCredentialPolicyToTopology(McpPrincipal principal, Map<String, Object> raw) {
        if (raw == null) {
            return Collections.emptyMap();
        }
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        out.put("credentialScope", policy.getCredentialScope().wireName());
        Object connsObj = raw.get("connections");
        if (connsObj instanceof List) {
            List<Map<String, Object>> cleaned = new ArrayList<Map<String, Object>>();
            for (Object item : (List<?>) connsObj) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<String, Object>((Map<String, Object>) item);
                InfrastructureConnectionVO probe = InfrastructureConnectionVO.builder()
                        .connectionId(strOrNull(row.get("connectionId")))
                        .environment(strOrNull(row.get("environment")))
                        .productType(strOrNull(row.get("productType")))
                        .endpointSummary(strOrNull(row.get("endpointSummary")))
                        .build();
                InfrastructureConnectionVO redacted = policy.applyTo(probe, "infra_topology", "app-dependencies");
                if (redacted.getEndpointSummary() == null) {
                    row.remove("endpointSummary");
                } else {
                    row.put("endpointSummary", redacted.getEndpointSummary());
                }
                cleaned.add(row);
            }
            out.put("connections", cleaned);
        }
        return out;
    }

    private static String strOrNull(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}

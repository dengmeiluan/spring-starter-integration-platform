package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 领域 Handler 7：{@code infra_connections}（10 只读连接与探针动作）与 {@code infra_ops_write.connection-refresh}。
 */
public class McpConnectionHandler {

    private static final Set<String> READ_ACTIONS = new LinkedHashSet<String>(Arrays.asList(
            "list", "instances", "get", "related", "verify", "census",
            "verification-history", "redis-key-probe", "cloud-api", "dbx-config"));

    private final McpToolInvoker invoker;

    public McpConnectionHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handleRead(McpPrincipal principal, String action, Map<String, Object> args) {
        if (!READ_ACTIONS.contains(action)) {
            throw McpException.actionUnsupported("infra_connections", action);
        }
        Map<String, Object> norm = new LinkedHashMap<String, Object>(args);
        String kw = McpArgumentValidator.keyword(args);
        if (kw != null) {
            norm.put("keyword", kw);
        }
        norm.remove("q");
        norm.remove("query");

        List<String> reqEnvs = McpArgumentValidator.strings(args, "environments");
        if (!reqEnvs.isEmpty() || "list".equals(action) || "instances".equals(action) || "census".equals(action)) {
            List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
            if (effectiveEnvs != null) {
                norm.put("environments", effectiveEnvs);
            }
        }
        String singleEnv = McpArgumentValidator.string(args, "environment");
        if (singleEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, singleEnv);
        }
        List<String> productTypes = McpArgumentValidator.strings(args, "productTypes");
        if (!productTypes.isEmpty()) {
            List<String> upper = new ArrayList<String>(productTypes.size());
            for (String p : productTypes) {
                upper.add(p.toUpperCase(Locale.ROOT));
            }
            norm.put("productTypes", upper);
        }
        List<String> healthStates = McpArgumentValidator.strings(args, "healthStates");
        if (!healthStates.isEmpty() && !norm.containsKey("healthState")) {
            List<String> normalizedHealthStates = new ArrayList<String>(healthStates.size());
            for (String healthState : healthStates) {
                normalizedHealthStates.add(healthState.toUpperCase(Locale.ROOT));
            }
            norm.put("healthState", normalizedHealthStates);
        }

        List<String> fields = java.util.Collections.emptyList();
        boolean compact = false;
        if ("list".equals(action)) {
            fields = McpArgumentValidator.strings(args, "fields");
            compact = Boolean.TRUE.equals(args.get("compact"));
            norm.remove("compact");
            norm.remove("fields");
        }
        norm.remove("healthStates");
        if (!"cloud-api".equals(action)) {
            norm.remove("db");
        }
        if ("cloud-api".equals(action) && norm.containsKey("regionId") && !norm.containsKey("region")) {
            norm.put("region", norm.remove("regionId"));
        }

        Object raw = invoker.invokeDomainAction("infra_connections", action, principal, norm);
        if ("list".equals(action) && !fields.isEmpty() && raw instanceof Map) {
            return projectFields((Map<String, Object>) raw, fields, invoker.getObjectMapper());
        }
        if ("list".equals(action) && compact && raw instanceof Map) {
            return projectFields((Map<String, Object>) raw, Arrays.asList(
                    "connectionId", "displayName", "productType", "category", "environment",
                    "healthState", "parseStatus", "connectivityStatus", "instanceName",
                    "resourceCount", "lastVerifiedAt", "latencyMs", "stale"),
                    invoker.getObjectMapper());
        }
        return raw;
    }

    public Object handleRefreshWrite(McpPrincipal principal, Map<String, Object> args) {
        boolean confirm = Boolean.TRUE.equals(args.get("confirm"));
        List<String> envs = McpArgumentValidator.strings(args, "environments");
        if (envs.isEmpty()) {
            throw McpException.forbidden("PROD_WRITE_FORBIDDEN: connection-refresh 必须显式指定非生产 environments（dev/qa/uat），留空代表全环境含生产已被硬禁");
        }
        for (String env : envs) {
            McpScopeEnforcer.requireNonProdWrite(principal, env, null, confirm, "infra_ops_write.connection-refresh");
        }
        Map<String, Object> legacyArgs = new LinkedHashMap<String, Object>(args);
        String keyword = McpArgumentValidator.keyword(args);
        if (keyword != null) {
            legacyArgs.put("keyword", keyword);
        }
        legacyArgs.remove("query");
        legacyArgs.put("environments", envs);
        return invoker.invokeDomainAction("infra_connections", "refresh", principal, legacyArgs);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> projectFields(Map<String, Object> raw, List<String> fields,
                                                     ObjectMapper objectMapper) {
        Object recordsObj = raw.get("records");
        if (!(recordsObj instanceof List)) {
            return raw;
        }
        Set<String> keep = new LinkedHashSet<String>(fields);
        keep.add("connectionId");
        List<Map<String, Object>> projected = new ArrayList<Map<String, Object>>();
        for (Object item : (List<?>) recordsObj) {
            if (item != null) {
                Map<String, Object> row = objectMapper.convertValue(item,
                        new TypeReference<LinkedHashMap<String, Object>>() { });
                Map<String, Object> slim = new LinkedHashMap<String, Object>();
                for (Map.Entry<String, Object> entry : row.entrySet()) {
                    if (keep.contains(entry.getKey())) {
                        slim.put(entry.getKey(), entry.getValue());
                    }
                }
                projected.add(slim);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        out.put("records", projected);
        return out;
    }
}

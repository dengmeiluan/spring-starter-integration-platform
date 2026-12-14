package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 领域 Handler 2：{@code infra_search}（全 PG BM25 跨对象统一检索，支持 keyword/q 别名与作用域裁剪）。
 */
public class McpSearchHandler {

    private final McpToolInvoker invoker;

    public McpSearchHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handle(McpPrincipal principal, String action, Map<String, Object> args) {
        if (!"search".equals(action)) {
            throw McpException.actionUnsupported("infra_search", action);
        }
        String kw = McpArgumentValidator.keyword(args);
        if (kw == null) {
            throw McpException.invalidParams("搜索关键词 keyword（或别名 q）必填");
        }
        List<String> reqEnvs = McpArgumentValidator.strings(args, "environments");
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
        List<String> reqNs = McpArgumentValidator.strings(args, "namespaces");
        List<String> effectiveNs = McpScopeEnforcer.intersectNamespaces(principal, reqNs);
        List<String> reqTypes = McpArgumentValidator.strings(args, "types");

        Map<String, Object> legacyArgs = new LinkedHashMap<String, Object>();
        legacyArgs.put("q", kw);
        if (args.get("limit") != null) {
            legacyArgs.put("limit", args.get("limit"));
        }
        if (args.get("offset") != null) {
            legacyArgs.put("offset", args.get("offset"));
        }
        Object raw = invoker.invokeLegacy("infra_unified_search", "search", principal, legacyArgs);
        if (!(raw instanceof Map)) {
            return raw;
        }
        return filterUnifiedSearchResult((Map<String, Object>) raw, principal, effectiveEnvs, effectiveNs, reqTypes);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> filterUnifiedSearchResult(Map<String, Object> raw,
                                                          McpPrincipal principal,
                                                          List<String> effectiveEnvs,
                                                          List<String> effectiveNs,
                                                          List<String> reqTypes) {
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        Object groupsObj = raw.get("groups");
        if (!(groupsObj instanceof List)) {
            return out;
        }
        List<String> upperTypes = new ArrayList<String>();
        if (reqTypes != null) {
            for (String t : reqTypes) {
                upperTypes.add(t.toUpperCase(Locale.ROOT));
            }
        }
        List<Map<String, Object>> filteredGroups = new ArrayList<Map<String, Object>>();
        int totalReturned = 0;
        for (Object gObj : (List<?>) groupsObj) {
            if (!(gObj instanceof Map)) {
                continue;
            }
            Map<String, Object> group = new LinkedHashMap<String, Object>((Map<String, Object>) gObj);
            String type = group.get("objectType") != null ? String.valueOf(group.get("objectType"))
                    : (group.get("type") != null ? String.valueOf(group.get("type")) : null);
            if (!upperTypes.isEmpty() && type != null && !upperTypes.contains(type.toUpperCase(Locale.ROOT))) {
                continue;
            }
            Object itemsObj = group.get("items");
            if (itemsObj instanceof List) {
                List<Object> kept = new ArrayList<Object>();
                for (Object item : (List<?>) itemsObj) {
                    if (matchesScope(item, principal, effectiveEnvs, effectiveNs)) {
                        kept.add(item);
                    }
                }
                group.put("items", kept);
                group.put("count", Integer.valueOf(kept.size()));
                totalReturned += kept.size();
                if (!kept.isEmpty()) {
                    filteredGroups.add(group);
                }
            } else {
                filteredGroups.add(group);
            }
        }
        out.put("groups", filteredGroups);
        out.put("returned", Integer.valueOf(totalReturned));
        return out;
    }

    private static boolean matchesScope(Object item, McpPrincipal principal,
                                        List<String> effectiveEnvs, List<String> effectiveNs) {
        if (!(item instanceof Map)) {
            return true;
        }
        Map<?, ?> map = (Map<?, ?>) item;
        Object envObj = map.get("environment");
        String env = envObj == null ? null : String.valueOf(envObj).trim();
        if (effectiveEnvs != null && !effectiveEnvs.isEmpty()) {
            if (env != null && !env.isEmpty()) {
                if (!effectiveEnvs.contains(McpScopeEnforcer.normalizeEnv(env))) {
                    return false;
                }
            } else if (principal != null && principal.getCredentialPolicy().getEnvironments() != null) {
                return false;
            }
        }
        Object nsObj = map.get("namespaceId") != null ? map.get("namespaceId") : map.get("namespace");
        String ns = nsObj == null ? null : String.valueOf(nsObj).trim();
        if (effectiveNs != null && !effectiveNs.isEmpty() && ns != null && !ns.isEmpty()) {
            if (!effectiveNs.contains(ns)) {
                return false;
            }
        }
        return true;
    }
}

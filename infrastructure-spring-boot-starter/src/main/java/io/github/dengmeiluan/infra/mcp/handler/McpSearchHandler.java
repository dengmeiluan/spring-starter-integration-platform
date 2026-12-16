package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 领域 Handler 2：{@code infra_search}（全 PG BM25 跨对象统一检索，支持 keyword/q/query 别名与作用域裁剪）。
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
        if (effectiveEnvs != null && !effectiveEnvs.isEmpty()) {
            legacyArgs.put("environments", effectiveEnvs);
        }
        if (effectiveNs != null && !effectiveNs.isEmpty()) {
            legacyArgs.put("namespaces", effectiveNs);
        }
        if (reqTypes != null && !reqTypes.isEmpty()) {
            legacyArgs.put("types", reqTypes);
        }
        Object raw = invoker.invokeDomainAction("infra_unified_search", "search", principal, legacyArgs);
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
            Map<String, Object> group = toGroupMap(gObj);
            if (group == null) {
                continue;
            }
            String type = group.get("objectType") != null ? String.valueOf(group.get("objectType"))
                    : (group.get("type") != null ? String.valueOf(group.get("type")) : null);
            if (!upperTypes.isEmpty() && type != null && !upperTypes.contains(type.toUpperCase(Locale.ROOT))) {
                continue;
            }
            Object itemsObj = group.get("items");
            if (itemsObj instanceof List) {
                List<Object> kept = new ArrayList<Object>();
                for (Object itemObj : (List<?>) itemsObj) {
                    Object item = toItemView(itemObj);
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
        out.put("count", Integer.valueOf(totalReturned));
        out.put("returned", Integer.valueOf(totalReturned));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toGroupMap(Object gObj) {
        if (gObj instanceof Map) {
            return new LinkedHashMap<String, Object>((Map<String, Object>) gObj);
        }
        if (gObj instanceof InfrastructureUnifiedSearchGroupVO) {
            InfrastructureUnifiedSearchGroupVO vo = (InfrastructureUnifiedSearchGroupVO) gObj;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            if (vo.getObjectType() != null) {
                map.put("objectType", vo.getObjectType());
            }
            if (vo.getLabel() != null) {
                map.put("label", vo.getLabel());
            }
            map.put("items", vo.getItems() == null ? new ArrayList<Object>() : new ArrayList<Object>(vo.getItems()));
            return map;
        }
        return null;
    }

    private static Object toItemView(Object itemObj) {
        if (itemObj instanceof InfrastructureUnifiedSearchVO) {
            InfrastructureUnifiedSearchVO vo = (InfrastructureUnifiedSearchVO) itemObj;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            if (vo.getObjectType() != null) {
                map.put("objectType", vo.getObjectType());
            }
            if (vo.getObjectKey() != null) {
                map.put("objectKey", vo.getObjectKey());
            }
            if (vo.getTitle() != null) {
                map.put("title", vo.getTitle());
            }
            if (vo.getSubtitle() != null) {
                map.put("subtitle", vo.getSubtitle());
            }
            if (vo.getEnvironment() != null) {
                map.put("environment", vo.getEnvironment());
            }
            if (vo.getProductType() != null) {
                map.put("productType", vo.getProductType());
            }
            if (vo.getHealthState() != null) {
                map.put("healthState", vo.getHealthState());
            }
            return map;
        }
        return itemObj;
    }

    private static boolean matchesScope(Object item, McpPrincipal principal,
                                        List<String> effectiveEnvs, List<String> effectiveNs) {
        if (!(item instanceof Map)) {
            return true;
        }
        Map<?, ?> map = (Map<?, ?>) item;
        Object typeObj = map.get("objectType");
        String objectType = typeObj == null ? "" : String.valueOf(typeObj).trim().toUpperCase(Locale.ROOT);
        Object envObj = map.get("environment");
        String env = envObj == null ? null : String.valueOf(envObj).trim();
        if (effectiveEnvs != null && !effectiveEnvs.isEmpty()) {
            if (env != null && !env.isEmpty()) {
                if (!effectiveEnvs.contains(McpScopeEnforcer.normalizeEnv(env))) {
                    return false;
                }
            } else {
                // Fail-closed：当请求或 Key 限定了 environments 时，缺失 environment 标签的条目不得泄漏
                return false;
            }
        }
        Object nsObj = map.get("namespaceId") != null ? map.get("namespaceId") : map.get("namespace");
        String ns = nsObj == null ? null : String.valueOf(nsObj).trim();
        if ((ns == null || ns.isEmpty()) && "CONFIG".equals(objectType)) {
            Object keyObj = map.get("objectKey");
            if (keyObj != null) {
                String keyStr = String.valueOf(keyObj);
                int sep = keyStr.indexOf('|');
                if (sep > 0) {
                    ns = keyStr.substring(0, sep).trim();
                }
            }
        }
        if (effectiveNs != null && !effectiveNs.isEmpty()) {
            if (ns != null && !ns.isEmpty()) {
                if (!effectiveNs.contains(ns)) {
                    return false;
                }
            } else if ("CONFIG".equals(objectType)) {
                return false;
            }
        }
        return true;
    }
}

package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;

import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;

/** Configuration tool routing and environment/scope normalization. */
public final class McpConfigActions {

    private final McpActionServices services;
    private final McpConfigReadActions reads;
    private final McpConfigWriteActions writes;
    private final McpConfigCatalogActions catalogs;

    public McpConfigActions(McpActionServices services) {
        this.services = services;
        this.reads = new McpConfigReadActions(services);
        this.writes = new McpConfigWriteActions(services);
        this.catalogs = new McpConfigCatalogActions(services);
    }

    public Object invoke(McpPrincipal principal, String action, Map<String, Object> args) {
        if (services.configCenterService == null) {
            throw McpException.forbidden(
                    "服务配置中心未启用：请在宿主配置 infrastructure.config-center.enabled=true");
        }
        return switch (action) {
            case "publish-config", "delete-config", "rollback-config" -> writes.invoke(principal, action, args);
            case "diff-group", "namespace-drift" -> catalogs.invoke(principal, action, args);
            default -> reads.invoke(principal, action, args);
        };
    }

    public Object handleRead(McpPrincipal principal, String action, Map<String, Object> args) {
        if (!principal.hasPermission("infra:config:view")) {
            throw McpException.forbidden("infra_configs 需要权限 infra:config:view");
        }
        Map<String, Object> normalized = normalizeConfigReadArgs(principal, action, args);

        // PG 脱敏快照快速路径：search-content
        if ("search-content".equals(action)) {
            InfrastructureConfigSnapshotStore snapStore = services.configSnapshotStore;
            if (snapStore != null) {
                return searchContentViaPg(principal, normalized, snapStore);
            }
            return invoke(principal, "search-content", stripHelperArgs(normalized));
        }

        // PG 覆盖索引零 TOAST 快速路径：namespace-drift
        if ("namespace-drift".equals(action)) {
            String leftNs = McpArgumentValidator.string(normalized, "leftNamespaceId");
            String rightNs = McpArgumentValidator.string(normalized, "rightNamespaceId");
            if (leftNs == null || rightNs == null) {
                throw McpException.invalidParams("namespace-drift 需要 leftNamespaceId/rightNamespaceId（或传 leftEnvironment/rightEnvironment 自动解析）");
            }
            McpScopeEnforcer.requireNamespaceAllowed(principal, leftNs, McpArgumentValidator.string(args, "leftEnvironment"));
            McpScopeEnforcer.requireNamespaceAllowed(principal, rightNs, McpArgumentValidator.string(args, "rightEnvironment"));
            if (leftNs.equals(rightNs)) {
                throw McpException.invalidParams("左右对比命名空间不能相同: " + leftNs);
            }
            InfrastructureConfigSnapshotStore snapStore = services.configSnapshotStore;
            if (snapStore != null) {
                String group = McpArgumentValidator.string(normalized, "group");
                String kw = McpArgumentValidator.keyword(normalized);
                int limit = normalized.get("limit") instanceof Number
                        ? Math.max(1, Math.min(200, ((Number) normalized.get("limit")).intValue())) : 50;
                Map<String, Object> drift = new LinkedHashMap<String, Object>(
                        snapStore.computeNamespaceDrift(leftNs, rightNs, group, kw, limit));
                drift.put("source", "pg-config-snapshot");
                return drift;
            }
            return invoke(principal, "namespace-drift", stripHelperArgs(normalized));
        }

        // 其余只读动作前执行 McpScopeEnforcer 命名空间/环境双向校验
        enforceNamespaceScopes(principal, args, normalized);
        return invoke(principal, action, stripHelperArgs(normalized));
    }

    public Object handleWrite(McpPrincipal principal, String action, Map<String, Object> args) {
        if (!principal.hasPermission("infra:config:write")) {
            throw McpException.forbidden("infra_config_write 需要权限 infra:config:write");
        }
        Map<String, Object> normalized = new LinkedHashMap<String, Object>(args);
        String env = McpArgumentValidator.string(args, "environment");
        String nsId = McpArgumentValidator.string(args, "namespaceId");
        if (nsId == null && env != null) {
            nsId = resolveNamespaceIdForEnvironment(env, true);
            if (nsId != null) {
                normalized.put("namespaceId", nsId);
            }
        }
        boolean confirm = Boolean.TRUE.equals(args.get("confirm"));
        McpScopeEnforcer.requireNonProdWrite(principal, env, nsId, confirm, "infra_config_write." + action);
        if ("publish-config".equals(action) || "delete-config".equals(action) || "rollback-config".equals(action)) {
            return invoke(principal, action, stripHelperArgs(normalized));
        }
        throw McpException.actionUnsupported("infra_config_write", action);
    }

    private Object searchContentViaPg(McpPrincipal principal, Map<String, Object> args,
                                      InfrastructureConfigSnapshotStore snapStore) {
        String kw = McpArgumentValidator.keyword(args);
        if (kw == null) {
            throw McpException.invalidParams("参数 keyword（或别名 q）必填");
        }
        String nsId = McpArgumentValidator.string(args, "namespaceId");
        String env = McpArgumentValidator.string(args, "environment");
        if (nsId != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, nsId, env);
        }
        List<String> reqEnvs = env != null ? Collections.singletonList(env) : null;
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
        List<String> reqNs = nsId != null ? Collections.singletonList(nsId) : null;
        List<String> effectiveNs = McpScopeEnforcer.intersectNamespaces(principal, reqNs);

        String group = McpArgumentValidator.string(args, "group");
        int limit = McpArgumentValidator.pageSize(args);
        McpCredentialScope scope = principal.getCredentialScope();
        boolean allowHostMatch = scope != McpCredentialScope.META;
        ConfigContentSearchResult result = snapStore.searchContent(
                kw, effectiveEnvs, effectiveNs, group, allowHostMatch, scope, limit);

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("keyword", kw);
        out.put("source", "pg-config-snapshot");
        out.put("credentialScope", scope.wireName());
        out.put("scannedConfigs", Integer.valueOf(result.getScannedConfigs()));
        out.put("elapsedMs", Long.valueOf(result.getDurationMs()));
        out.put("truncated", Boolean.valueOf(result.isScanLimited()));
        out.put("matches", result.getMatches() == null ? Collections.emptyList() : result.getMatches());
        out.put("returned", Integer.valueOf(result.getMatches() == null ? 0 : result.getMatches().size()));
        return out;
    }

    private Map<String, Object> normalizeConfigReadArgs(McpPrincipal principal, String action, Map<String, Object> args) {
        Map<String, Object> out = new LinkedHashMap<String, Object>(args);
        String kw = McpArgumentValidator.keyword(args);
        if (kw != null && !out.containsKey("keyword")) {
            out.put("keyword", kw);
        }
        String env = McpArgumentValidator.string(args, "environment");
        // search-content 走 PG 快照时按 environments 跨全部命名空间检索，不收窄成单一 namespaceId
        if (!"search-content".equals(action) && env != null && McpArgumentValidator.string(args, "namespaceId") == null) {
            boolean strictUnique = !"list-configs".equals(action);
            String resolved = resolveNamespaceIdForEnvironment(env, strictUnique);
            if (resolved != null) {
                out.put("namespaceId", resolved);
            }
        }
        String leftEnv = McpArgumentValidator.string(args, "leftEnvironment");
        if (leftEnv != null && McpArgumentValidator.string(args, "leftNamespaceId") == null) {
            String resolved = resolveNamespaceIdForEnvironment(leftEnv, true);
            if (resolved != null) {
                out.put("leftNamespaceId", resolved);
            }
        }
        String rightEnv = McpArgumentValidator.string(args, "rightEnvironment");
        if (rightEnv != null && McpArgumentValidator.string(args, "rightNamespaceId") == null) {
            String resolved = resolveNamespaceIdForEnvironment(rightEnv, true);
            if (resolved != null) {
                out.put("rightNamespaceId", resolved);
            }
        }
        return out;
    }

    private void enforceNamespaceScopes(McpPrincipal principal, Map<String, Object> rawArgs, Map<String, Object> normalized) {
        String ns = McpArgumentValidator.string(normalized, "namespaceId");
        if (ns != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, ns, McpArgumentValidator.string(rawArgs, "environment"));
        }
        String leftNs = McpArgumentValidator.string(normalized, "leftNamespaceId");
        if (leftNs != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, leftNs, McpArgumentValidator.string(rawArgs, "leftEnvironment"));
        }
        String rightNs = McpArgumentValidator.string(normalized, "rightNamespaceId");
        if (rightNs != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, rightNs, McpArgumentValidator.string(rawArgs, "rightEnvironment"));
        }
    }

    private String resolveNamespaceIdForEnvironment(String environment, boolean requireUnique) {
        InfrastructureConfigCenterService cfgSvc = services.configCenterService;
        if (cfgSvc == null || environment == null || environment.trim().isEmpty()) {
            return null;
        }
        String targetEnv = McpScopeEnforcer.normalizeEnv(environment);
        List<InfrastructureConfigNamespaceVO> namespaces = cfgSvc.listNamespaces();
        if (namespaces == null || namespaces.isEmpty()) {
            return null;
        }
        List<InfrastructureConfigNamespaceVO> exactMatches = new ArrayList<InfrastructureConfigNamespaceVO>();
        for (InfrastructureConfigNamespaceVO ns : namespaces) {
            if (ns == null) {
                continue;
            }
            String nsEnv = ns.getEnvironment() != null ? McpScopeEnforcer.normalizeEnv(ns.getEnvironment())
                    : McpScopeEnforcer.inferEnvironmentFromNamespace(
                            ns.getNamespaceName() != null ? ns.getNamespaceName() : ns.getNamespaceId());
            if (ns.getNamespaceId() != null && ns.getNamespaceId().equalsIgnoreCase(environment.trim())) {
                return ns.getNamespaceId();
            }
            if (targetEnv.equals(nsEnv)) {
                exactMatches.add(ns);
            } else if (ns.getNamespaceName() != null && ns.getNamespaceName().equalsIgnoreCase(environment.trim())) {
                exactMatches.add(ns);
            }
        }
        if (exactMatches.size() == 1) {
            return exactMatches.get(0).getNamespaceId();
        }
        if (exactMatches.size() > 1) {
            if (requireUnique) {
                List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>(exactMatches.size());
                for (InfrastructureConfigNamespaceVO ns : exactMatches) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("namespaceId", ns.getNamespaceId());
                    item.put("namespaceName", ns.getNamespaceName());
                    item.put("environment", ns.getEnvironment());
                    candidates.add(item);
                }
                Map<String, Object> data = new LinkedHashMap<String, Object>();
                data.put("errorCode", "AMBIGUOUS_NAMESPACE");
                data.put("candidates", candidates);
                throw new McpException(-32602,
                        "AMBIGUOUS_NAMESPACE: 环境 " + environment + " 对应多个命名空间（" + exactMatches.size()
                                + " 个），请显式传入 namespaceId",
                        data);
            }
            return exactMatches.get(0).getNamespaceId();
        }
        return null;
    }

    private static Map<String, Object> stripHelperArgs(Map<String, Object> args) {
        Map<String, Object> clean = new LinkedHashMap<String, Object>(args);
        clean.remove("environment");
        clean.remove("leftEnvironment");
        clean.remove("rightEnvironment");
        clean.remove("q");
        clean.remove("query");
        return clean;
    }

    public List<String> completionNamespaceIds(McpPrincipal principal) {
        if (services.configCenterService == null || principal == null
                || !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            return Collections.emptyList();
        }
        try {
            List<InfrastructureConfigNamespaceVO> namespaces = services.configCenterService.listNamespaces();
            List<String> ids = new ArrayList<String>();
            if (namespaces != null) {
                for (InfrastructureConfigNamespaceVO namespace : namespaces) {
                    if (namespace != null && namespace.getNamespaceId() != null
                            && principal.getCredentialPolicy()
                                    .namespaceAllowed(namespace.getNamespaceId())) {
                        ids.add(namespace.getNamespaceId());
                    }
                }
            }
            return ids;
        } catch (RuntimeException ex) {
            return Collections.emptyList();
        }
    }
}

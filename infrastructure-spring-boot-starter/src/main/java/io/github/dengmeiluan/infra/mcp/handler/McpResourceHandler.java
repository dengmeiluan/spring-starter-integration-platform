package io.github.dengmeiluan.infra.mcp.handler;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpResourceEnvironmentScope;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 领域 Handler 8：{@code infra_resources}（21 个只读资源与深度诊断动作，含全新 {@code database-schema-diff}、
 * 增强 {@code topic-health} 与默认 {@code includeDdl=false}）及 {@code infra_ops_write} 中的资源刷新写动作。
 */
public class McpResourceHandler {

    private static final Set<String> READ_ACTIONS = new LinkedHashSet<String>(Arrays.asList(
            "search", "get", "hosting", "sources", "refresh-policy",
            "table-metadata", "table-inspect", "database-inspect", "database-schema-diff",
            "table-schema-diff", "topic-health", "topic-config", "consumer-group-inspect",
            "consumer-group-detail", "index-inspect", "index-mapping", "detail-panels",
            "cloud-detail", "verify", "live-search", "console-link"));

    private final McpToolInvoker invoker;

    public McpResourceHandler(McpToolInvoker invoker) {
        this.invoker = invoker;
    }

    @SuppressWarnings("unchecked")
    public Object handleRead(McpPrincipal principal, String action, Map<String, Object> args) {
        if (!READ_ACTIONS.contains(action)) {
            throw McpException.actionUnsupported(McpToolRegistry.TOOL_RESOURCES, action);
        }
        if ("database-schema-diff".equals(action)) {
            return invokeDatabaseSchemaDiff(principal, args);
        }

        Map<String, Object> norm = new LinkedHashMap<String, Object>(args);
        String kw = McpArgumentValidator.keyword(args);
        if (kw != null) {
            norm.put("keyword", kw);
        }
        norm.remove("q");
        norm.remove("query");

        List<String> reqEnvs = McpArgumentValidator.strings(args, "environments");
        if (!reqEnvs.isEmpty() || "search".equals(action)) {
            List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(principal, reqEnvs);
            if (effectiveEnvs != null) {
                norm.put("environments", effectiveEnvs);
            }
        }
        String singleEnv = McpArgumentValidator.string(args, "environment");
        if (singleEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, singleEnv);
        }
        String leftEnv = McpArgumentValidator.string(args, "leftEnvironment");
        if (leftEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, leftEnv);
        }
        String rightEnv = McpArgumentValidator.string(args, "rightEnvironment");
        if (rightEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, rightEnv);
        }

        normalizeUpperList(norm, "productTypes");
        normalizeUpperList(norm, "resourceTypes");
        normalizeUpperList(norm, "locationHealth");

        boolean includeDdl = Boolean.TRUE.equals(args.get("includeDdl"));
        boolean includeClients = !Boolean.FALSE.equals(args.get("includeClients"));
        List<String> fields = Collections.emptyList();
        boolean compact = false;
        norm.remove("includeDdl");
        norm.remove("includeClients");
        if ("search".equals(action)) {
            fields = McpArgumentValidator.strings(args, "fields");
            compact = Boolean.TRUE.equals(args.get("compact"));
            norm.remove("compact");
            norm.remove("fields");
        }
        if ("cloud-detail".equals(action) && norm.containsKey("cloudOperation") && !norm.containsKey("operation")) {
            norm.put("operation", norm.remove("cloudOperation"));
        }

        // Critical-1 纵深守卫：单 resourceKey 读动作在调用方省略 environment 参数时，
        // 仍按 detail.locations 强校 Key 的 environments 作用域，杜绝 qa Key 跨环境读 prod 资源。
        String resourceKey = McpArgumentValidator.string(norm, "resourceKey");
        if (resourceKey != null) {
            enforceResourceKeyEnvironmentScope(principal, resourceKey, singleEnv);
        }

        Object raw = invoker.invokeDomainAction("infra_resources", action, principal, norm);
        raw = filterUnauthorizedLocations(principal, raw, singleEnv);
        if ("search".equals(action) && raw instanceof Map && (!fields.isEmpty() || compact)) {
            raw = projectSearchFields((Map<String, Object>) raw, fields, compact, invoker.getObjectMapper());
        }
        if ("table-metadata".equals(action) || "table-inspect".equals(action)) {
            return applyIncludeDdlProjection(raw, includeDdl);
        }
        if ("topic-health".equals(action) && raw instanceof Map) {
            return enrichTopicHealth(principal, (Map<String, Object>) raw, singleEnv, includeClients);
        }
        return raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> projectSearchFields(Map<String, Object> raw,
                                                            List<String> requested,
                                                            boolean compact,
                                                            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        Object recordsObj = raw.get("records");
        if (!(recordsObj instanceof List)) {
            return raw;
        }
        List<String> defaults = Arrays.asList("resourceKey", "resourceName", "logicalResourceName",
                "productType", "resourceType", "environments", "instanceCount", "catalogStatus", "lastSeenAt");
        Set<String> keep = new LinkedHashSet<String>(requested.isEmpty() ? defaults : requested);
        keep.add("resourceKey");
        List<Map<String, Object>> projected = new ArrayList<Map<String, Object>>();
        for (Object record : (List<?>) recordsObj) {
            if (record == null) {
                continue;
            }
            Map<String, Object> source = record instanceof Map
                    ? new LinkedHashMap<String, Object>((Map<String, Object>) record)
                    : objectMapper.convertValue(
                            record, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() { });
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            for (Map.Entry<String, Object> entry : source.entrySet()) {
                if (keep.contains(entry.getKey()) && entry.getValue() != null) {
                    row.put(entry.getKey(), entry.getValue());
                }
            }
            projected.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        out.put("records", projected);
        return out;
    }

    public Object handleRefreshWrite(McpPrincipal principal, String action, Map<String, Object> args) {
        boolean dryRun = Boolean.TRUE.equals(args.get("dryRun"));
        boolean confirm = Boolean.TRUE.equals(args.get("confirm"));
        if ("resource-refresh-single".equals(action)) {
            String resourceKey = McpArgumentValidator.string(args, "resourceKey");
            if (resourceKey != null) {
                enforceResourceKeyEnvironmentScope(
                        principal, resourceKey, McpArgumentValidator.string(args, "environment"));
            }
            McpScopeEnforcer.requireNonProdWrite(principal, McpArgumentValidator.string(args, "environment"),
                    null, confirm, "infra_ops_write.resource-refresh-single");
            return invoker.invokeDomainAction("infra_resources", "refresh-single", principal, args);
        }
        if ("resource-refresh-stale".equals(action)) {
            List<String> envs = McpScopeEnforcer.requireExplicitEnvironments(
                    principal, McpArgumentValidator.strings(args, "environments"),
                    "infra_ops_write.resource-refresh-stale");
            if (!dryRun) {
                if (envs.isEmpty()) {
                    McpScopeEnforcer.requireNonProdWrite(principal, null, null, confirm, "infra_ops_write.resource-refresh-stale");
                } else {
                    for (String env : envs) {
                        McpScopeEnforcer.requireNonProdWrite(principal, env, null, confirm, "infra_ops_write.resource-refresh-stale");
                    }
                }
            }
            Map<String, Object> legacyArgs = new LinkedHashMap<String, Object>(args);
            legacyArgs.put("environments", envs);
            return invoker.invokeDomainAction("infra_resources", "refresh-stale", principal, legacyArgs);
        }
        throw McpException.actionUnsupported(McpToolRegistry.TOOL_OPS_WRITE, action);
    }

    private void enforceResourceKeyEnvironmentScope(
            McpPrincipal principal, String resourceKey, String requestedEnvironment) {
        if (principal == null || resourceKey == null || resourceKey.trim().isEmpty()) {
            return;
        }
        List<String> allowedEnvs = McpResourceEnvironmentScope.queryEnvironments(
                principal, requestedEnvironment);
        if (allowedEnvs == null) {
            return;
        }
        InfrastructureResourceLocatorService locator = invoker.getResourceLocatorService();
        if (locator == null) {
            return;
        }
        InfrastructureResourceDetailVO detail;
        try {
            detail = locator.detail(
                    resourceKey,
                    new InfrastructureAccessScope(
                            principal.hasPermission("infra:resource-locator:view"),
                            principal.hasPermission("infra:config:view")),
                    allowedEnvs);
        } catch (io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException exception) {
            if (exception.getErrorCode()
                    == io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode.SOURCE_DISABLED) {
                throw McpScopeEnforcer.scopeForbidden(
                        "资源 " + resourceKey + " 不在当前 Key 授权环境内（allowedEnvironments=" + allowedEnvs + "）");
            }
            throw exception;
        }
        if (detail == null || detail.getLocations() == null || detail.getLocations().isEmpty()) {
            return;
        }
        boolean anyAllowed = false;
        for (InfrastructureResourceLocationVO loc : detail.getLocations()) {
            if (loc != null && McpScopeEnforcer.isEnvironmentAllowed(principal, loc.getEnvironment())) {
                anyAllowed = true;
                break;
            }
        }
        if (!anyAllowed) {
            throw McpScopeEnforcer.scopeForbidden(
                    "资源 " + resourceKey + " 不在当前 Key 授权环境内（allowedEnvironments=" + allowedEnvs + "）");
        }
    }

    @SuppressWarnings("unchecked")
    private Object filterUnauthorizedLocations(
            McpPrincipal principal, Object raw, String requestedEnvironment) {
        if (raw instanceof InfrastructureResourceDetailVO) {
            return McpResourceEnvironmentScope.filter(
                    principal, (InfrastructureResourceDetailVO) raw,
                    invoker.getActionServices().connectionService, requestedEnvironment);
        }
        if (principal == null || !(raw instanceof Map)) {
            return raw;
        }
        Set<String> allowedEnvs = McpScopeEnforcer.policyOf(principal).getEnvironments();
        boolean environmentScoped = (allowedEnvs != null && !allowedEnvs.isEmpty())
                || (requestedEnvironment != null && !requestedEnvironment.trim().isEmpty());
        if (!environmentScoped) {
            return raw;
        }
        Map<String, Object> map = new LinkedHashMap<String, Object>((Map<String, Object>) raw);
        filterLocationListField(principal, map, "locations", requestedEnvironment);
        filterLocationListField(principal, map, "locationCandidates", requestedEnvironment);
        filterConnectionFields(principal, map, requestedEnvironment);
        map.remove("downstreamServices");
        map.remove("services");
        Object detailObj = map.get("detail");
        if (detailObj instanceof Map) {
            Map<String, Object> detailCopy = new LinkedHashMap<String, Object>((Map<String, Object>) detailObj);
            filterLocationListField(principal, detailCopy, "locations", requestedEnvironment);
            filterConnectionFields(principal, detailCopy, requestedEnvironment);
            detailCopy.remove("downstreamServices");
            detailCopy.remove("services");
            map.put("detail", detailCopy);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private void filterLocationListField(
            McpPrincipal principal, Map<String, Object> container, String field, String requestedEnvironment) {
        Object listObj = container.get(field);
        if (!(listObj instanceof List)) {
            return;
        }
        List<Object> kept = new ArrayList<Object>();
        for (Object item : (List<?>) listObj) {
            if (item instanceof Map) {
                Map<String, Object> location = new LinkedHashMap<String, Object>((Map<String, Object>) item);
                Object rawEnvironment = location.get("environment");
                String environment = rawEnvironment == null ? null : String.valueOf(rawEnvironment);
                if (!locationEnvironmentAllowed(principal, environment, requestedEnvironment)) {
                    continue;
                }
                Object safeAttributes = location.get("safeAttributes");
                if (safeAttributes instanceof Map) {
                    Map<String, Object> attributes = new LinkedHashMap<String, Object>((Map<String, Object>) safeAttributes);
                    Object connectionId = attributes.get("connectionId");
                    if (connectionId != null && !McpResourceEnvironmentScope.isConnectionEnvironmentAllowed(
                            principal, invoker.getActionServices().connectionService,
                            String.valueOf(connectionId), requestedEnvironment)) {
                        attributes.remove("connectionId");
                    }
                    location.put("safeAttributes", attributes);
                }
                kept.add(location);
            } else if (item instanceof InfrastructureResourceLocationVO) {
                InfrastructureResourceLocationVO location = McpResourceEnvironmentScope.filterLocation(
                        principal, (InfrastructureResourceLocationVO) item,
                        invoker.getActionServices().connectionService, requestedEnvironment);
                if (location != null) {
                    kept.add(location);
                }
            }
        }
        container.put(field, kept);
    }

    @SuppressWarnings("unchecked")
    private void filterConnectionFields(
            McpPrincipal principal, Map<String, Object> container, String requestedEnvironment) {
        for (String field : Arrays.asList("connections", "relatedConnections")) {
            Object raw = container.get(field);
            if (!(raw instanceof List)) {
                continue;
            }
            List<Object> kept = new ArrayList<Object>();
            for (Object item : (List<?>) raw) {
                if (!(item instanceof Map)) {
                    continue;
                }
                Map<String, Object> connection = new LinkedHashMap<String, Object>((Map<String, Object>) item);
                Object rawId = connection.containsKey("connectionId")
                        ? connection.get("connectionId") : connection.get("id");
                if (rawId != null && McpResourceEnvironmentScope.isConnectionEnvironmentAllowed(
                        principal, invoker.getActionServices().connectionService,
                        String.valueOf(rawId), requestedEnvironment)) {
                    kept.add(connection);
                }
            }
            container.put(field, kept);
        }
        for (String field : Arrays.asList("upstreamConnections", "upstreamConnectionIds")) {
            Object raw = container.get(field);
            if (!(raw instanceof List)) {
                continue;
            }
            List<String> kept = new ArrayList<String>();
            for (Object item : (List<?>) raw) {
                if (item != null && McpResourceEnvironmentScope.isConnectionEnvironmentAllowed(
                        principal, invoker.getActionServices().connectionService,
                        String.valueOf(item), requestedEnvironment)) {
                    kept.add(String.valueOf(item));
                }
            }
            container.put(field, kept);
        }
    }

    private static boolean locationEnvironmentAllowed(
            McpPrincipal principal, String locationEnvironment, String requestedEnvironment) {
        if (!McpScopeEnforcer.isEnvironmentAllowed(principal, locationEnvironment)) {
            return false;
        }
        return requestedEnvironment == null || requestedEnvironment.trim().isEmpty()
                || (locationEnvironment != null
                && McpScopeEnforcer.normalizeEnv(locationEnvironment)
                        .equals(McpScopeEnforcer.normalizeEnv(requestedEnvironment)));
    }

    /**
     * 全新 AI 高 ROI 能力：{@code infra_resources.database-schema-diff}。
     * 一次对比某数据库在两个环境（如 qa vs uat）的表目录集合差异（仅左侧、仅右侧、共同表数与下钻建议）。
     */
    private Map<String, Object> invokeDatabaseSchemaDiff(McpPrincipal principal, Map<String, Object> args) {
        if (!principal.hasPermission("infra:resource-locator:view")) {
            throw McpException.forbidden("infra_resources.database-schema-diff 需要权限 infra:resource-locator:view");
        }
        InfrastructureResourceLocatorService locator = invoker.getResourceLocatorService();
        if (locator == null) {
            throw McpException.forbidden("资源目录服务未装配");
        }
        String databaseName = McpArgumentValidator.string(args, "databaseName");
        if (databaseName == null) {
            databaseName = McpArgumentValidator.string(args, "database");
        }
        if (databaseName == null) {
            throw McpException.invalidParams("参数 databaseName 必填");
        }
        String leftEnv = McpArgumentValidator.string(args, "leftEnvironment");
        String rightEnv = McpArgumentValidator.string(args, "rightEnvironment");
        if (leftEnv == null || rightEnv == null) {
            throw McpException.invalidParams("跨环境库结构对比必须同时提供 leftEnvironment 与 rightEnvironment");
        }
        String normLeft = McpScopeEnforcer.normalizeEnv(leftEnv);
        String normRight = McpScopeEnforcer.normalizeEnv(rightEnv);
        if (normLeft.equals(normRight)) {
            throw McpException.invalidParams("leftEnvironment 与 rightEnvironment 不能相同: " + normLeft);
        }
        McpScopeEnforcer.requireEnvironmentAllowed(principal, normLeft);
        McpScopeEnforcer.requireEnvironmentAllowed(principal, normRight);

        InfrastructureAccessScope accessScope = new InfrastructureAccessScope(
                true, principal.hasPermission("infra:resource-locator:config"));
        Set<String> leftTables = listTablesInEnv(locator, databaseName, normLeft, accessScope);
        Set<String> rightTables = listTablesInEnv(locator, databaseName, normRight, accessScope);

        List<String> onlyInLeft = new ArrayList<String>();
        List<String> onlyInRight = new ArrayList<String>();
        List<String> commonTables = new ArrayList<String>();
        for (String t : leftTables) {
            if (rightTables.contains(t)) {
                commonTables.add(t);
            } else {
                onlyInLeft.add(t);
            }
        }
        for (String t : rightTables) {
            if (!leftTables.contains(t)) {
                onlyInRight.add(t);
            }
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("databaseName", databaseName);
        out.put("leftEnvironment", normLeft);
        out.put("rightEnvironment", normRight);
        out.put("leftTableCount", Integer.valueOf(leftTables.size()));
        out.put("rightTableCount", Integer.valueOf(rightTables.size()));
        out.put("commonTableCount", Integer.valueOf(commonTables.size()));
        out.put("onlyInLeft", onlyInLeft);
        out.put("onlyInRight", onlyInRight);
        out.put("identical", Boolean.valueOf(onlyInLeft.isEmpty() && onlyInRight.isEmpty()));
        if (!commonTables.isEmpty()) {
            Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
            nextArgs.put("action", "table-schema-diff");
            nextArgs.put("tableName", commonTables.get(0));
            nextArgs.put("database", databaseName);
            nextArgs.put("leftEnvironment", normLeft);
            nextArgs.put("rightEnvironment", normRight);
            Map<String, Object> nextCall = new LinkedHashMap<String, Object>();
            nextCall.put("tool", McpToolRegistry.TOOL_RESOURCES);
            nextCall.put("arguments", nextArgs);
            out.put("nextCall", nextCall);
        }
        return out;
    }

    private static Set<String> listTablesInEnv(InfrastructureResourceLocatorService locator,
                                               String databaseName, String env,
                                               InfrastructureAccessScope scope) {
        InfrastructureResourceQuery q = new InfrastructureResourceQuery();
        q.setParentPath(databaseName);
        q.setResourceTypes(Collections.singletonList(InfrastructureResourceType.TABLE));
        q.setEnvironments(Collections.singletonList(env));
        q.setPageNum(1);
        q.setPageSize(200);
        PageResult<InfrastructureResourceGroupVO> page = locator.search(q, scope);
        Set<String> names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        if (page != null && page.getRecords() != null) {
            for (InfrastructureResourceGroupVO row : page.getRecords()) {
                if (row == null) {
                    continue;
                }
                String name = row.getLogicalResourceName() != null && !row.getLogicalResourceName().trim().isEmpty()
                        ? row.getLogicalResourceName().trim() : row.getResourceName();
                if (name != null && !name.trim().isEmpty()) {
                    names.add(name.trim());
                }
            }
        }
        return names;
    }

    @SuppressWarnings("unchecked")
    private Object applyIncludeDdlProjection(Object raw, boolean includeDdl) {
        if (includeDdl || raw == null) {
            return raw;
        }
        if (raw instanceof InfrastructureTableMetadataVO) {
            InfrastructureTableMetadataVO vo = (InfrastructureTableMetadataVO) raw;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("physicalResourceName", vo.getPhysicalResourceName());
            map.put("environment", vo.getEnvironment());
            map.put("providerType", vo.getProviderType() == null ? null : vo.getProviderType().name());
            map.put("instanceId", vo.getInstanceId());
            map.put("instanceName", vo.getInstanceName());
            map.put("parentPath", vo.getParentPath());
            map.put("tableComment", vo.getTableComment());
            map.put("columns", vo.getColumns());
            map.put("indexes", vo.getIndexes());
            map.put("estimatedRows", vo.getEstimatedRows());
            map.put("dataBytes", vo.getDataBytes());
            map.put("indexBytes", vo.getIndexBytes());
            map.put("totalBytes", vo.getTotalBytes());
            if (vo.getDdl() != null && !vo.getDdl().isEmpty()) {
                map.put("ddlOmitted", Boolean.TRUE);
                map.put("ddlBytes", Integer.valueOf(vo.getDdl().length()));
            }
            return map;
        }
        if (raw instanceof Map) {
            Map<String, Object> map = new LinkedHashMap<String, Object>((Map<String, Object>) raw);
            if (map.containsKey("ddl") && map.get("ddl") != null) {
                String ddlText = String.valueOf(map.remove("ddl"));
                map.put("ddlOmitted", Boolean.TRUE);
                map.put("ddlBytes", Integer.valueOf(ddlText.length()));
            }
            if (map.get("metadata") instanceof Map) {
                Map<String, Object> meta = new LinkedHashMap<String, Object>((Map<String, Object>) map.get("metadata"));
                if (meta.containsKey("ddl") && meta.get("ddl") != null) {
                    String ddlText = String.valueOf(meta.remove("ddl"));
                    meta.put("ddlOmitted", Boolean.TRUE);
                    meta.put("ddlBytes", Integer.valueOf(ddlText.length()));
                }
                map.put("metadata", meta);
            }
            return map;
        }
        return raw;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> enrichTopicHealth(McpPrincipal principal, Map<String, Object> raw,
                                                  String requestedEnv, boolean includeClients) {
        Map<String, Object> out = new LinkedHashMap<String, Object>(raw);
        out.put("includeClients", Boolean.valueOf(includeClients));

        // 1. 提取活跃消费者客户端 IP 摘要（当 includeClients=true）
        if (includeClients) {
            List<String> activeClientIps = new ArrayList<String>();
            Object groupsObj = out.get("consumerGroups");
            if (groupsObj instanceof List) {
                Set<String> seen = new LinkedHashSet<String>();
                for (Object gObj : (List<?>) groupsObj) {
                    if (gObj instanceof Map) {
                        Map<?, ?> gm = (Map<?, ?>) gObj;
                        for (String key : Arrays.asList("clientIp", "clientHost", "clientAddress", "host")) {
                            if (gm.get(key) != null && !String.valueOf(gm.get(key)).trim().isEmpty()) {
                                seen.add(String.valueOf(gm.get(key)).trim());
                            }
                        }
                        Object clients = gm.get("clients");
                        if (clients instanceof List) {
                            for (Object c : (List<?>) clients) {
                                if (c != null) {
                                    seen.add(String.valueOf(c));
                                }
                            }
                        }
                    }
                }
                activeClientIps.addAll(seen);
            }
            out.put("activeClientIps", activeClientIps);
        }

        // 2. 多位置候选（locationCandidates）与下一跳建议（nextCall）
        String resourceKey = out.get("resourceKey") == null ? null : String.valueOf(out.get("resourceKey"));
        InfrastructureResourceLocatorService locator = invoker.getResourceLocatorService();
        if (resourceKey != null && locator != null) {
            try {
                InfrastructureAccessScope scope = new InfrastructureAccessScope(
                        true, principal.hasPermission("infra:resource-locator:config"));
                InfrastructureResourceDetailVO detail = locator.detail(resourceKey, scope);
                if (detail != null && detail.getLocations() != null && detail.getLocations().size() > 1) {
                    List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
                    for (InfrastructureResourceLocationVO loc : detail.getLocations()) {
                        if (loc == null || !McpScopeEnforcer.isEnvironmentAllowed(principal, loc.getEnvironment())) {
                            continue;
                        }
                        Map<String, Object> cand = new LinkedHashMap<String, Object>();
                        cand.put("resourceKey", resourceKey);
                        cand.put("environment", loc.getEnvironment());
                        cand.put("instanceName", loc.getInstanceName());
                        cand.put("regionId", loc.getRegionId());
                        candidates.add(cand);
                    }
                    if (!candidates.isEmpty()) {
                        out.put("locationCandidates", candidates);
                        if (requestedEnv == null) {
                            Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
                            nextArgs.put("action", "topic-health");
                            nextArgs.put("resourceKey", resourceKey);
                            nextArgs.put("environment", candidates.get(0).get("environment"));
                            Map<String, Object> nextCall = new LinkedHashMap<String, Object>();
                            nextCall.put("tool", McpToolRegistry.TOOL_RESOURCES);
                            nextCall.put("arguments", nextArgs);
                            out.put("nextCall", nextCall);
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // 不因补充候选失败阻断主健康摘要
            }
        }
        return out;
    }

    private static void normalizeUpperList(Map<String, Object> args, String key) {
        List<String> values = McpArgumentValidator.strings(args, key);
        if (!values.isEmpty()) {
            List<String> upper = new ArrayList<String>(values.size());
            for (String v : values) {
                upper.add(v.toUpperCase(Locale.ROOT));
            }
            args.put(key, upper);
        }
    }
}

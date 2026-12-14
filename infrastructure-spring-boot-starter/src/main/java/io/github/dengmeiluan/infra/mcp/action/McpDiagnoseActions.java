package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpResourceEnvironmentScope;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.CONFIG_CENTER_VIEW;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.CONNECTION_VIEW;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.RESOURCE_VIEW;

/**
 * One-hop, read-only, permission-filtered AI-Agent diagnostic engine for {@code infra_diagnose}.
 *
 * <p>Aggregates topology, connections, configurations, resources, and scan freshness in a single call
 * while strictly enforcing fail-closed permissions, credential policy redaction, environment/namespace
 * scope pushdown, and Draft 2020-12 null-free response contracts.</p>
 */
public final class McpDiagnoseActions {

    private static final Set<String> ALLOWED_ARGS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "action", "serviceId", "resourceKey", "connectionId", "environment", "depth")));
    private static final Set<String> ALLOWED_DEPTHS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("summary", "standard", "deep")));
    private static final long STALE_VERIFY_SECONDS = 24L * 3600L;

    private final McpActionServices services;
    private final McpConnectionSupportActions connectionSupport;
    private final McpResourceActions resourceActions;

    public McpDiagnoseActions(McpActionServices services,
                              McpConnectionSupportActions connectionSupport,
                              McpResourceActions resourceActions) {
        this.services = services;
        this.connectionSupport = connectionSupport;
        this.resourceActions = resourceActions;
    }

    public McpDiagnoseResponse.Data invoke(McpPrincipal principal, String action, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Collections.<String, Object>emptyMap() : arguments;
        validateArguments(action, args);

        String environment = McpArgumentValidator.string(args, "environment");
        if (environment != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, environment);
        }
        String depth = McpArgumentValidator.string(args, "depth");
        String effectiveDepth = depth == null ? "standard" : depth.toLowerCase(Locale.ROOT);
        if (!ALLOWED_DEPTHS.contains(effectiveDepth)) {
            throw McpException.invalidParams("depth 仅支持 summary | standard | deep，实际收到: " + depth);
        }

        if ("service".equals(action)) {
            String serviceId = McpArgumentValidator.string(args, "serviceId");
            if (serviceId == null) {
                throw McpException.invalidParams("action=service 时参数 serviceId 必填");
            }
            return diagnoseService(principal, serviceId, environment, effectiveDepth);
        }
        if ("resource".equals(action)) {
            String resourceKey = McpArgumentValidator.string(args, "resourceKey");
            if (resourceKey == null) {
                throw McpException.invalidParams("action=resource 时参数 resourceKey 必填");
            }
            return diagnoseResource(principal, resourceKey, environment, effectiveDepth);
        }
        if ("connection".equals(action)) {
            String connectionId = McpArgumentValidator.string(args, "connectionId");
            if (connectionId == null) {
                throw McpException.invalidParams("action=connection 时参数 connectionId 必填");
            }
            return diagnoseConnection(principal, connectionId, environment, effectiveDepth);
        }
        throw McpException.actionUnsupported(McpToolRegistry.TOOL_DIAGNOSE, action);
    }

    private static void validateArguments(String action, Map<String, Object> args) {
        for (String key : args.keySet()) {
            if (!ALLOWED_ARGS.contains(key)) {
                throw McpException.invalidParams(
                        "infra_diagnose." + action + " 不支持参数 \"" + key + "\"");
            }
        }
    }

    private McpDiagnoseResponse.Data diagnoseService(McpPrincipal principal,
                                                     String serviceId,
                                                     String environment,
                                                     String depth) {
        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);
        if (!canViewConn && !canViewCfg) {
            throw McpException.forbidden(
                    "infra_diagnose.service 需要 infra:connection:view 或 infra:config:view 权限");
        }

        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Configuration> configs = new ArrayList<McpDiagnoseResponse.Configuration>();
        List<McpDiagnoseResponse.Connection> connections = new ArrayList<McpDiagnoseResponse.Connection>();
        List<McpDiagnoseResponse.Resource> resources = new ArrayList<McpDiagnoseResponse.Resource>();
        List<McpDiagnoseResponse.ScanState> scans = new ArrayList<McpDiagnoseResponse.ScanState>();
        List<String> recommendations = new ArrayList<String>();

        boolean complete = true;
        boolean truncated = false;
        int limit = "summary".equals(depth) ? 10 : ("deep".equals(depth) ? 50 : 25);

        List<String> envs = McpScopeEnforcer.intersectEnvironments(
                principal, environment == null ? null : Collections.singletonList(environment));
        List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);

        InfrastructureTopologyQueryService topo = services.topologyQueryService;
        if (topo == null) {
            complete = false;
            findings.add(new McpDiagnoseResponse.Finding(
                    "TOPOLOGY_UNAVAILABLE", "INFO",
                    "PG 依赖拓扑图服务未装配，无法直接反查服务全栈依赖"));
            recommendations.add("确认 Infra PG 数据源与拓扑索引已启用，或改用 infra_search 按服务名检索");
        } else {
            Map<String, Object> raw = topo.appDependencies(serviceId, envs, namespaces);
            if (canViewCfg) {
                Object rawCfgs = raw == null ? null : raw.get("configs");
                if (rawCfgs instanceof List) {
                    List<?> list = (List<?>) rawCfgs;
                    if (list.size() > limit) {
                        truncated = true;
                    }
                    for (int i = 0; i < Math.min(list.size(), limit); i++) {
                        McpDiagnoseResponse.Configuration cfg = toConfiguration(list.get(i));
                        if (cfg != null) {
                            configs.add(cfg);
                        }
                    }
                }
            } else {
                complete = false;
                findings.add(new McpDiagnoseResponse.Finding(
                        "CONFIG_PERMISSION_OMITTED", "INFO",
                        "当前密钥缺少 infra:config:view，已按 fail-closed 省略配置清单"));
            }

            if (canViewConn) {
                Object rawConns = raw == null ? null : raw.get("connections");
                if (rawConns instanceof List) {
                    List<?> list = (List<?>) rawConns;
                    if (list.size() > limit) {
                        truncated = true;
                    }
                    for (int i = 0; i < Math.min(list.size(), limit); i++) {
                        McpDiagnoseResponse.Connection conn = toConnectionFromMap(principal, list.get(i));
                        if (conn != null) {
                            connections.add(conn);
                        }
                    }
                }
            } else {
                complete = false;
                findings.add(new McpDiagnoseResponse.Finding(
                        "CONNECTION_PERMISSION_OMITTED", "INFO",
                        "当前密钥缺少 infra:connection:view，已按 fail-closed 省略关联连接"));
            }

            if (canViewRes && !"summary".equals(depth)) {
                Object rawRes = raw == null ? null : raw.get("resources");
                if (rawRes instanceof List) {
                    List<?> list = (List<?>) rawRes;
                    if (list.size() > limit) {
                        truncated = true;
                    }
                    for (int i = 0; i < Math.min(list.size(), limit); i++) {
                        McpDiagnoseResponse.Resource res = toResourceFromMap(list.get(i));
                        if (res != null) {
                            resources.add(res);
                        }
                    }
                }
            } else if (!canViewRes) {
                complete = false;
            }
        }

        if (connections.isEmpty() && configs.isEmpty()) {
            findings.add(new McpDiagnoseResponse.Finding(
                    "SERVICE_NO_TOPOLOGY_HITS", "INFO",
                    "未在当前权限与环境范围内找到服务 " + serviceId + " 的配置或连接依赖"));
            recommendations.add("确认 serviceId 与实际 Nacos 应用/配置名一致，或放宽 environment 筛选");
        }

        String state = evaluateConnectionsAndFindings(connections, findings, recommendations);
        McpDiagnoseResponse.NextCall nextCall = pickServiceNextCall(serviceId, environment, connections, configs, canViewConn, canViewCfg);
        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                state, complete, truncated, depth,
                configs.size(), connections.size(),
                canViewRes ? Integer.valueOf(resources.size()) : null);
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                configs, connections, resources, Collections.singletonList(serviceId), scans);
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("service", serviceId, environment),
                health, findings, deps, recommendations, nextCall);
    }

    private McpDiagnoseResponse.Data diagnoseResource(McpPrincipal principal,
                                                      String resourceKey,
                                                      String environment,
                                                      String depth) {
        if (!principal.hasPermission(RESOURCE_VIEW)) {
            throw McpException.forbidden("infra_diagnose.resource 需要 infra:resource-locator:view 权限");
        }
        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);

        InfrastructureResourceDetailVO detail = (InfrastructureResourceDetailVO)
                resourceActions.translateCatalogException(resourceKey, () ->
                        resourceActions.resourceDetail(principal, resourceKey, environment));
        detail = McpResourceEnvironmentScope.filter(
                principal, detail, services.connectionService, environment);
        if (detail == null || detail.getResource() == null) {
            throw McpException.invalidParams("resourceKey=\"" + resourceKey + "\" 不存在或不在当前密钥可见范围内");
        }

        InfrastructureResourceGroupVO group = detail.getResource();
        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Connection> connections = new ArrayList<McpDiagnoseResponse.Connection>();
        List<McpDiagnoseResponse.ScanState> scans = new ArrayList<McpDiagnoseResponse.ScanState>();
        List<String> recommendations = new ArrayList<String>();
        boolean complete = true;

        List<McpDiagnoseResponse.Location> locations = new ArrayList<McpDiagnoseResponse.Location>();
        List<String> upstreamConnIds = new ArrayList<String>();
        Set<String> sourceKeys = new LinkedHashSet<String>();
        if (detail.getLocations() != null) {
            for (InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc == null) {
                    continue;
                }
                if (environment != null && loc.getEnvironment() != null
                        && !environment.equalsIgnoreCase(loc.getEnvironment())) {
                    continue;
                }
                Map<String, String> attrs = loc.getSafeAttributes();
                String locConnId = attrs == null ? null : attrs.get("connectionId");
                String locSourceKey = attrs == null ? null : attrs.get("sourceKey");
                locations.add(new McpDiagnoseResponse.Location(
                        loc.getProviderType() == null ? null : loc.getProviderType().name(),
                        loc.getProductType() == null ? null : loc.getProductType().name(),
                        loc.getEnvironment(),
                        loc.getInstanceName(),
                        loc.getParentPath(),
                        locConnId));
                if (locConnId != null && !locConnId.isEmpty() && !upstreamConnIds.contains(locConnId)) {
                    upstreamConnIds.add(locConnId);
                }
                if (locSourceKey != null && !locSourceKey.isEmpty()) {
                    sourceKeys.add(locSourceKey);
                }
            }
        }

        if (canViewConn && detail.getRelatedConnections() != null) {
            McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
            for (InfrastructureRelatedConnectionVO ref : detail.getRelatedConnections()) {
                if (ref == null || ref.getId() == null || ref.getId().isEmpty()) {
                    continue;
                }
                if (!upstreamConnIds.contains(ref.getId())) {
                    upstreamConnIds.add(ref.getId());
                }
                if (services.connectionService != null) {
                    try {
                        InfrastructureConnectionVO rawConn = services.connectionService.findById(ref.getId());
                        if (rawConn != null) {
                            if (environment != null && rawConn.getEnvironment() != null
                                    && !environment.equalsIgnoreCase(rawConn.getEnvironment())) {
                                continue;
                            }
                            InfrastructureConnectionVO redacted = policy.applyTo(
                                    rawConn, McpToolRegistry.TOOL_DIAGNOSE, "resource");
                            connections.add(toConnection(redacted));
                        }
                    } catch (RuntimeException ignored) {
                        // 单条连接不可读时保留上游 ID，不阻断资源诊断
                    }
                }
            }
        } else if (!canViewConn) {
            complete = false;
            findings.add(new McpDiagnoseResponse.Finding(
                    "CONNECTION_PERMISSION_OMITTED", "INFO",
                    "当前密钥缺少 infra:connection:view，已按 fail-closed 省略上游连接详情"));
        }

        if (!"summary".equals(depth) && !sourceKeys.isEmpty()) {
            collectScanStates(principal, sourceKeys, scans, findings);
        }

        if (group.getStructureStatus() != null && !"CONSISTENT".equalsIgnoreCase(group.getStructureStatus().name())) {
            findings.add(new McpDiagnoseResponse.Finding(
                    "RESOURCE_STRUCTURE_" + group.getStructureStatus().name(), "WARNING",
                    "逻辑资源结构状态为 " + group.getStructureStatus().name()));
            recommendations.add("使用 infra_resources.table-schema-diff 或 detail-panels 检查跨环境/实例结构差异");
        }
        if (locations.isEmpty()) {
            findings.add(new McpDiagnoseResponse.Finding(
                    "RESOURCE_NO_MATCHING_LOCATIONS", "WARNING",
                    "在指定过滤条件下未命中物理位置"));
        }

        McpDiagnoseResponse.Resource resRecord = new McpDiagnoseResponse.Resource(
                resourceKey,
                group.getLogicalResourceName(),
                environment != null ? environment : McpTopicAndConsumerInspectActions.firstEnvironmentOf(detail),
                !locations.isEmpty() ? "ACTIVE" : "EMPTY",
                group.getStructureStatus() == null ? null : group.getStructureStatus().name(),
                Integer.valueOf(locations.size()),
                locations,
                upstreamConnIds);

        String state = evaluateConnectionsAndFindings(connections, findings, recommendations);
        Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
        nextArgs.put("action", "detail-panels");
        nextArgs.put("resourceKey", resourceKey);
        if (environment != null) {
            nextArgs.put("environment", environment);
        }
        McpDiagnoseResponse.NextCall nextCall = new McpDiagnoseResponse.NextCall(
                McpToolRegistry.TOOL_RESOURCES, nextArgs, "查看该资源的实时详情面板与结构定义");

        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                state, complete, false, depth,
                0, connections.size(), Integer.valueOf(1));
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                Collections.<McpDiagnoseResponse.Configuration>emptyList(),
                connections,
                Collections.singletonList(resRecord),
                Collections.<String>emptyList(),
                scans);
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("resource", resourceKey, environment),
                health, findings, deps, recommendations, nextCall);
    }

    private McpDiagnoseResponse.Data diagnoseConnection(McpPrincipal principal,
                                                        String connectionId,
                                                        String environment,
                                                        String depth) {
        if (!principal.hasPermission(CONNECTION_VIEW)) {
            throw McpException.forbidden("infra_diagnose.connection 需要 infra:connection:view 权限");
        }
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);

        InfrastructureConnectionVO row = connectionSupport.findConnectionRow(principal, connectionId);
        if (environment != null && row.getEnvironment() != null
                && !environment.equalsIgnoreCase(row.getEnvironment())) {
            throw McpException.invalidParams(
                    "连接 " + connectionId + " 属于环境 " + row.getEnvironment() + "，与筛选 environment=" + environment + " 不一致");
        }
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        InfrastructureConnectionVO redacted = policy.applyTo(row, McpToolRegistry.TOOL_DIAGNOSE, "connection");

        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Configuration> configs = new ArrayList<McpDiagnoseResponse.Configuration>();
        List<McpDiagnoseResponse.Resource> resources = new ArrayList<McpDiagnoseResponse.Resource>();
        List<String> impactedServices = new ArrayList<String>();
        List<McpDiagnoseResponse.ScanState> scans = new ArrayList<McpDiagnoseResponse.ScanState>();
        List<String> recommendations = new ArrayList<String>();
        boolean complete = true;
        boolean truncated = false;
        int limit = "summary".equals(depth) ? 10 : ("deep".equals(depth) ? 50 : 25);

        McpDiagnoseResponse.Connection connRecord = toConnection(redacted);
        List<McpDiagnoseResponse.Connection> connections = Collections.singletonList(connRecord);

        InfrastructureTopologyQueryService topo = services.topologyQueryService;
        if (topo != null) {
            List<String> envs = McpScopeEnforcer.intersectEnvironments(
                    principal, environment == null ? null : Collections.singletonList(environment));
            List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);
            Map<String, Object> impact = topo.connectionReverseImpact(connectionId, envs, namespaces);
            if (canViewCfg && impact != null) {
                addConfigsFromImpact(impact.get("definingConfigs"), configs, limit);
                addConfigsFromImpact(impact.get("referencingConfigs"), configs, limit);
            } else if (!canViewCfg) {
                complete = false;
                findings.add(new McpDiagnoseResponse.Finding(
                        "CONFIG_PERMISSION_OMITTED", "INFO",
                        "当前密钥缺少 infra:config:view，已按 fail-closed 省略关联配置"));
            }
            if (impact != null && impact.get("impactedApps") instanceof List) {
                for (Object app : (List<?>) impact.get("impactedApps")) {
                    if (app != null && !String.valueOf(app).isEmpty()) {
                        impactedServices.add(String.valueOf(app));
                    }
                }
            }
            if (canViewRes && impact != null && impact.get("resources") instanceof List && !"summary".equals(depth)) {
                List<?> rawRes = (List<?>) impact.get("resources");
                if (rawRes.size() > limit) {
                    truncated = true;
                }
                for (int i = 0; i < Math.min(rawRes.size(), limit); i++) {
                    McpDiagnoseResponse.Resource r = toResourceFromMap(rawRes.get(i));
                    if (r != null) {
                        resources.add(r);
                    }
                }
            }
        } else {
            complete = false;
        }

        if (canViewRes && services.scanFreshnessService != null) {
            try {
                io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO page =
                        connectionSupport.findConnectionPage(principal, connectionId);
                String snapshotVersion = page == null ? null : page.getSnapshotVersion();
                Map<String, Map<String, Object>> map = services.scanFreshnessService.freshnessByConnectionId(
                        snapshotVersion, Collections.singletonList(connectionId), true);
                Map<String, Object> fresh = map == null ? null : map.get(connectionId);
                if (fresh != null) {
                    String scanStatus = strVal(fresh.get("status"));
                    if (scanStatus == null) {
                        scanStatus = "UNKNOWN";
                    }
                    String errCode = strVal(fresh.get("errorCode"));
                    int resCount = fresh.get("resourceCount") instanceof Number
                            ? ((Number) fresh.get("resourceCount")).intValue() : 0;
                    scans.add(new McpDiagnoseResponse.ScanState(
                            connectionId,
                            scanStatus,
                            instantVal(fresh.get("lastAttemptAt")),
                            instantVal(fresh.get("lastSuccessAt")),
                            errCode,
                            resCount));
                    if ("FAILED".equalsIgnoreCase(scanStatus)) {
                        findings.add(new McpDiagnoseResponse.Finding(
                                "CONNECTION_SCAN_FAILED", "WARNING",
                                "该连接最近一次元数据扫描失败" + (errCode != null ? "（" + errCode + "）" : "")));
                        recommendations.add("使用 infra_connections.verify 验证连通性后再定向刷新元数据");
                    }
                }
            } catch (RuntimeException ignored) {
                // 扫描新鲜度作为增强证据，失败不阻断诊断
            }
        }

        String state = evaluateConnectionsAndFindings(connections, findings, recommendations);
        Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
        nextArgs.put("action", "verify");
        nextArgs.put("connectionId", connectionId);
        McpDiagnoseResponse.NextCall nextCall = new McpDiagnoseResponse.NextCall(
                McpToolRegistry.TOOL_CONNECTIONS, nextArgs, "执行单连接实时只读连通性探活");

        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                state, complete, truncated, depth,
                configs.size(), connections.size(),
                canViewRes ? Integer.valueOf(resources.size()) : null);
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                configs, connections, resources, impactedServices, scans);
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("connection", connectionId,
                        environment != null ? environment : redacted.getEnvironment()),
                health, findings, deps, recommendations, nextCall);
    }

    private void collectScanStates(McpPrincipal principal,
                                   Set<String> sourceKeys,
                                   List<McpDiagnoseResponse.ScanState> scans,
                                   List<McpDiagnoseResponse.Finding> findings) {
        try {
            List<InfrastructureSourceDescriptorVO> allSources =
                    resourceActions.resourceSources(Collections.<String, Object>emptyMap(),
                            resourceActions.resourceScope(principal));
            if (allSources == null) {
                return;
            }
            for (InfrastructureSourceDescriptorVO src : allSources) {
                if (src == null || src.getSourceId() == null || !sourceKeys.contains(src.getSourceId())) {
                    continue;
                }
                String status = src.getScanStatus() == null ? "UNKNOWN" : src.getScanStatus();
                scans.add(new McpDiagnoseResponse.ScanState(
                        src.getSourceId(),
                        status,
                        instantVal(src.getLastAttemptAt()),
                        instantVal(src.getLastSuccessAt()),
                        src.getErrorCode(),
                        src.getResourceCount() == null ? 0 : src.getResourceCount().intValue()));
                if ("FAILED".equalsIgnoreCase(status)) {
                    findings.add(new McpDiagnoseResponse.Finding(
                            "SOURCE_SCAN_FAILED", "WARNING",
                            "来源 " + src.getSourceId() + " 最近扫描失败"));
                }
            }
        } catch (RuntimeException ignored) {
            // 扫描状态为增强证据，失败不阻断核心诊断
        }
    }

    private static void addConfigsFromImpact(Object rawList,
                                             List<McpDiagnoseResponse.Configuration> out,
                                             int limit) {
        if (!(rawList instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawList) {
            if (out.size() >= limit) {
                return;
            }
            McpDiagnoseResponse.Configuration cfg = toConfiguration(item);
            if (cfg != null) {
                out.add(cfg);
            }
        }
    }

    private static String evaluateConnectionsAndFindings(List<McpDiagnoseResponse.Connection> connections,
                                                         List<McpDiagnoseResponse.Finding> findings,
                                                         List<String> recommendations) {
        boolean anyUnhealthy = false;
        boolean anyDegraded = false;
        for (McpDiagnoseResponse.Connection conn : connections) {
            String h = conn.health() == null ? "" : conn.health().toUpperCase(Locale.ROOT);
            String c = conn.connectivityStatus() == null ? "" : conn.connectivityStatus().toUpperCase(Locale.ROOT);
            if ("UNREACHABLE".equals(c) || "FAILED".equals(c) || "UNHEALTHY".equals(h) || "ERROR".equals(h)) {
                anyUnhealthy = true;
                findings.add(new McpDiagnoseResponse.Finding(
                        "CONNECTION_UNHEALTHY", "CRITICAL",
                        "连接 " + conn.connectionId() + " 健康态异常（health=" + conn.health() + ", connectivity=" + conn.connectivityStatus() + "）"));
            } else if ("DEGRADED".equals(h) || "WARNING".equals(h) || conn.stale()) {
                anyDegraded = true;
                if (conn.stale()) {
                    findings.add(new McpDiagnoseResponse.Finding(
                            "CONNECTION_VERIFY_STALE", "WARNING",
                            "连接 " + conn.connectionId() + " 超过 24 小时未探活"));
                }
            }
        }
        for (McpDiagnoseResponse.Finding f : findings) {
            if ("CRITICAL".equals(f.severity())) {
                anyUnhealthy = true;
            } else if ("WARNING".equals(f.severity())) {
                anyDegraded = true;
            }
        }
        if (anyUnhealthy) {
            recommendations.add("优先对异常连接调用 infra_connections.verify 确认实时连通性并排查凭据/网络策略");
            return "UNHEALTHY";
        }
        if (anyDegraded) {
            return "DEGRADED";
        }
        return connections.isEmpty() && findings.isEmpty() ? "UNKNOWN" : "HEALTHY";
    }

    private static McpDiagnoseResponse.NextCall pickServiceNextCall(String serviceId,
                                                                    String environment,
                                                                    List<McpDiagnoseResponse.Connection> connections,
                                                                    List<McpDiagnoseResponse.Configuration> configs,
                                                                    boolean canViewConn,
                                                                    boolean canViewCfg) {
        for (McpDiagnoseResponse.Connection conn : connections) {
            String h = conn.health() == null ? "" : conn.health().toUpperCase(Locale.ROOT);
            if (canViewConn && ("UNHEALTHY".equals(h) || "ERROR".equals(h) || conn.stale())) {
                Map<String, Object> args = new LinkedHashMap<String, Object>();
                args.put("action", "verify");
                args.put("connectionId", conn.connectionId());
                return new McpDiagnoseResponse.NextCall(
                        McpToolRegistry.TOOL_CONNECTIONS, args, "优先探活异常或过期连接 " + conn.connectionId());
            }
        }
        if (canViewCfg && !configs.isEmpty()) {
            McpDiagnoseResponse.Configuration first = configs.get(0);
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("action", "get-config");
            args.put("namespaceId", first.namespaceId());
            args.put("group", first.group());
            args.put("dataId", first.dataId());
            return new McpDiagnoseResponse.NextCall(
                    McpToolRegistry.TOOL_CONFIGS, args, "查看服务主配置内容（脱敏保护）");
        }
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("action", "search");
        args.put("keyword", serviceId);
        if (environment != null) {
            args.put("environments", Collections.singletonList(environment));
        }
        return new McpDiagnoseResponse.NextCall(
                McpToolRegistry.TOOL_SEARCH, args, "扩大范围检索与服务相关的连接、配置与资源");
    }

    private static McpDiagnoseResponse.Connection toConnection(InfrastructureConnectionVO vo) {
        Instant verifiedAt = vo.getLastVerifiedAt();
        boolean stale = verifiedAt == null
                || Instant.now().getEpochSecond() - verifiedAt.getEpochSecond() > STALE_VERIFY_SECONDS;
        return new McpDiagnoseResponse.Connection(
                vo.getConnectionId() == null ? "" : vo.getConnectionId(),
                vo.getProductType(),
                vo.getEnvironment(),
                vo.getHealthState(),
                vo.getConnectivityStatus(),
                vo.getParseStatus(),
                vo.getLatencyMs(),
                verifiedAt,
                stale,
                vo.getEndpointSummary(),
                vo.getWarning());
    }

    private static McpDiagnoseResponse.Connection toConnectionFromMap(McpPrincipal principal, Object raw) {
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<?, ?> m = (Map<?, ?>) raw;
        String connId = strVal(m.get("connectionId"));
        if (connId == null || connId.isEmpty()) {
            return null;
        }
        InfrastructureConnectionVO probe = InfrastructureConnectionVO.builder()
                .connectionId(connId)
                .productType(strVal(m.get("productType")))
                .environment(strVal(m.get("environment")))
                .healthState(strVal(m.get("healthState")))
                .connectivityStatus(strVal(m.get("connectivityStatus")))
                .parseStatus(strVal(m.get("parseStatus")))
                .endpointSummary(strVal(m.get("endpointSummary")))
                .build();
        InfrastructureConnectionVO redacted = McpScopeEnforcer.policyOf(principal)
                .applyTo(probe, McpToolRegistry.TOOL_DIAGNOSE, "service");
        Instant verifiedAt = instantVal(m.get("lastVerifiedAt"));
        boolean stale = verifiedAt == null
                || Instant.now().getEpochSecond() - verifiedAt.getEpochSecond() > STALE_VERIFY_SECONDS;
        return new McpDiagnoseResponse.Connection(
                connId,
                redacted.getProductType(),
                redacted.getEnvironment(),
                redacted.getHealthState(),
                redacted.getConnectivityStatus(),
                redacted.getParseStatus(),
                longVal(m.get("latencyMs")),
                verifiedAt,
                stale,
                redacted.getEndpointSummary(),
                strVal(m.get("warning")));
    }

    private static McpDiagnoseResponse.Configuration toConfiguration(Object raw) {
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<?, ?> m = (Map<?, ?>) raw;
        String ns = strVal(m.get("namespaceId"));
        String grp = strVal(m.get("group"));
        String dataId = strVal(m.get("dataId"));
        if (ns == null || dataId == null) {
            return null;
        }
        Instant syncedAt = instantVal(m.get("lastSyncedAt"));
        Long ageSec = syncedAt == null ? null
                : Long.valueOf(Math.max(0L, Instant.now().getEpochSecond() - syncedAt.getEpochSecond()));
        return new McpDiagnoseResponse.Configuration(
                ns,
                grp == null ? "DEFAULT_GROUP" : grp,
                dataId,
                strVal(m.get("environment")),
                m.get("hasSecrets") instanceof Boolean ? (Boolean) m.get("hasSecrets") : null,
                strVal(m.get("md5")),
                syncedAt,
                ageSec);
    }

    private static McpDiagnoseResponse.Resource toResourceFromMap(Object raw) {
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<?, ?> m = (Map<?, ?>) raw;
        String key = strVal(m.get("resourceKey"));
        if (key == null || key.isEmpty()) {
            return null;
        }
        return new McpDiagnoseResponse.Resource(
                key,
                strVal(m.get("logicalResourceName") != null ? m.get("logicalResourceName") : m.get("name")),
                strVal(m.get("environment")),
                strVal(m.get("status")),
                strVal(m.get("structureStatus")),
                m.get("physicalMemberCount") instanceof Number
                        ? Integer.valueOf(((Number) m.get("physicalMemberCount")).intValue()) : null,
                Collections.<McpDiagnoseResponse.Location>emptyList(),
                Collections.<String>emptyList());
    }

    private static String strVal(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static Long longVal(Object v) {
        return v instanceof Number ? Long.valueOf(((Number) v).longValue()) : null;
    }

    private static Instant instantVal(Object v) {
        if (v instanceof Instant) {
            return (Instant) v;
        }
        if (v instanceof java.time.OffsetDateTime) {
            return ((java.time.OffsetDateTime) v).toInstant();
        }
        if (v instanceof String) {
            try {
                return Instant.parse((String) v);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }
}

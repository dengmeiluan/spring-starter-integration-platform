package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpCallContext;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpResourceEnvironmentScope;
import io.github.dengmeiluan.infra.mcp.McpScopeEnforcer;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;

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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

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
                    "action", "serviceId", "resourceKey", "connectionId", "target", "name", "host",
                    "query", "clue", "leftEnvironment", "rightEnvironment", "environment", "depth")));
    private static final Set<String> ALLOWED_DEPTHS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList("summary", "standard", "deep")));
    private static final long STALE_VERIFY_SECONDS = 24L * 3600L;
    private static final int MAX_DIAGNOSTIC_READS = 32;
    private static final ExecutorService READ_EXECUTOR =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("infra-mcp-diagnose-", 0).factory());
    private static final Semaphore READ_PERMITS = new Semaphore(MAX_DIAGNOSTIC_READS);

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
            String serviceId = first(args, "serviceId", "target", "name");
            if (serviceId == null) {
                throw McpException.invalidParams("action=service 时参数 serviceId 必填");
            }
            return diagnoseService(principal, serviceId, environment, effectiveDepth);
        }
        if ("resource".equals(action)) {
            if (!principal.hasPermission(RESOURCE_VIEW)) {
                throw McpException.forbidden("infra_diagnose.resource 需要 infra:resource-locator:view 权限");
            }
            String resourceKey = first(args, "resourceKey", "target", "name");
            if (resourceKey == null) {
                throw McpException.invalidParams("action=resource 时参数 resourceKey 必填");
            }
            Resolution resolution = resolveResource(principal, resourceKey, environment);
            if (resolution.ambiguous) {
                return resolutionData("resource", resourceKey, environment, resolution.candidates,
                        "AMBIGUOUS", "resourceKey 有多个授权候选，请选择一个 resourceKey");
            }
            if (resolution.target == null) {
                return resolutionData("resource", resourceKey, environment, resolution.candidates,
                        "NOT_FOUND", "未找到授权资源，请放宽 environment 或调用 infra_search");
            }
            return withResolution(diagnoseResource(principal, resolution.target, resolution.detail, environment, effectiveDepth),
                    resourceKey, resolution.target);
        }
        if ("connection".equals(action)) {
            if (!principal.hasPermission(CONNECTION_VIEW)) {
                throw McpException.forbidden("infra_diagnose.connection 需要 infra:connection:view 权限");
            }
            String connectionId = first(args, "connectionId", "target", "host");
            if (connectionId == null) {
                throw McpException.invalidParams("action=connection 时参数 connectionId 必填");
            }
            Resolution resolution = resolveConnection(principal, connectionId, environment);
            if (resolution.ambiguous) {
                return resolutionData("connection", connectionId, environment, resolution.candidates,
                        "AMBIGUOUS", "connectionId 有多个授权候选，请选择一个 connectionId");
            }
            if (resolution.target == null) {
                return resolutionData("connection", connectionId, environment, resolution.candidates,
                        "NOT_FOUND", "未找到授权连接，请放宽 environment 或调用 infra_search");
            }
            return withResolution(diagnoseConnection(principal, resolution.target, resolution.connection, environment, effectiveDepth),
                    connectionId, resolution.target);
        }
        if ("triage".equals(action)) {
            return triage(principal, first(args, "query", "clue", "target"), environment, effectiveDepth);
        }
        if ("env-diff".equals(action)) {
            return envDiff(principal, first(args, "target", "serviceId", "resourceKey", "connectionId"),
                    McpArgumentValidator.string(args, "leftEnvironment"),
                    McpArgumentValidator.string(args, "rightEnvironment"), effectiveDepth);
        }
        if ("blast-radius".equals(action)) {
            return blastRadius(principal, first(args, "target", "connectionId", "resourceKey", "serviceId"),
                    environment, effectiveDepth);
        }
        throw McpException.actionUnsupported(McpToolRegistry.TOOL_DIAGNOSE, action);
    }

    private static void validateArguments(String action, Map<String, Object> args) {
        for (String key : args.keySet()) {
            if (!ALLOWED_ARGS.contains(key)) {
                String suggestion = McpActionArguments.didYouMean(key, ALLOWED_ARGS);
                throw McpException.invalidParams(
                        "infra_diagnose." + action + " 不支持参数 \"" + key + "\""
                                + (suggestion == null ? "" : "；didYouMean=" + suggestion));
            }
        }
    }

    private static String first(Map<String, Object> args, String... keys) {
        for (String key : keys) {
            String value = McpArgumentValidator.string(args, key);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return null;
    }

    private static boolean isEnvironmentWithinScope(McpPrincipal principal, String env) {
        return McpScopeEnforcer.isEnvironmentAllowed(principal, env);
    }

    private static List<?> affectedAppsOf(Map<String, Object> impact) {
        if (impact == null) {
            return Collections.emptyList();
        }
        Object apps = impact.get("affectedApps");
        if (apps instanceof List) {
            return (List<?>) apps;
        }
        Object legacy = impact.get("impactedApps");
        return legacy instanceof List ? (List<?>) legacy : Collections.emptyList();
    }

    private Resolution resolveResource(McpPrincipal principal, String value, String environment) {
        if (!principal.hasPermission(RESOURCE_VIEW)) {
            return Resolution.none();
        }
        try {
            InfrastructureResourceDetailVO detail = resourceActions.resourceDetail(principal, value, environment);
            if (detail != null && detail.getResource() != null) {
                return Resolution.resource(value, detail);
            }
        } catch (RuntimeException ignored) {
            rethrowCancellation(ignored);
            // Natural names fall through to the bounded catalog search below.
        }
        if (services.resourceLocatorService == null) {
            return Resolution.none();
        }
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(
                principal, environment == null ? null : Collections.singletonList(environment));
        if (effectiveEnvs != null && effectiveEnvs.isEmpty()) {
            return Resolution.none();
        }
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setKeyword(value);
        query.setPageNum(1);
        query.setPageSize(10);
        if (effectiveEnvs != null) {
            query.setEnvironments(effectiveEnvs);
        }
        @SuppressWarnings("unchecked")
        PageResult<InfrastructureResourceGroupVO> page = (PageResult<InfrastructureResourceGroupVO>)
                resourceActions.translateCatalogException(value, () -> services.resourceLocatorService.search(
                        query, resourceActions.resourceScope(principal)));
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
        if (page != null && page.getRecords() != null) {
            for (InfrastructureResourceGroupVO row : page.getRecords()) {
                if (row == null || row.getResourceKey() == null) {
                    continue;
                }
                List<String> filteredEnvs = new ArrayList<String>();
                if (row.getEnvironments() != null) {
                    for (String env : row.getEnvironments()) {
                        if (isEnvironmentWithinScope(principal, env)
                                && (environment == null || environment.equalsIgnoreCase(env))) {
                            filteredEnvs.add(env);
                        }
                    }
                }
                if (effectiveEnvs != null && filteredEnvs.isEmpty()) {
                    continue;
                }
                String display = row.getLogicalResourceName() == null
                        ? row.getResourceName() : row.getLogicalResourceName();
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("resourceKey", row.getResourceKey());
                item.put("displayName", display == null ? row.getResourceKey() : display);
                item.put("productType", row.getProductType() == null ? "UNKNOWN" : row.getProductType().name());
                item.put("resourceType", row.getResourceType() == null ? "UNKNOWN" : row.getResourceType().name());
                item.put("environments", filteredEnvs.isEmpty() && row.getEnvironments() != null
                        ? row.getEnvironments() : filteredEnvs);
                Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
                nextArgs.put("action", "resource");
                nextArgs.put("resourceKey", row.getResourceKey());
                if (environment != null) {
                    nextArgs.put("environment", environment);
                }
                item.put("nextCall", nextCall(McpToolRegistry.TOOL_DIAGNOSE, nextArgs, "精确诊断候选资源"));
                candidates.add(item);
            }
        }
        if (candidates.size() == 1) {
            String key = String.valueOf(candidates.get(0).get("resourceKey"));
            try {
                InfrastructureResourceDetailVO detail = resourceActions.resourceDetail(principal, key, environment);
                return detail == null || detail.getResource() == null ? Resolution.none() : Resolution.resource(key, detail);
            } catch (RuntimeException failure) {
                rethrowCancellation(failure);
                throw failure;
            }
        }
        return candidates.isEmpty() ? Resolution.none() : Resolution.many(candidates);
    }

    private Resolution resolveConnection(McpPrincipal principal, String value, String environment) {
        if (!principal.hasPermission(CONNECTION_VIEW) || services.connectionService == null) {
            return Resolution.none();
        }
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        InfrastructureConnectionVO exact = services.connectionService.findById(value);
        if (exact != null
                && policy.connectionVisible(exact)
                && isEnvironmentWithinScope(principal, exact.getEnvironment())
                && (environment == null || environment.equalsIgnoreCase(exact.getEnvironment()))) {
            return Resolution.connection(exact.getConnectionId(), exact);
        }
        List<String> effectiveEnvs = McpScopeEnforcer.intersectEnvironments(
                principal, environment == null ? null : Collections.singletonList(environment));
        if (effectiveEnvs != null && effectiveEnvs.isEmpty()) {
            return Resolution.none();
        }
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(value);
        query.setPageNum(1);
        query.setPageSize(10);
        if (effectiveEnvs != null) {
            query.setEnvironments(effectiveEnvs);
        }
        InfrastructureConnectionListVO page = services.connectionService.list(query);
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
        Map<String, InfrastructureConnectionVO> connectionById = new LinkedHashMap<String, InfrastructureConnectionVO>();
        if (page != null && page.getRecords() != null) {
            for (InfrastructureConnectionVO row : page.getRecords()) {
                if (row == null || row.getConnectionId() == null
                        || !policy.connectionVisible(row)
                        || !isEnvironmentWithinScope(principal, row.getEnvironment())) {
                    continue;
                }
                InfrastructureConnectionVO redacted = policy.applyTo(
                        row, McpToolRegistry.TOOL_DIAGNOSE, "connection");
                connectionById.put(row.getConnectionId(), row);
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("connectionId", redacted.getConnectionId());
                item.put("displayName", redacted.getDisplayName() == null
                        ? redacted.getConnectionId() : redacted.getDisplayName());
                if (redacted.getProductType() != null) {
                    item.put("productType", redacted.getProductType());
                }
                if (redacted.getEnvironment() != null) {
                    item.put("environment", redacted.getEnvironment());
                }
                if (redacted.getHealthState() != null) {
                    item.put("healthState", redacted.getHealthState());
                }
                if (redacted.getEndpointSummary() != null) {
                    item.put("endpointSummary", redacted.getEndpointSummary());
                }
                Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
                nextArgs.put("action", "connection");
                nextArgs.put("connectionId", redacted.getConnectionId());
                if (environment != null) {
                    nextArgs.put("environment", environment);
                }
                item.put("nextCall", nextCall(McpToolRegistry.TOOL_DIAGNOSE, nextArgs, "精确诊断候选连接"));
                candidates.add(item);
            }
        }
        if (candidates.size() == 1) {
            String id = String.valueOf(candidates.get(0).get("connectionId"));
            return Resolution.connection(id, connectionById.get(id));
        }
        return candidates.isEmpty() ? Resolution.none() : Resolution.many(candidates);
    }

    private McpDiagnoseResponse.Data triage(McpPrincipal principal, String query, String environment, String depth) {
        requireAnyView(principal, "infra_diagnose.triage");
        if (query == null) {
            throw McpException.invalidParams("action=triage 时参数 query/clue/target 必填");
        }
        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        int limit = "summary".equals(depth) ? 8 : ("deep".equals(depth) ? 30 : 15);
        List<String> envs = McpScopeEnforcer.intersectEnvironments(
                principal, environment == null ? null : Collections.singletonList(environment));
        List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);

        List<Object> resolutions = parallelRead(
                () -> canViewConn ? resolveConnection(principal, query, environment) : Resolution.none(),
                () -> canViewRes ? resolveResource(principal, query, environment) : Resolution.none());
        Resolution connRes = (Resolution) resolutions.get(0);
        Resolution resRes = (Resolution) resolutions.get(1);

        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Configuration> configs = new ArrayList<McpDiagnoseResponse.Configuration>();
        List<McpDiagnoseResponse.Connection> connections = new ArrayList<McpDiagnoseResponse.Connection>();
        List<McpDiagnoseResponse.Resource> resources = new ArrayList<McpDiagnoseResponse.Resource>();
        List<String> impactedServices = new ArrayList<String>();
        List<McpDiagnoseResponse.ScanState> scans = new ArrayList<McpDiagnoseResponse.ScanState>();
        List<String> recommendations = new ArrayList<String>();
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> hypotheses = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> nextCalls = new ArrayList<Map<String, Object>>();

        candidates.addAll(connRes.candidates);
        candidates.addAll(resRes.candidates);

        String resolvedType = "MIXED";
        String resolvedTarget = null;
        boolean hydratedPrimary = false;
        if (connRes.target != null && resRes.target == null) {
            try {
                McpDiagnoseResponse.Data d = diagnoseConnection(principal, connRes.target, connRes.connection, environment, depth);
                findings.addAll(d.findings());
                configs.addAll(d.dependencies().configurations());
                connections.addAll(d.dependencies().connections());
                resources.addAll(d.dependencies().resources());
                impactedServices.addAll(d.dependencies().services());
                scans.addAll(d.dependencies().scans());
                recommendations.addAll(d.recommendations());
                resolvedType = "CONNECTION";
                resolvedTarget = connRes.target;
                hydratedPrimary = true;
                if (d.nextCall() != null) {
                    nextCalls.add(nextCall(d.nextCall().tool(), d.nextCall().arguments(), d.nextCall().reason()));
                }
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort primary hydration in triage
            }
        } else if (resRes.target != null && connRes.target == null) {
            try {
                McpDiagnoseResponse.Data d = diagnoseResource(principal, resRes.target, resRes.detail, environment, depth);
                findings.addAll(d.findings());
                configs.addAll(d.dependencies().configurations());
                connections.addAll(d.dependencies().connections());
                resources.addAll(d.dependencies().resources());
                impactedServices.addAll(d.dependencies().services());
                scans.addAll(d.dependencies().scans());
                recommendations.addAll(d.recommendations());
                resolvedType = "RESOURCE";
                resolvedTarget = resRes.target;
                hydratedPrimary = true;
                if (d.nextCall() != null) {
                    nextCalls.add(nextCall(d.nextCall().tool(), d.nextCall().arguments(), d.nextCall().reason()));
                }
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort primary hydration in triage
            }
        } else if (connRes.target != null && resRes.target != null) {
            try {
                McpDiagnoseResponse.Data cd = diagnoseConnection(principal, connRes.target, connRes.connection, environment, "summary");
                findings.addAll(cd.findings());
                connections.addAll(cd.dependencies().connections());
                configs.addAll(cd.dependencies().configurations());
                impactedServices.addAll(cd.dependencies().services());
                scans.addAll(cd.dependencies().scans());
                resolvedType = "CONNECTION";
                resolvedTarget = connRes.target;
                hydratedPrimary = true;
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort connection hydration
            }
            try {
                McpDiagnoseResponse.Data rd = diagnoseResource(principal, resRes.target, resRes.detail, environment, "summary");
                findings.addAll(rd.findings());
                resources.addAll(rd.dependencies().resources());
                scans.addAll(rd.dependencies().scans());
                resolvedType = hydratedPrimary ? "CONNECTION_AND_RESOURCE" : "RESOURCE";
                if (resolvedTarget == null) {
                    resolvedTarget = resRes.target;
                }
                hydratedPrimary = true;
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort resource hydration
            }
        }

        // Independent catalog and topology reads overlap when triage needs both.
        Map<String, Object> appTopo = null;
        boolean topologyFetched = false;
        boolean findConfigs = canViewCfg && services.configSnapshotStore != null && configs.size() < limit;
        boolean findTopology = services.topologyQueryService != null && (canViewConn || canViewCfg) && !hydratedPrimary;
        if (findConfigs && findTopology) {
            topologyFetched = true;
            List<Object> reads = parallelRead(
                    () -> findConfigSnapshots(query, envs, namespaces, limit - configs.size()),
                    () -> {
                        try {
                            return services.topologyQueryService.appDependencies(query, envs, namespaces);
                        } catch (RuntimeException ignored) {
                            rethrowCancellation(ignored);
                            return null;
                        }
                    });
            List<McpDiagnoseResponse.Configuration> cfgHits = castConfigurationList(reads.get(0));
            addUniqueConfigs(configs, cfgHits, limit);
            @SuppressWarnings("unchecked")
            Map<String, Object> topoResult = reads.get(1) instanceof Map ? (Map<String, Object>) reads.get(1) : null;
            appTopo = topoResult;
            if (!cfgHits.isEmpty() && !hydratedPrimary) {
                resolvedType = "CONFIG";
                resolvedTarget = cfgHits.get(0).dataId();
            }
        } else if (findConfigs) {
            List<McpDiagnoseResponse.Configuration> cfgHits = findConfigSnapshots(
                    query, envs, namespaces, limit - configs.size());
            addUniqueConfigs(configs, cfgHits, limit);
            if (!cfgHits.isEmpty() && !hydratedPrimary) {
                resolvedType = "CONFIG";
                resolvedTarget = cfgHits.get(0).dataId();
            }
        }

        // Hydrate service dependency topology when clue matches an application name.
        if (findTopology) {
            try {
                if (!topologyFetched && appTopo == null) {
                    appTopo = services.topologyQueryService.appDependencies(query, envs, namespaces);
                }
                if (appTopo != null) {
                    int before = configs.size() + connections.size();
                    if (canViewCfg) {
                        addConfigsFromImpact(appTopo.get("configs"), configs, limit);
                    }
                    if (canViewConn && appTopo.get("connections") instanceof List) {
                        for (Object item : (List<?>) appTopo.get("connections")) {
                            if (connections.size() >= limit) {
                                break;
                            }
                            McpDiagnoseResponse.Connection c = toConnectionFromMap(principal, item, "triage");
                            if (c != null) {
                                connections.add(c);
                            }
                        }
                    }
                    if (configs.size() + connections.size() > before) {
                        resolvedType = "SERVICE";
                        resolvedTarget = query;
                        impactedServices.add(query);
                        Map<String, Object> svcArgs = new LinkedHashMap<String, Object>();
                        svcArgs.put("action", "service");
                        svcArgs.put("serviceId", query);
                        if (environment != null) {
                            svcArgs.put("environment", environment);
                        }
                        nextCalls.add(nextCall(McpToolRegistry.TOOL_DIAGNOSE, svcArgs, "深入检查服务全栈依赖与健康态"));
                    }
                }
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort service match in triage
            }
        }

        String state = evaluateConnectionsAndFindings(connections, findings, recommendations);
        // Build ranked diagnostic hypotheses with explicit evidence
        for (McpDiagnoseResponse.Finding f : findings) {
            if ("CRITICAL".equals(f.severity()) || "WARNING".equals(f.severity())) {
                Map<String, Object> h = new LinkedHashMap<String, Object>();
                h.put("type", f.code());
                h.put("confidence", "CRITICAL".equals(f.severity()) ? 0.92 : 0.72);
                h.put("evidence", f.summary());
                hypotheses.add(h);
                if (hypotheses.size() >= 5) {
                    break;
                }
            }
        }
        if (hypotheses.isEmpty()) {
            Map<String, Object> h = new LinkedHashMap<String, Object>();
            h.put("type", resolvedType);
            h.put("confidence", hydratedPrimary || !configs.isEmpty() ? 0.85 : (!candidates.isEmpty() ? 0.65 : 0.30));
            h.put("evidence", "clue=" + query + ", matchedConnections=" + connections.size()
                    + ", matchedResources=" + resources.size() + ", matchedConfigs=" + configs.size()
                    + ", candidates=" + candidates.size());
            hypotheses.add(h);
        }

        if (findings.isEmpty()) {
            findings.add(new McpDiagnoseResponse.Finding(
                    hydratedPrimary || !configs.isEmpty() || !candidates.isEmpty() ? "TRIAGE_MATCHED" : "TRIAGE_NO_MATCH",
                    "INFO",
                    "线索 \"" + query + "\" 归类为 " + resolvedType
                            + "（连接=" + connections.size() + "，资源=" + resources.size()
                            + "，配置=" + configs.size() + "，候选=" + candidates.size() + "）"));
        }
        if (!configs.isEmpty() && canViewCfg) {
            McpDiagnoseResponse.Configuration firstCfg = configs.get(0);
            Map<String, Object> cfgArgs = new LinkedHashMap<String, Object>();
            cfgArgs.put("action", "get-config");
            cfgArgs.put("namespaceId", firstCfg.namespaceId());
            cfgArgs.put("group", firstCfg.group());
            cfgArgs.put("dataId", firstCfg.dataId());
            nextCalls.add(nextCall(McpToolRegistry.TOOL_CONFIGS, cfgArgs, "查看命中的脱敏配置详情"));
        }
        if (!candidates.isEmpty()) {
            recommendations.add("命中多个候选对象，请从 candidates 中挑选精确目标执行单实体诊断");
        }
        Map<String, Object> searchArgs = new LinkedHashMap<String, Object>();
        searchArgs.put("action", "search");
        searchArgs.put("keyword", query);
        if (environment != null) {
            searchArgs.put("environments", Collections.singletonList(environment));
        }
        nextCalls.add(nextCall(McpToolRegistry.TOOL_SEARCH, searchArgs, "扩大授权范围内的跨对象统一检索"));

        McpDiagnoseResponse.NextCall primaryNext = null;
        if (!nextCalls.isEmpty()) {
            Map<String, Object> firstNext = nextCalls.get(0);
            @SuppressWarnings("unchecked")
            Map<String, Object> firstArgs = (Map<String, Object>) firstNext.get("arguments");
            primaryNext = new McpDiagnoseResponse.NextCall(
                    String.valueOf(firstNext.get("tool")), firstArgs, String.valueOf(firstNext.get("reason")));
        }

        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                state, true, false, depth,
                configs.size(), connections.size(),
                canViewRes ? Integer.valueOf(resources.size()) : null);
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                configs, connections, resources, new ArrayList<String>(new LinkedHashSet<String>(impactedServices)), scans);
        String status = hydratedPrimary ? "RESOLVED" : (!candidates.isEmpty() ? "AMBIGUOUS" : (!configs.isEmpty() ? "RESOLVED" : "NOT_FOUND"));
        String summary = "type=" + resolvedType + ", state=" + state
                + ", connections=" + connections.size() + ", resources=" + resources.size()
                + ", configs=" + configs.size() + ", candidates=" + candidates.size();
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("triage", query, environment),
                health, findings, deps, recommendations, primaryNext,
                status, query, resolvedTarget, candidates, hypotheses, nextCalls, null, summary);
    }

    private McpDiagnoseResponse.Data envDiff(McpPrincipal principal, String target,
                                              String left, String right, String depth) {
        requireAnyView(principal, "infra_diagnose.env-diff");
        if (target == null) {
            throw McpException.invalidParams("action=env-diff 时参数 target 必填");
        }
        List<String> allowed = McpScopeEnforcer.intersectEnvironments(principal, null);
        String l = left;
        String r = right;
        if (l == null || r == null) {
            if (allowed != null && allowed.size() >= 2) {
                if (l == null) {
                    l = allowed.get(0);
                }
                if (r == null) {
                    r = l.equalsIgnoreCase(allowed.get(0)) ? allowed.get(1) : allowed.get(0);
                }
            } else if (allowed == null) {
                if (l == null) {
                    l = "qa";
                }
                if (r == null) {
                    r = "qa".equalsIgnoreCase(l) ? "uat" : "qa";
                }
            }
        }
        if (l == null || r == null) {
            throw McpException.invalidParams("env-diff 需要两个可用的授权环境（leftEnvironment / rightEnvironment）");
        }
        McpScopeEnforcer.requireEnvironmentAllowed(principal, l);
        McpScopeEnforcer.requireEnvironmentAllowed(principal, r);
        if (l.equalsIgnoreCase(r)) {
            throw McpException.invalidParams("leftEnvironment 与 rightEnvironment 不能相同");
        }

        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        int limit = "summary".equals(depth) ? 10 : ("deep".equals(depth) ? 40 : 20);
        List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);
        final String leftEnvironment = l;
        final String rightEnvironment = r;

        List<Object> reads = parallelRead(
                () -> canViewConn && services.connectionService != null
                        ? listVisibleConnectionsByKey(principal, target, leftEnvironment, limit) : Collections.emptyMap(),
                () -> canViewConn && services.connectionService != null
                        ? listVisibleConnectionsByKey(principal, target, rightEnvironment, limit) : Collections.emptyMap(),
                () -> canViewCfg && services.configSnapshotStore != null
                        ? findConfigSnapshots(target, Collections.singletonList(leftEnvironment), namespaces, limit)
                        : Collections.emptyList(),
                () -> canViewCfg && services.configSnapshotStore != null
                        ? findConfigSnapshots(target, Collections.singletonList(rightEnvironment), namespaces, limit)
                        : Collections.emptyList(),
                () -> canViewRes && services.resourceLocatorService != null
                        ? listAuthorizedResourcesByKey(principal, target, leftEnvironment, limit) : Collections.emptyMap(),
                () -> canViewRes && services.resourceLocatorService != null
                        ? listAuthorizedResourcesByKey(principal, target, rightEnvironment, limit) : Collections.emptyMap());
        @SuppressWarnings("unchecked")
        Map<String, InfrastructureConnectionVO> leftConns = (Map<String, InfrastructureConnectionVO>) reads.get(0);
        @SuppressWarnings("unchecked")
        Map<String, InfrastructureConnectionVO> rightConns = (Map<String, InfrastructureConnectionVO>) reads.get(1);
        @SuppressWarnings("unchecked")
        List<McpDiagnoseResponse.Configuration> leftCfgs = (List<McpDiagnoseResponse.Configuration>) reads.get(2);
        @SuppressWarnings("unchecked")
        List<McpDiagnoseResponse.Configuration> rightCfgs = (List<McpDiagnoseResponse.Configuration>) reads.get(3);
        @SuppressWarnings("unchecked")
        Map<String, InfrastructureResourceGroupVO> leftRes = (Map<String, InfrastructureResourceGroupVO>) reads.get(4);
        @SuppressWarnings("unchecked")
        Map<String, InfrastructureResourceGroupVO> rightRes = (Map<String, InfrastructureResourceGroupVO>) reads.get(5);

        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Configuration> configs = new ArrayList<McpDiagnoseResponse.Configuration>();
        List<McpDiagnoseResponse.Connection> connections = new ArrayList<McpDiagnoseResponse.Connection>();
        List<McpDiagnoseResponse.Resource> resources = new ArrayList<McpDiagnoseResponse.Resource>();
        List<String> recommendations = new ArrayList<String>();
        List<Map<String, Object>> nextCalls = new ArrayList<Map<String, Object>>();
        int driftCount = 0;

        // 1. Cross-environment Connection drift
        if (canViewConn && services.connectionService != null) {
            for (InfrastructureConnectionVO vo : leftConns.values()) {
                connections.add(toConnection(vo));
            }
            for (InfrastructureConnectionVO vo : rightConns.values()) {
                connections.add(toConnection(vo));
            }
            Set<String> allConnKeys = new LinkedHashSet<String>();
            allConnKeys.addAll(leftConns.keySet());
            allConnKeys.addAll(rightConns.keySet());
            for (String key : allConnKeys) {
                InfrastructureConnectionVO lc = leftConns.get(key);
                InfrastructureConnectionVO rc = rightConns.get(key);
                if (lc != null && rc == null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("CONNECTION_ONLY_IN_LEFT", "WARNING",
                            "连接 " + key + " 仅存在于 " + l + "，在 " + r + " 缺失"));
                } else if (lc == null && rc != null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("CONNECTION_ONLY_IN_RIGHT", "WARNING",
                            "连接 " + key + " 仅存在于 " + r + "，在 " + l + " 缺失"));
                } else if (lc != null && rc != null) {
                    if (!equalsIgnoreCaseSafe(lc.getHealthState(), rc.getHealthState())) {
                        driftCount++;
                        findings.add(new McpDiagnoseResponse.Finding("CONNECTION_HEALTH_DRIFT", "WARNING",
                                "连接 " + key + " 健康态漂移：" + l + "=" + lc.getHealthState()
                                        + " vs " + r + "=" + rc.getHealthState()));
                    }
                    if (!equalsIgnoreCaseSafe(lc.getProductType(), rc.getProductType())) {
                        driftCount++;
                        findings.add(new McpDiagnoseResponse.Finding("CONNECTION_PRODUCT_DRIFT", "WARNING",
                                "连接 " + key + " 产品类型漂移：" + l + "=" + lc.getProductType()
                                        + " vs " + r + "=" + rc.getProductType()));
                    }
                }
            }
        }

        // 2. Cross-environment Config snapshot MD5 & presence drift (zero plaintext secrets)
        if (canViewCfg && services.configSnapshotStore != null) {
            addUniqueConfigs(configs, leftCfgs, limit * 2);
            addUniqueConfigs(configs, rightCfgs, limit * 2);
            Map<String, McpDiagnoseResponse.Configuration> leftByDataId = indexConfigsByGroupDataId(leftCfgs);
            Map<String, McpDiagnoseResponse.Configuration> rightByDataId = indexConfigsByGroupDataId(rightCfgs);
            Set<String> allCfgKeys = new LinkedHashSet<String>();
            allCfgKeys.addAll(leftByDataId.keySet());
            allCfgKeys.addAll(rightByDataId.keySet());
            for (String key : allCfgKeys) {
                McpDiagnoseResponse.Configuration lc = leftByDataId.get(key);
                McpDiagnoseResponse.Configuration rc = rightByDataId.get(key);
                if (lc != null && rc == null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("CONFIG_ONLY_IN_LEFT", "WARNING",
                            "配置 " + key + " 仅存在于 " + l + "，在 " + r + " 缺失"));
                } else if (lc == null && rc != null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("CONFIG_ONLY_IN_RIGHT", "WARNING",
                            "配置 " + key + " 仅存在于 " + r + "，在 " + l + " 缺失"));
                } else if (lc != null && rc != null
                        && lc.md5() != null && rc.md5() != null && !lc.md5().equals(rc.md5())) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("CONFIG_MD5_DRIFT", "WARNING",
                            "配置 " + key + " 内容 MD5 在 " + l + " 与 " + r + " 不一致（已脱敏比对）"));
                    Map<String, Object> diffArgs = new LinkedHashMap<String, Object>();
                    diffArgs.put("action", "diff");
                    diffArgs.put("leftNamespaceId", lc.namespaceId());
                    diffArgs.put("leftGroup", lc.group());
                    diffArgs.put("leftDataId", lc.dataId());
                    diffArgs.put("rightNamespaceId", rc.namespaceId());
                    diffArgs.put("rightGroup", rc.group());
                    diffArgs.put("rightDataId", rc.dataId());
                    if (nextCalls.size() < 3) {
                        nextCalls.add(nextCall(McpToolRegistry.TOOL_CONFIGS, diffArgs,
                                "查看 " + key + " 在 " + l + " vs " + r + " 的脱敏行级 Diff"));
                    }
                }
            }
        } else if (!canViewCfg) {
            findings.add(new McpDiagnoseResponse.Finding("CONFIG_PERMISSION_OMITTED", "INFO",
                    "缺少 infra:config:view 权限，已省略配置漂移比对"));
        }

        // 3. Cross-environment Resource existence & structure drift
        if (canViewRes && services.resourceLocatorService != null) {
            Set<String> allResKeys = new LinkedHashSet<String>();
            allResKeys.addAll(leftRes.keySet());
            allResKeys.addAll(rightRes.keySet());
            for (String key : allResKeys) {
                InfrastructureResourceGroupVO lr = leftRes.get(key);
                InfrastructureResourceGroupVO rr = rightRes.get(key);
                InfrastructureResourceGroupVO sample = lr != null ? lr : rr;
                if (sample != null && resources.size() < limit * 2) {
                    resources.add(new McpDiagnoseResponse.Resource(
                            sample.getResourceKey() == null ? key : sample.getResourceKey(),
                            sample.getLogicalResourceName() != null ? sample.getLogicalResourceName() : sample.getResourceName(),
                            lr != null && rr != null ? l + "/" + r : (lr != null ? l : r),
                            sample.getCatalogStatus(),
                            sample.getStructureStatus() == null ? null : sample.getStructureStatus().name(),
                            Integer.valueOf(sample.getPhysicalResourceCount()),
                            Collections.<McpDiagnoseResponse.Location>emptyList(),
                            Collections.<String>emptyList()));
                }
                if (lr != null && rr == null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("RESOURCE_ONLY_IN_LEFT", "WARNING",
                            "资源 " + key + " 仅存在于 " + l + "，在 " + r + " 缺失"));
                } else if (lr == null && rr != null) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("RESOURCE_ONLY_IN_RIGHT", "WARNING",
                            "资源 " + key + " 仅存在于 " + r + "，在 " + l + " 缺失"));
                } else if (lr != null && rr != null
                        && lr.getStructureStatus() != null && rr.getStructureStatus() != null
                        && lr.getStructureStatus() != rr.getStructureStatus()) {
                    driftCount++;
                    findings.add(new McpDiagnoseResponse.Finding("RESOURCE_STRUCTURE_DRIFT", "WARNING",
                            "资源 " + key + " 结构一致性漂移：" + l + "=" + lr.getStructureStatus()
                                    + " vs " + r + "=" + rr.getStructureStatus()));
                }
            }
        }

        if (findings.isEmpty()) {
            findings.add(new McpDiagnoseResponse.Finding("ENV_ALIGNED", "INFO",
                    "目标 \"" + target + "\" 在 " + l + " 与 " + r + " 间未发现已授权域内的配置、连接或资源漂移"));
        }
        if (nextCalls.isEmpty() && canViewCfg) {
            Map<String, Object> driftArgs = new LinkedHashMap<String, Object>();
            driftArgs.put("action", "namespace-drift");
            driftArgs.put("leftEnvironment", l);
            driftArgs.put("rightEnvironment", r);
            driftArgs.put("keyword", target);
            nextCalls.add(nextCall(McpToolRegistry.TOOL_CONFIGS, driftArgs,
                    "执行跨命名空间配置漂移全量比对（零明文凭据）"));
        }
        recommendations.add(driftCount > 0
                ? "发现 " + driftCount + " 项跨环境漂移，优先按 nextCalls 查看脱敏配置 Diff 或表结构 Diff"
                : "两侧已授权实体对齐，如需进一步核对可扩大关键词或查看整命名空间漂移");

        String state = driftCount > 0 ? "DEGRADED"
                : (connections.isEmpty() && configs.isEmpty() && resources.isEmpty() ? "UNKNOWN" : "HEALTHY");
        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                state, canViewConn && canViewCfg && canViewRes, false, depth,
                configs.size(), connections.size(),
                canViewRes ? Integer.valueOf(resources.size()) : null);
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                configs, connections, resources, Collections.<String>emptyList(), Collections.<McpDiagnoseResponse.ScanState>emptyList());
        McpDiagnoseResponse.NextCall primaryNext = null;
        if (!nextCalls.isEmpty()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> firstArgs = (Map<String, Object>) nextCalls.get(0).get("arguments");
            primaryNext = new McpDiagnoseResponse.NextCall(
                    String.valueOf(nextCalls.get(0).get("tool")), firstArgs, String.valueOf(nextCalls.get(0).get("reason")));
        }
        String summary = "left=" + l + ", right=" + r + ", drifts=" + driftCount
                + ", connections=" + connections.size() + ", configs=" + configs.size()
                + ", resources=" + resources.size();
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("env-diff", target, l + "/" + r),
                health, findings, deps, recommendations, primaryNext,
                driftCount > 0 ? "DRIFT_DETECTED" : "ALIGNED", target, null,
                Collections.<Map<String, Object>>emptyList(), Collections.<Map<String, Object>>emptyList(),
                nextCalls, driftCount >= 5 ? "HIGH" : (driftCount > 0 ? "MEDIUM" : "LOW"), summary);
    }

    private McpDiagnoseResponse.Data blastRadius(McpPrincipal principal, String target, String environment, String depth) {
        requireAnyView(principal, "infra_diagnose.blast-radius");
        if (target == null) {
            throw McpException.invalidParams("action=blast-radius 时参数 target 必填");
        }
        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        int limit = "summary".equals(depth) ? 10 : ("deep".equals(depth) ? 50 : 25);
        List<String> envs = McpScopeEnforcer.intersectEnvironments(
                principal, environment == null ? null : Collections.singletonList(environment));
        List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);

        List<McpDiagnoseResponse.Finding> findings = new ArrayList<McpDiagnoseResponse.Finding>();
        List<McpDiagnoseResponse.Configuration> configs = new ArrayList<McpDiagnoseResponse.Configuration>();
        List<McpDiagnoseResponse.Connection> connections = new ArrayList<McpDiagnoseResponse.Connection>();
        List<McpDiagnoseResponse.Resource> resources = new ArrayList<McpDiagnoseResponse.Resource>();
        Set<String> impactedServices = new LinkedHashSet<String>();
        Set<String> impactedEnvs = new LinkedHashSet<String>();
        List<McpDiagnoseResponse.ScanState> scans = new ArrayList<McpDiagnoseResponse.ScanState>();
        List<String> recommendations = new ArrayList<String>();
        List<Map<String, Object>> nextCalls = new ArrayList<Map<String, Object>>();

        // Auto-resolve target across connection -> resource -> service
        List<Object> resolutions = parallelRead(
                () -> canViewConn ? resolveConnection(principal, target, environment) : Resolution.none(),
                () -> canViewRes ? resolveResource(principal, target, environment) : Resolution.none());
        Resolution connRes = (Resolution) resolutions.get(0);
        Resolution resRes = (Resolution) resolutions.get(1);
        if (connRes.ambiguous || resRes.ambiguous) {
            List<Map<String, Object>> ambigCandidates = new ArrayList<Map<String, Object>>();
            ambigCandidates.addAll(connRes.candidates);
            ambigCandidates.addAll(resRes.candidates);
            return resolutionData("blast-radius", target, environment, ambigCandidates,
                    "AMBIGUOUS", "target 命中多个授权候选，请指定精确 connectionId / resourceKey 再评估爆炸半径");
        }
        String resolvedTarget = connRes.target != null ? connRes.target : (resRes.target != null ? resRes.target : target);
        Set<String> upstreamConnIds = new LinkedHashSet<String>();

        if (connRes.target != null) {
            upstreamConnIds.add(connRes.target);
            McpDiagnoseResponse.Data connDiag = diagnoseConnection(
                    principal, connRes.target, connRes.connection, environment, depth);
            connections.addAll(connDiag.dependencies().connections());
            configs.addAll(connDiag.dependencies().configurations());
            resources.addAll(connDiag.dependencies().resources());
            impactedServices.addAll(connDiag.dependencies().services());
            scans.addAll(connDiag.dependencies().scans());
            for (McpDiagnoseResponse.Connection c : connections) {
                if (c.environment() != null) {
                    impactedEnvs.add(c.environment());
                }
            }
        } else if (resRes.target != null) {
            McpDiagnoseResponse.Data resDiag = diagnoseResource(
                    principal, resRes.target, resRes.detail, environment, depth);
            resources.addAll(resDiag.dependencies().resources());
            connections.addAll(resDiag.dependencies().connections());
            scans.addAll(resDiag.dependencies().scans());
            for (McpDiagnoseResponse.Resource r : resources) {
                if (r.environment() != null) {
                    impactedEnvs.add(r.environment());
                }
                if (canViewConn) {
                    for (String cid : r.upstreamConnections()) {
                        if (upstreamConnIds.size() < 5) {
                            upstreamConnIds.add(cid);
                        }
                    }
                    for (McpDiagnoseResponse.Location loc : r.locations()) {
                        if (loc.environment() != null) {
                            impactedEnvs.add(loc.environment());
                        }
                        if (loc.connectionId() != null && upstreamConnIds.size() < 5) {
                            upstreamConnIds.add(loc.connectionId());
                        }
                    }
                } else {
                    for (McpDiagnoseResponse.Location loc : r.locations()) {
                        if (loc.environment() != null) {
                            impactedEnvs.add(loc.environment());
                        }
                    }
                }
            }
        }

        // Fan out reverse topology impact across authorized upstream connections only
        if (canViewConn && services.topologyQueryService != null && !upstreamConnIds.isEmpty()) {
            try {
                Map<String, Object> impact = services.topologyQueryService.connectionsReverseImpact(
                        new ArrayList<String>(upstreamConnIds), envs, namespaces);
                for (Object app : affectedAppsOf(impact)) {
                    if (app != null && impactedServices.size() < limit) {
                        impactedServices.add(String.valueOf(app));
                    }
                }
                if (canViewCfg && impact != null) {
                    addConfigsFromImpact(impact.get("definingConfigs"), configs, limit);
                    addConfigsFromImpact(impact.get("referencingConfigs"), configs, limit);
                }
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // Best-effort reverse topology fan-out
            }
        }

        // Also inspect service-level downstream footprint if target appears to be a service
        if (services.topologyQueryService != null && impactedServices.isEmpty() && connections.isEmpty() && resources.isEmpty()) {
            try {
                Map<String, Object> appTopo = services.topologyQueryService.appDependencies(target, envs, namespaces);
                if (appTopo != null) {
                    if (canViewCfg) {
                        addConfigsFromImpact(appTopo.get("configs"), configs, limit);
                    }
                    if (canViewConn && appTopo.get("connections") instanceof List) {
                        for (Object item : (List<?>) appTopo.get("connections")) {
                            McpDiagnoseResponse.Connection c = toConnectionFromMap(principal, item, "blast-radius");
                            if (c != null) {
                                connections.add(c);
                                if (c.environment() != null) {
                                    impactedEnvs.add(c.environment());
                                }
                            }
                        }
                    }
                    if (!configs.isEmpty() || !connections.isEmpty()) {
                        impactedServices.add(target);
                    }
                }
            } catch (RuntimeException ignored) {
                rethrowCancellation(ignored);
                // ignore
            }
        }

        for (McpDiagnoseResponse.Configuration cfg : configs) {
            if (cfg.environment() != null) {
                impactedEnvs.add(cfg.environment());
            }
        }
        if (environment != null) {
            impactedEnvs.add(environment);
        }

        boolean touchesProd = false;
        for (String env : impactedEnvs) {
            String lower = env == null ? "" : env.toLowerCase(Locale.ROOT);
            if ("prod".equals(lower) || "production".equals(lower) || "prd".equals(lower)) {
                touchesProd = true;
                break;
            }
        }
        String riskLevel;
        if ((touchesProd && (!impactedServices.isEmpty() || !configs.isEmpty()))
                || impactedServices.size() >= 10 || configs.size() >= 20) {
            riskLevel = "CRITICAL";
        } else if (touchesProd || impactedServices.size() >= 4 || configs.size() >= 10) {
            riskLevel = "HIGH";
        } else if (!impactedServices.isEmpty() || configs.size() >= 2 || resources.size() >= 2) {
            riskLevel = "MEDIUM";
        } else {
            riskLevel = "LOW";
        }

        if ("CRITICAL".equals(riskLevel) || "HIGH".equals(riskLevel)) {
            findings.add(new McpDiagnoseResponse.Finding("HIGH_BLAST_RADIUS",
                    "CRITICAL".equals(riskLevel) ? "CRITICAL" : "WARNING",
                    "变更目标 \"" + resolvedTarget + "\" 爆炸半径评级 " + riskLevel
                            + "（受影响服务=" + impactedServices.size() + "，配置=" + configs.size()
                            + "，资源=" + resources.size() + "，环境=" + impactedEnvs + "）"));
            recommendations.add("高影响面目标：变更前必须在测试环境充分演练并通知全部受影响服务负责人");
        } else {
            findings.add(new McpDiagnoseResponse.Finding("BLAST_RADIUS_ASSESSED", "INFO",
                    "已完成只读影响面评估（risk=" + riskLevel + "，受影响服务=" + impactedServices.size()
                            + "，配置=" + configs.size() + "，资源=" + resources.size() + "）"));
            recommendations.add("变更前可按需通过 infra_topology.connection-impact 复核最新引用");
        }

        if (canViewConn && !upstreamConnIds.isEmpty()) {
            String firstConn = upstreamConnIds.iterator().next();
            Map<String, Object> topoArgs = new LinkedHashMap<String, Object>();
            topoArgs.put("action", "connection-impact");
            topoArgs.put("connectionId", firstConn);
            nextCalls.add(nextCall(McpToolRegistry.TOOL_TOPOLOGY, topoArgs, "复核连接完整逆向拓扑影响面"));
        }
        if (!impactedServices.isEmpty()) {
            String firstSvc = impactedServices.iterator().next();
            Map<String, Object> svcArgs = new LinkedHashMap<String, Object>();
            svcArgs.put("action", "service");
            svcArgs.put("serviceId", firstSvc);
            nextCalls.add(nextCall(McpToolRegistry.TOOL_DIAGNOSE, svcArgs, "检查受影响核心服务的当前健康态"));
        }

        McpDiagnoseResponse.NextCall primaryNext = null;
        if (!nextCalls.isEmpty()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> firstArgs = (Map<String, Object>) nextCalls.get(0).get("arguments");
            primaryNext = new McpDiagnoseResponse.NextCall(
                    String.valueOf(nextCalls.get(0).get("tool")), firstArgs, String.valueOf(nextCalls.get(0).get("reason")));
        }
        String healthState = "CRITICAL".equals(riskLevel) ? "UNHEALTHY"
                : ("HIGH".equals(riskLevel) ? "DEGRADED" : "HEALTHY");
        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                healthState, true, false, depth,
                configs.size(), connections.size(),
                canViewRes ? Integer.valueOf(resources.size()) : null);
        McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                configs, connections, resources, new ArrayList<String>(impactedServices), scans);
        String summary = "risk=" + riskLevel + ", services=" + impactedServices.size()
                + ", configs=" + configs.size() + ", resources=" + resources.size()
                + ", envs=" + impactedEnvs;
        return new McpDiagnoseResponse.Data(
                new McpDiagnoseResponse.Subject("blast-radius", resolvedTarget, environment),
                health, findings, deps, recommendations, primaryNext,
                "ASSESSED", target, resolvedTarget,
                Collections.<Map<String, Object>>emptyList(), Collections.<Map<String, Object>>emptyList(),
                nextCalls, riskLevel, summary);
    }

    private List<McpDiagnoseResponse.Configuration> findConfigSnapshots(String keyword,
                                                                        List<String> envs,
                                                                        List<String> namespaces,
                                                                        int limit) {
        if (services.configSnapshotStore == null || limit <= 0) {
            return Collections.emptyList();
        }
        try {
            List<String> effectiveEnvs = envs;
            List<String> effectiveNamespaces = namespaces;
            if (services.unifiedSearchQueryService != null) {
                io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService.ConfigSearchScope scope =
                        services.unifiedSearchQueryService.resolveConfigSearchScope(envs, namespaces);
                if (scope == null || scope.namespaceIds().isEmpty()
                        || (scope.environments() != null && scope.environments().isEmpty())) {
                    return Collections.emptyList();
                }
                effectiveEnvs = scope.environments();
                effectiveNamespaces = scope.namespaceIds();
            }
            List<InfrastructureConfigSnapshotStore.SnapshotHit> rawHits =
                    services.configSnapshotStore.searchConfigCoordinates(keyword, effectiveEnvs, effectiveNamespaces, limit);
            if (rawHits == null || rawHits.isEmpty()) {
                return Collections.emptyList();
            }
            List<InfrastructureConfigSnapshotStore.SnapshotHit> hits = new ArrayList<InfrastructureConfigSnapshotStore.SnapshotHit>(rawHits.size());
            Set<String> allowedEnvSet = null;
            if (effectiveEnvs != null && !effectiveEnvs.isEmpty()) {
                allowedEnvSet = new LinkedHashSet<String>();
                for (String e : effectiveEnvs) {
                    String norm = McpScopeEnforcer.normalizeEnv(e);
                    if (norm != null) {
                        allowedEnvSet.add(norm);
                    }
                }
            }
            Set<String> allowedNsSet = effectiveNamespaces != null && !effectiveNamespaces.isEmpty()
                    ? new LinkedHashSet<String>(effectiveNamespaces) : null;
            for (InfrastructureConfigSnapshotStore.SnapshotHit hit : rawHits) {
                if (hit == null) {
                    continue;
                }
                if (allowedEnvSet != null) {
                    String hitEnv = McpScopeEnforcer.normalizeEnv(hit.getEnvironment());
                    if (hitEnv == null || !allowedEnvSet.contains(hitEnv)) {
                        continue;
                    }
                }
                if (allowedNsSet != null) {
                    String hitNs = hit.getNamespaceId();
                    if (hitNs == null || !allowedNsSet.contains(hitNs)) {
                        continue;
                    }
                }
                hits.add(hit);
            }
            if (hits.isEmpty()) {
                return Collections.emptyList();
            }
            List<String> coordKeys = new ArrayList<String>(hits.size());
            for (InfrastructureConfigSnapshotStore.SnapshotHit hit : hits) {
                coordKeys.add(hit.getNamespaceId() + "|" + hit.getGroupName() + "|" + hit.getDataId());
            }
            Map<String, InfrastructureConfigSnapshotStore.SnapshotMetadata> metaByKey =
                    new LinkedHashMap<String, InfrastructureConfigSnapshotStore.SnapshotMetadata>();
            List<InfrastructureConfigSnapshotStore.SnapshotMetadata> metas =
                    services.configSnapshotStore.findMetadataByCoordinates(coordKeys);
            if (metas != null) {
                for (InfrastructureConfigSnapshotStore.SnapshotMetadata meta : metas) {
                    metaByKey.put(meta.coordinateKey(), meta);
                }
            }
            List<McpDiagnoseResponse.Configuration> out = new ArrayList<McpDiagnoseResponse.Configuration>(hits.size());
            for (InfrastructureConfigSnapshotStore.SnapshotHit hit : hits) {
                String coordKey = hit.getNamespaceId() + "|" + hit.getGroupName() + "|" + hit.getDataId();
                InfrastructureConfigSnapshotStore.SnapshotMetadata meta = metaByKey.get(coordKey);
                Instant syncedAt = meta == null ? null : meta.getLastSyncedAt();
                Long ageSec = syncedAt == null ? null
                        : Long.valueOf(Math.max(0L, Instant.now().getEpochSecond() - syncedAt.getEpochSecond()));
                out.add(new McpDiagnoseResponse.Configuration(
                        hit.getNamespaceId(),
                        hit.getGroupName(),
                        hit.getDataId(),
                        hit.getEnvironment(),
                        meta == null ? null : Boolean.valueOf(meta.isHasSecrets()),
                        meta == null ? null : meta.getNacosMd5(),
                        syncedAt,
                        ageSec));
            }
            return out;
        } catch (RuntimeException ignored) {
            rethrowCancellation(ignored);
            return Collections.emptyList();
        }
    }

    private Map<String, InfrastructureConnectionVO> loadRelatedConnections(Set<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<InfrastructureConnectionVO> rows;
        if (services.topologyQueryService != null) {
            rows = services.topologyQueryService.connectionDefinitions(new ArrayList<String>(ids));
        } else if (services.connectionService != null) {
            List<Supplier<?>> lookups = new ArrayList<Supplier<?>>(ids.size());
            for (String id : ids) {
                lookups.add(() -> services.connectionService.findById(id));
            }
            List<Object> results = parallelRead(lookups.toArray(new Supplier<?>[0]));
            rows = new ArrayList<InfrastructureConnectionVO>(results.size());
            for (Object result : results) {
                if (result instanceof InfrastructureConnectionVO) {
                    rows.add((InfrastructureConnectionVO) result);
                }
            }
        } else {
            return Collections.emptyMap();
        }
        Map<String, InfrastructureConnectionVO> byId = new LinkedHashMap<String, InfrastructureConnectionVO>();
        if (rows != null) {
            for (InfrastructureConnectionVO row : rows) {
                if (row != null && row.getConnectionId() != null) {
                    byId.putIfAbsent(row.getConnectionId(), row);
                }
            }
        }
        return byId;
    }

    @SuppressWarnings("unchecked")
    private static List<McpDiagnoseResponse.Configuration> castConfigurationList(Object value) {
        return value instanceof List ? (List<McpDiagnoseResponse.Configuration>) value : Collections.emptyList();
    }

    @SafeVarargs
    private static List<Object> parallelRead(Supplier<?>... branches) {
        if (branches.length == 0) {
            return Collections.emptyList();
        }
        final McpCallContext callContext = McpCallContext.current();
        final InfrastructureCancelContext.CancelToken cancelToken = InfrastructureCancelContext.current();
        List<Future<Object>> futures = new ArrayList<Future<Object>>(branches.length);
        for (Supplier<?> branch : branches) {
            futures.add(READ_EXECUTOR.submit(() -> {
                McpCallContext previous = McpCallContext.enter(callContext);
                try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(cancelToken)) {
                    if (cancelToken != null) {
                        cancelToken.checkCancelled();
                    }
                    boolean acquired = false;
                    try {
                        READ_PERMITS.acquire();
                        acquired = true;
                        if (cancelToken != null) {
                            cancelToken.checkCancelled();
                        }
                        return branch.get();
                    } finally {
                        if (acquired) {
                            READ_PERMITS.release();
                        }
                    }
                } finally {
                    McpCallContext.restore(previous);
                }
            }));
        }
        InfrastructureCancelContext.Scope cancellation = cancelToken == null
                ? null : cancelToken.register(() -> cancelAll(futures));
        try {
            List<Object> results = new ArrayList<Object>(branches.length);
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            if (cancelToken != null) {
                cancelToken.checkCancelled();
            }
            return results;
        } catch (InterruptedException interrupted) {
            cancelAll(futures);
            Thread.currentThread().interrupt();
            throw new CancellationException("diagnostic read interrupted");
        } catch (ExecutionException failed) {
            cancelAll(futures);
            Throwable cause = failed.getCause();
            if (cause instanceof CancellationException) {
                throw (CancellationException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("diagnostic read failed", cause);
        } finally {
            if (cancellation != null) {
                cancellation.close();
            }
        }
    }

    private static void cancelAll(List<? extends Future<?>> futures) {
        for (Future<?> future : futures) {
            future.cancel(true);
        }
    }

    private static void rethrowCancellation(RuntimeException failure) {
        if (failure instanceof CancellationException || Thread.currentThread().isInterrupted()) {
            throw failure instanceof CancellationException
                    ? (CancellationException) failure : new CancellationException("diagnostic read interrupted");
        }
    }

    private List<InfrastructureConnectionVO> findServiceConnections(McpPrincipal principal, String keyword,
                                                                      List<String> envs,
                                                                      List<String> namespaces,
                                                                      int limit) {
        if (services.connectionService == null || (envs != null && envs.isEmpty())
                || (namespaces != null && namespaces.isEmpty())) {
            return Collections.emptyList();
        }
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(keyword);
        query.setPageNum(1);
        query.setPageSize(limit);
        if (envs != null) {
            query.setEnvironments(envs);
        }
        if (namespaces != null) {
            query.setNamespaces(namespaces);
        }
        InfrastructureConnectionListVO page = services.connectionService.list(query);
        if (page == null || page.getRecords() == null) {
            return Collections.emptyList();
        }
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        List<InfrastructureConnectionVO> visible = new ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : page.getRecords()) {
            if (row == null || !policy.connectionVisible(row)
                    || !isEnvironmentWithinScope(principal, row.getEnvironment())
                    || (envs != null && (row.getEnvironment() == null || !containsIgnoreCase(envs, row.getEnvironment())))
                    || (namespaces != null && !namespaces.contains(row.getNamespace()))
                    || !policy.namespaceAllowed(row.getNamespace())) {
                continue;
            }
            visible.add(row);
        }
        return visible;
    }

    private static boolean hasRows(Map<String, Object> result, String key) {
        return result != null && result.get(key) instanceof List && !((List<?>) result.get(key)).isEmpty();
    }

    private static boolean containsIgnoreCase(List<String> values, String candidate) {
        for (String value : values) {
            if (value != null && candidate.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private static void addServiceCandidate(Set<String> candidates, String query, String candidate) {
        if (candidate == null) {
            return;
        }
        String name = candidate.trim();
        if (!name.isEmpty() && !"DEFAULT_GROUP".equalsIgnoreCase(name)
                && !name.equalsIgnoreCase(query)
                && name.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) {
            candidates.add(name);
        }
    }

    private static String fileStem(String value) {
        if (value == null) {
            return null;
        }
        int extension = value.lastIndexOf('.');
        return extension > 0 ? value.substring(0, extension) : value;
    }

    private static void addUniqueConfigs(List<McpDiagnoseResponse.Configuration> target,
                                         List<McpDiagnoseResponse.Configuration> additions,
                                         int limit) {
        Set<String> seen = new LinkedHashSet<String>();
        for (McpDiagnoseResponse.Configuration existing : target) {
            seen.add(existing.namespaceId() + "|" + existing.group() + "|" + existing.dataId());
        }
        for (McpDiagnoseResponse.Configuration item : additions) {
            if (target.size() >= limit) {
                return;
            }
            String key = item.namespaceId() + "|" + item.group() + "|" + item.dataId();
            if (seen.add(key)) {
                target.add(item);
            }
        }
    }

    private static Map<String, McpDiagnoseResponse.Configuration> indexConfigsByGroupDataId(
            List<McpDiagnoseResponse.Configuration> list) {
        Map<String, McpDiagnoseResponse.Configuration> map = new LinkedHashMap<String, McpDiagnoseResponse.Configuration>();
        for (McpDiagnoseResponse.Configuration item : list) {
            map.putIfAbsent(item.group() + "/" + item.dataId(), item);
        }
        return map;
    }

    private Map<String, InfrastructureConnectionVO> listVisibleConnectionsByKey(
            McpPrincipal principal, String keyword, String environment, int limit) {
        Map<String, InfrastructureConnectionVO> out = new LinkedHashMap<String, InfrastructureConnectionVO>();
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(keyword);
        query.setEnvironments(Collections.singletonList(environment));
        query.setPageNum(1);
        query.setPageSize(limit);
        InfrastructureConnectionListVO list = services.connectionService.list(query);
        if (list != null && list.getRecords() != null) {
            for (InfrastructureConnectionVO row : list.getRecords()) {
                if (row == null || row.getConnectionId() == null || row.getEnvironment() == null
                        || !environment.equalsIgnoreCase(row.getEnvironment()) || !policy.connectionVisible(row)) {
                    continue;
                }
                InfrastructureConnectionVO redacted = policy.applyTo(
                        row, McpToolRegistry.TOOL_DIAGNOSE, "env-diff");
                String key = redacted.getDisplayName() != null && !redacted.getDisplayName().isEmpty()
                        ? redacted.getDisplayName() : redacted.getConnectionId();
                out.putIfAbsent(key, redacted);
            }
        }
        return out;
    }

    private Map<String, InfrastructureResourceGroupVO> listAuthorizedResourcesByKey(
            McpPrincipal principal, String keyword, String environment, int limit) {
        Map<String, InfrastructureResourceGroupVO> out = new LinkedHashMap<String, InfrastructureResourceGroupVO>();
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setKeyword(keyword);
        query.setEnvironments(Collections.singletonList(environment));
        query.setPageNum(1);
        query.setPageSize(limit);
        @SuppressWarnings("unchecked")
        PageResult<InfrastructureResourceGroupVO> page = (PageResult<InfrastructureResourceGroupVO>)
                resourceActions.translateCatalogException(keyword, () -> services.resourceLocatorService.search(
                        query, resourceActions.resourceScope(principal)));
        if (page != null && page.getRecords() != null) {
            for (InfrastructureResourceGroupVO row : page.getRecords()) {
                if (row == null || row.getEnvironments() == null || row.getEnvironments().isEmpty()) {
                    continue;
                }
                boolean visibleEnvironment = false;
                for (String rowEnvironment : row.getEnvironments()) {
                    if (rowEnvironment != null && environment.equalsIgnoreCase(rowEnvironment)
                            && isEnvironmentWithinScope(principal, rowEnvironment)) {
                        visibleEnvironment = true;
                        break;
                    }
                }
                if (!visibleEnvironment) {
                    continue;
                }
                String name = row.getLogicalResourceName() != null
                        ? row.getLogicalResourceName() : row.getResourceName();
                String key = (row.getProductType() == null ? "UNKNOWN" : row.getProductType().name())
                        + ":" + (name == null ? row.getResourceKey() : name);
                out.putIfAbsent(key, row);
            }
        }
        return out;
    }

    private static boolean equalsIgnoreCaseSafe(String a, String b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.equalsIgnoreCase(b);
    }

    private void requireAnyView(McpPrincipal principal, String action) {
        if (!principal.hasPermission(CONNECTION_VIEW) && !principal.hasPermission(RESOURCE_VIEW)
                && !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            throw McpException.forbidden(action + " 需要至少一个连接、资源或配置只读权限");
        }
    }

    private static McpDiagnoseResponse.Data resolutionData(String type, String id, String environment,
                                                            List<Map<String, Object>> candidates, String status,
                                                            String recommendation) {
        Map<String, Object> nextArgs;
        String nextTool;
        McpDiagnoseResponse.NextCall candidateNext = null;
        if ("AMBIGUOUS".equals(status) && candidates != null && !candidates.isEmpty()
                && candidates.get(0).get("nextCall") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> candidateCall = (Map<String, Object>) candidates.get(0).get("nextCall");
            Object candidateArgs = candidateCall.get("arguments");
            if (candidateCall.get("tool") != null && candidateArgs instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = (Map<String, Object>) candidateArgs;
                candidateNext = new McpDiagnoseResponse.NextCall(
                        String.valueOf(candidateCall.get("tool")), args,
                        candidateCall.get("reason") == null ? recommendation : String.valueOf(candidateCall.get("reason")));
            }
        }
        if (candidateNext != null) {
            nextTool = candidateNext.tool();
            nextArgs = candidateNext.arguments();
        } else if ("NOT_FOUND".equals(status)) {
            nextTool = McpToolRegistry.TOOL_SEARCH;
            nextArgs = Map.of("action", "search", "keyword", id);
        } else {
            nextTool = McpToolRegistry.TOOL_DIAGNOSE;
            String targetKey = "resource".equals(type) ? "resourceKey"
                    : ("connection".equals(type) ? "connectionId" : "serviceId");
            nextArgs = new LinkedHashMap<String, Object>();
            nextArgs.put("action", type);
            nextArgs.put(targetKey, id);
        }
        McpDiagnoseResponse.NextCall nextCall = candidateNext != null ? candidateNext
                : new McpDiagnoseResponse.NextCall(nextTool, nextArgs, recommendation);
        McpDiagnoseResponse.Data base = genericData(type, id, environment, "UNKNOWN", false,
                List.of(new McpDiagnoseResponse.Finding(status, "INFO", recommendation)), List.of(recommendation),
                candidates, List.of(), List.of(), null, null);
        return new McpDiagnoseResponse.Data(base.subject(), base.health(), base.findings(), base.dependencies(),
                base.recommendations(), nextCall, status, null, null, base.candidates(), base.hypotheses(),
                base.nextCalls(), base.riskLevel(), base.impactSummary());
    }

    private static McpDiagnoseResponse.Data genericData(String type, String id, String environment,
                                                         String state, boolean incomplete,
                                                         List<McpDiagnoseResponse.Finding> findings,
                                                         List<String> recommendations,
                                                         List<Map<String, Object>> candidates,
                                                         List<Map<String, Object>> hypotheses,
                                                         List<Map<String, Object>> nextCalls,
                                                         String riskLevel, String impactSummary) {
        McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(state, !incomplete, false,
                "standard", 0, 0, 0);
        return new McpDiagnoseResponse.Data(new McpDiagnoseResponse.Subject(type, id, environment), health,
                findings, new McpDiagnoseResponse.Dependencies(List.of(), List.of(), List.of(), List.of(), List.of()),
                recommendations, null, null, null, null, candidates, hypotheses, nextCalls, riskLevel, impactSummary);
    }

    private static McpDiagnoseResponse.Data withResolution(McpDiagnoseResponse.Data data, String from, String target) {
        return new McpDiagnoseResponse.Data(data.subject(), data.health(), data.findings(), data.dependencies(),
                data.recommendations(), data.nextCall(), "RESOLVED", from, target, data.candidates(), data.hypotheses(),
                data.nextCalls(), data.riskLevel(), data.impactSummary());
    }

    private static Map<String, Object> nextCall(String tool, Map<String, Object> args, String reason) {
        Map<String, Object> call = new LinkedHashMap<String, Object>();
        call.put("tool", tool); call.put("arguments", args); call.put("reason", reason);
        return call;
    }

    private static final class Resolution {
        private final String target;
        private final List<Map<String, Object>> candidates;
        private final boolean ambiguous;
        private final InfrastructureResourceDetailVO detail;
        private final InfrastructureConnectionVO connection;
        private Resolution(String target, List<Map<String, Object>> candidates, boolean ambiguous,
                           InfrastructureResourceDetailVO detail, InfrastructureConnectionVO connection) {
            this.target = target; this.candidates = candidates; this.ambiguous = ambiguous;
            this.detail = detail; this.connection = connection;
        }
        private static Resolution resource(String target, InfrastructureResourceDetailVO detail) {
            return new Resolution(target, List.of(), false, detail, null);
        }
        private static Resolution connection(String target, InfrastructureConnectionVO connection) {
            return new Resolution(target, List.of(), false, null, connection);
        }
        private static Resolution none() { return new Resolution(null, List.of(), false, null, null); }
        private static Resolution many(List<Map<String, Object>> candidates) {
            return new Resolution(null, candidates, true, null, null);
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
        Map<String, Object> raw = null;
        if (topo == null) {
            complete = false;
            findings.add(new McpDiagnoseResponse.Finding(
                    "TOPOLOGY_UNAVAILABLE", "INFO",
                    "PG 依赖拓扑图服务未装配，无法直接反查服务全栈依赖"));
            recommendations.add("确认 Infra PG 数据源与拓扑索引已启用，或改用 infra_search 按服务名检索");
        } else {
            raw = topo.appDependencies(serviceId, envs, namespaces);
            Object rawCandidates = raw == null ? null : raw.get("appCandidates");
            if (rawCandidates instanceof List && !((List<?>) rawCandidates).isEmpty()
                    && ((raw.get("configs") instanceof List) && ((List<?>) raw.get("configs")).isEmpty())) {
                List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
                for (Object candidate : (List<?>) rawCandidates) {
                    if (candidate == null) continue;
                    candidates.add(Map.of("serviceId", String.valueOf(candidate),
                            "nextCall", nextCall(McpToolRegistry.TOOL_DIAGNOSE,
                                    Map.of("action", "service", "serviceId", String.valueOf(candidate)),
                                    "精确诊断候选服务")));
                }
                return resolutionData("service", serviceId, environment, candidates,
                        candidates.size() > 1 ? "AMBIGUOUS" : "RESOLVED",
                        "服务名未精确命中，请从候选中选择 serviceId");
            }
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
                        McpDiagnoseResponse.Connection conn = toConnectionFromMap(principal, list.get(i), "service");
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

        Object rawCandidates = raw == null ? null : raw.get("appCandidates");
        boolean topologyHasHits = hasRows(raw, "configs") || hasRows(raw, "connections") || hasRows(raw, "resources");
        boolean hasAppCandidates = rawCandidates instanceof List && !((List<?>) rawCandidates).isEmpty();
        if ((topo == null || (!topologyHasHits && !hasAppCandidates))) {
            List<Object> reads = parallelRead(
                    () -> canViewCfg && services.configSnapshotStore != null
                            ? findConfigSnapshots(serviceId, envs, namespaces, limit) : Collections.emptyList(),
                    () -> canViewConn ? findServiceConnections(principal, serviceId, envs, namespaces, limit)
                            : Collections.emptyList());
            List<McpDiagnoseResponse.Configuration> configHits = castConfigurationList(reads.get(0));
            @SuppressWarnings("unchecked")
            List<InfrastructureConnectionVO> connectionHits = (List<InfrastructureConnectionVO>) reads.get(1);
            addUniqueConfigs(configs, configHits, limit);
            McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
            for (InfrastructureConnectionVO hit : connectionHits) {
                if (connections.size() >= limit) {
                    truncated = true;
                    break;
                }
                connections.add(toConnection(policy.applyTo(hit, McpToolRegistry.TOOL_DIAGNOSE, "service")));
            }
            if (!configHits.isEmpty() || !connectionHits.isEmpty()) {
                LinkedHashSet<String> serviceCandidates = new LinkedHashSet<String>();
                for (McpDiagnoseResponse.Configuration cfg : configHits) {
                    addServiceCandidate(serviceCandidates, serviceId, cfg.group());
                    addServiceCandidate(serviceCandidates, serviceId, fileStem(cfg.dataId()));
                }
                for (InfrastructureConnectionVO conn : connectionHits) {
                    addServiceCandidate(serviceCandidates, serviceId, conn.getGroup());
                    addServiceCandidate(serviceCandidates, serviceId, fileStem(conn.getDataId()));
                    addServiceCandidate(serviceCandidates, serviceId, conn.getDisplayName());
                }
                if (serviceCandidates.size() > 1) {
                    List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>();
                    for (String candidate : serviceCandidates) {
                        Map<String, Object> args = Map.of("action", "service", "serviceId", candidate);
                        candidates.add(Map.of("serviceId", candidate,
                                "nextCall", nextCall(McpToolRegistry.TOOL_DIAGNOSE, args, "精确诊断候选服务")));
                    }
                    return resolutionData("service", serviceId, environment, candidates,
                            "AMBIGUOUS", "目录命中多个服务候选，请选择精确 serviceId");
                }
                String discoveredService = serviceCandidates.isEmpty()
                        ? serviceId : serviceCandidates.iterator().next();
                findings.add(new McpDiagnoseResponse.Finding(
                        "SERVICE_CATALOG_FALLBACK", "INFO",
                        "拓扑未命中，已从授权配置与连接目录发现服务依赖"));
                recommendations.add("依赖来自受授权范围内的配置与连接目录，拓扑边未建立时可按目录结果继续排查");
                String state = evaluateConnectionsAndFindings(connections, findings, recommendations);
                McpDiagnoseResponse.NextCall nextCall = pickServiceNextCall(
                        discoveredService, environment, connections, configs, canViewConn, canViewCfg);
                McpDiagnoseResponse.Health health = new McpDiagnoseResponse.Health(
                        state, complete, truncated, depth, configs.size(), connections.size(),
                        canViewRes ? Integer.valueOf(resources.size()) : null);
                McpDiagnoseResponse.Dependencies deps = new McpDiagnoseResponse.Dependencies(
                        configs, connections, resources, Collections.singletonList(discoveredService), scans);
                return new McpDiagnoseResponse.Data(
                        new McpDiagnoseResponse.Subject("service", discoveredService, environment),
                        health, findings, deps, recommendations, nextCall);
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
                                                      InfrastructureResourceDetailVO detail,
                                                      String environment,
                                                      String depth) {
        if (!principal.hasPermission(RESOURCE_VIEW)) {
            throw McpException.forbidden("infra_diagnose.resource 需要 infra:resource-locator:view 权限");
        }
        boolean canViewConn = principal.hasPermission(CONNECTION_VIEW);
        LinkedHashSet<String> relatedConnectionIds = new LinkedHashSet<String>();
        if (canViewConn && detail != null) {
            if (detail.getLocations() != null) {
                for (InfrastructureResourceLocationVO location : detail.getLocations()) {
                    Map<String, String> attrs = location == null ? null : location.getSafeAttributes();
                    String id = attrs == null ? null : attrs.get("connectionId");
                    if (id != null && !id.isEmpty()) {
                        relatedConnectionIds.add(id);
                    }
                }
            }
            if (detail.getRelatedConnections() != null) {
                for (InfrastructureRelatedConnectionVO ref : detail.getRelatedConnections()) {
                    if (ref != null && ref.getId() != null && !ref.getId().isEmpty()) {
                        relatedConnectionIds.add(ref.getId());
                    }
                }
            }
        }
        Map<String, InfrastructureConnectionVO> byId = canViewConn
                ? loadRelatedConnections(relatedConnectionIds) : Collections.emptyMap();
        detail = McpResourceEnvironmentScope.filter(
                principal, detail, services.connectionService, environment, byId);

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
                String locConnId = canViewConn && attrs != null ? attrs.get("connectionId") : null;
                if (locConnId != null) {
                    InfrastructureConnectionVO visibleConnection = byId.get(locConnId);
                    if (visibleConnection == null || !McpScopeEnforcer.policyOf(principal).connectionVisible(visibleConnection)
                            || !McpScopeEnforcer.isEnvironmentAllowed(principal, visibleConnection.getEnvironment())
                            || (environment != null && !environment.equalsIgnoreCase(visibleConnection.getEnvironment()))) {
                        locConnId = null;
                    } else if (!upstreamConnIds.contains(locConnId)) {
                        upstreamConnIds.add(locConnId);
                    }
                }
                String locSourceKey = attrs == null ? null : attrs.get("sourceKey");
                locations.add(new McpDiagnoseResponse.Location(
                        loc.getProviderType() == null ? null : loc.getProviderType().name(),
                        loc.getProductType() == null ? null : loc.getProductType().name(),
                        loc.getEnvironment(),
                        loc.getInstanceName(),
                        loc.getParentPath(),
                        locConnId));
                if (locSourceKey != null && !locSourceKey.isEmpty()) {
                    sourceKeys.add(locSourceKey);
                }
            }
        }

        if (canViewConn && detail.getRelatedConnections() != null) {
            McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
            for (InfrastructureRelatedConnectionVO ref : detail.getRelatedConnections()) {
                if (ref == null || ref.getId() == null) {
                    continue;
                }
                String id = ref.getId();
                InfrastructureConnectionVO rawConn = byId.get(id);
                if (rawConn == null || !policy.connectionVisible(rawConn)
                        || !McpScopeEnforcer.isEnvironmentAllowed(principal, rawConn.getEnvironment())
                        || (environment != null && !environment.equalsIgnoreCase(rawConn.getEnvironment()))) {
                    continue;
                }
                if (!upstreamConnIds.contains(id)) {
                    upstreamConnIds.add(id);
                }
                connections.add(toConnection(policy.applyTo(rawConn, McpToolRegistry.TOOL_DIAGNOSE, "resource")));
            }
        } else if (!canViewConn) {
            complete = false;
            findings.add(new McpDiagnoseResponse.Finding(
                    "CONNECTION_PERMISSION_OMITTED", "INFO",
                    "当前密钥缺少 infra:connection:view，已按 fail-closed 省略上游连接详情"));
        }

        if (!"summary".equals(depth) && !sourceKeys.isEmpty()) {
            collectScanStates(detail.getScanStates(), sourceKeys, scans, findings);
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
                                                        InfrastructureConnectionVO resolvedConnection,
                                                        String environment,
                                                        String depth) {
        if (!principal.hasPermission(CONNECTION_VIEW)) {
            throw McpException.forbidden("infra_diagnose.connection 需要 infra:connection:view 权限");
        }
        boolean canViewCfg = principal.hasPermission(CONFIG_CENTER_VIEW);
        boolean canViewRes = principal.hasPermission(RESOURCE_VIEW);

        InfrastructureConnectionVO row = resolvedConnection == null
                ? connectionSupport.findConnectionRow(principal, connectionId) : resolvedConnection;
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
        Map<String, Map<String, Object>> freshnessById = Collections.emptyMap();
        if (topo != null) {
            List<String> envs = McpScopeEnforcer.intersectEnvironments(
                    principal, environment == null ? null : Collections.singletonList(environment));
            List<String> namespaces = McpScopeEnforcer.intersectNamespaces(principal, null);
            boolean loadFreshness = canViewRes && services.scanFreshnessService != null;
            List<Object> reads = parallelRead(
                    () -> topo.connectionReverseImpact(connectionId, envs, namespaces),
                    () -> {
                        if (!loadFreshness) {
                            return Collections.emptyMap();
                        }
                        try {
                            Map<String, Map<String, Object>> result = services.scanFreshnessService.freshnessByConnectionId(
                                    row.getSnapshotVersion(), Collections.singletonList(connectionId), true);
                            return result == null ? Collections.emptyMap() : result;
                        } catch (RuntimeException ignored) {
                            rethrowCancellation(ignored);
                            return Collections.emptyMap();
                        }
                    });
            @SuppressWarnings("unchecked")
            Map<String, Object> impact = reads.get(0) instanceof Map ? (Map<String, Object>) reads.get(0) : null;
            if (reads.get(1) instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Map<String, Object>> result = (Map<String, Map<String, Object>>) reads.get(1);
                freshnessById = result;
            }
            if (canViewCfg && impact != null) {
                addConfigsFromImpact(impact.get("definingConfigs"), configs, limit);
                addConfigsFromImpact(impact.get("referencingConfigs"), configs, limit);
            } else if (!canViewCfg) {
                complete = false;
                findings.add(new McpDiagnoseResponse.Finding(
                        "CONFIG_PERMISSION_OMITTED", "INFO",
                        "当前密钥缺少 infra:config:view，已按 fail-closed 省略关联配置"));
            }
            for (Object app : affectedAppsOf(impact)) {
                if (app != null && !String.valueOf(app).isEmpty()) {
                    impactedServices.add(String.valueOf(app));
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
                Map<String, Map<String, Object>> map = topo == null
                        ? services.scanFreshnessService.freshnessByConnectionId(
                                row.getSnapshotVersion(), Collections.singletonList(connectionId), true)
                        : Collections.emptyMap();
                Map<String, Object> fresh = (topo == null ? map : freshnessById).get(connectionId);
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
                rethrowCancellation(ignored);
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

    private static void collectScanStates(List<InfrastructureResourceScanStateVO> sourceStates,
                                   Set<String> sourceKeys,
                                   List<McpDiagnoseResponse.ScanState> scans,
                                   List<McpDiagnoseResponse.Finding> findings) {
        if (sourceStates == null) {
            return;
        }
        for (InfrastructureResourceScanStateVO source : sourceStates) {
            if (source == null || source.getSourceKey() == null || !sourceKeys.contains(source.getSourceKey())) {
                continue;
            }
            String status = source.getStatus() == null ? "UNKNOWN" : source.getStatus().name();
            scans.add(new McpDiagnoseResponse.ScanState(
                    source.getSourceKey(), status, source.getLastAttemptAt(), source.getLastSuccessAt(),
                    source.getErrorCode() == null ? null : source.getErrorCode().name(), source.getResourceCount()));
            if ("FAILED".equals(status)) {
                findings.add(new McpDiagnoseResponse.Finding(
                        "SOURCE_SCAN_FAILED", "WARNING", "来源 " + source.getSourceKey() + " 最近扫描失败"));
            }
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

    private static McpDiagnoseResponse.Connection toConnectionFromMap(McpPrincipal principal, Object raw,
                                                                      String actionName) {
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<?, ?> m = (Map<?, ?>) raw;
        String connId = strVal(m.get("connectionId"));
        if (connId == null || connId.isEmpty()) {
            return null;
        }
        String env = strVal(m.get("environment"));
        if (!McpScopeEnforcer.isEnvironmentAllowed(principal, env)) {
            return null;
        }
        InfrastructureConnectionVO probe = InfrastructureConnectionVO.builder()
                .connectionId(connId)
                .productType(strVal(m.get("productType")))
                .environment(env)
                .namespace(strVal(m.get("namespaceId")))
                .healthState(strVal(m.get("healthState")))
                .connectivityStatus(strVal(m.get("connectivityStatus")))
                .parseStatus(strVal(m.get("parseStatus")))
                .endpointSummary(strVal(m.get("endpointSummary")))
                .build();
        McpCredentialPolicy policy = McpScopeEnforcer.policyOf(principal);
        if (!policy.connectionVisible(probe)) {
            return null;
        }
        InfrastructureConnectionVO redacted = policy.applyTo(
                probe, McpToolRegistry.TOOL_DIAGNOSE, actionName);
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

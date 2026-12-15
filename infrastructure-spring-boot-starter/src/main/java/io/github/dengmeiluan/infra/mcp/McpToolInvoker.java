package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResourceCountService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService;
import io.github.dengmeiluan.infra.export.ProductionExportGuard;
import io.github.dengmeiluan.infra.export.ProductionExportProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.action.McpActionArguments;
import io.github.dengmeiluan.infra.mcp.action.McpActionServices;
import io.github.dengmeiluan.infra.mcp.action.McpConfigActions;
import io.github.dengmeiluan.infra.mcp.action.McpConnectionSupportActions;
import io.github.dengmeiluan.infra.mcp.action.McpDiagnoseActions;
import io.github.dengmeiluan.infra.mcp.action.McpPlatformLinkActions;
import io.github.dengmeiluan.infra.mcp.action.McpResourceActions;
import io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory;
import io.github.dengmeiluan.infra.mcp.action.McpSearchAndAuditActions;
import io.github.dengmeiluan.infra.mcp.action.McpTopicAndConsumerInspectActions;
import io.github.dengmeiluan.infra.mcp.action.McpTopologyActions;
import io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard;
import io.github.dengmeiluan.infra.mcp.handler.McpAdminAndTaskHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpConfigHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpConnectionActions;
import io.github.dengmeiluan.infra.mcp.handler.McpConnectionHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpPlatformLinkHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpResourceHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpSearchHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpSessionHandler;
import io.github.dengmeiluan.infra.mcp.handler.McpTopologyHandler;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Thin MCP v3 protocol router facade delegating all business logic to modular domain handlers
 * and cohesive {@code io.github.dengmeiluan.infra.mcp.action} services.
 */
public class McpToolInvoker implements McpToolDispatcher {

    public static final String CONNECTION_VIEW = McpWriteActionGuard.CONNECTION_VIEW;
    public static final String CONNECTION_REFRESH = McpWriteActionGuard.CONNECTION_REFRESH;
    public static final String CONNECTION_CONFIG = McpWriteActionGuard.CONNECTION_CONFIG;
    public static final String RESOURCE_VIEW = McpWriteActionGuard.RESOURCE_VIEW;
    public static final String RESOURCE_CONFIG = McpWriteActionGuard.RESOURCE_CONFIG;
    public static final String CONFIG_CENTER_VIEW = McpWriteActionGuard.CONFIG_CENTER_VIEW;
    public static final String CONFIG_CENTER_WRITE = McpWriteActionGuard.CONFIG_CENTER_WRITE;

    /** Package-private test knobs preserved for existing cache TTL unit tests. */
    static volatile long censusCacheTtlMs = 15_000L;
    static volatile long censusCacheStaleMs = 300_000L;
    static volatile long detailPanelCacheTtlMs = 15_000L;
    static final int DETAIL_PANEL_CACHE_MAX_SECONDS = 60;
    static final Set<String> HEALTH_STATE_VALUES = McpActionArguments.HEALTH_STATE_VALUES;
    static final long CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS =
            McpTopologyActions.CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS;

    /** Async task coordination bridge injected by {@link McpJsonRpcHandler} for {@code infra_tasks}. */
    public interface TaskCoordinator {
        Map<String, Object> getTask(McpPrincipal principal, String taskId, boolean consume);
        Map<String, Object> listTasks(McpPrincipal principal, int limit);
        Map<String, Object> cancelTask(McpPrincipal principal, String taskId, String reason);
    }

    private final McpActionServices services;
    private final McpConnectionSupportActions connectionSupport;
    private final McpConnectionActions connectionActions;
    private final McpResourceActions resourceActions;
    private final McpConfigActions configActions;
    private final McpPlatformLinkActions platformLinkActions;
    private final McpTopologyActions topologyActions;
    private final McpSearchAndAuditActions searchAndAuditActions;
    private final McpDiagnoseActions diagnoseActions;

    private final McpSessionHandler sessionHandler;
    private final McpSearchHandler searchHandler;
    private final McpTopologyHandler topologyHandler;
    private final McpPlatformLinkHandler platformLinkHandler;
    private final McpAdminAndTaskHandler adminAndTaskHandler;
    private final McpConfigHandler configHandler;
    private final McpConnectionHandler connectionHandler;
    private final McpResourceHandler resourceHandler;

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService) {
        this(platformLinkService, connectionService, resourceLocatorService, null);
    }

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService,
                          InfrastructureConfigCenterService configCenterService) {
        this(platformLinkService, connectionService, resourceLocatorService, configCenterService,
                null, null);
    }

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService,
                          InfrastructureConfigCenterService configCenterService,
                          InfrastructureUnifiedSearchDocMapper unifiedSearchMapper,
                          McpKeyService keyService) {
        this.services = new McpActionServices(
                platformLinkService, connectionService, resourceLocatorService,
                configCenterService, unifiedSearchMapper, keyService);
        this.connectionSupport = new McpConnectionSupportActions(this.services);
        this.connectionActions = new McpConnectionActions(this, connectionService);
        this.resourceActions = new McpResourceActions(this.services, this.connectionSupport);
        this.configActions = new McpConfigActions(this.services);
        this.platformLinkActions = new McpPlatformLinkActions(this.services);
        this.topologyActions = new McpTopologyActions(this.services, this.connectionSupport);
        this.searchAndAuditActions = new McpSearchAndAuditActions(this.services, this.resourceActions);
        this.diagnoseActions = new McpDiagnoseActions(
                this.services, this.connectionSupport, this.resourceActions);

        this.sessionHandler = new McpSessionHandler(this);
        this.searchHandler = new McpSearchHandler(this);
        this.topologyHandler = new McpTopologyHandler(this);
        this.platformLinkHandler = new McpPlatformLinkHandler(this);
        this.adminAndTaskHandler = new McpAdminAndTaskHandler(this);
        this.configHandler = new McpConfigHandler(this);
        this.connectionHandler = new McpConnectionHandler(this);
        this.resourceHandler = new McpResourceHandler(this);
    }

    @PreDestroy
    void shutdownCacheRefresher() {
        services.cache.shutdown();
    }

    // ───────────────────────── Soft DI Setters ─────────────────────────

    @Autowired(required = false)
    public void setUnifiedSearchQueryService(InfrastructureUnifiedSearchQueryService unifiedSearchQueryService) {
        services.unifiedSearchQueryService = unifiedSearchQueryService;
    }

    @Autowired(required = false)
    public void setRedisKeyProbeService(InfrastructureRedisKeyProbeService redisKeyProbeService) {
        services.redisKeyProbeService = redisKeyProbeService;
    }

    @Autowired(required = false)
    public void setCloudMetadataService(InfrastructureCloudMetadataService cloudMetadataService) {
        services.cloudMetadataService = cloudMetadataService;
    }

    @Autowired(required = false)
    public void setRefreshPolicyView(InfrastructureRefreshPolicyView refreshPolicyView) {
        services.refreshPolicyView = refreshPolicyView;
    }

    @Autowired(required = false)
    public void setResourceCloudDetailService(InfrastructureResourceCloudDetailService resourceCloudDetailService) {
        services.resourceCloudDetailService = resourceCloudDetailService;
    }

    @Autowired(required = false)
    public void setModuleProperties(InfrastructureModuleProperties properties) {
        if (properties != null && properties.getResourceCatalog() != null) {
            int seconds = properties.getResourceCatalog().getDetailPanelCacheSeconds();
            detailPanelCacheTtlMs = Math.min(DETAIL_PANEL_CACHE_MAX_SECONDS,
                    Math.max(0, seconds)) * 1000L;
        }
    }

    @Autowired(required = false)
    public void setPublishAuditService(InfrastructureConfigPublishAuditService publishAuditService) {
        services.publishAuditService = publishAuditService;
    }

    @Autowired(required = false)
    public void setResourceAuthzDeps(InfrastructureResourcePolicy resourcePolicy,
                                     InfrastructureResourceCatalogMapper resourceCatalogMapper,
                                     InfrastructureCatalogRuntime catalogRuntime) {
        services.resourcePolicy = resourcePolicy;
        services.resourceCatalogMapper = resourceCatalogMapper;
        services.catalogRuntime = catalogRuntime;
    }

    @Autowired(required = false)
    public void setResourceReadCache(
            io.github.dengmeiluan.infra.catalog.InfrastructureResourceReadCache resourceReadCache) {
        if (resourceReadCache != null) {
            services.resourceReadCache = resourceReadCache;
        }
    }

    @Autowired(required = false)
    public void setProductionExportGateway(ConnectionExportAuthorizationService exportAuthorizationService,
                                           ProductionExportProperties productionExportProperties) {
        services.exportAuthorizationService = exportAuthorizationService;
        services.productionExportProperties = productionExportProperties;
    }

    @Autowired(required = false)
    public void setProductionExportGuard(ProductionExportGuard productionExportGuard) {
        services.productionExportGuard = productionExportGuard;
        if (productionExportGuard != null && services.productionExportProperties == null) {
            services.productionExportProperties = productionExportGuard.getProperties();
        }
    }

    @Autowired(required = false)
    public void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        services.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        services.securityAuditService = securityAuditService;
    }

    @Autowired(required = false)
    public void setObjectMapper(ObjectMapper objectMapper) {
        if (objectMapper != null) {
            services.objectMapper = objectMapper;
        }
    }

    @Autowired(required = false)
    public void setConnectionCoordinator(InfrastructureConnectionCoordinator connectionCoordinator) {
        services.connectionCoordinator = connectionCoordinator;
    }

    @Autowired(required = false)
    public void setRelationService(InfrastructureConnectionRelationService relationService) {
        services.relationService = relationService;
    }

    @Autowired(required = false)
    public void setResourceCountService(InfrastructureConnectionResourceCountService resourceCountService) {
        services.resourceCountService = resourceCountService;
    }

    @Autowired(required = false)
    public void setScanFreshnessService(InfrastructureConnectionScanFreshnessService scanFreshnessService) {
        services.scanFreshnessService = scanFreshnessService;
    }

    @Autowired(required = false)
    public void setScanScheduler(InfrastructureResourceScanScheduler scanScheduler) {
        services.scanScheduler = scanScheduler;
    }

    @Autowired(required = false)
    public void setTopologyQueryService(InfrastructureTopologyQueryService topologyQueryService) {
        services.topologyQueryService = topologyQueryService;
    }

    @Autowired(required = false)
    public void setConfigSnapshotStore(InfrastructureConfigSnapshotStore configSnapshotStore) {
        services.configSnapshotStore = configSnapshotStore;
    }

    public void setTaskCoordinator(TaskCoordinator taskCoordinator) {
        services.taskCoordinator = taskCoordinator;
    }

    // ───────────────────────── Public Protocol Router ─────────────────────────

    @Override
    public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null
                ? new LinkedHashMap<String, Object>() : arguments;
        if (McpToolRegistry.TOOL_SESSION.equals(tool)) {
            return sessionHandler.handle(principal, action, args);
        }
        if (McpToolRegistry.TOOL_SEARCH.equals(tool)) {
            return searchHandler.handle(principal, action, args);
        }
        if (McpToolRegistry.TOOL_DIAGNOSE.equals(tool)) {
            return diagnoseActions.invoke(principal, action, args);
        }
        if (McpToolRegistry.TOOL_CONNECTIONS.equals(tool)) {
            return connectionHandler.handleRead(principal, action, args);
        }
        if (McpToolRegistry.TOOL_RESOURCES.equals(tool)) {
            return resourceHandler.handleRead(principal, action, args);
        }
        if (McpToolRegistry.TOOL_CONFIGS.equals(tool)) {
            return configHandler.handleRead(principal, action, args);
        }
        if (McpToolRegistry.TOOL_TOPOLOGY.equals(tool)) {
            return topologyHandler.handle(principal, action, args);
        }
        if (McpToolRegistry.TOOL_PLATFORM_LINKS.equals(tool)) {
            return platformLinkHandler.handleRead(principal, action, args);
        }
        if (McpToolRegistry.TOOL_TASKS.equals(tool)) {
            return adminAndTaskHandler.handleTask(principal, action, args);
        }
        if (McpToolRegistry.TOOL_CONFIG_WRITE.equals(tool)) {
            return configHandler.handleWrite(principal, action, args);
        }
        if (McpToolRegistry.TOOL_OPS_WRITE.equals(tool)) {
            if ("connection-refresh".equals(action)) {
                return connectionHandler.handleRefreshWrite(principal, args);
            }
            if ("resource-refresh-single".equals(action) || "resource-refresh-stale".equals(action)) {
                return resourceHandler.handleRefreshWrite(principal, action, args);
            }
            if ("platform-link-create".equals(action) || "platform-link-update".equals(action)
                    || "platform-link-delete".equals(action)) {
                return platformLinkHandler.handleWrite(principal, action, args);
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if (McpToolRegistry.TOOL_ADMIN_READ.equals(tool)) {
            return adminAndTaskHandler.handleAdminRead(principal, action, args);
        }
        if (McpToolRegistry.TOOL_ADMIN_WRITE.equals(tool)) {
            return adminAndTaskHandler.handleAdminWrite(principal, action, args);
        }
        return invokeDomainAction(tool, action, principal, args);
    }

    /** Domain action dispatch surface delegated by the thin protocol handlers. */
    public Object invokeDomainAction(String tool, String action, McpPrincipal principal, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null
                ? new LinkedHashMap<String, Object>() : arguments;
        McpActionArguments.requireKnownArguments(tool, action, args);
        if ("infra_platform_links".equals(tool)) {
            return platformLinkActions.invoke(principal, action, args);
        }
        if ("infra_connections".equals(tool)) {
            return connectionActions.handle(principal, action, args);
        }
        if ("infra_resources".equals(tool)) {
            return resourceActions.invoke(principal, action, args);
        }
        if ("infra_config_center".equals(tool) || McpToolRegistry.TOOL_CONFIGS.equals(tool)) {
            return configActions.invoke(principal, action, args);
        }
        if ("infra_unified_search".equals(tool) || McpToolRegistry.TOOL_SEARCH.equals(tool)) {
            return searchAndAuditActions.invokeUnifiedSearch(principal, action, args);
        }
        if ("infra_session".equals(tool)) {
            return searchAndAuditActions.invokeSession(principal, action, args);
        }
        if ("infra_mcp_admin".equals(tool)) {
            return searchAndAuditActions.invokeAdmin(principal, action, args);
        }
        if (McpToolRegistry.TOOL_DIAGNOSE.equals(tool)) {
            return diagnoseActions.invoke(principal, action, args);
        }
        throw McpException.toolNotFound(tool);
    }

    // ───────────────────────── Handler & Test Bridges ─────────────────────────

    public InfrastructureTopologyQueryService getTopologyQueryService() {
        return services.topologyQueryService;
    }

    public InfrastructureConfigSnapshotStore getConfigSnapshotStore() {
        return services.configSnapshotStore;
    }

    public TaskCoordinator getTaskCoordinator() {
        return services.taskCoordinator;
    }

    public InfrastructureConfigCenterService getConfigCenterService() {
        return services.configCenterService;
    }

    public InfrastructureResourceLocatorService getResourceLocatorService() {
        return services.resourceLocatorService;
    }

    public ObjectMapper getObjectMapper() {
        return services.objectMapper;
    }

    public McpActionServices getActionServices() {
        return services;
    }

    public McpConnectionActions getConnectionActions() {
        return connectionActions;
    }

    public InfrastructureConnectionCoordinator getConnectionCoordinator() {
        return services.connectionCoordinator;
    }

    public InfrastructureConnectionRelationService getRelationService() {
        return services.relationService;
    }

    public InfrastructureCloudMetadataService getCloudMetadataService() {
        return services.cloudMetadataService;
    }

    public InfrastructureRedisKeyProbeService getRedisKeyProbeService() {
        return services.redisKeyProbeService;
    }

    public void invalidateCensusCache() {
        connectionSupport.invalidateCache();
    }

    public Object connectionCensusCached(McpPrincipal principal, Map<String, Object> args) {
        return connectionSupport.connectionCensusCached(principal, args);
    }

    public InfrastructureConnectionQuery connectionQuery(Map<String, Object> args) {
        return connectionSupport.connectionQuery(args);
    }

    public Object connectionsListResult(McpPrincipal principal, Map<String, Object> args) {
        return connectionSupport.connectionsListResult(principal, args);
    }

    public InfrastructureConnectionListVO findConnectionPage(McpPrincipal principal, String connectionId) {
        return connectionSupport.findConnectionPage(principal, connectionId);
    }

    public InfrastructureConnectionVO findConnectionRow(McpPrincipal principal, String connectionId) {
        return connectionSupport.findConnectionRow(principal, connectionId);
    }

    public Map<String, Object> connectionGetResult(McpPrincipal principal, String connectionId) {
        return connectionSupport.connectionGetResult(principal, connectionId);
    }

    public Object probeRedisByLookup(McpPrincipal principal, String key, String environment, String keyword) {
        return connectionSupport.probeRedisByLookup(principal, key, environment, keyword);
    }

    public Object invokeDbxConfig(McpPrincipal principal, String tool, String action, Map<String, Object> args) {
        return connectionSupport.invokeDbxConfig(principal, tool, action, args);
    }

    public Object invokeConnectionImpact(McpPrincipal principal, Map<String, Object> args) {
        return topologyActions.invokeConnectionImpact(principal, args);
    }

    public Object translateCatalogException(String resourceKey, Supplier<Object> call) {
        return resourceActions.translateCatalogException(resourceKey, call);
    }

    public void requirePermission(McpPrincipal principal, String permission) {
        McpWriteActionGuard.requirePermission(principal, permission);
    }

    public void requireWrite(McpPrincipal principal) {
        McpWriteActionGuard.requireWrite(principal);
    }

    public void requireConfirm(Map<String, Object> args) {
        McpWriteActionGuard.requireConfirm(args);
    }

    List<String> completionNamespaceIds(McpPrincipal principal) {
        return configActions.completionNamespaceIds(principal);
    }

    // ───────────────────────── Static Facade Helpers ─────────────────────────

    public static long censusCacheTtlMs() {
        return censusCacheTtlMs;
    }

    public static long censusCacheStaleMs() {
        return censusCacheStaleMs;
    }

    public static long detailPanelCacheTtlMs() {
        return detailPanelCacheTtlMs;
    }

    public static String str(Map<String, Object> args, String key) {
        return McpActionArguments.str(args, key);
    }

    public static List<String> strings(Map<String, Object> args, String key) {
        return McpActionArguments.strings(args, key);
    }

    public static String requireText(Map<String, Object> args, String key) {
        return McpActionArguments.requireText(args, key);
    }

    public static Boolean reachableOf(InfrastructureConnectionVO row) {
        return McpConnectionSupportActions.reachableOf(row);
    }

    public static InfrastructureConnectionListVO trimmedRefreshResult(
            McpPrincipal principal, InfrastructureConnectionListVO refreshed,
            String tool, String action) {
        return McpConnectionSupportActions.trimmedRefreshResult(principal, refreshed, tool, action);
    }

    public static void applyConnectionNamespaceScope(McpPrincipal principal, InfrastructureConnectionQuery query) {
        McpConnectionSupportActions.applyConnectionNamespaceScope(principal, query);
    }

    public static String redactInstanceEndpointSummary(McpCredentialPolicy policy,
                                                       InfrastructureConnectionInstanceVO group,
                                                       String tool, String action) {
        return McpTopicAndConsumerInspectActions.redactInstanceEndpointSummary(policy, group, tool, action);
    }

    static List<String> completionArgumentNames(String tool, String action) {
        return McpActionArguments.completionArgumentNames(tool, action);
    }

    static List<String> completionEnumValues(String tool, String action, String argument) {
        return McpActionArguments.completionEnumValues(tool, action, argument);
    }

    static Map<String, Object> hostingView(String resourceKey, String resourceType, String resourceName,
                                           List<InfrastructureResourceLocationVO> locations) {
        return McpResponseEnvelopeFactory.hostingView(resourceKey, resourceType, resourceName, locations, null);
    }

    static Map<String, Object> hostingView(String resourceKey, String resourceType, String resourceName,
                                           List<InfrastructureResourceLocationVO> locations,
                                           List<InfrastructureRelatedConnectionVO> relatedConnections) {
        return McpResponseEnvelopeFactory.hostingView(resourceKey, resourceType, resourceName, locations, relatedConnections);
    }

    static boolean restrictedConfigScope(McpPrincipal principal) {
        return McpWriteActionGuard.restrictedConfigScope(principal);
    }

    static String maskConfigBodyIfRestricted(McpPrincipal principal, String content) {
        return McpWriteActionGuard.maskConfigBodyIfRestricted(principal, content);
    }

    static InfrastructureConfigContentVO maskedConfigContent(McpPrincipal principal,
                                                             InfrastructureConfigContentVO vo) {
        return McpWriteActionGuard.maskedConfigContent(principal, vo);
    }

    static boolean isProductionNamespaceLabel(String namespaceId) {
        return McpWriteActionGuard.isProductionNamespaceLabel(namespaceId);
    }

    static InfrastructurePlatformLinkVO scopedPlatformLink(McpPrincipal principal,
                                                           InfrastructurePlatformLinkVO row) {
        return McpPlatformLinkActions.scopedPlatformLink(principal, row);
    }
}

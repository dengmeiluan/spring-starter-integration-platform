package io.github.dengmeiluan.infra.mcp.action;


import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceReadCache;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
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
import io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService;
import io.github.dengmeiluan.infra.export.ProductionExportGuard;
import io.github.dengmeiluan.infra.export.ProductionExportProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;

/** Service references shared by the independent MCP domain action components. */
public final class McpActionServices {
    public final InfrastructurePlatformLinkService platformLinkService;
    public final InfrastructureConnectionService connectionService;
    public final InfrastructureResourceLocatorService resourceLocatorService;
    public final InfrastructureConfigCenterService configCenterService;
    public final InfrastructureUnifiedSearchDocMapper unifiedSearchMapper;
    public final McpKeyService keyService;
    public final McpActionCache cache = new McpActionCache();
    public ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public InfrastructureConnectionRelationService relationService;
    public InfrastructureConnectionCoordinator connectionCoordinator;
    public InfrastructureConnectionResourceCountService resourceCountService;
    public InfrastructureUnifiedSearchQueryService unifiedSearchQueryService;
    public InfrastructureRedisKeyProbeService redisKeyProbeService;
    public io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService cloudMetadataService;
    public InfrastructureConfigPublishAuditService publishAuditService;
    public InfrastructureResourcePolicy resourcePolicy;
    public InfrastructureResourceCatalogMapper resourceCatalogMapper;
    public InfrastructureCatalogRuntime catalogRuntime;
    public InfrastructureResourceReadCache resourceReadCache =
            new InfrastructureResourceReadCache();
    public ConnectionExportAuthorizationService exportAuthorizationService;
    public ProductionExportProperties productionExportProperties;
    public InfrastructureRefreshPolicyView refreshPolicyView;
    public io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService resourceCloudDetailService;
    public ProductionExportGuard productionExportGuard;
    public InfrastructureAuditLogger auditLogger;
    public InfraSecurityAuditService securityAuditService;
    public InfrastructureConnectionScanFreshnessService scanFreshnessService;
    public InfrastructureResourceScanScheduler scanScheduler;
    public InfrastructureTopologyQueryService topologyQueryService;
    public InfrastructureConfigSnapshotStore configSnapshotStore;
    public McpToolInvoker.TaskCoordinator taskCoordinator;

    public McpActionServices(InfrastructurePlatformLinkService platformLinkService,
                             InfrastructureConnectionService connectionService,
                             InfrastructureResourceLocatorService resourceLocatorService,
                             InfrastructureConfigCenterService configCenterService,
                             InfrastructureUnifiedSearchDocMapper unifiedSearchMapper,
                             McpKeyService keyService) {
        this.platformLinkService = platformLinkService;
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.configCenterService = configCenterService;
        this.unifiedSearchMapper = unifiedSearchMapper;
        this.keyService = keyService;
    }
}

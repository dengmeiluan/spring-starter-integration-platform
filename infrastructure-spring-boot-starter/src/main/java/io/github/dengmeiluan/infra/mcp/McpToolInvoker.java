package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.core.UnifiedSearchQueryPlanner;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 把 MCP 工具调用派发到后端服务（三中心 + 统一搜索 + 会话）。
 *
 * <p>连接/资源只读查询：连接 list 不吃宿主会话（服务内部不依赖 currentUser）；
 * 资源 search 显式构造 {@link InfrastructureAccessScope}——viewAllowed 恒真（已前置校验权限），
 * configAllowed 取 API-key 权限集，避免外部接入借 MCP 越权到写域。
 * 权限按工具/动作粒度 fail-closed：认证通过 ≠ 有权看全部。
 *
 * <p>2026-11-19 P0 强化（对 LLM 调用方）：① 参数严格化——整数/枚举/参数名拼错一律
 * 返回 JSON-RPC INVALID_PARAMS 而不是静默回落默认值。静默回落对人是宽容，
 * 对模型是陷阱：它看到 200 会以为 pageSize:"abc" 生效了，然后在「为什么每页还是 20 条」
 * 上浪费整轮上下文。inputSchema 是 additionalProperties:true 的扁平表（全动作共用），
 * schema 层拦不住拼错，只能在 invoker 层按动作白名单拦。
 * ② infra_session 回显三档配额余量（60s/日/月），让模型撞 429 之前能预判、能节流。
 *
 * <p>2026-11-19 P1：{@code completion/complete} 的工具参数候选也从本类出
 * （completionArgumentNames / completionEnumValues / completionNamespaceIds）——候选与
 * 校验白名单是**同一份**常量，补全永远不会建议一个 invoker 会拒绝的参数。
 */
public class McpToolInvoker implements McpToolDispatcher {

    static final String CONNECTION_VIEW = "infra:connection:view";
    static final String CONNECTION_REFRESH = "infra:connection:refresh";
    /** 连接校验（只读探针）的权限：与页面 WS VERIFY 的 requireConfig 同源。 */
    static final String CONNECTION_CONFIG = "infra:connection:config";
    static final String RESOURCE_VIEW = "infra:resource-locator:view";
    static final String RESOURCE_CONFIG = "infra:resource-locator:config";
    static final String CONFIG_CENTER_VIEW = "infra:config:view";
    /** 2026-11-21 配置写路径：publish-config 的第二道权限门（REST /config-center/publish 双权同款）。 */
    static final String CONFIG_CENTER_WRITE = "infra:config:write";

    private final InfrastructurePlatformLinkService platformLinkService;
    private final InfrastructureConnectionService connectionService;
    private final InfrastructureResourceLocatorService resourceLocatorService;
    /**
     * 连接→资源/配置反查（2026-11-25，只读）。软注入：宿主/单测未装配时该动作明确
     * 返回 ACCESSIBLE=false，而不是「0 条」——「查不了」和「真的没有」是两件事。
     */
    private io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService relationService;
    /**
     * 单连接只读校验（2026-11-25，MCP verify）。软注入：未装配时该动作明确报
     * VERIFY_NOT_AVAILABLE，而不是假装「校验通过/不可达」。
     */
    private io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator connectionCoordinator;
    /**
     * 连接→资源计数（2026-11-25，census 清册）。软注入：未装配时清册照常返回连接与
     * 目录状态，但 resourceCount 全为 null 且 resourceAccessible=false——「不知道」，
     * 不是「0 项」。
     */
    private io.github.dengmeiluan.infra.core.InfrastructureConnectionResourceCountService resourceCountService;
    private final InfrastructureConfigCenterService configCenterService;
    /**
     * 2026-11-19 P0：统一搜索数据面（infra_unified_search）。可为 null（宿主未装配
     * PG 投影面/MCP 独立开门），null 时该工具明确拒绝而不是返回空结果——
     * 「空结果」会被模型当成「真没有」，误导方向。
     */
    private final InfrastructureUnifiedSearchDocMapper unifiedSearchMapper;
    /**
     * 2026-11-19 P0：session 动作回显配额余量用的查询面。可为 null（未装配密钥面），
     * null 时配额块如实标 enforced=false，不影响身份/权限回显。
     */
    private final McpKeyService keyService;
    /**
     * 2026-11-21 配置活桥（infra_unified_search 的 CONFIG 分组）：统一搜索的查询侧编排。
     * 可为 null（核心未装配时 QueryService bean 不存在），null 时 CONFIG 分组静默缺席
     * ——与 {@link InfrastructureUnifiedSearchQueryService#searchConfigObjects} 的
     * 「桥未装配=合法部署形态」同一语义，doc 侧结果照常返回。
     *
     * <p>刻意 setter 软注入而不是构造参数：构造链已被自动配置
     * （InfrastructureMcpAutoConfiguration#mcpToolDispatcher）钉死六参，为一个可缺的
     * 加分项改装配签名会让所有自定义 dispatcher 的宿主跟着改；{@code @Autowired(required=false)}
     * 由容器对 @Bean 产物统一后置处理，宿主不装配就不注入，测试直接 new 保持 null。
     */
    private InfrastructureUnifiedSearchQueryService unifiedSearchQueryService;
    /**
     * 2026-11-21 波9 W-J2：Redis 单 key 探活（infra_connections.redis-key-probe）。
     * 可为 null（核心未装配时该 @Component 不存在），null 时该 action 明确拒绝而不是
     * 返回空结果——与 {@code unifiedSearchQueryService} 同一条 setter 软注入判例：
     * 构造链被自动配置钉死，为一个可缺依赖改装配签名会让所有自定义 dispatcher 的
     * 宿主跟着改；{@code @Autowired(required=false)} 由容器对 @Bean 产物统一后置处理。
     */
    private InfrastructureRedisKeyProbeService redisKeyProbeService;

    /**
     * 云 OpenAPI 只读兜底（2026-11-27，infra_connections.cloud-api）。软注入：测试替身可不定。
     * 未装配时该动作结构化返回 available:false（不是「工具没实现」）。
     */
    private io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService cloudMetadataService;
    /**
     * 2026-11-22 波14 W-J3：发布审计查询面（infra_config_center.publish-audit）。可为
     * null（核心未装配时该 @Service 不存在——REST /publish-audit 同一依赖），null 时该
     * action 结构化返回 available:false（与 REST「宿主无 DataSource 只有 SPI 账」同语义，
     * 绝不报「工具没实现」也不伪造空流水）。判例同 {@link #redisKeyProbeService}：
     * 构造链被自动配置钉死，为一个可缺依赖改装配签名会让所有自定义 dispatcher 的宿主
     * 跟着改。
     */
    private InfrastructureConfigPublishAuditService publishAuditService;
    /**
     * 2026-11-22 RESOURCE/SOURCE 行级判据三件套（统一搜索 MCP 面接线）：与 REST 面
     * {@code InfrastructureUnifiedSearchQueryService#resolveResourceAuthz} **同一判据链**
     * 的依赖——policy.allowedCatalogScope → catalogMapper.selectAuthorizedSourceKeys。
     * 任一件可为 null（核心未装配/切片装配），null=判据不可得=RESOURCE/SOURCE 两组
     * fail-closed 丢弃（mapper 对 null 判据的语义就是这两类行整段丢弃，与 REST 面
     * 「判据链任一件缺席即降级」同语义，不放大可见性）。刻意 setter 软注入而非构造
     * 参数：判例同 {@link #unifiedSearchQueryService}（构造链被自动配置钉死六参，
     * 为可缺依赖改装配签名会让所有自定义 dispatcher 的宿主跟着改）。
     */
    private InfrastructureResourcePolicy resourcePolicy;
    private InfrastructureResourceCatalogMapper resourceCatalogMapper;
    private InfrastructureCatalogRuntime catalogRuntime;
    /** 生产导出 OAuth 票据（2026-11-24 软注入；核心未装配时 MCP 生产导出保持关闭）。 */
    private io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService exportAuthorizationService;
    /** 生产导出配置（软注入，同上）：allow-mcp-production-export 由宿主显式打开。 */
    private io.github.dengmeiluan.infra.export.ProductionExportProperties productionExportProperties;

    /**
     * source_key 形状（与 {@code InfrastructureResourceLocatorServiceImpl#LOCATOR_SOURCE_KEY}、
     * {@code InfrastructureUnifiedSearchQueryService#SOURCE_KEY_SHAPE} 同一判据：sha256 hex 64）。
     * 三处各自私有——跨包够不着，判据漂移由同名注释互相锚定（QueryService#sourceLabelOf
     * 的既定判例）。
     */
    private static final Pattern SOURCE_KEY_SHAPE = Pattern.compile("^[0-9a-f]{64}$");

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
        this.platformLinkService = platformLinkService;
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.configCenterService = configCenterService;
        this.unifiedSearchMapper = unifiedSearchMapper;
        this.keyService = keyService;
    }

    /**
     * 配置活桥软注入（理由见字段注释：构造链不动，宿主不装配不注入）。
     * REST 面的 QueryService 由核心装配（@ComponentScan），MCP 独立开门时不存在。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUnifiedSearchQueryService(
            InfrastructureUnifiedSearchQueryService unifiedSearchQueryService) {
        this.unifiedSearchQueryService = unifiedSearchQueryService;
    }

    /** Redis 单 key 探活软注入（理由见字段注释：核心未装配是合法部署形态）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRedisKeyProbeService(
            InfrastructureRedisKeyProbeService redisKeyProbeService) {
        this.redisKeyProbeService = redisKeyProbeService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudMetadataService(
            io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService cloudMetadataService) {
        this.cloudMetadataService = cloudMetadataService;
    }

    /** 刷新策略视图（2026-11-28）：REST /sources 与 MCP refresh-policy 同一判据，软注入。 */
    private io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView refreshPolicyView;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRefreshPolicyView(
            io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView refreshPolicyView) {
        this.refreshPolicyView = refreshPolicyView;
    }

    /** 资源级实时数据（2026-11-27）：已入库 TOPIC/消费组 → 云 OpenAPI 位点；REST 抽屉同链。 */
    private io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService resourceCloudDetailService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResourceCloudDetailService(
            io.github.dengmeiluan.infra.cloud.InfrastructureResourceCloudDetailService resourceCloudDetailService) {
        this.resourceCloudDetailService = resourceCloudDetailService;
    }

    /**
     * detail-panels 复用窗口的属性接线（软注入，判例同上方 setter）：宿主未提供属性对象时
     * 保留静态默认 15s。值 &lt;=0 = 关闭缓存（每次实时读中间件）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModuleProperties(InfrastructureModuleProperties properties) {
        if (properties != null && properties.getResourceCatalog() != null) {
            // 上界 = provider 下发的 ttlSeconds(60s)：复用窗口必须**短于**前端刷新周期，
            // 否则「真实时」的承诺被服务端缓存吃掉。配超了下界钳制而不是报错——
            // 属性配错不该让宿主起不来，但也不该让它静默越界。
            int seconds = properties.getResourceCatalog().getDetailPanelCacheSeconds();
            detailPanelCacheTtlMs = Math.min(DETAIL_PANEL_CACHE_MAX_SECONDS,
                    Math.max(0, seconds)) * 1000L;
        }
    }

    /** 发布审计查询面软注入（理由见字段注释——判例同 {@link #setRedisKeyProbeService}）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPublishAuditService(
            InfrastructureConfigPublishAuditService publishAuditService) {
        this.publishAuditService = publishAuditService;
    }

    /**
     * RESOURCE/SOURCE 行级判据三件套软注入（理由见字段注释——判例同
     * {@link #setUnifiedSearchQueryService}；参数形态与 REST 面
     * {@code InfrastructureUnifiedSearchQueryService#setResourceAuthzDeps} 逐字同款，
     * 装配语义两侧同源：容器对多参 {@code @Autowired(required=false)} 方法缺任一参数
     * 即整方法跳过，三件套要么全在要么全无）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResourceAuthzDeps(
            InfrastructureResourcePolicy resourcePolicy,
            InfrastructureResourceCatalogMapper resourceCatalogMapper,
            InfrastructureCatalogRuntime catalogRuntime) {
        this.resourcePolicy = resourcePolicy;
        this.resourceCatalogMapper = resourceCatalogMapper;
        this.catalogRuntime = catalogRuntime;
    }

    private io.github.dengmeiluan.infra.export.ProductionExportGuard productionExportGuard;
    private io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger auditLogger;
    private io.github.dengmeiluan.infra.audit.InfraSecurityAuditService securityAuditService;
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper =
            new com.fasterxml.jackson.databind.ObjectMapper();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProductionExportGateway(
            io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService exportAuthorizationService,
            io.github.dengmeiluan.infra.export.ProductionExportProperties productionExportProperties) {
        this.exportAuthorizationService = exportAuthorizationService;
        this.productionExportProperties = productionExportProperties;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProductionExportGuard(
            io.github.dengmeiluan.infra.export.ProductionExportGuard productionExportGuard) {
        this.productionExportGuard = productionExportGuard;
        if (productionExportGuard != null && this.productionExportProperties == null) {
            this.productionExportProperties = productionExportGuard.getProperties();
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAuditLogger(
            io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSecurityAuditService(
            io.github.dengmeiluan.infra.audit.InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setObjectMapper(com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        if (objectMapper != null) {
            this.objectMapper = objectMapper;
        }
    }

    /** 软注入（判例同 related）：单测手工构造 invoker 时不装配 → verify 动作诚实降级。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setConnectionCoordinator(
            io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator connectionCoordinator) {
        this.connectionCoordinator = connectionCoordinator;
    }

    /** 软注入（判例同控制器）：单测手工构造 invoker 时不装配 → related 动作诚实降级。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRelationService(
            io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService relationService) {
        this.relationService = relationService;
    }

    /** 软注入（判例同上）：未装配时 census 的 resourceCount 全为 null。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResourceCountService(
            io.github.dengmeiluan.infra.core.InfrastructureConnectionResourceCountService resourceCountService) {
        this.resourceCountService = resourceCountService;
    }

    /**
     * 连接元数据新鲜度（2026-11-25 census 第二层）。软注入：未装配时行内 scan 缺席
     * （= 不知道），清册其余字段照常。只读目录，不触达中间件。
     */
    private io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService scanFreshnessService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setScanFreshnessService(
            io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService scanFreshnessService) {
        this.scanFreshnessService = scanFreshnessService;
    }

    /**
     * 扫描调度器（2026-11-25 refresh-stale 选源执行）。软注入：未装配时动作明确拒绝，
     * 不假装「没有陈旧来源」。只用于测试域来源的限量重扫。
     */
    private io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler scanScheduler;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setScanScheduler(
            io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler scanScheduler) {
        this.scanScheduler = scanScheduler;
    }

    /** 异步任务协调接口（由 McpJsonRpcHandler 注入，供 infra_tasks 工具复用）。 */
    public interface TaskCoordinator {
        Map<String, Object> getTask(McpPrincipal principal, String taskId, boolean consume);
        Map<String, Object> listTasks(McpPrincipal principal, int limit);
        Map<String, Object> cancelTask(McpPrincipal principal, String taskId, String reason);
    }

    private io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService topologyQueryService;
    private io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore configSnapshotStore;
    private TaskCoordinator taskCoordinator;

    private final io.github.dengmeiluan.infra.mcp.handler.McpSessionHandler sessionHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpSessionHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpSearchHandler searchHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpSearchHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpTopologyHandler topologyHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpTopologyHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpPlatformLinkHandler platformLinkHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpPlatformLinkHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpAdminAndTaskHandler adminAndTaskHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpAdminAndTaskHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpConfigHandler configHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpConfigHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpConnectionHandler connectionHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpConnectionHandler(this);
    private final io.github.dengmeiluan.infra.mcp.handler.McpResourceHandler resourceHandler =
            new io.github.dengmeiluan.infra.mcp.handler.McpResourceHandler(this);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTopologyQueryService(
            io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService topologyQueryService) {
        this.topologyQueryService = topologyQueryService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setConfigSnapshotStore(
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore configSnapshotStore) {
        this.configSnapshotStore = configSnapshotStore;
    }

    public void setTaskCoordinator(TaskCoordinator taskCoordinator) {
        this.taskCoordinator = taskCoordinator;
    }

    public io.github.dengmeiluan.infra.core.InfrastructureTopologyQueryService getTopologyQueryService() {
        return topologyQueryService;
    }

    public io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore getConfigSnapshotStore() {
        return configSnapshotStore;
    }

    public TaskCoordinator getTaskCoordinator() {
        return taskCoordinator;
    }

    public InfrastructureConfigCenterService getConfigCenterService() {
        return configCenterService;
    }

    public InfrastructureResourceLocatorService getResourceLocatorService() {
        return resourceLocatorService;
    }

    /**
     * MCP v2 12 工具总路由门面：将调用按领域分派至 8 个独立领域 Handler。
     */
    @Override
    public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;
        if (McpToolRegistry.TOOL_SESSION.equals(tool)) {
            return sessionHandler.handle(principal, action, args);
        }
        if (McpToolRegistry.TOOL_SEARCH.equals(tool)) {
            return searchHandler.handle(principal, action, args);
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
        return invokeLegacy(tool, action, principal, args);
    }

    /** 底层数据面执行入口（供 8 个领域 Handler 委托既有成熟诊断/检视逻辑）。 */
    public Object invokeLegacy(String tool, String action, McpPrincipal principal, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;
        requireKnownArguments(tool, action, args);

        if ("infra_platform_links".equals(tool)) {
            if (platformLinkService == null) {
                // 与 infra_config_center 的 null 检查同理：不能报「action 不支持」——
                // 那会把「宿主只开 MCP、核心未装配」误导成「工具没实现」。明说缺什么。
                // （2026-11-16 真实宿主 boot 实证：MCP 独立开门是合法形态，本依赖必须可缺。）
                throw McpException.forbidden(
                        "平台链接模块未装配：infrastructure.enabled=false 时核心组件不装配，"
                                + "平台链接工具不可用；如需使用请开启基础设施核心装配");
            }
            if ("list".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return platformLinkPage(principal, args);
            }
            /*
             * 2026-11-20：单条平台链接单查（只读）。权限同 list（RESOURCE_VIEW）；从
             * service.list() 全量里按 id 精确取一条（链接表是小表，与 list 的内存过滤
             * 同判例——为 MCP 单独扩 findById 会让 REST/MCP 两条读路径分叉）。
             * 返回 VO 本体：秘钥面纪律不变——VO 结构性只有 hasSecret 位，明文任何
             * 路径都取不到。找不到按 keys-get 判例报 -32602。
             * 2026-11-21 波10 R181：命中行过 scopedPlatformLink 与 list 同款四档裁剪
             * （meta/endpoint 档 account=null）——单查若不裁，它就是 list 之外的后门。
             */
            if ("get".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                long id = requireLong(args, "id");
                for (InfrastructurePlatformLinkVO row : platformLinkService.list()) {
                    if (row != null && row.getId() != null && row.getId().longValue() == id) {
                        return scopedPlatformLink(principal, row);
                    }
                }
                throw McpException.invalidParams("id=" + id + " 不存在（已删除或从未创建）；"
                        + "可先用 infra_platform_links.list 按 keyword 过滤拿到正确的 id");
            }
            if ("create".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
                // 生产写禁令：MCP 永不得在生产建档
                McpProductionGuard.requireNonProductionPlatformLinkWrite(request);
                return platformLinkService.create(request);
            }
            if ("update".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
                Long id = requireLong(args, "id");
                // 生产写禁令：既有行与目标环境两侧都查（改到 qa 也是对生产行的写）
                McpProductionGuard.requireNonProductionPlatformLinkMutation(
                        platformLinkService, id, request);
                return platformLinkService.update(id, request);
            }
            if ("delete".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                long id = requireLong(args, "id");
                // 生产写禁令：删生产链接等同删除生产入口
                McpProductionGuard.requireNonProductionPlatformLinkMutation(
                        platformLinkService, id, null);
                platformLinkService.delete(id);
                Map<String, Object> deleted = new LinkedHashMap<String, Object>();
                deleted.put("deleted", id);
                return deleted;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_connections".equals(tool)) {
            if ("list".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                // 2026-11-19 刀1：响应从裸 VO 升级为 VO + nextCursor 的信封 Map
                //（漂移抗性见 McpListCursor 类注释；refresh 刻意不包——它是重写动作，
                // 刷完的数据从头翻才有意义，游标续页反而误导）。
                // 2026-11-20：信封内逐行按调用方 key 的 credentialScope 裁剪凭据坐标
                //（四档见 McpCredentialScope）——裁的是「凭据坐标」，目录可见性不动。
                // v3.3：域异常翻译出可行动错误（此前落 handler 兜底只剩 INTERNAL_ERROR）。
                return translateCatalogException(null, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return connectionsListResult(principal, args);
                    }
                });
            }
            /*
             * 实例视图（2026-11-25，只读）：与 infra_connections.list 同一份快照，按
             * (productType, instanceId) 去重成物理实例，行内带该实例下全部配置条目。
             * per-key 命名空间/环境作用域走**下推**（实例组数与条目数都是作用域内口径）；
             * 每行仍过 credentialPolicy.applyTo（带本动作字面量上下文）——凭据坐标不因
             * 换个视图就放宽。未标注 instanceId 的行各自成组并标 unassigned（不造假实例）。
             */
            if ("instances".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery iq =
                        new io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery();
                String ikw = str(args, "keyword");
                if (ikw != null) {
                    iq.setKeyword(ikw);
                }
                // 上限必须在「显式传值」时也生效：pageSize 500 直接下传会被 service 按 200
                // 钳，调用方看到 pageSize=500 却只回 200 条——同一类静默偏差。
                iq.setPageNum(integer(args, "pageNum", 1));
                iq.setPageSize(Math.min(integer(args, "pageSize", 100), 100));
                iq.setEnvironments(strings(args, "environments"));
                iq.setProductTypes(strings(args, "productTypes"));
                java.util.Set<String> allowNs = principal.getCredentialPolicy().getNamespaces();
                java.util.Set<String> allowEnv = principal.getCredentialPolicy().getEnvironments();
                io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO result =
                        connectionService.listInstances(iq,
                                allowNs == null ? null : new ArrayList<String>(allowNs),
                                allowEnv == null ? null : new ArrayList<String>(allowEnv));
                if (result != null && result.getInstances() != null) {
                    McpCredentialPolicy policy = principal.getCredentialPolicy();
                    java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO> scopedInstances =
                            new ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO>();
                    for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO group : result.getInstances()) {
                        java.util.List<InfrastructureConnectionVO> scopedRows = new ArrayList<InfrastructureConnectionVO>();
                        if (group.getRecords() != null) {
                            for (InfrastructureConnectionVO row : group.getRecords()) {
                                scopedRows.add(policy.applyTo(
                                        row, "infra_connections", "instances"));
                            }
                        }
                        String safeEndpointSummary = redactInstanceEndpointSummary(
                                policy, group, "infra_connections", "instances");
                        scopedInstances.add(io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO.builder()
                                .instanceKey(group.getInstanceKey())
                                .instanceId(group.getInstanceId())
                                .productType(group.getProductType())
                                .instanceName(group.getInstanceName())
                                .endpointSummary(safeEndpointSummary)
                                .environments(group.getEnvironments())
                                .connectionCount(group.getConnectionCount())
                                .healthyCount(group.getHealthyCount())
                                .unassigned(group.isUnassigned())
                                .records(scopedRows)
                                .build());
                    }
                    java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                    payload.put("instances", scopedInstances);
                    payload.put("total", result.getTotal());
                    payload.put("totalConnections", result.getTotalConnections());
                    payload.put("snapshotVersion", result.getSnapshotVersion());
                    payload.put("fromCache", result.isFromCache());
                    payload.put("cacheExpiresAt", result.getCacheExpiresAt());
                    payload.put("warnings", result.getWarnings());
                    payload.put("credentialScope", principal.getCredentialScope().wireName());
                    return payload;
                }
                return result;
            }
            /*
             * 单连接只读校验（2026-11-25）：连接 + 读元数据，不写任何中间件，结论回写
             * 记录表与投影（与页面「校验」同源）。**生产/未知环境 fail-closed**：用户口径
             * 「验证只能拿测试环境连接」，未知环境名按生产处理（与生产写护栏同判例）。
             */
            if ("verify".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                requirePermission(principal, CONNECTION_CONFIG);
                if (connectionCoordinator == null) {
                    throw McpException.invalidParams("VERIFY_NOT_AVAILABLE：宿主未装配连接校验能力");
                }
                String connectionId = str(args, "connectionId");
                if (connectionId == null || connectionId.trim().isEmpty()) {
                    throw McpException.invalidParams("参数 \"connectionId\" 必填（来自 list/get 回执）");
                }
                InfrastructureConnectionListVO page = findConnectionPage(principal, connectionId);
                InfrastructureConnectionVO row = null;
                for (InfrastructureConnectionVO record : page.getRecords()) {
                    if (connectionId.equals(record.getConnectionId())) {
                        row = record;
                        break;
                    }
                }
                if (row == null) {
                    throw McpException.invalidParams("connectionId 不存在");
                }
                if (McpProductionGuard.isProduction(row.getEnvironment())) {
                    throw McpException.invalidParams(
                            "生产连接不执行连通性校验（环境=" + row.getEnvironment()
                                    + "）：验证只允许测试域连接。生产可达性请用只读目录信息判断");
                }
                io.github.dengmeiluan.infra.core.ConnectionVerificationResult result;
                try {
                    result = connectionCoordinator.verifySingle(
                            "mcp-" + connectionId, connectionId, page.getSnapshotVersion());
                } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                    throw McpException.invalidParams("VERIFY_REJECTED: " + biz.getMessage());
                }
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("connectionId", connectionId);
                payload.put("environment", row.getEnvironment());
                payload.put("connectivityStatus", result.getConnectivityStatus());
                payload.put("reasonCode", result.getReasonCode());
                payload.put("message", result.getMessage());
                payload.put("latencyMs", Long.valueOf(result.getLatencyMs()));
                payload.put("verifiedAt", result.getVerifiedAt());
                String status = result.getConnectivityStatus() == null
                        ? "" : result.getConnectivityStatus().trim().toUpperCase(java.util.Locale.ROOT);
                payload.put("reachable",
                        "AVAILABLE".equals(status) || "REACHABLE".equals(status) ? Boolean.TRUE
                                : ("UNREACHABLE".equals(status) || "FAILED".equals(status)
                                        || "BLOCKED".equals(status) ? Boolean.FALSE : null));
                payload.put("note", "只读校验：仅连接并读取元数据，不写任何中间件；结论已回写目录");
                return payload;
            }
            /*
             * 连接→资源/配置反查（2026-11-25，只读）：回答「这条连接到底生成了哪些资源、
             * 由哪份配置定义」——用户要的「逐连接核对资源是否正常生成」就靠它。
             * 两个反查各有一处「不可得」语义，绝不能折成 0 条：
             *   - key 没有资源读权限 → resourceAccessible=false（看不见 ≠ 没有）
             *   - 查询异常 → resources/configs 为 null 且对应 *Available=false
             */
            if ("related".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                String connectionId = str(args, "connectionId");
                if (connectionId == null || connectionId.trim().isEmpty()) {
                    throw McpException.invalidParams("参数 \"connectionId\" 必填（来自 list/get 回执）");
                }
                // P0 作用域前置校验：受限 key 在触达反查服务前必须先确认该连接处于可见域内
                if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                    findConnectionRow(principal, connectionId);
                }
                int limit = Math.min(Math.max(integer(args, "limit", 200), 1), 500);
                java.util.Map<String, Object> payload = new java.util.LinkedHashMap<String, Object>();
                payload.put("connectionId", connectionId);
                boolean maySeeResources = principal.hasPermission(RESOURCE_VIEW);
                payload.put("resourceAccessible", Boolean.valueOf(maySeeResources));
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> relatedResources = null;
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> relatedConfigs = null;
                int resourceTotal = -1;
                boolean resourcesTruncated = false;
                if (relationService == null) {
                    payload.put("relationAvailable", Boolean.FALSE);
                    payload.put("note", "连接→资源反查未装配（宿主未提供 relationService）：不是「没有资源」");
                } else {
                    try {
                        if (maySeeResources) {
                            // 优先走 SQL LIMIT 下推分页（避免单库数万资源 OOM）；未 stub 分页方法时回落列表。
                            io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO pageVo =
                                    relationService.relatedResourcesPage(connectionId, limit, true);
                            if (pageVo != null) {
                                relatedResources = pageVo.getRows();
                                resourceTotal = pageVo.getTotal();
                                resourcesTruncated = pageVo.isTruncated();
                            }
                        }
                        relatedConfigs = relationService.relatedConfigs(connectionId);
                        payload.put("relationAvailable", Boolean.TRUE);
                    } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                        if (io.github.dengmeiluan.infra.core.InfrastructureConnectionServiceImpl
                                .isStoreFailure(biz)) {
                            throw McpException.internal("DATA_STORE_UNAVAILABLE "
                                    + "连接反查依赖的快照存储暂不可用（超时/中断），"
                                    + "本次未执行；请按 data.reasonCode 的节奏重试同一请求");
                        }
                        throw McpException.invalidParams("connectionId 不存在或已过期：" + connectionId);
                    }
                }
                java.util.List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> page =
                        relatedResources == null ? null
                                : (relatedResources.size() > limit
                                        ? new ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO>(
                                                relatedResources.subList(0, limit))
                                        : relatedResources);
                payload.put("resources", page);
                payload.put("configs", relatedConfigs);
                payload.put("resourceCount", Integer.valueOf(page == null ? -1 : page.size()));
                payload.put("resourcesTotal", Integer.valueOf(resourceTotal));
                payload.put("resourcesTruncated", Boolean.valueOf(resourcesTruncated));
                payload.put("limit", Integer.valueOf(limit));
                payload.put("configCount", Integer.valueOf(relatedConfigs == null ? -1 : relatedConfigs.size()));
                InfrastructureConnectionVO row = findConnectionRow(principal, connectionId);
                String connectivity = row.getConnectivityStatus();
                boolean verified = row.getLastVerifiedAt() != null;
                Boolean reachable = reachableOf(row);
                payload.put("connectivityStatus", connectivity);
                payload.put("lastVerifiedAt", row.getLastVerifiedAt());
                payload.put("healthState", row.getHealthState());
                payload.put("reachable", reachable);
                payload.put("reachabilityNote", verified
                        ? "reachable 来自最近一次连通校验（lastVerifiedAt）"
                        : "从未执行连通性校验：connectivityStatus=NOT_VERIFIED、reachable=null；"
                                + "healthState 是目录健康（解析/凭据/证明派生），不代表连接可达");
                payload.put("resourcesComplete", Boolean.valueOf(relatedResources != null && !resourcesTruncated));
                payload.put("configsComplete", Boolean.valueOf(relatedConfigs != null));
                return payload;
            }
            /*
             * 连接×资源清册（2026-11-25，只读）：一次调用回答「每条连接生成了多少资源、
             * 目录健康与最近校验如何」，取代逐条 related 的 N 次往返。计数走物化表
             * 按页批量取（一次 in(...)），行数与汇总都有界。
             */
            if ("census".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                return connectionCensusCached(principal, args);
            }
            if ("refresh".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, CONNECTION_VIEW);
                requirePermission(principal, CONNECTION_REFRESH);
                requireConfirm(args);
                InfrastructureConnectionQuery query = connectionQuery(args);
                // per-key ns 作用域（同 list 的下推判例：进 query 不后滤）。
                applyConnectionNamespaceScope(principal, query);
                // 生产写禁令（硬不变量）：environments 为空=全环境含生产，一律拒绝。
                McpProductionGuard.requireNonProductionConnectionRefresh(query);
                // refresh 返回的目录行与 list 同源：受限 key 刷完看到的行必须同款裁剪，
                // 否则「刷新」就是绕过 list 口径的后门。2026-11-22 波11 R192：带本分支
                // 字面量上下文（infra_connections/refresh）——scopeOverride 的 tool/action
                // 键据此命中（如只对 refresh 收窄、或 refresh 走基线而 get 收窄）。
                Object refreshed = trimmedRefreshResult(principal, connectionService.refresh(query),
                        "infra_connections", "refresh");
                invalidateCensusCache();
                return refreshed;
            }
            /*
             * 2026-11-20：单连接单查（只读）。与资源面 infra://connections/{connectionId}
             * 同一条「先搜后精确匹配」链（service 没有按 id 取单条的方法；keyword 检索
             * 一页 100 条再逐行比对 connectionId——命中不了就是不存在，绝不猜，猜错会把
             * A 连接的详情当 B 返回）。行必须过 McpCredentialScope.applyTo 同款裁剪：
             * 单查若绕过口径，它就是 list 之外的后门（生产红线）。回包带 credentialScope
             * 回显——受限档行内的 null 是「本 key 无权看」，不是「该连接没有」。
             */
            if ("get".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                String connectionId = str(args, "connectionId");
                if (connectionId == null || connectionId.isEmpty()) {
                    throw McpException.invalidParams("connectionId 必填");
                }
                return connectionGetResult(principal, connectionId);
            }
            /*
             * 2026-11-20：单连接校验历史（只读）。与 REST GET /{connectionId}/verification-history
             * 同一条链（service 直通），权限同 list 分支的 CONNECTION_VIEW。VO 的 status
             * 语义（AVAILABLE/NOT_CONFIGURED/…）由服务层如实给出，MCP 层不翻译——
             * 「留档面不可用」与「没校验过」是两个事实，翻译就丢信息。
             */
            if ("verification-history".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                String connectionId = str(args, "connectionId");
                if (connectionId == null || connectionId.isEmpty()) {
                    throw McpException.invalidParams("connectionId 必填");
                }
                if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                    findConnectionRow(principal, connectionId);
                }
                return connectionService.verificationHistory(connectionId);
            }
            /*
             * 2026-11-21 波9 W-J2：Redis 单 key 探活（只读）。与 REST POST
             * /connections/{connectionId}/redis-key/probe 同一条链（service 直通），
             * 权限同 list 的 CONNECTION_VIEW。EXISTS/TYPE/TTL 三个 O(1) 只读命令，
             * 不发 KEYS/SCAN 等枚举命令（service 侧安全守卫钉住）；测试环境限定
             * （dev/qa/uat）也在 service 侧承担——prod 连接如实返回 outcome=
             * POLICY_BLOCKED，MCP 层不绕过也不重复第二套判定。
             */
            /*
             * 2026-11-27 云 OpenAPI 只读兜底（infra_connections.cloud-api）：
             * 控制台不可达时用厂商 OpenAPI 拿实例/Topic/消费组/队列元数据。
             * 只读动作族：operation ∈ availability|instances|topics|consumer-groups|queues|virtual-hosts|consumers
             * |deployments|jobs|deployment-detail|job-detail（后四个为 Ververica/Flink）；
             * 凭据按 environment 取域（prod/prd → prod，其余 test），未配置结构化 available:false。
             * 无任何写路径，也不吃 allow-write/confirm（与 redis-key-probe 同判例）。
             */
            if ("cloud-api".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                if (cloudMetadataService == null) {
                    throw McpException.forbidden(
                            "云 OpenAPI 兜底服务未装配：infrastructure.enabled=false 时不装配"
                                    + "（InfrastructureCloudMetadataService），该动作不可用");
                }
                String operation = str(args, "operation");
                if ("availability".equalsIgnoreCase(operation)) {
                    return cloudMetadataService.availability();
                }
                try {
                    return cloudMetadataService.query(
                            str(args, "provider"), str(args, "product"), operation, args);
                } catch (IllegalArgumentException e) {
                    throw McpException.invalidParams(e.getMessage());
                }
            }
            if ("redis-key-probe".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                if (redisKeyProbeService == null) {
                    throw McpException.forbidden(
                            "Redis 单 key 探活未装配：infrastructure.enabled=false 时核心组件"
                                    + "（InfrastructureRedisKeyProbeService）不装配，该动作不可用；"
                                    + "如需使用请开启基础设施核心装配");
                }
                final String key = requireText(args, "key");
                String connectionId = str(args, "connectionId");
                if (connectionId != null && !connectionId.trim().isEmpty()) {
                    connectionId = connectionId.trim();
                    // P0 作用域硬校验：先过可见域判定，再触达探活服务，绝不探查圈外连接
                    if (principal.getCredentialPolicy().hasConnectionScopeRestriction()) {
                        findConnectionRow(principal, connectionId);
                    } else {
                        InfrastructureConnectionVO direct = connectionService.findById(connectionId);
                        if (direct != null && !principal.getCredentialPolicy().connectionVisible(direct)) {
                            throw McpException.invalidParams("connectionId=\"" + connectionId
                                    + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                                    + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
                        }
                    }
                    return redisKeyProbeService.probe(connectionId, key).toVO();
                }
                // 便捷查找：省略 connectionId 时允许按可选 (environment, keyword) 在可见 REDIS 连接中定位
                String env = str(args, "environment");
                String keyword = str(args, "keyword");
                if ((env == null || env.trim().isEmpty()) && (keyword == null || keyword.trim().isEmpty())) {
                    throw McpException.invalidParams(
                            "connectionId 必填（或提供 environment/keyword 定位可见 Redis 连接）");
                }
                return probeRedisByLookup(principal, key, env, keyword);
            }
            /*
             * 2026-11-24 + P0 生产导出安全加固：DBX 一键导入配置（只读）。
             * 生产行放行必须同时满足：
             *   1. superAdmin 权限（infra:connection:export-production）；
             *   2. ProductionExportGuard 已装配且 enabled=true；
             *   3. 具备 clientIp 时必须命中 allowedCidrs（allowMcpProductionExport 无有效 IP 一律 fail-closed）；
             *   4. OAuth 一次性 exportToken 或 allowMcpProductionExport=true；
             *   5. 可选 encryptForKeyId 用授权机器 RSA 公钥做 RSA-OAEP-256 + AES-256-GCM 混合加密；
             *   6. 生产导出尝试（成败均）落 InfrastructureAuditLogger 审计。
             */
            if ("dbx-config".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                return invokeDbxConfig(principal, tool, action, args);
            }
            if ("connection-impact".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                return invokeConnectionImpact(principal, args);
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_resources".equals(tool)) {
            if ("search".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                // 2026-11-19 刀1：同 connections.list，PageResult + nextCursor 信封。
                // v3.3：域异常必须翻成可行动错误——此前未捕获会落到 handler 的
                // catch(RuntimeException)，agent 只看到无信息的 INTERNAL_ERROR。
                return translateCatalogException(null, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return resourcesSearchCached(principal, args);
                    }
                });
            }
            if ("refresh-single".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                String resourceKey = str(args, "resourceKey");
                if (resourceKey == null || resourceKey.isEmpty()) {
                    throw McpException.invalidParams("resourceKey 必填");
                }
                // 生产写禁令：以资源实际位置判定（不信调用方自报环境），查不到也拒绝。
                McpProductionGuard.requireNonProductionResourceRefresh(
                        resourceLocatorService, resourceKey, resourceScope(principal));
                /*
                 * 2026-11-21 判例：结构化返回一律对象——回执字符串包 {message}。
                 * zcode 官方 SDK 严格校验「声明 outputSchema 的工具，tools/call 必须
                 * 带 structuredContent」（真机 E2E 断连），裸字符串挂不出对象本体；
                 * {message} 对 agent 也更可解析（不用猜 text 是回执还是错误文案）。
                 */
                Map<String, Object> receipt = new LinkedHashMap<String, Object>();
                receipt.put("message", resourceLocatorService.refreshSingleResource(
                        resourceKey, resourceScope(principal)));
                invalidateCensusCache();
                return receipt;
            }
            /*
             * 陈旧来源定向刷新（2026-11-25，2.0.159）。回答「哪些连接/来源的元数据旧了、
             * 只刷那些、别全量重扫」：按扫描状态判新旧（无状态行 = 从未扫描也算旧），
             * 最旧优先限量重扫，退避中的失败源跳过。dryRun=true 只给计划不扫中间件。
             *
             * 生产写禁令（硬不变量）：environments 只允许 dev/qa/uat——prod 或未知环境
             * 在 MCP 层先拒（-32003，报文点明允许集），scheduler 侧再兜一道；生产元数据
             * 由只读观测节奏负责，绝不从这里触发任何生产数据面动作。
             */
            if ("refresh-stale".equals(action)) {
                boolean dryRun = bool(args, "dryRun", false);
                if (dryRun) {
                    requirePermission(principal, RESOURCE_VIEW);
                    requirePermission(principal, RESOURCE_CONFIG);
                } else {
                    requireWrite(principal);
                    requirePermission(principal, RESOURCE_CONFIG);
                    requireConfirm(args);
                }
                Set<String> environments = new LinkedHashSet<String>(strings(args, "environments"));
                for (String environment : environments) {
                    if (!io.github.dengmeiluan.infra.core.EnvironmentDomains
                            .isTestEnvironment(environment)) {
                        throw McpException.forbidden("生产写禁令：refresh-stale 只接受 dev/qa/uat，"
                                + "收到 environment=\"" + environment + "\"。生产元数据由只读观测"
                                + "节奏负责，本动作不会对生产数据面发起任何操作。");
                    }
                }
                if (scanScheduler == null) {
                    throw new McpException(-32003, "扫描调度器未装配（refresh-stale 不可用）："
                            + "这是宿主装配问题，不是「没有陈旧来源」；请宿主确认 resource-catalog"
                            + " 已启用并重启。");
                }
                final Set<String> onlySourceKeys =
                        new LinkedHashSet<String>(strings(args, "sourceIds"));
                final int olderThanSeconds = integer(args, "olderThanSeconds", 1800);
                final int maxSources = integer(args, "maxSources", 5);
                final boolean planOnly = dryRun;
                try {
                    Object refreshed = scanScheduler.refreshStaleSources(
                            environments.isEmpty() ? null : environments,
                            olderThanSeconds, maxSources,
                            onlySourceKeys.isEmpty() ? null : onlySourceKeys, planOnly);
                    if (!planOnly) {
                        invalidateCensusCache();
                    }
                    return refreshed;
                } catch (InfrastructureCatalogException ex) {
                    throw catalogToRpc(ex, null);
                }
            }
            /*
             * 2026-11-20：来源声明（只读）。与 REST GET /resource-locator/sources 同一条链
             * （service 直通 + 同款 accessScope 派生）；sourceId 是 MCP 侧补的精确过滤
             * （REST 面无此参数）——来源表是小表，内存过滤即可，与 platform_links.list
             * 的 keyword 内存过滤同判例。无命中返回空数组而非报错（「没有这个来源」
             * 是正常结果不是错误）。
             */
            if ("sources".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                /*
                 * 2026-11-21 判例：清单类返回包 {items,count}（结构化返回一律对象）。
                 * service 返回 null（数据面缺席的旧透传语义）在信封层归一为空列表：
                 * structuredContent 必须对得上自身 outputSchema（items 声明为 array，
                 * 不容 null）；REST /resource-locator/sources 不走这条链，形状未动。
                 */
                return listEnvelope(resourceSources(args, resourceScope(principal)));
            }
            /*
             * 2026-11-28：刷新策略只读快照（与 REST /resource-locator/sources 的 refreshPolicy
             * 同一组件）。AI 调用方同样会问「为什么 QUEUE/连接 没更新」——答案在配置
             * （stale-refresh 默认关），MCP 必须能答，不能只让 REST 有。
             */
            if ("refresh-policy".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                if (refreshPolicyView == null) {
                    Map<String, Object> unknown = new LinkedHashMap<String, Object>();
                    unknown.put("known", Boolean.FALSE);
                    return unknown;
                }
                return refreshPolicyView.snapshot();
            }
            /*
             * 2026-11-20：单资源单查（只读）。与资源面 infra://resources/{resourceKey} 同一条
             * service.detail 链（access scope 由 key 权限派生，与 refresh-single 同款派生），
             * 返回 detail VO 本体（resource 分组行 + locations 所在位置 + 结构变体/扫描态）。
             * 查不到（detail/resource 为 null）按 keys-get 判例报 -32602：参数指向的对象
             * 不存在是参数问题。资源面同款 null 判定（resourceDetail 的 -32002 分支）。
             */
            if ("get".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = str(args, "resourceKey");
                if (resourceKey == null || resourceKey.isEmpty()) {
                    throw McpException.invalidParams("resourceKey 必填");
                }
                // 2026-11-24：service 对「查无此键」是**抛域异常**而不是返回 null——此前
                // 这里直通调用，RESOURCE_NOT_FOUND 落到 handler 兜底成 -32603 BIZ_ERROR，
                // 与工具描述（-32602）和面板族五个动作的口径不一致（真实宿主实测）。
                // 接同一翻译层：404→-32602，403→-32003，底座未就绪→-32603 带可行动文案。
                InfrastructureResourceDetailVO detail = (InfrastructureResourceDetailVO)
                        translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                            @Override
                            public Object get() {
                                return resourceLocatorService.detail(
                                        resourceKey, resourceScope(principal));
                            }
                        });
                if (detail == null || detail.getResource() == null) {
                    throw McpException.invalidParams("resourceKey=\"" + resourceKey
                            + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）；"
                            + "可先用 infra_resources.search 按 keyword 检索拿到正确的 resourceKey");
                }
                return detail;
            }
            /*
             * 2026-11-27：`hosting` 专门回答「这个资源在哪个实例」。
             * 目录里的 TABLE/TOPIC 常从 Nacos 配置文本里识别，locations 只记配置实例（mse-*），
             * 直接读 locations[0] 会答成「在 qa2-config-nacos」——这是错答案。本动作把位置
             * 分成 direct（真实直连实例）与 configDerived（配置文本派生）两类，并给 verdict/hint：
             * DIRECT = 可直接在该实例查；CONFIG_ONLY = 仅配置文本识别，尚未在任何直连实例入库。
             */
            if ("hosting".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = requireResourceKeyArg(args);
                InfrastructureResourceDetailVO detail = (InfrastructureResourceDetailVO)
                        translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                            @Override
                            public Object get() {
                                return resourceLocatorService.detail(
                                        resourceKey, resourceScope(principal));
                            }
                        });
                if (detail == null || detail.getResource() == null) {
                    throw McpException.invalidParams("resourceKey=\"" + resourceKey
                            + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）");
                }
                return hostingView(resourceKey,
                        detail.getResource().getResourceType() == null
                                ? "" : detail.getResource().getResourceType().name(),
                        detail.getResource().getLogicalResourceName(),
                        detail.getLocations(), detail.getRelatedConnections());
            }
            /*
             * 2026-11-21：资源详情面板族五个只读 action（REST /resource-locator/{resourceKey}/
             * 下的 table-metadata / topic-config / consumer-group-detail / index-mapping /
             * detail-panels 此前零 MCP 暴露——agent 查不到「这张表什么结构」「这个 topic
             * 什么配置」）。复用同一条 service 链与同款 resourceScope 派生（与 get 分支
             * 同判例），权限同 search/get 的 RESOURCE_VIEW。服务层按资源类型前置校验
             * （table-metadata→TABLE、topic-config→TOPIC、consumer-group-detail→
             * CONSUMER_GROUP、index-mapping→INDEX、detail-panels→面板注册表 supports），
             * 域异常经 translateCatalogException 按 REST 的 400/403/404 语义就近翻译。
             */
            if ("table-metadata".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                String resourceKey = requireResourceKeyArg(args);
                String rawVariant = str(args, "structureVariantId");
                final String variant = (rawVariant == null || rawVariant.trim().isEmpty())
                        ? null : rawVariant.trim();
                final String key = resourceKey;
                final String environment = str(args, "environment");
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return resourceLocatorService.tableMetadata(
                                key, variant, environment, resourceScope(principal));
                    }
                });
            }
            if ("table-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeTableInspect(principal, args);
            }
            if ("topic-health".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeTopicHealth(principal, args);
            }
            if ("consumer-group-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeConsumerGroupInspect(principal, args);
            }
            if ("table-schema-diff".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeTableSchemaDiff(principal, args);
            }
            if ("database-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeDatabaseInspect(principal, args);
            }
            if ("index-inspect".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return invokeIndexInspect(principal, args);
            }
            if ("topic-config".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        // 2026-11-27：定义端点同样真实读中间件（Kafka describe）——纳入
                        // 15s 复用，把「超 2s 转异步」的常态调用拉回同步。
                        return definitionCached(principal, "TOPIC_CONFIG", resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return resourceLocatorService.topicConfigs(
                                                resourceKey, resourceScope(principal));
                                    }
                                });
                    }
                });
            }
            if ("consumer-group-detail".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return definitionCached(principal, "CONSUMER_GROUP_DETAIL", resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return resourceLocatorService.consumerGroupDetails(
                                                resourceKey, resourceScope(principal));
                                    }
                                });
                    }
                });
            }
            if ("index-mapping".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final String environment = str(args, "environment");
                final String normalizedEnv = environment == null ? "" : environment.trim().toLowerCase(java.util.Locale.ROOT);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        String kind = normalizedEnv.isEmpty() ? "INDEX_MAPPING" : "INDEX_MAPPING|env=" + normalizedEnv;
                        Object raw = definitionCached(principal, kind, resourceKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        if (normalizedEnv.isEmpty()) {
                                            return resourceLocatorService.indexMapping(
                                                    resourceKey, resourceScope(principal));
                                        }
                                        return resourceLocatorService.indexMapping(
                                                resourceKey, environment.trim(), resourceScope(principal));
                                    }
                                });
                        return enrichIndexMappingWithSettings(raw, normalizedEnv.isEmpty() ? null : environment.trim());
                    }
                });
            }
            /*
             * 2026-11-27 资源级实时数据（infra_resources.cloud-detail）：resourceKey → 资源目录里的
             * 云坐标（regionId/instanceId/环境）→ 厂商 OpenAPI 实时 Topic/消费组/位点。
             * 厂商/产品未指定时按候选表逐个试（attempts 留证）；无云坐标不发起云调用。只读。
             */
            if ("cloud-detail".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                if (resourceCloudDetailService == null) {
                    throw McpException.forbidden(
                            "资源级云实时数据未装配：infrastructure.enabled=false 时该动作不可用");
                }
                final String resourceKey = requireResourceKeyArg(args);
                try {
                    return resourceCloudDetailService.detail(
                            resourceKey, str(args, "operation"), str(args, "topic"), str(args, "groupId"),
                            str(args, "provider"), str(args, "product"), str(args, "environment"),
                            resourceScope(principal));
                } catch (IllegalArgumentException e) {
                    throw McpException.invalidParams(e.getMessage());
                }
            }
            if ("detail-panels".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final String environment = str(args, "environment");
                final boolean refresh = bool(args, "refresh", false);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return detailPanelsCached(principal, resourceKey, environment, refresh);
                    }
                });
            }
            /*
             * 2026-11-21 波9 W-J2（registry 欠账回收）：资源只读探针族三支——
             * REST POST /resource-locator/{verify,live-search,console-link} 的
             * MCP 直通。权限与 REST @PreAuthorize 同构：verify/live-search 双权
             * （view + config），console-link 仅 view。只读探针不是写动作：不吃
             * allow-write 总闸、不收 confirm（只读 action 收 confirm 说明调用端
             * 拼错了动作，白名单层已拦）。域异常经 translateCatalogException 按
             * REST 的 400/403/404 语义就近翻译（与详情面板族同判例）。
             */
            if ("verify".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                requirePermission(principal, RESOURCE_CONFIG);
                final String resourceKey = requireResourceKeyArg(args);
                String scope = str(args, "scope");
                if (scope == null || scope.isEmpty()) {
                    throw McpException.invalidParams(
                            "scope 必填（RESOURCE_ONLY=只探资源本身 / "
                                    + "ALL_LOCATIONS=探全部所在位置，与 REST verify 的 scope 同枚举）");
                }
                final InfrastructureVerifyScope verifyScope =
                        enumValue(InfrastructureVerifyScope.class, "scope", scope);
                final InfrastructureResourceVerifyRequest request =
                        new InfrastructureResourceVerifyRequest();
                request.setResourceKey(resourceKey);
                request.setScope(verifyScope);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return resourceLocatorService.verify(request, resourceScope(principal));
                    }
                });
            }
            if ("live-search".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                requirePermission(principal, RESOURCE_CONFIG);
                final String keyword = requireText(args, "keyword");
                final String environment = requireText(args, "environment");
                /*
                 * 非 prod 限定是 REST 侧语义（DTO @Pattern dev|qa|uat），MCP 面同样保：
                 * prod 在本层按参数问题 -32602 拒下（对齐 REST 的 400），service 层
                 * requireLiveSearchEnvironment → SCOPE_FORBIDDEN 仍是兜底——两层都
                 * 不放行生产，不存在「MCP 绕过 REST 守卫」的路径。
                 */
                requireChoice("environment", environment, LIVE_SEARCH_ENVIRONMENTS);
                final InfrastructureProductType productType = enumValue(
                        InfrastructureProductType.class, "productType",
                        requireText(args, "productType"));
                final InfrastructureResourceType resourceType = enumValue(
                        InfrastructureResourceType.class, "resourceType",
                        requireText(args, "resourceType"));
                final InfrastructureResourceLiveSearchRequest request =
                        new InfrastructureResourceLiveSearchRequest();
                request.setKeyword(keyword);
                request.setEnvironment(environment);
                request.setProductType(productType);
                request.setResourceType(resourceType);
                /*
                 * 域异常翻译：live-search 不按 resourceKey 定位（catalogToRpc 的
                 * 「resourceKey=… 不存在」措辞在这里会说谎），按错误码就近翻译——
                 * INVALID_REQUEST → -32602（参数/组合不合法）、SCOPE_FORBIDDEN →
                 * -32003（环境/位置超范围，含服务层 prod 兜底拒）、其余数据面错误
                 * → -32603 带域码名（稍后重试或换来源）。
                 */
                try {
                    return resourceLocatorService.liveSearch(request, resourceScope(principal));
                } catch (InfrastructureCatalogException ex) {
                    if (ex.getErrorCode() == InfrastructureCatalogErrorCode.INVALID_REQUEST) {
                        throw McpException.invalidParams(
                                "INVALID_REQUEST：live-search 的参数组合不合法"
                                        + "（keyword 长度/形态、environment∈dev|qa|uat、"
                                        + "productType/resourceType 组合；可先用 infra_resources.search 确认坐标）");
                    }
                    if (ex.getErrorCode() == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN) {
                        throw McpException.forbidden(
                                "范围被拒（SCOPE_FORBIDDEN）：live-search 仅限非生产环境"
                                        + "（dev|qa|uat），且该环境/产品组合须在本 key 的可见范围内");
                    }
                    throw McpException.internal(
                            "数据面错误 " + ex.getErrorCode().name() + "："
                                    + ex.getErrorCode().getSafeMessage());
                }
            }
            if ("console-link".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                final String resourceKey = requireResourceKeyArg(args);
                final InfrastructureConsolePageType pageType = enumValue(
                        InfrastructureConsolePageType.class, "pageType",
                        requireText(args, "pageType"));
                final InfrastructureConsoleLinkRequest request =
                        new InfrastructureConsoleLinkRequest();
                request.setResourceKey(resourceKey);
                request.setPageType(pageType);
                return translateCatalogException(resourceKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return resourceLocatorService.consoleLink(request, resourceScope(principal));
                    }
                });
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_config_center".equals(tool)) {
            // 服务配置中心：十一个只读 action 全部要求 infra:config:view；
            // publish-config / delete-config 是两个写动作（allow-write + infra:config:write
            // + confirm，2026-11-21 配置写路径 / 波10 DELETE 链，生产拒由服务层承担）。
            if (configCenterService == null) {
                // 不能报「action 不支持」——那会把「运维忘开配置中心」误导成「工具没实现」，
                // 排查方向直接跑偏。明说是未启用。
                throw McpException.forbidden(
                        "服务配置中心未启用：请在宿主配置 infrastructure.config-center.enabled=true");
            }
            if ("list-namespaces".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                /*
                 * per-key ns 作用域边界（2026-11-21）：list-namespaces/list-groups 是
                 * 跨命名空间的全局索引，不按 policy.namespaces 过滤（索引行只有目录事实，
                 * 无内容）；作用域的执行点在**带 namespaceId 参数的具体 action**（分派前
                 * requireConfigNamespaceAllowed fail-closed）。这里不滤也不受限于索引面
                 * ——但受限于命名空间内的每一步下钻。
                 */
                // 2026-11-21 判例：清单类返回包 {items,count}（结构化返回一律对象，
                // zcode 严格校验 structuredContent 必须对得上 outputSchema）。
                return listEnvelope(configCenterService.listNamespaces());
            }
            if ("list-groups".equals(action)) {
                /*
                 * 2026-11-19：跨命名空间的分组索引（服务端 60s TTL 缓存）。
                 * 为什么单独给这个 action：外部调用方最常问「有哪些分组 / 某关键字下有哪些分组」，
                 * 而 list-configs 需要先知道 namespaceId 且只返回 Data ID——两者不能互相替代。
                 * 2026-11-21：返回包 {items,count} 信封（同 list-namespaces 判例）。
                 * ns 作用域边界同 list-namespaces：全局索引不滤（见上一分支注释）。
                 */
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return listEnvelope(configCenterService.listGroups(str(args, "keyword")));
            }
            if ("list-configs".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String namespaceId = str(args, "namespaceId");
                if (namespaceId == null || namespaceId.isEmpty()) {
                    throw McpException.invalidParams("namespaceId 必填");
                }
                requireConfigNamespaceAllowed(principal, namespaceId);
                try {
                    return configCenterService.listConfigs(namespaceId, str(args, "group"),
                            str(args, "keyword"), integer(args, "pageNum", 1),
                            integer(args, "pageSize", 50));
                } catch (InfrastructureConfigCenterException ex) {
                    // 2026-11-21 波10 P1-1：读动作域异常收口（同 history/listeners 判例）——
                    // 裸抛落 handler 的 INTERNAL_ERROR 固定文案后，调用方连
                    // NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT 都分辨不出
                    throw configCenterFailureToRpc(ex);
                }
            }
            if ("get-config".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String namespaceId = str(args, "namespaceId");
                String dataId = str(args, "dataId");
                if (namespaceId == null || namespaceId.isEmpty()) {
                    throw McpException.invalidParams("namespaceId 必填");
                }
                if (dataId == null || dataId.isEmpty()) {
                    throw McpException.invalidParams("dataId 必填");
                }
                requireConfigNamespaceAllowed(principal, namespaceId);
                // 2026-11-20 G1：受限凭据档（非 full）一律过生产纪律脱敏——服务层只对
                // 生产命名空间打码，非生产 *_conn.properties 的 passwd= 明文会原样出参，
                // 受限档 key 只要带 infra:config:view 就能读到，这是「密码永不透出 MCP 面」
                // 铁令的旁路。full 档零变化（联调看真值是既定取舍）。
                // 2026-11-21：回执补 md5（publish-config 乐观锁的取码通道）——对**本 key
                // 实际拿到的 content**（脱敏/截断后）计算，与 REST GET /config 的 ETag 头
                // 同算法同值；受限档 md5 与远端原文必不等 → 发布恒冲突（fail-closed 是设计）。
                try {
                    return withContentMd5(maskedConfigContent(principal,
                            configCenterService.getConfig(namespaceId, str(args, "group"), dataId)));
                } catch (InfrastructureConfigCenterException ex) {
                    // 2026-11-21 波10 P1-1：CONFIG_NOT_FOUND 是取码通道的语义成员
                    //（取不到 md5 就没有后续 publish/delete），裸抛会把它淹进
                    // INTERNAL_ERROR 固定文案——收口保稳定码
                    throw configCenterFailureToRpc(ex);
                }
            }
            if ("get-configs".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterBatchGet(principal, args);
            }
            if ("publish-config".equals(action)) {
                /*
                 * 2026-11-21 配置写路径：发布一份配置全文（唯一写动作）。
                 * 门禁四道与 REST POST /config-center/publish 的双权同构：allow-write
                 * （key 总闸）+ infra:config:write（域权限；view 已由本工具分支共性把住）
                 * + per-key ns 作用域（带 namespaceId 的 action 分派前判定）+ confirm=true
                 * （缺 -32602，判例 :2233-2239）。生产拒不在 MCP 层重复——服务层按
                 * 「生产命名空间且 allow-publish-production=false → PRODUCTION_PUBLISH_FORBIDDEN」
                 * 承担（REST/MCP 同一条链，McpProductionGuard 的硬不变量不覆盖这条）。
                 * PUBLISH_CONFLICT → -32603 如实带码（JSON-RPC 无 409 家族；语义=刷新重试，
                 * 不是要上报的事故）。content 绝不回显、绝不进审计（argsDigest 整值打码）。
                 */
                requireWrite(principal);
                requirePermission(principal, CONFIG_CENTER_VIEW);
                requirePermission(principal, CONFIG_CENTER_WRITE);
                String namespaceId = requireText(args, "namespaceId");
                String dataId = requireText(args, "dataId");
                String content = requireText(args, "content");
                String baseMd5 = requireText(args, "baseMd5");
                requireConfigNamespaceAllowed(principal, namespaceId);
                requireConfirm(args);
                // P0 绝对红线：无论宿主配置如何，MCP 永远禁止向生产/public/未知命名空间写入配置
                McpProductionGuard.requireNonProductionConfigWrite(namespaceId, configCenterService);
                InfrastructureConfigPublishRequest request = new InfrastructureConfigPublishRequest();
                request.setNamespaceId(namespaceId);
                request.setGroup(str(args, "group"));
                request.setDataId(dataId);
                request.setContent(content);
                request.setBaseMd5(baseMd5);
                // 2026-11-22 灰度发布（betaIps 全链）：可选透传（缺省 null=正式发布）。
                // 形态校验/守卫链/审计 BETA 标记全在 service 层（与 REST 同一条链，
                // MCP 面不重复裁决——同门判例）；本层只保证「不认识的形态原样交给
                // service 拒」，绝不在 MCP 层静默丢弃 betaIps（那会把灰度变成全量）。
                request.setBetaIps(str(args, "betaIps"));
                InfrastructureConfigPublishResult published;
                try {
                    published = configCenterService.publish(request);
                } catch (InfrastructureConfigCenterException ex) {
                    throw publishFailureToRpc(ex);
                }
                // R143：全分支 Map。回执只回坐标 + 新 md5（下一次的 baseMd5）+ 服务端时刻，
                // content 结构性不回显。
                Map<String, Object> receipt = new LinkedHashMap<String, Object>();
                receipt.put("namespaceId", published.getNamespaceId());
                receipt.put("group", published.getGroup());
                receipt.put("dataId", published.getDataId());
                receipt.put("md5", published.getMd5());
                receipt.put("publishedAtEpochMs", Long.valueOf(published.getPublishedAtEpochMs()));
                return receipt;
            }
            if ("delete-config".equals(action)) {
                /*
                 * 2026-11-21 波10 DELETE 链：删除一份配置。门禁四道与 publish-config
                 * 完全镜像：allow-write（key 总闸）+ infra:config:write（域权限，view 已由
                 * 分支共性把住）+ per-key ns 作用域 + confirm=true。生产拒删由服务层承担
                 * （独立开关 allow-delete-production，与 allow-publish-production 分开）。
                 *
                 * expectedMd5 在 MCP 面**必传**（REST 面可空）：REST 的空=无锁删除是
                 * UI 流程里「用户看着原文点删除」的明知而为；模型调用没有这个语境——
                 * 漏传这一道就等于允许模型盲删任意版本（调用方看不到的并发修改会一起
                 * 被删掉）。取码通道与 publish 同源：get-config/get-configs 回执的 md5。
                 * DELETE_CONFLICT → -32603 如实带码（语义=重取 md5 再试或放弃）。
                 */
                requireWrite(principal);
                requirePermission(principal, CONFIG_CENTER_VIEW);
                requirePermission(principal, CONFIG_CENTER_WRITE);
                String namespaceId = requireText(args, "namespaceId");
                String dataId = requireText(args, "dataId");
                String expectedMd5 = requireText(args, "expectedMd5");
                requireConfigNamespaceAllowed(principal, namespaceId);
                requireConfirm(args);
                // P0 绝对红线：无论宿主配置如何，MCP 永远禁止删除生产/public/未知命名空间配置
                McpProductionGuard.requireNonProductionConfigWrite(namespaceId, configCenterService);
                InfrastructureConfigDeleteRequest request = new InfrastructureConfigDeleteRequest();
                request.setNamespaceId(namespaceId);
                request.setGroup(str(args, "group"));
                request.setDataId(dataId);
                request.setExpectedMd5(expectedMd5);
                InfrastructureConfigDeleteResult deleted;
                try {
                    deleted = configCenterService.deleteConfig(request);
                } catch (InfrastructureConfigCenterException ex) {
                    throw deleteFailureToRpc(ex);
                }
                // R143：全分支 Map。回执只回坐标 + 被删内容 md5 + 服务端时刻。
                Map<String, Object> receipt = new LinkedHashMap<String, Object>();
                receipt.put("namespaceId", deleted.getNamespaceId());
                receipt.put("group", deleted.getGroup());
                receipt.put("dataId", deleted.getDataId());
                receipt.put("deletedMd5", deleted.getDeletedMd5());
                receipt.put("deletedAtEpochMs", Long.valueOf(deleted.getDeletedAtEpochMs()));
                return receipt;
            }
            if ("rollback-config".equals(action)) {
                /*
                 * 2026-11-22 波14 W-J3：一键回滚（写动作，守卫链全复用 REST POST /rollback
                 * 的服务层链——public 两道红线/组白名单/生产开关（与发布同门
                 * allow-publish-production）都在 service.rollback 内承担，MCP 层不重复裁决
                 * 也不放松任何一道）。门禁四道与 publish-config/delete-config 完全镜像：
                 * allow-write（key 总闸）+ 双权（view 已由分支共性把住 + write）+ per-key ns
                 * 作用域 + confirm=true（照 delete-config 形态——回滚是覆盖写，模型调用
                 * 没有「看着原文点确认」的语境）。expectedMd5 **必填**（REST 面也必填——
                 * 回滚没有「可空=无锁」契约位，绝不无锁盲滚盖掉别人的新版本）。
                 * ROLLBACK_CONFLICT → -32603 如实带码（语义=重新 get-config 取新 md5 再试）。
                 * 审计 opType=ROLLBACK 在服务层落账；本层 argsDigest 由 handler 统一留档
                 * （expectedMd5 非敏感键名、不命中敏感片段表——MD5 摘要本身不含原文）。
                 */
                requireWrite(principal);
                requirePermission(principal, CONFIG_CENTER_VIEW);
                requirePermission(principal, CONFIG_CENTER_WRITE);
                String namespaceId = requireText(args, "namespaceId");
                String dataId = requireText(args, "dataId");
                String expectedMd5 = requireText(args, "expectedMd5");
                long nid = requireLong(args, "nid");
                if (nid < 1) {
                    throw McpException.invalidParams(
                            "nid 必须是正整数历史版本 id（来自 list-history 返回的 records[].nid）");
                }
                requireConfigNamespaceAllowed(principal, namespaceId);
                requireConfirm(args);
                // P0 绝对红线：无论宿主配置如何，MCP 永远禁止回滚生产/public/未知命名空间配置
                McpProductionGuard.requireNonProductionConfigWrite(namespaceId, configCenterService);
                InfrastructureConfigRollbackRequest request = new InfrastructureConfigRollbackRequest();
                request.setNamespaceId(namespaceId);
                request.setGroup(str(args, "group"));
                request.setDataId(dataId);
                request.setNid(Long.valueOf(nid));
                request.setExpectedMd5(expectedMd5);
                InfrastructureConfigRollbackResult rolledBack;
                try {
                    rolledBack = configCenterService.rollback(request);
                } catch (InfrastructureConfigCenterException ex) {
                    throw rollbackFailureToRpc(ex);
                }
                // R143：全分支 Map。回执只回坐标 + 回滚源 nid + 回滚后内容 md5 + 服务端时刻。
                Map<String, Object> receipt = new LinkedHashMap<String, Object>();
                receipt.put("namespaceId", rolledBack.getNamespaceId());
                receipt.put("group", rolledBack.getGroup());
                receipt.put("dataId", rolledBack.getDataId());
                receipt.put("nid", Long.valueOf(rolledBack.getNid()));
                receipt.put("md5", rolledBack.getMd5());
                receipt.put("rolledBackAtEpochMs", Long.valueOf(rolledBack.getRolledBackAtEpochMs()));
                return receipt;
            }
            if ("diff".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String leftNamespaceId = str(args, "leftNamespaceId");
                String leftDataId = str(args, "leftDataId");
                String rightNamespaceId = str(args, "rightNamespaceId");
                if (leftNamespaceId == null || leftNamespaceId.isEmpty()) {
                    throw McpException.invalidParams("leftNamespaceId 必填");
                }
                if (leftDataId == null || leftDataId.isEmpty()) {
                    throw McpException.invalidParams("leftDataId 必填");
                }
                if (rightNamespaceId == null || rightNamespaceId.isEmpty()) {
                    throw McpException.invalidParams("rightNamespaceId 必填");
                }
                requireConfigNamespaceAllowed(principal, leftNamespaceId);
                requireConfigNamespaceAllowed(principal, rightNamespaceId);
                // rightDataId 可空＝自动配对；配不上时返回 paired=false，调用方必须读这个字段，
                // 不能把空 diff 当成「两边一样」。
                // 2026-11-20 G1：diff 的行文本（left/right）是内容出参，与 get-config 同一条封堵线。
                // 2026-11-21 R149：ignoreWhitespace/ignoreComments 可选 boolean（缺省 false）——
                // 排障时过滤注释/缩进漂移；语义边界见 ConfigDiffEngine#diff 的 javadoc。
                try {
                    return maskedDiff(principal, configCenterService.diffConfig(leftNamespaceId,
                            str(args, "leftGroup"), leftDataId, rightNamespaceId,
                            str(args, "rightGroup"), str(args, "rightDataId"),
                            bool(args, "ignoreWhitespace", false),
                            bool(args, "ignoreComments", false)));
                } catch (InfrastructureConfigCenterException ex) {
                    // 2026-11-21 波10 P1-1：同 list-configs/get-config 判例——读动作
                    // 域异常收口保稳定码（NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT 等）
                    throw configCenterFailureToRpc(ex);
                }
            }
            if ("diff-group".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterDiffGroup(principal, args);
            }
            if ("search-content".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                /*
                 * 2026-11-27：内容全量扫描每次真打数据面（巡检实测 1790–1940ms，贴 2s 预算）。
                 * 15s 复用把「同一关键词的重复问询」降到毫秒；键覆盖全部区分维
                 * （关键词/命名空间/分组/页大小），错误不缓存（无效关键词每次都如实报）。
                 */
                final Map<String, Object> searchArgs = args;
                final String searchKey = scopeFingerprint(principal) + "|cs|kw=" + str(args, "keyword")
                        + "|ns=" + str(args, "namespaceId") + "|g=" + str(args, "group")
                        + "|ps=" + str(args, "pageSize");
                return cachedByKey(searchKey, new java.util.function.Supplier<Object>() {
                    @Override
                    public Object get() {
                        return configCenterSearchContent(principal, searchArgs);
                    }
                });
            }
            if ("list-history".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterHistory(principal, args, false);
            }
            if ("get-history".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterHistory(principal, args, true);
            }
            if ("list-listeners".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterListeners(principal, args);
            }
            if ("publish-audit".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterPublishAudit(principal, args);
            }
            if ("referencing-resources".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterReferencingResources(principal, args);
            }
            if ("namespace-drift".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return invokeNamespaceDrift(principal, args);
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_unified_search".equals(tool)) {
            /*
             * 2026-11-19 P0：REST /api/infrastructure/search 的 MCP 暴露（复用同一张
             * V11 投影表与同一套静态编排）。权限与 REST 同构：门禁是「两权之一」，
             * 裁剪按 key 权限下推 object_type——这里刻意不走 InfrastructureUnifiedSearchQueryService：
             * 它内部用宿主会话（securityContext.currentUser()）裁剪，而 MCP 调用是
             * API-key 认证、无宿主会话，直接复用会把所有 key 都裁成空结果
             * （与资源 search 显式构造 AccessScope 而不吃宿主会话是同一条判例）。
             */
            if (unifiedSearchMapper == null) {
                // 与 infra_config_center 的 null 检查同理：不能把「投影面未装配」
                // 报成「工具没实现」，排查方向会跑偏。
                throw McpException.forbidden(
                        "统一搜索未装配：依赖 PG 投影表 infra_unified_search_doc（宿主未提供"
                                + "对应数据源或 MyBatis 装配）；如需使用请检查基础设施核心装配");
            }
            if ("search".equals(action)) {
                requireAnyViewPermission(principal);
                String keyword = str(args, "q");
                int limit = integer(args, "limit", 8);
                /*
                 * 2026-11-19：补 offset 翻页（此前只有 limit≤20，命中多于 20 条时模型
                 * 拿到第一页就停，「翻不了页」是审计缺口）。语义=先按既有全序（title
                 * 精确置顶 → pdb.score → title asc，见 mapper XML）取满 offset+limit 的
                 * 取数窗口，再在窗口内切片——排序/置顶逻辑零改动，offset 只是后移起点。
                 * offset<0 是格式错误 -32602（integer() 已对非整数 fail-fast）；offset
                 * 超过实际命中数返回空分组而非报错（「翻完了」不是「出错了」）。
                 * 取数窗口 offset+limit 有硬上限 UNIFIED_SEARCH_MAX_WINDOW=200：统一搜索
                 * 是命令面板语义（单页 ≤20），窗口越界报 -32602 而非静默收敛——对齐
                 * 连接侧「超界 pageNum 拒绝」判例：收敛 offset 等于静默把模型翻到的页
                 * 换成另一页，比报错更误导。mapper 不改（LIMIT 参数本就是自由整数，
                 * 收敛责任在调用侧；SQL 无 OFFSET 子句，切片在 Java 侧做）。
                 * 不加 nextOffset 提示字段：「还有更多」只能按取数窗口满载**推断**
                 * （窗口满≠一定还有，边界处会误导模型多打一轮空调用）。判断「翻完」用
                 * 「本页条目数 < limit」即可（窗口语义下该推断精确成立）。
                 * （2026-11-20 协议合规随记：返回形状当日已按 zcode 判例包成 {groups,count}
                 * 对象信封——见下方 envelope 注释；仍不加 nextOffset，理由如上与信封化无关。）
                 */
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
                List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                        principal.getPermissions());
                // 与 QueryService 同款短路：无关键词（空白/超长/控制字符按命令面板语义
                // 降级为空而非报错）或无可检索类型都不触 SQL——空 objectTypes 会拼出
                // in () 的非法 SQL，且「无权 → 空结果」本就是 fail-closed 的正确语义。
                if (normalized.isEmpty() || objectTypes.isEmpty()) {
                    return unifiedSearchEnvelope(Collections.<InfrastructureUnifiedSearchGroupVO>emptyList());
                }
                int clampedLimit = InfrastructureUnifiedSearchService.clampLimit(limit);
                int window = offset + clampedLimit;
                if (window > UNIFIED_SEARCH_MAX_WINDOW) {
                    throw McpException.invalidParams("offset+limit 超出单次可翻页窗口上限 "
                            + UNIFIED_SEARCH_MAX_WINDOW + "（limit 已收敛到 [1,20]）：请缩小 offset 或收窄检索词");
                }
                /*
                 * 2026-11-22 RESOURCE/SOURCE 行级判据接线（补 2026-11-21 波8 R166 B4 在
                 * MCP 面遗留的「一次独立接线」）：判据链与 REST 面
                 * InfrastructureUnifiedSearchQueryService#resolveResourceAuthz 逐件同源——
                 * key 权限串经 {@link #resourceScope}（与 infra_resources.search 同一
                 * AccessScope 构造：viewAllowed 恒真已过门禁、configAllowed 取 key 权限）
                 * 走 allowedCatalogScope(SEARCH, 全类型) → selectAuthorizedSourceKeys
                 * （V7 毫秒级预解析），授权 source_key 集随检索下推：mapper 侧 RESOURCE 行
                 * 按 V19 物化 source_keys 数组求交、SOURCE 行按 object_key IN（行级过滤
                 * 全在 SQL，本层不做后滤）。fail-closed 红线不变：判据不可得（三件套未
                 * 装配/解析异常/无授权位置/授权集为空）时**继续传 null 并从下推白名单移除
                 * 这两类**——mapper 对 null 的语义是两类行整段丢弃，这正是要的形态；
                 * 不许把「判据拿不到」放大成放行（searchableObjectTypes javadoc 记载的
                 * 「开后门」失效模式）。降级语义与 REST 面 QueryService#search 的同位置
                 * 分支同款：只影响 RESOURCE/SOURCE 两组，CONNECTION/CONFIG/PLATFORM_LINK
                 * 照常，不被资源域判据链故障连坐。
                 */
                List<String> authzSourceKeys = resolveResourceAuthz(principal, objectTypes);
                List<String> pushdownTypes = new ArrayList<String>(objectTypes);
                if (authzSourceKeys == null) {
                    // 与 REST 面同款：留在下推列表里只会拼进被 fail-closed 谓词全数丢弃
                    // 的类型，白占 in (...) 名额还误导排障读日志的人。
                    pushdownTypes.remove("RESOURCE");
                    pushdownTypes.remove("SOURCE");
                }
                if (pushdownTypes.isEmpty()) {
                    return unifiedSearchEnvelope(Collections.<InfrastructureUnifiedSearchGroupVO>emptyList());
                }
                List<String> searchEnvironments = McpScopeEnforcer.intersectEnvironments(
                        principal, McpArgumentValidator.strings(args, "environments"));
                List<String> searchNamespaces = McpScopeEnforcer.intersectNamespaces(
                        principal, McpArgumentValidator.strings(args, "namespaces"));
                List<InfrastructureUnifiedSearchDoc> docs = UnifiedSearchQueryPlanner.search(
                        unifiedSearchMapper,
                        normalized,
                        InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                        pushdownTypes,
                        window,
                        authzSourceKeys,
                        searchEnvironments,
                        searchNamespaces);
                // 2026-11-20 口径审计结论：CONNECTION 分区投影（InfraUnifiedSearchDocMaintainer#
                // toConnectionDoc）只落 title/subtitle/environment/productType/healthState 等
                // 目录元信息，结构性不含 endpointSummary/principalSummary/detailFields——
                // credentialScope 在此无需逐行裁剪；往投影加凭据字段的人必须同步在本分支裁。
                List<InfrastructureUnifiedSearchVO> items =
                        unifiedSearchItems(slice(docs, offset, window));
                /*
                 * 2026-11-21 CONFIG 活桥（波7 K9）：CONFIG 不进 doc 表（Lead 裁决——配置坐标
                 * 在 Nacos 数据面实时存在，物化投影成本/一致性不划算），白名单含 CONFIG 时
                 * 经 QueryService#searchConfigObjects 直查数据面并组进同一信封。刻意调用
                 * **public 入口**而不是本类自遍历：权限判定（infra:config:view fail-closed）、
                 * 命中形态（title=dataId/subtitle=ns|group/objectKey 三段坐标）、预算与
                 * 诚实降级全部收敛在那一个方法里，REST 与 MCP 两条入口同一份字节
                 * （K9 测试已钉调用形态：显式传 key 权限串，不吃宿主会话）。活桥缺席
                 * （QueryService 未装配）时 CONFIG 组静默空——doc 侧结果照常。
                 * offset 同语义作用于活桥：取数请求 offset+clampedLimit 条再切片（桥内钳
                 * [1,20]），前几页 CONFIG 组与 doc 侧一致连续翻页；超出桥上限即空组
                 * ——「配置坐标命中已翻尽」，工具描述同步声明该上限（兵蚁 P3-1 修）。
                 */
                if (objectTypes.contains("CONFIG") && unifiedSearchQueryService != null) {
                    List<String> cfgEnvs = searchEnvironments;
                    List<String> cfgNs = searchNamespaces;
                    List<InfrastructureUnifiedSearchVO> cfgHits = (cfgEnvs == null && cfgNs == null)
                            ? unifiedSearchQueryService.searchConfigObjects(
                                    normalized, principal.getPermissions(), offset + clampedLimit)
                            : unifiedSearchQueryService.searchConfigObjects(
                                    normalized, principal.getPermissions(), cfgEnvs, cfgNs, offset + clampedLimit);
                    items.addAll(slice(cfgHits, offset, offset + clampedLimit));
                }
                /*
                 * SOURCE 活桥（2026-11-22 与 RESOURCE 判据接线同批）：来源不进 doc 表
                 * （CONFIG 活桥同款 Lead 裁决——来源坐标在源注册表实时存在且行级可见性
                 * 与调用者授权强绑定），经 QueryService#searchSourceObjects 直查注册表。
                 * 刻意调 **public 入口**（searchConfigObjects 同纪律）：它显式收授权集、
                 * 不吃宿主会话，REST 与 MCP 两条入口同一份字节；行级收窄与 /sources
                 * 端点同一道判据（授权集即过滤器），桥内对判据缺席/注册表读失败均
                 * fail-closed 返回空组。桥缺席（QueryService 未装配）时 SOURCE 组静默空
                 * ——与 CONFIG 活桥缺席同语义，doc 侧结果照常。条件用 pushdownTypes
                 * （判据缺席时 SOURCE 已被移除，活桥不会被无判据触达）。offset 同语义
                 * 作用于活桥：取数 offset+clampedLimit 条再切片，前几页连续翻页。
                 */
                if (pushdownTypes.contains("SOURCE") && unifiedSearchQueryService != null) {
                    items.addAll(slice(unifiedSearchQueryService.searchSourceObjects(
                            normalized, authzSourceKeys, offset + clampedLimit),
                            offset, offset + clampedLimit));
                }
                return unifiedSearchEnvelope(unifiedSearchGroupsOf(items));
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_session".equals(tool)) {
            if ("session".equals(action)) {
                Map<String, Object> session = new LinkedHashMap<String, Object>();
                session.put("name", principal.getName());
                session.put("permissions", new ArrayList<String>(principal.getPermissions()));
                session.put("allowWrite", principal.isAllowWrite());
                // P1：标注 key 来源（store=面板签发 / config=宿主 yml bootstrap）。
                // 两者配额语义不同（yml key 不受配额、不可撤销），混成一个数字会让接入方
                // 以为「面板里没有这把 key」；allowedTools 空表示不限制。
                session.put("source", principal.getSource());
                session.put("allowedTools", new ArrayList<String>(principal.getAllowedTools()));
                session.put("keyId", principal.getKeyId());
                // 2026-11-19 P0：补三档配额余量。只回身份不回配额时，模型只能靠
                // 撞 429 才知道额度紧张——那一次失败调用本身就消耗了配额外的重试轮次。
                session.put("quota", quotaView(principal));
                // 2026-11-20 G6：回显凭据口径——受限档下各工具返回的凭据坐标字段是 null，
                // agent 不回显口径就无法区分「无权看」与「没有」；infra_session 是外部接入
                // 自检的入口，口径必须在这里可查。
                session.put("credentialScope", principal.getCredentialScope().wireName());
                // 2026-11-22 波14 W-J1：细粒度口径摘要三键（整数计数，无=0）。只回**计数**
                // 不回清单（清单本体与逐 key 口径走密钥台账 keys-get，session 是自检面不是
                // 管理面）：agent 据此知道「这把 key 还有字段白名单/命名空间圈/覆盖条目在
                // 生效」，再决定要不要找签发人查明细。
                McpCredentialPolicy policy = principal.getCredentialPolicy();
                session.put("fieldAllowlistCount", Integer.valueOf(policy.getFieldAllowlist() == null
                        ? 0 : policy.getFieldAllowlist().size()));
                session.put("namespacesCount", Integer.valueOf(policy.getNamespaces() == null
                        ? 0 : policy.getNamespaces().size()));
                session.put("scopeOverrideCount", Integer.valueOf(policy.getScopeOverrideCount()));
                return session;
            }
            if ("security-audit".equals(action)) {
                requirePermission(principal, McpKeyPermissions.OVERVIEW);
                if (securityAuditService == null) {
                    Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                    unavailable.put("available", Boolean.FALSE);
                    unavailable.put("summary", new LinkedHashMap<String, Object>());
                    unavailable.put("records", Collections.emptyList());
                    unavailable.put("total", Long.valueOf(0L));
                    unavailable.put("pageNum", Integer.valueOf(1));
                    unavailable.put("pageSize", Integer.valueOf(20));
                    return unavailable;
                }
                io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter filter =
                        new io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter();
                filter.setChannel(str(args, "channel"));
                filter.setDomain(str(args, "domain"));
                filter.setOutcome(str(args, "outcome"));
                filter.setRiskLevel(str(args, "riskLevel"));
                filter.setEnvironment(str(args, "environment"));
                filter.setActor(str(args, "actor"));
                filter.setKeyword(str(args, "keyword"));
                filter.setGuardOnly(bool(args, "guardOnly", false));
                int pageNum = integer(args, "pageNum", 1);
                if (pageNum < 1) {
                    throw McpException.invalidParams("参数 \"pageNum\" 必须 >= 1，实际收到:" + pageNum);
                }
                Integer explicitLimit = optionalInteger(args, "limit");
                Integer explicitPageSize = optionalInteger(args, "pageSize");
                int effectiveSize = explicitPageSize != null ? explicitPageSize.intValue()
                        : (explicitLimit != null ? explicitLimit.intValue() : 20);
                if (effectiveSize < 1 || effectiveSize > io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter.MAX_PAGE_SIZE) {
                    throw McpException.invalidParams("参数 \"limit\"/\"pageSize\" 必须在 [1,"
                            + io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter.MAX_PAGE_SIZE
                            + "]，实际收到:" + effectiveSize);
                }
                filter.setPageNum(pageNum);
                filter.setPageSize(effectiveSize);

                List<io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord> matched =
                        securityAuditService.query(filter);
                long total = securityAuditService.count(filter);
                io.github.dengmeiluan.infra.audit.InfraSecurityAuditSummary sum =
                        securityAuditService.summary(null, null);
                List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(matched.size());
                for (io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord rec : matched) {
                    rows.add(rec.toMap());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("available", Boolean.TRUE);
                result.put("summary", sum.toMap(
                        securityAuditService.isHmacEnabled(),
                        securityAuditService.isDurable(),
                        securityAuditService.source(),
                        securityAuditService.retentionDays()));
                result.put("records", rows);
                result.put("total", Long.valueOf(total));
                result.put("pageNum", Integer.valueOf(filter.normalizedPageNum()));
                result.put("pageSize", Integer.valueOf(filter.normalizedPageSize()));
                return result;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_mcp_admin".equals(tool)) {
            // 2026-11-19 刀3：ADMIN 审计查询（只读）。与 REST /keys/calls 同源同语义——
            // 筛选/越权/分页判定全部复用 McpKeyService#calls（其内部就是 McpCallFilter），
            // 本分支只做角色门 + 参数严格化 + 形状裁剪，绝不复制第二套筛选口径。
            if ("calls".equals(action)) {
                requireAdminRole(principal);
                if (keyService == null) {
                    // 与 infra_config_center 的 null 检查同判例：不能把「宿主未装配密钥面」
                    // 报成「工具没实现」——排查方向会跑偏
                    throw McpException.forbidden(
                            "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                                    + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                                    + "infra_mcp_admin.calls 不可用");
                }
                String keyId = str(args, "keyId");
                String window = requireChoiceOrNull(args, "window", ADMIN_WINDOW_VALUES);
                String status = requireChoiceOrNull(args, "status", ADMIN_STATUS_VALUES);
                String keyword = str(args, "keyword");
                Integer minMs = optionalInteger(args, "minMs");
                if (minMs != null && minMs.intValue() < 0) {
                    throw McpException.invalidParams(
                            "参数 \"minMs\" 必须 ≥ 0，实际收到:" + minMs);
                }
                int limit = integer(args, "limit", ADMIN_DEFAULT_LIMIT);
                if (limit < 1 || limit > ADMIN_MAX_LIMIT) {
                    throw McpException.invalidParams("参数 \"limit\" 必须在 [1," + ADMIN_MAX_LIMIT
                            + "]（默认 " + ADMIN_DEFAULT_LIMIT + "，比 REST 面板的 2000 收紧："
                            + "超限直接报错而不是静默收敛，审计导出是典型滥用面）");
                }
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                Map<String, Object> view;
                try {
                    // Caller 由 key 的权限串推导角色（McpKeyRole.of 是唯一角色来源）：
                    // ADMIN（含 infra:mcp:key:manage-all）走全量账本分支。非 ADMIN 在
                    // requireAdminRole 已被拦，ownCalls（按 owner 收窄）分支到不了——
                    // MCP key 的 name 是 key 名不是 owner 用户名，靠 owner 过滤本来就是
                    // 错语义（那是「登录的人」的概念，不是「持有 key」的概念）。
                    view = keyService.calls(new McpKeyService.Caller(
                            principal.getName(), principal.getPermissions()),
                            keyId, Integer.valueOf(limit), Integer.valueOf(offset),
                            keyword, window, status, minMs);
                } catch (McpKeyException ex) {
                    // 密钥面异常（keyId 不存在/越权）是调用方的参数或权限问题，
                    // 翻译成 MCP 错误而不是让它以 -32603 内部错误出账
                    throw ex.getStatus().value() == 404
                            ? McpException.invalidParams(ex.getMessage())
                            : McpException.forbidden(ex.getMessage());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("records", view.get("calls"));
                // total 用「本页条数」（REST 的 count 同款口径）：存储 SPI 不支持全量计数，
                // 编一个「账本总数」就是说谎；「还有没有更多」由 truncated 表达
                result.put("total", view.get("count"));
                result.put("truncated", view.get("truncated"));
                result.put("limit", Integer.valueOf(limit));
                result.put("offset", Integer.valueOf(offset));
                result.put("source", view.get("source"));
                result.put("durable", view.get("durable"));
                return result;
            }
            if ("call-stats".equals(action)) {
                /*
                 * 2026-11-20：三份聚合（byKey/byTool/byHour）。零新口径——聚合行就是
                 * McpKeyService#calls 返回 view 里已有的三个键（summarizeBy* 的输出），
                 * 筛选/越权/角色门全部复用 calls 同一条链，本分支只做形状裁剪。
                 *
                 * 取数窗口刻意取最宽（ADMIN_STATS_WINDOW，与 REST 面板同一个上限）：
                 * 聚合在服务端按「取回的窗口行」计算，窗口窄（如 calls 默认 20）时
                 * 聚合只是最近 20 条的统计——对「统计」语义是静默说谎。call-stats
                 * 不返回留档行，宽窗口没有 records 的输出量代价。
                 */
                requireAdminRole(principal);
                if (keyService == null) {
                    throw McpException.forbidden(
                            "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                                    + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                                    + "infra_mcp_admin.call-stats 不可用");
                }
                String keyId = str(args, "keyId");
                String window = requireChoiceOrNull(args, "window", ADMIN_WINDOW_VALUES);
                String status = requireChoiceOrNull(args, "status", ADMIN_STATUS_VALUES);
                String keyword = str(args, "keyword");
                Integer minMs = optionalInteger(args, "minMs");
                if (minMs != null && minMs.intValue() < 0) {
                    throw McpException.invalidParams(
                            "参数 \"minMs\" 必须 ≥ 0，实际收到:" + minMs);
                }
                Map<String, Object> view;
                try {
                    view = keyService.calls(new McpKeyService.Caller(
                            principal.getName(), principal.getPermissions()),
                            keyId, Integer.valueOf(ADMIN_STATS_WINDOW), Integer.valueOf(0),
                            keyword, window, status, minMs);
                } catch (McpKeyException ex) {
                    throw ex.getStatus().value() == 404
                            ? McpException.invalidParams(ex.getMessage())
                            : McpException.forbidden(ex.getMessage());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("byKey", view.get("byKey"));
                result.put("byTool", view.get("byTool"));
                result.put("byHour", view.get("byHour"));
                // 诚实位：聚合是窗口内口径（byKeyScope=window），覆盖行数与是否截断
                // 必须随聚合一起给出，否则模型会把窗口统计当全量账本。
                result.put("scope", view.get("byKeyScope"));
                result.put("rows", view.get("count"));
                result.put("truncated", view.get("truncated"));
                result.put("source", view.get("source"));
                result.put("durable", view.get("durable"));
                return result;
            }
            /*
             * 2026-11-20：密钥台账的四动作（keys-list / keys-get / keys-rotate / keys-revoke）。
             * 与 REST /api/infrastructure/mcp/keys 同一条 McpKeyService 链（redacted 视图、
             * 越权判定、轮换语义零复制）；门禁与 calls 同一道双保险：ADMIN 角色
             * （requireAdminRole）+ 工具注册 adminOnly 位。rotate/revoke 是**写动作**：
             * 加 requireConfirm，且 rotate 的新明文只随本次响应出现一次（REST 侧
             * no-store 纪律在 MCP 面的对应物是「不落任何中间层」——JSON-RPC 无缓存语义，
             * 这里靠响应形状结构性只出现一次）。
             */
            if ("keys-list".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                return adminKeysList(principal, args);
            }
            if ("keys-get".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                String keyId = requireKeyId(args);
                McpKeyRecord record = keyService.findById(keyId);
                if (record == null) {
                    throw McpException.invalidParams("key id=\"" + keyId + "\" 不存在（已删除或从未签发）");
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("key", record.redacted());
                return result;
            }
            if ("keys-rotate".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                requireConfirm(args);
                McpKeyService.Issued issued;
                try {
                    issued = keyService.rotate(adminCaller(principal), requireKeyId(args));
                } catch (McpKeyException ex) {
                    throw translateKeyException(ex);
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("secret", issued.getSecret());
                result.put("key", issued.getRecord().redacted());
                return result;
            }
            if ("keys-revoke".equals(action)) {
                requireAdminRole(principal);
                requireKeyServiceFor(tool, action);
                requireConfirm(args);
                McpKeyRecord revoked;
                try {
                    revoked = keyService.revoke(adminCaller(principal), requireKeyId(args));
                } catch (McpKeyException ex) {
                    throw translateKeyException(ex);
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("key", revoked.redacted());
                return result;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        throw McpException.toolNotFound(tool);
    }

    // ═══ 2026-11-19 刀3：infra_mcp_admin 的角色门与参数白名单 ═══

    /** 时间窗合法值：与 REST 面板下拉框逐字一致（McpCallFilter 的取值域）。 */
    private static final Set<String> ADMIN_WINDOW_VALUES =
            new LinkedHashSet<String>(Arrays.asList("all", "1h", "24h", "7d"));
    /** 状态合法值：与 McpCallFilter 同源（all 是缺省「不过滤」）。 */
    private static final Set<String> ADMIN_STATUS_VALUES =
            new LinkedHashSet<String>(Arrays.asList("ok", "fail", "all"));
    /** 本页条数默认/上限：比 REST 的 2000 收紧（模型一页消费不了更多）。 */
    private static final int ADMIN_DEFAULT_LIMIT = 20;
    private static final int ADMIN_MAX_LIMIT = 200;
    /**
     * call-stats 的取数窗口：与 REST 面板同一个服务端上限（McpKeyService#calls 内部
     * Math.min(2000, limit) 收敛）。聚合按窗口行计算，窄窗口的「统计」是误导——
     * 这里取最宽，覆盖范围如实用 rows/truncated 标出。
     */
    private static final int ADMIN_STATS_WINDOW = 2000;

    /**
     * 执行层角色门（列表层收窄之外的**第二道**保险）：非 ADMIN 角色 key 调
     * infra_mcp_admin → -32003。
     *
     * <p>为什么列表层已收窄还要再判：白名单可以显式把工具名加进某把 key
     * （normalizeAllowedTools 只校验工具存在，不懂角色）；列表层判定若被宿主自定义
     * 装配绕过（如自定义 visibleTools），这里仍是硬门。「签发的范围 = 执行的边界」
     * 的另一半就是：执行层的判定独立存在，不信任列表层。
     */
    private static void requireAdminRole(McpPrincipal principal) {
        if (McpKeyRole.of(principal == null ? null : principal.getPermissions()) != McpKeyRole.ADMIN) {
            throw McpException.forbidden("infra_mcp_admin 仅对 ADMIN 角色 key 开放"
                    + "（判定口径：权限串含 " + McpKeyPermissions.KEY_MANAGE_ALL
                    + "，McpKeyRole.of 是本仓唯一角色来源）；当前 key 不满足。"
                    + "审计请走 REST 面板 /api/infrastructure/mcp/keys/calls（宿主会话权限门）");
        }
    }

    /** 密钥面未装配时如实报「未装配」而不是「工具没实现」（与 calls/call-stats 同判例）。 */
    private void requireKeyServiceFor(String tool, String action) {
        if (keyService == null) {
            throw McpException.forbidden(
                    "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                            + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                            + tool + "." + action + " 不可用");
        }
    }

    /** 密钥面 Caller：角色由 key 权限串推导（与 calls 分支同一口径，McpKeyRole.of 唯一来源）。 */
    private static McpKeyService.Caller adminCaller(McpPrincipal principal) {
        return new McpKeyService.Caller(principal.getName(), principal.getPermissions());
    }

    /** 密钥面异常 → MCP 错误：404 参数问题（-32602），其余按权限问题（-32003）。 */
    private static McpException translateKeyException(McpKeyException ex) {
        return ex.getStatus().value() == 404
                ? McpException.invalidParams(ex.getMessage())
                : McpException.forbidden(ex.getMessage());
    }

    /** keys-get / keys-rotate / keys-revoke 的 keyId 必填校验。 */
    private static String requireKeyId(Map<String, Object> args) {
        String keyId = str(args, "keyId");
        if (keyId == null || keyId.isEmpty()) {
            throw McpException.invalidParams("keyId 必填（keys-get / keys-rotate / keys-revoke 都按记录 id 定位）");
        }
        return keyId;
    }

    /**
     * keys-list：分页 redacted 台账 + keyword（name/owner/prefix 三路子串、大小写不敏感）。
     * 台账是内存全量（store SPI 无下推查询），total 是过滤后真值；分页越界返回空页而非报错
     * （与平台链接 list 同判例：翻过头是正常结果）。页大小沿用 calls 的默认 20 / 上限 200。
     */
    private Object adminKeysList(McpPrincipal principal, Map<String, Object> args) {
        String keyword = str(args, "keyword");
        int pageNum = integer(args, "pageNum", 1);
        if (pageNum < 1) {
            throw McpException.invalidParams("参数 \"pageNum\" 必须 ≥ 1，实际收到:" + pageNum);
        }
        int pageSize = integer(args, "pageSize", ADMIN_DEFAULT_LIMIT);
        if (pageSize < 1 || pageSize > ADMIN_MAX_LIMIT) {
            throw McpException.invalidParams("参数 \"pageSize\" 必须在 [1," + ADMIN_MAX_LIMIT
                    + "]（默认 " + ADMIN_DEFAULT_LIMIT + "，与 calls 同一副默认/上限）");
        }
        List<McpKeyRecord> visible;
        try {
            visible = keyService.list(adminCaller(principal));
        } catch (McpKeyException ex) {
            throw translateKeyException(ex);
        }
        List<McpKeyRecord> matched = new ArrayList<McpKeyRecord>();
        String needle = keyword == null || keyword.trim().isEmpty()
                ? null : keyword.trim().toLowerCase(Locale.ROOT);
        for (McpKeyRecord record : visible) {
            if (needle == null || containsIgnoreCase(record.getName(), needle)
                    || containsIgnoreCase(record.getOwner(), needle)
                    || containsIgnoreCase(record.getPrefix(), needle)) {
                matched.add(record);
            }
        }
        long from = (long) (pageNum - 1) * pageSize;
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (from < matched.size()) {
            int end = (int) Math.min(from + pageSize, matched.size());
            for (int index = (int) from; index < end; index++) {
                rows.add(matched.get(index).redacted());
            }
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", rows);
        result.put("total", Integer.valueOf(matched.size()));
        result.put("pageNum", Integer.valueOf(pageNum));
        result.put("pageSize", Integer.valueOf(pageSize));
        return result;
    }

    /** 可空枚举参数：缺省/null 放行（= 不过滤），给了就必须命中白名单（报错带合法值全集）。 */
    private static String requireChoiceOrNull(Map<String, Object> args, String key, Set<String> allowed) {
        String value = str(args, key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        requireChoice(key, value, allowed);
        return value;
    }

    /** 可空整数：缺省返回 null；给了但不是整数由 integer 同款判例报 -32602。 */
    private static Integer optionalInteger(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(String.valueOf(value)));
        } catch (NumberFormatException ex) {
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 必须是整数，实际收到:\"" + value + "\"");
        }
    }

    private InfrastructureConnectionQuery connectionQuery(Map<String, Object> args) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        String keyword = str(args, "keyword");
        if (keyword != null) {
            query.setKeyword(keyword);
        }
        query.setPageNum(integer(args, "pageNum", 1));
        query.setPageSize(integer(args, "pageSize", 20));
        String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            // 2026-11-19 P0：排序键白名单。服务端 normalizer 对非法值静默回退 name——
            // 对人宽容，对模型是陷阱：它传 sortBy="latencyMs"（不存在）会拿到 200 与
            // name 序，还以为排序生效。MCP 层必须报错，消息里给出合法值。
            // 白名单与 InfrastructureConnectionQueryNormalizer#sortBy 完全同集，不引入
            // 服务端不认识的新值。
            requireChoice("sortBy", sortBy, SORT_BY_VALUES);
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
            query.setSortOrder(sortOrder);
        }
        /*
         * 2026-11-19 R34 首开 healthState 过滤（单值），同日多值化：参数收 string 或
         * array 双形态（老客户端单值照用），归一后按大写四态白名单校验。为什么归一
         * 大写而 sortBy/sortOrder 不归一：四态是**封闭枚举**且落库列存大写（V8 CHECK
         * 约束），trim+toUpperCase 后取值域仍封闭，归一无歧义；sortBy 是开放字段名域，
         * 无「归一后仍封闭」的性质。归一口径与 REST QueryNormalizer#normalizeHealthStates
         * 逐条同款：空白项跳过、大写归一、未知值报错、LinkedHashSet 去重保序——
         * 非法值报 INVALID_PARAMS（-32602）带合法值全集（R34 判例），一轮自我纠正。
         */
        List<String> healthStates = healthStates(args.get("healthState"), "healthState");
        if (!healthStates.isEmpty()) {
            query.setHealthStates(healthStates);
        }
        query.setEnvironments(strings(args, "environments"));
        query.setProductTypes(strings(args, "productTypes"));
        return query;
    }

    private InfrastructureResourceQuery resourceQuery(Map<String, Object> args) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        String keyword = str(args, "keyword");
        if (keyword != null) {
            query.setKeyword(keyword);
        }
        String parentPath = str(args, "parentPath");
        if (parentPath != null) {
            query.setParentPath(parentPath);
        }
        String matchMode = str(args, "matchMode");
        if (matchMode != null && !matchMode.isEmpty()) {
            query.setMatchMode(enumValue(InfrastructureMatchMode.class, "matchMode", matchMode));
        }
        query.setEnvironments(strings(args, "environments"));
        query.setProductTypes(enums(InfrastructureProductType.class, args, "productTypes"));
        query.setResourceTypes(enums(InfrastructureResourceType.class, args, "resourceTypes"));
        query.setStructureStatuses(enums(InfrastructureStructureStatus.class, args, "structureStatuses"));
        query.setPageNum(integer(args, "pageNum", 1));
        query.setPageSize(integer(args, "pageSize", 20));
        /*
         * 2026-11-19：资源搜索补排序（此前工具面完全没有排序参数，REST 侧早有——
         * InfrastructureResourceQuery.sortBy + 服务端 resourceOrderByOf 白名单）。
         * 白名单与 resourceOrderByOf 的 switch 分支**同集**（instanceCount/lastSeenAt/
         * displayName），不引入服务端不认识的值。服务端对未知键是「静默回退既有排序」
         * ——对人是宽容，对模型是陷阱（它以为排了，实际还是 BM25 序），MCP 层照
         * sortBy 判例 -32602 带合法值全集。sortOrder 服务端大小写不敏感收敛，MCP 层
         * 沿用既有 SORT_ORDER_VALUES 严格 asc/desc（与连接/平台链接两个工具同款，
         * 跨工具同参数同口径）。不传时 sortBy=null → 服务端回退既有 BM25 序，默认序
         * 完全不变。显式排序会覆盖 BM25 打分序——用户点列头的意图优先，这是服务端
         * resourceOrderByOf 注释里的既定取舍，MCP 只是暴露同一能力。
         */
        String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            requireChoice("sortBy", sortBy, RESOURCE_SORT_BY_VALUES);
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
            query.setSortOrder(sortOrder);
        }
        /*
         * 2026-11-21 波9 W-J3：位置健康过滤（仅 search）——值域/收参形态/大写归一与
         * 连接侧 healthState 同款（healthStates 收 string 或 array 双形态，四态封闭
         * 枚举归一无歧义），但语义不同：这是「资源组任一位置的连接健康态」（detail
         * locationHealth 的列表级下推），不是连接目录自身的健康。服务端
         * normalizeLocationHealthStates 是同口径第二道防线（REST/MCP 同值域）。
         */
        List<String> locationHealth = healthStates(args.get("locationHealth"), "locationHealth");
        if (!locationHealth.isEmpty()) {
            query.setLocationHealth(locationHealth);
        }
        return query;
    }

    private InfrastructureAccessScope resourceScope(McpPrincipal principal) {
        return new InfrastructureAccessScope(true, principal.hasPermission(RESOURCE_CONFIG));
    }

    /**
     * 「这个资源在哪个实例」的显式判据（2026-11-27，MCP infra_resources.hosting）。
     *
     * <p>目录里的 TABLE/TOPIC 常从 Nacos 配置文本识别，locations 只记配置实例（providerType=NACOS，
     * 如 mse-*），把 locations[0] 直接当「所在实例」会答成 qa2-config-nacos——假答案。本方法把位置
     * 分成 direct（真实直连实例，可直接查询）与 configDerived（配置文本派生），并给 verdict/hint。</p>
     */
    static Map<String, Object> hostingView(String resourceKey, String resourceType, String resourceName,
                                           List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations) {
        return hostingView(resourceKey, resourceType, resourceName, locations, null);
    }

    /**
     * 2026-11-27 修订：`providerType=NACOS` 的语义是「连接定义登记在配置中心」，**不等于资源没有直连**——
     * MYSQL/PG 连接本身可以注册在 Nacos 上（instanceId=mse-*），扫描仍是 JDBC。所以可访问性判据用
     * detail.relatedConnections（由哪条连接解析出来）：有连接 = CONNECTED（按连接端点回答），
     * 无连接且无直连位置 = CONFIG_ONLY（只有配置文本引用）。
     */
    static Map<String, Object> hostingView(String resourceKey, String resourceType, String resourceName,
                                           List<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO> locations,
                                           List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO> connections) {
        List<Map<String, Object>> direct = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> derived = new ArrayList<Map<String, Object>>();
        Set<String> seen = new LinkedHashSet<String>();
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO location : locations == null
                ? Collections.<io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO>emptyList() : locations) {
            String provider = location.getProviderType() == null ? "" : location.getProviderType().name();
            boolean configDerived = "NACOS".equals(provider) || "CONFIG_FILE".equals(provider);
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("environment", location.getEnvironment());
            row.put("providerType", provider);
            row.put("productType", location.getProductType() == null ? null : location.getProductType().name());
            row.put("instanceId", location.getInstanceId());
            row.put("instanceName", location.getInstanceName());
            row.put("regionId", location.getRegionId());
            row.put("namespaceId", location.getNamespaceId());
            row.put("group", location.getGroup());
            row.put("dataId", location.getDataId());
            row.put("parentPath", location.getParentPath());
            String key = provider + "|" + row.get("productType") + "|" + location.getInstanceId() + "|"
                    + location.getNamespaceId() + "|" + location.getGroup() + "|" + location.getDataId()
                    + "|" + location.getParentPath() + "|" + location.getEnvironment();
            if (!seen.add(key)) {
                continue;
            }
            (configDerived ? derived : direct).add(row);
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", resourceKey);
        out.put("resourceType", resourceType);
        out.put("resourceName", resourceName);
        out.put("direct", direct);
        out.put("configDerived", derived);
        List<Map<String, Object>> connectionRows = new ArrayList<Map<String, Object>>();
        if (connections != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO connection : connections) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("connectionId", connection.getId());
                row.put("name", connection.getName());
                row.put("providerType", connection.getProvider());
                connectionRows.add(row);
            }
        }
        out.put("connections", connectionRows);
        String verdict = !direct.isEmpty() ? "DIRECT"
                : (!connectionRows.isEmpty() ? "CONNECTED"
                : (derived.isEmpty() ? "UNKNOWN" : "CONFIG_ONLY"));
        out.put("verdict", verdict);
        if ("DIRECT".equals(verdict)) {
            out.put("hint", "可直接在 direct[0] 的实例上查询该资源（detail-panels/table-metadata/cloud-detail 以此为坐标）");
        } else if ("CONNECTED".equals(verdict)) {
            out.put("hint", "该资源由 connections 中的连接解析/可达（位置坐标的 providerType=NACOS 表示"
                    + "「连接定义登记在配置中心」，实际端点在连接上；回答实例时用连接名/连接详情端点，"
                    + "不要把 mse-* 配置实例说成数据库实例）");
        } else if ("CONFIG_ONLY".equals(verdict)) {
            String tip = ("TOPIC".equals(resourceType) || "CONSUMER_GROUP".equals(resourceType))
                    ? "可再用 cloud-detail 按名称反查承载它的云 MQ 实例（只读、有界 2.2s）"
                    : "先刷新对应数据库连接，使其以真实实例坐标入库后再查";
            out.put("hint", "该资源仅由配置文本（Nacos）识别，尚未在任何直连实例入库——不要回答成配置实例；"
                    + tip);
        } else {
            out.put("hint", "目录里没有位置记录（未扫描或权限裁剪）");
        }
        return out;
    }

    /**
     * 统一搜索 RESOURCE/SOURCE 行级判据预解析（2026-11-22 MCP 面接线）——与 REST 面
     * {@code InfrastructureUnifiedSearchQueryService#resolveResourceAuthz} 的链路
     * **逐件同源**（那边 javadoc 的原文判据链）：{@link #resourceScope}（key 权限 →
     * AccessScope，与 infra_resources.search 同一构造）→
     * {@code allowedCatalogScope(SEARCH, 全类型)}（含 prod 位置对只 view 用户的
     * SCOPE_FORBIDDEN 收窄，与资源检索同判）→ {@code selectAuthorizedSourceKeys}
     * （V7 源注册表毫秒级预解析）→ sha256 hex 形状过滤（脏 key 剔除而非熔断）。
     * 统一搜索不另造第二套授权语义；两侧代码各自私有（QueryService 同款理由——
     * 跨包够不着），判据漂移由本注释与 QueryService#resolveResourceAuthz 互相锚定。
     *
     * <p><b>返回值三态</b>：null=判据不可得（三件套未装配 / 白名单不含 RESOURCE 与
     * SOURCE / 解析异常 / 无授权位置 / 授权集形状过滤后为空），调用侧据此把两类从
     * 下推白名单移除（fail-closed，两组不出现，其余分组照常）；非空=授权 source_key
     * 集，随检索下推（RESOURCE 行数组求交、SOURCE 活桥 IN）。异常吞掉而非上抛：
     * 判据缺席即不可见，不把资源域判据链的故障放大成整次搜索失败——REST 面同款
     * 降级（那边有 warn 日志；本类无日志设施，降级行为由两侧同构测试钉住）。
     */
    private List<String> resolveResourceAuthz(
            McpPrincipal principal, List<String> objectTypes) {
        if (!objectTypes.contains("RESOURCE") && !objectTypes.contains("SOURCE")) {
            return null;
        }
        if (resourcePolicy == null || resourceCatalogMapper == null || catalogRuntime == null) {
            // 判据链不完整（核心未装配/切片装配/测试替身）：不带判据就不放行——
            // mapper 侧对 null 的语义是 RESOURCE/SOURCE 行整段丢弃，fail-closed。
            return null;
        }
        try {
            List<InfrastructureAllowedLocation> allowed = resourcePolicy.allowedCatalogScope(
                    resourceScope(principal),
                    InfrastructureCatalogAction.SEARCH,
                    EnumSet.allOf(InfrastructureResourceType.class));
            if (allowed == null || allowed.isEmpty()) {
                return null;
            }
            List<String> keys = resourceCatalogMapper.selectAuthorizedSourceKeys(
                    catalogRuntime.origin(), allowed);
            if (keys == null || keys.isEmpty()) {
                return null;
            }
            List<String> safe = new ArrayList<String>(keys.size());
            for (String key : keys) {
                String trimmed = key == null ? null : key.trim();
                if (trimmed != null && SOURCE_KEY_SHAPE.matcher(trimmed).matches()) {
                    safe.add(trimmed);
                }
            }
            return safe.isEmpty() ? null : Collections.unmodifiableList(safe);
        } catch (RuntimeException ex) {
            // 目录被禁用（requireCatalogEnabled 抛出）或解析链任何一步失败：判据缺席
            // 即不可见（fail-closed），不放大成整次搜索失败。
            return null;
        }
    }

    /**
     * 连接目录的 per-key ns 作用域下推（2026-11-21）：policy 圈了 namespaces 时把它写进
     * query.namespaces（服务端 WHERE 过滤）。**下推不后滤**（S2 判例）：拿到结果再在
     * invoker 层滤行，total（服务端 count）仍是未过滤口径——「命中 100 条、看到 3 条」
     * 的谎报比空结果更误导翻页。调用方显式 namespaces 与 policy 求交；**空交集报
     * -32602 而不是下推空集**（2026-11-25 实测修正）：服务端把空列表当「不过滤」，
     * 下推空集等于把圈外的行全部放出来（同一判例在环境作用域上实测过 214→329）。
     * policy 未圈（null）零变化。
     */
    private static void applyConnectionNamespaceScope(
            McpPrincipal principal, InfrastructureConnectionQuery query) {
        Set<String> allowed = principal.getCredentialPolicy().getNamespaces();
        if (allowed != null && !allowed.isEmpty()) {
            List<String> requested = query.getNamespaces();
            List<String> effective = new ArrayList<String>();
            if (requested == null || requested.isEmpty()) {
                effective.addAll(allowed);
            } else {
                for (String namespace : requested) {
                    if (allowed.contains(namespace)) {
                        effective.add(namespace);
                    }
                }
                if (effective.isEmpty()) {
                    throw McpException.invalidParams("namespaces 超出本 key 的命名空间作用域：请求="
                            + requested + "，允许=" + new ArrayList<String>(allowed)
                            + "（作用域是硬边界，不会降级为不过滤）");
                }
            }
            query.setNamespaces(effective);
        }
        applyConnectionEnvironmentScope(principal, query);
    }

    /**
     * 连接目录的 per-key **环境**作用域下推（2026-11-24「一键环境标识」）：
     * key 圈了 environments 时写进 query.environments（服务端 WHERE 过滤）。
     * 与 ns 同判例——**下推不后滤**（total 必须同口径）；调用方显式环境与 policy 求交。
     *
     * <p><b>空交集报 -32602，不下推空集</b>（2026-11-25 生产实测修正）：服务端
     * {@code matches()} 对空列表的语义是「不过滤」——早前注释写的「空集一页翻不到」
     * 与实现相反。实测：qa/uat 作用域 key 传 {@code environments:["prod"]} 时，
     * census 回了 **329 行（含生产）**而不是 0 行。作用域是硬边界：请求超出范围时
     * 直接拒绝，并回允许集，让模型一轮自我纠正。</p>
     */
    private static void applyConnectionEnvironmentScope(
            McpPrincipal principal, InfrastructureConnectionQuery query) {
        Set<String> allowed = principal.getCredentialPolicy().getEnvironments();
        if (allowed == null || allowed.isEmpty()) {
            return;
        }
        List<String> requested = query.getEnvironments();
        List<String> effective = new ArrayList<String>();
        if (requested == null || requested.isEmpty()) {
            effective.addAll(allowed);
        } else {
            for (String environment : requested) {
                if (environment != null
                        && allowed.contains(environment.trim().toLowerCase(java.util.Locale.ROOT))) {
                    effective.add(environment);
                }
            }
            if (effective.isEmpty()) {
                throw McpException.invalidParams("environments 超出本 key 的环境作用域：请求="
                        + requested + "，允许=" + new ArrayList<String>(allowed)
                        + "（环境作用域是硬边界，不会降级为不过滤；生产是否可见由签发 key 时决定）");
            }
        }
        query.setEnvironments(effective);
    }

    /**
     * 详情面板族共用的 resourceKey 必填检查（与 get 分支的消息/语义逐字同款——
     * 同一个参数在七个 action 下报错口径必须一致，多写一份措辞就会漂移）。
     */
    private static String requireResourceKeyArg(Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        if (resourceKey == null || resourceKey.isEmpty()) {
            throw McpException.invalidParams("resourceKey 必填");
        }
        return resourceKey;
    }

    /**
     * 详情面板族的域异常翻译入口（2026-11-21）：service 链抛出的
     * {@link InfrastructureCatalogException} 按 {@code catalogToRpc} 就近翻译成
     * JSON-RPC 错误；service 方法要么返回 VO 要么抛域异常，返回 null 不在此链语义内。
     */
    private Object translateCatalogException(String resourceKey,
                                             java.util.function.Supplier<Object> fetch) {
        try {
            return fetch.get();
        } catch (InfrastructureCatalogException ex) {
            throw catalogToRpc(ex, resourceKey);
        }
    }

    /**
     * REST 400/403/404 语义 → JSON-RPC 错误码的就近翻译（与 REST 面的
     * {@code InfrastructureExceptionHandler#statusFor} 同一张对照表的 MCP 版）。
     *
     * <p>为什么必须翻：放任域异常上抛会被 handler 的 catch(RuntimeException) 原样
     * 甩出（只记账不改形），agent 统一看到 -32603 级别的失败——无从分辨「resourceKey
     * 拼错（改参数再试）」「类型不符（换 action）」「数据面暂不可用（稍后重试）」。
     * 对照关系：RESOURCE_NOT_FOUND（REST 404）与类型/参数前置校验 INVALID_REQUEST、
     * UNSUPPORTED_RESOURCE_TYPE（REST 400）→ -32602（参数问题，与 get 的「查无此键
     * 按参数问题报」同判例）；SCOPE_FORBIDDEN（REST 403，生产位置策略门）→ -32003；
     * 其余 SOURCE_x / DATA_STORE_x 等数据面错误（REST 503/500）→ -32603 带域码名——
     * 对 agent 的含义是「稍后重试或换来源」，不是参数问题。
     */
    private static McpException catalogToRpc(InfrastructureCatalogException ex, String resourceKey) {
        InfrastructureCatalogErrorCode code = ex.getErrorCode();
        if (code == InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND) {
            if (resourceKey == null) {
                return McpException.invalidParams("检索无此资源（RESOURCE_NOT_FOUND）："
                        + "换关键词，或先用 infra_resources.sources 确认来源已登记");
            }
            return McpException.invalidParams("resourceKey=\"" + resourceKey
                    + "\" 不存在（已删除、尚未扫描，或 resourceKey 拼写有误）；"
                    + "可先用 infra_resources.search 按 keyword 检索拿到正确的 resourceKey");
        }
        // v3.3：底座未就绪（空库/迁移未跑/投影表缺失）必须可行动——不是「内部错误」。
        // 此前该码落到 handler 兜底，agent 只能看到 INTERNAL_ERROR，无法判断该等还是该改。
        if (code == InfrastructureCatalogErrorCode.CATALOG_NOT_READY) {
            return new McpException(-32603, "CATALOG_NOT_READY：资源目录尚未就绪"
                    + "（宿主的 infra 迁移/投影表还没建好，或数据面暂不可用）。"
                    + "这是「环境未完成初始化」而不是参数错误：稍后重试，"
                    + "或让宿主确认 infra flyway 迁移已执行。");
        }
        if (code == InfrastructureCatalogErrorCode.INVALID_REQUEST) {
            return McpException.invalidParams("INVALID_REQUEST：resourceKey=\"" + resourceKey
                    + "\" 的参数或资源类型不符合该动作（table-metadata 仅 TABLE 资源且 "
                    + "structureVariantId 须为 12 位指纹前缀或 unfingerprinted；topic-config "
                    + "仅 TOPIC；consumer-group-detail 仅 CONSUMER_GROUP；index-mapping 仅 INDEX）；"
                    + "可先用 infra_resources.get 确认 resourceType");
        }
        if (code == InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE) {
            return McpException.invalidParams("该资源类型/产品未实现此面（UNSUPPORTED_RESOURCE_TYPE，"
                    + "resourceKey=\"" + resourceKey + "\"：如 detail-panels 未覆盖该产品，"
                    + "或该产品的 scanner 未实现这个定义端点）");
        }
        if (code == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN) {
            return McpException.forbidden("范围被拒（SCOPE_FORBIDDEN，resourceKey="
                    + resourceKey + "）：该资源所在位置超出本 key 的可见/生产策略范围");
        }
        /*
         * 2026-11-24：来源未启用是环境边界，不是参数错误也不是「资源不存在」。此前
         * 只回域码 + 安全短语（The infrastructure source is disabled），agent 会误判
         * 成 resourceKey 错了或资源没扫到。必须同时说清「哪些问题仍然答得了」和
         * 「宿主侧怎么开」，否则 AI 问句（表结构/索引/消费者）在这个宿主上会走死。
         */
        if (code == InfrastructureCatalogErrorCode.SOURCE_DISABLED) {
            return new McpException(-32603, "SOURCE_DISABLED：该资源所在来源当前未启用"
                    + "（宿主未登记该来源凭据/数据面，或来源开关关闭）。这不是参数错误："
                    + "resourceKey=\"" + resourceKey + "\" 仍可 get——locations[] 回答在哪实例，"
                    + "consoleLink 回答去哪看；需要表结构/索引/消费者明细时，"
                    + "让宿主启用对应来源（infrastructure.nacos-sources / credential-domains）后重试。");
        }
        return McpException.internal("数据面错误 " + code.name() + "：" + code.getSafeMessage());
    }

    /**
     * 来源声明取数 + 可选 sourceId 精确过滤（2026-11-20，仅 infra_resources.sources）。
     *
     * <p>为什么在 invoker 层内存过滤而不是下沉 service：REST 侧 /sources 没有查询参数形态
     * （控制台整页消费全量），来源表是小表（与 platform_links.list 的 keyword 过滤同判例），
     * 为 MCP 单独扩接口会让两条读路径分叉。无命中返回空数组（「没有这个来源」是正常结果）；
     * 未过滤时原样透传 service 返回（含 null——数据面缺席保留旧「原样返回 null」行为）。
     */
    private List<InfrastructureSourceDescriptorVO> resourceSources(
            Map<String, Object> args, InfrastructureAccessScope scope) {
        List<InfrastructureSourceDescriptorVO> sources = resourceLocatorService.sources(scope);
        String sourceId = str(args, "sourceId");
        if (sourceId == null || sourceId.isEmpty()) {
            return sources;
        }
        List<InfrastructureSourceDescriptorVO> matched = new ArrayList<InfrastructureSourceDescriptorVO>();
        if (sources != null) {
            for (InfrastructureSourceDescriptorVO row : sources) {
                if (row != null && sourceId.equals(row.getSourceId())) {
                    matched.add(row);
                }
            }
        }
        return matched;
    }

    // ═══ 2026-11-19 刀1：connections.list / resources.search 的游标续页 ═══

    /**
     * 连接目录的取数 + nextCursor 装配。为什么在 invoker 层做信封而不是下沉 VO：
     * VO 是三中心共用契约（REST 同一形状），为 MCP 单独加字段会让 REST 面跟着变；
     * MCP 面的翻页语义（游标）本来就是 MCP 调用方的诉求，收在 MCP 层。
     *
     * <p>模式判定按「调用方是否显式带 sortBy」：带了=服务端有确定排序（SQL 带
     * 决胜列），走 key 模式真键分页；没带=默认序对 MCP 是未承诺的服务端实现细节
     * （资源侧带关键词时是 BM25 打分序，VO 里取不出可比较的键），只能 page 模式
     * 尽力防重——取舍与已知边界见 {@link McpListCursor} 类注释。</p>
     */
    /**
     * census 短 TTL 缓存（2026-11-26，2.0.170）：扫描并发时 reconcile 会占用 PG 连接，
     * 期间重复 census 容易越过 2s 软预算转异步（稳态探针实测 00:53/00:55 两次 -32004）。
     * 缓存只按「key 身份 + 作用域 + 参数」分桶，绝不跨 key 共享；15s 内重复调用直接复用，
     * 回包 `cache={hit,ageMs,ttlSeconds}` 如实标注——新鲜度结论的最长滞后就是这 15s。
     */
    /** 可被单测调小的 TTL/旧值窗口（生产值 15s / 300s）。 */
    static volatile long censusCacheTtlMs = 15_000L;
    /**
     * 2.0.176：过期旧值可继续服务的最长时间——扫描全量重写窗口内首次 census 仍可能 >2s；
     * 过期后先毫秒返回旧值并后台单飞刷新（cache.stale=true、ageMs 如实），
     * 把「任何时刻 ≤2s」建立在「最多 5 分钟旧」的显式代价上。
     */
    static volatile long censusCacheStaleMs = 300_000L;
    /** detail-panels 复用窗口（生产 15s；0 = 关闭缓存，每次实时读中间件）。可被单测调小。 */
    static volatile long detailPanelCacheTtlMs = 15_000L;
    /** 复用窗口硬上界 = provider 下发的 ttlSeconds（60s）：必须短于前端刷新周期。 */
    static final int DETAIL_PANEL_CACHE_MAX_SECONDS = 60;
    private static final int CENSUS_CACHE_MAX = 128;
    private final java.util.concurrent.ConcurrentHashMap<String, CachedCensus> censusCache =
            new java.util.concurrent.ConcurrentHashMap<String, CachedCensus>();
    private final java.util.concurrent.ConcurrentHashMap<String, Object> censusLocks =
            new java.util.concurrent.ConcurrentHashMap<String, Object>();
    /** 后台刷新（单线程、daemon）：过期旧值返回后由它补新，避免请求线程被重算拖住。 */
    private final java.util.concurrent.ExecutorService censusRefresher =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "infra-census-refresh");
                    thread.setDaemon(true);
                    return thread;
                }
            });
    private final java.util.Set<String> censusRefreshing =
            java.util.Collections.newSetFromMap(
                    new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    /** 资源检索短缓存（2.0.183）：扫描写窗口内 search 会被拖到语句超时，按作用域+参数分桶。 */
    private final java.util.concurrent.ConcurrentHashMap<String, CachedCensus> searchCache =
            new java.util.concurrent.ConcurrentHashMap<String, CachedCensus>();
    private final java.util.concurrent.ConcurrentHashMap<String, Object> searchLocks =
            new java.util.concurrent.ConcurrentHashMap<String, Object>();
    private final java.util.Set<String> searchRefreshing =
            java.util.Collections.newSetFromMap(
                    new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    /**
     * detail-panels 短 TTL 缓存（2026-11-27）：该动作为**实时读中间件**（Kafka describe /
     * Redis INFO / ES mapping），生产实测 1.2–1.3s。多个 agent 轮询同一资源时会把这份
     * 代价乘以请求数——既压中间件，也让 MCP 感知延迟贴着 2s 预算。
     *
     * <p>键含 {@link #scopeFingerprint}（权限 + environments + namespaces）：不同 key 的
     * 可见位置不同，绝不串用。TTL 由属性 {@code detail-panel-cache-seconds}（默认 15s）
     * 决定，必须小于 provider 下发的 60s 刷新周期。只缓存成功结果——异常照常上抛，
     * 下一次立刻重试（失败不能被缓存「雪藏」）。</p>
     */
    private final java.util.concurrent.ConcurrentHashMap<String, CachedPanel> detailPanelCache =
            new java.util.concurrent.ConcurrentHashMap<String, CachedPanel>();
    private final java.util.concurrent.ConcurrentHashMap<String, Object> detailPanelLocks =
            new java.util.concurrent.ConcurrentHashMap<String, Object>();

    @jakarta.annotation.PreDestroy
    void shutdownCensusRefresher() {
        censusRefresher.shutdownNow();
    }

    private static final class CachedCensus {
        final Map<String, Object> payload;
        final long createdAt;
        final long expiresAt;

        CachedCensus(Map<String, Object> payload, long createdAt, long expiresAt) {
            this.payload = payload;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
        }
    }

    /** detail-panels 缓存条目：载荷是 {@code InfrastructureResourcePanelVO}（非 Map），单列一类。 */
    private static final class CachedPanel {
        final Object payload;
        final long createdAt;
        final long expiresAt;

        CachedPanel(Object payload, long createdAt, long expiresAt) {
            this.payload = payload;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
        }
    }

    /** 任何真实刷新之后立刻失效 census / search / detail-panels 缓存——15s 窗口不该把「刚刷完」挡在门外。 */
    private void invalidateCensusCache() {
        censusCache.clear();
        searchCache.clear();
        detailPanelCache.clear();
    }

    private Object connectionCensusCached(McpPrincipal principal, Map<String, Object> args) {
        final String key = censusCacheKey(principal, args);
        long now = System.currentTimeMillis();
        CachedCensus cached = censusCache.get(key);
        if (cached != null && cached.expiresAt > now) {
            return withCensusCacheMeta(cached.payload, true, false, now - cached.createdAt);
        }
        if (cached != null && (now - cached.createdAt) <= censusCacheStaleMs) {
            // 2.0.176：过期但仍在旧值窗口 → 立刻回旧值（不阻塞请求），后台单飞补新。
            scheduleCensusRefresh(key, principal, args);
            return withCensusCacheMeta(cached.payload, true, true, now - cached.createdAt);
        }
        Object lock = censusLocks.computeIfAbsent(key, ignored -> new Object());
        try {
            synchronized (lock) {
                now = System.currentTimeMillis();
                cached = censusCache.get(key);
                if (cached != null && cached.expiresAt > now) {
                    return withCensusCacheMeta(cached.payload, true, false, now - cached.createdAt);
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> payload = (Map<String, Object>) connectionCensus(principal, args);
                if (isEmptyCensus(payload)) {
                    // 快照发布窗口内 connections.list 会瞬时看到 0 行；这种瞬时形态不入缓存，
                    // 否则 5 分钟旧值窗口会把「假空清册」端给调用方（2026-11-26 生产实测）。
                    return withCensusCacheMeta(payload, false, false, 0L);
                }
                long created = System.currentTimeMillis();
                if (censusCache.size() >= CENSUS_CACHE_MAX) {
                    for (Map.Entry<String, CachedCensus> entry : censusCache.entrySet()) {
                        if (entry.getValue().expiresAt <= created) {
                            censusCache.remove(entry.getKey(), entry.getValue());
                        }
                    }
                }
                censusCache.put(key, new CachedCensus(payload, created, created + censusCacheTtlMs));
                return withCensusCacheMeta(payload, false, false, 0L);
            }
        } finally {
            censusLocks.remove(key, lock);
        }
    }

    /**
     * detail-panels 的短 TTL 复用（2026-11-27）。见 {@link #detailPanelCache} 字段注释：
     * 只缓存**成功**结果、键含作用域指纹、过期即真重读（不做 stale 回放——面板是
     * 「此刻中间件什么样」，旧值比慢更糟）。
     *
     * <p>单飞：同一键并发请求只让一个线程进中间件，其余等效串行复用结果——这也是
     * 对中间件压力的直接削减（agent 并发轮询同一 topic 时不再各打一遍 describe）。</p>
     */
    private Object detailPanelsCached(McpPrincipal principal, String resourceKey, String environment) {
        return detailPanelsCached(principal, resourceKey, environment, false);
    }

    private Object detailPanelsCached(McpPrincipal principal, String resourceKey,
                                      String environment, boolean refresh) {
        final String key = scopeFingerprint(principal) + "|rk=" + resourceKey
                + "|env=" + (environment == null ? "" : environment.trim().toLowerCase(java.util.Locale.ROOT));
        if (refresh) {
            Object fresh = resourceLocatorService.detailPanels(
                    resourceKey, environment, true, resourceScope(principal));
            long ttlMs = detailPanelCacheTtlMs;
            if (ttlMs > 0L && fresh != null) {
                long created = System.currentTimeMillis();
                detailPanelCache.put(key, new CachedPanel(fresh, created, created + ttlMs));
            }
            return fresh;
        }
        return cachedByKey(key, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                return resourceLocatorService.detailPanels(
                        resourceKey, environment, resourceScope(principal));
            }
        });
    }

    /**
     * 定义端点的短 TTL 复用（2026-11-27，与 {@link #detailPanelsCached} 同一窗口与单飞）。
     * 三类定义（TOPIC_CONFIG / CONSUMER_GROUP_DETAIL / INDEX_MAPPING）都真实读中间件，
     * 生产实测 topic-config 可到 2086ms 触发 -32004 异步；复用窗口让重复问询回到毫秒级。
     *
     * <p>键含**定义类型**：同一 resourceKey 不可能既是 TOPIC_CONFIG 又是 INDEX_MAPPING，
     * 但把类型写进键是廉价的自证（与 2.0.232「键必须覆盖全部区分维」同一纪律）。</p>
     */
    private Object definitionCached(McpPrincipal principal, String definitionKind,
                                    String resourceKey,
                                    java.util.function.Supplier<Object> loader) {
        // 键含定义类型 + 资源：同 key 不跨类型串用（2.0.232 纪律），值仍由调用方给 loader。
        final String key = scopeFingerprint(principal) + "|def=" + definitionKind
                + "|rk=" + resourceKey;
        return cachedByKey(key, loader);
    }

    /**
     * 通用短 TTL 复用（2026-11-27 收敛）：detail-panels / 定义三端点 / 内容搜索共用同一套
     * 窗口、单飞与上界。**键由调用方构造**并必须覆盖全部区分维（2.0.232 教训：漏一维就串）。
     * 只缓存成功——loader 抛异常直接上抛，下一次立刻重试。
     */
    private Object cachedByKey(final String key, java.util.function.Supplier<Object> loader) {
        long ttlMs = detailPanelCacheTtlMs;
        if (ttlMs <= 0L) {
            return loader.get();
        }
        long now = System.currentTimeMillis();
        CachedPanel cached = detailPanelCache.get(key);
        if (cached != null && cached.expiresAt > now) {
            return cached.payload;
        }
        Object lock = detailPanelLocks.computeIfAbsent(key, ignored -> new Object());
        try {
            synchronized (lock) {
                now = System.currentTimeMillis();
                cached = detailPanelCache.get(key);
                if (cached != null && cached.expiresAt > now) {
                    return cached.payload;
                }
                Object payload = loader.get();
                long created = System.currentTimeMillis();
                if (detailPanelCache.size() >= CENSUS_CACHE_MAX) {
                    for (Map.Entry<String, CachedPanel> entry : detailPanelCache.entrySet()) {
                        if (entry.getValue().expiresAt <= created) {
                            detailPanelCache.remove(entry.getKey(), entry.getValue());
                        }
                    }
                }
                detailPanelCache.put(key, new CachedPanel(payload, created, created + ttlMs));
                return payload;
            }
        } finally {
            detailPanelLocks.remove(key, lock);
        }
    }

    /**
     * 资源检索短缓存（2.0.183）：扫描写窗口内 search 偶发被拖到语句超时（闭包门禁 2027ms）。
     * 键 = 生效权限 + 作用域 + 取数参数（**不含 keyId**：同权限的多把 key 共享结果，
     * 也不跨权限泄漏）；15s 新鲜 + 5min 旧值先回、后台单飞刷新。
     */
    private Object resourcesSearchCached(McpPrincipal principal, Map<String, Object> args) {
        final String key = searchCacheKey(principal, args);
        long now = System.currentTimeMillis();
        CachedCensus cached = searchCache.get(key);
        if (cached != null && cached.expiresAt > now) {
            return withCacheMeta(cached.payload, true, false, now - cached.createdAt);
        }
        if (cached != null && (now - cached.createdAt) <= censusCacheStaleMs) {
            scheduleSearchRefresh(key, principal, args);
            return withCacheMeta(cached.payload, true, true, now - cached.createdAt);
        }
        Object lock = searchLocks.computeIfAbsent(key, ignored -> new Object());
        try {
            synchronized (lock) {
                now = System.currentTimeMillis();
                cached = searchCache.get(key);
                if (cached != null && cached.expiresAt > now) {
                    return withCacheMeta(cached.payload, true, false, now - cached.createdAt);
                }
                Map<String, Object> payload = storeSearchResult(key, principal, args);
                if (payload == null) {
                    return null;
                }
                return withCacheMeta(payload, false, false, 0L);
            }
        } finally {
            searchLocks.remove(key, lock);
        }
    }

    private Map<String, Object> storeSearchResult(String key, McpPrincipal principal,
                                                  Map<String, Object> args) {
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) resourcesSearchResult(principal, args);
        if (payload == null) {
            return null;
        }
        long created = System.currentTimeMillis();
        if (searchCache.size() >= CENSUS_CACHE_MAX) {
            for (Map.Entry<String, CachedCensus> entry : searchCache.entrySet()) {
                if (entry.getValue().expiresAt <= created) {
                    searchCache.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        searchCache.put(key, new CachedCensus(payload, created, created + censusCacheTtlMs));
        return payload;
    }

    private void scheduleSearchRefresh(final String key, final McpPrincipal principal,
                                       final Map<String, Object> args) {
        if (!searchRefreshing.add(key)) {
            return;
        }
        censusRefresher.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    storeSearchResult(key, principal, args);
                } catch (RuntimeException failure) {
                    org.slf4j.LoggerFactory.getLogger(McpToolInvoker.class).warn(
                            "search 后台刷新失败（保留旧值）key={} type={}", key,
                            failure.getClass().getSimpleName());
                } finally {
                    searchRefreshing.remove(key);
                }
            }
        });
    }

    private static String searchCacheKey(McpPrincipal principal, Map<String, Object> args) {
        StringBuilder builder = new StringBuilder(192);
        builder.append(scopeFingerprint(principal));
        /*
         * 2.0.231 缺陷修复：键必须覆盖**全部**落入查询的过滤维。此前漏了
         * resourceTypes/structureStatuses/parentPath/matchMode/locationHealth——
         * 同 keyword/env/product/page 但不同资源类型的两问会串用同一缓存
         * （生产实测：TOPIC 查询后紧随的 CONSUMER_GROUP 查询命中 TOPIC 载荷，
         * 直接导致 agent 拿到错类型资源再被 fail-closed 拒绝）。
         */
        String[] keys = {"keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "locationHealth",
                "pageSize", "pageNum", "sortBy", "sortOrder", "cursor"};
        for (String argKey : keys) {
            Object value = args.get(argKey);
            builder.append('|').append(argKey).append('=')
                    .append(value instanceof java.util.Collection
                            ? sorted((java.util.Collection<?>) value) : String.valueOf(value));
        }
        return builder.toString();
    }

    /** 生效权限 + 作用域（不含 key 身份）——同权限的多把 key 共享缓存结果。 */
    private static String scopeFingerprint(McpPrincipal principal) {
        StringBuilder builder = new StringBuilder(96);
        java.util.List<String> permissions = new ArrayList<String>(principal.getPermissions());
        java.util.Collections.sort(permissions);
        builder.append("p:").append(permissions);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        builder.append("|e:").append(sorted(policy == null ? null : policy.getEnvironments()));
        builder.append("|n:").append(sorted(policy == null ? null : policy.getNamespaces()));
        return builder.toString();
    }

    /** key 身份 + 生效权限 + 作用域 + 影响取数的全部参数；列表参数排序后入键。 */
    private static String censusCacheKey(McpPrincipal principal, Map<String, Object> args) {
        StringBuilder builder = new StringBuilder(192);
        builder.append(scopeFingerprint(principal));
        String[] keys = {"keyword", "environments", "productTypes", "healthState",
                "maxConnections", "freshnessWindowSeconds"};
        for (String argKey : keys) {
            Object value = args.get(argKey);
            builder.append('|').append(argKey).append('=')
                    .append(value instanceof java.util.Collection
                            ? sorted((java.util.Collection<?>) value) : String.valueOf(value));
        }
        return builder.toString();
    }

    /** 空清册（0 连接且未截断）= 疑似快照发布窗口的瞬时形态，不作为可缓存结果。 */
    private static boolean isEmptyCensus(Map<String, Object> payload) {
        Object summary = payload == null ? null : payload.get("summary");
        if (!(summary instanceof Map)) {
            return false;
        }
        Map<?, ?> values = (Map<?, ?>) summary;
        Object total = values.get("totalConnections");
        Object truncated = values.get("truncated");
        return total instanceof Number && ((Number) total).longValue() == 0L
                && !Boolean.TRUE.equals(truncated);
    }

    private static String sorted(java.util.Collection<?> values) {
        if (values == null || values.isEmpty()) {
            return "[]";
        }
        java.util.List<String> copy = new ArrayList<String>(values.size());
        for (Object value : values) {
            copy.add(String.valueOf(value));
        }
        java.util.Collections.sort(copy);
        return copy.toString();
    }

    /**
     * 后台刷新：同一 key 只在途一次。计算失败保留旧值——下一次过期窗口继续提供旧值并重试，
     * 不把「刷新失败」变成「接口失败」。
     */
    private void scheduleCensusRefresh(final String key, final McpPrincipal principal,
                                       final Map<String, Object> args) {
        if (!censusRefreshing.add(key)) {
            return;
        }
        censusRefresher.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    Object refreshed = connectionCensus(principal, args);
                    if (refreshed instanceof Map) {
                        long created = System.currentTimeMillis();
                        @SuppressWarnings("unchecked")
                        Map<String, Object> payload = (Map<String, Object>) refreshed;
                        censusCache.put(key, new CachedCensus(payload, created,
                                created + censusCacheTtlMs));
                    }
                } catch (RuntimeException failure) {
                    org.slf4j.LoggerFactory.getLogger(McpToolInvoker.class).warn(
                            "census 后台刷新失败（保留旧值）key={} msg={}", key,
                            io.github.dengmeiluan.infra.catalog.InfrastructureSafeText
                                    .maskCredentialShaped(failure.getMessage()));
                } finally {
                    censusRefreshing.remove(key);
                }
            }
        });
    }

    private static Object withCensusCacheMeta(Map<String, Object> payload, boolean hit,
                                              boolean stale, long ageMs) {
        return withCacheMeta(payload, hit, stale, ageMs);
    }

    /** 通用缓存元信息（census / search 共用）；始终返回独立副本。 */
    private static Object withCacheMeta(Map<String, Object> payload, boolean hit,
                                        boolean stale, long ageMs) {
        // 必须复制外壳：缓存里的是「无 cache 元信息」的原件，命中/未命中都返回独立副本——
        // 直接改共享 payload 会让先返回的调用方在第二次调用后看到 hit=true（单测已钉）。
        Map<String, Object> copy = new LinkedHashMap<String, Object>(payload);
        Map<String, Object> meta = new LinkedHashMap<String, Object>();
        meta.put("hit", Boolean.valueOf(hit));
        meta.put("stale", Boolean.valueOf(stale));
        meta.put("ageMs", Long.valueOf(ageMs));
        meta.put("ttlSeconds", Long.valueOf(censusCacheTtlMs / 1000L));
        meta.put("staleMaxSeconds", Long.valueOf(censusCacheStaleMs / 1000L));
        copy.put("cache", meta);
        return copy;
    }

    /**
     * infra_connections.census（2026-11-25）：连接 × 资源生成 × 目录状态清册。
     *
     * <p>逐条 {@code related} 是 N 次往返（329 连接 ≈ 329 次调用），清册按页 200 条
     * 批量取物化计数（一次 {@code in (...)}），一次调用给出有界行集 + 按环境/产品汇总
     * ——用户要的「逐连接核对资源是否正常生成」由它原样回答。</p>
     *
     * <p>三态不合并：{@code resourceStatus}=GENERATED（count>0）/ ZERO（count==0）/
     * UNKNOWN（无资源读权、计数服务未装配、或该源尚未入物化表）。{@code reachable}
     * 只在真校验过时有值，与 related 同判例（healthState 是目录健康，不是可达性）。
     * 行只含元数据，不含任何凭据字段——census 不需要过 applyTo。</p>
     */
    private Object connectionCensus(McpPrincipal principal, Map<String, Object> args) {
        int max = Math.min(Math.max(integer(args, "maxConnections", 500), 1), 2000);
        int freshnessWindowSeconds = Math.min(
                Math.max(integer(args, "freshnessWindowSeconds", 1800), 60), 86_400);
        boolean maySeeResources = principal.hasPermission(RESOURCE_VIEW) && resourceCountService != null;
        boolean maySeeFreshness = principal.hasPermission(RESOURCE_VIEW) && scanFreshnessService != null;
        InfrastructureConnectionQuery query = connectionQuery(args);
        applyConnectionNamespaceScope(principal, query);
        query.setPageSize(200);

        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        Map<String, Map<String, Integer>> byEnvironment = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Integer> byProductType = new LinkedHashMap<String, Integer>();
        Map<String, Integer> unknownByProduct = new LinkedHashMap<String, Integer>();
        List<String> zeroResourceIds = new ArrayList<String>();
        List<String> unknownResourceIds = new ArrayList<String>();
        long total = 0L;
        String snapshotVersion = null;
        int scanned = 0;
        int withResources = 0;
        int zeroResources = 0;
        int unknownResources = 0;
        long resourceRows = 0L;
        int reachable = 0;
        int unreachable = 0;
        int neverVerified = 0;
        int compositionFull = 0;
        int compositionPartial = 0;
        Map<String, Integer> compositionMissingByGroup = new LinkedHashMap<String, Integer>();
        int freshScans = 0;
        int staleScans = 0;
        int neverScannedScans = 0;
        int failingScans = 0;
        int partialScans = 0;
        int failedScans = 0;
        long oldestScanAgeSeconds = -1L;
        long maxScanDurationMillis = -1L;
        boolean freshnessUnavailable = false;

        for (int pageNum = 1; scanned < max; pageNum += 1) {
            query.setPageNum(pageNum);
            InfrastructureConnectionListVO page = connectionService.list(query);
            if (page == null || page.getRecords() == null || page.getRecords().isEmpty()) {
                break;
            }
            if (snapshotVersion == null) {
                snapshotVersion = page.getSnapshotVersion();
            }
            total = page.getTotal();
            List<InfrastructureConnectionVO> records = page.getRecords();
            List<String> ids = new ArrayList<String>(records.size());
            for (InfrastructureConnectionVO record : records) {
                ids.add(record.getConnectionId());
            }
            Map<String, Long> counts = maySeeResources
                    ? resourceCountService.countsByConnectionId(snapshotVersion, ids, true)
                    : Collections.<String, Long>emptyMap();
            Map<String, Map<String, Object>> scanFreshness =
                    Collections.<String, Map<String, Object>>emptyMap();
            if (maySeeFreshness) {
                Map<String, Map<String, Object>> fetched =
                        scanFreshnessService.freshnessByConnectionId(snapshotVersion, ids, true);
                if (fetched == null) {
                    // null = 查询不可用（缺代际/失败）：整页不标 neverScanned，如实报不可得。
                    freshnessUnavailable = true;
                } else {
                    scanFreshness = fetched;
                }
            }
            for (InfrastructureConnectionVO record : records) {
                if (scanned >= max) {
                    break;
                }
                scanned += 1;
                Long count = counts.get(record.getConnectionId());
                String product = record.getProductType() == null ? "unknown" : record.getProductType();
                String status = count == null ? "UNKNOWN"
                        : (count.longValue() > 0L ? "GENERATED" : "ZERO");
                if (count == null) {
                    unknownResources += 1;
                    unknownResourceIds.add(record.getConnectionId());
                    // 「未入物化表」按产品聚合：生产实测 14 条全是无扫描器产品（CANAL/DINGTALK/
                    // KETTLEPACK/ORACLE/OSS/SQLSERVER）——给调用方一眼看出是「模型缺失」而非漏扫。
                    bump(unknownByProduct, product);
                } else if (count.longValue() > 0L) {
                    withResources += 1;
                    resourceRows += count.longValue();
                } else {
                    zeroResources += 1;
                    zeroResourceIds.add(record.getConnectionId());
                }
                Boolean reach = reachableOf(record);
                if (record.getLastVerifiedAt() == null) {
                    neverVerified += 1;
                } else if (Boolean.TRUE.equals(reach)) {
                    reachable += 1;
                } else if (Boolean.FALSE.equals(reach)) {
                    unreachable += 1;
                } else {
                    neverVerified += 1;
                }
                String environment = record.getEnvironment() == null ? "unknown" : record.getEnvironment();
                Map<String, Integer> envStats = byEnvironment.get(environment);
                if (envStats == null) {
                    envStats = new LinkedHashMap<String, Integer>();
                    envStats.put("connections", Integer.valueOf(0));
                    envStats.put("withResources", Integer.valueOf(0));
                    envStats.put("zeroResources", Integer.valueOf(0));
                    envStats.put("unknownResources", Integer.valueOf(0));
                    byEnvironment.put(environment, envStats);
                }
                bump(envStats, "connections");
                bump(envStats, count == null ? "unknownResources"
                        : (count.longValue() > 0L ? "withResources" : "zeroResources"));
                Integer productSeen = byProductType.get(product);
                byProductType.put(product, Integer.valueOf(productSeen == null ? 1 : productSeen.intValue() + 1));

                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("connectionId", record.getConnectionId());
                row.put("name", record.getDisplayName());
                row.put("productType", record.getProductType());
                // 实例坐标是「这条连接属于哪个实例」的答案（非凭据字段，不过 applyTo）
                row.put("instanceId", record.getInstanceId());
                row.put("instanceName", record.getInstanceName());
                row.put("environment", record.getEnvironment());
                row.put("namespace", firstNonBlank(record.getNamespaceId(), record.getNamespaceName()));
                row.put("healthState", record.getHealthState());
                row.put("connectivityStatus", record.getConnectivityStatus());
                row.put("lastVerifiedAt", record.getLastVerifiedAt());
                row.put("reachable", reach);
                row.put("resourceCount", count);
                row.put("resourceStatus", status);
                /*
                 * 2.0.157：逐连接「元数据组成」七个组的存在位（只有布尔，不含任何值）——
                 * 回答「这条连接的元数据到底齐不齐」。口径与清册 Excel 的七组一致：
                 * 身份/配置坐标/环境来源/端点/健康验证/凭据态/资源反查。端点/凭据只报
                 * 「有没有」，值仍不出回包（census 原判例：行只含元数据，不过 applyTo）。
                 */
                Map<String, Boolean> groups = connectionMetadataGroups(record, count);
                int groupCount = 0;
                for (Boolean present : groups.values()) {
                    if (Boolean.TRUE.equals(present)) {
                        groupCount += 1;
                    }
                }
                row.put("metadataGroups", groups);
                row.put("metadataGroupCount", Integer.valueOf(groupCount));
                /*
                 * 2.0.158：最近一次扫描事实（读目录，不触达中间件）。fresh = 最近成功且
                 * 年龄 ≤ freshnessWindowSeconds；NEVER_SCANNED 不等于「刚扫过」。
                 */
                if (maySeeFreshness && !freshnessUnavailable) {
                    Map<String, Object> scan = scanFreshness.get(record.getConnectionId());
                    if (scan == null) {
                        scan = new LinkedHashMap<String, Object>();
                        scan.put("scanStatus", null);
                        scan.put("lastAttemptAt", null);
                        scan.put("lastSuccessAt", null);
                        scan.put("scanAgeSeconds", null);
                        scan.put("nextAttemptAfter", null);
                        scan.put("retryDueInSeconds", null);
                        scan.put("durationMillis", null);
                        scan.put("consecutiveFailures", null);
                        scan.put("errorCode", null);
                        scan.put("structureInspectedAt", null);
                        scan.put("structureAgeSeconds", null);
                        scan.put("neverScanned", Boolean.TRUE);
                        scan.put("fresh", Boolean.FALSE);
                        neverScannedScans += 1;
                    } else {
                        scan.put("neverScanned", Boolean.FALSE);
                        Object age = scan.get("scanAgeSeconds");
                        /*
                         * 2.0.167：PARTIAL 也是「数据已刷新」——扫描器把能读的读了，
                         * 只是部分子步骤失败；写入侧 only-SUCCESS 才更新 last_success_at，
                         * 若读取侧也要求 last_success_at 非空，权限受限/部分失败的源会
                         * 永远显示「旧」（实测生产 10 条 fail 中多数是 PARTIAL）。
                         * fresh 口径改为 SUCCESS 或 PARTIAL 且年龄 ≤ 窗口；status 仍如实回 PARTIAL，
                         * freshBasis 标明依据（SUCCESS/PARTIAL/RETRY），不把失败藏掉。
                         */
                        boolean partial = "PARTIAL".equals(scan.get("scanStatus"));
                        boolean hasSuccess = scan.get("lastSuccessAt") != null;
                        boolean fresh = (hasSuccess || partial)
                                && age instanceof Long
                                && ((Long) age).longValue() <= freshnessWindowSeconds;
                        scan.put("freshBasis", hasSuccess ? "SUCCESS"
                                : (partial ? "PARTIAL" : "RETRY"));
                        scan.put("fresh", Boolean.valueOf(fresh));
                        if (fresh) {
                            freshScans += 1;
                        } else {
                            staleScans += 1;
                        }
                        if ("PARTIAL".equals(scan.get("scanStatus"))) {
                            partialScans += 1;
                        } else if ("FAILED".equals(scan.get("scanStatus"))) {
                            failedScans += 1;
                        }
                        if ("FAILED".equals(scan.get("scanStatus"))
                                || "PARTIAL".equals(scan.get("scanStatus"))) {
                            failingScans += 1;
                        }
                        if (age instanceof Long
                                && (((Long) age).longValue() > oldestScanAgeSeconds)) {
                            oldestScanAgeSeconds = ((Long) age).longValue();
                        }
                        Object duration = scan.get("durationMillis");
                        if (duration instanceof Long
                                && ((Long) duration).longValue() > maxScanDurationMillis) {
                            maxScanDurationMillis = ((Long) duration).longValue();
                        }
                    }
                    row.put("scan", scan);
                }
                if (groupCount == 7) {
                    compositionFull += 1;
                } else {
                    compositionPartial += 1;
                }
                for (Map.Entry<String, Boolean> entry : groups.entrySet()) {
                    if (!Boolean.TRUE.equals(entry.getValue())) {
                        bump(compositionMissingByGroup, entry.getKey());
                    }
                }
                rows.add(row);
            }
            if (records.size() < 200) {
                break;
            }
        }

        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("totalConnections", Long.valueOf(total));
        summary.put("scanned", Integer.valueOf(scanned));
        summary.put("truncated", Boolean.valueOf(total > scanned));
        summary.put("maxConnections", Integer.valueOf(max));
        summary.put("resourceAccessible", Boolean.valueOf(maySeeResources));
        summary.put("withResources", Integer.valueOf(withResources));
        summary.put("zeroResources", Integer.valueOf(zeroResources));
        summary.put("unknownResources", Integer.valueOf(unknownResources));
        summary.put("resourceRows", Long.valueOf(resourceRows));
        summary.put("reachable", Integer.valueOf(reachable));
        summary.put("unreachable", Integer.valueOf(unreachable));
        summary.put("neverVerified", Integer.valueOf(neverVerified));
        summary.put("byEnvironment", byEnvironment);
        summary.put("byProductType", byProductType);
        summary.put("unknownByProduct", unknownByProduct);
        Map<String, Object> composition = new LinkedHashMap<String, Object>();
        composition.put("full7", Integer.valueOf(compositionFull));
        composition.put("partial", Integer.valueOf(compositionPartial));
        composition.put("missingByGroup", compositionMissingByGroup);
        composition.put("groups", Arrays.asList("identity", "coordinates", "environment",
                "endpoint", "health", "credential", "resource"));
        summary.put("composition", composition);
        if (maySeeFreshness && !freshnessUnavailable) {
            Map<String, Object> freshness = new LinkedHashMap<String, Object>();
            freshness.put("windowSeconds", Integer.valueOf(freshnessWindowSeconds));
            freshness.put("fresh", Integer.valueOf(freshScans));
            freshness.put("stale", Integer.valueOf(staleScans));
            freshness.put("neverScanned", Integer.valueOf(neverScannedScans));
            freshness.put("failing", Integer.valueOf(failingScans));
            freshness.put("partial", Integer.valueOf(partialScans));
            freshness.put("failed", Integer.valueOf(failedScans));
            freshness.put("oldestScanAgeSeconds", oldestScanAgeSeconds < 0L
                    ? null : Long.valueOf(oldestScanAgeSeconds));
            freshness.put("maxScanDurationMillis", maxScanDurationMillis < 0L
                    ? null : Long.valueOf(maxScanDurationMillis));
            summary.put("freshness", freshness);
        } else {
            Map<String, Object> freshness = new LinkedHashMap<String, Object>();
            freshness.put("available", Boolean.FALSE);
            freshness.put("note", maySeeFreshness
                    ? "扫描新鲜度查询不可用（缺快照代际或查询失败）——不可见 ≠ 从未扫描"
                    : "本 key 无 infra:resource-locator:view：扫描新鲜度不可见（不是「从未扫描」）");
            summary.put("freshness", freshness);
        }

        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("summary", summary);
        payload.put("rows", rows);
        payload.put("zeroResourceConnectionIds", zeroResourceIds);
        payload.put("unknownResourceConnectionIds", unknownResourceIds);
        payload.put("snapshotVersion", snapshotVersion);
        payload.put("note", maySeeResources
                ? "resourceCount=null 即 UNKNOWN（该源尚未入物化计数表），不是 0；"
                        + "reachable 仅在真实校验过时有值（verify 只对测试域连接开放），"
                        + "healthState 是目录健康，不代表连接可达；"
                        + "metadataGroups 只报七组元数据的存在位（identity/coordinates/environment/"
                        + "endpoint/health/credential/resource，不含任何值）；"
                        + "scan 为最近一次扫描事实（读目录、不触达中间件）：fresh=最近成功（或 PARTIAL，"
                        + "freshBasis 标明依据）且年龄 ≤ freshnessWindowSeconds；PARTIAL 仍计入 failing，"
                        + "neverScanned 与「刚扫过」是两件事"
                : "本 key 无 infra:resource-locator:view：resourceCount 全为 null（看不见 ≠ 没有）；"
                        + "连接与目录状态照常返回。reachable 语义同上；metadataGroups.resource 亦为 false");
        return payload;
    }

    /** 计数累加（census 的 byEnvironment/分档汇总用；键必须已初始化）。 */
    private static void bump(Map<String, Integer> stats, String key) {
        Integer current = stats.get(key);
        stats.put(key, Integer.valueOf(current == null ? 1 : current.intValue() + 1));
    }

    /**
     * 逐连接元数据七组的存在位（2.0.157，census 用）——只有布尔，不含任何值。
     *
     * <p>口径与清册 Excel 一致：身份（id+产品+实例）/ 配置坐标（ns+group+dataId+format）/
     * 环境来源（env+provider+region 或实例名）/ 端点（摘要或 detailFields 非空）/ 健康
     * （healthState+connectivityStatus）/ 凭据态（secretState 非空）/ 资源反查（count 可得）。
     * 端点与凭据只报「有没有」：值仍不出回包（凭据口径裁剪的前提不因本方法变化）。</p>
     */
    private static Map<String, Boolean> connectionMetadataGroups(
            InfrastructureConnectionVO record, Long resourceCount) {
        Map<String, Boolean> groups = new LinkedHashMap<String, Boolean>();
        boolean identity = notBlank(record.getConnectionId()) && notBlank(record.getProductType())
                && (notBlank(record.getInstanceId()) || notBlank(record.getInstanceName()));
        boolean coordinates = (notBlank(record.getNamespaceId()) || notBlank(record.getNamespaceName()))
                && notBlank(record.getGroup()) && notBlank(record.getDataId())
                && notBlank(record.getConfigFormat());
        boolean environment = notBlank(record.getEnvironment()) && notBlank(record.getProviderType())
                && (notBlank(record.getRegionId()) || notBlank(record.getInstanceName()));
        boolean endpoint = notBlank(record.getEndpointSummary())
                || (record.getDetailFields() != null && !record.getDetailFields().isEmpty());
        boolean health = notBlank(record.getHealthState()) && notBlank(record.getConnectivityStatus());
        boolean credential = record.getSecretState() != null;
        groups.put("identity", Boolean.valueOf(identity));
        groups.put("coordinates", Boolean.valueOf(coordinates));
        groups.put("environment", Boolean.valueOf(environment));
        groups.put("endpoint", Boolean.valueOf(endpoint));
        groups.put("health", Boolean.valueOf(health));
        groups.put("credential", Boolean.valueOf(credential));
        groups.put("resource", Boolean.valueOf(resourceCount != null));
        return groups;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.trim().isEmpty()) {
            return first;
        }
        return second == null || second.trim().isEmpty() ? null : second;
    }

    /**
     * 可达性三态（related / census 共用，2026-11-25）：true/false 只在最近一次连通
     * 校验有结论时成立；从未校验=null（不是「不可达」）。语义锚点见 related 分支注释。
     */
    private static Boolean reachableOf(InfrastructureConnectionVO row) {
        if (row.getLastVerifiedAt() == null || row.getConnectivityStatus() == null) {
            return null;
        }
        String normalized = row.getConnectivityStatus().trim().toUpperCase(java.util.Locale.ROOT);
        if ("AVAILABLE".equals(normalized) || "REACHABLE".equals(normalized)) {
            return Boolean.TRUE;
        }
        if ("UNREACHABLE".equals(normalized) || "FAILED".equals(normalized)
                || "BLOCKED".equals(normalized)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private Object connectionsListResult(McpPrincipal principal, Map<String, Object> args) {
        McpListCursor.Decoded cursor = McpListCursor.take(args, "infra_connections");
        // 2026-11-21 策略化：整份 policy（口径+allowlist+ns）下传信封——applyTo 在 policy
        // 上是唯一裁剪实现（档粗裁 ∩ allowlist 交集），出口不再散拼 scope+allowlist 两步。
        final McpCredentialPolicy credentialPolicy = principal.getCredentialPolicy();
        String argSortBy = str(args, "sortBy");
        if (argSortBy != null) {
            requireChoice("sortBy", argSortBy, SORT_BY_VALUES);
        }
        String argSortOrder = str(args, "sortOrder");
        if (argSortOrder != null) {
            requireChoice("sortOrder", argSortOrder, SORT_ORDER_VALUES);
        }
        int pageSize = integer(args, "pageSize", 20);
        int pageNum = integer(args, "pageNum", 1);
        String[] sort = alignSortContext(cursor, argSortBy, argSortOrder);
        String sortBy = sort[0];
        String sortOrder = sort[1];
        if (cursor != null && cursor.pageSize != pageSize) {
            throw McpException.invalidParams("续页 pageSize 必须与首页一致（游标内=" + cursor.pageSize
                    + "，本次=" + pageSize + "）：改窗口会让页码算术失去意义，请翻完本轮或从头翻");
        }
        InfrastructureConnectionQuery query = connectionQuery(args);
        // per-key ns 作用域（2026-11-21）：policy 圈了 namespaces 时下推进 query——
        // 下推不后滤（S2 判例）：后滤会让 total（服务端计数）保持未过滤口径而谎报命中数。
        applyConnectionNamespaceScope(principal, query);
        query.setSortBy(sortBy);
        // page 模式首页保持旧口径：sortOrder 只透传调用方原值（缺省 null=服务端默认序），
        // 「生效 asc」只是游标编码的占位语义，不得下推成查询参数——默认序不变有测试钉住
        // （resourcesSearchDefaultOrderUntouchedWhenSortAbsent）。key 模式与续页才推生效值。
        query.setSortOrder(sortBy == null && cursor == null ? argSortOrder : sortOrder);
        final InfrastructureConnectionListVO[] lastVo = new InfrastructureConnectionListVO[1];
        final String effectiveSortBy = sortBy;
        McpListCursor.PageSource<InfrastructureConnectionVO> source =
                new McpListCursor.PageSource<InfrastructureConnectionVO>() {
                    @Override
                    public List<InfrastructureConnectionVO> fetch(int page) {
                        query.setPageNum(page);
                        lastVo[0] = connectionService.list(query);
                        return lastVo[0] == null ? null : lastVo[0].getRecords();
                    }
                };
        McpListCursor.ValueOf<InfrastructureConnectionVO> valueOf =
                new McpListCursor.ValueOf<InfrastructureConnectionVO>() {
                    @Override
                    public String value(InfrastructureConnectionVO row) {
                        return connectionSortValue(row, effectiveSortBy);
                    }
                };
        McpListCursor.KeyOf<InfrastructureConnectionVO> keyOf =
                new McpListCursor.KeyOf<InfrastructureConnectionVO>() {
                    @Override
                    public String key(InfrastructureConnectionVO row) {
                        // connectionId 而非 displayName：displayName 不唯一（qa/uat/prod
                        // 同名连接存在，见 orderByOf 的 2.0.50 注释），稳定键必须唯一
                        return row.getConnectionId();
                    }
                };
        if (sortBy == null) {
            return pageModeResult("infra_connections", cursor, source, keyOf, sortOrder, pageNum, pageSize,
                    new TotalSupplier() {
                        @Override
                        public long total() {
                            return lastVo[0] == null ? 0L : lastVo[0].getTotal();
                        }
                    },
                    new EnvelopeSupplier<InfrastructureConnectionVO>() {
                        @Override
                        public Object envelope(List<InfrastructureConnectionVO> records, String nextCursor) {
                            return connectionEnvelope(lastVo[0], records, nextCursor,
                                    credentialPolicy, "infra_connections", "list");
                        }
                    });
        }
        return keyModeResult("infra_connections", cursor, source, valueOf, keyOf, sortBy, sortOrder,
                pageNum, pageSize, connectionSortNumeric(sortBy),
                new EnvelopeSupplier<InfrastructureConnectionVO>() {
                    @Override
                    public Object envelope(List<InfrastructureConnectionVO> records, String nextCursor) {
                        return connectionEnvelope(lastVo[0], records, nextCursor,
                                credentialPolicy, "infra_connections", "list");
                    }
                });
    }

    /**
     * infra_connections.get 的取数与装配（2026-11-20）。
     *
     * <p>取数走资源面 {@code McpResourceReader#connection} 同款「先搜后精确匹配」：
     * {@code InfrastructureConnectionService} 没有按 id 取单条的方法，keyword 检索
     * {@link McpResourceReader#LOOKUP_PAGE_SIZE} 条候选再逐行比对 connectionId——
     * 命中不了就报不存在，绝不猜（猜错会把 A 连接的详情当 B 返回，比 404 严重得多）。
     *
     * <p>行必须过 {@link McpCredentialScope#applyTo}（与 connectionEnvelope 同款裁剪，
     * 这是生产红线：单查绕过口径 = list 之外的后门），回包回显 credentialScope——
     * 受限档行内 endpointSummary/principalSummary 的 null 是「本 key 无权看」，
     * 不是「该连接没有」，不回显口径调用方无从分辨这两个事实。
     */
    /**
     * 按 connectionId 取单行（get / related 共用）：keyword 检索一页再逐行比对。
     *
     * <p>per-key ns 作用域**下推**（S2 判例）：单查缺这一步时，圈了 ns 的 key 按
     * connectionId 仍可单查圈外连接——get/related 就成了 list 口径的旁路（P0）。</p>
     */
    private InfrastructureConnectionListVO findConnectionPage(
            McpPrincipal principal, String connectionId) {
        /*
         * 2026-11-27：按 id 打开连接走 uk(catalog_origin, connection_id) 单行点查（<50ms 量级）。
         * 两条老路都被实测判死：关键词模糊匹配对 70 字符哈希恒 0 命中（BM25 不切词元）；
         * 「扫 1000 行/页精确比对」单次 2.1s（列表装配带 count/facets/resourceCounts）。
         * 点查 miss 时仍退回关键词路径——按名字找连接是既有合法用法。
         */
        InfrastructureConnectionVO direct = connectionService.findById(connectionId);
        if (direct != null) {
            // P0 防旁路：点查命中后必须按调用方 namespace/environment 策略校验可见性，
            // 越权一律返回与「不存在」完全相同的报文（零存在性侧信道）。
            if (!principal.getCredentialPolicy().connectionVisible(direct)) {
                throw McpException.invalidParams("connectionId=\"" + connectionId
                        + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                        + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
            }
            java.util.List<InfrastructureConnectionVO> single =
                    new java.util.ArrayList<InfrastructureConnectionVO>();
            single.add(direct);
            return new InfrastructureConnectionListVO(single, null,
                    java.util.Collections.<String>emptyList(), null, true,
                    direct.getSnapshotVersion(), null, null,
                    java.util.Collections.<io.github.dengmeiluan.infra.vo
                            .InfrastructureConnectionSourceStatusVO>emptyList());
        }
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(connectionId);
        query.setPageNum(1);
        query.setPageSize(McpResourceReader.LOOKUP_PAGE_SIZE);
        applyConnectionNamespaceScope(principal, query);
        InfrastructureConnectionListVO page = connectionService.list(query);
        if (page != null && page.getRecords() != null) {
            McpCredentialPolicy policy = principal.getCredentialPolicy();
            for (InfrastructureConnectionVO record : page.getRecords()) {
                if (!connectionId.equals(record.getConnectionId())) {
                    continue;
                }
                // list(query) 已通过 applyConnectionNamespaceScope 下推命名空间与环境；
                // 若返回行携带明确 namespace / environment，再做纵深防御复核。
                if (record.getNamespace() != null
                        && !policy.namespaceAllowed(record.getNamespace().trim())) {
                    continue;
                }
                if (record.getEnvironment() != null
                        && !policy.environmentAllowed(record.getEnvironment())) {
                    continue;
                }
                return page;
            }
        }
        throw McpException.invalidParams("connectionId=\"" + connectionId
                + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
    }

    private InfrastructureConnectionVO findConnectionRow(McpPrincipal principal, String connectionId) {
        InfrastructureConnectionListVO page = findConnectionPage(principal, connectionId);
        for (InfrastructureConnectionVO record : page.getRecords()) {
            if (connectionId.equals(record.getConnectionId())) {
                return record;
            }
        }
        throw McpException.invalidParams("connectionId 不存在");
    }

    private Map<String, Object> connectionGetResult(McpPrincipal principal, String connectionId) {
        InfrastructureConnectionVO matched = findConnectionRow(principal, connectionId);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        // 2026-11-22 波11 R192：applyTo 带当前调用上下文（本分支字面量 get）——
        // scopeOverride 的 match 带 tool/action 键时只在等值上下文命中（如
        // {match:{tool:"infra_connections",action:"get"}, fieldAllowlist:[url]} 只收窄
        // 单查这一次出参，同一行在 list/refresh 走基线口径）。
        result.put("connection", policy.applyTo(matched, "infra_connections", "get"));
        result.put("credentialScope", policy.getCredentialScope().wireName());
        return result;
    }

    /**
     * refresh 结果按调用方口径裁剪（2026-11-20）：list/refresh 同源同裁——VO 是 @Value
     * 不可变，这里用同构构造重建（records 换裁剪副本，其余字段原样搬运）。
     * 结果为 null（未装配/替身）时原样返回 null，保持旧「数据面缺席」语义。
     * 2026-11-21 策略化：裁剪走 {@link McpCredentialPolicy#applyTo}（档 ∩ allowlist，
     * 与 list 同一实现）；「无裁剪力」短路从「full 档」放宽为「full 档且无 allowlist」
     * ——full+allowlist 的 key 在 list 侧行内被交集收窄，refresh 若短路就是绕过口径的后门。
     * 2026-11-21 波9 W-J1 补刀：短路再补「且无 scopeOverrides」（与 {@link #restrictedConfigScope}
     * 同一判定面）——full+无基线 allowlist+启用 override 的 key，list/get 按 override 收窄行，
     * refresh 短路却回未收窄全量行，同一把 key 两条路两个口径。
     */
    private static InfrastructureConnectionListVO trimmedRefreshResult(
            McpPrincipal principal, InfrastructureConnectionListVO refreshed,
            String tool, String action) {
        if (refreshed == null) {
            return refreshed;
        }
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (policy.getCredentialScope() == McpCredentialScope.FULL
                && policy.getFieldAllowlist() == null
                && policy.getScopeOverrideCount() == 0) {
            return refreshed;
        }
        List<InfrastructureConnectionVO> trimmed = new ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : refreshed.getRecords()) {
            // 2026-11-22 波11 R192：上下文透传到最终 applyTo（复用通道的信封逐行裁剪），
            // refresh 分支的 tool/action 由调用点字面量传入——带 tool/action 键的
            // override 在本通道同样按等值上下文命中，不因复用而丢上下文。
            trimmed.add(policy.applyTo(row, tool, action));
        }
        return new InfrastructureConnectionListVO(trimmed, refreshed.getOptions(),
                refreshed.getWarnings(), refreshed.getCacheExpiresAt(), refreshed.isFromCache(),
                refreshed.getSnapshotVersion(), refreshed.getLastAttemptAt(),
                refreshed.getLastSuccessfulRefreshAt(), refreshed.getSourceStatuses(),
                refreshed.getTotal(), refreshed.getFacets(), refreshed.getScopeSummary());
    }

    /** 资源检索的同款装配（与 connectionsListResult 对称，差异只在取数面与信封形状）。 */
    private Object resourcesSearchResult(McpPrincipal principal, Map<String, Object> args) {
        McpListCursor.Decoded cursor = McpListCursor.take(args, "infra_resources");
        String argSortBy = str(args, "sortBy");
        if (argSortBy != null) {
            requireChoice("sortBy", argSortBy, RESOURCE_SORT_BY_VALUES);
        }
        String argSortOrder = str(args, "sortOrder");
        if (argSortOrder != null) {
            requireChoice("sortOrder", argSortOrder, SORT_ORDER_VALUES);
        }
        int pageSize = integer(args, "pageSize", 20);
        int pageNum = integer(args, "pageNum", 1);
        String[] sort = alignSortContext(cursor, argSortBy, argSortOrder);
        String sortBy = sort[0];
        String sortOrder = sort[1];
        if (cursor != null && cursor.pageSize != pageSize) {
            throw McpException.invalidParams("续页 pageSize 必须与首页一致（游标内=" + cursor.pageSize
                    + "，本次=" + pageSize + "）：改窗口会让页码算术失去意义，请翻完本轮或从头翻");
        }
        final InfrastructureAccessScope scope = resourceScope(principal);
        InfrastructureResourceQuery query = resourceQuery(args);
        query.setSortBy(sortBy);
        // 同 connectionsListResult：page 模式首页不替调用方选默认序（测试钉住 sortBy/
        // sortOrder 双 null），续页沿用游标记录的生效方向保证两页同序。
        query.setSortOrder(sortBy == null && cursor == null ? argSortOrder : sortOrder);
        @SuppressWarnings("unchecked")
        final PageResult<InfrastructureResourceGroupVO>[] lastPage =
                (PageResult<InfrastructureResourceGroupVO>[]) new PageResult<?>[1];
        final String effectiveSortBy = sortBy;
        McpListCursor.PageSource<InfrastructureResourceGroupVO> source =
                new McpListCursor.PageSource<InfrastructureResourceGroupVO>() {
                    @Override
                    public List<InfrastructureResourceGroupVO> fetch(int page) {
                        query.setPageNum(page);
                        lastPage[0] = resourceLocatorService.search(query, scope);
                        return lastPage[0] == null ? null : lastPage[0].getRecords();
                    }
                };
        McpListCursor.ValueOf<InfrastructureResourceGroupVO> valueOf =
                new McpListCursor.ValueOf<InfrastructureResourceGroupVO>() {
                    @Override
                    public String value(InfrastructureResourceGroupVO row) {
                        return resourceSortValue(row, effectiveSortBy);
                    }
                };
        McpListCursor.KeyOf<InfrastructureResourceGroupVO> keyOf =
                new McpListCursor.KeyOf<InfrastructureResourceGroupVO>() {
                    @Override
                    public String key(InfrastructureResourceGroupVO row) {
                        return row.getResourceKey();
                    }
                };
        if (sortBy == null) {
            return pageModeResult("infra_resources", cursor, source, keyOf, sortOrder, pageNum, pageSize,
                    new TotalSupplier() {
                        @Override
                        public long total() {
                            return lastPage[0] == null ? 0L : lastPage[0].getTotal();
                        }
                    },
                    new EnvelopeSupplier<InfrastructureResourceGroupVO>() {
                        @Override
                        public Object envelope(List<InfrastructureResourceGroupVO> records, String nextCursor) {
                            return resourceEnvelope(lastPage[0], records, nextCursor);
                        }
                    },
                    new TotalReliableSupplier() {
                        @Override
                        public boolean reliable() {
                            return lastPage[0] != null && lastPage[0].isTotalReliable();
                        }
                    });
        }
        return keyModeResult("infra_resources", cursor, source, valueOf, keyOf, sortBy, sortOrder,
                pageNum, pageSize, resourceSortNumeric(sortBy),
                new EnvelopeSupplier<InfrastructureResourceGroupVO>() {
                    @Override
                    public Object envelope(List<InfrastructureResourceGroupVO> records, String nextCursor) {
                        return resourceEnvelope(lastPage[0], records, nextCursor);
                    }
                });
    }

    /** page 模式统一收口（默认序）：首页单取 + 续页掐头防重 + total 口径的翻完判定。 */
    private interface TotalSupplier {
        long total();
    }

    /** 资源侧 total 可能不可靠（totalReliable=false），翻完判定要按标记收口。 */
    private interface TotalReliableSupplier {
        boolean reliable();
    }

    private interface EnvelopeSupplier<T> {
        Object envelope(List<T> records, String nextCursor);
    }

    private <T> Object pageModeResult(String tool, McpListCursor.Decoded cursor,
                                      McpListCursor.PageSource<T> source, McpListCursor.KeyOf<T> keyOf,
                                      String sortOrder, int pageNum, int pageSize, TotalSupplier total,
                                      EnvelopeSupplier<T> envelope) {
        return pageModeResult(tool, cursor, source, keyOf, sortOrder, pageNum, pageSize, total, envelope,
                new TotalReliableSupplier() {
                    @Override
                    public boolean reliable() {
                        return true;
                    }
                });
    }

    private <T> Object pageModeResult(String tool, McpListCursor.Decoded cursor,
                                      McpListCursor.PageSource<T> source, McpListCursor.KeyOf<T> keyOf,
                                      String sortOrder, int pageNum, int pageSize, TotalSupplier total,
                                      EnvelopeSupplier<T> envelope, TotalReliableSupplier totalReliable) {
        if (cursor == null) {
            List<T> rows = source.fetch(pageNum);
            if (rows == null) {
                // 数据面缺席（服务未装配/测试替身）：保留旧「原样返回 null」的行为
                return null;
            }
            List<T> records = new ArrayList<T>(rows);
            return envelope.envelope(records,
                    nextPageCursor(tool, records, sortOrder, pageNum + 1, pageSize, keyOf,
                            total.total(), totalReliable.reliable()));
        }
        McpListCursor.Served<T> served = McpListCursor.servePage(tool, cursor, source, keyOf);
        if (served.absent) {
            return null;
        }
        String next = served.nextCursor;
        if (next != null && totalReliable.reliable()
                && (long) cursor.pageNum * pageSize >= total.total()) {
            // total 可靠时提前判翻完，省掉一轮「拿到空页才知道结束」的空调用
            next = null;
        }
        return envelope.envelope(served.records, next);
    }

    /** page 模式的 nextCursor：空页/可靠 total 判定翻完 → null；否则编码下一页页码 + 末行稳定键。 */
    private static <T> String nextPageCursor(String tool, List<T> records, String sortOrder,
                                             int nextPageNum, int pageSize, McpListCursor.KeyOf<T> keyOf,
                                             long total, boolean totalReliable) {
        if (records.isEmpty()) {
            return null;
        }
        if (totalReliable && (long) (nextPageNum - 1) * pageSize >= total) {
            return null;
        }
        T last = records.get(records.size() - 1);
        if (last == null || keyOf.key(last) == null) {
            return null;
        }
        return McpListCursor.encode(tool, "page", null, sortOrder, nextPageNum, pageSize,
                null, keyOf.key(last));
    }

    /** key 模式统一收口（显式排序）：首页单取编游标 + 续页键分页扫描。 */
    private <T> Object keyModeResult(String tool, McpListCursor.Decoded cursor,
                                     McpListCursor.PageSource<T> source, McpListCursor.ValueOf<T> valueOf,
                                     McpListCursor.KeyOf<T> keyOf, String sortBy, String sortOrder,
                                     int pageNum, int pageSize, boolean numeric,
                                     EnvelopeSupplier<T> envelope) {
        if (cursor == null) {
            List<T> rows = source.fetch(pageNum);
            if (rows == null) {
                return null;
            }
            List<T> records = new ArrayList<T>(rows);
            String next = null;
            if (records.size() >= pageSize) {
                // 满页才可能还有下一页；不满页=最后一页（不预取下一页探测，边界处
                // 客户端可能多打一轮空续页——换来首页零额外查询，取舍见 McpListCursor 注记）
                T last = records.get(records.size() - 1);
                if (last != null && keyOf.key(last) != null) {
                    next = McpListCursor.encode(tool, "key", sortBy, sortOrder, pageNum, pageSize,
                            valueOf.value(last), keyOf.key(last));
                }
            }
            return envelope.envelope(records, next);
        }
        McpListCursor.Served<T> served = McpListCursor.serveKeyset(tool, cursor, numeric, source, valueOf, keyOf);
        if (served.absent) {
            return null;
        }
        return envelope.envelope(served.records, served.nextCursor);
    }

    /**
     * 参数与游标的排序上下文对齐：续页缺省继承游标值（不必重抄 sortBy/sortOrder）；
     * 给了但与游标不同→-32602（翻页途中换序，前后的页不在一个序列里，续下去必然漏/重）。
     * 返回 [生效 sortBy（null=默认序）, 生效 sortOrder]。
     */
    private static String[] alignSortContext(McpListCursor.Decoded cursor, String argSortBy, String argSortOrder) {
        String sortBy = argSortBy;
        String sortOrder = argSortOrder == null ? "asc" : argSortOrder;
        if (cursor != null) {
            if (sortBy == null) {
                sortBy = cursor.sortBy;
            } else if (!sortBy.equals(cursor.sortBy)) {
                throw McpException.invalidParams("续页的 sortBy 不得与首页不同（游标内=" + cursor.sortBy
                        + "，本次=" + sortBy + "）：翻页途中换序会漏行/重行，请从头翻新序列");
            }
            if (argSortOrder == null) {
                sortOrder = cursor.sortOrder;
            } else if (!argSortOrder.equals(cursor.sortOrder)) {
                throw McpException.invalidParams("续页的 sortOrder 不得与首页不同（游标内=" + cursor.sortOrder
                        + "，本次=" + argSortOrder + "）：翻页途中换序会漏行/重行，请从头翻新序列");
            }
        }
        return new String[]{sortBy, sortOrder};
    }

    /**
     * 连接信封：逐字段搬 VO（与 @Value 序列化字段同集）+ nextCursor + credentialScope。
     * 两处加字段必须同步（契约测试钉住：VO 字段 + nextCursor + credentialScope = 信封键集）。
     *
     * <p>2026-11-20：records 逐行按调用方 key 的口径裁剪（构造副本，目录元信息不动），
     * 信封回显 credentialScope 让调用方知道本轮行经过哪档——不回显的话，
     * endpointSummary=null 会被读成「这条连接没有连接串」，而事实是「本 key 无权看」，
     * 两个事实对下一步动作的指引完全不同。
     * 2026-11-21 策略化：裁剪入口从 {@link McpCredentialScope#applyTo}（仅档位）升级为
     * {@link McpCredentialPolicy#applyTo}（档位 ∩ allowlist 交集 + 摘要按族归零）——
     * 信封键集不变（credentialScope 回显保持最小，allowlist/namespaces 摘要不进信封：
     * 键集有契约测试，扩展面走 infra_mcp_admin.keys-get）。
     */
    private static Map<String, Object> connectionEnvelope(InfrastructureConnectionListVO vo,
                                                          List<InfrastructureConnectionVO> records,
                                                          String nextCursor,
                                                          McpCredentialPolicy credentialPolicy,
                                                          String tool, String action) {
        List<InfrastructureConnectionVO> trimmed = new ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : records) {
            // 2026-11-22 波11 R192：applyTo 带当前调用上下文（本信封只服务 list 分支，
            // tool/action 由 connectionsListResult 的两处调用点字面量传入）——带
            // tool/action 键的 scopeOverride 只在等值上下文命中，list/get/refresh
            // 各自独立判定，互不串口径。
            trimmed.add(credentialPolicy.applyTo(row, tool, action));
        }
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("records", trimmed);
        envelope.put("options", vo.getOptions());
        envelope.put("warnings", vo.getWarnings());
        envelope.put("cacheExpiresAt", vo.getCacheExpiresAt());
        envelope.put("fromCache", Boolean.valueOf(vo.isFromCache()));
        envelope.put("snapshotVersion", vo.getSnapshotVersion());
        envelope.put("lastAttemptAt", vo.getLastAttemptAt());
        envelope.put("lastSuccessfulRefreshAt", vo.getLastSuccessfulRefreshAt());
        envelope.put("sourceStatuses", vo.getSourceStatuses());
        envelope.put("total", Long.valueOf(vo.getTotal()));
        envelope.put("facets", vo.getFacets());
        envelope.put("scopeSummary", vo.getScopeSummary());
        envelope.put("credentialScope", credentialPolicy.getCredentialScope().wireName());
        envelope.put("nextCursor", nextCursor);
        return envelope;
    }

    /** 资源信封：PageResult 三字段 + nextCursor（字段名与 PageResult 序列化同集）。 */
    private static Map<String, Object> resourceEnvelope(PageResult<InfrastructureResourceGroupVO> page,
                                                        List<InfrastructureResourceGroupVO> records,
                                                        String nextCursor) {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("total", Long.valueOf(page.getTotal()));
        envelope.put("records", records);
        envelope.put("totalReliable", Boolean.valueOf(page.isTotalReliable()));
        envelope.put("nextCursor", nextCursor);
        return envelope;
    }

    /**
     * 连接排序键 → 行取值（规范形）。name 走 displayName（与 SQL
     * detail_json->>'displayName' 同源，orderByOf 2.0.50 口径）；verifiedAt/latency
     * 转 long 十进制（时间截到毫秒，与 SQL 全精度 timestamptz 的差异只在同毫秒并列，
     * 由稳定键决胜兜底）。
     */
    private static String connectionSortValue(InfrastructureConnectionVO row, String sortBy) {
        if ("verifiedAt".equals(sortBy)) {
            Instant at = row.getLastVerifiedAt();
            return at == null ? null : String.valueOf(at.toEpochMilli());
        }
        if ("latency".equals(sortBy)) {
            Long latency = row.getLatencyMs();
            return latency == null ? null : String.valueOf(latency.longValue());
        }
        return row.getDisplayName();
    }

    /**
     * 资源排序键 → 行取值（规范形）。displayName 走 logicalResourceName——投影列
     * display_name = logicalResourceName ?: resourceName（InfraSearchDocMaintainer#
     * displayOf），VO 的 logicalResourceName 已做同一合并。lastSeenAt 同连接侧截毫秒。
     */
    private static String resourceSortValue(InfrastructureResourceGroupVO row, String sortBy) {
        if ("instanceCount".equals(sortBy)) {
            return String.valueOf(row.getInstanceCount());
        }
        if ("lastSeenAt".equals(sortBy)) {
            Instant at = row.getLastSeenAt();
            return at == null ? null : String.valueOf(at.toEpochMilli());
        }
        return row.getLogicalResourceName();
    }

    /** 连接排序键的值类型：verifiedAt/latency 数值比，name 文本比。 */
    private static boolean connectionSortNumeric(String sortBy) {
        return "verifiedAt".equals(sortBy) || "latency".equals(sortBy);
    }

    /** 资源排序键的值类型：instanceCount/lastSeenAt 数值比，displayName 文本比。 */
    private static boolean resourceSortNumeric(String sortBy) {
        return "instanceCount".equals(sortBy) || "lastSeenAt".equals(sortBy);
    }

    // ═══ 2026-11-20 G1：受限档的配置内容按生产纪律脱敏（密码永不透出 MCP 面） ═══

    /**
     * 调用方是否处于**受限**凭据口径（可打码态）：{@link McpCredentialScope} 非 full，
     * **或 full 档但设了非空 fieldAllowlist**（2026-11-21 P0 旁路封堵补刀）。
     *
     * <p>2026-11-20 G1 斥候实锤：服务层（DefaultInfrastructureConfigCenterService）只对
     * **生产命名空间**脱敏——非生产的 {@code *_conn.properties} 原文含 {@code passwd=}
     * 明文，受限档（endpoint-account/endpoint/meta）key 只要带 {@code infra:config:view}
     * 就能读到。铁令「密码永不透出 MCP 面」落成纪律：**受限口径视一切命名空间按生产纪律**，
     * 工具面与资源面（McpResourceReader#configContent 复用本判定）的配置内容出参一律
     * 过 {@link ConfigSecretMasker}。
     *
     * <p>2026-11-21 P0 判例修正：原来只判 {@code scope != FULL}，full 档 + 非空 allowlist
     * 的 key 在非生产 ns 的配置原文**完全不打码**——allowlist 排除了 username，配置原文
     * 里的 {@code username=...} 照样出参，连接面收窄了、配置面原样漏，同一把 key 两个面
     * 两个口径。allowlist 是打码的**收窄器**（ConfigSecretMasker 三参 mask 的键可见判据），
     * 设了它就该按它打码，与本档位无关；full 档 + 无 allowlist 零变化（非生产看真值是
     * ConfigSecretMasker 类注释里的既定取舍，不因本条收紧）。四处出口
     * （{@link #maskConfigBodyIfRestricted} / {@link #maskedConfigContent} /
     * {@link #maskedDiff} / {@link #maskedHistoryContent}）都汇到本谓词，改这一处即全封。
     *
     * <p>2026-11-21 波8 兵蚁 P2-1 补刀：scopeOverrides 启用（非空）也算受限——override 是
     * 连接行维度的收窄，配置面无法按行映射哪条覆盖命中，唯一安全选择是整 key 按受限
     * 打码（保守方向；override 只可能比基线**更窄**，不会把受限误放宽）。full + 无
     * allowlist + 无 override 的 key 零变化。
     */
    static boolean restrictedConfigScope(McpPrincipal principal) {
        return principal != null
                && (principal.getCredentialScope() != McpCredentialScope.FULL
                        || principal.getCredentialPolicy().getFieldAllowlist() != null
                        || principal.getCredentialPolicy().getScopeOverrideCount() > 0);
    }

    /**
     * 文本出口的口径脱敏（受限档才施加；null/无命中原样返回，{@link ConfigSecretMasker#mask} 幂等）。
     * 2026-11-21 P0：脱敏档位=当前 key 的 credentialScope——原来固定 full 词汇表，
     * meta 档仍能从配置原文读到 host/username，旁路连接面裁剪。
     * 2026-11-21 策略化：allowlist 随 policy 传给三参 mask——字段白名单是打码的**收窄器**
     * （键可见 iff 档允许且叶段 ∈ allowlist，只收不放），出口不再各自散拼判定（choke point）。
     */
    static String maskConfigBodyIfRestricted(McpPrincipal principal, String content) {
        return restrictedConfigScope(principal)
                ? ConfigSecretMasker.mask(content, principal.getCredentialScope(),
                        principal.getCredentialPolicy().getFieldAllowlist())
                : content;
    }

    /**
     * 单份配置原文的口径脱敏：受限档且确有凭据键被打码时重建 VO（masked 如实置真，
     * sizeBytes 保留数据面事实的原文大小——打码改的是出参不是原文）；否则原样返回同一实例
     * （幂等：服务层已打码的生产内容 / 无凭据键的普通配置零变化、不虚标 masked）。
     * 2026-11-21 策略化：allowlist 随 policy 下传（同 {@link #maskConfigBodyIfRestricted}）；
     * md5 原样透传（get-config 出口随后由 withContentMd5 对打码后的内容重算——
     * 打码改了出参，旧 md5 对新内容必然不等，透传只为 builder 完整性）。
     */
    static InfrastructureConfigContentVO maskedConfigContent(
            McpPrincipal principal, InfrastructureConfigContentVO vo) {
        if (vo == null || !restrictedConfigScope(principal)) {
            return vo;
        }
        String maskedBody = ConfigSecretMasker.mask(vo.getContent(), principal.getCredentialScope(),
                principal.getCredentialPolicy().getFieldAllowlist());
        if (maskedBody.equals(vo.getContent())) {
            return vo;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .format(vo.getFormat())
                .content(maskedBody)
                .sizeBytes(vo.getSizeBytes())
                .truncated(vo.isTruncated())
                .publicGroup(vo.isPublicGroup())
                .masked(true)
                .md5(vo.getMd5())
                .build();
    }

    /** diff 行文本（left/right）的口径脱敏——行文本是内容出参，与 get-config 同一条封堵线。 */
    private static InfrastructureConfigDiffVO maskedDiff(
            McpPrincipal principal, InfrastructureConfigDiffVO vo) {
        if (vo == null || !restrictedConfigScope(principal)
                || (vo.getLines() == null && vo.getKeyDiff() == null)) {
            return vo;
        }
        List<InfrastructureConfigDiffVO.DiffLineVO> lines = null;
        if (vo.getLines() != null) {
            lines = new ArrayList<InfrastructureConfigDiffVO.DiffLineVO>(vo.getLines().size());
            for (InfrastructureConfigDiffVO.DiffLineVO line : vo.getLines()) {
                if (line == null) {
                    lines.add(null);
                    continue;
                }
                lines.add(InfrastructureConfigDiffVO.DiffLineVO.builder()
                        .kind(line.getKind())
                        .leftNumber(line.getLeftNumber())
                        .rightNumber(line.getRightNumber())
                        .left(maskConfigBodyIfRestricted(principal, line.getLeft()))
                        .right(maskConfigBodyIfRestricted(principal, line.getRight()))
                        .build());
            }
        }
        InfrastructureConfigDiffVO.KeyDiffVO maskedKeyDiff = maskKeyDiff(principal, vo.getKeyDiff());
        return InfrastructureConfigDiffVO.builder()
                .paired(vo.isPaired())
                .pairingRule(vo.getPairingRule())
                .leftNamespaceId(vo.getLeftNamespaceId())
                .leftEnvironment(vo.getLeftEnvironment())
                .leftGroup(vo.getLeftGroup())
                .leftDataId(vo.getLeftDataId())
                .rightNamespaceId(vo.getRightNamespaceId())
                .rightEnvironment(vo.getRightEnvironment())
                .rightGroup(vo.getRightGroup())
                .rightDataId(vo.getRightDataId())
                .addedLines(vo.getAddedLines())
                .removedLines(vo.getRemovedLines())
                .changedLines(vo.getChangedLines())
                .identical(vo.isIdentical())
                .truncated(vo.isTruncated())
                .lines(lines)
                .keyDiff(maskedKeyDiff)
                .build();
    }

    private static InfrastructureConfigDiffVO.KeyDiffVO maskKeyDiff(
            McpPrincipal principal, InfrastructureConfigDiffVO.KeyDiffVO keyDiff) {
        if (keyDiff == null) {
            return null;
        }
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyLeft = maskKeyValueEntries(
                principal, keyDiff.getOnlyInLeft());
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> onlyRight = maskKeyValueEntries(
                principal, keyDiff.getOnlyInRight());
        List<InfrastructureConfigDiffVO.ChangedKeyEntryVO> changed =
                new ArrayList<InfrastructureConfigDiffVO.ChangedKeyEntryVO>();
        if (keyDiff.getChanged() != null) {
            for (InfrastructureConfigDiffVO.ChangedKeyEntryVO item : keyDiff.getChanged()) {
                if (item == null) {
                    continue;
                }
                String maskedLeft = maskKeyDiffValue(principal, item.getKey(), item.getLeftValue());
                String maskedRight = maskKeyDiffValue(principal, item.getKey(), item.getRightValue());
                boolean diffMasked = item.isValueDiffMasked()
                        || (maskedLeft != null && maskedLeft.equals(maskedRight));
                changed.add(InfrastructureConfigDiffVO.ChangedKeyEntryVO.builder()
                        .key(item.getKey())
                        .leftValue(maskedLeft)
                        .rightValue(maskedRight)
                        .valueDiffMasked(diffMasked)
                        .build());
            }
        }
        return InfrastructureConfigDiffVO.KeyDiffVO.builder()
                .onlyInLeft(onlyLeft)
                .onlyInRight(onlyRight)
                .changed(changed)
                .sameCount(keyDiff.getSameCount())
                .build();
    }

    private static List<InfrastructureConfigDiffVO.KeyValueEntryVO> maskKeyValueEntries(
            McpPrincipal principal, List<InfrastructureConfigDiffVO.KeyValueEntryVO> entries) {
        if (entries == null) {
            return null;
        }
        List<InfrastructureConfigDiffVO.KeyValueEntryVO> out =
                new ArrayList<InfrastructureConfigDiffVO.KeyValueEntryVO>(entries.size());
        for (InfrastructureConfigDiffVO.KeyValueEntryVO item : entries) {
            if (item == null) {
                continue;
            }
            out.add(InfrastructureConfigDiffVO.KeyValueEntryVO.builder()
                    .key(item.getKey())
                    .value(maskKeyDiffValue(principal, item.getKey(), item.getValue()))
                    .build());
        }
        return out;
    }

    private static String maskKeyDiffValue(McpPrincipal principal, String key, String rawValue) {
        if (rawValue == null || rawValue.isEmpty() || "******".equals(rawValue.trim())) {
            return rawValue;
        }
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (ConfigSecretMasker.isMaskedKey(key, policy.getCredentialScope(), policy.getFieldAllowlist())) {
            return "******";
        }
        return ConfigSecretMasker.maskValue(key, rawValue);
    }

    /**
     * 历史原文的口径脱敏（与 maskedConfigContent 同款取舍：确有打码才重建并置 masked）。
     * 2026-11-21 策略化：allowlist 随 policy 下传三参 mask（同款收窄器语义）。
     */
    private static InfrastructureConfigHistoryContentVO maskedHistoryContent(
            McpPrincipal principal, InfrastructureConfigHistoryContentVO vo) {
        if (vo == null || !restrictedConfigScope(principal)) {
            return vo;
        }
        String maskedBody = ConfigSecretMasker.mask(vo.getContent(), principal.getCredentialScope(),
                principal.getCredentialPolicy().getFieldAllowlist());
        if (maskedBody.equals(vo.getContent())) {
            return vo;
        }
        return InfrastructureConfigHistoryContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .nid(vo.getNid())
                .content(maskedBody)
                .masked(true)
                .truncated(vo.isTruncated())
                .build();
    }

    // ═══ 2026-11-21 配置写路径与 per-key 命名空间作用域（infra_config_center） ═══

    /**
     * per-key 命名空间作用域判定（2026-11-21）：infra_config_center 一切带 namespaceId
     * 参数的 action（含 publish-config、diff 的 left/right 两侧）分派前过这一道——
     * key 的凭据策略圈了 namespaces 集合时，圈外命名空间一律 -32003（fail-closed：
     * 签发人明确圈了范围，就把「圈外的一切」挡住）。集合 null/空=不限制（yml/存量 key
     * 全零变化）。判定收敛在 {@link McpCredentialPolicy#namespaceAllowed}——唯一事实源，
     * 本方法只做 MCP 错误翻译，绝不复制第二套集合判定。
     */
    private static void requireConfigNamespaceAllowed(McpPrincipal principal, String namespaceId) {
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (!policy.namespaceAllowed(namespaceId)) {
            throw McpException.forbidden("key 未授权该命名空间（per-key namespaces 作用域）："
                    + namespaceId + " 不在本 key 的命名空间清单内——连接/配置两面的下钻被拒；"
                    + "需要访问请让签发人把该命名空间加进 key 的 namespaces，或换一把具备该作用域的 key");
        }
        /*
         * 2026-11-25 生产实测补洞：只圈了 environments 的 key 此前仍能读 prd 命名空间配置
         * （namespaces=null 被当成「不限制」）。「一键环境标识」在配置面同样是硬边界：
         * 没显式圈 namespaces 时，命名空间必须能映射到某个允许环境（id 等于 env，或以
         * env- / env_ 开头）。生产命名空间（prd/intl-prd…）因此自然被挡住，fail-closed。
         * 需要自定义命名空间（如 spider）请显式签发 namespaces。
         */
        java.util.Set<String> envs = policy.getEnvironments();
        if ((policy.getNamespaces() == null || policy.getNamespaces().isEmpty())
                && envs != null && !envs.isEmpty() && namespaceId != null
                && !namespaceMatchesEnvironments(namespaceId, envs)) {
            /*
             * 2.0.156：生产命名空间（prd / intl-prd …）的标签与环境名（prod）不同名，
             * 映射规则天然挡死「圈了 prod 也读不到生产配置」。生产读取按用户口径要
             * 「限制人群」：只有 key 显式圈了 prod 环境 **且** 持超管权限
             * （infra:connection:export-production，与生产导出同一权限串）才放行；
             * 出参仍走服务层生产脱敏（maskProductionSecrets 默认 true：密钥/账号/URL
             * 按 key 档位打码），生产可写凭证明文永不出现在任何回包。
             */
            if (!prodNamespaceAllowedForSuperAdmin(principal, namespaceId, envs)) {
                throw McpException.forbidden("key 的环境作用域不含命名空间 \"" + namespaceId
                        + "\"（允许环境=" + envs + "）：生产/未映射命名空间需显式 namespaces，"
                        + "或圈 prod 环境并持超管权限 "
                        + io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION
                        + "——不是参数错误，是作用域边界");
            }
        }
    }

    /** 生产命名空间标签：按 [-_] 分词后含 prd/prod 段（prd、intl-prd、prd-xxx…）。 */
    static boolean isProductionNamespaceLabel(String namespaceId) {
        if (namespaceId == null) {
            return false;
        }
        for (String token : namespaceId.trim().toLowerCase(java.util.Locale.ROOT).split("[-_]")) {
            if ("prd".equals(token) || "prod".equals(token)) {
                return true;
            }
        }
        return false;
    }

    /** 生产配置读取的「限制人群」：显式 prod 环境 + 超管权限，两者缺一不可。 */
    private static boolean prodNamespaceAllowedForSuperAdmin(
            McpPrincipal principal, String namespaceId, java.util.Set<String> envs) {
        if (!isProductionNamespaceLabel(namespaceId)) {
            return false;
        }
        boolean prodEnv = false;
        for (String env : envs) {
            if (env != null && "prod".equalsIgnoreCase(env.trim())) {
                prodEnv = true;
                break;
            }
        }
        return prodEnv && principal.hasPermission(
                io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION);
    }

    /** 命名空间 → 环境映射（只用于「没显式圈 namespaces」时的 fail-closed 兜底）。 */
    private static boolean namespaceMatchesEnvironments(String namespaceId, java.util.Set<String> envs) {
        String id = namespaceId.trim().toLowerCase(java.util.Locale.ROOT);
        for (String env : envs) {
            if (env == null) {
                continue;
            }
            String normalized = env.trim().toLowerCase(java.util.Locale.ROOT);
            if (normalized.isEmpty()) {
                continue;
            }
            if (id.equals(normalized) || id.startsWith(normalized + "-")
                    || id.startsWith(normalized + "_")) {
                return true;
            }
        }
        return false;
    }

    /**
     * publish-config 的服务层异常 → JSON-RPC 错误（2026-11-21）。
     *
     * <p>对照 REST 的 statusFor：PRODUCTION_PUBLISH_FORBIDDEN（REST 403）是策略拒绝 →
     * -32003 forbidden（对 agent 的含义=「换非生产命名空间或走人工流程」，不是参数错）；
     * PUBLISH_CONFLICT（REST 409）是乐观锁冲突 → -32603 家族如实带码（JSON-RPC 没有
     * 409 家族；语义=「远端已被别人修改，重新 get-config 取新 md5 再试」，可自愈重试，
     * 不是要上报的事故）；其余（DATA_PLANE_TIMEOUT 等）→ -32603 带域码名。
     */
    private static McpException publishFailureToRpc(InfrastructureConfigCenterException ex) {
        // 2026-11-21 波10 R182：不再拼 ex.getMessage()——双参构造（translate 包 cause）的
        // message 曾带 Nacos SDK 原文（serverAddr/user 坐标）；异常收口后 message=code，
        // 这里只透 code+固定文案，原文留服务端日志（cause 在异常链上，打堆栈即见）。
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            // 2026-11-21 用户红线：public 共享命名空间无条件禁写（无开关可放行）。
            // 照 PRODUCTION_PUBLISH_FORBIDDEN 范式 → -32003 forbidden（策略拒绝），
            // 对 agent 的含义=「换非 public 命名空间或走人工流程」，不是参数错。
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，严禁写入；无任何开关可放行——"
                    + "请改在业务命名空间发布，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒发；MCP 面与 REST /config-center/publish 同一条服务层链，"
                    + "infrastructure.config-center.allow-publish-production 由宿主运维决策）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止覆盖发布以防真实凭据被 ****** 覆盖；"
                    + "如需变更请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——远端内容已被他人修改，请重新 get-config 取新 md5 作 baseMd5 再试（不是事故，重试可自愈）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    /**
     * delete-config 的服务层异常 → JSON-RPC 错误（2026-11-21 波10 DELETE 链，判例与
     * {@link #publishFailureToRpc} 逐条镜像）：PUBLIC_WRITE_FORBIDDEN /
     * PRODUCTION_DELETE_FORBIDDEN（REST 403）是策略拒绝 → -32003 forbidden（对 agent 的
     * 含义=「换命名空间或走人工流程」）；DELETE_CONFLICT（REST 409）是乐观锁冲突 →
     * -32603 家族如实带码（语义=「重新 get-config 取新 md5 再试或放弃」，不是事故）；
     * 其余（DELETE_REJECTED / DATA_PLANE_TIMEOUT 等）→ -32603 带域码名。
     */
    private static McpException deleteFailureToRpc(InfrastructureConfigCenterException ex) {
        // 2026-11-21 波10 P2-1：不再拼 ex.getMessage()——异常收口后 message==code，
        // 拼上会呈「DELETE_CONFLICT：DELETE_CONFLICT——…」code 重复两遍；对齐
        // publishFailureToRpc 形态只拼 code+固定文案（原文留服务端日志，见异常链 cause）
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，删除就是写入、严禁；无任何开关可放行——"
                    + "请改在业务命名空间操作，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒删；MCP 面与 REST /config-center/delete 同一条服务层链，"
                    + "infrastructure.config-center.allow-delete-production 由宿主运维决策——"
                    + "与发布开关刻意分开：删除恢复只能去数据面控制台捞 history）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止删除以防误删真实凭据；"
                    + "如需下线请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.DELETE_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——想删的版本已被他人修改，请重新 get-config 取新 md5 作 expectedMd5 再试"
                    + "（或放弃删除；不是事故，重试可自愈）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    /**
     * rollback-config 的服务层异常 → JSON-RPC 错误（2026-11-22 波14 W-J3，判例与
     * {@link #publishFailureToRpc} / {@link #deleteFailureToRpc} 逐条镜像）：
     * PUBLIC_WRITE_FORBIDDEN / PRODUCTION_ROLLBACK_FORBIDDEN（REST 403）是策略拒绝 →
     * -32003 forbidden（对 agent 的含义=「换命名空间或走人工流程」，不是参数错）；
     * ROLLBACK_CONFLICT（REST 409）是乐观锁冲突 → -32603 家族如实带码（语义=「重新
     * get-config 取新 md5 再试」，可自愈重试，不是事故）；其余（HISTORY_NOT_AVAILABLE /
     * DATA_PLANE_TIMEOUT 等）→ -32603 带域码名——回滚是写动作，历史能力缺失绝不能
     * 结构化返回「成功形态」（那是 list-history 这类只读动作的判例）。
     */
    private static McpException rollbackFailureToRpc(InfrastructureConfigCenterException ex) {
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（public 是共享命名空间，回滚就是覆盖写、严禁；无任何开关可放行——"
                    + "请改在业务命名空间操作，或走数据面人工流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（生产命名空间默认拒回滚；MCP 面与 REST /config-center/rollback 同一条"
                    + "服务层链，与发布同门开关 infrastructure.config-center.allow-publish-production"
                    + " 由宿主运维决策——回滚是覆盖写，风险同级，一体决策）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，在控制台与 MCP 面均为只读保护，禁止回滚以防覆盖真实凭据；"
                    + "如需回滚请走数据面原生控制台或授权运维流程）");
        }
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT) {
            return McpException.internal(ex.getCode()
                    + "——想覆盖的基线已被他人修改，请重新 get-config 取新 md5 作 expectedMd5 再试"
                    + "（不是事故，重试可自愈；绝不无锁盲滚盖掉别人的新版本）");
        }
        return McpException.internal("数据面错误 " + ex.getCode() + "：" + ex.getSafeMessage());
    }

    /**
     * get-config 出口补 md5（2026-11-21 配置写路径）：对<b>出参 content</b>（本 key 实际
     * 拿到的、已过截断与口径脱敏的内容）计算 MD5——与 REST GET /config 的 ETag 头同算法
     * 同值（UTF-8 字节的 MD5 hex 小写，算法副本见下 {@link #md5Hex}）。null VO 原样返回
     * （服务层 getConfig 对不可见/不存在走异常，null 只是防御替身）。
     */
    private static InfrastructureConfigContentVO withContentMd5(InfrastructureConfigContentVO vo) {
        if (vo == null) {
            return vo;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(vo.getNamespaceId())
                .group(vo.getGroup())
                .dataId(vo.getDataId())
                .format(vo.getFormat())
                .content(vo.getContent())
                .sizeBytes(vo.getSizeBytes())
                .truncated(vo.isTruncated())
                .publicGroup(vo.isPublicGroup())
                .masked(vo.isMasked())
                .md5(md5Hex(vo.getContent()))
                .build();
    }

    /**
     * UTF-8 字节的 MD5 十六进制小写——与服务层/REST 控制器的同名算法是第三份**有意副本**
     *（那两份各自 package-private，跨包够不着；「同一算法三处」由契约测试的等值断言钉住，
     * 与 phrasePrefixTokens 的副本判例同款：合并需要跨包公开一个 util，为一个算法
     * 扩公开面不值）。与 GET /config 的 ETag、publish 的 baseMd5/casMd5 同值。
     */
    private static String md5Hex(String value) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("MD5")
                    .digest((value == null ? "" : value)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 is unavailable", ex);
        }
    }

    // ═══ 2026-11-19 刀2：infra_config_center.get-configs 批量取原文 ═══

    /** 批量上限：排障对比的合理量级（工具描述同口径）；超出说明调用方在当导出接口用。 */
    private static final int CONFIG_BATCH_MAX = 10;

    /**
     * 批量取配置原文（get-configs，复数）：一次对比 5-10 份配置的排障场景——逐份单调
     * get-config 要 5-10 次往返，模型一页上下文里排一次对比要打满整轮工具调用。
     *
     * <p><b>逐项隔离失败</b>：某条 404 / 分组白名单拒 / 数据面超时，只落该项的 error
     * 短码（与 {@link InfrastructureConfigCenterErrorCode} 同名），其余照常返回——绝不
     * 整批连坐。守卫零旁路：每项都走 {@code getConfig} 同一条链（可见命名空间 / group
     * 白名单 / 生产脱敏 / 截断），本方法不做任何前置豁免。</p>
     *
     * <p><b>配额取舍</b>：记账在 handler 层按「一次 tools/call 一条」（McpJsonRpcHandler#
     * toolCall），批量不放大计费——10 条仍算一次调用。反向风险（批量变相绕过限额）由
     * 上限 10 收敛，取舍写在这里：本工具面向「排障对比」而不是「配置导出」。</p>
     */
    private Object configCenterBatchGet(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId == null || namespaceId.isEmpty()) {
            throw McpException.invalidParams("namespaceId 必填");
        }
        requireConfigNamespaceAllowed(principal, namespaceId);
        List<String> dataIds = requireDataIds(args);
        String group = str(args, "group");
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>(dataIds.size());
        int errors = 0;
        for (String dataId : dataIds) {
            Map<String, Object> record = new LinkedHashMap<String, Object>();
            record.put("dataId", dataId);
            try {
                // 2026-11-20 G1：批量逐项与 get-config 同一条封堵线（守卫同链，脱敏也同链）。
                // 2026-11-21：逐项回 md5（与 get-config 同一条取码通道，publish-config 的 baseMd5）。
                InfrastructureConfigContentVO vo = maskedConfigContent(principal,
                        configCenterService.getConfig(namespaceId, group, dataId));
                record.put("content", vo.getContent());
                record.put("format", vo.getFormat());
                record.put("sizeBytes", Long.valueOf(vo.getSizeBytes()));
                record.put("truncated", Boolean.valueOf(vo.isTruncated()));
                record.put("masked", Boolean.valueOf(vo.isMasked()));
                record.put("md5", md5Hex(vo.getContent()));
            } catch (InfrastructureConfigCenterException ex) {
                // 领域失败（命名空间不可见/数据面超时/不存在——分组白名单拒也按不存在
                // 报，与服务侧「列表与原文同口径」的刻意混淆一致）：落短码继续下一条
                record.put("error", ex.getCode());
                errors++;
            } catch (RuntimeException ex) {
                // 兜底：意外的运行时异常也不能让整批连坐（隔离是本动作的承诺），
                // 但短码如实标 INTERNAL 提示这是服务端问题而非配置不存在
                record.put("error", "INTERNAL");
                errors++;
            }
            records.add(record);
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", records);
        result.put("errors", Integer.valueOf(errors));
        return result;
    }

    /** dataIds 参数形态校验：必须是字符串数组、1~CONFIG_BATCH_MAX 条、不含空项（空项是序列化边角不是数据失败）。 */
    private static List<String> requireDataIds(Map<String, Object> args) {
        Object raw = args.get("dataIds");
        if (!(raw instanceof List)) {
            throw McpException.invalidParams("dataIds 必填且必须是字符串数组（1~" + CONFIG_BATCH_MAX
                    + " 条），实际收到: " + (raw == null ? "null" : raw.getClass().getSimpleName()));
        }
        List<?> list = (List<?>) raw;
        if (list.isEmpty()) {
            throw McpException.invalidParams("dataIds 至少 1 条（空数组没有语义，批量取空集=白打一次调用）");
        }
        if (list.size() > CONFIG_BATCH_MAX) {
            throw McpException.invalidParams("dataIds 一次最多 " + CONFIG_BATCH_MAX
                    + " 条（本工具面向排障对比，不是配置导出），实际收到 " + list.size() + " 条");
        }
        List<String> dataIds = new ArrayList<String>(list.size());
        for (Object item : list) {
            if (item == null || String.valueOf(item).trim().isEmpty()) {
                throw McpException.invalidParams("dataIds 含空项（null/空白）：逐项检查后再提交");
            }
            dataIds.add(String.valueOf(item));
        }
        return dataIds;
    }

    // ═══ 2026-11-20：infra_config_center.diff-group / search-content ═══
    //
    // 共用取数口径：目录走 listConfigs 分页 ×200 全量拉（参考前端 ConfigCenterPage 的
    // 同款循环——只取第一页会像「prd 443 条只见 200 条」那样把一半分组静默吞掉）。
    // 页数护栏 10（×200 = 2000 条）远超任何真实分组/命名空间，只为防 total 异常时失控。

    /** 目录分页页大小：与服务端 list-configs 的单页上限同款（200）。 */
    private static final int CONFIG_LIST_PAGE_SIZE = 200;
    /** 目录分页页数护栏：打满即停并如实标 incomplete（不谎称翻完）。 */
    private static final int CONFIG_LIST_MAX_PAGES = 10;
    /** 组级对比各组清单的展示上限：对齐前端 GroupDiffDrawer 的 GROUP_DIFF_MAX_FILES=30 先例。 */
    private static final int GROUP_DIFF_MAX_ENTRIES = 30;
    /**
     * search-content 默认返回条数与上限（超限 -32602 而非收敛：收敛等于把模型要的页
     * 换成另一页）。扫描/片段/密钥行判定的实现与常量已下沉服务层
     * （{@link ConfigContentSearcher}），这里只留页护栏——它是 MCP 协议面的约定。
     */
    private static final int CONTENT_SEARCH_DEFAULT_PAGE_SIZE = 20;
    private static final int CONTENT_SEARCH_MAX_PAGE_SIZE = 50;

    /**
     * 某命名空间（+可选分组）下的 Data ID 目录，分页 ×200 全量拉。
     * complete=false 表示打满页数护栏、清单不完整——调用方必须如实标注，不得把
     * 「没翻完」当「翻完了」（否则配对差集/扫描覆盖面都在半个目录上得出结论）。
     */
    private static final class ConfigCatalog {
        final List<InfrastructureConfigEntryVO> entries = new ArrayList<InfrastructureConfigEntryVO>();
        boolean complete = true;
    }

    private ConfigCatalog listConfigCatalog(String namespaceId, String group) {
        ConfigCatalog catalog = new ConfigCatalog();
        int pageNum = 1;
        while (true) {
            PageResult<InfrastructureConfigEntryVO> page = configCenterService.listConfigs(
                    namespaceId, group, null, pageNum, CONFIG_LIST_PAGE_SIZE);
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null || records.isEmpty()) {
                return catalog;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (entry != null && entry.getDataId() != null) {
                    catalog.entries.add(entry);
                }
            }
            if (records.size() < CONFIG_LIST_PAGE_SIZE) {
                return catalog;
            }
            if (pageNum >= CONFIG_LIST_MAX_PAGES) {
                catalog.complete = false;
                return catalog;
            }
            pageNum++;
        }
    }

    /**
     * 组级跨环境对比（diff-group，2026-11-20，对齐前端 GroupDiffDrawer 语义）：两侧
     * list-configs 目录按**严格同名 dataId** 配对，返回 both / leftOnly / rightOnly
     * 三组清单与计数。
     *
     * <p><b>为什么不自动逐份 diff</b>：both 组可能有几十份，逐份拉原文的取数量不可控
     * （get-config 是数据面调用）；本动作只回配对清单——「双侧都在的」由调用方按需用
     * get-configs（一次 ≤10 份）+ diff 逐份对比，拉取量始终在调用方手里。</p>
     *
     * <p><b>为什么只认严格同名</b>：单文件 diff 的「去环境前后缀自动配对」是服务层
     * diffConfig 的能力，这里不重造第二套归一规则——但代价要写明：leftOnly/rightOnly
     * 里可能存在单文件 diff 能自动配上对的文件（左 qa-app.properties ↔ 右 app.properties
     * 在组级清单上是两个「独有」，逐份 diff 却会 paired=true）。工具描述与 outputSchema
     * 都声明了这一点，调用方拿不准时对「独有」清单逐份 diff 验证。</p>
     *
     * <p><b>截断</b>：三组各自按 dataId 字典序截前 {@value #GROUP_DIFF_MAX_ENTRIES} 条
     * （对齐前端 buildGroupDiffPlan 的判据：截断必须可复现，字典序是唯一不依赖服务端
     * 返回顺序的稳定序）；**计数恒为组内真值**，清单条数 < 计数即被截断，另有顶层
     * truncated 位与 hint 说明。任一侧目录打满分页护栏时同样 truncated=true。</p>
     */
    private Object configCenterDiffGroup(McpPrincipal principal, Map<String, Object> args) {
        String leftNamespaceId = requireText(args, "leftNamespaceId");
        String leftGroup = requireText(args, "leftGroup");
        String rightNamespaceId = requireText(args, "rightNamespaceId");
        String rightGroup = requireText(args, "rightGroup");
        // per-key ns 作用域：组级对比两侧命名空间都在作用域内才放行（分派前判定的
        // helper 落在参数解析后，与本类其它 ns action 同一口径）。
        requireConfigNamespaceAllowed(principal, leftNamespaceId);
        requireConfigNamespaceAllowed(principal, rightNamespaceId);

        ConfigCatalog left = listConfigCatalog(leftNamespaceId, leftGroup);
        ConfigCatalog right = listConfigCatalog(rightNamespaceId, rightGroup);
        // LinkedHashSet 去重：目录理论上无重复，去重是防御数据面异常时同名行被配对两次
        Set<String> leftIds = new LinkedHashSet<String>();
        for (InfrastructureConfigEntryVO entry : left.entries) {
            leftIds.add(entry.getDataId());
        }
        Set<String> rightIds = new LinkedHashSet<String>();
        for (InfrastructureConfigEntryVO entry : right.entries) {
            rightIds.add(entry.getDataId());
        }
        List<String> both = new ArrayList<String>();
        List<String> leftOnly = new ArrayList<String>();
        for (String dataId : leftIds) {
            if (rightIds.contains(dataId)) {
                both.add(dataId);
            } else {
                leftOnly.add(dataId);
            }
        }
        List<String> rightOnly = new ArrayList<String>();
        for (String dataId : rightIds) {
            if (!leftIds.contains(dataId)) {
                rightOnly.add(dataId);
            }
        }
        Collections.sort(both);
        Collections.sort(leftOnly);
        Collections.sort(rightOnly);

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("leftNamespaceId", leftNamespaceId);
        result.put("leftGroup", leftGroup);
        result.put("rightNamespaceId", rightNamespaceId);
        result.put("rightGroup", rightGroup);
        result.put("bothCount", Integer.valueOf(both.size()));
        result.put("leftOnlyCount", Integer.valueOf(leftOnly.size()));
        result.put("rightOnlyCount", Integer.valueOf(rightOnly.size()));
        result.put("both", dataIdRows(capped(both)));
        result.put("leftOnly", dataIdRows(capped(leftOnly)));
        result.put("rightOnly", dataIdRows(capped(rightOnly)));
        StringBuilder hint = new StringBuilder();
        if (both.size() > GROUP_DIFF_MAX_ENTRIES || leftOnly.size() > GROUP_DIFF_MAX_ENTRIES
                || rightOnly.size() > GROUP_DIFF_MAX_ENTRIES) {
            hint.append("清单各组只保留字典序前 ").append(GROUP_DIFF_MAX_ENTRIES)
                    .append(" 条（计数是真值）；双侧都在的用 get-configs + diff 逐份对比。");
        }
        if (!left.complete || !right.complete) {
            hint.append("某侧目录超过分页护栏（").append(CONFIG_LIST_MAX_PAGES).append("×")
                    .append(CONFIG_LIST_PAGE_SIZE).append(" 条），清单不完整，计数与配对结论仅对已拉回部分成立。");
        }
        boolean truncated = hint.length() > 0;
        result.put("truncated", Boolean.valueOf(truncated));
        if (truncated) {
            result.put("hint", hint.toString().trim());
        }
        return result;
    }

    /** 组内清单截断到展示上限（调用方保证已排序）。 */
    private static List<String> capped(List<String> dataIds) {
        return dataIds.size() > GROUP_DIFF_MAX_ENTRIES
                ? new ArrayList<String>(dataIds.subList(0, GROUP_DIFF_MAX_ENTRIES))
                : dataIds;
    }

    /** 清单行：每行一个 dataId（组级对比的行语义就这么多，多字段是过度承诺）。 */
    private static List<Map<String, Object>> dataIdRows(List<String> dataIds) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(dataIds.size());
        for (String dataId : dataIds) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("dataId", dataId);
            rows.add(row);
        }
        return rows;
    }

    /**
     * 配置内容全文搜索（search-content，2026-11-20 REST 化下沉）：「按内容找配置」——
     * 用户改了个密码/域名，想知道哪些配置文件里有。
     *
     * <p><b>实现已下沉服务层</b>（{@link ConfigContentSearcher}，与 REST
     * /config-center/search-content 同一份字节——语义、密钥行判定、扫描上限、单份失败
     * 隔离全部同源，见那边的类注释）；本方法只做 MCP 协议面的两件事：参数严格化
     * （pageSize 超限 -32602 而非收敛：收敛等于把模型要的页换成另一页）与响应投影
     * （records/total/hint 形态，字段名与 outputSchema 声明一致）。</p>
     */
    private Object configCenterSearchContent(McpPrincipal principal, Map<String, Object> args) {
        String keyword = str(args, "keyword");
        if (keyword == null || keyword.trim().isEmpty()) {
            throw McpException.invalidParams("keyword 必填（配置原文的子串匹配关键词）");
        }
        // 2026-11-21 兵蚁审查补洞（G1 片段出口）：受限口径的 snippet 过生产脱敏器——
        // 密钥行判定只认 marker 词汇，passwd=/pwd=/access_key= 这类行两头都不认时，
        // 40 字符片段会把明文带进模型上下文；与 get-config 的 maskedConfigContent 同一条
        // 「受限口径视一切命名空间按生产纪律」铁律，mask 幂等（已打码片段再过一遍不变）。
        // 2026-11-21 P0 随迁：这里原来自拼 `scope != FULL`，与 restrictedConfigScope 判据
        // 漂移——full+allowlist 的旁路在片段出口同样成立（allowlist 排了 username 的 key
        // 能从片段读到 username 明文）。收敛到同一谓词，不再养第二套判定。
        boolean scopeMasked = restrictedConfigScope(principal);
        String namespaceId = str(args, "namespaceId");
        String group = str(args, "group");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            // per-key ns 作用域：显式收窄到某命名空间时判定（缺省=全部可见命名空间，
            // 全局扫描的坐标命中不受 ns 作用域限制——与 list-namespaces 的索引面边界同口径，
            // 内容面仍受 scopeMasked 的打码总闸约束）。
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        int pageSize = integer(args, "pageSize", CONTENT_SEARCH_DEFAULT_PAGE_SIZE);
        if (pageSize < 1 || pageSize > CONTENT_SEARCH_MAX_PAGE_SIZE) {
            throw McpException.invalidParams("pageSize 取值 1~" + CONTENT_SEARCH_MAX_PAGE_SIZE
                    + "，实际收到 " + pageSize);
        }

        ConfigContentSearchResult searched;
        try {
            searched = ConfigContentSearcher.search(
                    configCenterService, keyword, namespaceId, group);
        } catch (InfrastructureConfigCenterException ex) {
            // 2026-11-21 波10 P1-1：searcher 只吞单份 getConfig 的失败（落 errors 短码），
            // listNamespaces/listConfigs 的域异常在 try 外裸抛——同样收口保稳定码
            throw configCenterFailureToRpc(ex);
        }
        List<ConfigContentSearchResult.Match> all = searched.getMatches();
        List<Map<String, Object>> hits = new ArrayList<Map<String, Object>>(
                Math.min(pageSize, all.size()));
        for (ConfigContentSearchResult.Match match
                : all.subList(0, Math.min(pageSize, all.size()))) {
            Map<String, Object> hit = new LinkedHashMap<String, Object>();
            hit.put("namespaceId", match.getNamespaceId());
            hit.put("group", match.getGroup());
            hit.put("dataId", match.getDataId());
            hit.put("line", Integer.valueOf(match.getLineNumber()));
            if (match.isSecretLine()) {
                hit.put("redacted", Boolean.TRUE);
            } else {
                hit.put("redacted", Boolean.FALSE);
                // 2026-11-21 策略化：allowlist 随 policy 下传三参 mask（片段里的
                // host/username 等键受字段白名单收窄，与 get-config 原文同一条判定）。
                hit.put("snippet", scopeMasked
                        ? ConfigSecretMasker.mask(match.getPreview(), principal.getCredentialScope(),
                                principal.getCredentialPolicy().getFieldAllowlist())
                        : match.getPreview());
            }
            hit.put("masked", Boolean.valueOf(match.isMasked()));
            hits.add(hit);
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("records", hits);
        result.put("total", Integer.valueOf(all.size()));
        StringBuilder hint = new StringBuilder();
        if (all.size() > pageSize) {
            hint.append("命中 ").append(all.size()).append(" 条超出 pageSize，records 只保留前 ")
                    .append(pageSize).append(" 条——加 namespaceId/group 或换更精确的 keyword 收窄。");
        }
        if (searched.isScanLimited()) {
            hint.append("候选配置超过单次扫描上限 ").append(ConfigContentSearcher.SCAN_LIMIT)
                    .append(" 份，只扫了前 ").append(ConfigContentSearcher.SCAN_LIMIT)
                    .append(" 份（total 不是全集口径）——请加 namespaceId/group 收窄后再搜。");
        }
        boolean truncated = hint.length() > 0;
        result.put("truncated", Boolean.valueOf(truncated));
        result.put("errors", Integer.valueOf(searched.getErrors().size()));
        if (truncated) {
            result.put("hint", hint.toString().trim());
        }
        return result;
    }

    /**
     * 配置历史两动作（2026-11-20）：list-history（版本记录分页）与 get-history（按 nid
     * 取原文）。Nacos v1 history 端点在数据面上是否开放不确定——**诚实降级**：
     * 服务层抛 {@code HISTORY_NOT_AVAILABLE} 时**结构化返回**
     * {@code {available:false, code:"HISTORY_NOT_AVAILABLE"}} 而不是 JSON-RPC 报错
     * （对 agent 可读：它拿到的是一个可转述的事实，不是一次失败）；
     * 其余错误码（NAMESPACE_NOT_VISIBLE / CONFIG_NOT_FOUND / DATA_PLANE_TIMEOUT）
     * 不是能力问题，照常抛。get-history 的原文脱敏在服务层完成（与 get-config 同链）；
     * 2026-11-20 G1 起受限档在 MCP 层再叠一道口径脱敏（历史版本里躺着旧口令，往往仍有效）。
     */
    private Object configCenterHistory(McpPrincipal principal, Map<String, Object> args, boolean byNid) {
        String namespaceId = requireText(args, "namespaceId");
        String group = requireText(args, "group");
        String dataId = requireText(args, "dataId");
        requireConfigNamespaceAllowed(principal, namespaceId);
        try {
            if (byNid) {
                int nid = integer(args, "nid", -1);
                if (nid < 1) {
                    throw McpException.invalidParams("nid 必填（来自 list-history 返回的 records[].nid）");
                }
                return maskedHistoryContent(principal, configCenterService.getHistoryContent(
                        namespaceId, group, dataId, nid));
            }
            return configCenterService.listHistory(
                    namespaceId, group, dataId,
                    integer(args, "pageNum", 1), integer(args, "pageSize", 10));
        } catch (InfrastructureConfigCenterException ex) {
            if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE) {
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("code",
                        InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE.getCode());
                return unavailable;
            }
            // 2026-11-21 波10 R182：不原样上抛——域异常落 handler 会以 INTERNAL_ERROR 拼
            // message（曾含 Nacos 原文坐标）；这里翻译成 -32603 带 stable code，原文留服务端日志
            throw configCenterFailureToRpc(ex);
        }
    }

    /**
     * 监听者查询（list-listeners，2026-11-20）：「改了配置，哪些实例还没收到」——
     * 排障配置推送延迟/漏更的第一手事实。不可用语义照 list-history 判例：服务层抛
     * {@code LISTENER_NOT_AVAILABLE} 时**结构化返回**
     * {@code {available:false, code:"LISTENER_NOT_AVAILABLE"}}（agent 拿到的是可转述的
     * 事实，不是一次失败），**绝不**把空列表冒充「没有实例在监听」——那会把推送故障
     * 误判成正常。其余错误码（命名空间不可见/配置不存在/超时）不是能力问题，照常抛。
     * 监听者行只有连接元数据（ip/appName/agent/md5/status），不含配置内容，无需脱敏链。
     */
    private Object configCenterListeners(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = requireText(args, "namespaceId");
        String group = requireText(args, "group");
        String dataId = requireText(args, "dataId");
        requireConfigNamespaceAllowed(principal, namespaceId);
        try {
            return configCenterService.listConfigListeners(namespaceId, group, dataId);
        } catch (InfrastructureConfigCenterException ex) {
            if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE) {
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("code",
                        InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE.getCode());
                return unavailable;
            }
            // 2026-11-21 波10 R182：同 list-history 判例——翻译成带 stable code 的
            // JSON-RPC 错误，数据面原文绝不透 MCP 面
            throw configCenterFailureToRpc(ex);
        }
    }

    /** publish-audit 分页护栏（与 REST /publish-audit、list-history 同档：默认 10、上限 100）。 */
    private static final int AUDIT_DEFAULT_PAGE_SIZE = 10;
    private static final int AUDIT_MAX_PAGE_SIZE = 100;
    /** referencing-resources 的 limit 护栏（与 REST /referencing-resources 同档：默认 20、上限 50）。 */
    private static final int REFERENCING_DEFAULT_LIMIT = 20;
    private static final int REFERENCING_MAX_LIMIT = 50;

    /**
     * 发布审计流水查询（publish-audit，2026-11-22 波14 W-J3）：按坐标
     * （namespaceId/group/dataId 均可选过滤）查 starter 内置审计表
     * {@code infra_config_publish_audit}——「这份配置谁在什么时候发/删/滚过」，
     * 复用 REST GET /config-center/publish-audit 的同一份
     * {@link InfrastructureConfigPublishAuditService} 查询（坐标过滤、时间倒序、
     * 只回 MD5 摘要——审计表就没有原文这一列）。
     *
     * <p><b>诚实降级</b>：查询面未装配（{@code setPublishAuditService} 没被注入）或
     * 宿主无 DataSource（hasInternalStore=false）→ 结构化返回
     * {@code {available:false}}（与 REST 的 available=false 同语义——「查不了」与
     * 「没有流水」（available=true 空列表）必须可区分，绝不互相冒充）。
     *
     * <p>分页照 list-history 形态（pageNum/pageSize，超限 -32602 而非收敛——收敛等于
     * 把模型要的页换成另一页）；审计表不回总数，翻页靠「本页条数 &lt; pageSize」判读完
     * （REST 同口径）。per-key ns 作用域：显式收窄到某命名空间时判定（判例同
     * search-content——缺省=全部命名空间的流水目录，不触配置内容面）。
     */
    private Object configCenterPublishAudit(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        int pageNum = integer(args, "pageNum", 1);
        if (pageNum < 1) {
            throw McpException.invalidParams("pageNum 必须 ≥ 1，实际收到 " + pageNum);
        }
        int pageSize = integer(args, "pageSize", AUDIT_DEFAULT_PAGE_SIZE);
        if (pageSize < 1 || pageSize > AUDIT_MAX_PAGE_SIZE) {
            throw McpException.invalidParams("pageSize 取值 1~" + AUDIT_MAX_PAGE_SIZE
                    + "，实际收到 " + pageSize);
        }
        boolean available = publishAuditService != null && publishAuditService.hasInternalStore();
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>();
        if (available) {
            for (JdbcConfigPublishAuditStore.PublishAuditRecord row : publishAuditService
                    .listPublishAudit(namespaceId, str(args, "group"), str(args, "dataId"),
                            pageSize, (pageNum - 1) * pageSize)) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("atEpochMs", Long.valueOf(row.getAtEpochMs()));
                item.put("namespaceId", row.getNamespaceId());
                item.put("group", row.getGroup());
                item.put("dataId", row.getDataId());
                item.put("contentMd5", row.getContentMd5());
                item.put("operator", row.getOperator());
                item.put("success", Boolean.valueOf(row.isSuccess()));
                item.put("reasonCode", row.getReasonCode());
                item.put("opType", row.getOpType());
                records.add(item);
            }
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        // false（无内置表）与空列表（没发布过）必须可区分（REST 同判例）
        result.put("available", Boolean.valueOf(available));
        result.put("records", records);
        result.put("pageNum", Integer.valueOf(pageNum));
        result.put("pageSize", Integer.valueOf(pageSize));
        return result;
    }

    /**
     * 配置→资源位置反查（referencing-resources，2026-11-22 波14 W-J3）：「这份配置被
     * 哪些资源位置引用」——复用 service 的 {@code listReferencingResources}（事实源
     * infra_resource_catalog 位置行，dataId 精确匹配），出参照 REST
     * GET /config-center/referencing-resources 的同一 VO（accessible/truncated/errorCode
     * 三态 + 资源位置行）。
     *
     * <p><b>资源侧双权（REST accessScope 同构，不自造判据）</b>：端点权是
     * {@code infra:config:view}；资源侧读权限由 key 是否持
     * {@code infra:resource-locator:view} 决定——缺权时 VO {@code accessible=false}
     * 空列表（诚实降级：「看不了资源目录」≠「没有引用」，两态必须可区分，绝不 403
     * 掩盖、也绝不把降级伪装成空引用）。limit 超限 -32602（照 search-content 判例：
     * 收敛等于把模型要的页换成另一页）。
     */
    private Object configCenterReferencingResources(McpPrincipal principal, Map<String, Object> args) {
        String namespaceId = str(args, "namespaceId");
        if (namespaceId != null && !namespaceId.isEmpty()) {
            requireConfigNamespaceAllowed(principal, namespaceId);
        }
        String dataId = requireText(args, "dataId");
        int limit = integer(args, "limit", REFERENCING_DEFAULT_LIMIT);
        if (limit < 1 || limit > REFERENCING_MAX_LIMIT) {
            throw McpException.invalidParams("limit 取值 1~" + REFERENCING_MAX_LIMIT
                    + "，实际收到 " + limit);
        }
        // REST accessScope() 同构：第一位=资源侧读权限（反查可达性由它裁决），第二位=
        // 资源侧写权限位（反查只读，本动作不消费该位，装配保持判据对象与资源域同形）
        InfrastructureAccessScope access = new InfrastructureAccessScope(
                principal.hasPermission(RESOURCE_VIEW),
                principal.hasPermission(RESOURCE_CONFIG));
        return configCenterService.listReferencingResources(
                namespaceId, str(args, "group"), dataId, limit, access);
    }

    /**
     * 配置域异常的兜底翻译（2026-11-21 波10 R182）：MCP 面只透 code+固定文案。
     *
     * <p>服务层 {@code translate} 包住数据面异常构造域异常时，cause（Nacos SDK 报文，
     * 常带 serverAddr/user 坐标）保留在异常链上供服务端日志对账；本翻译只取稳定码
     * （对照 catalog 面 {@code catalogToRpc} 兜底分支 {@code code.getSafeMessage()} 先例）。
     * 错误码保持 -32603（翻译前的落点就是 handler 的 INTERNAL_ERROR 家族，语义不变）。</p>
     */
    private static McpException configCenterFailureToRpc(InfrastructureConfigCenterException ex) {
        if (ex.getErrorCode() == InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN) {
            return McpException.forbidden(ex.getCode()
                    + "（该配置文件包含脱敏密钥，受写保护禁止通过控制台/MCP 修改、回滚或删除；"
                    + "如需变更请走数据面原生控制台或授权运维流程）");
        }
        return McpException.internal(ex.getCode() + "：配置中心读取失败（稳定码见前；"
                + "报文原文留服务端日志，不透 MCP 面）");
    }

    /** 必填非空字符串参数：缺失/空白同 -32602（与 get-config 的手写检查同一语义，收敛成一个 helper）。 */
    private static String requireText(Map<String, Object> args, String key) {
        String value = str(args, key);
        if (value == null || value.trim().isEmpty()) {
            throw McpException.invalidParams(key + " 必填");
        }
        return value;
    }

    /**
     * 统一搜索取数窗口内的 offset 切片（2026-11-19）：docs 是 mapper 按 LIMIT window
     * 取回的头部（≤window 条），返回其中 [offset, window) 段。offset 超过实际命中数
     * （翻完了）返回空列表而非报错——「没有更多」是正常结果不是错误。subList 视图
     * 即可：调用方只读遍历，不保留引用。2026-11-21 泛型化：CONFIG 活桥的 VO 列表
     * 与 doc 列表共用同一窗口切片语义（跳过前 offset 条）。
     */
    private static <T> List<T> slice(List<T> docs, int offset, int window) {
        if (docs == null || offset >= docs.size()) {
            return Collections.emptyList();
        }
        return docs.subList(offset, Math.min(window, docs.size()));
    }

    /**
     * infra_platform_links.list 的过滤/排序/分页（2026-11-19 P1：此前该动作全量倾倒，
     * 是工具矩阵里唯一没有过滤/分页/排序的只读动作——几十行 JSON 让模型自行翻找，
     * 白白烧上下文）。
     *
     * <p>为什么在 invoker 层内存过滤而不是下沉 service：REST 侧 list 同样是全量
     * （表格量级小、前端本地过滤），service 没有查询参数形态；为 MCP 单独扩接口会让
     * REST 与 MCP 两条读路径分叉。平台链接是小表（mapper 全量 selectAllActive，
     * 统一搜索维护方也按「几十行量级」整段重算），内存过滤分页成本可忽略，total 是
     * 全量计数的真值（totalReliable 恒 true）——量级前提下诚实可用。若未来链接表
     * 涨到千行以上，应下沉 SQL（WHERE/LIMIT + COUNT），此处的取舍注释同步迁移。</p>
     *
     * <p>语义：keyword 对 linkName/platformGroup/url 子串匹配（大小写不敏感，与
     * 连接 keyword 的服务端语义同款）；environment/platformGroup 精确相等且**大小写
     * 敏感**（环境名 qa≠QA——环境是开放字符串域，没有可归一的封闭枚举；healthState
     * 能归一是四态白名单封闭，此处不具该性质，让模型写对，分不清
     * 「大小写随便」和「值要写对」比一次报错更费上下文）；空/空白参数＝不过滤。
     * sortBy 白名单校验（非法值 -32602 带合法值全集），未传时保持 service 顺序
     * （mapper 的 platform_group asc, sort_no asc, id asc 稳定全序）。分页范围收敛
     * 而非报错：integer() 已对非整数 fail-fast，剩下的只是调优——pageSize=500 收敛
     * 成 200、pageNum=0 收敛成 1，比拒掉整次调用更符合「格式严格、边界宽容」的分工
     * （与 config_center list-configs 的 pageSize 上限同款）。</p>
     *
     * <p>2026-11-21 波10 R181：出参 records 逐行过 {@link #scopedPlatformLink} 四档裁剪
     * （meta/endpoint 档 account=null）——计数/过滤/排序按未裁剪原行进行，裁剪只作用于
     * 出参字段（total 与命中集不受口径影响，与连接面「裁凭据坐标不裁目录可见性」同判例）。</p>
     */
    private PageResult<InfrastructurePlatformLinkVO> platformLinkPage(
            McpPrincipal principal, Map<String, Object> args) {
        final String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            requireChoice("sortBy", sortBy, PLATFORM_LINK_SORT_BY_VALUES);
        }
        final String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
        }
        String keyword = str(args, "keyword");
        String environment = str(args, "environment");
        String platformGroup = str(args, "platformGroup");
        int pageNum = Math.max(1, integer(args, "pageNum", 1));
        int pageSize = Math.min(PLATFORM_LINK_MAX_PAGE_SIZE,
                Math.max(1, integer(args, "pageSize", PLATFORM_LINK_DEFAULT_PAGE_SIZE)));

        List<InfrastructurePlatformLinkVO> matched = new ArrayList<InfrastructurePlatformLinkVO>();
        List<InfrastructurePlatformLinkVO> all = platformLinkService.list();
        if (all != null) {
            for (InfrastructurePlatformLinkVO row : all) {
                if (row != null && keywordMatches(keyword, row)
                        && exactMatches(environment, row.getEnvironment())
                        && exactMatches(platformGroup, row.getPlatformGroup())) {
                    matched.add(row);
                }
            }
        }
        if (sortBy != null) {
            // Collections.sort 保证稳定：排序键同值的行保持 service 顺序，分页翻页不跳变。
            Collections.sort(matched, new Comparator<InfrastructurePlatformLinkVO>() {
                @Override
                public int compare(InfrastructurePlatformLinkVO left, InfrastructurePlatformLinkVO right) {
                    int cmp = "sortNo".equals(sortBy)
                            ? Integer.compare(sortNoOf(left), sortNoOf(right))
                            : String.CASE_INSENSITIVE_ORDER.compare(
                                    textOf(left, sortBy), textOf(right, sortBy));
                    return "desc".equals(sortOrder) ? -cmp : cmp;
                }
            });
        }
        // from 用 long：pageNum 极大时 (pageNum-1)*pageSize 会 int 溢出成负数，
        // subList 会抛 IndexOutOfBoundsException——越界页应返回空页而非报错。
        long from = (long) (pageNum - 1) * pageSize;
        List<InfrastructurePlatformLinkVO> records;
        if (from >= matched.size()) {
            records = Collections.emptyList();
        } else {
            List<InfrastructurePlatformLinkVO> page = matched.subList((int) from,
                    (int) Math.min(from + pageSize, matched.size()));
            records = new ArrayList<InfrastructurePlatformLinkVO>(page.size());
            for (InfrastructurePlatformLinkVO row : page) {
                records.add(scopedPlatformLink(principal, row));
            }
        }
        // totalReliable 恒 true（PageResult 默认）：内存里拿到的是全量行，计数不是估算。
        return new PageResult<InfrastructurePlatformLinkVO>(matched.size(), records);
    }

    /**
     * platform_links 出参按调用方凭据口径裁剪 account（2026-11-21 波10 R181，MCP 出参专用）。
     *
     * <p>背景：连接面（endpointSummary/principalSummary）早已按四档裁剪，但平台链接的
     * account 原样出参——meta/endpoint 档的 key 也能读到链接账号，用户口径
     * 「最多能查到连接串/账号」的天花板被绕过。裁剪规则与 {@link McpCredentialScope}
     * 同构：account 即 principal 坐标，按 {@code revealsPrincipal()} 判定——
     * full/endpoint-account 保留（endpoint-account 正是「最多到账号」的口径语义）、
     * endpoint/meta 置 null；url 四档保留（类比 console-link 仅 view 可见：入口坐标
     * 不是凭据）；hasSecret 布尔位恒在（布尔非凭据，「有没有配密钥」是运维事实）。
     * full 档零变化：原样返回同一实例（默认档零复制，与 McpCredentialScope.applyTo 同取舍）。
     * REST 面不裁（与连接面同判例：口径只作用于 MCP 出参）。
     * 2026-11-22 波14 W-J1 起包私有：McpResourceReader 的 {@code infra://platform-links}
     * 资源面复用同一实现（choke point——两处各写一份判定迟早漂移，判例同
     * McpCredentialPolicy 类注释的「散着传必有出口漏拼」）。</p>
     */
    static InfrastructurePlatformLinkVO scopedPlatformLink(
            McpPrincipal principal, InfrastructurePlatformLinkVO row) {
        if (row == null || principal.getCredentialPolicy().getCredentialScope().revealsPrincipal()) {
            return row;
        }
        return new InfrastructurePlatformLinkVO(row.getId(), row.getPlatformGroup(),
                row.getLinkName(), row.getEnvironment(), row.getUrl(), null,
                row.isHasSecret(), row.getRemark(), row.getSortNo(),
                row.getUpdatedBy(), row.getUpdatedAt());
    }

    /** keyword 命中：linkName/platformGroup/url 三路子串、大小写不敏感；空/空白＝不过滤。 */
    private static boolean keywordMatches(String keyword, InfrastructurePlatformLinkVO row) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return true;
        }
        String needle = keyword.trim().toLowerCase(Locale.ROOT);
        return containsIgnoreCase(row.getLinkName(), needle)
                || containsIgnoreCase(row.getPlatformGroup(), needle)
                || containsIgnoreCase(row.getUrl(), needle);
    }

    private static boolean containsIgnoreCase(String value, String loweredNeedle) {
        // Locale.ROOT 而非无参 toLowerCase()：土耳其语 locale 下 "I" 会变成点下 i，
        // 检索行为不应取决于部署环境的 JVM locale（与统一搜索 normalizeKeyword 同判例）。
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredNeedle);
    }

    /** environment/platformGroup 精确过滤：null/空串＝不过滤（传入空等于没传）。 */
    private static boolean exactMatches(String expected, String actual) {
        return expected == null || expected.isEmpty() || expected.equals(actual);
    }

    /** 排序取值：sortNo 的 null 视同 0——与服务端保存时「未填默认 0」同一兜底口径。 */
    private static int sortNoOf(InfrastructurePlatformLinkVO row) {
        Integer sortNo = row.getSortNo();
        return sortNo == null ? 0 : sortNo.intValue();
    }

    /** 排序取值：字符串字段（linkName/platformGroup/environment）的 null 视同空串。 */
    private static String textOf(InfrastructurePlatformLinkVO row, String sortBy) {
        String value;
        if ("linkName".equals(sortBy)) {
            value = row.getLinkName();
        } else if ("platformGroup".equals(sortBy)) {
            value = row.getPlatformGroup();
        } else {
            value = row.getEnvironment();
        }
        return value == null ? "" : value;
    }

    private InfrastructurePlatformLinkSaveRequest platformLinkRequest(Map<String, Object> args) {
        InfrastructurePlatformLinkSaveRequest request = new InfrastructurePlatformLinkSaveRequest();
        request.setPlatformGroup(str(args, "platformGroup"));
        request.setLinkName(str(args, "linkName"));
        request.setEnvironment(str(args, "environment"));
        request.setUrl(str(args, "url"));
        request.setAccount(str(args, "account"));
        String password = str(args, "password");
        if (password != null) {
            request.setPassword(password);
        }
        request.setRemark(str(args, "remark"));
        Object sortNo = args.get("sortNo");
        if (sortNo != null) {
            try {
                request.setSortNo(Integer.valueOf(String.valueOf(sortNo)));
            } catch (NumberFormatException ex) {
                throw McpException.invalidParams("sortNo 必须是整数");
            }
        }
        return request;
    }

    private static long requireLong(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            throw McpException.invalidParams(key + " 必填");
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw McpException.invalidParams(key + " 必须是整数");
        }
    }

    private void requirePermission(McpPrincipal principal, String permission) {
        if (!principal.hasPermission(permission)) {
            throw McpException.forbidden("缺少权限 " + permission);
        }
    }

    /** 写操作总闸：API-key 必须显式 allow-write（默认 false，fail-closed）。 */
    private void requireWrite(McpPrincipal principal) {
        if (!principal.isAllowWrite()) {
            throw McpException.forbidden("写操作未授权（该 API-key allow-write=false）");
        }
    }

    /** 破坏性动作需调用方显式 confirm=true——对齐 ES 工作台的 elicitation 确认语义。 */
    private void requireConfirm(Map<String, Object> args) {
        Object confirm = args.get("confirm");
        if (!(confirm instanceof Boolean) || !((Boolean) confirm)) {
            throw McpException.invalidParams("写操作需 confirm=true 显式确认");
        }
    }

    private static String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int integer(Map<String, Object> args, String key, int fallback) {
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        String raw = String.valueOf(value);
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            // 2026-11-19 P0：解析失败不再静默回落默认值。pageSize:"abc" 悄悄变 20 时，
            // 模型拿到 200 会以为参数生效，后续按「每页 20」翻页数总数——整条推理链
            // 建立在一个没发生过的前提上。报错带上原值与参数名，让它一轮自我纠正。
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 必须是整数，实际收到:\"" + raw + "\"");
        }
    }

    /**
     * 可选 boolean 参数解析：bool 形态照收，字符串形态（"true"/"false"，忽略大小写与
     * 首尾空白）容错——MCP 客户端把布尔序列化成字符串并不罕见。无法识别的值按
     * {@link #integer} 同款判例报 -32602 而不是静默回落：模型传 "yes" 被悄悄当 false
     * 时，它以为开关生效了，拿「没过滤注释的 diff」继续推理——比报错危害大。
     */
    private static boolean bool(Map<String, Object> args, String key, boolean fallback) {
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String raw = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw McpException.invalidParams(
                "参数 \"" + key + "\" 必须是布尔值（true/false），实际收到:\"" + raw + "\"");
    }


    @SuppressWarnings("unchecked")
    private static List<String> strings(Map<String, Object> args, String key) {
        Object value = args.get(key);
        List<String> result = new ArrayList<String>();
        if (value instanceof List) {
            for (Object item : (List<Object>) value) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

    /**
     * healthState 双形态解析（2026-11-19 R34 多值化）：string（老客户端单值，照收）
     * 或 array（「只看异常」= [DEGRADED, BLOCKED]）。归一口径与 REST
     * QueryNormalizer#normalizeHealthStates 同款——null/空白项跳过（宽松语义：
     * 空项是调用方序列化的边角，不是攻击面）、trim+大写归一（四态封闭枚举，
     * 归一后仍封闭）、未知值 -32602 带合法值全集、LinkedHashSet 去重保序
     * （重复项不给 service 层添无意义的多余 SQL IN 项）。全空数组＝不过滤，
     * 与「不传该参数」等价（REST 侧同款语义）。既不是 string 也不是 array 的
     * 形态（如 number/object）按格式错误 -32602——静默忽略会让模型以为过滤生效。
     */
    @SuppressWarnings("unchecked")
    private static List<String> healthStates(Object raw, String paramName) {
        if (raw == null) {
            return Collections.emptyList();
        }
        List<String> values;
        if (raw instanceof String) {
            values = Collections.singletonList((String) raw);
        } else if (raw instanceof List) {
            values = new ArrayList<String>();
            for (Object item : (List<Object>) raw) {
                values.add(item == null ? null : String.valueOf(item));
            }
        } else {
            throw McpException.invalidParams("参数 \"" + paramName + "\" 必须是字符串或字符串数组，实际收到: "
                    + raw.getClass().getSimpleName());
        }
        Set<String> normalized = new LinkedHashSet<String>();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            // 报错带**原值**而非归一值：模型要能对上是自己写的哪一项坏了
            if (!HEALTH_STATE_VALUES.contains(upper)) {
                throw McpException.invalidParams("参数 \"" + paramName + "\" 的值 \"" + value
                        + "\" 不在合法枚举内：合法值是 " + sortedJoin(HEALTH_STATE_VALUES));
            }
            normalized.add(upper);
        }
        return new ArrayList<String>(normalized);
    }

    private static <E extends Enum<E>> List<E> enums(Class<E> type, Map<String, Object> args, String key) {
        List<E> result = new ArrayList<E>();
        for (String raw : strings(args, key)) {
            result.add(enumValue(type, key, raw));
        }
        return result;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String key, String raw) {
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException ex) {
            throw McpException.invalidParams(key + " 含未知枚举值 " + raw);
        }
    }

    // ══════════ 2026-11-19 P0：参数严格化与配额回显的支撑件 ══════════

    /**
     * 连接排序键合法值：与 InfrastructureConnectionQueryNormalizer#sortBy 同集。
     * 2026-11-19 P1 改 LinkedHashSet：校验语义（contains）不变，但补全候选
     * {@link #completionEnumValues} 直接迭代同一份集合——迭代顺序即声明顺序，
     * 不再需要为补全另造一份有序清单（两份清单必然漂移）。
     */
    private static final Set<String> SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("name", "verifiedAt", "latency"));
    /** 排序方向合法值：与 normalizer 收敛后的两态一致（不再容忍大小写变体——让模型写对）。 */
    private static final Set<String> SORT_ORDER_VALUES =
            new LinkedHashSet<String>(Arrays.asList("asc", "desc"));

    /**
     * 连接健康状态过滤合法值（2026-11-19 R34）：与
     * InfrastructureConnectionQueryNormalizer#HEALTH_STATES 同集——大写四态
     * （落库列 health_state 存大写，见 V8 迁移 CHECK 约束），不引入服务端不认识的值。
     * LinkedHashSet 理由同 {@link #SORT_BY_VALUES}：completion 候选迭代同一份集合，
     * 声明序即候选序。为什么加：AI 排障「只看 DEGRADED 的连接」是真诉求，
     * REST 侧早有该过滤，MCP 工具面此前一直没暴露。
     */
    private static final Set<String> HEALTH_STATE_VALUES =
            new LinkedHashSet<String>(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"));

    /**
     * live-search 环境合法值（2026-11-21 波9）：与 REST DTO
     * {@code InfrastructureResourceLiveSearchRequest} 的 {@code @Pattern(dev|qa|uat)}
     * 同集——实时探测是非生产动作，prod 是结构性非法值（不是「写错了环境名」）。
     * service 层 {@code requireLiveSearchEnvironment}（prod → SCOPE_FORBIDDEN）是
     * 第二道兜底；MCP 层先按参数问题 -32602 拒下，报错带合法值全集。
     */
    private static final Set<String> LIVE_SEARCH_ENVIRONMENTS =
            new LinkedHashSet<String>(Arrays.asList("dev", "qa", "uat"));

    /**
     * 平台链接排序键白名单（2026-11-19 P1，infra_platform_links.list 强化）：VO 里
     * 语义稳定且可比较的字段。不收 url/account/remark——它们是自由文本，按它排序
     * 没有目录语义；与连接的 {@link #SORT_BY_VALUES} 是**两份不同集合**（同名参数
     * sortBy 在两个工具下合法值不同），completion 候选按工具分家，见
     * {@link #completionEnumValues}。LinkedHashSet 理由同 SORT_BY_VALUES：
     * 声明序即补全候选序。
     */
    private static final Set<String> PLATFORM_LINK_SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("linkName", "platformGroup", "environment", "sortNo"));

    /**
     * 资源搜索排序键白名单（2026-11-19，infra_resources.search 补排序）：与服务端
     * InfrastructureResourceLocatorServiceImpl#resourceOrderByOf 的 switch 分支同集
     * （投影表物理列 instance_count/last_seen_at/display_name 的别名），不引入服务端
     * 不认识的值。与连接的 {@link #SORT_BY_VALUES}、平台链接的
     * {@link #PLATFORM_LINK_SORT_BY_VALUES} 是**三份不同集合**——同名参数 sortBy 在
     * 三个工具下合法值不同，completion 候选按工具分家，见 {@link #completionEnumValues}。
     * LinkedHashSet 理由同 SORT_BY_VALUES：声明序即补全候选序。
     */
    private static final Set<String> RESOURCE_SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("instanceCount", "lastSeenAt", "displayName"));
    /** 平台链接分页默认每页条数：与连接/资源目录的默认 20 对齐。 */
    private static final int PLATFORM_LINK_DEFAULT_PAGE_SIZE = 20;
    /** 平台链接分页每页上限：与 config_center list-configs 的 200 上限同款。 */
    private static final int PLATFORM_LINK_MAX_PAGE_SIZE = 200;

    /**
     * 统一搜索取数窗口上限（2026-11-19 offset 翻页）：offset+limit（limit 已收敛
     * [1,20]）之和的硬上限。统一搜索是命令面板语义，200 = 单页 20 × 10 页深度，
     * 再深就该换更精确的检索词或走带分页的专属工具（infra_connections.list /
     * infra_resources.search），而不是继续翻命令面板。防的不只是滥用：投影分区是
     * 整表投影（数千行量级），无界 offset 会把它整表拉回 JVM。
     */
    private static final int UNIFIED_SEARCH_MAX_WINDOW = 200;

    /**
     * 各 tool.action 的已知参数白名单。key = "工具名.动作名"。
     *
     * <p>为什么在 invoker 而不是 registry：schema 的 properties 是**全动作并集**的扁平表
     * （additionalProperties:true），按动作收窄只能发生在真正知道 action 的派发层。
     * 白名单必须与本类各分支实际读取的参数保持同步——新增参数时两处一起改，
     * 漏登记的后果是误拒（fail-closed 方向，可接受）；反向（白名单有、代码不读）
     * 是静默忽略，正是本表要消灭的行为，review 时重点看这个方向。</p>
     */
    private static final Map<String, Set<String>> KNOWN_ARGUMENTS;

    static {
        Map<String, Set<String>> known = new LinkedHashMap<String, Set<String>>();
        // 只读动作一概不收 confirm：confirm 是写动作的语义，出现在只读调用里
        // 说明调用端模板拼错了动作——报错比静默忽略更能暴露它。
        // 2026-11-19 P1：list 从零参数（全量倾倒）升级为过滤/分页/排序。注意
        // environment/platformGroup 在这里是**过滤参数**，与 create/update 里的同名
        // **赋值参数**语义不同——参数名同、语义随动作，白名单按动作各自登记。
        registerKnownArguments(known, "infra_platform_links.list",
                "keyword", "environment", "platformGroup", "pageNum", "pageSize",
                "sortBy", "sortOrder");
        // 2026-11-20：单条单查（只读；list 的过滤/排序参数一概不收——单查按 id 定位，
        // 混进 keyword 说明调用端拼错了动作）。
        registerKnownArguments(known, "infra_platform_links.get",
                "id");
        registerKnownArguments(known, "infra_platform_links.create",
                "confirm", "platformGroup", "linkName", "environment", "url",
                "account", "password", "remark", "sortNo");
        registerKnownArguments(known, "infra_platform_links.update",
                "confirm", "id", "platformGroup", "linkName", "environment", "url",
                "account", "password", "remark", "sortNo");
        registerKnownArguments(known, "infra_platform_links.delete",
                "confirm", "id");
        // 2026-11-19 R34：list 补 healthState（AI 排障「只看降级连接」）。refresh 刻意
        // 不加——它是重写动作，排障过滤没有意义，传了会被本表拦下（fail-closed）。
        // 2026-11-19 刀1：list/search 补 cursor（游标续页，与 pageNum 互斥）。
        registerKnownArguments(known, "infra_connections.list",
                "keyword", "pageNum", "pageSize", "sortBy", "sortOrder", "healthState",
                "environments", "productTypes", "cursor");
        // 2026-11-25：实例聚合（只读）。参数只有五个；分页用 pageNum/pageSize（无游标）。
        registerKnownArguments(known, "infra_connections.instances",
                "keyword", "pageNum", "pageSize", "environments", "productTypes");
        // 2026-11-25：连接×资源清册（只读）。参数只收过滤与上限；分页/排序由清册内部控制
        // （一次要把全量扫完才有汇总，调用方传 pageNum 会与「截断」语义打架）。
        registerKnownArguments(known, "infra_connections.census",
                "keyword", "environments", "productTypes", "healthState", "maxConnections",
                "freshnessWindowSeconds");
        registerKnownArguments(known, "infra_connections.refresh",
                "confirm", "keyword", "pageNum", "pageSize", "sortBy", "sortOrder",
                "environments", "productTypes");
        // 2026-11-20：单连接校验历史（只读；与 REST /{connectionId}/verification-history 同源）。
        registerKnownArguments(known, "infra_connections.verification-history",
                "connectionId");
        // 2026-11-20：单连接单查（只读；只收 connectionId，其余同上不收）。
        registerKnownArguments(known, "infra_connections.get",
                "connectionId");
        // 2026-11-25：连接→资源/配置反查（只读）。用户问「这条连接生成了哪些资源」。
        registerKnownArguments(known, "infra_connections.related",
                "connectionId", "limit");
        // 2026-11-25：单连接只读校验（生产 fail-closed）。
        registerKnownArguments(known, "infra_connections.verify",
                "connectionId");
        // 2026-11-21 波9：Redis 单 key 探活（只读；与 REST /{connectionId}/redis-key/probe
        // 的路径参数+body 同名同义。confirm 不收：只读动作收 confirm 说明拼错了动作）。
        registerKnownArguments(known, "infra_connections.redis-key-probe",
                "connectionId", "key", "environment", "keyword");
        registerKnownArguments(known, "infra_connections.cloud-api",
                "operation", "provider", "product", "region", "instanceId", "virtualHost",
                "topic", "groupId", "workspace", "namespace", "deploymentId", "jobId",
                "limit", "offset", "environment");
        // 2026-11-24 + P0 加固：DBX 一键导入配置（只读；支持 exportToken 与 encryptForKeyId RSA 加密）。
        registerKnownArguments(known, "infra_connections.dbx-config",
                "exportToken", "encryptForKeyId");
        // 一站式连接逆向影响面分析（托管资源分布 + 定义配置 + 有界脱敏业务 Nacos 引用反查）。
        registerKnownArguments(known, "infra_connections.connection-impact",
                "connectionId", "includeConfigRefs", "limit");
        // 2026-11-19：search 补 sortBy/sortOrder（REST 侧 resourceOrderByOf 早有同款排序，
        // 白名单三份分家见 RESOURCE_SORT_BY_VALUES）。refresh-single 刻意不加——它是
        // 单资源重写动作，排序无意义，传了会被本表拦下（fail-closed）。
        registerKnownArguments(known, "infra_resources.search",
                "keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "pageNum", "pageSize",
                "sortBy", "sortOrder", "cursor", "locationHealth");
        registerKnownArguments(known, "infra_resources.refresh-single",
                "confirm", "resourceKey");
        // 2.0.159：陈旧来源定向刷新（测试域限定；dryRun 只给计划不扫）。
        registerKnownArguments(known, "infra_resources.refresh-stale",
                "confirm", "environments", "olderThanSeconds", "maxSources",
                "sourceIds", "dryRun");
        // 2026-11-20：来源声明（只读；sourceId 是 MCP 侧补的精确过滤）。
        registerKnownArguments(known, "infra_resources.sources",
                "sourceId");
        // 2026-11-20：单资源单查（只读；只收 resourceKey——search 的过滤/分页/排序
        // 参数对单查无意义，混进来说明拼错了动作）。
        registerKnownArguments(known, "infra_resources.get",
                "resourceKey");
        // 2026-11-21：资源详情面板族（只读；与 REST 五个懒加载端点同名同义——
        // table-metadata 比 REST 的 @RequestParam 多不了任何参数，其余四个只收
        // resourceKey。confirm 一概不收：只读动作收 confirm 说明调用端拼错了动作）。
        registerKnownArguments(known, "infra_resources.table-metadata",
                "resourceKey", "structureVariantId", "environment");
        registerKnownArguments(known, "infra_resources.table-inspect",
                "resourceKey", "tableName", "environment", "database", "structureVariantId");
        registerKnownArguments(known, "infra_resources.topic-health",
                "resourceKey", "topicName", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.consumer-group-inspect",
                "resourceKey", "groupId", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.table-schema-diff",
                "resourceKey", "tableName", "database",
                "leftEnvironment", "rightEnvironment", "leftVariantId", "rightVariantId");
        registerKnownArguments(known, "infra_resources.database-inspect",
                "resourceKey", "databaseName", "environment", "keyword", "pageNum", "pageSize", "refresh");
        registerKnownArguments(known, "infra_resources.index-inspect",
                "resourceKey", "indexName", "collectionName", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.topic-config",
                "resourceKey");
        registerKnownArguments(known, "infra_resources.consumer-group-detail",
                "resourceKey");
        registerKnownArguments(known, "infra_resources.index-mapping",
                "resourceKey", "environment");
        registerKnownArguments(known, "infra_resources.detail-panels",
                "resourceKey", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.cloud-detail",
                "resourceKey", "operation", "topic", "groupId", "provider", "product", "environment");
        // 2026-11-21 波9 W-J2（registry 欠账回收）：资源只读探针族三支——与 REST
        // POST /resource-locator/{verify,live-search,console-link} 的 body 字段同名同义。
        // 只读动作一概不收 confirm（与详情面板族同款 fail-closed）。
        registerKnownArguments(known, "infra_resources.verify",
                "resourceKey", "scope");
        registerKnownArguments(known, "infra_resources.live-search",
                "keyword", "environment", "productType", "resourceType");
        registerKnownArguments(known, "infra_resources.console-link",
                "resourceKey", "pageType");
        registerKnownArguments(known, "infra_config_center.list-namespaces");
        registerKnownArguments(known, "infra_config_center.list-groups",
                "keyword");
        registerKnownArguments(known, "infra_config_center.list-configs",
                "namespaceId", "group", "keyword", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_config_center.get-config",
                "namespaceId", "dataId", "group");
        // 2026-11-19 刀2：批量取原文（排障对比 5-10 份配置；dataIds 1~10，逐项隔离失败）。
        registerKnownArguments(known, "infra_config_center.get-configs",
                "namespaceId", "dataIds", "group");
        // 2026-11-21 R149：diff 补两个可选 boolean 开关（与 REST /diff 同名同义，缺省 false）。
        registerKnownArguments(known, "infra_config_center.diff",
                "leftNamespaceId", "leftGroup", "leftDataId",
                "rightNamespaceId", "rightGroup", "rightDataId",
                "ignoreWhitespace", "ignoreComments");
        // 2026-11-20：组级对比（四个坐标参数全必填——组级对比的前提是两侧分组都确定）。
        registerKnownArguments(known, "infra_config_center.diff-group",
                "leftNamespaceId", "leftGroup", "rightNamespaceId", "rightGroup");
        // 2026-11-20：内容搜索（keyword 必填；namespaceId/group 可选收窄；pageSize 默认 20 上限 50）。
        registerKnownArguments(known, "infra_config_center.search-content",
                "keyword", "namespaceId", "group", "pageSize");
        // 2026-11-20：配置历史（坐标三件全必填——历史端点按 dataId 精确检索；
        // get-history 的 nid 来自 list-history 的 records；pageNum/pageSize 只属于 list-history）。
        registerKnownArguments(known, "infra_config_center.list-history",
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_config_center.get-history",
                "namespaceId", "group", "dataId", "nid");
        // 2026-11-20：监听者查询（坐标三件全必填——「改了配置哪些实例还没收到」的排障入口）。
        registerKnownArguments(known, "infra_config_center.list-listeners",
                "namespaceId", "group", "dataId");
        // 2026-11-21 配置写路径：发布一份配置全文（坐标三件+全文+乐观锁码+确认，
        // group 可空=public 分组，与 REST POST /config-center/publish 的 body 字段同名同义）。
        // 2026-11-22 betaIps 全链：可选灰度 IP 列表（逗号分隔 IPv4，缺省=正式发布）。
        registerKnownArguments(known, "infra_config_center.publish-config",
                "namespaceId", "group", "dataId", "content", "baseMd5", "betaIps", "confirm");
        // 2026-11-21 波10 DELETE 链：删除一份配置（坐标三件+乐观锁码+确认；expectedMd5
        // 在 MCP 面必传防误删——REST 面可空，见 invoker 分支注释；与 REST POST
        // /config-center/delete 的 body 字段同名同义。content 一概不收：删除没有内容语义，
        // 混进来说明调用端拼错了动作——fail-closed 拦下）。
        registerKnownArguments(known, "infra_config_center.delete-config",
                "namespaceId", "group", "dataId", "expectedMd5", "confirm");
        // 2026-11-22 波14 W-J3：一键回滚（写动作——坐标三件+回滚源 nid+乐观锁码+确认，
        // 与 REST POST /config-center/rollback 的 body 字段同名同义；expectedMd5 与
        // delete-config 同判例必传，content/baseMd5 一概不收：回滚没有「新内容」语义，
        // 内容源在服务端内部直达数据面 history，混进来说明调用端拼错了动作——fail-closed 拦下）。
        registerKnownArguments(known, "infra_config_center.rollback-config",
                "namespaceId", "group", "dataId", "nid", "expectedMd5", "confirm");
        // 2026-11-22 波14 W-J3：发布审计流水查询（只读；三个坐标参数全部可选过滤，
        // 分页照 list-history 形态——confirm 不收：只读动作收 confirm 说明拼错了动作）。
        registerKnownArguments(known, "infra_config_center.publish-audit",
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        // 2026-11-22 波14 W-J3：配置→资源位置反查（只读；dataId 必填=精确匹配坐标，
        // namespaceId/group 可选收窄，limit 默认 20 上限 50——超限 -32602）。
        registerKnownArguments(known, "infra_config_center.referencing-resources",
                "namespaceId", "group", "dataId", "limit");
        // 跨命名空间配置漂移扫描（只读；并行对比两侧目录存在性与 MD5，零明文凭据）。
        registerKnownArguments(known, "infra_config_center.namespace-drift",
                "leftNamespaceId", "rightNamespaceId", "group", "keyword", "limit");
        registerKnownArguments(known, "infra_session.session");
        registerKnownArguments(known, "infra_session.security-audit",
                "channel", "domain", "outcome", "riskLevel", "environment", "actor",
                "keyword", "guardOnly", "limit", "pageNum", "pageSize");
        // 2026-11-19：search 补 offset（翻页：此前只有 limit≤20，模型拿到第一页就停）。
        registerKnownArguments(known, "infra_unified_search.search",
                "q", "limit", "offset");
        // 2026-11-19 刀3：审计查询（与 REST /keys/calls 的查询参数同名同义，四同步之一）。
        registerKnownArguments(known, "infra_mcp_admin.calls",
                "keyId", "window", "status", "minMs", "keyword", "limit", "offset");
        // 2026-11-20：三份聚合。白名单只收五个筛选位（与 calls 同名同义），刻意不收
        // limit/offset——call-stats 不翻页（聚合窗口由服务端取最宽 ADMIN_STATS_WINDOW），
        // 传了会被本表拦下，报错消息引导去用 calls（fail-closed）。
        registerKnownArguments(known, "infra_mcp_admin.call-stats",
                "keyId", "window", "status", "minMs", "keyword");
        // 2026-11-20：密钥台账四动作。keys-list 是分页台账（keyword 三路子串 + pageNum/pageSize，
        // 默认/上限与 calls 同一副）；get/rotate/revoke 只收 keyId（写动作加 confirm）。
        // 与 REST /keys 同一条 McpKeyService 链，参数语义同名同义（四同步）。
        registerKnownArguments(known, "infra_mcp_admin.keys-list",
                "keyword", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_mcp_admin.keys-get",
                "keyId");
        registerKnownArguments(known, "infra_mcp_admin.keys-rotate",
                "keyId", "confirm");
        registerKnownArguments(known, "infra_mcp_admin.keys-revoke",
                "keyId", "confirm");
        KNOWN_ARGUMENTS = Collections.unmodifiableMap(known);
    }

    private static void registerKnownArguments(Map<String, Set<String>> known,
                                               String toolAction, String... params) {
        known.put(toolAction, Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(params))));
    }

    /**
     * 未知参数拦截：消息列出非法参数名与该动作的合法参数全集。
     * 未登记的 tool.action 组合直接放行——后续 actionUnsupported/toolNotFound 的
     * 报错更准确，这里不抢（也避免未来新增动作时忘了同步白名单被误拦）。
     *
     * <p>"action" 一律放行：它是 JSON-RPC 派发的路由参数（真实调用形态就是
     * {@code arguments: {"action": "list", ...}}，见 McpProductionWriteE2ETest），
     * 属于所有动作共用的协议参数，不属于任何单个动作的业务参数——拦它等于拦掉
     * 每一次合法调用。</p>
     */
    private static void requireKnownArguments(String tool, String action, Map<String, Object> args) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null || args.isEmpty()) {
            return;
        }
        for (String key : args.keySet()) {
            if ("action".equals(key)) {
                continue;
            }
            if (!known.contains(key)) {
                throw McpException.invalidParams(
                        "参数 \"" + key + "\" 不是 " + tool + "." + action
                                + " 认识的参数（可能是参数名拼错，它会被静默忽略）：该动作的合法参数是 "
                                + (known.isEmpty() ? "（无——不接受任何参数）" : sortedJoin(known)));
            }
        }
    }

    private static String sortedJoin(Set<String> values) {
        List<String> sorted = new ArrayList<String>(values);
        java.util.Collections.sort(sorted);
        return sorted.toString();
    }

    private static void requireChoice(String key, String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw McpException.invalidParams("参数 \"" + key + "\" 的值 \"" + value
                    + "\" 不在合法枚举内：合法值是 " + sortedJoin(allowed));
        }
    }

    // ══════════ 2026-11-19 P1：completion 候选（与校验白名单同源） ══════════

    /**
     * {@code completion/complete} 的工具参数名候选：直接读 {@link #KNOWN_ARGUMENTS}。
     *
     * <p>2026-11-19 P1：补全建议了一个 invoker 会拒绝的参数，比不补全更糟——
     * 模型照建议填参，下一轮就撞 INVALID_PARAMS。所以候选必须与校验白名单**同一份**
     * 常量（抽出来共享，绝不复制第二份清单）。「action」是路由参数（ref 里已含
     * tool.action），不出现在参数名候选里。
     */
    private static String mapToLegacyCompletionTool(String tool) {
        if (McpToolRegistry.TOOL_CONFIGS.equals(tool) || McpToolRegistry.TOOL_CONFIG_WRITE.equals(tool)) {
            return "infra_config_center";
        }
        if (McpToolRegistry.TOOL_SEARCH.equals(tool)) {
            return "infra_unified_search";
        }
        if (McpToolRegistry.TOOL_ADMIN_READ.equals(tool) || McpToolRegistry.TOOL_ADMIN_WRITE.equals(tool)) {
            return "infra_mcp_admin";
        }
        return tool;
    }

    static List<String> completionArgumentNames(String tool, String action) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null) {
            known = KNOWN_ARGUMENTS.get(mapToLegacyCompletionTool(tool) + "." + action);
        }
        if (known == null) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<String>();
        for (String name : known) {
            if (!"action".equals(name)) {
                names.add(name);
            }
        }
        Collections.sort(names);
        return names;
    }

    /**
     * {@code completion/complete} 的枚举值候选：只对**该校验白名单里真实存在**的参数给值，
     * 值来自 invoker 校验时用的同一份来源（sortBy/sortOrder 是常量集，枚举参数是同一个
     * enum 类）——白名单外的参数返回空，运行时数据（keyword/namespaceId 等）不猜。
     */
    static List<String> completionEnumValues(String tool, String action, String argument) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null) {
            known = KNOWN_ARGUMENTS.get(mapToLegacyCompletionTool(tool) + "." + action);
        }
        if (known == null || !known.contains(argument)) {
            return Collections.emptyList();
        }
        if ("sortBy".equals(argument)) {
            // 2026-11-19 P1：sortBy 白名单按工具分家——连接（name/verifiedAt/latency）、
            // 平台链接（linkName/platformGroup/environment/sortNo）、资源（instanceCount/
            // lastSeenAt/displayName）不是同一份。若此处不分家，任一工具的补全会建议
            // 别的工具的排序键，模型照候选填参下一轮必撞 -32602——违反
            // 「补全永不建议一个 invoker 会拒绝的值」。
            if ("infra_platform_links".equals(tool)) {
                return new ArrayList<String>(PLATFORM_LINK_SORT_BY_VALUES);
            }
            if ("infra_resources".equals(tool)) {
                return new ArrayList<String>(RESOURCE_SORT_BY_VALUES);
            }
            return new ArrayList<String>(SORT_BY_VALUES);
        }
        if ("sortOrder".equals(argument)) {
            return new ArrayList<String>(SORT_ORDER_VALUES);
        }
        if ("healthState".equals(argument)) {
            return new ArrayList<String>(HEALTH_STATE_VALUES);
        }
        if ("matchMode".equals(argument)) {
            return enumNames(InfrastructureMatchMode.values());
        }
        if ("productTypes".equals(argument)) {
            return enumNames(InfrastructureProductType.values());
        }
        if ("resourceTypes".equals(argument)) {
            return enumNames(InfrastructureResourceType.values());
        }
        if ("structureStatuses".equals(argument)) {
            return enumNames(InfrastructureStructureStatus.values());
        }
        /*
         * 2026-11-21 波9 W-J2：只读探针族的枚举候选（与校验白名单同源）。单数形态的
         * productType/resourceType 只有 live-search 收，跨工具不歧义；environment
         * 刻意限定 infra_resources——平台链接的 environment 是开放字符串过滤域
         * （qa≠QA、可自定义环境名），给它建议三值枚举会建议一个 service 不认识的值。
         */
        if ("scope".equals(argument)) {
            return enumNames(InfrastructureVerifyScope.values());
        }
        if ("pageType".equals(argument)) {
            return enumNames(InfrastructureConsolePageType.values());
        }
        if ("productType".equals(argument)) {
            return enumNames(InfrastructureProductType.values());
        }
        if ("resourceType".equals(argument)) {
            return enumNames(InfrastructureResourceType.values());
        }
        if ("environment".equals(argument) && "infra_resources".equals(tool)) {
            return new ArrayList<String>(LIVE_SEARCH_ENVIRONMENTS);
        }
        return Collections.emptyList();
    }

    private static List<String> enumNames(Enum<?>[] values) {
        List<String> names = new ArrayList<String>(values.length);
        for (Enum<?> value : values) {
            names.add(value.name());
        }
        return names;
    }

    /**
     * {@code completion/complete} 的 namespaceId 动态候选（仅 {@code infra_config_center.*}）。
     *
     * <p>为什么是实例方法且落在本类：只有 invoker 持有 {@code configCenterService}；
     * handler 通过它已持有的 dispatcher 字段 {@code instanceof} 回到这里——刻意**不**给
     * {@link McpToolDispatcher} 加补全方法：那是宿主可实现的 SPI，为一个尽力而为的
     * 补全面扩大 SPI 不值。未装配 configCenterService / dispatcher 不是本类（测试替身、
     * 宿主自定义派发）/ 缺 {@code infra:config:view} 权限，一律返回空——补全是尽力而为
     * 语义，如实为空好过报错（权限边界与 list-namespaces 同门：签发的范围=执行的边界）。
     * 数据面异常也吞成空：补全失败绝不能让 JSON-RPC 层报错。
     *
     * <p>2026-11-22 波14 W-J1：收尾按 key 的 policy.namespaces 过滤（判据唯一源
     * {@link McpCredentialPolicy#namespaceAllowed}）——类注释的判例「补全永不建议一个
     * invoker 会拒绝的参数」：圈了 ns 的 key 对 get-config 圈外 namespaceId 是 -32003，
     * 把它列进候选就是引导 agent 撞门。
     */
    List<String> completionNamespaceIds(McpPrincipal principal) {
        if (configCenterService == null || principal == null
                || !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            return Collections.emptyList();
        }
        try {
            List<InfrastructureConfigNamespaceVO> namespaces = configCenterService.listNamespaces();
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

    /**
     * 2026-11-19 P0：session 动作的配额块。三档（60s 窗口 / UTC 日 / UTC 月）各回
     * limit/used/remaining；查询全部复用既有方法（McpKeyService#findById +
     * McpKeyRecord#countToday/#countThisMonth），不新造查询路径。
     *
     * <p>不可得的三种形态（未装配 keyService / yml bootstrap key / 记录刚被删）都如实
     * 标 enforced=false 并说明原因——「少一块信息」远好于编一个 0 或漏掉整个字段
     * 让模型猜。yml key 本就不受配额（见 McpAccessService 的认证顺序注释），回显
     * enforced=false 是在告诉模型「不用省着用」，这本身就是决策输入。</p>
     */
    private Map<String, Object> quotaView(McpPrincipal principal) {
        Map<String, Object> quota = new LinkedHashMap<String, Object>();
        if (keyService == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "宿主未装配 MCP 密钥面，配额信息不可用");
            return quota;
        }
        if (!principal.isStoreKey() || principal.getKeyId() == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "config（宿主 yml bootstrap）key 不受配额约束");
            return quota;
        }
        McpKeyRecord record = keyService.findById(principal.getKeyId());
        if (record == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "key 记录不存在（可能刚被删除或轮换）");
            return quota;
        }
        long now = System.currentTimeMillis();
        quota.put("enforced", Boolean.TRUE);
        quota.put("minute", quotaUsage(record.getRequestsPerMinute(), windowUsed(record, now)));
        quota.put("day", quotaUsage(record.getDailyQuota(), record.countToday(now)));
        quota.put("month", quotaUsage(record.getMonthlyQuota(), record.countThisMonth(now)));
        return quota;
    }

    /**
     * 当前 60s 窗口已用。与 McpKeyService#reserveQuota 同一重置判据（窗口过期即视为 0）：
     * 过期窗口里的旧计数直接回显会虚报「已用满」，模型看到 remaining=0 会不必要地节流。
     * 60_000L 与 McpKeyService.WINDOW_MILLIS 同值（那是 private 常量，此处只能复制字面量）。
     */
    private static long windowUsed(McpKeyRecord record, long now) {
        return now - record.getWindowStart() < 60_000L ? record.getWindowCount() : 0L;
    }

    private static Map<String, Object> quotaUsage(long limit, long used) {
        Map<String, Object> usage = new LinkedHashMap<String, Object>();
        usage.put("limit", Long.valueOf(limit));
        usage.put("used", Long.valueOf(used));
        usage.put("remaining", Long.valueOf(Math.max(0L, limit - used)));
        return usage;
    }

    /**
     * 统一搜索的门禁：三域查看权任一即可（与 REST 控制器的 @PreAuthorize「或」同构）。
     * 2026-11-21 补第三权 {@code infra:config:view}（波7 K9）：CONFIG 走活桥后，
     * config-only 用户在统一搜索里有自己可检索的域——挡住他会把「你有权搜的东西」
     * 藏在一个你调不动的工具里（与 Task 7 的失效模式同款）。真正的裁剪仍按
     * searchableObjectTypes 白名单下推（config-only 只出 CONFIG 分组）。
     */
    private void requireAnyViewPermission(McpPrincipal principal) {
        if (!principal.hasPermission(CONNECTION_VIEW)
                && !principal.hasPermission(RESOURCE_VIEW)
                && !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            throw McpException.forbidden(
                    "缺少权限 " + CONNECTION_VIEW + " / " + CONFIG_CENTER_VIEW + " / "
                            + RESOURCE_VIEW + "（任一即可）");
        }
    }

    /**
     * entity → VO（统一搜索 doc 侧）。与 {@code InfrastructureUnifiedSearchQueryService#toVos}
     * 同款（它是 private static，无法直接复用；只搬 VO 声明的 7 个字段，searchText
     * 与投影表自增 id 刻意不出参——理由见那边的 javadoc，两处若加字段必须同步）。
     * 2026-11-21 从 unifiedSearchGroups 拆出：CONFIG 活桥产出的就是 VO（不是 doc），
     * 两路命中要合流进同一分组器——拆成「doc→VO」与「VO→分组」两步，活桥只接第二步。
     */
    private static List<InfrastructureUnifiedSearchVO> unifiedSearchItems(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs != null) {
            for (InfrastructureUnifiedSearchDoc doc : docs) {
                if (doc == null) {
                    continue;
                }
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType(doc.getObjectType());
                vo.setObjectKey(doc.getObjectKey());
                vo.setTitle(doc.getTitle());
                vo.setSubtitle(doc.getSubtitle());
                vo.setEnvironment(doc.getEnvironment());
                vo.setProductType(doc.getProductType());
                vo.setHealthState(doc.getHealthState());
                vos.add(vo);
            }
        }
        return vos;
    }

    /**
     * VO → 分组（doc 侧与 CONFIG 活桥侧的合流点）：分组序/展示名全部来自
     * {@link InfrastructureUnifiedSearchService}（GROUP_ORDER 固定序，CONFIG 紧跟
     * CONNECTION——与命令面板同一份口径，MCP 不自造第二套分组序）。
     */
    private static List<InfrastructureUnifiedSearchGroupVO> unifiedSearchGroupsOf(
            List<InfrastructureUnifiedSearchVO> vos) {
        List<InfrastructureUnifiedSearchGroupVO> groups = new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry
                : InfrastructureUnifiedSearchService.groupByObjectType(vos).entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }

    /**
     * 统一搜索的返回信封（2026-11-20 协议合规）：{groups:[...], count:N}。
     *
     * <p>为什么从裸分组数组改成对象信封：MCP 规范 2025-03-26+ 要求工具的结构化返回
     * 落进 type:"object" 的 outputSchema，官方 SDK 的 zod 严格校验——2026-11-20
     * zcode 真机 E2E 实测：outputSchema 顶层非 object 即断连，裸数组因此声明不了
     * 合法 schema。该工具 2026-11-19 才面世、MCP 面消费方可控，直接改形（REST 命令
     * 面板 /api/infrastructure/search 不走这条链，形状未动）。count=groups 内条目
     * 总数（各分组 items 数之和），不是分组数——空态是 {groups:[],count:0}。</p>
     */
    private static Map<String, Object> unifiedSearchEnvelope(
            List<InfrastructureUnifiedSearchGroupVO> groups) {
        int count = 0;
        for (InfrastructureUnifiedSearchGroupVO group : groups) {
            if (group.getItems() != null) {
                count += group.getItems().size();
            }
        }
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("groups", groups);
        envelope.put("count", Integer.valueOf(count));
        return envelope;
    }

    /**
     * 清单类返回的通用信封（2026-11-21 判例）：{items:[...], count:N}。
     *
     * <p>为什么：zcode（官方 MCP SDK）真机 E2E 实测断连——「Tool 声明了 outputSchema，
     * 则 tools/call 响应必须带 structuredContent」，裸 List 挂不出对象本体，也无法
     * 在 type:"object" 的 outputSchema 下声明。适用分支：infra_resources.sources、
     * infra_config_center.list-namespaces / list-groups（统一搜索用语义化的
     * {@link #unifiedSearchEnvelope}，同一条判例）。count=items 条目数；service 返回
     * null 归一为空列表（structuredContent 要对得上自身 schema，items 不容 null）。</p>
     */
    private static Map<String, Object> listEnvelope(List<?> items) {
        List<?> safe = items == null ? Collections.<Object>emptyList() : items;
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("items", safe);
        envelope.put("count", Integer.valueOf(safe.size()));
        return envelope;
    }

    // ───────────────────────── P0/P1 新增与加固辅助方法 ─────────────────────────

    /** 便捷查找可见 Redis 连接并探活：唯一命中即探活，多条命中返回安全候选列表（不含凭据）。 */
    private Object probeRedisByLookup(McpPrincipal principal, String key,
                                      String environment, String keyword) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setProductTypes(Collections.singletonList("REDIS"));
        if (environment != null && !environment.trim().isEmpty()) {
            query.setEnvironments(Collections.singletonList(environment.trim()));
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            query.setKeyword(keyword.trim());
        }
        query.setPageNum(1);
        query.setPageSize(20);
        applyConnectionNamespaceScope(principal, query);
        InfrastructureConnectionListVO listVo = connectionService.list(query);
        List<InfrastructureConnectionVO> visible = new ArrayList<InfrastructureConnectionVO>();
        if (listVo != null && listVo.getRecords() != null) {
            for (InfrastructureConnectionVO row : listVo.getRecords()) {
                if (row == null) {
                    continue;
                }
                if (!principal.getCredentialPolicy().connectionVisible(row)) {
                    continue;
                }
                if (row.getProductType() != null
                        && !"REDIS".equalsIgnoreCase(row.getProductType().trim())) {
                    continue;
                }
                visible.add(row);
            }
        }
        if (visible.isEmpty()) {
            throw McpException.invalidParams(
                    "未找到匹配的可见 Redis 连接（environment=" + environment + ", keyword=" + keyword
                            + "）；请显式传入 connectionId 或调整筛选条件");
        }
        if (visible.size() == 1) {
            return redisKeyProbeService.probe(visible.get(0).getConnectionId(), key).toVO();
        }
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>(visible.size());
        for (InfrastructureConnectionVO row : visible) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("connectionId", row.getConnectionId());
            item.put("displayName", row.getDisplayName());
            item.put("environment", row.getEnvironment());
            item.put("productType", row.getProductType());
            item.put("namespace", row.getNamespace());
            candidates.add(item);
        }
        Map<String, Object> ambiguous = new LinkedHashMap<String, Object>();
        ambiguous.put("outcome", "AMBIGUOUS_CONNECTION");
        ambiguous.put("key", key);
        ambiguous.put("candidateCount", Integer.valueOf(candidates.size()));
        ambiguous.put("candidates", candidates);
        ambiguous.put("message", "匹配到 " + candidates.size()
                + " 条可见 Redis 连接，请指定 connectionId 或补充 environment/keyword 缩小范围");
        return ambiguous;
    }

    /** DBX 导出全链：ProductionExportGuard.enabled + CIDR 白名单 + 可选 RSA 混合加密 + 审计落账。 */
    private Object invokeDbxConfig(McpPrincipal principal, String tool, String action,
                                   Map<String, Object> args) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        applyConnectionNamespaceScope(principal, query);
        query.setPageSize(200);
        List<InfrastructureConnectionVO> all = new ArrayList<InfrastructureConnectionVO>();
        long total = 0;
        for (int page = 1; page <= 25; page++) {
            query.setPageNum(page);
            InfrastructureConnectionListVO voPage = connectionService.list(query);
            if (voPage == null || voPage.getRecords() == null || voPage.getRecords().isEmpty()) {
                break;
            }
            for (InfrastructureConnectionVO row : voPage.getRecords()) {
                all.add(principal.getCredentialPolicy().applyTo(row, tool, action));
            }
            total = Math.max(total, voPage.getTotal());
            if (all.size() >= total) {
                break;
            }
        }
        List<InfrastructureConnectionVO> testOnly = new ArrayList<InfrastructureConnectionVO>();
        int omittedProduction = 0;
        for (InfrastructureConnectionVO row : all) {
            if (io.github.dengmeiluan.infra.core.EnvironmentDomains.isTestEnvironment(row.getEnvironment())) {
                testOnly.add(row);
            } else {
                omittedProduction++;
            }
        }
        String exportToken = str(args, "exportToken");
        String encryptForKeyId = str(args, "encryptForKeyId");
        boolean hasExportToken = exportToken != null && !exportToken.trim().isEmpty();
        boolean hasEncryptKey = encryptForKeyId != null && !encryptForKeyId.trim().isEmpty();
        io.github.dengmeiluan.infra.export.ProductionExportProperties effectiveProps =
                productionExportGuard != null ? productionExportGuard.getProperties() : productionExportProperties;
        boolean trustForwarded = effectiveProps != null && effectiveProps.isTrustForwardedFor();
        McpCallContext callContext = McpCallContext.current();
        String clientIp = callContext == null ? null : callContext.effectiveClientIp(trustForwarded);

        boolean superAdmin = principal.hasPermission(
                io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION);
        boolean contractRequested = effectiveProps != null && effectiveProps.isAllowMcpProductionExport();
        boolean allowProduction = omittedProduction == 0;
        String denyReason = null;

        if (!allowProduction) {
            boolean attemptedProduction = hasExportToken || (superAdmin && contractRequested);
            if (!superAdmin) {
                if (hasExportToken) {
                    denyReason = "PERMISSION_DENIED";
                }
            } else if (attemptedProduction) {
                if (productionExportGuard == null
                        || productionExportGuard.getProperties() == null
                        || !productionExportGuard.getProperties().isEnabled()) {
                    denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_DISABLED;
                } else {
                    boolean hasClientIp = clientIp != null && !clientIp.isEmpty();
                    boolean httpTransport = callContext != null && callContext.getHttp() != null;
                    boolean ipOk = httpTransport
                            ? (hasClientIp && productionExportGuard.ipAllowed(clientIp))
                            : (!hasClientIp || productionExportGuard.ipAllowed(clientIp));
                    if (!ipOk) {
                        denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_IP_NOT_ALLOWED;
                    } else {
                        boolean ticketAccepted = hasExportToken
                                && exportAuthorizationService != null
                                && exportAuthorizationService.consumeMachineTicket(exportToken.trim());
                        boolean contractAccepted = contractRequested && hasClientIp && ipOk;
                        if (ticketAccepted || contractAccepted) {
                            allowProduction = true;
                        } else if (contractRequested && !hasClientIp) {
                            denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_IP_NOT_ALLOWED;
                        } else if (hasExportToken) {
                            denyReason = "EXPORT_TICKET_INVALID";
                        }
                    }
                }
            }
            if (!allowProduction && denyReason != null) {
                auditMcpDbxProductionExport(principal, clientIp, false, denyReason,
                        hasEncryptKey ? encryptForKeyId.trim() : null, 0);
            }
        }

        List<InfrastructureConnectionVO> exportRows = allowProduction ? all : testOnly;
        String note = null;
        if (!allowProduction) {
            String baseNote = "本次导出仅含测试域连接：另有 " + omittedProduction
                    + " 条生产/未标环境连接未导出。需要生产坐标：需开启 production-export.enabled 且命中 IP 白名单，"
                    + "由超级管理员签发一次性导出令牌（audience=mcp，120s）作为 exportToken 传入，或开启 allow-mcp-production-export"
                    + " 并授予 " + io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION + "。";
            note = denyReason == null ? baseNote : baseNote + "（拒绝原因=" + denyReason + "）";
        }
        Map<String, Object> payload = io.github.dengmeiluan.infra.export.DbxExportPayloads.payload(
                InfrastructureDbxConfigExporter.export(exportRows, null),
                allowProduction ? "all" : "non-production",
                allowProduction ? 0 : omittedProduction, note);

        if (hasEncryptKey) {
            String keyId = encryptForKeyId.trim();
            if (productionExportGuard == null) {
                auditMcpDbxProductionExport(principal, clientIp, false, "EXPORT_GUARD_UNAVAILABLE", keyId, 0);
                throw McpException.forbidden(
                        "生产导出加密守卫未装配（encryptForKeyId 不可用），按 fail-closed 拒绝返回明文");
            }
            byte[] jsonBytes;
            try {
                jsonBytes = objectMapper.writeValueAsBytes(payload);
            } catch (Exception ex) {
                throw McpException.internal("DBX 导出载荷序列化失败");
            }
            try {
                Map<String, Object> envelope = productionExportGuard.encryptForPartner(keyId, jsonBytes);
                if (omittedProduction > 0 && allowProduction) {
                    auditMcpDbxProductionExport(principal, clientIp, true, null, keyId, exportRows.size());
                }
                return envelope;
            } catch (io.github.dengmeiluan.infra.export.ProductionExportGuard.PartnerKeyNotFoundException ex) {
                auditMcpDbxProductionExport(principal, clientIp, false, "PARTNER_KEY_NOT_FOUND", keyId, 0);
                throw McpException.invalidParams("PARTNER_KEY_NOT_FOUND: " + ex.getMessage());
            }
        }

        if (omittedProduction > 0 && allowProduction) {
            auditMcpDbxProductionExport(principal, clientIp, true, null, null, exportRows.size());
        }
        return payload;
    }

    private void auditMcpDbxProductionExport(McpPrincipal principal, String clientIp, boolean success,
                                             String errorCode, String keyId, int rowCount) {
        if (auditLogger == null) {
            return;
        }
        try {
            StringBuilder resource = new StringBuilder();
            resource.append("encrypted=").append(keyId != null);
            if (keyId != null) {
                resource.append(",keyId=").append(keyId);
            }
            if (clientIp != null && !clientIp.isEmpty()) {
                resource.append(",ip=").append(clientIp);
            }
            resource.append(",rows=").append(rowCount);
            auditLogger.audit(io.github.dengmeiluan.infra.spi.InfraAuditEvent.builder()
                    .module("infrastructure-mcp")
                    .action("DBX_PRODUCTION_EXPORT")
                    .username(principal == null ? "anonymous" : principal.getName())
                    .method("MCP")
                    .url("/mcp#infra_connections.dbx-config")
                    .success(success)
                    .errorMsg(errorCode)
                    .resource(resource.toString())
                    .build());
        } catch (RuntimeException ignored) {
            // 审计失败不改变业务结果
        }
    }

    /** ES index-mapping 含 _settings 时显式抽出 number_of_shards / number_of_replicas 等结构化摘要；无 settings 原样透传 VO。 */
    private Object enrichIndexMappingWithSettings(Object raw, String environment) {
        if (!(raw instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO)) {
            return raw;
        }
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO vo =
                (io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) raw;
        String text = vo.getDefinitionText();
        if (text == null || text.trim().isEmpty() || !text.trim().startsWith("{")) {
            return raw;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(text);
            if (root == null || !root.isObject() || !root.has("settings")) {
                return raw;
            }
            com.fasterxml.jackson.databind.JsonNode settingsNode = root.get("settings");
            com.fasterxml.jackson.databind.JsonNode indexSettings =
                    settingsNode != null && settingsNode.has("index") && settingsNode.get("index").isObject()
                            ? settingsNode.get("index") : settingsNode;
            Map<String, Object> extracted = new LinkedHashMap<String, Object>();
            if (indexSettings != null && indexSettings.isObject()) {
                copyJsonScalar(indexSettings, "number_of_shards", extracted);
                copyJsonScalar(indexSettings, "number_of_replicas", extracted);
                copyJsonScalar(indexSettings, "refresh_interval", extracted);
            }
            if (extracted.isEmpty() && environment == null) {
                return raw;
            }
            Map<String, Object> enriched = new LinkedHashMap<String, Object>();
            enriched.put("definitionText", text);
            if (!extracted.isEmpty()) {
                enriched.put("settings", extracted);
            }
            if (environment != null) {
                enriched.put("environment", environment);
            }
            return enriched;
        } catch (Exception ignored) {
            return raw;
        }
    }

    private static void copyJsonScalar(com.fasterxml.jackson.databind.JsonNode node,
                                       String field, Map<String, Object> target) {
        com.fasterxml.jackson.databind.JsonNode value = node.get(field);
        if (value != null && !value.isNull() && value.isValueNode()) {
            target.put(field, value.asText());
        }
    }

    /**
     * P1 一站式表排障（infra_resources.table-inspect）：一次调用拿齐表定位、托管实例、安全脱敏连接摘要、
     * 估算行数、存储字节（dataBytes/indexBytes/totalBytes）、列、索引与 DDL。绝不暴露生产写凭据。
     */
    private Object invokeTableInspect(McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        String tableName = str(args, "tableName");
        String environment = str(args, "environment");
        String database = str(args, "database");
        String rawVariant = str(args, "structureVariantId");
        final String variant = (rawVariant == null || rawVariant.trim().isEmpty())
                ? null : rawVariant.trim();
        final String envFilter = (environment == null || environment.trim().isEmpty())
                ? null : environment.trim();
        final InfrastructureAccessScope scope = resourceScope(principal);

        if ((resourceKey == null || resourceKey.trim().isEmpty())
                && (tableName == null || tableName.trim().isEmpty())) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 tableName");
        }
        String resolvedKey = resourceKey == null ? null : resourceKey.trim();
        if (resolvedKey == null || resolvedKey.isEmpty()) {
            Object resolution = resolveResourceByName(
                    tableName.trim(), InfrastructureResourceType.TABLE, envFilter, database, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = resourceLocatorService.detail(finalKey, scope);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO meta =
                        resourceLocatorService.tableMetadata(finalKey, variant, envFilter, scope);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                String resolvedName = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceName()
                        : (tableName == null ? null : tableName.trim());
                out.put("tableName", resolvedName);
                out.put("productType", detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null);
                out.put("environment", envFilter != null ? envFilter : firstEnvironmentOf(detail));
                out.put("database", database != null && !database.trim().isEmpty()
                        ? database.trim() : firstParentPathOf(detail, envFilter));
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "table-inspect"));
                String resolvedVariant = variant;
                if (resolvedVariant == null && detail != null && detail.getStructureVariants() != null
                        && !detail.getStructureVariants().isEmpty()
                        && detail.getStructureVariants().get(0) != null) {
                    resolvedVariant = detail.getStructureVariants().get(0).getStructureVariantId();
                }
                if (meta != null) {
                    out.put("structureVariantId", resolvedVariant);
                    out.put("tableComment", meta.getTableComment());
                    out.put("estimatedRows", meta.getEstimatedRows());
                    out.put("estimatedRowsSource", meta.getEstimatedRowsSource());
                    out.put("statisticsUpdatedAt", meta.getStatisticsUpdatedAt());
                    out.put("dataBytes", meta.getDataBytes());
                    out.put("indexBytes", meta.getIndexBytes());
                    out.put("totalBytes", meta.getTotalBytes());
                    out.put("columns", meta.getColumns());
                    out.put("indexes", meta.getIndexes());
                    out.put("ddl", meta.getDdl());
                    out.put("ddlTruncated", Boolean.valueOf(meta.isDdlTruncated()));
                    out.put("ddlSections", meta.getDdlSections());
                }
                return out;
            }
        });
    }

    /**
     * P1 一站式 Topic 健康诊断（infra_resources.topic-health）：一次调用拿齐分区数、关联/在线消费组数、
     * 总堆积、归一化健康状态、托管实例、安全脱敏连接摘要与消费组明细。
     */
    private Object invokeTopicHealth(McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = str(args, "resourceKey");
        String topicName = str(args, "topicName");
        String environment = str(args, "environment");
        final boolean refresh = bool(args, "refresh", false);
        final String envFilter = (environment == null || environment.trim().isEmpty())
                ? null : environment.trim();
        final InfrastructureAccessScope scope = resourceScope(principal);

        if ((resourceKey == null || resourceKey.trim().isEmpty())
                && (topicName == null || topicName.trim().isEmpty())) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 topicName");
        }
        String resolvedKey = resourceKey == null ? null : resourceKey.trim();
        if (resolvedKey == null || resolvedKey.isEmpty()) {
            Object resolution = resolveResourceByName(
                    topicName.trim(), InfrastructureResourceType.TOPIC, envFilter, null, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = resourceLocatorService.detail(finalKey, scope);
                String resolvedTopic = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceName()
                        : (topicName == null ? null : topicName.trim());
                String productType = detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null;
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试降级汇总");
                }

                Integer primaryPartitionCount = null;
                Integer fallbackPartitionCount = null;
                Integer partitionCount = null;
                Integer consumerGroupCount = null;
                Integer onlineConsumerCount = null;
                Long totalLag = null;
                String healthDetail = null;
                List<Map<String, Object>> consumerGroups = new ArrayList<Map<String, Object>>();

                if (panel != null && panel.getSections() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section
                            : panel.getSections()) {
                        if (section == null) {
                            continue;
                        }
                        if (section.getEntries() != null) {
                            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                                    : section.getEntries()) {
                                if (entry == null || entry.getLabel() == null) {
                                    continue;
                                }
                                String lbl = entry.getLabel().trim();
                                String val = entry.getValue();
                                if (primaryPartitionCount == null
                                        && ("分区/队列总数".equals(lbl) || "分区/队列数".equals(lbl)
                                                || "分区数".equals(lbl))) {
                                    primaryPartitionCount = parseFirstInteger(val);
                                } else if (fallbackPartitionCount == null
                                        && ("写队列数".equals(lbl) || "队列数".equals(lbl) || "读队列数".equals(lbl))) {
                                    fallbackPartitionCount = parseFirstInteger(val);
                                } else if (consumerGroupCount == null
                                        && ("关联消费组数".equals(lbl) || "消费组数".equals(lbl))) {
                                    consumerGroupCount = parseFirstInteger(val);
                                } else if (onlineConsumerCount == null
                                        && ("在线消费组数".equals(lbl) || "在线消费者数".equals(lbl))) {
                                    onlineConsumerCount = parseFirstInteger(val);
                                } else if (totalLag == null
                                        && ("消费总堆积".equals(lbl) || "总堆积".equals(lbl))) {
                                    totalLag = parseCountLong(val);
                                } else if ("消费健康状态".equals(lbl) || "健康状态".equals(lbl)) {
                                    healthDetail = val;
                                }
                            }
                        }
                        if ("partitions".equals(section.getKey()) && primaryPartitionCount == null
                                && section.getRows() != null && !section.getRows().isEmpty()) {
                            primaryPartitionCount = Integer.valueOf(section.getRows().size());
                        }
                        if (("groups".equals(section.getKey()) || "subscriptions".equals(section.getKey())
                                || "consumerGroups".equals(section.getKey()))
                                && section.getRows() != null && !section.getRows().isEmpty()) {
                            consumerGroups.addAll(parseConsumerGroupTable(section));
                        }
                    }
                }
                partitionCount = primaryPartitionCount != null ? primaryPartitionCount : fallbackPartitionCount;
                if (partitionCount == null && detail != null && detail.getLocations() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                        if (loc == null || loc.getSafeAttributes() == null) {
                            continue;
                        }
                        if (envFilter != null && (loc.getEnvironment() == null
                                || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                            continue;
                        }
                        String attrPart = firstNonBlankString(
                                loc.getSafeAttributes().get("partitionCount"),
                                loc.getSafeAttributes().get("queueCount"),
                                loc.getSafeAttributes().get("writeQueueNums"));
                        if (attrPart != null) {
                            partitionCount = parseFirstInteger(attrPart);
                            if (partitionCount != null) {
                                break;
                            }
                        }
                    }
                }

                // 若面板未给出消费组明细且云实时服务已装配，安全尝试云 OpenAPI 补全消费组
                if (consumerGroups.isEmpty() && resourceCloudDetailService != null && resolvedTopic != null) {
                    try {
                        Object cloudObj = resourceCloudDetailService.detail(
                                finalKey, "consumer-groups", resolvedTopic, null, null, null, envFilter, scope);
                        if (cloudObj instanceof Map) {
                            Map<?, ?> cloudMap = (Map<?, ?>) cloudObj;
                            Map<?, ?> viewMap = cloudMap.get("view") instanceof Map
                                    ? (Map<?, ?>) cloudMap.get("view") : null;
                            if (partitionCount == null && viewMap != null
                                    && viewMap.get("topicInfo") instanceof Map) {
                                Map<?, ?> topicInfo = (Map<?, ?>) viewMap.get("topicInfo");
                                partitionCount = firstIntegerFromMap(topicInfo,
                                        "PartitionNum", "QueueNum", "PartitionCount", "partitionCount");
                            }
                            List<?> rawGroups = extractCloudConsumerGroupsList(cloudMap, viewMap);
                            if (rawGroups != null && !rawGroups.isEmpty()) {
                                for (Object item : rawGroups) {
                                    if (item instanceof Map) {
                                        consumerGroups.add(normalizeCloudConsumerGroup((Map<?, ?>) item));
                                    }
                                }
                                if (!consumerGroups.isEmpty()) {
                                    notes.add("消费组明细补充自云 OpenAPI 实时探测");
                                }
                            }
                            if (viewMap != null && viewMap.get("groupSummary") instanceof Map) {
                                Map<?, ?> summary = (Map<?, ?>) viewMap.get("groupSummary");
                                if (consumerGroupCount == null) {
                                    consumerGroupCount = firstIntegerFromMap(summary, "TotalCount", "totalCount");
                                }
                                if (onlineConsumerCount == null) {
                                    onlineConsumerCount = firstIntegerFromMap(summary, "OnlineCount", "onlineCount");
                                }
                                if (totalLag == null) {
                                    totalLag = firstLongFromMap(summary, "TotalLag", "totalLag");
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 云探测失败不阻断健康摘要
                    }
                }

                if (consumerGroupCount == null && !consumerGroups.isEmpty()) {
                    consumerGroupCount = Integer.valueOf(consumerGroups.size());
                }
                if (onlineConsumerCount == null && !consumerGroups.isEmpty()) {
                    int online = 0;
                    for (Map<String, Object> grp : consumerGroups) {
                        if (Boolean.TRUE.equals(grp.get("online"))) {
                            online++;
                        }
                    }
                    onlineConsumerCount = Integer.valueOf(online);
                }
                if (totalLag == null && !consumerGroups.isEmpty()) {
                    long sum = 0L;
                    boolean anyLag = false;
                    for (Map<String, Object> grp : consumerGroups) {
                        Object lagObj = grp.get("lag");
                        if (lagObj instanceof Number) {
                            sum += Math.max(0L, ((Number) lagObj).longValue());
                            anyLag = true;
                        }
                    }
                    if (anyLag) {
                        totalLag = Long.valueOf(sum);
                    }
                }

                String healthStatus = deriveTopicHealthStatus(
                        panel, consumerGroupCount, onlineConsumerCount, totalLag, healthDetail);

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("topicName", resolvedTopic);
                out.put("productType", productType);
                out.put("environment", resolvedEnv);
                out.put("partitionCount", partitionCount);
                out.put("consumerGroupCount", consumerGroupCount);
                out.put("onlineConsumerCount", onlineConsumerCount);
                out.put("totalLag", totalLag);
                out.put("healthStatus", healthStatus);
                if (healthDetail != null) {
                    out.put("healthDetail", healthDetail);
                }
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "topic-health"));
                out.put("consumerGroups", consumerGroups);
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /** 按名称解析 TABLE / TOPIC 资源 key：精确优先，0 命中报错，多命中返回结构化候选清单。 */
    private Object resolveResourceByName(String name, InfrastructureResourceType type,
                                         String environment, String parentPath,
                                         InfrastructureAccessScope scope) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        query.setKeyword(name);
        query.setResourceTypes(Collections.singletonList(type));
        if (environment != null && !environment.isEmpty()) {
            query.setEnvironments(Collections.singletonList(environment));
        }
        if (parentPath != null && !parentPath.trim().isEmpty()) {
            query.setParentPath(parentPath.trim());
        }
        query.setPageNum(1);
        query.setPageSize(20);
        io.github.dengmeiluan.infra.common.PageResult<InfrastructureResourceGroupVO> page =
                resourceLocatorService.search(query, scope);
        List<InfrastructureResourceGroupVO> records = page == null || page.getRecords() == null
                ? Collections.<InfrastructureResourceGroupVO>emptyList() : page.getRecords();
        List<InfrastructureResourceGroupVO> exact = new ArrayList<InfrastructureResourceGroupVO>();
        for (InfrastructureResourceGroupVO item : records) {
            if (item == null) {
                continue;
            }
            if (name.equalsIgnoreCase(item.getResourceName())
                    || name.equalsIgnoreCase(item.getLogicalResourceName())) {
                exact.add(item);
            }
        }
        List<InfrastructureResourceGroupVO> matched = exact.isEmpty() ? records : exact;
        if (matched.isEmpty()) {
            throw McpException.invalidParams("未找到类型为 " + type.name() + " 的资源 \"" + name
                    + "\"（environment=" + environment + "）；请检查名称或先调用 infra_resources.search");
        }
        if (matched.size() == 1) {
            return matched.get(0).getResourceKey();
        }
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>(matched.size());
        for (InfrastructureResourceGroupVO item : matched) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("resourceKey", item.getResourceKey());
            c.put("resourceName", item.getResourceName());
            c.put("productType", item.getProductType() == null ? null : item.getProductType().name());
            c.put("environments", item.getEnvironments());
            c.put("parentPaths", item.getParentPaths());
            candidates.add(c);
        }
        Map<String, Object> ambiguous = new LinkedHashMap<String, Object>();
        ambiguous.put("outcome", "AMBIGUOUS_RESOURCE");
        ambiguous.put("resourceType", type.name());
        ambiguous.put("name", name);
        ambiguous.put("candidateCount", Integer.valueOf(candidates.size()));
        ambiguous.put("candidates", candidates);
        ambiguous.put("message", "匹配到 " + candidates.size() + " 个同名资源，请传入精确 resourceKey 或补充 environment/database");
        return ambiguous;
    }

    private static String firstEnvironmentOf(InfrastructureResourceDetailVO detail) {
        if (detail == null) {
            return null;
        }
        if (detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc != null && loc.getEnvironment() != null && !loc.getEnvironment().trim().isEmpty()) {
                    return loc.getEnvironment();
                }
            }
        }
        if (detail.getResource() != null && detail.getResource().getEnvironments() != null
                && !detail.getResource().getEnvironments().isEmpty()) {
            return detail.getResource().getEnvironments().get(0);
        }
        return null;
    }

    private static String firstParentPathOf(InfrastructureResourceDetailVO detail, String envFilter) {
        if (detail == null) {
            return null;
        }
        if (detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc == null || loc.getParentPath() == null || loc.getParentPath().trim().isEmpty()) {
                    continue;
                }
                if (envFilter == null || envFilter.equalsIgnoreCase(loc.getEnvironment())) {
                    return loc.getParentPath();
                }
            }
        }
        if (detail.getResource() != null && detail.getResource().getParentPaths() != null
                && !detail.getResource().getParentPaths().isEmpty()) {
            return detail.getResource().getParentPaths().get(0);
        }
        return null;
    }

    private static List<Map<String, Object>> safeHostingSummary(
            InfrastructureResourceDetailVO detail, String envFilter) {
        List<Map<String, Object>> hosting = new ArrayList<Map<String, Object>>();
        if (detail == null || detail.getLocations() == null) {
            return hosting;
        }
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
            if (loc == null) {
                continue;
            }
            if (envFilter != null && (loc.getEnvironment() == null
                    || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("environment", loc.getEnvironment());
            item.put("productType", loc.getProductType() == null ? null : loc.getProductType().name());
            item.put("providerType", loc.getProviderType() == null ? null : loc.getProviderType().name());
            item.put("instanceName", loc.getInstanceName());
            item.put("instanceId", loc.getInstanceId());
            item.put("regionId", loc.getRegionId());
            item.put("parentPath", loc.getParentPath());
            item.put("physicalResourceName", loc.getPhysicalResourceName());
            item.put("namespace", loc.getNamespace());
            hosting.add(item);
        }
        return hosting;
    }

    /**
     * 安全脱敏连接摘要：严格经由 principal.getCredentialPolicy().connectionVisible + applyTo 裁剪，
     * 绝不外泄密码/密钥或生产写凭据（仅展示脱敏后的只读摘要坐标）。
     */
    private List<Map<String, Object>> safeRelatedConnections(
            McpPrincipal principal, InfrastructureResourceDetailVO detail, String actionName) {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        if (detail == null || detail.getRelatedConnections() == null) {
            return list;
        }
        boolean maySeeConnections = principal != null && principal.hasPermission(CONNECTION_VIEW);
        for (io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO ref
                : detail.getRelatedConnections()) {
            if (ref == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("connectionId", ref.getId());
            item.put("displayName", ref.getName());
            item.put("provider", ref.getProvider());
            if (maySeeConnections && ref.getId() != null && connectionService != null) {
                try {
                    InfrastructureConnectionVO raw = connectionService.findById(ref.getId());
                    if (raw != null && principal.getCredentialPolicy().connectionVisible(raw)) {
                        InfrastructureConnectionVO redacted = principal.getCredentialPolicy()
                                .applyTo(raw, "infra_resources", actionName);
                        item.put("environment", redacted.getEnvironment());
                        item.put("productType", redacted.getProductType());
                        item.put("endpointSummary", redacted.getEndpointSummary());
                        // 绝对红线：生产连接绝不通过一站式摘要暴露写账号/写模式，只回只读安全口径
                        boolean isProd = McpProductionGuard.isProduction(redacted.getEnvironment());
                        item.put("readOnly", Boolean.valueOf(isProd || "READ_ONLY".equalsIgnoreCase(redacted.getAccessMode())));
                        if (!isProd) {
                            item.put("principalSummary", redacted.getPrincipalSummary());
                        }
                        item.put("healthState", redacted.getHealthState());
                    }
                } catch (RuntimeException ignored) {
                    // 单条连接查询失败不阻断整体诊断
                }
            }
            list.add(item);
        }
        return list;
    }

    /**
     * 按 McpCredentialPolicy 裁剪实例聚合组顶层的 endpointSummary（P0-4 旁路封堵）：
     * meta 档、不含任何坐标族字段的 fieldAllowlist、或命中该实例任一连接行的收窄 scopeOverride
     * 都必须将组级 endpointSummary 置 null，避免逐行裁剪后又由组级字段旁路泄露端点。
     */
    private static String redactInstanceEndpointSummary(
            McpCredentialPolicy policy,
            io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO group,
            String tool, String action) {
        if (group == null || group.getEndpointSummary() == null || policy == null) {
            return group == null ? null : group.getEndpointSummary();
        }
        if (!policy.getCredentialScope().revealsEndpoint()) {
            return null;
        }
        Set<String> baseAllowlist = policy.getFieldAllowlist();
        if (baseAllowlist != null && !containsAnyEndpointField(baseAllowlist)) {
            return null;
        }
        String rawEndpoint = group.getEndpointSummary();
        List<InfrastructureConnectionVO> rows = group.getRecords();
        if (rows != null && !rows.isEmpty()) {
            for (InfrastructureConnectionVO row : rows) {
                if (row == null) {
                    continue;
                }
                InfrastructureConnectionVO probe = row.toBuilder()
                        .endpointSummary(rawEndpoint)
                        .build();
                if (policy.applyTo(probe, tool, action).getEndpointSummary() == null) {
                    return null;
                }
            }
            return rawEndpoint;
        }
        String firstEnv = group.getEnvironments() != null && !group.getEnvironments().isEmpty()
                ? group.getEnvironments().get(0) : null;
        InfrastructureConnectionVO probe = InfrastructureConnectionVO.builder()
                .productType(group.getProductType())
                .environment(firstEnv)
                .endpointSummary(rawEndpoint)
                .build();
        return policy.applyTo(probe, tool, action).getEndpointSummary();
    }

    private static boolean containsAnyEndpointField(Set<String> allowlist) {
        for (String field : allowlist) {
            if (io.github.dengmeiluan.infra.mcp.key.McpKeyFieldCatalog.ENDPOINT_FIELDS.contains(field)) {
                return true;
            }
        }
        return false;
    }

    private static List<?> extractCloudConsumerGroupsList(Map<?, ?> cloudMap, Map<?, ?> viewMap) {
        if (viewMap != null) {
            Object groups = viewMap.get("groups");
            if (groups instanceof List && !((List<?>) groups).isEmpty()) {
                return (List<?>) groups;
            }
            Object subs = viewMap.get("subscriptions");
            if (subs instanceof List && !((List<?>) subs).isEmpty()) {
                return (List<?>) subs;
            }
        }
        if (cloudMap != null) {
            Object groups = cloudMap.get("groups");
            if (groups instanceof List && !((List<?>) groups).isEmpty()) {
                return (List<?>) groups;
            }
            Object subs = cloudMap.get("subscriptions");
            if (subs instanceof List && !((List<?>) subs).isEmpty()) {
                return (List<?>) subs;
            }
            Object items = cloudMap.get("items");
            if (items instanceof List && !((List<?>) items).isEmpty()) {
                return (List<?>) items;
            }
        }
        return null;
    }

    private static Map<String, Object> normalizeCloudConsumerGroup(Map<?, ?> raw) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        String groupId = firstStringFromMap(raw,
                "ConsumerGroup", "groupId", "consumerGroupId", "ConsumerGroupName",
                "Group", "GroupId", "consumerId");
        String state = firstStringFromMap(raw, "State", "state", "Status", "status", "OnlineStatus");
        Integer memberCount = firstIntegerFromMap(raw,
                "ConsumerNum", "consumerNum", "memberCount", "MemberCount");
        Long lag = firstLongFromMap(raw,
                "ConsumerLag", "consumerLag", "lag", "totalLag", "readyCount", "totalDiff");
        List<String> onlineClients = extractClientIps(raw);
        if (memberCount == null && !onlineClients.isEmpty()) {
            memberCount = Integer.valueOf(onlineClients.size());
        }
        Boolean online = parseBooleanFromMap(raw, "IsOnline", "isOnline", "online", "Online");
        if (online == null) {
            if ("ONLINE".equalsIgnoreCase(state) || (state != null
                    && (state.contains("Stable") || state.contains("在线") || state.contains("正常")))) {
                online = Boolean.TRUE;
            } else if ("OFFLINE".equalsIgnoreCase(state) || "Empty".equalsIgnoreCase(state)
                    || "Dead".equalsIgnoreCase(state)) {
                online = Boolean.FALSE;
            } else if (memberCount != null) {
                online = Boolean.valueOf(memberCount.intValue() > 0);
            } else {
                online = Boolean.valueOf(!onlineClients.isEmpty());
            }
        }
        if (state == null) {
            state = Boolean.TRUE.equals(online) ? "ONLINE" : "OFFLINE";
        }
        item.put("groupId", groupId);
        item.put("state", state);
        item.put("online", online);
        if (memberCount != null) {
            item.put("memberCount", memberCount);
        }
        item.put("lag", lag);
        item.put("onlineClients", onlineClients);
        String consumeType = firstStringFromMap(raw, "ConsumeType", "consumeType");
        if (consumeType != null) {
            item.put("consumeType", consumeType);
        }
        String consumeModel = firstStringFromMap(raw, "ConsumeModel", "consumeModel", "MessageModel");
        if (consumeModel != null) {
            item.put("consumeModel", consumeModel);
        }
        String subString = firstStringFromMap(raw, "SubString", "subString");
        if (subString != null) {
            item.put("subString", subString);
        }
        String tps = firstStringFromMap(raw, "Tps", "tps", "consumeTps");
        if (tps != null) {
            item.put("consumeTps", tps);
        }
        return item;
    }

    private static List<String> extractClientIps(Map<?, ?> raw) {
        Set<String> ips = new LinkedHashSet<String>();
        if (raw == null) {
            return new ArrayList<String>();
        }
        String[] listKeys = {
                "onlineClients", "OnlineClients",
                "clientIps", "ClientIps",
                "clients", "Clients",
                "members", "Members",
                "connections", "Connections"
        };
        for (String key : listKeys) {
            Object val = raw.get(key);
            if (val instanceof List) {
                for (Object elem : (List<?>) val) {
                    if (elem instanceof Map) {
                        String addr = firstStringFromMap((Map<?, ?>) elem,
                                "ClientIp", "clientIp", "ClientAddr", "clientAddr",
                                "ClientHost", "clientHost", "hostname", "ip", "address");
                        addNormalizedClientIp(ips, addr);
                    } else if (elem != null) {
                        addNormalizedClientIp(ips, String.valueOf(elem));
                    }
                }
            } else if (val instanceof String) {
                parseClientIpsFromCell((String) val, ips);
            }
        }
        String directIp = firstStringFromMap(raw, "ClientIp", "clientIp", "ClientAddr", "ClientHost");
        addNormalizedClientIp(ips, directIp);
        return new ArrayList<String>(ips);
    }

    private static void parseClientIpsFromCell(String cell, Set<String> target) {
        if (cell == null) {
            return;
        }
        String trimmed = cell.trim();
        if (trimmed.isEmpty() || "—".equals(trimmed) || "-".equals(trimmed) || "无".equals(trimmed)) {
            return;
        }
        String[] parts = trimmed.split("[,;\\s]+");
        for (String part : parts) {
            addNormalizedClientIp(target, part);
        }
    }

    private static void addNormalizedClientIp(Set<String> target, String raw) {
        if (raw == null) {
            return;
        }
        String s = raw.trim();
        if (s.startsWith("/")) {
            s = s.substring(1).trim();
        }
        if (!s.isEmpty() && !"—".equals(s) && !"-".equals(s) && !"null".equalsIgnoreCase(s)) {
            target.add(s);
        }
    }

    private static String firstNonBlankString(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String firstStringFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                String text = String.valueOf(val).trim();
                if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) {
                    return text;
                }
            }
        }
        return null;
    }

    private static Integer firstIntegerFromMap(Map<?, ?> map, String... keys) {
        Long val = firstLongFromMap(map, keys);
        if (val == null) {
            return null;
        }
        return val.longValue() > Integer.MAX_VALUE
                ? Integer.valueOf(Integer.MAX_VALUE) : Integer.valueOf(val.intValue());
    }

    private static Long firstLongFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof Number) {
                return Long.valueOf(((Number) val).longValue());
            }
            if (val != null) {
                Long parsed = parseCountLong(String.valueOf(val));
                if (parsed != null) {
                    return parsed;
                }
            }
        }
        return null;
    }

    private static Boolean parseBooleanFromMap(Map<?, ?> map, String... keys) {
        if (map == null || keys == null) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val instanceof Boolean) {
                return (Boolean) val;
            }
            if (val instanceof String) {
                String s = ((String) val).trim();
                if ("true".equalsIgnoreCase(s)) {
                    return Boolean.TRUE;
                }
                if ("false".equalsIgnoreCase(s)) {
                    return Boolean.FALSE;
                }
            }
        }
        return null;
    }

    private static List<Map<String, Object>> parseConsumerGroupTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section) {
        List<Map<String, Object>> groups = new ArrayList<Map<String, Object>>();
        List<String> cols = section.getColumns();
        List<List<String>> rows = section.getRows();
        if (rows == null) {
            return groups;
        }
        for (List<String> row : rows) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            String groupId = row.get(0);
            item.put("groupId", groupId);
            String state = null;
            Integer memberCount = null;
            Long lag = null;
            String consumeTps = null;
            String lastTime = null;
            Set<String> onlineClients = new LinkedHashSet<String>();
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : null;
                String cell = row.get(i);
                if (col == null) {
                    continue;
                }
                String lowerCol = col.toLowerCase(java.util.Locale.ROOT);
                if (col.contains("状态")) {
                    state = cell;
                } else if (col.contains("客户端") || col.contains("实例地址")
                        || lowerCol.contains("client") || lowerCol.contains("ip")
                        || lowerCol.contains("host")) {
                    parseClientIpsFromCell(cell, onlineClients);
                } else if (col.contains("成员") || col.contains("在线")) {
                    memberCount = parseFirstInteger(cell);
                } else if (col.contains("堆积") || lowerCol.contains("lag")) {
                    lag = parseCountLong(cell);
                } else if (col.contains("分区") || col.contains("队列")) {
                    item.put("committedPartitions", parseFirstInteger(cell));
                } else if (lowerCol.contains("tps")) {
                    consumeTps = cell;
                    item.put("consumeTps", cell);
                } else if (col.contains("时间")) {
                    lastTime = cell;
                }
            }
            if (memberCount == null && !onlineClients.isEmpty()) {
                memberCount = Integer.valueOf(onlineClients.size());
            }
            boolean activeTps = false;
            if (consumeTps != null && !consumeTps.trim().isEmpty()) {
                try {
                    String num = consumeTps.replaceAll("[^0-9.]", "");
                    activeTps = !num.isEmpty() && Double.parseDouble(num) > 0.0;
                } catch (NumberFormatException ignored) {
                    activeTps = false;
                }
            }
            boolean online;
            if (memberCount != null) {
                online = memberCount.intValue() > 0;
            } else if (state != null) {
                online = state.contains("Stable") || state.contains("在线")
                        || state.contains("正常") || "ONLINE".equalsIgnoreCase(state.trim());
            } else if (!onlineClients.isEmpty() || activeTps) {
                online = true;
            } else {
                online = lastTime != null && !lastTime.trim().isEmpty()
                        && !"—".equals(lastTime.trim()) && !"-".equals(lastTime.trim());
            }
            if (state == null) {
                state = online ? "ONLINE" : "OFFLINE";
            }
            item.put("state", state);
            if (memberCount != null) {
                item.put("memberCount", memberCount);
            }
            item.put("lag", lag);
            item.put("online", Boolean.valueOf(online));
            item.put("onlineClients", new ArrayList<String>(onlineClients));
            groups.add(item);
        }
        return groups;
    }

    private static String deriveTopicHealthStatus(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            Integer groupCount, Integer onlineCount, Long totalLag, String healthDetail) {
        if (panel == null && groupCount == null && onlineCount == null
                && totalLag == null && healthDetail == null) {
            return "UNKNOWN";
        }
        if (healthDetail != null && healthDetail.contains("不可达")) {
            return "DEGRADED";
        }
        if (groupCount != null && groupCount.intValue() == 0) {
            return "NO_CONSUMERS";
        }
        if (onlineCount != null && groupCount != null && groupCount.intValue() > 0 && onlineCount.intValue() == 0) {
            return "NO_ONLINE_CONSUMERS";
        }
        if (totalLag != null && totalLag.longValue() > 0L) {
            return "LAGGING";
        }
        if (groupCount != null && groupCount.intValue() > 0) {
            return "HEALTHY";
        }
        return "UNKNOWN";
    }

    private static Integer parseFirstInteger(String text) {
        Long val = parseCountLong(text);
        if (val == null) {
            return null;
        }
        return val.longValue() > Integer.MAX_VALUE ? Integer.valueOf(Integer.MAX_VALUE)
                : Integer.valueOf(val.intValue());
    }

    private static Long parseCountLong(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String cleaned = text.trim().replace(",", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(cleaned);
        if (!m.find()) {
            return null;
        }
        try {
            return Long.valueOf(Long.parseLong(m.group(1)));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    // ───────────────────────── 6 个一站式 SRE / AI-Agent 只读动作 ─────────────────────────

    /** 并行扇出专用守护线程池（table-schema-diff / namespace-drift / connection-impact 共用）。 */
    private static final java.util.concurrent.ExecutorService MCP_FANOUT_EXECUTOR =
            java.util.concurrent.Executors.newFixedThreadPool(8,
                    new java.util.concurrent.ThreadFactory() {
                        private final java.util.concurrent.atomic.AtomicInteger seq =
                                new java.util.concurrent.atomic.AtomicInteger(1);

                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "infra-mcp-fanout-" + seq.getAndIncrement());
                            t.setDaemon(true);
                            return t;
                        }
                    });

    /** connection-impact 业务配置逆向引用扫描的严格时间预算（毫秒）。 */
    static final long CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS = 1_500L;
    private static final int CONNECTION_IMPACT_MAX_SCAN_CONFIGS = 120;
    private static final int CONNECTION_IMPACT_SNIPPET_CHARS = 40;
    private static final int MAX_DDL_DIFF_LINES = 200;
    private static final int MAX_DDL_DIFF_CHARS = 16 * 1024;
    private static final int MAX_DDL_LCS_SIDE_LINES = 400;
    private static final int MAX_MAPPING_FIELDS = 100;
    private static final int MAX_TOP_LAGGING_PARTITIONS = 20;
    private static final int NAMESPACE_DRIFT_DEFAULT_LIMIT = 100;
    private static final int NAMESPACE_DRIFT_MAX_LIMIT = 200;
    private static final List<String> IMPACT_SECRET_MARKERS = Collections.unmodifiableList(
            Arrays.asList("password", "passwd", "pwd", "secret", "token", "tokenkey",
                    "apikey", "api-key", "api_key", "accesskey", "access-key", "access_key",
                    "credential", "credentials", "authorization", "privatekey",
                    "private-key", "private_key"));

    /**
     * 1) 一站式消费组健康诊断（infra_resources.consumer-group-inspect）：
     * 统一自建 Kafka/RocketMQ 实时面板、消费组定义与云 OpenAPI 视图，返回消费组健康状态、
     * 在线客户端 IP、订阅 Topic 清单、总堆积、Top 堆积分区/队列与安全脱敏托管连接。
     */
    private Object invokeConsumerGroupInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String groupIdArg = trimToNullText(str(args, "groupId"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceScope(principal);

        if (resourceKey == null && groupIdArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 groupId");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            Object resolution = resolveResourceByName(
                    groupIdArg, InfrastructureResourceType.CONSUMER_GROUP, envFilter, null, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = resourceLocatorService.detail(finalKey, scope);
                String resolvedGroupId = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName() : groupIdArg;
                String productType = detail != null && detail.getResource() != null
                        && detail.getResource().getProductType() != null
                        ? detail.getResource().getProductType().name() : null;
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试定义与云视图补全");
                }

                String state = null;
                Integer memberCount = null;
                Long totalLag = null;
                String healthDetail = null;
                String consumeTps = null;
                Boolean onlineExplicit = null;
                Set<String> onlineClients = new LinkedHashSet<String>();
                Set<String> subscribedTopics = new LinkedHashSet<String>();
                List<Map<String, Object>> partitionLags = new ArrayList<Map<String, Object>>();

                if (panel != null && panel.getSections() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section
                            : panel.getSections()) {
                        if (section == null) {
                            continue;
                        }
                        if (section.getEntries() != null) {
                            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                                    : section.getEntries()) {
                                if (entry == null || entry.getLabel() == null) {
                                    continue;
                                }
                                String lbl = entry.getLabel().trim();
                                String val = entry.getValue();
                                if (state == null && ("状态".equals(lbl) || "消费组状态".equals(lbl)
                                        || "在线状态".equals(lbl))) {
                                    state = trimToNullText(val);
                                } else if (memberCount == null && ("成员数".equals(lbl) || "在线成员".equals(lbl)
                                        || "在线成员数".equals(lbl) || "在线客户端数".equals(lbl)
                                        || "在线实例数".equals(lbl))) {
                                    memberCount = parseFirstInteger(val);
                                } else if (totalLag == null && ("总堆积".equals(lbl) || "消费总堆积".equals(lbl)
                                        || "堆积总数".equals(lbl) || "总延迟".equals(lbl))) {
                                    totalLag = parseCountLong(val);
                                } else if (consumeTps == null && (lbl.toLowerCase(Locale.ROOT).contains("tps"))) {
                                    consumeTps = trimToNullText(val);
                                } else if ("健康状态".equals(lbl) || "消费健康状态".equals(lbl)) {
                                    healthDetail = trimToNullText(val);
                                } else if ("在线客户端".equals(lbl) || "客户端 IP".equals(lbl)) {
                                    parseClientIpsFromCell(val, onlineClients);
                                } else if ("订阅 Topic".equals(lbl) || "订阅主题".equals(lbl)) {
                                    parseCommaTokens(val, subscribedTopics);
                                }
                            }
                        }
                        String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                        if (section.getRows() != null && !section.getRows().isEmpty()) {
                            if ("members".equals(secKey) || "connections".equals(secKey) || "clients".equals(secKey)) {
                                parseConsumerMembersTable(section, onlineClients);
                            } else if ("topics".equals(secKey) || "subscriptions".equals(secKey)) {
                                parseConsumerTopicsTable(section, subscribedTopics);
                            } else if ("partitions".equals(secKey) || "queues".equals(secKey)
                                    || "offsets".equals(secKey)) {
                                parsePartitionLagTable(section, partitionLags, subscribedTopics, onlineClients);
                            }
                        }
                    }
                }

                // 消费组定义兜底（Kafka describeConsumerGroups 文本）
                boolean hasDefinition = false;
                if (panel == null || (state == null && totalLag == null && onlineClients.isEmpty())) {
                    try {
                        Object defObj = definitionCached(principal, "CONSUMER_GROUP_DETAIL", finalKey,
                                new java.util.function.Supplier<Object>() {
                                    @Override
                                    public Object get() {
                                        return resourceLocatorService.consumerGroupDetails(finalKey, scope);
                                    }
                                });
                        if (defObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) {
                            String text = ((io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) defObj)
                                    .getDefinitionText();
                            if (text != null && !text.trim().isEmpty()) {
                                hasDefinition = true;
                                for (String rawLine : text.split("\\r?\\n")) {
                                    int sep = rawLine.indexOf('=');
                                    if (sep < 0) {
                                        sep = rawLine.indexOf(':');
                                    }
                                    if (sep <= 0) {
                                        continue;
                                    }
                                    String k = rawLine.substring(0, sep).trim().toLowerCase(Locale.ROOT);
                                    String v = rawLine.substring(sep + 1).trim();
                                    if (v.isEmpty()) {
                                        continue;
                                    }
                                    if (state == null && (k.equals("state") || k.contains("状态"))) {
                                        state = v;
                                    } else if (memberCount == null && (k.contains("member") || k.contains("成员"))) {
                                        memberCount = parseFirstInteger(v);
                                    } else if (totalLag == null && (k.contains("lag") || k.contains("堆积"))) {
                                        totalLag = parseCountLong(v);
                                    } else if (k.contains("client") || k.contains("host") || k.contains("ip")) {
                                        parseClientIpsFromCell(v, onlineClients);
                                    } else if (k.contains("topic")) {
                                        parseCommaTokens(v, subscribedTopics);
                                    }
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 定义端点非必填，静默降级
                    }
                }

                // 云 OpenAPI 消费组实时视图补全
                boolean cloudAvailable = false;
                if (resourceCloudDetailService != null && resolvedGroupId != null
                        && (panel == null || onlineClients.isEmpty() || subscribedTopics.isEmpty()
                                || partitionLags.isEmpty() || totalLag == null)) {
                    try {
                        Object cloudObj = resourceCloudDetailService.detail(
                                finalKey, "consumer-detail", null, resolvedGroupId, null, null, envFilter, scope);
                        if (cloudObj instanceof Map) {
                            Map<?, ?> cloudMap = (Map<?, ?>) cloudObj;
                            Object avail = cloudMap.get("available");
                            Map<?, ?> viewMap = cloudMap.get("view") instanceof Map
                                    ? (Map<?, ?>) cloudMap.get("view") : null;
                            if (Boolean.TRUE.equals(avail) || viewMap != null) {
                                cloudAvailable = true;
                            }
                            if (viewMap != null) {
                                if (viewMap.get("groupInfo") instanceof Map) {
                                    Map<?, ?> gi = (Map<?, ?>) viewMap.get("groupInfo");
                                    if (state == null) {
                                        state = firstStringFromMap(gi, "State", "state", "Status", "status", "OnlineStatus");
                                    }
                                    if (onlineExplicit == null) {
                                        onlineExplicit = parseBooleanFromMap(gi, "Online", "online", "IsOnline");
                                    }
                                    if (memberCount == null) {
                                        memberCount = firstIntegerFromMap(gi, "MemberCount", "memberCount",
                                                "ConsumerNum", "OnlineCount", "onlineCount", "ClientCount");
                                    }
                                    if (totalLag == null) {
                                        totalLag = firstLongFromMap(gi, "TotalLag", "totalLag", "ConsumerLag",
                                                "TotalReadyCount", "DiffTotal", "lag");
                                    }
                                    if (consumeTps == null) {
                                        consumeTps = firstStringFromMap(gi, "ConsumeTps", "Tps", "tps");
                                    }
                                }
                                extractCloudMembersIps(viewMap.get("members"), onlineClients);
                                extractCloudMembersIps(viewMap.get("clients"), onlineClients);
                                extractCloudMembersIps(viewMap.get("connections"), onlineClients);
                                extractCloudSubscribedTopics(viewMap.get("subscribedTopics"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("topics"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("topicLag"), subscribedTopics);
                                extractCloudSubscribedTopics(viewMap.get("subscriptions"), subscribedTopics);
                                if (partitionLags.isEmpty()) {
                                    extractCloudPartitionLags(viewMap.get("partitionLag"), partitionLags,
                                            subscribedTopics, onlineClients);
                                    extractCloudPartitionLags(viewMap.get("queueLag"), partitionLags,
                                            subscribedTopics, onlineClients);
                                    extractCloudPartitionLags(viewMap.get("offsets"), partitionLags,
                                            subscribedTopics, onlineClients);
                                }
                                if (cloudAvailable) {
                                    notes.add("部分消费组指标补充自云 OpenAPI 实时视图");
                                }
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 云视图失败不阻断诊断
                    }
                }

                // 汇总 Top 堆积分区/队列
                Collections.sort(partitionLags, new Comparator<Map<String, Object>>() {
                    @Override
                    public int compare(Map<String, Object> a, Map<String, Object> b) {
                        long la = a.get("lag") instanceof Number ? ((Number) a.get("lag")).longValue() : -1L;
                        long lb = b.get("lag") instanceof Number ? ((Number) b.get("lag")).longValue() : -1L;
                        if (lb != la) {
                            return lb > la ? 1 : -1;
                        }
                        String ta = a.get("topic") == null ? "" : String.valueOf(a.get("topic"));
                        String tb = b.get("topic") == null ? "" : String.valueOf(b.get("topic"));
                        return ta.compareTo(tb);
                    }
                });
                List<Map<String, Object>> topLagging = partitionLags.size() > MAX_TOP_LAGGING_PARTITIONS
                        ? new ArrayList<Map<String, Object>>(partitionLags.subList(0, MAX_TOP_LAGGING_PARTITIONS))
                        : partitionLags;

                if (totalLag == null && !partitionLags.isEmpty()) {
                    long sum = 0L;
                    boolean any = false;
                    for (Map<String, Object> row : partitionLags) {
                        if (row.get("lag") instanceof Number) {
                            sum += Math.max(0L, ((Number) row.get("lag")).longValue());
                            any = true;
                        }
                    }
                    if (any) {
                        totalLag = Long.valueOf(sum);
                    }
                }
                if (memberCount == null && !onlineClients.isEmpty()) {
                    memberCount = Integer.valueOf(onlineClients.size());
                }
                boolean online;
                if (onlineExplicit != null) {
                    online = onlineExplicit.booleanValue();
                } else if (memberCount != null) {
                    online = memberCount.intValue() > 0;
                } else if (!onlineClients.isEmpty()) {
                    online = true;
                } else if (state != null) {
                    String upper = state.toUpperCase(Locale.ROOT);
                    online = upper.contains("STABLE") || upper.contains("ONLINE")
                            || state.contains("在线") || state.contains("正常");
                } else {
                    online = false;
                }
                if (state == null && (panel != null || cloudAvailable || hasDefinition)) {
                    state = online ? "ONLINE" : "OFFLINE";
                }
                String healthStatus;
                if (panel == null && !cloudAvailable && !hasDefinition && state == null && totalLag == null) {
                    healthStatus = "UNKNOWN";
                } else if (healthDetail != null && healthDetail.contains("不可达")) {
                    healthStatus = "DEGRADED";
                } else if (!online) {
                    healthStatus = "OFFLINE";
                } else if (totalLag != null && totalLag.longValue() > 0L) {
                    healthStatus = "LAGGING";
                } else {
                    healthStatus = "HEALTHY";
                }

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("groupId", resolvedGroupId);
                out.put("productType", productType);
                out.put("environment", resolvedEnv);
                out.put("healthStatus", healthStatus);
                out.put("state", state);
                out.put("online", Boolean.valueOf(online));
                out.put("memberCount", memberCount);
                out.put("onlineClients", new ArrayList<String>(onlineClients));
                List<String> topicList = new ArrayList<String>(subscribedTopics);
                out.put("subscribedTopics", topicList);
                out.put("subscribedTopicCount", Integer.valueOf(topicList.size()));
                out.put("totalLag", totalLag);
                out.put("topLaggingPartitions", topLagging);
                out.put("totalPartitionCount", Integer.valueOf(partitionLags.size()));
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "consumer-group-inspect"));
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                out.put("cloudAvailable", Boolean.valueOf(cloudAvailable));
                if (healthDetail != null) {
                    out.put("healthDetail", healthDetail);
                }
                if (consumeTps != null) {
                    out.put("consumeTps", consumeTps);
                }
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /**
     * 2) 跨环境 / 跨结构变体表结构并行 Diff（infra_resources.table-schema-diff）：
     * 严格只读，透传 InfrastructureCancelContext 并行拉取左右两侧 tableMetadata，
     * 返回 columnDiff/indexDiff/rowCountDiff/storageBytesDiff/identical 与有界 ddlDiff。
     */
    private Object invokeTableSchemaDiff(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String tableName = trimToNullText(str(args, "tableName"));
        final String database = trimToNullText(str(args, "database"));
        final String leftEnv = trimToNullText(str(args, "leftEnvironment"));
        final String rightEnv = trimToNullText(str(args, "rightEnvironment"));
        final String leftVariant = trimToNullText(str(args, "leftVariantId"));
        final String rightVariant = trimToNullText(str(args, "rightVariantId"));
        final InfrastructureAccessScope scope = resourceScope(principal);

        if (resourceKey == null && tableName == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 tableName");
        }
        boolean hasBothEnvs = leftEnv != null && rightEnv != null;
        boolean hasBothVariants = leftVariant != null && rightVariant != null;
        if (!hasBothEnvs && !hasBothVariants) {
            if ((leftEnv != null) != (rightEnv != null)) {
                throw McpException.invalidParams("跨环境对比必须同时提供 leftEnvironment 与 rightEnvironment");
            }
            if ((leftVariant != null) != (rightVariant != null)) {
                throw McpException.invalidParams("跨结构变体对比必须同时提供 leftVariantId 与 rightVariantId");
            }
            throw McpException.invalidParams(
                    "请指定对比两侧：提供 leftEnvironment + rightEnvironment，或提供 leftVariantId + rightVariantId");
        }
        boolean sameEnv = (leftEnv == null && rightEnv == null)
                || (leftEnv != null && rightEnv != null && leftEnv.equalsIgnoreCase(rightEnv));
        boolean sameVariant = (leftVariant == null && rightVariant == null)
                || (leftVariant != null && rightVariant != null && leftVariant.equals(rightVariant));
        if (sameEnv && sameVariant) {
            throw McpException.invalidParams("左右对比坐标完全相同，请指定不同的环境或结构变体");
        }

        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            Object resolution = resolveResourceByName(
                    tableName, InfrastructureResourceType.TABLE, null, database, scope);
            if (resolution instanceof Map) {
                return resolution;
            }
            resolvedKey = String.valueOf(resolution);
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                McpTaskStore.reportProgress("fetching_table_metadata", 0, 2, null, null);
                final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();

                java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> leftTask =
                        new java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO>() {
                            @Override
                            public io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO call() {
                                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                                try {
                                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                                    return resourceLocatorService.tableMetadata(finalKey, leftVariant, leftEnv, scope);
                                } finally {
                                    s.close();
                                }
                            }
                        };
                java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> rightTask =
                        new java.util.concurrent.Callable<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO>() {
                            @Override
                            public io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO call() {
                                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                                try {
                                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                                    return resourceLocatorService.tableMetadata(finalKey, rightVariant, rightEnv, scope);
                                } finally {
                                    s.close();
                                }
                            }
                        };

                List<io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO> pair =
                        runParallelPair(leftTask, rightTask);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO leftMeta = pair.get(0);
                io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO rightMeta = pair.get(1);
                if (leftMeta == null || rightMeta == null) {
                    throw McpException.invalidParams("未能同时获取左右两侧表元数据（left="
                            + (leftMeta != null) + ", right=" + (rightMeta != null) + "）");
                }
                McpTaskStore.reportProgress("computing_schema_diff", 2, 2, null, null);

                Map<String, Object> columnDiff = diffTableColumns(leftMeta.getColumns(), rightMeta.getColumns());
                Map<String, Object> indexDiff = diffTableIndexes(leftMeta.getIndexes(), rightMeta.getIndexes());
                Map<String, Object> rowCountDiff = diffRowCount(leftMeta, rightMeta);
                Map<String, Object> storageBytesDiff = diffStorageBytes(leftMeta, rightMeta);
                Map<String, Object> ddlDiff = diffTableDdl(leftMeta.getDdl(), rightMeta.getDdl());

                boolean columnsIdentical = Boolean.TRUE.equals(columnDiff.get("identical"));
                boolean indexesIdentical = Boolean.TRUE.equals(indexDiff.get("identical"));
                boolean identical = columnsIdentical && indexesIdentical;

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("tableName", firstNonBlankString(
                        leftMeta.getPhysicalResourceName(), rightMeta.getPhysicalResourceName(), tableName));
                out.put("identical", Boolean.valueOf(identical));
                out.put("left", tableDiffSideSummary(leftMeta, leftEnv, leftVariant));
                out.put("right", tableDiffSideSummary(rightMeta, rightEnv, rightVariant));
                out.put("columnDiff", columnDiff);
                out.put("indexDiff", indexDiff);
                out.put("rowCountDiff", rowCountDiff);
                out.put("storageBytesDiff", storageBytesDiff);
                out.put("ddlDiff", ddlDiff);
                return out;
            }
        });
    }

    /**
     * 3) 一站式数据库巡检（infra_resources.database-inspect）：
     * 返回库状态与面板摘要、经 McpCredentialPolicy 裁剪的托管连接以及归属该库的分页表清单。
     */
    private Object invokeDatabaseInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String dbNameArg = trimToNullText(str(args, "databaseName"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final String keyword = trimToNullText(str(args, "keyword"));
        final int pageNum = boundedIntArg(args, "pageNum", 1, 1, 10000);
        final int pageSize = boundedIntArg(args, "pageSize", 20, 1, 100);
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceScope(principal);

        if (resourceKey == null && dbNameArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey 或 databaseName");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            try {
                Object resolution = resolveResourceByName(
                        dbNameArg, InfrastructureResourceType.DATABASE, envFilter, null, scope);
                if (resolution instanceof Map) {
                    return resolution;
                }
                resolvedKey = String.valueOf(resolution);
            } catch (McpException notFoundInDb) {
                Object schemaResolution = resolveResourceByName(
                        dbNameArg, InfrastructureResourceType.SCHEMA, envFilter, null, scope);
                if (schemaResolution instanceof Map) {
                    return schemaResolution;
                }
                resolvedKey = String.valueOf(schemaResolution);
            }
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = resourceLocatorService.detail(finalKey, scope);
                String resolvedDbName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName() : dbNameArg;
                InfrastructureProductType productEnum = detail != null && detail.getResource() != null
                        ? detail.getResource().getProductType() : null;
                String resourceTypeName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceType() != null
                        ? detail.getResource().getResourceType().name() : "DATABASE";
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），仅返回目录与表清单");
                }

                Map<String, Object> panelSummary = extractFlatPanelSummary(panel);
                String status = firstStringFromMap(panelSummary, "状态", "健康状态", "运行状态", "status", "health");
                if (status == null) {
                    status = panel != null ? "AVAILABLE" : "CATALOG_ONLY";
                }

                // 分页查询归属该数据库的表清单
                InfrastructureResourceQuery tableQuery = new InfrastructureResourceQuery();
                tableQuery.setResourceTypes(Collections.singletonList(InfrastructureResourceType.TABLE));
                if (resolvedDbName != null) {
                    tableQuery.setParentPath(resolvedDbName);
                }
                if (envFilter != null) {
                    tableQuery.setEnvironments(Collections.singletonList(envFilter));
                }
                if (productEnum != null) {
                    tableQuery.setProductTypes(Collections.singletonList(productEnum));
                }
                if (keyword != null) {
                    tableQuery.setKeyword(keyword);
                }
                tableQuery.setPageNum(pageNum);
                tableQuery.setPageSize(pageSize);

                PageResult<InfrastructureResourceGroupVO> tablePage =
                        resourceLocatorService.search(tableQuery, scope);
                List<Map<String, Object>> tables = new ArrayList<Map<String, Object>>();
                long tableTotal = 0L;
                if (tablePage != null) {
                    tableTotal = tablePage.getTotal();
                    if (tablePage.getRecords() != null) {
                        for (InfrastructureResourceGroupVO item : tablePage.getRecords()) {
                            if (item == null) {
                                continue;
                            }
                            Map<String, Object> row = new LinkedHashMap<String, Object>();
                            row.put("resourceKey", item.getResourceKey());
                            row.put("tableName", item.getResourceName());
                            row.put("logicalResourceName", item.getLogicalResourceName());
                            row.put("productType", item.getProductType() == null ? null : item.getProductType().name());
                            row.put("parentPaths", item.getParentPaths());
                            row.put("environments", item.getEnvironments());
                            row.put("structureStatus", item.getStructureStatus() == null
                                    ? null : item.getStructureStatus().name());
                            row.put("instanceCount", Integer.valueOf(item.getInstanceCount()));
                            row.put("physicalResourceCount", Integer.valueOf(item.getPhysicalResourceCount()));
                            tables.add(row);
                        }
                    }
                }
                boolean hasMore = ((long) pageNum * (long) pageSize) < tableTotal;

                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("resourceKey", finalKey);
                out.put("databaseName", resolvedDbName);
                out.put("resourceType", resourceTypeName);
                out.put("productType", productEnum == null ? null : productEnum.name());
                out.put("environment", resolvedEnv);
                out.put("status", status);
                out.put("panelSummary", panelSummary);
                out.put("panelSource", panel == null ? null : panel.getPanelKind());
                out.put("hosting", safeHostingSummary(detail, envFilter));
                out.put("connections", safeRelatedConnections(principal, detail, "database-inspect"));
                out.put("tables", tables);
                out.put("tableTotal", Long.valueOf(tableTotal));
                out.put("pageNum", Integer.valueOf(pageNum));
                out.put("pageSize", Integer.valueOf(pageSize));
                out.put("hasMore", Boolean.valueOf(hasMore));
                if (!notes.isEmpty()) {
                    out.put("notes", notes);
                }
                return out;
            }
        });
    }

    /**
     * 4) 一站式索引 / 向量集合诊断（infra_resources.index-inspect）：
     * 同时兼容 Elasticsearch INDEX（健康、分片、文档数、存储字节、settings、mapping 字段摘要、别名）
     * 与 Milvus COLLECTION（loadState、entityCount、vectorDimension、metricType、indexType、schema、分区）。
     */
    private Object invokeIndexInspect(final McpPrincipal principal, Map<String, Object> args) {
        String resourceKey = trimToNullText(str(args, "resourceKey"));
        final String indexNameArg = trimToNullText(str(args, "indexName"));
        final String collectionNameArg = trimToNullText(str(args, "collectionName"));
        final String envFilter = trimToNullText(str(args, "environment"));
        final boolean refresh = bool(args, "refresh", false);
        final InfrastructureAccessScope scope = resourceScope(principal);

        if (resourceKey == null && indexNameArg == null && collectionNameArg == null) {
            throw McpException.invalidParams("请至少提供 resourceKey、indexName 或 collectionName");
        }
        String resolvedKey = resourceKey;
        if (resolvedKey == null) {
            if (collectionNameArg != null && indexNameArg == null) {
                Object resolution = resolveResourceByName(
                        collectionNameArg, InfrastructureResourceType.COLLECTION, envFilter, null, scope);
                if (resolution instanceof Map) {
                    return resolution;
                }
                resolvedKey = String.valueOf(resolution);
            } else {
                String lookupName = indexNameArg != null ? indexNameArg : collectionNameArg;
                try {
                    Object resolution = resolveResourceByName(
                            lookupName, InfrastructureResourceType.INDEX, envFilter, null, scope);
                    if (resolution instanceof Map) {
                        return resolution;
                    }
                    resolvedKey = String.valueOf(resolution);
                } catch (McpException notFoundIndex) {
                    Object resolution = resolveResourceByName(
                            lookupName, InfrastructureResourceType.COLLECTION, envFilter, null, scope);
                    if (resolution instanceof Map) {
                        return resolution;
                    }
                    resolvedKey = String.valueOf(resolution);
                }
            }
        }
        final String finalKey = resolvedKey;
        return translateCatalogException(finalKey, new java.util.function.Supplier<Object>() {
            @Override
            public Object get() {
                InfrastructureResourceDetailVO detail = resourceLocatorService.detail(finalKey, scope);
                InfrastructureResourceType rType = detail != null && detail.getResource() != null
                        ? detail.getResource().getResourceType() : null;
                InfrastructureProductType pType = detail != null && detail.getResource() != null
                        ? detail.getResource().getProductType() : null;
                String resolvedName = detail != null && detail.getResource() != null
                        && detail.getResource().getResourceName() != null
                        ? detail.getResource().getResourceName()
                        : firstNonBlankString(collectionNameArg, indexNameArg);
                String resolvedEnv = envFilter != null ? envFilter : firstEnvironmentOf(detail);

                List<String> notes = new ArrayList<String>();
                io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel = null;
                try {
                    Object panelObj = detailPanelsCached(principal, finalKey, envFilter, refresh);
                    if (panelObj instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) {
                        panel = (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO) panelObj;
                    }
                } catch (RuntimeException ex) {
                    notes.add("实时面板暂不可用（" + ex.getClass().getSimpleName() + "），已尝试元信息补全");
                }

                boolean isMilvus = rType == InfrastructureResourceType.COLLECTION
                        || pType == InfrastructureProductType.MILVUS
                        || (panel != null && "MILVUS_COLLECTION".equalsIgnoreCase(panel.getPanelKind()));

                if (isMilvus) {
                    return buildMilvusCollectionInspect(
                            principal, detail, panel, finalKey, resolvedName,
                            pType == null ? "MILVUS" : pType.name(), resolvedEnv, envFilter, notes);
                }
                return buildElasticsearchIndexInspect(
                        principal, scope, detail, panel, finalKey, resolvedName,
                        pType == null ? "ELASTICSEARCH" : pType.name(), resolvedEnv, envFilter, notes);
            }
        });
    }

    private Map<String, Object> buildElasticsearchIndexInspect(
            McpPrincipal principal, InfrastructureAccessScope scope,
            InfrastructureResourceDetailVO detail,
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            String finalKey, String indexName, String productType,
            String resolvedEnv, final String envFilter, List<String> notes) {
        String health = null;
        String status = null;
        Integer primaryShards = null;
        Integer replicaShards = null;
        Long docsCount = null;
        Long deletedDocs = null;
        String storeSize = null;
        Long storeBytes = null;
        String refreshInterval = null;
        Set<String> aliases = new LinkedHashSet<String>();
        Map<String, Object> shardsSummary = new LinkedHashMap<String, Object>();

        if (panel != null && panel.getSections() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
                if (section == null) {
                    continue;
                }
                if (section.getEntries() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                            : section.getEntries()) {
                        if (entry == null || entry.getLabel() == null) {
                            continue;
                        }
                        String lbl = entry.getLabel().trim();
                        String val = trimToNullText(entry.getValue());
                        if (val == null) {
                            continue;
                        }
                        if (health == null && ("健康".equals(lbl) || "健康状态".equals(lbl) || "health".equalsIgnoreCase(lbl))) {
                            health = val;
                        } else if (status == null && ("状态".equals(lbl) || "索引状态".equals(lbl) || "status".equalsIgnoreCase(lbl))) {
                            status = val;
                        } else if (primaryShards == null && ("主分片".equals(lbl) || "主分片数".equals(lbl))) {
                            primaryShards = parseFirstInteger(val);
                        } else if (replicaShards == null && ("副本分片".equals(lbl) || "副本数".equals(lbl) || "副本分片数".equals(lbl))) {
                            replicaShards = parseFirstInteger(val);
                        } else if (docsCount == null && ("文档数".equals(lbl) || "总文档数".equals(lbl))) {
                            docsCount = parseCountLong(val);
                        } else if (deletedDocs == null && ("已删除文档".equals(lbl) || "删除文档数".equals(lbl))) {
                            deletedDocs = parseCountLong(val);
                        } else if (storeSize == null && ("存储".equals(lbl) || "存储大小".equals(lbl) || "占用空间".equals(lbl))) {
                            storeSize = val;
                            storeBytes = parseHumanBytes(val);
                        } else if (refreshInterval == null && ("刷新间隔".equals(lbl) || "refresh_interval".equalsIgnoreCase(lbl))) {
                            refreshInterval = val;
                        }
                    }
                }
                String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                if ("aliases".equals(secKey) && section.getRows() != null) {
                    for (List<String> row : section.getRows()) {
                        if (row != null && !row.isEmpty() && trimToNullText(row.get(0)) != null) {
                            aliases.add(row.get(0).trim());
                        }
                    }
                } else if ("shards".equals(secKey) && section.getRows() != null) {
                    int total = 0;
                    int started = 0;
                    int unassigned = 0;
                    List<String> cols = section.getColumns();
                    for (List<String> row : section.getRows()) {
                        if (row == null || row.isEmpty()) {
                            continue;
                        }
                        total++;
                        for (int i = 0; i < row.size(); i++) {
                            String col = cols != null && i < cols.size() ? cols.get(i) : "";
                            String cell = row.get(i);
                            if (cell != null && (col.contains("状态") || col.toLowerCase(Locale.ROOT).contains("state"))) {
                                if ("STARTED".equalsIgnoreCase(cell.trim())) {
                                    started++;
                                } else if ("UNASSIGNED".equalsIgnoreCase(cell.trim())) {
                                    unassigned++;
                                }
                            }
                        }
                    }
                    shardsSummary.put("totalShards", Integer.valueOf(total));
                    shardsSummary.put("startedShards", Integer.valueOf(started));
                    shardsSummary.put("unassignedShards", Integer.valueOf(unassigned));
                }
            }
        }

        // 解析 indexMapping JSON（settings + mappings.properties + aliases）
        Map<String, Object> settings = new LinkedHashMap<String, Object>();
        List<Map<String, Object>> mappingFields = new ArrayList<Map<String, Object>>();
        boolean mappingTruncated = false;
        try {
            final String normalizedEnv = envFilter == null ? "" : envFilter.toLowerCase(Locale.ROOT);
            String cacheKind = normalizedEnv.isEmpty() ? "INDEX_MAPPING" : "INDEX_MAPPING|env=" + normalizedEnv;
            Object rawDef = definitionCached(principal, cacheKind, finalKey,
                    new java.util.function.Supplier<Object>() {
                        @Override
                        public Object get() {
                            if (normalizedEnv.isEmpty()) {
                                return resourceLocatorService.indexMapping(finalKey, scope);
                            }
                            return resourceLocatorService.indexMapping(finalKey, envFilter, scope);
                        }
                    });
            if (rawDef instanceof io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) {
                String defText = ((io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO) rawDef)
                        .getDefinitionText();
                if (defText != null && defText.trim().startsWith("{")) {
                    com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(defText);
                    if (root != null && root.isObject()) {
                        // ES 原始响应可能是 { "<indexName>": { mappings: ..., settings: ..., aliases: ... } }
                        com.fasterxml.jackson.databind.JsonNode container = root;
                        if (!root.has("mappings") && !root.has("settings") && !root.has("properties")
                                && root.size() == 1) {
                            com.fasterxml.jackson.databind.JsonNode first = root.elements().next();
                            if (first != null && first.isObject()) {
                                container = first;
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode settingsNode = container.get("settings");
                        if (settingsNode != null && settingsNode.isObject()) {
                            com.fasterxml.jackson.databind.JsonNode idxSettings =
                                    settingsNode.has("index") && settingsNode.get("index").isObject()
                                            ? settingsNode.get("index") : settingsNode;
                            copyJsonScalar(idxSettings, "number_of_shards", settings);
                            copyJsonScalar(idxSettings, "number_of_replicas", settings);
                            copyJsonScalar(idxSettings, "refresh_interval", settings);
                            copyJsonScalar(idxSettings, "creation_date", settings);
                            copyJsonScalar(idxSettings, "provided_name", settings);
                            if (primaryShards == null && settings.get("number_of_shards") != null) {
                                primaryShards = parseFirstInteger(String.valueOf(settings.get("number_of_shards")));
                            }
                            if (replicaShards == null && settings.get("number_of_replicas") != null) {
                                replicaShards = parseFirstInteger(String.valueOf(settings.get("number_of_replicas")));
                            }
                            if (refreshInterval == null && settings.get("refresh_interval") != null) {
                                refreshInterval = String.valueOf(settings.get("refresh_interval"));
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode aliasesNode = container.get("aliases");
                        if (aliasesNode != null && aliasesNode.isObject()) {
                            java.util.Iterator<String> names = aliasesNode.fieldNames();
                            while (names.hasNext()) {
                                aliases.add(names.next());
                            }
                        }
                        com.fasterxml.jackson.databind.JsonNode propsNode = null;
                        if (container.has("mappings") && container.get("mappings").isObject()) {
                            propsNode = container.get("mappings").get("properties");
                        } else if (container.has("properties") && container.get("properties").isObject()) {
                            propsNode = container.get("properties");
                        }
                        if (propsNode != null && propsNode.isObject()) {
                            int[] totalSeen = new int[]{0};
                            collectEsMappingFields("", propsNode, 0, mappingFields, totalSeen);
                            mappingTruncated = totalSeen[0] > mappingFields.size();
                        }
                    }
                }
            }
        } catch (Exception ex) {
            notes.add("index-mapping 详情暂不可用（" + ex.getClass().getSimpleName() + "）");
        }

        if (refreshInterval != null && !settings.containsKey("refresh_interval")) {
            settings.put("refresh_interval", refreshInterval);
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", finalKey);
        out.put("kind", "ELASTICSEARCH_INDEX");
        out.put("indexName", indexName);
        out.put("productType", productType);
        out.put("environment", resolvedEnv);
        out.put("health", health);
        out.put("status", status);
        out.put("primaryShards", primaryShards);
        out.put("replicaShards", replicaShards);
        out.put("docsCount", docsCount);
        if (deletedDocs != null) {
            out.put("deletedDocs", deletedDocs);
        }
        out.put("storeSize", storeSize);
        out.put("storeBytes", storeBytes);
        out.put("settings", settings);
        out.put("mappingFieldCount", Integer.valueOf(mappingFields.size()));
        out.put("mappingFields", mappingFields);
        out.put("mappingTruncated", Boolean.valueOf(mappingTruncated));
        out.put("aliases", new ArrayList<String>(aliases));
        if (!shardsSummary.isEmpty()) {
            out.put("shards", shardsSummary);
        }
        out.put("hosting", safeHostingSummary(detail, envFilter));
        out.put("connections", safeRelatedConnections(principal, detail, "index-inspect"));
        out.put("panelSource", panel == null ? null : panel.getPanelKind());
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    private Map<String, Object> buildMilvusCollectionInspect(
            McpPrincipal principal,
            InfrastructureResourceDetailVO detail,
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel,
            String finalKey, String collectionName, String productType,
            String resolvedEnv, String envFilter, List<String> notes) {
        String loadState = null;
        Long entityCount = null;
        Integer vectorDimension = null;
        String metricType = null;
        String indexType = null;
        Integer partitionCount = null;
        Integer shardsNum = null;
        String consistencyLevel = null;
        Set<String> partitions = new LinkedHashSet<String>();
        List<Map<String, Object>> schemaFields = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> indexes = new ArrayList<Map<String, Object>>();

        if (panel != null && panel.getSections() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
                if (section == null) {
                    continue;
                }
                if (section.getEntries() != null) {
                    for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry
                            : section.getEntries()) {
                        if (entry == null || entry.getLabel() == null) {
                            continue;
                        }
                        String lbl = entry.getLabel().trim();
                        String lower = lbl.toLowerCase(Locale.ROOT);
                        String val = trimToNullText(entry.getValue());
                        if (val == null) {
                            continue;
                        }
                        if (loadState == null && ("加载状态".equals(lbl) || "状态".equals(lbl) || lower.contains("load"))) {
                            loadState = val;
                        } else if (entityCount == null && ("行数".equals(lbl) || "实体数".equals(lbl)
                                || "向量数".equals(lbl) || lower.contains("entity") || lower.contains("row"))) {
                            entityCount = parseCountLong(val);
                        } else if (vectorDimension == null && ("向量维度".equals(lbl) || "维度".equals(lbl)
                                || lower.contains("dim"))) {
                            vectorDimension = parseFirstInteger(val);
                        } else if (indexType == null && ("向量索引".equals(lbl) || "索引类型".equals(lbl)
                                || lower.contains("index_type") || lower.contains("indextype"))) {
                            indexType = val;
                        } else if (metricType == null && ("度量类型".equals(lbl) || "距离度量".equals(lbl)
                                || lower.contains("metric"))) {
                            metricType = val;
                        } else if (partitionCount == null && ("分区数".equals(lbl) || lower.contains("partition_count"))) {
                            partitionCount = parseFirstInteger(val);
                        } else if ("分区列表".equals(lbl) || "分区".equals(lbl)) {
                            parseCommaTokens(val, partitions);
                        } else if (shardsNum == null && ("分片数".equals(lbl) || lower.contains("shard"))) {
                            shardsNum = parseFirstInteger(val);
                        } else if (consistencyLevel == null && ("一致性级别".equals(lbl) || lower.contains("consistency"))) {
                            consistencyLevel = val;
                        }
                    }
                }
                String secKey = section.getKey() == null ? "" : section.getKey().toLowerCase(Locale.ROOT);
                List<String> cols = section.getColumns();
                if (section.getRows() != null && !section.getRows().isEmpty()) {
                    if ("schema".equals(secKey) || "fields".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row == null || row.isEmpty()) {
                                continue;
                            }
                            Map<String, Object> field = new LinkedHashMap<String, Object>();
                            field.put("name", row.get(0));
                            for (int i = 0; i < row.size(); i++) {
                                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                                String cell = trimToNullText(row.get(i));
                                if (cell == null) {
                                    continue;
                                }
                                String lc = col.toLowerCase(Locale.ROOT);
                                if (col.contains("类型") || lc.contains("type")) {
                                    field.put("dataType", cell);
                                } else if (col.contains("维度") || lc.contains("dim")) {
                                    Integer dim = parseFirstInteger(cell);
                                    if (dim != null) {
                                        field.put("dimension", dim);
                                        if (vectorDimension == null) {
                                            vectorDimension = dim;
                                        }
                                    }
                                } else if (col.contains("主键") || lc.contains("primary")) {
                                    field.put("primaryKey", Boolean.valueOf(
                                            "true".equalsIgnoreCase(cell) || "是".equals(cell) || "PK".equalsIgnoreCase(cell)));
                                } else if (col.contains("描述") || lc.contains("desc")) {
                                    field.put("description", cell);
                                }
                            }
                            schemaFields.add(field);
                        }
                    } else if ("indexes".equals(secKey) || "index".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row == null || row.isEmpty()) {
                                continue;
                            }
                            Map<String, Object> idx = new LinkedHashMap<String, Object>();
                            for (int i = 0; i < row.size(); i++) {
                                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                                String cell = trimToNullText(row.get(i));
                                if (cell == null) {
                                    continue;
                                }
                                String lc = col.toLowerCase(Locale.ROOT);
                                if (col.contains("索引名") || lc.equals("name")) {
                                    idx.put("indexName", cell);
                                } else if (col.contains("字段") || lc.contains("field")) {
                                    idx.put("fieldName", cell);
                                } else if (col.contains("索引类型") || lc.contains("index_type") || lc.contains("indextype")) {
                                    idx.put("indexType", cell);
                                    if (indexType == null) {
                                        indexType = cell;
                                    }
                                } else if (col.contains("度量") || lc.contains("metric")) {
                                    idx.put("metricType", cell);
                                    if (metricType == null) {
                                        metricType = cell;
                                    }
                                } else if (col.contains("参数") || lc.contains("param")) {
                                    idx.put("params", cell);
                                }
                            }
                            if (!idx.isEmpty()) {
                                indexes.add(idx);
                            }
                        }
                    } else if ("partitions".equals(secKey)) {
                        for (List<String> row : section.getRows()) {
                            if (row != null && !row.isEmpty() && trimToNullText(row.get(0)) != null) {
                                partitions.add(row.get(0).trim());
                            }
                        }
                    }
                }
            }
        }

        // 目录 safeAttributes 兜底
        if (detail != null && detail.getLocations() != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO loc : detail.getLocations()) {
                if (loc == null || loc.getSafeAttributes() == null) {
                    continue;
                }
                if (envFilter != null && (loc.getEnvironment() == null
                        || !envFilter.equalsIgnoreCase(loc.getEnvironment().trim()))) {
                    continue;
                }
                Map<String, String> attrs = loc.getSafeAttributes();
                if (loadState == null) {
                    loadState = firstNonBlankString(attrs.get("loadState"), attrs.get("status"));
                }
                if (entityCount == null) {
                    entityCount = parseCountLong(firstNonBlankString(attrs.get("entityCount"), attrs.get("rowCount")));
                }
                if (vectorDimension == null) {
                    vectorDimension = parseFirstInteger(firstNonBlankString(attrs.get("vectorDimension"), attrs.get("dimension")));
                }
                if (metricType == null) {
                    metricType = firstNonBlankString(attrs.get("metricType"), attrs.get("metric_type"));
                }
                if (indexType == null) {
                    indexType = firstNonBlankString(attrs.get("indexType"), attrs.get("index_type"));
                }
                if (partitions.isEmpty() && attrs.get("partitions") != null) {
                    parseCommaTokens(attrs.get("partitions"), partitions);
                }
            }
        }
        if (partitionCount == null && !partitions.isEmpty()) {
            partitionCount = Integer.valueOf(partitions.size());
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("resourceKey", finalKey);
        out.put("kind", "MILVUS_COLLECTION");
        out.put("collectionName", collectionName);
        out.put("productType", productType);
        out.put("environment", resolvedEnv);
        out.put("loadState", loadState);
        out.put("entityCount", entityCount);
        out.put("vectorDimension", vectorDimension);
        out.put("metricType", metricType);
        out.put("indexType", indexType);
        out.put("schemaFields", schemaFields);
        if (!indexes.isEmpty()) {
            out.put("indexes", indexes);
        }
        out.put("partitionCount", partitionCount);
        out.put("partitions", new ArrayList<String>(partitions));
        if (shardsNum != null) {
            out.put("shardsNum", shardsNum);
        }
        if (consistencyLevel != null) {
            out.put("consistencyLevel", consistencyLevel);
        }
        out.put("hosting", safeHostingSummary(detail, envFilter));
        out.put("connections", safeRelatedConnections(principal, detail, "index-inspect"));
        out.put("panelSource", panel == null ? null : panel.getPanelKind());
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    /**
     * 5) 一站式连接逆向影响面分析（infra_connections.connection-impact）：
     * 按类型/环境聚合托管资源、返回定义 Nacos 配置坐标，并在严格 1,500ms 预算内脱敏反查引用该连接的
     * 业务 Nacos DataId（绝不越权、绝不泄露隐藏端点或明文密码）。
     */
    private Object invokeConnectionImpact(McpPrincipal principal, Map<String, Object> args) {
        String connectionId = requireText(args, "connectionId");
        boolean includeConfigRefs = bool(args, "includeConfigRefs", true);
        int limit = boundedIntArg(args, "limit", 50, 1, 200);

        InfrastructureConnectionVO rawConn = findConnectionRow(principal, connectionId);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        InfrastructureConnectionVO redactedConn =
                policy.applyTo(rawConn, "infra_connections", "connection-impact");

        // Part A: 托管资源分布 + 定义配置坐标
        boolean relationAvailable = false;
        boolean resourcesAccessible = principal.hasPermission(RESOURCE_VIEW);
        int resourcesTotal = 0;
        boolean resourcesTruncated = false;
        List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> relatedResources = null;
        List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> definingConfigs = null;
        List<String> notes = new ArrayList<String>();

        if (relationService != null) {
            try {
                if (resourcesAccessible) {
                    io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO pageVo =
                            relationService.relatedResourcesPage(connectionId, limit, true);
                    if (pageVo != null) {
                        relatedResources = pageVo.getRows();
                        resourcesTotal = pageVo.getTotal();
                        resourcesTruncated = pageVo.isTruncated();
                    }
                } else {
                    notes.add("当前 API-key 缺少 " + RESOURCE_VIEW + "，托管资源明细未返回");
                }
                definingConfigs = relationService.relatedConfigs(connectionId);
                relationAvailable = true;
            } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                if (io.github.dengmeiluan.infra.core.InfrastructureConnectionServiceImpl.isStoreFailure(biz)) {
                    throw McpException.internal("DATA_STORE_UNAVAILABLE 连接影响面依赖的快照存储暂不可用");
                }
                throw McpException.invalidParams("connectionId 不存在或已过期：" + connectionId);
            }
        } else {
            notes.add("关系反查服务未装配（relationService=null）");
        }

        Map<String, Integer> byProductType = new LinkedHashMap<String, Integer>();
        Map<String, Integer> byEnvironment = new LinkedHashMap<String, Integer>();
        List<Map<String, Object>> resourceItems = new ArrayList<Map<String, Object>>();
        if (relatedResources != null) {
            int count = 0;
            for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO r : relatedResources) {
                if (r == null) {
                    continue;
                }
                String pt = trimToNullText(r.getProductType());
                if (pt == null) {
                    pt = "UNKNOWN";
                }
                incrementCounter(byProductType, pt);
                if (r.getEnvironments() != null && !r.getEnvironments().isEmpty()) {
                    for (String env : r.getEnvironments()) {
                        if (trimToNullText(env) != null) {
                            incrementCounter(byEnvironment, env.trim());
                        }
                    }
                }
                if (count < limit) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("resourceKey", r.getResourceKey());
                    item.put("displayName", firstNonBlankString(r.getDisplayName(), r.getLogicalResourceName()));
                    item.put("productType", r.getProductType());
                    item.put("environments", r.getEnvironments());
                    item.put("locationCount", Integer.valueOf(r.getLocationCount()));
                    resourceItems.add(item);
                    count++;
                }
            }
        }

        Map<String, Object> hostedResources = new LinkedHashMap<String, Object>();
        hostedResources.put("accessible", Boolean.valueOf(relationAvailable && resourcesAccessible));
        hostedResources.put("total", Integer.valueOf(resourcesTotal));
        hostedResources.put("returned", Integer.valueOf(resourceItems.size()));
        hostedResources.put("truncated", Boolean.valueOf(resourcesTruncated));
        hostedResources.put("byProductType", byProductType);
        hostedResources.put("byEnvironment", byEnvironment);
        hostedResources.put("items", resourceItems);

        // Part B: 1,500ms 有界脱敏业务 Nacos DataId 引用反查
        Map<String, Object> businessConfigRefs;
        if (!includeConfigRefs) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "SKIPPED");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else if (configCenterService == null) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "CONFIG_CENTER_NOT_ENABLED");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else if (!principal.hasPermission(CONFIG_CENTER_VIEW)) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "PERMISSION_DENIED");
            businessConfigRefs.put("hint", "需要 " + CONFIG_CENTER_VIEW + " 权限才可反查业务 Nacos 配置引用");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else {
            businessConfigRefs = scanBusinessConfigRefsBounded(
                    principal, rawConn, redactedConn, definingConfigs, Math.min(limit, 50));
        }

        boolean isProd = McpProductionGuard.isProduction(redactedConn.getEnvironment());
        Map<String, Object> connSummary = new LinkedHashMap<String, Object>();
        connSummary.put("connectionId", redactedConn.getConnectionId());
        connSummary.put("displayName", redactedConn.getDisplayName());
        connSummary.put("productType", redactedConn.getProductType());
        connSummary.put("environment", redactedConn.getEnvironment());
        connSummary.put("endpointSummary", redactedConn.getEndpointSummary());
        connSummary.put("healthState", redactedConn.getHealthState());
        connSummary.put("connectivityStatus", redactedConn.getConnectivityStatus());
        connSummary.put("readOnly", Boolean.valueOf(isProd || "READ_ONLY".equalsIgnoreCase(redactedConn.getAccessMode())));

        int refCount = businessConfigRefs.get("matchedCount") instanceof Number
                ? ((Number) businessConfigRefs.get("matchedCount")).intValue() : 0;
        String impactLevel;
        if (isProd && (resourcesTotal > 0 || refCount > 0)) {
            impactLevel = "HIGH";
        } else if (isProd || resourcesTotal >= 10 || refCount >= 5) {
            impactLevel = "HIGH";
        } else if (resourcesTotal > 0 || refCount > 0) {
            impactLevel = "MEDIUM";
        } else if (!relationAvailable) {
            impactLevel = "UNKNOWN";
        } else {
            impactLevel = "LOW";
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("connectionId", connectionId);
        out.put("connection", connSummary);
        out.put("credentialScope", policy.getCredentialScope().wireName());
        out.put("relationAvailable", Boolean.valueOf(relationAvailable));
        out.put("impactLevel", impactLevel);
        out.put("hostedResources", hostedResources);
        out.put("definingConfigs", definingConfigs == null ? Collections.<Object>emptyList() : definingConfigs);
        out.put("businessConfigRefs", businessConfigRefs);
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    /**
     * 6) 跨命名空间配置漂移扫描（infra_config_center.namespace-drift）：
     * 并行拉取左右命名空间目录，基于存在性与 MD5 对比输出 onlyInLeft / onlyInRight / contentChanged /
     * identicalCount / truncated，严格只读且零明文凭据。
     */
    private Object invokeNamespaceDrift(McpPrincipal principal, Map<String, Object> args) {
        final String leftNs = requireText(args, "leftNamespaceId");
        final String rightNs = requireText(args, "rightNamespaceId");
        requireConfigNamespaceAllowed(principal, leftNs);
        requireConfigNamespaceAllowed(principal, rightNs);
        if (leftNs.equals(rightNs)) {
            throw McpException.invalidParams("leftNamespaceId 与 rightNamespaceId 不能相同");
        }
        final String group = trimToNullText(str(args, "group"));
        final String keyword = trimToNullText(str(args, "keyword"));
        final int limit = boundedIntArg(args, "limit", NAMESPACE_DRIFT_DEFAULT_LIMIT, 1, NAMESPACE_DRIFT_MAX_LIMIT);

        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
        McpTaskStore.reportProgress("listing_namespaces", 0, 2, null, null);
        final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();

        java.util.concurrent.Callable<ConfigCatalog> leftTask = new java.util.concurrent.Callable<ConfigCatalog>() {
            @Override
            public ConfigCatalog call() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                try {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                    return listConfigCatalogFiltered(leftNs, group, keyword);
                } finally {
                    s.close();
                }
            }
        };
        java.util.concurrent.Callable<ConfigCatalog> rightTask = new java.util.concurrent.Callable<ConfigCatalog>() {
            @Override
            public ConfigCatalog call() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                try {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                    return listConfigCatalogFiltered(rightNs, group, keyword);
                } finally {
                    s.close();
                }
            }
        };

        List<ConfigCatalog> catalogs = runParallelPair(leftTask, rightTask);
        ConfigCatalog leftCatalog = catalogs.get(0);
        ConfigCatalog rightCatalog = catalogs.get(1);
        McpTaskStore.reportProgress("comparing_md5", 2, 2, null, null);

        Map<String, InfrastructureConfigEntryVO> leftMap = indexConfigCatalog(leftCatalog);
        Map<String, InfrastructureConfigEntryVO> rightMap = indexConfigCatalog(rightCatalog);

        Set<String> allKeys = new LinkedHashSet<String>();
        allKeys.addAll(leftMap.keySet());
        allKeys.addAll(rightMap.keySet());
        List<String> sortedKeys = new ArrayList<String>(allKeys);
        Collections.sort(sortedKeys);

        List<Map<String, Object>> onlyInLeftAll = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> onlyInRightAll = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> contentChangedAll = new ArrayList<Map<String, Object>>();
        int identicalCount = 0;
        int md5UnknownCount = 0;

        for (String key : sortedKeys) {
            InfrastructureConfigEntryVO l = leftMap.get(key);
            InfrastructureConfigEntryVO r = rightMap.get(key);
            if (l != null && r == null) {
                onlyInLeftAll.add(driftSideEntry(l));
            } else if (l == null && r != null) {
                onlyInRightAll.add(driftSideEntry(r));
            } else if (l != null && r != null) {
                String lMd5 = trimToNullText(l.getMd5());
                String rMd5 = trimToNullText(r.getMd5());
                if (lMd5 != null && rMd5 != null) {
                    if (lMd5.equalsIgnoreCase(rMd5)) {
                        identicalCount++;
                    } else {
                        contentChangedAll.add(driftChangedEntry(l, r, "MD5"));
                    }
                } else if (l.getSizeBytes() != null && r.getSizeBytes() != null
                        && !l.getSizeBytes().equals(r.getSizeBytes())) {
                    contentChangedAll.add(driftChangedEntry(l, r, "SIZE_BYTES"));
                } else {
                    md5UnknownCount++;
                }
            }
        }

        List<Map<String, Object>> onlyInLeft = capList(onlyInLeftAll, limit);
        List<Map<String, Object>> onlyInRight = capList(onlyInRightAll, limit);
        List<Map<String, Object>> contentChanged = capList(contentChangedAll, limit);

        boolean truncated = !leftCatalog.complete || !rightCatalog.complete
                || onlyInLeftAll.size() > limit
                || onlyInRightAll.size() > limit
                || contentChangedAll.size() > limit;

        StringBuilder hint = new StringBuilder();
        if (onlyInLeftAll.size() > limit || onlyInRightAll.size() > limit || contentChangedAll.size() > limit) {
            hint.append("各差异列表已按字典序截断至前 ").append(limit).append(" 条（计数为全量真值），可用 group/keyword 收窄范围。");
        }
        if (!leftCatalog.complete || !rightCatalog.complete) {
            hint.append("某侧目录超过分页护栏（").append(CONFIG_LIST_MAX_PAGES).append("×")
                    .append(CONFIG_LIST_PAGE_SIZE).append("），漂移结论仅对已拉回目录成立。");
        }
        if (md5UnknownCount > 0) {
            hint.append("有 ").append(md5UnknownCount)
                    .append(" 份双侧同名配置未返回 MD5，未计入 identicalCount，可按需用 diff 逐份核对。");
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("leftNamespaceId", leftNs);
        out.put("rightNamespaceId", rightNs);
        if (group != null) {
            out.put("group", group);
        }
        if (keyword != null) {
            out.put("keyword", keyword);
        }
        out.put("limit", Integer.valueOf(limit));
        out.put("leftTotal", Integer.valueOf(leftMap.size()));
        out.put("rightTotal", Integer.valueOf(rightMap.size()));
        out.put("onlyInLeftCount", Integer.valueOf(onlyInLeftAll.size()));
        out.put("onlyInRightCount", Integer.valueOf(onlyInRightAll.size()));
        out.put("contentChangedCount", Integer.valueOf(contentChangedAll.size()));
        out.put("identicalCount", Integer.valueOf(identicalCount));
        out.put("md5UnknownCount", Integer.valueOf(md5UnknownCount));
        out.put("onlyInLeft", onlyInLeft);
        out.put("onlyInRight", onlyInRight);
        out.put("contentChanged", contentChanged);
        out.put("drifted", Boolean.valueOf(
                !onlyInLeftAll.isEmpty() || !onlyInRightAll.isEmpty() || !contentChangedAll.isEmpty()));
        out.put("truncated", Boolean.valueOf(truncated));
        if (hint.length() > 0) {
            out.put("hint", hint.toString().trim());
        }
        return out;
    }

    // ───────────────────────── 新增动作私有辅助方法 ─────────────────────────

    private static String trimToNullText(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static int boundedIntArg(Map<String, Object> args, String key, int fallback, int min, int max) {
        int val = integer(args, key, fallback);
        if (val < min || val > max) {
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 超出范围 [" + min + ", " + max + "]，实际收到: " + val);
        }
        return val;
    }

    private static <T> List<T> runParallelPair(
            java.util.concurrent.Callable<T> leftTask,
            java.util.concurrent.Callable<T> rightTask) {
        java.util.concurrent.Future<T> leftFuture = MCP_FANOUT_EXECUTOR.submit(leftTask);
        java.util.concurrent.Future<T> rightFuture = MCP_FANOUT_EXECUTOR.submit(rightTask);
        long deadline = io.github.dengmeiluan.infra.core.InfrastructureCancelContext.deadlineMillis();
        try {
            long rem1 = Math.max(1L, deadline - System.currentTimeMillis());
            T leftVal = leftFuture.get(rem1, java.util.concurrent.TimeUnit.MILLISECONDS);
            long rem2 = Math.max(1L, deadline - System.currentTimeMillis());
            T rightVal = rightFuture.get(rem2, java.util.concurrent.TimeUnit.MILLISECONDS);
            List<T> pair = new ArrayList<T>(2);
            pair.add(leftVal);
            pair.add(rightVal);
            return pair;
        } catch (java.util.concurrent.ExecutionException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw McpException.internal("并行查询失败：" + (cause == null ? ex.getMessage() : cause.getMessage()));
        } catch (java.util.concurrent.TimeoutException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            throw new java.util.concurrent.CancellationException("并行查询超过取消上下文截止时间");
        } catch (InterruptedException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("并行查询被中断");
        } catch (RuntimeException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            throw ex;
        }
    }

    private static void parseCommaTokens(String text, Set<String> target) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        String[] parts = text.split("[,;、\\s]+");
        for (String p : parts) {
            String t = trimToNullText(p);
            if (t != null && !"—".equals(t) && !"-".equals(t)) {
                target.add(t);
            }
        }
    }

    private static void parseConsumerMembersTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            Set<String> onlineClients) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            boolean foundIp = false;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                String cell = row.get(i);
                if (col != null && (col.contains("地址") || col.contains("客户端") || col.contains("主机")
                        || lc.contains("ip") || lc.contains("host") || lc.contains("addr"))) {
                    int before = onlineClients.size();
                    parseClientIpsFromCell(cell, onlineClients);
                    if (onlineClients.size() > before) {
                        foundIp = true;
                    }
                }
            }
            if (!foundIp && row.size() == 1) {
                parseClientIpsFromCell(row.get(0), onlineClients);
            }
        }
    }

    private static void parseConsumerTopicsTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            Set<String> subscribedTopics) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            String topic = null;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                if (col != null && (col.contains("主题") || lc.contains("topic"))) {
                    topic = trimToNullText(row.get(i));
                    break;
                }
            }
            if (topic == null) {
                topic = trimToNullText(row.get(0));
            }
            if (topic != null && !"—".equals(topic) && !"-".equals(topic)) {
                subscribedTopics.add(topic);
            }
        }
    }

    private static void parsePartitionLagTable(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section,
            List<Map<String, Object>> partitionLags,
            Set<String> subscribedTopics,
            Set<String> onlineClients) {
        List<String> cols = section.getColumns();
        for (List<String> row : section.getRows()) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            String topic = null;
            String partition = null;
            Long brokerOffset = null;
            Long consumerOffset = null;
            Long lag = null;
            String clientIp = null;
            for (int i = 0; i < row.size(); i++) {
                String col = cols != null && i < cols.size() ? cols.get(i) : "";
                String lc = col == null ? "" : col.toLowerCase(Locale.ROOT);
                String cell = trimToNullText(row.get(i));
                if (cell == null) {
                    continue;
                }
                if (topic == null && (col.contains("主题") || lc.contains("topic"))) {
                    topic = cell;
                } else if (partition == null && (col.contains("分区") || col.contains("队列")
                        || lc.contains("partition") || lc.contains("queue"))) {
                    partition = cell;
                } else if (lag == null && (col.contains("堆积") || lc.contains("lag") || lc.contains("diff"))) {
                    lag = parseCountLong(cell);
                } else if (brokerOffset == null && (col.contains("最新") || col.contains("最大")
                        || lc.contains("broker") || lc.contains("end") || lc.contains("log"))) {
                    brokerOffset = parseCountLong(cell);
                } else if (consumerOffset == null && (col.contains("消费位点") || col.contains("提交")
                        || lc.contains("consumer") || lc.contains("current") || lc.contains("commit"))) {
                    consumerOffset = parseCountLong(cell);
                } else if (clientIp == null && (col.contains("客户端") || col.contains("地址")
                        || lc.contains("client") || lc.contains("ip") || lc.contains("host"))) {
                    clientIp = cell.startsWith("/") ? cell.substring(1).trim() : cell;
                }
            }
            if (topic != null) {
                subscribedTopics.add(topic);
            }
            if (clientIp != null) {
                parseClientIpsFromCell(clientIp, onlineClients);
            }
            if (topic != null || partition != null || lag != null) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                if (topic != null) {
                    item.put("topic", topic);
                }
                if (partition != null) {
                    item.put("partition", partition);
                }
                if (consumerOffset != null) {
                    item.put("consumerOffset", consumerOffset);
                }
                if (brokerOffset != null) {
                    item.put("brokerOffset", brokerOffset);
                }
                item.put("lag", lag);
                if (clientIp != null) {
                    item.put("clientIp", clientIp);
                }
                partitionLags.add(item);
            }
        }
    }

    private static void extractCloudMembersIps(Object rawMembers, Set<String> target) {
        if (!(rawMembers instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawMembers) {
            if (item instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) item;
                String ip = firstStringFromMap(m, "ClientIp", "clientIp", "ClientAddr", "clientAddr",
                        "ClientHost", "clientHost", "Host", "host", "Ip", "ip", "Address", "address");
                if (ip != null) {
                    addNormalizedClientIp(target, ip);
                }
            } else if (item != null) {
                addNormalizedClientIp(target, String.valueOf(item));
            }
        }
    }

    private static void extractCloudSubscribedTopics(Object rawTopics, Set<String> target) {
        if (!(rawTopics instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawTopics) {
            if (item instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) item;
                String topic = firstStringFromMap(m, "TopicName", "topicName", "Topic", "topic");
                if (topic != null) {
                    target.add(topic);
                }
            } else if (item != null) {
                String t = trimToNullText(String.valueOf(item));
                if (t != null) {
                    target.add(t);
                }
            }
        }
    }

    private static void extractCloudPartitionLags(
            Object rawList,
            List<Map<String, Object>> partitionLags,
            Set<String> subscribedTopics,
            Set<String> onlineClients) {
        if (!(rawList instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawList) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) item;
            String topic = firstStringFromMap(m, "TopicName", "topicName", "Topic", "topic");
            String partition = firstStringFromMap(m, "Partition", "partition", "QueueId", "queueId", "BrokerQueue");
            Long lag = firstLongFromMap(m, "ConsumerLag", "lag", "Lag", "Diff", "ReadyCount", "InflightCount");
            Long brokerOffset = firstLongFromMap(m, "BrokerOffset", "brokerOffset", "LogEndOffset", "MaxOffset");
            Long consumerOffset = firstLongFromMap(m, "ConsumerOffset", "consumerOffset", "CommittedOffset");
            String clientIp = firstStringFromMap(m, "ClientIp", "clientIp", "ClientHost", "Host");
            if (topic != null) {
                subscribedTopics.add(topic);
            }
            if (clientIp != null) {
                addNormalizedClientIp(onlineClients, clientIp);
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            if (topic != null) {
                row.put("topic", topic);
            }
            if (partition != null) {
                row.put("partition", partition);
            }
            if (consumerOffset != null) {
                row.put("consumerOffset", consumerOffset);
            }
            if (brokerOffset != null) {
                row.put("brokerOffset", brokerOffset);
            }
            row.put("lag", lag);
            if (clientIp != null) {
                row.put("clientIp", clientIp.startsWith("/") ? clientIp.substring(1).trim() : clientIp);
            }
            partitionLags.add(row);
        }
    }

    private static Map<String, Object> tableDiffSideSummary(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO meta,
            String requestedEnv, String requestedVariant) {
        Map<String, Object> side = new LinkedHashMap<String, Object>();
        side.put("environment", firstNonBlankString(meta.getEnvironment(), requestedEnv));
        if (requestedVariant != null) {
            side.put("structureVariantId", requestedVariant);
        }
        side.put("instanceName", meta.getInstanceName());
        side.put("parentPath", meta.getParentPath());
        side.put("tableComment", meta.getTableComment());
        side.put("columnCount", Integer.valueOf(meta.getColumns() == null ? 0 : meta.getColumns().size()));
        side.put("indexCount", Integer.valueOf(meta.getIndexes() == null ? 0 : meta.getIndexes().size()));
        side.put("estimatedRows", meta.getEstimatedRows());
        side.put("dataBytes", meta.getDataBytes());
        side.put("indexBytes", meta.getIndexBytes());
        side.put("totalBytes", meta.getTotalBytes());
        return side;
    }

    private static Map<String, Object> diffTableColumns(
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> leftCols,
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> rightCols) {
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> leftByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO>();
        if (leftCols != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c : leftCols) {
                if (c != null && c.getName() != null) {
                    leftByKey.put(c.getName().toLowerCase(Locale.ROOT), c);
                }
            }
        }
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> rightByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO>();
        if (rightCols != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c : rightCols) {
                if (c != null && c.getName() != null) {
                    rightByKey.put(c.getName().toLowerCase(Locale.ROOT), c);
                }
            }
        }
        List<Map<String, Object>> added = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> removed = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> changed = new ArrayList<Map<String, Object>>();

        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> entry : rightByKey.entrySet()) {
            if (!leftByKey.containsKey(entry.getKey())) {
                added.add(columnSummary(entry.getValue()));
            }
        }
        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO> entry : leftByKey.entrySet()) {
            io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO l = entry.getValue();
            io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO r = rightByKey.get(entry.getKey());
            if (r == null) {
                removed.add(columnSummary(l));
                continue;
            }
            List<Map<String, Object>> fieldChanges = new ArrayList<Map<String, Object>>();
            compareAttr(fieldChanges, "type", l.getType(), r.getType());
            compareAttr(fieldChanges, "length", l.getLength(), r.getLength());
            compareAttr(fieldChanges, "precision", l.getPrecision(), r.getPrecision());
            compareAttr(fieldChanges, "scale", l.getScale(), r.getScale());
            compareAttr(fieldChanges, "nullable", Boolean.valueOf(l.isNullable()), Boolean.valueOf(r.isNullable()));
            compareAttr(fieldChanges, "defaultValue", l.getDefaultValue(), r.getDefaultValue());
            compareAttr(fieldChanges, "primaryKeyPosition", l.getPrimaryKeyPosition(), r.getPrimaryKeyPosition());
            compareAttr(fieldChanges, "autoIncrement", Boolean.valueOf(l.isAutoIncrement()), Boolean.valueOf(r.isAutoIncrement()));
            compareAttr(fieldChanges, "generated", Boolean.valueOf(l.isGenerated()), Boolean.valueOf(r.isGenerated()));
            compareAttr(fieldChanges, "comment", l.getComment(), r.getComment());
            if (!fieldChanges.isEmpty()) {
                Map<String, Object> diff = new LinkedHashMap<String, Object>();
                diff.put("name", l.getName());
                diff.put("changes", fieldChanges);
                diff.put("left", columnSummary(l));
                diff.put("right", columnSummary(r));
                changed.add(diff);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("identical", Boolean.valueOf(added.isEmpty() && removed.isEmpty() && changed.isEmpty()));
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private static Map<String, Object> columnSummary(io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO c) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", c.getName());
        m.put("type", c.getType());
        if (c.getLength() != null) {
            m.put("length", c.getLength());
        }
        if (c.getPrecision() != null) {
            m.put("precision", c.getPrecision());
        }
        if (c.getScale() != null) {
            m.put("scale", c.getScale());
        }
        m.put("nullable", Boolean.valueOf(c.isNullable()));
        if (c.getDefaultValue() != null) {
            m.put("defaultValue", c.getDefaultValue());
        }
        if (c.getPrimaryKeyPosition() != null) {
            m.put("primaryKeyPosition", c.getPrimaryKeyPosition());
        }
        if (c.isAutoIncrement()) {
            m.put("autoIncrement", Boolean.TRUE);
        }
        if (c.getComment() != null) {
            m.put("comment", c.getComment());
        }
        return m;
    }

    private static Map<String, Object> diffTableIndexes(
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> leftIdxs,
            List<io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> rightIdxs) {
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> leftByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO>();
        if (leftIdxs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx : leftIdxs) {
                if (idx != null && idx.getName() != null) {
                    leftByKey.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        Map<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> rightByKey =
                new LinkedHashMap<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO>();
        if (rightIdxs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx : rightIdxs) {
                if (idx != null && idx.getName() != null) {
                    rightByKey.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        List<Map<String, Object>> added = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> removed = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> changed = new ArrayList<Map<String, Object>>();

        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> entry : rightByKey.entrySet()) {
            if (!leftByKey.containsKey(entry.getKey())) {
                added.add(indexSummary(entry.getValue()));
            }
        }
        for (Map.Entry<String, io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO> entry : leftByKey.entrySet()) {
            io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO l = entry.getValue();
            io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO r = rightByKey.get(entry.getKey());
            if (r == null) {
                removed.add(indexSummary(l));
                continue;
            }
            List<Map<String, Object>> fieldChanges = new ArrayList<Map<String, Object>>();
            compareAttr(fieldChanges, "primary", Boolean.valueOf(l.isPrimary()), Boolean.valueOf(r.isPrimary()));
            compareAttr(fieldChanges, "unique", Boolean.valueOf(l.isUnique()), Boolean.valueOf(r.isUnique()));
            compareAttr(fieldChanges, "columns", l.getColumns(), r.getColumns());
            compareAttr(fieldChanges, "prefixLengths", l.getPrefixLengths(), r.getPrefixLengths());
            if (!fieldChanges.isEmpty()) {
                Map<String, Object> diff = new LinkedHashMap<String, Object>();
                diff.put("name", l.getName());
                diff.put("changes", fieldChanges);
                diff.put("left", indexSummary(l));
                diff.put("right", indexSummary(r));
                changed.add(diff);
            }
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("identical", Boolean.valueOf(added.isEmpty() && removed.isEmpty() && changed.isEmpty()));
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private static Map<String, Object> indexSummary(io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO idx) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", idx.getName());
        m.put("primary", Boolean.valueOf(idx.isPrimary()));
        m.put("unique", Boolean.valueOf(idx.isUnique()));
        m.put("columns", idx.getColumns());
        if (idx.getPrefixLengths() != null && !idx.getPrefixLengths().isEmpty()) {
            m.put("prefixLengths", idx.getPrefixLengths());
        }
        return m;
    }

    private static void compareAttr(List<Map<String, Object>> changes, String field, Object left, Object right) {
        boolean eq;
        if (left == null && right == null) {
            eq = true;
        } else if (left instanceof String && right instanceof String) {
            eq = ((String) left).equalsIgnoreCase((String) right);
        } else {
            eq = left != null && left.equals(right);
        }
        if (!eq) {
            Map<String, Object> c = new LinkedHashMap<String, Object>();
            c.put("field", field);
            c.put("left", left);
            c.put("right", right);
            changes.add(c);
        }
    }

    private static Map<String, Object> diffRowCount(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO left,
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO right) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        Long l = left.getEstimatedRows();
        Long r = right.getEstimatedRows();
        out.put("leftEstimatedRows", l);
        out.put("rightEstimatedRows", r);
        out.put("delta", (l != null && r != null) ? Long.valueOf(r.longValue() - l.longValue()) : null);
        return out;
    }

    private static Map<String, Object> diffStorageBytes(
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO left,
            io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO right) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("leftDataBytes", left.getDataBytes());
        out.put("rightDataBytes", right.getDataBytes());
        out.put("dataBytesDelta", diffLong(left.getDataBytes(), right.getDataBytes()));
        out.put("leftIndexBytes", left.getIndexBytes());
        out.put("rightIndexBytes", right.getIndexBytes());
        out.put("indexBytesDelta", diffLong(left.getIndexBytes(), right.getIndexBytes()));
        out.put("leftTotalBytes", left.getTotalBytes());
        out.put("rightTotalBytes", right.getTotalBytes());
        out.put("totalBytesDelta", diffLong(left.getTotalBytes(), right.getTotalBytes()));
        return out;
    }

    private static Long diffLong(Long left, Long right) {
        return (left != null && right != null) ? Long.valueOf(right.longValue() - left.longValue()) : null;
    }

    /** 有界 DDL 逐行 Diff（支持 LCS 精准比对，大 DDL 自动降级线性比对，严格限制行数与字符数）。 */
    private static Map<String, Object> diffTableDdl(String leftDdl, String rightDdl) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (leftDdl == null && rightDdl == null) {
            out.put("available", Boolean.FALSE);
            out.put("identical", Boolean.TRUE);
            out.put("addedLineCount", Integer.valueOf(0));
            out.put("removedLineCount", Integer.valueOf(0));
            out.put("truncated", Boolean.FALSE);
            return out;
        }
        String normLeft = leftDdl == null ? "" : leftDdl.replace("\r\n", "\n").trim();
        String normRight = rightDdl == null ? "" : rightDdl.replace("\r\n", "\n").trim();
        out.put("available", Boolean.TRUE);
        if (normLeft.equals(normRight)) {
            out.put("identical", Boolean.TRUE);
            out.put("addedLineCount", Integer.valueOf(0));
            out.put("removedLineCount", Integer.valueOf(0));
            out.put("truncated", Boolean.FALSE);
            out.put("unified", "");
            return out;
        }

        String[] a = normLeft.isEmpty() ? new String[0] : normLeft.split("\n", -1);
        String[] b = normRight.isEmpty() ? new String[0] : normRight.split("\n", -1);
        List<String> diffLines = new ArrayList<String>();
        int addedCount = 0;
        int removedCount = 0;

        if (a.length <= MAX_DDL_LCS_SIDE_LINES && b.length <= MAX_DDL_LCS_SIDE_LINES) {
            int n = a.length;
            int m = b.length;
            int[][] dp = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    if (a[i].equals(b[j])) {
                        dp[i][j] = dp[i + 1][j + 1] + 1;
                    } else {
                        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                    }
                }
            }
            int i = 0;
            int j = 0;
            while (i < n || j < m) {
                if (i < n && j < m && a[i].equals(b[j])) {
                    i++;
                    j++;
                } else if (j < m && (i == n || dp[i][j + 1] >= dp[i + 1][j])) {
                    diffLines.add("+ " + b[j]);
                    addedCount++;
                    j++;
                } else {
                    diffLines.add("- " + a[i]);
                    removedCount++;
                    i++;
                }
            }
        } else {
            int maxLen = Math.max(a.length, b.length);
            for (int i = 0; i < maxLen; i++) {
                String la = i < a.length ? a[i] : null;
                String lb = i < b.length ? b[i] : null;
                if (la != null && la.equals(lb)) {
                    continue;
                }
                if (la != null) {
                    diffLines.add("- " + la);
                    removedCount++;
                }
                if (lb != null) {
                    diffLines.add("+ " + lb);
                    addedCount++;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        boolean truncated = false;
        int emitted = 0;
        for (String line : diffLines) {
            if (emitted >= MAX_DDL_DIFF_LINES || sb.length() + line.length() + 1 > MAX_DDL_DIFF_CHARS) {
                truncated = true;
                break;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            emitted++;
        }

        out.put("identical", Boolean.FALSE);
        out.put("addedLineCount", Integer.valueOf(addedCount));
        out.put("removedLineCount", Integer.valueOf(removedCount));
        out.put("truncated", Boolean.valueOf(truncated));
        out.put("unified", sb.toString());
        return out;
    }

    private static Map<String, Object> extractFlatPanelSummary(
            io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO panel) {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        if (panel == null || panel.getSections() == null) {
            return summary;
        }
        for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Section section : panel.getSections()) {
            if (section == null || section.getEntries() == null) {
                continue;
            }
            for (io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO.Entry entry : section.getEntries()) {
                if (entry == null || trimToNullText(entry.getLabel()) == null) {
                    continue;
                }
                String k = entry.getLabel().trim();
                if (!summary.containsKey(k)) {
                    summary.put(k, entry.getValue());
                }
            }
        }
        return summary;
    }

    private static void collectEsMappingFields(
            String prefix, com.fasterxml.jackson.databind.JsonNode propsNode, int depth,
            List<Map<String, Object>> out, int[] totalSeen) {
        if (propsNode == null || !propsNode.isObject() || depth > 3) {
            return;
        }
        java.util.Iterator<Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> it = propsNode.fields();
        while (it.hasNext()) {
            Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> e = it.next();
            String fieldName = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            com.fasterxml.jackson.databind.JsonNode def = e.getValue();
            if (def == null || !def.isObject()) {
                continue;
            }
            totalSeen[0]++;
            if (out.size() < MAX_MAPPING_FIELDS) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("field", fieldName);
                String type = def.has("type") && def.get("type").isValueNode()
                        ? def.get("type").asText()
                        : (def.has("properties") ? "object" : null);
                item.put("type", type);
                if (def.has("analyzer") && def.get("analyzer").isValueNode()) {
                    item.put("analyzer", def.get("analyzer").asText());
                }
                if (def.has("fields") && def.get("fields").isObject()) {
                    item.put("multiFieldsCount", Integer.valueOf(def.get("fields").size()));
                }
                out.add(item);
            }
            if (def.has("properties") && def.get("properties").isObject()) {
                collectEsMappingFields(fieldName, def.get("properties"), depth + 1, out, totalSeen);
            }
        }
    }

    private static Long parseHumanBytes(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String cleaned = text.trim().replace(",", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([0-9]+(?:\\.[0-9]+)?)\\s*(tb|tib|gb|gib|mb|mib|kb|kib|b)?",
                        java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(cleaned);
        if (!m.find()) {
            return null;
        }
        try {
            double num = Double.parseDouble(m.group(1));
            String unit = m.group(2) == null ? "b" : m.group(2).toLowerCase(Locale.ROOT);
            double mult = 1.0;
            if (unit.startsWith("k")) {
                mult = 1024.0;
            } else if (unit.startsWith("m")) {
                mult = 1024.0 * 1024.0;
            } else if (unit.startsWith("g")) {
                mult = 1024.0 * 1024.0 * 1024.0;
            } else if (unit.startsWith("t")) {
                mult = 1024.0 * 1024.0 * 1024.0 * 1024.0;
            }
            return Long.valueOf(Math.round(num * mult));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static void incrementCounter(Map<String, Integer> map, String key) {
        Integer cur = map.get(key);
        map.put(key, Integer.valueOf(cur == null ? 1 : cur.intValue() + 1));
    }

    /**
     * connection-impact 专用：严格 1,500ms 预算内的业务 Nacos DataId 逆向引用扫描。
     * 安全硬约束：
     *  1) 仅从 redactedConn（已经过 McpCredentialPolicy 裁剪）提取端点 host 搜索词，meta 档绝不泄漏隐藏端点；
     *  2) 仅扫描调用方允许访问的命名空间；
     *  3) 疑似密钥行只回坐标 + redacted=true + snippet=null；普通行仍经 ConfigSecretMasker 按调用方口径打码。
     */
    private Map<String, Object> scanBusinessConfigRefsBounded(
            McpPrincipal principal,
            InfrastructureConnectionVO rawConn,
            InfrastructureConnectionVO redactedConn,
            List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> definingConfigs,
            int maxMatches) {
        long startMs = System.currentTimeMillis();
        long budgetMs = Math.min(
                CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS,
                Math.max(1L, io.github.dengmeiluan.infra.core.InfrastructureCancelContext.remainingMillis()));
        final long deadlineMs = startMs + budgetMs;

        // 收集定义配置坐标（既作搜索词也作 isDefiningConfig 标记）
        Set<String> definingCoordSet = new HashSet<String>();
        Set<String> termsSet = new LinkedHashSet<String>();
        if (definingConfigs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO cfg : definingConfigs) {
                if (cfg == null) {
                    continue;
                }
                if (trimToNullText(cfg.getDataId()) != null) {
                    String dataId = cfg.getDataId().trim();
                    definingCoordSet.add(configCoordKey(cfg.getNamespaceId(), cfg.getGroup(), dataId));
                    if (dataId.length() >= 4 && termsSet.size() < 3) {
                        termsSet.add(dataId);
                    }
                }
            }
        }
        // 仅从脱敏后的 redactedConn 提取 host（META 档 redactedConn.endpointSummary==null，零隐藏端点泄露）
        if (redactedConn.getEndpointSummary() != null) {
            for (String host : extractSafeHostTokens(redactedConn.getEndpointSummary())) {
                if (termsSet.size() < 3) {
                    termsSet.add(host);
                }
            }
        }
        if (termsSet.size() < 3 && trimToNullText(redactedConn.getDisplayName()) != null
                && redactedConn.getDisplayName().trim().length() >= 6) {
            termsSet.add(redactedConn.getDisplayName().trim());
        }
        if (termsSet.isEmpty() && trimToNullText(rawConn.getConnectionId()) != null
                && rawConn.getConnectionId().trim().length() >= 4) {
            termsSet.add(rawConn.getConnectionId().trim());
        }
        final List<String> searchTerms = new ArrayList<String>(termsSet);
        final List<String> lowerTerms = new ArrayList<String>(searchTerms.size());
        for (String t : searchTerms) {
            lowerTerms.add(t.toLowerCase(Locale.ROOT));
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("searchTerms", searchTerms);
        if (searchTerms.isEmpty()) {
            result.put("status", "NO_SAFE_SEARCH_TERMS");
            result.put("scannedConfigs", Integer.valueOf(0));
            result.put("matchedCount", Integer.valueOf(0));
            result.put("truncated", Boolean.FALSE);
            result.put("budgetExhausted", Boolean.FALSE);
            result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
            result.put("items", Collections.<Object>emptyList());
            return result;
        }

        final McpCredentialPolicy policy = principal.getCredentialPolicy();
        List<String> targetNamespaces = new ArrayList<String>();
        try {
            List<InfrastructureConfigNamespaceVO> nsList = configCenterService.listNamespaces();
            if (nsList != null) {
                for (InfrastructureConfigNamespaceVO ns : nsList) {
                    if (ns != null && trimToNullText(ns.getNamespaceId()) != null
                            && policy.namespaceAllowed(ns.getNamespaceId().trim())) {
                        targetNamespaces.add(ns.getNamespaceId().trim());
                    }
                }
            }
        } catch (RuntimeException ex) {
            result.put("status", "SCAN_ERROR");
            result.put("hint", "列举命名空间失败：" + ex.getClass().getSimpleName());
            result.put("scannedConfigs", Integer.valueOf(0));
            result.put("matchedCount", Integer.valueOf(0));
            result.put("truncated", Boolean.TRUE);
            result.put("budgetExhausted", Boolean.FALSE);
            result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
            result.put("items", Collections.<Object>emptyList());
            return result;
        }

        // 收集候选配置坐标（上限 CONNECTION_IMPACT_MAX_SCAN_CONFIGS）
        List<String[]> candidates = new ArrayList<String[]>();
        boolean truncated = false;
        boolean budgetExhausted = false;
        outerNs:
        for (String ns : targetNamespaces) {
            if (System.currentTimeMillis() >= deadlineMs
                    || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            try {
                PageResult<InfrastructureConfigEntryVO> page =
                        configCenterService.listConfigs(ns, null, null, 1, CONFIG_LIST_PAGE_SIZE);
                List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
                if (records == null) {
                    continue;
                }
                for (InfrastructureConfigEntryVO entry : records) {
                    if (entry == null || trimToNullText(entry.getDataId()) == null) {
                        continue;
                    }
                    if (candidates.size() >= CONNECTION_IMPACT_MAX_SCAN_CONFIGS) {
                        truncated = true;
                        break outerNs;
                    }
                    String grp = trimToNullText(entry.getGroup());
                    candidates.add(new String[]{ns, grp == null ? "DEFAULT_GROUP" : grp, entry.getDataId().trim()});
                }
                if (records.size() >= CONFIG_LIST_PAGE_SIZE) {
                    truncated = true;
                }
            } catch (RuntimeException ignored) {
                // 单命名空间列表失败跳过，不阻断其余空间
            }
        }

        final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();
        java.util.concurrent.CompletionService<Map<String, Object>> cs =
                new java.util.concurrent.ExecutorCompletionService<Map<String, Object>>(MCP_FANOUT_EXECUTOR);
        List<java.util.concurrent.Future<Map<String, Object>>> submitted =
                new ArrayList<java.util.concurrent.Future<Map<String, Object>>>(candidates.size());

        for (final String[] coord : candidates) {
            if (System.currentTimeMillis() >= deadlineMs) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            submitted.add(cs.submit(new java.util.concurrent.Callable<Map<String, Object>>() {
                @Override
                public Map<String, Object> call() {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                            io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                    try {
                        if (System.currentTimeMillis() >= deadlineMs
                                || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                            return null;
                        }
                        InfrastructureConfigContentVO contentVo =
                                configCenterService.getConfig(coord[0], coord[1], coord[2]);
                        if (contentVo == null || contentVo.getContent() == null) {
                            return null;
                        }
                        return matchConnectionRefInContent(
                                coord[0], coord[1], coord[2], contentVo.getContent(),
                                searchTerms, lowerTerms, policy, definingCoordSet);
                    } catch (RuntimeException ignored) {
                        return null;
                    } finally {
                        s.close();
                    }
                }
            }));
        }

        List<Map<String, Object>> matches = new ArrayList<Map<String, Object>>();
        int scanned = 0;
        for (int i = 0; i < submitted.size(); i++) {
            long rem = deadlineMs - System.currentTimeMillis();
            if (rem <= 0L || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            try {
                java.util.concurrent.Future<Map<String, Object>> done =
                        cs.poll(rem, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (done == null) {
                    budgetExhausted = true;
                    truncated = true;
                    break;
                }
                scanned++;
                Map<String, Object> hit = done.get();
                if (hit != null) {
                    if (matches.size() < maxMatches) {
                        matches.add(hit);
                    } else {
                        truncated = true;
                        break;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                budgetExhausted = true;
                truncated = true;
                break;
            } catch (java.util.concurrent.ExecutionException ignored) {
                scanned++;
            }
        }
        for (java.util.concurrent.Future<Map<String, Object>> f : submitted) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }

        result.put("status", budgetExhausted ? "PARTIAL_TIMEOUT" : "OK");
        result.put("scannedConfigs", Integer.valueOf(scanned));
        result.put("matchedCount", Integer.valueOf(matches.size()));
        result.put("truncated", Boolean.valueOf(truncated));
        result.put("budgetExhausted", Boolean.valueOf(budgetExhausted));
        result.put("budgetMs", Long.valueOf(CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS));
        result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
        result.put("items", matches);
        return result;
    }

    private static Map<String, Object> matchConnectionRefInContent(
            String namespaceId, String group, String dataId, String content,
            List<String> searchTerms, List<String> lowerTerms,
            McpCredentialPolicy policy, Set<String> definingCoordSet) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int idx = 0; idx < lines.length; idx++) {
            String line = lines[idx];
            if (line == null || line.isEmpty()) {
                continue;
            }
            String lowerLine = line.toLowerCase(Locale.ROOT);
            for (int t = 0; t < lowerTerms.size(); t++) {
                int pos = lowerLine.indexOf(lowerTerms.get(t));
                if (pos < 0) {
                    continue;
                }
                Map<String, Object> hit = new LinkedHashMap<String, Object>();
                hit.put("namespaceId", namespaceId);
                hit.put("group", group);
                hit.put("dataId", dataId);
                hit.put("matchedTerm", searchTerms.get(t));
                hit.put("lineNumber", Integer.valueOf(idx + 1));
                hit.put("isDefiningConfig", Boolean.valueOf(
                        definingCoordSet.contains(configCoordKey(namespaceId, group, dataId))));
                if (isSecretConfigLine(line)) {
                    hit.put("redacted", Boolean.TRUE);
                    hit.put("snippet", null);
                } else {
                    String maskedLine = ConfigSecretMasker.mask(
                            line, policy.getCredentialScope(), policy.getFieldAllowlist());
                    boolean wasMasked = !maskedLine.equals(line);
                    int start = Math.max(0, Math.min(pos, maskedLine.length()) - CONNECTION_IMPACT_SNIPPET_CHARS);
                    int end = Math.min(maskedLine.length(),
                            Math.min(pos + searchTerms.get(t).length(), maskedLine.length()) + CONNECTION_IMPACT_SNIPPET_CHARS);
                    String snippet = maskedLine.substring(start, end).trim();
                    hit.put("redacted", Boolean.valueOf(wasMasked));
                    hit.put("snippet", snippet);
                }
                return hit;
            }
        }
        return null;
    }

    private static boolean isSecretConfigLine(String line) {
        if (line == null) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String marker : IMPACT_SECRET_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> extractSafeHostTokens(String endpointSummary) {
        List<String> hosts = new ArrayList<String>();
        if (endpointSummary == null || endpointSummary.trim().isEmpty()) {
            return hosts;
        }
        String cleaned = endpointSummary
                .replaceAll("^[a-zA-Z][a-zA-Z0-9+.-]*://", "")
                .replaceAll("[^@\\s]+@", "");
        for (String seg : cleaned.split("[,;\\s]+")) {
            String s = seg.trim();
            int slash = s.indexOf('/');
            if (slash > 0) {
                s = s.substring(0, slash);
            }
            int colon = s.indexOf(':');
            if (colon > 0) {
                s = s.substring(0, colon);
            }
            if (s.length() >= 4 && !"localhost".equalsIgnoreCase(s) && !"127.0.0.1".equals(s)
                    && !hosts.contains(s)) {
                hosts.add(s);
            }
        }
        return hosts;
    }

    private static String configCoordKey(String ns, String grp, String dataId) {
        return (ns == null ? "" : ns.trim()) + "\0"
                + (grp == null ? "" : grp.trim()) + "\0"
                + (dataId == null ? "" : dataId.trim());
    }

    private ConfigCatalog listConfigCatalogFiltered(String namespaceId, String group, String keyword) {
        ConfigCatalog catalog = new ConfigCatalog();
        String lowerKw = keyword == null ? null : keyword.toLowerCase(Locale.ROOT);
        int pageNum = 1;
        while (true) {
            io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
            PageResult<InfrastructureConfigEntryVO> page = configCenterService.listConfigs(
                    namespaceId, group, keyword, pageNum, CONFIG_LIST_PAGE_SIZE);
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null || records.isEmpty()) {
                return catalog;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (entry == null || entry.getDataId() == null) {
                    continue;
                }
                if (lowerKw != null) {
                    String did = entry.getDataId().toLowerCase(Locale.ROOT);
                    String grp = entry.getGroup() == null ? "" : entry.getGroup().toLowerCase(Locale.ROOT);
                    if (!did.contains(lowerKw) && !grp.contains(lowerKw)) {
                        continue;
                    }
                }
                catalog.entries.add(entry);
            }
            if (records.size() < CONFIG_LIST_PAGE_SIZE) {
                return catalog;
            }
            if (pageNum >= CONFIG_LIST_MAX_PAGES) {
                catalog.complete = false;
                return catalog;
            }
            pageNum++;
        }
    }

    private static Map<String, InfrastructureConfigEntryVO> indexConfigCatalog(ConfigCatalog catalog) {
        Map<String, InfrastructureConfigEntryVO> map = new LinkedHashMap<String, InfrastructureConfigEntryVO>();
        if (catalog == null) {
            return map;
        }
        for (InfrastructureConfigEntryVO e : catalog.entries) {
            if (e == null || e.getDataId() == null) {
                continue;
            }
            String grp = trimToNullText(e.getGroup());
            String key = (grp == null ? "DEFAULT_GROUP" : grp) + "\0" + e.getDataId();
            if (!map.containsKey(key)) {
                map.put(key, e);
            }
        }
        return map;
    }

    private static Map<String, Object> driftSideEntry(InfrastructureConfigEntryVO e) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("group", trimToNullText(e.getGroup()) == null ? "DEFAULT_GROUP" : e.getGroup());
        row.put("dataId", e.getDataId());
        if (e.getFormat() != null) {
            row.put("format", e.getFormat());
        }
        if (e.getMd5() != null) {
            row.put("md5", e.getMd5());
        }
        if (e.getSizeBytes() != null) {
            row.put("sizeBytes", e.getSizeBytes());
        }
        if (e.getLastModifiedMillis() != null) {
            row.put("lastModifiedMillis", e.getLastModifiedMillis());
        }
        return row;
    }

    private static Map<String, Object> driftChangedEntry(
            InfrastructureConfigEntryVO left, InfrastructureConfigEntryVO right, String basis) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("group", trimToNullText(left.getGroup()) == null ? "DEFAULT_GROUP" : left.getGroup());
        row.put("dataId", left.getDataId());
        row.put("comparisonBasis", basis);
        row.put("leftMd5", left.getMd5());
        row.put("rightMd5", right.getMd5());
        if (left.getSizeBytes() != null) {
            row.put("leftSizeBytes", left.getSizeBytes());
        }
        if (right.getSizeBytes() != null) {
            row.put("rightSizeBytes", right.getSizeBytes());
        }
        if (left.getLastModifiedMillis() != null) {
            row.put("leftLastModifiedMillis", left.getLastModifiedMillis());
        }
        if (right.getLastModifiedMillis() != null) {
            row.put("rightLastModifiedMillis", right.getLastModifiedMillis());
        }
        return row;
    }

    private static List<Map<String, Object>> capList(List<Map<String, Object>> list, int limit) {
        if (list.size() <= limit) {
            return list;
        }
        return new ArrayList<Map<String, Object>>(list.subList(0, limit));
    }
}

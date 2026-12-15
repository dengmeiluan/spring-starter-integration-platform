package io.github.dengmeiluan.infra.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionPolicy;
import io.github.dengmeiluan.infra.core.InfrastructureHealthNarrative;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceNote;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceNoteMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow;
import io.github.dengmeiluan.infra.vo.InfrastructureMemberHistogramRow;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionGroupRow;
import io.github.dengmeiluan.infra.vo.InfrastructureAdoptionSourceRow;
import io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO;
import io.github.dengmeiluan.infra.vo.InfrastructureOrphanSuspectRow;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceActionCapabilitiesVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationHealthVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceOptionsVO;
import io.github.dengmeiluan.infra.detail.InfrastructureResourceDetailPanelProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshSourceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanCoverageVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceStructureVariantVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableSchemaDiffVO;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import io.github.dengmeiluan.infra.web.ws.InfraEventMessage;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Service
public class InfrastructureResourceLocatorServiceImpl
        implements InfrastructureResourceLocatorService {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureResourceLocatorServiceImpl.class);

    private static final int MAX_QUERY_VALUES = 10;
    /** 2026-09-05 记忆性#8 收口：search 筛选链路 10→25（资源类型 12/产品类型 11 全选需越 10），
     *  与 InfrastructureResourceQuery @Size(max=25) 同口径；refresh 请求仍用 MAX_QUERY_VALUES=10（刷新动作非筛选场景）。 */
    private static final int MAX_SEARCH_FILTER_VALUES = 25;
    /**
     * 2026-11-21 波9 W-J3：位置健康过滤合法值——与 detail 侧 locationHealth 下发的
     * 四态同集（落库列 health_state 大写，V8 CHECK；InfrastructureConnectionHealthState）。
     * HashSet 而非枚举 EnumSet：REST 收 List&lt;String&gt; 归一后比对（连接侧同款）。
     */
    private static final Set<String> LOCATION_HEALTH_STATES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN")));
    private static final int MAX_PAGE_NUMBER = 10_000;
    /** 2.0.18：100 → 1000——控制台产品化档位 100/200/500/1000（超界仍拒绝不截断）。 */
    private static final int MAX_PAGE_SIZE = 1000;
    private static final int MAX_KEYWORD_LENGTH = 128;
    private static final int MAX_SUGGEST_LIMIT = 20;
    private static final int MAX_RESOURCE_KEY_LENGTH = 64;
    private static final int PARENT_PATH_SUMMARY_LIMIT = 3;
    /** 2026-11-21 波7 K4：adoption-audit 跨源组上限（前端契约 200+truncated）。 */
    private static final int ADOPTION_GROUP_LIMIT = 200;
    /** 2026-11-21 波7 K4：孤儿嫌疑「超窗」判据——最近一次扫描尝试落后 24h（一个调度日）。 */
    private static final long ORPHAN_STALE_WINDOW_HOURS = 24L;
    private static final int HARD_MAX_SEARCH_GROUPS =
            MAX_PAGE_NUMBER * MAX_PAGE_SIZE;
    private static final int HARD_LIVE_CANDIDATE_LIMIT = 20;
    private static final int HARD_LIVE_WORKERS = 2;
    private static final long HARD_LIVE_SOURCE_TIMEOUT_MILLIS = 5_000L;
    private static final long HARD_LIVE_TOTAL_TIMEOUT_MILLIS = 30_000L;
    /** 投影查询并行池大小（stats 主+五扩维 6 聚合 + search 2 查询峰值并发；懒创建零闲置）。 */
    private static final int PROJECTION_QUERY_POOL_SIZE = 8;
    /**
     * 统计/直方图专用执行器（2.0.187）：控制台轮询的 stats 四~六条子查询每条 0.8–1.6s，
     * 与检索共用 8 线程执行器时会把检索页查询排到队尾——共享 qa RDS 实测下
     * 「同一个 SQL 直连 4–10ms，MCP 却恒定 2.1s」。拆池后 stats 最多占 4 线程。
     */
    private static final int STATS_QUERY_POOL_SIZE = 4;
    /** 波16 W-C2：stats 并行总预算——自提交起算的等待上限。各子查询 5s statement
     *  timeout 并行后同时起表，预算 = 5s + 装配/网络余量；预算内未返回的子维按
     *  W-C1 降级档收口（主五维零值形态 / 扩维 null），不等满、不 500。 */
    private static final long STATS_QUERY_BUDGET_MILLIS = 6_000L;
    /** 波16 W-C2：search count 短预算——count 是辅助查询（total 可降级下界估算），
     *  不该陪主查询吃满 5s statement timeout。SET LOCAL 方案读码否决（见 search
     *  内裁决注释），Java 侧提交时刻起算的预算等价实现。 */
    private static final long SEARCH_COUNT_BUDGET_MILLIS = 1_500L;
    /** 波16 W-C2：stats 子查询并发上限（保守档）。Hikari 池大小在服务层不可读
     *  （只有 mapper 代理，无 DataSource 面），4 = 聚合面连接占用与「饿死主链」
     *  （search count/page 2 连接 + 宿主常规查询）之间的保守取舍；单飞
     *  （aggregateWithCache）已保证同键同时只有一次计算，全局占用有界。 */
    private static final int STATS_QUERY_PARALLELISM = 4;
    private static final Pattern LOCATOR_CONNECTION_ID =
            Pattern.compile("^infra-[0-9a-f]{64}$");
    private static final Pattern LOCATOR_SOURCE_KEY =
            Pattern.compile("^[0-9a-f]{64}$");
    private static final Set<String> LOCATOR_CONFIG_FORMATS =
            Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
                    "properties", "json", "yaml", "yml")));

    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureResourceScanStateMapper scanStateMapper;
    private final InfrastructureResourcePolicy policy;
    private final InfrastructureSourceProviderRegistry providerRegistry;
    private final InfrastructureResourceScannerRegistry scannerRegistry;
    private final InfrastructureResourceScanCoordinator coordinator;
    private final InfrastructureResourceCatalogService catalogService;
    private final InfrastructureAliyunConsoleLinkBuilder aliyunLinkBuilder;
    private final InfrastructureSelfHostedConsoleLinkBuilder selfHostedLinkBuilder;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final InfrastructureCatalogRuntime runtime;
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator safeAttributeValidator =
            new SafeResourceAttributeValidator();
    private final int maxSearchGroups;
    /** 2.0.11：production-observation-enabled 构造期快照（定向刷新/live 的 prod nacos 形状放行）。 */
    private final boolean productionNacosObservationAllowed;
    /** 来源合并优先级（yml source-priority）构造期快照；未配置的来源回落授权顺序编号。 */
    private final Map<String, Integer> sourcePriorityConfig;
    /** 来源级匹配规则：yml 构造期快照为初值，可在运行期被 {@link #setSourceMatchEnabled} 覆盖。 */
    private volatile Map<String, InfrastructureSourceMatchRule> sourceMatchRules;
    private final int liveCandidateLimit;
    private final int liveWorkers;
    private final long liveSourceTimeoutMillis;
    private final long liveTotalTimeoutMillis;
    private final ThreadPoolExecutor liveSearchExecutor;
    /** 投影查询并行执行器（2.0.0 性能终局；波16 W-C2 stats 侧实际接线）：search 的
     * count/selectPage 与 stats 的主 GROUPING SETS+五扩维均为无依赖查询（各自独立
     * 连接，串行版即无共享快照）。与 liveSearchExecutor 隔离——live 源探测是长 IO，
     * 混池会互相饿死。MyBatis mapper 代理线程安全（SqlSessionTemplate 每次调用独立
     * session），allowed 为不可变列表只读共享。stats 子查询另经 statsQueryLimiter
     * 并发闸（见 STATS_QUERY_PARALLELISM）封顶连接占用。 */
    private final ExecutorService projectionQueryExecutor;
    private final ExecutorService statsQueryExecutor;
    /** 聚合表 mapper：检索/stats 直查预聚合行（逻辑资源维度表已做好，不再依赖内存快照）。 */
    private InfrastructureResourceLogicalGroupMapper groupMapper;
    /** 投影表 mapper（V5）：search 单查投影 + 页内批查 locations（Task 6 N+1 根治）。 */
    private InfrastructureResourceSearchDocMapper docMapper;
    /** 快照 mapper：详情随行下发位置健康。未注入时（如窄构造用例）健康下发降级为空集。 */
    private InfrastructureConnectionSnapshotMapper snapshotMapper;
    /** 面板 provider 注册表（2026-09-04 元信息产品化）。未注入时 panelSupported 能力位降级 false、面板端点按不支持拒绝。 */
    private InfrastructureResourceDetailPanelProviderRegistry panelRegistry;
    /** 资源标注 mapper（V21 owner/备注）。未注入时 detail/search 的 owner 随行降级 null、note 端点读降级空 VO（写拒绝）——同 snapshotMapper 降级先例。 */
    private InfrastructureResourceNoteMapper noteMapper;
    /** 宿主安全上下文（V21 note 的 updated_by 来源）。未注入时操作人降级 null（行仍写入）。 */
    private InfrastructureSecurityContext securityContext;
    /** 实时状态 SSE 广播中心（可选注入：聚合刷新完成后广播 CATALOG_STATS_UPDATED）。 */
    private InfrastructureStatusSseHub statusSseHub;

    @Autowired
    public InfrastructureResourceLocatorServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourcePolicy policy,
            InfrastructureSourceProviderRegistry providerRegistry,
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceScanCoordinator coordinator,
            InfrastructureResourceCatalogService catalogService,
            InfrastructureAliyunConsoleLinkBuilder aliyunLinkBuilder,
            InfrastructureSelfHostedConsoleLinkBuilder selfHostedLinkBuilder,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            InfrastructureCatalogRuntime runtime) {
        this(catalogMapper, scanStateMapper, policy, providerRegistry, scannerRegistry,
                coordinator, catalogService, aliyunLinkBuilder, selfHostedLinkBuilder,
                properties, objectMapper, clock,
                liveCandidateLimit(properties), liveWorkers(properties),
                liveSourceTimeoutMillis(properties), HARD_LIVE_TOTAL_TIMEOUT_MILLIS,
                runtime);
    }

    InfrastructureResourceLocatorServiceImpl(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceScanStateMapper scanStateMapper,
            InfrastructureResourcePolicy policy,
            InfrastructureSourceProviderRegistry providerRegistry,
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceScanCoordinator coordinator,
            InfrastructureResourceCatalogService catalogService,
            InfrastructureAliyunConsoleLinkBuilder aliyunLinkBuilder,
            InfrastructureSelfHostedConsoleLinkBuilder selfHostedLinkBuilder,
            InfrastructureModuleProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            int liveCandidateLimit,
            int liveWorkers,
            long liveSourceTimeoutMillis,
            long liveTotalTimeoutMillis,
            InfrastructureCatalogRuntime runtime) {
        this.catalogMapper = require(catalogMapper);
        this.scanStateMapper = require(scanStateMapper);
        this.policy = require(policy);
        this.providerRegistry = require(providerRegistry);
        this.scannerRegistry = require(scannerRegistry);
        this.coordinator = require(coordinator);
        this.catalogService = require(catalogService);
        this.aliyunLinkBuilder = require(aliyunLinkBuilder);
        this.selfHostedLinkBuilder = require(selfHostedLinkBuilder);
        InfrastructureModuleProperties currentProperties = require(properties);
        this.objectMapper = require(objectMapper);
        this.clock = require(clock);
        this.runtime = require(runtime);
        this.maxSearchGroups = Math.min(HARD_MAX_SEARCH_GROUPS, Math.max(1,
                currentProperties.getResourceCatalog().getMaxSearchGroups()));
        // 2.0.11：观察开关快照（prod nacos 位置形状放行判据，见 validRefreshLocationShape）
        this.productionNacosObservationAllowed =
                currentProperties.getResourceCatalog().isProductionObservationEnabled();
        Map<String, Integer> priorityConfig =
                currentProperties.getResourceCatalog().getSourcePriority();
        this.sourcePriorityConfig = Collections.unmodifiableMap(
                new LinkedHashMap<>(priorityConfig == null
                        ? Collections.<String, Integer>emptyMap() : priorityConfig));
        // 匹配规则自定义（2026-11-13）：启动期快照 + 启动期校验。
        // 校验放在这里而不是懒执行：字段名拼错必须**启动即失败**，不能让「规则静默失效」
        // 退化成「搜不到东西但一切显示正常」。
        Map<String, InfrastructureSourceMatchRule> matchRules =
                currentProperties.getResourceCatalog().getSourceMatchRules();
        InfrastructureMatchRuleRegistry.validate(matchRules);
        this.sourceMatchRules = Collections.unmodifiableMap(
                new LinkedHashMap<>(matchRules == null
                        ? Collections.<String, InfrastructureSourceMatchRule>emptyMap()
                        : matchRules));
        this.liveCandidateLimit = bounded(liveCandidateLimit,
                HARD_LIVE_CANDIDATE_LIMIT);
        this.liveWorkers = bounded(liveWorkers, HARD_LIVE_WORKERS);
        this.liveSourceTimeoutMillis = boundedMillis(
                liveSourceTimeoutMillis, HARD_LIVE_SOURCE_TIMEOUT_MILLIS);
        this.liveTotalTimeoutMillis = boundedMillis(
                liveTotalTimeoutMillis, HARD_LIVE_TOTAL_TIMEOUT_MILLIS);
        this.liveSearchExecutor = createLiveSearchExecutor(
                this.liveWorkers, this.liveCandidateLimit);
        this.projectionQueryExecutor = createProjectionQueryExecutor();
        this.statsQueryExecutor = createQueryExecutor(STATS_QUERY_POOL_SIZE);
    }

    /** 聚合表 mapper 注入：检索/stats 直查预聚合行。 */
    @Autowired
    public void setLogicalGroupMapper(InfrastructureResourceLogicalGroupMapper groupMapper) {
        this.groupMapper = groupMapper;
    }

    /** 投影表 mapper 注入：search 直查投影表（Task 6 起投影表为检索唯一路径）。 */
    @Autowired
    public void setSearchDocMapper(InfrastructureResourceSearchDocMapper docMapper) {
        this.docMapper = docMapper;
    }

    /** 快照 mapper 注入：位置卡健康随行下发按 dataId 取已发布记录。 */
    @Autowired
    public void setSnapshotMapper(InfrastructureConnectionSnapshotMapper snapshotMapper) {
        this.snapshotMapper = snapshotMapper;
    }

    /** 面板 provider 注册表注入：元信息面板能力位与端点分发的唯一来源。 */
    @Autowired
    public void setPanelResourceRegistry(
            InfrastructureResourceDetailPanelProviderRegistry panelRegistry) {
        this.panelRegistry = panelRegistry;
    }

    /** 资源标注 mapper 注入（V21）：note 端点读写与 detail/search 的 owner/note 随行下发。 */
    @Autowired
    public void setNoteMapper(InfrastructureResourceNoteMapper noteMapper) {
        this.noteMapper = noteMapper;
    }

    /** 宿主安全上下文注入（V21）：note 的 updated_by 唯一来源（PlatformLink 同款 SPI）。 */
    @Autowired(required = false)
    public void setSecurityContext(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
    }

    /** 实时状态 SSE 广播中心注入（可选）。 */
    @Autowired(required = false)
    public void setStatusSseHub(InfrastructureStatusSseHub statusSseHub) {
        this.statusSseHub = statusSseHub;
    }

    @PreDestroy
    void shutdown() {
        liveSearchExecutor.shutdownNow();
        projectionQueryExecutor.shutdownNow();
        statsQueryExecutor.shutdownNow();
        aggregateRefresher.shutdownNow();
    }

    @Override
    public InfrastructureResourceOptionsVO options(InfrastructureAccessScope access) {
        try {
            return optionsInternal(access);
        } catch (RuntimeException failure) {
            // 2026-11-30 诊断：生产 /options 恒 400 但无任何日志，无法区分「参数校验」
            // 与「注册数据非法」。这里把真实异常与位置打进 WARN（不含凭据），
            // 定位完保留——只读端点失败必须可诊断。
            log.warn("[Infrastructure] options 失败: {}", failure.toString(), failure);
            throw failure;
        }
    }

    private InfrastructureResourceOptionsVO optionsInternal(InfrastructureAccessScope access) {
        requireView(access);
        Set<InfrastructureResourceType> requested =
                Collections.unmodifiableSet(EnumSet.allOf(InfrastructureResourceType.class));
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.OPTIONS, requested));
        List<InfrastructureAllowedLocation> refreshAllowed = hasBoth(access)
                ? safeAllowedScope(policy.allowedCatalogScope(
                access, InfrastructureCatalogAction.REFRESH, requested))
                : Collections.emptyList();
        // Task 7：environments/products/resourceTypes 改投影表 GROUP BY 一次产出
        // （数据驱动 facets；权限经 EXISTS 半连接服务端下推），60s 缓存。
        // refreshSources（配置授权语义）与 updatedAt 保留现有计算。
        List<String> sourceKeys = sourceKeys(allowed);
        List<String> authorizedSourceKeys = resolveAuthorizedSourceKeys(runtime.origin(), allowed);
        CompletableFuture<Instant> latestCatalogTimeFuture = submitStatsQuery(
                () -> latestCatalogTime(sourceKeys));
        CompletableFuture<Instant> latestCatalogSeenAtFuture = submitStatsQuery(
                () -> latestCatalogSeenAt(allowed));
        CompletableFuture<InfrastructureResourceScanCoverageVO> scanCoverageFuture = submitStatsQuery(
                () -> scanCoverage(authorizedSourceKeys));
        OptionFacets facets = optionFacets(allowed);
        List<InfrastructureResourceRefreshSourceVO> refreshSources =
                refreshSources(refreshAllowed);
        Instant updatedAt = latest(
                joinQuery(latestCatalogTimeFuture), joinQuery(latestCatalogSeenAtFuture));
        return new InfrastructureResourceOptionsVO(
                facets.environments, facets.products, facets.resourceTypes, refreshSources,
                facets.environments.contains("prod"), updatedAt, runtime.origin(),
                joinQuery(scanCoverageFuture));
    }

    /**
     * 来源声明（`/sources`，控制台「接入与规则」页的数据面）。
     *
     * <p>数据只来自两处已持久化的事实：**源注册表**（source_key→坐标，坐标超集语义）与
     * **扫描状态表**（计数/状态/最近成功）。服务端不发明任何字段：
     * <ul>
     *   <li>优先级 = 授权来源集里的顺序 ×10（默认实现没有独立的优先级配置，注册顺序
     *       就是合并顺序；宿主若需要真实优先级，自行实现该端点或后续加 yml 配置）</li>
     *   <li>匹配字段 = 检索投影里真实存在的身份列（{@link #SOURCE_KEYWORD_FIELDS}）</li>
     *   <li>规则 = 该来源实际产出的资源类型集合 + 环境（都来自注册表行）</li>
     * </ul>
     * 空授权集直接返回空列表（fail-closed：不触注册表查询）。
     */
    @Override
    public List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO> sources(
            InfrastructureAccessScope access) {
        requireView(access);
        Set<InfrastructureResourceType> requested =
                Collections.unmodifiableSet(EnumSet.allOf(InfrastructureResourceType.class));
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.OPTIONS, requested));
        List<String> sourceKeys = resolveAuthorizedSourceKeys(runtime.origin(), allowed);
        if (sourceKeys.isEmpty()) {
            return Collections.emptyList();
        }
        String cacheKey = sourcesCacheKey(runtime.origin(), sourceKeys);
        return aggregateWithCache(
                sourcesCache,
                cacheKey,
                SOURCES_CACHE_TTL_MILLIS,
                true,
                () -> ComputedAggregate.healthy(loadSourcesUncached(runtime.origin(), sourceKeys)),
                null);
    }

    private String sourcesCacheKey(InfrastructureCatalogOrigin origin, List<String> sourceKeys) {
        StringBuilder builder = new StringBuilder(64);
        builder.append(origin.name()).append('|')
                .append(sourceMatchRulesVersion.get()).append('|')
                .append(sourceKeys.size()).append('|');
        for (String key : sourceKeys) {
            builder.append(key).append(',');
        }
        return builder.toString();
    }

    private List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO> loadSourcesUncached(
            InfrastructureCatalogOrigin origin, List<String> sourceKeys) {
        CompletableFuture<List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow>> registryFuture =
                submitProjectionQuery(() -> safeRegistryRows(
                        resourceReadCache.sourceRegistryRows(origin, sourceKeys,
                                () -> catalogMapper.selectSourceRegistryRows(origin, sourceKeys))));
        CompletableFuture<List<InfrastructureResourceScanState>> statesFuture =
                submitProjectionQuery(() -> safeStates(
                        scanStateMapper.selectBySourceKeys(origin, sourceKeys)));
        CompletableFuture<Map<String, List<String>>> instanceNamesFuture =
                submitProjectionQuery(() -> loadInstanceNamesBySourceKeys(origin, sourceKeys));

        Map<String, List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow>> registry =
                new LinkedHashMap<>();
        for (io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow row
                : joinQuery(registryFuture)) {
            if (row == null || row.getSourceKey() == null) {
                continue;
            }
            registry.computeIfAbsent(row.getSourceKey(), key -> new ArrayList<>()).add(row);
        }
        Map<String, InfrastructureResourceScanState> states = new LinkedHashMap<>();
        for (InfrastructureResourceScanState state : joinQuery(statesFuture)) {
            if (state != null && state.getSourceKey() != null) {
                states.putIfAbsent(state.getSourceKey(), state);
            }
        }
        Map<String, List<String>> instanceNamesBySource = joinQuery(instanceNamesFuture);
        List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO> descriptors =
                new ArrayList<>(sourceKeys.size());
        int fallbackPriority = 10;
        for (String sourceKey : sourceKeys) {
            descriptors.add(sourceDescriptor(sourceKey,
                    sourcePriority(sourceKey, fallbackPriority),
                    registry.get(sourceKey), states.get(sourceKey),
                    instanceNamesBySource.get(sourceKey)));
            fallbackPriority += 10;
        }
        // 契约语义：数字小的先命中——输出也按这个顺序，控制台不必二次排序
        descriptors.sort(java.util.Comparator
                .comparingInt(io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO::getPriority)
                .thenComparing(io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO::getSourceId));
        return Collections.unmodifiableList(descriptors);
    }

    /**
     * 来源 → 真实实例名集合（5 分钟有界单飞缓存）：只对未命中/过期的 sourceKey 发起一次
     * 批量查询，避免每次 {@code /sources} 扫描 140 万行目录表（线上实测 2,045ms → <20ms）。
     */
    private Map<String, List<String>> loadInstanceNamesBySourceKeys(
            InfrastructureCatalogOrigin origin, List<String> sourceKeys) {
        long now = System.currentTimeMillis();
        Map<String, List<String>> result = new LinkedHashMap<>(sourceKeys.size());
        List<String> missing = new ArrayList<>();
        String originPrefix = origin.name() + ':';
        for (String sourceKey : sourceKeys) {
            AggregateEntry<List<String>> cached = sourceInstanceNamesCache.getIfPresent(originPrefix + sourceKey);
            if (cached != null && now - cached.cachedAt < SOURCE_INSTANCE_NAMES_TTL_MILLIS) {
                if (!cached.value.isEmpty()) {
                    result.put(sourceKey, cached.value);
                }
            } else {
                missing.add(sourceKey);
            }
        }
        if (missing.isEmpty()) {
            return result;
        }
        synchronized (sourceInstanceNamesLock) {
            long lockedNow = System.currentTimeMillis();
            List<String> stillMissing = new ArrayList<>();
            for (String sourceKey : missing) {
                AggregateEntry<List<String>> cached = sourceInstanceNamesCache.getIfPresent(originPrefix + sourceKey);
                if (cached != null && lockedNow - cached.cachedAt < SOURCE_INSTANCE_NAMES_TTL_MILLIS) {
                    if (!cached.value.isEmpty()) {
                        result.put(sourceKey, cached.value);
                    }
                } else {
                    stillMissing.add(sourceKey);
                }
            }
            if (!stillMissing.isEmpty()) {
                Map<String, List<String>> fetched = new LinkedHashMap<>();
                try {
                    List<Map<String, Object>> rows =
                            catalogMapper.selectInstanceNamesBySourceKeys(origin, stillMissing);
                    if (rows != null) {
                        for (Map<String, Object> row : rows) {
                            if (row == null) {
                                continue;
                            }
                            Object key = row.get("sourceKey");
                            Object name = row.get("instanceName");
                            if (key == null || name == null) {
                                continue;
                            }
                            fetched.computeIfAbsent(String.valueOf(key), k -> new ArrayList<String>())
                                    .add(String.valueOf(name));
                        }
                    }
                    long cachedAt = System.currentTimeMillis();
                    for (String sourceKey : stillMissing) {
                        List<String> names = fetched.get(sourceKey);
                        List<String> immutable = names == null || names.isEmpty()
                                ? Collections.<String>emptyList()
                                : Collections.unmodifiableList(names);
                        sourceInstanceNamesCache.put(
                                originPrefix + sourceKey,
                                new AggregateEntry<>(cachedAt, immutable));
                        if (!immutable.isEmpty()) {
                            result.put(sourceKey, immutable);
                        }
                    }
                } catch (RuntimeException projectionFailure) {
                    // 目录投影不可用时 sources 仍要出（契约：来源声明不依赖资源计数）；
                    // 失败不落缓存，下次请求自动重试。
                    log.warn("[Infrastructure] 来源实例名反查失败，本次降级空集: {}",
                            projectionFailure.getClass().getSimpleName());
                }
            }
        }
        return result;
    }

    /** 优先级：yml `source-priority` 配置优先；未配置或非法值回落到授权顺序编号。 */
    private int sourcePriority(String sourceKey, int fallback) {
        Integer value = sourceKey == null ? null : sourcePriorityConfig.get(sourceKey);
        return value == null || value < 0 ? fallback : value;
    }

    /** 关键词命中字段：检索投影（infra_resource_search_doc）里真实存在的身份列。 */
    private static List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow>
            safeRegistryRows(
            List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> values) {
        return values == null ? Collections.emptyList() : values;
    }

    /** 该来源是否**显式声明**了匹配规则（否则展示的是内置默认）。 */
    private boolean matchRuleDeclared(String sourceKey) {
        return sourceKey != null && sourceMatchRules.containsKey(sourceKey);
    }

    /**
     * 运行期「下线打标」（2026-11-28，用户判词「某条连接识别到下线了，就可以直接打标不再匹配」）。
     *
     * <p>此前 {@code enabled} 只在 yml 里声明、启动期快照，改它必须重启——「打标」名不副实。
     * 本方法把该来源的规则替换为 {@code enabled=<value>} 的新副本并原子换表：
     * 检索下推立即生效（{@link #excludeDisabledSources}），{@code /sources} 的
     * {@code matchEnabled} 同步反映。只改内存，不写 yml——重启后回到 yml 声明值，
     * 因此返回里带上「当前是否与 yml 声明一致」供页面提示。</p>
     *
     * @return 变更后的描述（含 sourceKey / matchEnabled / declaredInYaml）
     */
    @Override
    public Map<String, Object> setSourceMatchEnabled(
            String sourceKey, boolean enabled, InfrastructureAccessScope access) {
        requireView(access);
        if (sourceKey == null || sourceKey.trim().isEmpty()) {
            throw invalidRequest();
        }
        String key = sourceKey.trim();
        Map<String, InfrastructureSourceMatchRule> current = this.sourceMatchRules;
        InfrastructureSourceMatchRule existing = current.get(key);
        InfrastructureSourceMatchRule next = copyRule(existing);
        next.setEnabled(enabled);
        Map<String, InfrastructureSourceMatchRule> updated =
                new LinkedHashMap<String, InfrastructureSourceMatchRule>(current);
        updated.put(key, next);
        this.sourceMatchRules = Collections.unmodifiableMap(updated);
        sourceMatchRulesVersion.incrementAndGet();
        markStale(sourcesCache);
        invalidateAggregateCaches(false);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("sourceKey", key);
        out.put("matchEnabled", enabled);
        out.put("declaredInYaml", existing != null);
        out.put("persisted", Boolean.FALSE);
        out.put("hint", "本次仅对当前进程生效；重启后回到 yml 声明值。"
                + "需要长期生效请把 enabled=" + enabled + " 写入该来源的 source-match-rules。");
        return out;
    }

    /** 规则深复制（只读字段原样搬，enabled 由调用方设定）。 */
    private static InfrastructureSourceMatchRule copyRule(InfrastructureSourceMatchRule source) {
        InfrastructureSourceMatchRule copy = new InfrastructureSourceMatchRule();
        if (source != null) {
            copy.setFields(new ArrayList<String>(source.getFields()));
            copy.setKeywordMode(source.getKeywordMode());
            copy.setConditions(new ArrayList<InfrastructureSourceMatchRule.Condition>(source.getConditions()));
        }
        return copy;
    }

    /**
     * 该来源匹配规则的 yml 键（不含取值）。
     *
     * <p>给「可复制」用：接入方拿到 {@code ...source-match-rules.<key>} 就知道键长什么样。
     * 用占位符而不是真实键，是因为 source_key 是 opaque 摘要、写在文档里没有意义。
     */
    private static String matchRuleKey(String sourceKey) {
        return "infrastructure.resource-catalog.source-match-rules."
                + (sourceKey == null || sourceKey.isEmpty() ? "<source_key>" : sourceKey);
    }

    /**
     * 匹配规则对应的 yml 片段——**生效值的转录**，不是示例。
     *
     * <p>规则说清了才叫「可配」：页面上的字段/模式如果只是展示用的文案，接入方就得去翻文档猜
     * yml 长什么样。拼装实现在 {@link InfrastructureSourceMatchRuleYaml}（单一实现，
     * 测试与接口共用，避免两边各写一遍而分叉）。
     */
    private static String matchRuleYaml(String sourceKey, InfrastructureSourceMatchRule rule) {
        return InfrastructureSourceMatchRuleYaml.render(sourceKey, rule);
    }

    private io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO sourceDescriptor(
            String sourceKey,
            int priority,
            List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> rows,
            InfrastructureResourceScanState state,
            List<String> instanceNames) {
        // 匹配规则只有一个来源：yml source-match-rules（未声明的来源回落内置默认）。
        InfrastructureSourceMatchRule matchRule =
                InfrastructureMatchRuleRegistry.ruleFor(sourceMatchRules, sourceKey);
        String label = sourceLabel(sourceKey, rows);
        List<Object> resourceTypes = new ArrayList<>();
        String environment = null;
        if (rows != null) {
            for (io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow row : rows) {
                if (row.getResourceType() != null
                        && !resourceTypes.contains(row.getResourceType().name())) {
                    resourceTypes.add(row.getResourceType().name());
                }
                if (environment == null && row.getEnvironment() != null) {
                    environment = row.getEnvironment();
                }
            }
        }
        List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO.Rule> rules =
                new ArrayList<>();
        if (!resourceTypes.isEmpty()) {
            rules.add(new io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO.Rule(
                    "resourceType", "in", resourceTypes));
        }
        if (environment != null) {
            rules.add(new io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO.Rule(
                    "environment", "eq", environment));
        }
        long itemCount = state != null && state.getResourceCount() != null
                ? state.getResourceCount() : 0L;
        String scanStatus = state != null && state.getStatus() != null
                ? state.getStatus().name() : null;
        String lastSuccessAt = state != null && state.getLastSuccessAt() != null
                ? state.getLastSuccessAt().toString() : null;
        // 2026-11-21 波9 W-J2 接线：失败细节与退避三字段并进出参（REST/MCP sources 同源），
        // agent 能答「这个源为什么 FAILED / 什么时候重试」。state 为 null（未扫描）时三字段
        // 保持 null——null=未填充，不是「没有故障」（VO 全参构造 javadoc 同口径）。
        String errorCode = state != null && state.getErrorCode() != null
                ? state.getErrorCode().name() : null;
        String nextAttemptAt = state != null && state.getNextAttemptAfter() != null
                ? state.getNextAttemptAfter().toString() : null;
        Integer consecutiveFailures = state != null
                ? state.getConsecutiveFailures() : null;
        // 2026-11-22 波14 W-J4（S4 缺口）：扫描轮实况三字段并进出参（命名与详情侧
        // InfrastructureResourceScanStateVO 同名同义），agent/控制台能答「上次什么时候
        // 试的 / 扫了多久 / 扫到几个」。state 为 null（未扫描）时保持 null——
        // null=未填充，不造默认（与上面三字段同口径）。
        String lastAttemptAt = state != null && state.getLastAttemptAt() != null
                ? state.getLastAttemptAt().toString() : null;
        Long durationMillis = state != null ? state.getDurationMillis() : null;
        Integer resourceCount = state != null ? state.getResourceCount() : null;
        // 2026-11-28：本来源的真实实例名集合（由已入库资源的 instance_name 反推，调用侧批量取）。
        // 不补这个字段，前端「产品·环境·实例」匹配恒不中（label 第三段是注册别名
        // tencent-qa，连接侧是 qa2-config-nacos），可达连接被误报「未匹配来源」。
        List<String> effectiveInstanceNames = instanceNames == null
                ? Collections.<String>emptyList() : instanceNames;
        return new io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO(
                sourceKey,
                label,
                priority,
                itemCount,
                matchRule.effectiveFields(),
                matchRule.effectiveKeywordMode().getWireName(),
                rules,
                sourceContract(sourceKey, label, priority, rules, matchRule),
                scanStatus,
                lastSuccessAt,
                matchRuleDeclared(sourceKey),
                matchRule.isEnabled(),
                matchRuleKey(sourceKey),
                matchRuleYaml(sourceKey, matchRule),
                errorCode,
                nextAttemptAt,
                consecutiveFailures,
                lastAttemptAt,
                durationMillis,
                resourceCount,
                effectiveInstanceNames,
                productTypeOf(rows),
                environmentOf(rows));
    }

    /** 来源的产品（注册表首行的 product_type）。无行返回 null——null=没有记录，不是「未知产品」。 */
    private static String productTypeOf(
            List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0).getProductType() == null) {
            return null;
        }
        return rows.get(0).getProductType().name();
    }

    /** 来源的环境（注册表首行的 environment）。与 sourceLabel 第二段同源，结构化下发。 */
    private static String environmentOf(
            List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        String env = rows.get(0).getEnvironment();
        return env == null || env.trim().isEmpty() ? null : env.trim();
    }

    /** 来源展示名：产品 · 环境 · 注册别名（全部来自注册表行）；无行时退回来源键前缀。 */
    private static String sourceLabel(
            String sourceKey,
            List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return sourceKey.length() > 12 ? sourceKey.substring(0, 8) + "…" : sourceKey;
        }
        io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow head = rows.get(0);
        StringBuilder label = new StringBuilder();
        if (head.getProductType() != null) {
            label.append(head.getProductType().name());
        }
        if (head.getEnvironment() != null) {
            label.append(label.length() > 0 ? " · " : "").append(head.getEnvironment());
        }
        if (head.getRegistrationAlias() != null
                && !head.getRegistrationAlias().trim().isEmpty()) {
            label.append(label.length() > 0 ? " · " : "")
                    .append(head.getRegistrationAlias().trim());
        }
        return label.length() == 0 ? sourceKey : label.toString();
    }

    /** 契约骨架：去掉数据的 YAML——接入方复制后填自己的字段映射即可起步。 */
    private static String sourceContract(
            String sourceKey,
            String label,
            int priority,
            List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO.Rule> rules,
            InfrastructureSourceMatchRule matchRule) {
        StringBuilder text = new StringBuilder();
        text.append("# ").append(label).append('\n');
        text.append("source: ").append(sourceKey).append('\n');
        text.append("priority: ").append(priority).append('\n');
        // 骨架里的 match 段**逐字取实际生效的规则**——复制出去即可回填成同款配置。
        // 这里如果还写常量，接入方复制到的就是一份和他正在用的规则无关的样本。
        text.append("match:\n  fields: [")
                .append(String.join(", ", matchRule.effectiveFields()))
                .append("]\n  mode: ").append(matchRule.effectiveKeywordMode().getWireName())
                .append('\n');
        text.append("rules:\n");
        for (io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO.Rule rule : rules) {
            Object value = rule.getValue();
            String rendered = value instanceof List
                    ? "[" + String.join(", ", ((List<?>) value).stream()
                    .map(String::valueOf).toArray(String[]::new)) + "]"
                    : String.valueOf(value);
            text.append("  - ").append(rule.getField()).append(' ')
                    .append(rule.getOp()).append(' ').append(rendered).append('\n');
        }
        return text.toString().trim();
    }

    /**
     * 来源粒度扫描覆盖度（空态「首轮扫描实况」+ 凭据失败清单）。
     * 分母 = 授权可见来源集（不做全表 count，无授权泄漏）；无可见来源或聚合查询
     * 失败时下发 null——前端按「覆盖度不可考」回退既有文案，不编造进度。
     */
    private InfrastructureResourceScanCoverageVO scanCoverage(List<String> authorizedSourceKeys) {
        if (authorizedSourceKeys.isEmpty()) {
            return null;
        }
        Set<String> keys = new LinkedHashSet<>(authorizedSourceKeys);
        List<InfrastructureScanCoverage.StatusCount> counts =
                scanStateMapper.aggregateStatusCounts(runtime.origin(), keys);
        if (counts == null) {
            return null;
        }
        InfrastructureScanCoverage coverage =
                InfrastructureScanCoverage.of(keys.size(), counts);
        List<InfrastructureResourceScanState> failureRows =
                scanStateMapper.selectFailureRowsBySourceKeys(runtime.origin(), keys);
        List<InfrastructureResourceScanCoverageVO.FailureSource> failures =
                new ArrayList<>();
        for (InfrastructureResourceScanState row : failureRows == null
                ? Collections.<InfrastructureResourceScanState>emptyList() : failureRows) {
            if (row == null) {
                continue;
            }
            failures.add(new InfrastructureResourceScanCoverageVO.FailureSource(
                    row.getLocatorConnectionId(),
                    row.getStatus() == null ? null : row.getStatus().name(),
                    row.getErrorCode() == null ? null : row.getErrorCode().name(),
                    row.getErrorSummary(),
                    row.getConsecutiveFailures()));
        }
        return new InfrastructureResourceScanCoverageVO(
                coverage.getRegisteredSourceCount(),
                coverage.getSuccessCount(),
                coverage.getPartialCount(),
                coverage.getFailedCount(),
                coverage.getUnscheduledCount(),
                failures);
    }

    /**
     * options facets 缓存 TTL：投影表由 reconcile 周期双写（5min）+ 启动对账，
     * 60s 缓存最多延迟一个小窗口；键 = origin + allowed 内容标识（@Value 逐字段
     * equals/hashCode，List 保序由 policy.registeredLocations 的 LinkedHashMap 保证；
     * 不用 32 位 List.hashCode——碰撞会把别的权限档 facets 串进来），不同权限档位
     * 结果互不串扰（仅按 origin 缓存会把全开 facets 泄露给受限用户）。
     * 命中时 0 查询（miss 分支才触投影 GROUP BY + EXISTS 半连接）。
     */
    private static final long OPTION_FACETS_TTL_MILLIS = 60_000L;
    private final Cache<String, AggregateEntry<OptionFacets>> optionFacetsCache =
            aggregateCache(4096, AGGREGATE_HARD_TTL_MILLIS);

    /** 无权组时的空 facets（fail-closed：等价旧 TrustedLocationFilter 1=0，不触投影查询）。 */
    private static final OptionFacets EMPTY_FACETS = new OptionFacets(0L,
            Collections.emptyList(), Collections.emptyList(), Collections.emptyList());

    private static final class OptionFacets {
        final long cachedAt;
        final List<String> environments;
        final List<InfrastructureProductType> products;
        final List<InfrastructureResourceType> resourceTypes;

        OptionFacets(long cachedAt, List<String> environments,
                List<InfrastructureProductType> products,
                List<InfrastructureResourceType> resourceTypes) {
            this.cachedAt = cachedAt;
            this.environments = environments;
            this.products = products;
            this.resourceTypes = resourceTypes;
        }
    }

    private OptionFacets optionFacets(List<InfrastructureAllowedLocation> allowed) {
        if (allowed.isEmpty()) {
            // 越权修复先例（Task 6）：无任何有权 location → 空 facets，不触投影查询
            return EMPTY_FACETS;
        }
        // 先 get 缓存、miss 才发 GROUP BY（含 EXISTS 半连接）——命中时 0 查询；
        // 过期或扫描标记陈旧时走 stale-while-revalidate，绝不因后台扫描打回冷扫。
        String cacheKey = authorizationScopeKey(runtime.origin(), allowed);
        return aggregateWithCache(
                optionFacetsCache,
                cacheKey,
                OPTION_FACETS_TTL_MILLIS,
                true,
                () -> computeOptionFacets(allowed),
                null);
    }

    private ComputedAggregate<OptionFacets> computeOptionFacets(
            List<InfrastructureAllowedLocation> allowed) {
        InfrastructureCatalogOrigin origin = runtime.origin();
        // 性能终局（V7）：源注册表预解析授权 source_key（毫秒级），facets 查询以
        // 单列 IN 数组下推 EXISTS（旧形态对 catalog 95 万行逐行评估坐标谓词）。
        List<String> authzSourceKeys = resolveAuthorizedSourceKeys(origin, allowed);
        if (authzSourceKeys.isEmpty()) {
            // 解析空集 = 无授权源（fail-closed）：空 facets，不触投影查询
            return ComputedAggregate.healthy(EMPTY_FACETS);
        }
        /* 2026-11-18：一个维度的 facet 失败不该让**整条筛选下拉全废**。
           线上实测：环境维度那条 `unnest(environments)` 聚合在 9 万行投影表上撞到 PG
           statement timeout，整条 /options 以 code=500 返回 —— 前端 optionsLoaded 永远 false，
           读数带四格全「—」、所有筛选下拉为空。改为按维度降级：失败维度退化为空列表并记 WARN。 */
        boolean[] degraded = {false};
        List<String> facetSourceKeys = allSourcesAuthorized(origin, authzSourceKeys)
                ? null : authzSourceKeys;
        CompletableFuture<List<InfrastructureFacetCountVO>> environmentsFuture =
                submitStatsQuery(() -> docMapper.selectEnvironmentFacet(origin, facetSourceKeys));
        CompletableFuture<List<InfrastructureFacetCountVO>> productsFuture =
                submitStatsQuery(() -> docMapper.selectProductFacet(origin, facetSourceKeys));
        CompletableFuture<List<InfrastructureFacetCountVO>> resourceTypesFuture =
                submitStatsQuery(() -> docMapper.selectResourceTypeFacet(origin, facetSourceKeys));
        OptionFacets computed = new OptionFacets(System.currentTimeMillis(),
                facetEnvironments(safeFacets(facetOrDegrade("environments", degraded,
                        () -> joinQuery(environmentsFuture)))),
                facetEnums(safeFacets(facetOrDegrade("products", degraded,
                        () -> joinQuery(productsFuture))),
                        InfrastructureProductType.class),
                facetEnums(safeFacets(facetOrDegrade("resourceTypes", degraded,
                        () -> joinQuery(resourceTypesFuture))),
                        InfrastructureResourceType.class));
        return new ComputedAggregate<>(computed, degraded[0]);
    }

    /**
     * 单个 facet 维度的降级包装：查询失败只影响这一维。
     *
     * <p>为什么不做成"整体重试"：环境维度的聚合是全表 unnest，重试只会再超时一次；
     * 而产品/资源类型两维往往几百毫秒就返回。把它们的可用性绑在一起是最坏的取舍。
     */
    private List<InfrastructureFacetCountVO> facetOrDegrade(
            String dimension,
            boolean[] degradedFlag,
            java.util.function.Supplier<List<InfrastructureFacetCountVO>> query) {
        try {
            return query.get();
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            if (degradedFlag != null && degradedFlag.length > 0) {
                degradedFlag[0] = true;
            }
            log.warn("[Infrastructure] {} facet 查询失败，本次该维度降级为空（其余维度不受影响）：{}",
                    dimension, ex.toString());
            return Collections.emptyList();
        }
    }

    private static List<InfrastructureFacetCountVO> safeFacets(
            List<InfrastructureFacetCountVO> facets) {
        if (facets == null) {
            throw internalError();
        }
        return facets;
    }

    private static List<String> facetEnvironments(
            List<InfrastructureFacetCountVO> facets) {
        List<String> result = new ArrayList<>(facets.size());
        for (InfrastructureFacetCountVO facet : facets) {
            if (facet == null || facet.getFacetValue() == null) {
                throw internalError();
            }
            result.add(facet.getFacetValue());
        }
        Collections.sort(result);
        return Collections.unmodifiableList(result);
    }

    /** facet 维度值 → 枚举（投影列由枚举 name() 写入，脏值视为内部错误而非静默丢项）。 */
    private static <T extends Enum<T>> List<T> facetEnums(
            List<InfrastructureFacetCountVO> facets, Class<T> type) {
        List<T> result = new ArrayList<>(facets.size());
        try {
            for (InfrastructureFacetCountVO facet : facets) {
                if (facet == null || facet.getFacetValue() == null) {
                    throw internalError();
                }
                result.add(Enum.valueOf(type, facet.getFacetValue()));
            }
        } catch (IllegalArgumentException invalidValue) {
            throw internalError();
        }
        result.sort(Comparator.comparing(Enum::name));
        return Collections.unmodifiableList(result);
    }

    @Override
    public PageResult<InfrastructureResourceGroupVO> search(
            InfrastructureResourceQuery query, InfrastructureAccessScope access) {
        requireView(access);
        NormalizedQuery normalized = normalizeQuery(query, access);
        List<InfrastructureAllowedLocation> allowed = filterAllowed(
                safeAllowedScope(policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.SEARCH,
                        normalized.resourceTypes)), normalized);
        if (allowed.isEmpty()) {
            // SQL 语义：无权限 location 时 TrustedLocationFilter 落 and 1 = 0 全挡
            return new PageResult<>(0L, Collections.<InfrastructureResourceGroupVO>emptyList());
        }
        // 权限下推（2.0.0 重构）：allowed 直传 mapper，EXISTS 半连接在服务端过滤——
        // 替代旧「authorizedIdentities 物化 identity 全集（跨网络拉取实测 8.6s，超 5s
        // statement_timeout 冷启动必超时）+ fullOpen 判定 + logical_identity IN 巨参数」。
        // 语义等价：identity 在授权集合 ⟺ 存在命中 TrustedLocation 坐标的活跃成员；
        // allowed 非空但无命中成员时 EXISTS 全 false，不泄露全库 total。
        //
        // 性能终局（V7）：坐标谓词不在大表逐行评估——先对源注册表（数百行）预解析
        // 授权 source_key 集合（毫秒级），EXISTS 以单列 IN 数组下推（实测 600-900ms
        // → 143ms）。解析空集 = 无授权源（fail-closed，等价旧 1=0 全挡，不泄露 total）。
        List<String> authzSourceKeys =
                resolveAuthorizedSourceKeys(runtime.origin(), allowed);
        // 2026-11-21 波7 K4（sourceIds 真接线）：按来源过滤 = 请求 sourceIds 与授权
        // key 集合**求交后替换**下推数组——EXISTS 半连接的 source_key IN 列表本身
        // 就是过滤器，单变量贯穿 count/selectPage/页装配（组卡环境/计数同口径收窄）。
        // 刻意不进 Router whereSql：内层 EXISTS 需要 catalog_origin 绑定参数走
        // (catalog_origin, active, logical_identity) 索引前缀，字符串拼接给不出。
        // 未授权/不存在的 id 交完即空集，走下方 fail-closed 空页（不泄露全库 total）。
        // 2026-11-21 波9 W-J3（位置健康过滤）：同判不进 Router whereSql——健康 EXISTS
        // 同样引用 #{origin} 绑定参数，走 mapper 绑定下推（见 SearchDocMapper
        // LocationHealthExists），且刻意不进 suggest/stats/facet（建议与 facet 计数
        // 不受用户过滤收窄——与 productTypes 等过滤口径一致，多选后其余选项计数不消失）。
        List<String> effectiveSourceKeys =
                restrictByRequestedSourceIds(authzSourceKeys, normalized.sourceIds);
        // 2026-11-28：停用来源不参与检索。此前 enabled=false 只写进 /sources 的展示字段，
        // 检索仍按授权集合照常下推——等于向接入方承诺了「停用即不匹配」却从未生效。
        // 用户判词「识别到下线就直接打标不再匹配」要求的就是这一步真生效。
        List<String> searchableSourceKeys = excludeDisabledSources(
                effectiveSourceKeys, sourceMatchRules);
        if (searchableSourceKeys.isEmpty()) {
            return new PageResult<>(0L, Collections.<InfrastructureResourceGroupVO>emptyList());
        }
        SearchQueryRouter.Filters filters = new SearchQueryRouter.Filters(
                enumNames(normalized.productTypes),
                enumNames(normalized.resourceTypes),
                normalized.environments,
                enumNames(normalized.structureStatuses),
                null,
                normalized.parentPath);
        SearchQueryRouter.Routed routed;
        try {
            routed = SearchQueryRouter.route(
                    normalized.keyword, toRouterMode(normalized.matchMode), filters);
        } catch (IllegalArgumentException rejectedLiteral) {
            // Router 白名单（标识符字符集）拒绝的关键词/过滤值——承接旧 escapeLike 防线，
            // 统一 INVALID_REQUEST（不再有 LIKE 转义路径）
            throw invalidRequest();
        }
        // 无依赖查询并行（2.0.0 性能终局）：count 与 selectPage 互不依赖——串行版
        // 本就是独立连接的两次查询（无共享快照），毫秒级 skew 语义等价；并行后
        // 耗时从两段网络往返压缩为一段。total 超限校验降级为「事后拒绝」：
        // selectPage 结果丢弃（防御路径无测试依赖其「不发出」语义）。
        // 2.0.13 keyset 分页：cursor 非空时走 display_name > :cursor（恒定 O(1)
        // 深页，OFFSET 1980=32ms → <5ms），仅字典序默认模式。
        // 二百四十四批 F：显式排序下推（用户列头意图优先于 BM25 打分序/字典序），
        // keyset 仅支持字典序，sortBy 存在时不启用。
        String userOrderBy = resourceOrderByOf(query.getSortBy(), query.getSortOrder());
        boolean keyset = normalized.cursor != null && !normalized.cursor.trim().isEmpty()
                && userOrderBy == null;
        /* 波16 W-C2（产线 2.0.117 实测 search 10.7s 残留病根）：count 与 page 并行
           自 2.0.0 已存在——10.7s 的真因是 count 撞 5s statement timeout（PG
           SQLState 57014 经 Spring PostgreSQL sql-error-codes 落入
           DataAccessResourceFailureCodes）被 readRetry 当「瞬时连接故障」原路重发，
           同一慢语句立即重发必再撞同一超时，count 侧 5s+5s 双倍等待。双重收口：
           ① readRetry 识别 57014 不再重发（见其裁决注释）；
           ② count 加独立短预算（辅助查询不该陪主查询吃满 5s）。SET LOCAL
              statement_timeout=1500 方案读码否决：mapper 查询走 SqlSessionTemplate
              autocommit 单语句、无事务边界可控，SET LOCAL 无落点；裸 SET 会污染
              Hikari 归还的池化连接（殃及后续无关语句）。Java 侧提交时刻起算的
              预算等价：count 与 page 同时起表，total 最多等 1.5s，预算耗尽即按
              W-C1 降级档收口（下界估算 + totalReliable=false），响应耗时 =
              max(page, ≤1.5s count) ≤ 5s；后台未竟 count 由池线程自行收尾。 */
        long countDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(
                searchCountBudgetMillis);
        // 无过滤默认查询复用热 catalog-stats 逻辑总数（避免首页对 200 万+ 物理行重跑慢 COUNT）
        Long warmUnfilteredTotal = (searchableSourceKeys.size() == authzSourceKeys.size()
                && isUnfilteredSearch(query, normalized))
                ? warmCatalogStatsLogicalTotal(runtime.origin(), allowed) : null;
        CompletableFuture<Long> totalFuture = warmUnfilteredTotal != null
                ? null
                : submitProjectionQuery(
                        () -> readRetry(() -> docMapper.count(
                                runtime.origin(), routed.whereSql, searchableSourceKeys,
                                normalized.locationHealthStates)));
        CompletableFuture<List<InfrastructureResourceSearchDoc>> pageFuture =
                submitProjectionQuery(() -> readRetry(() -> keyset
                        ? docMapper.selectPageKeyset(
                                runtime.origin(), routed.whereSql,
                                normalized.cursor.trim(), normalized.pageSize,
                                searchableSourceKeys, normalized.locationHealthStates)
                        : docMapper.selectPage(
                                runtime.origin(), routed.whereSql,
                                userOrderBy != null ? userOrderBy : routed.orderBySql,
                                offsetOf(normalized.pageNum, normalized.pageSize),
                                normalized.pageSize, searchableSourceKeys,
                                normalized.locationHealthStates)));
        /* 2026-11-22 波16 W-C1（产线实测 search 10.2s≈2×5s 双超时叠加）：join 顺序
           对调为 page→count——主查询超时仍走既有 500 语义（主数据不可降级），但
           **只等一次 5s**，不再先 join count 把响应拖到 count+page 双超时；count
           独立 try-catch 降级：失败 → total 退化为主查询行数的下界估算
           （offset+本页行数）+ totalReliable=false（PageResult 既有契约，MCP 工具层
           McpToolInvoker 已按该标记收口「翻完」判定）。读码核对前端
           （ResourceLocatorPage）：total 无 null 档且消费形态 `result.total || 0`——
           给 0 会误触「EXACT 空结果自动回退 CONTAINS」分支并强制回第 1 页；下界
           估算让分页器可用，「至少有这些」不冒充精确总数。估算不参与
           maxSearchGroups 校验（该校验只约束真实 COUNT，估算由内部分页参数上界
           封顶；keyset 场景 pageNum 是近似锚点）。 */
        List<InfrastructureResourceSearchDoc> page = safeDocs(joinQuery(pageFuture));
        Long counted = warmUnfilteredTotal;
        if (totalFuture != null) {
            try {
                counted = joinWithinBudget(totalFuture, countDeadlineNanos);
            } catch (TimeoutException countBudgetExpired) {
                log.warn("[Infrastructure] search count 超出 {}ms 预算，total 降级为本页"
                        + "下界估算（totalReliable=false，主查询结果不受影响）",
                        Long.valueOf(searchCountBudgetMillis));
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] search count 查询失败，total 降级为本页下界"
                        + "估算（totalReliable=false，主查询结果不受影响）：{}",
                        ex.toString());
            }
        }
        long total;
        boolean totalReliable;
        long lowerBound = (long) offsetOf(normalized.pageNum, normalized.pageSize) + page.size();
        if (counted != null) {
            if (counted < 0L || counted > maxSearchGroups) {
                throw invalidRequest();
            }
            if (warmUnfilteredTotal != null && counted < lowerBound) {
                total = lowerBound;
                totalReliable = false;
            } else {
                total = counted;
                totalReliable = true;
            }
        } else {
            total = lowerBound;
            totalReliable = false;
        }
        List<InfrastructureResourceGroupVO> records = page.isEmpty()
                ? Collections.<InfrastructureResourceGroupVO>emptyList()
                : assembleGroupVOs(runtime.origin(), page, allowed, searchableSourceKeys);
        PageResult<InfrastructureResourceGroupVO> searchResult =
                new PageResult<>(total, Collections.unmodifiableList(
                        decorateOwnerNames(records)));
        searchResult.setTotalReliable(totalReliable);
        return searchResult;
    }

    /**
     * 2026-11-22 V21：search 出参的负责人回填——页内 resourceKey 一次 IN 批查
     * note 表（主键探针，≤pageSize 行），@Value 不可变故走 withOwnerName 换副本。
     * mapper 未装配 / 空页 / 页内无标注行 → 原样返回（ownerName=null，前端以
     * 弱化占位渲染），不为查 note 增加任何失败面（查挂不拖垮列表）。
     */
    private List<InfrastructureResourceGroupVO> decorateOwnerNames(
            List<InfrastructureResourceGroupVO> records) {
        if (noteMapper == null || records.isEmpty()) {
            return records;
        }
        List<String> keys = new ArrayList<>(records.size());
        for (InfrastructureResourceGroupVO record : records) {
            if (record != null && record.getResourceKey() != null
                    && !keys.contains(record.getResourceKey())) {
                keys.add(record.getResourceKey());
            }
        }
        if (keys.isEmpty()) {
            return records;
        }
        Map<String, String> owners = new LinkedHashMap<>();
        try {
            List<InfrastructureResourceNote> rows = noteMapper.getByKeys(keys);
            if (rows != null) {
                for (InfrastructureResourceNote row : rows) {
                    if (row != null && row.getResourceKey() != null
                            && row.getOwnerName() != null) {
                        owners.put(row.getResourceKey(), row.getOwnerName());
                    }
                }
            }
        } catch (RuntimeException ex) {
            // 降级不拖垮列表：负责人是增强列，查挂时该列集体缺席优于整个列表 500
            log.warn("[Infrastructure] search 负责人回填降级（列表其余列不受影响）ex={}: {}",
                    ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return records;
        }
        if (owners.isEmpty()) {
            return records;
        }
        List<InfrastructureResourceGroupVO> decorated =
                new ArrayList<>(records.size());
        boolean changed = false;
        for (InfrastructureResourceGroupVO record : records) {
            String owner = record == null ? null
                    : owners.get(record.getResourceKey());
            decorated.add(owner == null ? record : record.withOwnerName(owner));
            changed |= owner != null;
        }
        return changed ? decorated : records;
    }

    /**
     * 2026-11-21 波7 K4：sourceIds 过滤的交集实现。请求列表为空=不过滤（原样返回
     * 授权集合）；非空时只保留被点名的授权 key——交集为空即「用户只要未授权/不存在
     * 的来源」，语义是空结果而非回退全量（fail-closed）。请求值只作 bind 参数参与
     * IN 列表比对，无拼接注入面；字符集不做校验（hex64 授权 key 天然滤掉垃圾值）。
     */
    private static List<String> restrictByRequestedSourceIds(
            List<String> authzSourceKeys, List<String> requestedSourceIds) {
        if (requestedSourceIds == null || requestedSourceIds.isEmpty()) {
            return authzSourceKeys;
        }
        List<String> effective = new ArrayList<>(authzSourceKeys.size());
        for (String key : authzSourceKeys) {
            if (requestedSourceIds.contains(key)) {
                effective.add(key);
            }
        }
        return Collections.unmodifiableList(effective);
    }

    /**
     * 剔除被显式停用的来源（{@code source-match-rules.<key>.enabled=false}）。
     *
     * <p>停用语义此前只体现在 {@code /sources} 的展示字段（{@code matchEnabled=false}），
     * 检索下推仍照常包含它——「停用」名不副实。此处让它在检索链路里真生效：
     * 停用来源不进入 {@code source_key IN (...)} 下推，其结果不再出现（来源本身仍可在
     * 来源目录看到并标为「已停用」，便于随时恢复）。
     *
     * <p>只认规则表里**显式**声明且 enabled=false 的 key；没有规则（未声明）的来源保持参与，
     * 避免「没配规则」被误读成「停用」。
     */
    static List<String> excludeDisabledSources(
            List<String> sourceKeys,
            Map<String, InfrastructureSourceMatchRule> rules) {
        if (sourceKeys == null || sourceKeys.isEmpty() || rules == null || rules.isEmpty()) {
            return sourceKeys;
        }
        List<String> effective = new ArrayList<>(sourceKeys.size());
        for (String key : sourceKeys) {
            InfrastructureSourceMatchRule rule = rules.get(key);
            if (rule != null && !rule.isEnabled()) {
                continue;
            }
            effective.add(key);
        }
        return effective.size() == sourceKeys.size()
                ? sourceKeys
                : Collections.unmodifiableList(effective);
    }

    /**
     * 投影表页装配（Task 6，N+1 根治点）：页内 identities 一次 IN 批查物理 locations
     * （取代逐组 authorizedGroupLocationsByIdentity 回表），按 identity 分组后复用
     * 权限过滤内核（active 复检 + matchesAllowed，语义与 SQL 路径一致）与 toGroup 装配。
     */
    private List<InfrastructureResourceGroupVO> assembleGroupVOs(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureResourceSearchDoc> page,
            List<InfrastructureAllowedLocation> allowed,
            List<String> authzSourceKeys) {
        List<String> pageIdentities = new ArrayList<>(page.size());
        for (InfrastructureResourceSearchDoc doc : page) {
            if (doc.getLogicalIdentity() != null) {
                pageIdentities.add(doc.getLogicalIdentity());
            }
        }
        if (pageIdentities.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, List<InfrastructureResourceCatalog>> locationsByIdentity =
                new LinkedHashMap<>();
        // 2.0.21：授权下推模式走 DISTINCT ON 去重查询（同位置多连接声明 11×→1，
        // 100 组页 8 万行→7 千行）；source_key IN 单射等价已覆盖 matchesAllowed
        // 的坐标复核，跳过 Java 复核。legacy allowed 路径保留全量行 + 复核语义。
        boolean pushdown = authzSourceKeys != null;
        for (InfrastructureResourceCatalog location : safeRows(
                readRetry(() -> pushdown
                        ? catalogMapper.selectActivePositionsByIdentities(
                                origin, pageIdentities, authzSourceKeys)
                        : catalogMapper.selectActiveByLogicalIdentities(
                                origin, pageIdentities)))) {
            if (!Boolean.TRUE.equals(location.getActive())
                    || (!pushdown && !matchesAllowed(location, allowed))) {
                continue;
            }
            // 复用 InfrastructureLogicalGroupMaintenanceService.logicalIdentityOf（同包既有实现，语义同生成列）
            locationsByIdentity.computeIfAbsent(
                    InfrastructureLogicalGroupMaintenanceService.logicalIdentityOf(location),
                    key -> new ArrayList<>()).add(location);
        }
        List<InfrastructureResourceGroupVO> records = new ArrayList<>(pageIdentities.size());
        for (String identity : pageIdentities) {
            List<InfrastructureResourceCatalog> locations = locationsByIdentity.get(identity);
            if (locations != null && !locations.isEmpty()) {
                records.add(toGroup(locations));
            }
        }
        return records;
    }

    /** 1 起页码 → 0 起 offset（页码/页大小各自下界钳 1，防 0/负数）。 */
    static int offsetOf(int pageNum, int pageSize) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.max(1, pageSize);
        return (safePage - 1) * safeSize;
    }

    private static SearchQueryRouter.Mode toRouterMode(InfrastructureMatchMode mode) {
        if (mode == null) {
            return null;
        }
        switch (mode) {
            case EXACT:
                return SearchQueryRouter.Mode.EXACT;
            case PREFIX:
                return SearchQueryRouter.Mode.PREFIX;
            default:
                return SearchQueryRouter.Mode.CONTAINS;
        }
    }

    private static List<String> enumNames(Collection<? extends Enum<?>> values) {
        List<String> names = new ArrayList<>(values.size());
        for (Enum<?> value : values) {
            names.add(value.name());
        }
        return names;
    }

    private static List<InfrastructureResourceSearchDoc> safeDocs(
            List<InfrastructureResourceSearchDoc> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    /**
     * Task 7：suggest 切投影表单查——{@code search_text @@@ pdb.phrase_prefix(ARRAY[#{keyword}])}
     * BM25 相关性 + pdb.score 排序，取代旧 prefix/contains 两段 LIKE 合并。SuggestVO 仅
     * 名称/类型/成员数（无位置字段），投影行直接产出无需回表；组级权限语义保留：
     * allowed 直传 mapper 以 EXISTS 半连接服务端下推（无权组不出现在建议里，
     * 防受限用户枚举目录）。
     *
     * <p>2026-11-22 结构化收窄：environments/productTypes 与主搜（normalizeQuery）
     * <b>同一套校验</b>——非法环境值 400（requireEnvironments）、prod 门禁同语义
     * （hasBoth / productionObservationEnabled，否则 403）、products 走枚举安全列表；
     * 非空过滤下推 mapper WHERE（environments 数组 any() OR / product_type IN，
     * 与 SearchQueryRouter.appendFilters 同款语义，但走 #{} 绑定而非白名单拼接——
     * 值域已被上面三道校验收敛）。两参全缺 = 行为零变化（null 归空列表，XML if
     * 省略过滤段），由 SearchFacetTests 契约钉住。</p>
     */
    @Override
    public List<InfrastructureResourceSuggestVO> suggest(
            String keyword,
            List<String> environments,
            List<InfrastructureProductType> productTypes,
            int limit,
            InfrastructureAccessScope access) {
        requireView(access);
        // 结构化收窄校验（与 normalizeQuery 同构，逐条同款）。null 归空列表：
        // 主搜 Query DTO 的这两维恒非 null（默认空 ArrayList），suggest 的可选参数
        // 缺省是 null——requireEnvironments/safeEnumList 对 null 按非法值拒绝（主搜
        // 的口径），不归一会把「不传过滤」误判成 400。
        List<String> normalizedEnvironments = requireEnvironments(
                environments == null ? Collections.<String>emptyList() : environments);
        if (normalizedEnvironments.contains("prod") && !hasBoth(access)
                && !(access != null && access.isViewAllowed()
                && policy.productionObservationEnabled())) {
            throw scopeForbidden();
        }
        List<InfrastructureProductType> normalizedProducts = safeEnumList(
                productTypes == null
                        ? Collections.<InfrastructureProductType>emptyList()
                        : productTypes);
        String normalized = keyword == null ? null : keyword.trim();
        if (normalized == null || normalized.isEmpty()) {
            return Collections.emptyList();
        }
        if (normalized.length() > MAX_KEYWORD_LENGTH
                || InfrastructureSafeText.hasIsoControl(normalized)
                || InfrastructureSafeText.isCredentialShaped(normalized)) {
            throw invalidRequest();
        }
        int boundedLimit = Math.min(MAX_SUGGEST_LIMIT, Math.max(1, limit));
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.SEARCH,
                        EnumSet.allOf(InfrastructureResourceType.class)));
        if (allowed.isEmpty()) {
            // 越权修复先例（Task 6）：无任何有权 location → 空建议（不下推会以全库建议泄露目录规模）
            return Collections.emptyList();
        }
        List<String> authzSourceKeys =
                resolveAuthorizedSourceKeys(runtime.origin(), allowed);
        if (authzSourceKeys.isEmpty()) {
            // V7 解析空集 = 无授权源（fail-closed）：空建议，不触 BM25 查询
            return Collections.emptyList();
        }
        List<InfrastructureResourceSearchDoc> docs = safeDocs(docMapper.suggest(
                runtime.origin(), phrasePrefixTokens(normalized),
                normalizedEnvironments.isEmpty() ? null : normalizedEnvironments,
                normalizedProducts.isEmpty() ? null : normalizedProducts,
                boundedLimit,
                authzSourceKeys));
        // 去重合并语义保留：不同 identity 的组可能共享同名 display_name（旧 SQL 按
        // logical_resource_name group by 的合并等价物），再截断 boundedLimit
        LinkedHashMap<String, InfrastructureResourceSuggestVO> merged = new LinkedHashMap<>();
        for (InfrastructureResourceSearchDoc doc : docs) {
            if (doc == null || doc.getDisplayName() == null) {
                continue;
            }
            InfrastructureResourceSuggestVO suggestion = new InfrastructureResourceSuggestVO();
            suggestion.setResourceName(doc.getDisplayName());
            suggestion.setResourceType(doc.getResourceType() == null
                    ? null : doc.getResourceType().name());
            suggestion.setMemberCount(doc.getMemberCount() == null
                    ? 0L : doc.getMemberCount());
            merged.putIfAbsent(suggestion.getResourceName(), suggestion);
        }
        List<InfrastructureResourceSuggestVO> result = new ArrayList<>(merged.values());
        return Collections.unmodifiableList(result.size() > boundedLimit
                ? result.subList(0, boundedLimit) : result);
    }

    /**
     * 2026-11-22 V21：读资源标注。门禁与 {@link #detail} 完全同构（view +
     * requirePersisted + 生产位置门禁 + 位置授权非空），一条链上三道——比 detail
     * 少一道都不行：少了位置授权，无权用户可凭 resourceKey 探测 prod 资源的存在
     * 与标注内容。未标注资源返回全 null 字段 VO（不是 404）——「没标注」是合法态。
     */
    @Override
    public InfrastructureResourceNoteVO getNote(
            String resourceKey, InfrastructureAccessScope access) {
        requireView(access);
        InfrastructureResourceCatalog persisted =
                requireNoteTarget(resourceKey, access);
        InfrastructureResourceNote note = noteMapper == null
                ? null : noteMapper.getByKey(persisted.getResourceKey());
        return toNoteVO(note, persisted.getResourceKey());
    }

    /**
     * 2026-11-22 V21：写资源标注。view + config 双权（requireActionAccess，与
     * verify/live-search 同族）。owner/note 均可 null（清空标注，行保留——编辑痕迹
     * 的抹除是删行语义，本模块不做）。updated_by 只来自安全上下文
     * （{@link InfraUser#getUsername}），签名上没有口子让调用方自带操作人。
     */
    @Override
    public InfrastructureResourceNoteVO upsertNote(
            String resourceKey, String ownerName, String note,
            InfrastructureAccessScope access) {
        requireActionAccess(access);
        InfrastructureResourceCatalog persisted =
                requireNoteTarget(resourceKey, access);
        if (noteMapper == null) {
            // 未装配 = 写无处落（窄构造用例）；诚实 500 而不是静默丢写
            throw internalError();
        }
        InfrastructureResourceNote row = new InfrastructureResourceNote();
        row.setResourceKey(persisted.getResourceKey());
        row.setOwnerName(noteText(ownerName, 128));
        row.setNote(noteText(note, 1024));
        row.setUpdatedBy(currentUsername());
        noteMapper.upsert(row);
        InfrastructureResourceNote persistedNote =
                noteMapper.getByKey(persisted.getResourceKey());
        return toNoteVO(persistedNote == null ? row : persistedNote,
                persisted.getResourceKey());
    }

    /** note 目标的三道门禁（与 detail 同构）：key 形态 → 存在性/active → 生产+位置授权。 */
    private InfrastructureResourceCatalog requireNoteTarget(
            String resourceKey, InfrastructureAccessScope access) {
        requireResourceKey(resourceKey);
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.DETAIL,
                        Collections.singleton(persisted.getResourceType())));
        policy.requireProductionLocation(
                persisted, InfrastructureCatalogAction.DETAIL, access);
        if (authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.DETAIL,
                access, true).isEmpty()) {
            throw sourceDisabled();
        }
        return persisted;
    }

    /** 标注文本归一：trim、空串归 null（清空）、超长/含控制字符拒绝（400）。 */
    private static String noteText(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength
                || InfrastructureSafeText.hasIsoControl(trimmed)) {
            throw invalidRequest();
        }
        return trimmed;
    }

    /** 操作人唯一来源（PlatformLinkServiceImpl#currentUsername 同款）；降级 null 不阻断写入。 */
    private String currentUsername() {
        if (securityContext == null) {
            return null;
        }
        InfraUser user = securityContext.currentUser();
        return user == null ? null : user.getUsername();
    }

    private static InfrastructureResourceNoteVO toNoteVO(
            InfrastructureResourceNote note, String resourceKey) {
        return new InfrastructureResourceNoteVO(
                resourceKey,
                note == null ? null : note.getOwnerName(),
                note == null ? null : note.getNote(),
                note == null ? null : note.getUpdatedBy(),
                instant(note == null ? null : note.getUpdatedAt()));
    }

    /* ══ 2026-11-22 波16 W-C1：聚合面（catalog-stats / instance-type-matrix /
       adoption-audit）60s 缓存 + 单飞防击穿。产线实报「进入页面加载关联资源非常
       卡顿」：实测 catalog-stats 8.4s / adoption-audit 11.2s+500 / matrix 2.4s——
       根因是共享库 IO 窒息下聚合 SQL 撞 starter 5s statement timeout。沿 optionFacets
       缓存判例（TTL 60s + ConcurrentHashMap + 键 = origin + allowed 内容标识——
       权限档互不串扰，仅按 origin 缓存会把全开结果泄露给受限用户；投影表 5min
       双写所以 60s 延迟可接受），miss 才查询。
       单飞：超时场景下并发同键请求若各自 miss 会重复发起同样的 5s 聚合，把连接池
       拖垮——per-key 锁（guard map + synchronized + double-check）让并发同键只
       计算一次，等待者在锁内复查缓存直接拿结果。降级返回（子聚合缺席形态）同样
       入缓存：窒息期反复重查只会加剧竞争（单飞只防并发不防串行），60s 窗口后
       自动重试；loader 抛异常（防御路径）才不落缓存。 ══ */
    private static final long AGGREGATE_CACHE_TTL_MILLIS = 60_000L;

    /**
     * 2026-11-26 克隆库实测（catalog 1.4M 行）：catalog-stats 单次重算 ~2.6s，60s TTL
     * 一过就同步重算，页面（resource-locator）被推到 3.0–4.2s。改为
     * <b>stale-while-revalidate</b>：过期条目立即返回旧值（VO 自带 generatedAtEpochMs，
     * 页面如实显示数据时刻），后台单飞刷新；超过硬上限（30min）或从未有过值才同步计算。
     * 刷新预算信号量 2，避免过期潮把共享库再压一遍。
     */
    private static final long AGGREGATE_HARD_TTL_MILLIS = 30 * 60_000L;
    private static final long DEGRADED_RETRY_BACKOFF_MILLIS = 15_000L;
    private final ExecutorService aggregateRefresher = Executors.newVirtualThreadPerTaskExecutor();
    private final java.util.concurrent.Semaphore aggregateRefreshLimiter =
            new java.util.concurrent.Semaphore(2);
    /** 后台 SWR 单飞去重集：同一缓存键同一时刻仅提交一个后台刷新任务，避免并发请求占满刷新信号量。 */
    private final Set<String> aggregateRefreshInFlight =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final long SOURCES_CACHE_TTL_MILLIS = 60_000L;
    private static final int MAX_SOURCES_CACHE_ENTRIES = 64;
    private static final long SOURCE_INSTANCE_NAMES_TTL_MILLIS = 5 * 60_000L;
    private static final int MAX_SOURCE_INSTANCE_NAMES_ENTRIES = 4096;
    private static final long TABLE_METADATA_CACHE_TTL_MILLIS = 60_000L;
    private static final int MAX_TABLE_METADATA_CACHE_ENTRIES = 1024;
    private static final long DETAIL_PANELS_CACHE_TTL_MILLIS = 30_000L;
    private static final int MAX_DETAIL_PANELS_CACHE_ENTRIES = 1024;
    private static final long DEFINITION_CACHE_TTL_MILLIS = 30_000L;
    private static final int MAX_DEFINITION_CACHE_ENTRIES = 1024;

    private final java.util.concurrent.atomic.AtomicLong sourceMatchRulesVersion =
            new java.util.concurrent.atomic.AtomicLong(0L);
    private final Cache<String, AggregateEntry<List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO>>> sourcesCache =
            aggregateCache(MAX_SOURCES_CACHE_ENTRIES, AGGREGATE_HARD_TTL_MILLIS);
    private final Cache<String, AggregateEntry<List<String>>> sourceInstanceNamesCache =
            aggregateCache(MAX_SOURCE_INSTANCE_NAMES_ENTRIES, SOURCE_INSTANCE_NAMES_TTL_MILLIS);
    private final Object sourceInstanceNamesLock = new Object();
    private final Cache<String, AggregateEntry<InfrastructureTableMetadataVO>> tableMetadataCache =
            aggregateCache(MAX_TABLE_METADATA_CACHE_ENTRIES, TABLE_METADATA_CACHE_TTL_MILLIS);
    private final Cache<String, AggregateEntry<io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO>> detailPanelsCache =
            aggregateCache(MAX_DETAIL_PANELS_CACHE_ENTRIES, DETAIL_PANELS_CACHE_TTL_MILLIS);
    private final Cache<String, AggregateEntry<io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO>> definitionCache =
            aggregateCache(MAX_DEFINITION_CACHE_ENTRIES, DEFINITION_CACHE_TTL_MILLIS);

    private final Cache<String, AggregateEntry<InfrastructureCatalogStatsVO>> catalogStatsCache =
            aggregateCache(4096, AGGREGATE_HARD_TTL_MILLIS);
    private final Cache<String, AggregateEntry<InfrastructureInstanceTypeMatrixVO>> instanceTypeMatrixCache =
            aggregateCache(4096, AGGREGATE_HARD_TTL_MILLIS);
    private final Cache<String, AggregateEntry<InfrastructureAdoptionAuditVO>> adoptionAuditCache =
            aggregateCache(4096, AGGREGATE_HARD_TTL_MILLIS);

    /**
     * 扫描或刷新完成后标记派生聚合为陈旧（SWR 零抖动）：
     *
     * <p>此前直接 {@code .clear()} 清空缓存，导致 5 分钟后台扫描刚结束时热缓存归零，
     * 紧随其后的首访用户被迫同步执行 206 万行 PG 全量扫描并在 IO 高热期撞超时
     * （「资源概览加载失败」根因）。现改为 {@link #markStale}：将 {@code cachedAt} 置 0、
     * 保留最近一份有效值供 Stale-While-Revalidate 在 &lt;5ms 内立即返回，同时后台单飞刷新。</p>
     */
    private void invalidateAggregateCaches() {
        invalidateAggregateCaches(true);
    }

    private void invalidateAggregateCaches(boolean clearInstanceNames) {
        resourceReadCache.invalidateAll();
        markStale(optionFacetsCache);
        markStale(catalogStatsCache);
        markStale(instanceTypeMatrixCache);
        markStale(adoptionAuditCache);
        markStale(sourcesCache);
        markStale(tableMetadataCache);
        markStale(detailPanelsCache);
        markStale(definitionCache);
        if (clearInstanceNames) {
            markStale(sourceInstanceNamesCache);
        }
    }

    /** 将缓存中所有条目置为软陈旧（cachedAt=0L），保留上次有效值与 refreshedAt 供 SWR 立即返回。 */
    static <T> void markStale(Cache<String, AggregateEntry<T>> cache) {
        if (cache == null || cache.estimatedSize() == 0) {
            return;
        }
        cache.asMap().replaceAll((key, entry) -> entry == null ? null
                : new AggregateEntry<>(0L, entry.refreshedAt, entry.value, entry.degraded, true));
    }

    private static <T> Cache<String, AggregateEntry<T>> aggregateCache(long maximumSize, long ttlMillis) {
        return Caffeine.newBuilder().maximumSize(maximumSize)
                .expireAfterWrite(ttlMillis, TimeUnit.MILLISECONDS).build();
    }

    private <T> T singleFlightTtl(Cache<String, AggregateEntry<T>> cache, String cacheKey,
            long ttlMillis, boolean forceRefresh, java.util.function.Supplier<T> loader) {
        return cache.asMap().compute(cacheKey, (key, current) ->
                !forceRefresh && aggregateEntryFresh(current, ttlMillis)
                        ? current : new AggregateEntry<>(System.currentTimeMillis(), loader.get())).value;
    }

    /** Explicit aggregate invalidation used by the refresh-all scheduler. */
    @Override
    public void invalidateAggregates() {
        invalidateAggregateCaches();
    }
    private final Semaphore statsQueryLimiter = new Semaphore(STATS_QUERY_PARALLELISM);
    /** 波16 W-C2：并行预算毫秒数（生产恒默认值；非 final 是为同包测试注资缩短
     *  预算避免单测实跑 6s——沿 AggregateEntry.cachedAt 非 final 测试注资判例）。 */
    long statsQueryBudgetMillis = STATS_QUERY_BUDGET_MILLIS;
    /** 同上：search count 预算（默认 1.5s；测试可缩短）。 */
    long searchCountBudgetMillis = SEARCH_COUNT_BUDGET_MILLIS;

    /** 缓存条目：cachedAt 非 final——TTL 过期测试反射推进用（同包）。 */
    static final class AggregateEntry<T> {
        volatile long cachedAt;
        final long refreshedAt;
        final T value;
        final boolean degraded;
        final boolean softStale;

        AggregateEntry(long cachedAt, T value) {
            this(cachedAt, cachedAt, value, false, false);
        }

        AggregateEntry(long cachedAt, long refreshedAt, T value, boolean degraded, boolean softStale) {
            this.cachedAt = cachedAt;
            this.refreshedAt = refreshedAt > 0L ? refreshedAt : cachedAt;
            this.value = value;
            this.degraded = degraded;
            this.softStale = softStale;
        }
    }

    /** 聚合计算结果及健康态标记：供降级不覆写健康缓存判据使用。 */
    private static final class ComputedAggregate<T> {
        final T value;
        final boolean degraded;

        ComputedAggregate(T value, boolean degraded) {
            this.value = value;
            this.degraded = degraded;
        }

        static <T> ComputedAggregate<T> healthy(T value) {
            return new ComputedAggregate<>(value, false);
        }
    }

    private static boolean aggregateEntryFresh(AggregateEntry<?> entry) {
        return aggregateEntryFresh(entry, AGGREGATE_CACHE_TTL_MILLIS);
    }

    private static boolean aggregateEntryFresh(AggregateEntry<?> entry, long ttlMillis) {
        return entry != null
                && entry.cachedAt > 0L
                && System.currentTimeMillis() - entry.cachedAt < ttlMillis;
    }

    private static boolean aggregateEntrySwrEligible(
            AggregateEntry<?> entry, long now, boolean allowZeroCachedAtSwr) {
        if (entry == null || entry.value == null) {
            return false;
        }
        long ageBase = entry.refreshedAt > 0L ? entry.refreshedAt : entry.cachedAt;
        if (entry.softStale) {
            return ageBase > 0L && now - ageBase < AGGREGATE_HARD_TTL_MILLIS;
        }
        if (entry.cachedAt == 0L) {
            return allowZeroCachedAtSwr && ageBase > 0L && now - ageBase < AGGREGATE_HARD_TTL_MILLIS;
        }
        return now - entry.cachedAt < AGGREGATE_HARD_TTL_MILLIS;
    }

    /**
     * 聚合面缓存内核：TTL 命中直返；软过期或 {@link #markStale} 后立即返回旧值并后台单飞刷新；
     * 仅冷启动或超过硬上限（30min）才同步计算。若刷新发生降级且硬 TTL 内已有上一份健康值，
     * 保留健康值并记录 WARN，绝不拿降级态覆写健康缓存。
     */
    private <T> T aggregateWithCache(Cache<String, AggregateEntry<T>> cache,
            String cacheKey, java.util.function.Supplier<T> loader) {
        return aggregateWithCache(cache, cacheKey, AGGREGATE_CACHE_TTL_MILLIS, false,
                () -> ComputedAggregate.healthy(loader.get()), null);
    }

    private <T> T aggregateWithCache(Cache<String, AggregateEntry<T>> cache,
            String cacheKey, long ttlMillis, boolean allowZeroCachedAtSwr,
            java.util.function.Supplier<ComputedAggregate<T>> loader, Consumer<T> onUpdated) {
        AggregateEntry<T> hit = cache.getIfPresent(cacheKey);
        if (aggregateEntryFresh(hit, ttlMillis)) return hit.value;
        if (aggregateEntrySwrEligible(hit, System.currentTimeMillis(), allowZeroCachedAtSwr)) {
            refreshAggregateAsync(cache, cacheKey, ttlMillis, loader, onUpdated);
            return hit.value;
        }
        return computeAggregate(cache, cacheKey, ttlMillis, loader, onUpdated);
    }

    private <T> T computeAggregate(Cache<String, AggregateEntry<T>> cache, String cacheKey,
            long ttlMillis, java.util.function.Supplier<ComputedAggregate<T>> loader,
            Consumer<T> onUpdated) {
        return cache.asMap().compute(cacheKey, (key, previous) -> {
            if (aggregateEntryFresh(previous, ttlMillis)) return previous;
            ComputedAggregate<T> computed = loader.get();
            long now = System.currentTimeMillis();
            if (computed.degraded && previous != null && !previous.degraded && previous.value != null
                    && now - previous.refreshedAt < AGGREGATE_HARD_TTL_MILLIS) {
                long backoffCachedAt = Math.max(1L,
                        now - AGGREGATE_CACHE_TTL_MILLIS + DEGRADED_RETRY_BACKOFF_MILLIS);
                return new AggregateEntry<>(backoffCachedAt, previous.refreshedAt,
                        previous.value, false, true);
            }
            if (!computed.degraded && onUpdated != null) {
                try { onUpdated.accept(computed.value); } catch (RuntimeException ignored) { }
            }
            return new AggregateEntry<>(now, now, computed.value, computed.degraded, false);
        }).value;
    }

    private <T> void refreshAggregateAsync(Cache<String, AggregateEntry<T>> cache,
            String cacheKey, long ttlMillis, java.util.function.Supplier<ComputedAggregate<T>> loader,
            Consumer<T> onUpdated) {
        if (!aggregateRefreshInFlight.add(cacheKey)) {
            return;
        }
        if (!aggregateRefreshLimiter.tryAcquire()) {
            aggregateRefreshInFlight.remove(cacheKey);
            return;
        }
        try {
            aggregateRefresher.submit(() -> {
                try { computeAggregate(cache, cacheKey, ttlMillis, loader, onUpdated); }
                catch (RuntimeException ex) {
                    log.warn("[Infrastructure] aggregate refresh failed key={} reason={}",
                            cacheKey, ex.toString());
                }
                finally { aggregateRefreshLimiter.release(); aggregateRefreshInFlight.remove(cacheKey); }
            });
        } catch (RuntimeException rejected) {
            aggregateRefreshLimiter.release();
            aggregateRefreshInFlight.remove(cacheKey);
        }
    }

    /**
     * 后台扫描完成后主动异步刷新默认（全权）目录统计并在健康更新后通过 SSE 广播
     * {@code CATALOG_STATS_UPDATED}；不会清空热缓存，失败或降级保留既有健康缓存。
     */
    public void refreshDefaultCatalogStatsAsync() {
        try {
            InfrastructureAccessScope all = new InfrastructureAccessScope(true, true);
            List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                    policy.allowedCatalogScope(
                            all, InfrastructureCatalogAction.SEARCH,
                            EnumSet.allOf(InfrastructureResourceType.class)));
            if (allowed.isEmpty()) {
                return;
            }
            InfrastructureCatalogOrigin origin = runtime.origin();
            String cacheKey = catalogStatsCacheKey(origin, allowed);
            catalogStatsCache.asMap().computeIfPresent(cacheKey, (key, entry) -> entry == null
                    ? null
                    : new AggregateEntry<>(0L, entry.refreshedAt, entry.value, entry.degraded, true));
            refreshAggregateAsync(
                    catalogStatsCache,
                    cacheKey,
                    AGGREGATE_CACHE_TTL_MILLIS,
                    () -> computeCatalogStatsWithHealth(origin, allowed),
                    this::publishCatalogStatsUpdated);
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] 默认目录统计后台刷新调度跳过: {}", ex.toString());
        }
    }

    /** 轻量内存态目录统计摘要（供 SSE 首帧 snapshot 使用，零 DB 查询）。 */
    public Map<String, Object> cachedCatalogStatsSummary() {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        AggregateEntry<InfrastructureCatalogStatsVO> best = null;
        for (AggregateEntry<InfrastructureCatalogStatsVO> entry : catalogStatsCache.asMap().values()) {
            if (entry == null || entry.value == null) {
                continue;
            }
            if (best == null || entry.refreshedAt > best.refreshedAt) {
                best = entry;
            }
        }
        if (best == null) {
            summary.put("catalogStatsCached", Boolean.FALSE);
            return summary;
        }
        summary.put("catalogStatsCached", Boolean.TRUE);
        summary.put("catalogStatsUpdatedAtEpochMs", Long.valueOf(best.refreshedAt));
        summary.put("catalogStatsStale",
                Boolean.valueOf(!aggregateEntryFresh(best, AGGREGATE_CACHE_TTL_MILLIS)));
        summary.put("catalogStatsDegraded", Boolean.valueOf(best.degraded));
        summary.put("catalogLogicalCount", Long.valueOf(best.value.getLogicalCount()));
        summary.put("catalogPhysicalCount", Long.valueOf(best.value.getPhysicalCount()));
        return summary;
    }

    private void publishCatalogStatsUpdated(InfrastructureCatalogStatsVO stats) {
        if (statusSseHub == null || stats == null) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("logicalCount", Long.valueOf(stats.getLogicalCount()));
        data.put("physicalCount", Long.valueOf(stats.getPhysicalCount()));
        data.put("updatedAtEpochMs", Long.valueOf(System.currentTimeMillis()));
        data.put("degraded", Boolean.FALSE);
        statusSseHub.publish(
                InfraEventType.CATALOG_STATS_UPDATED,
                new InfraEventMessage(InfraEventType.CATALOG_STATS_UPDATED, null, null, data));
    }

    private static String catalogStatsCacheKey(
            InfrastructureCatalogOrigin origin, List<InfrastructureAllowedLocation> allowed) {
        return "stats:" + authorizationScopeKey(origin, allowed);
    }

    /**
     * Task 7：catalogStats 切投影表唯一路径（GROUPING SETS 单查询，2.0.0 性能终局）。
     * 旧 5 聚合并行版实测 DB 侧 worker 竞争 900ms（每查询各扫一次半连接）；单查询
     * 一次扫描同时输出全部五个统计（维度列非空判定分组，见
     * InfrastructureCatalogStatsAggregateVO）。「聚合表未就绪降级物理表 GROUP BY」
     * 分支早已删除（Task 6 决策）；权限下推为 V7 源注册表预解析 source_key 数组。
     */
    @Override
    public InfrastructureCatalogStatsVO catalogStats(InfrastructureAccessScope access) {
        requireView(access);
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.SEARCH,
                        EnumSet.allOf(InfrastructureResourceType.class)));
        if (allowed.isEmpty()) {
            // 越权修复先例（Task 6）：无任何有权 location → 零计数（等价旧 TrustedLocationFilter
            // 1=0 语义），不触投影查询；恒定结果不占缓存
            return zeroStats();
        }
        // 波16 W-C1：60s 缓存 + 单飞 + SWR 零抖动（markStale 不清缓存，降级不覆写健康缓存）
        InfrastructureCatalogOrigin origin = runtime.origin();
        return aggregateWithCache(
                catalogStatsCache,
                catalogStatsCacheKey(origin, allowed),
                AGGREGATE_CACHE_TTL_MILLIS,
                true,
                () -> computeCatalogStatsWithHealth(origin, allowed),
                this::publishCatalogStatsUpdated);
    }

    /** 零值 stats（无权 location / 无授权源短路共用形状）：零计数 + 空列表，不触投影查询。 */
    private static InfrastructureCatalogStatsVO zeroStats() {
        InfrastructureCatalogStatsVO result = new InfrastructureCatalogStatsVO();
        result.setLogicalCount(0L);
        result.setPhysicalCount(0L);
        result.setTypeCounts(Collections.emptyList());
        result.setStructureCounts(Collections.emptyList());
        result.setProductTypeCounts(Collections.emptyList());
        result.setProductStructureCounts(Collections.emptyList());
        result.setEnvironmentCounts(Collections.emptyList());
        result.setMemberHistogram(emptyMemberHistogram());
        result.setProviderCounts(Collections.emptyList());
        result.setSourceReconcile(Collections.emptyList());
        result.setAdoptedGroupTotal(0L);
        return result;
    }

    private ComputedAggregate<InfrastructureCatalogStatsVO> computeCatalogStatsWithHealth(
            InfrastructureCatalogOrigin origin, List<InfrastructureAllowedLocation> allowed) {
        List<String> authzSourceKeys = resolveAuthorizedSourceKeys(origin, allowed);
        if (authzSourceKeys.isEmpty()) {
            // V7 解析空集 = 无授权源（fail-closed）：零计数，不触投影查询
            return ComputedAggregate.healthy(zeroStats());
        }
        List<String> statsSourceKeys = allSourcesAuthorized(origin, authzSourceKeys)
                ? null : authzSourceKeys;
        InfrastructureCatalogStatsVO result = new InfrastructureCatalogStatsVO();
        /* 波16 W-C1（兑现波7 挂账「stats 聚合超时降级 null 而非 500」）：主 GROUPING
           SETS 聚合独立降级——产线实测 8.4s 撞 5s statement timeout 把整条
           catalog-stats 炸成 500。核对前端降级档后定案（console/src/api/
           infrastructure.ts CatalogStats + LocatorHero.tsx）：主五维（logicalCount/
           physicalCount/typeCounts/structureCounts/productTypeCounts/
           productStructureCounts）前端**无 null 档**（stats.logicalCount.toLocaleString()
           与 typeCounts.map 直接消费，null 会 TypeError）——降级为**零值形态**（与上方
           无权短路分支同构：Hero 显 0、列漏斗空，不炸）；五扩维 api 类型注释已带
           显式 `| null` 降级档，维持既有独立 null 降级。行集非空时的形状违约（缺
           总计行/维度列 null）仍是 internalError 防御路径——不降级不缓存。 */
        /* 波16 W-C2（产线窒息实测首查 25s）：主 GROUPING SETS 与五扩维原为串行——
           各子查询撞 5s statement timeout 逐个叠加成 25s（缓存命中 0.035s 已生效，
           病在 miss 路径）。改并行：共享 projectionQueryExecutor 提交，并发闸
           见 STATS_QUERY_PARALLELISM（连接占用封顶，余量留主链）；mapper 代理
           线程安全（SqlSessionTemplate 每次调用独立 SqlSession/连接）。总耗时 =
           max(子查询) 而非 sum，各 5s 超时同时起表、以并行总预算封顶（预算内未
           返回的子维按 W-C1 降级档收口）。池拒绝（@PreDestroy 后）由提交包装
           退回调用线程串行——等价并行前路径，不新增异常面。 */
        long statsDeadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(
                statsQueryBudgetMillis);
        CompletableFuture<List<InfrastructureCatalogStatsAggregateVO>> mainFuture =
                submitStatsQuery(() -> docMapper.statsAggregate(origin, statsSourceKeys));
        CompletableFuture<List<InfrastructureCatalogStatsVO.EnvironmentCount>> environmentFuture =
                submitStatsQuery(() -> environmentCountsOrDegrade(origin, statsSourceKeys));
        CompletableFuture<List<InfrastructureCatalogStatsVO.MemberBucket>> memberFuture =
                submitStatsQuery(() -> memberHistogramOrDegrade(origin, statsSourceKeys));
        CompletableFuture<List<InfrastructureCatalogStatsVO.ProviderCount>> providerFuture =
                submitStatsQuery(() -> providerCountsOrDegrade(origin, statsSourceKeys));
        CompletableFuture<Long> adoptedFuture =
                submitStatsQuery(() -> adoptedGroupTotalOrDegrade(
                        origin, authzSourceKeys, statsSourceKeys == null));
        CompletableFuture<List<InfrastructureCatalogStatsVO.SourceReconcile>> reconcileFuture =
                submitStatsQuery(() -> sourceReconcileOrDegrade(origin, authzSourceKeys));
        List<InfrastructureCatalogStatsAggregateVO> rows;
        boolean mainDegraded = false;
        try {
            rows = safeStatsRows(joinWithinBudget(mainFuture, statsDeadlineNanos));
        } catch (InfrastructureCatalogException defensive) {
            // 行集 null → internalError（形状违约）：维持 500 且不落缓存，不参与降级
            throw defensive;
        } catch (TimeoutException budgetExpired) {
            log.warn("[Infrastructure] catalog-stats 主聚合超出并行预算，本次主五维降级"
                    + "零值形态（五扩维独立降级不受影响）");
            rows = Collections.emptyList();
            mainDegraded = true;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats 主聚合失败，本次主五维降级零值形态"
                            + "（五扩维独立降级不受影响）：{}", ex.toString());
            rows = Collections.emptyList();
            mainDegraded = true;
        }
        long logicalCount = 0L;
        Long physicalCount = null;
        List<InfrastructureCatalogStatsVO.TypeCount> typeCounts = new ArrayList<>();
        List<InfrastructureCatalogStatsVO.StructureCount> structureCounts = new ArrayList<>();
        List<InfrastructureCatalogStatsVO.ProductCount> productTypeCounts = new ArrayList<>();
        List<InfrastructureCatalogStatsVO.ProductStructureCount> productStructureCounts = new ArrayList<>();
        for (InfrastructureCatalogStatsAggregateVO row : rows) {
            if (row == null || row.getLogicalCount() == null) {
                throw internalError();
            }
            // 交叉行（product×structure 均非空）判定必须在单维行之前——
            // 否则会被 else-if 误归入 ProductCount（第四十九轮热力格）
            if (row.getProductType() != null && row.getStructureStatus() != null) {
                InfrastructureCatalogStatsVO.ProductStructureCount cross =
                        new InfrastructureCatalogStatsVO.ProductStructureCount();
                cross.setProductType(row.getProductType());
                cross.setStructureStatus(row.getStructureStatus());
                cross.setLogicalCount(row.getLogicalCount());
                productStructureCounts.add(cross);
            } else if (row.getResourceType() != null) {
                InfrastructureCatalogStatsVO.TypeCount typeCount =
                        new InfrastructureCatalogStatsVO.TypeCount();
                typeCount.setResourceType(row.getResourceType());
                typeCount.setLogicalCount(row.getLogicalCount());
                // 2026-11-21 波8 B3（typeCounts 物理数）：(resource_type) 分组集的
                // memberSum 即该类型物理成员总数——grouping sets 补集口径，零新查询。
                typeCount.setPhysicalCount(
                        row.getMemberSum() == null ? 0L : row.getMemberSum());
                typeCounts.add(typeCount);
            } else if (row.getStructureStatus() != null) {
                InfrastructureCatalogStatsVO.StructureCount structureCount =
                        new InfrastructureCatalogStatsVO.StructureCount();
                structureCount.setStructureStatus(row.getStructureStatus());
                structureCount.setLogicalCount(row.getLogicalCount());
                structureCounts.add(structureCount);
            } else if (row.getProductType() != null) {
                InfrastructureCatalogStatsVO.ProductCount productCount =
                        new InfrastructureCatalogStatsVO.ProductCount();
                productCount.setProductType(row.getProductType());
                productCount.setLogicalCount(row.getLogicalCount());
                productTypeCounts.add(productCount);
            } else {
                // 总计行：count(1) = 逻辑组数，sum(member_count) = 物理数
                // （投影非空时 () 分组必然出一行；空集时也出一行 count=0/sum=null）
                logicalCount = row.getLogicalCount();
                physicalCount = row.getMemberSum() == null ? 0L : row.getMemberSum();
            }
        }
        if (physicalCount == null) {
            if (!mainDegraded) {
                // 行集非空但总计行缺席 = mapper 契约违约（防御路径）：维持 500 且不落缓存
                throw internalError();
            }
            // 主聚合降级（空行集）：零值形态收尾（logicalCount 已 0、四列表已空）
            physicalCount = 0L;
        }
        // 展示顺序与旧 order by logicalCount desc 语义一致（GROUPING SETS 各分组集
        // 无法统一 SQL 排序，服务侧补排）
        typeCounts.sort(Comparator
                .comparingLong(InfrastructureCatalogStatsVO.TypeCount::getLogicalCount)
                .reversed());
        structureCounts.sort(Comparator
                .comparingLong(InfrastructureCatalogStatsVO.StructureCount::getLogicalCount)
                .reversed());
        productTypeCounts.sort(Comparator
                .comparingLong(InfrastructureCatalogStatsVO.ProductCount::getLogicalCount)
                .reversed());
        // 交叉行：产品名升序（格行稳定），同产品内按计数降序
        productStructureCounts.sort(Comparator
                .comparing(InfrastructureCatalogStatsVO.ProductStructureCount::getProductType)
                .thenComparing(Comparator
                        .comparingLong(InfrastructureCatalogStatsVO.ProductStructureCount::getLogicalCount)
                        .reversed()));
        result.setLogicalCount(logicalCount);
        result.setPhysicalCount(physicalCount);
        result.setTypeCounts(Collections.unmodifiableList(typeCounts));
        result.setStructureCounts(Collections.unmodifiableList(structureCounts));
        result.setProductTypeCounts(Collections.unmodifiableList(productTypeCounts));
        result.setProductStructureCounts(Collections.unmodifiableList(productStructureCounts));
        // 2026-11-21 波7 K4 / 波8 B3：五扩维（environmentCounts / memberHistogram /
        // providerCounts / 多源组全量计数 / 扫描计数对账三元组）——数据源为逻辑组表
        // 与扫描态表，与投影表分属多表无法并入 GROUPING SETS；各自带超时降级 null
        // （沿 facetOrDegrade 诚实降级判例——一个维度失败不该让整条 catalog-stats
        // 500）。波16 W-C2：上方已并行提交，这里按并行总预算 join——超预算的子维按
        // 该维失败同款降级 null（独立降级语义不变），不等满其 DB 侧超时。
        List<InfrastructureCatalogStatsVO.EnvironmentCount> envCounts =
                joinStatsExpansionOrDegrade("环境维", environmentFuture, statsDeadlineNanos);
        List<InfrastructureCatalogStatsVO.MemberBucket> memberHistogram =
                joinStatsExpansionOrDegrade("成员直方图", memberFuture, statsDeadlineNanos);
        List<InfrastructureCatalogStatsVO.ProviderCount> providerCounts =
                joinStatsExpansionOrDegrade("provider 维", providerFuture, statsDeadlineNanos);
        Long adoptedGroupTotal =
                joinStatsExpansionOrDegrade("多源组全量计数", adoptedFuture, statsDeadlineNanos);
        List<InfrastructureCatalogStatsVO.SourceReconcile> sourceReconcile =
                joinStatsExpansionOrDegrade("扫描计数对账", reconcileFuture, statsDeadlineNanos);
        result.setEnvironmentCounts(envCounts);
        result.setMemberHistogram(memberHistogram);
        result.setProviderCounts(providerCounts);
        result.setAdoptedGroupTotal(adoptedGroupTotal);
        result.setSourceReconcile(sourceReconcile);
        boolean degraded = mainDegraded
                || (groupMapper != null && (envCounts == null || memberHistogram == null || providerCounts == null))
                || adoptedGroupTotal == null
                || sourceReconcile == null;
        return new ComputedAggregate<>(result, degraded);
    }

    /** 直方图桶 label 常量（与 mapper selectMemberHistogram 的 bucket 序号一一对应）。 */
    private static final String[] MEMBER_BUCKET_LABELS = {
            "1", "2-4", "5-16", "17-64", "65-256", "257+"};

    /** 零值六桶（无授权源等短路路径用——桶序是契约，形状恒定不含糊）。 */
    private static List<InfrastructureCatalogStatsVO.MemberBucket> emptyMemberHistogram() {
        List<InfrastructureCatalogStatsVO.MemberBucket> buckets = new ArrayList<>(
                MEMBER_BUCKET_LABELS.length);
        for (String label : MEMBER_BUCKET_LABELS) {
            InfrastructureCatalogStatsVO.MemberBucket bucket =
                    new InfrastructureCatalogStatsVO.MemberBucket();
            bucket.setLabel(label);
            bucket.setGroupCount(0L);
            bucket.setMemberSum(0L);
            buckets.add(bucket);
        }
        return Collections.unmodifiableList(buckets);
    }

    /**
     * 2026-11-21 波7 K4：环境维全量计数（count=含该环境的逻辑组数）。走逻辑组表
     * string_to_array 路径（环境维曾在投影表 unnest 上撞 statement timeout，见
     * optionFacets 降级注释）。失败/未装配（groupMapper null）→ null：与「拿到过
     * 空列表」语义分开（契约：null=该维聚合失败，前端按缺席降级）。
     */
    private List<InfrastructureCatalogStatsVO.EnvironmentCount> environmentCountsOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            if (groupMapper == null) {
                return null;
            }
            List<InfrastructureFacetCountVO> rows = readRetry(() ->
                    groupMapper.selectEnvironmentGroupCounts(origin, authzSourceKeys));
            if (rows == null) {
                return null;
            }
            List<InfrastructureCatalogStatsVO.EnvironmentCount> counts =
                    new ArrayList<>(rows.size());
            for (InfrastructureFacetCountVO row : rows) {
                if (row == null || row.getFacetValue() == null) {
                    return null;
                }
                InfrastructureCatalogStatsVO.EnvironmentCount count =
                        new InfrastructureCatalogStatsVO.EnvironmentCount();
                count.setValue(row.getFacetValue());
                count.setCount(row.getFacetCount());
                counts.add(count);
            }
            return Collections.unmodifiableList(counts);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats 环境维聚合失败，本次该维降级 null"
                            + "（其余维度不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 2026-11-21 波7 K4：成员规模直方图（桶序 1/2-4/5-16/17-64/65-256/257+，恒输出
     * 六桶含零桶——桶序是前端渲染契约）。失败/未装配 → null（同上诚实降级）。
     */
    private List<InfrastructureCatalogStatsVO.MemberBucket> memberHistogramOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            if (groupMapper == null) {
                return null;
            }
            List<InfrastructureMemberHistogramRow> rows = readRetry(() ->
                    groupMapper.selectMemberHistogram(origin, authzSourceKeys));
            if (rows == null) {
                return null;
            }
            long[] groupCounts = new long[MEMBER_BUCKET_LABELS.length];
            long[] memberSums = new long[MEMBER_BUCKET_LABELS.length];
            for (InfrastructureMemberHistogramRow row : rows) {
                if (row == null || row.getBucket() < 1
                        || row.getBucket() > MEMBER_BUCKET_LABELS.length) {
                    return null;
                }
                groupCounts[row.getBucket() - 1] = row.getGroupCount();
                memberSums[row.getBucket() - 1] = row.getMemberSum();
            }
            List<InfrastructureCatalogStatsVO.MemberBucket> buckets =
                    new ArrayList<>(MEMBER_BUCKET_LABELS.length);
            for (int i = 0; i < MEMBER_BUCKET_LABELS.length; i++) {
                InfrastructureCatalogStatsVO.MemberBucket bucket =
                        new InfrastructureCatalogStatsVO.MemberBucket();
                bucket.setLabel(MEMBER_BUCKET_LABELS[i]);
                bucket.setGroupCount(groupCounts[i]);
                bucket.setMemberSum(memberSums[i]);
                buckets.add(bucket);
            }
            return Collections.unmodifiableList(buckets);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats 成员直方图聚合失败，本次该维降级 null"
                            + "（其余维度不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 2026-11-21 波8 B3（provider 维扩维）：provider_type 全量计数（逻辑组表
     * GROUP BY，环境维同款路径）。失败/未装配 → null（诚实降级，同上两维）。
     */
    private List<InfrastructureCatalogStatsVO.ProviderCount> providerCountsOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            if (groupMapper == null) {
                return null;
            }
            List<InfrastructureFacetCountVO> rows = readRetry(() ->
                    groupMapper.selectProviderGroupCounts(origin, authzSourceKeys));
            if (rows == null) {
                return null;
            }
            List<InfrastructureCatalogStatsVO.ProviderCount> counts =
                    new ArrayList<>(rows.size());
            for (InfrastructureFacetCountVO row : rows) {
                if (row == null || row.getFacetValue() == null) {
                    return null;
                }
                InfrastructureCatalogStatsVO.ProviderCount count =
                        new InfrastructureCatalogStatsVO.ProviderCount();
                count.setProviderType(row.getFacetValue());
                count.setCount(row.getFacetCount());
                counts.add(count);
            }
            return Collections.unmodifiableList(counts);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats provider 维聚合失败，本次该维降级 null"
                            + "（其余维度不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 2026-11-21 波8 B3（多源组全量计数）：HAVING count(distinct source_key)&gt;1
     * 的组数（只计数不取明细——审计抽屉的 200 组是截断视图，本读数回答截断前
     * 全量）。失败 → null（Long，与「拿到过 0」语义分开：0 是结论，null 是没算出）。
     */
    private Long adoptedGroupTotalOrDegrade(
            InfrastructureCatalogOrigin origin,
            List<String> authzSourceKeys,
            boolean allSourcesAuthorized) {
        try {
            if (allSourcesAuthorized) {
                Long projectedTotal = readRetry(() -> docMapper.selectAdoptedGroupTotal(origin));
                if (projectedTotal != null) {
                    return projectedTotal;
                }
            }
            return Long.valueOf(readRetry(() ->
                    catalogMapper.selectAdoptedGroupTotal(origin, authzSourceKeys)));
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats 多源组全量计数失败，本次该读数降级 null"
                            + "（其余维度不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 2026-11-21 波8 B3（扫描计数一致性对账）：per-source 对账装配——
     * scannedCount/catalogActiveCount/graceRetainedCount/scanStatus/errorCode 由 SQL 查出，
     * delta 与四态归因 reconcileStatus（MATCHED / PARTIAL_CAPPED / GRACE_RETAINED / DRIFT）
     * 以及人类可读 sourceLabel 由服务层计算。
     * 失败 → null（该观测缺席，前端不渲染对账区）。
     */
    private List<InfrastructureCatalogStatsVO.SourceReconcile> sourceReconcileOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            List<InfrastructureScanCountReconcileRow> rows = readRetry(() ->
                    scanStateMapper.selectCountReconciliation(origin, authzSourceKeys));
            if (rows == null) {
                return null;
            }
            List<InfrastructureCatalogStatsVO.SourceReconcile> reconciles =
                    new ArrayList<>(rows.size());
            for (InfrastructureScanCountReconcileRow row : rows) {
                if (row == null || row.getSourceKey() == null) {
                    return null;
                }
                long scannedCount = row.getScannedCount();
                long catalogActiveCount = row.getCatalogActiveCount();
                long graceRetainedCount = Math.max(0L, row.getGraceRetainedCount());
                long delta = scannedCount - catalogActiveCount;
                InfrastructureCatalogStatsVO.SourceReconcile reconcile =
                        new InfrastructureCatalogStatsVO.SourceReconcile();
                reconcile.setSourceKey(row.getSourceKey());
                reconcile.setSourceLabel(reconcileSourceLabel(row));
                reconcile.setProviderType(row.getProviderType());
                reconcile.setEnvironment(row.getEnvironment());
                reconcile.setScanStatus(row.getScanStatus());
                reconcile.setErrorCode(row.getErrorCode());
                reconcile.setScannedCount(scannedCount);
                reconcile.setCatalogActiveCount(catalogActiveCount);
                reconcile.setGraceRetainedCount(graceRetainedCount);
                reconcile.setDelta(delta);
                reconcile.setReconcileStatus(classifyReconcileStatus(
                        delta, row.getScanStatus(), scannedCount, catalogActiveCount, graceRetainedCount));
                reconciles.add(reconcile);
            }
            return Collections.unmodifiableList(reconciles);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] catalog-stats 扫描计数对账失败，本次该维降级 null"
                            + "（其余维度不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 扫描对账四态判定：
     * - MATCHED：delta == 0；
     * - PARTIAL_CAPPED：delta != 0 且 scanStatus=PARTIAL（超大源限流/部分扫描保留历史存量，属预期行为）；
     * - GRACE_RETAINED：delta < 0 且 scanStatus=SUCCESS 且 catalogActiveCount - graceRetainedCount == scannedCount
     *   （差值完全由宽限期待下线观察行解释，属预期行为）；
     * - DRIFT：其余真正存在未解释计数差异的源。
     */
    static String classifyReconcileStatus(
            long delta,
            String scanStatus,
            long scannedCount,
            long catalogActiveCount,
            long graceRetainedCount) {
        if (delta == 0L) {
            return InfrastructureCatalogStatsVO.SourceReconcile.STATUS_MATCHED;
        }
        if ("PARTIAL".equalsIgnoreCase(scanStatus)) {
            return InfrastructureCatalogStatsVO.SourceReconcile.STATUS_PARTIAL_CAPPED;
        }
        if (delta < 0L
                && "SUCCESS".equalsIgnoreCase(scanStatus)
                && catalogActiveCount - graceRetainedCount == scannedCount) {
            return InfrastructureCatalogStatsVO.SourceReconcile.STATUS_GRACE_RETAINED;
        }
        return InfrastructureCatalogStatsVO.SourceReconcile.STATUS_DRIFT;
    }

    /**
     * 对账行人类可读来源名（复用 sourceLabel 规则：productType · environment · registrationAlias；
     * 缺 productType 时退回 providerType · environment；全缺才用缩略 hash）。
     */
    static String reconcileSourceLabel(InfrastructureScanCountReconcileRow row) {
        StringBuilder label = new StringBuilder();
        boolean hasProduct = row.getProductType() != null && !row.getProductType().trim().isEmpty();
        if (hasProduct) {
            appendLabelSegment(label, row.getProductType());
            appendLabelSegment(label, row.getEnvironment());
            appendLabelSegment(label, row.getRegistrationAlias());
        } else {
            appendLabelSegment(label, row.getProviderType());
            appendLabelSegment(label, row.getEnvironment());
            appendLabelSegment(label, row.getRegistrationAlias());
        }
        if (label.length() > 0) {
            return label.toString();
        }
        String key = row.getSourceKey();
        return key.length() > 12 ? key.substring(0, 8) + "…" : key;
    }

    private static void appendLabelSegment(StringBuilder label, String raw) {
        if (raw == null) {
            return;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        if (label.length() > 0) {
            label.append(" · ");
        }
        label.append(trimmed);
    }

    /**
     * 2026-11-21 波7 K4：实例×资源类型交叉计数（热力矩阵）。单查询 catalog 事实表
     * GROUP BY instance_id, resource_type（授权 source_key IN 直连下推——本表自带
     * source_key 列，走 idx_infra_resource_catalog_origin_source）；instanceCount/
     * typeCount 与 cells 同源去重。授权空集 fail-closed 返回空矩阵。
     */
    @Override
    public InfrastructureInstanceTypeMatrixVO instanceTypeMatrix(
            InfrastructureAccessScope access) {
        requireView(access);
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.SEARCH,
                        EnumSet.allOf(InfrastructureResourceType.class)));
        if (allowed.isEmpty()) {
            return emptyMatrix();
        }
        // 波16 W-C1：60s 缓存 + 单飞（键含权限档，沿 optionFacets 判例）；产线实测
        // 2.4s 卡顿同源（共享库 IO 窒息撞 statement timeout）。
        return aggregateWithCache(instanceTypeMatrixCache,
                "matrix:" + authorizationScopeKey(runtime.origin(), allowed),
                () -> computeInstanceTypeMatrix(runtime.origin(), allowed));
    }

    /** 空矩阵（无权 location / 无授权源短路，与降级形态同构）：cells 空列表 + 零计数。 */
    private static InfrastructureInstanceTypeMatrixVO emptyMatrix() {
        InfrastructureInstanceTypeMatrixVO result = new InfrastructureInstanceTypeMatrixVO();
        result.setGeneratedAtEpochMs(System.currentTimeMillis());
        result.setCells(Collections.emptyList());
        result.setInstanceCount(0);
        result.setTypeCount(0);
        return result;
    }

    private InfrastructureInstanceTypeMatrixVO computeInstanceTypeMatrix(
            InfrastructureCatalogOrigin origin, List<InfrastructureAllowedLocation> allowed) {
        List<String> authzSourceKeys = resolveAuthorizedSourceKeys(origin, allowed);
        if (authzSourceKeys.isEmpty()) {
            // V7 解析空集 = 无授权源（fail-closed）：空矩阵，不触事实表查询
            return emptyMatrix();
        }
        InfrastructureInstanceTypeMatrixVO result = new InfrastructureInstanceTypeMatrixVO();
        result.setGeneratedAtEpochMs(System.currentTimeMillis());
        /* 波16 W-C1：矩阵查询独立降级——VO 无 available/errorCode 三态字段，降级
           形态 = 空列表 + WARN（矩阵是概览面，降级不 500；前端 InstanceTypeMatrixDrawer
           对空 cells 有既有空态「当前目录没有实例×类型的聚合数据」，不冒充数据）。
           mapper 返回 null / 行形状违约维持 internalError 防御路径（不降级不缓存）。 */
        List<InfrastructureInstanceTypeMatrixVO.Cell> cells;
        try {
            cells = readRetry(() ->
                    catalogMapper.selectInstanceTypeMatrix(origin, authzSourceKeys));
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] instance-type-matrix 聚合失败，本次降级空矩阵"
                            + "（概览面降级不 500）：{}", ex.toString());
            result.setCells(Collections.emptyList());
            result.setInstanceCount(0);
            result.setTypeCount(0);
            return result;
        }
        if (cells == null) {
            throw internalError();
        }
        Set<String> instances = new LinkedHashSet<>();
        Set<String> types = new LinkedHashSet<>();
        for (InfrastructureInstanceTypeMatrixVO.Cell cell : cells) {
            if (cell == null || cell.getInstanceId() == null
                    || cell.getResourceType() == null) {
                throw internalError();
            }
            instances.add(cell.getInstanceId());
            types.add(cell.getResourceType());
        }
        result.setCells(Collections.unmodifiableList(cells));
        result.setInstanceCount(instances.size());
        result.setTypeCount(types.size());
        return result;
    }

    /**
     * 2026-11-21 波7 K4：跨源收养审计。跨源组两步查询（组清单 HAVING
     * count(distinct source_key)&gt;1 上限 200+1 判 truncated → 组内按源聚合），
     * 孤儿嫌疑单查询（扫描态异常判据写死在 mapper SQL 注释：FAILED / 连续失败≥3 /
     * last_attempt_at null 或落后 24h，且活跃资源&gt;0）。全部只挂 view 权限 +
     * authzSourceKeys 下推；displayName 逻辑组表有则带、无则 null（不冒充）。
     *
     * <p>2026-11-22 翻页补缺：offset 与 200 上限配合的真翻页——组清单
     * LIMIT 上限+1 OFFSET offset；truncated 时 nextOffset=offset+200（前端
     * 「加载更多」按 nextCursor/nextOffset 形态回传取下一页，keyset 判例的
     * offset 同构）；排序双键（sourceCount desc + identity asc）稳定。</p>
     */
    @Override
    public InfrastructureAdoptionAuditVO adoptionAudit(
            int offset, InfrastructureAccessScope access) {
        if (offset < 0) {
            throw invalidRequest();
        }
        requireView(access);
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.SEARCH,
                        EnumSet.allOf(InfrastructureResourceType.class)));
        if (allowed.isEmpty()) {
            return emptyAudit();
        }
        // 波16 W-C1：60s 缓存 + 单飞。键含 offset（翻页形态：不同页不同结果，
        // 前端「加载更多」按 nextOffset 回传取页——同页窗内命中缓存，数据稳定）。
        return aggregateWithCache(adoptionAuditCache,
                "audit:" + authorizationScopeKey(runtime.origin(), allowed)
                        + ':' + offset,
                () -> computeAdoptionAudit(offset, runtime.origin(), allowed));
    }

    /** 空审计（无权 location / 无授权源短路共用形状）：两清单空 + 无翻页。 */
    private static InfrastructureAdoptionAuditVO emptyAudit() {
        InfrastructureAdoptionAuditVO result = new InfrastructureAdoptionAuditVO();
        result.setGeneratedAtEpochMs(System.currentTimeMillis());
        result.setAdoptedGroups(Collections.emptyList());
        result.setOrphanSuspects(Collections.emptyList());
        result.setTruncated(false);
        result.setNextOffset(null);
        result.setCandidatesUnconfirmed(0L);
        result.setShardPatternCounts(Collections.emptyList());
        return result;
    }

    private InfrastructureAdoptionAuditVO computeAdoptionAudit(
            int offset, InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        List<String> authzSourceKeys = resolveAuthorizedSourceKeys(origin, allowed);
        if (authzSourceKeys.isEmpty()) {
            // V7 解析空集 = 无授权源（fail-closed）：空审计，不触事实表查询
            return emptyAudit();
        }
        InfrastructureAdoptionAuditVO result = new InfrastructureAdoptionAuditVO();
        result.setGeneratedAtEpochMs(System.currentTimeMillis());
        /* 波16 W-C1（产线实测 11.2s+500）：审计主体三查（组清单 / 组内按源聚合 /
           孤儿嫌疑）各自独立降级——VO 无三态字段，降级形态 = 该清单空列表 +
           WARN（前端 ResourceDistributionDrawers 对两清单均有 `?? []` 空态防护，
           accumulated 模式空清单渲染既有空态，不冒充数据）；组清单失败时 truncated
           置 false / nextOffset 置 null（无「截断」可言，不误导「已加载全量」）。
           行形状违约维持 internalError 防御路径（不降级不缓存）。两观测读数沿
           波8 B3 既有独立 null 降级。 */
        CompletableFuture<List<InfrastructureAdoptionGroupRow>> groupRowsFuture =
                submitStatsQuery(() -> readRetry(() -> catalogMapper.selectAdoptionGroups(
                        origin, authzSourceKeys, ADOPTION_GROUP_LIMIT + 1, offset)));
        CompletableFuture<List<InfrastructureAdoptionAuditVO.OrphanSuspect>> orphansFuture =
                submitStatsQuery(() -> {
                    try {
                        return orphanSuspectsOf(origin, authzSourceKeys);
                    } catch (InfrastructureCatalogException defensive) {
                        throw defensive;
                    } catch (CancellationException cancelled) {
                        throw cancelled;
                    } catch (RuntimeException ex) {
                        log.warn("[Infrastructure] adoption-audit 孤儿嫌疑查询失败，本次该清单"
                                + "降级空列表（组清单不受影响）：{}", ex.toString());
                        return Collections.emptyList();
                    }
                });
        CompletableFuture<Long> candidatesFuture = submitStatsQuery(
                () -> candidatesUnconfirmedOrDegrade(origin, authzSourceKeys));
        CompletableFuture<List<InfrastructureAdoptionAuditVO.ShardPatternCount>> shardPatternsFuture = submitStatsQuery(
                () -> shardPatternCountsOrDegrade(origin, authzSourceKeys));

        // 第一步：组清单取 上限+1——多出一行即 truncated（不装全量，前端按契约标注）
        List<InfrastructureAdoptionGroupRow> groupRows;
        try {
            groupRows = joinQuery(groupRowsFuture);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] adoption-audit 组清单查询失败，本次该清单降级"
                    + "空列表（孤儿/观测不受影响）：{}", ex.toString());
            groupRows = Collections.emptyList();
        }
        if (groupRows == null) {
            throw internalError();
        }
        boolean truncated = groupRows.size() > ADOPTION_GROUP_LIMIT;
        List<InfrastructureAdoptionGroupRow> visibleGroups = truncated
                ? groupRows.subList(0, ADOPTION_GROUP_LIMIT) : groupRows;
        List<InfrastructureAdoptionAuditVO.AdoptedGroup> adoptedGroups =
                new ArrayList<>(visibleGroups.size());
        if (!visibleGroups.isEmpty()) {
            List<String> identities = new ArrayList<>(visibleGroups.size());
            for (InfrastructureAdoptionGroupRow row : visibleGroups) {
                if (row == null || row.getLogicalIdentity() == null) {
                    throw internalError();
                }
                identities.add(row.getLogicalIdentity());
            }
            // 第二步：组内按 (identity, source_key) 聚合（IN 列表 ≤ 上限，有界）
            Map<String, List<InfrastructureAdoptionSourceRow>> sourcesByIdentity =
                    new LinkedHashMap<>();
            try {
                List<InfrastructureAdoptionSourceRow> sourceRows = joinQuery(submitStatsQuery(
                        () -> readRetry(() -> catalogMapper.selectAdoptionSources(
                                origin, authzSourceKeys, identities))));
                for (InfrastructureAdoptionSourceRow row : sourceRows) {
                    if (row == null || row.getLogicalIdentity() == null) {
                        throw internalError();
                    }
                    sourcesByIdentity.computeIfAbsent(
                            row.getLogicalIdentity(), key -> new ArrayList<>()).add(row);
                }
            } catch (InfrastructureCatalogException defensive) {
                // 行形状违约 → internalError：维持 500 且不落缓存，不参与降级
                throw defensive;
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (RuntimeException ex) {
                // 组键保留、明细缺席：组骨架仍在（sources 空列表），不冒充成员数
                log.warn("[Infrastructure] adoption-audit 组内按源聚合失败，本次各组"
                        + "sources 降级空列表（组骨架保留）：{}", ex.toString());
            }
            for (InfrastructureAdoptionGroupRow group : visibleGroups) {
                InfrastructureAdoptionAuditVO.AdoptedGroup adopted =
                        new InfrastructureAdoptionAuditVO.AdoptedGroup();
                adopted.setLogicalKey(group.getLogicalIdentity());
                adopted.setDisplayName(group.getDisplayName());
                List<InfrastructureAdoptionAuditVO.SourceContrib> contribs =
                        new ArrayList<>();
                List<InfrastructureAdoptionSourceRow> rows =
                        sourcesByIdentity.get(group.getLogicalIdentity());
                if (rows != null) {
                    for (InfrastructureAdoptionSourceRow row : rows) {
                        InfrastructureAdoptionAuditVO.SourceContrib contrib =
                                new InfrastructureAdoptionAuditVO.SourceContrib();
                        contrib.setSourceKey(row.getSourceKey());
                        contrib.setProviderType(row.getProviderType());
                        contrib.setEnvironment(row.getEnvironment());
                        contrib.setMemberCount(row.getMemberCount());
                        contrib.setLastSeenAtEpochMs(
                                epochMillisOrNull(row.getLastSeenAt()));
                        contribs.add(contrib);
                    }
                }
                adopted.setSources(Collections.unmodifiableList(contribs));
                adoptedGroups.add(adopted);
            }
        }
        result.setAdoptedGroups(Collections.unmodifiableList(adoptedGroups));
        result.setOrphanSuspects(joinQuery(orphansFuture));
        result.setTruncated(truncated);
        // 翻页补缺：截断时给下一页起点（=本页 offset+上限）；翻完=null（旧后端
        // 契约兼容：truncated 仍独立存在，无 nextOffset 时前端走静态「已截断」标注）。
        result.setNextOffset(truncated
                ? Integer.valueOf(offset + ADOPTION_GROUP_LIMIT) : null);
        // 2026-11-21 波8 B3（聚合准确度观测）：未确认候选数 + 分片模式分布。
        // 两读数失败各自降级（null=观测缺席）——观测挂了不该让整条审计 500
        // （沿 catalog-stats 各维独立降级判例）。
        result.setCandidatesUnconfirmed(joinQuery(candidatesFuture));
        result.setShardPatternCounts(joinQuery(shardPatternsFuture));
        return result;
    }

    /**
     * 2026-11-21 波8 B3：findIsolatedShardPeers 反向统计——孤行 tier b 候选未确认数
     * （上界口径：后缀正则近似 classifier，见 mapper 注释）。失败 → null。
     */
    private Long candidatesUnconfirmedOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            return Long.valueOf(readRetry(() ->
                    catalogMapper.selectUnconfirmedShardCandidates(
                            origin, authzSourceKeys)));
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] adoption-audit 未确认候选统计失败，本次该读数降级 null"
                            + "（审计主体不受影响）：{}", ex.toString());
            return null;
        }
    }

    /**
     * 2026-11-21 波8 B3：分片模式分组分布（逻辑组表 GROUP BY shard_pattern，
     * null 归 NONE）。失败 → null。
     */
    private List<InfrastructureAdoptionAuditVO.ShardPatternCount> shardPatternCountsOrDegrade(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        try {
            if (groupMapper == null) {
                return null;
            }
            List<InfrastructureFacetCountVO> rows = readRetry(() ->
                    groupMapper.selectShardPatternCounts(origin, authzSourceKeys));
            if (rows == null) {
                return null;
            }
            List<InfrastructureAdoptionAuditVO.ShardPatternCount> counts =
                    new ArrayList<>(rows.size());
            for (InfrastructureFacetCountVO row : rows) {
                if (row == null || row.getFacetValue() == null) {
                    return null;
                }
                InfrastructureAdoptionAuditVO.ShardPatternCount count =
                        new InfrastructureAdoptionAuditVO.ShardPatternCount();
                count.setShardPattern(row.getFacetValue());
                count.setGroupCount(row.getFacetCount());
                counts.add(count);
            }
            return Collections.unmodifiableList(counts);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] adoption-audit 分片模式分布聚合失败，本次该维降级 null"
                            + "（审计主体不受影响）：{}", ex.toString());
            return null;
        }
    }

    /** 孤儿嫌疑装配：行→VO（LocalDateTime→epochMs，null 保留 null=从未扫描）。 */
    private List<InfrastructureAdoptionAuditVO.OrphanSuspect> orphanSuspectsOf(
            InfrastructureCatalogOrigin origin, List<String> authzSourceKeys) {
        // 超窗判据（与 mapper SQL 注释同口径）：now-24h，clock 可测注入
        LocalDateTime staleBefore = LocalDateTime.now(clock)
                .minusHours(ORPHAN_STALE_WINDOW_HOURS);
        List<InfrastructureAdoptionAuditVO.OrphanSuspect> suspects = new ArrayList<>();
        for (InfrastructureOrphanSuspectRow row : readRetry(() ->
                scanStateMapper.selectOrphanSuspects(
                        origin, authzSourceKeys, staleBefore))) {
            if (row == null || row.getSourceKey() == null) {
                throw internalError();
            }
            InfrastructureAdoptionAuditVO.OrphanSuspect suspect =
                    new InfrastructureAdoptionAuditVO.OrphanSuspect();
            suspect.setSourceKey(row.getSourceKey());
            suspect.setProviderType(row.getProviderType());
            suspect.setScanStatus(row.getScanStatus());
            suspect.setActiveResources(row.getActiveResources());
            suspect.setLastScanAtEpochMs(epochMillisOrNull(row.getLastAttemptAt()));
            suspects.add(suspect);
        }
        return Collections.unmodifiableList(suspects);
    }

    /** LocalDateTime（库内 UTC 语义，沿 instant() 判例）→ epoch millis；null 透传。 */
    private static Long epochMillisOrNull(LocalDateTime value) {
        return value == null ? null : Long.valueOf(
                value.toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    @Override
    public InfrastructureResourceDetailVO detail(
            String resourceKey, InfrastructureAccessScope access) {
        return detail(resourceKey, access, null);
    }

    @Override
    public InfrastructureResourceDetailVO detail(
            String resourceKey, InfrastructureAccessScope access, List<String> environments) {
        requireView(access);
        requireResourceKey(resourceKey);
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        Set<InfrastructureResourceType> requested =
                Collections.singleton(persisted.getResourceType());
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.DETAIL, requested));
        if (environments == null || environments.isEmpty()) {
            policy.requireProductionLocation(
                    persisted, InfrastructureCatalogAction.DETAIL, access);
        }
        List<InfrastructureResourceCatalog> locations = authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.DETAIL, access, true, environments);
        if (locations.isEmpty()) {
            throw sourceDisabled();
        }
        List<String> sourceKeys = new ArrayList<>();
        Map<String, String> sourceDisplayNames = new LinkedHashMap<>();
        List<InfrastructureResourceLocationVO> locationVOs = new ArrayList<>();
        for (InfrastructureResourceCatalog location : locations) {
            if (!sourceKeys.contains(location.getSourceKey())) {
                sourceKeys.add(location.getSourceKey());
            }
            sourceDisplayNames.putIfAbsent(
                    location.getSourceKey(), sourceDisplayName(location));
            locationVOs.add(toLocation(location));
        }
        final List<String> finalSourceKeys = sourceKeys;
        final List<InfrastructureResourceCatalog> finalLocations = locations;
        final String persistedKey = persisted.getResourceKey();
        final InfrastructureCatalogOrigin origin = runtime.origin();
        CompletableFuture<List<InfrastructureResourceScanState>> scanStatesFuture =
                submitProjectionQuery(() -> safeStates(
                        scanStateMapper.selectBySourceKeys(origin, finalSourceKeys)));
        CompletableFuture<InfrastructureResourceNote> noteFuture =
                submitProjectionQuery(() -> noteMapper == null
                        ? null : noteMapper.getByKey(persistedKey));
        CompletableFuture<List<InfrastructureResourceLocationHealthVO>> healthFuture =
                submitProjectionQuery(() -> locationHealth(finalLocations));
        CompletableFuture<List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO>> relatedFuture =
                submitProjectionQuery(() -> relatedConnections(finalSourceKeys, environments));

        List<InfrastructureResourceScanStateVO> states = new ArrayList<>();
        for (InfrastructureResourceScanState state : joinQuery(scanStatesFuture)) {
            if (state != null && sourceKeys.contains(state.getSourceKey())) {
                states.add(toState(
                        state, sourceDisplayNames.get(state.getSourceKey())));
            }
        }
        // 2026-11-22 V21：用户标注随行（缺席=null 不造默认）；mapper 未装配降级
        // null——relatedConnections 同款降级语义，detail 其余字段不受影响。
        InfrastructureResourceNote note = joinQuery(noteFuture);
        return new InfrastructureResourceDetailVO(
                toGroup(locations), structureVariants(locations), locationVOs,
                states, actionCapabilities(persisted, access),
                joinQuery(healthFuture),
                joinQuery(relatedFuture),
                note == null ? null : note.getOwnerName(),
                note == null ? null : note.getNote());
    }

    /**
     * 2026-11-21 波10 R184 资源→连接反查：按位置 source_key join 快照记录得出
     * 「引用该资源的连接」行（id/name/provider，V14 计数同域键、零新表）。
     *
     * <p><b>null 与空集契约（V14 resourceCount 同款）</b>：mapper 未装配/查询降级
     * 返回 null（反查不可得，前端不渲染连接区）；查询成功返回列表——空集是
     * 「确实没有连接引用」的结论。一个 source 可对应多条连接，全部列出并按
     * connection_id 去重。</p>
     */
    private List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO>
            relatedConnections(List<String> sourceKeys, List<String> environments) {
        Set<String> keys = new LinkedHashSet<>();
        for (String key : sourceKeys) {
            if (!blank(key)) {
                keys.add(key);
            }
        }
        if (snapshotMapper == null || keys.isEmpty()) {
            return null;
        }
        try {
            List<io.github.dengmeiluan.infra.entity.InfrastructureRelatedConnectionProjection> rows =
                    environments == null || environments.isEmpty()
                            ? snapshotMapper.selectPublishedConnectionsBySourceKeys(new ArrayList<>(keys))
                            : snapshotMapper.selectPublishedConnectionsBySourceKeysAndEnvironments(
                                    new ArrayList<>(keys), environments);
            if (rows == null) {
                return null;
            }
            List<io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO> result =
                    new ArrayList<>(rows.size());
            Set<String> seen = new LinkedHashSet<>();
            for (io.github.dengmeiluan.infra.entity.InfrastructureRelatedConnectionProjection row : rows) {
                if (row == null || row.getConnectionId() == null
                        || !seen.add(row.getConnectionId())) {
                    continue;
                }
                result.add(new io.github.dengmeiluan.infra.vo.InfrastructureRelatedConnectionVO(
                        row.getConnectionId(), row.getConnectionName(),
                        row.getProviderType()));
            }
            return Collections.unmodifiableList(result);
        } catch (RuntimeException ex) {
            // 2026-11-21 波10 P2-7：文案过 maskCredentialShaped（同族其余站点已包）——
            // ex.toString() 直拼时 message 若呈凭据形态（MySQL 拒绝形态等）会整条进日志
            log.warn("[Infrastructure] detail 反查关联连接降级 null（detail 其余字段不受影响）ex={}: {}",
                    ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return null;
        }
    }

    /**
     * 位置卡健康随行下发：alias 是出参键，dataId 是 join 键，两者不可互换——
     * registrationAlias 只存在于目录侧，快照记录没有该列；两侧真正共有的键是 dataId。
     * 前端 InfrastructureConnectionVO 不带 alias，所以配对只能在服务端完成。
     *
     * <p>只读取快照上已落库的健康字段，不调用 InfrastructureConnectionHealth.evaluate
     * 重算——健康判定的单一来源是快照轮转，此处重算会产生第二个真相。
     *
     * <p>一个 dataId 可登记多条连接（1.0.16 位置级查找连接返回集合即为此），
     * 下面按 alias 首行优先去重。首行之所以是「最坏态」，靠的是 SQL 里那段
     * 按健康严重度排序的 ORDER BY：那不是排版偏好，而是本方法的正确性前提，
     * 少了它，同一 dataId 上健康与故障并存时用户看到哪一条会由数据库返回顺序决定，
     * 真故障可能被健康兄弟行掩盖，且同一请求两次结果还可能不一致。
     */
    private List<InfrastructureResourceLocationHealthVO> locationHealth(
            List<InfrastructureResourceCatalog> locations) {
        Map<String, String> aliasByDataId = new LinkedHashMap<>();
        for (InfrastructureResourceCatalog location : locations) {
            String dataId = location.getDataId();
            String alias = location.getRegistrationAlias();
            if (!blank(dataId) && !blank(alias)) {
                aliasByDataId.putIfAbsent(dataId, alias);
            }
        }
        List<InfrastructureResourceLocationHealthVO> locationHealth = new ArrayList<>();
        if (snapshotMapper == null || aliasByDataId.isEmpty()) {
            return locationHealth;
        }
        List<InfrastructureConnectionSnapshotRecord> records = snapshotMapper
                .selectPublishedRecordsByDataIds(new ArrayList<>(aliasByDataId.keySet()));
        if (records == null) {
            return locationHealth;
        }
        Set<String> emitted = new LinkedHashSet<>();
        for (InfrastructureConnectionSnapshotRecord record : records) {
            if (record == null) {
                continue;
            }
            String alias = aliasByDataId.get(record.getDataId());
            // 查不到就不下发：前端 decorateLocationHealth 归 unregistered 并显示
            // 「未登记」，不留空白。
            if (alias == null || !emitted.add(alias)) {
                continue;
            }
            // nextActionLabel 不落库，由文案层从动作码现算（与 toConnectionVO 同款）。
            locationHealth.add(new InfrastructureResourceLocationHealthVO(
                    alias, record.getHealthState(), record.getHealthReasonText(),
                    InfrastructureHealthNarrative.nextActionLabel(
                            record.getHealthNextAction())));
        }
        return locationHealth;
    }

    /**
     * 缺陷 F 能力位：与 consoleLink()/verify() 执行路径同源的干跑判定，把
     * 「点了才报错」前移为「渲染即禁用」。逐道门槛与动作方法同序：权限 → 运行时
     * origin → 登记范围 → 生产策略 → provider 支持度；任一不过即给出稳定机器码，
     * 全部通过返回 null（放行）。只读判定，不构建 URI、不触碰数据面。
     */
    private InfrastructureResourceActionCapabilitiesVO actionCapabilities(
            InfrastructureResourceCatalog persisted, InfrastructureAccessScope access) {
        String consoleBlock = consoleLinkBlockReason(persisted, access);
        String verifyBlock = verifyBlockReason(persisted, access);
        return new InfrastructureResourceActionCapabilitiesVO(
                consoleBlock == null, consoleBlock, verifyBlock == null, verifyBlock,
                definitionKindOf(persisted), panelSupported(persisted));
    }

    /** 元信息面板能力位：注册表静态判定（产品+资源类型），未注入注册表时降级 false。 */
    private boolean panelSupported(InfrastructureResourceCatalog persisted) {
        return panelRegistry != null && panelRegistry.supports(
                persisted.getProductType(), persisted.getResourceType());
    }

    /**
     * 1.0.6 定义区能力位：与 topicConfigs()/indexMapping() 端点的 scanner 实现面严格同集——
     * KAFKA TOPIC → TOPIC_CONFIG、ES INDEX → INDEX_MAPPING；其余产品 null（前端不出定义
     * Tab）。新增 scanner 定义实现时必须同步此处，guardrail 测试锁死两集合一致。
     *
     * <p>2026-11-21 波8 R166 B4 判例（为何 RABBITMQ×QUEUE/EXCHANGE 与 ES×ALIAS/
     * DATA_STREAM **不**出现在这里）：definitionKind 驱动前端「定义」Tab 并按 kind 分发到
     * 上述三个懒加载端点——没有对应端点的 kind 是一个点了必报错而死 Tab（1.0.6
     * 「不出死 Tab」判例）。这四组资源的结构面（队列参数/消费者数/堆积、exchange 绑定、
     * 别名目标索引、数据流后备索引+时间字段）走的是**元信息面板 SPI**（detail/ 的
     * ResourceDetailPanelProvider，panelSupported 能力位自动点亮「元信息」Tab），
     * 数据面复用各自产品的面板客户端——那是 2026-09-04 产品化 SPI 立项时的既定分工：
     * 「与官方控制台对齐的元信息深度从这里出，不再往统一薄层 detail VO 上打补丁」。
     * 将来若给 scanner 补 definition 端点（如 RabbitMQ queue 参数 KV），再同步本方法。</p>
     */
    private static String definitionKindOf(InfrastructureResourceCatalog persisted) {
        if (persisted.getProductType() == InfrastructureProductType.KAFKA
                && persisted.getResourceType() == InfrastructureResourceType.TOPIC) {
            return "TOPIC_CONFIG";
        }
        if (persisted.getProductType() == InfrastructureProductType.KAFKA
                && persisted.getResourceType() == InfrastructureResourceType.CONSUMER_GROUP) {
            return "CONSUMER_GROUP_DETAIL";
        }
        if (persisted.getProductType() == InfrastructureProductType.ELASTICSEARCH
                && persisted.getResourceType() == InfrastructureResourceType.INDEX) {
            return "INDEX_MAPPING";
        }
        return null;
    }

    private String consoleLinkBlockReason(
            InfrastructureResourceCatalog persisted, InfrastructureAccessScope access) {
        String blocked = actionGateBlockReason(
                persisted, access, InfrastructureCatalogAction.CONSOLE_LINK);
        if (blocked != null) {
            return blocked;
        }
        if (persisted.getProviderType() != InfrastructureProviderType.ALIYUN
                && persisted.getProviderType()
                != InfrastructureProviderType.SELF_HOSTED) {
            return "PROVIDER_UNSUPPORTED";
        }
        return null;
    }

    private String verifyBlockReason(
            InfrastructureResourceCatalog persisted, InfrastructureAccessScope access) {
        String blocked = actionGateBlockReason(
                persisted, access, InfrastructureCatalogAction.VERIFY);
        if (blocked != null) {
            return blocked;
        }
        if (persisted.getProviderType() == InfrastructureProviderType.SELF_HOSTED) {
            return "PROVIDER_UNSUPPORTED";
        }
        return null;
    }

    private String actionGateBlockReason(
            InfrastructureResourceCatalog persisted, InfrastructureAccessScope access,
            InfrastructureCatalogAction action) {
        if (access == null || !access.isViewAllowed() || !access.isConfigAllowed()) {
            return "NO_PERMISSION";
        }
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return "SOURCE_DISABLED";
        }
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(access, action,
                        Collections.singleton(persisted.getResourceType())));
        if (!matchesAllowed(persisted, allowed)) {
            return "SOURCE_DISABLED";
        }
        try {
            policy.requireProductionLocation(persisted, action, access);
        } catch (InfrastructureCatalogException exception) {
            // 权限已在第一道独立判定，这里的 SCOPE_FORBIDDEN 只能来自生产/环境策略门
            return exception.getErrorCode()
                    == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN
                    ? "PROD_RESTRICTED" : "SOURCE_DISABLED";
        }
        return null;
    }

    @Override
    public InfrastructureTableMetadataVO tableMetadata(
            String resourceKey,
            String structureVariantId,
            InfrastructureAccessScope access) {
        return tableMetadata(resourceKey, structureVariantId, null, access);
    }

    /**
     * 2026-11-27：按环境取表结构（跨环境对比）。族内选位置后按 environment 过滤——
     * null/空保持原 fail-over 行为；非空只在目标环境里选，无匹配 → SOURCE_DISABLED。
     */
    @Override
    public InfrastructureTableMetadataVO tableMetadata(
            String resourceKey,
            String structureVariantId,
            String environment,
            InfrastructureAccessScope access) {
        requireView(access);
        runtime.requireRealProviderAction();
        requireResourceKey(resourceKey);
        String normalizedVariant = normalizeOptionalStructureVariantId(structureVariantId);
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        if (persisted.getResourceType() != InfrastructureResourceType.TABLE) {
            // 缓存里类型不符（目录在 TTL 内被重建/换键）→ 回源一次再判，避免拿旧行拒绝新对象
            persistedRows.remove(runtime.origin().name() + ':' + resourceKey);
            persisted = requirePersisted(resourceKey);
        }
        if (persisted.getResourceType() != InfrastructureResourceType.TABLE) {
            throw invalidRequest();
        }
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.DETAIL,
                        Collections.singleton(InfrastructureResourceType.TABLE)));
        policy.requireProductionLocation(
                persisted, InfrastructureCatalogAction.DETAIL, access);
        List<InfrastructureResourceCatalog> allLocations = authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.DETAIL,
                access, true);
        if (allLocations.isEmpty()) {
            throw sourceDisabled();
        }
        List<InfrastructureResourceCatalog> locations =
                filterLocationsByEnvironment(allLocations, environment);
        if (locations.isEmpty()) {
            throw environmentUnavailable(environment, allLocations);
        }
        String resolvedVariantId = normalizedVariant != null
                ? normalizedVariant : pickPrimaryStructureVariantId(locations);
        InfrastructureResourceCatalog representative = null;
        String fullFingerprint = null;
        boolean placeholderVariant = UNFINGERPRINTED_VARIANT.equals(resolvedVariantId);
        List<InfrastructureResourceCatalog> candidates = new ArrayList<>();
        for (InfrastructureResourceCatalog location : locations) {
            String fingerprint = location.getStructureFingerprint();
            // 占位变体与 structureVariants 分组严格同口径：null/blank 指纹归占位桶
            if (placeholderVariant
                    ? fingerprint != null && !fingerprint.trim().isEmpty()
                    : fingerprint == null || !fingerprint.startsWith(resolvedVariantId)) {
                continue;
            }
            if (fullFingerprint != null && !fullFingerprint.equals(fingerprint)) {
                throw internalError();
            }
            fullFingerprint = fingerprint;
            if (representative == null) {
                representative = location;
            }
            candidates.add(location);
        }
        if (representative == null) {
            throw resourceNotFound();
        }
        String cacheKey = buildLiveCacheKey(
                "table-metadata", runtime.origin(), resourceKey,
                resolvedVariantId, environment, candidates);
        // 多源容错（产线实锤 2026-08-14）+ 60s 短 TTL 单飞缓存：重复请求 <20ms，失败不入缓存。
        return singleFlightTtl(
                tableMetadataCache,
                cacheKey,
                TABLE_METADATA_CACHE_TTL_MILLIS,
                false,
                () -> withLocationFailover(candidates, candidate -> scannerRegistry
                        .require(candidate.getProductType())
                        .tableMetadata(verificationSource(candidate), InfrastructureVerificationTarget.builder()
                                .resourceKey(candidate.getResourceKey())
                                .productType(candidate.getProductType())
                                .resourceType(InfrastructureResourceType.TABLE)
                                .resourceName(candidate.getResourceName())
                                .parentPath(candidate.getParentPath())
                                .build())));
    }

    @Override
    public InfrastructureTableSchemaDiffVO tableSchemaDiff(
            String resourceKey,
            String leftEnvironment,
            String rightEnvironment,
            String leftVariantId,
            String rightVariantId,
            InfrastructureAccessScope access) {
        requireView(access);
        runtime.requireRealProviderAction();
        requireResourceKey(resourceKey);
        CompletableFuture<InfrastructureTableMetadataVO> leftFuture = submitProjectionQuery(
                () -> tableMetadata(resourceKey, leftVariantId, leftEnvironment, access));
        CompletableFuture<InfrastructureTableMetadataVO> rightFuture = submitProjectionQuery(
                () -> tableMetadata(resourceKey, rightVariantId, rightEnvironment, access));
        InfrastructureTableMetadataVO leftMeta = joinQuery(leftFuture);
        InfrastructureTableMetadataVO rightMeta = joinQuery(rightFuture);
        return computeTableSchemaDiff(leftMeta, rightMeta);
    }

    static InfrastructureTableSchemaDiffVO computeTableSchemaDiff(
            InfrastructureTableMetadataVO leftMeta,
            InfrastructureTableMetadataVO rightMeta) {
        InfrastructureTableSchemaDiffVO.ColumnDiff columnDiff = diffColumns(
                leftMeta == null ? null : leftMeta.getColumns(),
                rightMeta == null ? null : rightMeta.getColumns());
        InfrastructureTableSchemaDiffVO.IndexDiff indexDiff = diffIndexes(
                leftMeta == null ? null : leftMeta.getIndexes(),
                rightMeta == null ? null : rightMeta.getIndexes());
        Long rowCountDiff = (leftMeta != null && rightMeta != null
                && leftMeta.getEstimatedRows() != null && rightMeta.getEstimatedRows() != null)
                ? Long.valueOf(rightMeta.getEstimatedRows().longValue()
                        - leftMeta.getEstimatedRows().longValue())
                : null;
        Long storageBytesDiff = (leftMeta != null && rightMeta != null
                && leftMeta.getTotalBytes() != null && rightMeta.getTotalBytes() != null)
                ? Long.valueOf(rightMeta.getTotalBytes().longValue()
                        - leftMeta.getTotalBytes().longValue())
                : null;
        boolean identical = columnDiff.getAdded().isEmpty()
                && columnDiff.getRemoved().isEmpty()
                && columnDiff.getChanged().isEmpty()
                && indexDiff.getAdded().isEmpty()
                && indexDiff.getRemoved().isEmpty()
                && indexDiff.getChanged().isEmpty();
        List<String> ddlDiffLines = diffDdlLines(
                leftMeta == null ? null : leftMeta.getDdl(),
                rightMeta == null ? null : rightMeta.getDdl());
        return new InfrastructureTableSchemaDiffVO(
                leftMeta, rightMeta, columnDiff, indexDiff,
                rowCountDiff, storageBytesDiff, identical, ddlDiffLines);
    }

    private static InfrastructureTableSchemaDiffVO.ColumnDiff diffColumns(
            List<InfrastructureTableColumnVO> leftCols,
            List<InfrastructureTableColumnVO> rightCols) {
        Map<String, InfrastructureTableColumnVO> leftMap = new LinkedHashMap<String, InfrastructureTableColumnVO>();
        if (leftCols != null) {
            for (InfrastructureTableColumnVO col : leftCols) {
                if (col != null && col.getName() != null) {
                    leftMap.put(col.getName().toLowerCase(Locale.ROOT), col);
                }
            }
        }
        Map<String, InfrastructureTableColumnVO> rightMap = new LinkedHashMap<String, InfrastructureTableColumnVO>();
        if (rightCols != null) {
            for (InfrastructureTableColumnVO col : rightCols) {
                if (col != null && col.getName() != null) {
                    rightMap.put(col.getName().toLowerCase(Locale.ROOT), col);
                }
            }
        }
        List<InfrastructureTableColumnVO> added = new ArrayList<InfrastructureTableColumnVO>();
        List<InfrastructureTableColumnVO> removed = new ArrayList<InfrastructureTableColumnVO>();
        List<InfrastructureTableSchemaDiffVO.ColumnChange> changed =
                new ArrayList<InfrastructureTableSchemaDiffVO.ColumnChange>();
        for (Map.Entry<String, InfrastructureTableColumnVO> entry : rightMap.entrySet()) {
            InfrastructureTableColumnVO left = leftMap.get(entry.getKey());
            InfrastructureTableColumnVO right = entry.getValue();
            if (left == null) {
                added.add(right);
            } else {
                List<String> diffFields = changedColumnFields(left, right);
                if (!diffFields.isEmpty()) {
                    changed.add(new InfrastructureTableSchemaDiffVO.ColumnChange(
                            right.getName(), left, right, diffFields));
                }
            }
        }
        for (Map.Entry<String, InfrastructureTableColumnVO> entry : leftMap.entrySet()) {
            if (!rightMap.containsKey(entry.getKey())) {
                removed.add(entry.getValue());
            }
        }
        return new InfrastructureTableSchemaDiffVO.ColumnDiff(added, removed, changed);
    }

    private static List<String> changedColumnFields(
            InfrastructureTableColumnVO left, InfrastructureTableColumnVO right) {
        List<String> fields = new ArrayList<String>();
        if (!Objects.equals(normalizeText(left.getType()), normalizeText(right.getType()))) {
            fields.add("type");
        }
        if (!Objects.equals(left.getLength(), right.getLength())) {
            fields.add("length");
        }
        if (!Objects.equals(left.getPrecision(), right.getPrecision())) {
            fields.add("precision");
        }
        if (!Objects.equals(left.getScale(), right.getScale())) {
            fields.add("scale");
        }
        if (left.isNullable() != right.isNullable()) {
            fields.add("nullable");
        }
        if (!Objects.equals(left.getDefaultValue(), right.getDefaultValue())) {
            fields.add("defaultValue");
        }
        if (!Objects.equals(left.getPrimaryKeyPosition(), right.getPrimaryKeyPosition())) {
            fields.add("primaryKeyPosition");
        }
        if (left.isGenerated() != right.isGenerated()) {
            fields.add("generated");
        }
        if (left.isAutoIncrement() != right.isAutoIncrement()) {
            fields.add("autoIncrement");
        }
        if (!Objects.equals(left.getComment(), right.getComment())) {
            fields.add("comment");
        }
        return fields;
    }

    private static InfrastructureTableSchemaDiffVO.IndexDiff diffIndexes(
            List<InfrastructureTableIndexVO> leftIndexes,
            List<InfrastructureTableIndexVO> rightIndexes) {
        Map<String, InfrastructureTableIndexVO> leftMap = new LinkedHashMap<String, InfrastructureTableIndexVO>();
        if (leftIndexes != null) {
            for (InfrastructureTableIndexVO idx : leftIndexes) {
                if (idx != null && idx.getName() != null) {
                    leftMap.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        Map<String, InfrastructureTableIndexVO> rightMap = new LinkedHashMap<String, InfrastructureTableIndexVO>();
        if (rightIndexes != null) {
            for (InfrastructureTableIndexVO idx : rightIndexes) {
                if (idx != null && idx.getName() != null) {
                    rightMap.put(idx.getName().toLowerCase(Locale.ROOT), idx);
                }
            }
        }
        List<InfrastructureTableIndexVO> added = new ArrayList<InfrastructureTableIndexVO>();
        List<InfrastructureTableIndexVO> removed = new ArrayList<InfrastructureTableIndexVO>();
        List<InfrastructureTableSchemaDiffVO.IndexChange> changed =
                new ArrayList<InfrastructureTableSchemaDiffVO.IndexChange>();
        for (Map.Entry<String, InfrastructureTableIndexVO> entry : rightMap.entrySet()) {
            InfrastructureTableIndexVO left = leftMap.get(entry.getKey());
            InfrastructureTableIndexVO right = entry.getValue();
            if (left == null) {
                added.add(right);
            } else {
                List<String> diffFields = changedIndexFields(left, right);
                if (!diffFields.isEmpty()) {
                    changed.add(new InfrastructureTableSchemaDiffVO.IndexChange(
                            right.getName(), left, right, diffFields));
                }
            }
        }
        for (Map.Entry<String, InfrastructureTableIndexVO> entry : leftMap.entrySet()) {
            if (!rightMap.containsKey(entry.getKey())) {
                removed.add(entry.getValue());
            }
        }
        return new InfrastructureTableSchemaDiffVO.IndexDiff(added, removed, changed);
    }

    private static List<String> changedIndexFields(
            InfrastructureTableIndexVO left, InfrastructureTableIndexVO right) {
        List<String> fields = new ArrayList<String>();
        if (left.isPrimary() != right.isPrimary()) {
            fields.add("primary");
        }
        if (left.isUnique() != right.isUnique()) {
            fields.add("unique");
        }
        if (!Objects.equals(left.getColumns(), right.getColumns())) {
            fields.add("columns");
        }
        if (!Objects.equals(left.getPrefixLengths(), right.getPrefixLengths())) {
            fields.add("prefixLengths");
        }
        return fields;
    }

    private static String normalizeText(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static List<String> diffDdlLines(String leftDdl, String rightDdl) {
        if (leftDdl == null && rightDdl == null) {
            return Collections.emptyList();
        }
        String leftNorm = leftDdl == null ? "" : leftDdl.replace("\r\n", "\n");
        String rightNorm = rightDdl == null ? "" : rightDdl.replace("\r\n", "\n");
        if (leftNorm.equals(rightNorm)) {
            return Collections.emptyList();
        }
        String[] leftLines = leftNorm.isEmpty() ? new String[0] : leftNorm.split("\n", -1);
        String[] rightLines = rightNorm.isEmpty() ? new String[0] : rightNorm.split("\n", -1);
        final int maxLcsLines = 800;
        List<String> out = new ArrayList<String>();
        if (leftLines.length <= maxLcsLines && rightLines.length <= maxLcsLines) {
            int n = leftLines.length;
            int m = rightLines.length;
            int[][] dp = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    if (leftLines[i].equals(rightLines[j])) {
                        dp[i][j] = dp[i + 1][j + 1] + 1;
                    } else {
                        dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                    }
                }
            }
            int i = 0;
            int j = 0;
            while (i < n && j < m) {
                if (leftLines[i].equals(rightLines[j])) {
                    out.add("  " + leftLines[i]);
                    i++;
                    j++;
                } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                    out.add("- " + leftLines[i]);
                    i++;
                } else {
                    out.add("+ " + rightLines[j]);
                    j++;
                }
            }
            while (i < n) {
                out.add("- " + leftLines[i++]);
            }
            while (j < m) {
                out.add("+ " + rightLines[j++]);
            }
            return out;
        }
        for (String line : leftLines) {
            out.add("- " + line);
        }
        for (String line : rightLines) {
            out.add("+ " + line);
        }
        return out;
    }

    /** 自动选择主结构变体：优先首个带指纹位置（取 12 位 hex 前缀），全无指纹时回落占位变体。 */
    private static String pickPrimaryStructureVariantId(List<InfrastructureResourceCatalog> locations) {
        for (InfrastructureResourceCatalog location : locations) {
            String fingerprint = location.getStructureFingerprint();
            if (fingerprint != null && !fingerprint.trim().isEmpty()) {
                String trimmed = fingerprint.trim();
                return trimmed.length() >= 12 ? trimmed.substring(0, 12) : trimmed;
            }
        }
        return UNFINGERPRINTED_VARIANT;
    }

    private static String buildLiveCacheKey(
            String kind,
            InfrastructureCatalogOrigin origin,
            String resourceKey,
            String variantId,
            String environment,
            List<InfrastructureResourceCatalog> candidates) {
        StringBuilder builder = new StringBuilder(128);
        builder.append(kind).append('|')
                .append(origin.name()).append('|')
                .append(resourceKey).append('|')
                .append(variantId == null ? "" : variantId).append('|')
                .append(environment == null ? "" : environment.trim().toLowerCase(Locale.ROOT))
                .append('|');
        for (InfrastructureResourceCatalog candidate : candidates) {
            builder.append(candidate.getSourceKey()).append(':')
                    .append(candidate.getResourceKey()).append(',');
        }
        return builder.toString();
    }

    /**
     * 详情链多源 fail-over：按候选序执行，源侧错误（失效/不可达/不存在）换下一条；
     * 请求语义与权限类错误（INVALID_REQUEST/SCOPE_FORBIDDEN）与源无关，立即上抛。
     * 全部失败抛末位错误——它离「当前真实状态」最近。
     */
    private <T> T withLocationFailover(
            List<InfrastructureResourceCatalog> candidates,
            java.util.function.Function<InfrastructureResourceCatalog, T> action) {
        InfrastructureCatalogException lastFailure = null;
        for (InfrastructureResourceCatalog candidate : candidates) {
            try {
                return action.apply(candidate);
            } catch (InfrastructureCatalogException exception) {
                InfrastructureCatalogErrorCode code = exception.getErrorCode();
                if (code == InfrastructureCatalogErrorCode.INVALID_REQUEST
                        || code == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN) {
                    throw exception;
                }
                lastFailure = exception;
                log.warn("definition endpoint fail-over: alias={} instance={} error={}",
                        candidate.getRegistrationAlias(), candidate.getInstanceId(), code);
            }
        }
        throw lastFailure == null ? internalError() : lastFailure;
    }

    /**
     * 1.0.5：TOPIC 配置定义（懒加载端点）。权限链与 tableMetadata 同构：
     * view → 持久化校验 → 类型闸 → allowedCatalogScope(DETAIL) → 生产策略门 →
     * 组成员非空 → scanner.topicConfigs。文本为白名单 KV（敏感键不出 scanner）。
     */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO topicConfigs(
            String resourceKey, InfrastructureAccessScope access) {
        List<InfrastructureResourceCatalog> candidates = requireDefinitionCandidates(
                resourceKey, InfrastructureResourceType.TOPIC, null, access);
        final InfrastructureProductType productType = candidates.get(0).getProductType();
        String cacheKey = buildLiveCacheKey(
                "topic-config", runtime.origin(), resourceKey, null, null, candidates);
        return singleFlightTtl(
                definitionCache,
                cacheKey,
                DEFINITION_CACHE_TTL_MILLIS,
                false,
                () -> {
                    try {
                        return withLocationFailover(candidates, location ->
                                scannerRegistry.require(productType).topicConfigs(
                                        verificationSource(location),
                                        InfrastructureVerificationTarget.builder()
                                                .resourceKey(location.getResourceKey())
                                                .productType(location.getProductType())
                                                .resourceType(InfrastructureResourceType.TOPIC)
                                                .resourceName(location.getResourceName())
                                                .parentPath(location.getParentPath())
                                                .build()));
                    } catch (UnsupportedOperationException unsupported) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
                    }
                });
    }

    /** 2026-09-01：KAFKA 消费组详情（懒加载端点），权限链同 topicConfigs，带 30s 单飞缓存 + 多源 fail-over。 */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO consumerGroupDetails(
            String resourceKey, InfrastructureAccessScope access) {
        List<InfrastructureResourceCatalog> candidates = requireDefinitionCandidates(
                resourceKey, InfrastructureResourceType.CONSUMER_GROUP, null, access);
        final InfrastructureProductType productType = candidates.get(0).getProductType();
        String cacheKey = buildLiveCacheKey(
                "consumer-group-detail", runtime.origin(), resourceKey, null, null, candidates);
        return singleFlightTtl(
                definitionCache,
                cacheKey,
                DEFINITION_CACHE_TTL_MILLIS,
                false,
                () -> {
                    try {
                        return withLocationFailover(candidates, location ->
                                scannerRegistry.require(productType).consumerGroupDetails(
                                        verificationSource(location),
                                        InfrastructureVerificationTarget.builder()
                                                .resourceKey(location.getResourceKey())
                                                .productType(location.getProductType())
                                                .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                                                .resourceName(location.getResourceName())
                                                .parentPath(location.getParentPath())
                                                .build()));
                    } catch (UnsupportedOperationException unsupported) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
                    }
                });
    }

    /** 1.0.5：ES INDEX mapping 定义（懒加载端点），权限链同 topicConfigs。 */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO indexMapping(
            String resourceKey, InfrastructureAccessScope access) {
        return indexMapping(resourceKey, null, access);
    }

    /** 按可选环境取 ES INDEX mapping + _settings 定义；30s 单飞缓存 + 多源 fail-over。 */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO indexMapping(
            String resourceKey, String environment, InfrastructureAccessScope access) {
        List<InfrastructureResourceCatalog> candidates = requireDefinitionCandidates(
                resourceKey, InfrastructureResourceType.INDEX, environment, access);
        final InfrastructureProductType productType = candidates.get(0).getProductType();
        String cacheKey = buildLiveCacheKey(
                "index-mapping", runtime.origin(), resourceKey, null, environment, candidates);
        return singleFlightTtl(
                definitionCache,
                cacheKey,
                DEFINITION_CACHE_TTL_MILLIS,
                false,
                () -> {
                    try {
                        return withLocationFailover(candidates, location ->
                                scannerRegistry.require(productType).indexMapping(
                                        verificationSource(location),
                                        InfrastructureVerificationTarget.builder()
                                                .resourceKey(location.getResourceKey())
                                                .productType(location.getProductType())
                                                .resourceType(InfrastructureResourceType.INDEX)
                                                .resourceName(location.getResourceName())
                                                .parentPath(location.getParentPath())
                                                .build()));
                    } catch (UnsupportedOperationException unsupported) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
                    }
                });
    }

    /** 定义端点共享的权限/类型/组成员校验链（与 tableMetadata 同序，且保留 persisted 优先以便 fail-over）。 */
    private List<InfrastructureResourceCatalog> requireDefinitionCandidates(
            String resourceKey,
            InfrastructureResourceType expectedType,
            String environment,
            InfrastructureAccessScope access) {
        requireView(access);
        runtime.requireRealProviderAction();
        requireResourceKey(resourceKey);
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        if (persisted.getResourceType() != expectedType) {
            throw invalidRequest();
        }
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(access, InfrastructureCatalogAction.DETAIL,
                        Collections.singleton(expectedType)));
        policy.requireProductionLocation(persisted, InfrastructureCatalogAction.DETAIL, access);
        List<InfrastructureResourceCatalog> allLocations = authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.DETAIL, access, true);
        if (allLocations.isEmpty()) {
            throw sourceDisabled();
        }
        List<InfrastructureResourceCatalog> filtered =
                filterLocationsByEnvironment(allLocations, environment);
        if (filtered.isEmpty()) {
            throw environmentUnavailable(environment, allLocations);
        }
        return prioritizePersisted(filtered, persisted);
    }

    private static List<InfrastructureResourceCatalog> prioritizePersisted(
            List<InfrastructureResourceCatalog> locations,
            InfrastructureResourceCatalog persisted) {
        if (locations.size() <= 1 || persisted == null || persisted.getResourceKey() == null) {
            return locations;
        }
        List<InfrastructureResourceCatalog> ordered = new ArrayList<InfrastructureResourceCatalog>(locations.size());
        for (InfrastructureResourceCatalog loc : locations) {
            if (persisted.getResourceKey().equals(loc.getResourceKey())) {
                ordered.add(loc);
            }
        }
        for (InfrastructureResourceCatalog loc : locations) {
            if (!persisted.getResourceKey().equals(loc.getResourceKey())) {
                ordered.add(loc);
            }
        }
        return ordered;
    }

    /**
     * 2026-09-04 资源元信息实时面板（懒加载端点）。权限链与定义端点同构（requireDefinitionTarget
     * 不限类型版本）：view → 运行时 origin → 持久化校验 → 注册表静态 supports →
     * allowedCatalogScope(DETAIL) → 生产策略门 → 组成员非空 → 多源 fail-over → provider。
     * 每次请求都是实时取数（TTL 刷新由 provider 下发的 ttlSeconds 驱动前端）。
     */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO detailPanels(
            String resourceKey, InfrastructureAccessScope access) {
        return detailPanels(resourceKey, null, access);
    }

    /**
     * 2026-11-27：按环境取实时面板（跨环境定位：同一 topic/实例在 qa 与 prod 的分区/配置/
     * 消费组对比）。null/空保持原 fail-over 行为；非空只在该环境的位置里选。
     */
    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO detailPanels(
            String resourceKey, String environment, InfrastructureAccessScope access) {
        return detailPanels(resourceKey, environment, false, access);
    }

    @Override
    public io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO detailPanels(
            String resourceKey, String environment, boolean refresh, InfrastructureAccessScope access) {
        requireView(access);
        runtime.requireRealProviderAction();
        requireResourceKey(resourceKey);
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        if (panelRegistry == null
                || !panelRegistry.supports(
                        persisted.getProductType(), persisted.getResourceType())) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(access, InfrastructureCatalogAction.DETAIL,
                        Collections.singleton(persisted.getResourceType())));
        policy.requireProductionLocation(persisted, InfrastructureCatalogAction.DETAIL, access);
        List<InfrastructureResourceCatalog> allLocations = authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.DETAIL, access, true);
        if (allLocations.isEmpty()) {
            throw sourceDisabled();
        }
        List<InfrastructureResourceCatalog> locations =
                filterLocationsByEnvironment(allLocations, environment);
        if (locations.isEmpty()) {
            throw environmentUnavailable(environment, allLocations);
        }
        final List<InfrastructureResourceCatalog> finalLocations = locations;
        final InfrastructureProductType productType = persisted.getProductType();
        String cacheKey = buildLiveCacheKey(
                "detail-panels", runtime.origin(), resourceKey, null, environment, finalLocations);
        return singleFlightTtl(
                detailPanelsCache,
                cacheKey,
                DETAIL_PANELS_CACHE_TTL_MILLIS,
                refresh,
                () -> {
                    try {
                        return withLocationFailover(finalLocations, location ->
                                panelRegistry.require(productType).buildPanels(
                                        verificationSource(location), verificationTarget(location)));
                    } catch (UnsupportedOperationException unsupported) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
                    }
                });
    }

    @Override
    public InfrastructureResourceVerifyVO verify(
            InfrastructureResourceVerifyRequest request, InfrastructureAccessScope access) {
        requireActionAccess(access);
        runtime.requireRealProviderAction();
        if (request == null || request.getScope() == null) {
            throw invalidRequest();
        }
        requireResourceKey(request.getResourceKey());
        InfrastructureResourceCatalog persisted =
                requirePersisted(request.getResourceKey());
        Set<InfrastructureResourceType> requested =
                Collections.singleton(persisted.getResourceType());
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.VERIFY, requested));
        if (!matchesAllowed(persisted, allowed)) {
            throw sourceDisabled();
        }
        List<InfrastructureResourceCatalog> locations = verificationLocations(
                persisted, allowed, request.getScope(), access);
        int successCount = 0;
        int failedCount = 0;
        int timeoutCount = 0;
        InfrastructureCatalogErrorCode firstError = null;
        boolean mixedErrors = false;
        for (InfrastructureResourceCatalog location : locations) {
            InfrastructureSource source = verificationSource(location);
            InfrastructureVerificationTarget target = verificationTarget(location);
            policy.requireProductionLocation(
                    location, InfrastructureCatalogAction.VERIFY, access);
            if (location.getProviderType()
                    == InfrastructureProviderType.SELF_HOSTED) {
                throw sourceDisabled();
            }
            InfrastructureVerificationResult result = coordinator.verify(
                    source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
            requireVerificationResult(result, location);
            InfrastructureCatalogErrorCode currentError = result.getErrorCode();
            switch (result.getStatus()) {
                case FOUND:
                    if (currentError != null) {
                        throw internalError();
                    }
                    catalogService.recordVerification(result);
                    successCount++;
                    break;
                case NOT_FOUND:
                    if (currentError
                            != InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND) {
                        throw internalError();
                    }
                    catalogService.recordVerification(result);
                    failedCount++;
                    break;
                case PARTIAL:
                case FAILED:
                    if (currentError == null) {
                        throw internalError();
                    }
                    if (currentError
                            == InfrastructureCatalogErrorCode.SOURCE_TIMEOUT) {
                        timeoutCount++;
                    } else {
                        failedCount++;
                    }
                    break;
                default:
                    throw internalError();
            }
            if (currentError != null) {
                if (firstError == null) {
                    firstError = currentError;
                } else if (firstError != currentError) {
                    mixedErrors = true;
                }
            }
        }
        int issueCount = failedCount + timeoutCount;
        String status = issueCount == 0
                ? "SUCCESS" : successCount == 0 ? "FAILED" : "PARTIAL";
        InfrastructureCatalogErrorCode errorCode = issueCount == 0
                ? null : (successCount > 0 || mixedErrors)
                ? InfrastructureCatalogErrorCode.SOURCE_PARTIAL : firstError;
        return new InfrastructureResourceVerifyVO(
                persisted.getResourceKey(), status, successCount,
                failedCount, timeoutCount, errorCode, clock.instant());
    }

    @Override
    public InfrastructureResourceLiveSearchVO liveSearch(
            InfrastructureResourceLiveSearchRequest request, InfrastructureAccessScope access) {
        requireActionAccess(access);
        runtime.requireRealProviderAction();
        NormalizedLiveSearch normalized = normalizeLiveSearch(request);
        long totalDeadlineNanos = deadlineAfter(liveTotalTimeoutMillis);
        policy.requireLiveSearchEnvironment(normalized.environment);
        Set<InfrastructureResourceType> targetTypes = Collections.singleton(
                normalized.resourceType);
        List<InfrastructureAllowedLocation> allowed = requireLiveAllowed(
                safeAllowedScope(policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.LIVE_SEARCH, targetTypes)),
                normalized, productionNacosObservationAllowed);
        Set<InfrastructureResourceType> scanTypes = EnumSet.of(
                InfrastructureResourceType.INSTANCE, normalized.resourceType);
        LiveDiscovery discovery = discoverLiveSources(
                liveScanScope(normalized, allowed, scanTypes), allowed, normalized,
                totalDeadlineNanos);
        List<LiveScanFuture> scanFutures = new ArrayList<>();
        for (InfrastructureSource source : discovery.sources) {
            try {
                Future<InfrastructureScanBatch> future = liveSearchExecutor.submit(
                        () -> coordinator.scanAndReconcile(source, scanTypes));
                scanFutures.add(new LiveScanFuture(
                        future, deadlineAfter(liveSourceTimeoutMillis)));
            } catch (RejectedExecutionException exception) {
                scanFutures.add(null);
            }
        }
        Map<String, LiveGroupAccumulator> groups = new LinkedHashMap<>();
        int successCount = 0;
        int issueCount = discovery.partial ? 1 : 0;
        InfrastructureCatalogErrorCode firstError = discovery.partial
                ? InfrastructureCatalogErrorCode.SOURCE_PARTIAL : null;
        for (int index = 0; index < discovery.sources.size(); index++) {
            InfrastructureSource source = discovery.sources.get(index);
            InfrastructureScanBatch batch = awaitLiveScan(
                    scanFutures.get(index), totalDeadlineNanos);
            boolean successful = batch != null
                    && batch.getStatus() == InfrastructureScanStatus.SUCCESS
                    && batch.getErrorCode() == null;
            if (successful) {
                successCount++;
            } else {
                issueCount++;
                if (firstError == null) {
                    firstError = batch == null || batch.getErrorCode() == null
                            ? InfrastructureCatalogErrorCode.INTERNAL_ERROR
                            : batch.getErrorCode();
                }
            }
            if (batch == null) {
                continue;
            }
            for (ScannedInfrastructureResource resource : batch.getResources()) {
                if (!matchesLiveResource(resource, normalized)) {
                    continue;
                }
                String resourceKey = keyFactory.resourceKey(source, resource);
                String groupKey = liveGroupKey(
                        normalized.productType, resource);
                LiveGroupAccumulator group = groups.get(groupKey);
                if (group == null) {
                    group = new LiveGroupAccumulator(
                            resourceKey, normalized.productType, resource);
                    groups.put(groupKey, group);
                }
                group.add(source, batch.getAttemptedAt());
            }
        }
        List<InfrastructureResourceGroupVO> records = new ArrayList<>();
        for (LiveGroupAccumulator group : groups.values()) {
            records.add(group.toVO());
        }
        records.sort(Comparator
                .comparing((InfrastructureResourceGroupVO value)
                        -> value.getProductType().name())
                .thenComparing(value -> value.getResourceType().name())
                .thenComparing(InfrastructureResourceGroupVO::getResourceName));
        boolean hasSuccessfulSource = successCount > 0;
        String status = issueCount == 0
                ? "SUCCESS" : hasSuccessfulSource ? "PARTIAL" : "FAILED";
        InfrastructureCatalogErrorCode errorCode = issueCount == 0
                ? null : hasSuccessfulSource
                ? InfrastructureCatalogErrorCode.SOURCE_PARTIAL : firstError;
        return new InfrastructureResourceLiveSearchVO(
                status, discovery.sources.size(), records, errorCode);
    }

    @Override
    public InfrastructureResourceRefreshVO refresh(
            InfrastructureResourceRefreshRequest request, InfrastructureAccessScope access) {
        return refresh(request, access, ignored -> { }, () -> false);
    }

    /**
     * 2026-09-01 单资源刷新（用户拍板「要支持资源本身单刷新」）：定向重扫该资源
     * 所属来源，但只 reconcile 该资源一行——轻量、不牵动全量目录。
     * 权限：动作门（refresh）+ 生产观察门随扫描策略生效；view 由调用方页面持有。
     */
    @Override
    public String refreshSingleResource(String resourceKey, InfrastructureAccessScope access) {
        requireActionAccess(access);
        runtime.requireRealProviderAction();
        InfrastructureResourceCatalog persisted = requirePersisted(resourceKey);
        InfrastructureSource source = verificationSource(persisted);
        invalidateAggregateCaches();
        try {
            InfrastructureScanBatch batch = coordinator.scanAndReconcileSingle(
                    source,
                    java.util.Collections.singleton(persisted.getResourceType()),
                    persisted.getResourceName());
            return batch == null ? null : batch.getStatus().name();
        } finally {
            invalidateAggregateCaches();
        }
    }

    @Override
    public InfrastructureResourceRefreshVO refresh(
            InfrastructureResourceRefreshRequest request,
            InfrastructureAccessScope access,
            Consumer<InfrastructureResourceRefreshProgress> progressObserver,
            BooleanSupplier cancellationRequested) {
        // 2026-11-24：刷新前后都清聚合缓存——刷新是「现在就要新数据」的动作，
        // 60s 的 stats/facets/矩阵/审计缓存不能把用户按下的刷新静默挡回去。
        invalidateAggregateCaches();
        try {
            return refreshInternal(request, access, progressObserver, cancellationRequested);
        } finally {
            invalidateAggregateCaches();
        }
    }

    private InfrastructureResourceRefreshVO refreshInternal(
            InfrastructureResourceRefreshRequest request,
            InfrastructureAccessScope access,
            Consumer<InfrastructureResourceRefreshProgress> progressObserver,
            BooleanSupplier cancellationRequested) {
        requireActionAccess(access);
        runtime.requireRealProviderAction();
        Consumer<InfrastructureResourceRefreshProgress> observer =
                progressObserver == null ? ignored -> { } : progressObserver;
        BooleanSupplier cancelled = cancellationRequested == null
                ? () -> false : cancellationRequested;
        // 空 payload 语义：刷新当前用户有权刷新的全部已登记来源（单 job 扇出）
        if (wildcardRefresh(request)) {
            return refreshAllScopes(access, observer, cancelled);
        }
        NormalizedRefresh normalized = normalizeRefresh(request);
        InfrastructureRefreshScope refreshScope = InfrastructureRefreshScope.builder()
                .environment(normalized.environment)
                .providerType(normalized.providerType)
                .productType(normalized.productType)
                .registrationAlias(normalized.registrationAlias)
                .requestedResourceTypes(normalized.resourceTypes)
                .build();
        List<InfrastructureAllowedLocation> allowed = requireRefreshAllowed(
                policy.requireRefreshScope(refreshScope, access), normalized);
        InfrastructureScanScope scanScope = InfrastructureScanScope.builder()
                .environment(normalized.environment)
                .providerTypes(Collections.singleton(normalized.providerType))
                .productTypes(Collections.singleton(normalized.productType))
                .requestedResourceTypes(normalized.resourceTypes)
                .regionIds(refreshRegions(allowed))
                .registrationAliases(Collections.singleton(
                        normalized.registrationAlias))
                .build();
        InfrastructureSourceProvider provider =
                providerRegistry.require(normalized.providerType);
        InfrastructureSourceDiscovery discovery =
                provider.discoverSources(scanScope);
        boolean partialDiscovery = discovery != null
                && discovery.getStatus() == InfrastructureScanStatus.PARTIAL
                && discovery.getErrorCode()
                == InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        boolean successfulDiscovery = discovery != null
                && discovery.getStatus() == InfrastructureScanStatus.SUCCESS
                && discovery.getErrorCode() == null;
        if (!successfulDiscovery && !partialDiscovery) {
            throw sourceDiscoveryFailed();
        }
        List<InfrastructureSource> sources = trustedSources(
                discovery.getSources(), allowed, normalized);
        if (sources.isEmpty()) {
            // 「没找到可刷新的来源」常见于：该 provider/product/alias 从未登记（如 aliyun-sources 为空），
            // 与「来源存在但被禁用」是两回事。只给 SOURCE_DISABLED 码时用户无法区分，故附上下文。
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    "未找到可刷新的来源（provider=" + normalized.providerType
                            + ", product=" + normalized.productType
                            + ", alias=" + normalized.registrationAlias
                            + ", environment=" + normalized.environment
                            + "）；请先在资源目录登记该来源，或检查环境/别名是否写对");
        }
        int sourceCount = sources.size();
        observer.accept(new InfrastructureResourceRefreshProgress(
                "DISCOVER_SOURCES", "COMPLETED", 0, sourceCount,
                null, null, null,
                sourceCount + " allowed sources discovered"));
        int successCount = 0;
        int failedCount = 0;
        InfrastructureCatalogErrorCode firstFailure = null;
        for (int index = 0; index < sources.size(); index++) {
            if (cancelled.getAsBoolean()) {
                return new InfrastructureResourceRefreshVO(
                        "CANCELLED", sourceCount,
                        successCount, failedCount, null);
            }
            InfrastructureSource source = sources.get(index);
            int completedSources = index;
            String sourceDisplayName = normalized.productType.name()
                    + " source " + (index + 1) + "/" + sourceCount;
            observer.accept(new InfrastructureResourceRefreshProgress(
                    "SCAN_SOURCE", "RUNNING", index, sourceCount,
                    source.getSourceKey(), sourceDisplayName, null,
                    index + "/" + sourceCount + " sources processed"));
            // 2026-11-24：手动刷新标记——下一次该源扫描穿透批次复用/扫描器跳过缓存。
            coordinator.markManualRefresh(source);
            InfrastructureScanBatch batch = coordinator.scanAndReconcile(
                    source, normalized.resourceTypes,
                    scanProgress -> observer.accept(
                            new InfrastructureResourceRefreshProgress(
                                    scanProgress.getStage(), scanProgress.getStatus(),
                                    completedSources, sourceCount, source.getSourceKey(),
                                    sourceDisplayName, null, null,
                                    scanProgress.getProcessedResources(),
                                    scanProgress.getTotalResources())));
            InfrastructureCatalogErrorCode sourceError = batch == null
                    || batch.getErrorCode() == null
                    ? InfrastructureCatalogErrorCode.INTERNAL_ERROR
                    : batch.getErrorCode();
            if (batch != null
                    && batch.getStatus() == InfrastructureScanStatus.SUCCESS
                    && batch.getErrorCode() == null) {
                successCount++;
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "COMPLETED", index + 1, sourceCount,
                        source.getSourceKey(), sourceDisplayName, null,
                        (index + 1) + "/" + sourceCount + " sources processed"));
            } else {
                failedCount++;
                if (firstFailure == null) {
                    firstFailure = sourceError;
                }
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "FAILED", index + 1, sourceCount,
                        source.getSourceKey(), sourceDisplayName,
                        sourceError.name(),
                        (index + 1) + "/" + sourceCount + " sources processed"));
            }
        }
        String status = failedCount == 0
                ? partialDiscovery ? "PARTIAL" : "SUCCESS"
                : successCount == 0 ? "FAILED" : "PARTIAL";
        InfrastructureCatalogErrorCode errorCode = failedCount == 0
                ? partialDiscovery
                ? InfrastructureCatalogErrorCode.SOURCE_PARTIAL : null
                : successCount == 0
                ? firstFailure : InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        return new InfrastructureResourceRefreshVO(
                status, sourceCount, successCount, failedCount, errorCode);
    }

    /** 空 payload=通配全量刷新（WS RESOURCE_REFRESH 默认语义，2026-09-06 7.4 遗留②
     *  定性：@NotEmpty 只约束 HTTP 单来源形态，WS 链 convertValue 不过 bean validation
     *  且此判定显式兜底——package-private 供契约测试锁死，防未来误改回哑剧）。 */
    static boolean wildcardRefresh(
            InfrastructureResourceRefreshRequest request) {
        if (request == null) {
            return true;
        }
        return blank(request.getEnvironment())
                && request.getProviderType() == null
                && request.getProductType() == null
                && blank(request.getRegistrationAlias())
                && (request.getRequestedResourceTypes() == null
                || request.getRequestedResourceTypes().isEmpty());
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private InfrastructureResourceRefreshVO refreshAllScopes(
            InfrastructureAccessScope access,
            Consumer<InfrastructureResourceRefreshProgress> observer,
            BooleanSupplier cancelled) {
        Set<InfrastructureResourceType> requested = Collections.unmodifiableSet(
                EnumSet.allOf(InfrastructureResourceType.class));
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.REFRESH, requested));
        List<InfrastructureResourceRefreshSourceVO> scopes =
                refreshSources(allowed);
        if (scopes.isEmpty()) {
            throw sourceDisabled();
        }
        // 阶段一：逐范围静默发现（不发事件），失败范围记录为合成失败条目
        List<WildcardSource> sources = new ArrayList<>();
        List<WildcardDiscoveryFailure> failures = new ArrayList<>();
        boolean anyPartialDiscovery = false;
        for (InfrastructureResourceRefreshSourceVO scope : scopes) {
            if (cancelled.getAsBoolean()) {
                return new InfrastructureResourceRefreshVO("CANCELLED",
                        sources.size() + failures.size(), 0,
                        failures.size(), null);
            }
            // 对齐 normalizeRefresh 的 canonical 行为：INSTANCE 显式并入，
            // 不依赖 policy 对 allowedResourceTypes 必含 INSTANCE 的隐式不变式
            Set<InfrastructureResourceType> canonicalTypes = EnumSet.copyOf(
                    scope.getAllowedResourceTypes());
            canonicalTypes.add(InfrastructureResourceType.INSTANCE);
            Set<InfrastructureResourceType> scopeTypes =
                    Collections.unmodifiableSet(canonicalTypes);
            NormalizedRefresh normalized = new NormalizedRefresh(
                    scope.getEnvironment(), scope.getProviderType(),
                    scope.getProductType(), scope.getRegistrationAlias(),
                    scopeTypes);
            List<InfrastructureAllowedLocation> allowedForScope =
                    new ArrayList<>();
            for (InfrastructureAllowedLocation location : allowed) {
                if (matchesRefreshRequest(location, normalized)) {
                    allowedForScope.add(location);
                }
            }
            InfrastructureScanScope scanScope = InfrastructureScanScope.builder()
                    .environment(scope.getEnvironment())
                    .providerTypes(Collections.singleton(scope.getProviderType()))
                    .productTypes(Collections.singleton(scope.getProductType()))
                    .requestedResourceTypes(scopeTypes)
                    .regionIds(refreshRegions(allowedForScope))
                    .registrationAliases(Collections.singleton(
                            scope.getRegistrationAlias()))
                    .build();
            InfrastructureSourceDiscovery discovery;
            try {
                discovery = providerRegistry.require(scope.getProviderType())
                        .discoverSources(scanScope);
            } catch (InfrastructureCatalogException exception) {
                failures.add(new WildcardDiscoveryFailure(
                        scope, exception.getErrorCode()));
                continue;
            } catch (RuntimeException exception) {
                // 非 CatalogException 的意外异常：记 INTERNAL_ERROR 合成失败并继续，
                // 对齐调度器 per-source 容错惯例，单范围爆炸不拖垮整批刷新
                failures.add(new WildcardDiscoveryFailure(scope,
                        InfrastructureCatalogErrorCode.INTERNAL_ERROR));
                continue;
            }
            // 与单范围路径同一接受口径：仅 SUCCESS+无错误码 或
            // PARTIAL+SOURCE_PARTIAL 才接受；状态与错误码自相矛盾的发现
            // 记合成失败并保留其 errorCode，不再静默吞掉 partial 信号
            boolean successfulDiscovery = discovery != null
                    && discovery.getStatus() == InfrastructureScanStatus.SUCCESS
                    && discovery.getErrorCode() == null;
            boolean partialDiscovery = discovery != null
                    && discovery.getStatus() == InfrastructureScanStatus.PARTIAL
                    && discovery.getErrorCode()
                    == InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
            if (!successfulDiscovery && !partialDiscovery) {
                failures.add(new WildcardDiscoveryFailure(scope,
                        discovery != null && discovery.getErrorCode() != null
                                ? discovery.getErrorCode()
                                : InfrastructureCatalogErrorCode
                                .SOURCE_DISCOVERY_FAILED));
                continue;
            }
            if (partialDiscovery) {
                anyPartialDiscovery = true;
            }
            List<InfrastructureSource> trusted = trustedSources(
                    discovery.getSources(), allowedForScope, normalized);
            if (trusted.isEmpty()) {
                failures.add(new WildcardDiscoveryFailure(scope,
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED));
                continue;
            }
            for (InfrastructureSource source : trusted) {
                sources.add(new WildcardSource(source, scopeTypes));
            }
        }
        int total = sources.size() + failures.size();
        // 存在失败范围时汇总消息必须同时说出失败数，不用「全部发现成功」口吻掩盖
        observer.accept(new InfrastructureResourceRefreshProgress(
                "DISCOVER_SOURCES", "COMPLETED", 0, total, null, null, null,
                failures.isEmpty()
                        ? total + " allowed sources discovered"
                        : sources.size() + " allowed sources discovered; "
                        + failures.size() + " source scopes failed discovery"));
        // 合成失败条目先计入全局坐标，真实来源紧随其后
        int syntheticFailures = 0;
        InfrastructureCatalogErrorCode firstFailure = null;
        for (WildcardDiscoveryFailure failure : failures) {
            syntheticFailures++;
            if (firstFailure == null) {
                firstFailure = failure.errorCode;
            }
            observer.accept(new InfrastructureResourceRefreshProgress(
                    "SCAN_SOURCE", "FAILED", syntheticFailures, total,
                    failure.sourceKey(), failure.displayName(),
                    failure.errorCode.name(),
                    syntheticFailures + "/" + total + " sources processed"));
        }
        // 阶段二：与单范围路径相同的事件序列，completed 从失败条目数继续累计
        int successCount = 0;
        int failedCount = syntheticFailures;
        for (int index = 0; index < sources.size(); index++) {
            if (cancelled.getAsBoolean()) {
                return new InfrastructureResourceRefreshVO("CANCELLED", total,
                        successCount, failedCount, null);
            }
            InfrastructureSource source = sources.get(index).source;
            Set<InfrastructureResourceType> resourceTypes =
                    sources.get(index).resourceTypes;
            int completedSources = syntheticFailures + index;
            String sourceDisplayName = source.getProductType().name()
                    + " source " + (completedSources + 1) + "/" + total;
            observer.accept(new InfrastructureResourceRefreshProgress(
                    "SCAN_SOURCE", "RUNNING", completedSources, total,
                    source.getSourceKey(), sourceDisplayName, null,
                    completedSources + "/" + total + " sources processed"));
            InfrastructureScanBatch batch;
            try {
                // 2026-11-24：手动刷新标记——下一次该源扫描穿透批次复用/扫描器跳过缓存。
                coordinator.markManualRefresh(source);
                batch = coordinator.scanAndReconcile(
                        source, resourceTypes,
                        scanProgress -> observer.accept(
                                new InfrastructureResourceRefreshProgress(
                                        scanProgress.getStage(),
                                        scanProgress.getStatus(),
                                        completedSources, total,
                                        source.getSourceKey(),
                                        sourceDisplayName, null, null,
                                        scanProgress.getProcessedResources(),
                                        scanProgress.getTotalResources())));
            } catch (RuntimeException exception) {
                // B10②: 单源扫描/对账爆炸不拖垮整批通配刷新——记该源 FAILED 并继续，
                // 与阶段一发现的 per-scope 容错同一惯例；CatalogException 保留其 errorCode。
                // 取消语义不受影响：取消检查在循环顶部，下轮迭代照常生效。
                failedCount++;
                InfrastructureCatalogErrorCode failureCode =
                        exception instanceof InfrastructureCatalogException
                                && ((InfrastructureCatalogException) exception)
                                .getErrorCode() != null
                                ? ((InfrastructureCatalogException) exception).getErrorCode()
                                : InfrastructureCatalogErrorCode.INTERNAL_ERROR;
                if (firstFailure == null) {
                    firstFailure = failureCode;
                }
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "FAILED", completedSources + 1,
                        total, source.getSourceKey(), sourceDisplayName,
                        failureCode.name(),
                        (completedSources + 1) + "/" + total
                                + " sources processed"));
                continue;
            }
            InfrastructureCatalogErrorCode sourceError = batch == null
                    || batch.getErrorCode() == null
                    ? InfrastructureCatalogErrorCode.INTERNAL_ERROR
                    : batch.getErrorCode();
            if (batch != null
                    && batch.getStatus() == InfrastructureScanStatus.SUCCESS
                    && batch.getErrorCode() == null) {
                successCount++;
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "COMPLETED", completedSources + 1,
                        total, source.getSourceKey(), sourceDisplayName, null,
                        (completedSources + 1) + "/" + total
                                + " sources processed"));
            } else {
                failedCount++;
                if (firstFailure == null) {
                    firstFailure = sourceError;
                }
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "FAILED", completedSources + 1,
                        total, source.getSourceKey(), sourceDisplayName,
                        sourceError.name(),
                        (completedSources + 1) + "/" + total
                                + " sources processed"));
            }
        }
        // 终态聚合与单范围路径同构：无失败时若任一范围发现为 PARTIAL，
        // 终态降级 PARTIAL + SOURCE_PARTIAL，不用 SUCCESS 过度承诺
        String status = failedCount == 0
                ? anyPartialDiscovery ? "PARTIAL" : "SUCCESS"
                : successCount == 0 ? "FAILED" : "PARTIAL";
        InfrastructureCatalogErrorCode errorCode = failedCount == 0
                ? anyPartialDiscovery
                ? InfrastructureCatalogErrorCode.SOURCE_PARTIAL : null
                : successCount == 0
                ? firstFailure : InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
        return new InfrastructureResourceRefreshVO(
                status, total, successCount, failedCount, errorCode);
    }

    @Override
    public InfrastructureConsoleLinkVO consoleLink(
            InfrastructureConsoleLinkRequest request, InfrastructureAccessScope access) {
        // 2026-11-24 契约对齐：MCP 工具描述与 REST @PreAuthorize 都是「仅 view」，
        // 服务层此前用 requireActionAccess（view+config）把只读入口抬成双权——
        // 真机 view-only key 的 console-link 恒 SCOPE_FORBIDDEN。链接不含数据，
        // 生产/越界约束仍由 allowedCatalogScope + matchesAllowed + policy 收紧。
        requireView(access);
        runtime.requireRealProviderAction();
        if (request == null || request.getPageType() == null) {
            throw invalidRequest();
        }
        requireResourceKey(request.getResourceKey());
        InfrastructureResourceCatalog persisted =
                requirePersisted(request.getResourceKey());
        Set<InfrastructureResourceType> requested =
                Collections.singleton(persisted.getResourceType());
        List<InfrastructureAllowedLocation> allowed = safeAllowedScope(
                policy.allowedCatalogScope(
                        access, InfrastructureCatalogAction.CONSOLE_LINK, requested));
        if (!matchesAllowed(persisted, allowed)) {
            throw sourceDisabled();
        }
        /*
         * 2026-11-24：Nacos 配置解析来的资源没有云厂商控制台模板——宿主配置了
         * infrastructure.console-base-url 时返回**本控制台**的资源详情深链
         * （前端 ResourceLocatorPage 已支持 ?resourceKey= 深链），未配置则维持
         * CONSOLE_LINK_UNAVAILABLE。范围已在 allowedCatalogScope + matchesAllowed
         * 两层收紧（生产观测只读/越界资源到不了这里）；链接只含资源键（哈希身份），
         * 不含任何凭据。
         */
        if (persisted.getProviderType() == InfrastructureProviderType.NACOS) {
            java.net.URI selfLink = consoleResourceLink(persisted.getResourceKey());
            if (selfLink == null) {
                throw consoleLinkUnavailable();
            }
            return new InfrastructureConsoleLinkVO(selfLink.toASCIIString());
        }
        policy.requireProductionLocation(
                persisted, InfrastructureCatalogAction.CONSOLE_LINK, access);
        java.net.URI uri;
        if (persisted.getProviderType() == InfrastructureProviderType.ALIYUN) {
            uri = aliyunLinkBuilder.build(persisted, request.getPageType());
        } else if (persisted.getProviderType()
                == InfrastructureProviderType.SELF_HOSTED) {
            uri = selfHostedLinkBuilder.build(persisted, request.getPageType());
        } else {
            throw consoleLinkUnavailable();
        }
        if (uri == null) {
            throw consoleLinkUnavailable();
        }
        return new InfrastructureConsoleLinkVO(uri.toASCIIString());
    }

    private NormalizedLiveSearch normalizeLiveSearch(
            InfrastructureResourceLiveSearchRequest request) {
        if (request == null || request.getProductType() == null
                || request.getResourceType() == null) {
            throw invalidRequest();
        }
        String environment = request.getEnvironment();
        if ("prod".equals(environment)) {
            throw scopeForbidden();
        }
        if (!"dev".equals(environment) && !"qa".equals(environment)
                && !"uat".equals(environment)) {
            throw invalidRequest();
        }
        String keyword = request.getKeyword();
        if (keyword == null || keyword.length() > MAX_KEYWORD_LENGTH) {
            throw invalidRequest();
        }
        keyword = keyword.trim();
        if (keyword.isEmpty() || InfrastructureSafeText.hasIsoControl(keyword)
                || InfrastructureSafeText.isCredentialShaped(keyword)) {
            throw invalidRequest();
        }
        if (!supportedResourceTypes(request.getProductType())
                .contains(request.getResourceType())) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
        return new NormalizedLiveSearch(
                keyword.toLowerCase(Locale.ROOT), environment,
                request.getProductType(), request.getResourceType());
    }

    private static List<InfrastructureAllowedLocation> requireLiveAllowed(
            List<InfrastructureAllowedLocation> values,
            NormalizedLiveSearch request,
            boolean allowProductionNacos) {
        List<InfrastructureAllowedLocation> result = new ArrayList<>();
        for (InfrastructureAllowedLocation location : values) {
            if (location == null || location.getProviderType() == null
                    || location.getProductType() == null) {
                throw sourceRegistrationInvalid();
            }
            if (!request.environment.equals(location.getEnvironment())
                    || request.productType != location.getProductType()) {
                continue;
            }
            if (!validRefreshLocationShape(location, allowProductionNacos)) {
                throw sourceRegistrationInvalid();
            }
            result.add(location);
        }
        if (result.isEmpty()) {
            throw sourceDisabled();
        }
        return Collections.unmodifiableList(result);
    }

    private static InfrastructureScanScope liveScanScope(
            NormalizedLiveSearch request,
            List<InfrastructureAllowedLocation> allowed,
            Set<InfrastructureResourceType> scanTypes) {
        Set<InfrastructureProviderType> providers = EnumSet.noneOf(
                InfrastructureProviderType.class);
        Set<String> regions = new LinkedHashSet<>();
        Set<String> aliases = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation location : allowed) {
            providers.add(location.getProviderType());
            regions.add(location.getRegionId());
            aliases.add(location.getRegistrationAlias());
        }
        return InfrastructureScanScope.builder()
                .environment(request.environment)
                .providerTypes(providers)
                .productTypes(Collections.singleton(request.productType))
                .requestedResourceTypes(scanTypes)
                .regionIds(regions)
                .registrationAliases(aliases)
                .build();
    }

    private LiveDiscovery discoverLiveSources(
            InfrastructureScanScope scope,
            List<InfrastructureAllowedLocation> allowed,
            NormalizedLiveSearch request,
            long totalDeadlineNanos) {
        List<InfrastructureProviderType> providers = new ArrayList<>(
                scope.getProviderTypes());
        providers.sort(Comparator.comparing(Enum::name));
        List<LiveDiscoveryFuture> discoveryFutures = new ArrayList<>();
        for (InfrastructureProviderType providerType : providers) {
            InfrastructureSourceProvider provider = providerRegistry.require(providerType);
            try {
                Future<InfrastructureSourceDiscovery> future =
                        liveSearchExecutor.submit(() -> provider.discoverSources(scope));
                discoveryFutures.add(new LiveDiscoveryFuture(
                        future, deadlineAfter(liveSourceTimeoutMillis)));
            } catch (RejectedExecutionException exception) {
                discoveryFutures.add(null);
            }
        }
        List<InfrastructureSource> sources = new ArrayList<>();
        Set<String> sourceKeys = new LinkedHashSet<>();
        boolean partial = false;
        for (LiveDiscoveryFuture discoveryFuture : discoveryFutures) {
            InfrastructureSourceDiscovery discovery = awaitLiveDiscovery(
                    discoveryFuture, totalDeadlineNanos);
            boolean successful = discovery != null
                    && discovery.getStatus() == InfrastructureScanStatus.SUCCESS
                    && discovery.getErrorCode() == null;
            boolean currentPartial = discovery != null
                    && discovery.getStatus() == InfrastructureScanStatus.PARTIAL
                    && discovery.getErrorCode()
                    == InfrastructureCatalogErrorCode.SOURCE_PARTIAL;
            if (!successful && !currentPartial) {
                partial = true;
                continue;
            }
            partial |= currentPartial;
            for (InfrastructureSource source : discovery.getSources()) {
                if (sources.size() >= liveCandidateLimit) {
                    break;
                }
                if (source == null || source.getSourceKey() == null
                        || !request.environment.equals(source.getEnvironment())
                        || request.productType != source.getProductType()
                        || !matchesAllowed(source, allowed)) {
                    continue;
                }
                try {
                    if (!source.getSourceKey().equals(keyFactory.sourceKey(source))) {
                        continue;
                    }
                } catch (InfrastructureCatalogException exception) {
                    continue;
                }
                if (sourceKeys.add(source.getSourceKey())) {
                    sources.add(source);
                }
            }
        }
        if (sources.isEmpty()) {
            if (partial) {
                throw sourceDiscoveryFailed();
            }
            throw sourceDisabled();
        }
        return new LiveDiscovery(sources, partial);
    }

    private InfrastructureSourceDiscovery awaitLiveDiscovery(
            LiveDiscoveryFuture liveFuture, long totalDeadlineNanos) {
        if (liveFuture == null) {
            return null;
        }
        Future<InfrastructureSourceDiscovery> future = liveFuture.future;
        long remainingNanos = Math.min(
                remainingNanos(liveFuture.sourceDeadlineNanos),
                remainingNanos(totalDeadlineNanos));
        if (remainingNanos <= 0L && !future.isDone()) {
            future.cancel(true);
            return null;
        }
        try {
            return remainingNanos <= 0L
                    ? future.get()
                    : future.get(remainingNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException | CancellationException
                | ExecutionException exception) {
            future.cancel(true);
            return null;
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static boolean matchesLiveResource(
            ScannedInfrastructureResource resource,
            NormalizedLiveSearch request) {
        return resource != null
                && resource.getResourceType() == request.resourceType
                && resource.getResourceName() != null
                && resource.getResourceName().toLowerCase(Locale.ROOT)
                .contains(request.keyword);
    }

    private static String liveGroupKey(
            InfrastructureProductType productType,
            ScannedInfrastructureResource resource) {
        return productType.name() + "\u0000" + resource.getResourceType().name()
                + "\u0000" + Objects.toString(resource.getParentPath(), "")
                + "\u0000" + resource.getResourceName();
    }

    private InfrastructureScanBatch awaitLiveScan(
            LiveScanFuture liveFuture, long totalDeadlineNanos) {
        Instant attemptedAt = clock.instant();
        if (liveFuture == null) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        }
        Future<InfrastructureScanBatch> future = liveFuture.future;
        long remainingNanos = Math.min(
                remainingNanos(liveFuture.sourceDeadlineNanos),
                remainingNanos(totalDeadlineNanos));
        if (remainingNanos <= 0L && !future.isDone()) {
            // 2026-11-26 §6.20 补刀：轮次/总预算在该源开始前已耗尽——它**从未执行**，
            // 记 SOURCE_TIMEOUT（dur=0）会把「预算不够」伪装成中间件超时并经退避放大。
            // 如实记 SOURCE_BUSY；真正执行后超时（get 超时）仍记 SOURCE_TIMEOUT。
            future.cancel(true);
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        }
        try {
            InfrastructureScanBatch batch = remainingNanos <= 0L
                    ? future.get()
                    : future.get(remainingNanos, TimeUnit.NANOSECONDS);
            return batch == null
                    ? InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt)
                    : batch;
        } catch (TimeoutException exception) {
            future.cancel(true);
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, attemptedAt);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt);
        } catch (CancellationException exception) {
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, attemptedAt);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            InfrastructureCatalogErrorCode errorCode =
                    cause instanceof InfrastructureCatalogException
                    ? ((InfrastructureCatalogException) cause).getErrorCode()
                    : InfrastructureCatalogErrorCode.INTERNAL_ERROR;
            return InfrastructureScanBatch.failed(errorCode, attemptedAt);
        }
    }

    private static long deadlineAfter(long timeoutMillis) {
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        long now = System.nanoTime();
        long deadline = now + timeoutNanos;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    private static long remainingNanos(long deadlineNanos) {
        return deadlineNanos - System.nanoTime();
    }

    /**
     * 二百四十四批 F：资源目录跨页排序下推——显式排序键白名单。列名为投影表
     * （infra_resource_search_doc）物理列硬编码，非用户输入；asc/desc 字面量拼接，
     * 注入面封闭（同连接侧 orderByOf 铁律）。nulls last 保证空时间排页尾，
     * id 决胜跨页稳定。未知键返回 null=回退既有排序（排序是锦上添花，不 400）。
     * 显式排序覆盖 BM25 打分序：用户点列头的意图优先（与连接侧「确定性列排序
     * 优先」同一取舍方向）；未传 sortBy 时行为完全不变。
     */
    static String resourceOrderByOf(String sortBy, String sortOrder) {
        if (sortBy == null || sortBy.trim().isEmpty()) {
            return null;
        }
        boolean desc = "desc".equalsIgnoreCase(sortOrder);
        switch (sortBy) {
            case "instanceCount":
                return desc ? "instance_count desc nulls last, id desc"
                        : "instance_count asc nulls last, id asc";
            case "lastSeenAt":
                return desc ? "last_seen_at desc nulls last, id desc"
                        : "last_seen_at asc nulls last, id asc";
            // 2026-11-21 波8 B3：member_count 是投影表既有物理列（与 instance_count
            // 不同维：成员数=活跃物理行，实例数=distinct instance_id）。刻意不加
            // structureVariantCount——投影表无该列，服务端排序需先扩投影维护链
            // （V19 迁移+双表加列+维护器），超出本轮刀口，见任务报告。
            case "memberCount":
                return desc ? "member_count desc nulls last, id desc"
                        : "member_count asc nulls last, id asc";
            case "displayName":
                return desc ? "display_name desc, id desc"
                        : "display_name asc, id asc";
            default:
                return null;
        }
    }

    private NormalizedQuery normalizeQuery(
            InfrastructureResourceQuery query, InfrastructureAccessScope access) {
        if (query == null) {
            throw invalidRequest();
        }
        List<String> environments = requireEnvironments(query.getEnvironments());
        // Read-only production observation lets a view-only account keep production in scope.
        // The per-product decision still belongs to the policy through allowedCatalogScope.
        if (environments.contains("prod") && !hasBoth(access)
                && !(access != null && access.isViewAllowed()
                && policy.productionObservationEnabled())) {
            throw scopeForbidden();
        }
        List<InfrastructureProductType> products = requireProducts(query.getProductTypes());
        Set<InfrastructureProductType> selectedProducts = products.isEmpty()
                ? EnumSet.allOf(InfrastructureProductType.class)
                : EnumSet.copyOf(products);
        Set<InfrastructureResourceType> resources =
                requireResourceTypes(query.getResourceTypes(), selectedProducts);
        List<InfrastructureStructureStatus> structureStatuses =
                safeEnumList(query.getStructureStatuses());
        int pageNumber = query.getPageNum();
        int pageSize = query.getPageSize();
        if (pageNumber < 1 || pageNumber > MAX_PAGE_NUMBER
                || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw invalidRequest();
        }
        long offset = (long) (pageNumber - 1) * pageSize;
        if (offset < 0L || offset + pageSize > maxSearchGroups
                || offset > Integer.MAX_VALUE) {
            throw invalidRequest();
        }
        String keyword = query.getKeyword();
        if (keyword != null && keyword.length() > MAX_KEYWORD_LENGTH) {
            throw invalidRequest();
        }
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (normalizedKeyword != null
                && (InfrastructureSafeText.hasIsoControl(normalizedKeyword)
                || InfrastructureSafeText.isCredentialShaped(normalizedKeyword))) {
            throw invalidRequest();
        }
        InfrastructureMatchMode matchMode = query.getMatchMode() == null
                ? InfrastructureMatchMode.CONTAINS : query.getMatchMode();
        // 1.0.10：parentPath 透传（库包含表）——去空白；空串归 null；超长拒
        String parentPath = query.getParentPath() == null ? null : query.getParentPath().trim();
        if (parentPath != null && parentPath.isEmpty()) {
            parentPath = null;
        }
        if (parentPath != null && parentPath.length() > 256) {
            throw invalidRequest();
        }
        // 2026-11-21 波7 K4：sourceIds（按来源过滤）——trim、去空、去重；
        // 字符集不校验（见 restrictByRequestedSourceIds：交集滤垃圾，无注入面）。
        List<String> sourceIds = new ArrayList<>();
        if (query.getSourceIds() != null) {
            for (String sourceId : query.getSourceIds()) {
                if (sourceId == null) {
                    continue;
                }
                String trimmed = sourceId.trim();
                if (!trimmed.isEmpty() && !sourceIds.contains(trimmed)) {
                    sourceIds.add(trimmed);
                }
            }
        }
        // 2026-11-21 波9 W-J3：locationHealth（位置健康过滤）——大写四态白名单归一。
        List<String> locationHealthStates = normalizeLocationHealthStates(
                query.getLocationHealth());
        return new NormalizedQuery(
                normalizedKeyword,
                parentPath,
                matchMode,
                environments, products, resources, structureStatuses,
                pageNumber, pageSize,
                query.getCursor(),
                sourceIds,
                locationHealthStates);
    }

    /**
     * 2026-11-21 波9 W-J3：位置健康过滤值归一——口径与连接侧
     * {@code InfrastructureConnectionQueryNormalizer#normalizeHealthStates} 逐条同款
     * （空白项跳过、大写归一、未知值报错、LinkedHashSet 去重保序），值域=detail 侧
     * locationHealth 的四态（落库列 health_state 大写，V8 CHECK 约束）。未知值报
     * INVALID_REQUEST 而非静默丢弃——「筛了但没生效」是最难排查的错觉（连接侧同判例）。
     */
    private static List<String> normalizeLocationHealthStates(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            if (!LOCATION_HEALTH_STATES.contains(upper)) {
                throw invalidRequest();
            }
            normalized.add(upper);
        }
        return Collections.unmodifiableList(new ArrayList<>(normalized));
    }

    /**
     * 权限下推（2.0.0 重构）注：旧实现在此维护「authorizedIdentities 30s TTL 缓存 +
     * identity 全集物化 + projectionFilter 全开省略」三层设施，因应用侧物化 35k 行
     * identity 跨网络拉取实测 8.6s（超 5s statement_timeout，冷启动首查必 500 且
     * 缓存无机会填充）而整体退役——权限过滤改为 mapper 层 EXISTS 半连接在服务端
     * 完成（search/suggest/stats/options 四路径统一，见 SearchDocMapper.xml
     * TrustedLocationExists 片段）。
     */

    /**
     * V4：options 的目录更新时间。快照就绪时取组行 max(lastSeenAt)——避免
     * latestFilteredCatalogTime 的权限 OR 链全表扫。语义偏差声明：快照口径为权限前的
     * 全目录最近时间（现状 SQL 为权限后）；「目录何时有更新」的展示不含资源内容，
     * 泄露面可接受——换 options 从 6.9s 降到毫秒级。
     */
    private Instant latestCatalogSeenAt(List<InfrastructureAllowedLocation> allowed) {
        // 聚合表就绪 → SQL 直查 max(last_seen_at)，替代内存快照遍历（options 路径不再依赖快照设施）
        if (groupMapper != null) {
            return instant(groupMapper.selectMaxLastSeenAt(runtime.origin()));
        }
        return latestFilteredCatalogTime(allowed);
    }

    /**
     * 2026-11-27 / 2026-12-07：按环境过滤位置候选（跨环境定位 + 单云账号多环境实例纠偏）。
     *
     * <p>null/空 = 不过滤（原 fail-over 行为）。非空时：
     * <ol>
     *   <li>先按 {@link InfrastructureCloudEnvironmentResolver#effectiveEnvironment} 匹配，
     *       并将「标签/实例名明确命中目标环境」的位置（如 {@code prd-rmq-price} / {@code uat2-rmq-5-tx}）
     *       排在「无明确标识仅回退登记环境」的位置之前，确保 {@code ?environment=prod} 不会误选
     *       挂在 prod 云账号下的 {@code qa2-*}/{@code uat2-*} 实例；</li>
     *   <li>仅当无一位置按有效环境命中时，才对「有效环境为 null/未明」的行回退原始 {@code environment}
     *       大小写不敏感匹配（仍遵守未标环境不冒充任何环境的不变量）。</li>
     * </ol>
     * </p>
     */
    static List<InfrastructureResourceCatalog> filterLocationsByEnvironment(
            List<InfrastructureResourceCatalog> locations, String environment) {
        if (environment == null || environment.trim().isEmpty()) {
            return locations;
        }
        String rawTarget = environment.trim();
        String normalizedTarget = InfrastructureCloudEnvironmentResolver.normalizeEnvironment(rawTarget);
        if (normalizedTarget == null) {
            return Collections.emptyList();
        }
        List<InfrastructureResourceCatalog> explicitMatches = new ArrayList<>();
        List<InfrastructureResourceCatalog> fallbackMatches = new ArrayList<>();
        for (InfrastructureResourceCatalog location : locations) {
            if (location == null) {
                continue;
            }
            Map<String, String> attrs = extractRawSafeAttributesLightweight(location.getSafeAttributes());
            String inferred = InfrastructureCloudEnvironmentResolver.inferredEnvironment(
                    location.getInstanceName(), attrs);
            String effective = inferred != null
                    ? inferred
                    : InfrastructureCloudEnvironmentResolver.normalizeEnvironment(location.getEnvironment());
            if (effective != null && effective.equalsIgnoreCase(normalizedTarget)) {
                if (inferred != null) {
                    explicitMatches.add(location);
                } else {
                    fallbackMatches.add(location);
                }
            }
        }
        if (!explicitMatches.isEmpty() || !fallbackMatches.isEmpty()) {
            List<InfrastructureResourceCatalog> matched =
                    new ArrayList<>(explicitMatches.size() + fallbackMatches.size());
            matched.addAll(explicitMatches);
            matched.addAll(fallbackMatches);
            return matched;
        }
        List<InfrastructureResourceCatalog> rawFallback = new ArrayList<>();
        for (InfrastructureResourceCatalog location : locations) {
            if (location == null) {
                continue;
            }
            Map<String, String> attrs = extractRawSafeAttributesLightweight(location.getSafeAttributes());
            String effective = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(location, attrs);
            if (effective == null && location.getEnvironment() != null
                    && location.getEnvironment().trim().equalsIgnoreCase(rawTarget)) {
                rawFallback.add(location);
            }
        }
        return rawFallback;
    }

    private static InfrastructureCatalogException environmentUnavailable(
            String environment, List<InfrastructureResourceCatalog> allLocations) {
        String envText = environment == null ? "" : environment.trim();
        String availableEnvs = availableEffectiveEnvironments(allLocations);
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                "该资源在环境 [" + envText + "] 下暂无可用元信息位置（可用环境: " + availableEnvs + "）");
    }

    private static String availableEffectiveEnvironments(
            List<InfrastructureResourceCatalog> locations) {
        Set<String> envs = new LinkedHashSet<String>();
        if (locations != null) {
            for (InfrastructureResourceCatalog loc : locations) {
                if (loc == null) {
                    continue;
                }
                String eff = effectiveEnvironmentOf(loc);
                if (eff != null && !eff.isEmpty()) {
                    envs.add(eff);
                }
            }
        }
        if (envs.isEmpty()) {
            return "无";
        }
        List<String> sorted = new ArrayList<String>(envs);
        Collections.sort(sorted);
        return String.join(", ", sorted);
    }

    private static String effectiveEnvironmentOf(InfrastructureResourceCatalog location) {
        if (location == null) {
            return null;
        }
        Map<String, String> attrs = extractRawSafeAttributesLightweight(location.getSafeAttributes());
        String effective = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(location, attrs);
        return effective != null ? effective : location.getEnvironment();
    }

    private static boolean isUnfilteredSearch(
            InfrastructureResourceQuery query, NormalizedQuery normalized) {
        return normalized.keyword == null
                && normalized.parentPath == null
                && normalized.environments.isEmpty()
                && normalized.productTypes.isEmpty()
                && (query.getResourceTypes() == null || query.getResourceTypes().isEmpty())
                && normalized.structureStatuses.isEmpty()
                && normalized.sourceIds.isEmpty()
                && normalized.locationHealthStates.isEmpty();
    }

    private Long warmCatalogStatsLogicalTotal(
            InfrastructureCatalogOrigin origin, List<InfrastructureAllowedLocation> allowed) {
        if (origin == null || allowed == null || allowed.isEmpty()) {
            return null;
        }
        AggregateEntry<InfrastructureCatalogStatsVO> entry =
                catalogStatsCache.getIfPresent(catalogStatsCacheKey(origin, allowed));
        if (entry == null || entry.value == null || entry.degraded) {
            return null;
        }
        if (!aggregateEntrySwrEligible(entry, System.currentTimeMillis(), true)) {
            return null;
        }
        long logicalCount = entry.value.getLogicalCount();
        if (logicalCount <= 0L || logicalCount > maxSearchGroups) {
            return null;
        }
        return Long.valueOf(logicalCount);
    }

    /**
     * 轻量解析目录行 {@code safe_attributes} JSON（用于静态环境过滤，不依赖注入的 ObjectMapper）。
     * 仅提取纯字符串键值对并忽略任何凭据键/值形态；格式异常静默返回空 Map。
     */
    private static Map<String, String> extractRawSafeAttributesLightweight(String json) {
        if (json == null || json.trim().isEmpty() || "{}".equals(json.trim())) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> raw = LIGHTWEIGHT_ATTR_MAPPER.readValue(
                    json, new TypeReference<Map<String, Object>>() { });
            if (raw == null || raw.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, String> result = new LinkedHashMap<String, String>();
            for (Map.Entry<String, Object> entry : raw.entrySet()) {
                String k = entry.getKey();
                Object v = entry.getValue();
                if (k == null || !(v instanceof String)) {
                    continue;
                }
                String text = ((String) v).trim();
                if (text.isEmpty() || InfrastructureSafeText.isCredentialKey(k)
                        || InfrastructureSafeText.isCredentialShaped(text)) {
                    continue;
                }
                result.put(k, text);
            }
            return result;
        } catch (RuntimeException | java.io.IOException ignored) {
            return Collections.emptyMap();
        }
    }

    private static final ObjectMapper LIGHTWEIGHT_ATTR_MAPPER = new ObjectMapper();

    private List<InfrastructureResourceCatalog> authorizedGroupLocations(
            InfrastructureResourceCatalog group,
            List<InfrastructureAllowedLocation> allowed,
            InfrastructureCatalogAction action,
            InfrastructureAccessScope access,
            boolean repeatPolicyGate) {
        return authorizedGroupLocations(group, allowed, action, access, repeatPolicyGate, null);
    }

    private List<InfrastructureResourceCatalog> authorizedGroupLocations(
            InfrastructureResourceCatalog group,
            List<InfrastructureAllowedLocation> allowed,
            InfrastructureCatalogAction action,
            InfrastructureAccessScope access,
            boolean repeatPolicyGate,
            List<String> environments) {
        List<InfrastructureResourceCatalog> rows = environments == null || environments.isEmpty()
                ? catalogMapper.selectLogicalFamilyLocations(
                        runtime.origin(), group.getLogicalFamilyKey(), group.getResourceKey())
                : catalogMapper.selectLogicalFamilyLocationsByEnvironments(
                        runtime.origin(), group.getLogicalFamilyKey(), group.getResourceKey(), environments);
        List<InfrastructureResourceCatalog> candidates = safeRows(rows);
        List<InfrastructureResourceCatalog> result = new ArrayList<>();
        for (InfrastructureResourceCatalog location : candidates) {
            if (!sameGroup(group, location)
                    || !Boolean.TRUE.equals(location.getActive())
                    || !matchesAllowed(location, allowed)) {
                continue;
            }
            if (repeatPolicyGate
                    && (!Objects.equals(group.getResourceKey(), location.getResourceKey())
                    || (environments != null && !environments.isEmpty()))) {
                try {
                    policy.requireProductionLocation(location, action, access);
                } catch (InfrastructureCatalogException exception) {
                    if (exception.getErrorCode() == InfrastructureCatalogErrorCode.SOURCE_DISABLED
                            || exception.getErrorCode()
                            == InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN
                            || exception.getErrorCode()
                            == InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID) {
                        continue;
                    }
                    throw exception;
                }
            }
            result.add(location);
        }
        return result;
    }

    private static List<String> parentPathSummary(Set<String> parentPaths) {
        List<String> sorted = new ArrayList<>(parentPaths);
        Collections.sort(sorted);
        return sorted.size() > PARENT_PATH_SUMMARY_LIMIT
                ? new ArrayList<>(sorted.subList(0, PARENT_PATH_SUMMARY_LIMIT))
                : sorted;
    }

    private InfrastructureResourceGroupVO toGroup(
            List<InfrastructureResourceCatalog> locations) {
        if (locations == null || locations.isEmpty()) {
            throw internalError();
        }
        InfrastructureResourceCatalog first = locations.get(0);
        Set<String> environmentSet = new LinkedHashSet<>();
        Instant lastSeenAt = null;
        // 2026-11-22 波14 W-J4（M1 缺口）：first_seen_at 组聚合取 min——「首次发现」
        // 是组内任一位置最早入目录的时刻（与 lastSeenAt 取 max 同循环、反向比较）。
        // 全组列缺席保持 null，不造默认。
        Instant firstSeenAt = null;
        for (InfrastructureResourceCatalog location : locations) {
            if (!sameGroup(first, location)) {
                throw internalError();
            }
            String effectiveEnv = effectiveEnvironmentOf(location);
            environmentSet.add(effectiveEnv != null ? effectiveEnv : location.getEnvironment());
            Instant current = instant(location.getLastSeenAt());
            if (current != null && (lastSeenAt == null || current.isAfter(lastSeenAt))) {
                lastSeenAt = current;
            }
            Instant firstSeen = instant(location.getFirstSeenAt());
            if (firstSeen != null
                    && (firstSeenAt == null || firstSeen.isBefore(firstSeenAt))) {
                firstSeenAt = firstSeen;
            }
        }
        List<String> environments = new ArrayList<>(environmentSet);
        Collections.sort(environments);
        Set<String> physicalKeys = new LinkedHashSet<>();
        Set<String> parentPaths = new LinkedHashSet<>();
        EnumSet<InfrastructureShardPattern> patterns =
                EnumSet.noneOf(InfrastructureShardPattern.class);
        Set<String> variantFingerprints = new LinkedHashSet<>();
        for (InfrastructureResourceCatalog location : locations) {
            physicalKeys.add(physicalIdentity(location));
            if (location.getParentPath() != null && !location.getParentPath().trim().isEmpty()) {
                parentPaths.add(location.getParentPath());
            }
            patterns.add(location.getShardPattern() == null
                    ? InfrastructureShardPattern.PHYSICAL_ONLY : location.getShardPattern());
            variantFingerprints.add(location.getStructureFingerprint());
        }
        InfrastructureStructureStatus structureStatus;
        int structureVariantCount;
        if (first.getResourceType() != InfrastructureResourceType.TABLE) {
            structureStatus = InfrastructureStructureStatus.NOT_APPLICABLE;
            structureVariantCount = 0;
        } else {
            structureVariantCount = variantFingerprints.size();
            if (variantFingerprints.contains(null)) {
                structureStatus = InfrastructureStructureStatus.UNFINGERPRINTED;
            } else if (variantFingerprints.size() > 1) {
                structureStatus = InfrastructureStructureStatus.STRUCTURE_DRIFT;
            } else {
                structureStatus = InfrastructureStructureStatus.CONSISTENT;
            }
        }
        String logicalName = first.getLogicalResourceName() == null
                ? first.getResourceName() : first.getLogicalResourceName();
        return new InfrastructureResourceGroupVO(
                first.getResourceKey(), first.getResourceName(), logicalName,
                first.getProductType(), first.getResourceType(),
                environments, locations.size(), physicalKeys.size(), structureVariantCount,
                structureStatus, new ArrayList<>(patterns),
                first.getResourceType() == InfrastructureResourceType.TABLE
                        ? parentPaths.size() : 0,
                first.getResourceType() == InfrastructureResourceType.TABLE
                        ? parentPathSummary(parentPaths)
                        : Collections.<String>emptyList(),
                "ACTIVE", lastSeenAt, firstSeenAt, null);
    }

    private InfrastructureResourceLocationVO toLocation(
            InfrastructureResourceCatalog location) {
        Map<String, String> attributes = safeAttributes(location);
        // 2.0.26：Nacos 坐标按 provider 透出（含 prod——2.0.10 起生产只读观测政策
        // 已放行，坐标是安全元数据；写入凭据仍由交付链红线控制）。旧守卫把 prod
        // 一律置 null 是"prod 不透出"时代的残留，曾致 19 个 L2 审计失败。
        boolean exposeNacosLocator = location.getProviderType()
                == InfrastructureProviderType.NACOS;
        String effectiveEnvironment = InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                location.getEnvironment(), location.getInstanceName(), attributes);
        return new InfrastructureResourceLocationVO(
                location.getResourceKey(), location.getResourceName(),
                location.getLogicalResourceName() == null
                        ? location.getResourceName() : location.getLogicalResourceName(),
                structureVariantId(location.getStructureFingerprint()), location.getShardPattern(),
                location.getEnvironment(),
                effectiveEnvironment,
                location.getProviderType(), location.getProductType(),
                location.getRegistrationAlias(),
                location.getRegionId(), location.getInstanceId(),
                location.getInstanceName(), location.getParentPath(),
                exposeNacosLocator ? location.getNamespaceId() : null,
                exposeNacosLocator ? location.getNamespaceName() : null,
                exposeNacosLocator ? location.getConfigGroup() : null,
                exposeNacosLocator ? location.getDataId() : null,
                attributes, instant(location.getLastVerifiedAt()));
    }

    private List<InfrastructureResourceStructureVariantVO> structureVariants(
            List<InfrastructureResourceCatalog> locations) {
        Map<String, Set<String>> resources = new LinkedHashMap<>();
        Map<String, Set<String>> environments = new LinkedHashMap<>();
        Map<String, String> ids = new LinkedHashMap<>();
        for (InfrastructureResourceCatalog location : locations) {
            String fingerprintKey = location.getStructureFingerprint();
            String variantId = structureVariantId(fingerprintKey);
            String previous = ids.putIfAbsent(variantId, fingerprintKey);
            if (previous != null && !Objects.equals(previous, fingerprintKey)) {
                throw internalError();
            }
            resources.computeIfAbsent(variantId, ignored -> new LinkedHashSet<>())
                    .add(physicalIdentity(location));
            String effectiveEnv = effectiveEnvironmentOf(location);
            environments.computeIfAbsent(variantId, ignored -> new LinkedHashSet<>())
                    .add(effectiveEnv != null ? effectiveEnv : location.getEnvironment());
        }
        List<InfrastructureResourceStructureVariantVO> result = new ArrayList<>();
        for (String variantId : resources.keySet()) {
            List<String> sorted = new ArrayList<>(environments.get(variantId));
            Collections.sort(sorted);
            result.add(new InfrastructureResourceStructureVariantVO(
                    variantId, resources.get(variantId).size(), sorted));
        }
        result.sort(Comparator.comparing(
                InfrastructureResourceStructureVariantVO::getStructureVariantId));
        return Collections.unmodifiableList(result);
    }

    /** 无指纹行的变体占位 ID：detail 契约产出，table-metadata 必须能消费（对偶口径）。 */
    static final String UNFINGERPRINTED_VARIANT = "unfingerprinted";

    private static String structureVariantId(String fingerprint) {
        if (fingerprint == null || fingerprint.trim().isEmpty()) {
            return UNFINGERPRINTED_VARIANT;
        }
        if (!fingerprint.matches("[0-9a-f]{64}")) {
            throw internalError();
        }
        return fingerprint.substring(0, 12);
    }

    private Map<String, String> safeAttributes(InfrastructureResourceCatalog location) {
        String json = location.getSafeAttributes();
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(
                    json, new TypeReference<Map<String, Object>>() { });
            return safeAttributeValidator.validate(
                    location.getProductType(), location.getResourceType(), raw);
        } catch (InfrastructureCatalogException exception) {
            throw exception;
        } catch (RuntimeException | java.io.IOException exception) {
            throw internalError();
        }
    }

    private InfrastructureResourceScanStateVO toState(
            InfrastructureResourceScanState state,
            String sourceDisplayName) {
        return new InfrastructureResourceScanStateVO(
                state.getSourceKey(), sourceDisplayName, state.getStatus(),
                instant(state.getLastAttemptAt()), instant(state.getLastSuccessAt()),
                state.getDurationMillis() == null ? 0L : state.getDurationMillis(),
                state.getResourceCount() == null ? 0 : state.getResourceCount(),
                state.getErrorCode(),
                // 2026-11-21 波8 B3：退避到期时间透传（null=不在退避期，前端不显示）
                instant(state.getNextAttemptAfter()));
    }

    private static String sourceDisplayName(InfrastructureResourceCatalog row) {
        List<String> parts = new ArrayList<>();
        parts.add(row.getEnvironment());
        parts.add(hasText(row.getRegistrationAlias())
                ? row.getRegistrationAlias() : row.getProviderType().name());
        if (row.getProviderType() == InfrastructureProviderType.NACOS
                && isTestEnvironment(row.getEnvironment())
                && hasText(row.getDataId())) {
            parts.add(row.getDataId());
        }
        return String.join(" · ", parts);
    }

    private static boolean isTestEnvironment(String environment) {
        return "dev".equals(environment)
                || "qa".equals(environment)
                || "uat".equals(environment);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private InfrastructureSource verificationSource(
            InfrastructureResourceCatalog row) {
        SourceLocator locator = null;
        if (row.getProviderType() == InfrastructureProviderType.NACOS) {
            locator = nacosLocator(row);
        }
        // 仅向云来源（ALIYUN/TENCENT）透传 cloudAccountEnv 凭据域属性；严禁把子资源（TABLE/TOPIC/QUEUE）
        // 的行级 safeAttributes（如 engine/tableType）灌入 InfrastructureSource，避免触发源属性白名单 400。
        Map<String, String> immutableAttrs = Collections.emptyMap();
        if (row.getProviderType() == InfrastructureProviderType.ALIYUN
                || row.getProviderType() == InfrastructureProviderType.TENCENT) {
            Map<String, String> rowAttrs = extractRawSafeAttributesLightweight(row.getSafeAttributes());
            String accountEnv = rowAttrs.get(InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY);
            if (!hasText(accountEnv) && hasText(row.getEnvironment())) {
                accountEnv = row.getEnvironment().trim().toLowerCase(Locale.ROOT);
            }
            if (hasText(accountEnv)) {
                immutableAttrs = Collections.singletonMap(
                        InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY, accountEnv);
            }
        }
        InfrastructureSource candidate = InfrastructureSource.builder()
                .providerType(row.getProviderType())
                .environment(row.getEnvironment())
                .regionId(row.getRegionId())
                .productType(row.getProductType())
                .registrationAlias(row.getRegistrationAlias())
                .instanceId(row.getInstanceId())
                .instanceName(row.getInstanceName())
                .clusterAlias(row.getProviderType()
                        == InfrastructureProviderType.SELF_HOSTED
                        ? row.getRegistrationAlias() : null)
                .namespaceId(row.getNamespaceId())
                .namespaceName(row.getNamespaceName())
                .group(row.getConfigGroup())
                .dataId(row.getDataId())
                .connectionLocator(locator)
                .safeAttributes(immutableAttrs)
                .build();
        String sourceKey = keyFactory.sourceKey(candidate);
        if (!sourceKey.equals(row.getSourceKey())) {
            throw sourceRegistrationInvalid();
        }
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(candidate.getProviderType())
                .environment(candidate.getEnvironment())
                .regionId(candidate.getRegionId())
                .productType(candidate.getProductType())
                .registrationAlias(candidate.getRegistrationAlias())
                .instanceId(candidate.getInstanceId())
                .instanceName(candidate.getInstanceName())
                .clusterAlias(candidate.getClusterAlias())
                .namespaceId(candidate.getNamespaceId())
                .namespaceName(candidate.getNamespaceName())
                .group(candidate.getGroup())
                .dataId(candidate.getDataId())
                .connectionLocator(candidate.getConnectionLocator())
                .safeAttributes(candidate.getSafeAttributes())
                .build();
    }

    private List<InfrastructureResourceCatalog> verificationLocations(
            InfrastructureResourceCatalog persisted,
            List<InfrastructureAllowedLocation> allowed,
            InfrastructureVerifyScope scope,
            InfrastructureAccessScope access) {
        if (scope == InfrastructureVerifyScope.RESOURCE_ONLY) {
            return Collections.singletonList(persisted);
        }
        if (scope != InfrastructureVerifyScope.ALL_LOCATIONS) {
            throw invalidRequest();
        }
        List<InfrastructureResourceCatalog> locations = authorizedGroupLocations(
                persisted, allowed, InfrastructureCatalogAction.VERIFY,
                access, false);
        if (locations.isEmpty()) {
            throw sourceDisabled();
        }
        return locations;
    }

    private SourceLocator nacosLocator(InfrastructureResourceCatalog row) {
        // 1.0.5：类目按产品推导（与连接中心权威映射一致）；不支持的产品保持 sourceDisabled
        String expectedCategory = locatorCategoryOf(row.getProductType());
        if (expectedCategory == null) {
            throw sourceDisabled();
        }
        List<InfrastructureResourceScanState> states = safeStates(
                scanStateMapper.selectBySourceKeys(
                        runtime.origin(),
                        Collections.singletonList(row.getSourceKey())));
        if (states.size() != 1) {
            throw sourceRegistrationInvalid();
        }
        InfrastructureResourceScanState state = states.get(0);
        String expectedLocatorSourceKey = locatorDigest(
                row.getRegionId(), row.getInstanceId(), row.getNamespaceId(),
                row.getConfigGroup(), row.getDataId());
        String expectedConnectionId = "infra-" + locatorDigest(
                expectedLocatorSourceKey, row.getInstanceName(),
                row.getNamespaceName(), state == null
                        ? null : state.getLocatorConfigFormat(),
                expectedCategory, row.getProductType().name());
        if (state == null || !row.getSourceKey().equals(state.getSourceKey())
                || !LOCATOR_CONNECTION_ID.matcher(
                value(state.getLocatorConnectionId())).matches()
                || !LOCATOR_SOURCE_KEY.matcher(
                value(state.getLocatorSourceKey())).matches()
                || !LOCATOR_CONFIG_FORMATS.contains(
                state.getLocatorConfigFormat())
                || !expectedCategory.equals(state.getLocatorCategory())
                || !expectedLocatorSourceKey.equals(
                state.getLocatorSourceKey())
                || !expectedConnectionId.equals(
                state.getLocatorConnectionId())) {
            throw sourceRegistrationInvalid();
        }
        return new SourceLocator(
                state.getLocatorConnectionId(), state.getLocatorSourceKey(),
                row.getRegionId(), row.getInstanceId(), row.getInstanceName(),
                row.getNamespaceId(), row.getNamespaceName(),
                row.getConfigGroup(), row.getDataId(),
                state.getLocatorConfigFormat(), state.getLocatorCategory(),
                row.getProductType().name());
    }

    private static InfrastructureVerificationTarget verificationTarget(
            InfrastructureResourceCatalog row) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(row.getResourceKey())
                .productType(row.getProductType())
                .resourceType(row.getResourceType())
                .resourceName(row.getResourceName())
                .parentPath(row.getParentPath())
                .build();
    }

    private static void requireVerificationResult(
            InfrastructureVerificationResult result,
            InfrastructureResourceCatalog row) {
        if (result == null || result.getStatus() == null
                || result.getAttemptedAt() == null
                || result.getDurationMillis() < 0L
                || !row.getSourceKey().equals(result.getSourceKey())
                || !row.getResourceKey().equals(result.getResourceKey())) {
            throw internalError();
        }
    }

    private static boolean isNacosDatabase(
            InfrastructureProductType productType) {
        return productType == InfrastructureProductType.MYSQL
                || productType == InfrastructureProductType.POLARDB_MYSQL
                || productType == InfrastructureProductType.POSTGRESQL
                || productType == InfrastructureProductType.POLARDB_POSTGRESQL
                // 2026-11-29：Oracle/SQL Server 的连接 category 同为 DATABASE；
                // locator 反推与写入端 digest 必须同源，否则恒 sourceDisabled。
                || productType == InfrastructureProductType.ORACLE
                || productType == InfrastructureProductType.SQLSERVER;
    }

    /**
     * Nacos locator 类目（与连接中心 category() 权威映射一致，scan_state 实证）：
     * DB 系 DATABASE、KAFKA/ROCKETMQ/RABBITMQ MESSAGE_QUEUE、ELASTICSEARCH SEARCH；
     * 其余产品不可定位（null）。
     */
    private static String locatorCategoryOf(InfrastructureProductType productType) {
        if (isNacosDatabase(productType)) {
            return "DATABASE";
        }
        if (productType == InfrastructureProductType.KAFKA
                || productType == InfrastructureProductType.ROCKETMQ
                || productType == InfrastructureProductType.RABBITMQ) {
            return "MESSAGE_QUEUE";
        }
        if (productType == InfrastructureProductType.ELASTICSEARCH) {
            return "SEARCH";
        }
        // 2026-09-04 元信息面板轮补映射：REDIS/MILVUS 的 NACOS 来源此前反推 locator
        // 恒 sourceDisabled（连接 id digest 的 category 侧从未对上）。权威映射取
        // InfrastructureProductCapabilityRegistry 的 architecture 标签（CACHE /
        // VECTOR_DATABASE），两侧同源后 digest 一致，连接解析链解锁。
        if (productType == InfrastructureProductType.REDIS) {
            return "CACHE";
        }
        if (productType == InfrastructureProductType.MILVUS) {
            return "VECTOR_DATABASE";
        }
        // 2026-11-29：OSS/COS 的 Nacos 连接 category 就是 OBJECT_STORAGE
        // （连接侧 facet 实证）；不映射会让 locator 反推恒 sourceDisabled。
        if (productType == InfrastructureProductType.OSS) {
            return "OBJECT_STORAGE";
        }
        return null;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String locatorDigest(String... values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                if (value == null) {
                    updateDigestLength(digest, -1);
                } else {
                    byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
                    updateDigestLength(digest, encoded.length);
                    digest.update(encoded);
                }
            }
            char[] result = new char[64];
            char[] hex = "0123456789abcdef".toCharArray();
            byte[] bytes = digest.digest();
            for (int index = 0; index < bytes.length; index++) {
                int current = bytes[index] & 0xff;
                result[index * 2] = hex[current >>> 4];
                result[index * 2 + 1] = hex[current & 0x0f];
            }
            return new String(result);
        } catch (NoSuchAlgorithmException exception) {
            throw internalError();
        }
    }

    private static void updateDigestLength(
            MessageDigest digest, int length) {
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
    }

    private List<String> sourceKeys(List<InfrastructureAllowedLocation> allowed) {
        Set<String> result = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation location : allowed) {
            if (location.isConnectionDataIds()) {
                continue;
            }
            // 2026-11-30：云「纳管全部实例」通配坐标（instanceId=null）没有单一 sourceKey——
            // 拼键会在 validateSource(require instanceId) 处抛 INVALID_REQUEST，把只读
            // /options 整条打成 400（生产实证）。通配来源由 resolveAuthorizedSourceKeys
            // 的 wildcard 分支解析，这里跳过。
            if (cloudWildcard(location)) {
                continue;
            }
            InfrastructureSource source = source(location);
            result.add(keyFactory.sourceKey(source));
        }
        List<String> values = new ArrayList<>(result);
        Collections.sort(values);
        return values;
    }

    private InfrastructureSource source(InfrastructureAllowedLocation location) {
        return InfrastructureSource.builder()
                .providerType(location.getProviderType())
                .environment(location.getEnvironment())
                .regionId(location.getRegionId())
                .productType(location.getProductType())
                .registrationAlias(location.getRegistrationAlias())
                .instanceId(location.getInstanceId())
                .clusterAlias(location.getProviderType()
                        == InfrastructureProviderType.SELF_HOSTED
                        ? location.getRegistrationAlias() : null)
                .namespaceId(location.getNamespaceId())
                .namespaceName(location.getNamespaceName())
                .group(location.getGroup())
                .dataId(location.getDataId())
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private Instant latestCatalogTime(List<String> sourceKeys) {
        if (sourceKeys.isEmpty()) {
            return null;
        }
        Instant result = null;
        for (InfrastructureResourceScanState state
                : safeStates(scanStateMapper.selectBySourceKeys(
                        runtime.origin(), sourceKeys))) {
            if (state == null || !sourceKeys.contains(state.getSourceKey())) {
                continue;
            }
            Instant current = instant(state.getLastSuccessAt());
            if (current == null) {
                current = instant(state.getLastAttemptAt());
            }
            if (current != null && (result == null || current.isAfter(result))) {
                result = current;
            }
        }
        return result;
    }

    private Instant latestFilteredCatalogTime(
            List<InfrastructureAllowedLocation> allowed) {
        List<InfrastructureAllowedLocation> filtered = new ArrayList<>();
        for (InfrastructureAllowedLocation location : allowed) {
            if (location.isConnectionDataIds()) {
                filtered.add(location);
            }
        }
        if (filtered.isEmpty()) {
            return null;
        }
        InfrastructureCatalogQuery query = InfrastructureCatalogQuery.builder()
                .catalogOrigin(runtime.origin())
                .allowedCatalogLocations(filtered)
                .build();
        return instant(catalogMapper.selectLatestSeenAt(query));
    }

    private static Instant latest(Instant first, Instant second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isAfter(second) ? first : second;
    }

    private static List<String> requireEnvironments(List<String> values) {
        List<String> result = safeFilterList(values);
        for (String value : result) {
            if (!"dev".equals(value) && !"qa".equals(value)
                    && !"uat".equals(value) && !"prod".equals(value)) {
                throw invalidRequest();
            }
        }
        return result;
    }

    private static List<InfrastructureProductType> requireProducts(
            List<InfrastructureProductType> values) {
        return safeEnumList(values);
    }

    private static Set<InfrastructureResourceType> requireResourceTypes(
            List<InfrastructureResourceType> values,
            Set<InfrastructureProductType> products) {
        List<InfrastructureResourceType> requested = safeEnumList(values);
        Set<InfrastructureResourceType> result = EnumSet.noneOf(
                InfrastructureResourceType.class);
        if (requested.isEmpty()) {
            for (InfrastructureProductType product : products) {
                result.addAll(supportedResourceTypes(product));
            }
        } else {
            result.addAll(requested);
        }
        if (result.isEmpty()) {
            throw invalidRequest();
        }
        return Collections.unmodifiableSet(result);
    }

    private static NormalizedRefresh normalizeRefresh(
            InfrastructureResourceRefreshRequest request) {
        if (request == null || request.getProviderType() == null
                || request.getProductType() == null
                || (!"dev".equals(request.getEnvironment())
                && !"qa".equals(request.getEnvironment())
                && !"uat".equals(request.getEnvironment())
                && !"prod".equals(request.getEnvironment()))) {
            throw invalidRequest();
        }
        String alias = request.getRegistrationAlias();
        if (alias == null || alias.isEmpty() || alias.length() > 128
                || !alias.equals(InfrastructureSafeText.normalize(alias))
                || !alias.equals(InfrastructureResourceIdentityValidator.canonical(alias))
                || InfrastructureSafeText.hasIsoControl(alias)
                || InfrastructureSafeText.isUrl(alias)
                || InfrastructureSafeText.hasUserInfo(alias)
                || InfrastructureSafeText.isCredentialShaped(alias)) {
            throw invalidRequest();
        }
        Set<InfrastructureResourceType> requested =
                request.getRequestedResourceTypes();
        if (requested == null || requested.isEmpty()
                || requested.size() > MAX_QUERY_VALUES
                || requested.contains(null)) {
            throw invalidRequest();
        }
        Set<InfrastructureResourceType> supported =
                supportedResourceTypes(request.getProductType());
        if (!supported.containsAll(requested)) {
            throw invalidRequest();
        }
        Set<InfrastructureResourceType> canonical = EnumSet.copyOf(requested);
        canonical.add(InfrastructureResourceType.INSTANCE);
        return new NormalizedRefresh(
                request.getEnvironment(), request.getProviderType(),
                request.getProductType(), alias,
                Collections.unmodifiableSet(canonical));
    }

    private List<InfrastructureAllowedLocation> requireRefreshAllowed(
            List<InfrastructureAllowedLocation> values,
            NormalizedRefresh request) {
        if (values == null || values.isEmpty()) {
            // 这里是**策略门**（allowed scope 为空），与「来源未登记」是不同原因：
            // 前者是权限/环境/别名不匹配，后者是登记表里根本没有。两者都曾只回
            // SOURCE_DISABLED 一句话，用户无从下手，故带上请求坐标与判定层。
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    "当前凭据下没有可刷新的范围（策略门拒绝：provider=" + request.providerType
                            + ", product=" + request.productType
                            + ", alias=" + request.registrationAlias
                            + ", environment=" + request.environment
                            + "）；请确认该来源已登记、且当前角色具备刷新权限");
        }
        List<InfrastructureAllowedLocation> result = new ArrayList<>();
        Set<String> sourceKeys = new LinkedHashSet<>();
        // 2.0.11 修正：观察模式开启时放行 prod nacos 位置形状（与调度器/
        // requireRefreshScope 的观察语义对齐——此前 validRefreshLocationShape
        // 对 NACOS+prod 无条件判死，定向刷新 prod 在两道校验下前后夹死）
        boolean prodNacosAllowed = productionNacosObservationAllowed;
        for (InfrastructureAllowedLocation location : values) {
            if (!matchesRefreshRequest(location, request)
                    || !validRefreshLocationShape(location, prodNacosAllowed)) {
                throw sourceRegistrationInvalid();
            }
            String sourceKey;
            try {
                sourceKey = location.isConnectionDataIds()
                        ? filteredRegistrationKey(location)
                        : keyFactory.sourceKey(source(location));
            } catch (InfrastructureCatalogException exception) {
                throw sourceRegistrationInvalid();
            }
            if (!sourceKeys.add(sourceKey)) {
                throw sourceRegistrationInvalid();
            }
            result.add(location);
        }
        return Collections.unmodifiableList(result);
    }

    private static boolean validRefreshLocationShape(
            InfrastructureAllowedLocation location, boolean allowProductionNacos) {
        if (!canonicalCoordinate(location.getRegionId())
                || !canonicalCoordinate(location.getInstanceId())) {
            return false;
        }
        boolean nacosCoordinatesAbsent = location.getNamespaceId() == null
                && location.getNamespaceName() == null
                && location.getGroup() == null
                && location.getDataId() == null;
        if (location.getProviderType() == InfrastructureProviderType.ALIYUN
                || location.getProviderType() == InfrastructureProviderType.TENCENT) {
            return nacosCoordinatesAbsent;
        }
        if (location.getProviderType() == InfrastructureProviderType.SELF_HOSTED) {
            return location.getProductType() == InfrastructureProductType.ROCKETMQ
                    && nacosCoordinatesAbsent;
        }
        if (location.getProviderType() != InfrastructureProviderType.NACOS
                || ("prod".equals(location.getEnvironment()) && !allowProductionNacos)
                || !canonicalCoordinate(location.getNamespaceId())
                || !normalizedDisplayName(location.getNamespaceName())
                || !(canonicalCoordinate(location.getGroup())
                || (location.isConnectionDataIds()
                && "*".equals(location.getGroup())))) {
            return false;
        }
        return location.isConnectionDataIds()
                ? location.getDataId() == null
                : canonicalCoordinate(location.getDataId());
    }

    private static boolean canonicalCoordinate(String value) {
        return value != null && !value.isEmpty()
                && value.equals(InfrastructureResourceIdentityValidator.canonical(value));
    }

    private static boolean normalizedDisplayName(String value) {
        return value != null && !value.isEmpty()
                && value.equals(InfrastructureResourceIdentityValidator.normalize(value));
    }

    private static Set<String> refreshRegions(
            List<InfrastructureAllowedLocation> allowed) {
        Set<String> regions = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation location : allowed) {
            regions.add(location.getRegionId());
        }
        return Collections.unmodifiableSet(regions);
    }

    private List<InfrastructureSource> trustedSources(
            List<InfrastructureSource> values,
            List<InfrastructureAllowedLocation> allowed,
            NormalizedRefresh request) {
        List<InfrastructureSource> result = new ArrayList<>();
        Set<String> sourceKeys = new LinkedHashSet<>();
        for (InfrastructureSource source : values) {
            if (!matchesRefreshRequest(source, request)
                    || !matchesAllowed(source, allowed)) {
                continue;
            }
            try {
                if (!source.getSourceKey().equals(keyFactory.sourceKey(source))) {
                    continue;
                }
            } catch (InfrastructureCatalogException exception) {
                continue;
            }
            if (sourceKeys.add(source.getSourceKey())) {
                result.add(source);
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static boolean matchesRefreshRequest(
            InfrastructureAllowedLocation location,
            NormalizedRefresh request) {
        return location != null
                && location.getProviderType() == request.providerType
                && location.getProductType() == request.productType
                && request.environment.equals(location.getEnvironment())
                && request.registrationAlias.equals(
                location.getRegistrationAlias());
    }

    private static boolean matchesRefreshRequest(
            InfrastructureSource source,
            NormalizedRefresh request) {
        return source != null && source.getSourceKey() != null
                && source.getProviderType() == request.providerType
                && source.getProductType() == request.productType
                && request.environment.equals(source.getEnvironment())
                && request.registrationAlias.equals(
                source.getRegistrationAlias());
    }

    /** 2026-11-30：ALIYUN/TENCENT 空 instance-ids 的通配坐标。 */
    private static boolean cloudWildcard(InfrastructureAllowedLocation location) {
        return location != null && location.getInstanceId() == null
                && (location.getProviderType() == InfrastructureProviderType.ALIYUN
                || location.getProviderType() == InfrastructureProviderType.TENCENT);
    }

    private static boolean matchesAllowed(
            InfrastructureSource source,
            List<InfrastructureAllowedLocation> allowed) {
        for (InfrastructureAllowedLocation location : allowed) {
            if (source.getProviderType() == location.getProviderType()
                    && source.getProductType() == location.getProductType()
                    && Objects.equals(source.getEnvironment(),
                    location.getEnvironment())
                    && Objects.equals(source.getRegionId(), location.getRegionId())
                    && Objects.equals(source.getRegistrationAlias(),
                    location.getRegistrationAlias())
                    // ALIYUN 空 instance-ids 的通配坐标（location.instanceId=null）匹配任意实例。
                    && ((cloudWildcard(location))
                            || Objects.equals(source.getInstanceId(),
                            location.getInstanceId()))
                    && Objects.equals(source.getNamespaceId(),
                    location.getNamespaceId())
                    && Objects.equals(source.getNamespaceName(),
                    location.getNamespaceName())
                    && matchesRegisteredGroup(location, source.getGroup())
                    && matchesDataId(location, source.getDataId())
                    && (source.getProviderType()
                    != InfrastructureProviderType.SELF_HOSTED
                    || Objects.equals(source.getClusterAlias(),
                    location.getRegistrationAlias()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRegisteredGroup(
            InfrastructureAllowedLocation registered, String actualGroup) {
        return registered.isConnectionDataIds()
                ? InfrastructureConnectionPolicy.matchesConfiguredGroup(
                registered.getGroup(), actualGroup)
                : Objects.equals(registered.getGroup(), actualGroup);
    }

    private static String filteredRegistrationKey(
            InfrastructureAllowedLocation location) {
        return String.join("\u0000", Arrays.asList(
                location.getProviderType().name(),
                location.getEnvironment(),
                location.getRegionId(),
                location.getProductType().name(),
                location.getRegistrationAlias(),
                location.getInstanceId(),
                location.getNamespaceId(),
                location.getNamespaceName(),
                location.getGroup(),
                "CONNECTION_DATA_IDS"));
    }

    private static boolean matchesDataId(
            InfrastructureAllowedLocation location, String dataId) {
        if (location.isConnectionDataIds()) {
            return location.getProviderType() == InfrastructureProviderType.NACOS
                    && location.getDataId() == null
                    && InfrastructureConnectionPolicy.isConnectionDataId(dataId);
        }
        return Objects.equals(dataId, location.getDataId());
    }

    static Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        if (productType == null) {
            throw invalidRequest();
        }
        if (productType.isDatabase()) {
            return Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.DATABASE,
                    InfrastructureResourceType.SCHEMA,
                    InfrastructureResourceType.TABLE));
        }
        if (productType == InfrastructureProductType.KAFKA
                || productType == InfrastructureProductType.ROCKETMQ) {
            return Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP));
        }
        if (productType == InfrastructureProductType.RABBITMQ) {
            return Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.QUEUE,
                    InfrastructureResourceType.EXCHANGE));
        }
        if (productType == InfrastructureProductType.MILVUS) {
            return Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.COLLECTION));
        }
        if (productType == InfrastructureProductType.ELASTICSEARCH) {
            return Collections.unmodifiableSet(EnumSet.of(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.INDEX,
                    InfrastructureResourceType.ALIAS,
                    InfrastructureResourceType.DATA_STREAM));
        }
        if (productType == InfrastructureProductType.REDIS) {
            return Collections.singleton(InfrastructureResourceType.INSTANCE);
        }
        if (productType == InfrastructureProductType.OSS) {
            // 2026-11-29：对象存储的「空间」就是桶，按 INSTANCE 入目录
            // （与 REDIS 同形态；对象级清册需云 OpenAPI，未接入）。
            return Collections.singleton(InfrastructureResourceType.INSTANCE);
        }
        if (productType == InfrastructureProductType.NACOS) {
            // 54 轮新增 NACOS 枚举值时漏了本映射——EnumSet.allOf 遍历（空过滤的
            // 默认查询）撞 NACOS 即 invalidRequest → 资源中心首屏整体 400（69 轮
            // 用户实证「看不到数据」）。注册表以 ProductCapabilityRegistry 为准。
            return Collections.singleton(InfrastructureResourceType.SERVICE);
        }
        throw invalidRequest();
    }

    private static <T> List<T> safeEnumList(List<T> values) {
        if (values == null || values.size() > MAX_SEARCH_FILTER_VALUES
                || values.contains(null)) {
            throw invalidRequest();
        }
        LinkedHashSet<T> unique = new LinkedHashSet<>(values);
        if (unique.size() != values.size()) {
            throw invalidRequest();
        }
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static List<String> safeFilterList(List<String> values) {
        if (values == null || values.size() > MAX_SEARCH_FILTER_VALUES
                || values.contains(null)) {
            throw invalidRequest();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>(values);
        if (unique.size() != values.size()) {
            throw invalidRequest();
        }
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static List<InfrastructureAllowedLocation> filterAllowed(
            List<InfrastructureAllowedLocation> allowed,
            NormalizedQuery query) {
        List<InfrastructureAllowedLocation> result = new ArrayList<>();
        for (InfrastructureAllowedLocation location : allowed) {
            if (location == null || location.getProviderType() == null
                    || location.getProductType() == null) {
                throw internalError();
            }
            if ((!query.environments.isEmpty()
                    && !query.environments.contains(location.getEnvironment()))
                    || (!query.productTypes.isEmpty()
                    && !query.productTypes.contains(location.getProductType()))) {
                continue;
            }
            result.add(location);
        }
        return Collections.unmodifiableList(result);
    }

    private static List<InfrastructureResourceRefreshSourceVO> refreshSources(
            List<InfrastructureAllowedLocation> allowed) {
        Map<String, InfrastructureAllowedLocation> representatives = new LinkedHashMap<>();
        Map<String, Set<InfrastructureResourceType>> resourceTypes = new LinkedHashMap<>();
        for (InfrastructureAllowedLocation location : allowed) {
            if (location == null || location.getProviderType() == null
                    || location.getProductType() == null
                    || location.getEnvironment() == null
                    || location.getRegistrationAlias() == null
                    || location.getAllowedResourceTypes() == null
                    || location.getAllowedResourceTypes().isEmpty()
                    || location.getAllowedResourceTypes().contains(null)) {
                throw internalError();
            }
            String alias;
            try {
                alias = InfrastructureResourceIdentityValidator.canonical(
                        location.getRegistrationAlias());
            } catch (InfrastructureCatalogException exception) {
                throw internalError();
            }
            if (!location.getRegistrationAlias().equals(alias)
                    || !Arrays.asList("dev", "qa", "uat", "prod")
                    .contains(location.getEnvironment())
                    || !supportedResourceTypes(location.getProductType())
                    .containsAll(location.getAllowedResourceTypes())) {
                throw internalError();
            }
            String key = location.getEnvironment() + '\u0000'
                    + location.getProviderType().name() + '\u0000'
                    + location.getProductType().name() + '\u0000' + alias;
            representatives.putIfAbsent(key, location);
            resourceTypes.computeIfAbsent(key, ignored -> EnumSet.noneOf(
                    InfrastructureResourceType.class))
                    .addAll(location.getAllowedResourceTypes());
        }
        List<InfrastructureResourceRefreshSourceVO> result = new ArrayList<>();
        for (Map.Entry<String, InfrastructureAllowedLocation> entry
                : representatives.entrySet()) {
            InfrastructureAllowedLocation location = entry.getValue();
            List<InfrastructureResourceType> allowedTypes = new ArrayList<>(
                    resourceTypes.get(entry.getKey()));
            allowedTypes.sort(Comparator.comparing(Enum::name));
            result.add(new InfrastructureResourceRefreshSourceVO(
                    location.getEnvironment(), location.getProviderType(),
                    location.getProductType(), location.getRegistrationAlias(),
                    allowedTypes));
        }
        result.sort(Comparator
                .comparing(InfrastructureResourceRefreshSourceVO::getEnvironment)
                .thenComparing(value -> value.getProviderType().name())
                .thenComparing(value -> value.getProductType().name())
                .thenComparing(InfrastructureResourceRefreshSourceVO::getRegistrationAlias));
        return Collections.unmodifiableList(result);
    }

    /** 目录行 × 授权坐标匹配（包级可见：通配语义的门禁直接打这里）。 */
    static boolean matchesAllowed(
            InfrastructureResourceCatalog row,
            List<InfrastructureAllowedLocation> allowed) {
        for (InfrastructureAllowedLocation location : allowed) {
            if (row.getProviderType() == location.getProviderType()
                    && row.getProductType() == location.getProductType()
                    && Objects.equals(row.getEnvironment(), location.getEnvironment())
                    && Objects.equals(row.getRegionId(), location.getRegionId())
                    && Objects.equals(row.getRegistrationAlias(),
                    location.getRegistrationAlias())
                    // 2026-11-29 2.0.374：ALIYUN「纳管全部实例」通配坐标（instanceId=null）
                    // 匹配任意实例行——否则云资源能检索但 open/面板全 503 SOURCE_DISABLED。
                    && (cloudWildcard(location)
                            || Objects.equals(row.getInstanceId(), location.getInstanceId()))
                    && Objects.equals(row.getNamespaceId(), location.getNamespaceId())
                    && Objects.equals(row.getNamespaceName(), location.getNamespaceName())
                    && matchesRegisteredGroup(location, row.getConfigGroup())
                    && matchesDataId(location, row.getDataId())) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameGroup(
            InfrastructureResourceCatalog first,
            InfrastructureResourceCatalog second) {
        // 2.0.51：产品维度按逻辑兼容类比较（与 KeyFactory 族键同口径）——同实例的
        // MYSQL/POLARDB_MYSQL 双声明经族键合并后，组成员判定不能再按原始产品拒绝。
        return first != null && second != null
                && first.getProductType().logicalCompatibilityClass()
                        .equals(second.getProductType().logicalCompatibilityClass())
                && first.getResourceType() == second.getResourceType()
                && sameLogicalIdentity(first, second);
    }

    private static String physicalIdentity(InfrastructureResourceCatalog row) {
        return String.join("\u0000",
                row.getEnvironment(), row.getProviderType().name(),
                row.getRegionId() == null ? "" : row.getRegionId(),
                row.getRegistrationAlias() == null ? "" : row.getRegistrationAlias(),
                row.getInstanceId() == null ? "" : row.getInstanceId(),
                row.getNamespaceId() == null ? "" : row.getNamespaceId(),
                row.getParentPath() == null ? "" : row.getParentPath(),
                row.getResourceName());
    }

    private static boolean sameLogicalIdentity(
            InfrastructureResourceCatalog first,
            InfrastructureResourceCatalog second) {
        if (first.getLogicalFamilyKey() != null && second.getLogicalFamilyKey() != null) {
            return first.getLogicalFamilyKey().equals(second.getLogicalFamilyKey());
        }
        return first.getLogicalFamilyKey() == null
                && second.getLogicalFamilyKey() == null
                && Objects.equals(first.getResourceKey(), second.getResourceKey());
    }

    private static boolean validGroupIdentity(InfrastructureResourceCatalog row) {
        return row != null && row.getProductType() != null
                && row.getResourceType() != null
                && row.getResourceName() != null
                && !row.getResourceName().trim().isEmpty();
    }

    /** 目录行点读缓存（2026-11-27）：存储停摆时 get/table-metadata 的 catalog 点读撞 5s 超时；
     *  原始行与调用者无关（鉴权在随之的 allowedCatalogScope/位置过滤里做），可跨用户共享。
     *  30s 新鲜；读库故障时用 10 分钟内的旧行兜底（WARN 留痕），恢复后自然回源。 */
    private static final long PERSISTED_CACHE_TTL_MILLIS = 30_000L;
    private static final long PERSISTED_STALE_TTL_MILLIS = 10 * 60 * 1000L;
    private final ConcurrentHashMap<String, PersistedRow> persistedRows =
            new ConcurrentHashMap<>();

    private static final class PersistedRow {
        private final long at;
        private final InfrastructureResourceCatalog row;

        private PersistedRow(long at, InfrastructureResourceCatalog row) {
            this.at = at;
            this.row = row;
        }
    }

    private InfrastructureResourceCatalog requirePersisted(String resourceKey) {
        String cacheKey = runtime.origin().name() + ':' + resourceKey;
        PersistedRow cached = persistedRows.get(cacheKey);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at < PERSISTED_CACHE_TTL_MILLIS) {
            return cached.row;
        }
        InfrastructureResourceCatalog row;
        try {
            row = catalogMapper.selectByResourceKey(runtime.origin(), resourceKey);
        } catch (RuntimeException failure) {
            if (cached != null && now - cached.at < PERSISTED_STALE_TTL_MILLIS) {
                log.warn("[Infrastructure] 目录行点读停摆，使用 {}ms 前缓存 resourceKey={}",
                        Long.valueOf(now - cached.at), resourceKey);
                return cached.row;
            }
            throw failure;
        }
        if (row == null || !resourceKey.equals(row.getResourceKey())
                || !Boolean.TRUE.equals(row.getActive())
                || !validGroupIdentity(row)) {
            persistedRows.remove(cacheKey);
            throw resourceNotFound();
        }
        if (persistedRows.size() > 4096) {
            persistedRows.clear();
        }
        persistedRows.put(cacheKey, new PersistedRow(now, row));
        return row;
    }

    private static void requireResourceKey(String value) {
        if (value == null || value.trim().isEmpty()
                || value.length() > MAX_RESOURCE_KEY_LENGTH
                || !value.equals(InfrastructureSafeText.normalize(value))
                || InfrastructureSafeText.hasIsoControl(value)
                || InfrastructureSafeText.isUrl(value)
                || InfrastructureSafeText.hasUserInfo(value)
                || InfrastructureSafeText.isCredentialShaped(value)) {
            throw invalidRequest();
        }
    }

    /**
     * structureVariantId 现改为可选：null / 空白 / "default" 返回 null 表示由服务层自动
     * 挑选主变体；显式传值时仍严格校验为 "unfingerprinted" 或 12 位小写 hex。
     */
    private static String normalizeOptionalStructureVariantId(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || "default".equalsIgnoreCase(trimmed)) {
            return null;
        }
        if (!UNFINGERPRINTED_VARIANT.equals(trimmed)
                && !trimmed.matches("[0-9a-f]{12}")) {
            throw invalidRequest();
        }
        return trimmed;
    }

    private static void requireView(InfrastructureAccessScope access) {
        if (access == null || !access.isViewAllowed()) {
            throw scopeForbidden();
        }
    }

    private static void requireActionAccess(InfrastructureAccessScope access) {
        requireView(access);
        if (!access.isConfigAllowed()) {
            throw scopeForbidden();
        }
    }

    private static boolean hasBoth(InfrastructureAccessScope access) {
        return access != null && access.isViewAllowed() && access.isConfigAllowed();
    }

    /** Shared three-second, write-invalidated source and authorization read cache. */
    private InfrastructureResourceReadCache resourceReadCache =
            new InfrastructureResourceReadCache();

    @Autowired(required = false)
    public void setResourceReadCache(InfrastructureResourceReadCache resourceReadCache) {
        if (resourceReadCache != null) {
            this.resourceReadCache = resourceReadCache;
        }
    }

    record AuthzCacheKey(String origin, Set<String> allowed) {
        AuthzCacheKey {
            allowed = Set.copyOf(allowed);
        }
    }

    private static AuthzCacheKey authzCacheKey(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        Set<String> coordinates = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation location : allowed) {
            StringBuilder encoded = new StringBuilder();
            appendAuthzPart(encoded, location.getProviderType());
            appendAuthzPart(encoded, location.getEnvironment());
            appendAuthzPart(encoded, location.getRegionId());
            appendAuthzPart(encoded, location.getProductType());
            appendAuthzPart(encoded, location.getRegistrationAlias());
            appendAuthzPart(encoded, location.getInstanceId());
            appendAuthzPart(encoded, location.getNamespaceId());
            appendAuthzPart(encoded, location.getNamespaceName());
            appendAuthzPart(encoded, location.getGroup());
            appendAuthzPart(encoded, location.getDataId());
            appendAuthzPart(encoded, location.isConnectionDataIds());
            location.getAllowedResourceTypes().stream().map(Enum::name).sorted()
                    .forEach(type -> appendAuthzPart(encoded, type));
            coordinates.add(encoded.toString());
        }
        return new AuthzCacheKey(origin.name(), coordinates);
    }

    private static void appendAuthzPart(StringBuilder encoded, Object value) {
        String text = value == null ? null : String.valueOf(value);
        encoded.append(text == null ? -1 : text.length()).append(':');
        if (text != null) {
            encoded.append(text);
        }
    }

    private static String authorizationScopeKey(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        AuthzCacheKey key = authzCacheKey(origin, allowed);
        StringBuilder encoded = new StringBuilder(key.origin());
        key.allowed().stream().sorted().forEach(part -> appendAuthzPart(encoded, part));
        return encoded.toString();
    }

    private List<String> resolveAuthorizedSourceKeys(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        /* 空 allowed 直接短路（2026-09-04 本地空授权实测）：TrustedLocationMatch 对
           空 foreach 展开出 "and ( )"，PG 报 syntax error at or near ")"——
           无权可见来源的语义就是空集，不该以 SQL 500 的形式炸出来 */
        if (allowed.isEmpty()) {
            return Collections.emptyList();
        }
        return resourceReadCache.authorizedSourceKeys(origin, allowed, () -> {
        // 2026-11-29 2.0.374：ALIYUN「纳管全部实例」通配坐标（instanceId=null）单独走
        // 不限定 instance_id 的查询；混进 TrustedLocationMatch 会让 PG 无法推断参数类型
        // （产线实测 BadSqlGrammar: could not determine data type of parameter $10）。
        List<InfrastructureAllowedLocation> exact = new ArrayList<>();
        List<InfrastructureAllowedLocation> wildcard = new ArrayList<>();
        for (InfrastructureAllowedLocation location : allowed) {
            if (cloudWildcard(location)) {
                wildcard.add(location);
            } else {
                exact.add(location);
            }
        }
        List<String> keys = new ArrayList<>();
        if (!exact.isEmpty()) {
            List<String> exactKeys = catalogMapper.selectAuthorizedSourceKeys(origin, exact);
            if (exactKeys == null) {
                throw internalError();
            }
            keys.addAll(exactKeys);
        }
        if (!wildcard.isEmpty()) {
            List<String> wildcardKeys;
            try {
                wildcardKeys = catalogMapper
                        .selectAuthorizedSourceKeysForWildcard(origin, wildcard);
            } catch (RuntimeException failure) {
                // 2026-11-30：通配坐标查询一旦在库上报错（类型推断/游标），会把
                // 只读的 /options 整条打成 400，而同源的 /sources 仍 200——现象难以归因。
                // 通配只是「再加一批来源」，失败时退化为只用精确集，并留 WARN。
                log.warn("[Infrastructure] 通配来源解析失败，本次仅用精确坐标: {}",
                        failure.toString(), failure);
                wildcardKeys = Collections.emptyList();
            }
            if (wildcardKeys != null) {
                keys.addAll(wildcardKeys);
            }
        }
        List<String> safe = new ArrayList<>(keys.size());
        for (String key : keys) {
            String trimmed = key == null ? null : key.trim();
            if (trimmed != null && LOCATOR_SOURCE_KEY.matcher(trimmed).matches()
                    && !safe.contains(trimmed)) {
                safe.add(trimmed);
            }
        }
            return Collections.unmodifiableList(safe);
        });
    }

    /** The source filter may be removed only after a non-empty active registry proves full coverage. */
    private boolean allSourcesAuthorized(
            InfrastructureCatalogOrigin origin, List<String> authorizedSourceKeys) {
        if (origin == null || authorizedSourceKeys == null || authorizedSourceKeys.isEmpty()) {
            return false;
        }
        List<io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow> rows;
        try {
            rows = resourceReadCache.activeSourceRegistryRows(origin,
                    () -> catalogMapper.selectActiveSourceRegistryRows(origin));
        } catch (RuntimeException registryFailure) {
            if (registryFailure instanceof java.util.concurrent.CancellationException) {
                throw registryFailure;
            }
            log.warn("[Infrastructure] active source registry lookup failed; retaining source filter: {}",
                    registryFailure.toString());
            return false;
        }
        if (rows == null || rows.isEmpty()) {
            return false;
        }
        Set<String> registeredSourceKeys = new LinkedHashSet<>();
        for (io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow row : rows) {
            if (row == null || row.getSourceKey() == null || row.getSourceKey().isEmpty()) {
                return false;
            }
            registeredSourceKeys.add(row.getSourceKey());
        }
        return !registeredSourceKeys.isEmpty()
                && authorizedSourceKeys.containsAll(registeredSourceKeys);
    }

    /**
     * suggest 前缀分词（2.0.3 缺陷修复）：pdb.phrase_prefix 的数组元素是**单个
     * token**——整串关键词（含下划线/连字符的多词前缀，如
     * send_exchange_bond_price_2021）作为单元素不命中任何索引 token，建议恒空
     * （实测矩阵只测过单 token 'bo' 故未暴露）。与索引 ::pdb.source_code 分词
     * 对齐：按非字母数字/中文边界切分并小写化；切完为空回退整串（防呆）。
     */
    static List<String> phrasePrefixTokens(String keyword) {
        List<String> tokens = new ArrayList<>();
        for (String part : keyword.toLowerCase().split("[^\\p{Alnum}\\u4e00-\\u9fa5]+")) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        return tokens.isEmpty()
                ? Collections.singletonList(keyword.toLowerCase())
                : Collections.unmodifiableList(tokens);
    }

    private static List<InfrastructureCatalogStatsAggregateVO> safeStatsRows(
            List<InfrastructureCatalogStatsAggregateVO> rows) {
        if (rows == null) {
            throw internalError();
        }
        return rows;
    }

    private static List<InfrastructureAllowedLocation> safeAllowedScope(
            List<InfrastructureAllowedLocation> values) {
        return values == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static List<InfrastructureResourceCatalog> safeRows(
            List<InfrastructureResourceCatalog> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    private static List<InfrastructureCatalogStatsVO.TypeCount> safeTypeCounts(
            List<InfrastructureCatalogStatsVO.TypeCount> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    private static List<InfrastructureCatalogStatsVO.StructureCount> safeStructureCounts(
            List<InfrastructureCatalogStatsVO.StructureCount> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    private static List<InfrastructureCatalogStatsVO.ProductCount> safeProductTypeCounts(
            List<InfrastructureCatalogStatsVO.ProductCount> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    private static List<InfrastructureResourceScanState> safeStates(
            List<InfrastructureResourceScanState> values) {
        if (values == null) {
            throw internalError();
        }
        return values;
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static int liveCandidateLimit(InfrastructureModuleProperties properties) {
        return properties == null || properties.getResourceCatalog() == null
                ? HARD_LIVE_CANDIDATE_LIMIT
                : properties.getResourceCatalog().getMaxLiveSearchSources();
    }

    private static int liveWorkers(InfrastructureModuleProperties properties) {
        return properties == null || properties.getResourceCatalog() == null
                ? HARD_LIVE_WORKERS
                : properties.getResourceCatalog().getMaxConcurrentSources();
    }

    private static long liveSourceTimeoutMillis(InfrastructureModuleProperties properties) {
        long seconds = properties == null || properties.getResourceCatalog() == null
                ? 5L : properties.getResourceCatalog().getPerSourceTimeoutSeconds();
        return Math.max(1L, seconds) * 1_000L;
    }

    private static ThreadPoolExecutor createLiveSearchExecutor(
            int workers, int candidateLimit) {
        return new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, candidateLimit)),
                new LiveSearchThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** 投影查询并行池：fixed 8（stats 5 聚合 + search 2 查询的峰值并发；懒创建，
     * 无任务时零线程；daemon 对齐 live 池，不阻 JVM 退出）。 */
    private static ExecutorService createProjectionQueryExecutor() {
        return createQueryExecutor(PROJECTION_QUERY_POOL_SIZE);
    }

    private static ExecutorService createQueryExecutor(int workers) {
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(64), new ProjectionQueryThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** join 并行查询并解包 CompletionException（保持串行版「mapper 异常直接冒泡」语义）。 */
    private static <T> T joinQuery(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException completion) {
            Throwable cause = completion.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw completion;
        }
    }

    /**
     * 波16 W-C2：投影查询提交包装——池拒绝（{@code @PreDestroy shutdownNow} 后或
     * 极端拒绝场景）退回调用线程串行执行，等价并行前的既有路径，不把「正在关闭」
     * 放大成新的异常面（500）。共享池生命周期：构造期单例创建、daemon 线程、
     * {@code @PreDestroy} 统一 shutdownNow（见 {@link #shutdown()}），无逐请求
     * 池创建/线程泄漏。
     */
    private <T> CompletableFuture<T> submitProjectionQuery(
            java.util.function.Supplier<T> query) {
        // 2.0.185：把提交时的「交互读」标记带进池线程——请求线程提交的查询仍走 read 池，
        // 否则扫描/预热在维护池排队时交互检索会跟着被拖过 2s。
        java.util.function.Supplier<T> routed = InfrastructureCancelContext.wrapSupplier(
                io.github.dengmeiluan.infra.config.InfrastructureReadRoute.wrap(query));
        try {
            return CompletableFuture.supplyAsync(routed, projectionQueryExecutor);
        } catch (RejectedExecutionException poolUnavailable) {
            return CompletableFuture.completedFuture(routed.get());
        }
    }

    /**
     * 波16 W-C2：stats 子查询提交——在 {@link #submitProjectionQuery} 之上套并发闸
     * （acquire 在池线程内、query 前）：Hikari 池大小在服务层不可读（只见 mapper
     * 代理，无 DataSource 面），以保守并发档封顶聚合面的瞬时连接占用，余量留给
     * 主链（search count/page）与宿主其它查询，避免小池宿主被聚合面饿死主链。
     */
    private <T> CompletableFuture<T> submitStatsQuery(
            java.util.function.Supplier<T> query) {
        // 2.0.187：stats 走独立执行器——控制台轮询的聚合查询不再挤占检索页查询的线程
        java.util.function.Supplier<T> routed = InfrastructureCancelContext.wrapSupplier(
                io.github.dengmeiluan.infra.config.InfrastructureReadRoute.wrap(() -> {
                    try {
                        statsQueryLimiter.acquire();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new CompletionException(interrupted);
                    }
                    try {
                        return query.get();
                    } finally {
                        statsQueryLimiter.release();
                    }
                }));
        try {
            return CompletableFuture.supplyAsync(routed, statsQueryExecutor);
        } catch (RejectedExecutionException poolUnavailable) {
            return CompletableFuture.completedFuture(routed.get());
        }
    }

    /**
     * 波16 W-C2：预算内 join——已完成零等待直取（复用 {@link #joinQuery} 解包语义）；
     * 未完成最多等到 deadline（自提交起算的剩余预算，负余量立即超时）。预算耗尽抛
     * {@link TimeoutException}，由调用方按各自降级档收口（count→下界估算、stats
     * 子维→null/零值），不等满 DB 侧 statement_timeout；后台未竟任务由池线程自行
     * 收尾，无 join 泄漏。
     */
    private static <T> T joinWithinBudget(
            CompletableFuture<T> future, long deadlineNanos) throws TimeoutException {
        if (future.isDone()) {
            return joinQuery(future);
        }
        long remainingMillis = TimeUnit.NANOSECONDS.toMillis(
                deadlineNanos - System.nanoTime());
        if (remainingMillis < 1L) {
            throw new TimeoutException();
        }
        try {
            return future.get(remainingMillis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException execution) {
            Throwable cause = execution.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new CompletionException(cause);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompletionException(interrupted);
        }
    }

    /** 波16 W-C2：stats 扩维预算 join——超预算按该维失败同款降级 null（独立降级语义不变）。 */
    private <T> T joinStatsExpansionOrDegrade(
            String dimension, CompletableFuture<T> future, long deadlineNanos) {
        try {
            return joinWithinBudget(future, deadlineNanos);
        } catch (TimeoutException budgetExpired) {
            log.warn("[Infrastructure] catalog-stats {}子查询超出 {}ms 并行预算，本次"
                            + "该维降级 null（其余维度不受影响）",
                    dimension, Long.valueOf(statsQueryBudgetMillis));
            return null;
        }
    }

    /**
     * 读路径连接韧性（2.0.3）：共享 PG 存在服务端/中间盒杀长连接（实测 2026-08-20
     * 13:50 起 3-8 次/分钟 "I/O error while sending"——池内死连接首语句或长事务
     * 中途被杀，应用侧间歇 500；同代码此前 14 小时零错误、新建连接始终正常；
     * 实测高发语句即 count/selectPage/页内 locations 批查）。检索为幂等读：
     * 连接级瞬时故障（MyBatis 将 PSQLException I/O 包装为
     * DataAccessResourceFailureException）原路重试一次即恢复；二次失败照常
     * 冒泡，不掩盖真实故障。suggest/options/stats 同暴露面，沿用本模式为
     * follow-up（search 是最热路径先行）。
     *
     * <p>波16 W-C2 补线：PG statement timeout（SQLState 57014 query_canceled）经
     * Spring PostgreSQL sql-error-codes 同样映射为 DataAccessResourceFailureException，
     * 被本重试当「瞬时连接故障」原路重发——同一慢语句立即重发必再撞同一超时（产线
     * 2.0.117 实测 search count 5s+5s 双倍等待的真因）。57014 是服务端明确取消
     * （语句太慢），不是连接死亡：不重发，原样冒泡交给各层降级档；真连接故障
     * （I/O error，无 57014 标记）维持原路重试一次。</p>
     */
    private static <T> T readRetry(java.util.function.Supplier<T> read) {
        try {
            return read.get();
        } catch (org.springframework.dao.DataAccessResourceFailureException transientFailure) {
            if (isStatementTimeoutCancel(transientFailure)) {
                throw transientFailure;
            }
            return read.get();
        }
    }

    /** 沿 cause 链判别 PG 服务端语句取消（SQLException SQLState 57014 = query_canceled）。 */
    private static boolean isStatementTimeoutCancel(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof java.sql.SQLException
                    && "57014".equals(((java.sql.SQLException) cause).getSQLState())) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static final class ProjectionQueryThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "infrastructure-projection-query-"
                            + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    private static int bounded(int value, int maximum) {
        return Math.min(maximum, Math.max(1, value));
    }

    private static long boundedMillis(long value, long maximum) {
        return Math.min(maximum, Math.max(1L, value));
    }

    private static <T> T require(T value) {
        if (value == null) {
            throw new IllegalArgumentException(
                    "Infrastructure resource locator dependency is required");
        }
        return value;
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException internalError() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.INTERNAL_ERROR);
    }

    private static InfrastructureCatalogException scopeForbidden() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
    }

    private static InfrastructureCatalogException sourceDisabled() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
    }

    private static InfrastructureCatalogException sourceRegistrationInvalid() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }

    private static InfrastructureCatalogException sourceDiscoveryFailed() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED);
    }

    private static InfrastructureCatalogException resourceNotFound() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
    }

    private static InfrastructureCatalogException consoleLinkUnavailable() {
        return new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.CONSOLE_LINK_UNAVAILABLE);
    }

    /**
     * Nacos 解析资源的**本控制台详情深链**（宿主配置 console-base-url 时）。
     * 基址只接受 http/https 绝对地址且不得带 userInfo/query/fragment（防止把
     * javascript:/带凭据 URL 拼进回执）；资源键在 requireResourceKey 已按 64 位
     * 十六进制校验，无二次编码面。
     */
    private java.net.URI consoleResourceLink(String resourceKey) {
        String base = policy.consoleBaseUrl();
        if (base == null) {
            return null;
        }
        String trimmed = base.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            java.net.URI parsed = java.net.URI.create(trimmed);
            String scheme = parsed.getScheme();
            if (scheme == null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || parsed.getHost() == null || parsed.getUserInfo() != null
                    || parsed.getQuery() != null || parsed.getFragment() != null) {
                return null;
            }
            return java.net.URI.create(trimmed
                    + "/index.html#/resource-locator?resourceKey=" + resourceKey);
        } catch (RuntimeException invalidBaseUrl) {
            return null;
        }
    }

    private static final class LiveDiscoveryFuture {
        private final Future<InfrastructureSourceDiscovery> future;
        private final long sourceDeadlineNanos;

        private LiveDiscoveryFuture(
                Future<InfrastructureSourceDiscovery> future,
                long sourceDeadlineNanos) {
            this.future = future;
            this.sourceDeadlineNanos = sourceDeadlineNanos;
        }
    }

    private static final class LiveScanFuture {
        private final Future<InfrastructureScanBatch> future;
        private final long sourceDeadlineNanos;

        private LiveScanFuture(
                Future<InfrastructureScanBatch> future,
                long sourceDeadlineNanos) {
            this.future = future;
            this.sourceDeadlineNanos = sourceDeadlineNanos;
        }
    }

    private static final class LiveSearchThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "infrastructure-live-search-"
                            + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    private static final class NormalizedQuery {
        private final String keyword;
        private final String parentPath;
        private final InfrastructureMatchMode matchMode;
        private final List<String> environments;
        private final List<InfrastructureProductType> productTypes;
        private final Set<InfrastructureResourceType> resourceTypes;
        private final List<InfrastructureStructureStatus> structureStatuses;
        private final int pageNum;
        private final int pageSize;
        /** 2.0.13 keyset 分页游标（可选）：上一页末条 display_name。 */
        private final String cursor;
        /** 2026-11-21 波7 K4：按来源过滤（trim/去空/去重后的 sourceIds；空=不过滤）。 */
        private final List<String> sourceIds;
        /** 2026-11-21 波9 W-J3：位置健康过滤（大写四态白名单归一后；空=不过滤）。 */
        private final List<String> locationHealthStates;

        private NormalizedQuery(
                String keyword,
                String parentPath,
                InfrastructureMatchMode matchMode,
                List<String> environments,
                List<InfrastructureProductType> productTypes,
                Set<InfrastructureResourceType> resourceTypes,
                List<InfrastructureStructureStatus> structureStatuses,
                int pageNum,
                int pageSize) {
            this(keyword, parentPath, matchMode, environments, productTypes,
                    resourceTypes, structureStatuses, pageNum, pageSize, null,
                    Collections.<String>emptyList());
        }

        private NormalizedQuery(
                String keyword,
                String parentPath,
                InfrastructureMatchMode matchMode,
                List<String> environments,
                List<InfrastructureProductType> productTypes,
                Set<InfrastructureResourceType> resourceTypes,
                List<InfrastructureStructureStatus> structureStatuses,
                int pageNum,
                int pageSize,
                String cursor) {
            this(keyword, parentPath, matchMode, environments, productTypes,
                    resourceTypes, structureStatuses, pageNum, pageSize, cursor,
                    Collections.<String>emptyList());
        }

        private NormalizedQuery(
                String keyword,
                String parentPath,
                InfrastructureMatchMode matchMode,
                List<String> environments,
                List<InfrastructureProductType> productTypes,
                Set<InfrastructureResourceType> resourceTypes,
                List<InfrastructureStructureStatus> structureStatuses,
                int pageNum,
                int pageSize,
                String cursor,
                List<String> sourceIds) {
            this(keyword, parentPath, matchMode, environments, productTypes,
                    resourceTypes, structureStatuses, pageNum, pageSize, cursor,
                    sourceIds, Collections.<String>emptyList());
        }

        private NormalizedQuery(
                String keyword,
                String parentPath,
                InfrastructureMatchMode matchMode,
                List<String> environments,
                List<InfrastructureProductType> productTypes,
                Set<InfrastructureResourceType> resourceTypes,
                List<InfrastructureStructureStatus> structureStatuses,
                int pageNum,
                int pageSize,
                String cursor,
                List<String> sourceIds,
                List<String> locationHealthStates) {
            this.keyword = keyword;
            this.parentPath = parentPath;
            this.matchMode = matchMode;
            this.environments = environments;
            this.productTypes = productTypes;
            this.resourceTypes = resourceTypes;
            this.structureStatuses = structureStatuses;
            this.pageNum = pageNum;
            this.pageSize = pageSize;
            this.cursor = cursor;
            this.sourceIds = sourceIds;
            this.locationHealthStates = locationHealthStates;
        }
    }

    private static final class NormalizedLiveSearch {
        private final String keyword;
        private final String environment;
        private final InfrastructureProductType productType;
        private final InfrastructureResourceType resourceType;

        private NormalizedLiveSearch(
                String keyword,
                String environment,
                InfrastructureProductType productType,
                InfrastructureResourceType resourceType) {
            this.keyword = keyword;
            this.environment = environment;
            this.productType = productType;
            this.resourceType = resourceType;
        }
    }

    private static final class LiveDiscovery {
        private final List<InfrastructureSource> sources;
        private final boolean partial;

        private LiveDiscovery(List<InfrastructureSource> sources, boolean partial) {
            this.sources = Collections.unmodifiableList(new ArrayList<>(sources));
            this.partial = partial;
        }
    }

    private static final class LiveGroupAccumulator {
        private final String resourceKey;
        private final InfrastructureProductType productType;
        private final InfrastructureResourceType resourceType;
        private final String resourceName;
        private final Set<String> environments = new LinkedHashSet<>();
        private final Set<String> sourceKeys = new LinkedHashSet<>();
        private Instant lastSeenAt;

        private LiveGroupAccumulator(
                String resourceKey,
                InfrastructureProductType productType,
                ScannedInfrastructureResource resource) {
            this.resourceKey = resourceKey;
            this.productType = productType;
            this.resourceType = resource.getResourceType();
            this.resourceName = resource.getResourceName();
        }

        private void add(InfrastructureSource source, Instant attemptedAt) {
            environments.add(source.getEnvironment());
            sourceKeys.add(source.getSourceKey());
            if (attemptedAt != null
                    && (lastSeenAt == null || attemptedAt.isAfter(lastSeenAt))) {
                lastSeenAt = attemptedAt;
            }
        }

        private InfrastructureResourceGroupVO toVO() {
            List<String> sortedEnvironments = new ArrayList<>(environments);
            Collections.sort(sortedEnvironments);
            return new InfrastructureResourceGroupVO(
                    resourceKey, resourceName, productType, resourceType,
                    sortedEnvironments, sourceKeys.size(), "LIVE", lastSeenAt);
        }
    }

    private static final class NormalizedRefresh {
        private final String environment;
        private final InfrastructureProviderType providerType;
        private final InfrastructureProductType productType;
        private final String registrationAlias;
        private final Set<InfrastructureResourceType> resourceTypes;

        private NormalizedRefresh(
                String environment,
                InfrastructureProviderType providerType,
                InfrastructureProductType productType,
                String registrationAlias,
                Set<InfrastructureResourceType> resourceTypes) {
            this.environment = environment;
            this.providerType = providerType;
            this.productType = productType;
            this.registrationAlias = registrationAlias;
            this.resourceTypes = resourceTypes;
        }
    }

    private static final class WildcardSource {
        private final InfrastructureSource source;
        private final Set<InfrastructureResourceType> resourceTypes;

        private WildcardSource(
                InfrastructureSource source,
                Set<InfrastructureResourceType> resourceTypes) {
            this.source = source;
            this.resourceTypes = resourceTypes;
        }
    }

    private static final class WildcardDiscoveryFailure {
        private final String environment;
        private final InfrastructureProviderType providerType;
        private final InfrastructureProductType productType;
        private final String registrationAlias;
        private final InfrastructureCatalogErrorCode errorCode;

        private WildcardDiscoveryFailure(
                InfrastructureResourceRefreshSourceVO scope,
                InfrastructureCatalogErrorCode errorCode) {
            this.environment = scope.getEnvironment();
            this.providerType = scope.getProviderType();
            this.productType = scope.getProductType();
            this.registrationAlias = scope.getRegistrationAlias();
            this.errorCode = errorCode;
        }

        private String sourceKey() {
            return "scope-discovery:" + environment + ":"
                    + providerType.name() + ":" + productType.name()
                    + ":" + registrationAlias;
        }

        private String displayName() {
            return environment + " · " + productType.name()
                    + " · " + registrationAlias;
        }
    }
}

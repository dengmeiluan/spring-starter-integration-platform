package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import io.github.dengmeiluan.infra.web.ws.InfraEventMessage;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
@DependsOn("infrastructureSchemaMigrator")
public class InfrastructureResourceScanScheduler {
    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureResourceScanScheduler.class);
    /** 待扫派发明细专用 logger（与调度器自身日志口径分离，见 dispatch 处注释）。 */
    private static final Logger PENDING_LOG =
            LoggerFactory.getLogger("io.github.dengmeiluan.infra.catalog.ScanPending");

    private static final List<String> NON_PRODUCTION_ENVIRONMENTS =
            Collections.unmodifiableList(Arrays.asList("dev", "qa", "uat"));

    private final InfrastructureModuleProperties properties;
    private final InfrastructureSourceProviderRegistry providerRegistry;
    private final InfrastructureResourceScanCoordinator coordinator;
    private final InfrastructureCatalogRuntime runtime;
    /** T14：退避中来源的跳过判定（scan_state 读侧）。 */
    private final io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper;
    /**
     * 2026-11-25：有界并行派发。串行扫全量时生产要等 qa/uat 的全部来源跑完（实测 10 分钟仍停在 qa），
     * 无法在 30 分钟内覆盖生产。这里用与 max-concurrent-sources 同大小的池并行派发——
     * 峰值并发仍受该配置约束（不新增对中间件的压力），只是不再排队串行。
     */
    private final java.util.concurrent.ExecutorService scanDispatcher;
    /**
     * 2026-12-01：轮次护栏。全量来源一轮可跑数小时，fixedDelay 只能保证「上一轮结束后
     * 再等 5 分钟」，无法阻止手动刷新与定时轮次叠加。roundRunning 保证同一时刻只有
     * 一个扫描轮次；roundCursor 让「每轮限量 + 轮转起点」覆盖全部来源而不饿死尾部。
     */
    private final java.util.concurrent.atomic.AtomicBoolean roundRunning =
            new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger roundCursor =
            new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicLong lastRoundCompletedAtEpochMs =
            new java.util.concurrent.atomic.AtomicLong(0L);
    private final java.util.concurrent.atomic.AtomicInteger lastRoundSubmittedSources =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /**
     * 2026-11-26（2.0.229 登记对账）：孤儿登记/状态行退役需要目录 mapper。
     * 与 {@link InfrastructureResourceScanCoordinator#setScanStateMapper} 同款可选注入——
     * 未注入（单测只覆盖派发路径）时退役整体跳过，不影响扫描主链路。
     */
    private io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourceReadCache resourceReadCache =
            new InfrastructureResourceReadCache();
    private InfrastructureResourceLocatorServiceImpl locatorService;
    private InfrastructureStatusSseHub statusSseHub;

    public InfrastructureResourceScanScheduler(
            InfrastructureModuleProperties properties,
            InfrastructureSourceProviderRegistry providerRegistry,
            InfrastructureResourceScanCoordinator coordinator,
            InfrastructureCatalogRuntime runtime,
            io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper) {
        if (properties == null || providerRegistry == null || coordinator == null
                || runtime == null || scanStateMapper == null) {
            throw new IllegalArgumentException("Infrastructure scan scheduler dependencies are required");
        }
        this.properties = properties;
        this.providerRegistry = providerRegistry;
        this.coordinator = coordinator;
        this.runtime = runtime;
        this.scanStateMapper = scanStateMapper;
        int parallelism = Math.max(1, properties.getResourceCatalog() == null
                ? 4 : properties.getResourceCatalog().getMaxConcurrentSources());
        this.scanDispatcher = java.util.concurrent.Executors.newFixedThreadPool(
                parallelism, new java.util.concurrent.ThreadFactory() {
                    private final java.util.concurrent.atomic.AtomicInteger seq =
                            new java.util.concurrent.atomic.AtomicInteger();

                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable,
                                "infrastructure-scan-dispatch-" + seq.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                });
    }

    @jakarta.annotation.PreDestroy
    void shutdownDispatcher() {
        scanDispatcher.shutdownNow();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCatalogMapper(
            io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper catalogMapper) {
        this.catalogMapper = catalogMapper;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResourceReadCache(InfrastructureResourceReadCache resourceReadCache) {
        if (resourceReadCache != null) {
            this.resourceReadCache = resourceReadCache;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLocatorService(InfrastructureResourceLocatorServiceImpl locatorService) {
        this.locatorService = locatorService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setStatusSseHub(InfrastructureStatusSseHub statusSseHub) {
        this.statusSseHub = statusSseHub;
    }

    public boolean isRoundRunning() {
        return roundRunning.get();
    }

    public long getLastRoundCompletedAtEpochMs() {
        return lastRoundCompletedAtEpochMs.get();
    }

    public int getLastRoundSubmittedSources() {
        return lastRoundSubmittedSources.get();
    }

    // 1.0.8：initialDelay 可配（默认 0 保持产线启动即扫）——本地/调试栈可调大跳过首轮，
    // 避免与手动验证互抢线程池（fixedDelay 只管间隔，管不了首轮）。
    @Scheduled(fixedDelayString =
            "${infrastructure.resource-catalog.scan-fixed-delay-millis:300000}",
            initialDelayString =
            "${infrastructure.resource-catalog.scan-initial-delay-millis:0}")
    public void scanConfiguredSources() {
        runConfiguredSources(false);
    }

    /**
     * 手动「刷新全部来源」入口（2026-11-24）：绕过协调器批次复用与扫描器签名跳过。
     * 调度节拍继续走 {@link #scanConfiguredSources()}（复用是有意的省成本）；
     * 但用户按下刷新时，30 分钟批次复用会让整次刷新直接返回上轮批次、什么都没重扫——
     * 这正是「刷新一直无法得到最新同步结果」的主路径根因。
     */
    public void scanConfiguredSourcesForced() {
        runConfiguredSources(true);
    }

    /**
     * 定向刷新**陈旧来源**（2026-11-25，2.0.159）。
     *
     * <p>回答「怎么在不打窒息中间件的前提下拿到最新元数据」：不是无差别全量重扫，
     * 也不是逐条盲刷——先按扫描状态判新旧（无状态行=从未扫描也算旧），
     * 按「最旧优先」限量重扫，退避中的失败源直接跳过（不白打）。
     * 与 {@code census.scan} 同一套状态表口径，看见旧的和刷新的动作对得上。</p>
     *
     * <p><b>生产写禁令（硬不变量）</b>：{@code environments} 只允许 dev/qa/uat；
     * prod 或未知环境 → {@link InfrastructureCatalogErrorCode#SCOPE_FORBIDDEN}，
     * 生产元数据由只读观测节奏负责，不从这里触发任何数据面动作。</p>
     *
     * <p>{@code dryRun=true}：只给计划、不扫中间件（判定与真实执行同源）。</p>
     */
    public InfrastructureStaleRefreshVO refreshStaleSources(
            Set<String> requestedEnvironments,
            int olderThanSeconds,
            int maxSources,
            Set<String> onlySourceKeys,
            boolean dryRun) {
        runtime.requireRealProviderAction();
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        List<String> environments = sanitizeTestEnvironments(requestedEnvironments);
        int windowSeconds = Math.min(Math.max(olderThanSeconds, 60), 86_400);
        int sourceCap = Math.min(Math.max(maxSources, 1), 20);
        Map<String, InfrastructureResourceScanState> states = loadScanStates();
        List<InfrastructureSource> discovered = discover(catalog, environments);
        InfrastructureStaleSourcePlanner.Plan plan = InfrastructureStaleSourcePlanner.plan(
                discovered, states, java.time.LocalDateTime.now(),
                windowSeconds, sourceCap, onlySourceKeys);
        int refreshed = 0;
        int partial = 0;
        int failed = 0;
        List<InfrastructureStaleRefreshVO.Row> rows = new ArrayList<>();
        for (InfrastructureStaleSourcePlanner.Candidate candidate : plan.getSelected()) {
            InfrastructureSource source = candidate.getSource();
            String outcome = dryRun ? "PLANNED" : scanStaleSource(catalog, source);
            if (InfrastructureScanStatus.SUCCESS.name().equals(outcome)) {
                refreshed += 1;
            } else if (InfrastructureScanStatus.PARTIAL.name().equals(outcome)) {
                partial += 1;
            } else if (InfrastructureScanStatus.FAILED.name().equals(outcome)) {
                failed += 1;
            }
            rows.add(new InfrastructureStaleRefreshVO.Row(
                    source.getSourceKey(), source.getEnvironment(),
                    source.getProductType() == null ? null : source.getProductType().name(),
                    candidate.getAgeSeconds(), candidate.isNeverScanned(), outcome));
        }
        return new InfrastructureStaleRefreshVO(windowSeconds, environments, dryRun,
                plan.getCandidateCount(), plan.getSelected().size(), plan.isTruncated(),
                refreshed, partial, failed, plan.getSkippedFresh(), plan.getSkippedBackoff(),
                rows);
    }

    private String scanStaleSource(
            InfrastructureModuleProperties.ResourceCatalog catalog, InfrastructureSource source) {
        try {
            coordinator.markManualRefresh(source);
            InfrastructureScanBatch batch = coordinator.scanAndReconcile(source,
                    scheduledResourceTypes(catalog, source.getProductType(),
                            source.getEnvironment()));
            InfrastructureScanStatus status = batch == null ? null : batch.getStatus();
            return status == null
                    ? InfrastructureScanStatus.FAILED.name() : status.name();
        } catch (RuntimeException exception) {
            log.warn("Infrastructure stale source scan failed environment={} product={} "
                            + "sourceKey={} errorCode={}",
                    source.getEnvironment(), source.getProductType(), source.getSourceKey(),
                    errorCode(exception));
            return InfrastructureScanStatus.FAILED.name();
        }
    }

    /** 测试域限定：prod 与任何未知环境一律拒绝（生产写禁令）。 */
    private static List<String> sanitizeTestEnvironments(Set<String> requested) {
        List<String> environments = new ArrayList<>();
        if (requested == null || requested.isEmpty()) {
            environments.addAll(NON_PRODUCTION_ENVIRONMENTS);
            return environments;
        }
        for (String raw : requested) {
            if (raw == null || raw.trim().isEmpty()) {
                continue;
            }
            String environment = raw.trim().toLowerCase(Locale.ROOT);
            if (!NON_PRODUCTION_ENVIRONMENTS.contains(environment)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
            }
            if (!environments.contains(environment)) {
                environments.add(environment);
            }
        }
        if (environments.isEmpty()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return environments;
    }

    private Map<String, InfrastructureResourceScanState> loadScanStates() {
        List<InfrastructureResourceScanState> rows =
                scanStateMapper.selectAllByOrigin(runtime.origin());
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        if (rows != null) {
            for (InfrastructureResourceScanState row : rows) {
                if (row != null && row.getSourceKey() != null) {
                    states.put(row.getSourceKey(), row);
                }
            }
        }
        return states;
    }

    /**
     * 与调度同一套发现规则（环境×产品×provider，含生产观潮护栏——本方法本就只收测试域），
     * 但**不做退避跳过**：候选/跳过的口径交给选源器计数，回执才能如实报「跳过了几个退避源」。
     */
    private List<InfrastructureSource> discover(
            InfrastructureModuleProperties.ResourceCatalog catalog, List<String> environments) {
        List<InfrastructureSource> sources = new ArrayList<>();
        for (String environment : environments) {
            for (InfrastructureProductType productType : InfrastructureProductType.values()) {
                if (productionProductDisabled(catalog, environment, productType)) {
                    continue;
                }
                Set<InfrastructureResourceType> requested =
                        scheduledResourceTypes(catalog, productType, environment);
                InfrastructureScanScope scope = InfrastructureScanScope.builder()
                        .environment(environment)
                        .providerTypes(Collections.emptySet())
                        .productTypes(Collections.singleton(productType))
                        .requestedResourceTypes(requested)
                        .regionIds(configuredRegions(catalog))
                        .registrationAliases(Collections.emptySet())
                        .build();
                for (InfrastructureSourceProvider provider : providerRegistry.all()) {
                    InfrastructureProviderType providerType;
                    try {
                        providerType = provider.providerType();
                    } catch (RuntimeException exception) {
                        logProviderTypeFailure(scope, productType, errorCode(exception));
                        continue;
                    }
                    if (providerType == null) {
                        continue;
                    }
                    if ("prod".equals(environment)
                            && providerType == InfrastructureProviderType.NACOS
                            && !productionObservationAllowed(catalog, productType)) {
                        continue;
                    }
                    InfrastructureSourceDiscovery discovery;
                    try {
                        discovery = provider.discoverSources(scope);
                    } catch (RuntimeException exception) {
                        logDiscoveryFailure(scope, providerType, productType, errorCode(exception));
                        continue;
                    }
                    if (discovery == null) {
                        continue;
                    }
                    logDiscoveryStatus(scope, providerType, productType, discovery);
                    for (InfrastructureSource source : discovery.getSources()) {
                        if (safeSource(source, scope, providerType, productType)) {
                            sources.add(source);
                        }
                    }
                }
            }
        }
        return sources;
    }

    private void runConfiguredSources(boolean bypassReuseCaches) {
        if (runtime.origin() != InfrastructureCatalogOrigin.REAL) {
            return;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()) {
            return;
        }
        if (!roundRunning.compareAndSet(false, true)) {
            PENDING_LOG.warn("[SCAN-PENDING] skipped round: previous scan round still running");
            return;
        }
        try {
            // 2026-11-25：生产排最前——用户要求生产元数据 30 分钟内刷新；每轮先派发生产来源，
            // 再跑测试域。生产仍是只读观测（写底线不变）。
            List<String> environments = new ArrayList<>();
            if (catalog.isProductionEnabled() || catalog.isProductionObservationEnabled()) {
                environments.add("prod");
            }
            environments.addAll(NON_PRODUCTION_ENVIRONMENTS);
            // T14：退避中来源一次查出，全轮共享跳过（避免每源一次点查）
            List<String> blockedKeys = scanStateMapper.selectBackoffBlockedSourceKeys(
                    runtime.origin(), java.time.LocalDateTime.now());
            Set<String> backoffBlocked = blockedKeys == null
                    ? Collections.emptySet() : new HashSet<>(blockedKeys);
            java.util.List<PendingScan> pending = new ArrayList<>();
            RegistryRound round = new RegistryRound();
            for (String environment : environments) {
                for (InfrastructureProductType productType : InfrastructureProductType.values()) {
                    if (productionProductDisabled(catalog, environment, productType)) {
                        continue;
                    }
                    Set<InfrastructureResourceType> requested =
                            scheduledResourceTypes(catalog, productType, environment);
                    InfrastructureScanScope scope = InfrastructureScanScope.builder()
                            .environment(environment)
                            .providerTypes(Collections.emptySet())
                            .productTypes(Collections.singleton(productType))
                            .requestedResourceTypes(requested)
                            .regionIds(configuredRegions(catalog))
                            .registrationAliases(Collections.emptySet())
                            .build();
                    collectProviders(catalog, scope, productType, requested, backoffBlocked,
                            pending, round);
                }
            }
            pending = rotateForRound(pending, catalog);
            // 2026-11-28：本轮待扫清单按 provider 汇总。本类既有纪律是「正常轮次只发 WARN」
            // （既有用例按本 logger 抓全部级别并断言 allMatch(WARN)），故走独立 logger，
            // 不污染调度器自身的日志口径。
            java.util.Map<String, Integer> pendingByProvider = new java.util.LinkedHashMap<>();
            for (PendingScan task : pending) {
                pendingByProvider.merge(String.valueOf(task.providerType), 1, Integer::sum);
            }
            PENDING_LOG.info("[SCAN-PENDING] total={} byProvider={}", pending.size(), pendingByProvider);
            int submitted = dispatchScans(pending, bypassReuseCaches);
            roundCursor.addAndGet(Math.max(0, submitted));
            retireOrphanRegistrations(round);
            long completedAt = System.currentTimeMillis();
            lastRoundCompletedAtEpochMs.set(completedAt);
            lastRoundSubmittedSources.set(submitted);
            notifyBackgroundScanCompleted(submitted, bypassReuseCaches, completedAt);
        } finally {
            roundRunning.set(false);
        }
    }

    private void notifyBackgroundScanCompleted(
            int submittedSources, boolean forced, long completedAtEpochMs) {
        if (submittedSources > 0 && locatorService != null) {
            try {
                // 标记聚合陈旧（绝不清缓存）并主动异步刷新默认 catalog-stats（刷新后推送 CATALOG_STATS_UPDATED）
                locatorService.invalidateAggregates();
                locatorService.refreshDefaultCatalogStatsAsync();
            } catch (RuntimeException ignored) {
            }
        }
        if (statusSseHub != null) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("submittedSources", Integer.valueOf(submittedSources));
            data.put("forced", Boolean.valueOf(forced));
            data.put("completedAtEpochMs", Long.valueOf(completedAtEpochMs));
            statusSseHub.publish(
                    InfraEventType.RESOURCE_SCAN_COMPLETED,
                    new InfraEventMessage(InfraEventType.RESOURCE_SCAN_COMPLETED, null, null, data));
        }
    }

    /**
     * 轮次限量 + 轮转起点：每次从 roundCursor 开始取最多 {@code scan-max-sources-per-round}
     * 个来源，保证「限量」不会让尾部来源永远轮不到；预算在中途结束时按实际派发数推进游标。
     */
    private java.util.List<PendingScan> rotateForRound(
            java.util.List<PendingScan> pending,
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        int maxSources = catalog.getScanMaxSourcesPerRound();
        boolean budgetLimited = catalog.getScanRoundBudgetSeconds() > 0;
        if (pending.isEmpty() || (maxSources <= 0 && !budgetLimited)) {
            return pending;
        }
        int limit = maxSources <= 0 ? pending.size() : Math.min(maxSources, pending.size());
        int start = Math.floorMod(roundCursor.get(), pending.size());
        java.util.List<PendingScan> rotated = new ArrayList<>(limit);
        for (int index = 0; index < limit; index++) {
            rotated.add(pending.get((start + index) % pending.size()));
        }
        return rotated;
    }

    /** 一轮待扫来源（发现阶段已过滤退避/非法源）。 */
    private static final class PendingScan {
        final InfrastructureSource source;
        final Set<InfrastructureResourceType> requested;
        final InfrastructureScanScope scope;
        final InfrastructureProviderType providerType;
        final InfrastructureProductType productType;

        PendingScan(InfrastructureSource source, Set<InfrastructureResourceType> requested,
                    InfrastructureScanScope scope, InfrastructureProviderType providerType,
                    InfrastructureProductType productType) {
            this.source = source;
            this.requested = requested;
            this.scope = scope;
            this.providerType = providerType;
            this.productType = productType;
        }
    }

    /**
     * 有界并行执行本轮待扫来源：峰值并发 = max-concurrent-sources（默认 4），
     * 与协调器工作池同大——并行不放大对中间件的压力，只消除「生产排在测试域后面」的串行等待。
     */
    private int dispatchScans(java.util.List<PendingScan> pending, boolean bypassReuseCaches) {
        if (pending.isEmpty()) {
            return 0;
        }
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        int parallelism = Math.max(1, catalog == null ? 4 : catalog.getMaxConcurrentSources());
        int budgetSeconds = catalog == null ? 0 : Math.max(0, catalog.getScanRoundBudgetSeconds());
        long deadline = budgetSeconds <= 0 ? Long.MAX_VALUE
                : System.currentTimeMillis() + budgetSeconds * 1_000L;
        java.util.concurrent.CompletionService<Void> completion =
                new java.util.concurrent.ExecutorCompletionService<Void>(scanDispatcher);
        int submitted = 0;
        int inFlight = 0;
        int next = 0;
        try {
            while (next < pending.size() || inFlight > 0) {
                while (inFlight < parallelism && next < pending.size()) {
                    // 2026-12-01：至少派发一个来源，避免预算极小时整轮空转；之后到点即停。
                    if (submitted > 0 && System.currentTimeMillis() >= deadline) {
                        break;
                    }
                    final PendingScan task = pending.get(next++);
                    completion.submit(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (bypassReuseCaches) {
                                    coordinator.markManualRefresh(task.source);
                                }
                                coordinator.scanAndReconcile(task.source, task.requested);
                                pauseAfterReconcile();
                            } catch (RuntimeException exception) {
                                logScanFailure(task.scope, task.providerType, task.productType,
                                        errorCode(exception));
                            }
                        }
                    }, null);
                    submitted++;
                    inFlight++;
                }
                if (inFlight == 0) {
                    break;
                }
                java.util.concurrent.Future<Void> done = completion.take();
                inFlight--;
                try {
                    done.get();
                } catch (java.util.concurrent.ExecutionException execution) {
                    Throwable cause = execution.getCause() == null
                            ? new RuntimeException(execution) : execution.getCause();
                    log.warn("Infrastructure scan dispatcher failure errorCode={}",
                            errorCode(cause instanceof RuntimeException
                                    ? (RuntimeException) cause : new RuntimeException(cause)));
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (submitted < pending.size()) {
            PENDING_LOG.info("[SCAN-PENDING] round budget reached, deferred sources={}",
                    pending.size() - submitted);
        }
        return submitted;
    }

    private void collectProviders(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureScanScope scope,
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> requested,
            Set<String> backoffBlocked,
            List<PendingScan> pending,
            RegistryRound round) {
        for (InfrastructureSourceProvider provider : providerRegistry.all()) {
            InfrastructureProviderType providerType;
            try {
                providerType = provider.providerType();
            } catch (RuntimeException exception) {
                logProviderTypeFailure(scope, productType, errorCode(exception));
                continue;
            }
            if (providerType == null) {
                continue;
            }
            if ("prod".equals(scope.getEnvironment())
                    && providerType == InfrastructureProviderType.NACOS
                    && !productionObservationAllowed(catalog, productType)) {
                continue;
            }
            InfrastructureSourceDiscovery discovery;
            try {
                discovery = provider.discoverSources(scope);
            } catch (RuntimeException exception) {
                logDiscoveryFailure(scope, providerType, productType, errorCode(exception));
                continue;
            }
            if (discovery == null) {
                continue;
            }
            logDiscoveryStatus(scope, providerType, productType, discovery);
            round.record(scope.getEnvironment(), providerType, productType, discovery);
            for (InfrastructureSource source : discovery.getSources()) {
                if (backoffBlocked.contains(source.getSourceKey())) {
                    // T14：退避未到期，本轮跳过（失败来源不再每轮白打）
                    if (providerType == InfrastructureProviderType.ALIYUN) {
                        // 2026-11-28：云来源盘点是「发现到但从不落库」的排查现场——
                        // 被退避挡掉必须留痕，否则表现为「发现了、没扫、也没错误」。
                        // 安全纪律：sourceKey 是坐标摘要，不得进日志（既有用例锁死）。
                        log.warn("[SCAN-PENDING] skip backoff provider=ALIYUN product={} env={} "
                                        + "instance={}", productType, scope.getEnvironment(),
                                source.getInstanceId());
                    }
                    continue;
                }
                if (!safeSource(source, scope, providerType, productType)) {
                    if (providerType == InfrastructureProviderType.ALIYUN) {
                        PENDING_LOG.warn("[SCAN-PENDING] skip unsafe provider=ALIYUN product={} env={} "
                                        + "sourceEnv={} instance={}", productType, scope.getEnvironment(),
                                source.getEnvironment(), source.getInstanceId());
                    }
                    continue;
                }
                pending.add(new PendingScan(source, requested, scope, providerType, productType));
            }
        }
    }

    /**
     * 登记对账（2.0.229）：退役「本轮发现集之外」的孤儿登记行与扫描状态行。
     *
     * <p>背景（2026-11-26 生产实测）：来源键随 Nacos 配置更新变化后，旧 source_key 的
     * 注册行/状态行没有任何删除路径，`/sources` 把它们当活源展示为永久 FAILED，
     * 主动强扫也恢复不了（本轮根本没被尝试）。这里补上唯一的 prune 路径。</p>
     *
     * <p>护栏（缺一不删）：①只在发现状态 SUCCESS 且发现集非空的作用域内退役
     * （发现侧故障/全空时 fail-safe）；②登记行 update_time 早于年龄阈值（默认 6h）；
     * ③source_key 不在全轮发现集内；④状态行还要满足「无任何注册行残留」与
     * 「update_time 同样过龄」——刚扫过但零资源的来源不会被误删。</p>
     *
     * <p>纯本库维护：不触达任何中间件，不改变生产写底线；源回归后重扫 upsert
     * 自动重新登记（可自愈）。</p>
     */
    void retireOrphanRegistrations(RegistryRound round) {
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalogMapper == null || round == null || round.completeScopes.isEmpty()
                || round.discoveredKeys.isEmpty()) {
            return;
        }
        if (!catalog.isSourceRetireEnabled()) {
            return;
        }
        int ageSeconds = Math.min(Math.max(catalog.getSourceRetireAfterSeconds(), 600), 604_800);
        java.time.LocalDateTime staleBefore = java.time.LocalDateTime.now().minusSeconds(ageSeconds);
        List<String> discovered = new ArrayList<>(round.discoveredKeys);
        Set<String> retiredKeys = new LinkedHashSet<>();
        int registryRows = 0;
        for (CompleteScope scope : round.completeScopes) {
            try {
                List<String> orphans = catalogMapper.selectSourceRegistryOrphanKeys(
                        runtime.origin(), scope.environment, scope.providerType,
                        scope.productType, discovered, staleBefore);
                if (orphans == null || orphans.isEmpty()) {
                    continue;
                }
                registryRows += catalogMapper.deleteSourceRegistryRows(
                        runtime.origin(), orphans, staleBefore);
                retiredKeys.addAll(orphans);
            } catch (RuntimeException exception) {
                log.warn("Infrastructure orphan registry retirement failed environment={} "
                                + "provider={} product={} errorCode={}",
                        scope.environment, scope.providerType, scope.productType,
                        errorCode(exception));
            }
        }
        int stateRows = 0;
        if (!retiredKeys.isEmpty()) {
            try {
                stateRows = scanStateMapper.deleteScanStatesWithoutRegistry(
                        runtime.origin(), new ArrayList<>(retiredKeys), staleBefore);
            } catch (RuntimeException exception) {
                log.warn("Infrastructure orphan scan-state retirement failed errorCode={}",
                        errorCode(exception));
            }
        }
        if (registryRows > 0 || stateRows > 0) {
            if (registryRows > 0) {
                resourceReadCache.invalidateAll();
            }
            log.info("[REGISTRY-RETIRE] registryRows={} scanStates={} scopes={} staleBefore={}",
                    registryRows, stateRows, round.completeScopes.size(), staleBefore);
        }
    }

    /** 一轮发现的登记对账输入：全轮发现键集 + 可退役的完整作用域。 */
    static final class RegistryRound {
        final Set<String> discoveredKeys = new LinkedHashSet<String>();
        final List<CompleteScope> completeScopes = new ArrayList<CompleteScope>();

        void record(String environment, InfrastructureProviderType providerType,
                    InfrastructureProductType productType,
                    InfrastructureSourceDiscovery discovery) {
            if (discovery == null) {
                return;
            }
            Set<String> scopeKeys = new LinkedHashSet<String>();
            if (discovery.getSources() != null) {
                for (InfrastructureSource source : discovery.getSources()) {
                    if (source != null && source.getSourceKey() != null
                            && !source.getSourceKey().trim().isEmpty()) {
                        scopeKeys.add(source.getSourceKey());
                    }
                }
            }
            discoveredKeys.addAll(scopeKeys);
            if (discovery.getStatus() == InfrastructureScanStatus.SUCCESS && !scopeKeys.isEmpty()) {
                completeScopes.add(new CompleteScope(
                        environment, providerType.name(), productType.name()));
            }
        }
    }

    /** 一轮内「发现成功且非空」的作用域——孤儿退役只在这些作用域内生效。 */
    static final class CompleteScope {
        final String environment;
        final String providerType;
        final String productType;

        CompleteScope(String environment, String providerType, String productType) {
            this.environment = environment;
            this.providerType = providerType;
            this.productType = productType;
        }
    }

    /** 2.0.182：写脉冲摊平——reconcile 后短停，给交互读留 IO（0=关闭，宿主按需开启）。 */
    private void pauseAfterReconcile() {
        int pauseMillis = properties.getResourceCatalog() == null
                ? 0 : Math.max(0, properties.getResourceCatalog().getReconcilePauseMillis());
        if (pauseMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(pauseMillis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void logProviderTypeFailure(
            InfrastructureScanScope scope,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure provider type lookup failed environment={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), productType, InfrastructureScanStatus.FAILED, errorCode);
    }

    private static void logDiscoveryFailure(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure source discovery failed environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType,
                InfrastructureScanStatus.FAILED, errorCode);
    }

    private static void logDiscoveryStatus(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureSourceDiscovery discovery) {
        InfrastructureScanStatus status = discovery.getStatus();
        if (status != InfrastructureScanStatus.PARTIAL
                && status != InfrastructureScanStatus.FAILED) {
            return;
        }
        InfrastructureCatalogErrorCode errorCode = discovery.getErrorCode() == null
                ? InfrastructureCatalogErrorCode.INTERNAL_ERROR : discovery.getErrorCode();
        log.warn("Infrastructure source discovery incomplete environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType, status, errorCode);
    }

    private static void logScanFailure(
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            InfrastructureCatalogErrorCode errorCode) {
        log.warn("Infrastructure source scan failed environment={} provider={} product={} "
                        + "status={} errorCode={}",
                scope.getEnvironment(), providerType, productType,
                InfrastructureScanStatus.FAILED, errorCode);
    }

    private static InfrastructureCatalogErrorCode errorCode(RuntimeException exception) {
        if (exception instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode errorCode =
                    ((InfrastructureCatalogException) exception).getErrorCode();
            if (errorCode != null) {
                return errorCode;
            }
        }
        return InfrastructureCatalogErrorCode.INTERNAL_ERROR;
    }

    private static boolean safeSource(
            InfrastructureSource source,
            InfrastructureScanScope scope,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType) {
        return source != null
                && source.getSourceKey() != null
                && !source.getSourceKey().trim().isEmpty()
                && source.getProviderType() == providerType
                && source.getProductType() == productType
                && scope.getEnvironment().equals(source.getEnvironment());
    }

    private static boolean productionProductDisabled(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            String environment,
            InfrastructureProductType productType) {
        return "prod".equals(environment)
                && !productionObservationAllowed(catalog, productType)
                && (catalog.getProductionProducts() == null
                || !catalog.getProductionProducts().contains(productType.name()));
    }

    /**
     * Mirrors {@code InfrastructureResourcePolicy#productionObservationAllowed} so the scheduler
     * never discovers a production source the policy would later refuse to scan.
     */
    private static boolean productionObservationAllowed(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureProductType productType) {
        return catalog.isProductionObservationEnabled()
                && catalog.getProductionObservationProducts() != null
                && catalog.getProductionObservationProducts().contains(productType.name());
    }

    private static Set<String> configuredRegions(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        // 2026-11-30：云 registery 的 region 集合必须同时覆盖 aliyun-regions 与
        // tencent-sources 的 region（ap-*）——此前只取 aliyun-regions，发现 scope 的
        // regionIds 过滤把腾讯来源全部剔除（TENCENT-DISCOVERY discoveredSources=0）。
        Set<String> configured = new LinkedHashSet<>();
        if (catalog.getAliyunRegions() != null) {
            for (String region : catalog.getAliyunRegions()) {
                if (region != null && !region.trim().isEmpty()) {
                    configured.add(region.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        if (catalog.getTencentSources() != null) {
            for (io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration registration
                    : catalog.getTencentSources().values()) {
                if (registration != null && registration.isEnabled()
                        && registration.getRegionId() != null
                        && !registration.getRegionId().trim().isEmpty()) {
                    configured.add(registration.getRegionId().trim()
                            .toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        return configured.isEmpty()
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(configured);
    }

    private static Set<InfrastructureResourceType> scheduledResourceTypes(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            InfrastructureProductType productType,
            String environment) {
        Set<InfrastructureResourceType> result =
                EnumSet.of(InfrastructureResourceType.INSTANCE);
        boolean deep = !"prod".equals(environment)
                || productionObservationAllowed(catalog, productType)
                || catalog.getProductionDeepScanProducts() != null
                && catalog.getProductionDeepScanProducts().contains(productType.name());
        if (deep && productType.isDatabase()) {
            result.add(InfrastructureResourceType.DATABASE);
            result.add(InfrastructureResourceType.SCHEMA);
            result.add(InfrastructureResourceType.TABLE);
        } else if (deep && (productType == InfrastructureProductType.KAFKA
                || productType == InfrastructureProductType.ROCKETMQ)) {
            result.add(InfrastructureResourceType.TOPIC);
            result.add(InfrastructureResourceType.CONSUMER_GROUP);
        } else if (deep && productType == InfrastructureProductType.ELASTICSEARCH) {
            result.add(InfrastructureResourceType.INDEX);
            result.add(InfrastructureResourceType.ALIAS);
            result.add(InfrastructureResourceType.DATA_STREAM);
        } else if (deep && productType == InfrastructureProductType.RABBITMQ) {
            result.add(InfrastructureResourceType.QUEUE);
            result.add(InfrastructureResourceType.EXCHANGE);
        } else if (deep && productType == InfrastructureProductType.MILVUS) {
            result.add(InfrastructureResourceType.COLLECTION);
        }
        return Collections.unmodifiableSet(result);
    }
}

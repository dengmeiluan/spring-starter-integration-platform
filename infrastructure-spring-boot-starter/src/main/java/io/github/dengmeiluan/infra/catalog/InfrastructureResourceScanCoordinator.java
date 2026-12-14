package io.github.dengmeiluan.infra.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.scanner.InfrastructureScanProgress;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

@Component
public class InfrastructureResourceScanCoordinator {
    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureResourceScanCoordinator.class);
    private final InfrastructureResourceScannerRegistry scannerRegistry;
    private final InfrastructureResourceCatalogService catalogService;
    private final ThreadPoolExecutor executor;
    private final Clock clock;
    private final long timeoutMillis;
    private final ConcurrentHashMap<String, Object> inFlight = new ConcurrentHashMap<>();
    /**
     * Task 11：连接→资源关联计数的重算挂点。两者都可空（旧 5 参构造 = 跳过重算，
     * 行为与历史一致），Spring 装配路径上一定非空。
     */
    private final InfrastructureCatalogRuntime runtime;
    private final InfraConnectionResourceCountMaintainer resourceCountMaintainer;
    /**
     * 2026-09-15 GC 治理·统一批次复用缓存：sourceKey → 最近一次 SUCCESS 批次 + 时间。
     * TTL 内直接复用上轮批次（跳过 scanner.scan + reconcile），全扫描器一处生效——
     * DB/ES 内部还有更细的签名跳过，但协调器层先拦截可再省一轮连接+探针。
     * 上限 256 源防膨胀（超出整体清空退回一轮全量）。
     * 2026-12-07：改为「写入时主动清过期 + 条目数/资源总量双预算、按 cachedAt 从旧到新淘汰」，
     * 见 {@link #batchReuseMaxTotalResources}。
     */
    private final Cache<String, CachedScanBatch> batchReuseCache;
    private final long batchReuseTtlSeconds;
    /**
     * 2026-12-01：批次复用缓存单条资源数上限（0 = 不限制）。大源整批资源对象
     * （数万表 × 安全属性）在 20 分钟 TTL 内被缓存会持续抬高堆占用，是扫描期
     * OOM 的放大项；超过上限只跳过复用缓存，digest 跳过落库仍然生效。
     */
    private final int batchReuseMaxResources;
    private static final int BATCH_REUSE_CACHE_MAX = 256;
    /**
     * 2026-12-07 生产 OOM 根因修复：批次复用缓存**跨条目**资源总数上限（0 = 不限制）。
     *
     * <p>证据（infra 宿主 Xmx1024m，12-03 → 12-07）：深扫期间反复 Java heap space OOM，
     * OOM 打死 Tomcat NIO Poller → 服务僵死 4 天。full GC 后直方图仍有 18,877 个
     * ScannedInfrastructureResource、1,144,408 个 LinkedHashMap$Entry、229 万 String/char[]
     * （≈400MB 存活，每个资源 safeAttributes 平均 ~57 项 ≈20KB）。两处缺口：① 过期条目
     * 只在「同一来源再次扫描」时惰性移除，轮转扫描（每轮 64 源 / 共 358 源）下一个来源
     * 数小时才轮回一次，过期批次全程滞留；② 只有单条上限（2000）与条目上限（256），
     * 没有总量预算（理论 256 × 2000 = 51.2 万资源）。现：每次写入先主动清过期、
     * 扫描入口节流清过期；超总量按 cachedAt 从旧到新淘汰（不再整体 clear）。</p>
     */
    private final int batchReuseMaxTotalResources;
    /** 写入 + 淘汰串行化（每次扫描最多一次写入，锁竞争可忽略）；读路径不加锁。 */
    private final Object batchReuseCacheLock = new Object();
    /** 2026-12-07：扫描入口节流清过期的上次执行时刻（epoch 秒），间隔见下。 */
    private final java.util.concurrent.atomic.AtomicLong lastBatchReuseSweepEpochSecond =
            new java.util.concurrent.atomic.AtomicLong(0L);
    private static final long BATCH_REUSE_SWEEP_INTERVAL_SECONDS = 60L;
    /**
     * 2026-11-25：reconcile 写库全局闸门（读可并行、写有上限）。扫描器执行在协调器池里，
     * 但 reconcile 在**调用线程**——调度派发 4 路 + 周期陈旧刷新 1 路可同时写，实测把宿主 PG
     * 压到扫描自身 DataAccessResourceFailure、census 越过 2s。默认 2 路。
     */
    private final java.util.concurrent.Semaphore reconcilePermits;
    /**
     * 2026-11-26（2.0.174）：上一轮 reconcile 的内容摘要（sourceKey → sha256）。
     * 目录未变化时整批 upsert/失活标记是纯浪费——40k 表库每 25 分钟重写一遍，
     * 把宿主 PG 压到连 scan_state 小查询都 statement timeout。摘要相同则跳过 reconcile，
     * 只轻量更新 scan_state 成功时间（新鲜度照常推进）。mapper 软注入：测试/旧构造为 null
     * 时不启用跳过（行为与历史一致）。
     */
    private final ConcurrentHashMap<String, String> reconcileDigests = new ConcurrentHashMap<String, String>();
    /** 已尝试从库里回填过摘要的 source（避免每次扫描一次点查）。 */
    private final java.util.Set<String> digestLoaded =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper;

    @Autowired
    public InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            InfrastructureModuleProperties properties,
            Clock clock,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer) {
        this(scannerRegistry, catalogService, createExecutor(workerCount(properties)),
                clock, timeoutMillis(properties), runtime, resourceCountMaintainer,
                properties.getResourceCatalog() == null
                        ? 1800 : effectiveBatchReuseTtlSeconds(
                                properties.getResourceCatalog()),
                reconcileConcurrency(properties),
                properties.getResourceCatalog() == null
                        ? 2_000
                        : properties.getResourceCatalog().getScanBatchReuseMaxResources(),
                properties.getResourceCatalog() == null
                        ? 10_000
                        : properties.getResourceCatalog().getScanBatchReuseMaxTotalResources());
    }

    /** 历史 8 参构造（测试/宿主直建）：reconcile 闸门取默认 2。 */
    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer,
            long batchReuseTtlSeconds) {
        this(scannerRegistry, catalogService, executor, clock, timeoutMillis,
                runtime, resourceCountMaintainer, batchReuseTtlSeconds, 2);
    }

    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer,
            long batchReuseTtlSeconds,
            int reconcileConcurrency) {
        this(scannerRegistry, catalogService, executor, clock, timeoutMillis, runtime,
                resourceCountMaintainer, batchReuseTtlSeconds, reconcileConcurrency, 0);
    }

    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer,
            long batchReuseTtlSeconds,
            int reconcileConcurrency,
            int batchReuseMaxResources) {
        // 历史 10 参构造（测试/宿主直建）：总量预算不限制，行为与 2026-12-07 之前一致。
        this(scannerRegistry, catalogService, executor, clock, timeoutMillis, runtime,
                resourceCountMaintainer, batchReuseTtlSeconds, reconcileConcurrency,
                batchReuseMaxResources, 0);
    }

    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer,
            long batchReuseTtlSeconds,
            int reconcileConcurrency,
            int batchReuseMaxResources,
            int batchReuseMaxTotalResources) {
        if (scannerRegistry == null || catalogService == null || executor == null || clock == null) {
            throw new IllegalArgumentException("Infrastructure scan dependencies are required");
        }
        if (timeoutMillis <= 0L) {
            throw new IllegalArgumentException("Infrastructure scan timeout must be positive");
        }
        this.scannerRegistry = scannerRegistry;
        this.catalogService = catalogService;
        this.executor = executor;
        this.clock = clock;
        this.timeoutMillis = timeoutMillis;
        this.runtime = runtime;
        this.resourceCountMaintainer = resourceCountMaintainer;
        this.batchReuseTtlSeconds = batchReuseTtlSeconds;
        this.batchReuseMaxResources = Math.max(0, batchReuseMaxResources);
        this.batchReuseMaxTotalResources = Math.max(0, batchReuseMaxTotalResources);
        // Keep Caffeine's weighted policy as a safety net, while the explicit
        // oldest-first budget below remains the deterministic admission policy.
        // A tight Caffeine maximum would apply TinyLFU admission before the
        // oldest-first pass and make the retained set nondeterministic.
        long maximumWeight = Integer.MAX_VALUE;
        this.batchReuseCache = Caffeine.newBuilder()
                .maximumWeight(maximumWeight)
                .weigher((String ignored, CachedScanBatch cached) ->
                        Math.max(1, cached.batch.getResources().size()))
                .expireAfterWrite(Math.max(1L, batchReuseTtlSeconds), TimeUnit.SECONDS)
                .build();
        this.reconcilePermits = new java.util.concurrent.Semaphore(
                Math.max(1, reconcileConcurrency));
    }

    /**
     * 历史 4 参构造保留：本类是 starter 里的公开类型，宿主可能直接 new。
     * 缺失计数依赖时跳过重算，行为与 Task 11 之前一致。
     */
    public InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            InfrastructureModuleProperties properties,
            Clock clock) {
        this(scannerRegistry, catalogService, properties, clock, null, null);
    }

    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis) {
        this(scannerRegistry, catalogService, executor, clock, timeoutMillis, null, null);
    }

    InfrastructureResourceScanCoordinator(
            InfrastructureResourceScannerRegistry scannerRegistry,
            InfrastructureResourceCatalogService catalogService,
            ThreadPoolExecutor executor,
            Clock clock,
            long timeoutMillis,
            InfrastructureCatalogRuntime runtime,
            InfraConnectionResourceCountMaintainer resourceCountMaintainer) {
        if (scannerRegistry == null || catalogService == null || executor == null || clock == null) {
            throw new IllegalArgumentException("Infrastructure scan dependencies are required");
        }
        if (timeoutMillis <= 0L) {
            throw new IllegalArgumentException("Infrastructure scan timeout must be positive");
        }
        this.scannerRegistry = scannerRegistry;
        this.catalogService = catalogService;
        this.executor = executor;
        this.clock = clock;
        this.timeoutMillis = timeoutMillis;
        this.runtime = runtime;
        this.resourceCountMaintainer = resourceCountMaintainer;
        this.batchReuseTtlSeconds = 0;
        this.batchReuseMaxResources = 0;
        this.batchReuseMaxTotalResources = 0;
        this.batchReuseCache = Caffeine.newBuilder()
                .maximumWeight(Integer.MAX_VALUE)
                .weigher((String ignored, CachedScanBatch cached) ->
                        Math.max(1, cached.batch.getResources().size()))
                .build();
        this.reconcilePermits = new java.util.concurrent.Semaphore(2);
    }

    public InfrastructureScanBatch scanAndReconcile(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        return scanAndReconcile(source, requestedResourceTypes, ignored -> { });
    }

    /**
     * 标记「该源的下一次扫描是用户手动刷新」（2026-11-24）。
     *
     * <p>「点了刷新还是旧数据」的两层根因：协调器批次复用会在 TTL（默认 1800s）内
     * 直接返回上轮 SUCCESS 而不重扫；DB/ES 扫描器的签名跳过又会在 TTL 内连结构
     * 重枚举都省掉。缓存是给调度省成本的，不是给用户手动动作挡路的。</p>
     *
     * <p>为什么是令牌而不是新方法/新参数：协调器在单测里是 Mockito 替代物，
     * 新增扫描入口会让所有既有桩静默落空；void 标记对 mock 透明，真实实现下
     * 令牌按 sourceKey 一次性消费，与执行线程无关（扫描在协调器工作线程）。</p>
     */
    public void markManualRefresh(InfrastructureSource source) {
        if (source == null || source.getSourceKey() == null) {
            return;
        }
        forcedRefreshTokens.merge(source.getSourceKey(), 1, Integer::sum);
    }

    private boolean consumeForcedRefresh(String sourceKey) {
        if (sourceKey == null) {
            return false;
        }
        boolean[] consumed = new boolean[1];
        forcedRefreshTokens.compute(sourceKey, (key, count) -> {
            if (count == null || count <= 0) {
                return null;
            }
            consumed[0] = true;
            return count > 1 ? count - 1 : null;
        });
        return consumed[0];
    }

    /** 手动刷新的「下一扫强制穿透」令牌（按 sourceKey 计数，消费即减）。 */
    private final ConcurrentHashMap<String, Integer> forcedRefreshTokens =
            new ConcurrentHashMap<>();

    /**
     * 2026-09-01 单资源刷新：全源拉取后按资源名过滤，只 reconcile 目标行——
     * 「资源本身单刷新」的轻量通道（拉取一次 _cat/系统目录，落库只动该行），
     * 避免全局重扫牵一发动全身。name 为 null 等价于全量 reconcile。
     *
     * <p>2026-11-24：本入口只来自用户手动动作（无调度调用方）——先打强制刷新令牌，
     * 否则「刷新这一行」在最坏情况下会拿回上轮批次、什么都没重扫。</p>
     */
    public InfrastructureScanBatch scanAndReconcileSingle(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            String resourceNameFilter) {
        markManualRefresh(source);
        InfrastructureScanBatch batch = scanAndReconcile(source, requestedResourceTypes);
        if (resourceNameFilter == null || batch == null
                || batch.getStatus() != InfrastructureScanStatus.SUCCESS) {
            return batch;
        }
        java.util.List<ScannedInfrastructureResource> filtered = new java.util.ArrayList<>();
        for (ScannedInfrastructureResource resource : batch.getResources()) {
            if (resourceNameFilter.equals(resource.getResourceName())) {
                filtered.add(resource);
            }
        }
        return InfrastructureScanBatch.builder()
                .status(batch.getStatus())
                .resources(filtered)
                .errorCode(null)
                .errorSummary(null)
                .attemptedAt(batch.getAttemptedAt())
                .durationMillis(batch.getDurationMillis())
                .build();
    }

    public InfrastructureScanBatch scanAndReconcile(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Consumer<InfrastructureScanProgress> progressObserver) {
        Instant attemptedAt = clock.instant();
        // 2026-12-07：扫描入口节流（≤1 次/60s）主动清过期复用批次——不依赖同源再扫，
        // 轮转到别的来源时也会把早已过期的大批次放掉。
        sweepExpiredBatchReuseThrottled();
        Consumer<InfrastructureScanProgress> observer = progressObserver == null
                ? ignored -> { } : progressObserver;
        InfrastructureCatalogErrorCode inputError = validateSource(source);
        Set<InfrastructureResourceType> requested = immutableRequested(requestedResourceTypes);
        if (inputError != null) {
            return InfrastructureScanBatch.failed(inputError, attemptedAt);
        }
        Object token = new Object();
        if (inFlight.putIfAbsent(source.getSourceKey(), token) != null) {
            InfrastructureScanBatch batch = InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
            catalogService.reconcile(source, batch);
            return batch;
        }
        // 2026-09-15 GC 治理·统一批次复用：TTL 内上轮 SUCCESS → 直接返回缓存批次，
        // 跳过 scanner.scan（连接+枚举+关闭）与 reconcile（同数据重写无意义），
        // catalog 保留上轮数据（正确：数据未变）。全扫描器统一生效。
        // 2026-11-24：用户手动刷新（一次性令牌）不读复用——点刷新必须真重扫。
        boolean bypassReuseCaches = consumeForcedRefresh(
                source == null ? null : source.getSourceKey());
        CachedScanBatch cachedBatch = bypassReuseCaches ? null : reuseCacheGet(source);
        if (cachedBatch != null) {
            log.info("[SCAN-REUSE] hit sourceKey={} resources={} ageSeconds={} ttlSeconds={}",
                    source.getSourceKey(), cachedBatch.batch.getResources().size(),
                    Duration.between(cachedBatch.cachedAt, clock.instant()).getSeconds(),
                    batchReuseTtlSeconds);
            // 2026-09-18 修正：命中路径此前直接 return，漏清 inFlight token——该源
            // 后续所有扫描永久 SOURCE_BUSY（一直被 TTL 死代码掩盖，TTL 生效后即暴露）。
            inFlight.remove(source.getSourceKey(), token);
            return cachedBatch.batch;
        }
        OperationState operation = new OperationState();
        try {
            InfrastructureScanBatch batch = executeScan(
                    source, requested, attemptedAt, token, operation, observer,
                    bypassReuseCaches);
            int resourceCount = batch.getResources().size();
            // 2.0.177：摘要跳过对「陈旧刷新」生效——它们只绕过**批次复用**（必须真读中间件），
            // 不应绕过「目录没变就不重写」。否则每轮 20 个测试源仍在整批 upsert，宿主 PG 持续被打爆。
            //
            // 2026-11-30 生产缺口：**用户手动刷新**必须强制 reconcile。实测：扫描规则修正后
            // （剔除内部 schema/占位符队列），本批资源集合与上轮摘要完全相同 → 走 SKIPPED_UNCHANGED
            // → 既不写新行也不标记旧行失活，脏行永久留在目录里（点刷新等于什么都没发生）。
            // 口径差异：手动刷新是「让目录与这一次真实枚举对齐」，必须跑 missing→失活。
            if (!bypassReuseCaches && skippedByDigest(source, batch)) {
                observer.accept(new InfrastructureScanProgress(
                        "RECONCILE_CATALOG", "SKIPPED_UNCHANGED", resourceCount, resourceCount));
                touchScanSuccessWithoutRewrite(source, batch, attemptedAt);
                cacheBatchReuse(source, batch);
                return batch;
            }
            observer.accept(new InfrastructureScanProgress(
                    "RECONCILE_CATALOG", "RUNNING", 0, resourceCount));
            boolean permitAcquired = acquireReconcilePermit();
            if (!permitAcquired) {
                observer.accept(new InfrastructureScanProgress(
                        "RECONCILE_CATALOG", "INTERRUPTED", resourceCount, resourceCount));
                InfrastructureScanBatch interrupted = InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt);
                // Preserve the historical catalog status transition while keeping the
                // interrupted scan out of success/digest/cache watermarks.
                catalogService.reconcile(source, interrupted);
                return interrupted;
            }
            try {
                catalogService.reconcile(source, batch);
                rememberDigest(source, batch);
            } finally {
                reconcilePermits.release();
            }
            observer.accept(new InfrastructureScanProgress(
                    "RECONCILE_CATALOG", "COMPLETED",
                    resourceCount, resourceCount));
            // Task 11：连接→资源关联计数重算，**刻意放在 reconcile 返回之后**。
            // reconcile 是 @Transactional；挂进去的话一次计数失败会连坐回滚整批资源
            // 落库，把「抽屉少一个数字」放大成「这次扫描白扫」——失效放大方向反了
            // （Task 6 在 facet 上踩过，Task 8b 在统一搜索文档上做过同款判断）。
            // 维护方自身永不上抛；这里再兜一层，是不让本类依赖别人守约。
            refreshResourceCountsQuietly(source);
            cacheBatchReuse(source, batch);
            return batch;
        } catch (RuntimeException exception) {
            // 2026-11-21 波10 R182：文案过 maskCredentialShaped（MySQL 拒绝形态等凭据文本
            // 整值 ***）；堆栈 throwable 参数不动——堆栈本身无凭据，文案才有
            log.error("[SCAN-RECONCILE] failed sourceKey={} type={} msg={}",
                    source == null ? "null" : source.getSourceKey(),
                    exception.getClass().getSimpleName(),
                    InfrastructureSafeText.maskCredentialShaped(exception.getMessage()), exception);
            throw exception;
        } finally {
            reconciliationFinished(source.getSourceKey(), token, operation);
        }
    }

    /** 统一批次复用的缓存 key。 */
    private static String reuseKey(InfrastructureSource source) {
        return source.getSourceKey() + (char) 0 + source.getProductType().name();
    }

    private CachedScanBatch reuseCacheGet(InfrastructureSource source) {
        if (batchReuseTtlSeconds <= 0) {
            return null;
        }
        CachedScanBatch cached = batchReuseCache.getIfPresent(reuseKey(source));
        if (cached == null) {
            return null;
        }
        // 2026-09-18 修正：接入 TTL 判定（原 withinReuseTtl 为死代码，条目一旦入缓存
        // 就永久复用直到重启/256 上限清空，数据停在首轮）。过期条目移除并重扫。
        if (!withinReuseTtl(cached)) {
            batchReuseCache.asMap().remove(reuseKey(source), cached);
            return null;
        }
        return cached;
    }

    private boolean withinReuseTtl(CachedScanBatch cached) {
        long ageSeconds = Duration.between(cached.cachedAt, clock.instant()).getSeconds();
        return ageSeconds <= batchReuseTtlSeconds;
    }

    private void cacheBatchReuse(InfrastructureSource source, InfrastructureScanBatch batch) {
        if (batchReuseTtlSeconds <= 0) {
            return;
        }
        // 2026-09-18 修正：仅缓存 SUCCESS（与本字段注释一致）。失败批次一旦入缓存，
        // 坏源直到重启都不再重试、数据永久陈旧；失败源的重试节奏由 T14 退避在
        // 调度器侧压制，协调器必须放行下一轮真实扫描。
        if (batch.getStatus() != InfrastructureScanStatus.SUCCESS) {
            return;
        }
        String key = reuseKey(source);
        int resourceCount = batch.getResources().size();
        if (batchReuseMaxResources > 0
                && resourceCount > batchReuseMaxResources) {
            log.info("[SCAN-REUSE] skip cache for large batch sourceKey={} resources={} limit={}",
                    source.getSourceKey(), resourceCount, batchReuseMaxResources);
            // 2026-12-07：本轮新批次已取代旧条目（手动刷新穿透时旧条目可能仍在），
            // 不缓存新批次就同时放掉旧的——既释放堆，也避免下一轮复用到更旧的数据。
            batchReuseCache.invalidate(key);
            return;
        }
        if (batchReuseMaxTotalResources > 0 && resourceCount > batchReuseMaxTotalResources) {
            log.info("[SCAN-REUSE] skip cache: batch exceeds total budget sourceKey={} "
                            + "resources={} totalBudget={}",
                    source.getSourceKey(), resourceCount, batchReuseMaxTotalResources);
            batchReuseCache.invalidate(key);
            return;
        }
        synchronized (batchReuseCacheLock) {
            // 2026-12-07：写入前主动清过期（原实现只在同 key 读时惰性移除，过期批次长期滞留）。
            int expired = purgeExpiredBatchReuse();
            batchReuseCache.put(key, new CachedScanBatch(batch, clock.instant()));
            // 条目数（256）与资源总量双预算：超出按 cachedAt 从旧到新淘汰，
            // 取代原「满 256 整体 clear」（clear 会让所有源同时退回全量扫描，形成扫描波）。
            int evicted = InfrastructureScanCacheBudget.evictOldestOverBudget(
                    batchReuseCache.asMap(),
                    cached -> cached.cachedAt,
                    cached -> cached.batch.getResources().size(),
                    BATCH_REUSE_CACHE_MAX,
                    batchReuseMaxTotalResources,
                    key);
            if (expired > 0 || evicted > 0) {
                log.info("[SCAN-REUSE] cache trimmed expired={} evicted={} entries={} "
                                + "cachedResources={} totalBudget={}",
                        expired, evicted, batchReuseCache.estimatedSize(),
                        batchReuseCachedResourceCount(), batchReuseMaxTotalResources);
            }
        }
    }

    /** 2026-12-07：移除所有已过 TTL 的复用批次，返回移除条数。 */
    private int purgeExpiredBatchReuse() {
        if (batchReuseTtlSeconds <= 0 || batchReuseCache.estimatedSize() == 0) {
            return 0;
        }
        return InfrastructureScanCacheBudget.purgeExpired(
                batchReuseCache.asMap(), cached -> !withinReuseTtl(cached));
    }

    /** 2026-12-07：节流版清过期（扫描入口调用，≤1 次/60s，O(条目数≤256)）。 */
    private void sweepExpiredBatchReuseThrottled() {
        if (batchReuseTtlSeconds <= 0 || batchReuseCache.estimatedSize() == 0) {
            return;
        }
        long now = clock.instant().getEpochSecond();
        long last = lastBatchReuseSweepEpochSecond.get();
        if (now - last < BATCH_REUSE_SWEEP_INTERVAL_SECONDS
                || !lastBatchReuseSweepEpochSecond.compareAndSet(last, now)) {
            return;
        }
        int expired = purgeExpiredBatchReuse();
        if (expired > 0) {
            log.info("[SCAN-REUSE] expired entries swept count={} entries={} cachedResources={}",
                    expired, batchReuseCache.estimatedSize(), batchReuseCachedResourceCount());
        }
    }

    /** 复用缓存当前条目数（测试/诊断可见）。 */
    int batchReuseCacheSize() {
        batchReuseCache.cleanUp();
        return (int) batchReuseCache.estimatedSize();
    }

    /** 复用缓存当前持有的资源总数（测试/诊断可见）。 */
    long batchReuseCachedResourceCount() {
        batchReuseCache.cleanUp();
        return InfrastructureScanCacheBudget.totalWeight(
                batchReuseCache.asMap(), cached -> cached.batch.getResources().size());
    }

    /** 该来源当前是否有复用批次（不判 TTL，测试可见）。 */
    boolean hasBatchReuseEntry(InfrastructureSource source) {
        batchReuseCache.cleanUp();
        return batchReuseCache.getIfPresent(reuseKey(source)) != null;
    }

    /** 统一批次复用缓存条目：仅最近一次 SUCCESS 批次（全扫描器统一生效）。 */
    private static final class CachedScanBatch {
        final InfrastructureScanBatch batch;
        final Instant cachedAt;

        CachedScanBatch(InfrastructureScanBatch batch, Instant cachedAt) {
            this.batch = batch;
            this.cachedAt = cachedAt;
        }
    }

    /**
     * 重算本次对账涉及的那一个源的归属资源计数（V14 物化表）。
     *
     * <p>一次扫描就是一个源，所以受影响的 key 集合恒为单元素。</p>
     *
     * <p>未装配（旧 5 参构造）时跳过，行为与历史一致。维护方的契约是永不上抛，
     * 这里的 catch 是<b>不依赖别人守约</b>——计数是抽屉里的一个数字，
     * 没有任何主干读路径依赖它，它绝不该让一次成功的扫描变成失败。</p>
     */
    private void refreshResourceCountsQuietly(InfrastructureSource source) {
        if (resourceCountMaintainer == null || runtime == null || source == null) {
            return;
        }
        try {
            resourceCountMaintainer.refreshQuietly(runtime.origin(),
                    Collections.singletonList(source.getSourceKey()));
        } catch (RuntimeException failure) {
            log.warn("[SCAN-RECONCILE] 连接资源计数重算异常，已降级跳过 sourceKey={} msg={}",
                    source.getSourceKey(), failure.getMessage(), failure);
        }
    }

    public InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        Instant attemptedAt = clock.instant();
        InfrastructureCatalogErrorCode inputError = validateVerification(source, target, scope);
        if (inputError != null) {
            return verificationFailure(source, target, inputError, attemptedAt);
        }
        if (!supportsExactRoute(source, target)) {
            return verificationFailure(source, target,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, attemptedAt);
        }
        return executeVerification(source, target, scope, attemptedAt);
    }

    /**
     * 目录内容摘要未变 → 跳过 reconcile（只更新扫描状态）。仅对「有资源且 SUCCESS/PARTIAL」
     * 的批次生效：空批次可能是源故障，必须走 reconcile 让失活标记落地。
     */
    private boolean skippedByDigest(InfrastructureSource source, InfrastructureScanBatch batch) {
        if (scanStateMapper == null || source == null || source.getSourceKey() == null
                || batch == null || batch.getResources() == null
                || batch.getResources().isEmpty()) {
            return false;
        }
        if (batch.getStatus() != InfrastructureScanStatus.SUCCESS
                && batch.getStatus() != InfrastructureScanStatus.PARTIAL) {
            return false;
        }
        String digest = digestOf(batch.getResources());
        String previous = previousDigest(source);
        return previous != null && previous.equals(digest);
    }

    /** 稳定摘要：资源类型/名/逻辑名/分片形态/父路径/结构签名/安全属性（键排序）。 */
    static String digestOf(java.util.List<ScannedInfrastructureResource> resources) {
        StringBuilder builder = new StringBuilder(resources.size() * 96);
        for (ScannedInfrastructureResource resource : resources) {
            if (resource == null) {
                continue;
            }
            builder.append(resource.getResourceType()).append('|')
                    .append(resource.getResourceName()).append('|')
                    .append(resource.getLogicalResourceName()).append('|')
                    .append(resource.getShardPattern()).append('|')
                    .append(resource.getParentPath()).append('|')
                    .append(resource.getStructureFingerprint()).append('|')
                    .append(resource.getSafeAttributes() == null ? "{}"
                            : new java.util.TreeMap<String, String>(
                                    resource.getSafeAttributes()).toString())
                    .append((char) 10);
        }
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(builder.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(String.format("%02x", value));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            return Integer.toHexString(builder.toString().hashCode());
        }
    }

    /**
     * 摘要来源：内存命中 → 已标记加载 → 都没有则从 scan_state 回填（2.0.180 持久化，
     * 重启后首轮即可跳过未变目录——此前重启必然整批重写 4 万行）。
     */
    private String previousDigest(InfrastructureSource source) {
        String key = digestKey(source);
        String cached = reconcileDigests.get(key);
        if (cached != null || digestLoaded.contains(key) || scanStateMapper == null) {
            return cached;
        }
        try {
            java.util.List<io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState> states =
                    scanStateMapper.selectBySourceKeys(
                            runtime == null ? InfrastructureCatalogOrigin.REAL : runtime.origin(),
                            java.util.Collections.singletonList(source.getSourceKey()));
            if (states != null) {
                for (io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState state : states) {
                    if (state != null && state.getReconcileDigest() != null
                            && !state.getReconcileDigest().trim().isEmpty()) {
                        reconcileDigests.put(key, state.getReconcileDigest());
                        break;
                    }
                }
            }
        } catch (RuntimeException failure) {
            // 不标记 loaded：负载期这次点查超时，下一轮扫描再试——标记了就会「一次失败、整进程放弃」。
            log.warn("[SCAN-UNCHANGED] digest load failed sourceKey={} type={} msg={}",
                    source.getSourceKey(), failure.getClass().getSimpleName(),
                    InfrastructureSafeText.maskCredentialShaped(failure.getMessage()));
            return null;
        }
        digestLoaded.add(key);
        return reconcileDigests.get(key);
    }

    /** reconcile 成功落库后才记录摘要——失败时不能记，否则下一轮会误跳过重写。 */
    private void rememberDigest(InfrastructureSource source, InfrastructureScanBatch batch) {
        if (scanStateMapper == null || source == null || batch == null
                || batch.getResources() == null || batch.getResources().isEmpty()) {
            return;
        }
        String digest = digestOf(batch.getResources());
        String key = digestKey(source);
        reconcileDigests.put(key, digest);
        digestLoaded.add(key);
        try {
            scanStateMapper.updateReconcileDigest(
                    runtime == null ? InfrastructureCatalogOrigin.REAL : runtime.origin(),
                    source.getSourceKey(), digest);
        } catch (RuntimeException failure) {
            // 摘要持久化失败只影响「下次重启首轮」的优化，不影响本轮正确性。
            log.warn("[SCAN-UNCHANGED] digest persist failed sourceKey={} msg={}",
                    source.getSourceKey(), InfrastructureSafeText.maskCredentialShaped(
                            failure.getMessage()));
        }
    }

    private static String digestKey(InfrastructureSource source) {
        return source.getSourceKey() + (char) 0 + source.getProductType();
    }

    /** 跳过整批重写时只推进扫描状态（成功时间/耗时/资源数/清零退避）。 */
    private void touchScanSuccessWithoutRewrite(
            InfrastructureSource source, InfrastructureScanBatch batch, Instant attemptedAt) {
        try {
            java.time.LocalDateTime time = java.time.LocalDateTime.ofInstant(
                    attemptedAt, java.time.ZoneOffset.UTC);
            io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState state =
                    new io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState();
            state.setCatalogOrigin(runtime == null
                    ? InfrastructureCatalogOrigin.REAL : runtime.origin());
            state.setSourceKey(source.getSourceKey());
            state.setStatus(batch.getStatus());
            state.setErrorCode(batch.getErrorCode());
            state.setErrorSummary(null);
            state.setLastAttemptAt(time);
            state.setLastSuccessAt(batch.getStatus() == InfrastructureScanStatus.SUCCESS
                    ? time : null);
            state.setDurationMillis(batch.getDurationMillis());
            state.setResourceCount(batch.getResources().size());
            state.setConsecutiveFailures(0);
            state.setNextAttemptAfter(null);
            state.setReconcileDigest(digestOf(batch.getResources()));
            state.setCreateTime(time);
            state.setUpdateTime(time);
            scanStateMapper.upsert(state);
            log.info("[SCAN-UNCHANGED] skip reconcile sourceKey={} resources={} status={}",
                    source.getSourceKey(), batch.getResources().size(), batch.getStatus());
        } catch (RuntimeException failure) {
            // 轻量状态更新失败不应该把本轮扫描判红；下一轮会重试（摘要已缓存，仍会跳过重写）。
            log.warn("[SCAN-UNCHANGED] state touch failed sourceKey={} msg={}",
                    source.getSourceKey(), InfrastructureSafeText.maskCredentialShaped(
                            failure.getMessage()));
        }
    }

    /**
     * 等待对账闸门时严格响应中断。{@link Semaphore#acquire()} 会清除中断标记，
     * 因此失败路径必须立即恢复标记并让调用方清理 in-flight token，不能继续自旋。
     */
    private boolean acquireReconcilePermit() {
        try {
            reconcilePermits.acquire();
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setScanStateMapper(
            io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper) {
        this.scanStateMapper = scanStateMapper;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private InfrastructureScanBatch executeScan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requested,
            Instant attemptedAt,
            Object token,
            OperationState operation,
            Consumer<InfrastructureScanProgress> progressObserver,
            boolean bypassReuseCaches) {
        Future<InfrastructureScanBatch> future;
        try {
            future = executor.submit(() -> {
                try {
                    if (!operation.begin()) {
                        // 2026-11-26 §6.20：begin=false 只表示「该操作已被取消（未真正执行）
                        // 或状态已流转」——记 SOURCE_TIMEOUT 会把「未尝试」伪装成中间件超时
                        // （生产实测 4,130 次伪超时且 duration=0）。如实记 SOURCE_BUSY。
                        return InfrastructureScanBatch.failed(
                                InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
                    }
                    InfrastructureResourceScanner scanner =
                            scannerRegistry.require(source.getProductType());
                    Set<InfrastructureResourceType> effective =
                            intersectSupported(scanner, source.getProductType(), requested);
                    if (effective.isEmpty()) {
                        // 请求的类型全部超出 scanner 能力（如只问 MySQL 要 SCHEMA）——
                        // 真正的非法请求，快速失败，不调用 scanner。
                        return InfrastructureScanBatch.failed(
                                InfrastructureCatalogErrorCode.INVALID_REQUEST, attemptedAt);
                    }
                    return scanner.scan(source, effective, progressObserver,
                            bypassReuseCaches);
                } finally {
                    workerFinished(source.getSourceKey(), token, operation);
                }
            });
        } catch (RejectedExecutionException exception) {
            workerFinished(source.getSourceKey(), token, operation);
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        }
        long startedNanos = System.nanoTime();
        try {
            InfrastructureScanBatch result = future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return result == null
                    ? InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt)
                    : result;
        } catch (TimeoutException exception) {
            // 缺陷 A 收窄：超时点先读状态再取消——任务从未 begin（QUEUED 全程）说明它
            // 在有界池队列里排完了整个超时窗口，是「系统繁忙」SOURCE_BUSY；已开始执行
            // 的超时才是扫描/源端超时 SOURCE_TIMEOUT。
            InfrastructureCatalogErrorCode timeoutCode = timeoutErrorCode(operation);
            cancelScan(future, operation, source.getSourceKey(), token);
            return InfrastructureScanBatch.failed(timeoutCode, attemptedAt,
                    elapsedMillis(startedNanos));
        } catch (InterruptedException exception) {
            cancelScan(future, operation, source.getSourceKey(), token);
            Thread.currentThread().interrupt();
            return InfrastructureScanBatch.failed(
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt,
                    elapsedMillis(startedNanos));
        } catch (CancellationException exception) {
            InfrastructureCatalogErrorCode timeoutCode = timeoutErrorCode(operation);
            cancelScan(future, operation, source.getSourceKey(), token);
            return InfrastructureScanBatch.failed(timeoutCode, attemptedAt,
                    elapsedMillis(startedNanos));
        } catch (ExecutionException exception) {
            return InfrastructureScanBatch.failed(errorCode(exception.getCause()), attemptedAt);
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static InfrastructureCatalogErrorCode timeoutErrorCode(OperationState operation) {
        return operation.neverStarted()
                ? InfrastructureCatalogErrorCode.SOURCE_BUSY
                : InfrastructureCatalogErrorCode.SOURCE_TIMEOUT;
    }

    /**
     * 请求类型集与 scanner 声明能力集求交集（缺陷 G 修复）。scheduler/手动刷新对全部数据库
     * 产品发「最大请求」（含 SCHEMA），而 MySQL 系 scanner 不含 SCHEMA——不在此处收口，
     * scanner 契约校验会抛 INVALID_REQUEST 且 scan() 上半段无 catch，整轮静默零收录。
     * scanner 未声明能力（返回 null）时原样透传，由 scan() 自身契约校验兜底。
     */
    private static Set<InfrastructureResourceType> intersectSupported(
            InfrastructureResourceScanner scanner,
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> requested) {
        Set<InfrastructureResourceType> supported = scanner.supportedResourceTypes(productType);
        if (supported == null) {
            return requested;
        }
        Set<InfrastructureResourceType> effective = EnumSet.noneOf(InfrastructureResourceType.class);
        for (InfrastructureResourceType type : requested) {
            if (type != null && supported.contains(type)) {
                effective.add(type);
            }
        }
        return effective;
    }

    private InfrastructureVerificationResult executeVerification(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope,
            Instant attemptedAt) {
        Object token = new Object();
        if (inFlight.putIfAbsent(source.getSourceKey(), token) != null) {
            return verificationFailure(source, target,
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        }
        OperationState operation = new OperationState();
        Future<InfrastructureVerificationResult> future;
        try {
            future = executor.submit(() -> {
                if (!operation.begin()) {
                    // 同扫描路径判例：未执行不得记超时（§6.20）。
                    return verificationFailure(source, target,
                            InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
                }
                try {
                    InfrastructureResourceScanner scanner =
                            scannerRegistry.require(source.getProductType());
                    return scanner.verify(source, target, scope);
                } finally {
                    inFlight.remove(source.getSourceKey(), token);
                }
            });
        } catch (RejectedExecutionException exception) {
            inFlight.remove(source.getSourceKey(), token);
            return verificationFailure(source, target,
                    InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        }
        try {
            InfrastructureVerificationResult result =
                    future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return result == null
                    ? verificationFailure(source, target,
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt)
                    : result;
        } catch (TimeoutException exception) {
            InfrastructureCatalogErrorCode timeoutCode = timeoutErrorCode(operation);
            cancelVerification(future, operation, source.getSourceKey(), token);
            return verificationFailure(source, target, timeoutCode, attemptedAt);
        } catch (InterruptedException exception) {
            cancelVerification(future, operation, source.getSourceKey(), token);
            Thread.currentThread().interrupt();
            return verificationFailure(source, target,
                    InfrastructureCatalogErrorCode.INTERNAL_ERROR, attemptedAt);
        } catch (CancellationException exception) {
            InfrastructureCatalogErrorCode timeoutCode = timeoutErrorCode(operation);
            cancelVerification(future, operation, source.getSourceKey(), token);
            return verificationFailure(source, target, timeoutCode, attemptedAt);
        } catch (ExecutionException exception) {
            return verificationFailure(source, target,
                    errorCode(exception.getCause()), attemptedAt);
        }
    }

    private void cancelScan(
            Future<?> future,
            OperationState operation,
            String sourceKey,
            Object token) {
        boolean cancelledBeforeStart = operation.cancelBeforeStart();
        future.cancel(true);
        if (cancelledBeforeStart) {
            workerFinished(sourceKey, token, operation);
        }
    }

    private void cancelVerification(
            Future<?> future,
            OperationState operation,
            String sourceKey,
            Object token) {
        boolean cancelledBeforeStart = operation.cancelBeforeStart();
        future.cancel(true);
        if (cancelledBeforeStart) {
            inFlight.remove(sourceKey, token);
        }
    }

    private void workerFinished(
            String sourceKey,
            Object token,
            OperationState operation) {
        if (operation.markWorkerFinished()) {
            inFlight.remove(sourceKey, token);
        }
    }

    private void reconciliationFinished(
            String sourceKey,
            Object token,
            OperationState operation) {
        if (operation.markReconciliationFinished()) {
            inFlight.remove(sourceKey, token);
        }
    }

    private InfrastructureVerificationResult verificationFailure(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt) {
        return InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FAILED)
                .sourceKey(source == null ? null : source.getSourceKey())
                .resourceKey(target == null ? null : target.getResourceKey())
                .errorCode(errorCode)
                .attemptedAt(attemptedAt)
                .durationMillis(elapsed(attemptedAt))
                .build();
    }

    private long elapsed(Instant attemptedAt) {
        try {
            return Math.max(0L, Duration.between(attemptedAt, clock.instant()).toMillis());
        } catch (DateTimeException | ArithmeticException exception) {
            return 0L;
        }
    }

    private static InfrastructureCatalogErrorCode validateSource(InfrastructureSource source) {
        if (source == null || blank(source.getSourceKey()) || source.getProductType() == null
                || source.getProviderType() == null) {
            return InfrastructureCatalogErrorCode.INVALID_REQUEST;
        }
        return null;
    }

    private static InfrastructureCatalogErrorCode validateVerification(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        InfrastructureCatalogErrorCode sourceError = validateSource(source);
        if (sourceError != null) {
            return sourceError;
        }
        if (target == null || target.getProductType() == null
                || target.getProductType() != source.getProductType()
                || target.getResourceType() == null || blank(target.getResourceName())
                || scope == null) {
            return InfrastructureCatalogErrorCode.INVALID_REQUEST;
        }
        return null;
    }

    private static Set<InfrastructureResourceType> immutableRequested(
            Set<InfrastructureResourceType> requested) {
        if (requested == null || requested.isEmpty() || requested.contains(null)) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(requested));
    }

    private static boolean supportsExactRoute(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        InfrastructureProductType product = source.getProductType();
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            if (product == InfrastructureProductType.RDS
                    || product == InfrastructureProductType.POLARDB
                    || product == InfrastructureProductType.ELASTICSEARCH
                    || product == InfrastructureProductType.REDIS) {
                return target.getResourceType() == InfrastructureResourceType.INSTANCE;
            }
            return product == InfrastructureProductType.KAFKA
                    || product == InfrastructureProductType.ROCKETMQ;
        }
        return source.getProviderType() == InfrastructureProviderType.NACOS
                && (product == InfrastructureProductType.MYSQL
                || product == InfrastructureProductType.POSTGRESQL
                || product == InfrastructureProductType.POLARDB_MYSQL
                || product == InfrastructureProductType.POLARDB_POSTGRESQL
                // 2026-11-29：OSS 只有 INSTANCE（桶），与 REDIS 同形态
                || product == InfrastructureProductType.OSS);
    }

    private static InfrastructureCatalogErrorCode errorCode(Throwable throwable) {
        if (throwable instanceof InfrastructureCatalogException) {
            InfrastructureCatalogErrorCode errorCode =
                    ((InfrastructureCatalogException) throwable).getErrorCode();
            return errorCode == null
                    ? InfrastructureCatalogErrorCode.INTERNAL_ERROR : errorCode;
        }
        return InfrastructureCatalogErrorCode.INTERNAL_ERROR;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static int workerCount(InfrastructureModuleProperties properties) {
        if (properties == null || properties.getResourceCatalog() == null) {
            throw new IllegalArgumentException("Infrastructure properties are required");
        }
        return Math.max(1, properties.getResourceCatalog().getMaxConcurrentSources());
    }

    /**
     * 批次复用 TTL：scan-batch-reuse-ttl-seconds &gt; 0 时以它为准（新鲜度上界开关），
     * 否则沿用 scan-structure-skip-ttl-seconds（历史行为）。
     */
    private static long effectiveBatchReuseTtlSeconds(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        return catalog.getScanBatchReuseTtlSeconds() > 0
                ? catalog.getScanBatchReuseTtlSeconds()
                : catalog.getScanStructureSkipTtlSeconds();
    }

    private static int reconcileConcurrency(InfrastructureModuleProperties properties) {
        return properties.getResourceCatalog() == null
                ? 2 : Math.max(1, properties.getResourceCatalog().getScanMaxConcurrentReconciles());
    }

    private static long timeoutMillis(InfrastructureModuleProperties properties) {
        if (properties == null || properties.getResourceCatalog() == null) {
            throw new IllegalArgumentException("Infrastructure properties are required");
        }
        return TimeUnit.SECONDS.toMillis(Math.max(
                1, properties.getResourceCatalog().getScanTimeoutSeconds()));
    }

    private static ThreadPoolExecutor createExecutor(int workers) {
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(workers), new ScanThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    private static final class ScanThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable,
                    "infrastructure-scan-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    private static final class OperationState {
        private static final int QUEUED = 0;
        private static final int RUNNING = 1;
        private static final int CANCELLED_BEFORE_START = 2;

        private final AtomicInteger state = new AtomicInteger(QUEUED);
        private boolean workerFinished;
        private boolean reconciliationFinished;

        private boolean begin() {
            return state.compareAndSet(QUEUED, RUNNING);
        }

        private boolean cancelBeforeStart() {
            return state.compareAndSet(QUEUED, CANCELLED_BEFORE_START);
        }

        private boolean neverStarted() {
            return state.get() == QUEUED;
        }

        private synchronized boolean markWorkerFinished() {
            if (workerFinished) {
                return false;
            }
            workerFinished = true;
            return reconciliationFinished;
        }

        private synchronized boolean markReconciliationFinished() {
            if (reconciliationFinished) {
                return false;
            }
            reconciliationFinished = true;
            return workerFinished;
        }
    }
}

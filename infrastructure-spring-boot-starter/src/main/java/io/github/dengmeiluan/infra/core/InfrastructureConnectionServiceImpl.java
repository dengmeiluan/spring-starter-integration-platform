package io.github.dengmeiluan.infra.core;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.SearchQueryRouter;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.DiscoveryKey;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.parser.ConnectionDisplayName;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO.ConnectionFacets;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

@Service
public class InfrastructureConnectionServiceImpl implements InfrastructureConnectionService, InfrastructureAutomationSecretAccess {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionServiceImpl.class);

    private static final String CONNECTION_EXPIRED = "连接不存在或已过期";
    private static final String SNAPSHOT_PUBLISH_FAILED = "基础设施快照发布失败";
    private static final String PARSE_WARNING = "部分连接配置需要处理";
    private static final String UNSUPPORTED_WARNING = "该基础设施类型尚未适配";
    private static final String METADATA_ONLY_WARNING = "已识别，平台未开放凭据解析";
    private static final String DISCOVERY_FAILURE = "基础设施发现结果异常";
    private static final String INVALID_TTL = "基础设施有效期配置无效";
    private static final List<String> CATEGORIES = Collections.unmodifiableList(Arrays.asList(
            "DATABASE", "CACHE", "SEARCH", "MESSAGE_QUEUE",
            "OBJECT_STORAGE", "DATA_PIPELINE", "INTEGRATION", "COORDINATION", "UNKNOWN"));
    private static final List<String> PRODUCT_TYPES = Collections.unmodifiableList(Arrays.asList(
            "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
            "REDIS", "ELASTICSEARCH", "KAFKA", "ROCKETMQ", "RABBITMQ",
            "ORACLE", "SQLSERVER", "MILVUS", "OSS", "CANAL", "KETTLEPACK",
            "DINGTALK", "UNKNOWN"));
    private static final Set<String> RESOLVABLE_PRODUCTS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                    "REDIS", "ELASTICSEARCH", "KAFKA", "ROCKETMQ", "RABBITMQ",
                    "ORACLE", "SQLSERVER", "MILVUS", "OSS", "CANAL",
                    "KETTLEPACK", "DINGTALK")));
    private static final DateTimeFormatter SNAPSHOT_TIME = DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);

    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureConnectionSnapshotCache cache;
    private final InfrastructureModuleProperties properties;
    /**
     * 系统自动化凭据通道开关(连接中心自动同步批):双占位符兼容两种键形态——
     * 规范键 infrastructure.credential-automation.enabled 优先,回落 .env 字面键
     * QUOTEHUB_INFRA_CREDENTIAL_AUTOMATION_ENABLED(spring.config.import 的
     * .env 字面大写键不参与松弛绑定,须显式占位符引用)。
     */
    @org.springframework.beans.factory.annotation.Value(
            "${infrastructure.credential-automation.enabled:"
            + "${QUOTEHUB_INFRA_CREDENTIAL_AUTOMATION_ENABLED:false}}")
    private boolean credentialAutomationEnabled;
    private final InfrastructureConnectionPolicy policy;
    private final Clock clock;
    private final InfrastructureSecretAccessPolicy secretAccessPolicy;
    private final InfrastructureSourceMetadataEnricher sourceMetadataEnricher;
    private final InfrastructureConnectionCapabilityClassifier capabilityClassifier;
    private final InfrastructureVerificationAuditService verificationAuditService;
    private final InfrastructureConnectionSnapshotStore snapshotStore;
    private final InfrastructurePermissionProofService permissionProofService;
    private final InfrastructureConnectionAuditService connectionAuditService;
    private final InfrastructureSecurityContext securityContext;
    /**
     * 连接检索投影 mapper（Task 8 服务端分页新契约）：list/refresh 的 records/total/facets
     * 唯一来源（infra_connection_search_doc，发布事务内由快照 store 维护）。
     */
    private final InfrastructureConnectionSearchDocMapper connDocMapper;
    /** detail_json（= record_json 原样）→ InfrastructureConnectionVO 唯一反序列化边界。 */
    private final InfrastructureConnectionSnapshotCodec codec;
    /**
     * 归属资源计数读侧（Task 11，V14 物化表）：本页连接<b>一次</b>批量取数，
     * 结果贴进 records 的 resourceCount——抽屉打开时不再发第二个请求。
     * <p>可为 null（便捷构造器场景）：拿不到计数只是抽屉里少一个数字，
     * 与 connDocMapper/codec 的 require* 硬失败不同，此处静默留空即可。</p>
     */
    private final InfrastructureConnectionResourceCountService resourceCountService;
    private InfraSecurityAuditService securityAuditService;
    private final AtomicLong snapshotSequence = new AtomicLong();
    private final ConcurrentHashMap<DiscoveryKey, LockRef> keyLocks = new ConcurrentHashMap<>();

    @Autowired
    public InfrastructureConnectionServiceImpl(InfrastructureConnectionResolver resolver,
                                               InfrastructureConnectionSnapshotCache cache,
                                               InfrastructureModuleProperties properties,
                                               InfrastructureConnectionPolicy policy,
                                               Clock clock,
                                               InfrastructureSourceMetadataEnricher sourceMetadataEnricher,
                                               InfrastructureConnectionCapabilityClassifier capabilityClassifier,
                                               InfrastructureVerificationAuditService verificationAuditService,
                                               InfrastructureConnectionSnapshotStore snapshotStore,
                                               InfrastructurePermissionProofService permissionProofService,
                                               InfrastructureConnectionAuditService connectionAuditService,
                                               InfrastructureSecurityContext securityContext,
                                               InfrastructureConnectionSearchDocMapper connDocMapper,
                                               InfrastructureConnectionSnapshotCodec codec,
                                               InfrastructureConnectionResourceCountService resourceCountService) {
        this.resolver = resolver;
        this.cache = cache;
        this.properties = properties;
        this.policy = policy;
        this.clock = clock;
        this.secretAccessPolicy = new InfrastructureSecretAccessPolicy(policy);
        this.sourceMetadataEnricher = sourceMetadataEnricher;
        this.capabilityClassifier = capabilityClassifier;
        this.verificationAuditService = verificationAuditService;
        this.snapshotStore = snapshotStore;
        this.permissionProofService = permissionProofService;
        this.connectionAuditService = connectionAuditService;
        this.securityContext = securityContext;
        this.connDocMapper = connDocMapper;
        this.codec = codec;
        this.resourceCountService = resourceCountService;
    }

    public InfrastructureConnectionServiceImpl(InfrastructureConnectionResolver resolver,
                                               InfrastructureConnectionSnapshotCache cache,
                                               InfrastructureModuleProperties properties,
                                               InfrastructureConnectionPolicy policy,
                                               Clock clock,
                                               InfrastructureSourceMetadataEnricher sourceMetadataEnricher,
                                               InfrastructureConnectionCapabilityClassifier capabilityClassifier,
                                               InfrastructureVerificationAuditService verificationAuditService,
                                               InfrastructureConnectionSnapshotStore snapshotStore,
                                               InfrastructurePermissionProofService permissionProofService) {
        // 便捷构造器无投影依赖（connDocMapper/codec=null）：list/refresh 由
        // requireConnDocMapper/requireCodec 运行期守卫显式拒绝，其余能力不受影响。
        // 末位 resourceCountService=null：无计数不是拒绝的理由，装配层静默留空。
        this(resolver, cache, properties, policy, clock, sourceMetadataEnricher,
                capabilityClassifier, verificationAuditService, snapshotStore,
                permissionProofService, null, null, null, null, null);
    }

    public InfrastructureConnectionServiceImpl(InfrastructureConnectionResolver resolver,
                                               InfrastructureConnectionSnapshotCache cache,
                                               InfrastructureModuleProperties properties,
                                               InfrastructureConnectionPolicy policy,
                                               Clock clock,
                                               InfrastructureSourceMetadataEnricher sourceMetadataEnricher,
                                               InfrastructureConnectionCapabilityClassifier capabilityClassifier,
                                               InfrastructureVerificationAuditService verificationAuditService,
                                               InfrastructureConnectionSnapshotStore snapshotStore) {
        this(resolver, cache, properties, policy, clock, sourceMetadataEnricher,
                capabilityClassifier, verificationAuditService, snapshotStore, null);
    }

    public InfrastructureConnectionServiceImpl(InfrastructureConnectionResolver resolver,
                                               InfrastructureConnectionSnapshotCache cache,
                                               InfrastructureModuleProperties properties,
                                               InfrastructureConnectionPolicy policy,
                                               Clock clock,
                                               InfrastructureSourceMetadataEnricher sourceMetadataEnricher,
                                               InfrastructureConnectionCapabilityClassifier capabilityClassifier,
                                               InfrastructureVerificationAuditService verificationAuditService) {
        this(resolver, cache, properties, policy, clock, sourceMetadataEnricher,
                capabilityClassifier, verificationAuditService,
                InfrastructureConnectionSnapshotStore.noOp());
    }

    public InfrastructureConnectionServiceImpl(InfrastructureConnectionResolver resolver,
                                               InfrastructureConnectionSnapshotCache cache,
                                               InfrastructureModuleProperties properties,
                                               InfrastructureConnectionPolicy policy,
                                               Clock clock,
                                               InfrastructureSourceMetadataEnricher sourceMetadataEnricher,
                                               InfrastructureConnectionCapabilityClassifier capabilityClassifier) {
        this(resolver, cache, properties, policy, clock, sourceMetadataEnricher,
                capabilityClassifier, null);
    }

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    /**
     * list/refresh 依赖投影检索（connDocMapper 不可空），便捷构造器无投影场景
     * 由此显式拒绝——编译期不可表达，运行期尽早失败优于静默 NPE。
     */
    private InfrastructureConnectionSearchDocMapper requireConnDocMapper() {
        if (connDocMapper == null) {
            throw new IllegalStateException(
                    "Connection search projection mapper is required for list/refresh");
        }
        return connDocMapper;
    }

    /**
     * toConnectionVO 依赖 codec（detail_json 反序列化），与 connDocMapper 同源注入。
     */
    private InfrastructureConnectionSnapshotCodec requireCodec() {
        if (codec == null) {
            throw new IllegalStateException(
                    "Connection snapshot codec is required for list/refresh");
        }
        return codec;
    }

    /**
     * Task 8 服务端分页新契约（2.0.0，破坏性）：records/total/facets 一律读连接检索投影
     * {@code infra_connection_search_doc}（一条 SQL 检索+筛选+排序+分页 + 五维 GROUP BY），
     * 不再全量加载快照后内存过滤。快照元信息（版本/来源状态/警告/options/缓存过期）
     * 仍走缓存协调装载——fullSnapshot 仅取 meta 字段，records 丢弃（288 行量级浪费可接受，
     * meta-only 装载路径留 follow-up 优化）。
     */
    @Override
    public InfrastructureConnectionListVO list(InfrastructureConnectionQuery query) {
        policy.requireEnabled();
        InfrastructureConnectionQuery effectiveQuery =
                InfrastructureConnectionQueryNormalizer.normalize(query);
        InfrastructureConnectionQuery snapshotQuery = new InfrastructureConnectionQuery();
        DiscoveryKey key = key(snapshotQuery);
        long cacheSeconds = cacheSeconds();
        // 投影读取与快照装载同 key 原子（coordinated 锁内）：旧 flight 的响应代际在锁内
        // 完成投影读取，不被后续 refresh 的整 origin 投影重写清除——旧 flight 响应语义
        // 与旧 project 一致（返回装载代际视图）。锁内投影点查开销（<10ms 量级）由
        // Task 16 P95 探针取证。
        return coordinatedRead(key,
                () -> {
                    SnapshotLoad load = loadSnapshot(snapshotQuery, key, cacheSeconds);
                    if (canServeFromMemory(effectiveQuery)
                            && (load.degraded
                                || storeCircuitOpen())) {
                        return memoryPage(load.view, effectiveQuery);
                    }
                    try {
                        return pageFromProjection(load.view, effectiveQuery, key);
                    } catch (RuntimeException projectionFailure) {
                        InfrastructureConnectionListVO fallback =
                                memoryFallback(load.view, effectiveQuery, projectionFailure);
                        if (fallback == null) {
                            throw projectionFailure;
                        }
                        return fallback;
                    }
                },
                () -> {
                    // 锁等待超时（刷新发布持有 coordinated 锁期间）：不排队，直接按
                    // 最近一次快照内存分页应答；服务日志实测 MCP 线程在此锁上等 2.5s。
                    InfrastructureConnectionListVO cached = lockFreeSnapshotView(key);
                    if (cached == null || !canServeFromMemory(effectiveQuery)) {
                        return null;
                    }
                    log.warn("CONN_READ_LOCK_TIMEOUT_FALLBACK version={}",
                            cached.getSnapshotVersion());
                    return memoryPage(cached, effectiveQuery);
                });
    }

    /** 读路径的锁等待上限：超过即走降级视图，不排在刷新发布后面。 */
    private static final long READ_LOCK_WAIT_MILLIS = 800L;
    /**
     * 2.0.214：degraded 无法忠实兜底时的二次排队上限。此前是无界 lock()——
     * 持锁线程卡在悬挂存储里（断连期 GET 不返回）时，所有读线程永久 park
     * （16:5x 生产 jstack 实证：多个 http-nio-exec 同锁排队，list &gt;40s 挂死）。
     * 超时即抛 DATA_STORE（快速失败、可重试），绝不把请求挂死。
     */
    private static final long READ_LOCK_REQUEUE_MILLIS = 1_200L;

    /**
     * 读路径协调执行（2026-11-26）：与 {@link #coordinated} 不同，最多等
     * {@link #READ_LOCK_WAIT_MILLIS}；拿不到锁先尝试 {@code degraded} 应答，
     * degraded 返回 null（例如没有可用快照或筛选无法忠实兜底）才退回阻塞等待——
     * 宁可变慢也不能拿不忠实的结果冒充。
     */
    private <T> T coordinatedRead(DiscoveryKey key, Supplier<T> action, Supplier<T> degraded) {
        LockRef ref = acquireRef(key);
        boolean locked = false;
        try {
            locked = ref.lock.tryLock(READ_LOCK_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (!locked) {
            // 2026-11-26 生产缺陷修复：抢锁超时的线程并未持有锁，unlock 会抛
            // IllegalMonitorStateException，把降级路径变成 INTERNAL_ERROR。
            // 这里只归还引用计数；degraded 兜不住才重新排队（重新 acquire 拿到的
            // 一定是当前在册的 LockRef，与移除竞态不相交）。
            dropRef(key, ref);
            T fallback = degraded.get();
            if (fallback != null) {
                return fallback;
            }
            ref = acquireRef(key);
            boolean requeued = false;
            try {
                requeued = ref.lock.tryLock(READ_LOCK_REQUEUE_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (!requeued) {
                dropRef(key, ref);
                throw new io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException(
                        io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE);
            }
        }
        try {
            return action.get();
        } finally {
            releaseRef(key, ref);
        }
    }

    /** 无锁读取最近快照：L1 有效优先，否则用跨 TTL 的最后成功发布副本。 */
    private InfrastructureConnectionListVO lockFreeSnapshotView(DiscoveryKey key) {
        java.util.Optional<CachedSnapshot> fresh = cache.get(key, clock.instant());
        if (fresh.isPresent()) {
            InfrastructureConnectionListVO view = cachedView(fresh.get().getList());
            List<String> warnings = new ArrayList<>(view.getWarnings());
            appendWarningOnce(warnings, PROJECTION_FALLBACK_WARNING);
            return new InfrastructureConnectionListVO(
                    view.getRecords(), view.getOptions(), warnings,
                    view.getCacheExpiresAt(), true, view.getSnapshotVersion(),
                    view.getLastAttemptAt(), view.getLastSuccessfulRefreshAt(),
                    view.getSourceStatuses(), view.getTotal(),
                    view.getFacets(), view.getScopeSummary());
        }
        return staleViewOrNull(key);
    }

    private LockRef acquireRef(DiscoveryKey key) {
        return keyLocks.compute(key, (ignored, existing) -> {
            LockRef current = existing == null ? new LockRef() : existing;
            current.references.incrementAndGet();
            return current;
        });
    }

    /** 仅持锁线程可调用（unlock + 归还引用）。未持锁的路径用 {@link #dropRef}。 */
    private void releaseRef(DiscoveryKey key, LockRef ref) {
        try {
            ref.lock.unlock();
        } finally {
            dropRef(key, ref);
        }
    }

    /** 归还引用（不碰锁）：抢锁失败 / 未获取到锁的线程只能走这里。 */
    private void dropRef(DiscoveryKey key, LockRef ref) {
        keyLocks.compute(key, (ignored, current) -> {
            int remaining = ref.references.decrementAndGet();
            return current == ref && remaining == 0 ? null : current;
        });
    }

    /**
     * 存储故障短熔断窗口：命中一次数据访问故障后，窗口期内直接用兜底快照应答，
     * 不再让每个请求都去撞一次 discovery/投影读（停摆时单次 ≥2s，连续撞=每页都超 2s，
     * 还会把更多扫描压到已经停摆的库上）。窗口过后恢复真实读取，成功即自然退出。
     */
    private static final Duration STORE_OUTAGE_COOLDOWN = Duration.ofSeconds(10);
    private static final ExecutorService DISCOVERY_EXECUTOR =
            Executors.newThreadPerTaskExecutor(
                    Thread.ofVirtual().name("infra-connection-discovery-", 0).factory());
    private static final ExecutorService SNAPSHOT_LOADER =
            Executors.newThreadPerTaskExecutor(
                    Thread.ofVirtual().name("infra-snapshot-load-", 0).factory());
    private static final ExecutorService PROJECTION_READ_EXECUTOR =
            new ThreadPoolExecutor(7, 7, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(32),
                    Thread.ofVirtual().name("infra-connection-projection-", 0).factory(),
                    new ThreadPoolExecutor.AbortPolicy());
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            DISCOVERY_EXECUTOR.shutdown();
            SNAPSHOT_LOADER.shutdown();
            PROJECTION_READ_EXECUTOR.shutdown();
        }, "infra-connection-executors-shutdown"));
    }

    private static final class ProjectionPage {
        private final long total;
        private final List<InfrastructureConnectionSearchDoc> rows;

        private ProjectionPage(long total, List<InfrastructureConnectionSearchDoc> rows) {
            this.total = total;
            this.rows = rows;
        }
    }

    private static ProjectionPage projectionPage(
            InfrastructureConnectionSearchDocMapper docMapper,
            String snapshotVersion,
            String where,
            String orderBy,
            int offset,
            int pageSize) {
        String origin = InfrastructureConnectionSnapshotStoreImpl.CONNECTION_CATALOG_ORIGIN;
        Future<Long> total = submitProjectionRead(
                () -> docMapper.count(origin, snapshotVersion, where));
        Future<List<InfrastructureConnectionSearchDoc>> page = submitProjectionRead(
                () -> docMapper.selectPage(origin, snapshotVersion, where, orderBy, offset, pageSize));
        try {
            return new ProjectionPage(awaitProjectionRead(total), awaitProjectionRead(page));
        } catch (RuntimeException | Error failure) {
            total.cancel(true);
            page.cancel(true);
            throw failure;
        }
    }

    private static <T> Future<T> submitProjectionRead(Supplier<T> query) {
        Supplier<T> routed = InfrastructureCancelContext.wrapSupplier(
                io.github.dengmeiluan.infra.config.InfrastructureReadRoute.wrap(query));
        FutureTask<T> task = new FutureTask<>(routed::get);
        try {
            PROJECTION_READ_EXECUTOR.execute(task);
        } catch (RejectedExecutionException poolUnavailable) {
            task.run();
        }
        return task;
    }

    private static <T> T awaitProjectionRead(Future<T> read) {
        try {
            return read.get();
        } catch (InterruptedException interrupted) {
            read.cancel(true);
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("projection read interrupted");
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException("projection read failed", cause);
        }
    }

    private final CircuitBreaker storeCircuitBreaker = CircuitBreaker.of(
            "infrastructure-connection-store",
            CircuitBreakerConfig.custom()
                    .failureRateThreshold(50)
                    .minimumNumberOfCalls(1)
                    .slidingWindowSize(10)
                    .waitDurationInOpenState(STORE_OUTAGE_COOLDOWN)
                    .build());
    private final AtomicLong storeOutageUntilMillis = new AtomicLong(0L);
    private final Bulkhead discoveryBulkhead = Bulkhead.of(
            "infrastructure-connection-discovery",
            BulkheadConfig.custom()
                    .maxConcurrentCalls(8)
                    .maxWaitDuration(Duration.ofSeconds(30))
                    .build());

    /** 快照装载结果：degraded=true 表示本次视图来自「最后成功发布」的兜底副本。 */
    private static final class SnapshotLoad {
        private final InfrastructureConnectionListVO view;
        private final boolean degraded;

        private SnapshotLoad(InfrastructureConnectionListVO view, boolean degraded) {
            this.view = view;
            this.degraded = degraded;
        }
    }

    /*
     * 2026-11-26 事故硬化（§6.15）：读路径有界等待。快照过期后若数据库「悬挂」
     * （连接握手卡住而不是抛错），熔断永远 arm 不上，请求会耗尽 2s 预算才转异步。
     * 有 stale 兜底时装载最多等 SNAPSHOT_LOAD_WAIT_MILLIS；超时按存储故障处理
     * （arm 熔断 + 回 stale），装载任务转入后台继续，完成即写入缓存供下一跳使用。
     */
    private static final long SNAPSHOT_LOAD_WAIT_MILLIS = 1_200L;

    private SnapshotLoad loadSnapshot(
            InfrastructureConnectionQuery snapshotQuery, DiscoveryKey key, long cacheSeconds) {
        java.util.Optional<CachedSnapshot> fresh = cache.get(key, clock.instant());
        if (fresh.isPresent()) {
            return new SnapshotLoad(cachedView(fresh.get().getList()), false);
        }
        InfrastructureConnectionListVO stale = staleViewOrNull(key);
        if (stale != null && storeCircuitOpen()) {
            return new SnapshotLoad(stale, true);
        }
        if (stale != null) {
            SnapshotLoad bounded = loadBounded(snapshotQuery, key, cacheSeconds, stale);
            return bounded != null ? bounded : new SnapshotLoad(stale, true);
        }
        try {
            return new SnapshotLoad(
                    snapshotFromFactsOrDiscovery(snapshotQuery, key, cacheSeconds), false);
        } catch (RuntimeException storeFailure) {
            throw storeFailure;
        }
    }

    /**
     * 有 stale 兜底时的装载：最多等 {@link #SNAPSHOT_LOAD_WAIT_MILLIS}。
     * 超时/存储类异常 → arm 熔断并返回 null（调用方回 stale 视图）；确定性异常照常上抛。
     * 超时**不取消**底层任务——让它完成并写缓存，恢复后首个读即新鲜。
     */
    private SnapshotLoad loadBounded(InfrastructureConnectionQuery snapshotQuery,
                                     DiscoveryKey key, long cacheSeconds,
                                     InfrastructureConnectionListVO stale) {
        java.util.concurrent.Future<InfrastructureConnectionListVO> future = SNAPSHOT_LOADER.submit(
                () -> snapshotFromFactsOrDiscovery(snapshotQuery, key, cacheSeconds));
        try {
            InfrastructureConnectionListVO loaded =
                    future.get(SNAPSHOT_LOAD_WAIT_MILLIS, TimeUnit.MILLISECONDS);
            markStoreSuccess();
            return new SnapshotLoad(loaded, false);
        } catch (java.util.concurrent.TimeoutException slowStore) {
            markStoreFailure(slowStore);
            log.warn("CONN_SNAPSHOT_LOAD_TIMEOUT_FALLBACK version={} waitMillis={}",
                    stale.getSnapshotVersion(), SNAPSHOT_LOAD_WAIT_MILLIS);
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            if (isStoreFailure(cause)) {
                markStoreFailure(cause);
                log.warn("CONN_SNAPSHOT_STALE_FALLBACK version={}",
                        stale.getSnapshotVersion());
                return null;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new IllegalStateException(cause);
        }
    }

    /** 降级声明：让页面/agent 一眼看出「这不是刚从库里查的新鲜数据」。 */
    static final String PROJECTION_FALLBACK_WARNING =
            "检索投影暂不可用（数据库超时/中断）：本次结果由内存快照在进程内筛选分页，"
                    + "可能与最新发布略有差异；数据存储恢复后自动回到投影查询";

    private InfrastructureConnectionListVO staleViewOrNull(DiscoveryKey key) {
        return cache.getStale(key).map(snapshot -> {
            InfrastructureConnectionListVO view = cachedView(snapshot.getList());
            List<String> warnings = new ArrayList<>(view.getWarnings());
            appendWarningOnce(warnings, PROJECTION_FALLBACK_WARNING);
            return new InfrastructureConnectionListVO(
                    view.getRecords(), view.getOptions(), warnings,
                    view.getCacheExpiresAt(), true, view.getSnapshotVersion(),
                    view.getLastAttemptAt(), view.getLastSuccessfulRefreshAt(),
                    view.getSourceStatuses(), view.getTotal(),
                    view.getFacets(), view.getScopeSummary());
        }).orElse(null);
    }

    private static void appendWarningOnce(List<String> warnings, String warning) {
        if (warning != null && !warnings.contains(warning)) {
            warnings.add(warning);
        }
    }

    /**
     * 投影/快照装载遇到数据访问故障时的内存兜底：用与批量选择同源的
     * {@link #matches(InfrastructureConnectionQuery, InfrastructureConnectionVO)}
     * 全维度筛选（外加投影独有的 healthStates），按与 SQL 同口径排序后切片。
     *
     * <p><b>宁可失败也不伪装</b>：`credentialStatuses` 在连接 VO 上没有对应字段、
     * 内存无法忠实过滤——该维度非空时直接放弃兜底（返回 null，调用方原样上抛），
     * 不返回一份「看起来筛过了」的错误结果；非数据访问异常同样不兜。</p>
     */
    private InfrastructureConnectionListVO memoryFallback(
            InfrastructureConnectionListVO fullSnapshot,
            InfrastructureConnectionQuery query,
            RuntimeException failure) {
        if (fullSnapshot == null
                || failure instanceof java.util.concurrent.CancellationException
                || !isStoreFailure(failure)
                || !canServeFromMemory(query)) {
            return null;
        }
        markStoreFailure(failure);
        return memoryPage(fullSnapshot, query);
    }

    /** 内存兜底能否对本次筛选保持忠实：credentialStatuses 无对应 VO 字段，非空即放弃。 */
    private static boolean canServeFromMemory(InfrastructureConnectionQuery query) {
        return query.getCredentialStatuses() == null || query.getCredentialStatuses().isEmpty();
    }

    /** 纯内存筛选分页（不含故障判定）：调用方已确认数据面故障或处于熔断窗口。 */
    private InfrastructureConnectionListVO memoryPage(
            InfrastructureConnectionListVO fullSnapshot,
            InfrastructureConnectionQuery query) {
        List<InfrastructureConnectionVO> all = fullSnapshot.getRecords() == null
                ? Collections.<InfrastructureConnectionVO>emptyList()
                : fullSnapshot.getRecords();
        List<InfrastructureConnectionVO> filtered = new ArrayList<>();
        for (InfrastructureConnectionVO row : all) {
            if (row == null || !matches(query, row)) {
                continue;
            }
            if (query.getHealthStates() != null && !query.getHealthStates().isEmpty()
                    && !matches(query.getHealthStates(), row.getHealthState())) {
                continue;
            }
            filtered.add(row);
        }
        sortMemoryRows(filtered, query.getSortBy(), query.getSortOrder());
        int pageSize = Math.max(1, query.getPageSize());
        int pageNum = Math.max(1, query.getPageNum());
        int from = Math.min(filtered.size(), (pageNum - 1) * pageSize);
        int to = Math.min(filtered.size(), from + pageSize);
        List<String> warnings = new ArrayList<>(fullSnapshot.getWarnings());
        appendWarningOnce(warnings, PROJECTION_FALLBACK_WARNING);
        log.warn("CONN_PROJECTION_FALLBACK total={} page={} size={}",
                filtered.size(), pageNum, pageSize);
        return new InfrastructureConnectionListVO(
                new ArrayList<>(filtered.subList(from, to)),
                fullSnapshot.getOptions(), warnings,
                fullSnapshot.getCacheExpiresAt(), true,
                fullSnapshot.getSnapshotVersion(), fullSnapshot.getLastAttemptAt(),
                fullSnapshot.getLastSuccessfulRefreshAt(), fullSnapshot.getSourceStatuses(),
                filtered.size(), null, null);
    }

    /** 与 {@link #orderByOf} 同口径：name→displayName；verifiedAt/latency null 排尾；id 决胜。 */
    private static void sortMemoryRows(List<InfrastructureConnectionVO> rows,
                                       String sortBy, String sortOrder) {
        boolean desc = "desc".equalsIgnoreCase(sortOrder);
        java.util.Comparator<InfrastructureConnectionVO> byName =
                java.util.Comparator.comparing(
                        row -> row.getDisplayName() == null ? "" : row.getDisplayName(),
                        String.CASE_INSENSITIVE_ORDER);
        java.util.Comparator<InfrastructureConnectionVO> comparator;
        if ("verifiedAt".equals(sortBy)) {
            comparator = java.util.Comparator.comparing(
                    InfrastructureConnectionVO::getLastVerifiedAt,
                    java.util.Comparator.nullsLast(java.util.Comparator.<Instant>naturalOrder()));
        } else if ("latency".equals(sortBy)) {
            comparator = java.util.Comparator.comparing(
                    InfrastructureConnectionVO::getLatencyMs,
                    java.util.Comparator.nullsLast(java.util.Comparator.<Long>naturalOrder()));
        } else {
            comparator = byName;
        }
        if (desc) {
            comparator = comparator.reversed();
        }
        comparator = comparator.thenComparing(
                row -> row.getConnectionId() == null ? "" : row.getConnectionId(),
                String.CASE_INSENSITIVE_ORDER);
        rows.sort(comparator);
    }

    /**
     * 数据存储故障识别（异常链逐层看类名与报文）：Spring 数据访问异常家族、
     * JDBC 超时/断连、连接池取不到连接。只认这些——配置错误、SPI 缺失等
     * 仍按原异常上抛，兜底不能把真故障藏起来。
     */
    public static boolean isStoreFailure(Throwable failure) {
        Throwable current = failure;
        int depth = 0;
        while (current != null && depth < 8) {
            for (Class<?> type = current.getClass(); type != null; type = type.getSuperclass()) {
                if ("org.springframework.dao.DataAccessException".equals(type.getName())
                        || "java.sql.SQLException".equals(type.getName())) {
                    return true;
                }
            }
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("statement timeout")
                        || lower.contains("canceling statement")
                        || lower.contains("connection is not available")
                        || lower.contains("connection attempt failed")
                        || lower.contains("connection refused")
                        || lower.contains("i/o error")
                        || lower.contains("sockettimeout")
                        || lower.contains("broken pipe")) {
                    return true;
                }
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    private boolean storeCircuitOpen() {
        return storeCircuitBreaker.getState() == CircuitBreaker.State.OPEN
                || System.currentTimeMillis() < storeOutageUntilMillis.get();
    }

    private void markStoreFailure(Throwable failure) {
        storeOutageUntilMillis.set(System.currentTimeMillis()
                + STORE_OUTAGE_COOLDOWN.toMillis());
        storeCircuitBreaker.onError(0L, TimeUnit.MILLISECONDS,
                failure == null ? new IllegalStateException("store failure") : failure);
    }

    private void markStoreSuccess() {
        if (storeCircuitBreaker.getState() == CircuitBreaker.State.OPEN) {
            return;
        }
        storeOutageUntilMillis.set(0L);
        storeCircuitBreaker.onSuccess(0L, TimeUnit.MILLISECONDS);
    }

    /**
     * 实例视图（2026-11-25）：与 list() 共用同一份 L1 快照与 coordinated 锁，
     * 只在返回前换一种分组口径——不另起一次 discovery，也不会看到半新半旧的快照。
     * 投影分页表没有 instance_id 列，分组在内存做（见 Grouper 类注释）。
     */
    @Override
    public InfrastructureConnectionInstanceListVO listInstances(
            InfrastructureConnectionInstanceQuery query) {
        policy.requireEnabled();
        InfrastructureConnectionInstanceQuery effective =
                normalizeInstanceQuery(query);
        InfrastructureConnectionQuery snapshotQuery = new InfrastructureConnectionQuery();
        DiscoveryKey key = key(snapshotQuery);
        long cacheSeconds = cacheSeconds();
        return coordinatedRead(key,
                () -> {
                    InfrastructureConnectionListVO fullSnapshot =
                            loadSnapshot(snapshotQuery, key, cacheSeconds).view;
                    return InfrastructureConnectionInstanceGrouper.group(
                            fullSnapshot, effective);
                },
                () -> {
                    InfrastructureConnectionListVO cached = lockFreeSnapshotView(key);
                    if (cached == null) {
                        return null;
                    }
                    log.warn("CONN_INSTANCES_READ_LOCK_TIMEOUT_FALLBACK version={}",
                            cached.getSnapshotVersion());
                    return InfrastructureConnectionInstanceGrouper.group(cached, effective);
                });
    }

    @Override
    public InfrastructureConnectionInstanceListVO listInstances(
            InfrastructureConnectionInstanceQuery query,
            java.util.List<String> scopeNamespaces,
            java.util.List<String> scopeEnvironments) {
        policy.requireEnabled();
        InfrastructureConnectionInstanceQuery effective = normalizeInstanceQuery(query);
        InfrastructureConnectionQuery snapshotQuery = new InfrastructureConnectionQuery();
        DiscoveryKey key = key(snapshotQuery);
        long cacheSeconds = cacheSeconds();
        return coordinatedRead(key,
                () -> {
                    InfrastructureConnectionListVO fullSnapshot =
                            loadSnapshot(snapshotQuery, key, cacheSeconds).view;
                    InfrastructureConnectionListVO scoped = scopeForInstances(
                            fullSnapshot, scopeNamespaces, scopeEnvironments);
                    return InfrastructureConnectionInstanceGrouper.group(scoped, effective);
                },
                () -> {
                    InfrastructureConnectionListVO cached = lockFreeSnapshotView(key);
                    if (cached == null) {
                        return null;
                    }
                    log.warn("CONN_INSTANCES_READ_LOCK_TIMEOUT_FALLBACK version={}",
                            cached.getSnapshotVersion());
                    InfrastructureConnectionListVO scoped = scopeForInstances(
                            cached, scopeNamespaces, scopeEnvironments);
                    return InfrastructureConnectionInstanceGrouper.group(scoped, effective);
                });
    }

    /**
     * per-key 作用域对实例视图的下推（2026-11-25）：快照行按命名空间/环境过滤。
     * 与 list 的 SQL 下推同口径（先过滤再计数）——实例组数与配置条目数都必须是
     * 作用域内的数字，否则受限 key 会看到「N 个实例」却只翻得出 M 个。
     */
    private InfrastructureConnectionListVO scopeForInstances(
            InfrastructureConnectionListVO full,
            java.util.List<String> scopeNamespaces,
            java.util.List<String> scopeEnvironments) {
        boolean nsScoped = scopeNamespaces != null && !scopeNamespaces.isEmpty();
        boolean envScoped = scopeEnvironments != null && !scopeEnvironments.isEmpty();
        if (full == null || full.getRecords() == null || (!nsScoped && !envScoped)) {
            return full;
        }
        java.util.Set<String> ns = nsScoped
                ? new java.util.HashSet<String>(scopeNamespaces) : null;
        java.util.Set<String> env = envScoped
                ? new java.util.HashSet<String>(scopeEnvironments) : null;
        java.util.List<InfrastructureConnectionVO> kept =
                new java.util.ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : full.getRecords()) {
            if (row == null) {
                continue;
            }
            if (ns != null && !ns.contains(row.getNamespace())) {
                continue;
            }
            if (env != null && !env.contains(row.getEnvironment())) {
                continue;
            }
            kept.add(row);
        }
        return new InfrastructureConnectionListVO(kept, full.getOptions(), full.getWarnings(),
                full.getCacheExpiresAt(), full.isFromCache(), full.getSnapshotVersion(),
                full.getLastAttemptAt(), full.getLastSuccessfulRefreshAt(),
                full.getSourceStatuses(), kept.size(), full.getFacets(), full.getScopeSummary());
    }

    private InfrastructureConnectionInstanceQuery normalizeInstanceQuery(
            InfrastructureConnectionInstanceQuery query) {
        InfrastructureConnectionInstanceQuery effective =
                query == null ? new InfrastructureConnectionInstanceQuery() : query;
        if (effective.getPageNum() < 1) {
            effective.setPageNum(1);
        }
        if (effective.getPageSize() < 1) {
            effective.setPageSize(20);
        }
        return effective;
    }

    @Override
    public InfrastructureConnectionListVO refresh(InfrastructureConnectionQuery query) {
        return refresh(query, ignored -> { });
    }
    @Override
    public InfrastructureConnectionListVO refresh(
            InfrastructureConnectionQuery query,
            java.util.function.Consumer<InfrastructureConnectionRefreshProgress> progressObserver) {
        policy.requireEnabled();
        InfrastructureConnectionQuery effectiveQuery =
                InfrastructureConnectionQueryNormalizer.normalize(query);
        InfrastructureConnectionQuery snapshotQuery = new InfrastructureConnectionQuery();
        DiscoveryKey key = key(snapshotQuery);
        long cacheSeconds = cacheSeconds();
        // refresh 语义保持「触发 discovery（progress 流完整）→ 返回新契约列表」：
        // discover 在 coordinated 内发布新快照（发布事务同步重写投影），随后投影分页
        // 读取（同锁原子，防发布后投影被并发旧 flight 视角污染/清除）。
        return coordinated(key, () -> pageFromProjection(
                discover(snapshotQuery, key, cacheSeconds, progressObserver), effectiveQuery, key));
    }

    @Override
    public InfrastructureConnectionVO findById(String connectionId) {
        if (connectionId == null || connectionId.trim().isEmpty()) {
            return null;
        }
        String id = connectionId.trim();
        RuntimeException projectionFailure = null;
        if (!storeCircuitOpen()) {
            try {
                InfrastructureConnectionSearchDoc doc = requireConnDocMapper().selectByConnectionId(
                        InfrastructureConnectionSnapshotStoreImpl.CONNECTION_CATALOG_ORIGIN, id);
                if (doc != null) {
                    List<InfrastructureConnectionVO> rows = withResourceCounts(
                            Collections.singletonList(toConnectionVO(doc)), doc.getSnapshotVersion());
                    return rows.isEmpty() ? null : rows.get(0);
                }
            } catch (RuntimeException ex) {
                projectionFailure = ex;
                if (isStoreFailure(ex)) {
                    markStoreFailure(ex);
                }
            }
        }
        // 与 list 同源兜底（2026-11-27）：投影点读在存储停摆时 5s 超时，而 list 一直能出
        // 214 行（L1 内存快照）——「列表里看得到的 id，打开必须看得到」。
        java.util.Optional<InfrastructureConnectionVO> cached = cache.findConnection(id);
        if (cached.isPresent()) {
            if (projectionFailure != null) {
                log.warn("CONN_FIND_BY_ID_L1_FALLBACK version={}",
                        cached.get().getSnapshotVersion());
            }
            return cached.get();
        }
        if (projectionFailure != null) {
            throw projectionFailure;
        }
        if (storeCircuitOpen()) {
            // 熔断窗口内点查被跳过、L1 也没有：这是「库打嗝 + 快照里没有」，不是干净的不存在。
            // 返回 null 会让 MCP 报 INVALID_PARAMS「不存在」——把故障伪装成参数错误。
            throw new BizException("连接快照暂不可读（数据存储故障，稍后重试）");
        }
        return null;
    }

    /**
     * 投影侧分页装配：where/orderBy 白名单产物 + count/selectPage + 五维 facets。
     * whereSql/orderBySql 由 {@link #connectionWhere}/{@link #orderByOf} 白名单构造，
     * 经 mapper ${} 拼接（与 Router 产出同一注入面封闭约定）。
     * <p>不支持服务端下推的六维（{@link #unsupportedFilterDimensionsWarning}）以
     * warnings 显式声明——静默忽略会伪装成「已按条件过滤」。</p>
     */
    private InfrastructureConnectionListVO pageFromProjection(
            InfrastructureConnectionListVO fullSnapshot,
            InfrastructureConnectionQuery query,
            DiscoveryKey key) {
        InfrastructureConnectionSearchDocMapper docMapper = requireConnDocMapper();
        String where = connectionWhere(query);
        String orderBy = orderByOf(query.getSortBy(), query.getSortOrder());
        String snapshotVersion = fullSnapshot.getSnapshotVersion();
        int offset = (query.getPageNum() - 1) * query.getPageSize();
        ProjectionPage projectionPage = projectionPage(
                docMapper, snapshotVersion, where, orderBy, offset, query.getPageSize());
        long total = projectionPage.total;
        List<InfrastructureConnectionSearchDoc> page = projectionPage.rows;
        /*
         * 2026-11-24 多实例实测：投影行按 snapshot_version 过滤，而 L1 快照可能落后于
         * **另一个实例**刚发布的版本（共享库/并行宿主）——旧版本号查投影恒 0 行，
         * 用户看到「连接中心空了」，直到 L1 过期（5 分钟）才自愈。空结果且持久快照
         * 版本不同 → 立即从已发布快照重载一次并按新版本重查（一次 header 读，
         * 只发生在版本失配这一异常态）。
         */
        if (total == 0 && page.isEmpty()) {
            java.util.Optional<CachedSnapshot> published =
                    safeLoadPublished(expiresAt(cacheSeconds()));
            if (published.isPresent()
                    && !java.util.Objects.equals(
                    published.get().getList().getSnapshotVersion(), snapshotVersion)) {
                cache.put(key, published.get());
                fullSnapshot = cachedView(published.get().getList());
                snapshotVersion = fullSnapshot.getSnapshotVersion();
                projectionPage = projectionPage(
                        docMapper, snapshotVersion, where, orderBy, offset, query.getPageSize());
                total = projectionPage.total;
                page = projectionPage.rows;
                log.info("CONN_PROJECTION_VERSION_RELOADED version={}", snapshotVersion);
            }
        }
        final String projectionSnapshotVersion = snapshotVersion;
        final long projectionTotal = total;
        Future<InfrastructureConnectionScopeSummaryVO> scopeSummary = submitProjectionRead(
                () -> scopeSummaryOf(docMapper, projectionSnapshotVersion, where, projectionTotal));
        try {
            ConnectionFacets connectionFacets = cachedFacetsOf(docMapper, projectionSnapshotVersion);
            List<InfrastructureConnectionVO> records = page.stream()
                    .map(this::toConnectionVO)
                    .collect(java.util.stream.Collectors.toList());
            records = withResourceCounts(records, snapshotVersion);
            List<String> warnings = new ArrayList<>(fullSnapshot.getWarnings());
            String unsupported = unsupportedFilterDimensionsWarning(query);
            if (unsupported != null) {
                warnings.add(unsupported);
            }
            return new InfrastructureConnectionListVO(
                    records, fullSnapshot.getOptions(), warnings,
                    fullSnapshot.getCacheExpiresAt(), fullSnapshot.isFromCache(),
                    snapshotVersion, fullSnapshot.getLastAttemptAt(),
                    fullSnapshot.getLastSuccessfulRefreshAt(), fullSnapshot.getSourceStatuses(),
                    total, connectionFacets, awaitProjectionRead(scopeSummary));
        } catch (RuntimeException | Error failure) {
            scopeSummary.cancel(true);
            throw failure;
        }
    }

    /**
     * 给本页连接贴上归属资源计数（Task 11）——抽屉「在资源中心查看归属资源 · N 项」
     * 的数据来源。数字随列表接口一并返回，抽屉打开时<b>0 额外请求</b>，这就是该字段
     * 挂在列表 VO 上而不是单开一个详情端点的全部理由。
     *
     * <p><b>一次批量取数，不逐行查</b>：整页 id 一把下推
     * （{@code selectByConnectionIds} 是一条 {@code in (...)}），页大小上限 1000，
     * 逐行查就是 1000 次往返的 N+1。</p>
     *
     * <p><b>缺席即「不知道」，刻意不兜 0</b>：map 里没有这个 id 就保持
     * {@code resourceCount == null}，前端据此不渲染任何数字；兜个默认 0 等于把
     * 「没查到」（无资源域权限 / 该源还没被扫过 / 查询降级）伪装成「确实一个都没有」。
     * 两者的正确界面表现不同，合并了就再也分不开。</p>
     *
     * <p><b>权限不在这里判</b>：可见性由资源域（{@code infra:resource-locator:view}）
     * 把关，已由 {@link InfrastructureConnectionResourceCountService} 按调用者下推
     * （无权返回空 map）。装配层再加一套判断只会得到两处会漂移的口径。
     * 同理，查询失败的降级也归它——它返回空 map 而非上抛，
     * 抽屉里的一个数字没有资格让连接列表 500。</p>
     */
    private List<InfrastructureConnectionVO> withResourceCounts(
            List<InfrastructureConnectionVO> records, String snapshotVersion) {
        if (resourceCountService == null || records.isEmpty()) {
            return records;
        }
        List<String> connectionIds = new ArrayList<>(records.size());
        for (InfrastructureConnectionVO record : records) {
            connectionIds.add(record.getConnectionId());
        }
        Map<String, Long> counts =
                resourceCountService.countsByConnectionId(snapshotVersion, connectionIds);
        List<InfrastructureConnectionVO> enriched = new ArrayList<>(records.size());
        for (InfrastructureConnectionVO record : records) {
            Long count = counts.get(record.getConnectionId());
            // count == null 时原样放回：不 toBuilder 也不填 0——见方法注释。
            enriched.add(count == null ? record : record.toBuilder().resourceCount(count).build());
        }
        return enriched;
    }

    /** scopeSummary 全量复算的行数上限：连接目录远小于该值（289 量级）；超限返回 null 降级本页口径。 */
    private static final int SCOPE_SUMMARY_MAX_ROWS = 2000;

    /**
     * 2.0.32 筛选范围 KPI 聚合（分页前口径）。Plan2-C0 聚合下推：由 docMapper 的
     * selectScopeSummary 单条条件聚合 SQL 计数，替代「selectPage(0,total) 把整个筛选
     * 范围读回逐行解 detail_json」（性能可验证边界 §2.3(a)——LRU 键含 where，筛选
     * 组合每变一次就付一次冷读，chips/命令面板会线性放大它）。聚合谓词与
     * connectionsView.summarizeConnectionWorkbench 镜像；SQL 与逐行复算的一致性由
     * InfrastructureConnectionScopeSummaryPushdownTest 钉死（变异：删任一谓词即红）。
     * scopeSummary 一级缓存：key=快照版本+where（orderBy 不影响计数）。翻页/重复交互
     * 曾每次全量复算 289 行 VO——列表 API 实测 1.3-2.4s/次(2.0.37 卡顿根因)。
     */
    private final Cache<String, InfrastructureConnectionScopeSummaryVO> scopeSummaryCache =
            Caffeine.newBuilder()
                    .maximumSize(64)
                    .expireAfterWrite(Duration.ofMinutes(5))
                    .build();

    private InfrastructureConnectionScopeSummaryVO scopeSummaryOf(
            InfrastructureConnectionSearchDocMapper docMapper, String snapshotVersion,
            String where, long total) {
        if (total <= 0 || total > SCOPE_SUMMARY_MAX_ROWS) {
            return null;
        }
        String cacheKey = snapshotVersion + ' ' + where;
        return scopeSummaryCache.get(cacheKey, ignored -> docMapper.selectScopeSummary(
                InfrastructureConnectionSnapshotStoreImpl.CONNECTION_CATALOG_ORIGIN,
                snapshotVersion, where));
    }

    /**
     * 服务端<b>真的会下推进 SQL</b> 的筛选维度 → 投影表列名（插入序 = where 片段拼接序）。
     *
     * <p>这张表是「下推维度集」的<b>唯一</b>声明：{@link #connectionWhere} 直接遍历它生成
     * 片段，{@link #PUSHED_DOWN_FILTER_DIMENSIONS} 直接取它的 keySet。声明与实现在这里
     * 是同一份数据，声明了却没生成 SQL 这种事在结构上不可能发生。</p>
     */
    private static final Map<String, String> PUSHED_DOWN_FILTER_COLUMNS;

    static {
        Map<String, String> columns = new LinkedHashMap<>();
        // V21（2026-11-25）：namespace 进投影后，命名空间作用域/筛选才真正可下推——
        // 在此之前这一维在分页链路上是「写了但没人读」，per-key 作用域被 list 旁路。
        columns.put("namespaces", "namespace");
        columns.put("environments", "environment");
        columns.put("productTypes", "product_type");
        columns.put("categories", "category");
        columns.put("providerTypes", "provider_type");
        columns.put("parseStatuses", "parse_status");
        columns.put("connectivityStatuses", "connectivity_status");
        columns.put("credentialStatuses", "credential_status");
        columns.put("architectureTypes", "architecture");
        // 「只看异常」= healthStates=[DEGRADED,BLOCKED]。V15 给投影表补了 health_state 列，
        // 在此之前这一维被归一后无人读取 —— 用户勾了筛选拿回的是未过滤的全量，且零警告。
        columns.put("healthStates", "health_state");
        PUSHED_DOWN_FILTER_COLUMNS = Collections.unmodifiableMap(columns);
    }

    /** 可下推维度名（= {@link #PUSHED_DOWN_FILTER_COLUMNS} 的 keySet，供守卫测试遍历）。 */
    static Set<String> pushedDownFilterDimensions() {
        return PUSHED_DOWN_FILTER_COLUMNS.keySet();
    }

    /**
     * 投影表<b>没有对应列</b>、因此服务端无法下推的筛选维度。
     * 任一非空即由 {@link #unsupportedFilterDimensionsWarning} 声明为「未按该维度过滤」。
     *
     * <p>这个列表与 {@link #PUSHED_DOWN_FILTER_COLUMNS} 的 keySet 合起来必须<b>恰好</b>
     * 覆盖 {@link InfrastructureConnectionQuery} 上全部筛选维度，且两者不得相交
     * —— 由 {@code ConnectionFilterPushdownGuardTest} 机械守卫。守它的理由是一次真实事故：
     * {@code healthStates} 被归一了、进了保存视图、进了 facet 标签表，但既没进 where、
     * 也没进本列表，于是「筛了但没生效」<b>连一句警告都没有</b>。警告机制存在的全部理由
     * 就是「静默忽略会伪装成已按条件过滤」，而它恰好漏掉了那一维。</p>
     */
    static final List<String> UNSUPPORTED_FILTER_DIMENSIONS = Collections.unmodifiableList(
            // 2026-11-25 V21：namespaces 已进投影列并下推，移出「不支持」清单
            // （守卫会同时校验两清单不相交）。
            Arrays.asList("regions", "instances", "groups",
                    "accessModes", "exportFormats"));

    /**
     * 维度名 → 该维度在 query 上的取值。新增筛选维度时必须在此登记，否则
     * {@code ConnectionFilterPushdownGuardTest} 会因为解析不出该维度而变红
     * （反射遍历 DTO 字段名，这里认不出就是漏登记）。
     */
    static List<String> filterDimensionValues(
            InfrastructureConnectionQuery query, String dimension) {
        switch (dimension) {
            case "regions": return query.getRegions();
            case "instances": return query.getInstances();
            case "namespaces": return query.getNamespaces();
            case "groups": return query.getGroups();
            case "categories": return query.getCategories();
            case "productTypes": return query.getProductTypes();
            case "environments": return query.getEnvironments();
            case "providerTypes": return query.getProviderTypes();
            case "architectureTypes": return query.getArchitectureTypes();
            case "accessModes": return query.getAccessModes();
            case "parseStatuses": return query.getParseStatuses();
            case "connectivityStatuses": return query.getConnectivityStatuses();
            case "credentialStatuses": return query.getCredentialStatuses();
            case "healthStates": return query.getHealthStates();
            case "exportFormats": return query.getExportFormats();
            default:
                throw new IllegalArgumentException("未登记的筛选维度：" + dimension);
        }
    }

    /**
     * 新契约下不支持服务端下推的维度（{@link #UNSUPPORTED_FILTER_DIMENSIONS}——投影表无
     * 对应列，筛选语义由批量选择链路 matches 内存兜底）：任一非空即在 fullSnapshot 警告
     * 之上追加一条声明，列出实际传入的非空维度名；全空返回 null（不追加）。
     * query 应为 Normalizer 归一产物（null 已收敛空表），此处再对 null 兜底。
     */
    static String unsupportedFilterDimensionsWarning(InfrastructureConnectionQuery query) {
        List<String> dimensions = new ArrayList<>();
        for (String dimension : UNSUPPORTED_FILTER_DIMENSIONS) {
            if (notEmptyDimension(filterDimensionValues(query, dimension))) {
                dimensions.add(dimension);
            }
        }
        return dimensions.isEmpty() ? null
                : "筛选维度 " + String.join("/", dimensions)
                        + " 暂不支持服务端下推，结果未按该维度过滤";
    }

    private static boolean notEmptyDimension(List<String> values) {
        return values != null && !values.isEmpty();
    }

    /**
     * 投影行 → 现有列表 VO：detail_json（= record_json 原样，codec 唯一序列化边界产物）
     * 反序列化全量 payload；安全验证列（connectivity/latency/lastVerifiedAt，快照记录表列
     * 口径，含 carryOver 继承值）以投影提升列覆盖 payload 时点值——与
     * InfrastructureConnectionSnapshotStoreImpl.restoreRecord 同款原则但覆盖面更窄：
     * 仅 connectivity/latency/lastVerifiedAt + snapshotVersion
     * （reasonCode/verificationOrigin/verificationReusableUntil 仍为 detail_json 时点值，
     * 投影提升列不含这三列）。
     *
     * <p><b>健康五字段（V15）</b>：record_json 里<b>没有</b>健康数据（codec 刻意不编码
     * 它们），所以只能从投影的 health_* 列取——这里不 set 就是本次修复前的现状：
     * list/refresh 的 records 是健康五字段的唯一产出点，它不 set，前端就永远拿不到。
     * healthNextActionLabel 与 restoreRecord 同款：<b>不落库</b>，由文案层从动作码现算，
     * 文案改版无需重刷历史快照。四列全 null（迁移落地到下次发布之间的窗口）时，
     * 五个字段一并为 null —— 与修复前的行为一致，列表不会因此失败。</p>
     */
    private InfrastructureConnectionVO toConnectionVO(InfrastructureConnectionSearchDoc doc) {
        return requireCodec().decodeRecord(doc.getDetailJson()).toBuilder()
                .connectivityStatus(doc.getConnectivityStatus())
                .lastVerifiedAt(doc.getLastVerifiedAt() == null
                        ? null : doc.getLastVerifiedAt().atZone(ZoneId.systemDefault()).toInstant())
                .latencyMs(doc.getLatencyMs())
                .snapshotVersion(doc.getSnapshotVersion())
                .healthState(doc.getHealthState())
                .healthReasonCode(doc.getHealthReasonCode())
                .healthReasonText(doc.getHealthReasonText())
                .healthNextAction(doc.getHealthNextAction())
                .healthNextActionLabel(
                        InfrastructureHealthNarrative.nextActionLabel(doc.getHealthNextAction()))
                .build();
    }

    /** 2.0.39 丝滑优化：facets 只依赖快照版本（全量口径、与筛选无关）——快照级缓存，
     * 每请求省 5 组 GROUP BY（此前每次翻页/筛选都重算）。 */
    private final Cache<String, ConnectionFacets> facetsCache =
            Caffeine.newBuilder()
                    .maximumSize(16)
                    .expireAfterWrite(Duration.ofMinutes(5))
                    .build();

    private ConnectionFacets cachedFacetsOf(
            InfrastructureConnectionSearchDocMapper docMapper, String snapshotVersion) {
        return facetsCache.get(snapshotVersion, version -> facetsOf(docMapper, version));
    }

    /** 五维 facets 聚合（origin+snapshotVersion 锁定与检索同一快照代际）。 */
    private ConnectionFacets facetsOf(
            InfrastructureConnectionSearchDocMapper docMapper, String snapshotVersion) {
        String origin = InfrastructureConnectionSnapshotStoreImpl.CONNECTION_CATALOG_ORIGIN;
        Future<List<InfrastructureFacetCountVO>> environments = submitProjectionRead(
                () -> docMapper.environmentFacets(origin, snapshotVersion));
        Future<List<InfrastructureFacetCountVO>> productTypes = submitProjectionRead(
                () -> docMapper.productTypeFacets(origin, snapshotVersion));
        Future<List<InfrastructureFacetCountVO>> parseStatuses = submitProjectionRead(
                () -> docMapper.parseStatusFacets(origin, snapshotVersion));
        Future<List<InfrastructureFacetCountVO>> credentialStatuses = submitProjectionRead(
                () -> docMapper.credentialStatusFacets(origin, snapshotVersion));
        Future<List<InfrastructureFacetCountVO>> architectures = submitProjectionRead(
                () -> docMapper.architectureFacets(origin, snapshotVersion));
        try {
            return new ConnectionFacets(
                    facetMap(awaitProjectionRead(environments)),
                    facetMap(awaitProjectionRead(productTypes)),
                    facetMap(awaitProjectionRead(parseStatuses)),
                    facetMap(awaitProjectionRead(credentialStatuses)),
                    facetMap(awaitProjectionRead(architectures)));
        } catch (RuntimeException | Error failure) {
            environments.cancel(true);
            productTypes.cancel(true);
            parseStatuses.cancel(true);
            credentialStatuses.cancel(true);
            architectures.cancel(true);
            throw failure;
        }
    }

    private static Map<String, Long> facetMap(List<InfrastructureFacetCountVO> facets) {
        Map<String, Long> values = new LinkedHashMap<>();
        for (InfrastructureFacetCountVO facet : facets == null
                ? Collections.<InfrastructureFacetCountVO>emptyList() : facets) {
            if (facet != null && facet.getFacetValue() != null) {
                values.put(facet.getFacetValue(), facet.getFacetCount());
            }
        }
        return values;
    }

    /**
     * 连接侧结构化筛选 → 投影表 where 片段（连接列名与资源投影不同：environment 单数
     * 标量列/product_type/category/provider_type/parse_status/connectivity_status/
     * credential_status/architecture/health_state——不能直接复用 Router.Filters）。
     * <p>关键词片段委托 {@link SearchQueryRouter#keywordWhereOn}（BM25 语法单点维护）；
     * 结构化值经 {@link SearchQueryRouter#validateLiteral} 白名单（调用方 Normalizer 已
     * 小写归一，片段以 {@code lower(col) in ('..')} 匹配——投影列值为原大小写
     * （MYSQL/SUCCESS/BLOCKED），大小写不敏感语义与旧内存 matches 一致）。</p>
     * <p>片段以 "and " 开头（无前导空格），mapper 拼接点已含分隔空格；无筛选返回空串。</p>
     * <p><b>入参是整个 query 而不是逐维展开的形参</b>：逐维形参每加一维就是一次「加了
     * 参数但忘了传」的机会，而这条链路上「筛了但没生效」是静默的。现在下推维度由
     * {@link #PUSHED_DOWN_FILTER_COLUMNS} 遍历驱动，加一维只需在那张表里加一行。</p>
     */
    static String connectionWhere(InfrastructureConnectionQuery query) {
        StringBuilder where = new StringBuilder();
        String normalizedKeyword = SearchQueryRouter.keyword(query.getKeyword());
        if (normalizedKeyword != null && !normalizedKeyword.isEmpty()) {
            SearchQueryRouter.validateLiteral(normalizedKeyword);
            String segment = SearchQueryRouter.keywordWhereOn("search_text", normalizedKeyword);
            if (segment != null) {
                appendConnectionSegment(where, segment);
            }
        }
        for (Map.Entry<String, String> dimension : PUSHED_DOWN_FILTER_COLUMNS.entrySet()) {
            appendInFilter(where, dimension.getValue(),
                    filterDimensionValues(query, dimension.getKey()));
        }
        return where.toString();
    }

    /**
     * {@code and lower(col) in ('v1','v2')}。值统一 {@code Locale.ROOT} 小写——
     * 片段字面量与 {@code lower(col)} 侧同口径（Normalizer 已归一，此处兜底纯函数
     * 直调/未来调用方传大写值的场景，否则大写字面量对 lower 列静默零匹配）。
     * 空/白名单拒绝同 Router 语义。
     */
    private static void appendInFilter(StringBuilder where, String column, List<String> values) {
        List<String> effective = values == null ? Collections.emptyList() : values;
        if (effective.isEmpty()) {
            return;
        }
        effective.forEach(SearchQueryRouter::validateLiteral);
        StringBuilder literals = new StringBuilder();
        for (String value : effective) {
            if (literals.length() > 0) {
                literals.append(',');
            }
            literals.append('\'')
                    .append(value.toLowerCase(java.util.Locale.ROOT))
                    .append('\'');
        }
        appendConnectionSegment(where,
                "and lower(" + column + ") in (" + literals + ')');
    }

    private static void appendConnectionSegment(StringBuilder where, String segment) {
        if (where.length() > 0) {
            where.append(' ');
        }
        where.append(segment);
    }

    /**
     * 排序键白名单（name/verifiedAt/latency → detail_json 人名/last_verified_at/latency_ms，
     * 均带 id 决胜列）；nulls last 保证空验证时间/延迟排页尾。未知键（含注入串）回退
     * name——注入面封闭（产物仅白名单表达式 + asc/desc 字面量）。
     * <p>2.0.50：name 排序改走 detail_json->>'displayName'——投影列 display_name 按
     * V5 迁移口径存 connectionId（哈希），按它排对用户是随机序，同名连接（qa/uat/prod
     * 各一条）散布不同页、翻页同名重现形似重复。人名排序后同名相邻、id 决胜跨页稳定。</p>
     * <p>注意：关键词命中时仍走本确定性列排序（连接目录稳定性优先于 BM25 打分），
     * 与资源侧「关键词命中改按打分序」的差异是有意取舍，不是遗漏。</p>
     */
    static String orderByOf(String sortBy, String sortOrder) {
        boolean desc = "desc".equalsIgnoreCase(sortOrder);
        String key = sortBy == null ? "name" : sortBy;
        switch (key) {
            case "verifiedAt":
                return desc ? "last_verified_at desc nulls last, id desc"
                        : "last_verified_at asc nulls last, id asc";
            case "latency":
                return desc ? "latency_ms desc nulls last, id desc"
                        : "latency_ms asc nulls last, id asc";
            case "name":
            default:
                return desc ? "detail_json->>'displayName' desc, id desc"
                        : "detail_json->>'displayName' asc, id asc";
        }
    }

    @Override
    public InfrastructureVerificationHistoryResultVO verificationHistory(
            String connectionId) {
        policy.requireEnabled();
        SourceLocator source = requireLocator(connectionId, clock.instant());
        if (verificationAuditService == null) {
            return InfrastructureVerificationHistoryResultVO.disabled();
        }
        return verificationAuditService.history(source.getConnectionSourceKey());
    }

    @Override
    public InfrastructureSecretVO reveal(String connectionId, String field) {
        policy.requireEnabled();
        long revealSeconds = revealSeconds();
        Instant now = clock.instant();
        SourceLocator source = requireLocator(connectionId, now);
        requireResolvableProduct(source, true);
        String environment = sourceMetadataEnricher.enrich(source).getEnvironment();
        String credentialDomain = credentialDomain(environment);
        PermissionProofFact proof = storedProof(connectionId, credentialDomain, now);
        // 闸门与审计用同一份降级后事实：带期望账号取证明 + 遗留无账号 RW 行对
        // 只读标注连接失效，交付通道与分类层的解锁口径保持一致。
        PermissionProofFact[] gated = new PermissionProofFact[]{proof};
        String value;
        try {
            value = resolver.withResolvedConnection(source, resolved -> {
                gated[0] = degradeLegacyReadWriteProof(
                        storedProof(connectionId, credentialDomain,
                                resolved.getPrincipalSummary(), now),
                        resolved);
                secretAccessPolicy.requireUiReadOnlyRevealAllowed(
                        resolved, gated[0], environment, field, now);
                secretAccessPolicy.requireHandoffAllowed(resolved, gated[0], credentialDomain, now);
                return resolved.reveal(field);
            });
        } catch (WritableSecretAccessDeniedException denied) {
            recordHandoff("显示只读秘密", source, environment, field, gated[0], false);
            recordGuardDenialQuietly("CONNECTION_SECRET_REVEAL", source, environment, field, denied);
            throw denied;
        } catch (BizException denied) {
            recordHandoff("显示只读秘密", source, environment, field, gated[0], false);
            throw denied;
        }
        recordHandoff("显示只读秘密", source, environment, field, gated[0], true);
        return new InfrastructureSecretVO(value, expiresAt(revealSeconds));
    }

    /**
     * 系统自动化凭据拉取(连接中心自动同步批):以系统管理员名义交付连接真实凭据——
     * 供同 JVM 自动化消费方(es console 连接同步引擎的宿主贡献者)使用。
     * 与用户态 {@link #reveal} 的差别:不受 UI reveal 白名单与 prod 域只读权限证明
     * 限制(20260922 裁决「无证明直拉」,开关即闸门);产品可解析性校验保留;
     * 每次拉取落审计(名义=系统管理员(自动化),不含秘钥体)。开关关闭时拒绝。
     */
    @Override
    public InfrastructureSecretVO revealForAutomation(String connectionId, String field) {
        if (!credentialAutomationEnabled) {
            throw new BizException("系统自动化凭据通道未启用");
        }
        policy.requireEnabled();
        Instant now = clock.instant();
        SourceLocator source = requireLocator(connectionId, now);
        requireResolvableProduct(source, true);
        String environment = sourceMetadataEnricher.enrich(source).getEnvironment();
        String value;
        try {
            value = resolver.withResolvedConnection(source, resolved -> {
                log.warn("[自动化凭据拉取] 以系统管理员名义 connectionId={} field={} environment={}",
                        connectionId, field, environment);
                return resolved.reveal(field);
            });
        } catch (BizException denied) {
            recordHandoff("系统自动化凭据拉取", source, environment, field, null, false);
            throw denied;
        }
        recordHandoff("系统自动化凭据拉取", source, environment, field, null, true);
        return new InfrastructureSecretVO(value, expiresAt(revealSeconds()));
    }

    @Override
    public InfrastructureSecretVO copy(String connectionId, String format) {
        policy.requireEnabled();
        long revealSeconds = revealSeconds();
        Instant now = clock.instant();
        SourceLocator source = requireLocator(connectionId, now);
        requireResolvableProduct(source, false);
        String environment = sourceMetadataEnricher.enrich(source).getEnvironment();
        String credentialDomain = credentialDomain(environment);
        PermissionProofFact proof = storedProof(connectionId, credentialDomain, now);
        PermissionProofFact[] gated = new PermissionProofFact[]{proof};
        String value;
        try {
            value = resolver.withResolvedConnection(source, resolved -> {
                gated[0] = degradeLegacyReadWriteProof(
                        storedProof(connectionId, credentialDomain,
                                resolved.getPrincipalSummary(), now),
                        resolved);
                secretAccessPolicy.requireUiReadOnlyCopyAllowed(
                        resolved, gated[0], environment, format, now);
                secretAccessPolicy.requireHandoffAllowed(resolved, gated[0], credentialDomain, now);
                return resolved.copy(format);
            });
        } catch (WritableSecretAccessDeniedException denied) {
            recordHandoff("复制只读连接", source, environment, format, gated[0], false);
            recordGuardDenialQuietly("CONNECTION_SECRET_COPY", source, environment, format, denied);
            throw denied;
        } catch (BizException denied) {
            recordHandoff("复制只读连接", source, environment, format, gated[0], false);
            throw denied;
        }
        recordHandoff("复制只读连接", source, environment, format, gated[0], true);
        return new InfrastructureSecretVO(value, expiresAt(revealSeconds));
    }

    /**
     * SAFE-12: single handoff decisions (allow and deny) each write one audit
     * row with operator, connection, environment, product, format and the
     * proof-derived capability profile — never secret bodies.
     */
    private void recordHandoff(String action,
                               SourceLocator source,
                               String environment,
                               String format,
                               PermissionProofFact proof,
                               boolean allowed) {
        if (connectionAuditService == null) {
            return;
        }
        connectionAuditService.recordHandoff(currentUser(), action,
                source.getConnectionId(), environment, source.getProductType(), format,
                proof == null ? "" : proof.getProofStatus(),
                allowed, allowed ? null : "HANDOFF_DENIED");
    }

    private void recordGuardDenialQuietly(String action,
                                          SourceLocator source,
                                          String environment,
                                          String target,
                                          WritableSecretAccessDeniedException denied) {
        if (securityAuditService == null) {
            return;
        }
        try {
            InfraUser user = currentUser();
            String userId = user == null || user.getId() == null ? null : String.valueOf(user.getId());
            String username = user == null ? null : user.getUsername();
            String safeTarget = sanitizeAuditTarget(target);
            String resource = "connectionId=" + source.getConnectionId()
                    + ";product=" + source.getProductType()
                    + ";target=" + safeTarget;
            securityAuditService.recordGuardDenial(
                    InfraSecurityAuditRecord.CHANNEL_UI,
                    InfraSecurityAuditRecord.ACTOR_HUMAN,
                    userId,
                    username,
                    InfraSecurityAuditRecord.DOMAIN_CONNECTIONS,
                    "infrastructure-connection",
                    action,
                    resource,
                    environment,
                    denied.getErrorCode(),
                    InfraSecurityAuditRecord.RISK_HIGH,
                    denied.getMessage(),
                    null,
                    null,
                    false);
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断安全拒绝响应
        }
    }

    private static String sanitizeAuditTarget(String raw) {
        if (raw == null) {
            return "-";
        }
        String sanitized = raw.replace('\r', '_')
                .replace('\n', '_')
                .replace('\t', '_')
                .replace(';', '_')
                .replace('=', '_')
                .trim();
        if (sanitized.isEmpty()) {
            return "-";
        }
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private InfraUser currentUser() {
        return securityContext == null ? null : securityContext.currentUser();
    }

    /**
     * SAFE-06/SAFE-10: the stored proof fact gates production handoff. A null
     * proof service never weakens the gate because the guard fails closed on
     * a missing proof for the PROD domain.
     */
    private PermissionProofFact storedProof(String connectionId,
                                            String credentialDomain,
                                            Instant now) {
        if (permissionProofService == null) {
            return null;
        }
        return permissionProofService.currentProof(connectionId, credentialDomain, now);
    }

    /**
     * 301 批：带期望账号（探针实际认证的 principalSummary）取证明——服务侧发现
     * 行内 principal 与期望账号不等时 fail closed 降级 PROOF_ACCOUNT_MISMATCH。
     */
    private PermissionProofFact storedProof(String connectionId,
                                            String credentialDomain,
                                            String expectedPrincipal,
                                            Instant now) {
        if (permissionProofService == null) {
            return null;
        }
        return permissionProofService.currentProof(
                connectionId, credentialDomain, expectedPrincipal, now);
    }

    /**
     * 301 批遗留降级：存量证明表曾不分账号——连接标注从 rw 账号翻转 ro 账号
     * 后，旧账号时代的 PROVEN_READ_WRITE 残留证明（principal 为空的遗留行）
     * 永久压制新标注，15 条 prod 连接被「策略禁止」误拦。此类无归属写证明
     * 遇连接现为只读标注（READ_ONLY_PREFIX）时立即失效为
     * UNPROVEN(PROOF_LEGACY_UNATTRIBUTABLE)，分类器落 PROD_READ_ONLY_ANNOTATED
     * 解锁；带账号归属（或非只读标注连接）的证明不在此列，红线语义不变。
     */
    static PermissionProofFact degradeLegacyReadWriteProof(
            PermissionProofFact proof, ResolvedInfrastructureConnection resolved) {
        if (proof == null
                || !PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus())
                || proof.getPrincipal() != null) {
            return proof;
        }
        if ("READ_ONLY_PREFIX".equals(resolved.getSafeFields().get("credentialMode"))) {
            return PermissionProofFact.unproven(
                    InfrastructurePermissionProofService.REASON_PROOF_LEGACY_UNATTRIBUTABLE);
        }
        return proof;
    }

    private static String credentialDomain(String environment) {
        // 2026-09-04 安全收口（可疑点 1）：原三字面量口径下中间环境（STAGING/PRE 等）
        // 被当 TEST 跳过生产交付闸门——统一为 EnvironmentDomains 白名单 fail-closed。
        return EnvironmentDomains.credentialDomainOf(environment);
    }

    private InfrastructureConnectionListVO discover(InfrastructureConnectionQuery query,
                                                    DiscoveryKey key,
                                                    long cacheSeconds) {
        return discover(query, key, cacheSeconds, ignored -> { });
    }

    /**
     * SNAP-01/02: the published database snapshot is the fact source. A valid
     * L1 entry wins, then the durable published snapshot warms L1, and only
     * when both are empty does the service fall back to external discovery.
     */
    private InfrastructureConnectionListVO snapshotFromFactsOrDiscovery(
            InfrastructureConnectionQuery query, DiscoveryKey key, long cacheSeconds) {
        java.util.Optional<CachedSnapshot> published = safeLoadPublished(expiresAt(cacheSeconds));
        if (published.isPresent()) {
            cache.put(key, published.get());
            return cachedView(published.get().getList());
        }
        return discover(query, key, cacheSeconds);
    }

    private java.util.Optional<CachedSnapshot> safeLoadPublished(Instant l1ExpiresAt) {
        try {
            java.util.Optional<CachedSnapshot> loaded = snapshotStore.loadPublished(l1ExpiresAt);
            markStoreSuccess();
            return loaded;
        } catch (RuntimeException exception) {
            // SNAP-05: a durable-store outage must not block discovery; log a
            // safe error code only, never the failure payload.
            log.error("INFRA_SNAPSHOT_RESTORE_FAILED");
            return java.util.Optional.empty();
        }
    }

    /**
     * CONN-14/16/17: after a restart the published snapshot still resolves
     * reveal/copy/verification-history locators without requiring a list call.
     */
    private SourceLocator requireLocator(String connectionId, Instant now) {
        java.util.Optional<SourceLocator> cached = cache.findLocator(connectionId, now);
        if (cached.isPresent()) {
            return cached.get();
        }
        return findPublishedLocatorSafely(connectionId)
                .orElseThrow(() -> new BizException(CONNECTION_EXPIRED));
    }

    private java.util.Optional<SourceLocator> findPublishedLocatorSafely(String connectionId) {
        try {
            return snapshotStore.findPublishedLocator(connectionId);
        } catch (RuntimeException exception) {
            log.error("INFRA_PUBLISHED_LOCATOR_LOOKUP_FAILED");
            return java.util.Optional.empty();
        }
    }

    private SourceWork resolveSource(SourceLocator source,
                                     String snapshotVersion,
                                     Instant refreshTime) {
        long started = System.nanoTime();
        InfrastructureSourceMetadata metadata = sourceMetadataEnricher.enrich(source);
        try {
            if ("UNKNOWN".equals(source.getProductType())) {
                return SourceWork.success(source, metadata,
                        metadataOnly(source, metadata, "UNKNOWN", UNSUPPORTED_WARNING,
                                snapshotVersion, refreshTime), elapsedMillis(started));
            }
            if (!RESOLVABLE_PRODUCTS.contains(source.getProductType())) {
                return SourceWork.success(source, metadata,
                        metadataOnly(source, metadata, "METADATA_ONLY", METADATA_ONLY_WARNING,
                                snapshotVersion, refreshTime), elapsedMillis(started));
            }
            InfrastructureConnectionVO candidate = resolver.withResolvedConnection(source, resolved -> {
                PermissionProofFact proof = degradeLegacyReadWriteProof(
                        storedProof(source.getConnectionId(),
                                credentialDomain(metadata.getEnvironment()),
                                resolved.getPrincipalSummary(), refreshTime), resolved);
                InfrastructureSecretCapabilities secretCapabilities = secretAccessPolicy.capabilitiesFor(
                        resolved, proof, metadata.getEnvironment(), refreshTime);
                InfrastructureConnectionCapabilities capabilities = capabilityClassifier.classify(
                        resolved, metadata, secretCapabilities, proof, refreshTime);
                InfrastructureConnectionVO masked = resolved.toMaskedView(secretCapabilities, metadata,
                        capabilities, snapshotVersion, refreshTime);
                return restoreVerification(resolved, masked, refreshTime);
            });
            return SourceWork.success(source, metadata, candidate, elapsedMillis(started));
        } catch (BizException exception) {
            return SourceWork.failure(source, metadata, exception, elapsedMillis(started));
        }
    }

    private SourceWork resolveWithBulkhead(SourceLocator source,
                                            String snapshotVersion,
                                            Instant refreshTime) {
        discoveryBulkhead.acquirePermission();
        try {
            return resolveSource(source, snapshotVersion, refreshTime);
        } finally {
            discoveryBulkhead.releasePermission();
        }
    }

    private InfrastructureConnectionVO staleCarryForward(
            InfrastructureConnectionVO previous,
            InfrastructureConnectionParseException parseFailure,
            BizException exception,
            String snapshotVersion) {
        return previous.toBuilder()
                .snapshotVersion(snapshotVersion)
                .stale(true)
                .permissionProofStatus(previous.getPermissionProofStatus() == null
                        ? "UNPROVEN" : previous.getPermissionProofStatus())
                .platformActionProfile(InfrastructureConnectionCapabilities
                        .PLATFORM_ACTION_PROFILE_OBSERVE_ONLY)
                .credentialHandoffProfile(previous.getCredentialHandoffProfile() == null
                        ? "NONE" : previous.getCredentialHandoffProfile())
                .warning(parseFailure == null ? previous.getWarning() : safeParseWarning(exception))
                .parserType(parseFailure == null ? previous.getParserType()
                        : parseFailure.getParserType())
                .observedFieldNames(parseFailure == null ? previous.getObservedFieldNames()
                        : parseFailure.getObservedFieldNames())
                .reasonCode(parseFailure == null ? "SOURCE_REFRESH_FAILED"
                        : parseFailure.getReasonCode())
                .build();
    }

    private static long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private record SourceWork(SourceLocator source,
                              InfrastructureSourceMetadata metadata,
                              InfrastructureConnectionVO candidate,
                              BizException failure,
                              long durationMillis) {
        private static SourceWork success(SourceLocator source,
                                          InfrastructureSourceMetadata metadata,
                                          InfrastructureConnectionVO candidate,
                                          long durationMillis) {
            return new SourceWork(source, metadata, candidate, null, durationMillis);
        }

        private static SourceWork failure(SourceLocator source,
                                          InfrastructureSourceMetadata metadata,
                                          BizException failure,
                                          long durationMillis) {
            return new SourceWork(source, metadata, null, failure, durationMillis);
        }

        private boolean failed() {
            return failure != null;
        }
    }

    private InfrastructureConnectionListVO discover(
            InfrastructureConnectionQuery query,
            DiscoveryKey key,
            long cacheSeconds,
            java.util.function.Consumer<InfrastructureConnectionRefreshProgress> progressObserver) {
        Instant refreshTime = clock.instant();
        String snapshotVersion = snapshotVersion(refreshTime);
        java.util.Optional<CachedSnapshot> previousSnapshot = cache.get(key, refreshTime);
        Map<String, InfrastructureConnectionVO> previousRecords = previousSnapshot
                .map(snapshot -> snapshot.getList().getRecords().stream().collect(
                        java.util.stream.Collectors.toMap(
                                InfrastructureConnectionVO::getConnectionId,
                                Function.identity(),
                                (left, right) -> left,
                                LinkedHashMap::new)))
                .orElseGet(LinkedHashMap::new);
        List<InfrastructureConnectionVO> candidates = new ArrayList<>();
        Map<String, SourceLocator> candidateLocators = new LinkedHashMap<>();
        Map<String, InfrastructureSourceMetadata> sourceMetadata = new LinkedHashMap<>();
        Set<String> warnings = new LinkedHashSet<>();
        Set<String> failedConnectionIds = new LinkedHashSet<>();
        Set<String> staleConnectionIds = new LinkedHashSet<>();
        // T16：每源处理耗时（循环顶起点，continue/循环底各出口记录）
        Map<String, Long> sourceDurationsMillis = new LinkedHashMap<>();
        List<SourceLocator> discoveredSources = resolver.discoverSources(query, warnings::add);
        List<SourceLocator> matchingSources = discoveredSources.stream()
                .filter(source -> matches(query, source))
                .collect(java.util.stream.Collectors.toList());
        matchingSources = matchingSources.stream()
                .sorted(java.util.Comparator.comparing(SourceLocator::getConnectionId))
                .toList();
        for (SourceLocator source : matchingSources) {
            if (candidateLocators.putIfAbsent(source.getConnectionId(), source) != null) {
                throw new BizException(DISCOVERY_FAILURE);
            }
        }
        List<java.util.concurrent.Future<SourceWork>> works = matchingSources.stream()
                .map(source -> DISCOVERY_EXECUTOR.submit(() -> resolveWithBulkhead(
                        source, snapshotVersion, refreshTime)))
                .toList();
        int processedSources = 0;
        for (int index = 0; index < matchingSources.size(); index++) {
            SourceLocator source = matchingSources.get(index);
            SourceWork work;
            try {
                work = works.get(index).get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                works.forEach(future -> future.cancel(true));
                throw new BizException(DISCOVERY_FAILURE);
            } catch (java.util.concurrent.ExecutionException failed) {
                Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                if (cause instanceof RuntimeException
                        && !(cause instanceof io.github.resilience4j.bulkhead.BulkheadFullException)) {
                    throw (RuntimeException) cause;
                }
                work = SourceWork.failure(source, sourceMetadataEnricher.enrich(source),
                        cause instanceof BizException ? (BizException) cause
                                : new BizException(DISCOVERY_FAILURE, cause), 0L);
            }
            InfrastructureSourceMetadata metadata = work.metadata();
            sourceMetadata.put(source.getConnectionId(), metadata);
            emitSourceProgress(progressObserver, source, metadata, "RUNNING",
                    processedSources, matchingSources.size(), null);
            if (work.candidate() != null) {
                candidates.add(work.candidate());
            }
            if (work.failed()) {
                InfrastructureConnectionVO previous = previousRecords.get(source.getConnectionId());
                BizException exception = work.failure();
                InfrastructureConnectionParseException parseFailure =
                        exception instanceof InfrastructureConnectionParseException
                                ? (InfrastructureConnectionParseException) exception : null;
                String failureReasonCode = parseFailure == null ? "CONFIG_VALUE_INVALID"
                        : parseFailure.getReasonCode();
                if ("ENVIRONMENT_NOT_CONFIGURED".equals(failureReasonCode)) {
                    candidates.add(metadataOnly(source, metadata, "METADATA_ONLY", null,
                            snapshotVersion, refreshTime, parseFailure.getParserType(),
                            parseFailure.getObservedFieldNames(), failureReasonCode));
                } else {
                    if (previous == null) {
                        candidates.add(metadataOnly(source, metadata, "ERROR",
                                safeParseWarning(exception), snapshotVersion, refreshTime,
                                parseFailure == null ? null : parseFailure.getParserType(),
                                parseFailure == null ? Collections.emptyList()
                                        : parseFailure.getObservedFieldNames(), failureReasonCode));
                    } else {
                        candidates.add(staleCarryForward(previous, parseFailure, exception,
                                snapshotVersion));
                        staleConnectionIds.add(source.getConnectionId());
                    }
                    failedConnectionIds.add(source.getConnectionId());
                    warnings.add(PARSE_WARNING);
                }
            }
            processedSources++;
            emitSourceProgress(progressObserver, source, metadata,
                    work.failed() && !"ENVIRONMENT_NOT_CONFIGURED".equals(
                            work.failure() instanceof InfrastructureConnectionParseException
                                    ? ((InfrastructureConnectionParseException) work.failure())
                                    .getReasonCode() : null)
                            ? "FAILED" : "COMPLETED", processedSources,
                    matchingSources.size(), work.failed() ? "SOURCE_REFRESH_FAILED" : null);
            sourceDurationsMillis.put(source.getConnectionId(), work.durationMillis());
        }
        if (!matchingSources.isEmpty()
                && failedConnectionIds.size() == matchingSources.size()
                && previousSnapshot.isPresent()) {
            // SNAP-07: the all-failed early-exit keeps serving the previous
            // snapshot but still records the failed attempt durably.
            persistSourceStates(sourceStatuses(candidateLocators, sourceMetadata,
                    previousRecords, failedConnectionIds, staleConnectionIds, refreshTime,
                    sourceDurationsMillis));
            return cachedView(previousSnapshot.get().getList());
        }
        if (candidates.size() != candidateLocators.size()) {
            throw new BizException(DISCOVERY_FAILURE);
        }
        List<InfrastructureConnectionVO> records = candidates.stream()
                .filter(record -> matches(query, record))
                .collect(java.util.stream.Collectors.toList());
        Map<String, SourceLocator> locators = new LinkedHashMap<>();
        for (InfrastructureConnectionVO record : records) {
            locators.put(record.getConnectionId(), candidateLocators.get(record.getConnectionId()));
        }
        Instant expiresAt = expiresAt(cacheSeconds);
        InfrastructureConnectionListVO result = new InfrastructureConnectionListVO(
                records, query.isIncludeOptions() ? options(candidates) : null,
                new ArrayList<>(warnings), expiresAt, false,
                snapshotVersion, refreshTime, refreshTime,
                sourceStatuses(candidateLocators, sourceMetadata, previousRecords,
                        failedConnectionIds, staleConnectionIds, refreshTime,
                        sourceDurationsMillis));
        // SNAP-07: the same safe status objects fed to the progress stream are
        // persisted so a restart never loses per-source attempt/success facts.
        persistSourceStates(result.getSourceStatuses());
        // SNAP-04: publication precedes the L1 replacement; a failed publication
        // never removes the previous snapshot from L1 or the database.
        try {
            snapshotStore.publish(result, locators, expiresAt);
        } catch (RuntimeException exception) {
            log.error("INFRA_SNAPSHOT_PUBLISH_FAILED snapshotVersion={} reason={}",
                    snapshotVersion, safePublishFailureReason(exception));
            if (previousSnapshot.isPresent()) {
                return cachedView(previousSnapshot.get().getList());
            }
            java.util.Optional<CachedSnapshot> published = safeLoadPublished(expiresAt);
            if (published.isPresent()) {
                cache.put(key, published.get());
                return cachedView(published.get().getList());
            }
            throw new BizException(SNAPSHOT_PUBLISH_FAILED, exception);
        }
        cache.put(key, new CachedSnapshot(result, locators, expiresAt));
        return result;
    }

    private InfrastructureConnectionVO restoreVerification(
            io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection resolved,
            InfrastructureConnectionVO record,
            Instant refreshTime) {
        if (verificationAuditService == null
                || record.isStale()
                || !"SUCCESS".equals(record.getParseStatus())) {
            return record;
        }
        return verificationAuditService.restore(resolved, refreshTime)
                .map(restored -> record.toBuilder()
                        .connectivityStatus(restored.getConnectivityStatus())
                        .reasonCode(restored.getReasonCode())
                        .lastVerifiedAt(restored.getVerifiedAt())
                        .latencyMs(restored.getLatencyMs())
                        .verificationOrigin("RECENT_AUDIT")
                        .verificationReusableUntil(restored.getReusableUntil())
                        .build())
                .orElse(record);
    }

    private void emitSourceProgress(
            java.util.function.Consumer<InfrastructureConnectionRefreshProgress> observer,
            SourceLocator source,
            InfrastructureSourceMetadata metadata,
            String status,
            int completed,
            int total,
            String reasonCode) {
        if (observer == null) {
            return;
        }
        String instance = metadata == null || metadata.getInstanceName() == null
                ? source.getInstanceName() : metadata.getInstanceName();
        String displayName = String.join(" / ", Arrays.asList(
                safeProgressPart(instance),
                safeProgressPart(source.getNamespace()),
                safeProgressPart(source.getDataId())));
        observer.accept(new InfrastructureConnectionRefreshProgress(
                "READ_CONTENT", status, completed, total,
                source.getConnectionSourceKey(), displayName, reasonCode,
                completed + "/" + total + " sources processed"));
    }

    private String safeProgressPart(String value) {
        return value == null || value.trim().isEmpty() ? "-" : value.trim();
    }

    /**
     * SNAP-07/SNAP-08: durable per-source state is best-effort; a persistence
     * failure is isolated per source and never aborts discovery. Only the safe
     * error code and boundary key reach the log.
     */
    private void persistSourceStates(List<InfrastructureConnectionSourceStatusVO> statuses) {
        for (InfrastructureConnectionSourceStatusVO status : statuses) {
            try {
                snapshotStore.updateSourceState(status);
            } catch (RuntimeException exception) {
                log.error("INFRA_SOURCE_STATE_PERSIST_FAILED sourceKey={}",
                        status.getSourceKey());
            }
        }
    }

    /**
     * SAFE-11: only the codec's own rejection messages (reason code plus field
     * label, never a raw value) may reach the log verbatim; every other
     * failure is reduced to its exception class name so database or driver
     * messages cannot leak configuration content.
     */
    private static String safePublishFailureReason(RuntimeException exception) {
        String message = exception.getMessage();
        if (message != null
                && message.startsWith("Infrastructure snapshot payload rejected:")) {
            return message;
        }
        return exception.getClass().getSimpleName();
    }

    private InfrastructureConnectionVO metadataOnly(SourceLocator source,
                                                    InfrastructureSourceMetadata metadata,
                                                    String parseStatus,
                                                    String warning,
                                                    String snapshotVersion,
                                                    Instant sourceUpdatedAt) {
        return metadataOnly(source, metadata, parseStatus, warning, snapshotVersion,
                sourceUpdatedAt, null, Collections.emptyList(), null);
    }

    private InfrastructureConnectionVO metadataOnly(SourceLocator source,
                                                    InfrastructureSourceMetadata metadata,
                                                    String parseStatus,
                                                    String warning,
                                                    String snapshotVersion,
                                                    Instant sourceUpdatedAt,
                                                    String parserType,
                                                    List<String> observedFieldNames,
                                                    String parseFailureReasonCode) {
        io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection synthetic =
                new io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection(
                        source, source.getDataId(), null, null, SecretState.UNSUPPORTED,
                        parseStatus, warning, Collections.emptyMap(), Collections.emptyMap(),
                        Collections.emptyMap());
        InfrastructureConnectionCapabilities capabilities = capabilityClassifier.classify(
                synthetic, metadata, InfrastructureSecretCapabilities.empty());
        if ("ERROR".equals(parseStatus) || parseFailureReasonCode != null) {
            capabilities = new InfrastructureConnectionCapabilities(
                    capabilities.getArchitectureType(),
                    "ERROR".equals(parseStatus)
                            ? "RESTRICTED" : capabilities.getAccessMode(),
                    capabilities.getConnectivityStatus(),
                    parseFailureReasonCode == null
                            ? "CONFIG_VALUE_INVALID" : parseFailureReasonCode,
                    capabilities.getAllowedExportFormats(), capabilities.getAllowedActions());
        }
        return InfrastructureConnectionVO.builder()
                .connectionId(source.getConnectionId())
                .regionId(source.getRegionId())
                .instanceId(source.getInstanceId())
                .instanceName(metadata.getInstanceName())
                .namespace(source.getNamespace())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .configFormat(source.getConfigFormat())
                .category(source.getCategory())
                .productType(source.getProductType())
                .displayName(ConnectionDisplayName.of(source))
                .secretState(SecretState.UNSUPPORTED)
                .parseStatus(parseStatus)
                .warning(warning)
                .parserType(parserType)
                .observedFieldNames(observedFieldNames)
                .detailFields(Collections.emptyMap())
                .environment(metadata.getEnvironment())
                .providerType(metadata.getProviderType())
                .nacosServerAddress(metadata.getNacosServerAddress())
                .namespaceId(metadata.getNamespaceId())
                .namespaceName(metadata.getNamespaceName())
                .architectureType(capabilities.getArchitectureType())
                .accessMode(capabilities.getAccessMode())
                .connectivityStatus(capabilities.getConnectivityStatus())
                // SAFE-07/SAFE-08: metadata-only and parse-failure records keep the
                // constant platform profile and a fail-closed handoff verdict.
                .permissionProofStatus(capabilities.getPermissionProofStatus())
                .platformActionProfile(capabilities.getPlatformActionProfile())
                .credentialHandoffProfile(capabilities.getCredentialHandoffProfile())
                .reasonCode(capabilities.getReasonCode())
                .snapshotVersion(snapshotVersion)
                .sourceUpdatedAt(sourceUpdatedAt)
                .stale(false)
                .allowedExportFormats(capabilities.getAllowedExportFormats())
                .allowedActions(capabilities.getAllowedActions())
                .build();
    }

    private void requireResolvableProduct(SourceLocator source, boolean reveal) {
        if (!RESOLVABLE_PRODUCTS.contains(source.getProductType())) {
            if ("UNKNOWN".equals(source.getProductType())) {
                throw new BizException(UNSUPPORTED_WARNING);
            }
            throw new BizException(reveal ? "秘密字段不可用" : "复制格式不受支持");
        }
    }

    private String safeParseWarning(BizException exception) {
        String message = exception.getMessage();
        // 20260923 中间件连接体检：解析异常自带 reasonCode（MILVUS_HOST_EMPTY 等 30 个
        // 白名单码），健康叙事层已有维护人可执行的精确文案——优先透传，别让 default
        // 兜底吞成「连接配置结构暂未适配」（产线实证：uat milvus host 未配置，
        // 真因「补齐 host」不可见）。⚠CONFIG_VALUE_INVALID 是白名单兜底码、其叙事
        // 本就是笼统排查语气，须排除以让位给既有的 message 精确映射。
        if (exception instanceof InfrastructureConnectionParseException) {
            String reasonCode = ((InfrastructureConnectionParseException) exception).getReasonCode();
            if (!"CONFIG_VALUE_INVALID".equals(reasonCode)) {
                String narrative = InfrastructureHealthNarrative.reasonText(reasonCode);
                if (narrative != null && !narrative.trim().isEmpty()) {
                    return narrative;
                }
            }
        }
        if (message == null) {
            return "连接配置结构暂未适配";
        }
        switch (message) {
            case "数据库连接地址类型不匹配":
                return "未找到与产品匹配的数据库连接地址";
            case "数据库只读连接配置格式不正确":
                return "只读数据库连接字段不完整或格式不正确";
            case "数据库读写连接字段不完整或格式不正确":
                return "读写数据库连接字段不完整或格式不正确";
            case "数据库连接元数据格式不正确":
                return "数据库账号元数据格式不正确";
            case "Elasticsearch连接地址格式不正确":
                return "Elasticsearch 连接地址缺失或格式不正确";
            case "Redis连接地址格式不正确":
                return "Redis 连接地址缺失或格式不正确";
            case "Kafka连接地址格式不正确":
                return "Kafka Broker 地址缺失或格式不正确";
            case "Kafka连接元数据格式不正确":
                return "Kafka 账号元数据格式不正确";
            case "Kafka JAAS配置格式不正确":
                return "Kafka JAAS 配置格式不正确";
            case "RocketMQ连接地址格式不正确":
                return "RocketMQ NameServer 地址缺失或格式不正确";
            case "RocketMQ连接元数据格式不正确":
                return "RocketMQ 账号元数据格式不正确";
            case "配置文件过大":
            case "配置键重复":
            case "配置结构不受支持":
            case "配置格式不受支持":
            case "配置文件解析失败":
            case "配置结构层级过深":
                return message;
            default:
                return "连接配置结构暂未适配";
        }
    }

    private InfrastructureConnectionOptionsVO options(
            List<InfrastructureConnectionVO> candidates) {
        return new InfrastructureConnectionOptionsVO(
                properties.getRegions(),
                properties.getInstances(),
                properties.getNamespaces(),
                properties.getGroups(),
                CATEGORIES,
                PRODUCT_TYPES,
                optionValues(candidates, InfrastructureConnectionVO::getEnvironment),
                optionValues(candidates, InfrastructureConnectionVO::getProviderType),
                optionValues(candidates, InfrastructureConnectionVO::getArchitectureType),
                optionValues(candidates, InfrastructureConnectionVO::getAccessMode),
                optionValues(candidates, InfrastructureConnectionVO::getParseStatus),
                optionValues(candidates, InfrastructureConnectionVO::getConnectivityStatus),
                exportFormats(candidates));
    }

    private InfrastructureConnectionListVO cachedView(InfrastructureConnectionListVO cached) {
        return new InfrastructureConnectionListVO(
                cached.getRecords(), cached.getOptions(), cached.getWarnings(),
                cached.getCacheExpiresAt(), true, cached.getSnapshotVersion(),
                cached.getLastAttemptAt(), cached.getLastSuccessfulRefreshAt(),
                cached.getSourceStatuses());
    }

    // Task 8：project(fullSnapshot, query) 内存过滤已退役（list/refresh 改投影检索）。
    // matches 系列保留：discovery 候选过滤（matches(query, source/record)）与批量选择
    // 解析（InfrastructureBatchSelectionResolver 全维度筛选语义）仍依赖内存匹配。

    private DiscoveryKey key(InfrastructureConnectionQuery query) {
        return new DiscoveryKey(
                query.getRegions(), query.getInstances(), query.getNamespaces(), query.getGroups(),
                query.getCategories(), query.getProductTypes(), query.getEnvironments(),
                query.getProviderTypes(), query.getArchitectureTypes(), query.getAccessModes(),
                query.getParseStatuses(), query.getConnectivityStatuses(),
                query.getExportFormats(), query.getKeyword());
    }

    private boolean matches(InfrastructureConnectionQuery query, SourceLocator source) {
        return matches(query.getRegions(), source.getRegionId())
                && matches(query.getInstances(), source.getInstanceName())
                && matches(query.getNamespaces(), source.getNamespace())
                && matches(query.getGroups(), source.getGroup())
                && matches(query.getCategories(), source.getCategory())
                && matches(query.getProductTypes(), source.getProductType())
                && matchesKeyword(query.getKeyword(), source);
    }

    /**
     * 全维度内存匹配（旧 list/project 契约语义保留）：discovery 记录过滤与批量选择
     * 解析（InfrastructureBatchSelectionResolver）共用；static 化供同包复用——
     * 服务端分页新契约（connectionWhere）仅覆盖投影可下推维度，批量选择的
     * regions/instances/namespaces/groups/accessModes/exportFormats 筛选语义依赖本方法。
     */
    static boolean matches(InfrastructureConnectionQuery query, InfrastructureConnectionVO record) {
        return matches(query.getRegions(), record.getRegionId())
                && matches(query.getInstances(), record.getInstanceName())
                && matches(query.getNamespaces(), record.getNamespace())
                && matches(query.getGroups(), record.getGroup())
                && matches(query.getCategories(), record.getCategory())
                && matches(query.getProductTypes(), record.getProductType())
                && matchesKeyword(query.getKeyword(), record)
                && matches(query.getEnvironments(), record.getEnvironment())
                && matches(query.getProviderTypes(), record.getProviderType())
                && matches(query.getArchitectureTypes(), record.getArchitectureType())
                && matches(query.getAccessModes(), record.getAccessMode())
                && matches(query.getParseStatuses(), record.getParseStatus())
                && matches(query.getConnectivityStatuses(), record.getConnectivityStatus())
                && matchesAny(query.getExportFormats(), record.getAllowedExportFormats());
    }

    private static boolean matches(List<String> filters, String value) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }
        String normalized = normalize(value);
        return filters.stream().anyMatch(filter -> normalize(filter).equals(normalized));
    }

    private static boolean matchesAny(List<String> filters, List<String> values) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }
        if (values == null || values.isEmpty()) {
            return false;
        }
        return filters.stream().anyMatch(filter -> values.stream()
                .anyMatch(value -> normalize(filter).equals(normalize(value))));
    }

    private List<String> optionValues(
            List<InfrastructureConnectionVO> records,
            Function<InfrastructureConnectionVO, String> extractor) {
        List<String> values = records.stream()
                .map(extractor)
                .filter(value -> value != null && !value.trim().isEmpty())
                .distinct()
                .sorted()
                .collect(java.util.stream.Collectors.toList());
        return Collections.unmodifiableList(values);
    }

    private List<String> exportFormats(List<InfrastructureConnectionVO> records) {
        List<String> formats = records.stream()
                .flatMap(record -> record.getAllowedExportFormats().stream())
                .filter(value -> value != null && !value.trim().isEmpty())
                .distinct()
                .sorted()
                .collect(java.util.stream.Collectors.toList());
        return Collections.unmodifiableList(formats);
    }

    private List<InfrastructureConnectionSourceStatusVO> sourceStatuses(
            Map<String, SourceLocator> locators,
            Map<String, InfrastructureSourceMetadata> metadataByConnectionId,
            Map<String, InfrastructureConnectionVO> previousRecords,
            Set<String> failedConnectionIds,
            Set<String> staleConnectionIds,
            Instant refreshTime,
            Map<String, Long> sourceDurationsMillis) {
        Map<String, List<SourceLocator>> sourcesByBoundary = new LinkedHashMap<>();
        for (SourceLocator source : locators.values()) {
            InfrastructureSourceMetadata metadata =
                    metadataByConnectionId.get(source.getConnectionId());
            sourcesByBoundary.computeIfAbsent(
                    sourceStatusKey(source, metadata), ignored -> new ArrayList<>())
                    .add(source);
        }

        List<InfrastructureConnectionSourceStatusVO> statuses = new ArrayList<>();
        for (Map.Entry<String, List<SourceLocator>> entry : sourcesByBoundary.entrySet()) {
            List<SourceLocator> sources = entry.getValue();
            SourceLocator source = sources.get(0);
            InfrastructureSourceMetadata metadata =
                    metadataByConnectionId.get(source.getConnectionId());
            boolean configured = metadata != null && metadata.getReasonCode() == null;
            int failedCount = 0;
            boolean stale = false;
            Instant lastSuccessfulAt = null;
            long boundaryDurationMillis = 0L;
            for (SourceLocator candidate : sources) {
                if (failedConnectionIds.contains(candidate.getConnectionId())) {
                    failedCount++;
                }
                stale = stale || staleConnectionIds.contains(candidate.getConnectionId());
                // T16：boundary 耗时取组内各源最长（单源 boundary 即该源耗时）
                boundaryDurationMillis = Math.max(boundaryDurationMillis,
                        sourceDurationsMillis.getOrDefault(candidate.getConnectionId(), 0L));
                InfrastructureConnectionVO previous =
                        previousRecords.get(candidate.getConnectionId());
                if (previous != null && previous.getSourceUpdatedAt() != null
                        && (lastSuccessfulAt == null
                        || previous.getSourceUpdatedAt().isAfter(lastSuccessfulAt))) {
                    lastSuccessfulAt = previous.getSourceUpdatedAt();
                }
            }
            boolean available = failedCount < sources.size();
            if (available || lastSuccessfulAt == null) {
                lastSuccessfulAt = refreshTime;
            }
            String reasonCode = failedCount == sources.size()
                    ? "SOURCE_REFRESH_FAILED"
                    : (failedCount > 0 ? null
                            : (metadata == null ? "SOURCE_METADATA_NOT_CONFIGURED"
                                    : metadata.getReasonCode()));
            statuses.add(new InfrastructureConnectionSourceStatusVO(
                    entry.getKey(),
                    sourceStatusDisplayName(source, metadata),
                    configured,
                    available,
                    stale,
                    refreshTime,
                    lastSuccessfulAt,
                    sources.size(),
                    reasonCode,
                    // 健康域文案随行下发（narrative 单点）；流程域码（SOURCE_REFRESH_FAILED）
                    // 得 null，前端流程文案表兜底。
                    InfrastructureHealthNarrative.reasonText(reasonCode),
                    boundaryDurationMillis));
        }
        return statuses;
    }

    /** T16：记录单源处理耗时（纳秒起点→毫秒落盘）。 */
    private static void recordSourceDuration(
            Map<String, Long> durationsMillis, SourceLocator source, long startedNanos) {
        durationsMillis.put(source.getConnectionId(),
                Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L));
    }

    private String sourceStatusKey(
            SourceLocator source, InfrastructureSourceMetadata metadata) {
        return String.join("|", Arrays.asList(
                normalize(metadata == null ? null : metadata.getProviderType()),
                normalize(metadata == null ? null : metadata.getEnvironment()),
                normalize(source.getRegionId()),
                normalize(source.getInstanceId()),
                normalize(source.getNamespaceId())));
    }

    private String sourceStatusDisplayName(
            SourceLocator source, InfrastructureSourceMetadata metadata) {
        List<String> parts = new ArrayList<>();
        if (metadata != null && !normalize(metadata.getProviderType()).isEmpty()) {
            parts.add(metadata.getProviderType());
        }
        String instanceName = metadata == null
                ? source.getInstanceName() : metadata.getInstanceName();
        if (!normalize(instanceName).isEmpty()) {
            parts.add(instanceName);
        }
        String namespaceName = metadata == null
                ? source.getNamespace() : metadata.getNamespaceName();
        if (!normalize(namespaceName).isEmpty()) {
            parts.add(namespaceName);
        }
        return String.join(" / ", parts);
    }

    private String snapshotVersion(Instant refreshTime) {
        try {
            return "snapshot-" + SNAPSHOT_TIME.format(refreshTime)
                    + "-" + snapshotSequence.incrementAndGet();
        } catch (DateTimeException | ArithmeticException exception) {
            throw new BizException(INVALID_TTL);
        }
    }

    private static boolean matchesKeyword(String keyword, SourceLocator source) {
        String normalized = normalize(keyword);
        return normalized.isEmpty()
                || contains(source.getRegionId(), normalized)
                || contains(source.getInstanceName(), normalized)
                || contains(source.getNamespace(), normalized)
                || contains(source.getGroup(), normalized)
                || contains(source.getDataId(), normalized)
                || contains(source.getCategory(), normalized)
                || contains(source.getProductType(), normalized);
    }

    private static boolean matchesKeyword(String keyword, InfrastructureConnectionVO record) {
        String normalized = normalize(keyword);
        return normalized.isEmpty()
                || contains(record.getRegionId(), normalized)
                || contains(record.getInstanceName(), normalized)
                || contains(record.getNamespace(), normalized)
                || contains(record.getNamespaceId(), normalized)
                || contains(record.getNamespaceName(), normalized)
                || contains(record.getGroup(), normalized)
                || contains(record.getDataId(), normalized)
                || contains(record.getDisplayName(), normalized)
                || contains(record.getCategory(), normalized)
                || contains(record.getProductType(), normalized);
    }

    private static boolean contains(String value, String keyword) {
        return normalize(value).contains(keyword);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private long cacheSeconds() {
        return positiveTtl(properties.getCacheSeconds());
    }

    private long revealSeconds() {
        return positiveTtl(properties.getRevealSeconds());
    }

    private long positiveTtl(int seconds) {
        if (seconds <= 0) {
            throw new BizException(INVALID_TTL);
        }
        return seconds;
    }

    private Instant expiresAt(long seconds) {
        try {
            return clock.instant().plusSeconds(seconds);
        } catch (DateTimeException | ArithmeticException exception) {
            throw new BizException(INVALID_TTL);
        }
    }

    private <T> T coordinated(DiscoveryKey key, Supplier<T> action) {
        LockRef ref = acquire(key);
        try {
            return action.get();
        } finally {
            release(key, ref);
        }
    }

    private LockRef acquire(DiscoveryKey key) {
        LockRef ref = acquireRef(key);
        ref.lock.lock();
        return ref;
    }

    private void release(DiscoveryKey key, LockRef ref) {
        releaseRef(key, ref);
    }

    private static final class LockRef {
        private final ReentrantLock lock = new ReentrantLock();
        private final AtomicInteger references = new AtomicInteger();
    }
}

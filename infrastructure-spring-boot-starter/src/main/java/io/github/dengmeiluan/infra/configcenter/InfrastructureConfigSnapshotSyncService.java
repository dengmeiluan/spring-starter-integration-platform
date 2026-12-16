package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore.DependencyEdge;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.Semaphore;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 脱敏配置快照与依赖图增量同步服务。
 *
 * <p>极致性能与安全红线：
 * <ul>
 *   <li>先走 {@link InfrastructureConfigSnapshotStore#listMd5Index()} Index-Only Scan 比对 MD5，
 *       仅拉取新增或变更的配置原文（全环境 ~1,351 条稳态同步几乎零拉取、零死元组写）；</li>
 *   <li>原文仅在内存瞬态提取纯安全主机（{@link ConfigSafeHostExtractor}）并经
 *       {@link ConfigSecretMasker#mask(String, McpCredentialScope)} 强制打码后丢弃，PG 永不落明文凭据；</li>
 *   <li>写操作（publish/delete/rollback）后单条即时同步，定时 300s 兜底，支持 10s 冷却的手动触发。</li>
 * </ul>
 */
public class InfrastructureConfigSnapshotSyncService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureConfigSnapshotSyncService.class);

    private static final int FETCH_CONCURRENCY = 4;
    private static final long MANUAL_COOLDOWN_MS = 10_000L;
    private static final String DISTRIBUTED_LOCK_NAME = "infra-config-snapshot-sync";
    private static final SimpleLock NOOP_LOCK = () -> { };

    public interface NacosSnapshotSource {
        List<InfrastructureConfigNamespaceVO> listNamespaces();

        List<InfrastructureConfigEntryVO> listAllConfigs(String namespaceId);

        InfrastructureConfigContentVO fetchRawConfig(String namespaceId, String group, String dataId);
    }

    public static final class SyncReport {
        private final int scanned;
        private final int upserted;
        private final int deleted;
        private final int failed;
        private final long durationMs;

        public SyncReport(int scanned, int upserted, int deleted, int failed, long durationMs) {
            this.scanned = scanned;
            this.upserted = upserted;
            this.deleted = deleted;
            this.failed = failed;
            this.durationMs = durationMs;
        }

        public int getScanned() { return scanned; }
        public int getUpserted() { return upserted; }
        public int getDeleted() { return deleted; }
        public int getFailed() { return failed; }
        public long getDurationMs() { return durationMs; }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("scanned", Integer.valueOf(scanned));
            m.put("upserted", Integer.valueOf(upserted));
            m.put("deleted", Integer.valueOf(deleted));
            m.put("failed", Integer.valueOf(failed));
            m.put("durationMs", Long.valueOf(durationMs));
            return m;
        }
    }

    private final InfrastructureConfigSnapshotStore snapshotStore;
    private final InfrastructureDependencyEdgeStore edgeStore;
    private final NacosSnapshotSource source;
    private final Supplier<List<InfrastructureConnectionVO>> connectionSupplier;
    private final Consumer<List<InfrastructureConfigSnapshotStore.SnapshotRow>> unifiedSearchSync;
    private final Consumer<List<String>> unifiedSearchDelete;

    private final ExecutorService fetchPool;
    private final Semaphore fetchPermits = new Semaphore(FETCH_CONCURRENCY);
    private volatile ScheduledExecutorService scheduler;
    private volatile LockProvider lockProvider;
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final AtomicLong lastSyncedAt = new AtomicLong(0L);
    private final AtomicLong lastAttemptAt = new AtomicLong(0L);
    private final AtomicLong lastManualTriggerAt = new AtomicLong(0L);

    public InfrastructureConfigSnapshotSyncService(
            InfrastructureConfigSnapshotStore snapshotStore,
            InfrastructureDependencyEdgeStore edgeStore,
            NacosSnapshotSource source,
            Supplier<List<InfrastructureConnectionVO>> connectionSupplier,
            Consumer<List<InfrastructureConfigSnapshotStore.SnapshotRow>> unifiedSearchSync) {
        this(snapshotStore, edgeStore, source, connectionSupplier, unifiedSearchSync, null);
    }

    public InfrastructureConfigSnapshotSyncService(
            InfrastructureConfigSnapshotStore snapshotStore,
            InfrastructureDependencyEdgeStore edgeStore,
            NacosSnapshotSource source,
            Supplier<List<InfrastructureConnectionVO>> connectionSupplier,
            Consumer<List<InfrastructureConfigSnapshotStore.SnapshotRow>> unifiedSearchSync,
            Consumer<List<String>> unifiedSearchDelete) {
        this.snapshotStore = snapshotStore;
        this.edgeStore = edgeStore;
        this.source = source;
        this.connectionSupplier = connectionSupplier;
        this.unifiedSearchSync = unifiedSearchSync;
        this.unifiedSearchDelete = unifiedSearchDelete;
        this.fetchPool = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("infra-cfg-snapshot-sync-", 0).factory());
    }

    /** Optional distributed lock. Directly constructed tests and single-node hosts may omit it. */
    public void setLockProvider(LockProvider lockProvider) {
        this.lockProvider = lockProvider;
    }

    /** 启动后台定时同步（启动延迟 initialDelaySec，默认 15s；周期 intervalSec，默认 300s）。 */
    public synchronized void startScheduler(long initialDelaySec, long intervalSec) {
        if (scheduler != null) {
            return;
        }
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "infra-cfg-snapshot-timer");
            t.setDaemon(true);
            return t;
        });
        long delay = Math.max(1L, initialDelaySec);
        long period = Math.max(30L, intervalSec);
        exec.scheduleWithFixedDelay(() -> {
            try {
                syncIncremental();
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 配置快照定时同步异常（下轮自动重试）：{}", ex.getMessage());
            }
        }, delay, period, TimeUnit.SECONDS);
        this.scheduler = exec;
    }

    @Override
    public void destroy() {
        ScheduledExecutorService s = this.scheduler;
        if (s != null) {
            s.shutdownNow();
            this.scheduler = null;
        }
        fetchPool.shutdown();
        try {
            if (!fetchPool.awaitTermination(10L, TimeUnit.SECONDS)) {
                fetchPool.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fetchPool.shutdownNow();
        }
    }

    /** 手动触发同步（带 10 秒防连点冷却）。 */
    public Map<String, Object> triggerManualSync() {
        long now = System.currentTimeMillis();
        long prev = lastManualTriggerAt.get();
        if (now - prev < MANUAL_COOLDOWN_MS && lastSyncedAt.get() > 0L) {
            Map<String, Object> resp = new LinkedHashMap<String, Object>();
            resp.put("triggered", Boolean.FALSE);
            resp.put("reason", "COOLDOWN");
            resp.put("cooldownRemainingMs", Long.valueOf(MANUAL_COOLDOWN_MS - (now - prev)));
            resp.putAll(getSyncStatus());
            return resp;
        }
        lastManualTriggerAt.set(now);
        SyncReport report = syncIncremental();
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("triggered", Boolean.TRUE);
        resp.put("report", report.toMap());
        resp.putAll(getSyncStatus());
        return resp;
    }

    public Map<String, Object> getSyncStatus() {
        Map<String, Object> status = new LinkedHashMap<String, Object>();
        status.put("lastSyncedAt", Long.valueOf(lastSyncedAt.get()));
        status.put("lastAttemptAt", Long.valueOf(lastAttemptAt.get()));
        status.put("syncing", Boolean.valueOf(syncing.get()));
        try {
            status.put("configCount", Long.valueOf(snapshotStore.countAll()));
            status.put("edgeCount", Long.valueOf(edgeStore.countAll()));
        } catch (RuntimeException ex) {
            status.put("configCount", Long.valueOf(0L));
            status.put("edgeCount", Long.valueOf(0L));
        }
        return status;
    }

    /** 执行一次全命名空间增量 MD5 同步。 */
    public SyncReport syncIncremental() {
        long start = System.currentTimeMillis();
        lastAttemptAt.set(start);
        if (source == null || !syncing.compareAndSet(false, true)) {
            return new SyncReport(0, 0, 0, 0, 0L);
        }
        SimpleLock distributedLock = null;
        try {
            Optional<SimpleLock> acquired = acquireDistributedLock();
            if (!acquired.isPresent()) {
                return new SyncReport(0, 0, 0, 0, 0L);
            }
            distributedLock = acquired.get();
            Map<String, String> existingMd5 = snapshotStore.listMd5Index();
            List<InfrastructureConfigNamespaceVO> namespaces = source.listNamespaces();
            if (namespaces == null || namespaces.isEmpty()) {
                return new SyncReport(0, 0, 0, 0, System.currentTimeMillis() - start);
            }
            List<NamespaceConfigItem> allEntries = new ArrayList<NamespaceConfigItem>();
            Set<String> succeededNamespaces = new HashSet<String>();
            int namespaceFailures = 0;
            for (InfrastructureConfigNamespaceVO ns : namespaces) {
                if (ns == null || ns.getNamespaceId() == null || ns.getNamespaceId().trim().isEmpty()) {
                    continue;
                }
                String nsId = ns.getNamespaceId().trim();
                String env = ns.getEnvironment() != null && !ns.getEnvironment().trim().isEmpty()
                        ? ns.getEnvironment().trim().toLowerCase(Locale.ROOT)
                        : inferEnvironment(nsId, ns.getNamespaceName());
                try {
                    List<InfrastructureConfigEntryVO> entries = source.listAllConfigs(nsId);
                    if (entries == null) {
                        succeededNamespaces.remove(nsId);
                        namespaceFailures++;
                        log.warn("[Infrastructure] 列举命名空间 {} 返回 null，跳过本空间", nsId);
                        continue;
                    }
                    succeededNamespaces.add(nsId);
                    for (InfrastructureConfigEntryVO entry : entries) {
                        if (entry != null && entry.getDataId() != null) {
                            allEntries.add(new NamespaceConfigItem(nsId, env, entry));
                        }
                    }
                } catch (RuntimeException ex) {
                    succeededNamespaces.remove(nsId);
                    namespaceFailures++;
                    log.warn("[Infrastructure] 列举命名空间 {} 配置失败，跳过本空间：{}", nsId, ex.getMessage());
                }
            }

            Set<String> seenKeys = new HashSet<String>(allEntries.size() * 2);
            List<NamespaceConfigItem> changed = new ArrayList<NamespaceConfigItem>();
            for (NamespaceConfigItem item : allEntries) {
                String nsId = item.namespaceId;
                String group = item.entry.getGroup() == null ? "DEFAULT_GROUP" : item.entry.getGroup().trim();
                String dataId = item.entry.getDataId().trim();
                String key = InfrastructureConfigSnapshotStore.SnapshotRow.coordinateKey(nsId, group, dataId);
                seenKeys.add(key);
                String oldMd5 = existingMd5.get(key);
                String newMd5 = item.entry.getMd5() == null ? "" : item.entry.getMd5().trim();
                if (oldMd5 == null || newMd5.isEmpty() || !oldMd5.equals(newMd5)) {
                    changed.add(item);
                }
            }

            ConnectionIndex connIndex = buildConnectionIndex(
                    connectionSupplier == null ? Collections.<InfrastructureConnectionVO>emptyList()
                            : connectionSupplier.get());

            List<InfrastructureConfigSnapshotStore.SnapshotRow> rowsToUpsert =
                    new ArrayList<InfrastructureConfigSnapshotStore.SnapshotRow>();
            Map<String, List<DependencyEdge>> edgesByConfig = new LinkedHashMap<String, List<DependencyEdge>>();
            int failed = namespaceFailures;
            boolean fetchInterrupted = false;

            if (!changed.isEmpty()) {
                List<Callable<ProcessedConfig>> tasks = new ArrayList<Callable<ProcessedConfig>>(changed.size());
                for (final NamespaceConfigItem item : changed) {
                    final String nsId = item.namespaceId;
                    final String group = item.entry.getGroup() == null ? "DEFAULT_GROUP" : item.entry.getGroup().trim();
                    final String dataId = item.entry.getDataId().trim();
                    final String env = item.environment;
                    tasks.add(() -> {
                        fetchPermits.acquire();
                        try {
                            return processSingle(nsId, env, group, dataId,
                                    item.entry.getFormat(), item.entry.getMd5(), connIndex);
                        } finally {
                            fetchPermits.release();
                        }
                    });
                }
                try {
                    List<Future<ProcessedConfig>> futures = fetchPool.invokeAll(tasks);
                    for (Future<ProcessedConfig> f : futures) {
                        try {
                            ProcessedConfig item = f.get();
                            if (item != null) {
                                rowsToUpsert.add(item.row);
                                edgesByConfig.put(item.row.coordinateKey(), item.edges);
                            } else {
                                failed++;
                            }
                        } catch (Exception ex) {
                            failed++;
                        }
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    fetchInterrupted = true;
                    failed++;
                }
            }

            if (!rowsToUpsert.isEmpty()) {
                snapshotStore.upsertBatch(rowsToUpsert);
                for (Map.Entry<String, List<DependencyEdge>> edgeEntry : edgesByConfig.entrySet()) {
                    edgeStore.replaceEdgesForConfig(edgeEntry.getKey(), edgeEntry.getValue());
                }
                if (unifiedSearchSync != null) {
                    try {
                        unifiedSearchSync.accept(rowsToUpsert);
                    } catch (RuntimeException ex) {
                        log.warn("[Infrastructure] 同步 CONFIG 至统一搜索表失败（不影响快照）：{}", ex.getMessage());
                    }
                }
            }

            int deleted = 0;
            List<String> deletedCoordinates = new ArrayList<String>();
            if (!fetchInterrupted) {
                for (String oldKey : existingMd5.keySet()) {
                    String[] parts = oldKey.split("\\|", 3);
                    if (parts.length == 3 && succeededNamespaces.contains(parts[0])
                            && !seenKeys.contains(oldKey)) {
                        int removed = snapshotStore.deleteByCoordinate(parts[0], parts[1], parts[2]);
                        deleted += removed;
                        if (removed > 0) {
                            deletedCoordinates.add(InfrastructureConfigSnapshotStore.SnapshotRow
                                    .coordinateKey(parts[0], parts[1], parts[2]));
                        }
                        edgeStore.replaceEdgesForConfig(oldKey, Collections.<DependencyEdge>emptyList());
                    }
                }
            }
            syncDeletedConfigDocsQuietly(deletedCoordinates);

            if (failed == 0 && !fetchInterrupted) {
                lastSyncedAt.set(System.currentTimeMillis());
            }
            return new SyncReport(allEntries.size(), rowsToUpsert.size(), deleted, failed,
                    System.currentTimeMillis() - start);
        } finally {
            // Unlocking is deliberately in the outer finally so source/list/fetch failures
            // cannot strand the cluster-wide lease.
            if (distributedLock != null) {
                try {
                    distributedLock.unlock();
                } catch (RuntimeException ex) {
                    log.warn("[Infrastructure] 释放配置快照同步分布式锁失败：{}", ex.getMessage());
                }
            }
            syncing.set(false);
        }
    }

    /** 配置写成功后的单条即时同步（publish / rollback）。 */
    public void syncSingleAfterMutation(String namespaceId, String group, String dataId) {
        if (source == null || namespaceId == null || dataId == null) {
            return;
        }
        SimpleLock distributedLock = null;
        try {
            Optional<SimpleLock> acquired = acquireDistributedLock();
            if (!acquired.isPresent()) {
                return;
            }
            distributedLock = acquired.get();
            String nsId = namespaceId.trim();
            String grp = (group == null || group.trim().isEmpty()) ? "DEFAULT_GROUP" : group.trim();
            String id = dataId.trim();
            ConnectionIndex connIndex = buildConnectionIndex(
                    connectionSupplier == null ? Collections.<InfrastructureConnectionVO>emptyList()
                            : connectionSupplier.get());
            ProcessedConfig processed = processSingle(nsId, inferEnvironment(nsId, nsId), grp, id, null, null, connIndex);
            if (processed != null) {
                snapshotStore.upsertBatch(Collections.singletonList(processed.row));
                edgeStore.replaceEdgesForConfig(processed.row.coordinateKey(), processed.edges);
                if (unifiedSearchSync != null) {
                    unifiedSearchSync.accept(Collections.singletonList(processed.row));
                }
                lastSyncedAt.set(System.currentTimeMillis());
            }
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 配置写后单条快照同步失败（下轮定时同步兜底）：{}/{}/{} - {}",
                    namespaceId, group, dataId, ex.getMessage());
        } finally {
            unlockDistributedLock(distributedLock);
        }
    }

    /** 配置删除后的单条即时清理。 */
    public void deleteSingleAfterMutation(String namespaceId, String group, String dataId) {
        if (namespaceId == null || dataId == null) {
            return;
        }
        SimpleLock distributedLock = null;
        try {
            Optional<SimpleLock> acquired = acquireDistributedLock();
            if (!acquired.isPresent()) {
                return;
            }
            distributedLock = acquired.get();
            String nsId = namespaceId.trim();
            String grp = (group == null || group.trim().isEmpty()) ? "DEFAULT_GROUP" : group.trim();
            String id = dataId.trim();
            snapshotStore.deleteByCoordinate(nsId, grp, id);
            syncDeletedConfigDocsQuietly(Collections.singletonList(
                    InfrastructureConfigSnapshotStore.SnapshotRow.coordinateKey(nsId, grp, id)));
            edgeStore.replaceEdgesForConfig(
                    InfrastructureConfigSnapshotStore.SnapshotRow.coordinateKey(nsId, grp, id),
                    Collections.<DependencyEdge>emptyList());
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 配置删后快照清理失败：{}/{}/{} - {}",
                    namespaceId, group, dataId, ex.getMessage());
        } finally {
            unlockDistributedLock(distributedLock);
        }
    }

    private void syncDeletedConfigDocsQuietly(List<String> coordinates) {
        if (unifiedSearchDelete == null || coordinates == null || coordinates.isEmpty()) {
            return;
        }
        try {
            unifiedSearchDelete.accept(coordinates);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 删除 CONFIG 统一搜索文档失败（不影响快照）：{}",
                    ex.getMessage());
        }
    }

    private Optional<SimpleLock> acquireDistributedLock() {
        LockProvider provider = lockProvider;
        if (provider == null) {
            return Optional.of(NOOP_LOCK);
        }
        return provider.lock(new LockConfiguration(
                Instant.now(), DISTRIBUTED_LOCK_NAME, Duration.ofMinutes(30), Duration.ZERO));
    }

    private void unlockDistributedLock(SimpleLock lock) {
        if (lock == null || lock == NOOP_LOCK) {
            return;
        }
        try {
            lock.unlock();
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 释放配置快照同步分布式锁失败：{}", ex.getMessage());
        }
    }

    private ProcessedConfig processSingle(String nsId, String env, String group, String dataId,
                                          String formatHint, String md5Hint, ConnectionIndex connIndex) {
        InfrastructureConfigContentVO contentVo = source.fetchRawConfig(nsId, group, dataId);
        if (contentVo == null) {
            return null;
        }
        String raw = contentVo.getContent() == null ? "" : contentVo.getContent();
        String md5 = contentVo.getMd5() != null && !contentVo.getMd5().isEmpty()
                ? contentVo.getMd5() : (md5Hint == null ? "" : md5Hint);
        String format = contentVo.getFormat() != null && !contentVo.getFormat().isEmpty()
                ? contentVo.getFormat() : formatHint;

        // 1) 在丢弃原文前仅提取凭证剥离后的纯主机坐标
        List<ConfigSafeHostExtractor.HostReference> hostRefs = ConfigSafeHostExtractor.extractHosts(raw);
        String safeReferencedHosts = ConfigSafeHostExtractor.toSafeReferencedHostsIndex(hostRefs);

        // 2) 全环境强制按 FULL 档经 ConfigSecretMasker 脱敏，PG 永不存明文密码
        String masked = ConfigSecretMasker.mask(raw, McpCredentialScope.FULL);
        List<Integer> secretLines = ConfigSafeHostExtractor.detectSecretLineNumbers(raw, masked);

        long now = System.currentTimeMillis();
        InfrastructureConfigSnapshotStore.SnapshotRow row = InfrastructureConfigSnapshotStore.SnapshotRow.of(
                nsId, env, group, dataId, format, md5, masked, secretLines, safeReferencedHosts, now);

        List<DependencyEdge> edges = buildEdges(row, hostRefs, connIndex);
        return new ProcessedConfig(row, edges);
    }

    private static List<DependencyEdge> buildEdges(InfrastructureConfigSnapshotStore.SnapshotRow row,
                                                   List<ConfigSafeHostExtractor.HostReference> hostRefs,
                                                   ConnectionIndex connIndex) {
        List<DependencyEdge> edges = new ArrayList<DependencyEdge>();
        String coordKey = row.coordinateKey();
        String appName = ConfigSafeHostExtractor.normalizeAppName(row.getDataId());
        if (appName != null) {
            edges.add(new DependencyEdge(
                    InfrastructureDependencyEdgeStore.TYPE_APP, appName,
                    InfrastructureDependencyEdgeStore.EDGE_APP_USES_CONFIG,
                    InfrastructureDependencyEdgeStore.TYPE_CONFIG, coordKey,
                    row.getEnvironment(), null, appName, row.getDataId(), 100, "dataId"));
        }

        Set<String> linkedConnIds = new HashSet<String>();
        // 1) 配置定义连接（dataId 直接匹配连接中心源坐标）
        List<InfrastructureConnectionVO> defined = connIndex.byDataId(row.getDataId(), row.getEnvironment());
        for (InfrastructureConnectionVO conn : defined) {
            if (conn.getConnectionId() != null && linkedConnIds.add("DEF:" + conn.getConnectionId())) {
                edges.add(new DependencyEdge(
                        InfrastructureDependencyEdgeStore.TYPE_CONFIG, coordKey,
                        InfrastructureDependencyEdgeStore.EDGE_CONFIG_DEFINES_CONN,
                        InfrastructureDependencyEdgeStore.TYPE_CONNECTION, conn.getConnectionId(),
                        row.getEnvironment(), conn.getProductType(),
                        row.getDataId(), connLabel(conn), 100, "source.dataId"));
            }
        }

        // 2) 配置引用连接（内存提取的安全 host:port / host 匹配活跃连接）
        for (ConfigSafeHostExtractor.HostReference ref : hostRefs) {
            List<InfrastructureConnectionVO> exact = connIndex.byHostPort(ref.hostPort(), row.getEnvironment());
            if (!exact.isEmpty()) {
                for (InfrastructureConnectionVO conn : exact) {
                    if (conn.getConnectionId() != null && linkedConnIds.add("REF:" + conn.getConnectionId())) {
                        edges.add(new DependencyEdge(
                                InfrastructureDependencyEdgeStore.TYPE_CONFIG, coordKey,
                                InfrastructureDependencyEdgeStore.EDGE_CONFIG_REFS_CONN,
                                InfrastructureDependencyEdgeStore.TYPE_CONNECTION, conn.getConnectionId(),
                                row.getEnvironment(), conn.getProductType(),
                                row.getDataId(), connLabel(conn), 100, ref.getKeyName()));
                    }
                }
            } else {
                List<InfrastructureConnectionVO> byHost = connIndex.byHost(ref.getHost(), row.getEnvironment());
                for (InfrastructureConnectionVO conn : byHost) {
                    if (conn.getConnectionId() != null && linkedConnIds.add("REF:" + conn.getConnectionId())) {
                        edges.add(new DependencyEdge(
                                InfrastructureDependencyEdgeStore.TYPE_CONFIG, coordKey,
                                InfrastructureDependencyEdgeStore.EDGE_CONFIG_REFS_CONN,
                                InfrastructureDependencyEdgeStore.TYPE_CONNECTION, conn.getConnectionId(),
                                row.getEnvironment(), conn.getProductType(),
                                row.getDataId(), connLabel(conn), 80, ref.getKeyName()));
                    }
                }
            }
        }
        return edges;
    }

    public static String inferEnvironment(String namespaceId, String namespaceName) {
        String probe = ((namespaceId == null ? "" : namespaceId) + " "
                + (namespaceName == null ? "" : namespaceName)).toLowerCase(Locale.ROOT);
        if (probe.contains("prd") || probe.contains("prod")) {
            return "prod";
        }
        if (probe.contains("uat")) {
            return "uat";
        }
        if (probe.contains("qa") || probe.contains("test")) {
            return "qa";
        }
        if (probe.contains("dev")) {
            return "dev";
        }
        return namespaceId == null || namespaceId.trim().isEmpty() ? null : namespaceId.trim().toLowerCase(Locale.ROOT);
    }

    private static String connLabel(InfrastructureConnectionVO conn) {
        if (conn.getInstanceName() != null && !conn.getInstanceName().trim().isEmpty()) {
            return conn.getInstanceName().trim();
        }
        if (conn.getEndpointSummary() != null && !conn.getEndpointSummary().trim().isEmpty()) {
            return conn.getEndpointSummary().trim();
        }
        return conn.getConnectionId();
    }

    private static ConnectionIndex buildConnectionIndex(List<InfrastructureConnectionVO> connections) {
        ConnectionIndex idx = new ConnectionIndex();
        if (connections == null) {
            return idx;
        }
        for (InfrastructureConnectionVO conn : connections) {
            if (conn == null || conn.getConnectionId() == null) {
                continue;
            }
            if (conn.getDataId() != null && !conn.getDataId().trim().isEmpty()) {
                idx.addDataId(conn.getDataId().trim().toLowerCase(Locale.ROOT), conn);
            }
            if (conn.getEndpointSummary() != null && !conn.getEndpointSummary().trim().isEmpty()) {
                for (String token : conn.getEndpointSummary().split("[,;\\s]+")) {
                    String norm = token.trim().toLowerCase(Locale.ROOT);
                    if (norm.isEmpty()) {
                        continue;
                    }
                    int scheme = norm.indexOf("://");
                    if (scheme >= 0) {
                        norm = norm.substring(scheme + 3);
                    }
                    int slash = norm.indexOf('/');
                    if (slash >= 0) {
                        norm = norm.substring(0, slash);
                    }
                    int at = norm.lastIndexOf('@');
                    if (at >= 0) {
                        norm = norm.substring(at + 1);
                    }
                    if (!norm.isEmpty()) {
                        idx.addHostPort(norm, conn);
                        int colon = norm.indexOf(':');
                        String hostOnly = colon > 0 ? norm.substring(0, colon) : norm;
                        idx.addHost(hostOnly, conn);
                    }
                }
            }
        }
        return idx;
    }

    private static final class NamespaceConfigItem {
        final String namespaceId;
        final String environment;
        final InfrastructureConfigEntryVO entry;

        NamespaceConfigItem(String namespaceId, String environment, InfrastructureConfigEntryVO entry) {
            this.namespaceId = namespaceId;
            this.environment = environment;
            this.entry = entry;
        }
    }

    private static final class ProcessedConfig {
        final InfrastructureConfigSnapshotStore.SnapshotRow row;
        final List<DependencyEdge> edges;

        ProcessedConfig(InfrastructureConfigSnapshotStore.SnapshotRow row, List<DependencyEdge> edges) {
            this.row = row;
            this.edges = edges;
        }
    }

    private static final class ConnectionIndex {
        private final Map<String, List<InfrastructureConnectionVO>> byDataId =
                new HashMap<String, List<InfrastructureConnectionVO>>();
        private final Map<String, List<InfrastructureConnectionVO>> byHostPort =
                new HashMap<String, List<InfrastructureConnectionVO>>();
        private final Map<String, List<InfrastructureConnectionVO>> byHost =
                new HashMap<String, List<InfrastructureConnectionVO>>();

        void addDataId(String key, InfrastructureConnectionVO conn) {
            byDataId.computeIfAbsent(key, k -> new ArrayList<InfrastructureConnectionVO>()).add(conn);
        }

        void addHostPort(String key, InfrastructureConnectionVO conn) {
            byHostPort.computeIfAbsent(key, k -> new ArrayList<InfrastructureConnectionVO>()).add(conn);
        }

        void addHost(String key, InfrastructureConnectionVO conn) {
            byHost.computeIfAbsent(key, k -> new ArrayList<InfrastructureConnectionVO>()).add(conn);
        }

        List<InfrastructureConnectionVO> byDataId(String dataId, String env) {
            if (dataId == null) return Collections.emptyList();
            return filterByEnv(byDataId.get(dataId.trim().toLowerCase(Locale.ROOT)), env);
        }

        List<InfrastructureConnectionVO> byHostPort(String hostPort, String env) {
            if (hostPort == null) return Collections.emptyList();
            return filterByEnv(byHostPort.get(hostPort.trim().toLowerCase(Locale.ROOT)), env);
        }

        List<InfrastructureConnectionVO> byHost(String host, String env) {
            if (host == null) return Collections.emptyList();
            return filterByEnv(byHost.get(host.trim().toLowerCase(Locale.ROOT)), env);
        }

        private static List<InfrastructureConnectionVO> filterByEnv(List<InfrastructureConnectionVO> all, String env) {
            if (all == null || all.isEmpty()) {
                return Collections.emptyList();
            }
            if (env == null || env.trim().isEmpty()) {
                return all;
            }
            String normEnv = env.trim().toLowerCase(Locale.ROOT);
            List<InfrastructureConnectionVO> matched = new ArrayList<InfrastructureConnectionVO>();
            for (InfrastructureConnectionVO conn : all) {
                if (conn.getEnvironment() == null || conn.getEnvironment().trim().isEmpty()
                        || conn.getEnvironment().trim().equalsIgnoreCase(normEnv)) {
                    matched.add(conn);
                }
            }
            return matched;
        }
    }
}

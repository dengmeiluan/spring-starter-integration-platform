package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Component
public class InfrastructureConnectionSnapshotCache {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureConnectionSnapshotCache.class);

    private final ConcurrentHashMap<DiscoveryKey, CachedSnapshot> snapshots = new ConcurrentHashMap<>();

    /**
     * 2026-11-26 数据面停摆兜底：L1 {@link #snapshots} 过期即删，库不可读时列表就只剩
     * 「等库回来」这一条路（实测 PolarDB 存储层 IO 停摆时 count(1) 在 329 行上都 8s 超时，
     * list 连续 DATA_STORE_UNAVAILABLE）。这里按代际再留一份**最后一次成功发布**的快照，
     * 不看 TTL——只在装配层判定为「存储故障」且读不到新数据时被读取，用来在进程内
     * 筛选/分页出**同一份旧快照**并显式声明降级。健康路径永远不读它。
     */
    private final ConcurrentHashMap<DiscoveryKey, CachedSnapshot> staleBackups = new ConcurrentHashMap<>();

    private final InfrastructureConnectionSnapshotStore snapshotStore;

    public InfrastructureConnectionSnapshotCache() {
        this(InfrastructureConnectionSnapshotStore.noOp());
    }

    @Autowired
    public InfrastructureConnectionSnapshotCache(
            InfrastructureConnectionSnapshotStore snapshotStore) {
        this.snapshotStore = Objects.requireNonNull(snapshotStore, "snapshotStore");
    }

    Optional<CachedSnapshot> get(DiscoveryKey key, Instant now) {
        CachedSnapshot snapshot = snapshots.get(key);
        if (snapshot == null) {
            return Optional.empty();
        }
        if (!snapshot.getExpiresAt().isAfter(now)) {
            snapshots.remove(key, snapshot);
            return Optional.empty();
        }
        return Optional.of(snapshot);
    }

    void put(DiscoveryKey key, CachedSnapshot snapshot) {
        CachedSnapshot copy = new CachedSnapshot(
                snapshot.getList(), snapshot.getLocators(), snapshot.getExpiresAt());
        // B3: 新代际落 L1 即驱逐其他代际条目——publish 后不同筛选条件下的旧代际
        // 视图不能滞留到 TTL（最长 300s）：旧代际条目不再接收验证写回，
        // 继续服务就是跨代际不一致。L1 任一时刻只持单一代际。
        String generation = copy.getList().getSnapshotVersion();
        snapshots.entrySet().removeIf(entry -> !Objects.equals(
                generation, entry.getValue().getList().getSnapshotVersion()));
        snapshots.put(key, copy);
        // 同代际纪律：旧代际残留的 stale 副本也不再服务（跨代际兜底=跨代际不一致）
        staleBackups.entrySet().removeIf(entry -> !Objects.equals(
                generation, entry.getValue().getList().getSnapshotVersion()));
        staleBackups.put(key, copy);
    }

    /**
     * 存储故障时的兜底读：无视 TTL 返回该 key 最后一次成功发布的快照。
     * <b>只在装配层已判定「数据面故障」时调用</b>——健康路径读过期快照会静默吞掉
     * 应有的刷新语义。返回的视图由调用方显式声明降级（warnings + fromCache）。
     */
    Optional<CachedSnapshot> getStale(DiscoveryKey key) {
        if (key == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(staleBackups.get(key));
    }

    /**
     * 连接行自身的环境标签（2026-11-24 Redis key 探针补强）：探针的环境门此前只看
     * Nacos 数据面登记元数据——宿主未启用 nacos-data-plane-instances（或该连接不是
     * 由 Nacos 配置解析而来）时元数据恒不可得，探针一律 POLICY_BLOCKED。可发布快照
     * 里的 environment 是连接中心展示、DBX 生产只读标记共用的同一个事实，作为
     * 元数据缺席时的**回退**（元数据可用时仍以元数据为准）。
     */
    Optional<String> findConnectionEnvironment(String connectionId, Instant now) {
        if (connectionId == null || connectionId.trim().isEmpty()) {
            return Optional.empty();
        }
        for (Map.Entry<DiscoveryKey, CachedSnapshot> entry : snapshots.entrySet()) {
            CachedSnapshot snapshot = entry.getValue();
            if (!snapshot.getExpiresAt().isAfter(now)) {
                snapshots.remove(entry.getKey(), snapshot);
                continue;
            }
            InfrastructureConnectionListVO list = snapshot.getList();
            if (list == null || list.getRecords() == null) {
                continue;
            }
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (record == null || !connectionId.equals(record.getConnectionId())) {
                    continue;
                }
                String environment = record.getEnvironment();
                if (environment != null && !environment.trim().isEmpty()) {
                    return Optional.of(environment.trim());
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 「这一代快照里有没有这条连接」——供反查存在性闸门与 get/list 同口径（2026-11-26）。
     * 不看 TTL：调用方是「刚由 list 拿到的 id」，它来自本进程正在服务的那份快照；
     * 用 TTL 再裁一次只会把「看得到」变成「反查说没有」。
     */
    boolean containsConnection(String connectionId) {
        if (connectionId == null || connectionId.trim().isEmpty()) {
            return false;
        }
        for (CachedSnapshot snapshot : snapshots.values()) {
            InfrastructureConnectionListVO list = snapshot.getList();
            if (list == null || list.getRecords() == null) {
                continue;
            }
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (record != null && connectionId.equals(record.getConnectionId())) {
                    return true;
                }
            }
        }
        for (CachedSnapshot snapshot : staleBackups.values()) {
            InfrastructureConnectionListVO list = snapshot.getList();
            if (list == null || list.getRecords() == null) {
                continue;
            }
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (record != null && connectionId.equals(record.getConnectionId())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 按 id 取整行（与 list 同源：本进程正在服务的快照；不看 TTL，理由同 containsConnection）。 */
    Optional<InfrastructureConnectionVO> findConnection(String connectionId) {
        if (connectionId == null || connectionId.trim().isEmpty()) {
            return Optional.empty();
        }
        for (CachedSnapshot snapshot : snapshots.values()) {
            InfrastructureConnectionListVO list = snapshot.getList();
            if (list == null || list.getRecords() == null) {
                continue;
            }
            for (InfrastructureConnectionVO record : list.getRecords()) {
                if (record != null && connectionId.equals(record.getConnectionId())) {
                    return Optional.of(record);
                }
            }
        }
        return Optional.empty();
    }

    Optional<SourceLocator> findLocator(String connectionId, Instant now) {
        for (Map.Entry<DiscoveryKey, CachedSnapshot> entry : snapshots.entrySet()) {
            CachedSnapshot snapshot = entry.getValue();
            if (!snapshot.getExpiresAt().isAfter(now)) {
                snapshots.remove(entry.getKey(), snapshot);
                continue;
            }
            SourceLocator locator = snapshot.getLocators().get(connectionId);
            if (locator != null) {
                return Optional.of(locator);
            }
        }
        return Optional.empty();
    }

    Optional<CachedSnapshot> findSnapshot(String snapshotVersion, Instant now) {
        if (snapshotVersion == null || snapshotVersion.trim().isEmpty()) {
            return Optional.empty();
        }
        for (Map.Entry<DiscoveryKey, CachedSnapshot> entry : snapshots.entrySet()) {
            CachedSnapshot snapshot = entry.getValue();
            if (!snapshot.getExpiresAt().isAfter(now)) {
                snapshots.remove(entry.getKey(), snapshot);
                continue;
            }
            if (snapshotVersion.equals(snapshot.getList().getSnapshotVersion())) {
                return Optional.of(snapshot);
            }
        }
        return Optional.empty();
    }

    boolean updateVerification(
            String snapshotVersion,
            String connectionId,
            ConnectionVerificationResult result,
            Instant now) {
        if (snapshotVersion == null || connectionId == null || result == null || now == null) {
            return false;
        }
        AtomicBoolean updated = new AtomicBoolean();
        AtomicBoolean generationPresent = new AtomicBoolean();
        for (DiscoveryKey key : new ArrayList<>(snapshots.keySet())) {
            snapshots.computeIfPresent(key, (ignored, snapshot) -> {
                if (!snapshot.getExpiresAt().isAfter(now)) {
                    return null;
                }
                if (!snapshotVersion.equals(snapshot.getList().getSnapshotVersion())) {
                    return snapshot;
                }
                generationPresent.set(true);
                List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO> records =
                        new ArrayList<>();
                boolean found = false;
                for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO record
                        : snapshot.getList().getRecords()) {
                    if (connectionId.equals(record.getConnectionId())) {
                        if (!InfrastructureConnectionVerificationEligibility.isEligible(record)) {
                            records.add(record);
                            continue;
                        }
                        records.add(record.toBuilder()
                                .connectivityStatus(result.getConnectivityStatus())
                                .reasonCode(result.getReasonCode())
                                .lastVerifiedAt(result.getVerifiedAt())
                                .latencyMs(result.getLatencyMs())
                                .verificationOrigin("LIVE")
                                .verificationReusableUntil(null)
                                .build());
                        found = true;
                    } else {
                        records.add(record);
                    }
                }
                if (!found) {
                    return snapshot;
                }
                updated.set(true);
                InfrastructureConnectionListVO list = snapshot.getList();
                InfrastructureConnectionListVO replacement = new InfrastructureConnectionListVO(
                        records, list.getOptions(), list.getWarnings(), list.getCacheExpiresAt(),
                        list.isFromCache(), list.getSnapshotVersion(), list.getLastAttemptAt(),
                        list.getLastSuccessfulRefreshAt(), list.getSourceStatuses());
                return new CachedSnapshot(
                        replacement, snapshot.getLocators(), snapshot.getExpiresAt());
            });
        }
        // B3: 持久化不再以 L1 命中为前提——验证结论是连接的属性而非快照的属性；
        // mapper 按 connectionId 定位当前 PUBLISHED 行，行不存在时自然 no-op。
        persistVerification(connectionId, result);
        if (!updated.get() && !generationPresent.get()) {
            // 代际不匹配（快照轮换或 L1 已空）：刚写入的是当前 PUBLISHED 代际的行，
            // L1 持有的同连接视图绕过了这次写入，整体失效强制下次从 DB 重建。
            invalidateAll();
        }
        return updated.get();
    }

    private void persistVerification(String connectionId, ConnectionVerificationResult result) {
        try {
            snapshotStore.updateVerification(connectionId, result);
        } catch (RuntimeException exception) {
            // SNAP-07: a durable-store outage must not revoke a live verification
            // conclusion. Log a safe error code only; never the failure payload.
            log.error("INFRA_VERIFICATION_PERSISTENCE_FAILED connectionId={}", connectionId);
        }
    }

    void invalidate(DiscoveryKey key) {
        snapshots.remove(key);
    }

    void invalidateAll() {
        snapshots.clear();
    }

    /**
     * 轻量内存态连接快照摘要（供 SSE 首帧 snapshot 使用，零 DB 查询、永不阻塞）。
     * 仅返回聚合计数与快照元信息，绝不含凭据或端点明细。
     */
    public Map<String, Object> cachedSummary() {
        CachedSnapshot best = pickLargestCachedSnapshot(snapshots);
        boolean staleFallback = false;
        if (best == null) {
            best = pickLargestCachedSnapshot(staleBackups);
            staleFallback = best != null;
        }
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        if (best == null || best.getList() == null) {
            summary.put("available", Boolean.FALSE);
            return summary;
        }
        InfrastructureConnectionListVO list = best.getList();
        List<InfrastructureConnectionVO> records = list.getRecords() == null
                ? Collections.<InfrastructureConnectionVO>emptyList()
                : list.getRecords();
        int reachable = 0;
        int unreachable = 0;
        int notVerified = 0;
        for (InfrastructureConnectionVO record : records) {
            if (record == null) {
                continue;
            }
            String status = record.getConnectivityStatus();
            if ("REACHABLE".equals(status)) {
                reachable++;
            } else if ("UNREACHABLE".equals(status)) {
                unreachable++;
            } else {
                notVerified++;
            }
        }
        summary.put("available", Boolean.TRUE);
        summary.put("staleFallback", Boolean.valueOf(staleFallback));
        summary.put("snapshotVersion", list.getSnapshotVersion());
        summary.put("total", Integer.valueOf(records.size()));
        summary.put("reachable", Integer.valueOf(reachable));
        summary.put("unreachable", Integer.valueOf(unreachable));
        summary.put("notVerified", Integer.valueOf(notVerified));
        if (list.getLastAttemptAt() != null) {
            summary.put("lastAttemptAt", list.getLastAttemptAt().toString());
        }
        if (list.getLastSuccessfulRefreshAt() != null) {
            summary.put("lastSuccessfulRefreshAt", list.getLastSuccessfulRefreshAt().toString());
        }
        return summary;
    }

    private static CachedSnapshot pickLargestCachedSnapshot(
            ConcurrentHashMap<DiscoveryKey, CachedSnapshot> source) {
        CachedSnapshot best = null;
        int bestSize = -1;
        for (CachedSnapshot candidate : source.values()) {
            if (candidate == null || candidate.getList() == null) {
                continue;
            }
            int size = candidate.getList().getRecords() == null
                    ? 0 : candidate.getList().getRecords().size();
            if (size > bestSize) {
                best = candidate;
                bestSize = size;
            }
        }
        return best;
    }

    static final class DiscoveryKey {
        private final List<String> regions;
        private final List<String> instances;
        private final List<String> namespaces;
        private final List<String> groups;
        private final List<String> categories;
        private final List<String> productTypes;
        private final List<String> environments;
        private final List<String> providerTypes;
        private final List<String> architectureTypes;
        private final List<String> accessModes;
        private final List<String> parseStatuses;
        private final List<String> connectivityStatuses;
        private final List<String> exportFormats;
        private final String keyword;

        DiscoveryKey(List<String> regions,
                     List<String> instances,
                     List<String> namespaces,
                     List<String> groups,
                     List<String> categories,
                     List<String> productTypes,
                     String keyword) {
            this(regions, instances, namespaces, groups, categories, productTypes,
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), keyword);
        }

        DiscoveryKey(List<String> regions,
                     List<String> instances,
                     List<String> namespaces,
                     List<String> groups,
                     List<String> categories,
                     List<String> productTypes,
                     List<String> environments,
                     List<String> providerTypes,
                     List<String> architectureTypes,
                     List<String> accessModes,
                     List<String> parseStatuses,
                     List<String> connectivityStatuses,
                     List<String> exportFormats,
                     String keyword) {
            this.regions = normalize(regions);
            this.instances = normalize(instances);
            this.namespaces = normalize(namespaces);
            this.groups = normalize(groups);
            this.categories = normalize(categories);
            this.productTypes = normalize(productTypes);
            this.environments = normalize(environments);
            this.providerTypes = normalize(providerTypes);
            this.architectureTypes = normalize(architectureTypes);
            this.accessModes = normalize(accessModes);
            this.parseStatuses = normalize(parseStatuses);
            this.connectivityStatuses = normalize(connectivityStatuses);
            this.exportFormats = normalize(exportFormats);
            this.keyword = normalize(keyword);
        }

        private static List<String> normalize(List<String> values) {
            if (values == null) {
                return Collections.emptyList();
            }
            List<String> normalized = values.stream()
                    .filter(Objects::nonNull)
                    .map(DiscoveryKey::normalize)
                    .filter(value -> !value.isEmpty())
                    .distinct()
                    .sorted()
                    .collect(Collectors.toList());
            return Collections.unmodifiableList(new ArrayList<>(normalized));
        }

        private static String normalize(String value) {
            return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof DiscoveryKey)) {
                return false;
            }
            DiscoveryKey that = (DiscoveryKey) other;
            return regions.equals(that.regions)
                    && instances.equals(that.instances)
                    && namespaces.equals(that.namespaces)
                    && groups.equals(that.groups)
                    && categories.equals(that.categories)
                    && productTypes.equals(that.productTypes)
                    && environments.equals(that.environments)
                    && providerTypes.equals(that.providerTypes)
                    && architectureTypes.equals(that.architectureTypes)
                    && accessModes.equals(that.accessModes)
                    && parseStatuses.equals(that.parseStatuses)
                    && connectivityStatuses.equals(that.connectivityStatuses)
                    && exportFormats.equals(that.exportFormats)
                    && keyword.equals(that.keyword);
        }

        @Override
        public int hashCode() {
            return Objects.hash(regions, instances, namespaces, groups, categories, productTypes,
                    environments, providerTypes, architectureTypes, accessModes, parseStatuses,
                    connectivityStatuses, exportFormats, keyword);
        }

    }

    static final class CachedSnapshot {
        private final InfrastructureConnectionListVO list;
        private final Map<String, SourceLocator> locators;
        private final Instant expiresAt;

        CachedSnapshot(InfrastructureConnectionListVO list,
                       Map<String, SourceLocator> locators,
                       Instant expiresAt) {
            this.list = new InfrastructureConnectionListVO(
                    list.getRecords(), list.getOptions(), list.getWarnings(),
                    list.getCacheExpiresAt(), list.isFromCache(), list.getSnapshotVersion(),
                    list.getLastAttemptAt(), list.getLastSuccessfulRefreshAt(),
                    list.getSourceStatuses());
            this.locators = Collections.unmodifiableMap(new LinkedHashMap<>(
                    locators == null ? Collections.emptyMap() : locators));
            this.expiresAt = expiresAt;
        }

        InfrastructureConnectionListVO getList() {
            return list;
        }

        Map<String, SourceLocator> getLocators() {
            return locators;
        }

        Instant getExpiresAt() {
            return expiresAt;
        }

        @Override
        public String toString() {
            return "CachedSnapshot(list=" + list
                    + ", locators=" + locators
                    + ", expiresAt=" + expiresAt + ")";
        }
    }
}

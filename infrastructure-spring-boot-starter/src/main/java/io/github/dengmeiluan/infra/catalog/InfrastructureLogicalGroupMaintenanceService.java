package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceConfig;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 逻辑资源组汇总维护（D1/D2）：reconcile 双写与全量重建。
 *
 * <p>派生规则与搜索 SQL 字面语义逐字对齐（现锚点：LogicalGroupMapper.xml
 * rebuildAllBySql 的 CASE 结构状态与 min/max 聚合；2.0.0 物理表
 * StructureStatusExpression/selectGroupPage 已随检索迁移退役删除）：
 * 代表值取组内 min（SQL min() 忽略 NULL；枚举按 name() 字典序，与 DB varchar 序一致）、
 * first_seen_at 取 min、last_seen_at 取 max；结构状态按
 * min(resource_type) &lt;&gt; 'TABLE' → NOT_APPLICABLE、全体成员任一 fingerprint null →
 * UNFINGERPRINTED、distinct 非空 fingerprint &gt; 1 → STRUCTURE_DRIFT、否则 CONSISTENT。
 * 对齐锁：LogicalGroupRollupTest。</p>
 *
 * <p>事务约定：refreshIdentities 不加 @Transactional——被 reconcile（@Transactional，
 * infrastructureTransactionManager）调用时随同事务；rebuildAll 2.0.0 修正起同样加
 * 事务（历史「不加事务靠幂等可重跑兜底」在 autocommit 下语句间非原子，且单语句被
 * 连接级 5s statement_timeout 掐断后留下半成品——2026-08-19 本地实测投影表被清空
 * docRows 58328→0 的根因之一；现同事务原子提交 + SET LOCAL 120s 豁免）。
 * 2.0.0 起每批事实行落库后同事务调 InfraSearchDocMaintainer 重写检索投影
 * （投影漂移兜底：启动对账重灌）。</p>
 *
 * <p>2.0.0：memory-search-enabled 开关移除——投影是唯一检索路径，
 * 维护链无条件装配（条件保留的漏配后果：投影永不维护、搜索恒空）。</p>
 */
@Component
public class InfrastructureLogicalGroupMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureLogicalGroupMaintenanceService.class);

    /** 环境固定序：已知值按此序，未知值排最后按字典序。 */
    private static final List<String> ENVIRONMENT_ORDER = Arrays.asList("dev", "qa", "uat", "prod");
    /** identity 集合分批大小（IN 列表上限保护）。 */
    private static final int IDENTITY_BATCH = 500;

    private final InfrastructureResourceCatalogMapper catalogMapper;
    private final InfrastructureResourceLogicalGroupMapper groupMapper;
    /** 双写完成后的快照失效通知；可 null（装配兜底/测试），null 时跳过通知。 */
    private final InfrastructureLogicalGroupSnapshotStore snapshotStore;
    /** 检索投影同事务维护（V5 infra_resource_search_doc）；与本类同条件装配，恒非 null。 */
    private final InfraSearchDocMaintainer searchDocMaintainer;

    /** 统一检索分区增量镜像（2.0.218）：可缺省（测试/精简装配），缺省时跳过。 */
    @Autowired(required = false)
    private InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;

    @Autowired
    public InfrastructureLogicalGroupMaintenanceService(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureResourceLogicalGroupMapper groupMapper,
            InfrastructureLogicalGroupSnapshotStore snapshotStore,
            InfraSearchDocMaintainer searchDocMaintainer) {
        if (catalogMapper == null || groupMapper == null || searchDocMaintainer == null) {
            throw new IllegalArgumentException("Logical group maintenance mappers are required");
        }
        this.catalogMapper = catalogMapper;
        this.groupMapper = groupMapper;
        this.snapshotStore = snapshotStore;
        this.searchDocMaintainer = searchDocMaintainer;
    }

    /**
     * 从活跃成员行聚合汇总行（纯函数，无 DB 依赖）。members 为空抛参错——
     * 调用方（refreshIdentities）对空组应 delete 而非 rollup。
     */
    public static InfrastructureResourceLogicalGroup rollup(
            InfrastructureCatalogOrigin origin, String identity,
            List<InfrastructureResourceCatalog> members) {
        if (origin == null || identity == null || identity.isEmpty()
                || members == null || members.isEmpty()) {
            throw new IllegalArgumentException("rollup requires origin, identity and non-empty members");
        }
        InfrastructureResourceLogicalGroup group = new InfrastructureResourceLogicalGroup();
        group.setCatalogOrigin(origin);
        group.setLogicalIdentity(identity);
        group.setResourceName(minString(members, InfrastructureResourceCatalog::getResourceName));
        group.setLogicalResourceName(minString(members, InfrastructureResourceCatalog::getLogicalResourceName));
        group.setProductType(minEnum(members, InfrastructureResourceCatalog::getProductType));
        group.setResourceType(minEnum(members, InfrastructureResourceCatalog::getResourceType));
        group.setProviderType(minEnum(members, InfrastructureResourceCatalog::getProviderType));
        group.setEnvironments(rollupEnvironments(members));
        group.setMemberCount(members.size());
        group.setSourceCount(distinctCount(members, InfrastructureResourceCatalog::getSourceKey));
        group.setInstanceCount(distinctCount(members, InfrastructureResourceCatalog::getInstanceId));
        group.setDatabaseCount(distinctCount(members, InfrastructureResourceCatalog::getParentPath));
        group.setStructureStatus(deriveStructureStatus(members));
        group.setShardPattern(minEnum(members, InfrastructureResourceCatalog::getShardPattern));
        group.setPhysicalShardCount((int) members.stream()
                .filter(member -> member.getShardPattern() != null).count());
        group.setParentPathSample(minString(members, InfrastructureResourceCatalog::getParentPath));
        group.setFirstSeenAt(minTime(members, InfrastructureResourceCatalog::getFirstSeenAt));
        group.setLastSeenAt(maxTime(members, InfrastructureResourceCatalog::getLastSeenAt));
        return group;
    }

    /** reconcile 双写：按 identity 集合重算汇总行（无活跃成员则删除）。 */
    public void refreshIdentities(InfrastructureCatalogOrigin origin, Set<String> identities) {
        if (origin == null || identities == null || identities.isEmpty()) {
            return;
        }
        // 2026-09-01 超时豁免（rebuildAll 同款先例）：大批 identity（如 ES 源 388 索引）
        // 的批级聚合逼近连接级 5s statement_timeout——SET LOCAL 在 reconcile 事务内
        // 生效至提交，超时掐语句回滚会让新元信息永远落不了库。
        groupMapper.setMaintenanceStatementTimeout();
        List<String> all = new ArrayList<>(new LinkedHashSet<>(identities));
        for (int from = 0; from < all.size(); from += IDENTITY_BATCH) {
            refreshBatch(origin, all.subList(from, Math.min(from + IDENTITY_BATCH, all.size())));
        }
        invalidateSnapshot();
    }

    /** 全量重建（启动校验/运维兜底）：单条 INSERT…SELECT…GROUP BY 顺序扫描物理表完成聚合，
     *  再单条 DELETE…NOT EXISTS 清孤儿。替代旧的 117 批随机 identity 回表（15min → 秒级）。
     *  中途不失效快照（读侧继续吃旧快照），全部重建完一次性失效——不暴露半成品。
     *  2.0.0 修正：加 infrastructureTransactionManager 事务（聚合与清孤儿原子提交），
     *  首句 SET LOCAL 120s 豁免——85 万行级聚合实测逼近连接级 5s 超时。 */
    @Transactional(transactionManager = InfrastructureDataSourceConfig.TRANSACTION_MANAGER_BEAN)
    public long rebuildAll(InfrastructureCatalogOrigin origin) {
        if (origin == null) {
            throw new IllegalArgumentException("origin is required");
        }
        long startedAt = System.currentTimeMillis();
        groupMapper.setMaintenanceStatementTimeout();
        int groups = groupMapper.rebuildAllBySql(origin);
        int orphans = groupMapper.deleteOrphanGroupsBySql(origin);
        searchDocMaintainer.refreshSourceCounts(origin);
        log.info("[LOGICAL-GROUP] rebuildAll origin={} groups={} orphans={} elapsedMs={}",
                origin, groups, orphans, System.currentTimeMillis() - startedAt);
        invalidateSnapshot();
        return groups;
    }

    /** 批级锁冲突重试（CannotAcquireLock/死锁）：sleep 2s 重试至多 3 次，超出上抛。 */
    private void refreshBatchWithRetry(InfrastructureCatalogOrigin origin, List<String> batch) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                refreshBatch(origin, batch);
                return;
            } catch (CannotAcquireLockException | DeadlockLoserDataAccessException exception) {
                lastFailure = exception;
                log.warn("[LOGICAL-GROUP] rebuild batch lock conflict, retry {}/3", attempt);
                try {
                    Thread.sleep(2_000L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw exception;
                }
            }
        }
        throw lastFailure;
    }

    /** 单批 identity 的汇总重算（纯 DB 写，不触发快照失效——失效时机由调用方收口）。
     *  批量 upsert：一条 SQL 插入整批，替代逐条 upsert（首充 5.8 万行从 25min 级降到分钟级）。 */
    private void refreshBatch(InfrastructureCatalogOrigin origin, List<String> batch) {
        List<InfrastructureResourceCatalog> members =
                catalogMapper.selectActiveByLogicalIdentities(origin, batch);
        Map<String, List<InfrastructureResourceCatalog>> byIdentity = new LinkedHashMap<>();
        for (InfrastructureResourceCatalog row : members) {
            byIdentity.computeIfAbsent(logicalIdentityOf(row), key -> new ArrayList<>()).add(row);
        }
        List<InfrastructureResourceLogicalGroup> toUpsert = new ArrayList<>();
        List<String> toDelete = new ArrayList<>();
        for (String identity : batch) {
            List<InfrastructureResourceCatalog> rows = byIdentity.get(identity);
            if (rows == null || rows.isEmpty()) {
                toDelete.add(identity);
            } else {
                toUpsert.add(rollup(origin, identity, rows));
            }
        }
        if (!toUpsert.isEmpty()) {
            groupMapper.upsertBatch(toUpsert);
        }
        for (int from = 0; from < toDelete.size(); from += IDENTITY_BATCH) {
            groupMapper.deleteByIdentities(origin,
                    toDelete.subList(from, Math.min(from + IDENTITY_BATCH, toDelete.size())));
        }
        // 2.0.0 检索投影双写（规格 D2）：事实行落库后同事务整行重写投影——
        // 脱离事实事务写投影正是漂移根源；空组删除分支同步清投影（防孤儿 doc）
        searchDocMaintainer.upsertResourceDocs(origin, toUpsert);
        if (!toDelete.isEmpty()) {
            searchDocMaintainer.deleteResourceDocs(origin, toDelete);
        }
        mirrorUnifiedResourceDocs(origin, toUpsert, toDelete);
    }

    /**
     * 统一检索 RESOURCE 分区增量镜像（2.0.218）。契约与 {@link InfraUnifiedSearchDocMaintainer}
     * 一致：主事务**提交之后**才写、失败只降级不抛。此前该分区只在启动对账时全量重灌，
     * 持续扫描期统一检索看不到新资源（克隆库实测 unified 落后 docs 且差距随扫描拉大）。
     */
    private void mirrorUnifiedResourceDocs(final InfrastructureCatalogOrigin origin,
            List<InfrastructureResourceLogicalGroup> upserted, List<String> deleted) {
        if (unifiedDocMaintainer == null || (upserted.isEmpty() && deleted.isEmpty())) {
            return;
        }
        final List<String> upsertIdentities = new ArrayList<>();
        for (InfrastructureResourceLogicalGroup group : upserted) {
            if (group.getLogicalIdentity() != null) {
                upsertIdentities.add(group.getLogicalIdentity());
            }
        }
        final List<String> deleteIdentities = new ArrayList<>(deleted);
        Runnable mirror = new Runnable() {
            @Override
            public void run() {
                unifiedDocMaintainer.upsertResourceDocsQuietly(origin, upsertIdentities);
                unifiedDocMaintainer.deleteResourceDocsQuietly(deleteIdentities);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    mirror.run();
                }
            });
        } else {
            mirror.run();
        }
    }

    /**
     * 快照失效通知：reconcile 事务内被调时注册 afterCommit（提交后才失效，防止并发读取
     * 在事务提交前重载到未提交旧数据）；无事务上下文（rebuildAll 直跑/测试）立即失效。
     */
    private void invalidateSnapshot() {
        if (snapshotStore == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    snapshotStore.invalidate();
                }
            });
        } else {
            snapshotStore.invalidate();
        }
    }

    /** 与 catalog 表 GENERATED 列 logical_identity 同规则：coalesce(logical_family_key, resource_key)。 */
    static String logicalIdentityOf(InfrastructureResourceCatalog row) {
        return row.getLogicalFamilyKey() != null ? row.getLogicalFamilyKey() : row.getResourceKey();
    }

    private static InfrastructureStructureStatus deriveStructureStatus(
            List<InfrastructureResourceCatalog> members) {
        String minType = members.stream()
                .map(member -> member.getResourceType() == null ? null : member.getResourceType().name())
                .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        if (!InfrastructureResourceType.TABLE.name().equals(minType)) {
            return InfrastructureStructureStatus.NOT_APPLICABLE;
        }
        boolean anyNullFingerprint = members.stream()
                .anyMatch(member -> member.getStructureFingerprint() == null);
        if (anyNullFingerprint) {
            return InfrastructureStructureStatus.UNFINGERPRINTED;
        }
        long distinctFingerprints = members.stream()
                .map(InfrastructureResourceCatalog::getStructureFingerprint)
                .filter(Objects::nonNull).distinct().count();
        return distinctFingerprints > 1
                ? InfrastructureStructureStatus.STRUCTURE_DRIFT
                : InfrastructureStructureStatus.CONSISTENT;
    }

    private static String rollupEnvironments(List<InfrastructureResourceCatalog> members) {
        return members.stream()
                .map(InfrastructureResourceCatalog::getEnvironment)
                .filter(Objects::nonNull)
                .distinct()
                .sorted(InfrastructureLogicalGroupMaintenanceService::compareEnvironment)
                .collect(Collectors.joining(","));
    }

    private static int compareEnvironment(String left, String right) {
        int leftIndex = ENVIRONMENT_ORDER.indexOf(left);
        int rightIndex = ENVIRONMENT_ORDER.indexOf(right);
        if (leftIndex >= 0 && rightIndex >= 0) {
            return Integer.compare(leftIndex, rightIndex);
        }
        if (leftIndex >= 0) {
            return -1;
        }
        if (rightIndex >= 0) {
            return 1;
        }
        return left.compareTo(right);
    }

    private static String minString(List<InfrastructureResourceCatalog> members,
                                    Function<InfrastructureResourceCatalog, String> getter) {
        return members.stream().map(getter).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
    }

    private static <T extends Enum<T>> T minEnum(List<InfrastructureResourceCatalog> members,
                                                 Function<InfrastructureResourceCatalog, T> getter) {
        return members.stream().map(getter).filter(Objects::nonNull)
                .min(Comparator.comparing(Enum::name)).orElse(null);
    }

    private static int distinctCount(List<InfrastructureResourceCatalog> members,
                                     Function<InfrastructureResourceCatalog, String> getter) {
        return (int) members.stream().map(getter).filter(Objects::nonNull).distinct().count();
    }

    private static LocalDateTime minTime(List<InfrastructureResourceCatalog> members,
                                         Function<InfrastructureResourceCatalog, LocalDateTime> getter) {
        return members.stream().map(getter).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
    }

    private static LocalDateTime maxTime(List<InfrastructureResourceCatalog> members,
                                         Function<InfrastructureResourceCatalog, LocalDateTime> getter) {
        return members.stream().map(getter).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
    }
}

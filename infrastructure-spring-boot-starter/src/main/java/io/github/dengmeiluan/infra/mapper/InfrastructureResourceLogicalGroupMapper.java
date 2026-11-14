package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 逻辑资源组汇总表 mapper：reconcile 双写（upsert/delete）+ 维护链快照/启动校验计数。
 * 2.0.0 起检索直查投影表（infra_resource_search_doc），本表仅作投影维护的事实来源。
 */
public interface InfrastructureResourceLogicalGroupMapper {

    /** 快照加载：按 origin 全量（主键序稳定）。 */
    List<InfrastructureResourceLogicalGroup> selectAllByOrigin(
            @Param("origin") InfrastructureCatalogOrigin origin);

    InfrastructureResourceLogicalGroup selectByIdentity(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("logicalIdentity") String logicalIdentity);

    /** 目录最近更新时间（快路径）：聚合表 max(last_seen_at)，替代 options 的内存快照遍历。 */
    java.time.LocalDateTime selectMaxLastSeenAt(
            @Param("origin") InfrastructureCatalogOrigin origin);

    int upsert(InfrastructureResourceLogicalGroup group);

    /** 批量 upsert（reconcile 双写与全量重建用）：一条 SQL 插入整批，替代逐条 upsert 的
     *  58174 次往返（首充从 25min 级降到分钟级）。 */
    int upsertBatch(@Param("groups") List<InfrastructureResourceLogicalGroup> groups);

    /** 全量重建（快路径）：单条 INSERT…SELECT…GROUP BY 顺序扫描物理表完成聚合，
     *  替代 Java 侧 117 批随机 identity 回表（15min → 秒级）。语义与 rollup 逐字对齐。 */
    int rebuildAllBySql(@Param("origin") InfrastructureCatalogOrigin origin);

    /** 孤儿清理（快路径）：单条 DELETE…NOT EXISTS 删除 catalog 已无活跃成员的汇总行。 */
    int deleteOrphanGroupsBySql(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 维护路径超时豁免（2.0.0 修正）：SET LOCAL statement_timeout=120s，仅当前事务
     * 生效（事务结束自动还原，检索语句仍受连接级 5s 保护——最小特权）。必须在
     * infrastructureTransactionManager 事务内首条执行：rebuildAllBySql 全量聚合
     * （85 万行级顺序扫描）实测逼近 5s 连接级超时。
     */
    void setMaintenanceStatementTimeout();

    int deleteByIdentity(@Param("origin") InfrastructureCatalogOrigin origin,
                         @Param("logicalIdentity") String logicalIdentity);

    long countByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    /** 孤儿清理用：汇总表现有 identity 全量清单。 */
    List<String> selectIdentitiesByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    int deleteAllByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);
}

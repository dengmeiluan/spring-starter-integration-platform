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

    int deleteByIdentities(@Param("origin") InfrastructureCatalogOrigin origin,
                           @Param("logicalIdentities") List<String> logicalIdentities);

    long countByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    /** 孤儿清理用：汇总表现有 identity 全量清单。 */
    List<String> selectIdentitiesByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    int deleteAllByOrigin(@Param("origin") InfrastructureCatalogOrigin origin);

    /**
     * 2026-11-21 波7 K4（catalog-stats 环境维扩维）：环境全量计数——count=含该环境的
     * **逻辑组数**。刻意走逻辑组表（约 5 万行）的 string_to_array(environments,',')
     * 而非投影表 unnest：环境维曾在 /options 的投影表 unnest 上撞 statement timeout
     * （9 万行全表展开）。授权下推与检索投影同款 EXISTS 半连接（内联形态，见 SQL
     * 注释——跨 mapper include 有装配顺序依赖，不引用 SearchDocMapper 片段）。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO> selectEnvironmentGroupCounts(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 2026-11-21 波7 K4（catalog-stats 成员规模直方图）：member_count 分桶聚合
     * （桶序 1/2-4/5-16/17-64/65-256/257+，bucket 列即 1 起桶序）。同表同款
     * EXISTS 授权下推；5 万行单表 GROUP BY 走全表顺序扫（与 countByOrigin 同量级）。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureMemberHistogramRow> selectMemberHistogram(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 2026-11-21 波8 B3（catalog-stats provider 维扩维）：provider_type 全量计数
     * （count=该 provider 的逻辑组数）。同表同款 EXISTS 授权下推（环境维先例）。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO> selectProviderGroupCounts(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);

    /**
     * 2026-11-21 波8 B3（adoption-audit 分片模式分布）：shard_pattern 分组计数
     * （null 归 NONE——非分片资源），groupCount=该模式的逻辑组数。同款 EXISTS
     * 授权下推。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO> selectShardPatternCounts(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);
}

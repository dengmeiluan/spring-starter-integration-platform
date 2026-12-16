package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceCountProjection;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 连接→资源关联计数物化表（V14 infra_connection_resource_count）的读写口。
 *
 * <p><b>SQL 全在 XML，不用注解</b>，两条硬理由：
 * <ol>
 *   <li>{@code infrastructureSqlSessionFactory} 未开启 {@code mapUnderscoreToCamelCase}，
 *       {@code @Select} + resultType 会让 snake_case 列<b>静默落 null</b>
 *       （Task 3 C1 教训）。必须走显式 {@code resultMap}。</li>
 *   <li>XML 只从 {@code classpath*:mapper/infrastructure/*.xml} 扫描
 *       （{@code InfrastructureMyBatisConfig:48-49}），落错目录<b>静默不装载</b>，
 *       运行时才炸 {@code Invalid bound statement}。</li>
 * </ol>
 *
 * <p><b>不加 {@code @Transactional}</b>：本模块 PG 数据源与宿主 {@code @Primary}
 * MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl:72-73}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。
 * 重算的两条语句由 {@code InfraConnectionResourceCountMaintainer} 的
 * {@code TransactionTemplate}（按名注入 infra PG 管理器）包起来。</p>
 */
public interface InfrastructureConnectionResourceCountMapper {

    /**
     * 重算给定源的计数：从事实表按 {@code (catalog_origin, source_key)} 聚合后 upsert。
     *
     * <p><b>只覆盖「还有活跃资源」的源</b>——聚合查询对一个资源全部下线的源不产生行，
     * 它的旧计数会原地不动。归零由 {@link #zeroOutSourceKeysWithoutActiveResources}
     * 负责，两条语句合起来才是完整的重算。</p>
     *
     * <p><b>非空契约</b>：{@code sourceKeys} 必须非空——空集合会生成 {@code in ()}
     * 的非法 SQL。调用侧在清洗后为空时直接短路不查库。</p>
     */
    int recomputeBySourceKeys(@Param("catalogOrigin") String catalogOrigin,
                              @Param("sourceKeys") List<String> sourceKeys);

    /**
     * 把「本批涉及、但已无任何活跃资源」的源计数归零。
     *
     * <p>不删行而是置 0：删掉的话读侧拿不到这个 key，会与「这条连接的资源还没扫过」
     * 混成同一种表现（都是 null）。0 和「不知道」是两件事——
     * 前者该显示「暂无归属资源」，后者不该显示任何数字。</p>
     */
    int zeroOutSourceKeysWithoutActiveResources(@Param("catalogOrigin") String catalogOrigin,
                                                @Param("sourceKeys") List<String> sourceKeys);

    /**
     * 按快照代际把 connectionId 映射到计数——连接列表读侧的唯一入口。
     *
     * <p>{@code connectionId → connection_source_key} 的映射<b>只能查库</b>：
     * connectionId 是 sourceKey 与另外五个字段的 SHA-256 摘要（单向），
     * 且一个 source 可对应多条连接。{@code infra_connection_snapshot_record}
     * 是同时持有两个键的唯一事实表。</p>
     *
     * <p>用 {@code snapshotVersion} 锁定代际而非扫全表：
     * {@code uk_infra_connection_snapshot_record (snapshot_id, connection_id)}
     * 正好是这个形状；不锁代际则 connection_id 上无索引，会退化成全表扫描。</p>
     *
     * <p><b>非空契约</b>：{@code connectionIds} 必须非空（{@code in ()} 非法 SQL）。</p>
     */
    List<InfrastructureConnectionResourceCountProjection> selectByConnectionIds(
            @Param("catalogOrigin") String catalogOrigin,
            @Param("snapshotVersion") String snapshotVersion,
            @Param("connectionIds") List<String> connectionIds);
}

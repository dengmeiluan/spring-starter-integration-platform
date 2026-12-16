package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * facet 值域物化 mapper（V9/V6 infra_facet_value）：快照 publish 事务内整表重算
 * （按 snapshot_version 清旧 + 批量 INSERT）+ suggest 侧前缀检索。
 *
 * <p>SQL 全部落 mapper/infrastructure/InfrastructureFacetValueMapper.xml，不用注解 SQL：
 * infrastructureSqlSessionFactory 未开启 mapUnderscoreToCamelCase，注解 + resultType
 * 会让 snapshot_version / update_time 这类 snake_case 列静默落 null（Task 3 C1 教训），
 * 必须走显式 resultMap。
 */
public interface InfrastructureFacetValueMapper {

    int deleteBySnapshotVersion(@Param("snapshotVersion") String snapshotVersion);

    /**
     * 按快照版本批量删除（2.0.190 保留策略）：facet 值域随每个已发布快照整批写入，
     * 旧版本的清理此前缺失——生产实测 19 万行/87MB 且按「快照/天」线性增长。
     * 非空契约由调用方保证（空集合会生成 IN () 非法 SQL）。
     */
    int deleteBySnapshotVersions(@Param("versions") List<String> versions);

    /**
     * 批量插入。
     * <p>非空契约：rows 必须非空——空集合会生成 VALUES 后悬空的非法 SQL，
     * 由调用侧（InfrastructureFacetValueRebuildService）的 isEmpty 守卫保证。</p>
     * <p>行数上限：单快照 facet 行 = 12 维度 × 各自基数，百行量级；每行 7 列参数，
     * 距 PG Bind 消息 UInt16 参数上限（65535，≈9300 行）有充足余量。</p>
     */
    int batchInsert(@Param("rows") List<InfrastructureFacetValue> rows);

    /**
     * suggest 主查询：中文 label 与原 value 双路前缀匹配——
     * 用户既可能敲「生产」也可能敲「prod」，两条都要命中。
     * 按 count 降序，让大桶先出现（人更可能在找大桶）。
     *
     * <p><b>keyword 必须由 {@code InfrastructureSuggestService.likePattern} 产出</b>：
     * SQL 比对的是 label_lower / value_lower 两个小写规范化列（这样 LIKE 的大小写语义
     * 不再取决于宿主库 collation），传未小写化的原词会让所有含大写字母的关键词静默零命中。
     */
    List<InfrastructureFacetValue> searchByLabelPrefix(@Param("snapshotVersion") String snapshotVersion,
                                                       @Param("keyword") String keyword,
                                                       @Param("limit") int limit);
}

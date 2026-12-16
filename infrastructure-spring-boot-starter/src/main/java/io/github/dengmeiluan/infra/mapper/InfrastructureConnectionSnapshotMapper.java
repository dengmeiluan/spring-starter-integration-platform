package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshot;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSourceState;
import io.github.dengmeiluan.infra.entity.InfrastructureRelatedConnectionProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceLocationProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionConfigCoordinateProjection;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface InfrastructureConnectionSnapshotMapper {

    int insertBuildingSnapshot(
            @Param("snapshot") InfrastructureConnectionSnapshot snapshot);

    int insertSnapshotRecords(
            @Param("records") List<InfrastructureConnectionSnapshotRecord> records);

    InfrastructureConnectionSnapshot selectPublishedSnapshotForUpdate();

    int markPublishedSnapshotSuperseded(
            @Param("snapshotId") Long snapshotId,
            @Param("supersededAt") LocalDateTime supersededAt);

    int markSnapshotPublished(
            @Param("snapshotId") Long snapshotId,
            @Param("publishedAt") LocalDateTime publishedAt);

    InfrastructureConnectionSnapshot selectPublishedSnapshot();

    List<InfrastructureConnectionSnapshotRecord> selectRecordsBySnapshotId(
            @Param("snapshotId") Long snapshotId);

    InfrastructureConnectionSnapshotRecord selectPublishedRecordByConnectionId(
            @Param("connectionId") String connectionId);

    /**
     * 按 dataId 批量取已发布记录（与 selectPublishedRecordByConnectionId 同族，单条→批量）。
     *
     * <p>一个 dataId 可登记多条连接，故返回集合而非单行；SQL 按健康严重度倒序排出，
     * 调用方取每个 dataId 的首行即得最坏态。
     */
    List<InfrastructureConnectionSnapshotRecord> selectPublishedRecordsByDataIds(
            @Param("dataIds") List<String> dataIds);

    /**
     * 2026-11-21 波10 R184 资源→连接反查：按 connection_source_key（=目录位置
     * source_key，V14 计数同域键）批量取「引用这些源的连接」投影行
     * （connection_id / displayName / provider_type）。一个 source 可对应多条连接
     * （V14 判例），全部返回；displayName 提取失败回退 instance_name/data_id。
     *
     * <p><b>非空契约</b>：{@code sourceKeys} 必须非空（{@code in ()} 非法 SQL）。
     * 调用侧为空时短路不查库。</p>
     */
    List<InfrastructureRelatedConnectionProjection> selectPublishedConnectionsBySourceKeys(
            @Param("sourceKeys") List<String> sourceKeys);

    List<InfrastructureRelatedConnectionProjection> selectPublishedConnectionsBySourceKeysAndEnvironments(
            @Param("sourceKeys") List<String> sourceKeys,
            @Param("environments") List<String> environments);

    /**
     * 2026-11-22 波14 P0-1 连接→资源反查：PUBLISHED 快照内该连接（可能多行，
     * 不假设单行）的 connection_source_key 集合 join 目录活跃位置行——
     * {@code selectPublishedConnectionsBySourceKeys} 的对称逆向（同源坐标 join，
     * source_key=dataId 域键）。displayName 从逻辑组表 COALESCE（无组行=null）；
     * 同 resourceKey 多环境多行，聚合归服务层。读侧 join 目录/逻辑组两张表
     * 不改其域逻辑（读 SQL 放连接域 mapper，判例同 catalog 侧反查连接表）。
     */
    List<InfrastructureConnectionResourceLocationProjection>
            selectResourceLocationsByConnectionId(
                    @Param("catalogOrigin") String catalogOrigin,
                    @Param("connectionId") String connectionId);

    /**
     * 有界连接→资源反查（SQL 下推 {@code LIMIT #{limit}}），避免单连接 4 万行全量物化进 JVM。
     */
    List<InfrastructureConnectionResourceLocationProjection>
            selectResourceLocationsByConnectionIdLimited(
                    @Param("catalogOrigin") String catalogOrigin,
                    @Param("connectionId") String connectionId,
                    @Param("limit") int limit);

    /**
     * 连接关联资源快速去重计数（跳过逻辑组表 JOIN 与排序），供有界分页返回精确总数。
     */
    long countDistinctResourcesByConnectionId(
            @Param("catalogOrigin") String catalogOrigin,
            @Param("connectionId") String connectionId);

    /**
     * 2026-11-22 波14 P0-2 连接→配置坐标反查：PUBLISHED 快照内该连接全部记录行
     * 的来源配置坐标强类型列（namespace/group/dataId）——「这条连接的定义文件」。
     * 坐标可能部分为 null（连接无配置坐标来源），由服务层过滤空 dataId 行。
     */
    List<InfrastructureConnectionConfigCoordinateProjection>
            selectConfigCoordinatesByConnectionId(
                    @Param("connectionId") String connectionId);

    int updatePublishedRecordVerification(
            @Param("record") InfrastructureConnectionSnapshotRecord record);

    /**
     * 连接元数据新鲜度（2026-11-25，census 第二层，只读目录、不触达中间件）。
     *
     * <p>按已发布快照代际把 connectionId 映射到 {@code infra_resource_scan_state}：
     * {@code connection_source_key = source_key} 是 V14 计数同域键，快照记录行必有；
     * 不用 {@code locator_connection_id}（可空，老状态行会漏）。
     * 无扫描状态行的连接不出现在结果里——调用侧据此标 NEVER_SCANNED，
     * 不是「刚扫过」。</p>
     *
     * <p><b>非空契约</b>：{@code connectionIds} 必须非空（{@code in ()} 非法 SQL）。</p>
     */
    List<io.github.dengmeiluan.infra.entity.InfrastructureConnectionScanFreshnessProjection>
            selectScanFreshnessByConnectionIds(
                    @Param("catalogOrigin") String catalogOrigin,
                    @Param("snapshotVersion") String snapshotVersion,
                    @Param("connectionIds") List<String> connectionIds);

    /**
     * publish 切换时把上一 published 快照的验证结论继承到新快照的 staged 行
     * （仅旧行 last_verified_at 非空时）。
     */
    int carryOverVerification(@Param("previousSnapshotId") Long previousSnapshotId,
                              @Param("newSnapshotId") Long newSnapshotId,
                              @Param("now") LocalDateTime now);

    /**
     * 单行健康四列写回（2026-11-28）。仅供发布事务内「继承验证结论后重算健康」使用——
     * 健康是派生值，必须在 connectivity 最终确定之后重新算，不能从旧行复制。
     */
    int updateRecordHealth(@Param("snapshotId") Long snapshotId,
                           @Param("connectionId") String connectionId,
                           @Param("healthState") String healthState,
                           @Param("healthReasonCode") String healthReasonCode,
                           @Param("healthReasonText") String healthReasonText,
                           @Param("healthNextAction") String healthNextAction);

    int upsertSourceState(
            @Param("state") InfrastructureConnectionSourceState state);

    List<InfrastructureConnectionSourceState> selectAllSourceStates();

    int deleteBuildingSnapshot(@Param("snapshotId") Long snapshotId);

    /**
     * 按发布时间倒序跳过保留窗口后，返回超出窗口的快照 id（快照主表保留，
     * 仅用于驱动 record 表清理）。
     */
    List<Long> selectExpiredSnapshotIds(@Param("keepLatest") int keepLatest);

    /** 超出保留窗口的已发布快照版本号（facet 值域清理用，2.0.190）。 */
    List<String> selectExpiredSnapshotVersions(@Param("keepLatest") int keepLatest);

    /**
     * 按快照 id 批量删除快照记录（调用方负责分批控制单批大小）。
     */
    int deleteRecordsBySnapshotIds(@Param("ids") List<Long> ids);
}

package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 连接检索投影 mapper（V5 infra_connection_search_doc）：快照 publish 状态翻转事务内
 * 整行重写（清旧投影 + 全量 upsert）+ 检索侧分页/计数（pdb.* 方言，pg-search 集成测试覆盖）。
 * origin 为 String 恒 'DEFAULT' 字面量：连接快照体系无 origin 枚举（与 V5 初始化一致）。
 */
public interface InfrastructureConnectionSearchDocMapper {

    /**
     * 批量 upsert（ON CONFLICT (catalog_origin, connection_id) 整行重写）。
     * <p>非空契约：docs 必须非空——空集合会生成 VALUES 后悬空的非法 SQL，
     * 由调用侧（InfrastructureConnectionSnapshotStoreImpl publish 事务）保证非空。</p>
     * <p>行数上限：单条语句绑定参数受 PG extended protocol Bind 消息 UInt16 上限 65535
     * 约束，每行 27 列参数（V15 补入四个 health_* 列由 17 升到 21，C0 再补六个
     * scope 提升列升到 27）→ 理论上限 ≈ 2427 行。当前连接量级（数百行）单批安全；若未来快照行数接近/超过 3120，
     * 调用侧需分批（每批 ≤ 3000 行留余量）。</p>
     */
    int upsertBatch(@Param("docs") List<InfrastructureConnectionSearchDoc> docs);

    /**
     * Plan2-C0：筛选范围 KPI 聚合下推——一条条件聚合 SQL 替代「整范围 selectPage 读回
     * 逐行解 detail_json」（性能可验证边界 §2.3(a)）。whereSql 仅来自与 selectPage 同一
     * 白名单产物；谓词与 InfrastructureConnectionServiceImpl.isScopeDirectlyUsable/
     * scopeSummaryOf 互为镜像（2.0.32 纪律），端到端一致性由
     * InfrastructureConnectionScopeSummaryPushdownTest 钉死。
     */
    InfrastructureConnectionScopeSummaryVO selectScopeSummary(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion,
            @Param("whereSql") String whereSql);

    int deleteByOrigin(@Param("origin") String origin);

    /**
     * 按 connectionId 单行点查（2026-11-27 2s 收口）：uk(catalog_origin, connection_id)
     * 直命中，替代「关键词模糊找 id」与「扫 1000 行精确比对」两条老路。
     * 多版本残留取最新一行（publish 清旧投影，理论上仅一行）。
     */
    InfrastructureConnectionSearchDoc selectByConnectionId(@Param("origin") String origin,
            @Param("connectionId") String connectionId);

    /** whereSql/orderBySql 仅来自 SearchQueryRouter 白名单产物（Task 5），非用户裸输入。 */
    List<InfrastructureConnectionSearchDoc> selectPage(@Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion,
            @Param("whereSql") String whereSql, @Param("orderBySql") String orderBySql,
            @Param("offset") int offset, @Param("pageSize") int pageSize);

    long count(@Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion,
            @Param("whereSql") String whereSql);

    // ---- facets（Task 8：list 服务端分页新契约，五维轻 GROUP BY，288 行量级 <10ms）----

    List<InfrastructureFacetCountVO> environmentFacets(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion);

    List<InfrastructureFacetCountVO> productTypeFacets(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion);

    List<InfrastructureFacetCountVO> parseStatusFacets(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion);

    List<InfrastructureFacetCountVO> credentialStatusFacets(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion);

    List<InfrastructureFacetCountVO> architectureFacets(
            @Param("origin") String origin,
            @Param("snapshotVersion") String snapshotVersion);

    /**
     * LIVE 验证结论对称写回投影提升列（updatePublishedRecordVerification 的投影侧
     * 同款）：origin+connectionId+snapshotVersion 定位当前 PUBLISHED 代际行，代际
     * 轮换后 where 不命中即自然 no-op。仅覆盖提升列（detail_json 时点值不动——
     * 列表读提升列已是新值）；失败不阻断验证主流程（调用侧 log.warn 后继续）。
     * <p>健康四列（V15）同批写回：健康结论是 connectivityStatus 的派生值，改了源不改
     * 派生值，列表就会把「可达」与「未验证」并排显示。四个值必须由调用侧用
     * {@code InfrastructureConnectionSnapshotHealthProjector} <b>重算</b>后传入，
     * 不得复制上一代的值。</p>
     */
    int updateVerificationColumns(@Param("origin") String origin,
            @Param("connectionId") String connectionId,
            @Param("snapshotVersion") String snapshotVersion,
            @Param("connectivityStatus") String connectivityStatus,
            @Param("latencyMs") Long latencyMs,
            @Param("lastVerifiedAt") LocalDateTime lastVerifiedAt,
            @Param("healthState") String healthState,
            @Param("healthReasonCode") String healthReasonCode,
            @Param("healthReasonText") String healthReasonText,
            @Param("healthNextAction") String healthNextAction);
}

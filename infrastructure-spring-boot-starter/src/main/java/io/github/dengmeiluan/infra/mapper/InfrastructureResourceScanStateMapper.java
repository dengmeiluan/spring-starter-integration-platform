package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.catalog.InfrastructureScanCoverage;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Set;

public interface InfrastructureResourceScanStateMapper {

    int upsert(@Param("state") InfrastructureResourceScanState state);

    List<InfrastructureResourceScanState> selectBySourceKeys(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKeys") List<String> sourceKeys);

    /**
     * 全量扫描状态行（2026-11-25 2.0.159，陈旧来源刷新选源用）。
     *
     * <p>行数与来源数同阶（生产 329 连接量级 ≈ 数百行），一次取回在内存里判新旧，
     * 避免按发现来源逐个点查。只读目录表，不触达任何中间件。</p>
     */
    List<InfrastructureResourceScanState> selectAllByOrigin(
            @Param("origin") InfrastructureCatalogOrigin origin);

    /** T14：退避中（next_attempt_after 未到）的来源键——调度器跳过。 */
    /** 2.0.180：只更新内容摘要（扫描成功后调用；行不存在则无行可更，返 0）。 */
    int updateReconcileDigest(@Param("origin") InfrastructureCatalogOrigin origin,
                              @Param("sourceKey") String sourceKey,
                              @Param("digest") String digest);

    List<String> selectBackoffBlockedSourceKeys(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("now") java.time.LocalDateTime now);

    /**
     * 登记对账（2026-11-26，2.0.229）：删除已无注册行的孤儿扫描状态行。
     *
     * <p>只在「注册行已被本轮退役」之后调用（sourceKeys = 刚删掉注册行的键集合），
     * 并且要求状态行 update_time 早于 staleBefore——仍在其它作用域存活、或刚被扫过的
     * 来源（哪怕资源数为 0）不会被误删。NOT EXISTS 让扫描状态跟随注册事实，而不是
     * 自己成为第二份「永远 FAILED」的真相。</p>
     */
    int deleteScanStatesWithoutRegistry(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("sourceKeys") List<String> sourceKeys,
            @Param("staleBefore") java.time.LocalDateTime staleBefore);
    /**
     * 按授权后的来源集聚合扫描状态计数。
     * <p>
     * 重要：sourceKeys 必须是调用方已授权可见的来源集（经过业务层过滤），
     * 否则会泄漏调用方无权限看到的来源扫描状态（授权后门）。
     *
     * @param origin     目录来源
     * @param sourceKeys 已授权来源键集（LinkedHashSet 去重+保序）
     * @return 各状态的计数（只含 scan_state 中存在的状态）
     */
    List<InfrastructureScanCoverage.StatusCount> aggregateStatusCounts(
        @Param("origin") InfrastructureCatalogOrigin origin,
        @Param("sourceKeys") Set<String> sourceKeys
    );

    /**
     * 授权来源集内的失败来源行（FAILED/PARTIAL，连续失败降序封顶 20）——
     * 凭据失败清单投影。授权纪律同 {@link #aggregateStatusCounts}。
     */
    List<InfrastructureResourceScanState> selectFailureRowsBySourceKeys(
        @Param("origin") InfrastructureCatalogOrigin origin,
        @Param("sourceKeys") Set<String> sourceKeys
    );

    /**
     * GC 治理（2026-09-14）：幂等持久化最近一次全量深扫的结构签名。
     * 无状态行时插入占位行（status=SUCCESS，随后被协调器状态回写覆盖其余列）；
     * 有行时只动签名两列，不碰退避/成败状态。
     */
    int upsertStructureSignature(
            @Param("catalogOrigin") InfrastructureCatalogOrigin catalogOrigin,
            @Param("sourceKey") String sourceKey,
            @Param("signature") String signature,
            @Param("signatureMillis") Long signatureMillis);

    /** GC 治理（2026-09-14）：读回签名两列（无记录返回 null）。 */
    InfrastructureResourceScanState selectStructureSignature(
            @Param("catalogOrigin") InfrastructureCatalogOrigin catalogOrigin,
            @Param("sourceKey") String sourceKey);

    /**
     * 2026-11-21 波7 K4（adoption-audit）：孤儿嫌疑行——扫描态异常（判据写死在 SQL
     * 注释：status='FAILED' / consecutive_failures≥3 / last_attempt_at 为 null 或
     * 落后 staleBefore=24h）且该 source_key 名下活跃目录行数 &gt;0（源正常下线资源已清
     * 的不算孤儿）。providerType 由源注册表 LEFT JOIN 补齐（无注册行=null）。
     * 授权纪律同 {@link #aggregateStatusCounts}：authzSourceKeys 必须是授权集合。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureOrphanSuspectRow> selectOrphanSuspects(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys,
            @Param("staleBefore") java.time.LocalDateTime staleBefore);

    /**
     * 2026-11-21 波8 B3（扫描计数一致性对账）：per-source 三元组查询——
     * scannedCount（resource_count）vs catalogActiveCount（目录活跃行数子查询），
     * delta 由服务层计算。provider/environment 由源注册表 LEFT JOIN 补齐。
     * 授权纪律同 {@link #selectOrphanSuspects}：authzSourceKeys 必须是授权集合。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow> selectCountReconciliation(
            @Param("origin") InfrastructureCatalogOrigin origin,
            @Param("authzSourceKeys") List<String> authzSourceKeys);
}

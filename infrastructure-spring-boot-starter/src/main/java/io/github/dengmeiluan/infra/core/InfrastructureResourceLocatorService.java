package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceRefreshRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceNoteVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public interface InfrastructureResourceLocatorService {

    InfrastructureResourceOptionsVO options(InfrastructureAccessScope access);

    /**
     * 来源声明（控制台「接入与规则」页）：授权来源的注册事实 + 扫描计数 + 可读规则。
     *
     * <p>只读、按授权集合下推，不返回任何未持久化的字段；单源部署若宿主未实现该端点
     * 语义，控制台按契约降级为接入指引（见 docs/SPI-CONTRACT.md）。
     */
    List<io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO> sources(
            InfrastructureAccessScope access);

    PageResult<InfrastructureResourceGroupVO> search(
            InfrastructureResourceQuery query, InfrastructureAccessScope access);

    /**
     * 旧三参形态（无结构化收窄）：两过滤全缺 = 行为零变化（向后兼容，由实现类
     * 转发到五参重载的空过滤分支）。既有调用方与契约测试钉住该语义。
     */
    default List<InfrastructureResourceSuggestVO> suggest(
            String keyword, int limit, InfrastructureAccessScope access) {
        return suggest(keyword, null, null, limit, access);
    }

    /**
     * 2026-11-22 suggest 结构化收窄：建议与列表过滤态同构——可选
     * environments/productTypes 与主搜过滤同一套校验（非法环境值 400；prod 门禁
     * 与主搜同语义）并下推 BM25 查询 WHERE。两参全缺 = 行为零变化。
     */
    List<InfrastructureResourceSuggestVO> suggest(
            String keyword,
            List<String> environments,
            List<InfrastructureProductType> productTypes,
            int limit,
            InfrastructureAccessScope access);

    /**
     * 2026-11-22 资源 owner/备注标签（V21）读：view 权 + 与 detail 同源的
     * requirePersisted / 生产位置门禁。未标注资源返回 ownerName/note 为 null 的
     * VO（不是 404）——「没标注」是合法业务态。
     */
    InfrastructureResourceNoteVO getNote(
            String resourceKey, InfrastructureAccessScope access);

    /**
     * 2026-11-22 资源 owner/备注标签（V21）写：view + config 双权（与 verify /
     * live-search 同族——备注是对目录展示面的补充配置）。operator 由实现层从
     * 安全上下文取，绝不来自请求参数。owner/note 均可 null（清空标注）。
     */
    InfrastructureResourceNoteVO upsertNote(
            String resourceKey, String ownerName, String note,
            InfrastructureAccessScope access);

    InfrastructureCatalogStatsVO catalogStats(InfrastructureAccessScope access);

    /**
     * 2026-11-21 波7 K4：实例×资源类型交叉计数（热力矩阵）。catalog 事实表
     * GROUP BY（active+origin+authzSourceKeys 下推）；只挂 view 权限。
     */
    io.github.dengmeiluan.infra.vo.InfrastructureInstanceTypeMatrixVO instanceTypeMatrix(
            InfrastructureAccessScope access);

    /**
     * 2026-11-21 波7 K4：跨源收养审计——跨源组（同 logical_identity 多 source_key，
     * 上限 200+truncated）+ 孤儿嫌疑（扫描态异常且仍有活跃资源）。只挂 view 权限。
     *
     * <p>2026-11-22 翻页补缺：offset 与 200 上限配合的真翻页（首屏 offset=0；
     * 截断时响应 nextOffset=offset+200，前端据此取下一页；truncated 仍按上限+1
     * 判定，排序双键稳定）。负 offset → INVALID_REQUEST。</p>
     */
    io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO adoptionAudit(
            int offset, InfrastructureAccessScope access);

    InfrastructureResourceDetailVO detail(
            String resourceKey, InfrastructureAccessScope access);

    InfrastructureTableMetadataVO tableMetadata(
            String resourceKey, String structureVariantId,
            InfrastructureAccessScope access);

    /** 1.0.5：TOPIC 配置定义（懒加载端点；白名单 KV 文本）。 */
    io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO topicConfigs(
            String resourceKey, InfrastructureAccessScope access);

    /** 1.0.5：ES INDEX mapping 定义（懒加载端点；JSON 原文）。 */
    io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO indexMapping(
            String resourceKey, InfrastructureAccessScope access);

    /** 2026-09-01：KAFKA 消费组详情（懒加载端点；state/成员/lag 快照 KV）。 */
    io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO consumerGroupDetails(
            String resourceKey, InfrastructureAccessScope access);

    /** 2026-09-04：资源元信息实时面板（ResourceDetailPanelProvider SPI 分发；TTL 由 provider 下发）。 */
    io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO detailPanels(
            String resourceKey, InfrastructureAccessScope access);

    /**
     * 2026-09-01 单资源刷新（用户拍板「要支持资源本身单刷新」）：定向重扫该资源
     * 所属来源，只 reconcile 该资源一行。返回终态 status 名（SUCCESS/PARTIAL）。
     */
    String refreshSingleResource(String resourceKey, InfrastructureAccessScope access);

    InfrastructureResourceVerifyVO verify(
            InfrastructureResourceVerifyRequest request, InfrastructureAccessScope access);

    InfrastructureResourceLiveSearchVO liveSearch(
            InfrastructureResourceLiveSearchRequest request, InfrastructureAccessScope access);

    InfrastructureResourceRefreshVO refresh(
            InfrastructureResourceRefreshRequest request, InfrastructureAccessScope access);

    default InfrastructureResourceRefreshVO refresh(
            InfrastructureResourceRefreshRequest request,
            InfrastructureAccessScope access,
            Consumer<io.github.dengmeiluan.infra.catalog.InfrastructureResourceRefreshProgress>
                    progressObserver,
            BooleanSupplier cancellationRequested) {
        return refresh(request, access);
    }

    InfrastructureConsoleLinkVO consoleLink(
            InfrastructureConsoleLinkRequest request, InfrastructureAccessScope access);

    /**
     * 清空派生聚合缓存（stats/facets/矩阵/审计，60s TTL，2026-11-24）。
     * 调度器路径（{@code /refresh-all}）不经过 {@link #refresh} 的包装，
     * 由控制器在任务前后显式触发，避免刷新完成后 KPI/分布仍是旧值。
     */
    default void invalidateAggregates() {
    }
}

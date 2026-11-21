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
import io.github.dengmeiluan.infra.vo.InfrastructureResourceSuggestVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;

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

    List<InfrastructureResourceSuggestVO> suggest(
            String keyword, int limit, InfrastructureAccessScope access);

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
     */
    io.github.dengmeiluan.infra.vo.InfrastructureAdoptionAuditVO adoptionAudit(
            InfrastructureAccessScope access);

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
}

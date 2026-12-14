package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.common.PageQuery;

import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import lombok.Data;

import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

@Data
public class InfrastructureResourceQuery extends PageQuery {

    @Size(max = 128)
    private String keyword;

    /** 1.0.10：父级路径精确过滤（「库包含表」场景——搜某库下的全部表）。 */
    @Size(max = 256)
    private String parentPath;

    private InfrastructureMatchMode matchMode;

    /** 2026-09-05 记忆性#8 收口：10→25——资源类型 12 个/产品类型 11 个，全选即撞 10 上限；25 覆盖全枚举+余量，防滥用边界仍在。 */
    @Size(max = 25)
    private List<String> environments = new ArrayList<>();

    @Size(max = 25)
    private List<InfrastructureProductType> productTypes = new ArrayList<>();

    @Size(max = 25)
    private List<InfrastructureResourceType> resourceTypes = new ArrayList<>();

    @Size(max = 4)
    private List<InfrastructureStructureStatus> structureStatuses = new ArrayList<>();

    /**
     * 2026-11-21 波9 W-J3（列表级位置健康过滤）：按位置的连接健康态过滤资源组——
     * 「只看挂在（不）健康来源上的资源」。值域=detail.locationHealth 的四态
     * HEALTHY/DEGRADED/BLOCKED/UNKNOWN（{@code InfrastructureConnectionHealthState}，
     * 落库列 health_state 大写四态），不是资源自身的结构状态。服务层归一大写白名单
     * 校验（口径与连接侧 healthStates 同款）；组聚合语义=组内任一位置命中即入选。
     * List&lt;String&gt; 而非枚举：对齐连接侧 InfrastructureConnectionQuery.healthStates
     * （大小写归一发生在 normalizer，绑枚举会把 400 与 500 的边界搞混）。
     */
    @Size(max = 4)
    private List<String> locationHealth = new ArrayList<>();

    /**
     * 2026-11-21 波7 K4（sourceIds 真接线）：按来源过滤（值=source_key，即 /sources
     * 下发的 sourceId）。前端此前已在 POST body 传该字段（旧后端忽略）；本字段接入
     * 后在服务层与授权 source_key 集合求交——交集即下推半连接的 IN 列表，未授权/
     * 不存在的 id 自然落空集（空结果，fail-closed），不产生越权面。
     */
    @Size(max = 25)
    private List<String> sourceIds = new ArrayList<>();

    /**
     * keyset 分页游标（2.0.13 可选参数）：上一页末条 display_name。
     * 提供时服务端走 keyset（display_name > cursor ORDER BY display_name LIMIT pageSize，
     * 恒定 O(1) 深页性能）；不提供时走原 offset 分页（完全向后兼容）。
     * 仅字典序排序（默认模式）下有效。
     */
    @Size(max = 256)
    private String cursor;

    /**
     * 二百四十四批 F：显式排序键（跨页排序下推——此前页内客户端 sorter 在窗口化
     * 渲染下只重排渲染窗切片，排序语义是假的）。白名单 instanceCount/lastSeenAt/
     * displayName 在服务端 resourceOrderByOf；未知键忽略回退既有排序。
     */
    @Size(max = 32)
    private String sortBy;

    /** asc/desc（大小写不敏感）；缺省 asc */
    @Size(max = 8)
    private String sortOrder;
}

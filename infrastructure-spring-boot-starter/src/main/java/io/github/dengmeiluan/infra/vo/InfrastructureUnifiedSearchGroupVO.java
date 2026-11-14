package io.github.dengmeiluan.infra.vo;

import lombok.Data;

import java.util.List;

/**
 * 命令面板跨对象搜索的一个分组（Task 8b 查询侧）。
 *
 * <p>响应体用 <b>分组数组</b> 而不是 {@code {objectType: [...]}} 的对象映射：
 * JSON 对象的键序在部分客户端（尤其是经过一次 parse/stringify 往返后）不保证保留，
 * 而分组顺序在本模块是**产品决策**（连接最前，见
 * {@code InfrastructureUnifiedSearchService} 的 GROUP_ORDER）。用数组把顺序钉进
 * 数据结构本身，前端不需要再知道那个顺序、也无法把它弄丢。</p>
 *
 * <p>{@code label} 由服务端下发而非前端查表：命令面板要显示的是「连接 / 资源 /
 * 平台链接」，把这张表放前端就等于同一份产品文案在两处维护。</p>
 *
 * <p>序列化策略同 {@link InfrastructureUnifiedSearchVO}：本类型进 HTTP 响应体，
 * 必须是 Lombok {@code @Data} 的标准 getter 形态。本模块另有若干手写值对象用
 * 无 {@code get} 前缀的访问器，Jackson 默认不识别、会把整个对象**静默**序列化成
 * <code>{}</code>——不报错，前端拿到空壳。契约由
 * {@code InfrastructureUnifiedSearchQueryServiceTest#groupVoSerializesFieldsRatherThanAnEmptyObject}
 * 真调 ObjectMapper 守卫。</p>
 */
@Data
public class InfrastructureUnifiedSearchGroupVO {
    /** CONNECTION / RESOURCE / PLATFORM_LINK，前端据此决定跳转目标。 */
    private String objectType;
    /** 该类型的中文名（「连接」/「资源」/「平台链接」），服务端下发。 */
    private String label;
    /** 组内条目，保留上游 SQL 的相关性顺序。 */
    private List<InfrastructureUnifiedSearchVO> items;
}

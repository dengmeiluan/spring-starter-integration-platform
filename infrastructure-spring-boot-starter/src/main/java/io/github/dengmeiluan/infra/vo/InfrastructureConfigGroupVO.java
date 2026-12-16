package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

/**
 * 跨命名空间的「分组索引」条目（2026-11-18）。
 *
 * <h3>为什么需要服务端索引</h3>
 * 前端做「跨命名空间按 group 检索」时，只能把每个命名空间的分页配置全量拉下来
 * 再在浏览器里过滤（qa/uat/prd 合计约 1351 条）。那既是流量放大，也让「换个关键字」
 * 每次都重拉。服务端缓存一份 {@code (namespaceId, group, configCount)} 索引后：
 *
 * <ul>
 *   <li>关键字检索在内存里完成，不再触达数据面；</li>
 *   <li>索引本身按 TTL 刷新（默认 60s），所以「刚新建的分组」最多延迟一个 TTL 出现——</li>
 *   <li>这条延迟必须让调用方看得见，故带 {@code staleAfterMillis}，不要让人以为它是实时的。</li>
 * </ul>
 *
 * <p>为什么不走 Nacos 的通配查询：实测 {@code group=*redis*} 在 MSE 上直接 504 网关超时，
 * 而 {@code group=redis} 是精确匹配。服务端索引是唯一不依赖通配的可行路径。
 */
@Value
@Builder
public class InfrastructureConfigGroupVO {

    /** 分组所属命名空间。 */
    String namespaceId;

    /** 分组名（原样，未做大小写归一）。 */
    String group;

    /** 该分组下的可见配置条数；计数不可得时为 {@code -1}（不是 0）。 */
    int configCount;

    /** 索引生成时刻距读取时刻的毫秒数——调用方据此判断结果有多新。 */
    long staleAfterMillis;
}

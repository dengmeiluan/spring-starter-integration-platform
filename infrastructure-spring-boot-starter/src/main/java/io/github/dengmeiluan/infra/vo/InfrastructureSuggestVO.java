package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/**
 * 命令面板的「收窄范围」候选项。
 * 前端渲染为「环境 = 生产　▂▂▂　42」，其中 share 驱动横条宽度。
 *
 * <p>刻意用 Lombok {@code @Data} 生成标准 getter，而不是本模块 Java 8 值对象
 * 常见的无 {@code get} 前缀访问器（{@code state()} / {@code reasonText()} 那种）：
 * 本类直接进 HTTP 响应体，无前缀访问器会被 Jackson 静默序列化成 {@code {}}——
 * 不报错，前端拿到空壳。守卫见
 * {@code InfrastructureSuggestServiceTest#suggestVoSerializesToRealFieldsRatherThanAnEmptyObject}。
 */
@Data
public class InfrastructureSuggestVO {
    /** 维度原值，如 environment。 */
    private String dimension;
    /** 维度中文名，如「环境」——用户不需要知道它叫 environment。 */
    private String dimensionLabel;
    /** 维度值原值，如 prod。 */
    private String value;
    /** 维度值中文名，如「生产」。 */
    private String label;
    /** 该值命中的连接数。 */
    private long count;
    /** 相对全量的占比，供横条渲染；总量为 0 时为 0。 */
    private double share;
}

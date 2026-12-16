package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/**
 * 命令面板跨对象搜索的统一结果行（Task 8）。
 *
 * <p>序列化策略：本类型会进 HTTP 响应体，故用 Lombok {@code @Data} 生成**标准 getter**。
 * 本模块另有若干 Java 8 手写值对象采用无 {@code get} 前缀的访问器
 * （如 {@code InfrastructureHealthVerdict#state()}），那种形态 Jackson 默认不识别，
 * 会把整个对象静默序列化成 <code>{}</code>——不报错，前端拿到空壳。
 * 契约由 {@code InfrastructureUnifiedSearchServiceTest#voSerializesFieldsRatherThanAnEmptyObject}
 * 真调 ObjectMapper 守卫，不靠肉眼看注解。</p>
 */
@Data
public class InfrastructureUnifiedSearchVO {
    /** CONNECTION / CONFIG / PLATFORM_LINK（CONFIG 走活桥：2026-11-21 起配置坐标实时并入，仅坐标不触内容）。 */
    private String objectType;
    /** 该对象在其自身域内的主键（connectionId / resourceKey / linkId）。 */
    private String objectKey;
    /** 主标识，如「行情主库」。 */
    private String title;
    /** 次要说明，如「MySQL 8.0 · 10.20.3.11:3306/quote」。 */
    private String subtitle;
    private String environment;
    private String productType;
    /** 仅连接有值；供命令面板「待处理」分组直接筛出异常。 */
    private String healthState;
}

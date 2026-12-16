package io.github.dengmeiluan.infra.vo;

import lombok.Data;

/**
 * 一个「常用视图」的出参（Task 10）。
 *
 * <p>序列化策略：本类型会进 HTTP 响应体，故用 Lombok {@code @Data} 生成<b>标准 getter</b>。
 * 本模块另有若干 Java 8 手写值对象采用无 {@code get} 前缀的访问器
 * （如 {@code InfrastructureHealthVerdict#state()}），那种形态 Jackson 默认不识别，
 * 会把整个对象<b>静默序列化成 <code>{}</code></b>——不报错，前端拿到空壳。
 * 契约由 {@code InfrastructureSavedViewServiceTest#voSerializesFieldsRatherThanAnEmptyObject}
 * 真调 {@code ObjectMapper} 守卫，不靠肉眼看注解。</p>
 *
 * <p><b>刻意不出 {@code userId}</b>：它是调用者自己的内部标识，对前端毫无用处，
 * 而回显它会诱导前端把它当参数再传回来——「身份从请求参数取」正是本任务
 * 要在结构上排除掉的东西。</p>
 *
 * <p><b>刻意不出两个时间列</b>：列表、套用、删除三件事都不需要它们，而给一个
 * 被多宿主依赖的 starter 的响应体加 {@code java.time} 字段，会把出参形状
 * 绑到「宿主的 ObjectMapper 有没有注册 JavaTimeModule」上。
 * {@code update_time} 在库里仍被正确推进（V13 文件头的要求），只是不出参。</p>
 */
@Data
public class InfrastructureSavedViewVO {

    /** 删除时用的句柄。用它而不是名字：改名功能一旦出现，名字就不是稳定句柄了。 */
    private Long id;

    /** 页面域，今天恒为 {@code connections}（{@code InfrastructureSavedViewCodec.supportedScopes()}）。 */
    private String scope;

    private String name;

    /**
     * 稳定序列化的筛选条件原文。出参给它有一个具体用途：
     * 前端把当前筛选条件用同一份编码算出来后<b>逐字节比对</b>，就能标出
     * 「你现在看的就是这个视图」，也能在保存前发现「这组条件已经存过了」。
     * 那是 V13 刻意不给 {@code filter_json} 加唯一约束时指定的解决路径
     * （「由稳定编码 + 应用侧比对解决，不由 DDL 兜」）。
     */
    private String filterJson;

    /**
     * 可直接跳转/分享的 URL 片段（如 {@code #/connections?environments=prod}）。
     *
     * <p><b>{@code null} 有唯一一种含义：这一行的 {@code filterJson} 解不开。</b>
     * 正常情况下它永不为 null——连「无条件」的视图也会得到
     * {@code #/connections?}（非空串）。故前端可以、并且应该把 null 当作
     * 「这个视图坏了，不要假装能打开它」，而不是与「没有条件」混为一谈。
     * 这是账本里那条「两种 null 必须视觉表现不同」的同款要求。</p>
     */
    private String urlFragment;
}

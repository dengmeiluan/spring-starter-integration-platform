package io.github.dengmeiluan.infra.core;

/** 连接健康结论四态：前端「健康即沉默」的服务端根基。 */
public enum InfrastructureConnectionHealthState {
    /** 可直接取用，前端不渲染任何状态元素。 */
    HEALTHY,
    /** 能拿到配置但连通/权限有损，前端行内提示但不阻断取用。 */
    DEGRADED,
    /** 当前拿不到可用配置，前端必须给出 nextAction。 */
    BLOCKED,
    /** 尚未验证或不适用验证，前端以中性色呈现，不算异常。 */
    UNKNOWN
}

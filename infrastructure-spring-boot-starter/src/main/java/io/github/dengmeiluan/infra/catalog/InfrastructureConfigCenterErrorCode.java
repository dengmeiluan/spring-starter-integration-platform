package io.github.dengmeiluan.infra.catalog;

/**
 * 服务配置中心的错误码。
 *
 * <p>三个码各自对应一种**必须区分**的失败，任何一个被渲染成「空列表」都是事故：
 * <ul>
 *   <li>{@link #NAMESPACE_NOT_VISIBLE}：命名空间不存在**或**存在但未登记——两者返回同一个码，
 *       不泄露「存在但你没权限」这一事实；</li>
 *   <li>{@link #DATA_PLANE_TIMEOUT}：数据面超时——页面必须显示可重试的失败态，
 *       绝不能显示「该命名空间没有配置」；</li>
 *   <li>{@link #CONFIG_NOT_FOUND}：单份配置读取不到（已删除/无权限/不存在）。</li>
 *   <li>{@link #HISTORY_NOT_AVAILABLE}：该数据面不支持配置历史查询（Nacos v1 history
 *       端点在 MSE 上是否开放不确定——可达即用，不可达如实报「不可用」，绝不伪造
 *       「没有历史」的空列表）。</li>
 *   <li>{@link #LISTENER_NOT_AVAILABLE}：该数据面不支持监听者查询（Nacos v1 listener
 *       端点同上不确定——不可达/形态不对如实报「不可用」，绝不伪造「没有实例在监听」
 *       的空列表，那会把推送故障误判成正常）。</li>
 * </ul>
 */
public enum InfrastructureConfigCenterErrorCode {
    NAMESPACE_NOT_VISIBLE("NAMESPACE_NOT_VISIBLE"),
    DATA_PLANE_TIMEOUT("DATA_PLANE_TIMEOUT"),
    CONFIG_NOT_FOUND("CONFIG_NOT_FOUND"),
    HISTORY_NOT_AVAILABLE("HISTORY_NOT_AVAILABLE"),
    LISTENER_NOT_AVAILABLE("LISTENER_NOT_AVAILABLE");

    private final String code;

    InfrastructureConfigCenterErrorCode(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}

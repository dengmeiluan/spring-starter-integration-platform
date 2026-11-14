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
 * </ul>
 */
public enum InfrastructureConfigCenterErrorCode {
    NAMESPACE_NOT_VISIBLE("NAMESPACE_NOT_VISIBLE"),
    DATA_PLANE_TIMEOUT("DATA_PLANE_TIMEOUT"),
    CONFIG_NOT_FOUND("CONFIG_NOT_FOUND");

    private final String code;

    InfrastructureConfigCenterErrorCode(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}

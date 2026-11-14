package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;

/**
 * 服务配置中心异常。
 *
 * <p>与 {@link InfrastructureCatalogException} 分立：配置中心的失败语义（命名空间不可见 /
 * 数据面超时 / 配置不存在）与资源目录不同，用独立类型才能让 controller 与 MCP 各自映射成
 * 正确的 HTTP 状态与 reasonCode，而不是被兜底成「内部错误」。
 */
public final class InfrastructureConfigCenterException extends BizException {

    private final InfrastructureConfigCenterErrorCode errorCode;

    public InfrastructureConfigCenterException(InfrastructureConfigCenterErrorCode errorCode) {
        super(requireErrorCode(errorCode).getCode());
        this.errorCode = requireErrorCode(errorCode);
    }

    public InfrastructureConfigCenterException(
            InfrastructureConfigCenterErrorCode errorCode, Throwable cause) {
        super(requireErrorCode(errorCode).getCode() + ": " + describe(cause));
        this.errorCode = requireErrorCode(errorCode);
    }

    private static String describe(Throwable cause) {
        return cause == null ? "" : String.valueOf(cause.getMessage());
    }

    public InfrastructureConfigCenterErrorCode getErrorCode() {
        return errorCode;
    }

    /** 契约里使用的稳定字符串码。 */
    public String getCode() {
        return errorCode.getCode();
    }

    private static InfrastructureConfigCenterErrorCode requireErrorCode(
            InfrastructureConfigCenterErrorCode errorCode) {
        return errorCode == null
                ? InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND
                : errorCode;
    }
}

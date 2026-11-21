package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;

/**
 * 服务配置中心异常。
 *
 * <p>与 {@link InfrastructureCatalogException} 分立：配置中心的失败语义（命名空间不可见 /
 * 数据面超时 / 配置不存在）与资源目录不同，用独立类型才能让 controller 与 MCP 各自映射成
 * 正确的 HTTP 状态与 reasonCode，而不是被兜底成「内部错误」。
 *
 * <h3>2026-11-21 波10 R182：message 只含稳定码（安全面收口）</h3>
 * 此前双参构造把 cause 原文拼进 message（{@code code + ": " + cause.getMessage()}）——
 * Nacos SDK 原文常带 serverAddr/user 坐标，异常一旦透到 MCP/REST 出参就是内部坐标泄漏。
 * 收口后：message 即 {@link #getCode()} 稳定码（任何出口直接展示都安全）；cause 完整保留在
 * 异常链上（服务端日志打堆栈即可对账，不靠 message）；展示用固定文案走 {@link #getSafeMessage()}
 * （码即文案，与 {@link InfrastructureCatalogErrorCode#getSafeMessage()} 同一消费形态）。
 */
public final class InfrastructureConfigCenterException extends BizException {

    private final InfrastructureConfigCenterErrorCode errorCode;

    public InfrastructureConfigCenterException(InfrastructureConfigCenterErrorCode errorCode) {
        super(requireErrorCode(errorCode).getCode());
        this.errorCode = requireErrorCode(errorCode);
    }

    public InfrastructureConfigCenterException(
            InfrastructureConfigCenterErrorCode errorCode, Throwable cause) {
        super(requireErrorCode(errorCode).getCode());
        this.errorCode = requireErrorCode(errorCode);
        // cause 不进 message、进异常链：原文留在服务端日志（打堆栈即见），出口只透稳定码
        if (cause != null) {
            initCause(cause);
        }
    }

    public InfrastructureConfigCenterErrorCode getErrorCode() {
        return errorCode;
    }

    /** 契约里使用的稳定字符串码。 */
    public String getCode() {
        return errorCode.getCode();
    }

    /** 出口可安全展示的固定文案：码即文案（对照 catalog 面 getSafeMessage 先例）。 */
    public String getSafeMessage() {
        return errorCode.getCode();
    }

    private static InfrastructureConfigCenterErrorCode requireErrorCode(
            InfrastructureConfigCenterErrorCode errorCode) {
        return errorCode == null
                ? InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND
                : errorCode;
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;

/**
 * 2026-12-08 安全收口（W2）：人类 UI 端点禁止查看、复制或导出可写连接凭据及生产平台链接凭据。
 * 继承 {@link BizException} 保持服务契约向下兼容，同时由 {@code InfrastructureExceptionHandler}
 * 映射为 HTTP 403 + {@code Cache-Control: no-store} + {@code Pragma: no-cache}。
 */
public class WritableSecretAccessDeniedException extends BizException {

    public static final String CODE_WRITABLE_SECRET_UI_FORBIDDEN = "WRITABLE_SECRET_UI_FORBIDDEN";
    public static final String CODE_PROD_PLATFORM_LINK_SECRET_FORBIDDEN = "PROD_PLATFORM_LINK_SECRET_FORBIDDEN";

    private final String errorCode;
    private final String connectionId;
    private final String environment;
    private final String productType;
    private final String requestedTarget;

    public WritableSecretAccessDeniedException(String errorCode,
                                               String message,
                                               String connectionId,
                                               String environment,
                                               String productType,
                                               String requestedTarget) {
        super(message);
        this.errorCode = errorCode != null && !errorCode.trim().isEmpty()
                ? errorCode : CODE_WRITABLE_SECRET_UI_FORBIDDEN;
        this.connectionId = connectionId;
        this.environment = environment;
        this.productType = productType;
        this.requestedTarget = requestedTarget;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getConnectionId() {
        return connectionId;
    }

    public String getEnvironment() {
        return environment;
    }

    public String getProductType() {
        return productType;
    }

    public String getRequestedTarget() {
        return requestedTarget;
    }
}

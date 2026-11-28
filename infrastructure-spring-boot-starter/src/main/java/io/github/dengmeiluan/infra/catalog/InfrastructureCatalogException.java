package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;

public final class InfrastructureCatalogException extends BizException {
    private final InfrastructureCatalogErrorCode errorCode;

    public InfrastructureCatalogException(InfrastructureCatalogErrorCode errorCode) {
        super(requireErrorCode(errorCode).getSafeMessage());
        this.errorCode = requireErrorCode(errorCode);
    }

    /**
     * 带上下文的构造（2026-11-28）：同一错误码在不同场景下需要说清「为什么」，例如
     * {@code SOURCE_DISABLED} 既可能是「来源未登记」也可能是「来源被禁用」——只有固定文案时
     * 用户无法区分。detail 只追加可读说明，不改变 {@link #getErrorCode()}（前端判据仍按码走）。
     */
    public InfrastructureCatalogException(InfrastructureCatalogErrorCode errorCode, String detail) {
        super(requireErrorCode(errorCode).getSafeMessage()
                + (detail == null || detail.trim().isEmpty() ? "" : "：" + detail));
        this.errorCode = requireErrorCode(errorCode);
    }

    public InfrastructureCatalogErrorCode getErrorCode() {
        return errorCode;
    }

    private static InfrastructureCatalogErrorCode requireErrorCode(
            InfrastructureCatalogErrorCode errorCode) {
        return errorCode == null ? InfrastructureCatalogErrorCode.INTERNAL_ERROR : errorCode;
    }
}

package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.common.BizException;

public final class InfrastructureCatalogException extends BizException {
    private final InfrastructureCatalogErrorCode errorCode;

    public InfrastructureCatalogException(InfrastructureCatalogErrorCode errorCode) {
        super(requireErrorCode(errorCode).getSafeMessage());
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

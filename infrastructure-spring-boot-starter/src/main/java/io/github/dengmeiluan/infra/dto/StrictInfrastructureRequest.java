package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;

public abstract class StrictInfrastructureRequest {

    @JsonAnySetter
    public final void rejectUnknown(String name, Object value) {
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }
}

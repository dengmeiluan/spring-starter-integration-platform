package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

@Data
public class InfrastructureResourceVerifyRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Size(max = 64)
    private String resourceKey;

    @NotNull
    private InfrastructureVerifyScope scope;
}

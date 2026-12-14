package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Data
public class InfrastructureResourceVerifyRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Size(max = 64)
    private String resourceKey;

    @NotNull
    private InfrastructureVerifyScope scope;
}

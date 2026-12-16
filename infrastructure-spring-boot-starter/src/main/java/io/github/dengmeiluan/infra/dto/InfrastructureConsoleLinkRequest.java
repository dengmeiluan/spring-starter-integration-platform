package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Data
public class InfrastructureConsoleLinkRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Size(max = 64)
    private String resourceKey;

    @NotNull
    private InfrastructureConsolePageType pageType;
}

package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

@Data
public class InfrastructureConsoleLinkRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Size(max = 64)
    private String resourceKey;

    @NotNull
    private InfrastructureConsolePageType pageType;
}

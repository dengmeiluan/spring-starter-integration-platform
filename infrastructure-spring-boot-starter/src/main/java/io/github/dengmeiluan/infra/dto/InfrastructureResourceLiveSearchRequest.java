package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Data
public class InfrastructureResourceLiveSearchRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Size(max = 128)
    private String keyword;

    @NotBlank
    @Pattern(regexp = "dev|qa|uat")
    private String environment;

    @NotNull
    private InfrastructureProductType productType;

    @NotNull
    private InfrastructureResourceType resourceType;
}

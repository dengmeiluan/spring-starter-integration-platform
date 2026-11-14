package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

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

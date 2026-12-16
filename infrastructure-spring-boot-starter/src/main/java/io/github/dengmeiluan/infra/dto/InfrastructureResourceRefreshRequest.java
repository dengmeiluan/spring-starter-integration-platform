package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.Set;

@Data
public class InfrastructureResourceRefreshRequest extends StrictInfrastructureRequest {

    @NotBlank
    @Pattern(regexp = "dev|qa|uat|prod")
    private String environment;

    @NotNull
    private InfrastructureProviderType providerType;

    @NotNull
    private InfrastructureProductType productType;

    @NotBlank
    @Size(max = 128)
    private String registrationAlias;

    @NotEmpty
    @Size(max = 10)
    private Set<InfrastructureResourceType> requestedResourceTypes = new LinkedHashSet<>();
}

package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotEmpty;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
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

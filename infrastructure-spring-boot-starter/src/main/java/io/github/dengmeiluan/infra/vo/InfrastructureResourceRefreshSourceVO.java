package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceRefreshSourceVO {
    String environment;
    InfrastructureProviderType providerType;
    InfrastructureProductType productType;
    String registrationAlias;
    List<InfrastructureResourceType> allowedResourceTypes;

    public InfrastructureResourceRefreshSourceVO(
            String environment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            List<InfrastructureResourceType> allowedResourceTypes) {
        this.environment = environment;
        this.providerType = providerType;
        this.productType = productType;
        this.registrationAlias = registrationAlias;
        this.allowedResourceTypes = Collections.unmodifiableList(new ArrayList<>(
                allowedResourceTypes == null
                        ? Collections.emptyList() : allowedResourceTypes));
    }
}

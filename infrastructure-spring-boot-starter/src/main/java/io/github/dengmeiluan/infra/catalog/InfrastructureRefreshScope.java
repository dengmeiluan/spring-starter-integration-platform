package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

@Value
public class InfrastructureRefreshScope {
    String environment;
    InfrastructureProviderType providerType;
    InfrastructureProductType productType;
    String registrationAlias;
    Set<InfrastructureResourceType> requestedResourceTypes;

    @Builder
    public InfrastructureRefreshScope(
            String environment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        this.environment = environment;
        this.providerType = providerType;
        this.productType = productType;
        this.registrationAlias = registrationAlias;
        this.requestedResourceTypes = requestedResourceTypes == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(requestedResourceTypes));
    }
}

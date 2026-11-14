package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

@Value
public class InfrastructureScanScope {
    String environment;
    Set<InfrastructureProviderType> providerTypes;
    Set<InfrastructureProductType> productTypes;
    Set<InfrastructureResourceType> requestedResourceTypes;
    Set<String> regionIds;
    Set<String> registrationAliases;

    @Builder
    public InfrastructureScanScope(
            String environment,
            Set<InfrastructureProviderType> providerTypes,
            Set<InfrastructureProductType> productTypes,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Set<String> regionIds,
            Set<String> registrationAliases) {
        this.environment = requireEnvironment(environment);
        this.providerTypes = immutableSet(providerTypes);
        this.productTypes = immutableSet(productTypes);
        this.requestedResourceTypes = requireRequestedResourceTypes(requestedResourceTypes);
        this.regionIds = immutableSet(regionIds);
        this.registrationAliases = immutableSet(registrationAliases);
    }

    private static <T> Set<T> immutableSet(Set<T> values) {
        return values == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    private static String requireEnvironment(String value) {
        if (!"dev".equals(value) && !"qa".equals(value)
                && !"uat".equals(value) && !"prod".equals(value)) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return value;
    }

    private static Set<InfrastructureResourceType> requireRequestedResourceTypes(
            Set<InfrastructureResourceType> values) {
        if (values == null || values.isEmpty() || values.contains(null)) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}

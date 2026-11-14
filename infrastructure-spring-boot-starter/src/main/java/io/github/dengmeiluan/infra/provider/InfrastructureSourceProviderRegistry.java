package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
public class InfrastructureSourceProviderRegistry {
    private final Map<InfrastructureProviderType, InfrastructureSourceProvider> providers;
    private final List<InfrastructureSourceProvider> all;

    public InfrastructureSourceProviderRegistry(List<InfrastructureSourceProvider> providers) {
        Map<InfrastructureProviderType, InfrastructureSourceProvider> registrations =
                new EnumMap<>(InfrastructureProviderType.class);
        List<InfrastructureSourceProvider> ordered = new ArrayList<>();
        if (providers != null) {
            for (InfrastructureSourceProvider provider : providers) {
                if (provider == null || provider.providerType() == null) {
                    throw new IllegalArgumentException("Invalid infrastructure source provider");
                }
                InfrastructureSourceProvider previous =
                        registrations.putIfAbsent(provider.providerType(), provider);
                if (previous != null) {
                    throw new IllegalArgumentException("Duplicate infrastructure source provider");
                }
                ordered.add(provider);
            }
        }
        this.providers = Collections.unmodifiableMap(registrations);
        this.all = Collections.unmodifiableList(ordered);
    }

    public InfrastructureSourceProvider require(InfrastructureProviderType providerType) {
        InfrastructureSourceProvider provider = providerType == null
                ? null : providers.get(providerType);
        if (provider == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return provider;
    }

    public List<InfrastructureSourceProvider> all() {
        return all;
    }
}

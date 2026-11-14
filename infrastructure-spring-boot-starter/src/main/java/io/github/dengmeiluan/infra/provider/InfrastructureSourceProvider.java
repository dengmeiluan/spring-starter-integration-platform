package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;

public interface InfrastructureSourceProvider {
    InfrastructureProviderType providerType();

    InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope);
}

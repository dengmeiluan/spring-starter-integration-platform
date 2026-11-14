package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.util.Collections;
import java.util.Set;

@Value
@Builder
public class InfrastructureAllowedLocation {
    InfrastructureProviderType providerType;
    String environment;
    String regionId;
    InfrastructureProductType productType;
    String registrationAlias;
    String instanceId;
    String namespaceId;
    String namespaceName;
    String group;
    String dataId;
    boolean connectionDataIds;
    @Builder.Default
    Set<InfrastructureResourceType> allowedResourceTypes = Collections.emptySet();
}

package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class InfrastructureVerificationTarget {
    String resourceKey;
    InfrastructureProductType productType;
    InfrastructureResourceType resourceType;
    String resourceName;
    String parentPath;
}

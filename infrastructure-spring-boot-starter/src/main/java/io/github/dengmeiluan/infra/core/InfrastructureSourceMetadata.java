package io.github.dengmeiluan.infra.core;

import lombok.Value;

@Value
public class InfrastructureSourceMetadata {
    String environment;
    String providerType;
    String registrationAlias;
    String regionId;
    String instanceId;
    String instanceName;
    String nacosServerAddress;
    String namespaceId;
    String namespaceName;
    String reasonCode;
}

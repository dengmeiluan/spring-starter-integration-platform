package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import lombok.Value;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Value
public class InfrastructureResourceLocationVO {
    String resourceKey;
    String physicalResourceName;
    String logicalResourceName;
    String structureVariantId;
    InfrastructureShardPattern shardPattern;
    String environment;
    String effectiveEnvironment;
    InfrastructureProviderType providerType;
    InfrastructureProductType productType;
    String registrationAlias;
    String regionId;
    String instanceId;
    String instanceName;
    String parentPath;
    String namespaceId;
    String namespace;
    String group;
    String dataId;
    Map<String, String> safeAttributes;
    Instant lastVerifiedAt;

    public InfrastructureResourceLocationVO(
            String resourceKey,
            String environment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            String regionId,
            String instanceId,
            String instanceName,
            String parentPath,
            String namespaceId,
            String namespace,
            String group,
            String dataId,
            Map<String, String> safeAttributes,
            Instant lastVerifiedAt) {
        this(resourceKey, null, null, null, InfrastructureShardPattern.PHYSICAL_ONLY,
                environment, providerType, productType, registrationAlias, regionId,
                instanceId, instanceName, parentPath, namespaceId, namespace, group,
                dataId, safeAttributes, lastVerifiedAt);
    }

    public InfrastructureResourceLocationVO(
            String resourceKey,
            String physicalResourceName,
            String logicalResourceName,
            String structureVariantId,
            InfrastructureShardPattern shardPattern,
            String environment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            String regionId,
            String instanceId,
            String instanceName,
            String parentPath,
            String namespaceId,
            String namespace,
            String group,
            String dataId,
            Map<String, String> safeAttributes,
            Instant lastVerifiedAt) {
        this(resourceKey, physicalResourceName, logicalResourceName, structureVariantId,
                shardPattern, environment,
                InfrastructureCloudEnvironmentResolver.effectiveEnvironment(
                        environment, instanceName, safeAttributes),
                providerType, productType, registrationAlias, regionId,
                instanceId, instanceName, parentPath, namespaceId, namespace, group,
                dataId, safeAttributes, lastVerifiedAt);
    }

    public InfrastructureResourceLocationVO(
            String resourceKey,
            String physicalResourceName,
            String logicalResourceName,
            String structureVariantId,
            InfrastructureShardPattern shardPattern,
            String environment,
            String effectiveEnvironment,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType,
            String registrationAlias,
            String regionId,
            String instanceId,
            String instanceName,
            String parentPath,
            String namespaceId,
            String namespace,
            String group,
            String dataId,
            Map<String, String> safeAttributes,
            Instant lastVerifiedAt) {
        this.resourceKey = resourceKey;
        this.physicalResourceName = physicalResourceName;
        this.logicalResourceName = logicalResourceName;
        this.structureVariantId = structureVariantId;
        this.shardPattern = shardPattern;
        this.environment = environment;
        this.effectiveEnvironment = effectiveEnvironment;
        this.providerType = providerType;
        this.productType = productType;
        this.registrationAlias = registrationAlias;
        this.regionId = regionId;
        this.instanceId = instanceId;
        this.instanceName = instanceName;
        this.parentPath = parentPath;
        this.namespaceId = namespaceId;
        this.namespace = namespace;
        this.group = group;
        this.dataId = dataId;
        this.safeAttributes = Collections.unmodifiableMap(new LinkedHashMap<>(
                safeAttributes == null ? Collections.emptyMap() : safeAttributes));
        this.lastVerifiedAt = lastVerifiedAt;
    }

    @Override
    public String toString() {
        return "InfrastructureResourceLocationVO(environment=" + environment
                + ", providerType=" + providerType
                + ", productType=" + productType
                + ", safeAttributeCount=" + safeAttributes.size() + ")";
    }
}

package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.model.SourceLocator;
import lombok.Builder;
import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Value
public class InfrastructureSource {
    String sourceKey;
    InfrastructureProviderType providerType;
    String environment;
    String regionId;
    InfrastructureProductType productType;
    String registrationAlias;
    String instanceId;
    String instanceName;
    String clusterAlias;
    String namespaceId;
    String namespaceName;
    String group;
    String dataId;
    SourceLocator connectionLocator;
    Map<String, String> safeAttributes;

    @Builder
    public InfrastructureSource(
            String sourceKey,
            InfrastructureProviderType providerType,
            String environment,
            String regionId,
            InfrastructureProductType productType,
            String registrationAlias,
            String instanceId,
            String instanceName,
            String clusterAlias,
            String namespaceId,
            String namespaceName,
            String group,
            String dataId,
            SourceLocator connectionLocator,
            Map<String, String> safeAttributes) {
        this.sourceKey = sourceKey;
        this.providerType = providerType;
        this.environment = environment;
        this.regionId = regionId;
        this.productType = productType;
        this.registrationAlias = registrationAlias;
        this.instanceId = instanceId;
        this.instanceName = instanceName;
        this.clusterAlias = clusterAlias;
        this.namespaceId = namespaceId;
        this.namespaceName = namespaceName;
        this.group = group;
        this.dataId = dataId;
        this.connectionLocator = connectionLocator;
        this.safeAttributes = safeAttributes == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(safeAttributes));
    }

    @Override
    public String toString() {
        return "InfrastructureSource(providerType=" + providerType
                + ", environment=" + environment
                + ", regionId=" + regionId
                + ", productType=" + productType
                + ", registrationAlias=" + registrationAlias + ")";
    }
}

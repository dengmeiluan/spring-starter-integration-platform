package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class InfrastructureResourceCatalog {

    private Long id;
    private InfrastructureCatalogOrigin catalogOrigin;
    private String resourceKey;
    private String sourceKey;
    private InfrastructureProviderType providerType;
    private String environment;
    private String regionId;
    private InfrastructureProductType productType;
    private InfrastructureResourceType resourceType;
    private String resourceName;
    private String logicalResourceName;
    private String logicalFamilyKey;
    private String structureFingerprint;
    private InfrastructureShardPattern shardPattern;
    private String parentPath;
    private String registrationAlias;
    private String instanceId;
    private String instanceName;
    private String namespaceId;
    private String namespaceName;
    private String configGroup;
    private String dataId;
    private String safeAttributes;
    private Boolean active;
    private Integer consecutiveMissingCount;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime lastVerifiedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

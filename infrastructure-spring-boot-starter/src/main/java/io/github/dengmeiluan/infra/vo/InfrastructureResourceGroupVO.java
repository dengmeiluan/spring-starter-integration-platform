package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceGroupVO {
    String resourceKey;
    String resourceName;
    String logicalResourceName;
    InfrastructureProductType productType;
    InfrastructureResourceType resourceType;
    List<String> environments;
    int instanceCount;
    int physicalResourceCount;
    int structureVariantCount;
    InfrastructureStructureStatus structureStatus;
    List<InfrastructureShardPattern> shardPatterns;
    int databaseCount;
    List<String> parentPaths;
    String catalogStatus;
    Instant lastSeenAt;

    public InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            String catalogStatus,
            Instant lastSeenAt) {
        this(resourceKey, resourceName, resourceName, productType, resourceType,
                environments, instanceCount, instanceCount,
                resourceType == InfrastructureResourceType.TABLE ? 1 : 0,
                resourceType == InfrastructureResourceType.TABLE
                        ? InfrastructureStructureStatus.UNFINGERPRINTED
                        : InfrastructureStructureStatus.NOT_APPLICABLE,
                Collections.singletonList(InfrastructureShardPattern.PHYSICAL_ONLY),
                resourceType == InfrastructureResourceType.TABLE ? 1 : 0,
                Collections.emptyList(),
                catalogStatus, lastSeenAt);
    }

    public InfrastructureResourceGroupVO(
            String resourceKey,
            String resourceName,
            String logicalResourceName,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            List<String> environments,
            int instanceCount,
            int physicalResourceCount,
            int structureVariantCount,
            InfrastructureStructureStatus structureStatus,
            List<InfrastructureShardPattern> shardPatterns,
            int databaseCount,
            List<String> parentPaths,
            String catalogStatus,
            Instant lastSeenAt) {
        this.resourceKey = resourceKey;
        this.resourceName = resourceName;
        this.logicalResourceName = logicalResourceName;
        this.productType = productType;
        this.resourceType = resourceType;
        this.environments = Collections.unmodifiableList(new ArrayList<>(
                environments == null ? Collections.emptyList() : environments));
        this.instanceCount = instanceCount;
        this.physicalResourceCount = physicalResourceCount;
        this.structureVariantCount = structureVariantCount;
        this.structureStatus = structureStatus;
        this.shardPatterns = Collections.unmodifiableList(new ArrayList<>(
                shardPatterns == null ? Collections.emptyList() : shardPatterns));
        this.databaseCount = databaseCount;
        this.parentPaths = Collections.unmodifiableList(new ArrayList<>(
                parentPaths == null ? Collections.emptyList() : parentPaths));
        this.catalogStatus = catalogStatus;
        this.lastSeenAt = lastSeenAt;
    }

    @Override
    public String toString() {
        return "InfrastructureResourceGroupVO(productType=" + productType
                + ", resourceType=" + resourceType
                + ", instanceCount=" + instanceCount
                + ", catalogStatus=" + catalogStatus + ")";
    }
}

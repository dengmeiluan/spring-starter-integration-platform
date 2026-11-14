package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Value
public class ScannedInfrastructureResource {
    InfrastructureResourceType resourceType;
    String resourceName;
    String parentPath;
    String logicalResourceName;
    String structureFingerprint;
    InfrastructureShardPattern shardPattern;
    Map<String, String> safeAttributes;

    @Builder
    public ScannedInfrastructureResource(
            InfrastructureResourceType resourceType,
            String resourceName,
            String parentPath,
            String logicalResourceName,
            String structureFingerprint,
            InfrastructureShardPattern shardPattern,
            Map<String, String> safeAttributes) {
        this.resourceType = resourceType;
        this.resourceName = resourceName;
        this.parentPath = parentPath;
        this.logicalResourceName = logicalResourceName == null
                ? resourceName : logicalResourceName;
        this.structureFingerprint = structureFingerprint;
        this.shardPattern = shardPattern == null
                ? InfrastructureShardPattern.PHYSICAL_ONLY : shardPattern;
        this.safeAttributes = safeAttributes == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(safeAttributes));
    }

    @Override
    public String toString() {
        return "ScannedInfrastructureResource(resourceType=" + resourceType
                + ", resourceName=" + resourceName + ", parentPath=" + parentPath + ")";
    }
}

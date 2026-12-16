package io.github.dengmeiluan.infra.catalog;

import lombok.Value;

@Value
public class InfrastructureResourceRefreshProgress {
    String stage;
    String status;
    int completed;
    int total;
    String sourceKey;
    String sourceDisplayName;
    String reasonCode;
    String message;
    Integer processedResources;
    Integer totalResources;

    public InfrastructureResourceRefreshProgress(
            String stage,
            String status,
            int completed,
            int total,
            String sourceKey,
            String sourceDisplayName,
            String reasonCode,
            String message) {
        this(stage, status, completed, total, sourceKey, sourceDisplayName,
                reasonCode, message, null, null);
    }

    public InfrastructureResourceRefreshProgress(
            String stage,
            String status,
            int completed,
            int total,
            String sourceKey,
            String sourceDisplayName,
            String reasonCode,
            String message,
            Integer processedResources,
            Integer totalResources) {
        this.stage = stage;
        this.status = status;
        this.completed = completed;
        this.total = total;
        this.sourceKey = sourceKey;
        this.sourceDisplayName = sourceDisplayName;
        this.reasonCode = reasonCode;
        this.message = message;
        this.processedResources = processedResources;
        this.totalResources = totalResources;
    }
}

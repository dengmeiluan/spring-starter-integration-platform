package io.github.dengmeiluan.infra.vo;

import lombok.Value;

@Value
public class InfrastructureConnectionProgressVO {
    String requestId;
    String jobId;
    String stage;
    String status;
    int completed;
    int total;
    String sourceKey;
    String sourceDisplayName;
    long elapsedMs;
    String reasonCode;
    String message;
    Integer processedResources;
    Integer totalResources;

    public InfrastructureConnectionProgressVO(
            String requestId,
            String jobId,
            String stage,
            String status,
            int completed,
            int total,
            String sourceKey,
            String sourceDisplayName,
            long elapsedMs,
            String reasonCode,
            String message) {
        this(requestId, jobId, stage, status, completed, total,
                sourceKey, sourceDisplayName, elapsedMs, reasonCode, message,
                null, null);
    }

    public InfrastructureConnectionProgressVO(
            String requestId,
            String jobId,
            String stage,
            String status,
            int completed,
            int total,
            String sourceKey,
            String sourceDisplayName,
            long elapsedMs,
            String reasonCode,
            String message,
            Integer processedResources,
            Integer totalResources) {
        this.requestId = requestId;
        this.jobId = jobId;
        this.stage = stage;
        this.status = status;
        this.completed = completed;
        this.total = total;
        this.sourceKey = sourceKey;
        this.sourceDisplayName = sourceDisplayName;
        this.elapsedMs = elapsedMs;
        this.reasonCode = reasonCode;
        this.message = message;
        this.processedResources = processedResources;
        this.totalResources = totalResources;
    }
}

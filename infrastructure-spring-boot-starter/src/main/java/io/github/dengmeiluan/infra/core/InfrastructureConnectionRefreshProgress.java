package io.github.dengmeiluan.infra.core;

import lombok.Value;

@Value
public class InfrastructureConnectionRefreshProgress {
    String stage;
    String status;
    int completed;
    int total;
    String sourceKey;
    String sourceDisplayName;
    String reasonCode;
    String message;
}

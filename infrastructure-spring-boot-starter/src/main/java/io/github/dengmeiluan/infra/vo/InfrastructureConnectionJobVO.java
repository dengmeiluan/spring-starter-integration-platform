package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructureConnectionJobVO {
    String jobId;
    String requestId;
    String action;
    String status;
    Instant startedAt;
    Instant completedAt;
    int completed;
    int total;
    String reasonCode;
    String auditReceiptId;
}

package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class InfrastructureConnectionVerificationHistoryVO {
    String connectivityStatus;
    String reasonCode;
    Instant verifiedAt;
    Long latencyMs;
    String sourceLabel;
}

package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class InfrastructureVerificationResult {
    InfrastructureVerificationStatus status;
    String sourceKey;
    String resourceKey;
    ScannedInfrastructureResource resource;
    InfrastructureCatalogErrorCode errorCode;
    Instant attemptedAt;
    long durationMillis;
}

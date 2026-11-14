package io.github.dengmeiluan.infra.core;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class ConnectionVerificationResult {
    String connectivityStatus;
    String reasonCode;
    Instant verifiedAt;
    long latencyMs;
    String message;
    boolean completedByVerifier;

    @Override
    public String toString() {
        return "ConnectionVerificationResult(connectivityStatus=" + connectivityStatus
                + ", reasonCode=" + reasonCode
                + ", verifiedAt=" + verifiedAt
                + ", latencyMs=" + latencyMs + ")";
    }
}

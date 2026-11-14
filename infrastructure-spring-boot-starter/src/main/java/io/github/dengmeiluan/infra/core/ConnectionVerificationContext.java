package io.github.dengmeiluan.infra.core;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;

public final class ConnectionVerificationContext {

    private final String requestId;
    private final String jobId;
    private final Instant deadline;
    private final BooleanSupplier cancellationRequested;
    private final Clock clock;

    public ConnectionVerificationContext(
            String requestId,
            String jobId,
            Instant deadline,
            BooleanSupplier cancellationRequested,
            Clock clock) {
        this.requestId = requireText(requestId, "Verification request ID is required");
        this.jobId = requireText(jobId, "Verification job ID is required");
        this.deadline = Objects.requireNonNull(deadline, "Verification deadline is required");
        this.cancellationRequested = Objects.requireNonNull(
                cancellationRequested, "Verification cancellation predicate is required");
        this.clock = Objects.requireNonNull(clock, "Verification clock is required");
    }

    public String getRequestId() {
        return requestId;
    }

    public String getJobId() {
        return jobId;
    }

    public Instant getDeadline() {
        return deadline;
    }

    public Clock getClock() {
        return clock;
    }

    public boolean isCancellationRequested() {
        return cancellationRequested.getAsBoolean();
    }

    public boolean isExpired() {
        return !clock.instant().isBefore(deadline);
    }

    private static String requireText(String value, String message) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    @Override
    public String toString() {
        return "ConnectionVerificationContext(requestId=" + requestId
                + ", jobId=" + jobId + ", deadline=" + deadline + ")";
    }
}

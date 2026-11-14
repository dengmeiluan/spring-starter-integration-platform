package io.github.dengmeiluan.infra.catalog;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureScanBatch {
    InfrastructureScanStatus status;
    List<ScannedInfrastructureResource> resources;
    InfrastructureCatalogErrorCode errorCode;
    String errorSummary;
    Instant attemptedAt;
    long durationMillis;

    @Builder
    public InfrastructureScanBatch(
            InfrastructureScanStatus status,
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode errorCode,
            String errorSummary,
            Instant attemptedAt,
            long durationMillis) {
        this.status = status;
        this.resources = resources == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(resources));
        this.errorCode = errorCode;
        this.errorSummary = requireSafeSummary(errorCode, errorSummary);
        this.attemptedAt = attemptedAt;
        this.durationMillis = durationMillis;
    }

    public static InfrastructureScanBatch success(
            List<ScannedInfrastructureResource> resources, Instant attemptedAt, long durationMillis) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.SUCCESS, resources, null, null, attemptedAt, durationMillis);
    }

    public static InfrastructureScanBatch partial(
            List<ScannedInfrastructureResource> resources,
            InfrastructureCatalogErrorCode errorCode,
            Instant attemptedAt,
            long durationMillis) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.PARTIAL, resources, errorCode, null, attemptedAt, durationMillis);
    }

    public static InfrastructureScanBatch failed(
            InfrastructureCatalogErrorCode errorCode, Instant attemptedAt) {
        return new InfrastructureScanBatch(
                InfrastructureScanStatus.FAILED, Collections.emptyList(), errorCode, null, attemptedAt, 0L);
    }

    @Override
    public String toString() {
        return "InfrastructureScanBatch(status=" + status
                + ", errorCode=" + errorCode
                + ", attemptedAt=" + attemptedAt
                + ", durationMillis=" + durationMillis + ")";
    }

    private static String requireSafeSummary(
            InfrastructureCatalogErrorCode errorCode, String value) {
        if (value == null) {
            return null;
        }
        if (errorCode == null || !errorCode.getSafeMessage().equals(value)) {
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        return errorCode.getSafeMessage();
    }
}

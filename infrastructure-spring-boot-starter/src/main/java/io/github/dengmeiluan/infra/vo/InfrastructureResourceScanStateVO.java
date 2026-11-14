package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructureResourceScanStateVO {
    String sourceKey;
    String sourceDisplayName;
    InfrastructureScanStatus status;
    Instant lastAttemptAt;
    Instant lastSuccessAt;
    long durationMillis;
    int resourceCount;
    InfrastructureCatalogErrorCode errorCode;

    public InfrastructureResourceScanStateVO(
            String sourceKey,
            InfrastructureScanStatus status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            long durationMillis,
            int resourceCount,
            InfrastructureCatalogErrorCode errorCode) {
        this(sourceKey, null, status, lastAttemptAt, lastSuccessAt,
                durationMillis, resourceCount, errorCode);
    }

    public InfrastructureResourceScanStateVO(
            String sourceKey,
            String sourceDisplayName,
            InfrastructureScanStatus status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            long durationMillis,
            int resourceCount,
            InfrastructureCatalogErrorCode errorCode) {
        this.sourceKey = sourceKey;
        this.sourceDisplayName = sourceDisplayName;
        this.status = status;
        this.lastAttemptAt = lastAttemptAt;
        this.lastSuccessAt = lastSuccessAt;
        this.durationMillis = durationMillis;
        this.resourceCount = resourceCount;
        this.errorCode = errorCode;
    }

    @Override
    public String toString() {
        return "InfrastructureResourceScanStateVO(status=" + status
                + ", durationMillis=" + durationMillis
                + ", resourceCount=" + resourceCount
                + ", errorCode=" + errorCode + ")";
    }
}

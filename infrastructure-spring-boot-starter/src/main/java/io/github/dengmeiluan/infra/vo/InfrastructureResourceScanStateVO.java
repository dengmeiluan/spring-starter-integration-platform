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
    /**
     * 2026-11-21 波8 B3（扫描 nextAttemptAt 下发）：退避到期时间（scan_state
     * 的 next_attempt_after 透传）。null=当前不在退避期（正常调度节奏里没有
     * 「下次预计」的概念，前端不显示，不造倒计时假象）。表列与落库早已存在
     * （V4 退避列，协调器失败时计算写入），本字段只是把它带出 HTTP 边界。
     */
    Instant nextAttemptAt;

    public InfrastructureResourceScanStateVO(
            String sourceKey,
            InfrastructureScanStatus status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            long durationMillis,
            int resourceCount,
            InfrastructureCatalogErrorCode errorCode) {
        this(sourceKey, null, status, lastAttemptAt, lastSuccessAt,
                durationMillis, resourceCount, errorCode, null);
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
        this(sourceKey, sourceDisplayName, status, lastAttemptAt, lastSuccessAt,
                durationMillis, resourceCount, errorCode, null);
    }

    public InfrastructureResourceScanStateVO(
            String sourceKey,
            String sourceDisplayName,
            InfrastructureScanStatus status,
            Instant lastAttemptAt,
            Instant lastSuccessAt,
            long durationMillis,
            int resourceCount,
            InfrastructureCatalogErrorCode errorCode,
            Instant nextAttemptAt) {
        this.sourceKey = sourceKey;
        this.sourceDisplayName = sourceDisplayName;
        this.status = status;
        this.lastAttemptAt = lastAttemptAt;
        this.lastSuccessAt = lastSuccessAt;
        this.durationMillis = durationMillis;
        this.resourceCount = resourceCount;
        this.errorCode = errorCode;
        this.nextAttemptAt = nextAttemptAt;
    }

    @Override
    public String toString() {
        return "InfrastructureResourceScanStateVO(status=" + status
                + ", durationMillis=" + durationMillis
                + ", resourceCount=" + resourceCount
                + ", errorCode=" + errorCode + ")";
    }
}

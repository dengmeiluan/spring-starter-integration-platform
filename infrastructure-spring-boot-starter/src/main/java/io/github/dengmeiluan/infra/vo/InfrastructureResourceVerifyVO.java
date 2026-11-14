package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructureResourceVerifyVO {
    String resourceKey;
    String status;
    int successCount;
    int failedCount;
    int timeoutCount;
    InfrastructureCatalogErrorCode errorCode;
    Instant verifiedAt;

    @Override
    public String toString() {
        return "InfrastructureResourceVerifyVO(status=" + status
                + ", successCount=" + successCount
                + ", failedCount=" + failedCount
                + ", timeoutCount=" + timeoutCount
                + ", errorCode=" + errorCode + ")";
    }
}

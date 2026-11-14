package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class InfrastructureConnectionVerificationAudit {

    private Long id;
    private String sourceKey;
    private String targetFingerprint;
    private String environment;
    private String providerType;
    private String productType;
    private String connectivityStatus;
    private String reasonCode;
    private Long latencyMs;
    private LocalDateTime verifiedAt;
    private LocalDateTime reuseExpiresAt;
    private String jobId;
    private Long initiatedBy;
    private LocalDateTime createTime;
}

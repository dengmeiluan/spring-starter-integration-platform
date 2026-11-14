package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Durable permission-proof fact row: status codes only, one row per
 * connection and credential domain. Never stores credential material.
 */
@Data
public class InfraConnectionPermissionProof {

    private Long id;
    private String connectionId;
    private String credentialDomain;
    private String productType;
    private String proofStatus;
    private String evidenceCodes;
    private String reasonCode;
    private String proofSource;
    /**
     * 301 批：落证明时探针实际认证的账号名（可空——存量遗留行无归属），
     * 读路径做账号维度比对降级用。属账号摘要而非凭据材料。
     */
    private String principal;
    private LocalDateTime provedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

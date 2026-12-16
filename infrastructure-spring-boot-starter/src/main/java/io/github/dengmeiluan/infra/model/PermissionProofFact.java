package io.github.dengmeiluan.infra.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Durable permission-proof fact for one connection and credential domain.
 * Deliberately separate from the connectivity fact: a successful connect
 * never proves what the account may do (SAFE-08). Evidence codes are safe
 * upper-snake tokens; no secret material or raw grant text is ever stored.
 */
public final class PermissionProofFact {

    public static final String PROVEN_OBSERVE_ONLY = "PROVEN_OBSERVE_ONLY";
    public static final String PROVEN_READ_WRITE = "PROVEN_READ_WRITE";
    public static final String UNPROVEN = "UNPROVEN";
    public static final String UNVERIFIABLE = "UNVERIFIABLE";
    /**
     * 三百批（用户裁决「验证的是可用性，不暴露写权限即可」）：只读连通探针成功的
     * 可观测性证明。与 PROVEN_OBSERVE_ONLY 的区别：它只证明「连接可达、探针只读
     * 调用成功」，不构成任何凭据交付依据（交付分类器 isProvenObserveOnly 不含
     * 此状态），仅用于状态分类与健康判定——非 SQL 中间件的可用性由此分类呈现。
     */
    public static final String PROVEN_REACHABLE = "PROVEN_REACHABLE";

    private final String proofStatus;
    private final List<String> evidenceCodes;
    private final String reasonCode;
    private final Instant provedAt;
    private final Instant expiresAt;
    /**
     * 301 批：落证明时探针实际认证的账号名（可空——存量遗留行无归属）。
     * 读路径用它做账号维度比对：连接标注翻转账号后，旧账号时代的证明不得
     * 压制新标注。属敏感摘要，toString 不携带。
     */
    private final String principal;

    private PermissionProofFact(String proofStatus,
                                List<String> evidenceCodes,
                                String reasonCode,
                                Instant provedAt,
                                Instant expiresAt) {
        this(proofStatus, evidenceCodes, reasonCode, provedAt, expiresAt, null);
    }

    private PermissionProofFact(String proofStatus,
                                List<String> evidenceCodes,
                                String reasonCode,
                                Instant provedAt,
                                Instant expiresAt,
                                String principal) {
        this.proofStatus = proofStatus;
        this.evidenceCodes = Collections.unmodifiableList(new ArrayList<>(evidenceCodes));
        this.reasonCode = reasonCode;
        this.provedAt = provedAt;
        this.expiresAt = expiresAt;
        this.principal = normalizePrincipal(principal);
    }

    /**
     * 显式为证明附带账号归属（复制语义，原 fact 不变）。空白账号视为无归属
     * 归一为 null，与存量行 principal 为空的语义对齐。
     */
    public static PermissionProofFact withPrincipal(PermissionProofFact fact,
                                                    String principal) {
        Objects.requireNonNull(fact, "Fact is required");
        return new PermissionProofFact(fact.proofStatus, fact.evidenceCodes,
                fact.reasonCode, fact.provedAt, fact.expiresAt, principal);
    }

    private static String normalizePrincipal(String principal) {
        if (principal == null) {
            return null;
        }
        String trimmed = principal.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static PermissionProofFact provenObserveOnly(List<String> evidenceCodes,
                                                        Instant provedAt,
                                                        Instant expiresAt) {
        return proven(PROVEN_OBSERVE_ONLY, evidenceCodes, provedAt, expiresAt);
    }

    public static PermissionProofFact provenReadWrite(List<String> evidenceCodes,
                                                      Instant provedAt,
                                                      Instant expiresAt) {
        return proven(PROVEN_READ_WRITE, evidenceCodes, provedAt, expiresAt);
    }

    public static PermissionProofFact unproven(String reasonCode) {
        return new PermissionProofFact(UNPROVEN, Collections.<String>emptyList(),
                requireSafeCode(reasonCode), null, null);
    }

    public static PermissionProofFact unverifiable(String reasonCode) {
        return new PermissionProofFact(UNVERIFIABLE, Collections.<String>emptyList(),
                requireSafeCode(reasonCode), null, null);
    }

    /** 三百批：只读连通探针成功的可达性证明（无过期——由下一次验证刷新）。 */
    public static PermissionProofFact provenReachable(String reasonCode) {
        return new PermissionProofFact(PROVEN_REACHABLE, Collections.<String>emptyList(),
                requireSafeCode(reasonCode), null, null);
    }

    private static PermissionProofFact proven(String proofStatus,
                                              List<String> evidenceCodes,
                                              Instant provedAt,
                                              Instant expiresAt) {
        Objects.requireNonNull(evidenceCodes, "Evidence codes are required");
        for (String code : evidenceCodes) {
            requireSafeCode(code);
        }
        return new PermissionProofFact(proofStatus, evidenceCodes, null,
                Objects.requireNonNull(provedAt, "Proof time is required"),
                Objects.requireNonNull(expiresAt, "Proof expiry is required"));
    }

    public String getProofStatus() {
        return proofStatus;
    }

    public List<String> getEvidenceCodes() {
        return evidenceCodes;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public Instant getProvedAt() {
        return provedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    /** 探针实际认证的账号名；遗留行/无归属为 null。 */
    public String getPrincipal() {
        return principal;
    }

    public boolean isProven() {
        return PROVEN_OBSERVE_ONLY.equals(proofStatus)
                || PROVEN_READ_WRITE.equals(proofStatus);
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && now != null && now.isAfter(expiresAt);
    }

    private static String requireSafeCode(String code) {
        if (code == null || code.isEmpty()) {
            throw new IllegalArgumentException("Proof code is required");
        }
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            boolean safe = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
            if (!safe) {
                throw new IllegalArgumentException(
                        "Proof code must be a safe upper-snake token");
            }
        }
        return code;
    }

    @Override
    public String toString() {
        return "PermissionProofFact{proofStatus='" + proofStatus
                + "', evidenceCodes=" + evidenceCodes
                + ", reasonCode='" + reasonCode + "'}";
    }
}

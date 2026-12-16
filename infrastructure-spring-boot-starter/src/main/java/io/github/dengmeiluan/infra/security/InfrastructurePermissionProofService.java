package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.config.InfrastructureConnectivityFailures;
import io.github.dengmeiluan.infra.entity.InfraConnectionPermissionProof;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionPermissionProofMapper;
import io.github.dengmeiluan.infra.core.ConnectionVerificationContext;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

/**
 * Persists and restores permission-proof facts per connection and credential
 * domain. Proof evaluation stays observation-only; every storage or lookup
 * failure fails closed to an UNPROVEN fact so PROD handoff stays blocked
 * (SAFE-06, SAFE-08..10). Exception text is never propagated into facts to
 * avoid leaking endpoint or credential fragments.
 */
@Slf4j
@Service
public class InfrastructurePermissionProofService {

    public static final String REASON_PROOF_NOT_ATTEMPTED = "PROOF_NOT_ATTEMPTED";
    public static final String REASON_PROOF_EXPIRED = "PROOF_EXPIRED";
    public static final String REASON_PROOF_STORE_UNAVAILABLE = "PROOF_STORE_UNAVAILABLE";
    public static final String REASON_PRODUCT_PROOF_UNSUPPORTED = "PRODUCT_PROOF_UNSUPPORTED";
    public static final String REASON_PROOF_EVALUATOR_MISSING = "PROOF_EVALUATOR_MISSING";
    public static final String REASON_REACHABILITY_PROVEN = "REACHABILITY_PROVEN";
    /**
     * 301 批：存量证明行带账号归属后，读路径发现行内 principal 与期望账号
     * （resolved 的 principalSummary，即探针所用账号）不一致——证明属于另一
     * 个账号时代，fail closed 降级 UNPROVEN。
     */
    public static final String REASON_PROOF_ACCOUNT_MISMATCH = "PROOF_ACCOUNT_MISMATCH";
    /**
     * 301 批：遗留证明行（principal 为空、无账号归属）遇到连接现为只读标注
     * （credentialMode=READ_ONLY_PREFIX）时——它可能是被翻转前的 rw 账号时代
     * 残留，不可作为写证据，由调用方（ServiceImpl 遗留降级）降级为此原因。
     */
    public static final String REASON_PROOF_LEGACY_UNATTRIBUTABLE =
            "PROOF_LEGACY_UNATTRIBUTABLE";

    private static final long STORE_CIRCUIT_OPEN_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);

    private final InfrastructureConnectionPermissionProofMapper proofMapper;
    private final InfrastructureProductCapabilityRegistry registry;
    private final List<PermissionProofEvaluator> evaluators;
    /** 2026-12-07 生产实测：PG 挂死时 discover() 循环 300+ 源逐条查证明，每条吃满 10s→持锁百分钟。
     *  命中连通性故障后短熔断 10s，窗口内直接 fail-closed 返回 UNPROVEN(REASON_PROOF_STORE_UNAVAILABLE)。 */
    private volatile long storeCircuitOpenUntilNanos;

    public InfrastructurePermissionProofService(InfrastructureConnectionPermissionProofMapper proofMapper,
                                  InfrastructureProductCapabilityRegistry registry,
                                  List<PermissionProofEvaluator> evaluators) {
        this.proofMapper = proofMapper;
        this.registry = registry;
        this.evaluators = evaluators;
    }

    /**
     * Runs the observation-only proof for one connection right after a
     * successful connectivity verification and upserts the resulting fact.
     * Non SQL-catalog products are stored as UNVERIFIABLE without consulting
     * any evaluator.
     *
     * @param provenPrincipal 探针实际认证的账号名（resolved 的 principalSummary）；
     *                        301 批起随行落库，供读路径做账号维度比对
     */
    public PermissionProofFact proveAndStore(ResolvedInfrastructureConnection resolved,
                                             String credentialDomain,
                                             Connection jdbcConnection,
                                             ConnectionVerificationContext context,
                                             String provenPrincipal) {
        InfrastructureProductDescriptor descriptor =
                registry.describeOrUnknown(resolved.getProductType());
        PermissionProofFact fact;
        if (!InfrastructureSqlCatalogPermissionProofEvaluator.SQL_CATALOG_PROOF_KIND
                .equals(descriptor.getPermissionProofKind())) {
            fact = PermissionProofFact.unverifiable(REASON_PRODUCT_PROOF_UNSUPPORTED);
        } else {
            PermissionProofFact evaluated = null;
            for (PermissionProofEvaluator evaluator : evaluators) {
                if (evaluator.supports(descriptor)) {
                    evaluated = evaluator.evaluate(descriptor, jdbcConnection, context);
                    break;
                }
            }
            fact = evaluated != null
                    ? evaluated
                    : PermissionProofFact.unproven(REASON_PROOF_EVALUATOR_MISSING);
        }
        try {
            proofMapper.upsertProof(toRow(resolved, credentialDomain, descriptor,
                    fact, provenPrincipal));
        } catch (RuntimeException ex) {
            log.warn("Permission proof store failed for connection {} domain {}",
                    resolved.getSource().getConnectionId(), credentialDomain, ex);
            return PermissionProofFact.unproven(REASON_PROOF_STORE_UNAVAILABLE);
        }
        return fact;
    }

    /**
     * 兼容重载：调用方暂未带探针账号时按无归属（null）落库——遗留行语义，
     * 只读标注连接由读侧遗留降级兜底。新调用一律走五参版本。
     */
    public PermissionProofFact proveAndStore(ResolvedInfrastructureConnection resolved,
                                             String credentialDomain,
                                             Connection jdbcConnection,
                                             ConnectionVerificationContext context) {
        return proveAndStore(resolved, credentialDomain, jdbcConnection, context, null);
    }

    /**
     * Restores the persisted proof for one connection and credential domain.
     * Missing rows are UNPROVEN(PROOF_NOT_ATTEMPTED); expired rows fail closed
     * to UNPROVEN(PROOF_EXPIRED) but stay stored for later inspection — except
     * PROVEN_READ_WRITE, whose status survives expiry: writability evidence
     * does not evaporate when the TTL lapses, and both the capability
     * classifier and the handoff gate rely on that status to keep the
     * "once proven writable → no credential handoff" red line closed
     * (可疑点 2 收口 2026-09-05：过期写权限证明降级曾让 ro 标注账号自动解封).
     */
    public PermissionProofFact currentProof(String connectionId,
                                            String credentialDomain,
                                            Instant now) {
        return currentProof(connectionId, credentialDomain, null, now);
    }

    /**
     * 同三参版本，另做账号维度比对（301 批）：行内 principal 非空且与期望账号
     * （探针所用账号，即 resolved 的 principalSummary）不等时，无论过期与否、
     * 无论 RW 粘滞语义，一律 fail closed 降级 UNPROVEN(PROOF_ACCOUNT_MISMATCH)——
     * 账号归属存疑的证据不参与任何放行判定。期望账号为 null 时跳过比对。
     */
    public PermissionProofFact currentProof(String connectionId,
                                            String credentialDomain,
                                            String expectedPrincipal,
                                            Instant now) {
        if (System.nanoTime() < storeCircuitOpenUntilNanos) {
            return PermissionProofFact.unproven(REASON_PROOF_STORE_UNAVAILABLE);
        }
        InfraConnectionPermissionProof row;
        try {
            row = proofMapper.selectByConnectionAndDomain(connectionId, credentialDomain);
        } catch (RuntimeException ex) {
            if (InfrastructureConnectivityFailures.isConnectivity(ex)) {
                storeCircuitOpenUntilNanos = System.nanoTime() + STORE_CIRCUIT_OPEN_NANOS;
            }
            log.warn("Permission proof lookup failed for connection {} domain {}",
                    connectionId, credentialDomain, ex);
            return PermissionProofFact.unproven(REASON_PROOF_STORE_UNAVAILABLE);
        }
        if (row == null) {
            return PermissionProofFact.unproven(REASON_PROOF_NOT_ATTEMPTED);
        }
        String storedPrincipal = row.getPrincipal();
        if (storedPrincipal != null && expectedPrincipal != null
                && !storedPrincipal.equals(expectedPrincipal)) {
            return PermissionProofFact.unproven(REASON_PROOF_ACCOUNT_MISMATCH);
        }
        Instant expiresAt = toInstant(row.getExpiresAt());
        if (expiresAt != null && now != null && now.isAfter(expiresAt)) {
            PermissionProofFact fact = restore(row);
            if (PermissionProofFact.PROVEN_READ_WRITE.equals(fact.getProofStatus())) {
                return fact;
            }
            return PermissionProofFact.unproven(REASON_PROOF_EXPIRED);
        }
        return restore(row);
    }

    /**
     * 三百批（用户裁决「验证的是可用性，不暴露写权限即可」）：只读连通探针成功后
     * 对非 SQL 目录产品落 PROVEN_REACHABLE（已验证可达）——此前这些产品 proof
     * 永远停在 UNPROVEN，与「SQL 待扫描证明」混在同一个分类里产生误解。
     * 安全边界：不覆盖 SQL 评估器写下的更高证明；本状态不构成任何凭据交付
     * 依据（交付分类器 isProvenObserveOnly 不含 PROVEN_REACHABLE）。
     */
    public void markReachableIfUnproven(ResolvedInfrastructureConnection resolved,
                                        String credentialDomain) {
        InfrastructureProductDescriptor descriptor =
                registry.describeOrUnknown(resolved.getProductType());
        if (InfrastructureSqlCatalogPermissionProofEvaluator.SQL_CATALOG_PROOF_KIND
                .equals(descriptor.getPermissionProofKind())) {
            return;
        }
        try {
            InfraConnectionPermissionProof existing = proofMapper.selectByConnectionAndDomain(
                    resolved.getSource().getConnectionId(), credentialDomain);
            if (existing != null && (PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(existing.getProofStatus())
                    || PermissionProofFact.PROVEN_READ_WRITE.equals(existing.getProofStatus()))) {
                return;
            }
            proofMapper.upsertProof(toRow(resolved, credentialDomain, descriptor,
                    PermissionProofFact.provenReachable(REASON_REACHABILITY_PROVEN), null));
        } catch (RuntimeException ex) {
            log.warn("Reachability proof store failed for connection {} domain {}",
                    resolved.getSource().getConnectionId(), credentialDomain, ex);
        }
    }

    public static String credentialDomainOf(String environment) {
        String value = environment == null ? ""
                : environment.trim().toUpperCase(java.util.Locale.ROOT);
        boolean production = "PRD".equals(value) || "PROD".equals(value)
                || "PRODUCTION".equals(value);
        return production ? "PROD" : "TEST";
    }

    /**
     * Deletes proofs that expired strictly before the supplied cutoff.
     */
    public int purgeExpired(Instant before) {
        return proofMapper.deleteExpiredBefore(toLocal(before));
    }

    private static PermissionProofFact restore(InfraConnectionPermissionProof row) {
        String status = row.getProofStatus();
        PermissionProofFact fact;
        if (PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(status)) {
            fact = PermissionProofFact.provenObserveOnly(splitCodes(row.getEvidenceCodes()),
                    toInstant(row.getProvedAt()), toInstant(row.getExpiresAt()));
        } else if (PermissionProofFact.PROVEN_READ_WRITE.equals(status)) {
            fact = PermissionProofFact.provenReadWrite(splitCodes(row.getEvidenceCodes()),
                    toInstant(row.getProvedAt()), toInstant(row.getExpiresAt()));
        } else {
            String reasonCode = row.getReasonCode() != null
                    ? row.getReasonCode()
                    : REASON_PROOF_NOT_ATTEMPTED;
            if (PermissionProofFact.UNVERIFIABLE.equals(status)) {
                fact = PermissionProofFact.unverifiable(reasonCode);
            } else if (PermissionProofFact.PROVEN_REACHABLE.equals(status)) {
                fact = PermissionProofFact.provenReachable(reasonCode);
            } else {
                fact = PermissionProofFact.unproven(reasonCode);
            }
        }
        // 301 批：行内账号归属随恢复带出，供调用方做遗留降级判定
        return PermissionProofFact.withPrincipal(fact, row.getPrincipal());
    }

    private static InfraConnectionPermissionProof toRow(
            ResolvedInfrastructureConnection resolved,
            String credentialDomain,
            InfrastructureProductDescriptor descriptor,
            PermissionProofFact fact,
            String provenPrincipal) {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setConnectionId(resolved.getSource().getConnectionId());
        row.setCredentialDomain(credentialDomain);
        row.setProductType(resolved.getProductType());
        row.setProofStatus(fact.getProofStatus());
        row.setEvidenceCodes(String.join(",", fact.getEvidenceCodes()));
        row.setReasonCode(fact.getReasonCode());
        row.setProofSource(descriptor.getPermissionProofKind());
        row.setProvedAt(toLocal(fact.getProvedAt()));
        row.setExpiresAt(toLocal(fact.getExpiresAt()));
        row.setPrincipal(provenPrincipal);
        return row;
    }

    private static List<String> splitCodes(String evidenceCodes) {
        if (evidenceCodes == null || evidenceCodes.isEmpty()) {
            throw new IllegalArgumentException("Proof evidence codes are required");
        }
        return Arrays.asList(evidenceCodes.split(","));
    }

    private static LocalDateTime toLocal(Instant instant) {
        return instant == null
                ? null
                : LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private static Instant toInstant(LocalDateTime dateTime) {
        return dateTime == null
                ? null
                : dateTime.atZone(ZoneId.systemDefault()).toInstant();
    }
}

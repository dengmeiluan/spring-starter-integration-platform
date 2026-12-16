package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionVerificationAuditMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionVerificationAudit;
import io.github.dengmeiluan.infra.config.InfrastructureConnectivityFailures;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVerificationHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class InfrastructureVerificationAuditService {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureVerificationAuditService.class);

    private static final Set<String> PERSISTABLE_STATUSES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "REACHABLE", "UNREACHABLE", "AUTH_FAILED", "PERMISSION_LIMITED")));
    private static final int HISTORY_LIMIT = 100;
    private static final long STORE_CIRCUIT_OPEN_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);

    private final InfrastructureConnectionVerificationAuditMapper mapper;
    private final InfrastructureAuditDigestService digestService;
    private final InfrastructureModuleProperties.Verification.Audit auditProperties;
    private final Clock clock;
    /** 2026-12-07 生产实测：PG 挂死时 discover() 循环逐条恢复验证审计，每条吃满建连超时导致持锁百分钟。
     *  命中连通性故障后短熔断 10s，窗口内直接返回 empty（与超时后降级结果等价）。 */
    private volatile long storeCircuitOpenUntilNanos;

    public InfrastructureVerificationAuditService(
            InfrastructureConnectionVerificationAuditMapper mapper,
            InfrastructureAuditDigestService digestService,
            InfrastructureModuleProperties infrastructureProperties,
            Clock clock) {
        this.mapper = mapper;
        this.digestService = digestService;
        if (infrastructureProperties == null
                || infrastructureProperties.getVerification() == null
                || infrastructureProperties.getVerification().getAudit() == null) {
            throw new IllegalArgumentException(
                    "Infrastructure verification audit configuration is required");
        }
        this.auditProperties = infrastructureProperties.getVerification().getAudit();
        this.auditProperties.validate();
        this.clock = clock;
    }

    public String fingerprint(ResolvedInfrastructureConnection resolved) {
        if (resolved == null) {
            throw new IllegalArgumentException("Resolved infrastructure connection is required");
        }
        return digestService.digest(resolved::contributeVerificationFingerprint);
    }

    public boolean isPersistEligible(ConnectionVerificationResult result) {
        return result != null
                && result.isCompletedByVerifier()
                && PERSISTABLE_STATUSES.contains(result.getConnectivityStatus());
    }

    public void record(
            ResolvedInfrastructureConnection resolved,
            InfrastructureConnectionVO record,
            ConnectionVerificationResult result,
            String jobId,
            Long userId) {
        if (resolved == null || record == null || !isPersistEligible(result)) {
            return;
        }
        if (!digestService.isConfigured()) {
            return;
        }
        try {
            Instant verifiedAt = result.getVerifiedAt() == null
                    ? clock.instant() : result.getVerifiedAt();
            InfrastructureConnectionVerificationAudit audit =
                    new InfrastructureConnectionVerificationAudit();
            audit.setSourceKey(resolved.getSource().getConnectionSourceKey());
            audit.setTargetFingerprint(fingerprint(resolved));
            audit.setEnvironment(record.getEnvironment());
            audit.setProviderType(record.getProviderType());
            audit.setProductType(resolved.getProductType());
            audit.setConnectivityStatus(result.getConnectivityStatus());
            audit.setReasonCode(result.getReasonCode());
            audit.setLatencyMs(result.getLatencyMs());
            audit.setVerifiedAt(utc(verifiedAt));
            auditProperties.validate();
            audit.setReuseExpiresAt(utc(verifiedAt.plus(
                    auditProperties.getReuseHours(), ChronoUnit.HOURS)));
            audit.setJobId(jobId);
            audit.setInitiatedBy(userId);
            audit.setCreateTime(utc(clock.instant()));
            mapper.insert(audit);
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure verification audit persistence is unavailable");
        }
    }

    public Optional<RestoredVerification> restore(
            ResolvedInfrastructureConnection resolved,
            Instant now) {
        if (resolved == null || now == null) {
            return Optional.empty();
        }
        if (!digestService.isConfigured()) {
            return Optional.empty();
        }
        if (System.nanoTime() < storeCircuitOpenUntilNanos) {
            return Optional.empty();
        }
        try {
            InfrastructureConnectionVerificationAudit audit = mapper.selectLatestReusable(
                    resolved.getSource().getConnectionSourceKey(), fingerprint(resolved), utc(now));
            if (audit == null
                    || !PERSISTABLE_STATUSES.contains(audit.getConnectivityStatus())
                    || audit.getVerifiedAt() == null
                    || audit.getReuseExpiresAt() == null) {
                return Optional.empty();
            }
            return Optional.of(new RestoredVerification(
                    audit.getConnectivityStatus(), audit.getReasonCode(), audit.getLatencyMs(),
                    audit.getVerifiedAt().toInstant(ZoneOffset.UTC),
                    audit.getReuseExpiresAt().toInstant(ZoneOffset.UTC)));
        } catch (RuntimeException ignored) {
            if (InfrastructureConnectivityFailures.isConnectivity(ignored)) {
                storeCircuitOpenUntilNanos = System.nanoTime() + STORE_CIRCUIT_OPEN_NANOS;
            }
            log.warn("Infrastructure verification audit restoration is unavailable");
            return Optional.empty();
        }
    }

    public InfrastructureVerificationHistoryResultVO history(String sourceKey) {
        if (sourceKey == null || sourceKey.trim().isEmpty()) {
            return InfrastructureVerificationHistoryResultVO.available(Collections.emptyList());
        }
        if (!digestService.isConfigured()) {
            return InfrastructureVerificationHistoryResultVO.notConfigured();
        }
        try {
            List<InfrastructureConnectionVerificationAudit> audits =
                    mapper.selectHistory(sourceKey, HISTORY_LIMIT);
            if (audits == null || audits.isEmpty()) {
                return InfrastructureVerificationHistoryResultVO.available(Collections.emptyList());
            }
            List<InfrastructureConnectionVerificationHistoryVO> history = new ArrayList<>();
            for (InfrastructureConnectionVerificationAudit audit : audits) {
                if (audit == null
                        || !PERSISTABLE_STATUSES.contains(audit.getConnectivityStatus())
                        || audit.getVerifiedAt() == null) {
                    continue;
                }
                history.add(InfrastructureConnectionVerificationHistoryVO.builder()
                        .connectivityStatus(audit.getConnectivityStatus())
                        .reasonCode(audit.getReasonCode())
                        .verifiedAt(audit.getVerifiedAt().toInstant(ZoneOffset.UTC))
                        .latencyMs(audit.getLatencyMs())
                        .sourceLabel(sourceLabel(audit))
                        .build());
            }
            return InfrastructureVerificationHistoryResultVO.available(history);
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure verification audit history storage is unavailable");
            return InfrastructureVerificationHistoryResultVO.storageUnavailable();
        }
    }

    public void cleanupExpired(Instant now) {
        if (now == null) {
            return;
        }
        try {
            auditProperties.validate();
            mapper.deleteExpired(
                    utc(now.minus(auditProperties.getRetentionDays(), ChronoUnit.DAYS)),
                    auditProperties.getCleanupBatchSize());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure verification audit cleanup failed");
        }
    }

    private String sourceLabel(InfrastructureConnectionVerificationAudit audit) {
        List<String> parts = new ArrayList<>();
        addLabelPart(parts, audit.getProviderType());
        addLabelPart(parts, audit.getEnvironment());
        addLabelPart(parts, audit.getProductType());
        return parts.isEmpty() ? "HISTORICAL_VERIFICATION" : String.join(" / ", parts);
    }

    private void addLabelPart(List<String> parts, String value) {
        if (value != null && !value.trim().isEmpty()) {
            parts.add(value.trim());
        }
    }

    private LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    public static final class RestoredVerification {
        private final String connectivityStatus;
        private final String reasonCode;
        private final Long latencyMs;
        private final Instant verifiedAt;
        private final Instant reusableUntil;

        private RestoredVerification(
                String connectivityStatus,
                String reasonCode,
                Long latencyMs,
                Instant verifiedAt,
                Instant reusableUntil) {
            this.connectivityStatus = connectivityStatus;
            this.reasonCode = reasonCode;
            this.latencyMs = latencyMs;
            this.verifiedAt = verifiedAt;
            this.reusableUntil = reusableUntil;
        }

        public static RestoredVerification of(
                String connectivityStatus,
                String reasonCode,
                Long latencyMs,
                Instant verifiedAt,
                Instant reusableUntil) {
            return new RestoredVerification(
                    connectivityStatus, reasonCode, latencyMs, verifiedAt, reusableUntil);
        }

        public String getConnectivityStatus() {
            return connectivityStatus;
        }

        public String getReasonCode() {
            return reasonCode;
        }

        public Long getLatencyMs() {
            return latencyMs;
        }

        public Instant getVerifiedAt() {
            return verifiedAt;
        }

        public Instant getReusableUntil() {
            return reusableUntil;
        }
    }
}

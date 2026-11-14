package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionVerificationAudit;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionVerificationAuditMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVerificationHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

class InfrastructureVerificationAuditServiceTest {

    private InfrastructureVerificationAuditService service;
    private InfrastructureConnectionVerificationAuditMapper mapper;
    private InfrastructureModuleProperties infrastructureProperties;

    @BeforeEach
    void setUp() {
        InfrastructureAuditProperties auditProperties = new InfrastructureAuditProperties();
        auditProperties.setHmacKey("synthetic-audit-hmac-key");
        infrastructureProperties = new InfrastructureModuleProperties();
        infrastructureProperties.getResourceCatalog().setEnabled(true);
        InfrastructureAuditDigestService digestService =
                new InfrastructureAuditDigestService(auditProperties);
        mapper = mock(InfrastructureConnectionVerificationAuditMapper.class);
        service = new InfrastructureVerificationAuditService(
                mapper, digestService, infrastructureProperties,
                Clock.fixed(Instant.parse("2026-07-28T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void fingerprintChangesWhenEffectiveTargetOrAuthenticationInputChanges() {
        String initial = service.fingerprint(resolved("safe-host-a", "secret-a"));

        assertTrue(initial.matches("[0-9a-f]{64}"));
        assertNotEquals(initial, service.fingerprint(resolved("safe-host-b", "secret-a")));
        assertNotEquals(initial, service.fingerprint(resolved("safe-host-a", "secret-b")));
    }

    @Test
    void onlyCompletedTargetProbeOutcomesAreEligibleForAuditPersistence() {
        assertTrue(service.isPersistEligible(result("REACHABLE", null, true)));
        assertTrue(service.isPersistEligible(result("UNREACHABLE", "TARGET_UNREACHABLE", true)));
        assertTrue(service.isPersistEligible(result("AUTH_FAILED", "AUTH_FAILED", true)));
        assertTrue(service.isPersistEligible(result("PERMISSION_LIMITED", "PERMISSION_LIMITED", true)));

        assertFalse(service.isPersistEligible(result("NOT_VERIFIED", "JOB_TIMEOUT", false)));
        assertFalse(service.isPersistEligible(result("NOT_VERIFIED", "JOB_CANCELLED", false)));
        assertFalse(service.isPersistEligible(result("POLICY_BLOCKED", "POLICY_BLOCKED", true)));
        assertFalse(service.isPersistEligible(result("UNREACHABLE", "JOB_TIMEOUT", false)));
    }

    @Test
    void recordsOnlySafeAuditColumnsForCompletedProbeResults() {
        infrastructureProperties.getVerification().getAudit().setReuseHours(12);
        service.record(
                resolved("safe-host-a", "secret-a"),
                record(),
                result("REACHABLE", null, true),
                "verification-job", 7L);

        ArgumentCaptor<InfrastructureConnectionVerificationAudit> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionVerificationAudit.class);
        verify(mapper).insert(captor.capture());
        InfrastructureConnectionVerificationAudit audit = captor.getValue();
        assertEquals("source-synthetic", audit.getSourceKey());
        assertEquals("MYSQL", audit.getProductType());
        assertEquals("REACHABLE", audit.getConnectivityStatus());
        assertEquals(Long.valueOf(7L), audit.getInitiatedBy());
        assertEquals("verification-job", audit.getJobId());
        assertEquals(LocalDateTime.of(2026, 7, 28, 12, 0), audit.getReuseExpiresAt());
        assertFalse(audit.toString().contains("secret-a"));
        assertFalse(audit.toString().contains("safe-host-a"));
    }

    @Test
    void mapperFailureDoesNotBlockTheLiveVerificationResult() {
        doThrow(new RuntimeException("synthetic database failure"))
                .when(mapper).insert(any(InfrastructureConnectionVerificationAudit.class));

        assertDoesNotThrow(() -> service.record(
                resolved("safe-host-a", "secret-a"), record(),
                result("REACHABLE", null, true), "verification-job", 7L));
    }

    @Test
    void restoresOnlyAReusableCompletedAuditConclusion() {
        InfrastructureConnectionVerificationAudit audit =
                new InfrastructureConnectionVerificationAudit();
        audit.setConnectivityStatus("UNREACHABLE");
        audit.setReasonCode("TARGET_UNREACHABLE");
        audit.setLatencyMs(23L);
        audit.setVerifiedAt(LocalDateTime.of(2026, 7, 28, 0, 0));
        audit.setReuseExpiresAt(LocalDateTime.of(2026, 7, 29, 0, 0));
        when(mapper.selectLatestReusable(any(), any(), any())).thenReturn(audit);

        InfrastructureVerificationAuditService.RestoredVerification restored = service
                .restore(resolved("safe-host-a", "secret-a"),
                        Instant.parse("2026-07-28T01:00:00Z"))
                .orElseThrow(AssertionError::new);

        assertEquals("UNREACHABLE", restored.getConnectivityStatus());
        assertEquals("TARGET_UNREACHABLE", restored.getReasonCode());
        assertEquals(Long.valueOf(23L), restored.getLatencyMs());
        assertEquals(Instant.parse("2026-07-28T00:00:00Z"), restored.getVerifiedAt());
        assertEquals(Instant.parse("2026-07-29T00:00:00Z"), restored.getReusableUntil());
    }

    @Test
    void ignoresUnexpectedAuditStatusesAndMapperFailures() {
        InfrastructureConnectionVerificationAudit audit =
                new InfrastructureConnectionVerificationAudit();
        audit.setConnectivityStatus("NOT_VERIFIED");
        when(mapper.selectLatestReusable(any(), any(), any())).thenReturn(audit);
        assertFalse(service.restore(resolved("safe-host-a", "secret-a"),
                Instant.parse("2026-07-28T01:00:00Z")).isPresent());

        when(mapper.selectLatestReusable(any(), any(), any()))
                .thenThrow(new RuntimeException("synthetic database failure"));
        assertFalse(service.restore(resolved("safe-host-a", "secret-a"),
                Instant.parse("2026-07-28T01:00:00Z")).isPresent());
    }

    @Test
    void historyReturnsOnlySafeOutcomeFieldsAndFailsOpen() {
        InfrastructureConnectionVerificationAudit audit =
                new InfrastructureConnectionVerificationAudit();
        audit.setSourceKey("must-not-leak-source-key");
        audit.setTargetFingerprint("must-not-leak-fingerprint");
        audit.setEnvironment("uat");
        audit.setProviderType("ALIYUN_MSE");
        audit.setProductType("MYSQL");
        audit.setConnectivityStatus("REACHABLE");
        audit.setReasonCode("READ_ONLY_QUERY_SUCCEEDED");
        audit.setLatencyMs(17L);
        audit.setVerifiedAt(LocalDateTime.of(2026, 7, 28, 0, 0));
        audit.setJobId("must-not-leak-job-id");
        audit.setInitiatedBy(7L);
        when(mapper.selectHistory("source-synthetic", 100))
                .thenReturn(Collections.singletonList(audit));

        InfrastructureVerificationHistoryResultVO result =
                service.history("source-synthetic");

        assertEquals("AVAILABLE", result.getStatus());
        assertEquals(null, result.getReasonCode());
        List<InfrastructureConnectionVerificationHistoryVO> history = result.getRecords();
        assertEquals(1, history.size());
        InfrastructureConnectionVerificationHistoryVO item = history.get(0);
        assertEquals("REACHABLE", item.getConnectivityStatus());
        assertEquals("READ_ONLY_QUERY_SUCCEEDED", item.getReasonCode());
        assertEquals(Long.valueOf(17L), item.getLatencyMs());
        assertEquals(Instant.parse("2026-07-28T00:00:00Z"), item.getVerifiedAt());
        assertEquals("ALIYUN_MSE / uat / MYSQL", item.getSourceLabel());
        assertFalse(item.toString().contains("must-not-leak-source-key"));
        assertFalse(item.toString().contains("must-not-leak-fingerprint"));
        assertFalse(item.toString().contains("must-not-leak-job-id"));

        when(mapper.selectHistory("source-synthetic", 100))
                .thenThrow(new RuntimeException("synthetic database failure"));
        InfrastructureVerificationHistoryResultVO unavailable =
                service.history("source-synthetic");
        assertEquals("STORAGE_UNAVAILABLE", unavailable.getStatus());
        assertEquals("VERIFICATION_AUDIT_STORAGE_UNAVAILABLE", unavailable.getReasonCode());
        assertTrue(unavailable.getRecords().isEmpty());
    }

    @Test
    void historyDistinguishesMissingHmacConfigurationFromAnEmptyHistory() {
        InfrastructureAuditProperties auditProperties = new InfrastructureAuditProperties();
        InfrastructureVerificationAuditService unconfigured =
                new InfrastructureVerificationAuditService(
                        mapper, new InfrastructureAuditDigestService(auditProperties),
                        infrastructureProperties,
                        Clock.fixed(Instant.parse("2026-07-28T00:00:00Z"), ZoneOffset.UTC));

        InfrastructureVerificationHistoryResultVO result =
                unconfigured.history("source-synthetic");

        assertEquals("NOT_CONFIGURED", result.getStatus());
        assertEquals("VERIFICATION_AUDIT_HMAC_NOT_CONFIGURED", result.getReasonCode());
        assertTrue(result.getRecords().isEmpty());
        verify(mapper, never()).selectHistory(any(), any(Integer.class));
    }

    @Test
    void cleanupUsesConfiguredRetentionAndBoundedBatchAndFailsOpen() {
        infrastructureProperties.getVerification().getAudit().setRetentionDays(90);
        infrastructureProperties.getVerification().getAudit().setCleanupBatchSize(500);

        service.cleanupExpired(Instant.parse("2026-07-28T00:00:00Z"));

        verify(mapper).deleteExpired(eq(LocalDateTime.of(2026, 4, 29, 0, 0)), eq(500));

        doThrow(new RuntimeException("synthetic database failure"))
                .when(mapper).deleteExpired(any(LocalDateTime.class), eq(500));
        assertDoesNotThrow(() -> service.cleanupExpired(
                Instant.parse("2026-07-28T00:00:00Z")));
    }

    private ConnectionVerificationResult result(
            String status, String reasonCode, boolean completedByVerifier) {
        return ConnectionVerificationResult.builder()
                .connectivityStatus(status)
                .reasonCode(reasonCode)
                .verifiedAt(Instant.parse("2026-07-28T00:00:00Z"))
                .latencyMs(10L)
                .message("synthetic")
                .completedByVerifier(completedByVerifier)
                .build();
    }

    private ResolvedInfrastructureConnection resolved(String target, String password) {
        SourceLocator source = new SourceLocator(
                "infra-synthetic", "source-synthetic", "region", "instance", "instance-name",
                "namespace-id", "namespace", "group", "data-id", "yaml", "DATABASE", "MYSQL");
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("host", target);
        safeFields.put("username", "safe-user");
        Map<String, String> secretFields = new LinkedHashMap<>();
        secretFields.put("password", password);
        return new ResolvedInfrastructureConnection(
                source, "synthetic", target, "safe-user", SecretState.AVAILABLE, "SUCCESS", null,
                safeFields, secretFields, Collections.emptyMap());
    }

    private InfrastructureConnectionVO record() {
        return InfrastructureConnectionVO.builder()
                .connectionId("infra-synthetic")
                .environment("uat")
                .providerType("ALIYUN_MSE")
                .productType("MYSQL")
                .build();
    }
}

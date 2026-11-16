package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.entity.InfraConnectionPermissionProof;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionPermissionProofMapper;
import io.github.dengmeiluan.infra.core.ConnectionVerificationContext;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructurePermissionProofServiceTest {

    private static final Instant PROVED_AT = Instant.parse("2026-07-31T06:00:00Z");
    private static final Duration PROOF_TTL = Duration.ofHours(24);

    private final InfrastructureConnectionPermissionProofMapper mapper =
            mock(InfrastructureConnectionPermissionProofMapper.class);
    private final PermissionProofEvaluator evaluator = mock(PermissionProofEvaluator.class);
    private final Connection jdbcConnection = mock(Connection.class);
    private final InfrastructurePermissionProofService service = new InfrastructurePermissionProofService(
            mapper,
            new InfrastructureProductCapabilityRegistry(),
            Collections.singletonList(evaluator));

    @Test
    void proveAndStoreRunsSupportingEvaluatorAndUpsertsRowKeyedByConnectionAndDomain() {
        ResolvedInfrastructureConnection resolved = connection("MYSQL");
        PermissionProofFact fact = PermissionProofFact.provenObserveOnly(
                Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                PROVED_AT, PROVED_AT.plus(PROOF_TTL));
        when(evaluator.supports(any())).thenReturn(true);
        when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(fact);

        PermissionProofFact stored = service.proveAndStore(
                resolved, "PROD", jdbcConnection, context());

        assertSame(fact, stored);
        ArgumentCaptor<InfraConnectionPermissionProof> captor =
                ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
        verify(mapper).upsertProof(captor.capture());
        InfraConnectionPermissionProof row = captor.getValue();
        assertEquals("connection-id", row.getConnectionId());
        assertEquals("PROD", row.getCredentialDomain());
        assertEquals("MYSQL", row.getProductType());
        assertEquals("PROVEN_OBSERVE_ONLY", row.getProofStatus());
        assertEquals("SELECT_ALLOWED,WRITE_DENIED", row.getEvidenceCodes());
        assertEquals("SQL_CATALOG", row.getProofSource());
        // Proof TTL contract: expires_at = proved_at + 24h for PROVEN_* facts.
        assertEquals(toLocal(PROVED_AT), row.getProvedAt());
        assertEquals(toLocal(PROVED_AT.plus(PROOF_TTL)), row.getExpiresAt());
    }

    @Test
    void nonSqlCatalogProductsAreStoredUnverifiableWithoutConsultingEvaluators() {
        ResolvedInfrastructureConnection resolved = connection("REDIS");

        PermissionProofFact stored = service.proveAndStore(
                resolved, "TEST", jdbcConnection, context());

        assertEquals("UNVERIFIABLE", stored.getProofStatus());
        assertEquals("PRODUCT_PROOF_UNSUPPORTED", stored.getReasonCode());
        verify(evaluator, never()).supports(any());
        verify(evaluator, never()).evaluate(any(), any(), any());
        ArgumentCaptor<InfraConnectionPermissionProof> captor =
                ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
        verify(mapper).upsertProof(captor.capture());
        assertEquals("UNVERIFIABLE", captor.getValue().getProofStatus());
        assertEquals("PRODUCT_PROOF_UNSUPPORTED", captor.getValue().getReasonCode());
    }

    @Test
    void currentProofRestoresUnexpiredProvenRowAsFact() {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setConnectionId("connection-id");
        row.setCredentialDomain("PROD");
        row.setProofStatus("PROVEN_OBSERVE_ONLY");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", PROVED_AT.plusSeconds(3600));

        assertEquals("PROVEN_OBSERVE_ONLY", fact.getProofStatus());
        assertEquals(Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), fact.getEvidenceCodes());
        assertEquals(PROVED_AT, fact.getProvedAt());
        assertEquals(PROVED_AT.plus(PROOF_TTL), fact.getExpiresAt());
    }

    @Test
    void currentProofFailsClosedToUnprovenOnExpiredRowAndKeepsTheRow() {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_OBSERVE_ONLY");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", PROVED_AT.plus(PROOF_TTL));

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_EXPIRED", fact.getReasonCode());
        verify(mapper, never()).deleteExpiredBefore(any());
    }

    @Test
    void currentProofKeepsReadWriteStatusBeyondExpirySoHandoffStaysBlocked() {
        // 可疑点 2 收口（2026-09-05）：写权限证据不随 TTL 过期蒸发——过期
        // PROVEN_READ_WRITE 保留原状态粘滞返回（isExpired=true），分类器与
        // 交付闸门据此维持「已证写→阻断」红线；只读证明仍降级 PROOF_EXPIRED。
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_READ_WRITE");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", PROVED_AT.plus(PROOF_TTL));

        assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
        assertTrue(fact.isExpired(PROVED_AT.plus(PROOF_TTL)));
        assertEquals(PROVED_AT, fact.getProvedAt());
        verify(mapper, never()).deleteExpiredBefore(any());
    }

    @Test
    void currentProofWithoutAnyRowIsUnprovenNotAttempted() {
        when(mapper.selectByConnectionAndDomain(anyString(), anyString())).thenReturn(null);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "TEST", PROVED_AT);

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_NOT_ATTEMPTED", fact.getReasonCode());
    }

    @Test
    void purgeExpiredDelegatesTheCutoffToTheExpiryBoundedDelete() {
        when(mapper.deleteExpiredBefore(any())).thenReturn(3);

        int purged = service.purgeExpired(PROVED_AT);

        assertEquals(3, purged);
        verify(mapper).deleteExpiredBefore(toLocal(PROVED_AT));
    }

    @Test
    void storeFailuresSurfaceAsUnprovenStoreUnavailableWithoutLeakingExceptionText() {
        ResolvedInfrastructureConnection resolved = connection("MYSQL");
        when(evaluator.supports(any())).thenReturn(true);
        when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(
                PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("SELECT_ALLOWED"),
                        PROVED_AT, PROVED_AT.plus(PROOF_TTL)));
        when(mapper.upsertProof(any())).thenThrow(
                new RuntimeException("jdbc://secret-host:3306 exploded"));

        PermissionProofFact fact = service.proveAndStore(
                resolved, "PROD", jdbcConnection, context());

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_STORE_UNAVAILABLE", fact.getReasonCode());
        assertFalse(fact.toString().contains("secret-host"));
    }

    @Test
    void lookupFailuresAlsoFailClosedToStoreUnavailable() {
        when(mapper.selectByConnectionAndDomain(anyString(), anyString())).thenThrow(
                new RuntimeException("jdbc://secret-host:3306 exploded"));

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", PROVED_AT);

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_STORE_UNAVAILABLE", fact.getReasonCode());
        assertFalse(fact.toString().contains("secret-host"));
    }

    private static ConnectionVerificationContext context() {
        return new ConnectionVerificationContext(
                "request-id", "job-id", PROVED_AT.plusSeconds(30),
                () -> false, Clock.fixed(PROVED_AT, ZoneId.of("UTC")));
    }

    private static LocalDateTime toLocal(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
    }

    private static ResolvedInfrastructureConnection connection(String productType) {
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                "properties", "SYNTHETIC", productType);
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("credentialMode", "READ_ONLY_PREFIX");
        return new ResolvedInfrastructureConnection(
                source, "Synthetic connection", "service.example.test:1234", "synthetic-user",
                SecretState.AVAILABLE, "SUCCESS", null, safeFields,
                Collections.singletonMap("password", "synthetic-secret"),
                Collections.singletonMap("READ_ONLY_PROPERTIES", "synthetic=value"));
    }

    @Test
    void markReachableStoresProvenReachableForNonSqlProductWithoutHigherProof() {
        // 三百批：非 SQL 目录产品（KAFKA 无权限证明评估器）连通探针成功后
        // 落 PROVEN_REACHABLE——分类呈现不再与「SQL 待扫描证明」混装。
        service.markReachableIfUnproven(connection("KAFKA"), "TEST");

        ArgumentCaptor<InfraConnectionPermissionProof> captor =
                ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
        verify(mapper).upsertProof(captor.capture());
        assertEquals(PermissionProofFact.PROVEN_REACHABLE, captor.getValue().getProofStatus());
        assertEquals("REACHABILITY_PROVEN", captor.getValue().getReasonCode());
        assertEquals("TEST", captor.getValue().getCredentialDomain());
    }

    @Test
    void markReachableDoesNotDowngradeExistingHigherProof() {
        InfraConnectionPermissionProof existing = new InfraConnectionPermissionProof();
        existing.setProofStatus(PermissionProofFact.PROVEN_READ_WRITE);
        when(mapper.selectByConnectionAndDomain("connection-id", "TEST"))
                .thenReturn(existing);

        service.markReachableIfUnproven(connection("KAFKA"), "TEST");

        verify(mapper, never()).upsertProof(any());
    }

    @Test
    void markReachableSkipsSqlCatalogProductsManagedByScanner() {
        service.markReachableIfUnproven(connection("MYSQL"), "TEST");

        verify(mapper, never()).upsertProof(any());
    }

    // ------------------------------------------------------------------
    // 301 批：证明账号维度。存量证明不分账号导致 2.0.89 连接标注从 rw 翻转
    // ro 后，旧 rw 账号时代的写证明永久压制新标注——证明落库必须带探针
    // 实际认证账号，读路径发现账号不匹配即 fail closed 降级。
    // ------------------------------------------------------------------

    @Test
    void proveAndStoreRecordsProvenPrincipalOnRow() {
        ResolvedInfrastructureConnection resolved = connection("MYSQL");
        when(evaluator.supports(any())).thenReturn(true);
        when(evaluator.evaluate(any(), eq(jdbcConnection), any())).thenReturn(
                PermissionProofFact.provenReadWrite(
                        Collections.singletonList("WRITE_ALLOWED"),
                        PROVED_AT, PROVED_AT.plus(PROOF_TTL)));

        service.proveAndStore(resolved, "PROD", jdbcConnection, context(), "ops_readonly");

        ArgumentCaptor<InfraConnectionPermissionProof> captor =
                ArgumentCaptor.forClass(InfraConnectionPermissionProof.class);
        verify(mapper).upsertProof(captor.capture());
        assertEquals("ops_readonly", captor.getValue().getPrincipal());
    }

    @Test
    void currentProofDowngradesRowWhenStoredPrincipalDiffersFromExpected() {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_READ_WRITE");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
        row.setPrincipal("legacy_rw_user");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_ACCOUNT_MISMATCH", fact.getReasonCode());
    }

    @Test
    void currentProofKeepsRowWhenStoredPrincipalMatchesExpected() {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_READ_WRITE");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
        row.setPrincipal("ops_readonly");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

        assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
        assertEquals("ops_readonly", fact.getPrincipal());
    }

    @Test
    void currentProofAccountMismatchBeatsReadWriteStickyExpiry() {
        // 账号不匹配的过期写证明绝不能走 RW 粘滞恢复——证据本体归属存疑时
        // fail closed 优先于粘滞语义。
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_READ_WRITE");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
        row.setPrincipal("legacy_rw_user");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plusSeconds(60)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", "ops_readonly", PROVED_AT.plus(PROOF_TTL));

        assertEquals("UNPROVEN", fact.getProofStatus());
        assertEquals("PROOF_ACCOUNT_MISMATCH", fact.getReasonCode());
    }

    @Test
    void currentProofWithoutExpectedPrincipalKeepsLegacyRowIntact() {
        // 期望账号不可得（null）时不做账号比对，遗留行为不变——存量行
        // principal 为空的语义由调用方的遗留降级负责，此处不越权。
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_READ_WRITE");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_ALLOWED");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", PROVED_AT.plusSeconds(3600));

        assertEquals("PROVEN_READ_WRITE", fact.getProofStatus());
        assertNull(fact.getPrincipal());
    }

    @Test
    void currentProofRestoresPrincipalFromRow() {
        InfraConnectionPermissionProof row = new InfraConnectionPermissionProof();
        row.setProofStatus("PROVEN_OBSERVE_ONLY");
        row.setEvidenceCodes("SELECT_ALLOWED,WRITE_DENIED");
        row.setPrincipal("ops_readonly");
        row.setProvedAt(toLocal(PROVED_AT));
        row.setExpiresAt(toLocal(PROVED_AT.plus(PROOF_TTL)));
        when(mapper.selectByConnectionAndDomain("connection-id", "PROD")).thenReturn(row);

        PermissionProofFact fact = service.currentProof(
                "connection-id", "PROD", "ops_readonly", PROVED_AT.plusSeconds(3600));

        assertEquals("ops_readonly", fact.getPrincipal());
    }
}

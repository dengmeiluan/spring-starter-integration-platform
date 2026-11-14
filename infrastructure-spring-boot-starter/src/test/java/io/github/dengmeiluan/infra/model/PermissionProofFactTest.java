package io.github.dengmeiluan.infra.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionProofFactTest {

    private final Instant provedAt = Instant.parse("2026-07-31T08:00:00Z");
    private final Instant expiresAt = Instant.parse("2026-08-01T08:00:00Z");

    @Test
    void provenObserveOnlyCarriesEvidenceAndExpiry() {
        PermissionProofFact proven = PermissionProofFact.provenObserveOnly(
                Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"), provedAt, expiresAt);

        assertEquals("PROVEN_OBSERVE_ONLY", proven.getProofStatus());
        assertEquals(Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                proven.getEvidenceCodes());
        assertEquals(provedAt, proven.getProvedAt());
        assertEquals(expiresAt, proven.getExpiresAt());
        assertNull(proven.getReasonCode());
        assertFalse(proven.isExpired(Instant.parse("2026-08-01T07:59:59Z")));
        assertTrue(proven.isExpired(Instant.parse("2026-08-01T08:00:01Z")));
    }

    @Test
    void provenReadWriteCarriesEvidenceAndExpiry() {
        PermissionProofFact readWrite = PermissionProofFact.provenReadWrite(
                Collections.singletonList("WRITE_ALLOWED"), provedAt, expiresAt);

        assertEquals("PROVEN_READ_WRITE", readWrite.getProofStatus());
        assertEquals(Collections.singletonList("WRITE_ALLOWED"),
                readWrite.getEvidenceCodes());
        assertNull(readWrite.getReasonCode());
        assertTrue(readWrite.isExpired(Instant.parse("2026-08-02T00:00:00Z")));
    }

    @Test
    void unprovenAndUnverifiableCarryReasonCodeWithoutTimestamps() {
        PermissionProofFact unproven = PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED");
        assertEquals("UNPROVEN", unproven.getProofStatus());
        assertEquals("PROOF_NOT_ATTEMPTED", unproven.getReasonCode());
        assertTrue(unproven.getEvidenceCodes().isEmpty());
        assertNull(unproven.getProvedAt());
        assertNull(unproven.getExpiresAt());

        PermissionProofFact unverifiable =
                PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED");
        assertEquals("UNVERIFIABLE", unverifiable.getProofStatus());
        assertEquals("PRODUCT_PROOF_UNSUPPORTED", unverifiable.getReasonCode());
        assertTrue(unverifiable.getEvidenceCodes().isEmpty());
        assertNull(unverifiable.getProvedAt());
        assertNull(unverifiable.getExpiresAt());
    }

    @Test
    void factsWithoutExpiryNeverExpireButUnprovenStaysUnproven() {
        PermissionProofFact unproven = PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED");
        assertFalse(unproven.isExpired(Instant.parse("2099-01-01T00:00:00Z")));
        assertFalse(unproven.isProven());

        PermissionProofFact proven = PermissionProofFact.provenObserveOnly(
                Collections.singletonList("SELECT_ALLOWED"), provedAt, expiresAt);
        assertTrue(proven.isProven());
    }

    @Test
    void rejectsUnsafeEvidenceCodesAndReasonCodes() {
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("password=secret"), provedAt, expiresAt));
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("host:port"), provedAt, expiresAt));
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("SELECT ALLOWED"), provedAt, expiresAt));
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.provenObserveOnly(
                        Collections.singletonList("select_allowed"), provedAt, expiresAt));
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.unproven("reason with spaces"));
        assertThrows(IllegalArgumentException.class,
                () -> PermissionProofFact.unproven(null));
    }

    @Test
    void toStringNeverLeaksMoreThanStatusAndCodes() {
        PermissionProofFact proven = PermissionProofFact.provenObserveOnly(
                Collections.singletonList("SELECT_ALLOWED"), provedAt, expiresAt);
        String text = proven.toString();
        assertTrue(text.contains("PROVEN_OBSERVE_ONLY"));
        assertFalse(text.contains("password"));
    }

    /**
     * 301 批：Fact 新增 principal 字段（可空）——工厂默认不带账号（遗留形态），
     * withPrincipal 供落库/恢复链路显式附带探针账号，供账号维度比对降级使用。
     * 账号名属敏感摘要，toString 不携带。
     */
    @Test
    void factCarriesOptionalPrincipalOnlyThroughExplicitAttachment() {
        PermissionProofFact bare = PermissionProofFact.provenReadWrite(
                Collections.singletonList("WRITE_ALLOWED"), provedAt, expiresAt);
        assertNull(bare.getPrincipal());

        PermissionProofFact attributed = PermissionProofFact.withPrincipal(
                bare, "ops_readonly");
        assertEquals("PROVEN_READ_WRITE", attributed.getProofStatus());
        assertEquals(Collections.singletonList("WRITE_ALLOWED"),
                attributed.getEvidenceCodes());
        assertEquals("ops_readonly", attributed.getPrincipal());
        assertFalse(attributed.toString().contains("ops_readonly"));

        // 空白账号视为无归属，归一为 null（存量行 principal 为空的语义）
        assertNull(PermissionProofFact.withPrincipal(bare, "  ").getPrincipal());
        assertNull(PermissionProofFact.withPrincipal(bare, null).getPrincipal());
    }
}

package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureAuditDigestServiceTest {

    @Test
    void usesDeterministicHmacSha256WithoutKeepingRawKeyword() {
        InfrastructureAuditDigestService first = service("synthetic-audit-key");
        InfrastructureAuditDigestService same = service("synthetic-audit-key");
        InfrastructureAuditDigestService different = service("different-audit-key");

        String digest = first.digestKeyword("订单表A");

        assertTrue(digest.matches("hmac=[0-9a-f]{64};length=4"));
        assertEquals(digest, same.digestKeyword("订单表A"));
        assertNotEquals(digest, different.digestKeyword("订单表A"));
        assertFalse(digest.contains("订单表A"));
    }

    @Test
    void countsUnicodeCodePointsRatherThanUtf16CodeUnits() {
        String digest = service("synthetic-audit-key").digestKeyword("表😀");

        assertTrue(digest.endsWith(";length=2"));
    }

    @Test
    void keywordAuditDegradesSafelyWhenCatalogEnabledAndDedicatedKeyMissing() {
        InfrastructureAuditDigestService service = service(" ");

        String digest = service.digestKeyword("orders");

        assertEquals("hmac=unavailable;length=6", digest);
        assertFalse(digest.contains("orders"));
        assertThrows(InfrastructureCatalogException.class,
                () -> service.digest("verification-material"));
    }

    @Test
    void blankKeywordDoesNotRequireHmacKeyOrExposeInput() {
        assertEquals("hmac=none;length=0", service("").digestKeyword("  "));
    }

    private InfrastructureAuditDigestService service(String key) {
        InfrastructureAuditProperties audit = new InfrastructureAuditProperties();
        audit.setHmacKey(key);
        return new InfrastructureAuditDigestService(audit);
    }
}

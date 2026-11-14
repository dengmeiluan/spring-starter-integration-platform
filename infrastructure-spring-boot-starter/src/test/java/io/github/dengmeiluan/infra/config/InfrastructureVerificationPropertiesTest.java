package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionConfiguration;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureVerificationPropertiesTest {

    @Test
    void maskedSnapshotWorkspaceOutlivesShortSecretRevealWindow() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();

        assertEquals(300, properties.getCacheSeconds());
        assertEquals(30, properties.getRevealSeconds());
    }

    @Test
    void safeVerificationLimitsHaveClosedDefaults() {
        InfrastructureModuleProperties.Verification verification =
                new InfrastructureModuleProperties().getVerification();

        assertEquals(2, verification.getMaxConcurrency());
        assertEquals(3, verification.getConnectTimeoutSeconds());
        assertEquals(5, verification.getOperationTimeoutSeconds());
        assertEquals(100, verification.getMaxSelectedRecords());
        assertEquals(24, verification.getAudit().getReuseHours());
        assertEquals(90, verification.getAudit().getRetentionDays());
        assertEquals(500, verification.getAudit().getCleanupBatchSize());
    }

    @Test
    void auditLifecycleRejectsUnsafeBounds() {
        InfrastructureModuleProperties.Verification.Audit audit =
                new InfrastructureModuleProperties().getVerification().getAudit();

        audit.setReuseHours(0);
        assertThrows(IllegalArgumentException.class, audit::validate);
        audit.setReuseHours(24);
        audit.setRetentionDays(366);
        assertThrows(IllegalArgumentException.class, audit::validate);
        audit.setRetentionDays(90);
        audit.setCleanupBatchSize(5001);
        assertThrows(IllegalArgumentException.class, audit::validate);
    }

    @Test
    void verificationExecutorRejectsConcurrencyAboveTwo() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getVerification().setMaxConcurrency(3);

        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionConfiguration()
                        .infrastructureVerificationExecutor(properties));
    }

    @Test
    void verificationExecutorUsesTheConfiguredSafeConcurrency() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getVerification().setMaxConcurrency(1);
        ExecutorService executor = new InfrastructureConnectionConfiguration()
                .infrastructureVerificationExecutor(properties);
        try {
            assertEquals(1, ((java.util.concurrent.ThreadPoolExecutor) executor)
                    .getMaximumPoolSize());
        } finally {
            executor.shutdownNow();
        }
    }
}

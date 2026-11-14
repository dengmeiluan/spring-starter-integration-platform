package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class InfrastructureVerificationAuditRetentionSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-07-28T00:00:00Z");

    @Test
    void scheduledCleanupUsesShanghai0315AndCurrentClock() throws Exception {
        InfrastructureVerificationAuditService auditService =
                mock(InfrastructureVerificationAuditService.class);
        InfrastructureVerificationAuditRetentionScheduler scheduler =
                new InfrastructureVerificationAuditRetentionScheduler(
                        auditService, Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.cleanupExpiredAudit();

        verify(auditService).cleanupExpired(NOW);
        Method method = InfrastructureVerificationAuditRetentionScheduler.class
                .getMethod("cleanupExpiredAudit");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);
        assertEquals("0 15 3 * * ?", scheduled.cron());
        assertEquals("Asia/Shanghai", scheduled.zone());
    }

    @Test
    void unexpectedCleanupFailureNeverEscapesTheScheduler() {
        InfrastructureVerificationAuditService auditService =
                mock(InfrastructureVerificationAuditService.class);
        doThrow(new RuntimeException("synthetic database failure"))
                .when(auditService).cleanupExpired(NOW);
        InfrastructureVerificationAuditRetentionScheduler scheduler =
                new InfrastructureVerificationAuditRetentionScheduler(
                        auditService, Clock.fixed(NOW, ZoneOffset.UTC));

        assertDoesNotThrow(scheduler::cleanupExpiredAudit);
    }
}

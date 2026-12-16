package io.github.dengmeiluan.infra.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class InfrastructureVerificationAuditRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureVerificationAuditRetentionScheduler.class);

    private final InfrastructureVerificationAuditService auditService;
    private final Clock clock;

    public InfrastructureVerificationAuditRetentionScheduler(
            InfrastructureVerificationAuditService auditService,
            Clock clock) {
        if (auditService == null || clock == null) {
            throw new IllegalArgumentException(
                    "Infrastructure verification audit scheduler dependencies are required");
        }
        this.auditService = auditService;
        this.clock = clock;
    }

    @Scheduled(cron = "0 15 3 * * ?", zone = "Asia/Shanghai")
    public void cleanupExpiredAudit() {
        try {
            auditService.cleanupExpired(clock.instant());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure verification audit scheduled cleanup failed");
        }
    }
}

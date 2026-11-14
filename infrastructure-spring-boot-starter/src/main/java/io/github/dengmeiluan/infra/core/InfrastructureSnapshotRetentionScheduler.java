package io.github.dengmeiluan.infra.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class InfrastructureSnapshotRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureSnapshotRetentionScheduler.class);

    private final InfrastructureSnapshotRetentionService retentionService;
    private final Clock clock;

    public InfrastructureSnapshotRetentionScheduler(
            InfrastructureSnapshotRetentionService retentionService,
            Clock clock) {
        if (retentionService == null || clock == null) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot retention scheduler dependencies are required");
        }
        this.retentionService = retentionService;
        this.clock = clock;
    }

    @Scheduled(cron = "0 40 3 * * ?", zone = "Asia/Shanghai")
    public void cleanupSnapshots() {
        try {
            retentionService.cleanup(clock.instant());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure snapshot retention cleanup failed");
        }
    }
}

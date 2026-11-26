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

    /**
     * 2.0.190：每日 03:40 一次在共享 RDS 停摆窗口里经常整轮失败（选择语句 5s 超时即放弃，
     * 记录/结构/facet 三类清理一起落空，旧的快照记录就会持续累积）。改为每小时 :05 跑，
     * 单轮失败下一小时自然重试；清理本身按 batch 幂等。
     */
    @Scheduled(cron = "0 5 * * * ?", zone = "Asia/Shanghai")
    public void cleanupSnapshots() {
        try {
            retentionService.cleanup(clock.instant());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure snapshot retention cleanup failed");
        }
    }
}

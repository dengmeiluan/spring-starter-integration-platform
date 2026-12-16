package io.github.dengmeiluan.infra.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class InfrastructureSnapshotRetentionScheduler
        implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(
            InfrastructureSnapshotRetentionScheduler.class);

    private final InfrastructureSnapshotRetentionService retentionService;
    private final Clock clock;
    /**
     * 2.0.200：部署/重启若恰好跨过每小时 :05，本小时就会被漏掉（2026-11-26 13:05 实例：
     * 进程 13:05:5x 才就绪，cron 直接跳过）。启动后延迟补跑一次，与 hourly cron 幂等叠加。
     */
    @org.springframework.beans.factory.annotation.Value(
            "${infrastructure.snapshots.startup-cleanup-delay-millis:120000}")
    private long startupCleanupDelayMillis = 120_000L;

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
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Thread startupCleanup = new Thread(() -> {
            if (startupCleanupDelayMillis > 0L) {
                try {
                    Thread.sleep(startupCleanupDelayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            cleanupSnapshots();
        }, "infra-retention-startup");
        startupCleanup.setDaemon(true);
        startupCleanup.start();
    }

    // 2.0.209：部署密集期（重启 <10 分钟一次）10 分钟补跑会被下一次重启杀掉；
    // 降到 2 分钟，并让 cron 每小时跑两次（:05/:35），单轮失败仍有下一次机会。
    @Scheduled(cron = "0 5,35 * * * ?", zone = "Asia/Shanghai")
    public void cleanupSnapshots() {
        try {
            retentionService.cleanup(clock.instant());
        } catch (RuntimeException ignored) {
            log.warn("Infrastructure snapshot retention cleanup failed");
        }
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * 2.0.200：部署/重启恰好跨过每小时 :05 时，本小时的保留清理会被 cron 漏掉
 * （2026-11-26 13:05 生产实例：进程 13:05:5x 才就绪）。启动后延迟补跑一次。
 */
class InfrastructureSnapshotRetentionSchedulerTest {

    @Test
    void applicationReadyRunsCleanupAfterDelay() throws Exception {
        InfrastructureSnapshotRetentionService service =
                mock(InfrastructureSnapshotRetentionService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-11-26T05:05:30Z"), ZoneOffset.UTC);
        InfrastructureSnapshotRetentionScheduler scheduler =
                new InfrastructureSnapshotRetentionScheduler(service, clock);
        Field delay = InfrastructureSnapshotRetentionScheduler.class
                .getDeclaredField("startupCleanupDelayMillis");
        delay.setAccessible(true);
        delay.setLong(scheduler, 0L);

        scheduler.onApplicationEvent(mock(ApplicationReadyEvent.class));

        verify(service, timeout(5000)).cleanup(any());
    }

    @Test
    void hourlyCronStillCallsCleanup() {
        InfrastructureSnapshotRetentionService service =
                mock(InfrastructureSnapshotRetentionService.class);
        InfrastructureSnapshotRetentionScheduler scheduler =
                new InfrastructureSnapshotRetentionScheduler(service,
                        Clock.fixed(Instant.parse("2026-11-26T05:05:00Z"), ZoneOffset.UTC));

        scheduler.cleanupSnapshots();

        verify(service).cleanup(any());
    }

    @Test
    void constructorRequiresDependencies() {
        InfrastructureSnapshotRetentionService service =
                mock(InfrastructureSnapshotRetentionService.class);
        Clock clock = Clock.systemUTC();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionScheduler(null, clock));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSnapshotRetentionScheduler(service, null));
    }
}

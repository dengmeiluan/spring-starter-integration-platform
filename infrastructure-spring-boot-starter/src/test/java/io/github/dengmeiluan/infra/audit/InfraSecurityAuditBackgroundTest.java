package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InfraSecurityAuditBackgroundTest {

    @Test
    void normalRecordsUseBackgroundBatchesAndShutdownDrainsEveryAcceptedRecord() throws Exception {
        RecordingStore store = new RecordingStore();
        AtomicLong now = new AtomicLong(System.currentTimeMillis());
        InfraSecurityAuditService service = new InfraSecurityAuditService(store, null, null, () -> null,
                now::get);
        Thread requestThread = Thread.currentThread();
        service.startBackgroundProcessing(null);
        try {
            for (int index = 0; index < 20; index++) {
                service.recordFromInfraEvent(readEvent());
            }
            assertTrue(store.batchWritten.await(5, TimeUnit.SECONDS));
            assertNotSame(requestThread, store.writer.get());
            assertTrue(store.asyncCommit.get());
        } finally {
            service.close();
        }
        assertEquals(20, store.batched.size());
        assertEquals(0, store.singleWrites.get());
        assertEquals(0, store.prunes.get(), "HTTP 写入与后台写入均不顺带清理历史数据");
    }

    @Test
    void directConstructionAndDeniedEventsRemainImmediatelyVisible() {
        RecordingStore store = new RecordingStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(store, null, null, () -> null);
        service.recordFromInfraEvent(readEvent());
        assertEquals(1, store.singleWrites.get());
        service.startBackgroundProcessing(null);
        try {
            service.recordFromInfraEvent(InfraAuditEvent.builder().module("基础设施")
                    .action("READ_DENIED").method("GET").url("/api/infrastructure/connections")
                    .success(false).errorMsg("FORBIDDEN").build());
            assertEquals(2, store.singleWrites.get());
            assertEquals(0, store.batched.size());
        } finally {
            service.close();
        }
    }

    @Test
    void maintenanceRequiresDistributedLockAndAlwaysReleasesIt() {
        RecordingStore store = new RecordingStore();
        AtomicLong now = new AtomicLong(System.currentTimeMillis());
        InfraSecurityAuditService service = new InfraSecurityAuditService(store, null, null, () -> null);
        LockProvider provider = mock(LockProvider.class);
        SimpleLock lock = mock(SimpleLock.class);
        when(provider.lock(any())).thenReturn(Optional.empty(), Optional.of(lock));
        service.startBackgroundProcessing(provider);
        try {
            service.runMaintenance();
            assertEquals(0, store.prunes.get());
            now.addAndGet(TimeUnit.HOURS.toMillis(1));
            service.runMaintenance();
            assertEquals(1, store.prunes.get());
            verify(lock).unlock();
        } finally {
            service.close();
        }
    }

    private static InfraAuditEvent readEvent() {
        return InfraAuditEvent.builder().module("基础设施").action("READ")
                .method("GET").url("/api/infrastructure/connections").success(true).build();
    }

    private static final class RecordingStore extends InMemoryInfraSecurityAuditStore {
        private final List<InfraSecurityAuditRecord> batched = new CopyOnWriteArrayList<>();
        private final AtomicInteger singleWrites = new AtomicInteger();
        private final AtomicInteger prunes = new AtomicInteger();
        private final CountDownLatch batchWritten = new CountDownLatch(1);
        private final AtomicReference<Thread> writer = new AtomicReference<>();
        private final AtomicReference<Boolean> asyncCommit = new AtomicReference<>(false);

        @Override
        public void append(InfraSecurityAuditRecord record) {
            singleWrites.incrementAndGet();
            super.append(record);
        }

        @Override
        public void appendBatch(List<InfraSecurityAuditRecord> batch, boolean asyncCommit) {
            batched.addAll(batch);
            this.asyncCommit.set(asyncCommit);
            writer.set(Thread.currentThread());
            batchWritten.countDown();
        }

        @Override
        public int prune(int retentionDays) {
            prunes.incrementAndGet();
            return 0;
        }
    }
}

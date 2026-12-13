package io.github.dengmeiluan.infra.catalog;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqCredentialGuard;
import io.github.dengmeiluan.infra.provider.SelfHostedRocketMqGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureSelfHostedRocketMqProvider;
import io.github.dengmeiluan.infra.scanner.InfrastructureScanProgress;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import io.github.dengmeiluan.infra.scanner.InfrastructureRocketMqResourceScanner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureResourceScanCoordinatorTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private static ch.qos.logback.classic.Level __prevLevel;

    private static final Instant NOW = Instant.parse("2026-07-23T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final List<InfrastructureResourceScanCoordinator> coordinators = new ArrayList<>();
    private final List<ThreadPoolExecutor> callers = new ArrayList<>();

    @AfterEach
    void closeExecutors() {
        for (InfrastructureResourceScanCoordinator coordinator : coordinators) {
            coordinator.shutdown();
        }
        for (ThreadPoolExecutor caller : callers) {
            caller.shutdownNow();
        }
    }

    @Test
    void registryRejectsNullEmptyAndDuplicateProductRegistrations() {
        RecordingScanner nullProducts = new RecordingScanner(null);
        RecordingScanner emptyProducts = new RecordingScanner(Collections.emptySet());
        RecordingScanner database = new RecordingScanner(databaseProducts());
        RecordingScanner duplicateDatabase = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));

        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureResourceScannerRegistry(
                        Collections.singletonList(nullProducts)));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureResourceScannerRegistry(
                        Collections.singletonList(emptyProducts)));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureResourceScannerRegistry(
                        Arrays.asList(database, duplicateDatabase)));

        InfrastructureResourceScannerRegistry registry =
                new InfrastructureResourceScannerRegistry(Collections.singletonList(database));
        assertSame(database, registry.require(InfrastructureProductType.MYSQL));
        InfrastructureCatalogException nullProduct = assertThrows(
                InfrastructureCatalogException.class, () -> registry.require(null));
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                nullProduct.getErrorCode());
        InfrastructureCatalogException missingProduct = assertThrows(
                InfrastructureCatalogException.class,
                () -> registry.require(InfrastructureProductType.KAFKA));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                missingProduct.getErrorCode());
    }

    @Test
    void registryPublicSurfaceOnlyExposesExactProductRequire() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceScannerRegistry registry =
                new InfrastructureResourceScannerRegistry(Collections.singletonList(scanner));

        Set<String> publicMethods = new LinkedHashSet<>();
        Arrays.stream(InfrastructureResourceScannerRegistry.class.getDeclaredMethods())
                .filter(method -> java.lang.reflect.Modifier.isPublic(method.getModifiers()))
                .forEach(method -> publicMethods.add(method.getName()));
        assertEquals(Collections.singleton("require"), publicMethods);
        assertNotNull(registry.require(InfrastructureProductType.REDIS));
    }

    @Test
    void invalidScanSourcesReturnInvalidRequestWithoutScanningOrReconciliation() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 1_000L);
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);
        InfrastructureSource valid = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "valid");
        List<InfrastructureSource> invalidSources = Arrays.asList(
                null,
                copySource(valid, null, InfrastructureProviderType.ALIYUN,
                        InfrastructureProductType.REDIS),
                copySource(valid, " ", InfrastructureProviderType.ALIYUN,
                        InfrastructureProductType.REDIS),
                copySource(valid, "missing-provider", null, InfrastructureProductType.REDIS),
                copySource(valid, "missing-product", InfrastructureProviderType.ALIYUN, null));

        for (InfrastructureSource invalid : invalidSources) {
            InfrastructureScanBatch result = coordinator.scanAndReconcile(invalid, requested);
            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, result.getErrorCode());
        }

        assertEquals(0, scanner.scanCalls.get());
        verifyNoInteractions(catalog);
    }

    @Test
    void oneSourceCannotHaveTwoInFlightOwnersAcrossThreeThreadInterleaving() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));
        scanner.scanBehavior = (source, requested) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 10_000L);
        ThreadPoolExecutor callerPool = callerPool(3);

        InfrastructureSource source = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "interleave");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);
        Future<InfrastructureScanBatch> owner = callerPool.submit(
                () -> coordinator.scanAndReconcile(source, requested));
        assertTrue(entered.await(2, TimeUnit.SECONDS));

        Future<InfrastructureScanBatch> second = callerPool.submit(
                () -> coordinator.scanAndReconcile(source, requested));
        InfrastructureScanBatch secondResult = second.get(2, TimeUnit.SECONDS);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, secondResult.getErrorCode());

        Future<InfrastructureScanBatch> third = callerPool.submit(
                () -> coordinator.scanAndReconcile(source, requested));
        InfrastructureScanBatch thirdResult = third.get(2, TimeUnit.SECONDS);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, thirdResult.getErrorCode());
        assertEquals(1, scanner.scanCalls.get());

        release.countDown();
        assertEquals(InfrastructureScanStatus.SUCCESS,
                owner.get(2, TimeUnit.SECONDS).getStatus());
        verify(catalog, times(3)).reconcile(any(InfrastructureSource.class),
                any(InfrastructureScanBatch.class));
    }

    @Test
    void sourceRemainsBusyUntilOwningReconciliationCompletes() throws Exception {
        CountDownLatch scannerReturned = new CountDownLatch(1);
        CountDownLatch reconcileEntered = new CountDownLatch(1);
        CountDownLatch releaseReconcile = new CountDownLatch(1);
        AtomicInteger reconcileCalls = new AtomicInteger();
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (source, requested) -> {
            scannerReturned.countDown();
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog = new InfrastructureResourceCatalogService() {
            @Override
            public void reconcile(InfrastructureSource source, InfrastructureScanBatch batch) {
                if (reconcileCalls.incrementAndGet() == 1) {
                    reconcileEntered.countDown();
                    awaitIgnoringInterrupt(releaseReconcile);
                }
            }

            @Override
            public void recordVerification(InfrastructureVerificationResult result) {
            }
        };
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 1_000L);
        ThreadPoolExecutor callerPool = callerPool(1);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "reconcile-order");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);

        Future<InfrastructureScanBatch> owner = callerPool.submit(
                () -> coordinator.scanAndReconcile(source, requested));
        try {
            assertTrue(scannerReturned.await(2, TimeUnit.SECONDS));
            assertTrue(reconcileEntered.await(2, TimeUnit.SECONDS));

            InfrastructureScanBatch busy = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, busy.getErrorCode());
            assertEquals(1, scanner.scanCalls.get(),
                    "A second owner must not invoke the scanner while reconciliation is blocked");
        } finally {
            releaseReconcile.countDown();
        }
        assertEquals(InfrastructureScanStatus.SUCCESS,
                owner.get(2, TimeUnit.SECONDS).getStatus());

        InfrastructureScanBatch reusable = coordinator.scanAndReconcile(source, requested);
        assertEquals(InfrastructureScanStatus.SUCCESS, reusable.getStatus());
        assertEquals(2, scanner.scanCalls.get());
        assertEquals(3, reconcileCalls.get());
    }

    /**
     * 2026-11-24「刷新不出最新同步结果」回归：手动刷新必须绕过批次复用，
     * 而调度路径必须继续复用（省成本是有意的，不能被一并废掉）。
     */
    @Test
    void forcedScanBypassesBatchReuseWhileSchedulerKeepsReusing() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        // 必须显式给复用 TTL：5 参构造的 batchReuseTtl=0（复用关闭），
        // 这里要验证的恰是「复用开启时手动刷新仍能穿透」。
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L, null, null, 1_800L);
        coordinators.add(coordinator);
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "force-refresh");

        assertEquals(InfrastructureScanStatus.SUCCESS,
                coordinator.scanAndReconcile(source, requested).getStatus());
        assertEquals(1, scanner.scanCalls.get());

        // 复用窗口内：调度扫描直接拿上轮批次，不重扫。
        assertEquals(InfrastructureScanStatus.SUCCESS,
                coordinator.scanAndReconcile(source, requested).getStatus());
        assertEquals(1, scanner.scanCalls.get(),
                "调度路径在复用窗口内应复用上轮批次");

        // 手动刷新：一次性令牌让下一次扫描穿透复用，必须真重扫。
        coordinator.markManualRefresh(source);
        assertEquals(InfrastructureScanStatus.SUCCESS,
                coordinator.scanAndReconcile(source, requested).getStatus());
        assertEquals(2, scanner.scanCalls.get(),
                "手动刷新必须穿透批次复用");

        // 强制扫描写回的新鲜批次继续供调度复用。
        assertEquals(InfrastructureScanStatus.SUCCESS,
                coordinator.scanAndReconcile(source, requested).getStatus());
        assertEquals(2, scanner.scanCalls.get());
    }

    @Test
    void timeoutProducesFailedSourceTimeoutAndReconcilesTerminalBatch() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch workerFinished = new CountDownLatch(1);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (source, requested) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        FirstCallTimeoutExecutor executor =
                new FirstCallTimeoutExecutor(entered, workerFinished);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "timeout");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);

        try {
            InfrastructureScanBatch timeout = coordinator.scanAndReconcile(source, requested);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertEquals(InfrastructureScanStatus.FAILED, timeout.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, timeout.getErrorCode());
            verify(catalog).reconcile(source, timeout);

            InfrastructureScanBatch stillBusy = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, stillBusy.getErrorCode());
            assertEquals(1, scanner.scanCalls.get());
            verify(catalog, times(2)).reconcile(eq(source), any(InfrastructureScanBatch.class));

            release.countDown();
            assertTrue(workerFinished.await(2, TimeUnit.SECONDS));
            verify(catalog, times(2)).reconcile(eq(source), any(InfrastructureScanBatch.class));

            InfrastructureScanBatch reusable = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureScanStatus.SUCCESS, reusable.getStatus());
            assertEquals(2, scanner.scanCalls.get());
            verify(catalog, times(3)).reconcile(eq(source), any(InfrastructureScanBatch.class));
        } finally {
            release.countDown();
        }
    }

    @Test
    void lateScanCleanupCannotRemoveReplacementToken() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch workerFinished = new CountDownLatch(1);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (source, requested) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, new FirstCallTimeoutExecutor(entered, workerFinished),
                        CLOCK, 1_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "stale-cleanup");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);

        InfrastructureScanBatch timeout = coordinator.scanAndReconcile(source, requested);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, timeout.getErrorCode());
        verify(catalog).reconcile(source, timeout);

        Field inFlightField = InfrastructureResourceScanCoordinator.class
                .getDeclaredField("inFlight");
        inFlightField.setAccessible(true);
        @SuppressWarnings("unchecked")
        ConcurrentHashMap<String, Object> inFlight =
                (ConcurrentHashMap<String, Object>) inFlightField.get(coordinator);
        Object oldToken = inFlight.get(source.getSourceKey());
        Object replacementToken = new Object();
        assertNotNull(oldToken);

        try {
            assertTrue(inFlight.replace(source.getSourceKey(), oldToken, replacementToken));
            release.countDown();
            assertTrue(workerFinished.await(2, TimeUnit.SECONDS));

            assertSame(replacementToken, inFlight.get(source.getSourceKey()));
            verify(catalog).reconcile(source, timeout);
            InfrastructureScanBatch stillBusy = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, stillBusy.getErrorCode());
            assertEquals(1, scanner.scanCalls.get());
        } finally {
            release.countDown();
            inFlight.remove(source.getSourceKey(), replacementToken);
        }

        InfrastructureScanBatch reusable = coordinator.scanAndReconcile(source, requested);
        assertEquals(InfrastructureScanStatus.SUCCESS, reusable.getStatus());
        assertEquals(2, scanner.scanCalls.get());
        verify(catalog, times(3)).reconcile(eq(source), any(InfrastructureScanBatch.class));
    }

    @Test
    void callerInterruptKeepsSourceBusyUntilLateWorkerFinishesAndReusesToken() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch workerFinished = new CountDownLatch(1);
        AtomicReference<Thread> callerThread = new AtomicReference<>();
        AtomicBoolean callerInterruptRestored = new AtomicBoolean();
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (source, requested) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, completionExecutor(workerFinished), CLOCK, 10_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "caller-interrupt");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);
        Future<InfrastructureScanBatch> owner = callerPool(1).submit(() -> {
            callerThread.set(Thread.currentThread());
            InfrastructureScanBatch result = coordinator.scanAndReconcile(source, requested);
            callerInterruptRestored.set(Thread.currentThread().isInterrupted());
            return result;
        });

        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            callerThread.get().interrupt();

            InfrastructureScanBatch interrupted = owner.get(2, TimeUnit.SECONDS);
            assertEquals(InfrastructureScanStatus.FAILED, interrupted.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR,
                    interrupted.getErrorCode());
            assertTrue(callerInterruptRestored.get());
            verify(catalog).reconcile(source, interrupted);

            InfrastructureScanBatch stillBusy = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, stillBusy.getErrorCode());
            assertEquals(1, scanner.scanCalls.get());
            verify(catalog, times(2)).reconcile(eq(source), any(InfrastructureScanBatch.class));

            release.countDown();
            assertTrue(workerFinished.await(2, TimeUnit.SECONDS));
            verify(catalog, times(2)).reconcile(eq(source), any(InfrastructureScanBatch.class));

            InfrastructureScanBatch reusable = coordinator.scanAndReconcile(source, requested);
            assertEquals(InfrastructureScanStatus.SUCCESS, reusable.getStatus());
            assertEquals(2, scanner.scanCalls.get());
            verify(catalog, times(3)).reconcile(eq(source), any(InfrastructureScanBatch.class));
        } finally {
            release.countDown();
        }
    }

    @Test
    void timeoutAndWorkerStartRaceCannotRunAfterCallerReleasesToken() throws Exception {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        StartRaceExecutor executor = new StartRaceExecutor();
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "start-race");

        InfrastructureScanBatch result = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        // 缺陷 A 语义更新：StartRaceFuture 的任务从未 begin（QUEUED 全程），
        // 排队超时译 SOURCE_BUSY 而非 SOURCE_TIMEOUT；本测试核心断言（取消后不得执行）不变。
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, result.getErrorCode());

        executor.releaseCallable.countDown();
        assertTrue(executor.callableFinished.await(2, TimeUnit.SECONDS));
        assertEquals(0, scanner.scanCalls.get(),
                "A worker that loses queued-to-running ownership must not invoke the scanner");
    }

    @Test
    void verificationQueuedCancellationReleasesTokenWithoutReconciliation() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        StartRaceExecutor executor = new StartRaceExecutor();
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "verify-start-race");
        InfrastructureVerificationTarget target = target(
                InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE, "instance");

        InfrastructureVerificationResult first = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        // 缺陷 A 语义更新：排队取消（任务从未 begin）译 SOURCE_BUSY。
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, first.getErrorCode());
        assertEquals(0, scanner.verifyCalls.get());

        InfrastructureVerificationResult second = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, second.getErrorCode());
        assertEquals(0, scanner.verifyCalls.get());
        verifyNoInteractions(catalog);
    }

    @Test
    void verificationExecutorRejectionReleasesTokenForNextAttempt() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        RejectOnceExecutor executor = new RejectOnceExecutor();
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "verify-rejected");
        InfrastructureVerificationTarget target = target(
                InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE, "instance");

        InfrastructureVerificationResult rejected = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FAILED, rejected.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, rejected.getErrorCode());
        assertEquals(0, scanner.verifyCalls.get());

        InfrastructureVerificationResult reusable = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FOUND, reusable.getStatus());
        assertEquals(1, scanner.verifyCalls.get());
        verifyNoInteractions(catalog);
    }

    @Test
    void scannerRuntimeFailureUsesFixedInternalCodeAndIsReconciled() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));
        scanner.scanBehavior = (source, requested) -> {
            throw new IllegalStateException("raw endpoint and password");
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 1_000L);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "failure");

        InfrastructureScanBatch result = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, result.getErrorCode());
        assertNull(result.getErrorSummary());
        assertFalse(result.toString().contains("raw endpoint"));
        verify(catalog).reconcile(source, result);
    }

    @Test
    void reconciliationReportsTheActualScannedResourceCount() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));
        List<ScannedInfrastructureResource> resources = Arrays.asList(
                ScannedInfrastructureResource.builder()
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("mysql-instance")
                        .safeAttributes(Collections.emptyMap())
                        .build(),
                ScannedInfrastructureResource.builder()
                        .resourceType(InfrastructureResourceType.TABLE)
                        .resourceName("orders")
                        .parentPath("app")
                        .safeAttributes(Collections.emptyMap())
                        .build());
        scanner.scanBehavior = (source, requested) ->
                InfrastructureScanBatch.success(resources, NOW, 0L);
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 1_000L);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "reconcile-progress");
        List<InfrastructureScanProgress> progress = new ArrayList<>();

        InfrastructureScanBatch result = coordinator.scanAndReconcile(
                source, Collections.singleton(InfrastructureResourceType.TABLE),
                progress::add);

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(1, scanner.scanCalls.get());
        assertEquals(Arrays.asList(
                        "RECONCILE_CATALOG:RUNNING:0/2",
                        "RECONCILE_CATALOG:COMPLETED:2/2"),
                progress.stream()
                        .map(event -> event.getStage() + ":" + event.getStatus()
                                + ":" + event.getProcessedResources()
                                + "/" + event.getTotalResources())
                        .collect(java.util.stream.Collectors.toList()));
        verify(catalog).reconcile(source, result);
    }

    @Test
    void scannerReturnedPartialFailedAndNullBatchesAreEachReconciledOnce() {
        assertTerminalReconciled(
                InfrastructureScanBatch.partial(Collections.emptyList(),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, NOW, 0L),
                InfrastructureScanStatus.PARTIAL,
                InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        assertTerminalReconciled(
                InfrastructureScanBatch.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED, NOW),
                InfrastructureScanStatus.FAILED,
                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        assertTerminalReconciled(null, InfrastructureScanStatus.FAILED,
                InfrastructureCatalogErrorCode.INTERNAL_ERROR);
    }

    @Test
    void boundedExecutorRejectionReturnsBusyAndReconcilesOnce() throws Exception {
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        executor.execute(() -> {
            occupied.countDown();
            awaitIgnoringInterrupt(release);
        });
        assertTrue(occupied.await(2, TimeUnit.SECONDS));
        executor.execute(() -> awaitIgnoringInterrupt(release));

        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "executor-rejected");

        InfrastructureScanBatch result = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, result.getErrorCode());
        assertEquals(0, scanner.scanCalls.get());
        verify(catalog).reconcile(source, result);
        release.countDown();
    }

    @Test
    void queuedScanTimeoutIsSourceBusyNotSourceTimeout() throws Exception {
        // 缺陷 A 实锤（R10 产线根因）：scheduler 全量扫描长时间占满 worker 池时，
        // 手动刷新提交的任务在队列里排队直至超时，曾被一律误译 SOURCE_TIMEOUT
        // （把「系统繁忙」指成「源端超时」）。排队超时（任务从未 begin）应译 SOURCE_BUSY。
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4), new ThreadPoolExecutor.AbortPolicy());
        executor.execute(() -> {
            occupied.countDown();
            awaitIgnoringInterrupt(release);
        });
        assertTrue(occupied.await(2, TimeUnit.SECONDS));

        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 300L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "queued-scan-timeout");

        try {
            InfrastructureScanBatch result = coordinator.scanAndReconcile(source,
                    Collections.singleton(InfrastructureResourceType.INSTANCE));

            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, result.getErrorCode());
            assertEquals(0, scanner.scanCalls.get());
            verify(catalog).reconcile(source, result);
        } finally {
            release.countDown();
        }
    }

    @Test
    void queuedVerificationTimeoutIsSourceBusyNotSourceTimeout() throws Exception {
        // 缺陷 A 同病（verify 路径与 scan 共享同一有界池）：验证任务排队超时同样
        // 曾被误译 SOURCE_TIMEOUT，应为 SOURCE_BUSY。
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4), new ThreadPoolExecutor.AbortPolicy());
        executor.execute(() -> {
            occupied.countDown();
            awaitIgnoringInterrupt(release);
        });
        assertTrue(occupied.await(2, TimeUnit.SECONDS));

        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 300L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "queued-verify-timeout");
        InfrastructureVerificationTarget target = target(InfrastructureProductType.REDIS,
                InfrastructureResourceType.INSTANCE, "instance");

        try {
            InfrastructureVerificationResult result = coordinator.verify(
                    source, target, InfrastructureVerifyScope.RESOURCE_ONLY);

            assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, result.getErrorCode());
            assertEquals(0, scanner.verifyCalls.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void exactVerificationUsesOnlyRegisteredProductScannerAndPreservesArguments() {
        RecordingScanner database = new RecordingScanner(databaseProducts());
        RecordingScanner kafka = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.KAFKA));
        RecordingScanner rocket = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.ROCKETMQ));
        RecordingScanner elastic = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.ELASTICSEARCH));
        RecordingScanner redis = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceScannerRegistry registry = new InfrastructureResourceScannerRegistry(
                Arrays.asList(database, kafka, rocket, elastic, redis));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                registry, catalog, 2, 1_000L);
        Map<InfrastructureProductType, RecordingScanner> scanners = new HashMap<>();
        scanners.put(InfrastructureProductType.MYSQL, database);
        scanners.put(InfrastructureProductType.POSTGRESQL, database);
        scanners.put(InfrastructureProductType.POLARDB_MYSQL, database);
        scanners.put(InfrastructureProductType.POLARDB_POSTGRESQL, database);
        scanners.put(InfrastructureProductType.RDS, database);
        scanners.put(InfrastructureProductType.POLARDB, database);
        scanners.put(InfrastructureProductType.KAFKA, kafka);
        scanners.put(InfrastructureProductType.ROCKETMQ, rocket);
        scanners.put(InfrastructureProductType.ELASTICSEARCH, elastic);
        scanners.put(InfrastructureProductType.REDIS, redis);

        for (InfrastructureProviderType provider : InfrastructureProviderType.values()) {
            for (InfrastructureProductType product : InfrastructureProductType.values()) {
                InfrastructureSource source = source(provider, product,
                        "route-" + provider.name() + "-" + product.name());
                InfrastructureVerificationTarget target = target(product,
                        InfrastructureResourceType.INSTANCE, "instance");
                InfrastructureVerificationResult result = coordinator.verify(
                        source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
                RecordingScanner selected = scanners.get(product);
                if (exactInstanceRouteSupported(provider, product)) {
                    assertEquals(InfrastructureVerificationStatus.FOUND, result.getStatus(),
                            provider + "/" + product);
                    assertSame(source, selected.lastVerifySource);
                    assertSame(target, selected.lastVerifyTarget);
                    assertEquals(InfrastructureVerifyScope.RESOURCE_ONLY,
                            selected.lastVerifyScope);
                } else {
                    assertEquals(InfrastructureVerificationStatus.FAILED, result.getStatus(),
                            provider + "/" + product);
                    assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                            result.getErrorCode(), provider + "/" + product);
                }
            }
        }

        assertEquals(0, database.scanCalls.get());
        assertEquals(0, kafka.scanCalls.get());
        assertEquals(0, rocket.scanCalls.get());
        assertEquals(0, elastic.scanCalls.get());
        assertEquals(0, redis.scanCalls.get());
        assertEquals(6, database.verifyCalls.get());
        assertEquals(1, kafka.verifyCalls.get());
        assertEquals(1, rocket.verifyCalls.get());
        assertEquals(1, elastic.verifyCalls.get());
        assertEquals(1, redis.verifyCalls.get());
        assertTrue(Arrays.stream(InfrastructureResourceScanCoordinator.class.getDeclaredFields())
                .noneMatch(field -> InfrastructureSourceProviderRegistry.class
                        .isAssignableFrom(field.getType())));
    }

    @Test
    void exactVerificationBusyTimeoutAndErrorsUseFixedResults() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch workerFinished = new CountDownLatch(1);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.verifyBehavior = (source, target, scope) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return foundResult(source, target);
        };
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        ThreadPoolExecutor scanExecutor =
                new FirstCallTimeoutExecutor(entered, workerFinished);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, scanExecutor, CLOCK, 1_000L);
        coordinators.add(coordinator);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "verify-busy");
        InfrastructureVerificationTarget target = target(InfrastructureProductType.REDIS,
                InfrastructureResourceType.INSTANCE, "instance");
        ThreadPoolExecutor callerPool = callerPool(2);

        Future<InfrastructureVerificationResult> owner = callerPool.submit(
                () -> coordinator.verify(source, target, InfrastructureVerifyScope.RESOURCE_ONLY));
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        InfrastructureVerificationResult busy = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FAILED, busy.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, busy.getErrorCode());
        InfrastructureVerificationResult timeout = owner.get(2, TimeUnit.SECONDS);
        assertEquals(InfrastructureVerificationStatus.FAILED, timeout.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, timeout.getErrorCode());

        release.countDown();
        assertTrue(workerFinished.await(2, TimeUnit.SECONDS));
        scanner.verifyBehavior = (s, t, scope) -> {
            throw new IllegalArgumentException("raw exception");
        };
        InfrastructureVerificationResult error = coordinator.verify(
                source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        assertEquals(InfrastructureVerificationStatus.FAILED, error.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.INTERNAL_ERROR, error.getErrorCode());
        assertFalse(error.toString().contains("raw exception"));
    }

    @Test
    void coordinatorUsesBoundedThreadPoolExecutorAndNotCommonForkJoinPool() throws Exception {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setMaxConcurrentSources(2);
        properties.getResourceCatalog().setScanTimeoutSeconds(1);
        InfrastructureResourceScanCoordinator coordinator = new InfrastructureResourceScanCoordinator(
                new InfrastructureResourceScannerRegistry(Collections.singletonList(scanner)),
                catalog, properties, CLOCK);
        coordinators.add(coordinator);

        Field executorField = InfrastructureResourceScanCoordinator.class
                .getDeclaredField("executor");
        executorField.setAccessible(true);
        Object executor = executorField.get(coordinator);
        assertTrue(executor instanceof ThreadPoolExecutor);
        assertFalse(executor.getClass().getName().contains("ForkJoin"));
        ThreadPoolExecutor bounded = (ThreadPoolExecutor) executor;
        assertTrue(bounded.getQueue() instanceof ArrayBlockingQueue);
        assertTrue(bounded.getQueue().remainingCapacity() >= 0);
        assertTrue(bounded.getMaximumPoolSize() <= 2);
    }

    @Test
    void disabledSchedulerReturnsWithoutProviderOrCoordinatorInteraction() {
        InfrastructureModuleProperties properties = properties(false, false);
        RecordingProvider provider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Collections.singletonList(provider), coordinator);

        scheduler.scanConfiguredSources();

        assertEquals(0, provider.discoveryCalls.get());
        verifyNoInteractions(coordinator);
    }

    @Test
    void e2eSchedulerReturnsWithoutProviderOrCoordinatorInteraction() {
        InfrastructureModuleProperties properties = properties(true, true);
        RecordingProvider provider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("e2e");
        InfrastructureResourceScanScheduler scheduler =
                new InfrastructureResourceScanScheduler(
                        properties,
                        new InfrastructureSourceProviderRegistry(
                                Collections.singletonList(provider)),
                        coordinator,
                        new InfrastructureCatalogRuntime(environment),
                        mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class));

        assertDoesNotThrow(scheduler::scanConfiguredSources);

        assertEquals(0, provider.discoveryCalls.get());
        verifyNoInteractions(coordinator);
    }

    @Test
    void schedulerUsesOnlyCanonicalEnvironmentsAndProductionFlags() {
        InfrastructureModuleProperties properties = properties(true, false);
        properties.setNamespaces(Arrays.asList("", "staging", "prod-from-caller-text"));
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("KAFKA"));
        RecordingProvider provider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Collections.singletonList(provider), coordinator);

        scheduler.scanConfiguredSources();

        Map<String, Integer> expectedNonProduction = expectedScopeCounts(
                Arrays.asList("dev", "qa", "uat"),
                EnumSet.allOf(InfrastructureProductType.class));
        assertEquals(InfrastructureProductType.values().length * 3,
                provider.scopes.size());
        assertEquals(expectedNonProduction, scopeCounts(provider.scopes));
        for (InfrastructureScanScope scope : provider.scopes) {
            assertNotNull(scope.getRequestedResourceTypes());
            assertFalse(scope.getRequestedResourceTypes().isEmpty());
        }

        provider.reset();
        properties.getResourceCatalog().setProductionEnabled(true);
        Set<InfrastructureProductType> productionProducts = EnumSet.of(
                InfrastructureProductType.KAFKA, InfrastructureProductType.REDIS);
        properties.getResourceCatalog().setProductionProducts(
                Arrays.asList("KAFKA", "REDIS"));
        scheduler.scanConfiguredSources();
        Map<String, Integer> expectedWithProduction =
                new LinkedHashMap<>(expectedNonProduction);
        expectedWithProduction.putAll(expectedScopeCounts(
                Collections.singletonList("prod"), productionProducts));
        assertEquals(InfrastructureProductType.values().length * 3
                + productionProducts.size(), provider.scopes.size());
        assertEquals(expectedWithProduction, scopeCounts(provider.scopes));
    }

    @Test
    void productionNacosIsSkippedBeforeDiscovery() {
        InfrastructureModuleProperties properties = properties(true, true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("REDIS"));
        RecordingProvider nacos = new RecordingProvider(InfrastructureProviderType.NACOS);
        RecordingProvider aliyun = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Arrays.asList(nacos, aliyun), coordinator);

        scheduler.scanConfiguredSources();

        assertEquals(0, nacos.scopes.stream()
                .filter(scope -> "prod".equals(scope.getEnvironment())).count());
        assertTrue(aliyun.scopes.stream()
                .anyMatch(scope -> "prod".equals(scope.getEnvironment())
                        && scope.getProductTypes().contains(InfrastructureProductType.REDIS)));
    }

    @Test
    void schedulerCarriesClosedResourceSetsThroughScopeCoordinatorAndScanner() {
        InfrastructureModuleProperties properties = properties(true, true);
        properties.getResourceCatalog().setProductionProducts(
                Arrays.asList("MYSQL", "KAFKA", "ROCKETMQ", "ELASTICSEARCH", "REDIS"));
        properties.getResourceCatalog().setProductionDeepScanProducts(
                Arrays.asList("KAFKA", "ELASTICSEARCH"));
        properties.getResourceCatalog().setAliyunRegions(Arrays.asList("cn-test-1", "cn-test-2"));
        RecordingScanner scanner = new RecordingScanner(
                EnumSet.allOf(InfrastructureProductType.class));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 4, 1_000L);
        RecordingProvider provider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        provider.returnSources = true;
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Collections.singletonList(provider), coordinator);

        scheduler.scanConfiguredSources();

        assertTrue(provider.scopes.stream().allMatch(scope -> {
            assertEquals(new LinkedHashSet<>(Arrays.asList("cn-test-1", "cn-test-2")),
                    scope.getRegionIds());
            assertThrows(UnsupportedOperationException.class,
                    () -> scope.getRequestedResourceTypes().add(InfrastructureResourceType.INSTANCE));
            return true;
        }));
        assertTrue(scanner.seenRequestedSets.stream().allMatch(set -> {
            assertThrows(UnsupportedOperationException.class,
                    () -> set.add(InfrastructureResourceType.INSTANCE));
            return !set.isEmpty();
        }));

        for (InfrastructureScanScope scope : provider.scopes) {
            InfrastructureProductType product = scope.getProductTypes().iterator().next();
            Set<InfrastructureResourceType> expected = expectedScheduledTypes(
                    product, scope.getEnvironment(), properties.getResourceCatalog());
            assertEquals(expected, scope.getRequestedResourceTypes(),
                    scope.getEnvironment() + "/" + product);
        }
    }

    @Test
    void selfHostedDiscoveryIsOfflineAndSchedulerPolicyBlocksBothListCalls() {
        InfrastructureSelfHostedRocketMqProperties selfHosted = new InfrastructureSelfHostedRocketMqProperties();
        selfHosted.setEnabled(true);
        selfHosted.setUsername("synthetic-readonly-user");
        selfHosted.setPassword("synthetic-readonly-value");
        SelfHostedRocketMqClusterRegistration registration =
                new SelfHostedRocketMqClusterRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("dev");
        registration.setRegionId("on-premise");
        registration.setInstanceId("rocket-instance-a");
        registration.setBaseUri("https://rocket.example.invalid");
        selfHosted.setClusters(Collections.singletonMap("rocket-a", registration));
        InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard =
                new InfrastructureSelfHostedRocketMqCredentialGuard(selfHosted);
        InfrastructureSelfHostedRocketMqProvider provider = new InfrastructureSelfHostedRocketMqProvider(
                selfHosted, credentialGuard, CLOCK);
        RecordingSelfHostedGateway gateway = new RecordingSelfHostedGateway();
        AliyunCloudInventoryGateway cloudGateway = mock(AliyunCloudInventoryGateway.class);
        InfrastructureResourcePolicy policy = mock(InfrastructureResourcePolicy.class);
        Set<InfrastructureResourceType> requested = Collections.unmodifiableSet(
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP));
        doThrow(new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN))
                .when(policy).requireScheduledScan(any(InfrastructureSource.class), eq(requested));
        InfrastructureRocketMqResourceScanner scanner = new InfrastructureRocketMqResourceScanner(
                cloudGateway, gateway, policy,
                mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver.class),
                mock(io.github.dengmeiluan.infra.core.RocketMqCatalogDataPlane.class),
                new InfrastructureModuleProperties());

        InfrastructureScanScope offlineScope = InfrastructureScanScope.builder()
                .environment("dev")
                .providerTypes(Collections.singleton(InfrastructureProviderType.SELF_HOSTED))
                .productTypes(Collections.singleton(InfrastructureProductType.ROCKETMQ))
                .requestedResourceTypes(requested)
                .regionIds(Collections.emptySet())
                .registrationAliases(Collections.emptySet())
                .build();
        InfrastructureSourceDiscovery offline = provider.discoverSources(offlineScope);
        assertEquals(InfrastructureScanStatus.SUCCESS, offline.getStatus());
        assertEquals(1, offline.getSources().size());
        assertEquals(0, gateway.totalCalls());
        verifyNoInteractions(cloudGateway, policy);

        InfrastructureModuleProperties properties = properties(true, false);
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                new InfrastructureResourceScannerRegistry(
                        Collections.singletonList(scanner)),
                catalog, 1, 1_000L);
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Collections.singletonList(provider), coordinator);

        scheduler.scanConfiguredSources();

        verify(policy).requireScheduledScan(any(InfrastructureSource.class), eq(requested));
        assertEquals(0, gateway.topicCalls.get());
        assertEquals(0, gateway.groupCalls.get());
        verifyNoInteractions(cloudGateway);
        ArgumentCaptor<InfrastructureScanBatch> batchCaptor =
                ArgumentCaptor.forClass(InfrastructureScanBatch.class);
        verify(catalog).reconcile(any(InfrastructureSource.class), batchCaptor.capture());
        assertEquals(InfrastructureScanStatus.FAILED,
                batchCaptor.getValue().getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                batchCaptor.getValue().getErrorCode());
    }

    @Test
    void schedulerLogsSanitizedRuntimeFailuresAndContinuesLaterWork() {
        InfrastructureModuleProperties properties = properties(true, false);
        RecordingProvider failingProvider = new RecordingProvider(InfrastructureProviderType.NACOS);
        failingProvider.failure = new IllegalStateException(
                "synthetic raw discovery endpoint password");
        RecordingProvider typeFailureProvider =
                new RecordingProvider(InfrastructureProviderType.SELF_HOSTED);
        RecordingProvider sourceProvider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        sourceProvider.onlyEnvironment = "dev";
        sourceProvider.onlyProduct = InfrastructureProductType.RDS;
        sourceProvider.returnSources = true;

        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        // 2026-11-25 并行派发：不能再用「第一次抛、第二次成功」的调用顺序桩——
        // 两个来源并发执行，顺序不稳定。改为按 sourceKey 决定：a 失败、b 成功。
        when(coordinator.scanAndReconcile(any(), any())).thenAnswer(
                new org.mockito.stubbing.Answer<InfrastructureScanBatch>() {
                    @Override
                    public InfrastructureScanBatch answer(org.mockito.invocation.InvocationOnMock inv)
                            throws Throwable {
                        InfrastructureSource source = inv.getArgument(0);
                        if (source != null && source.getSourceKey() != null
                                && source.getSourceKey().endsWith("-a")) {
                            throw new IllegalStateException(
                                    "synthetic raw coordinator endpoint password");
                        }
                        return successBatch();
                    }
                });
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Arrays.asList(typeFailureProvider, failingProvider, sourceProvider), coordinator);
        typeFailureProvider.providerTypeFailure = new IllegalStateException(
                "synthetic raw provider type endpoint password");

        List<String> messages;
        List<ILoggingEvent> events;
        try (SchedulerLogCapture logs = new SchedulerLogCapture()) {
            scheduler.scanConfiguredSources();
            messages = logs.messages();
            events = new ArrayList<>(logs.events());
        }

        int expectedScopes = InfrastructureProductType.values().length * 3;
        assertEquals(expectedScopes, failingProvider.discoveryCalls.get());
        assertEquals(expectedScopes, sourceProvider.discoveryCalls.get());
        ArgumentCaptor<InfrastructureSource> sourceCaptor =
                ArgumentCaptor.forClass(InfrastructureSource.class);
        verify(coordinator, times(2)).scanAndReconcile(sourceCaptor.capture(), any());
        // 并行派发后调用顺序不定；本用例断言的是「两个来源都被扫到」，
        // 顺序敏感会把正确实现判红（实测 a/b 反序）。
        java.util.List<String> scannedKeys = new ArrayList<>(sourceCaptor.getAllValues().stream()
                .map(InfrastructureSource::getSourceKey)
                .collect(java.util.stream.Collectors.toList()));
        java.util.Collections.sort(scannedKeys);
        assertEquals(Arrays.asList("sensitive-source-key-a", "sensitive-source-key-b"),
                scannedKeys);
        assertTrue(messages.contains("Infrastructure provider type lookup failed "
                + "environment=dev product=MYSQL status=FAILED errorCode=INTERNAL_ERROR"));
        assertTrue(messages.contains("Infrastructure source discovery failed "
                + "environment=dev provider=NACOS product=MYSQL "
                + "status=FAILED errorCode=INTERNAL_ERROR"));
        assertTrue(messages.contains("Infrastructure source scan failed "
                + "environment=dev provider=ALIYUN product=RDS "
                + "status=FAILED errorCode=INTERNAL_ERROR"));
        assertTrue(events.stream().allMatch(event -> event.getLevel() == Level.WARN));
        assertTrue(events.stream().allMatch(event -> event.getThrowableProxy() == null));
        String joined = String.join("\n", messages);
        assertFalse(joined.contains("synthetic raw"));
        assertFalse(joined.contains("sensitive-source-key"));
        assertFalse(joined.contains("registration"));
    }

    @Test
    void schedulerLogsPartialAndFailedDiscoveryAndContinuesRemainingScopes() {
        InfrastructureModuleProperties properties = properties(true, false);
        RecordingProvider provider = new RecordingProvider(InfrastructureProviderType.ALIYUN);
        provider.discoveryBehavior = scope -> {
            InfrastructureProductType product = scope.getProductTypes().iterator().next();
            if ("dev".equals(scope.getEnvironment())
                    && product == InfrastructureProductType.POSTGRESQL) {
                return InfrastructureSourceDiscovery.partial(Collections.emptyList(),
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, NOW);
            }
            if ("dev".equals(scope.getEnvironment())
                    && product == InfrastructureProductType.POLARDB_MYSQL) {
                return InfrastructureSourceDiscovery.failed(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED, NOW);
            }
            return InfrastructureSourceDiscovery.success(Collections.emptyList(), NOW);
        };
        InfrastructureResourceScanCoordinator coordinator = mock(
                InfrastructureResourceScanCoordinator.class);
        InfrastructureResourceScanScheduler scheduler = scheduler(properties,
                Collections.singletonList(provider), coordinator);

        List<String> messages;
        try (SchedulerLogCapture logs = new SchedulerLogCapture()) {
            scheduler.scanConfiguredSources();
            messages = logs.messages();
        }

        assertTrue(messages.contains("Infrastructure source discovery incomplete "
                + "environment=dev provider=ALIYUN product=POSTGRESQL "
                + "status=PARTIAL errorCode=SOURCE_PARTIAL"));
        assertTrue(messages.contains("Infrastructure source discovery incomplete "
                + "environment=dev provider=ALIYUN product=POLARDB_MYSQL "
                + "status=FAILED errorCode=SOURCE_DISABLED"));
        assertEquals(InfrastructureProductType.values().length * 3,
                provider.discoveryCalls.get());
        verifyNoInteractions(coordinator);
    }

    @Test
    void scopeRejectsUnknownEnvironmentAndEmptyOrNullRequestedSet() {
        assertScopeError(null, Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertScopeError("", Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertScopeError("staging", Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertScopeError("dev", Collections.emptySet());
        assertScopeError("dev", null);
        assertScopeError("dev", Collections.singleton(null));
        assertDoesNotThrow(() -> InfrastructureScanScope.builder()
                .environment("prod")
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                .build());
    }

    @Test
    void scopeDefensivelyCopiesEverySetInput() {
        Set<InfrastructureProviderType> providers = new LinkedHashSet<>(
                Collections.singleton(InfrastructureProviderType.SELF_HOSTED));
        Set<InfrastructureProductType> products = new LinkedHashSet<>(
                Collections.singleton(InfrastructureProductType.ROCKETMQ));
        Set<InfrastructureResourceType> requested = new LinkedHashSet<>(Arrays.asList(
                InfrastructureResourceType.INSTANCE, InfrastructureResourceType.TOPIC));
        Set<String> regions = new LinkedHashSet<>(Collections.singleton("on-premise"));
        Set<String> aliases = new LinkedHashSet<>(Collections.singleton("rocket-a"));

        InfrastructureScanScope scope = InfrastructureScanScope.builder()
                .environment("dev")
                .providerTypes(providers)
                .productTypes(products)
                .requestedResourceTypes(requested)
                .regionIds(regions)
                .registrationAliases(aliases)
                .build();

        providers.clear();
        providers.add(InfrastructureProviderType.ALIYUN);
        products.clear();
        products.add(InfrastructureProductType.REDIS);
        requested.clear();
        requested.add(InfrastructureResourceType.DATABASE);
        regions.clear();
        regions.add("cn-mutated");
        aliases.clear();
        aliases.add("mutated");

        assertEquals(Collections.singleton(InfrastructureProviderType.SELF_HOSTED),
                scope.getProviderTypes());
        assertEquals(Collections.singleton(InfrastructureProductType.ROCKETMQ),
                scope.getProductTypes());
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.INSTANCE, InfrastructureResourceType.TOPIC)),
                scope.getRequestedResourceTypes());
        assertEquals(Collections.singleton("on-premise"), scope.getRegionIds());
        assertEquals(Collections.singleton("rocket-a"), scope.getRegistrationAliases());
    }

    private void assertScopeError(String environment,
                                  Set<InfrastructureResourceType> requested) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, () -> InfrastructureScanScope.builder()
                        .environment(environment)
                        .requestedResourceTypes(requested)
                        .build());
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                exception.getErrorCode());
    }

    private InfrastructureResourceScanScheduler scheduler(
            InfrastructureModuleProperties properties,
            List<InfrastructureSourceProvider> providers,
            InfrastructureResourceScanCoordinator coordinator) {
        return new InfrastructureResourceScanScheduler(properties,
                new InfrastructureSourceProviderRegistry(providers), coordinator,
                new InfrastructureCatalogRuntime(new MockEnvironment()),
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class));
    }

    private InfrastructureModuleProperties properties(boolean enabled, boolean productionEnabled) {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.ResourceCatalog catalog = new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setEnabled(enabled);
        catalog.setProductionEnabled(productionEnabled);
        catalog.setProductionProducts(Arrays.asList("RDS", "POLARDB"));
        properties.setResourceCatalog(catalog);
        return properties;
    }

    private InfrastructureResourceScanCoordinator coordinator(
            RecordingScanner scanner,
            InfrastructureResourceCatalogService catalog,
            int workers,
            long timeoutMillis) {
        return coordinator(new InfrastructureResourceScannerRegistry(
                Collections.singletonList(scanner)), catalog, workers, timeoutMillis);
    }

    private InfrastructureResourceScanCoordinator coordinator(
            InfrastructureResourceScannerRegistry registry,
            InfrastructureResourceCatalogService catalog,
            int workers,
            long timeoutMillis) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(workers), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(registry, catalog, executor,
                        CLOCK, timeoutMillis);
        coordinators.add(coordinator);
        return coordinator;
    }

    private void assertTerminalReconciled(
            InfrastructureScanBatch scannerResult,
            InfrastructureScanStatus expectedStatus,
            InfrastructureCatalogErrorCode expectedErrorCode) {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (source, requested) -> scannerResult;
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(
                scanner, catalog, 1, 1_000L);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS,
                "terminal-" + expectedStatus.name() + "-" + expectedErrorCode.name());

        InfrastructureScanBatch result = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(expectedStatus, result.getStatus());
        assertEquals(expectedErrorCode, result.getErrorCode());
        if (scannerResult != null) {
            assertSame(scannerResult, result);
        }
        verify(catalog).reconcile(source, result);
    }

    // ============ Task 11：连接→资源关联计数的重算挂点 ============

    /**
     * <b>计数重算必须挂在 reconcile <u>返回之后</u>，不能挂进它内部。</b>
     *
     * <p>{@code InfrastructureResourceCatalogServiceImpl.reconcile} 是
     * {@code @Transactional}；把重算挂进去，一次计数失败就会连坐回滚整批资源落库，
     * 把「抽屉少一个数字」放大成「这次扫描白扫」。Task 6 在 facet 上踩过这个坑
     * （一条坏 record_json 回滚整次快照发布），Task 8b 在统一搜索文档上做过同款判断。</p>
     *
     * <p>顺序由 {@code InOrder} 锁住：一旦有人把调用挪进 reconcile 内部或挪到它之前，
     * 这条会红。挂点在协调器（事务之外）而不是服务实现内部，是这个契约的载体。</p>
     */
    @Test
    void resourceCountIsRefreshedAfterReconcileReturnsNotInsideItsTransaction() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> successBatch();
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        InfraConnectionResourceCountMaintainer counts =
                mock(InfraConnectionResourceCountMaintainer.class);
        InfrastructureResourceScanCoordinator coordinator =
                countAwareCoordinator(scanner, catalog, counts);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "count-hook");

        InfrastructureScanBatch batch = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        org.mockito.InOrder ordered = org.mockito.Mockito.inOrder(catalog, counts);
        ordered.verify(catalog).reconcile(source, batch);
        ordered.verify(counts).refreshQuietly(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList("count-hook"));
    }

    /**
     * 计数维护方即使抛异常，扫描也必须照常返回。
     *
     * <p>维护方自身的契约是「永不上抛」（{@code refreshQuietly}），但协调器不该
     * 依赖别人守约——这条断言让「有人把 Quietly 改成会抛的版本」立刻可见，
     * 而不是等到线上某次扫描整个失败。</p>
     */
    @Test
    void aThrowingCountMaintainerStillLetsTheScanSucceed() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> successBatch();
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        InfraConnectionResourceCountMaintainer counts =
                mock(InfraConnectionResourceCountMaintainer.class);
        doThrow(new IllegalStateException("count blew up"))
                .when(counts).refreshQuietly(any(), any());
        InfrastructureResourceScanCoordinator coordinator =
                countAwareCoordinator(scanner, catalog, counts);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "count-throws");

        InfrastructureScanBatch batch = assertDoesNotThrow(() -> coordinator.scanAndReconcile(
                source, Collections.singleton(InfrastructureResourceType.INSTANCE)));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        verify(catalog).reconcile(source, batch);
    }

    @Test
    void successBatchReuseHonorsTtlThenRescansAfterExpiry() {
        // 2026-09-18 修正批次复用缓存：TTL 内复用（省连接+探针，GC 治理意图保留），
        // 过期必须重扫——原实现 TTL 判定为死代码，批次被永久复用直到重启。
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> successBatch();
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = reuseAwareCoordinator(
                scanner, catalog, clock, 1800L);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "reuse-ttl");

        coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(1, scanner.scanCalls.get(), "TTL 内必须复用缓存批次，不重扫");

        clock.advanceSeconds(1801);
        coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(2, scanner.scanCalls.get(), "TTL 过期必须重扫，不得永久复用陈旧批次");
    }

    @Test
    void failedPartialBatchIsNeverCachedSoNextRoundRetries() {
        // 2026-09-18 修正批次复用缓存：仅 SUCCESS 入缓存（与字段注释一致）——
        // 失败批次（如仅 INSTANCE 行的 PARTIAL=连不上）一旦入缓存，坏源直到重启
        // 都不再重试；重试节奏由 T14 退避在调度器侧压制，协调器必须放行下一轮扫描。
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        java.util.concurrent.atomic.AtomicInteger round = new java.util.concurrent.atomic.AtomicInteger();
        scanner.scanBehavior = (src, requested) -> round.incrementAndGet() == 1
                ? InfrastructureScanBatch.partial(
                        Collections.singletonList(ScannedInfrastructureResource.builder()
                                .resourceType(InfrastructureResourceType.INSTANCE)
                                .resourceName("instance").parentPath("")
                                .safeAttributes(Collections.emptyMap()).build()),
                        InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, NOW, 0L)
                : successBatch();
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = reuseAwareCoordinator(
                scanner, catalog, new MutableClock(NOW), 1800L);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "reuse-failed-batch");

        InfrastructureScanBatch first = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(InfrastructureScanStatus.PARTIAL, first.getStatus());
        InfrastructureScanBatch second = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(2, scanner.scanCalls.get(), "失败批次不得入缓存，下一轮必须真实重扫");
        assertEquals(InfrastructureScanStatus.SUCCESS, second.getStatus());
    }

    /**
     * 2.0.174：目录摘要未变 → 跳过整批 reconcile，只轻量推进 scan_state；
     * 第二次扫描不得再写 catalog（isolation：TTL=0 强制重扫，排除批次复用）。
     */
    @Test
    void unchangedCatalogSkipsReconcileAndTouchesScanState() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        final InfrastructureScanBatch batch = InfrastructureScanBatch.success(
                Collections.singletonList(ScannedInfrastructureResource.builder()
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("redis-cluster-1")
                        .parentPath("")
                        .safeAttributes(Collections.singletonMap("engine", "InnoDB"))
                        .build()),
                NOW, 12L);
        scanner.scanBehavior = (src, requested) -> batch;
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper =
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class);
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L, null, null, 0L);
        coordinator.setScanStateMapper(scanStateMapper);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "digest-skip");
        try {
            assertEquals(InfrastructureScanStatus.SUCCESS,
                    coordinator.scanAndReconcile(source,
                            Collections.singleton(InfrastructureResourceType.INSTANCE)).getStatus());
            assertEquals(InfrastructureScanStatus.SUCCESS,
                    coordinator.scanAndReconcile(source,
                            Collections.singleton(InfrastructureResourceType.INSTANCE)).getStatus());
        } finally {
            coordinator.shutdown();
        }
        verify(catalog, times(1)).reconcile(eq(source), any());
        // 第一轮走真实 reconcile（mock，不写状态）；第二轮摘要相同 → 只轻量 upsert 一次。
        verify(scanStateMapper, times(1)).upsert(any());
    }

    /**
     * 2.0.180：摘要持久化——重启后首轮（内存摘要为空）从 scan_state 回填，
     * 相同即跳过整批重写。否则每次重启都要把 4 万表库整批 upsert 一遍。
     */
    @Test
    void persistedDigestSkipsRewriteAfterRestart() {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("redis-cluster-1")
                .parentPath("")
                .safeAttributes(Collections.singletonMap("engine", "InnoDB"))
                .build();
        InfrastructureScanBatch batch = InfrastructureScanBatch.success(
                Collections.singletonList(resource), NOW, 12L);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batch;
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper =
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class);
        io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState state =
                new io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState();
        state.setReconcileDigest(InfrastructureResourceScanCoordinator.digestOf(
                Collections.singletonList(resource)));
        when(scanStateMapper.selectBySourceKeys(any(), any()))
                .thenReturn(Collections.singletonList(state));
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L,
                java.util.concurrent.TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L, null, null, 0L);
        coordinator.setScanStateMapper(scanStateMapper);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "restart-digest");
        try {
            assertEquals(InfrastructureScanStatus.SUCCESS,
                    coordinator.scanAndReconcile(source,
                            Collections.singleton(InfrastructureResourceType.INSTANCE)).getStatus());
        } finally {
            coordinator.shutdown();
        }
        verify(catalog, never()).reconcile(any(), any());
        verify(scanStateMapper).upsert(any());
    }

    /**
     * 2026-11-30 生产缺口：扫描规则修正后资源集合不变 → 摘要相同 → SKIPPED_UNCHANGED
     * → 旧脏行永不标记失活（点刷新等于什么都没发生）。手动刷新必须强制 reconcile。
     */
    @Test
    void manualRefreshForcesReconcileEvenWhenDigestUnchanged() {
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("redis-cluster-1")
                .parentPath("")
                .safeAttributes(Collections.singletonMap("engine", "InnoDB"))
                .build();
        InfrastructureScanBatch batch = InfrastructureScanBatch.success(
                Collections.singletonList(resource), NOW, 12L);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batch;
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper scanStateMapper =
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper.class);
        java.util.Map<String, String> digests = new java.util.HashMap<String, String>();
        digests.put("digest", InfrastructureResourceScanCoordinator.digestOf(
                Collections.singletonList(resource)));
        when(scanStateMapper.selectBySourceKeys(any(), any())).thenAnswer(invocation -> {
            io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState state =
                    new io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState();
            state.setReconcileDigest(digests.get("digest"));
            return Collections.singletonList(state);
        });
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L,
                java.util.concurrent.TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 1_000L, null, null, 0L);
        coordinator.setScanStateMapper(scanStateMapper);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "manual-refresh-digest");
        try {
            coordinator.markManualRefresh(source);
            assertEquals(InfrastructureScanStatus.SUCCESS,
                    coordinator.scanAndReconcile(source,
                            Collections.singleton(InfrastructureResourceType.INSTANCE)).getStatus());
        } finally {
            coordinator.shutdown();
        }
        verify(catalog, times(1)).reconcile(eq(source), any());
    }

    /**
     * 2026-12-07 生产 OOM：过期批次只在「同源再扫」时惰性移除，轮转扫描下过期大批次
     * 长期滞留（full GC 后仍 18,877 个资源 ≈400MB）。写入别的来源时必须顺手清掉过期条目。
     */
    @Test
    void expiredReuseEntriesArePurgedWhenAnotherSourceIsCached() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batchOf(src.getSourceKey(), 5);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = budgetedCoordinator(
                scanner, mock(InfrastructureResourceCatalogService.class), clock, 1800L, 0, 0);
        InfrastructureSource stale = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "purge-stale");
        InfrastructureSource fresh = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "purge-fresh");

        coordinator.scanAndReconcile(stale, Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertTrue(coordinator.hasBatchReuseEntry(stale));

        clock.advanceSeconds(1801);
        coordinator.scanAndReconcile(fresh, Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertFalse(coordinator.hasBatchReuseEntry(stale), "过期条目不得等同源再扫才移除");
        assertTrue(coordinator.hasBatchReuseEntry(fresh));
        assertEquals(1, coordinator.batchReuseCacheSize());
        assertEquals(5L, coordinator.batchReuseCachedResourceCount());
    }

    /** 2026-12-07：没有任何写入（本轮批次失败不入缓存）时，扫描入口的节流清理也要放掉过期条目。 */
    @Test
    void expiredReuseEntriesArePurgedByScanEntrySweepEvenWithoutAnyPut() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> src.getSourceKey().startsWith("sweep-fail")
                ? InfrastructureScanBatch.failed(InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, NOW)
                : batchOf(src.getSourceKey(), 3);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = budgetedCoordinator(
                scanner, mock(InfrastructureResourceCatalogService.class), clock, 1800L, 0, 0);
        InfrastructureSource cachedSource = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "sweep-cached");
        InfrastructureSource failing = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "sweep-fail");

        coordinator.scanAndReconcile(cachedSource, Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(1, coordinator.batchReuseCacheSize());

        clock.advanceSeconds(1801);
        InfrastructureScanBatch failed = coordinator.scanAndReconcile(
                failing, Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(InfrastructureScanStatus.FAILED, failed.getStatus());
        assertEquals(0, coordinator.batchReuseCacheSize(), "扫描入口节流清理必须移除过期批次");
        assertEquals(0L, coordinator.batchReuseCachedResourceCount());
    }

    /** 2026-12-07：资源总量预算——超出按 cachedAt 从旧到新淘汰，任何时刻都不超预算。 */
    @Test
    void totalResourceBudgetEvictsOldestFirstAndNeverExceedsBudget() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batchOf(src.getSourceKey(),
                "budget-huge".equals(src.getSourceKey()) ? 11 : 4);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = budgetedCoordinator(
                scanner, mock(InfrastructureResourceCatalogService.class), clock, 1800L, 2000, 10);
        List<InfrastructureSource> sources = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            sources.add(source(InfrastructureProviderType.ALIYUN,
                    InfrastructureProductType.REDIS, "budget-" + i));
        }

        for (InfrastructureSource each : sources) {
            coordinator.scanAndReconcile(each, Collections.singleton(InfrastructureResourceType.INSTANCE));
            assertTrue(coordinator.batchReuseCachedResourceCount() <= 10L,
                    "缓存资源总数任何时刻都不得超过预算");
            clock.advanceSeconds(10);
        }

        // 4+4 已到 8，再来 4 就超 10：每次淘汰最旧的一条，最终只剩最新两条。
        assertFalse(coordinator.hasBatchReuseEntry(sources.get(0)));
        assertFalse(coordinator.hasBatchReuseEntry(sources.get(1)));
        assertFalse(coordinator.hasBatchReuseEntry(sources.get(2)));
        assertTrue(coordinator.hasBatchReuseEntry(sources.get(3)));
        assertTrue(coordinator.hasBatchReuseEntry(sources.get(4)));
        assertEquals(8L, coordinator.batchReuseCachedResourceCount());

        // 单批就超过总预算：不缓存，也不为它挤掉别的来源。
        InfrastructureSource huge = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "budget-huge");
        coordinator.scanAndReconcile(huge, Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertFalse(coordinator.hasBatchReuseEntry(huge));
        assertTrue(coordinator.hasBatchReuseEntry(sources.get(3)));
        assertTrue(coordinator.hasBatchReuseEntry(sources.get(4)));
        assertEquals(8L, coordinator.batchReuseCachedResourceCount());

        // 留下来的条目照常命中复用，不重扫。
        int callsBefore = scanner.scanCalls.get();
        coordinator.scanAndReconcile(sources.get(4), Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(callsBefore, scanner.scanCalls.get());
    }

    /** 2026-12-07：条目数满 256 时改为淘汰最旧一条，不再整体 clear（clear 会让所有源同时退回全量）。 */
    @Test
    void entryCapEvictsOldestInsteadOfClearingEverything() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batchOf(src.getSourceKey(), 1);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = budgetedCoordinator(
                scanner, mock(InfrastructureResourceCatalogService.class), clock, 1800L, 0, 0);
        InfrastructureSource first = null;
        InfrastructureSource last = null;
        for (int i = 0; i < 257; i++) {
            last = source(InfrastructureProviderType.ALIYUN,
                    InfrastructureProductType.REDIS, "cap-" + i);
            if (first == null) {
                first = last;
            }
            coordinator.scanAndReconcile(last, Collections.singleton(InfrastructureResourceType.INSTANCE));
            clock.advanceSeconds(1);
        }

        assertEquals(256, coordinator.batchReuseCacheSize());
        assertFalse(coordinator.hasBatchReuseEntry(first));
        assertTrue(coordinator.hasBatchReuseEntry(last));
    }

    /** 2026-12-07：开启总量预算后，TTL 内同源复用命中行为不变（返回同一批次、不重扫）。 */
    @Test
    void reuseHitStillReturnsCachedBatchWithTotalBudgetEnabled() {
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> batchOf(src.getSourceKey(), 3);
        MutableClock clock = new MutableClock(NOW);
        InfrastructureResourceScanCoordinator coordinator = budgetedCoordinator(
                scanner, mock(InfrastructureResourceCatalogService.class), clock, 1800L, 2000, 10_000);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "budget-hit");

        InfrastructureScanBatch first = coordinator.scanAndReconcile(
                source, Collections.singleton(InfrastructureResourceType.INSTANCE));
        clock.advanceSeconds(600);
        InfrastructureScanBatch second = coordinator.scanAndReconcile(
                source, Collections.singleton(InfrastructureResourceType.INSTANCE));

        assertEquals(1, scanner.scanCalls.get(), "TTL 内必须复用缓存批次");
        assertSame(first, second);
        clock.advanceSeconds(1201);
        coordinator.scanAndReconcile(source, Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(2, scanner.scanCalls.get(), "TTL 过期必须重扫");
    }

    private static InfrastructureScanBatch batchOf(String prefix, int count) {
        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            resources.add(ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName(prefix + "-r" + i)
                    .parentPath("")
                    .safeAttributes(Collections.singletonMap("engine", "redis"))
                    .build());
        }
        return InfrastructureScanBatch.success(resources, NOW, 1L);
    }

    private InfrastructureResourceScanCoordinator budgetedCoordinator(
            RecordingScanner scanner,
            InfrastructureResourceCatalogService catalog,
            Clock clock,
            long batchReuseTtlSeconds,
            int maxResourcesPerBatch,
            int maxTotalResources) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        callers.add(executor);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, clock, 5_000L, null, null,
                        batchReuseTtlSeconds, 2, maxResourcesPerBatch, maxTotalResources);
        coordinators.add(coordinator);
        return coordinator;
    }

    /** 可推进的测试时钟：驱动复用缓存 TTL 过期。 */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advanceSeconds(long seconds) {
            now = now.plusSeconds(seconds);
        }

        @Override
        public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private InfrastructureResourceScanCoordinator reuseAwareCoordinator(
            RecordingScanner scanner,
            InfrastructureResourceCatalogService catalog,
            Clock clock,
            long batchReuseTtlSeconds) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        callers.add(executor);
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, clock, 5_000L,
                        new InfrastructureCatalogRuntime(new MockEnvironment()),
                        mock(InfraConnectionResourceCountMaintainer.class),
                        batchReuseTtlSeconds);
        coordinators.add(coordinator);
        return coordinator;
    }

    /**
     * 源正忙（SOURCE_BUSY）时不重算：那条路径只写扫描状态，
     * {@code infra_resource_catalog} 一行没动，重算是纯浪费的一次全表聚合。
     */
    @Test
    void aBusySourceSkipsTheCountRefreshBecauseNoCatalogRowChanged() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.REDIS));
        scanner.scanBehavior = (src, requested) -> {
            entered.countDown();
            awaitIgnoringInterrupt(release);
            return successBatch();
        };
        InfrastructureResourceCatalogService catalog =
                mock(InfrastructureResourceCatalogService.class);
        InfraConnectionResourceCountMaintainer counts =
                mock(InfraConnectionResourceCountMaintainer.class);
        InfrastructureResourceScanCoordinator coordinator =
                countAwareCoordinator(scanner, catalog, counts);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.REDIS, "count-busy");
        Set<InfrastructureResourceType> requested =
                Collections.singleton(InfrastructureResourceType.INSTANCE);

        ThreadPoolExecutor caller = callerPool(1);
        Future<InfrastructureScanBatch> first = caller.submit(
                () -> coordinator.scanAndReconcile(source, requested));
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        InfrastructureScanBatch busy = coordinator.scanAndReconcile(source, requested);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_BUSY, busy.getErrorCode());
        verify(counts, never()).refreshQuietly(any(), any());

        release.countDown();
        first.get(5, TimeUnit.SECONDS);
    }

    private InfrastructureResourceScanCoordinator countAwareCoordinator(
            RecordingScanner scanner,
            InfrastructureResourceCatalogService catalog,
            InfraConnectionResourceCountMaintainer counts) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                2, 2, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(2), new ThreadPoolExecutor.AbortPolicy());
        InfrastructureResourceScanCoordinator coordinator =
                new InfrastructureResourceScanCoordinator(
                        new InfrastructureResourceScannerRegistry(
                                Collections.singletonList(scanner)),
                        catalog, executor, CLOCK, 5_000L,
                        new InfrastructureCatalogRuntime(new MockEnvironment()), counts);
        coordinators.add(coordinator);
        return coordinator;
    }

    private ThreadPoolExecutor callerPool(int workers) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(workers), new ThreadPoolExecutor.AbortPolicy());
        callers.add(executor);
        return executor;
    }

    private static ThreadPoolExecutor completionExecutor(CountDownLatch finished) {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            protected void afterExecute(Runnable runnable, Throwable throwable) {
                finished.countDown();
                super.afterExecute(runnable, throwable);
            }
        };
    }

    private static InfrastructureScanBatch successBatch() {
        return InfrastructureScanBatch.success(Collections.emptyList(), NOW, 0L);
    }

    private static InfrastructureVerificationResult foundResult(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        return InfrastructureVerificationResult.builder()
                .status(InfrastructureVerificationStatus.FOUND)
                .sourceKey(source.getSourceKey())
                .resourceKey(target.getResourceKey())
                .attemptedAt(NOW)
                .durationMillis(0L)
                .build();
    }

    private static Set<InfrastructureProductType> databaseProducts() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
                InfrastructureProductType.MYSQL,
                InfrastructureProductType.POSTGRESQL,
                InfrastructureProductType.POLARDB_MYSQL,
                InfrastructureProductType.POLARDB_POSTGRESQL,
                InfrastructureProductType.RDS,
                InfrastructureProductType.POLARDB)));
    }

    private static boolean exactInstanceRouteSupported(
            InfrastructureProviderType provider, InfrastructureProductType product) {
        if (provider == InfrastructureProviderType.ALIYUN) {
            return product == InfrastructureProductType.RDS
                    || product == InfrastructureProductType.POLARDB
                    || product == InfrastructureProductType.KAFKA
                    || product == InfrastructureProductType.ROCKETMQ
                    || product == InfrastructureProductType.ELASTICSEARCH
                    || product == InfrastructureProductType.REDIS;
        }
        return provider == InfrastructureProviderType.NACOS
                && (product == InfrastructureProductType.MYSQL
                || product == InfrastructureProductType.POSTGRESQL
                || product == InfrastructureProductType.POLARDB_MYSQL
                || product == InfrastructureProductType.POLARDB_POSTGRESQL);
    }

    private static Map<String, Integer> expectedScopeCounts(
            List<String> environments,
            Set<InfrastructureProductType> products) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String environment : environments) {
            for (InfrastructureProductType product : products) {
                result.put(environment + "/" + product.name(), 1);
            }
        }
        return result;
    }

    private static Map<String, Integer> scopeCounts(List<InfrastructureScanScope> scopes) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (InfrastructureScanScope scope : scopes) {
            assertEquals(1, scope.getProductTypes().size());
            InfrastructureProductType product = scope.getProductTypes().iterator().next();
            String key = scope.getEnvironment() + "/" + product.name();
            result.put(key, result.containsKey(key) ? result.get(key) + 1 : 1);
        }
        return result;
    }

    private static Set<InfrastructureResourceType> expectedScheduledTypes(
            InfrastructureProductType product,
            String environment,
            InfrastructureModuleProperties.ResourceCatalog properties) {
        Set<InfrastructureResourceType> result = EnumSet.of(InfrastructureResourceType.INSTANCE);
        boolean deep = !"prod".equals(environment)
                || properties.getProductionDeepScanProducts().contains(product.name());
        if (deep && product.isDatabase()) {
            result.addAll(Arrays.asList(InfrastructureResourceType.DATABASE,
                    InfrastructureResourceType.SCHEMA, InfrastructureResourceType.TABLE));
        } else if (deep && (product == InfrastructureProductType.KAFKA
                || product == InfrastructureProductType.ROCKETMQ)) {
            result.addAll(Arrays.asList(InfrastructureResourceType.TOPIC,
                    InfrastructureResourceType.CONSUMER_GROUP));
        } else if (deep && product == InfrastructureProductType.ELASTICSEARCH) {
            result.addAll(Arrays.asList(InfrastructureResourceType.INDEX,
                    InfrastructureResourceType.ALIAS, InfrastructureResourceType.DATA_STREAM));
        } else if (deep && product == InfrastructureProductType.RABBITMQ) {
            result.addAll(Arrays.asList(InfrastructureResourceType.QUEUE,
                    InfrastructureResourceType.EXCHANGE));
        } else if (deep && product == InfrastructureProductType.MILVUS) {
            result.add(InfrastructureResourceType.COLLECTION);
        }
        return Collections.unmodifiableSet(result);
    }

    private static InfrastructureSource source(
            InfrastructureProviderType provider,
            InfrastructureProductType product,
            String key) {
        return InfrastructureSource.builder()
                .sourceKey(key)
                .providerType(provider)
                .environment("dev")
                .regionId("cn-test")
                .productType(product)
                .registrationAlias("registration")
                .instanceId("instance")
                .instanceName("instance")
                .clusterAlias("cluster")
                .namespaceId("namespace")
                .namespaceName("namespace")
                .group("public")
                .dataId("data")
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureProductType product,
            InfrastructureResourceType resourceType,
            String name) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey(null)
                .productType(product)
                .resourceType(resourceType)
                .resourceName(name)
                .build();
    }

    private static void awaitIgnoringInterrupt(CountDownLatch latch) {
        boolean released = false;
        while (!released) {
            try {
                released = latch.await(10, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                // Keep the scanner in flight until the test explicitly releases it.
            }
        }
    }

    @Test
    void coordinatorDropsRequestedTypesOutsideScannerDeclaredCapability() {
        // 缺陷 G 实锤：scheduler 与刷新默认值对全部数据库产品无差别请求 SCHEMA，而 MySQL 系
        // scanner 的类型集不含 SCHEMA——validateRequested 抛 INVALID_REQUEST，scan() 上半段
        // 无 catch，异常直穿协调器，产线 MySQL 系 TABLE 整体零收录。修法：scanner 声明能力集，
        // 协调器在收口处求交集后再调用 scan()。
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));
        scanner.supportedTypes = EnumSet.of(InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE);
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(scanner, catalog, 1, 10_000L);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "capability-intersect");

        InfrastructureScanBatch batch = coordinator.scanAndReconcile(source, EnumSet.of(
                InfrastructureResourceType.INSTANCE, InfrastructureResourceType.DATABASE,
                InfrastructureResourceType.SCHEMA, InfrastructureResourceType.TABLE));

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(1, scanner.scanCalls.get());
        assertEquals(EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE),
                scanner.seenRequestedSets.get(0));
    }

    @Test
    void coordinatorFailsInvalidRequestWhenCapabilityIntersectionIsEmpty() {
        // 交集为空 = 真正的非法请求（只问 MySQL 要 SCHEMA）：快速失败且不调用 scanner。
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.MYSQL));
        scanner.supportedTypes = Collections.singleton(InfrastructureResourceType.INSTANCE);
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(scanner, catalog, 1, 10_000L);
        InfrastructureSource source = source(InfrastructureProviderType.NACOS,
                InfrastructureProductType.MYSQL, "capability-empty");

        InfrastructureScanBatch batch = coordinator.scanAndReconcile(source,
                Collections.singleton(InfrastructureResourceType.SCHEMA));

        assertEquals(InfrastructureScanStatus.FAILED, batch.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.INVALID_REQUEST, batch.getErrorCode());
        assertEquals(0, scanner.scanCalls.get());
    }

    @Test
    void coordinatorPassesRequestedSetThroughWhenScannerDeclaresNoCapability() {
        // 未声明能力集的 scanner（ES/Kafka 等）保持原契约：请求原样透传，scan() 自校验兜底。
        RecordingScanner scanner = new RecordingScanner(
                Collections.singleton(InfrastructureProductType.ELASTICSEARCH));
        InfrastructureResourceCatalogService catalog = mock(InfrastructureResourceCatalogService.class);
        InfrastructureResourceScanCoordinator coordinator = coordinator(scanner, catalog, 1, 10_000L);
        InfrastructureSource source = source(InfrastructureProviderType.ALIYUN,
                InfrastructureProductType.ELASTICSEARCH, "capability-passthrough");
        Set<InfrastructureResourceType> requested = EnumSet.of(
                InfrastructureResourceType.INSTANCE, InfrastructureResourceType.INDEX);

        InfrastructureScanBatch batch = coordinator.scanAndReconcile(source, requested);

        assertEquals(InfrastructureScanStatus.SUCCESS, batch.getStatus());
        assertEquals(1, scanner.scanCalls.get());
        assertEquals(requested, scanner.seenRequestedSets.get(0));
    }

    private interface ScanBehavior {
        InfrastructureScanBatch scan(InfrastructureSource source,
                                     Set<InfrastructureResourceType> requested);
    }

    private interface VerifyBehavior {
        InfrastructureVerificationResult verify(InfrastructureSource source,
                                                 InfrastructureVerificationTarget target,
                                                 InfrastructureVerifyScope scope);
    }

    private interface DiscoveryBehavior {
        InfrastructureSourceDiscovery discover(InfrastructureScanScope scope);
    }

    private static final class RecordingScanner implements InfrastructureResourceScanner {
        private final Set<InfrastructureProductType> products;
        private final AtomicInteger scanCalls = new AtomicInteger();
        private final AtomicInteger verifyCalls = new AtomicInteger();
        private final List<Set<InfrastructureResourceType>> seenRequestedSets = new ArrayList<>();
        private volatile ScanBehavior scanBehavior;
        private volatile VerifyBehavior verifyBehavior;
        private volatile Set<InfrastructureResourceType> supportedTypes;
        private volatile InfrastructureSource lastVerifySource;
        private volatile InfrastructureVerificationTarget lastVerifyTarget;
        private volatile InfrastructureVerifyScope lastVerifyScope;

        private RecordingScanner(Set<InfrastructureProductType> products) {
            this.products = products;
        }

        @Override
        public Set<InfrastructureProductType> productTypes() {
            return products;
        }

        @Override
        public Set<InfrastructureResourceType> supportedResourceTypes(
                InfrastructureProductType productType) {
            return supportedTypes;
        }

        @Override
        public InfrastructureScanBatch scan(
                InfrastructureSource source,
                Set<InfrastructureResourceType> requestedResourceTypes) {
            scanCalls.incrementAndGet();
            synchronized (seenRequestedSets) {
                seenRequestedSets.add(requestedResourceTypes);
            }
            if (scanBehavior != null) {
                return scanBehavior.scan(source, requestedResourceTypes);
            }
            return successBatch();
        }

        @Override
        public InfrastructureVerificationResult verify(
                InfrastructureSource source,
                InfrastructureVerificationTarget target,
                InfrastructureVerifyScope scope) {
            verifyCalls.incrementAndGet();
            lastVerifySource = source;
            lastVerifyTarget = target;
            lastVerifyScope = scope;
            if (verifyBehavior != null) {
                return verifyBehavior.verify(source, target, scope);
            }
            return foundResult(source, target);
        }
    }

    private static final class RecordingProvider implements InfrastructureSourceProvider {
        private final InfrastructureProviderType providerType;
        private final AtomicInteger discoveryCalls = new AtomicInteger();
        private final List<InfrastructureScanScope> scopes = new ArrayList<>();
        private volatile RuntimeException providerTypeFailure;
        private volatile RuntimeException failure;
        private volatile DiscoveryBehavior discoveryBehavior;
        private volatile boolean returnSources;
        private volatile String onlyEnvironment;
        private volatile InfrastructureProductType onlyProduct;

        private RecordingProvider(InfrastructureProviderType providerType) {
            this.providerType = providerType;
        }

        @Override
        public InfrastructureProviderType providerType() {
            if (providerTypeFailure != null) {
                throw providerTypeFailure;
            }
            return providerType;
        }

        @Override
        public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
            discoveryCalls.incrementAndGet();
            synchronized (scopes) {
                scopes.add(scope);
            }
            if (discoveryBehavior != null) {
                return discoveryBehavior.discover(scope);
            }
            if (failure != null) {
                throw failure;
            }
            if (!returnSources || onlyEnvironment != null
                    && !onlyEnvironment.equals(scope.getEnvironment())
                    || onlyProduct != null && !scope.getProductTypes().contains(onlyProduct)) {
                return InfrastructureSourceDiscovery.success(Collections.emptyList(), NOW);
            }
            InfrastructureProductType product = scope.getProductTypes().iterator().next();
            if (product == InfrastructureProductType.RDS && "dev".equals(scope.getEnvironment())) {
                List<InfrastructureSource> sources = Arrays.asList(
                        source(providerType, product, "sensitive-source-key-a"),
                        source(providerType, product, "sensitive-source-key-b"));
                return InfrastructureSourceDiscovery.success(sources, NOW);
            }
            InfrastructureSource discovered = source(providerType, product,
                    scope.getEnvironment() + "-" + product.name());
            discovered = copyWithEnvironment(discovered, scope.getEnvironment());
            return InfrastructureSourceDiscovery.success(
                    Collections.singletonList(discovered), NOW);
        }

        private void reset() {
            synchronized (scopes) {
                scopes.clear();
            }
            discoveryCalls.set(0);
        }
    }

    private static final class SchedulerLogCapture implements AutoCloseable {
        private final Logger logger = (Logger) LoggerFactory.getLogger(
                InfrastructureResourceScanScheduler.class);
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        private SchedulerLogCapture() {
            appender.start();
            logger.addAppender(appender);
            // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
            // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
            __prevLevel = logger.getLevel();
            logger.setLevel(ch.qos.logback.classic.Level.TRACE);
            // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
        }

        private List<ILoggingEvent> events() {
            return appender.list;
        }

        private List<String> messages() {
            return appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(java.util.stream.Collectors.toList());
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
            logger.setLevel(__prevLevel);
            appender.stop();
        }
    }

    private static final class RecordingSelfHostedGateway
            implements SelfHostedRocketMqGateway {
        private final AtomicInteger topicCalls = new AtomicInteger();
        private final AtomicInteger groupCalls = new AtomicInteger();

        @Override
        public List<String> listTopics(String clusterAlias) {
            topicCalls.incrementAndGet();
            return Collections.emptyList();
        }

        @Override
        public List<String> listConsumerGroups(String clusterAlias) {
            groupCalls.incrementAndGet();
            return Collections.emptyList();
        }

        private int totalCalls() {
            return topicCalls.get() + groupCalls.get();
        }
    }

    private static final class FirstCallTimeoutExecutor extends ThreadPoolExecutor {
        private final CountDownLatch firstTaskEntered;
        private final CountDownLatch firstTaskFinished;
        private final AtomicBoolean firstSubmission = new AtomicBoolean(true);

        private FirstCallTimeoutExecutor(
                CountDownLatch firstTaskEntered,
                CountDownLatch firstTaskFinished) {
            super(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
            this.firstTaskEntered = firstTaskEntered;
            this.firstTaskFinished = firstTaskFinished;
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            Future<T> delegate = super.submit(task);
            return firstSubmission.compareAndSet(true, false)
                    ? new TimeoutAfterEntryFuture<>(delegate, firstTaskEntered)
                    : delegate;
        }

        @Override
        protected void afterExecute(Runnable runnable, Throwable throwable) {
            firstTaskFinished.countDown();
            super.afterExecute(runnable, throwable);
        }
    }

    private static final class TimeoutAfterEntryFuture<T> implements Future<T> {
        private final Future<T> delegate;
        private final CountDownLatch taskEntered;

        private TimeoutAfterEntryFuture(Future<T> delegate, CountDownLatch taskEntered) {
            this.delegate = delegate;
            this.taskEntered = taskEntered;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            return delegate.cancel(mayInterruptIfRunning);
        }

        @Override
        public boolean isCancelled() {
            return delegate.isCancelled();
        }

        @Override
        public boolean isDone() {
            return delegate.isDone();
        }

        @Override
        public T get() throws InterruptedException, java.util.concurrent.ExecutionException {
            return delegate.get();
        }

        @Override
        public T get(long timeout, TimeUnit unit)
                throws InterruptedException, TimeoutException {
            if (!taskEntered.await(timeout, unit)) {
                throw new TimeoutException("Worker did not enter before the test deadline");
            }
            throw new TimeoutException();
        }
    }

    private static final class RejectOnceExecutor extends ThreadPoolExecutor {
        private final AtomicBoolean rejectNext = new AtomicBoolean(true);

        private RejectOnceExecutor() {
            super(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            if (rejectNext.compareAndSet(true, false)) {
                throw new java.util.concurrent.RejectedExecutionException();
            }
            return super.submit(task);
        }
    }

    private static final class StartRaceExecutor extends ThreadPoolExecutor {
        private final CountDownLatch releaseCallable = new CountDownLatch(1);
        private final CountDownLatch callableFinished = new CountDownLatch(1);

        private StartRaceExecutor() {
            super(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            return new StartRaceFuture<>(task, releaseCallable, callableFinished);
        }
    }

    private static final class StartRaceFuture<T> implements Future<T> {
        private final Callable<T> task;
        private final CountDownLatch releaseCallable;
        private final CountDownLatch callableFinished;
        private final AtomicReference<T> result = new AtomicReference<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile boolean cancelled;
        private volatile boolean done;

        private StartRaceFuture(
                Callable<T> task,
                CountDownLatch releaseCallable,
                CountDownLatch callableFinished) {
            this.task = task;
            this.releaseCallable = releaseCallable;
            this.callableFinished = callableFinished;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            Thread worker = new Thread(() -> {
                try {
                    awaitIgnoringInterrupt(releaseCallable);
                    result.set(task.call());
                } catch (Throwable throwable) {
                    failure.set(throwable);
                } finally {
                    done = true;
                    callableFinished.countDown();
                }
            }, "coordinator-start-race");
            worker.setDaemon(true);
            worker.start();
            releaseCallable.countDown();
            awaitIgnoringInterrupt(callableFinished);
            cancelled = true;
            return false;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isDone() {
            return done;
        }

        @Override
        public T get() throws java.util.concurrent.ExecutionException {
            if (cancelled && !done) {
                throw new CancellationException();
            }
            if (failure.get() != null) {
                throw new java.util.concurrent.ExecutionException(failure.get());
            }
            return result.get();
        }

        @Override
        public T get(long timeout, TimeUnit unit) throws TimeoutException {
            throw new TimeoutException();
        }
    }

    private static InfrastructureSource copyWithEnvironment(
            InfrastructureSource source, String environment) {
        return InfrastructureSource.builder()
                .sourceKey(source.getSourceKey())
                .providerType(source.getProviderType())
                .environment(environment)
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator())
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private static InfrastructureSource copySource(
            InfrastructureSource source,
            String sourceKey,
            InfrastructureProviderType providerType,
            InfrastructureProductType productType) {
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(providerType)
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(productType)
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator())
                .safeAttributes(source.getSafeAttributes())
                .build();
    }
}

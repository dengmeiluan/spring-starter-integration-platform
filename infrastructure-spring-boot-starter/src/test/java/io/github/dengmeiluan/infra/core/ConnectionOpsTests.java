package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceRefreshProgress;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.CachedSnapshot;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCache.DiscoveryKey;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionProgressVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceRefreshVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.annotation.Scheduled;
import java.lang.reflect.Method;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.doThrow;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.stream.Stream;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParseException;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.mockito.InOrder;
import org.mockito.Mockito;
import java.util.HashMap;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionVerificationAudit;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionVerificationAuditMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVerificationHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceCountProjection;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionResourceCountMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.mock.env.MockEnvironment;
import java.util.HashSet;
import java.util.Set;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * ConnectionOpsTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureConnectionCoordinatorTest
 * @see InfrastructureConnectionRefreshSchedulerTest
 * @see InfrastructureConnectionHealthTest
 * @see InfrastructureHealthNarrativeTest
 * @see InfrastructureConnectionAuditServiceTest
 * @see InfrastructureVerificationAuditServiceTest
 * @see InfrastructureVerificationAuditRetentionSchedulerTest
 * @see InfrastructureConnectionResourceCountServiceTest
 * @see InfrastructureSnapshotRetentionServiceTest
 */
@Suite
@SelectClasses({ConnectionOpsTests.InfrastructureConnectionCoordinatorTest.class, ConnectionOpsTests.InfrastructureConnectionRefreshSchedulerTest.class, ConnectionOpsTests.InfrastructureConnectionHealthTest.class, ConnectionOpsTests.InfrastructureHealthNarrativeTest.class, ConnectionOpsTests.InfrastructureConnectionAuditServiceTest.class, ConnectionOpsTests.InfrastructureVerificationAuditServiceTest.class, ConnectionOpsTests.InfrastructureVerificationAuditRetentionSchedulerTest.class, ConnectionOpsTests.InfrastructureConnectionResourceCountServiceTest.class, ConnectionOpsTests.InfrastructureSnapshotRetentionServiceTest.class})
public final class ConnectionOpsTests {
    private ConnectionOpsTests() {
    }

    // ──── InfrastructureConnectionCoordinatorTest ────

    static class InfrastructureConnectionCoordinatorTest {

        private static final Instant NOW = Instant.parse("2026-07-28T02:00:00Z");

        private InfrastructureConnectionService connectionService;
        private InfrastructureResourceLocatorService resourceLocatorService;
        private InfrastructureBatchExportService exportService;
        private InfrastructureModuleProperties properties;
        private Clock clock;

        @BeforeEach
        void setUp() {
            connectionService = mock(InfrastructureConnectionService.class);
            resourceLocatorService = mock(InfrastructureResourceLocatorService.class);
            exportService = mock(InfrastructureBatchExportService.class);
            properties = new InfrastructureModuleProperties();
            properties.getJobs().setMaxJobs(20);
            properties.getJobs().setRetentionSeconds(300);
            clock = Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Test
        void refreshEmitsTheFiveOrderedSafeStagesAndCompletesTheJob() {
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            InfrastructureConnectionCoordinator coordinator = coordinator(registry, Runnable::run);
            when(connectionService.refresh(any(), any())).thenReturn(emptyList());
            List<InfrastructureConnectionProgressVO> progress = new ArrayList<>();

            InfrastructureConnectionJobVO result = coordinator.startRefresh(
                    "request-1", Collections.<String, Object>emptyMap(), 7L,
                    "infra-receipt-1", progress::add);

            assertEquals("COMPLETED", result.getStatus());
            assertEquals(ArraysForTest.FIVE_REFRESH_STAGES, stages(progress));
            for (InfrastructureConnectionProgressVO event : progress) {
                assertEquals("request-1", event.getRequestId());
                assertEquals(result.getJobId(), event.getJobId());
                assertEquals(5, event.getTotal());
            }
            verify(connectionService).refresh(any(), any());
        }

        @Test
        void queuedCancellationStopsWorkAndRejectsAnotherOwner() {
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            QueuedExecutor executor = new QueuedExecutor();
            InfrastructureConnectionCoordinator coordinator = coordinator(registry, executor);
            List<InfrastructureConnectionProgressVO> progress = new ArrayList<>();

            InfrastructureConnectionJobVO accepted = coordinator.startRefresh(
                    "request-2", Collections.<String, Object>emptyMap(), 7L,
                    "infra-receipt-2", progress::add);
            assertThrows(RuntimeException.class,
                    () -> coordinator.cancel(accepted.getJobId(), 8L));

            InfrastructureConnectionJobVO cancelling =
                    coordinator.cancel(accepted.getJobId(), 7L);
            assertEquals("CANCELLING", cancelling.getStatus());
            executor.runNext();

            InfrastructureConnectionJobVO cancelled = registry.requireOwned(
                    accepted.getJobId(), 7L);
            assertEquals("CANCELLED", cancelled.getStatus());
            assertEquals("JOB_CANCELLED", cancelled.getReasonCode());
            verify(connectionService, never()).refresh(any(), any());
            assertEquals("CANCELLED", progress.get(progress.size() - 1).getStatus());
        }

        @Test
        void refreshForwardsSafePerSourceProgressWithoutReplacingFiveStages() {
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            InfrastructureConnectionCoordinator coordinator = coordinator(registry, Runnable::run);
            doAnswer(invocation -> {
                @SuppressWarnings("unchecked")
                Consumer<InfrastructureConnectionRefreshProgress> observer =
                        invocation.getArgument(1);
                observer.accept(new InfrastructureConnectionRefreshProgress(
                        "READ_CONTENT", "RUNNING", 1, 2,
                        "safe-source-a", "Synthetic source A", null,
                        "1/2 sources processed"));
                observer.accept(new InfrastructureConnectionRefreshProgress(
                        "READ_CONTENT", "FAILED", 2, 2,
                        "safe-source-b", "Synthetic source B", "SOURCE_REFRESH_FAILED",
                        "2/2 sources processed"));
                return emptyList();
            }).when(connectionService).refresh(any(), any());
            List<InfrastructureConnectionProgressVO> progress = new ArrayList<>();

            InfrastructureConnectionJobVO result = coordinator.startRefresh(
                    "request-source", Collections.<String, Object>emptyMap(), 7L,
                    "infra-receipt-source", progress::add);

            assertEquals("COMPLETED", result.getStatus());
            List<InfrastructureConnectionProgressVO> sourceEvents = progress.stream()
                    .filter(event -> event.getSourceKey() != null)
                    .collect(java.util.stream.Collectors.toList());
            assertEquals(2, sourceEvents.size());
            assertEquals("safe-source-a", sourceEvents.get(0).getSourceKey());
            assertEquals("Synthetic source B", sourceEvents.get(1).getSourceDisplayName());
            assertEquals(2, sourceEvents.get(1).getCompleted());
            assertEquals(2, sourceEvents.get(1).getTotal());
            assertEquals("SOURCE_REFRESH_FAILED", sourceEvents.get(1).getReasonCode());
        }

        @Test
        void resourceRefreshUsesDiscoveredSourceTotalAndEndsWithPartialCounts() {
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            InfrastructureConnectionCoordinator coordinator = coordinator(registry, Runnable::run);
            doAnswer(invocation -> {
                @SuppressWarnings("unchecked")
                Consumer<InfrastructureResourceRefreshProgress> observer =
                        invocation.getArgument(2);
                BooleanSupplier cancellation = invocation.getArgument(3);
                assertFalse(cancellation.getAsBoolean());
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "DISCOVER_SOURCES", "COMPLETED", 0, 2,
                        null, null, null, "2 allowed sources discovered"));
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "READ_COLUMNS", "COMPLETED", 0, 2,
                        "safe-source-a", "MYSQL source 1/2", null, null,
                        250, 1042));
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "COMPLETED", 1, 2,
                        "safe-source-a", "MYSQL source 1/2", null,
                        "1/2 sources processed"));
                observer.accept(new InfrastructureResourceRefreshProgress(
                        "SCAN_SOURCE", "FAILED", 2, 2,
                        "safe-source-b", "MYSQL source 2/2",
                        "READONLY_CREDENTIAL_REQUIRED", "2/2 sources processed"));
                return new InfrastructureResourceRefreshVO(
                        "PARTIAL", 2, 1, 1,
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }).when(resourceLocatorService).refresh(any(), any(), any(), any());
            List<InfrastructureConnectionProgressVO> progress = new ArrayList<>();

            InfrastructureConnectionJobVO result = coordinator.startResourceRefresh(
                    "request-resource", resourceRefreshPayload(), 7L,
                    "infra-receipt-resource", progress::add);

            assertEquals("PARTIAL", result.getStatus());
            assertEquals(2, result.getCompleted());
            assertEquals(2, result.getTotal());
            assertEquals("SOURCE_PARTIAL", result.getReasonCode());
            assertEquals(5, progress.size());
            assertEquals("READ_COLUMNS", progress.get(1).getStage());
            assertEquals(0, progress.get(1).getCompleted());
            assertEquals(2, progress.get(1).getTotal());
            assertEquals(Integer.valueOf(250),
                    progress.get(1).getProcessedResources());
            assertEquals(Integer.valueOf(1042),
                    progress.get(1).getTotalResources());
            assertEquals("PARTIAL", progress.get(4).getStatus());
            assertEquals(null, progress.get(4).getSourceKey());
            assertEquals("SOURCE_PARTIAL", progress.get(4).getReasonCode());
            assertFalse(progress.toString().contains("serverAddress"));
            assertFalse(progress.toString().contains("namespace"));
            assertFalse(progress.toString().contains("dataId"));
            assertFalse(progress.toString().contains("password"));
        }

        @Test
        void verificationNeverExceedsTwoWorkersAndUpdatesTheFrozenSafeSnapshot() throws Exception {
            properties.getVerification().setMaxConcurrency(2);
            properties.getVerification().setOperationTimeoutSeconds(5);
            properties.getVerification().setMaxSelectedRecords(100);
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            List<InfrastructureConnectionVO> records = new ArrayList<>();
            Map<String, SourceLocator> locators = new LinkedHashMap<>();
            for (int index = 0; index < 5; index++) {
                String id = "connection-" + index;
                records.add(record(id));
                locators.put(id, locator(id));
            }
            InfrastructureConnectionListVO snapshot = new InfrastructureConnectionListVO(
                    records, null, Collections.emptyList(), NOW.plusSeconds(60), false,
                    "snapshot-verify", NOW, NOW, Collections.emptyList());
            cache.put(new DiscoveryKey(
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(), null),
                    new CachedSnapshot(snapshot, locators, NOW.plusSeconds(60)));
            InfrastructureBatchSelectionResolver selectionResolver =
                    new InfrastructureBatchSelectionResolver(
                            connectionService, cache, clock, objectMapper());
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            doAnswer(invocation -> {
                SourceLocator locator = invocation.getArgument(0);
                @SuppressWarnings("unchecked")
                java.util.function.Function<ResolvedInfrastructureConnection, Object> callback =
                        invocation.getArgument(1);
                try (ResolvedInfrastructureConnection resolved = resolved(locator)) {
                    return callback.apply(resolved);
                }
            }).when(resolver).withResolvedConnection(any(), any());

            AtomicInteger active = new AtomicInteger();
            AtomicInteger maximum = new AtomicInteger();
            CountDownLatch firstTwoEntered = new CountDownLatch(2);
            CountDownLatch release = new CountDownLatch(1);
            InfrastructureConnectionVerifier verifier = new InfrastructureConnectionVerifier() {
                @Override
                public java.util.Set<String> supportedProductTypes() {
                    return Collections.singleton("MYSQL");
                }

                @Override
                public ConnectionVerificationResult verify(
                        ResolvedInfrastructureConnection connection,
                        ConnectionVerificationContext context) {
                    int current = active.incrementAndGet();
                    maximum.accumulateAndGet(current, Math::max);
                    firstTwoEntered.countDown();
                    try {
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                        return ConnectionVerificationResult.builder()
                                .connectivityStatus("REACHABLE")
                                .verifiedAt(clock.instant())
                                .latencyMs(2L)
                                .message("Read-only verification succeeded")
                                .build();
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        return ConnectionVerificationResult.builder()
                                .connectivityStatus("UNREACHABLE")
                                .reasonCode("JOB_TIMEOUT")
                                .verifiedAt(clock.instant())
                                .latencyMs(0L)
                                .message("Verification exceeded its deadline")
                                .build();
                    } finally {
                        active.decrementAndGet();
                    }
                }
            };
            InfrastructureConnectionVerificationRegistry verificationRegistry =
                    new InfrastructureConnectionVerificationRegistry(
                            Collections.singletonList(verifier));
            InfrastructureVerificationAuditService auditService =
                    mock(InfrastructureVerificationAuditService.class);
            when(auditService.isPersistEligible(any())).thenReturn(true);
            ExecutorService jobsExecutor = Executors.newSingleThreadExecutor();
            ExecutorService verificationExecutor = Executors.newFixedThreadPool(2);
            try {
                InfrastructureConnectionCoordinator coordinator = new InfrastructureConnectionCoordinator(
                        connectionService, resourceLocatorService, exportService,
                        selectionResolver, resolver,
                        verificationRegistry, cache, registry, jobsExecutor,
                        verificationExecutor, properties, objectMapper(), clock, auditService);
                List<InfrastructureConnectionProgressVO> progress =
                        Collections.synchronizedList(new ArrayList<>());

                InfrastructureConnectionJobVO accepted = coordinator.startVerification(
                        "request-verify", verificationPayload(locators.keySet()), 7L,
                        "infra-receipt-verify", progress::add);

                assertTrue(firstTwoEntered.await(5, TimeUnit.SECONDS));
                assertEquals(2, maximum.get());
                release.countDown();
                InfrastructureConnectionJobVO completed = awaitTerminal(registry, accepted, 7L);
                assertEquals("COMPLETED", completed.getStatus());
                assertEquals(5, completed.getCompleted());
                assertTrue(maximum.get() <= 2);
                CachedSnapshot updated = cache.findSnapshot(
                        "snapshot-verify", NOW).orElseThrow(AssertionError::new);
                for (InfrastructureConnectionVO record : updated.getList().getRecords()) {
                    assertEquals("REACHABLE", record.getConnectivityStatus());
                    assertEquals(NOW, record.getLastVerifiedAt());
                    assertEquals(Long.valueOf(2L), record.getLatencyMs());
                }
                assertTrue(progress.stream().anyMatch(event ->
                        "COMPLETED".equals(event.getStatus())
                                && event.getSourceKey() == null
                                && event.getCompleted() == 5));
                assertFalse(progress.toString().contains("secret-value"));
                verify(auditService, times(5)).record(
                        any(ResolvedInfrastructureConnection.class), any(InfrastructureConnectionVO.class),
                        any(ConnectionVerificationResult.class), eq(accepted.getJobId()), eq(7L));
            } finally {
                release.countDown();
                jobsExecutor.shutdownNow();
                verificationExecutor.shutdownNow();
            }
        }

        @Test
        void verificationRejectsASelectionAboveTheConfiguredLimit() {
            properties.getVerification().setMaxSelectedRecords(1);
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(clock, properties);
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            List<InfrastructureConnectionVO> records = Arrays.asList(
                    record("connection-a"), record("connection-b"));
            Map<String, SourceLocator> locators = new LinkedHashMap<>();
            locators.put("connection-a", locator("connection-a"));
            locators.put("connection-b", locator("connection-b"));
            cache.put(new DiscoveryKey(
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(), null),
                    new CachedSnapshot(new InfrastructureConnectionListVO(
                            records, null, Collections.emptyList(), NOW.plusSeconds(60), false,
                            "snapshot-verify", NOW, NOW, Collections.emptyList()),
                            locators, NOW.plusSeconds(60)));
            InfrastructureBatchSelectionResolver selectionResolver =
                    new InfrastructureBatchSelectionResolver(
                            connectionService, cache, clock, objectMapper());
            ExecutorService verificationExecutor = Executors.newSingleThreadExecutor();
            InfrastructureConnectionCoordinator coordinator = new InfrastructureConnectionCoordinator(
                    connectionService, resourceLocatorService, exportService,
                    selectionResolver,
                    mock(InfrastructureConnectionResolver.class),
                    new InfrastructureConnectionVerificationRegistry(Collections.emptyList()),
                    cache, registry, Runnable::run, verificationExecutor,
                    properties, objectMapper(), clock);

            try {
                assertThrows(RuntimeException.class, () -> coordinator.startVerification(
                        "request-limit", verificationPayload(locators.keySet()), 7L,
                        "infra-receipt-limit", ignored -> { }));
            } finally {
                verificationExecutor.shutdownNow();
            }
        }

        @Test
        void verificationTimeoutStaysPendingAndDoesNotPersistAnAuditConclusion() throws Exception {
            Clock liveClock = Clock.systemUTC();
            properties.getVerification().setMaxConcurrency(1);
            properties.getVerification().setOperationTimeoutSeconds(1);
            properties.getVerification().setMaxSelectedRecords(10);
            InfrastructureConnectionJobRegistry registry =
                    new InfrastructureConnectionJobRegistry(liveClock, properties);
            InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
            InfrastructureConnectionVO record = record("connection-timeout");
            SourceLocator locator = locator("connection-timeout");
            cache.put(new DiscoveryKey(
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(),
                            Collections.emptyList(), Collections.emptyList(), null),
                    new CachedSnapshot(new InfrastructureConnectionListVO(
                            Collections.singletonList(record), null, Collections.emptyList(),
                            liveClock.instant().plusSeconds(60), false,
                            "snapshot-verify", liveClock.instant(), liveClock.instant(),
                            Collections.emptyList()),
                            Collections.singletonMap(record.getConnectionId(), locator),
                            liveClock.instant().plusSeconds(60)));
            InfrastructureBatchSelectionResolver selectionResolver =
                    new InfrastructureBatchSelectionResolver(
                            connectionService, cache, liveClock, objectMapper());
            InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
            doAnswer(invocation -> {
                @SuppressWarnings("unchecked")
                java.util.function.Function<ResolvedInfrastructureConnection, Object> callback =
                        invocation.getArgument(1);
                try (ResolvedInfrastructureConnection resolved = resolved(locator)) {
                    return callback.apply(resolved);
                }
            }).when(resolver).withResolvedConnection(any(), any());
            InfrastructureConnectionVerifier slowVerifier = new InfrastructureConnectionVerifier() {
                @Override
                public java.util.Set<String> supportedProductTypes() {
                    return Collections.singleton("MYSQL");
                }

                @Override
                public ConnectionVerificationResult verify(
                        ResolvedInfrastructureConnection connection,
                        ConnectionVerificationContext context) {
                    try {
                        Thread.sleep(TimeUnit.SECONDS.toMillis(5));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                    return ConnectionVerificationResult.builder()
                            .connectivityStatus("REACHABLE")
                            .verifiedAt(liveClock.instant())
                            .latencyMs(1L)
                            .message("Read-only verification succeeded")
                            .build();
                }
            };
            InfrastructureVerificationAuditService auditService =
                    mock(InfrastructureVerificationAuditService.class);
            ExecutorService jobsExecutor = Executors.newSingleThreadExecutor();
            ExecutorService verificationExecutor = Executors.newSingleThreadExecutor();
            try {
                InfrastructureConnectionCoordinator coordinator = new InfrastructureConnectionCoordinator(
                        connectionService, resourceLocatorService, exportService,
                        selectionResolver, resolver,
                        new InfrastructureConnectionVerificationRegistry(
                                Collections.singletonList(slowVerifier)),
                        cache, registry, jobsExecutor, verificationExecutor,
                        properties, objectMapper(), liveClock, auditService);

                InfrastructureConnectionJobVO accepted = coordinator.startVerification(
                        "request-timeout", verificationPayload(Collections.singleton(record.getConnectionId())),
                        7L, "infra-receipt-timeout", ignored -> { });
                InfrastructureConnectionJobVO completed = awaitTerminal(registry, accepted, 7L);

                assertEquals("COMPLETED", completed.getStatus());
                InfrastructureConnectionVO updated = cache.findSnapshot(
                        "snapshot-verify", liveClock.instant()).orElseThrow(AssertionError::new)
                        .getList().getRecords().get(0);
                assertEquals("NOT_VERIFIED", updated.getConnectivityStatus());
                assertEquals("JOB_TIMEOUT", updated.getReasonCode());
                verifyNoInteractions(auditService);
            } finally {
                jobsExecutor.shutdownNow();
                verificationExecutor.shutdownNow();
            }
        }

        private InfrastructureConnectionCoordinator coordinator(
                InfrastructureConnectionJobRegistry registry, Executor executor) {
            return new InfrastructureConnectionCoordinator(
                    connectionService, resourceLocatorService, exportService,
                    registry, executor,
                    objectMapper(), clock);
        }

        private Map<String, Object> resourceRefreshPayload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("environment", "qa");
            payload.put("providerType", "NACOS");
            payload.put("productType", "MYSQL");
            payload.put("registrationAlias", "qa-source");
            payload.put("requestedResourceTypes", Arrays.asList(
                    "DATABASE", "INSTANCE", "TABLE"));
            return payload;
        }

        private ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        private InfrastructureConnectionListVO emptyList() {
            return new InfrastructureConnectionListVO(
                    Collections.emptyList(), null, Collections.emptyList(),
                    NOW.plusSeconds(60), false, "snapshot-1", NOW, NOW,
                    Collections.emptyList());
        }

        private List<String> stages(List<InfrastructureConnectionProgressVO> events) {
            List<String> result = new ArrayList<>();
            for (InfrastructureConnectionProgressVO event : events) {
                result.add(event.getStage());
            }
            return result;
        }

        private Map<String, Object> verificationPayload(java.util.Collection<String> ids) {
            InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
            selection.setSelectionMode(
                    InfrastructureBatchSelectionRequest.SelectionMode.EXPLICIT_IDS);
            selection.setConnectionIds(new ArrayList<>(ids));
            selection.setSnapshotVersion("snapshot-verify");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("selection", objectMapper().convertValue(selection, Map.class));
            return payload;
        }

        private InfrastructureConnectionJobVO awaitTerminal(
                InfrastructureConnectionJobRegistry registry,
                InfrastructureConnectionJobVO accepted,
                Long ownerUserId) throws InterruptedException {
            for (int attempt = 0; attempt < 100; attempt++) {
                InfrastructureConnectionJobVO current = registry.requireOwned(
                        accepted.getJobId(), ownerUserId);
                if (Arrays.asList("COMPLETED", "FAILED", "CANCELLED")
                        .contains(current.getStatus())) {
                    return current;
                }
                Thread.sleep(20L);
            }
            throw new AssertionError("Verification job did not finish");
        }

        private InfrastructureConnectionVO record(String id) {
            return InfrastructureConnectionVO.builder()
                    .connectionId(id)
                    .instanceId("mse-test")
                    .instanceName("Test instance")
                    .namespaceId("namespace-1")
                    .namespaceName("Test namespace")
                    .namespace("Test namespace")
                    .group("DEFAULT_GROUP")
                    .dataId("connections.yml")
                    .productType("MYSQL")
                    .displayName("Test database")
                    .parseStatus("SUCCESS")
                    .connectivityStatus("NOT_VERIFIED")
                    .allowedActions(Collections.singletonList("VERIFY_CONNECTION"))
                    .snapshotVersion("snapshot-verify")
                    .build();
        }

        private SourceLocator locator(String id) {
            return new SourceLocator(
                    id, "source-" + id, "cn-test", "mse-test",
                    "Test instance", "namespace-1", "Test namespace",
                    "DEFAULT_GROUP", "connections.yml", "YAML",
                    "DATABASE", "MYSQL");
        }

        private ResolvedInfrastructureConnection resolved(SourceLocator locator) {
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "secret-value");
            return new ResolvedInfrastructureConnection(
                    locator, "Test database", "masked", "masked",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    Collections.emptyMap(), secrets, Collections.emptyMap());
        }

        private static final class QueuedExecutor implements Executor {
            private Runnable queued;

            @Override
            public void execute(Runnable command) {
                this.queued = command;
            }

            private void runNext() {
                Runnable current = queued;
                queued = null;
                current.run();
            }
        }

        private static final class ArraysForTest {
            private static final List<String> FIVE_REFRESH_STAGES = java.util.Arrays.asList(
                    "DISCOVER_SOURCES", "LOAD_COORDINATES", "READ_CONTENT",
                    "PARSE_AND_CLASSIFY", "BUILD_SNAPSHOT");
        }
    }


    // ──── InfrastructureConnectionRefreshSchedulerTest ────

    /**
     * Requirements: EXEC-03, PARSE-11, SNAP-06, SNAP-07, SNAP-08.
     *
     * The hourly scheduler keeps the published snapshot fresh without any manual
     * trigger. It must stay inert while the infrastructure feature or the durable
     * snapshot persistence is disabled, must never let a refresh failure escape
     * the scheduled invocation, and must skip overlapping runs within one JVM.
     */
    static class InfrastructureConnectionRefreshSchedulerTest {

        @Test
        void disabledInfrastructureSkipsRefresh() {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
            InfrastructureModuleProperties properties = schedulerProperties(false, true);

            new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

            verify(service, never()).refresh(any(InfrastructureConnectionQuery.class));
        }

        @Test
        void disabledPersistenceSkipsRefresh() {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
            InfrastructureModuleProperties properties = schedulerProperties(true, false);

            new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

            verify(service, never()).refresh(any(InfrastructureConnectionQuery.class));
        }

        @Test
        void enabledSchedulerRefreshesTheFullUnfilteredSnapshot() throws Exception {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
            InfrastructureModuleProperties properties = schedulerProperties(true, true);

            new InfrastructureConnectionRefreshScheduler(service, properties).refreshSnapshot();

            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(service).refresh(captor.capture());
            InfrastructureConnectionQuery query = captor.getValue();
            assertTrue(query.getRegions().isEmpty());
            assertTrue(query.getEnvironments().isEmpty());
            assertTrue(query.getProductTypes().isEmpty());
            assertNull(query.getKeyword());

            Method method = InfrastructureConnectionRefreshScheduler.class
                    .getMethod("refreshSnapshot");
            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            assertEquals(
                    "${infrastructure.connection-snapshot.refresh-initial-delay-millis:60000}",
                    scheduled.initialDelayString());
            assertEquals(
                    "${infrastructure.connection-snapshot.refresh-fixed-delay-millis:3600000}",
                    scheduled.fixedDelayString());
        }

        @Test
        void refreshFailureIsLoggedAndDoesNotEscapeScheduledInvocation() {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
            doThrow(new RuntimeException("synthetic refresh failure"))
                    .when(service).refresh(any(InfrastructureConnectionQuery.class));
            InfrastructureConnectionRefreshScheduler scheduler =
                    new InfrastructureConnectionRefreshScheduler(
                            service, schedulerProperties(true, true));

            assertDoesNotThrow(scheduler::refreshSnapshot);

            // The guard is released after a failure so the next tick can retry.
            assertDoesNotThrow(scheduler::refreshSnapshot);
            verify(service, times(2)).refresh(any(InfrastructureConnectionQuery.class));
        }

        @Test
        void overlappingInvocationIsSkippedBySingleNodeGuard() {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);
            InfrastructureConnectionRefreshScheduler[] holder =
                    new InfrastructureConnectionRefreshScheduler[1];
            doAnswer(invocation -> {
                // A reentrant tick while the first refresh is still running must
                // be skipped instead of starting a second discovery.
                holder[0].refreshSnapshot();
                return null;
            }).when(service).refresh(any(InfrastructureConnectionQuery.class));
            holder[0] = new InfrastructureConnectionRefreshScheduler(
                    service, schedulerProperties(true, true));

            holder[0].refreshSnapshot();

            verify(service, times(1)).refresh(any(InfrastructureConnectionQuery.class));
        }

        @Test
        void outOfRangeSchedulingDelaysAreRejected() {
            InfrastructureConnectionService service = mock(InfrastructureConnectionService.class);

            InfrastructureModuleProperties tooShortInitial = schedulerProperties(true, true);
            tooShortInitial.getConnectionSnapshot().setRefreshInitialDelayMillis(9_999L);
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionRefreshScheduler(service, tooShortInitial));

            InfrastructureModuleProperties tooLongInitial = schedulerProperties(true, true);
            tooLongInitial.getConnectionSnapshot().setRefreshInitialDelayMillis(1_800_001L);
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionRefreshScheduler(service, tooLongInitial));

            InfrastructureModuleProperties tooShortFixed = schedulerProperties(true, true);
            tooShortFixed.getConnectionSnapshot().setRefreshFixedDelayMillis(299_999L);
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionRefreshScheduler(service, tooShortFixed));

            InfrastructureModuleProperties tooLongFixed = schedulerProperties(true, true);
            tooLongFixed.getConnectionSnapshot().setRefreshFixedDelayMillis(86_400_001L);
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionRefreshScheduler(service, tooLongFixed));
        }

        private static InfrastructureModuleProperties schedulerProperties(
                boolean infrastructureEnabled, boolean persistenceEnabled) {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setEnabled(infrastructureEnabled);
            properties.getConnectionSnapshot().setEnabled(persistenceEnabled);
            return properties;
        }
    }


    // ──── InfrastructureConnectionHealthTest ────

    static class InfrastructureConnectionHealthTest {

        private static Stream<Arguments> verdicts() {
            return Stream.of(
                    Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", "REQUIRED_FIELDS_MISSING",
                            InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                    Arguments.of("ERROR", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.BLOCKED, "REQUIRED_FIELDS_MISSING", "VIEW_SOURCE_CONFIG"),
                    Arguments.of("UNKNOWN", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.UNKNOWN, "UNSUPPORTED_LAYOUT", "VIEW_SOURCE_CONFIG"),
                    Arguments.of("SUCCESS", "REACHABLE", "MISSING", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.BLOCKED, "CREDENTIAL_FIELD_MISSING", "COMPLETE_CREDENTIAL"),
                    Arguments.of("SUCCESS", "POLICY_BLOCKED", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.BLOCKED, "VERIFICATION_POLICY_BLOCKED", "NONE"),
                    Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null,
                            InfrastructureConnectionHealthState.BLOCKED, "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "READONLY_PRECHECK"),
                    Arguments.of("SUCCESS", "UNREACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.DEGRADED, "TARGET_UNREACHABLE", "RETRY_VERIFY"),
                    Arguments.of("SUCCESS", "AUTH_FAILED", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.DEGRADED, "AUTH_FAILED", "RETRY_VERIFY"),
                    Arguments.of("SUCCESS", "PERMISSION_LIMITED", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.DEGRADED, "AUTH_PERMISSION_LIMITED", "RETRY_VERIFY"),
                    Arguments.of("SUCCESS", "PERMISSION_LIMITED", "AVAILABLE", "PROVEN", "dev", "READONLY_CREDENTIAL_INCOMPLETE",
                            InfrastructureConnectionHealthState.DEGRADED, "READONLY_CREDENTIAL_INCOMPLETE", "RETRY_VERIFY"),
                    Arguments.of("SUCCESS", "UNSUPPORTED", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_PRODUCT_UNSUPPORTED", "NONE"),
                    Arguments.of("SUCCESS", "NOT_VERIFIED", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                    Arguments.of("SUCCESS", "VERIFYING", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY"),
                    // METADATA_ONLY 不阻塞：连通即健康
                    Arguments.of("METADATA_ONLY", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.HEALTHY, null, "NONE"),
                    Arguments.of("SUCCESS", "REACHABLE", "AVAILABLE", "PROVEN", "dev", null,
                            InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));
        }

        @ParameterizedTest
        @MethodSource("verdicts")
        void evaluateFollowsOrderedTruthTable(String parseStatus,
                                              String connectivityStatus,
                                              String secretState,
                                              String permissionProofStatus,
                                              String environment,
                                              String existingReasonCode,
                                              InfrastructureConnectionHealthState expectedState,
                                              String expectedReasonCode,
                                              String expectedNextAction) {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    parseStatus, connectivityStatus, secretState, permissionProofStatus, environment, existingReasonCode);

            assertEquals(expectedState, verdict.state());
            if (expectedReasonCode == null) {
                assertNull(verdict.reasonCode());
            } else {
                assertEquals(expectedReasonCode, verdict.reasonCode());
            }
            assertEquals(expectedNextAction, verdict.nextActionCode());
        }

        @Test
        void parseErrorOutranksProductionApprovalGate() {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    "ERROR", "REACHABLE", "AVAILABLE", "UNPROVEN", "prod", null);

            assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state());
            assertEquals("REQUIRED_FIELDS_MISSING", verdict.reasonCode());
        }

        @Test
        void productionAliasesAreAllRecognised() {
            for (String production : new String[] {"prd", "prod", "production", "PROD", " Production "}) {
                InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                        "SUCCESS", "REACHABLE", "AVAILABLE", "UNPROVEN", production, null);
                assertEquals(InfrastructureConnectionHealthState.BLOCKED, verdict.state(), production);
            }
        }

        @Test
        void nullInputsDegradeToUnknownRatherThanThrow() {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    null, null, null, null, null, null);

            assertEquals(InfrastructureConnectionHealthState.UNKNOWN, verdict.state());
        }
    }


    // ──── InfrastructureHealthNarrativeTest ────

    static class InfrastructureHealthNarrativeTest {

        @Test
        void healthyVerdictNarratesNothing() {
            InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                    new InfrastructureHealthVerdict(InfrastructureConnectionHealthState.HEALTHY, null, "NONE"));

            assertNull(narration.reasonText());
            assertEquals("NONE", narration.nextActionCode());
            assertNull(narration.nextActionLabel());
        }

        @Test
        void blockedCredentialVerdictCarriesPlainLanguageAndButtonLabel() {
            InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(
                    new InfrastructureHealthVerdict(
                            InfrastructureConnectionHealthState.BLOCKED,
                            "CREDENTIAL_FIELD_MISSING",
                            "COMPLETE_CREDENTIAL"));

            assertEquals("凭据里缺 password 字段，连接串拼不出来", narration.reasonText());
            assertEquals("补全凭据", narration.nextActionLabel());
        }

        @Test
        void existingFrontendCopyIsPreservedVerbatim() {
            assertEquals("连接配置缺少必要字段，请检查来源配置结构",
                    InfrastructureHealthNarrative.reasonText("REQUIRED_FIELDS_MISSING"));
            assertEquals("目标连接不可达，请检查网络与安全组",
                    InfrastructureHealthNarrative.reasonText("TARGET_UNREACHABLE"));
            assertEquals("生产只读能力需要完成预检与二次确认",
                    InfrastructureHealthNarrative.reasonText("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED"));
        }

        @Test
        void unknownReasonCodeReturnsNullInsteadOfThrowing() {
            assertNull(InfrastructureHealthNarrative.reasonText("NO_SUCH_CODE"));
        }

        @Test
        void incompleteReadOnlyCredentialShapeNarratesTheMissingProbeNotPermissionLimit() {
            // 20260921 校准：凭据形态不完整 = 探针根本没连上，叙事必须与事实一致；
            // 真实权限失败（AUTH_PERMISSION_LIMITED）的既有文案逐字保留。
            assertEquals("只读凭据形态不完整，无法执行只读验证",
                    InfrastructureHealthNarrative.reasonText("READONLY_CREDENTIAL_INCOMPLETE"));
            assertEquals("目标可连接但查询权限受限，请补充只读权限",
                    InfrastructureHealthNarrative.reasonText("AUTH_PERMISSION_LIMITED"));
        }

        @Test
        void everyNextActionCodeUsedByHealthEvaluationHasALabel() {
            for (String code : new String[] {"VIEW_SOURCE_CONFIG", "COMPLETE_CREDENTIAL", "READONLY_PRECHECK", "RETRY_VERIFY", "RUN_VERIFY"}) {
                String label = InfrastructureHealthNarrative.nextActionLabel(code);
                assertNotNull(label, code);
                assertTrue(label.length() <= 6, code + " 的按钮文案应短于 6 字，实际：" + label);
            }
            assertNull(InfrastructureHealthNarrative.nextActionLabel("NONE"));
        }

        /**
         * 守卫：解析失败码经 InfrastructureConnectionHealth.evaluate() 原样透传成 healthReasonCode，
         * 白名单外的码一律被兜底成 CONFIG_VALUE_INVALID——所以白名单就是用户可见解析失败码的全集。
         * 遍历白名单本身而非硬编码抄一遍：parser 新增码时本测试自动收紧，文案漏跟进立刻失败。
         */
        @Test
        void everyParseFailureReasonCodeHasPlainLanguageText() {
            List<String> missing = new ArrayList<String>();
            for (String code : InfrastructureConnectionParseException.allowedReasonCodes()) {
                String text = InfrastructureHealthNarrative.reasonText(code);
                if (text == null || text.trim().isEmpty()) {
                    missing.add(code);
                }
            }
            assertTrue(missing.isEmpty(), "以下解析失败码没有人话文案，用户会看到裸机器码：" + missing);
        }
    }


    // ──── InfrastructureConnectionAuditServiceTest ────

    /**
     * Requirements: SAFE-12, EXEC-06.
     *
     * The audit service is the only place that persists handoff decisions and
     * WebSocket audit rows. Every method must emit an event whose module is the
     * literal "基础设施" (never a mojibake form), whose resource is safe and
     * whose deny path carries the rejection reason without echoing secrets.
     *
     * starter 化改造（R4a）：宿主 SysAuditLog 持久层替换为 InfrastructureAuditLogger
     * SPI 事件桩；record() 的 HTTP 审计行增强改经 InfrastructureAuditEnrichment
     * 通道，handoff/websocket 专用事件不镜像 enrichment（SAFE-12 秘钥关键词防护）。
     */
    static class InfrastructureConnectionAuditServiceTest {

        private InfrastructureAuditLogger auditLogger;
        private InfrastructureAuditEnrichment auditEnrichment;
        private InfrastructureConnectionAuditService service;

        @BeforeEach
        void setUp() {
            auditLogger = mock(InfrastructureAuditLogger.class);
            auditEnrichment = mock(InfrastructureAuditEnrichment.class);
            service = new InfrastructureConnectionAuditService(auditLogger, auditEnrichment);
        }

        @Test
        void newReceiptIdStartsWithInfraPrefix() {
            String receiptId = service.newReceiptId();

            assertTrue(receiptId.startsWith("infra-"), receiptId);
            // The UUID portion has its dashes stripped, so only the "infra-"
            // separator remains.
            String uuidPart = receiptId.substring("infra-".length());
            assertFalse(uuidPart.contains("-"),
                    "UUID body must not contain dashes: " + uuidPart);
            // 32 hex chars of a stripped UUID.
            assertEquals(32, uuidPart.length());
        }

        @Test
        void recordWritesInfrastructureModuleAndInternalMethod() {
            InfraUser user = userWith(42L, "alice");
            Map<String, Integer> counts = new HashMap<>();
            counts.put("MYSQL", 3);
            counts.put("REDIS", 2);

            service.record("infra-rcpt", user, "导出凭据文件", "req-1",
                    "selection-digest", counts, true, true);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertEquals("基础设施", event.getModule());
            assertEquals("导出凭据文件", event.getAction());
            assertEquals("INTERNAL", event.getMethod());
            assertEquals("/api/infrastructure/connections/export", event.getUrl());
            assertTrue(event.isSuccess());
            assertEquals("alice", event.getUsername());
            assertEquals(42L, event.getUserId());
            assertTrue(event.getResource().contains("count=5"));
            assertTrue(event.getResource().contains("prodRO=true"));

            // enrichment 通道：resource 摘要先于 audit 事件写入（HTTP AOP 行增强）。
            InOrder inOrder = Mockito.inOrder(auditLogger, auditEnrichment);
            inOrder.verify(auditEnrichment).setResource(event.getResource());
            inOrder.verify(auditLogger).audit(any(InfraAuditEvent.class));
        }

        @Test
        void recordHandoffAllowWritesAllowResultAndNoError() {
            service.recordHandoff(userWith(1L, "bob"), "SHOW_SECRET",
                    "conn-abc", "qa", "MYSQL", "password",
                    "PROVEN_OBSERVE_ONLY", true, null);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertEquals("基础设施", event.getModule());
            assertEquals("SHOW_SECRET", event.getAction());
            assertEquals("INTERNAL", event.getMethod());
            assertEquals("/api/infrastructure/connections/handoff", event.getUrl());
            assertTrue(event.isSuccess());
            assertTrue(event.getResource().contains("connection=conn-abc"));
            assertTrue(event.getResource().contains("env=qa"));
            assertTrue(event.getResource().contains("product=MYSQL"));
            assertTrue(event.getResource().contains("format=password"));
            assertTrue(event.getResource().contains("profile=PROVEN_OBSERVE_ONLY"));
            assertTrue(event.getResource().contains("result=ALLOW"));
            // SAFE-12: allow rows must not carry an error message.
            assertEquals(null, event.getErrorMsg());
            // SAFE-12: 专用 handoff 事件不镜像 enrichment（"ro_passwd" 类字段名
            // 会触发宿主审计秘钥关键词防护），HTTP AOP 行保持原样。
            verifyNoInteractions(auditEnrichment);
        }

        @Test
        void recordHandoffDenyWritesDenyResultAndReasonCode() {
            // SAFE-12: the dedicated handoff row is the only place that carries
            // the rejection reason; the HTTP aspect row stays generic.
            service.recordHandoff(userWith(2L, "carol"), "COPY_CONNECTION",
                    "conn-xyz", "prod", "POLARDB_MYSQL", "PROPERTIES",
                    "UNPROVEN", false, "HANDOFF_DENIED");

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertEquals("基础设施", event.getModule());
            assertFalse(event.isSuccess());
            assertEquals("HANDOFF_DENIED", event.getErrorMsg());
            assertTrue(event.getResource().contains("result=DENY"));
            assertTrue(event.getResource().contains("env=prod"));
            verifyNoInteractions(auditEnrichment);
        }

        @Test
        void recordHandoffClipsOverlongFields() {
            String longId = new String(new char[200]).replace('\0', 'x');

            service.recordHandoff(null, "SHOW_SECRET",
                    longId, "qa", "MYSQL", "password",
                    "UNPROVEN", true, null);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            // Each sub-field is clipped individually (connection 64, env 16,
            // product 32, format 40, profile 40, result 4) and joined with
            // semicolons, so the total is bounded but not minimal.
            char[] xs = new char[65];
            java.util.Arrays.fill(xs, 'x');
            assertFalse(event.getResource().contains(new String(xs)),
                    "connection id must be clipped to 64 chars");
            // null user is tolerated: no NPE, userId/username stay null.
            assertEquals(null, event.getUserId());
            assertEquals(null, event.getUsername());
        }

        @Test
        void recordWebSocketWritesInfrastructureModuleAndWsMethod() {
            service.recordWebSocket("infra-rcpt-ws", userWith(7L, "dave"),
                    "MODULE_MANAGER_REQUEST", "request-42", "job-1",
                    null, true);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            // SAFE-12 regression: the module name must be the literal
            // "基础设施" in UTF-8, never the mojibake form that crept in
            // through a double-encoding round-trip.
            assertEquals("基础设施", event.getModule());
            assertEquals("MODULE_MANAGER_REQUEST", event.getAction());
            assertEquals("WS", event.getMethod());
            assertEquals("/ws/infrastructure#MODULE_MANAGER_REQUEST", event.getUrl());
            assertTrue(event.isSuccess());
            assertTrue(event.getResource().startsWith("receipt=infra-rcpt-ws"));
            assertTrue(event.getResource().contains("job=job-1"));
            // success path must not carry an error message.
            assertEquals(null, event.getErrorMsg());
        }

        @Test
        void recordWebSocketFailureWritesReasonCode() {
            service.recordWebSocket("infra-rcpt-ws", userWith(8L, "eve"),
                    "MODULE_MANAGER_REQUEST", "request-99", "job-2",
                    "PERMISSION_DENIED", false);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertEquals("基础设施", event.getModule());
            assertFalse(event.isSuccess());
            assertEquals("PERMISSION_DENIED", event.getErrorMsg());
        }

        @Test
        void recordWebSocketDigestsRequestId() {
            // The raw request id must never be persisted; the resource must
            // carry a SHA-256 digest (12 hex chars) instead.
            service.recordWebSocket("infra-rcpt-ws", null,
                    "MODULE_MANAGER_REQUEST", "sensitive-payload-value",
                    "job-3", null, true);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertFalse(event.getResource().contains("sensitive-payload-value"));
            assertTrue(event.getResource().contains("request="));
            // digest() produces exactly 12 hex chars; the resource must not
            // contain the raw value anywhere.
            assertFalse(event.getResource().contains("sensitive"));
        }

        @Test
        void auditPersistenceFailureIsSwallowed() {
            // Audit persistence must never propagate into the caller.
            Mockito.doThrow(new RuntimeException("db down"))
                    .when(auditLogger).audit(any(InfraAuditEvent.class));

            service.recordHandoff(null, "SHOW_SECRET", "conn-1",
                    "qa", "MYSQL", "password", "UNPROVEN", true, null);
            service.record("infra-rcpt", null, "EXPORT", "req-1",
                    "digest", Collections.emptyMap(), false, true);
            service.recordWebSocket("infra-rcpt-ws", null,
                    "MODULE_MANAGER_REQUEST", "req-2", "job-1",
                    null, true);

            // No exception escaped; audit was attempted for each.
            verify(auditLogger, times(3)).audit(any(InfraAuditEvent.class));
        }

        @Test
        void recordHandoffResourceNeverEchoesSecretBodies() {
            // SAFE-15: even if the caller passes a reveal field name that
            // happens to look like a secret, the resource must be sanitized
            // by the clip() helper (non-ASCII/alphanumeric replaced with _).
            service.recordHandoff(null, "SHOW_SECRET",
                    "conn-1", "qa", "MYSQL", "ro_passwd",
                    "UNPROVEN", true, null);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger).audit(captor.capture());
            InfraAuditEvent event = captor.getValue();

            assertTrue(event.getResource().contains("format=ro_passwd"));
            assertFalse(event.getResource().contains("ro_passwd="));
        }

        @Test
        void chineseActionsArePreservedWithoutUnderscoreMojibakeWhileControlAndDelimitersAreStripped() {
            // 回归：中文动作（显示只读秘密 / 复制只读连接 / 系统自动化凭据拉取 / 导出凭据文件）不得再被替换成 _______
            service.recordHandoff(userWith(7L, "zhangsan"), "显示只读秘密",
                    "conn-1", "prod", "MYSQL", "password", "PROVEN_OBSERVE_ONLY", true, null);
            service.recordHandoff(null, "系统自动化凭据拉取",
                    "conn-2", "prod", "ELASTICSEARCH", "all", "PROVEN_OBSERVE_ONLY", false, "HANDOFF_DENIED");
            service.recordHandoff(userWith(8L, "lisi"), "复制只读连接\r\n;\"'测试:v1/a-b_2.0",
                    "conn-3", "qa", "REDIS", "URI", "PROVEN_OBSERVE_ONLY", true, null);
            service.recordWebSocket("infra-rcpt-zh", userWith(9L, "wangwu"),
                    "连接状态同步", "req-zh", "job-zh", null, true);

            ArgumentCaptor<InfraAuditEvent> captor = ArgumentCaptor.forClass(InfraAuditEvent.class);
            verify(auditLogger, times(4)).audit(captor.capture());
            List<InfraAuditEvent> events = captor.getAllValues();

            assertEquals("显示只读秘密", events.get(0).getAction());
            assertEquals("系统自动化凭据拉取", events.get(1).getAction());
            assertFalse(events.get(1).getAction().contains("_"), "中文动作不得出现下划线乱码");
            assertEquals("复制只读连接 测试:v1/a-b_2.0", events.get(2).getAction());
            assertFalse(events.get(2).getAction().contains(";"));
            assertFalse(events.get(2).getAction().contains("\""));
            assertFalse(events.get(2).getAction().contains("'"));
            assertFalse(events.get(2).getAction().contains("\r"));
            assertFalse(events.get(2).getAction().contains("\n"));
            assertEquals("连接状态同步", events.get(3).getAction());
        }

        private static InfraUser userWith(Long id, String username) {
            return new InfraUser(id, username, Collections.emptySet());
        }
    }


    // ──── InfrastructureVerificationAuditServiceTest ────

    static class InfrastructureVerificationAuditServiceTest {

        private InfrastructureVerificationAuditService service;
        private InfrastructureConnectionVerificationAuditMapper mapper;
        private InfrastructureModuleProperties infrastructureProperties;

        @BeforeEach
        void setUp() {
            InfrastructureAuditProperties auditProperties = new InfrastructureAuditProperties();
            auditProperties.setHmacKey("synthetic-audit-hmac-key");
            infrastructureProperties = new InfrastructureModuleProperties();
            infrastructureProperties.getResourceCatalog().setEnabled(true);
            InfrastructureAuditDigestService digestService =
                    new InfrastructureAuditDigestService(auditProperties);
            mapper = mock(InfrastructureConnectionVerificationAuditMapper.class);
            service = new InfrastructureVerificationAuditService(
                    mapper, digestService, infrastructureProperties,
                    Clock.fixed(Instant.parse("2026-07-28T00:00:00Z"), ZoneOffset.UTC));
        }

        @Test
        void fingerprintChangesWhenEffectiveTargetOrAuthenticationInputChanges() {
            String initial = service.fingerprint(resolved("safe-host-a", "secret-a"));

            assertTrue(initial.matches("[0-9a-f]{64}"));
            assertNotEquals(initial, service.fingerprint(resolved("safe-host-b", "secret-a")));
            assertNotEquals(initial, service.fingerprint(resolved("safe-host-a", "secret-b")));
        }

        @Test
        void onlyCompletedTargetProbeOutcomesAreEligibleForAuditPersistence() {
            assertTrue(service.isPersistEligible(result("REACHABLE", null, true)));
            assertTrue(service.isPersistEligible(result("UNREACHABLE", "TARGET_UNREACHABLE", true)));
            assertTrue(service.isPersistEligible(result("AUTH_FAILED", "AUTH_FAILED", true)));
            assertTrue(service.isPersistEligible(result("PERMISSION_LIMITED", "PERMISSION_LIMITED", true)));

            assertFalse(service.isPersistEligible(result("NOT_VERIFIED", "JOB_TIMEOUT", false)));
            assertFalse(service.isPersistEligible(result("NOT_VERIFIED", "JOB_CANCELLED", false)));
            assertFalse(service.isPersistEligible(result("POLICY_BLOCKED", "POLICY_BLOCKED", true)));
            assertFalse(service.isPersistEligible(result("UNREACHABLE", "JOB_TIMEOUT", false)));
        }

        @Test
        void recordsOnlySafeAuditColumnsForCompletedProbeResults() {
            infrastructureProperties.getVerification().getAudit().setReuseHours(12);
            service.record(
                    resolved("safe-host-a", "secret-a"),
                    record(),
                    result("REACHABLE", null, true),
                    "verification-job", 7L);

            ArgumentCaptor<InfrastructureConnectionVerificationAudit> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionVerificationAudit.class);
            verify(mapper).insert(captor.capture());
            InfrastructureConnectionVerificationAudit audit = captor.getValue();
            assertEquals("source-synthetic", audit.getSourceKey());
            assertEquals("MYSQL", audit.getProductType());
            assertEquals("REACHABLE", audit.getConnectivityStatus());
            assertEquals(Long.valueOf(7L), audit.getInitiatedBy());
            assertEquals("verification-job", audit.getJobId());
            assertEquals(LocalDateTime.of(2026, 7, 28, 12, 0), audit.getReuseExpiresAt());
            assertFalse(audit.toString().contains("secret-a"));
            assertFalse(audit.toString().contains("safe-host-a"));
        }

        @Test
        void mapperFailureDoesNotBlockTheLiveVerificationResult() {
            doThrow(new RuntimeException("synthetic database failure"))
                    .when(mapper).insert(any(InfrastructureConnectionVerificationAudit.class));

            assertDoesNotThrow(() -> service.record(
                    resolved("safe-host-a", "secret-a"), record(),
                    result("REACHABLE", null, true), "verification-job", 7L));
        }

        @Test
        void restoresOnlyAReusableCompletedAuditConclusion() {
            InfrastructureConnectionVerificationAudit audit =
                    new InfrastructureConnectionVerificationAudit();
            audit.setConnectivityStatus("UNREACHABLE");
            audit.setReasonCode("TARGET_UNREACHABLE");
            audit.setLatencyMs(23L);
            audit.setVerifiedAt(LocalDateTime.of(2026, 7, 28, 0, 0));
            audit.setReuseExpiresAt(LocalDateTime.of(2026, 7, 29, 0, 0));
            when(mapper.selectLatestReusable(any(), any(), any())).thenReturn(audit);

            InfrastructureVerificationAuditService.RestoredVerification restored = service
                    .restore(resolved("safe-host-a", "secret-a"),
                            Instant.parse("2026-07-28T01:00:00Z"))
                    .orElseThrow(AssertionError::new);

            assertEquals("UNREACHABLE", restored.getConnectivityStatus());
            assertEquals("TARGET_UNREACHABLE", restored.getReasonCode());
            assertEquals(Long.valueOf(23L), restored.getLatencyMs());
            assertEquals(Instant.parse("2026-07-28T00:00:00Z"), restored.getVerifiedAt());
            assertEquals(Instant.parse("2026-07-29T00:00:00Z"), restored.getReusableUntil());
        }

        @Test
        void ignoresUnexpectedAuditStatusesAndMapperFailures() {
            InfrastructureConnectionVerificationAudit audit =
                    new InfrastructureConnectionVerificationAudit();
            audit.setConnectivityStatus("NOT_VERIFIED");
            when(mapper.selectLatestReusable(any(), any(), any())).thenReturn(audit);
            assertFalse(service.restore(resolved("safe-host-a", "secret-a"),
                    Instant.parse("2026-07-28T01:00:00Z")).isPresent());

            when(mapper.selectLatestReusable(any(), any(), any()))
                    .thenThrow(new RuntimeException("synthetic database failure"));
            assertFalse(service.restore(resolved("safe-host-a", "secret-a"),
                    Instant.parse("2026-07-28T01:00:00Z")).isPresent());
        }

        @Test
        void historyReturnsOnlySafeOutcomeFieldsAndFailsOpen() {
            InfrastructureConnectionVerificationAudit audit =
                    new InfrastructureConnectionVerificationAudit();
            audit.setSourceKey("must-not-leak-source-key");
            audit.setTargetFingerprint("must-not-leak-fingerprint");
            audit.setEnvironment("uat");
            audit.setProviderType("ALIYUN_MSE");
            audit.setProductType("MYSQL");
            audit.setConnectivityStatus("REACHABLE");
            audit.setReasonCode("READ_ONLY_QUERY_SUCCEEDED");
            audit.setLatencyMs(17L);
            audit.setVerifiedAt(LocalDateTime.of(2026, 7, 28, 0, 0));
            audit.setJobId("must-not-leak-job-id");
            audit.setInitiatedBy(7L);
            when(mapper.selectHistory("source-synthetic", 100))
                    .thenReturn(Collections.singletonList(audit));

            InfrastructureVerificationHistoryResultVO result =
                    service.history("source-synthetic");

            assertEquals("AVAILABLE", result.getStatus());
            assertEquals(null, result.getReasonCode());
            List<InfrastructureConnectionVerificationHistoryVO> history = result.getRecords();
            assertEquals(1, history.size());
            InfrastructureConnectionVerificationHistoryVO item = history.get(0);
            assertEquals("REACHABLE", item.getConnectivityStatus());
            assertEquals("READ_ONLY_QUERY_SUCCEEDED", item.getReasonCode());
            assertEquals(Long.valueOf(17L), item.getLatencyMs());
            assertEquals(Instant.parse("2026-07-28T00:00:00Z"), item.getVerifiedAt());
            assertEquals("ALIYUN_MSE / uat / MYSQL", item.getSourceLabel());
            assertFalse(item.toString().contains("must-not-leak-source-key"));
            assertFalse(item.toString().contains("must-not-leak-fingerprint"));
            assertFalse(item.toString().contains("must-not-leak-job-id"));

            when(mapper.selectHistory("source-synthetic", 100))
                    .thenThrow(new RuntimeException("synthetic database failure"));
            InfrastructureVerificationHistoryResultVO unavailable =
                    service.history("source-synthetic");
            assertEquals("STORAGE_UNAVAILABLE", unavailable.getStatus());
            assertEquals("VERIFICATION_AUDIT_STORAGE_UNAVAILABLE", unavailable.getReasonCode());
            assertTrue(unavailable.getRecords().isEmpty());
        }

        @Test
        void historyDistinguishesMissingHmacConfigurationFromAnEmptyHistory() {
            InfrastructureAuditProperties auditProperties = new InfrastructureAuditProperties();
            InfrastructureVerificationAuditService unconfigured =
                    new InfrastructureVerificationAuditService(
                            mapper, new InfrastructureAuditDigestService(auditProperties),
                            infrastructureProperties,
                            Clock.fixed(Instant.parse("2026-07-28T00:00:00Z"), ZoneOffset.UTC));

            InfrastructureVerificationHistoryResultVO result =
                    unconfigured.history("source-synthetic");

            assertEquals("NOT_CONFIGURED", result.getStatus());
            assertEquals("VERIFICATION_AUDIT_HMAC_NOT_CONFIGURED", result.getReasonCode());
            assertTrue(result.getRecords().isEmpty());
            verify(mapper, never()).selectHistory(any(), any(Integer.class));
        }

        @Test
        void cleanupUsesConfiguredRetentionAndBoundedBatchAndFailsOpen() {
            infrastructureProperties.getVerification().getAudit().setRetentionDays(90);
            infrastructureProperties.getVerification().getAudit().setCleanupBatchSize(500);

            service.cleanupExpired(Instant.parse("2026-07-28T00:00:00Z"));

            verify(mapper).deleteExpired(eq(LocalDateTime.of(2026, 4, 29, 0, 0)), eq(500));

            doThrow(new RuntimeException("synthetic database failure"))
                    .when(mapper).deleteExpired(any(LocalDateTime.class), eq(500));
            assertDoesNotThrow(() -> service.cleanupExpired(
                    Instant.parse("2026-07-28T00:00:00Z")));
        }

        private ConnectionVerificationResult result(
                String status, String reasonCode, boolean completedByVerifier) {
            return ConnectionVerificationResult.builder()
                    .connectivityStatus(status)
                    .reasonCode(reasonCode)
                    .verifiedAt(Instant.parse("2026-07-28T00:00:00Z"))
                    .latencyMs(10L)
                    .message("synthetic")
                    .completedByVerifier(completedByVerifier)
                    .build();
        }

        private ResolvedInfrastructureConnection resolved(String target, String password) {
            SourceLocator source = new SourceLocator(
                    "infra-synthetic", "source-synthetic", "region", "instance", "instance-name",
                    "namespace-id", "namespace", "group", "data-id", "yaml", "DATABASE", "MYSQL");
            Map<String, String> safeFields = new LinkedHashMap<>();
            safeFields.put("host", target);
            safeFields.put("username", "safe-user");
            Map<String, String> secretFields = new LinkedHashMap<>();
            secretFields.put("password", password);
            return new ResolvedInfrastructureConnection(
                    source, "synthetic", target, "safe-user", SecretState.AVAILABLE, "SUCCESS", null,
                    safeFields, secretFields, Collections.emptyMap());
        }

        private InfrastructureConnectionVO record() {
            return InfrastructureConnectionVO.builder()
                    .connectionId("infra-synthetic")
                    .environment("uat")
                    .providerType("ALIYUN_MSE")
                    .productType("MYSQL")
                    .build();
        }
    }


    // ──── InfrastructureVerificationAuditRetentionSchedulerTest ────

    static class InfrastructureVerificationAuditRetentionSchedulerTest {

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


    // ──── InfrastructureConnectionResourceCountServiceTest ────

    /**
     * 连接→资源关联计数的<b>读侧</b>契约（Task 11）。
     *
     * <p>这里锁的核心是<b>权限判断</b>：这个数字横跨两个权限域——
     * 键是连接（{@code infra:connection:view} 的地盘），量的是资源
     * （{@code infra:resource-locator:view} 的地盘）。</p>
     */
    static class InfrastructureConnectionResourceCountServiceTest {

        private static final String CONNECTION_VIEW = "infra:connection:view";
        private static final String RESOURCE_VIEW = "infra:resource-locator:view";

        private final InfrastructureConnectionResourceCountMapper mapper =
                mock(InfrastructureConnectionResourceCountMapper.class);
        private final InfrastructureSecurityContext securityContext =
                mock(InfrastructureSecurityContext.class);

        private final InfrastructureConnectionResourceCountService service =
                new InfrastructureConnectionResourceCountService(mapper, securityContext,
                        new InfrastructureCatalogRuntime(new MockEnvironment()));

        private void loginWith(String... permissions) {
            Set<String> granted = new HashSet<String>(Arrays.asList(permissions));
            when(securityContext.currentUser()).thenReturn(new InfraUser(7L, "tester", granted));
        }

        private static InfrastructureConnectionResourceCountProjection row(String id, Long count) {
            InfrastructureConnectionResourceCountProjection projection =
                    new InfrastructureConnectionResourceCountProjection();
            projection.setConnectionId(id);
            projection.setResourceCount(count);
            return projection;
        }

        // ===================== 权限判断 =====================

        /**
         * <b>只有连接查看权 ≠ 能看到资源基数。</b>
         *
         * <p>物化表存的是<b>全量</b>计数，不含资源侧的行级授权裁剪
         * （{@code TrustedLocationFilter} 按每个用户的 allowedCatalogLocations 逐条比对
         * provider/env/region/instance/namespace/group/dataId/resourceType，每人一份，
         * 无法预聚合成一列数）。把它发给只有连接权的用户，等于隔着权限边界告诉他
         * 「这条连接底下挂着 38 个资源对象」——那正是 Task 7 记过的
         * 「无连接查看权的用户可枚举连接维度分布」的镜像，也是 Task 8c 把 RESOURCE
         * 挡在统一搜索可读白名单外的同一处缺口。</p>
         *
         * <p>关键是<b>降级方式</b>：返回空而不是抛异常——他仍然看得到连接列表，
         * 只是没有那个数字。把整个列表接口挡掉才是错的（他本就有权看连接）。</p>
         */
        @Test
        void connectionViewAloneDoesNotRevealResourceCardinality() {
            loginWith(CONNECTION_VIEW);

            assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
            verifyNoInteractions(mapper);
        }

        /** 有资源域查看权才给数——这个数量的是资源，权限就该由资源域决定。 */
        @Test
        void resourceLocatorViewIsWhatUnlocksTheCount() {
            loginWith(CONNECTION_VIEW, RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                    .thenReturn(Arrays.asList(row("c1", 38L), row("c2", 0L)));

            Map<String, Long> counts =
                    service.countsByConnectionId("v1", Arrays.asList("c1", "c2"));

            assertEquals(Long.valueOf(38L), counts.get("c1"));
            assertEquals(Long.valueOf(0L), counts.get("c2"));
        }

        /** 未登录 fail-closed。 */
        @Test
        void anonymousGetsNothing() {
            when(securityContext.currentUser()).thenReturn(null);

            assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
            verifyNoInteractions(mapper);
        }

        /** 权限集合为 null 不得抛 NPE——宿主实现可能返回没有权限集的用户。 */
        @Test
        void aUserWithNullPermissionsFailsClosedInsteadOfThrowing() {
            when(securityContext.currentUser()).thenReturn(new InfraUser(7L, "tester", null));

            assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
            verifyNoInteractions(mapper);
        }

        // ===================== origin 口径 =====================

        /**
         * <b>计数表的 origin 是 REAL/E2E，不是连接投影的 "DEFAULT"。</b>
         *
         * <p>两张表的 {@code catalog_origin} 是两个互不相干的命名空间：
         * {@code infra_connection_search_doc} 用 {@code CONNECTION_CATALOG_ORIGIN = "DEFAULT"}，
         * 而计数表继承自 {@code infra_resource_catalog} 的 REAL / E2E。
         * 顺手拿连接侧那个常量传进来，查询会<b>一行都匹配不到</b>——
         * 不报错，只是每条连接的计数都变成「不知道」。</p>
         */
        @Test
        void countOriginComesFromTheCatalogRuntimeNotTheConnectionProjectionOrigin() {
            loginWith(RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                    .thenReturn(Collections.<InfrastructureConnectionResourceCountProjection>emptyList());

            service.countsByConnectionId("v1", Collections.singletonList("c1"));

            ArgumentCaptor<String> origin = ArgumentCaptor.forClass(String.class);
            org.mockito.Mockito.verify(mapper).selectByConnectionIds(
                    origin.capture(), eq("v1"), anyList());
            assertEquals("REAL", origin.getValue(),
                    "计数表的 origin 必须取自 InfrastructureCatalogRuntime（REAL/E2E），"
                            + "不是连接投影的 DEFAULT——传错会静默查不到任何行");
        }

        // ===================== 降级与入参 =====================

        /**
         * <b>计数查询失败必须降级成「没有数字」，不能让连接列表整个 500。</b>
         * 抽屉里的一个数字没有资格决定主干页面能不能打开。
         */
        @Test
        void aFailingCountQueryDegradesToNoNumbersInsteadOfBreakingTheList() {
            loginWith(RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                    .thenThrow(new IllegalStateException("boom"));

            assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
        }

        /** 空 id 集合短路——{@code in ()} 是非法 SQL，靠 catch 兜住只是把不该发的查询记成 warn。 */
        @Test
        void emptyOrBlankConnectionIdsShortCircuitWithoutQuerying() {
            loginWith(RESOURCE_VIEW);

            assertTrue(service.countsByConnectionId("v1", Collections.<String>emptyList()).isEmpty());
            assertTrue(service.countsByConnectionId("v1", null).isEmpty());
            assertTrue(service.countsByConnectionId("v1", Arrays.asList(null, "  ")).isEmpty());
            verifyNoInteractions(mapper);
        }

        /** 快照版本缺失时不查：不锁代际会退化成 connection_id 的全表扫描。 */
        @Test
        void missingSnapshotVersionShortCircuitsBecauseTheQueryWouldScanEveryGeneration() {
            loginWith(RESOURCE_VIEW);

            assertTrue(service.countsByConnectionId(null, Collections.singletonList("c1")).isEmpty());
            assertTrue(service.countsByConnectionId("   ", Collections.singletonList("c1")).isEmpty());
            verifyNoInteractions(mapper);
        }

        /** id 去重后下推——同一页不会有重复连接，但调用方传什么不该由本类假设。 */
        @Test
        void connectionIdsAreDeduplicatedBeforeBeingPushedDown() {
            loginWith(RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                    .thenReturn(Collections.<InfrastructureConnectionResourceCountProjection>emptyList());

            service.countsByConnectionId("v1", Arrays.asList("c1", "c1", null, "c2"));

            ArgumentCaptor<List<String>> ids = captor();
            org.mockito.Mockito.verify(mapper).selectByConnectionIds(
                    anyString(), anyString(), ids.capture());
            assertEquals(Arrays.asList("c1", "c2"), ids.getValue());
        }

        /**
         * mapper 返回的脏行（null 行 / null id / null 计数）一律跳过而不是塞进 map。
         * 塞进去的话，「0 项」与「不知道」会在前端合流——那是两件事。
         */
        @Test
        void dirtyProjectionRowsAreSkippedSoUnknownNeverMasqueradesAsZero() {
            loginWith(RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList()))
                    .thenReturn(Arrays.asList(null, row(null, 3L), row("c2", null), row("c3", 5L)));

            Map<String, Long> counts =
                    service.countsByConnectionId("v1", Arrays.asList("c1", "c2", "c3"));

            assertEquals(Collections.singletonMap("c3", 5L), counts);
            assertNull(counts.get("c2"), "计数为 null 的行不该以 0 的形态出现");
        }

        /** mapper 返回 null 视同无命中，不 NPE。 */
        @Test
        void aNullResultSetIsTreatedAsNoCounts() {
            loginWith(RESOURCE_VIEW);
            when(mapper.selectByConnectionIds(anyString(), anyString(), anyList())).thenReturn(null);

            assertTrue(service.countsByConnectionId("v1", Collections.singletonList("c1")).isEmpty());
        }

        @SuppressWarnings("unchecked")
        private static ArgumentCaptor<List<String>> captor() {
            return (ArgumentCaptor<List<String>>) (ArgumentCaptor<?>)
                    ArgumentCaptor.forClass(List.class);
        }
    }


    // ──── InfrastructureSnapshotRetentionServiceTest ────

    static class InfrastructureSnapshotRetentionServiceTest {

        private static final Instant NOW = Instant.parse("2026-08-07T00:00:00Z");

        private InfrastructureConnectionSnapshotMapper connectionSnapshotMapper;
        private InfrastructureResourceStructureSnapshotMapper structureSnapshotMapper;
        private InfrastructureModuleProperties infrastructureProperties;
        private InfrastructureSnapshotRetentionService service;

        @BeforeEach
        void setUp() {
            connectionSnapshotMapper = mock(InfrastructureConnectionSnapshotMapper.class);
            structureSnapshotMapper = mock(InfrastructureResourceStructureSnapshotMapper.class);
            infrastructureProperties = new InfrastructureModuleProperties();
            service = new InfrastructureSnapshotRetentionService(
                    connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
        }

        @Test
        void constructorRequiresMappersAndSnapshotConfiguration() {
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureSnapshotRetentionService(
                            null, structureSnapshotMapper, infrastructureProperties));
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureSnapshotRetentionService(
                            connectionSnapshotMapper, null, infrastructureProperties));
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureSnapshotRetentionService(
                            connectionSnapshotMapper, structureSnapshotMapper, null));
        }

        @Test
        void constructorValidatesSnapshotRetentionConfiguration() {
            infrastructureProperties.getSnapshots().setKeepLatestSnapshots(0);

            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureSnapshotRetentionService(
                            connectionSnapshotMapper, structureSnapshotMapper,
                            infrastructureProperties));
        }

        @Test
        void keepsEveryRecordWhenNoSnapshotExceedsTheRetentionWindow() {
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.emptyList());

            service.cleanup(NOW);

            verify(connectionSnapshotMapper).selectExpiredSnapshotIds(50);
            verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
            verify(structureSnapshotMapper).selectObsoleteStructureIds(2, 500);
            verify(structureSnapshotMapper, never()).deleteStructureByIds(any());
        }

        @Test
        void deletesOnlyRecordsBeyondTheLatestKeptSnapshots() {
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Arrays.asList(11L, 12L));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.emptyList());

            service.cleanup(NOW);

            verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));
        }

        @Test
        void splitsOversizedRecordDeletionIntoConfiguredBatches() {
            infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
            InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                    connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Arrays.asList(11L, 12L, 13L, 14L, 15L));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                    .thenReturn(Collections.emptyList());

            batched.cleanup(NOW);

            verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));
            verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(Arrays.asList(13L, 14L));
            verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(
                    Collections.singletonList(15L));
            verify(connectionSnapshotMapper, times(3)).deleteRecordsBySnapshotIds(any());
        }

        /** 2.0.212：facet 阶段两试皆败（数据面不可用）→ 本轮短路，不再跑结构/记录阶段。 */
        @Test
        void facetOutageShortCircuitsRemainingPhases() throws Exception {
            io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
            InfrastructureSnapshotRetentionService withFacets =
                    new InfrastructureSnapshotRetentionService(connectionSnapshotMapper,
                            structureSnapshotMapper, facetMapper, infrastructureProperties);
            java.lang.reflect.Field delay = InfrastructureSnapshotRetentionService.class
                    .getDeclaredField("phaseRetryDelayMillis");
            delay.setAccessible(true);
            delay.setLong(withFacets, 0L);
            when(connectionSnapshotMapper.selectExpiredSnapshotVersions(50))
                    .thenThrow(new RuntimeException("connection refused"));

            withFacets.cleanup(NOW);

            verify(connectionSnapshotMapper, times(2)).selectExpiredSnapshotVersions(50);
            verify(structureSnapshotMapper, never()).selectObsoleteStructureIds(org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyInt());
            verify(connectionSnapshotMapper, never()).selectExpiredSnapshotIds(org.mockito.ArgumentMatchers.anyInt());
        }

        /** 2.0.211：阶段失败（多为 5s 选择超时）在短延迟后重试一次。 */
        @Test
        void transientSelectionFailureIsRetriedOnce() throws Exception {
            io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
            InfrastructureSnapshotRetentionService withFacets =
                    new InfrastructureSnapshotRetentionService(connectionSnapshotMapper,
                            structureSnapshotMapper, facetMapper, infrastructureProperties);
            java.lang.reflect.Field delay = InfrastructureSnapshotRetentionService.class
                    .getDeclaredField("phaseRetryDelayMillis");
            delay.setAccessible(true);
            delay.setLong(withFacets, 0L);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(connectionSnapshotMapper.selectExpiredSnapshotVersions(50))
                    .thenThrow(new RuntimeException("statement timeout"))
                    .thenReturn(Collections.singletonList("v1"));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.emptyList());

            withFacets.cleanup(NOW);

            verify(connectionSnapshotMapper, times(2)).selectExpiredSnapshotVersions(50);
            verify(facetMapper).deleteBySnapshotVersions(Collections.singletonList("v1"));
        }

        /**
         * 2.0.210：结构快照保留阶段在维护事务内执行并先 SET LOCAL 120s——
         * 连接级 5s 超时下该全表窗口排序每轮必失败（facet/record 同轮成功可证非冻结）。
         */
        @Test
        void structureRetentionRunsInsideMaintenanceTransaction() throws Exception {
            io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
            org.springframework.transaction.support.TransactionTemplate template =
                    mock(org.springframework.transaction.support.TransactionTemplate.class);
            when(template.execute(org.mockito.ArgumentMatchers
                            .<org.springframework.transaction.support.TransactionCallback<Object>>any()))
                    .thenAnswer(invocation -> ((org.springframework.transaction.support.TransactionCallback<?>)
                            invocation.getArgument(0)).doInTransaction(
                            mock(org.springframework.transaction.TransactionStatus.class)));
            InfrastructureSnapshotRetentionService withTx =
                    new InfrastructureSnapshotRetentionService(connectionSnapshotMapper,
                            structureSnapshotMapper, facetMapper, infrastructureProperties);
            java.lang.reflect.Field field = InfrastructureSnapshotRetentionService.class
                    .getDeclaredField("maintenanceTransactionTemplate");
            field.setAccessible(true);
            field.set(withTx, template);

            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.singletonList(9L));
            when(structureSnapshotMapper.deleteStructureByIds(any()))
                    .thenReturn(1);

            withTx.cleanup(NOW);

            verify(structureSnapshotMapper).setMaintenanceStatementTimeout();
            verify(structureSnapshotMapper).deleteStructureByIds(Collections.singletonList(9L));
        }

        /** 2.0.220：失败日志只取最深 cause（MyBatis 顶层消息含 SQL，不能整条入日志）。 */
        @Test
        void rootCauseSummaryUsesOnlyTheDeepestCauseMessage() {
            RuntimeException wrapped = new RuntimeException(
                    "### SQL: select id from secret_table",
                    new java.sql.SQLException("canceling statement due to statement timeout"));

            assertEquals("canceling statement due to statement timeout",
                    InfrastructureSnapshotRetentionService.rootCauseSummary(wrapped));
            assertEquals("(no message)",
                    InfrastructureSnapshotRetentionService.rootCauseSummary(new RuntimeException()));
        }

        /**
         * 2.0.190：facet 值域随快照版本累积——保留窗口外的旧版本必须一并清理；
         * 单批失败只告警不阻断（下一小时周期重试）。
         */
        @Test
        void deletesFacetValuesOfExpiredSnapshotVersionsInBatches() {
            infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
            io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
            InfrastructureSnapshotRetentionService withFacets =
                    new InfrastructureSnapshotRetentionService(connectionSnapshotMapper,
                            structureSnapshotMapper, facetMapper, infrastructureProperties);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(connectionSnapshotMapper.selectExpiredSnapshotVersions(50))
                    .thenReturn(Arrays.asList("v1", "v2", "v3"));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                    .thenReturn(Collections.emptyList());

            withFacets.cleanup(NOW);

            verify(facetMapper).deleteBySnapshotVersions(Arrays.asList("v1", "v2"));
            verify(facetMapper).deleteBySnapshotVersions(Collections.singletonList("v3"));
            verify(facetMapper, times(2)).deleteBySnapshotVersions(any());
        }

        @Test
        void facetRetentionFailureNeverPropagates() throws Exception {
            io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper facetMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper.class);
            InfrastructureSnapshotRetentionService withFacets =
                    new InfrastructureSnapshotRetentionService(connectionSnapshotMapper,
                            structureSnapshotMapper, facetMapper, infrastructureProperties);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(connectionSnapshotMapper.selectExpiredSnapshotVersions(50))
                    .thenReturn(Collections.singletonList("v1"));
            java.lang.reflect.Field retryDelay = InfrastructureSnapshotRetentionService.class
                    .getDeclaredField("phaseRetryDelayMillis");
            retryDelay.setAccessible(true);
            retryDelay.setLong(withFacets, 0L);
            when(facetMapper.deleteBySnapshotVersions(any()))
                    .thenThrow(new RuntimeException("synthetic facet failure"));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.emptyList());

            assertDoesNotThrow(() -> withFacets.cleanup(NOW));
        }

        @Test
        void deletesObsoleteStructureVersionsUntilNoneRemain() {
            infrastructureProperties.getSnapshots().setCleanupBatchSize(3);
            InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                    connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 3))
                    .thenReturn(Arrays.asList(1L, 2L, 3L))
                    .thenReturn(Arrays.asList(4L, 5L));

            batched.cleanup(NOW);

            verify(structureSnapshotMapper, times(2)).selectObsoleteStructureIds(2, 3);
            verify(structureSnapshotMapper).deleteStructureByIds(Arrays.asList(1L, 2L, 3L));
            verify(structureSnapshotMapper).deleteStructureByIds(Arrays.asList(4L, 5L));
            verify(structureSnapshotMapper, times(2)).deleteStructureByIds(any());
        }

        @Test
        void failedRecordBatchNeverInterruptsTheRemainingBatches() {
            infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
            InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                    connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Arrays.asList(11L, 12L, 13L));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                    .thenReturn(Collections.emptyList());
            doThrow(new RuntimeException("synthetic database failure"))
                    .when(connectionSnapshotMapper)
                    .deleteRecordsBySnapshotIds(Arrays.asList(11L, 12L));

            assertDoesNotThrow(() -> batched.cleanup(NOW));

            verify(connectionSnapshotMapper).deleteRecordsBySnapshotIds(
                    Collections.singletonList(13L));
        }

        @Test
        void snapshotSelectionFailureStillCleansStructureSnapshots() throws Exception {
            java.lang.reflect.Field retryDelay = InfrastructureSnapshotRetentionService.class
                    .getDeclaredField("phaseRetryDelayMillis");
            retryDelay.setAccessible(true);
            retryDelay.setLong(service, 0L);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenThrow(new RuntimeException("synthetic database failure"));
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Collections.singletonList(9L));

            assertDoesNotThrow(() -> service.cleanup(NOW));

            verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
            verify(structureSnapshotMapper).deleteStructureByIds(Collections.singletonList(9L));
        }

        @Test
        void structureDeleteFailureStopsTheStructureLoopWithoutThrowing() {
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50))
                    .thenReturn(Collections.emptyList());
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500))
                    .thenReturn(Arrays.asList(1L, 2L));
            doThrow(new RuntimeException("synthetic database failure"))
                    .when(structureSnapshotMapper).deleteStructureByIds(any());

            assertDoesNotThrow(() -> service.cleanup(NOW));

            verify(structureSnapshotMapper, times(1)).selectObsoleteStructureIds(2, 500);
        }

        @Test
        void nullRunInstantSkipsTheWholeCleanup() {
            service.cleanup(null);

            verify(connectionSnapshotMapper, never()).selectExpiredSnapshotIds(anyInt());
            verify(structureSnapshotMapper, never())
                    .selectObsoleteStructureIds(anyInt(), anyInt());
        }

        @Test
        void snapshotRetentionConfigurationRejectsOutOfRangeValues() {
            InfrastructureModuleProperties.Snapshots snapshots = new InfrastructureModuleProperties.Snapshots();
            assertDoesNotThrow(snapshots::validate);

            snapshots.setKeepLatestSnapshots(0);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setKeepLatestSnapshots(1001);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setKeepLatestSnapshots(50);

            snapshots.setKeepStructureVersions(0);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setKeepStructureVersions(11);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setKeepStructureVersions(2);

            snapshots.setCleanupBatchSize(0);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setCleanupBatchSize(5001);
            assertThrows(IllegalArgumentException.class, snapshots::validate);
            snapshots.setCleanupBatchSize(500);
            assertDoesNotThrow(snapshots::validate);
        }

        @Test
        void cleanupToleratesNullMapperResults() {
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50)).thenReturn(null);
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 500)).thenReturn(null);

            assertDoesNotThrow(() -> service.cleanup(NOW));

            verify(connectionSnapshotMapper, never()).deleteRecordsBySnapshotIds(any());
            verify(structureSnapshotMapper, never()).deleteStructureByIds(any());
        }

        @Test
        void everyRecordDeletionBatchRespectsTheConfiguredSize() {
            infrastructureProperties.getSnapshots().setCleanupBatchSize(2);
            InfrastructureSnapshotRetentionService batched = new InfrastructureSnapshotRetentionService(
                    connectionSnapshotMapper, structureSnapshotMapper, infrastructureProperties);
            List<Long> ids = Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L, 7L);
            when(connectionSnapshotMapper.selectExpiredSnapshotIds(50)).thenReturn(ids);
            when(structureSnapshotMapper.selectObsoleteStructureIds(2, 2))
                    .thenReturn(Collections.emptyList());

            batched.cleanup(NOW);

            org.mockito.ArgumentCaptor<List<Long>> captor =
                    org.mockito.ArgumentCaptor.forClass(List.class);
            verify(connectionSnapshotMapper, times(4)).deleteRecordsBySnapshotIds(captor.capture());
            for (List<Long> batch : captor.getAllValues()) {
                org.junit.jupiter.api.Assertions.assertTrue(batch.size() <= 2);
            }
        }
    }

}

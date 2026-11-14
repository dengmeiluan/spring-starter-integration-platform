package io.github.dengmeiluan.infra.core;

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

class InfrastructureConnectionCoordinatorTest {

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

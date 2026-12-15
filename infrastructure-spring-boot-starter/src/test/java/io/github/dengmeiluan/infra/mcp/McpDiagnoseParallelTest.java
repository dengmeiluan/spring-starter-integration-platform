package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.*;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore;
import io.github.dengmeiluan.infra.core.*;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.mcp.action.McpDiagnoseResponse;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class McpDiagnoseParallelTest {
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
    private final InfrastructureTopologyQueryService topology = mock(InfrastructureTopologyQueryService.class);
    private final InfrastructureConfigSnapshotStore snapshots = mock(InfrastructureConfigSnapshotStore.class);
    private final McpToolInvoker invoker = new McpToolInvoker(
            mock(InfrastructurePlatformLinkService.class), connections, resources);
    private final McpPrincipal principal = new McpPrincipal(
            "diagnostics", Set.of("infra:connection:view", "infra:resource-locator:view", "infra:config:view"), false);

    @Test
    void envDiffStartsAllSixReadsOnVirtualThreadsWithBothContexts() {
        CountDownLatch branches = new CountDownLatch(6);
        McpCallContext context = new McpCallContext();
        InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.create();
        Runnable rendezvous = () -> {
            assertTrue(Thread.currentThread().isVirtual());
            assertSame(context, McpCallContext.current());
            assertSame(token, InfrastructureCancelContext.current());
            branches.countDown();
            await(branches);
        };
        when(connections.list(any())).thenAnswer(call -> {
            rendezvous.run();
            InfrastructureConnectionQuery query = call.getArgument(0);
            String env = query.getEnvironments().get(0);
            return page(connection("conn-" + env, env, "service"));
        });
        when(resources.search(any(), any())).thenAnswer(call -> {
            rendezvous.run();
            return new PageResult<>(0, List.of());
        });
        when(snapshots.searchConfigCoordinates(anyString(), any(), any(), anyInt())).thenAnswer(call -> {
            rendezvous.run();
            return List.of();
        });
        invoker.setConfigSnapshotStore(snapshots);
        McpCallContext previous = McpCallContext.enter(context);
        try (InfrastructureCancelContext.Scope ignored = InfrastructureCancelContext.enter(token)) {
            McpDiagnoseResponse.Data result = diagnose(principal, "env-diff",
                    Map.of("target", "service", "leftEnvironment", "qa", "rightEnvironment", "uat"));
            assertEquals(List.of("conn-qa", "conn-uat"), result.dependencies().connections().stream()
                    .map(McpDiagnoseResponse.Connection::connectionId).toList());
            assertValid("env-diff", result);
        } finally {
            McpCallContext.restore(previous);
        }
    }

    @Test
    void resourceReusesDetailAndEmbeddedScanStatesWithoutSourcesScan() {
        InfrastructureResourceDetailVO detail = detail(List.of(), List.of(
                new InfrastructureResourceScanStateVO("source-1", InfrastructureScanStatus.FAILED,
                        Instant.now(), null, 2, 4, InfrastructureCatalogErrorCode.SOURCE_TIMEOUT)));
        when(resources.detail(eq("res-1"), any(InfrastructureAccessScope.class))).thenReturn(detail);
        McpDiagnoseResponse.Data result = diagnose(principal, "resource", Map.of("resourceKey", "res-1"));
        verify(resources, times(1)).detail(eq("res-1"), any(InfrastructureAccessScope.class));
        verify(resources, never()).sources(any());
        assertEquals(1, result.dependencies().scans().size());
        assertTrue(result.findings().stream().anyMatch(f -> f.code().equals("SOURCE_SCAN_FAILED")));
        assertValid("resource", result);
    }

    @Test
    void resourceBatchesRelatedConnectionsAndFiltersScope() {
        invoker.setTopologyQueryService(topology);
        when(resources.detail(eq("res-1"), any(InfrastructureAccessScope.class), eq(List.of("qa"))))
                .thenReturn(detail(List.of(related("conn-qa"), related("conn-prod"), related("conn-hidden")), List.of()));
        InfrastructureConnectionVO visible = connection("conn-qa", "qa", "quotehub");
        InfrastructureConnectionVO prod = connection("conn-prod", "prod", "quotehub");
        InfrastructureConnectionVO hidden = connection("conn-hidden", "qa", "quotehub").toBuilder()
                .namespace("other").build();
        when(topology.connectionDefinitions(anyList())).thenReturn(List.of(visible, prod, hidden));
        McpDiagnoseResponse.Data result = diagnose(scoped(), "resource", Map.of("resourceKey", "res-1"));
        verify(topology).connectionDefinitions(List.of("conn-qa", "conn-prod", "conn-hidden"));
        verify(connections, never()).findById(anyString());
        assertEquals(List.of("conn-qa"), result.dependencies().connections().stream()
                .map(McpDiagnoseResponse.Connection::connectionId).toList());
        assertEquals(List.of("conn-qa"), result.dependencies().resources().get(0).upstreamConnections());
    }

    @Test
    void triageResolvesShortIdsInParallelAndReusesConnection() {
        CountDownLatch branches = new CountDownLatch(2);
        when(connections.findById("conn-1")).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return connection("conn-1", "qa", "service");
        });
        when(resources.detail(eq("conn-1"), any(InfrastructureAccessScope.class))).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return null;
        });
        McpDiagnoseResponse.Data result = diagnose(principal, "triage", Map.of("query", "conn-1"));
        assertEquals("conn-1", result.resolvedTarget());
        verify(connections, times(1)).findById("conn-1");
        verify(connections, never()).list(any());
        assertValid("triage", result);
    }

    @Test
    void triageConfigAndAppSearchOverlap() {
        CountDownLatch branches = new CountDownLatch(2);
        invoker.setConfigSnapshotStore(snapshots);
        invoker.setTopologyQueryService(topology);
        when(snapshots.searchConfigCoordinates(anyString(), any(), any(), anyInt())).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return List.of();
        });
        when(topology.appDependencies(eq("quotehub"), any(), any())).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return Map.of();
        });
        assertValid("triage", diagnose(principal, "triage", Map.of("query", "quotehub")));
    }

    @Test
    void connectionImpactAndFreshnessOverlapAndReuseSnapshotVersion() {
        CountDownLatch branches = new CountDownLatch(2);
        InfrastructureConnectionScanFreshnessService freshness = mock(InfrastructureConnectionScanFreshnessService.class);
        invoker.setTopologyQueryService(topology);
        invoker.setScanFreshnessService(freshness);
        when(connections.findById("conn-1")).thenReturn(
                connection("conn-1", "qa", "service").toBuilder().snapshotVersion("snapshot-1").build());
        when(topology.connectionReverseImpact(eq("conn-1"), any(), any())).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return Map.of("affectedApps", List.of("quotehub"));
        });
        when(freshness.freshnessByConnectionId("snapshot-1", List.of("conn-1"), true)).thenAnswer(call -> {
            branches.countDown();
            await(branches);
            return Map.of("conn-1", Map.of("status", "FAILED"));
        });
        McpDiagnoseResponse.Data result = diagnose(principal, "connection", Map.of("connectionId", "conn-1"));
        verify(connections, times(1)).findById("conn-1");
        verify(connections, never()).list(any());
        assertEquals(List.of("quotehub"), result.dependencies().services());
        assertEquals("FAILED", result.dependencies().scans().get(0).status());
        assertValid("connection", result);
    }

    @Test
    void blastRadiusUsesSingleBatchImpactAndPreservesAppsAndConfigs() {
        invoker.setTopologyQueryService(topology);
        when(resources.detail(eq("res-1"), any(InfrastructureAccessScope.class)))
                .thenReturn(detail(List.of(related("conn-1"), related("conn-2")), List.of()));
        when(topology.connectionDefinitions(anyList())).thenReturn(List.of(
                connection("conn-1", "qa", "quotehub"), connection("conn-2", "qa", "quotehub")));
        when(topology.connectionsReverseImpact(eq(List.of("conn-1", "conn-2")), any(), any()))
                .thenReturn(Map.of("affectedApps", List.of("quotehub-admin", "quotehub-backend"),
                        "referencingConfigs", List.of(Map.of("namespaceId", "ns-qa", "group", "quotehub", "dataId", "db.yaml"))));
        McpDiagnoseResponse.Data result = diagnose(principal, "blast-radius", Map.of("target", "res-1"));
        verify(topology).connectionsReverseImpact(eq(List.of("conn-1", "conn-2")), any(), any());
        verify(topology, never()).connectionReverseImpact(anyString(), any(), any());
        assertEquals(List.of("quotehub-admin", "quotehub-backend"), result.dependencies().services());
        assertEquals("db.yaml", result.dependencies().configurations().get(0).dataId());
        assertValid("blast-radius", result);
    }

    @Test
    void serviceFallbackDiscoversAmbiguousNamesAndUsesFirstExactNextCall() {
        invoker.setTopologyQueryService(topology);
        invoker.setConfigSnapshotStore(snapshots);
        when(topology.appDependencies(anyString(), any(), any())).thenReturn(Map.of("configs", List.of(), "connections", List.of()));
        when(snapshots.searchConfigCoordinates(eq("quotehub"), any(), any(), anyInt())).thenReturn(List.of(
                hit("qa", "ns-qa", "DEFAULT_GROUP", "quotehub-backend.yaml"),
                hit("qa", "ns-qa", "DEFAULT_GROUP", "quotehub-admin.yaml")));
        McpDiagnoseResponse.Data result = diagnose(principal, "service", Map.of("serviceId", "quotehub"));
        assertEquals("AMBIGUOUS", result.status());
        assertEquals(2, result.candidates().size());
        assertEquals(result.candidates().get(0).get("serviceId"), result.nextCall().arguments().get("serviceId"));
        assertNotEquals("quotehub", result.nextCall().arguments().get("serviceId"));
        assertValid("service", result);
    }

    @Test
    void parallelTriageAndConnectionDiagnoseDegradeBestEffortWhenSecondaryBranchThrows() {
        InfrastructureConnectionScanFreshnessService freshness = mock(InfrastructureConnectionScanFreshnessService.class);
        invoker.setTopologyQueryService(topology);
        invoker.setConfigSnapshotStore(snapshots);
        invoker.setScanFreshnessService(freshness);

        // 1. triage preserves config hits when parallel appDependencies throws
        when(snapshots.searchConfigCoordinates(eq("redis-alert"), any(), any(), anyInt()))
                .thenReturn(List.of(hit("qa", "ns-qa", "DEFAULT_GROUP", "redis-alert.yaml")));
        when(topology.appDependencies(eq("redis-alert"), any(), any()))
                .thenThrow(new IllegalStateException("topology store down"));
        McpDiagnoseResponse.Data triageResult = diagnose(principal, "triage", Map.of("query", "redis-alert"));
        assertEquals(1, triageResult.dependencies().configurations().size());
        assertValid("triage", triageResult);
        verify(topology, times(1)).appDependencies(eq("redis-alert"), any(), any());

        // 2. diagnoseConnection succeeds when parallel scanFreshnessService throws
        InfrastructureConnectionVO row = connection("conn-fresh-err", "qa", "quotehub");
        when(connections.findById("conn-fresh-err")).thenReturn(row);
        when(topology.connectionReverseImpact(eq("conn-fresh-err"), any(), any()))
                .thenReturn(Map.of("affectedApps", List.of("quotehub-api")));
        when(freshness.freshnessByConnectionId(any(), eq(List.of("conn-fresh-err")), eq(true)))
                .thenThrow(new IllegalStateException("freshness cache timeout"));
        McpDiagnoseResponse.Data connResult = diagnose(principal, "connection", Map.of("connectionId", "conn-fresh-err"));
        assertEquals(List.of("quotehub-api"), connResult.dependencies().services());
        assertValid("connection", connResult);
    }

    @Test
    void serviceFallbackRunsInParallelAndIncludesOnlyAuthorizedCatalogHits() {
        CountDownLatch branches = new CountDownLatch(2);
        invoker.setConfigSnapshotStore(snapshots);
        when(snapshots.searchConfigCoordinates(eq("quotehub"), eq(List.of("qa")), eq(List.of("ns-qa")), anyInt()))
                .thenAnswer(call -> {
                    branches.countDown();
                    await(branches);
                    return List.of(hit("qa", "ns-qa", "quotehub", "redis.yaml"),
                            hit("prod", "ns-qa", "hidden-service", "quotehub-prod.yaml"),
                            hit("qa", "other", "hidden-service", "quotehub-hidden.yaml"));
                });
        when(connections.list(any())).thenAnswer(call -> {
            InfrastructureConnectionQuery query = call.getArgument(0);
            assertEquals(List.of("qa"), query.getEnvironments());
            assertEquals(List.of("ns-qa"), query.getNamespaces());
            branches.countDown();
            await(branches);
            return page(connection("conn-1", "qa", "quotehub"), connection("hidden", "prod", "quotehub"));
        });
        McpDiagnoseResponse.Data result = diagnose(scoped(), "service", Map.of("serviceId", "quotehub"));
        assertEquals(1, result.dependencies().configurations().size());
        assertEquals(1, result.dependencies().connections().size());
        assertTrue(result.findings().stream().anyMatch(f -> f.code().equals("SERVICE_CATALOG_FALLBACK")));
        assertTrue(result.findings().stream().noneMatch(f -> f.code().equals("SERVICE_NO_TOPOLOGY_HITS")));
        assertValid("service", result);
    }

    @Test
    void serviceFallbackDoesNotReadUnauthorizedCatalogs() {
        invoker.setConfigSnapshotStore(snapshots);
        McpPrincipal configOnly = new McpPrincipal("config", Set.of("infra:config:view"), false);
        diagnose(configOnly, "service", Map.of("serviceId", "quotehub"));
        verify(connections, never()).list(any());
        verify(snapshots).searchConfigCoordinates(eq("quotehub"), any(), any(), anyInt());
        reset(snapshots);
        diagnose(new McpPrincipal("connection", Set.of("infra:connection:view"), false),
                "service", Map.of("serviceId", "quotehub"));
        verifyNoInteractions(snapshots);
    }

    @Test
    void ambiguousResourceConnectionAndBlastRadiusNextCallsUseResolvedCandidates() {
        when(connections.list(any())).thenReturn(page(
                connection("conn-1", "qa", "service"), connection("conn-2", "qa", "service")));
        for (String action : List.of("connection", "blast-radius")) {
            McpDiagnoseResponse.Data result = diagnose(principal, action, Map.of("target", "service"));
            assertEquals("AMBIGUOUS", result.status());
            assertTrue(result.nextCall().arguments().containsValue("conn-1"));
        }
        when(resources.search(any(), any())).thenReturn(new PageResult<>(2, List.of(
                group("res-1"), group("res-2"))));
        when(connections.list(any())).thenReturn(page());
        McpDiagnoseResponse.Data result = diagnose(principal, "resource", Map.of("target", "orders"));
        assertEquals("res-1", result.nextCall().arguments().get("resourceKey"));
    }

    @Test
    void cancellationIsNeverSwallowedByBestEffortDiagnostics() {
        when(resources.detail(eq("res-1"), any(InfrastructureAccessScope.class)))
                .thenThrow(new CancellationException("cancelled"));
        assertThrows(CancellationException.class, () -> diagnose(principal, "resource", Map.of("resourceKey", "res-1")));
        invoker.setConfigSnapshotStore(snapshots);
        when(snapshots.searchConfigCoordinates(anyString(), any(), any(), anyInt()))
                .thenThrow(new CancellationException("cancelled"));
        assertThrows(CancellationException.class, () -> diagnose(principal, "service", Map.of("serviceId", "quotehub")));
    }

    private McpDiagnoseResponse.Data diagnose(McpPrincipal caller, String action, Map<String, Object> args) {
        return (McpDiagnoseResponse.Data) invoker.invoke(caller, McpToolRegistry.TOOL_DIAGNOSE, action, args);
    }

    private static void assertValid(String action, McpDiagnoseResponse.Data data) {
        Map<String, Object> envelope = McpStructuredContentNormalizer.wrapSuccess(action, data, null);
        new McpToolRegistry().validateOutput(McpToolRegistry.TOOL_DIAGNOSE, envelope);
        assertFalse(McpSchemaContracts.jsonNode(envelope).toString().contains(":null"));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(2, TimeUnit.SECONDS), "Independent diagnostic reads must overlap");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted");
        }
    }

    private static McpPrincipal scoped() {
        return new McpPrincipal("scoped", Set.of("infra:config:view", "infra:connection:view", "infra:resource-locator:view"),
                false, "key", List.of("infra_diagnose"), "qa-key",
                new McpCredentialPolicy(McpCredentialScope.FULL, null, Set.of("ns-qa"), Set.of("qa"), null, 0));
    }

    private static InfrastructureConnectionVO connection(String id, String env, String group) {
        return InfrastructureConnectionVO.builder().connectionId(id).displayName("redis").productType("REDIS")
                .environment(env).namespace("ns-qa").namespaceId("ns-qa").group(group).dataId("redis.yaml")
                .healthState("HEALTHY").lastVerifiedAt(Instant.now()).build();
    }

    private static InfrastructureConnectionListVO page(InfrastructureConnectionVO... rows) {
        return new InfrastructureConnectionListVO(List.of(rows), null, List.of(), null, false);
    }

    private static InfrastructureRelatedConnectionVO related(String id) {
        return new InfrastructureRelatedConnectionVO(id, id, "SELF_HOSTED");
    }

    private static InfrastructureResourceGroupVO group(String id) {
        return new InfrastructureResourceGroupVO(id, "orders", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, List.of("qa"), 1, "db", Instant.now());
    }

    private static InfrastructureResourceDetailVO detail(List<InfrastructureRelatedConnectionVO> related,
                                                         List<InfrastructureResourceScanStateVO> scans) {
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "res-1", "qa", InfrastructureProviderType.SELF_HOSTED, InfrastructureProductType.MYSQL,
                "mysql", "region", "instance", "mysql", "db", "ns-qa", "qa", "DEFAULT_GROUP", "db.yaml",
                Map.of("sourceKey", "source-1"), Instant.now());
        return new InfrastructureResourceDetailVO(group("res-1"), List.of(), List.of(loc), scans, null, List.of(), related);
    }

    private static InfrastructureConfigSnapshotStore.SnapshotHit hit(String env, String ns, String group, String dataId) {
        return new InfrastructureConfigSnapshotStore.SnapshotHit(ns, env, group, dataId);
    }
}

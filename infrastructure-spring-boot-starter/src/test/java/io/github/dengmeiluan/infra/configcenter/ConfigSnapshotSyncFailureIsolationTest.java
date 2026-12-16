package io.github.dengmeiluan.infra.configcenter;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore;
import io.github.dengmeiluan.infra.core.InfrastructureDependencyEdgeStore.DependencyEdge;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConfigSnapshotSyncFailureIsolationTest {

    @Test
    void failedAndUnlistedNamespacesKeepSnapshotsAndEdgesWhileSuccessfulEmptyNamespaceIsPruned() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:sync_isolation_" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1", "sa", "");
        var snapshots = new InfrastructureConfigSnapshotStore(dataSource, new ObjectMapper());
        var edges = new InfrastructureDependencyEdgeStore(dataSource);
        for (String namespace : List.of("healthy", "failed", "unlisted", "null-list")) {
            var row = InfrastructureConfigSnapshotStore.SnapshotRow.of(namespace, "qa", "DEFAULT_GROUP",
                    "orders.yml", "yaml", "old-md5", "enabled: true", List.of(), "", 1L);
            snapshots.upsertBatch(List.of(row));
            edges.replaceEdgesForConfig(row.coordinateKey(), List.of(new DependencyEdge("APP", "orders",
                    "APP_USES_CONFIG", "CONFIG", row.coordinateKey(), "qa", null,
                    "orders", "orders.yml", 100, "dataId")));
        }
        var source = mock(InfrastructureConfigSnapshotSyncService.NacosSnapshotSource.class);
        when(source.listNamespaces()).thenReturn(List.of(namespace("healthy"), namespace("failed"),
                namespace("null-list")));
        when(source.listAllConfigs("healthy")).thenReturn(List.of());
        when(source.listAllConfigs("failed")).thenThrow(new IllegalStateException("Nacos unavailable"));
        when(source.listAllConfigs("null-list")).thenReturn(null);

        var sync = new InfrastructureConfigSnapshotSyncService(snapshots, edges, source, List::of, null);
        try {
            var report = sync.syncIncremental();

            assertEquals(1, report.getDeleted());
            assertEquals(2, report.getFailed());
            assertNull(snapshots.findByCoordinate("healthy", "DEFAULT_GROUP", "orders.yml"));
            for (String namespace : List.of("failed", "unlisted", "null-list")) {
                assertNotNull(snapshots.findByCoordinate(namespace, "DEFAULT_GROUP", "orders.yml"));
                assertEquals(1, edges.findByTarget("CONFIG", namespace + "|DEFAULT_GROUP|orders.yml", null).size());
            }
            assertEquals(3, edges.countAll());
        } finally {
            sync.destroy();
        }
    }

    @Test
    void distributedLockRejectsConcurrentSyncAndIsReleasedAfterSourceFailure() {
        var snapshots = mock(InfrastructureConfigSnapshotStore.class);
        var source = mock(InfrastructureConfigSnapshotSyncService.NacosSnapshotSource.class);
        var provider = mock(LockProvider.class);
        var lock = mock(SimpleLock.class);
        when(provider.lock(any(LockConfiguration.class))).thenReturn(Optional.empty(), Optional.of(lock));
        when(snapshots.listMd5Index()).thenReturn(java.util.Map.of());
        when(source.listNamespaces()).thenThrow(new IllegalStateException("listing failed"));
        var sync = new InfrastructureConfigSnapshotSyncService(snapshots,
                mock(InfrastructureDependencyEdgeStore.class), source, List::of, null);
        sync.setLockProvider(provider);
        try {
            assertEquals(0, sync.syncIncremental().getScanned());
            verify(source, never()).listNamespaces();
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, sync::syncIncremental);
            verify(lock).unlock();
            assertEquals(Boolean.FALSE, sync.getSyncStatus().get("syncing"));
        } finally {
            sync.destroy();
        }
    }

    @Test
    void changedConfigFetchUsesVirtualThreadsAndCapsConcurrentRequests() {
        var snapshots = mock(InfrastructureConfigSnapshotStore.class);
        when(snapshots.listMd5Index()).thenReturn(java.util.Map.of());
        var source = mock(InfrastructureConfigSnapshotSyncService.NacosSnapshotSource.class);
        when(source.listNamespaces()).thenReturn(List.of(namespace("qa")));
        var entries = java.util.stream.IntStream.range(0, 12).mapToObj(index ->
                InfrastructureConfigEntryVO.builder().dataId("service-" + index + ".yml")
                        .group("DEFAULT_GROUP").md5("m1").build()).toList();
        when(source.listAllConfigs("qa")).thenReturn(entries);
        var active = new java.util.concurrent.atomic.AtomicInteger();
        var maximum = new java.util.concurrent.atomic.AtomicInteger();
        when(source.fetchRawConfig(any(), any(), any())).thenAnswer(invocation -> {
            org.junit.jupiter.api.Assertions.assertTrue(Thread.currentThread().isVirtual());
            int concurrent = active.incrementAndGet();
            maximum.accumulateAndGet(concurrent, Math::max);
            try {
                Thread.sleep(10);
                return InfrastructureConfigContentVO.builder().content("enabled: true").md5("m1").build();
            } finally {
                active.decrementAndGet();
            }
        });
        var sync = new InfrastructureConfigSnapshotSyncService(snapshots,
                mock(InfrastructureDependencyEdgeStore.class), source, List::of, null);
        try {
            assertEquals(12, sync.syncIncremental().getUpserted());
            org.junit.jupiter.api.Assertions.assertTrue(maximum.get() > 1);
            org.junit.jupiter.api.Assertions.assertTrue(maximum.get() <= 4);
        } finally {
            sync.destroy();
        }
    }

    private static InfrastructureConfigNamespaceVO namespace(String id) {
        return InfrastructureConfigNamespaceVO.builder().namespaceId(id).environment("qa").build();
    }
}

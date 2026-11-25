package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 陈旧来源定向刷新（2.0.159）。
 *
 * <p>钉住：prod/未知环境在触达任何 provider 之前就被拒；只扫陈旧；退避跳过；
 * dryRun 不碰中间件；限量截断如实标记。</p>
 */
class InfrastructureStaleRefreshSchedulerTest {

    private final InfrastructureModuleProperties properties =
            mock(InfrastructureModuleProperties.class);
    private final InfrastructureSourceProviderRegistry providerRegistry =
            mock(InfrastructureSourceProviderRegistry.class);
    private final InfrastructureResourceScanCoordinator coordinator =
            mock(InfrastructureResourceScanCoordinator.class);
    private final InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
    private final InfrastructureResourceScanStateMapper scanStateMapper =
            mock(InfrastructureResourceScanStateMapper.class);

    private InfrastructureResourceScanScheduler scheduler() {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setEnabled(true);
        when(properties.getResourceCatalog()).thenReturn(catalog);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        return new InfrastructureResourceScanScheduler(
                properties, providerRegistry, coordinator, runtime, scanStateMapper);
    }

    private void stubDiscovery(InfrastructureSource... sources) {
        InfrastructureSourceProvider provider = mock(InfrastructureSourceProvider.class);
        when(provider.providerType()).thenReturn(InfrastructureProviderType.NACOS);
        when(provider.discoverSources(any())).thenReturn(
                InfrastructureSourceDiscovery.success(Arrays.asList(sources), Instant.now()));
        when(providerRegistry.all()).thenReturn(Collections.singletonList(provider));
    }

    private static InfrastructureSource source(String key) {
        return InfrastructureSource.builder()
                .sourceKey(key)
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .productType(InfrastructureProductType.MYSQL)
                .build();
    }

    private static InfrastructureResourceScanState state(String key,
                                                         LocalDateTime lastSuccess,
                                                         LocalDateTime nextAttemptAfter) {
        InfrastructureResourceScanState state = new InfrastructureResourceScanState();
        state.setSourceKey(key);
        state.setLastSuccessAt(lastSuccess);
        state.setLastAttemptAt(lastSuccess);
        state.setNextAttemptAfter(nextAttemptAfter);
        state.setStatus(InfrastructureScanStatus.SUCCESS);
        return state;
    }

    private static InfrastructureScanBatch successBatch() {
        return InfrastructureScanBatch.builder()
                .status(InfrastructureScanStatus.SUCCESS)
                .resources(Collections.emptyList())
                .attemptedAt(Instant.now())
                .durationMillis(1L)
                .build();
    }

    @Test
    void productionEnvironmentIsRejectedBeforeTouchingProviders() {
        InfrastructureResourceScanScheduler scheduler = scheduler();
        InfrastructureCatalogException failure = assertThrows(InfrastructureCatalogException.class,
                () -> scheduler.refreshStaleSources(
                        new LinkedHashSet<String>(Collections.singletonList("prod")),
                        1800, 5, null, false));
        assertEquals(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN, failure.getErrorCode());
        verify(providerRegistry, never()).all();
        verify(coordinator, never()).scanAndReconcile(any(), any());
    }

    @Test
    void scansOnlyStaleSourceAndReportsReceipt() {
        InfrastructureResourceScanScheduler scheduler = scheduler();
        stubDiscovery(source("stale"), source("fresh"), source("blocked"));
        Map<String, InfrastructureResourceScanState> states =
                new LinkedHashMap<String, InfrastructureResourceScanState>();
        states.put("fresh", state("fresh", LocalDateTime.now().minusMinutes(1), null));
        states.put("blocked", state("blocked", null, LocalDateTime.now().plusMinutes(10)));
        when(scanStateMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(states.get("fresh"), states.get("blocked")));
        when(coordinator.scanAndReconcile(any(), any())).thenReturn(successBatch());

        InfrastructureStaleRefreshVO result = scheduler.refreshStaleSources(
                new LinkedHashSet<String>(Collections.singletonList("qa")), 1800, 5, null, false);

        assertEquals(1, result.getCandidates());
        assertEquals(1, result.getSelected());
        assertEquals(1, result.getRefreshed());
        assertEquals(0, result.getFailed());
        assertEquals(1, result.getSkippedFresh());
        assertEquals(1, result.getSkippedBackoff());
        assertFalse(result.isTruncated());
        assertEquals("stale", result.getRows().get(0).getSourceKey());
        assertTrue(result.getRows().get(0).isNeverScanned());
        assertEquals("SUCCESS", result.getRows().get(0).getOutcome());
        verify(coordinator, times(1)).markManualRefresh(any());
        verify(coordinator, times(1)).scanAndReconcile(any(), any());
    }

    @Test
    void dryRunPlansWithoutScanning() {
        InfrastructureResourceScanScheduler scheduler = scheduler();
        stubDiscovery(source("stale"));
        when(scanStateMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.<InfrastructureResourceScanState>emptyList());

        InfrastructureStaleRefreshVO result = scheduler.refreshStaleSources(
                new LinkedHashSet<String>(Collections.singletonList("qa")), 1800, 5, null, true);

        assertTrue(result.isDryRun());
        assertEquals(1, result.getSelected());
        assertEquals("PLANNED", result.getRows().get(0).getOutcome());
        verify(coordinator, never()).scanAndReconcile(any(), any());
    }

    @Test
    void capsSourcesAndMarksTruncated() {
        InfrastructureResourceScanScheduler scheduler = scheduler();
        stubDiscovery(source("a"), source("b"), source("c"));
        when(scanStateMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.<InfrastructureResourceScanState>emptyList());
        when(coordinator.scanAndReconcile(any(), any())).thenReturn(successBatch());

        InfrastructureStaleRefreshVO result = scheduler.refreshStaleSources(
                new LinkedHashSet<String>(Collections.singletonList("qa")), 1800, 2, null, false);

        assertEquals(3, result.getCandidates());
        assertEquals(2, result.getSelected());
        assertTrue(result.isTruncated());
        assertEquals(2, result.getRefreshed());
        verify(coordinator, times(2)).scanAndReconcile(any(), any());
    }

    @Test
    void scanFailureIsReportedNotThrown() {
        InfrastructureResourceScanScheduler scheduler = scheduler();
        stubDiscovery(source("stale"));
        when(scanStateMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.<InfrastructureResourceScanState>emptyList());
        when(coordinator.scanAndReconcile(any(), any()))
                .thenThrow(new IllegalStateException("data plane down"));

        InfrastructureStaleRefreshVO result = scheduler.refreshStaleSources(
                new LinkedHashSet<String>(Collections.singletonList("qa")), 1800, 5, null, false);

        assertEquals(1, result.getFailed());
        assertEquals(0, result.getRefreshed());
        assertEquals("FAILED", result.getRows().get(0).getOutcome());
    }
}

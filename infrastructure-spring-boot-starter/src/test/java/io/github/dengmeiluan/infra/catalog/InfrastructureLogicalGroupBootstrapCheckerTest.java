package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 启动行数校验锁（D2/R1 兜底）：汇总表与 catalog 活跃组数不一致即触发全量重建；
 * 一致不重建；目录未启用/非 REAL origin 不动。
 * 2.0.0 起：检索投影行数 ≠ 组行数即删后从 logical_group 全量重灌；一致不动。
 */
class InfrastructureLogicalGroupBootstrapCheckerTest {

    private InfrastructureResourceLogicalGroupMapper groupMapper;
    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureLogicalGroupMaintenanceService maintenance;
    private InfrastructureLogicalGroupSnapshotStore snapshotStore;
    private InfrastructureResourceSearchDocMapper docMapper;
    private InfraSearchDocMaintainer docMaintainer;
    private InfrastructureUnifiedSearchDocMapper unifiedDocMapper;
    private InfraUnifiedSearchDocMaintainer unifiedDocMaintainer;
    private InfrastructureModuleProperties properties;
    private InfrastructureCatalogRuntime runtime;

    @BeforeEach
    void setUp() {
        groupMapper = mock(InfrastructureResourceLogicalGroupMapper.class);
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        maintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
        snapshotStore = mock(InfrastructureLogicalGroupSnapshotStore.class);
        docMapper = mock(InfrastructureResourceSearchDocMapper.class);
        docMaintainer = mock(InfraSearchDocMaintainer.class);
        unifiedDocMapper = mock(InfrastructureUnifiedSearchDocMapper.class);
        unifiedDocMaintainer = mock(InfraUnifiedSearchDocMaintainer.class);
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        runtime = new InfrastructureCatalogRuntime(new MockEnvironment());
    }

    private InfrastructureLogicalGroupBootstrapChecker checker() {
        return new InfrastructureLogicalGroupBootstrapChecker(
                properties, runtime, groupMapper, catalogMapper, maintenance,
                snapshotStore, docMapper, docMaintainer,
                unifiedDocMapper, unifiedDocMaintainer);
    }

    /** 组侧与投影侧都一致（组 2=2，doc 2=2）。 */
    private void stubConsistentGroups() {
        when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(2L);
        when(catalogMapper.selectDistinctActiveIdentities(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList("a", "b"));
        when(docMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(2L);
    }

    @Test
    void triggersRebuildWhenRowCountsDiverge() {
        when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(3L);
        when(catalogMapper.selectDistinctActiveIdentities(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList("a", "b", "c", "d"));

        checker().checkAndRebuild();

        verify(maintenance).rebuildAll(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void consistentCountsSkipRebuild() {
        stubConsistentGroups();

        checker().checkAndRebuild();

        verify(maintenance, never()).rebuildAll(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void docCountsDivergeTriggersProjectionRebuildFromGroups() {
        // 组侧一致（2=2），投影侧漂移（doc 1 ≠ 组 2）→ set-based 单事务重灌（不再拉全量组行）
        when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(2L);
        when(catalogMapper.selectDistinctActiveIdentities(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList("a", "b"));
        when(docMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(1L);

        checker().checkAndRebuild();

        verify(docMaintainer).rebuildProjection(InfrastructureCatalogOrigin.REAL);
        // 重灌收口在 Maintainer 事务内：Checker 不得再直调 mapper 或全量拉组行
        verify(docMapper, never()).deleteByOrigin(InfrastructureCatalogOrigin.REAL);
        verify(groupMapper, never()).selectAllByOrigin(any());
        // 投影对账不误伤组侧重建路径
        verify(maintenance, never()).rebuildAll(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void consistentDocCountsSkipProjectionRebuild() {
        stubConsistentGroups();

        checker().checkAndRebuild();

        verify(docMapper, never()).deleteByOrigin(InfrastructureCatalogOrigin.REAL);
        verify(docMaintainer, never()).rebuildProjection(any());
    }

    @Test
    void catalogDisabledSkipsCheckEntirely() {
        properties.getResourceCatalog().setEnabled(false);

        checker().checkAndRebuild();

        verify(groupMapper, never()).countByOrigin(InfrastructureCatalogOrigin.REAL);
        verify(maintenance, never()).rebuildAll(InfrastructureCatalogOrigin.REAL);
        verify(docMapper, never()).countByOrigin(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void checkFailureNeverBreaksStartup() {
        when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenThrow(new IllegalStateException("simulated store outage"));

        checker().checkAndRebuild();

        verify(maintenance, never()).rebuildAll(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void docCheckFailureNeverBreaksStartup() {
        stubConsistentGroups();
        when(docMapper.countByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenThrow(new IllegalStateException("simulated doc store outage"));

        checker().checkAndRebuild();

        verify(docMapper, never()).deleteByOrigin(InfrastructureCatalogOrigin.REAL);
        verify(docMaintainer, never()).rebuildProjection(any());
    }
}

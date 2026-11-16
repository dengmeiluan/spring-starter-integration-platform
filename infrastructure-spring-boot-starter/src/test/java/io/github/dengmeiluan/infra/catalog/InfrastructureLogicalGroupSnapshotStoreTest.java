package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 内存快照存储锁（D1/R2/R4）：正常加载、超限降级、失效重载、异常保留旧快照。
 */
class InfrastructureLogicalGroupSnapshotStoreTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-13T00:00:00Z"), ZoneOffset.UTC);

    private InfrastructureResourceLogicalGroupMapper groupMapper;
    private InfrastructureCatalogRuntime runtime;

    @BeforeEach
    void setUp() {
        groupMapper = mock(InfrastructureResourceLogicalGroupMapper.class);
        runtime = new InfrastructureCatalogRuntime(new MockEnvironment());
    }

    @Test
    void firstLoadServesGroupsWithVersion() {
        when(groupMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(group("id-1"), group("id-2")));
        InfrastructureLogicalGroupSnapshotStore store = new InfrastructureLogicalGroupSnapshotStore(groupMapper, runtime, CLOCK, 100);

        Optional<InfrastructureLogicalGroupSnapshotStore.Snapshot> snapshot = store.snapshot();

        assertTrue(snapshot.isPresent());
        assertEquals(2, snapshot.get().getGroups().size());
        assertEquals(1L, snapshot.get().getVersion());
        // 二次读取命中缓存（不重复打 DB）
        store.snapshot();
        verify(groupMapper, times(1)).selectAllByOrigin(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void overLimitFallsBackToSqlPathAndCachesTheVerdict() {
        when(groupMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Arrays.asList(group("id-1"), group("id-2"), group("id-3")));
        InfrastructureLogicalGroupSnapshotStore store = new InfrastructureLogicalGroupSnapshotStore(groupMapper, runtime, CLOCK, 2);

        assertFalse(store.snapshot().isPresent());
        // 超限判定被记住：不反复全量加载（故障放大 guard）
        store.snapshot();
        verify(groupMapper, times(1)).selectAllByOrigin(InfrastructureCatalogOrigin.REAL);
    }

    @Test
    void invalidateTriggersReloadWithFreshContent() {
        List<InfrastructureResourceLogicalGroup> first = Collections.singletonList(group("id-1"));
        List<InfrastructureResourceLogicalGroup> second = Arrays.asList(group("id-1"), group("id-2"));
        when(groupMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(first).thenReturn(second);
        InfrastructureLogicalGroupSnapshotStore store = new InfrastructureLogicalGroupSnapshotStore(groupMapper, runtime, CLOCK, 100);

        assertEquals(1, store.snapshot().get().getGroups().size());
        store.invalidate();
        InfrastructureLogicalGroupSnapshotStore.Snapshot reloaded = store.snapshot().get();
        assertEquals(2, reloaded.getGroups().size());
        assertEquals(2L, reloaded.getVersion());
    }

    @Test
    void loadFailureKeepsPreviousSnapshotAndNeverFailsFirstCall() {
        when(groupMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenReturn(Collections.singletonList(group("id-1")))
                .thenThrow(new IllegalStateException("simulated store outage"));
        InfrastructureLogicalGroupSnapshotStore store = new InfrastructureLogicalGroupSnapshotStore(groupMapper, runtime, CLOCK, 100);

        assertEquals(1, store.snapshot().get().getGroups().size());
        store.invalidate();
        // 重载失败：保留旧快照继续服务（stale-while-error），不放大故障
        assertTrue(store.snapshot().isPresent());
        assertEquals(1, store.snapshot().get().getGroups().size());
    }

    @Test
    void firstLoadFailureYieldsEmptySoCallerFallsBack() {
        when(groupMapper.selectAllByOrigin(InfrastructureCatalogOrigin.REAL))
                .thenThrow(new IllegalStateException("simulated store outage"));
        InfrastructureLogicalGroupSnapshotStore store = new InfrastructureLogicalGroupSnapshotStore(groupMapper, runtime, CLOCK, 100);

        assertFalse(store.snapshot().isPresent());
    }

    private static InfrastructureResourceLogicalGroup group(String identity) {
        InfrastructureResourceLogicalGroup group = new InfrastructureResourceLogicalGroup();
        group.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        group.setLogicalIdentity(identity);
        group.setResourceName("name-" + identity);
        group.setProductType(InfrastructureProductType.MYSQL);
        group.setResourceType(InfrastructureResourceType.TABLE);
        group.setProviderType(InfrastructureProviderType.NACOS);
        group.setEnvironments("qa");
        group.setMemberCount(1);
        group.setInstanceCount(1);
        group.setDatabaseCount(1);
        group.setStructureStatus(InfrastructureStructureStatus.CONSISTENT);
        group.setPhysicalShardCount(0);
        return group;
    }
}

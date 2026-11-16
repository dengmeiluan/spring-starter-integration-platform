package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 汇总维护的 DB 行为与快照失效通知锁：refreshIdentities 的 upsert/delete 分支、
 * 空集短路、以及完成后必须失效内存快照（否则检索读陈旧组）。
 * 2.0.0 起：每批事实行落库后同事务重写检索投影（upsert 分支重写、delete 分支清投影）。
 */
class InfrastructureLogicalGroupMaintenanceServiceTest {

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourceLogicalGroupMapper groupMapper;
    private InfrastructureLogicalGroupSnapshotStore snapshotStore;
    private InfrastructureResourceSearchDocMapper docMapper;
    private InfrastructureLogicalGroupMaintenanceService service;

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        groupMapper = mock(InfrastructureResourceLogicalGroupMapper.class);
        snapshotStore = mock(InfrastructureLogicalGroupSnapshotStore.class);
        docMapper = mock(InfrastructureResourceSearchDocMapper.class);
        service = new InfrastructureLogicalGroupMaintenanceService(
                catalogMapper, groupMapper, snapshotStore, new InfraSearchDocMaintainer(docMapper));
    }

    @Test
    void refreshIdentitiesUpsertsGroupsWithMembersAndDeletesEmptyOnes() {
        Set<String> identities = new LinkedHashSet<>();
        identities.add("id-has-members");
        identities.add("id-empty");
        when(catalogMapper.selectActiveByLogicalIdentities(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(member("id-has-members")));

        service.refreshIdentities(InfrastructureCatalogOrigin.REAL, identities);

        verify(groupMapper).upsertBatch(any());
        verify(groupMapper).deleteByIdentity(InfrastructureCatalogOrigin.REAL, "id-empty");
        // 同事务双写检索投影：有成员的组重写 doc，空组同步清 doc（防孤儿投影漂移计数）
        verify(docMapper).upsertBatch(any());
        verify(docMapper).deleteByIdentities(
                eq(InfrastructureCatalogOrigin.REAL), eq(Collections.singletonList("id-empty")));
        // 双写完成必须失效快照（无事务的测试环境=立即失效路径）
        verify(snapshotStore).invalidate();
    }

    @Test
    void emptyIdentitiesShortCircuitWithoutTouchingAnything() {
        service.refreshIdentities(InfrastructureCatalogOrigin.REAL, Collections.emptySet());

        verify(catalogMapper, never()).selectActiveByLogicalIdentities(any(), any());
        verify(groupMapper, never()).upsertBatch(any());
        verify(docMapper, never()).upsertBatch(any());
        verify(snapshotStore, never()).invalidate();
    }

    @Test
    void rebuildAllDelegatesToSqlAggregationAndOrphanCleanup() {
        // SQL 化重建：SET LOCAL 超时豁免首句 → 单条 INSERT…SELECT…GROUP BY 全量聚合 +
        // 单条 DELETE…NOT EXISTS 清孤儿，全程不失效快照直至末尾一次性失效（豁免先于
        // 长语句执行——2026-08-19 投影清空事故的修正锚点）
        when(groupMapper.rebuildAllBySql(InfrastructureCatalogOrigin.REAL)).thenReturn(5);
        when(groupMapper.deleteOrphanGroupsBySql(InfrastructureCatalogOrigin.REAL)).thenReturn(1);

        long groups = service.rebuildAll(InfrastructureCatalogOrigin.REAL);

        org.junit.jupiter.api.Assertions.assertEquals(5L, groups);
        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(groupMapper);
        inOrder.verify(groupMapper).setMaintenanceStatementTimeout();
        inOrder.verify(groupMapper).rebuildAllBySql(InfrastructureCatalogOrigin.REAL);
        inOrder.verify(groupMapper).deleteOrphanGroupsBySql(InfrastructureCatalogOrigin.REAL);
        verify(groupMapper, never()).deleteAllByOrigin(any());
        verify(snapshotStore).invalidate();
    }

    @Test
    void rebuildAllKeepsLegacyBatchPathIntactForIncrementalReconcile() {
        // 增量双写仍走 refreshIdentities（批量 upsert），不经过 SQL 化重建路径
        Set<String> identities = new LinkedHashSet<>();
        identities.add("id-has-members");
        when(catalogMapper.selectActiveByLogicalIdentities(
                eq(InfrastructureCatalogOrigin.REAL), any()))
                .thenReturn(Collections.singletonList(member("id-has-members")));

        service.refreshIdentities(InfrastructureCatalogOrigin.REAL, identities);

        verify(groupMapper).upsertBatch(any());
        verify(snapshotStore).invalidate();
    }

    private static InfrastructureResourceCatalog member(String identity) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setResourceKey(identity);
        row.setResourceName("name-" + identity);
        row.setEnvironment("qa");
        row.setProductType(InfrastructureProductType.MYSQL);
        row.setResourceType(InfrastructureResourceType.TABLE);
        row.setProviderType(InfrastructureProviderType.NACOS);
        row.setStructureFingerprint("fp");
        row.setActive(true);
        return row;
    }
}

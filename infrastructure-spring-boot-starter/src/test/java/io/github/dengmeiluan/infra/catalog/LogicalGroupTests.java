package io.github.dengmeiluan.infra.catalog;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import static org.mockito.Mockito.times;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import java.util.LinkedHashSet;
import java.util.Set;
import static org.mockito.ArgumentMatchers.eq;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * LogicalGroupTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureLogicalGroupBootstrapCheckerTest
 * @see LogicalTableNameClassifierTest
 * @see InfrastructureLogicalGroupSnapshotStoreTest
 * @see InfrastructureLogicalGroupMaintenanceServiceTest
 * @see InfrastructureStaleCatalogRowMaintainerTest
 */
@Suite
@SelectClasses({LogicalGroupTests.InfrastructureLogicalGroupBootstrapCheckerTest.class, LogicalGroupTests.LogicalTableNameClassifierTest.class, LogicalGroupTests.InfrastructureLogicalGroupSnapshotStoreTest.class, LogicalGroupTests.InfrastructureLogicalGroupMaintenanceServiceTest.class, LogicalGroupTests.InfrastructureStaleCatalogRowMaintainerTest.class})
public final class LogicalGroupTests {
    private LogicalGroupTests() {
    }

    // ──── InfrastructureLogicalGroupBootstrapCheckerTest ────

    /**
     * 启动行数校验锁（D2/R1 兜底）：汇总表与 catalog 活跃组数不一致即触发全量重建；
     * 一致不重建；目录未启用/非 REAL origin 不动。
     * 2.0.0 起：检索投影行数 ≠ 组行数即删后从 logical_group 全量重灌；一致不动。
     */
    static class InfrastructureLogicalGroupBootstrapCheckerTest {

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

        /** 2.0.198：doc 行数 == 组行数时跳过 1.4M 行 DISTINCT（廉价 count 闸门）。 */
        @Test
        void equalCheapCountsSkipCatalogDistinctEntirely() {
            when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(2L);
            when(docMapper.countByOrigin(InfrastructureCatalogOrigin.REAL)).thenReturn(2L);

            checker().checkAndRebuild();

            verify(catalogMapper, never())
                    .selectDistinctActiveIdentities(InfrastructureCatalogOrigin.REAL);
            verify(maintenance, never()).rebuildAll(InfrastructureCatalogOrigin.REAL);
            verify(docMaintainer, never()).rebuildProjection(any());
        }

        /** 2.0.193：启动对账重试判据——成功 true、停摆期异常 false（供 10 分钟重试循环）。 */
        @Test
        void tryCheckReportsSuccessAndFailureForRetryLoop() {
            stubConsistentGroups();
            org.junit.jupiter.api.Assertions.assertTrue(checker().tryCheckAndRebuild());

            when(groupMapper.countByOrigin(InfrastructureCatalogOrigin.REAL))
                    .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("statement timeout"));
            org.junit.jupiter.api.Assertions.assertFalse(checker().tryCheckAndRebuild(),
                    "停摆期失败必须回报 false，启动线程据此重试而不是等下一次重启");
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


    // ──── LogicalTableNameClassifierTest ────

    static class LogicalTableNameClassifierTest {

        private final LogicalTableNameClassifier classifier =
                new LogicalTableNameClassifier();

        @ParameterizedTest
        @CsvSource({
                "orders_00,orders,NUMERIC_SLOT",
                "orders_0001,orders,NUMERIC_SLOT",
                "orders_1,orders,NUMERIC_SLOT",
                "orders_9,orders,NUMERIC_SLOT",
                "orders_100,orders,NUMERIC_SLOT",
                "orders_2026,orders,NUMERIC_SLOT",
                "orders_202601,orders,MONTH",
                "orders_2026_01,orders,MONTH",
                "orders_20260131,orders,DAY",
                "orders_2026_01_31,orders,DAY",
                "dwd_cs_bond_implied_rating_p0,dwd_cs_bond_implied_rating,PARTITION",
                "quality_basic_w101,quality_basic,PARTITION",
                "dws_fund_performance_p2026,dws_fund_performance,PARTITION"
        })
        void classifiesSupportedSuffixes(
                String physicalName,
                String logicalName,
                InfrastructureShardPattern pattern) {
            LogicalTableNameClassifier.Match result =
                    classifier.classify(physicalName);

            assertTrue(result.isCandidate());
            assertEquals(logicalName, result.getLogicalName());
            assertEquals(pattern, result.getPattern());
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "report2",
                "01_audit_result",
                "01_audit_result_00",
                "orders_a8f2",
                "orders_202613",
                "orders_20260230",
                "orders",
                "tb_penghai_test_user1",
                "dwd_cs_bond_implied_rating_P0"
        })
        void keepsAmbiguousNamesPhysical(String physicalName) {
            LogicalTableNameClassifier.Match result =
                    classifier.classify(physicalName);

            assertFalse(result.isCandidate());
            assertEquals(physicalName, result.getLogicalName());
            assertEquals(InfrastructureShardPattern.PHYSICAL_ONLY, result.getPattern());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" orders_00", "orders_00 ", "orders_\n00"})
        void rejectsUnsafeNames(String physicalName) {
            assertThrows(IllegalArgumentException.class,
                    () -> classifier.classify(physicalName));
        }

        @Test
        void matchStringNeverExposesThePhysicalTableName() {
            LogicalTableNameClassifier.Match result =
                    classifier.classify("sensitive_orders_00");

            assertFalse(result.toString().contains("sensitive_orders_00"));
        }

        @Test
        void classifiesTopicNamesWithDashDotSeparatorsAndDigitHeads() {
            LogicalTableNameClassifier.Match month = classifier.classifyTopicName(
                    "bond_price_mix_trade_flow_2023_03");
            assertTrue(month.isCandidate());
            assertEquals("bond_price_mix_trade_flow", month.getLogicalName());
            assertEquals(InfrastructureShardPattern.MONTH, month.getPattern());

            LogicalTableNameClassifier.Match dash = classifier.classifyTopicName(
                    "bond_price_consumer_group-bond_price_mix_trade_flow_2023_03");
            assertTrue(dash.isCandidate());
            assertEquals("bond_price_consumer_group-bond_price_mix_trade_flow",
                    dash.getLogicalName());

            LogicalTableNameClassifier.Match dot = classifier.classifyTopicName(
                    "app.trade.flow_2023_01");
            assertTrue(dot.isCandidate());
            assertEquals("app.trade.flow", dot.getLogicalName());

            LogicalTableNameClassifier.Match digitHead =
                    classifier.classifyTopicName("01_audit_result_00");
            assertTrue(digitHead.isCandidate());
            assertEquals("01_audit_result", digitHead.getLogicalName());

            LogicalTableNameClassifier.Match slot =
                    classifier.classifyTopicName("trade_flow_7");
            assertTrue(slot.isCandidate());
            assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, slot.getPattern());

            assertFalse(classifier.classifyTopicName("%RETRY%GID_order").isCandidate());
            assertFalse(classifier.classifyTopicName("Order.Events").isCandidate());
        }

        @Test
        void tableClassifyKeepsRejectingDashDotDigitHeadBases() {
            LogicalTableNameClassifier.Match dash = classifier.classify(
                    "bond_price_consumer_group-bond_price_mix_trade_flow_2023_03");
            assertFalse(dash.isCandidate());

            LogicalTableNameClassifier.Match digitHead =
                    classifier.classify("01_audit_result_00");
            assertFalse(digitHead.isCandidate());
        }
    }


    // ──── InfrastructureLogicalGroupSnapshotStoreTest ────

    /**
     * 内存快照存储锁（D1/R2/R4）：正常加载、超限降级、失效重载、异常保留旧快照。
     */
    static class InfrastructureLogicalGroupSnapshotStoreTest {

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


    // ──── InfrastructureLogicalGroupMaintenanceServiceTest ────

    /**
     * 汇总维护的 DB 行为与快照失效通知锁：refreshIdentities 的 upsert/delete 分支、
     * 空集短路、以及完成后必须失效内存快照（否则检索读陈旧组）。
     * 2.0.0 起：每批事实行落库后同事务重写检索投影（upsert 分支重写、delete 分支清投影）。
     */
    static class InfrastructureLogicalGroupMaintenanceServiceTest {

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

            org.mockito.ArgumentCaptor<List<InfrastructureResourceLogicalGroup>> groupCaptor =
                    org.mockito.ArgumentCaptor.forClass(List.class);
            verify(groupMapper).upsertBatch(groupCaptor.capture());
            assertEquals(Integer.valueOf(1), groupCaptor.getValue().get(0).getSourceCount());
            verify(groupMapper).deleteByIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), eq(Collections.singletonList("id-empty")));
            // 同事务双写检索投影：有成员的组重写 doc，空组同步清 doc（防孤儿投影漂移计数）
            org.mockito.ArgumentCaptor<List<InfrastructureResourceSearchDoc>> docCaptor =
                    org.mockito.ArgumentCaptor.forClass(List.class);
            verify(docMapper).upsertBatch(docCaptor.capture());
            assertEquals(Integer.valueOf(1), docCaptor.getValue().get(0).getSourceCount());
            verify(docMapper).deleteByIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), eq(Collections.singletonList("id-empty")));
            // 双写完成必须失效快照（无事务的测试环境=立即失效路径）
            verify(snapshotStore).invalidate();
        }

        @Test
        void refreshIdentitiesDeletesEmptyGroupsInBatchesOfFiveHundred() {
            Set<String> identities = new LinkedHashSet<>();
            for (int i = 0; i < 1001; i++) {
                identities.add("id-empty-" + i);
            }
            when(catalogMapper.selectActiveByLogicalIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), any()))
                    .thenReturn(Collections.emptyList());

            service.refreshIdentities(InfrastructureCatalogOrigin.REAL, identities);

            org.mockito.ArgumentCaptor<List<String>> deletes =
                    org.mockito.ArgumentCaptor.forClass(List.class);
            verify(groupMapper, times(3)).deleteByIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), deletes.capture());
            assertEquals(Arrays.asList(500, 500, 1), deletes.getAllValues().stream()
                    .map(List::size).collect(java.util.stream.Collectors.toList()));
            verify(groupMapper, never()).deleteByIdentity(any(), any());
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
            verify(docMapper).refreshSourceCountsFromGroups(InfrastructureCatalogOrigin.REAL);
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
            row.setSourceKey("source-" + identity);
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


    // ──── InfrastructureStaleCatalogRowMaintainerTest ────

    static class InfrastructureStaleCatalogRowMaintainerTest {

        private InfrastructureResourceCatalogMapper catalogMapper;
        private InfrastructureLogicalGroupMaintenanceService logicalGroupMaintenance;
        private InfraSearchDocMaintainer searchDocMaintainer;
        private InfrastructureCatalogRuntime runtime;
        private InfrastructureModuleProperties properties;
        private InfrastructureStaleCatalogRowMaintainer maintainer;

        @BeforeEach
        void setUp() {
            catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
            logicalGroupMaintenance = mock(InfrastructureLogicalGroupMaintenanceService.class);
            searchDocMaintainer = mock(InfraSearchDocMaintainer.class);
            runtime = mock(InfrastructureCatalogRuntime.class);
            properties = new InfrastructureModuleProperties();
            properties.getResourceCatalog().setEnabled(true);
            properties.getResourceCatalog().setStaleRowDeactivationDays(14);

            PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
            when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
            TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

            maintainer = new InfrastructureStaleCatalogRowMaintainer(
                    catalogMapper, logicalGroupMaintenance, searchDocMaintainer,
                    properties, runtime, transactionTemplate);
        }

        @Test
        void skipsWhenStaleDeactivationDisabled() {
            properties.getResourceCatalog().setStaleRowDeactivationDays(0);

            assertEquals(0, maintainer.deactivateStaleRows());

            verifyNoInteractions(catalogMapper, logicalGroupMaintenance, searchDocMaintainer);
        }

        @Test
        void skipsWhenCatalogDisabled() {
            properties.getResourceCatalog().setEnabled(false);

            assertEquals(0, maintainer.deactivateStaleRows());

            verifyNoInteractions(catalogMapper, logicalGroupMaintenance, searchDocMaintainer);
        }

        @Test
        void noOpWhenNothingDeactivated() {
            when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
            when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(0);

            assertEquals(0, maintainer.deactivateStaleRows());

            verify(catalogMapper).deactivateStaleRows(
                    eq(InfrastructureCatalogOrigin.REAL), any(), any());
            verifyNoInteractions(logicalGroupMaintenance, searchDocMaintainer);
        }

        @Test
        void deactivatesThenRebuildsBothProjectionsAtomically() {
            when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
            when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(3867);

            long deactivated = maintainer.deactivateStaleRows();

            assertEquals(3867, deactivated);
            verify(logicalGroupMaintenance).rebuildAll(InfrastructureCatalogOrigin.REAL);
            verify(searchDocMaintainer).rebuildProjection(InfrastructureCatalogOrigin.REAL);
        }

        @Test
        void scheduledEntrySwallowsFailuresSoTheSchedulerKeepsFiring() {
            when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
            when(catalogMapper.deactivateStaleRows(any(), any(), any()))
                    .thenThrow(new IllegalStateException("db down"));

            assertDoesNotThrow(() -> maintainer.scheduledDeactivation());

            verify(catalogMapper).deactivateStaleRows(any(), any(), any());
        }

        @Test
        void staleBeforeIsNowMinusConfiguredDays() {
            when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
            when(catalogMapper.deactivateStaleRows(any(), any(), any())).thenReturn(1);

            maintainer.deactivateStaleRows();

            org.mockito.ArgumentCaptor<LocalDateTime> staleBefore =
                    org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
            verify(catalogMapper).deactivateStaleRows(
                    eq(InfrastructureCatalogOrigin.REAL), staleBefore.capture(), any());
            LocalDateTime expectedFloor = LocalDateTime.now().minusDays(14).minusMinutes(5);
            LocalDateTime expectedCeiling = LocalDateTime.now().minusDays(14).plusMinutes(5);
            org.junit.jupiter.api.Assertions.assertTrue(
                    staleBefore.getValue().isAfter(expectedFloor)
                            && staleBefore.getValue().isBefore(expectedCeiling),
                    "staleBefore should be now-14d, got " + staleBefore.getValue());
        }
    }

}

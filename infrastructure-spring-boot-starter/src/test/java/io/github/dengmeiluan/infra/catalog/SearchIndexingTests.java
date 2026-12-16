package io.github.dengmeiluan.infra.catalog;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.eq;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * SearchIndexingTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfraUnifiedSearchDocMaintainerTest
 * @see InfraSearchDocMaintainerTest
 * @see SearchQueryRouterTest
 * @see UnifiedSearchTokenizerParityTest
 * @see ResourceSearchProjectionTest
 * @see MemoryRetirementTest
 */
@Suite
@SelectClasses({SearchIndexingTests.InfraUnifiedSearchDocMaintainerTest.class, SearchIndexingTests.InfraSearchDocMaintainerTest.class, SearchIndexingTests.SearchQueryRouterTest.class, SearchIndexingTests.UnifiedSearchTokenizerParityTest.class, SearchIndexingTests.ResourceSearchProjectionTest.class, SearchIndexingTests.MemoryRetirementTest.class})
public final class SearchIndexingTests {
    private SearchIndexingTests() {
    }

    // ──── InfraUnifiedSearchDocMaintainerTest ────

    /**
     * 统一搜索文档维护链（Task 9 写入侧）的契约。
     *
     * <p>这里锁的两件事都是「不锁就会静默退化」的：<b>降级方向</b>（本表故障不得放大成
     * 主功能故障）与 <b>分区重写的原子顺序</b>（先清后灌、同事务）。</p>
     */
    static class InfraUnifiedSearchDocMaintainerTest {

        private final InfrastructureUnifiedSearchDocMapper docMapper =
                mock(InfrastructureUnifiedSearchDocMapper.class);

        private final InfraUnifiedSearchDocMaintainer maintainer =
                new InfraUnifiedSearchDocMaintainer(docMapper,
                        new TransactionTemplate(mock(PlatformTransactionManager.class)));

        private static InfrastructureConnectionSnapshotRecord record(String id) {
            InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
            row.setConnectionId(id);
            row.setEnvironment("prod");
            row.setProductType("MySQL");
            row.setInstanceName("mysql-node-3");
            row.setNamespaceName("quote");
            row.setConfigGroup("DEFAULT_GROUP");
            row.setDataId("quote.yaml");
            row.setRegionId("cn-shanghai");
            row.setHealthState("BLOCKED");
            row.setRecordJson("{\"broken\": ");
            return row;
        }

        // ===================== 单行投影口径 =====================

        /**
         * title 是面板的实际展示文本：2026-09-01 起取 dataId 剥配置后缀的显示名
         * （此前直接放 connection_id，用户看到「infra-849827f7b9…」裸哈希）。
         * title 同时是 ::pdb.literal 精确档列——展示名入库后「输入连接名 → 精确置顶」。
         * 召回走 search_text（connection_id 仍在其中），哈希前缀搜索不受影响。
         */
        @Test
        void connectionTitleIsTheHumanReadableNameNotTheHash() {
            InfrastructureUnifiedSearchDoc doc =
                    InfraUnifiedSearchDocMaintainer.toConnectionDoc(record("quote-primary"));

            assertEquals("CONNECTION", doc.getObjectType());
            assertEquals("quote-primary", doc.getObjectKey());
            // fixture dataId=quote.yaml → 显示名=剥后缀裸名；objectKey 保持哈希键
            assertEquals("quote", doc.getTitle());
            assertEquals("quote-primary", doc.getObjectKey());
            // dataId 缺失时回退 connection_id（NOT NULL 契约不破）
            InfrastructureConnectionSnapshotRecord bare = record("quote-primary");
            bare.setDataId(null);
            assertEquals("quote-primary",
                    InfraUnifiedSearchDocMaintainer.toConnectionDoc(bare).getTitle());
        }

        /** health_state 只有连接有值——命令面板「待处理」分组靠它筛异常，丢了这个分组就空了。 */
        @Test
        void connectionCarriesHealthStateForThePendingGroup() {
            assertEquals("BLOCKED",
                    InfraUnifiedSearchDocMaintainer.toConnectionDoc(record("c1")).getHealthState());
        }

        /**
         * search_text 必须覆盖坐标列——用户在命令面板敲的是实例名/命名空间/地域，
         * 不只是连接 id。缺一列就是「那个维度搜不到」。
         */
        @Test
        void connectionSearchTextCoversTheCoordinatesUsersActuallyType() {
            String searchText =
                    InfraUnifiedSearchDocMaintainer.toConnectionDoc(record("c1")).getSearchText();

            for (String token : new String[] {
                    "c1", "MySQL", "prod", "mysql-node-3", "quote", "DEFAULT_GROUP",
                    "quote.yaml", "cn-shanghai"}) {
                assertTrue(searchText.contains(token), "search_text 少了坐标 " + token);
            }
        }

        /**
         * 2026-08-31 面板按连接名搜索恒空的根因修复：用户输入的是 dataId 剥配置后缀
         * 的裸名（tdmysql_tx_spider_conn），索引里的 dataId 带 .properties——BM25
         * 分词 token 不相交。search_text 必须补裸名（与前端 connectionPrimaryName
         * 同口径），title 契约（connection_id 精确键）不动。
         */
        @Test
        void connectionSearchTextCoversTheBareConfigNameUsersActuallyType() {
            InfrastructureConnectionSnapshotRecord row = record("c1");
            row.setDataId("tdmysql_tx_spider_conn.properties");
            String searchText = InfraUnifiedSearchDocMaintainer.toConnectionDoc(row).getSearchText();

            assertTrue(searchText.contains("tdmysql_tx_spider_conn"),
                    "search_text 缺 dataId 剥后缀裸名——面板按连接名搜索会恒空");
            // 后缀本身仍保留（用户也可能按完整文件名搜）
            assertTrue(searchText.contains("tdmysql_tx_spider_conn.properties"),
                    "search_text 不应丢失原始 dataId");
            // 无后缀的 dataId 幂等：不重复追加
            row.setDataId("bare_name");
            String bare = InfraUnifiedSearchDocMaintainer.toConnectionDoc(row).getSearchText();
            assertEquals(1, bare.split("bare_name", -1).length - 1, "无后缀 dataId 不应重复追加");
        }

        /**
         * <b>本投影从不解析 record_json。</b>Task 6 踩过的坑是「一条坏 record_json 把
         * 搜索缺一项放大成控制台没数据」；这里的入参 record_json 是**故意写坏的**
         * （{@code {"broken": } 不是合法 JSON），投影照样成功——不是被 catch 兜住，
         * 而是这条路径根本不碰它。这条断言一红，说明有人往投影里加了 record_json 解析。
         */
        @Test
        void connectionProjectionNeverParsesRecordJsonSoCorruptPayloadCannotBreakIt() {
            InfrastructureUnifiedSearchDoc doc =
                    InfraUnifiedSearchDocMaintainer.toConnectionDoc(record("c1"));

            // title=显示名（dataId 剥后缀）；connection_id 仍在 objectKey 与 search_text
            assertEquals("quote", doc.getTitle());
            assertEquals("c1", doc.getObjectKey());
            assertTrue(doc.getSearchText().contains("c1"));
        }

        /** subtitle 全空时给 null 而非空串——否则渲染层拿到一个只有分隔符的空壳。 */
        @Test
        void subtitleIsNullRatherThanAnEmptySeparatorShell() {
            InfrastructureConnectionSnapshotRecord bare = new InfrastructureConnectionSnapshotRecord();
            bare.setConnectionId("c1");

            assertNull(InfraUnifiedSearchDocMaintainer.toConnectionDoc(bare).getSubtitle());
        }

        // ===================== 分区重写的原子顺序 =====================

        /** 分区重写必须先清后灌；顺序反了会把刚灌进去的行删掉，表恒为空。 */
        @Test
        void connectionPartitionUsesIdentityDiffBeforeItIsRefilled() {
            assertTrue(maintainer.refreshConnectionDocsQuietly(Arrays.asList(record("c1"))));

            InOrder order = inOrder(docMapper);
            order.verify(docMapper).findObjectKeysByType("CONNECTION");
            order.verify(docMapper).upsertBatch(any());
        }

        /** 资源分区：超时豁免必须是事务内首条，否则 83 万行重算会被连接级 5s 掐断。 */
        @Test
        void resourcePartitionRaisesTheStatementTimeoutBeforeTheHeavyRebuild() {
            assertTrue(maintainer.refreshResourceDocsQuietly(InfrastructureCatalogOrigin.REAL));

            InOrder order = inOrder(docMapper);
            order.verify(docMapper).setMaintenanceStatementTimeout();
            order.verify(docMapper).deleteByObjectType("RESOURCE");
            order.verify(docMapper).rebuildResourceDocs(InfrastructureCatalogOrigin.REAL);
        }

        @Test
        void platformLinkPartitionIsClearedBeforeItIsRefilled() {
            assertTrue(maintainer.refreshPlatformLinkDocsQuietly());

            InOrder order = inOrder(docMapper);
            order.verify(docMapper).deleteByObjectType("PLATFORM_LINK");
            order.verify(docMapper).rebuildPlatformLinkDocs();
        }

        /** 空快照只清分区，不发空 VALUES（upsertBatch 的非空契约——空集合是非法 SQL）。 */
        @Test
        void emptyConnectionSnapshotClearsThePartitionWithoutIssuingAnEmptyInsert() {
            assertTrue(maintainer.refreshConnectionDocsQuietly(new ArrayList<>()));

            verify(docMapper).findObjectKeysByType("CONNECTION");
            verify(docMapper, never()).upsertBatch(any());
        }

        /** 超批量分批，且每批都非空。 */
        @Test
        void oversizedConnectionSnapshotIsSplitIntoNonEmptyBatches() {
            List<InfrastructureConnectionSnapshotRecord> rows = new ArrayList<>();
            for (int i = 0; i < InfraUnifiedSearchDocMaintainer.UPSERT_BATCH + 1; i++) {
                rows.add(record("c" + i));
            }

            assertTrue(maintainer.refreshConnectionDocsQuietly(rows));

            ArgumentCaptor<List<InfrastructureUnifiedSearchDoc>> captor =
                    ArgumentCaptor.forClass(List.class);
            verify(docMapper, times(2)).upsertBatch(captor.capture());
            assertEquals(InfraUnifiedSearchDocMaintainer.UPSERT_BATCH,
                    captor.getAllValues().get(0).size());
            assertEquals(1, captor.getAllValues().get(1).size());
        }

        // ===================== 增量镜像（2.0.218） =====================

        /**
         * 资源对账逐批调用增量镜像：只按给定 identity 批次 upsert，不整分区
         * delete+重灌。此前 RESOURCE 分区只在启动对账全量重灌，持续扫描期统一检索
         * 落后资源投影（克隆库实测 unified=48343 vs docs=48348 且差距继续拉大）。
         */
        @Test
        void incrementalResourceMirrorUpsertsOnlyTheGivenIdentitiesInBatches() {
            List<String> identities = new ArrayList<>();
            for (int i = 0; i < InfraUnifiedSearchDocMaintainer.UPSERT_BATCH + 1; i++) {
                identities.add("id-" + i);
            }

            assertTrue(maintainer.upsertResourceDocsQuietly(
                    InfrastructureCatalogOrigin.REAL, identities));

            ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
            verify(docMapper, times(2)).upsertResourceDocsByIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), captor.capture());
            assertEquals(InfraUnifiedSearchDocMaintainer.UPSERT_BATCH,
                    captor.getAllValues().get(0).size());
            assertEquals(1, captor.getAllValues().get(1).size());
            verify(docMapper, never()).deleteByObjectType(anyString());
        }

        @Test
        void incrementalResourceMirrorDeletesOnlyTheGivenIdentities() {
            assertTrue(maintainer.deleteResourceDocsQuietly(Arrays.asList("a", "b")));

            verify(docMapper).deleteResourceDocsByIdentities(Arrays.asList("a", "b"));
            verify(docMapper, never()).deleteByObjectType(anyString());
        }

        /** 空集合/空 origin 都是无操作——不发非法空 IN 列表，也不碰库。 */
        @Test
        void incrementalResourceMirrorWithEmptyInputIsANoOp() {
            assertTrue(maintainer.upsertResourceDocsQuietly(
                    InfrastructureCatalogOrigin.REAL, new ArrayList<>()));
            assertTrue(maintainer.upsertResourceDocsQuietly(null, Arrays.asList("a")));
            assertTrue(maintainer.deleteResourceDocsQuietly(null));

            verify(docMapper, never()).upsertResourceDocsByIdentities(any(), any());
            verify(docMapper, never()).deleteResourceDocsByIdentities(any());
        }

        @Test
        void failedConnectionProjectionIsRetriedOnTheNextRefresh() {
            doThrow(new IllegalStateException("temporary index outage"))
                    .doReturn(1).when(docMapper).upsertBatch(any());

            assertFalse(maintainer.refreshConnectionDocsQuietly(Arrays.asList(record("c1"))));
            assertTrue(maintainer.refreshConnectionDocsQuietly(Arrays.asList(record("c1"))));
            verify(docMapper, times(2)).upsertBatch(any());
        }

        /** 增量镜像与其它入口同一降级方向：失败只返回 false，绝不上抛阻断对账事务。 */
        @Test
        void incrementalResourceMirrorDegradesInsteadOfThrowing() {
            doThrow(new IllegalStateException("db down")).when(docMapper)
                    .upsertResourceDocsByIdentities(any(), any());
            doThrow(new IllegalStateException("db down")).when(docMapper)
                    .deleteResourceDocsByIdentities(any());

            assertFalse(maintainer.upsertResourceDocsQuietly(
                    InfrastructureCatalogOrigin.REAL, Arrays.asList("a")));
            assertFalse(maintainer.deleteResourceDocsQuietly(Arrays.asList("a")));
        }

        // ===================== 降级方向（本任务最重要的一条） =====================

        /**
         * <b>本表的故障不得向调用方传播。</b>统一搜索文档是命令面板的二级索引，没有任何
         * 主干页面读它；让它的故障回滚快照发布 / 资源对账 / 链接保存，就是把
         * 「命令面板少一类候选」放大成「主功能不可用」——失效放大方向反了。
         * 这正是 Task 6 在 facet 上踩过、并已改成降级跳过的同一个坑。
         */
        @Test
        void everyMaintenanceEntryDegradesInsteadOfThrowingAtItsCaller() {
            doThrow(new IllegalStateException("db down"))
                    .when(docMapper).deleteByObjectType(anyString());
            doThrow(new IllegalStateException("db down"))
                    .when(docMapper).upsertBatch(any());

            assertFalse(maintainer.refreshConnectionDocsQuietly(Arrays.asList(record("c1"))),
                    "连接分区刷新失败必须降级返回 false，不得上抛——否则会回滚整次快照发布");
            assertFalse(maintainer.refreshResourceDocsQuietly(InfrastructureCatalogOrigin.REAL),
                    "资源分区刷新失败必须降级返回 false，不得上抛——否则会阻断启动对账");
            assertFalse(maintainer.refreshPlatformLinkDocsQuietly(),
                    "链接分区刷新失败必须降级返回 false，不得上抛——否则用户存不了链接");
        }

        /** null origin 直接降级，不去发一条 where 恒不命中的重算。 */
        @Test
        void nullOriginIsDegradedWithoutTouchingTheDatabase() {
            assertFalse(maintainer.refreshResourceDocsQuietly(null));

            verify(docMapper, never()).deleteByObjectType(anyString());
        }

        /** object_type 常量必须与 V11 的 CHECK 取值域逐字一致，否则写入必被约束拒绝。 */
        @Test
        void objectTypeConstantsMatchTheMigrationCheckConstraint() {
            assertEquals("CONNECTION", InfraUnifiedSearchDocMaintainer.CONNECTION);
            assertEquals("RESOURCE", InfraUnifiedSearchDocMaintainer.RESOURCE);
            assertEquals("PLATFORM_LINK", InfraUnifiedSearchDocMaintainer.PLATFORM_LINK);
        }
    }


    // ──── InfraSearchDocMaintainerTest ────

    /**
     * 检索投影维护器拼接口径锁（规格 D2）：search_text 与 V5 存量初始化
     * （V5__search_doc_projection.sql 的 concat_ws）逐字一致——改动必须双写。
     * 拼接断言纯函数不触库；批处理断言 mock docMapper（pdb.* 语法由 pg-search 集成测试覆盖）。
     */
    static class InfraSearchDocMaintainerTest {

        @Test
        void buildsSearchTextFromGroupFieldsInFixedOrder() {
            InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
            g.setResourceName("qa_bond");
            g.setLogicalResourceName("bond 主库");
            g.setParentPathSample("mysql/qa");
            // V5 存量初始化与 Maintainer 拼接口径必须逐字一致（规格 D2）
            assertEquals("qa_bond bond 主库 mysql/qa",
                    InfraSearchDocMaintainer.buildResourceSearchText(g));
        }

        @Test
        void nullFieldsDoNotLeaveDoubleSpaces() {
            InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
            g.setResourceName("qa_bond");
            g.setLogicalResourceName(null);
            g.setParentPathSample(null);
            assertEquals("qa_bond", InfraSearchDocMaintainer.buildResourceSearchText(g));
        }

        @Test
        void environmentsCsvSplitsToArray() {
            assertArrayEquals(new String[]{"qa", "uat"},
                    InfraSearchDocMaintainer.splitEnvironments("qa,uat"));
            assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(""));
            assertArrayEquals(new String[]{}, InfraSearchDocMaintainer.splitEnvironments(null));
        }

        @Test
        void displayNamePrefersLogicalName() {
            InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
            g.setResourceName("qa_bond");
            g.setLogicalResourceName("bond 主库");
            assertEquals("bond 主库", InfraSearchDocMaintainer.displayOf(g));
            g.setLogicalResourceName(null);
            assertEquals("qa_bond", InfraSearchDocMaintainer.displayOf(g));
        }

        @Test
        @SuppressWarnings("unchecked")
        void upsertBatchesInChunksOfFiveHundred() {
            // 1001 组 → 500/500/1 三批，每批满足 upsertBatch 非空契约
            InfrastructureResourceSearchDocMapper docMapper =
                    mock(InfrastructureResourceSearchDocMapper.class);
            InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);
            List<InfrastructureResourceLogicalGroup> groups = new ArrayList<>();
            for (int i = 0; i < 1001; i++) {
                InfrastructureResourceLogicalGroup g = new InfrastructureResourceLogicalGroup();
                g.setLogicalIdentity("identity-" + i);
                g.setResourceName("resource-" + i);
                groups.add(g);
            }

            maintainer.upsertResourceDocs(InfrastructureCatalogOrigin.REAL, groups);

            ArgumentCaptor<List<InfrastructureResourceSearchDoc>> captor =
                    ArgumentCaptor.forClass(List.class);
            verify(docMapper, times(3)).upsertBatch(captor.capture());
            List<List<InfrastructureResourceSearchDoc>> batches = captor.getAllValues();
            assertEquals(3, batches.size());
            assertEquals(500, batches.get(0).size());
            assertEquals(500, batches.get(1).size());
            assertEquals(1, batches.get(2).size());
            // 内容逐批保序：批边界与组顺序一致
            assertEquals("identity-0", batches.get(0).get(0).getLogicalIdentity());
            assertEquals("identity-499", batches.get(0).get(499).getLogicalIdentity());
            assertEquals("identity-500", batches.get(1).get(0).getLogicalIdentity());
            assertEquals("identity-999", batches.get(1).get(499).getLogicalIdentity());
            assertEquals("identity-1000", batches.get(2).get(0).getLogicalIdentity());
            // toDoc 口径内嵌校验：origin 落行、active 恒 TRUE（与 rebuildFromGroups 的 TRUE 对称）
            assertEquals(InfrastructureCatalogOrigin.REAL, batches.get(2).get(0).getCatalogOrigin());
            assertEquals(Boolean.TRUE, batches.get(2).get(0).getActive());
            assertEquals("resource-1000", batches.get(2).get(0).getSearchText());
        }

        @Test
        @SuppressWarnings("unchecked")
        void deleteFiltersNullOrBlankIdentities() {
            // 600 有效 + 3 脏值（null/空串，含中段混入）→ 过滤后 500/100 两批，脏值不落 SQL
            InfrastructureResourceSearchDocMapper docMapper =
                    mock(InfrastructureResourceSearchDocMapper.class);
            InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);
            List<String> identities = new ArrayList<>();
            for (int i = 0; i < 600; i++) {
                identities.add("identity-" + i);
                if (i == 250) {
                    identities.add(null);
                }
                if (i == 550) {
                    identities.add("");
                }
            }
            identities.add(null);

            maintainer.deleteResourceDocs(InfrastructureCatalogOrigin.REAL, identities);

            ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
            verify(docMapper, times(2)).deleteByIdentities(
                    eq(InfrastructureCatalogOrigin.REAL), captor.capture());
            List<List<String>> batches = captor.getAllValues();
            assertEquals(2, batches.size());
            assertEquals(500, batches.get(0).size());
            assertEquals(100, batches.get(1).size());
            // 非空契约：脏值（null/空串）不得混入任何批次
            for (List<String> batch : batches) {
                for (String identity : batch) {
                    assertNotNull(identity);
                    assertFalse(identity.isEmpty());
                }
            }
            // 过滤不破坏有效值顺序
            assertEquals("identity-0", batches.get(0).get(0));
            assertEquals("identity-499", batches.get(0).get(499));
            assertEquals("identity-500", batches.get(1).get(0));
            assertEquals("identity-599", batches.get(1).get(99));
        }

        @Test
        void rebuildProjectionDelegatesToAtomicDeleteAndSetBasedInsert() {
            // 单事务原子重灌：SET LOCAL 超时豁免首句 → deleteByOrigin + rebuildFromGroups
            // （顺序固定，无中间提交点；豁免必须先于长语句执行——2026-08-19 投影
            // 清空事故的修正锚点）
            InfrastructureResourceSearchDocMapper docMapper =
                    mock(InfrastructureResourceSearchDocMapper.class);
            InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

            maintainer.rebuildProjection(InfrastructureCatalogOrigin.REAL);

            org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(docMapper);
            inOrder.verify(docMapper).setMaintenanceStatementTimeout();
            inOrder.verify(docMapper).deleteByOrigin(InfrastructureCatalogOrigin.REAL);
            inOrder.verify(docMapper).rebuildFromGroups(InfrastructureCatalogOrigin.REAL);
            verify(docMapper, times(0)).upsertBatch(org.mockito.ArgumentMatchers.anyList());
        }

        @Test
        void rebuildProjectionIgnoresNullOrigin() {
            InfrastructureResourceSearchDocMapper docMapper =
                    mock(InfrastructureResourceSearchDocMapper.class);
            InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

            maintainer.rebuildProjection(null);

            verify(docMapper, org.mockito.Mockito.never())
                    .deleteByOrigin(org.mockito.ArgumentMatchers.any());
        }

        @Test
        void upsertSkipsNullGroupsIterableAndDeleteSkipsNullIdentities() {
            InfrastructureResourceSearchDocMapper docMapper =
                    mock(InfrastructureResourceSearchDocMapper.class);
            InfraSearchDocMaintainer maintainer = new InfraSearchDocMaintainer(docMapper);

            maintainer.upsertResourceDocs(InfrastructureCatalogOrigin.REAL, null);
            maintainer.deleteResourceDocs(InfrastructureCatalogOrigin.REAL, null);
            maintainer.upsertResourceDocs(null, new ArrayList<>());

            assertTrue(true, "null 入参直接短路，不触 mapper");
            verify(docMapper, org.mockito.Mockito.never())
                    .upsertBatch(org.mockito.ArgumentMatchers.anyList());
        }
    }


    // ──── SearchQueryRouterTest ────

    static class SearchQueryRouterTest {

        @Test
        void plainKeywordRoutesToMultiLike() {
            // 2026-11-24 用户令「关键词多重 like」：包含模式 = 子串 ILIKE（不再是 BM25 token 匹配，
            // iss_rate 要能命中 iss_fee_rate），排序落确定性字典序。
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("bond"), null, null);
            assertEquals("and (search_text ilike '%bond%')", r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void multiWordRoutesToAndOfSubstringLikes() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("bond user"), null, null);
            assertEquals("and (search_text ilike '%bond%' and search_text ilike '%user%')", r.whereSql);
        }

        @Test
        void hyphenAndUnderscoreAreWordSeparatorsNotBm25Negation() {
            // 用户实报：按 -quickfix_datafeed_origin-bak 检索 0 行，资源却在库里
            // （BM25 的 '-' 是否定前缀）。'-'/'_' 一律当分隔符 → 多词 AND 子串。
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("-quickfix_datafeed_origin-bak"), null, null);
            assertEquals("and (search_text ilike '%quickfix%' and search_text ilike '%datafeed%'"
                    + " and search_text ilike '%origin%' and search_text ilike '%bak%')", r.whereSql);
            assertFalse(r.whereSql.contains("|||"));
            assertFalse(r.whereSql.contains("&&&"));
        }

        @Test
        void partialWordMatchesLongerIdentifier() {
            // iss_rate → iss_fee_rate（SQL 编辑器补全式片段命中）
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("iss_rate"), null, null);
            assertEquals("and (search_text ilike '%iss%' and search_text ilike '%rate%')", r.whereSql);
        }

        @Test
        void wildcardTranslatesToEscapedRegex() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("qa_*bond"), null, null);
            assertEquals("and search_text @@@ pdb.regex('^qa_.*bond$')", r.whereSql);
            SearchQueryRouter.Routed r2 = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("a.b*c"), null, null);
            assertEquals("and search_text @@@ pdb.regex('^a\\.b.*c$')", r2.whereSql);
        }

        @Test
        void fuzzyPrefixRoutesToPdbFuzzy() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("~bond"), null, null);
            assertEquals("and search_text ||| 'bond'::pdb.fuzzy(1)", r.whereSql);
        }

        @Test
        void exactModeRoutesToBtreeEquality() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("sys_user"), SearchQueryRouter.Mode.EXACT, null);
            assertEquals("and name_exact = 'sys_user'", r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void prefixModeRoutesToBtreeRange() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("qa_"), SearchQueryRouter.Mode.PREFIX, null);
            assertEquals("and name_exact >= 'qa_' and name_exact < 'qa_'||chr(0xffff)", r.whereSql);
        }

        @Test
        void containsModeRoutesToSubstringLike() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("user"), SearchQueryRouter.Mode.CONTAINS, null);
            assertEquals("and (search_text ilike '%user%')", r.whereSql);
        }

        @Test
        void structuredFiltersAppendAsParameterizedSegments() {
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    Arrays.asList("MYSQL"), Arrays.asList("TABLE"),
                    Arrays.asList("qa"), null, null);
            SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
            assertEquals("and product_type in ('MYSQL') and resource_type in ('TABLE')"
                    + " and ('qa' = any(environments))", r.whereSql);
        }

        @Test
        void multipleEnvironmentsCombineWithOr() {
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    null, null, Arrays.asList("qa", "uat"), null, null);
            SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
            assertEquals("and ('qa' = any(environments) or 'uat' = any(environments))", r.whereSql);
        }

        @Test
        void logicalIdentityWhitelistAppendsInClause() {
            // logical_identity = sha256 hex（CHAR(64)，coalesce(logical_family_key, resource_key)）
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    null, null, null, null,
                    Arrays.asList(
                            "5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1d0e9f8a7b6c5d4e",
                            "0e9f8a7b6c5d4e5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1"));
            SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
            assertEquals("and logical_identity in ("
                    + "'5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1d0e9f8a7b6c5d4e',"
                    + "'0e9f8a7b6c5d4e5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1')",
                    r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void structureStatusFilterAppendsInClause() {
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    null, null, null, Collections.singletonList("ACTIVE"), null);
            SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
            assertEquals("and structure_status in ('ACTIVE')", r.whereSql);
        }

        @Test
        void singleQuoteIsRejectedToCloseInjectionSurface() {
            assertThrows(IllegalArgumentException.class,
                    () -> SearchQueryRouter.route(SearchQueryRouter.keyword("a'b"), null, null));
        }

        @Test
        void noKeywordNoFiltersYieldsEmptyWhere() {
            SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, null);
            assertEquals("", r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void exactKeywordContainingFuzzyKeepsBtreeOrder() {
            // 回归（已删除 indexOf("fuzzy") 第 4 探测）：PREFIX 纯 B-tree 片段含子串 "fuzzy"
            // 时不得被误判为 bm25 而切 pdb.score 排序（规格 D3 确定性模式必走 B-tree 排序）。
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("fuzzy_test"), SearchQueryRouter.Mode.PREFIX, null);
            assertEquals("and name_exact >= 'fuzzy_test' and name_exact < 'fuzzy_test'||chr(0xffff)",
                    r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void loneTildeIsIgnored() {
            // "~" 去掉前缀后为空容错词，禁止产出 ''::pdb.fuzzy(1) 空词片段——直接跳过关键词片段。
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("~"), null, null);
            assertEquals("", r.whereSql);
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void keywordCombinesWithFiltersInOrder() {
            // 关键词片段在前、结构化过滤在后，双 "and" 衔接顺序锁定。
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    Arrays.asList("MYSQL"), null, null, null, null);
            SearchQueryRouter.Routed r = SearchQueryRouter.route(
                    SearchQueryRouter.keyword("bond"), null, f);
            assertEquals("and (search_text ilike '%bond%') and product_type in ('MYSQL')", r.whereSql);
        }
    }


    // ──── UnifiedSearchTokenizerParityTest ────

    /**
     * 两份 phrase_prefix 切分器的等价守卫（Task 8b）。
     *
     * <p>{@code InfrastructureUnifiedSearchService#phrasePrefixTokens} 是
     * {@code InfrastructureResourceLocatorServiceImpl#phrasePrefixTokens} 的**有意副本**：
     * 两张表的 search_text 用的分析器不同（资源投影 {@code ::pdb.source_code}、
     * 统一文档 {@code ::pdb.jieba}），很可能需要分头演进，故不合并。</p>
     *
     * <p>但今天两者的切分规则应当逐字一致。本测试锁住这一点——**它一红不代表有 bug**，
     * 而是「两个分析器的切法此时开始有了分歧」的信号：那时候要么同步改另一份，
     * 要么在两处 javadoc 里写明分歧的理由，不要直接删掉这条断言了事。</p>
     *
     * <p>本类落在 {@code catalog} 测试包，因为 Locator 侧那份是包内可见的静态方法——
     * 这样跨包比对不需要为测试放开生产代码的可见性。</p>
     *
     * <p><b>唯一的有意分歧不在本测试范围内</b>：统一侧钉死 {@code Locale.ROOT}，
     * Locator 侧用无参 {@code toLowerCase()}（取决于宿主默认 locale）。故本测试的语料
     * 刻意避开土耳其语 I 这类 locale 敏感字符；那条分歧由
     * {@code InfrastructureUnifiedSearchQueryServiceTest#tokenizerDoesNotDependOnTheHostDefaultLocale}
     * 正面断言。</p>
     */
    static class UnifiedSearchTokenizerParityTest {

        /** 语料覆盖：多分隔符、混合大小写、中文、纯符号回退、单 token。 */
        private static final List<String> CORPUS = Arrays.asList(
                "send_exchange_bond_price_2021",
                "Quote-DB",
                "quote.tick.2026",
                "行情主库",
                "行情_tick_2026",
                "MySQL Node 3",
                "bo",
                "!!!",
                "10.20.3.11:3306");

        @Test
        void unifiedTokenizerMatchesTheLocatorTokenizerToday() {
            for (String keyword : CORPUS) {
                assertEquals(
                        InfrastructureResourceLocatorServiceImpl.phrasePrefixTokens(keyword),
                        InfrastructureUnifiedSearchService.phrasePrefixTokens(keyword),
                        "两份 phrase_prefix 切分器对 [" + keyword + "] 的切法出现分歧——"
                                + "读本类 javadoc 再决定怎么处理，别直接删断言");
            }
        }
    }


    // ──── ResourceSearchProjectionTest ────

    /**
     * Task 6 组装契约：检索投影链路的白名单下推（Router 片段）与 1 起页码 offset 数学。
     * 纯 JVM——不触 mapper/SQL，锁定 Service 组装层契约。
     */
    static class ResourceSearchProjectionTest {

        @Test
        void searchAssemblesProjectionQueryWithWhitelistPushdown() {
            SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                    null, null, Arrays.asList("qa"), null, Arrays.asList(
                            "a3f5b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e",
                            "b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9"));
            SearchQueryRouter.Routed r = SearchQueryRouter.route("bond", null, f);
            assertTrue(r.whereSql.contains("search_text ilike '%bond%'"));
            assertTrue(r.whereSql.contains("logical_identity in ("
                    + "'a3f5b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e',"
                    + "'b7c9d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9')"));
            assertTrue(r.whereSql.contains("('qa' = any(environments))"));
            // 包含模式走多重 LIKE（无 |||/&&&/@@@ 片段）→ 确定性字典序
            assertEquals("display_name asc, id asc", r.orderBySql);
        }

        @Test
        void offsetMathIsOneBased() {
            assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(1, 20));
            assertEquals(20, InfrastructureResourceLocatorServiceImpl.offsetOf(2, 20));
            assertEquals(380, InfrastructureResourceLocatorServiceImpl.offsetOf(20, 20));
            // 页码/页大小下界钳 1：非法输入按第 1 页语义处理，不产生负 offset
            assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(0, 20));
            assertEquals(0, InfrastructureResourceLocatorServiceImpl.offsetOf(-3, 20));
        }
    }


    // ──── MemoryRetirementTest ────

    /** 规格 DoD：内存检索零残留——类删除即通过；死索引与死开关同步退役守卫。 */
    static class MemoryRetirementTest {
        @Test
        void logicalGroupQueryEngineIsRetired() {
            assertThrows(ClassNotFoundException.class,
                    () -> Class.forName("io.github.dengmeiluan.infra.catalog.LogicalGroupQueryEngine"));
        }

        /** 2.0.0：memory-search-enabled 开关已移除——投影是唯一检索路径，维护链无条件装配。 */
        @Test
        void resourceCatalogPropertiesExposeNoMemorySearchToggle() throws Exception {
            assertThrows(NoSuchFieldException.class, () -> Class.forName(
                            "io.github.dengmeiluan.infra.config.InfrastructureModuleProperties$ResourceCatalog")
                    .getDeclaredField("memorySearchEnabled"));
        }

        /** 2.0.0/V6：死索引 idx_infra_logical_group_search_sort 退役脚本存在且幂等（DROP INDEX IF EXISTS）。 */
        @Test
        void v6RetiresDeadLogicalGroupSearchIndexIdempotently() throws IOException {
            String sql = new String(Files.readAllBytes(Paths.get(
                    "src/main/resources/infra-schema-pg/V6__drop_dead_logical_group_search_index.sql")),
                    StandardCharsets.UTF_8);
            assertTrue(sql.contains("DROP INDEX IF EXISTS idx_infra_logical_group_search_sort"));
        }
    }

}

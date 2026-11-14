package io.github.dengmeiluan.infra.catalog;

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

/**
 * 统一搜索文档维护链（Task 9 写入侧）的契约。
 *
 * <p>这里锁的两件事都是「不锁就会静默退化」的：<b>降级方向</b>（本表故障不得放大成
 * 主功能故障）与 <b>分区重写的原子顺序</b>（先清后灌、同事务）。</p>
 */
class InfraUnifiedSearchDocMaintainerTest {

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
    void connectionPartitionIsClearedBeforeItIsRefilled() {
        assertTrue(maintainer.refreshConnectionDocsQuietly(Arrays.asList(record("c1"))));

        InOrder order = inOrder(docMapper);
        order.verify(docMapper).deleteByObjectType("CONNECTION");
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

        verify(docMapper).deleteByObjectType("CONNECTION");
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

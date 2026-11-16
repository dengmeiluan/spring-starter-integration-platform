package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ES 索引面板：概览行内取本索引、分片/别名字段翻译、行数截断、fail-closed。 */
class InfrastructureElasticsearchIndexDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-es", "aliyun-uat", "cn-shanghai", "mse-es-test",
            "uat-config-nacos", "uat", "uat", "public",
            "es_conn.properties", "PROPERTIES", "SEARCH", "ELASTICSEARCH");

    private static ResolvedInfrastructureConnection connection() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("uris", "https://es.example.invalid:9200");
        safe.put("username", "reader");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "pw");
        return new ResolvedInfrastructureConnection(
                LOCATOR, "ES test", safe.get("uris"), "reader",
                SecretState.AVAILABLE, "SUCCESS", null, safe, secrets,
                Collections.emptyMap());
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ELASTICSEARCH)
                .registrationAlias("uat-config-nacos").instanceId("mse-es-test")
                .instanceName("mse-es-test").namespaceId("public")
                .group("uat").dataId("es_conn.properties")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureVerificationTarget target() {
        return InfrastructureVerificationTarget.builder()
                .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                .resourceType(InfrastructureResourceType.INDEX)
                .resourceName("orders-2026").parentPath(null).build();
    }

    /** 记录调用的 data plane stub。 */
    private static class StubPlane implements ElasticsearchCatalogDataPlane {
        Map<String, String> indexRow;
        List<Map<String, String>> shardRows = Collections.emptyList();
        List<Map<String, String>> aliasRows = Collections.emptyList();
        List<Map<String, String>> segmentRows = Collections.emptyList();
        String shardsPath;

        @Override
        public List<String> listIndices(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<Map<String, String>> listIndicesDetailed(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return indexRow == null
                    ? Collections.emptyList() : Collections.singletonList(indexRow);
        }

        @Override
        public List<String> listAliases(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<String> listDataStreams(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<Map<String, String>> listAliasesDetailed(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<Map<String, String>> listDataStreamsDetailed(
                String baseUri, String username, char[] password, int timeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<Map<String, String>> listShardsForIndex(
                String baseUri, String username, char[] password, int timeoutSeconds,
                String index) {
            this.shardsPath = index;
            return shardRows;
        }

        @Override
        public List<Map<String, String>> listAliasesForIndex(
                String baseUri, String username, char[] password, int timeoutSeconds,
                String index) {
            return aliasRows;
        }

        @Override
        public List<Map<String, String>> listSegmentsForIndex(
                String baseUri, String username, char[] password, int timeoutSeconds,
                String index) {
            return segmentRows;
        }
    }

    private static InfrastructureElasticsearchIndexDetailPanelProvider provider(StubPlane plane) {
        return new InfrastructureElasticsearchIndexDetailPanelProvider(
                plane, resolver(), new InfrastructureModuleProperties());
    }

    private static io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver resolver() {
        return new io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver() {
            @Override
            public List<io.github.dengmeiluan.infra.model.SourceLocator> discoverSources(
                    io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                return Collections.emptyList();
            }

            @Override
            public <T> T withResolvedConnection(
                    io.github.dengmeiluan.infra.model.SourceLocator locator,
                    java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
                return callback.apply(connection());
            }
        };
    }

    @Test
    void buildsOverviewShardsAndAliasSections() {
        StubPlane plane = new StubPlane();
        Map<String, String> row = new LinkedHashMap<>();
        row.put("index", "orders-2026");
        row.put("health", "GREEN");
        row.put("status", "OPEN");
        row.put("primaryShards", "1");
        row.put("replicaShards", "1");
        row.put("docsCount", "12345");
        row.put("storeSize", "1536");
        row.put("uuid", "abc-123");
        plane.indexRow = row;
        Map<String, String> shard = new LinkedHashMap<>();
        shard.put("shard", "0");
        shard.put("prirep", "p");
        shard.put("state", "STARTED");
        shard.put("docs", "12345");
        shard.put("store", "1536");
        shard.put("node", "node-1");
        plane.shardRows = Collections.singletonList(shard);
        Map<String, String> alias = new LinkedHashMap<>();
        alias.put("alias", "orders");
        alias.put("index", "orders-2026");
        plane.aliasRows = Collections.singletonList(alias);

        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        assertEquals("ELASTICSEARCH_INDEX", panels.getPanelKind());
        assertEquals(4, panels.getSections().size());

        InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
        assertEquals(InfrastructureResourcePanelVO.SectionType.KV_TABLE, overview.getType());
        Map<String, String> kv = new LinkedHashMap<>();
        overview.getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("绿色（全部主副分片已分配）", kv.get("健康"));
        assertEquals("开启", kv.get("状态"));
        assertEquals("12,345", kv.get("文档数"));
        assertEquals("1.5 KiB", kv.get("存储"));
        assertEquals("abc-123", kv.get("UUID"));
        InfrastructureResourcePanelVO.EntryState healthState = overview.getEntries().stream()
                .filter(entry -> entry.getLabel().equals("健康")).findFirst()
                .get().getState();
        assertEquals(InfrastructureResourcePanelVO.EntryState.OK, healthState);

        InfrastructureResourcePanelVO.Section shards = panels.getSections().get(1);
        assertEquals("分片路由", shards.getTitle());
        assertEquals(1, shards.getRows().size());
        assertEquals(Arrays.asList("0", "主", "STARTED", "12,345", "1.5 KiB", "node-1"),
                shards.getRows().get(0));
        assertEquals("orders-2026", plane.shardsPath);

        InfrastructureResourcePanelVO.Section aliases = panels.getSections().get(3);
        assertEquals(Collections.singletonList(Arrays.asList("orders")),
                aliases.getRows());
    }

    @Test
    void missingIndexRowDegradesHonestlyAndKeepsShards() {
        StubPlane plane = new StubPlane();
        plane.indexRow = null;
        Map<String, String> shard = new LinkedHashMap<>();
        shard.put("shard", "0");
        shard.put("prirep", "r");
        shard.put("state", "UNASSIGNED");
        plane.shardRows = Collections.singletonList(shard);

        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
        assertTrue(overview.getEntries().stream().anyMatch(entry ->
                entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN));
        assertEquals("副", panels.getSections().get(1).getRows().get(0).get(1));
    }

    @Test
    void shardRowsTruncatedWithNote() {
        StubPlane plane = new StubPlane();
        plane.indexRow = null;
        java.util.List<Map<String, String>> shardRows = new java.util.ArrayList<>();
        for (int i = 0; i < 130; i++) {
            Map<String, String> shard = new LinkedHashMap<>();
            shard.put("shard", String.valueOf(i));
            shard.put("prirep", "p");
            shard.put("state", "STARTED");
            shardRows.add(shard);
        }
        plane.shardRows = shardRows;
        InfrastructureResourcePanelVO.Section shards =
                provider(plane).buildPanels(source(), target()).getSections().get(1);
        assertEquals(100, shards.getRows().size());
        assertNotNull(shards.getNote());
        assertTrue(shards.getNote().contains("130"));
    }

    @Test
    void nonIndexTargetIsUnsupported() {
        StubPlane plane = new StubPlane();
        InfrastructureVerificationTarget aliasTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                        .resourceType(InfrastructureResourceType.ALIAS)
                        .resourceName("orders").parentPath(null).build();
        assertThrows(UnsupportedOperationException.class,
                () -> provider(plane).buildPanels(source(), aliasTarget));
    }

    @Test
    void missingLocatorFailsClosedWithDomainCode() {
        StubPlane plane = new StubPlane();
        InfrastructureSource broken = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").productType(InfrastructureProductType.ELASTICSEARCH)
                .instanceId("mse-es-test").safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider(plane).buildPanels(broken, target()));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }

    @Test
    void segmentsRenderWithAggregationAndDetailRows() {
        StubPlane plane = new StubPlane();
        Map<String, String> segment = new LinkedHashMap<>();
        segment.put("shard", "0");
        segment.put("prirep", "p");
        segment.put("segment", "_0");
        segment.put("docs.count", "12345");
        segment.put("size", "1536");
        segment.put("size.memory", "522");
        segment.put("version", "9.0.0");
        plane.segmentRows = Collections.singletonList(segment);

        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        // 概览聚合：三个 segment KV 追加在尾部
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("1", kv.get("Segment 数"));
        assertEquals("1.5 KiB", kv.get("Segment 存储"));
        assertEquals("522 B", kv.get("Segment 内存"));
        // 明细节（顺序：概览/分片/segments/别名）
        InfrastructureResourcePanelVO.Section segments = panels.getSections().get(2);
        assertEquals("Segment 明细", segments.getTitle());
        assertEquals(Collections.singletonList(
                Arrays.asList("0", "主", "_0", "12,345", "1.5 KiB", "522 B", "9.0.0")),
                segments.getRows());
        assertNull(segments.getNote());
    }

    @Test
    void emptySegmentsKeepKeysOffAndNoteHonest() {
        StubPlane plane = new StubPlane();
        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertFalse(kv.containsKey("Segment 数"));
        assertFalse(kv.containsKey("Segment 存储"));
        assertFalse(kv.containsKey("Segment 内存"));
        assertTrue(panels.getSections().get(2).getNote().contains("未取得 segment 明细"));
    }

    @Test
    void zeroDocIndexGetsFactualNoSegmentNote() {
        StubPlane plane = new StubPlane();
        Map<String, String> row = new LinkedHashMap<>();
        row.put("index", "orders-2026");
        row.put("docsCount", "0");
        plane.indexRow = row;
        InfrastructureResourcePanelVO.Section segments =
                provider(plane).buildPanels(source(), target()).getSections().get(2);
        assertTrue(segments.getNote().contains("0 文档索引的正常形态"));
    }

    @Test
    void segmentRowsTruncatedWithNote() {
        StubPlane plane = new StubPlane();
        List<Map<String, String>> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 130; i++) {
            Map<String, String> segment = new LinkedHashMap<>();
            segment.put("shard", String.valueOf(i % 2));
            segment.put("prirep", "p");
            segment.put("segment", "_" + i);
            rows.add(segment);
        }
        plane.segmentRows = rows;
        InfrastructureResourcePanelVO.Section segments =
                provider(plane).buildPanels(source(), target()).getSections().get(2);
        assertEquals(100, segments.getRows().size());
        assertTrue(segments.getNote().contains("130"));
        // 概览聚合仍按全量算（截断只影响明细展示，不影响聚合口径）
        Map<String, String> kv = new LinkedHashMap<>();
        provider(plane).buildPanels(source(), target()).getSections().get(0)
                .getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("130", kv.get("Segment 数"));
    }

    @Test
    void bytesAndCountsFormatServerSide() {
        assertEquals("522 B", PanelTextFormats.formatBytes("522"));
        assertEquals("1.0 KiB", PanelTextFormats.formatBytes("1024"));
        assertEquals("1.5 KiB", PanelTextFormats.formatBytes("1536"));
        assertEquals(null, PanelTextFormats.formatBytes("abc"));
        assertEquals("1,234,567",
                PanelTextFormats.formatCount("1234567"));
    }
}

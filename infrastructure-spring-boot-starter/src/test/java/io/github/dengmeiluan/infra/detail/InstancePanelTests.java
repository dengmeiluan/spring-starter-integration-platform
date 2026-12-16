package io.github.dengmeiluan.infra.detail;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import org.junit.jupiter.api.BeforeEach;
import java.util.function.Function;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.Set;

/**
 * InstancePanelTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureElasticsearchIndexDetailPanelProviderTest
 * @see InfrastructureRedisInstanceDetailPanelProviderTest
 * @see InfrastructureMilvusCollectionDetailPanelProviderTest
 * @see InfrastructureNacosServiceDetailPanelProviderTest
 * @see InfrastructureResourceDetailPanelProviderRegistryTest
 */
@Suite
@SelectClasses({InstancePanelTests.InfrastructureElasticsearchIndexDetailPanelProviderTest.class, InstancePanelTests.InfrastructureRedisInstanceDetailPanelProviderTest.class, InstancePanelTests.InfrastructureMilvusCollectionDetailPanelProviderTest.class, InstancePanelTests.InfrastructureNacosServiceDetailPanelProviderTest.class, InstancePanelTests.InfrastructureResourceDetailPanelProviderRegistryTest.class})
public final class InstancePanelTests {
    private InstancePanelTests() {
    }

    // ──── InfrastructureElasticsearchIndexDetailPanelProviderTest ────

    /** ES 索引面板：概览行内取本索引、分片/别名字段翻译、行数截断、fail-closed。 */
    static class InfrastructureElasticsearchIndexDetailPanelProviderTest {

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
            // 2026-11-21 R166 随迁：ALIAS/DATA_STREAM 已受支持，靶子改用真正不支持的
            // TABLE——「ES 面板只认 INDEX/ALIAS/DATA_STREAM」的不变式不变。
            InfrastructureVerificationTarget tableTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                            .resourceType(InfrastructureResourceType.TABLE)
                            .resourceName("orders").parentPath(null).build();
            assertThrows(UnsupportedOperationException.class,
                    () -> provider(plane).buildPanels(source(), tableTarget));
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


    // ──── InfrastructureRedisInstanceDetailPanelProviderTest ────

    /** Redis 实例面板：INFO 分节→sections 映射、db 行解析、空 keyspace 诚实标注。 */
    static class InfrastructureRedisInstanceDetailPanelProviderTest {

        private static final SourceLocator LOCATOR = new SourceLocator(
                "connection-redis", "aliyun-uat", "cn-shanghai", "mse-redis",
                "uat-redis-nacos", "uat", "uat", "public",
                "redis_conn.properties", "PROPERTIES", "CACHE", "REDIS");

        @Test
        void buildsServerMemoryStatsKeyspaceSections() {
            Map<String, Map<String, String>> info = new LinkedHashMap<>();
            Map<String, String> server = new LinkedHashMap<>();
            server.put("redis_version", "7.2.5");
            server.put("redis_mode", "cluster");
            server.put("uptime_in_days", "120");
            info.put("server", server);
            Map<String, String> memory = new LinkedHashMap<>();
            memory.put("used_memory_human", "1.5M");
            memory.put("maxmemory_human", "2G");
            memory.put("maxmemory_policy", "volatile-lru");
            memory.put("mem_fragmentation_ratio", "1.10");
            info.put("memory", memory);
            Map<String, String> clients = new LinkedHashMap<>();
            clients.put("connected_clients", "12");
            clients.put("blocked_clients", "2");
            info.put("clients", clients);
            Map<String, String> stats = new LinkedHashMap<>();
            stats.put("instantaneous_ops_per_sec", "340");
            stats.put("keyspace_hits", "80");
            stats.put("keyspace_misses", "20");
            stats.put("evicted_keys", "0");
            stats.put("rejected_connections", "0");
            info.put("stats", stats);
            Map<String, String> keyspace = new LinkedHashMap<>();
            keyspace.put("db0", "keys=12,expires=4,avg_ttl=1000");
            keyspace.put("db1", "keys=3,expires=0,avg_ttl=0");
            info.put("keyspace", keyspace);

            InfrastructureResourcePanelVO panels = provider(info).buildPanels(
                    source(), target());
            assertEquals("REDIS_INSTANCE", panels.getPanelKind());
            assertEquals(4, panels.getSections().size());

            InfrastructureResourcePanelVO.Section serverSection = panels.getSections().get(0);
            Map<String, String> kv = new LinkedHashMap<>();
            serverSection.getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
            assertEquals("7.2.5", kv.get("版本"));
            assertEquals("集群", kv.get("模式"));
            assertEquals("120 天", kv.get("运行天数"));

            InfrastructureResourcePanelVO.Section memorySection = panels.getSections().get(1);
            assertEquals(6, memorySection.getEntries().size());

            InfrastructureResourcePanelVO.Section statsSection = panels.getSections().get(2);
            Map<String, String> statsKv = new LinkedHashMap<>();
            statsSection.getEntries().forEach(e -> statsKv.put(e.getLabel(), e.getValue()));
            assertEquals("80.0%", statsKv.get("键命中率"));
            assertEquals("0（无拒绝）", statsKv.get("拒绝连接数"));

            InfrastructureResourcePanelVO.Section keyspaceSection = panels.getSections().get(3);
            assertEquals(2, keyspaceSection.getRows().size());
            assertEquals(java.util.Arrays.asList("db0", "12", "4", "1000"), keyspaceSection.getRows().get(0));
        }

        @Test
        void emptyKeyspaceGetsHonestNote() {
            InfrastructureResourcePanelVO panels = provider(
                    Collections.emptyMap()).buildPanels(source(), target());
            InfrastructureResourcePanelVO.Section keyspace = panels.getSections().stream()
                    .filter(section -> section.getKey().equals("keyspace"))
                    .findFirst().get();
            assertTrue(keyspace.getRows().isEmpty());
            assertEquals("未取得键空间数据（可能库为空或 INFO 不可达）", keyspace.getNote());
        }

        @Test
        void infoAllSectionsParsedInOrder() {
            String info = "# Server\r\nredis_version:6.2.1\r\n\r\n# Keyspace\r\ndb0:keys=1,expires=0,avg_ttl=0\r\n";
            Map<String, Map<String, String>> sections =
                    io.github.dengmeiluan.infra.core.InfrastructureLettuceRedisReadOnlyProbe.parseInfoSections(info);
            assertEquals(2, sections.size());
            assertEquals("6.2.1", sections.get("server").get("redis_version"));
            assertEquals("keys=1,expires=0,avg_ttl=0", sections.get("keyspace").get("db0"));
            assertTrue(InfrastructureRedisInstanceDetailPanelProvider
                    .parseDbLine("keys=12,expires=4,avg_ttl=0").containsKey("avg_ttl"));
        }

        @Test
        void nonInstanceTargetUnsupported() {
            InfrastructureVerificationTarget badTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.REDIS)
                            .resourceType(InfrastructureResourceType.TABLE)
                            .resourceName("t").parentPath(null).build();
            org.junit.jupiter.api.Assertions.assertThrows(
                    UnsupportedOperationException.class,
                    () -> provider(Collections.emptyMap()).buildPanels(source(), badTarget));
        }

        private static InfrastructureVerificationTarget target() {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.REDIS)
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName("mse-redis").parentPath(null).build();
        }

        private static InfrastructureSource source() {
            return InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.REDIS)
                    .registrationAlias("uat-redis-nacos").instanceId("mse-redis")
                    .instanceName("mse-redis").namespaceId("public")
                    .group("uat").dataId("redis_conn.properties")
                    .connectionLocator(LOCATOR)
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }

        private static InfrastructureRedisInstanceDetailPanelProvider provider(
                Map<String, Map<String, String>> infoSections) {
            RedisCatalogDataPlane plane = new RedisCatalogDataPlane() {
                @Override
                public Map<String, String> fetchInstanceInfo(
                        String host, int port, boolean ssl, String username,
                        char[] password, int connectTimeoutSeconds,
                        int operationTimeoutSeconds) {
                    return Collections.emptyMap();
                }

                @Override
                public Map<String, Map<String, String>> fetchInfoSections(
                        String host, int port, boolean ssl, String username,
                        char[] password, int connectTimeoutSeconds,
                        int operationTimeoutSeconds) {
                    return infoSections;
                }
            };
            return new InfrastructureRedisInstanceDetailPanelProvider(plane, resolver(), emptyGateway());
        }

        /** 云清单网关 stub：面板只在 ALIYUN 分支调用 findInstance，这里恒空。 */
        private static io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway emptyGateway() {
            return new io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway() {
                @Override
                public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                        listInstances(String environment, String regionId,
                                InfrastructureProductType productType) {
                    return java.util.Collections.emptyList();
                }

                @Override
                public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                        findInstance(String environment, String regionId,
                                InfrastructureProductType productType, String instanceId) {
                    return java.util.Optional.empty();
                }

                @Override
                public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        listKafkaTopics(String environment, String regionId, String instanceId) {
                    return java.util.Collections.emptyList();
                }

                @Override
                public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        listKafkaConsumerGroups(
                                String environment, String regionId, String instanceId) {
                    return java.util.Collections.emptyList();
                }

                @Override
                public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        findKafkaTopic(String environment, String regionId, String instanceId,
                                String topicName) {
                    return java.util.Optional.empty();
                }

                @Override
                public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        findKafkaConsumerGroup(String environment, String regionId,
                                String instanceId, String groupName) {
                    return java.util.Optional.empty();
                }

                @Override
                public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        listRocketMqTopics(String environment, String regionId, String instanceId) {
                    return java.util.Collections.emptyList();
                }

                @Override
                public java.util.List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        listRocketMqConsumerGroups(
                                String environment, String regionId, String instanceId) {
                    return java.util.Collections.emptyList();
                }

                @Override
                public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        findRocketMqTopic(String environment, String regionId, String instanceId,
                                String topicName) {
                    return java.util.Optional.empty();
                }

                @Override
                public java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource>
                        findRocketMqConsumerGroup(String environment, String regionId,
                                String instanceId, String groupName) {
                    return java.util.Optional.empty();
                }
            };
        }

        private static InfrastructureConnectionResolver resolver() {
            return new InfrastructureConnectionResolver() {
                @Override
                public List<SourceLocator> discoverSources(
                        io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                    return Collections.emptyList();
                }

                @Override
                public <T> T withResolvedConnection(
                        SourceLocator locator,
                        java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
                    Map<String, String> safe = new LinkedHashMap<>();
                    safe.put("host", "r.example.invalid");
                    safe.put("port", "6379");
                    safe.put("ssl", "false");
                    safe.put("username", "default");
                    safe.put("password", "pw");
                    return callback.apply(new ResolvedInfrastructureConnection(
                            locator, "Redis", "r.example.invalid:6379", "default",
                            SecretState.AVAILABLE, "SUCCESS", null, safe,
                            Collections.singletonMap("password", "pw"),
                            Collections.emptyMap()));
                }
            };
        }
    }


    // ──── InfrastructureMilvusCollectionDetailPanelProviderTest ────

    /** Milvus collection 面板：加载状态/行数/维度 + schema 字段子表、凭据回退、fail-closed。 */
    static class InfrastructureMilvusCollectionDetailPanelProviderTest {

        private static final SourceLocator LOCATOR = new SourceLocator(
                "connection-milvus", "self-qa", "cn-shanghai", "mse-milvus",
                "qa-milvus-nacos", "qa", "qa", "public",
                "milvus_conn.properties", "PROPERTIES", "VECTOR_DATABASE", "MILVUS");

        @Test
        void buildsCollectionKvAndSchemaSections() {
            Map<String, Map<String, String>> data = stubData();
            InfrastructureResourcePanelVO panels = provider(
                    dataPlane(data, "Loaded")).buildPanels(source(), target());
            assertEquals("MILVUS_COLLECTION", panels.getPanelKind());
            assertEquals(2, panels.getSections().size());

            InfrastructureResourcePanelVO.Section collection = panels.getSections().get(0);
            Map<String, String> kv = new LinkedHashMap<>();
            collection.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("已加载（可检索）", kv.get("加载状态"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.OK,
                    collection.getEntries().stream()
                            .filter(entry -> entry.getLabel().equals("加载状态"))
                            .findFirst().get().getState());
            assertEquals("1,234", kv.get("行数"));
            assertEquals("768", kv.get("向量维度"));

            InfrastructureResourcePanelVO.Section schema = panels.getSections().get(1);
            assertEquals(2, schema.getRows().size());
            assertEquals(Arrays.asList("id", "Int64", "—", "是"), schema.getRows().get(0));
            assertEquals(Arrays.asList("embedding", "FloatVector", "768", "—"),
                    schema.getRows().get(1));
        }

        @Test
        void unloadedCollectionIsWarnState() {
            InfrastructureResourcePanelVO.Section collection = provider(
                    dataPlane(stubData(), "Unloaded")).buildPanels(source(), target())
                    .getSections().get(0);
            assertEquals("未加载", collection.getEntries().stream()
                    .filter(entry -> entry.getLabel().equals("加载状态"))
                    .findFirst().get().getValue());
            assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                    collection.getEntries().stream()
                            .filter(entry -> entry.getLabel().equals("加载状态"))
                            .findFirst().get().getState());
        }

        @Test
        void allSourcesUnavailableDegradesHonestly() {
            InfrastructureResourcePanelVO.Section collection = provider(
                    dataPlane(new LinkedHashMap<>(), null))
                    .buildPanels(source(), target()).getSections().get(0);
            assertTrue(collection.getEntries().stream().anyMatch(
                    entry -> entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN));
        }

        @Test
        void missingLocatorFailsClosed() {
            InfrastructureSource broken = InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                    .environment("qa").productType(InfrastructureProductType.MILVUS)
                    .instanceId("mse-milvus").safeAttributes(Collections.emptyMap())
                    .build();
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider(dataPlane(stubData(), "Loaded"))
                            .buildPanels(broken, target()));
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    exception.getErrorCode());
        }

        @Test
        void nonCollectionTargetUnsupported() {
            // 2026-11-21 波10 R183 随迁：INSTANCE 已收编（集群级 KV 面板），靶子改用
            // 真正不支持的 QUEUE——「Milvus 面板只认 INSTANCE/COLLECTION」的不变式不变
            // （R175 支持矩阵随迁判例：支持矩阵变了靶子随迁，不是删测试）。
            InfrastructureVerificationTarget badTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.MILVUS)
                            .resourceType(InfrastructureResourceType.QUEUE)
                            .resourceName("mse-milvus").parentPath(null).build();
            assertThrows(UnsupportedOperationException.class,
                    () -> provider(dataPlane(stubData(), "Loaded"))
                            .buildPanels(source(), badTarget));
        }

        private static Map<String, Map<String, String>> stubData() {
            Map<String, Map<String, String>> data = new LinkedHashMap<>();
            Map<String, String> row = new LinkedHashMap<>();
            row.put("name", "aigc_embedding");
            row.put("rowCount", "1234");
            row.put("dimension", "768");
            data.put("aigc_embedding", row);
            return data;
        }

        /** dataPlane stub：详列只返回单 collection 行，loadState 可控。 */
        private static MilvusCatalogDataPlane dataPlane(
                Map<String, Map<String, String>> rowsByCollection, String loadState) {
            return new MilvusCatalogDataPlane() {
                @Override
                public List<String> listCollections(
                        String baseUri, String username, char[] password, int timeoutSeconds) {
                    return Collections.singletonList("aigc_embedding");
                }

                @Override
                public List<Map<String, String>> listCollectionsDetailed(
                        String baseUri, String username, char[] password, int timeoutSeconds) {
                    return rowsByCollection.isEmpty()
                            ? Collections.emptyList()
                            : Collections.singletonList(rowsByCollection.values().iterator().next());
                }

                @Override
                public List<Map<String, String>> describeCollectionFields(
                        String baseUri, String username, char[] password, int timeoutSeconds,
                        String collectionName) {
                    Map<String, String> id = new LinkedHashMap<>();
                    id.put("field", "id");
                    id.put("type", "Int64");
                    id.put("dimension", "—");
                    id.put("primary", "是");
                    Map<String, String> vector = new LinkedHashMap<>();
                    vector.put("field", "embedding");
                    vector.put("type", "FloatVector");
                    vector.put("dimension", "768");
                    vector.put("primary", "");
                    return Arrays.asList(id, vector);
                }

                @Override
                public String getLoadState(
                        String baseUri, String username, char[] password, int timeoutSeconds,
                        String collectionName) {
                    return loadState;
                }
            };
        }

        private static InfrastructureMilvusCollectionDetailPanelProvider provider(MilvusCatalogDataPlane plane) {
            return new InfrastructureMilvusCollectionDetailPanelProvider(plane, resolver(),
                    new InfrastructureModuleProperties());
        }

        private static InfrastructureConnectionResolver resolver() {
            return new InfrastructureConnectionResolver() {
                @Override
                public List<SourceLocator> discoverSources(
                        io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                    return Collections.emptyList();
                }

                @Override
                public <T> T withResolvedConnection(
                        SourceLocator locator,
                        java.util.function.Function<ResolvedInfrastructureConnection, T> callback) {
                    Map<String, String> safe = new LinkedHashMap<>();
                    safe.put("endpointHost", "milvus.example.invalid");
                    safe.put("proxyPort", "19530");
                    safe.put("rwUser", "root");
                    return callback.apply(new ResolvedInfrastructureConnection(
                            locator, "Milvus", "milvus.example.invalid:19530", "root",
                            SecretState.AVAILABLE, "SUCCESS", null, safe,
                            Collections.singletonMap("rw_passwd", "pw"),
                            Collections.emptyMap()));
                }
            };
        }

        private static InfrastructureSource source() {
            return InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                    .environment("qa").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.MILVUS)
                    .registrationAlias("qa-milvus-nacos").instanceId("mse-milvus")
                    .instanceName("mse-milvus").namespaceId("public")
                    .group("qa").dataId("milvus_conn.properties")
                    .connectionLocator(LOCATOR)
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }

        private static InfrastructureVerificationTarget target() {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.MILVUS)
                    .resourceType(InfrastructureResourceType.COLLECTION)
                    .resourceName("aigc_embedding").parentPath(null).build();
        }
    }


    // ──── InfrastructureNacosServiceDetailPanelProviderTest ────

    /**
     * 第五十六轮：InfrastructureNacosServiceDetailPanelProvider 单测——概览 KV（实例/健康/率）
     * +实例明细子表（IP/端口/健康/权重）；fail-closed 分支与异常翻译覆盖。
     */
    static class InfrastructureNacosServiceDetailPanelProviderTest {

        private static final SourceLocator LOCATOR = new SourceLocator(
                "connection-a", "locator-source-a", "cn-test", "mse-nacos",
                "Nacos", "public", "public", "DEFAULT_GROUP", "app.yml",
                "yaml", "nacos-sources", "NACOS");

        private InfrastructureConnectionResolver resolver;
        private NamingService naming;
        private InfrastructureNacosServiceDetailPanelProvider provider;

        @BeforeEach
        void setUp() {
            resolver = mock(InfrastructureConnectionResolver.class);
            naming = mock(NamingService.class);
            provider = new InfrastructureNacosServiceDetailPanelProvider(
                    resolver, new InfrastructureModuleProperties());
            provider.setNamingServiceFactory(props -> {
                if (!"nacos-a:8848".equals(props.getProperty("serverAddr"))) {
                    throw new IllegalArgumentException("serverAddr 未按来源组装");
                }
                return naming;
            });
            when(resolver.withResolvedConnection(any(), any())).thenAnswer(invocation -> {
                Function<ResolvedInfrastructureConnection, Object> callback = invocation.getArgument(1);
                return callback.apply(resolvedConnection());
            });
        }

        private ResolvedInfrastructureConnection resolvedConnection() {
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "nacos-a");
            safe.put("port", "8848");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "synthetic-password");
            return new ResolvedInfrastructureConnection(
                    LOCATOR, "Nacos test connection", "nacos-a:8848", "reader",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private InfrastructureSource source() {
            return InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.NACOS).environment("dev")
                    .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                    .registrationAlias("nacos-a").instanceId("mse-nacos")
                    .instanceName("Nacos")
                    .connectionLocator(LOCATOR).build();
        }

        private InfrastructureVerificationTarget target(String name) {
            return InfrastructureVerificationTarget.builder()
                    .productType(InfrastructureProductType.NACOS)
                    .resourceType(InfrastructureResourceType.SERVICE)
                    .resourceName(name)
                    .build();
        }

        @Test
        void buildPanelsProducesOverviewAndInstanceTable() throws Exception {
            Instance healthy = instance("i-1", "10.0.0.1", 8080, true, 1.0);
            Instance unhealthy = instance("i-2", "10.0.0.2", 8080, false, 0.5);
            when(naming.getAllInstances("order-service"))
                    .thenReturn(Arrays.asList(healthy, unhealthy));

            InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("order-service"));

            assertEquals("NACOS_SERVICE", panel.getPanelKind());
            assertEquals(60, panel.getTtlSeconds());
            assertEquals(2, panel.getSections().size());
            InfrastructureResourcePanelVO.Section overview = panel.getSections().get(0);
            assertEquals("服务概览", overview.getTitle());
            assertEquals("2", valueOf(panel, "实例数"));
            assertEquals("1 / 2", valueOf(panel, "健康实例"));
            InfrastructureResourcePanelVO.Section instances = panel.getSections().get(1);
            assertEquals("实例明细", instances.getTitle());
            assertEquals(Arrays.asList("实例 ID", "IP", "端口", "健康", "权重"), instances.getColumns());
            assertEquals(2, instances.getRows().size());
            assertEquals(Arrays.asList("i-1", "10.0.0.1", "8080", "健康", "1.0"),
                    instances.getRows().get(0));
            assertEquals(Arrays.asList("i-2", "10.0.0.2", "8080", "不健康", "0.5"),
                    instances.getRows().get(1));
        }

        @Test
        void buildPanelsMarksAllHealthyAsOk() throws Exception {
            when(naming.getAllInstances("order-service"))
                    .thenReturn(Collections.singletonList(instance("i-1", "10.0.0.1", 8080, true, 1.0)));
            InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("order-service"));
            assertEquals("OK", stateOf(panel, "健康实例"));
        }

        @Test
        void emptyServiceProducesNoteAndNeutralHealth() throws Exception {
            when(naming.getAllInstances("ghost-service")).thenReturn(Collections.emptyList());
            InfrastructureResourcePanelVO panel = provider.buildPanels(source(), target("ghost-service"));
            assertEquals("—", valueOf(panel, "健康率"));
            assertTrue(panel.getSections().stream()
                    .filter(s -> "instances".equals(s.getKey()))
                    .findFirst().orElseThrow(IllegalStateException::new)
                    .getNote() != null);
        }

        @Test
        void namingFailureTranslatesToSourcePartial() throws Exception {
            when(naming.getAllInstances("order-service"))
                    .thenThrow(new com.alibaba.nacos.api.exception.NacosException(-100, "down"));
            assertThrows(InfrastructureCatalogException.class,
                    () -> provider.buildPanels(source(), target("order-service")));
        }

        @Test
        void nonNacosProviderFailsClosed() {
            // ALIYUN/MSE 来源无 locator 且无 naming 网关——fail-closed SOURCE_DISABLED
            // （与扫描器同纪律），而非 UnsupportedOperationException。
            InfrastructureSource source = InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.ALIYUN).environment("dev")
                    .regionId("cn-test").productType(InfrastructureProductType.NACOS)
                    .registrationAlias("x").instanceId("mse-nacos").instanceName("Nacos")
                    .build();
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider.buildPanels(source, target("order-service")));
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                    exception.getErrorCode());
        }

        private static Instance instance(String id, String ip, int port, boolean healthy, double weight) {
            Instance instance = new Instance();
            instance.setInstanceId(id);
            instance.setIp(ip);
            instance.setPort(port);
            instance.setHealthy(healthy);
            instance.setWeight(weight);
            return instance;
        }

        private static String valueOf(InfrastructureResourcePanelVO panel, String label) {
            return panel.getSections().stream()
                    .filter(s -> s.getEntries() != null)
                    .flatMap(s -> s.getEntries().stream())
                    .filter(e -> label.equals(e.getLabel()))
                    .findFirst().orElseThrow(IllegalStateException::new)
                    .getValue();
        }

        private static String stateOf(InfrastructureResourcePanelVO panel, String label) {
            return panel.getSections().stream()
                    .filter(s -> s.getEntries() != null)
                    .flatMap(s -> s.getEntries().stream())
                    .filter(e -> label.equals(e.getLabel()))
                    .findFirst().orElseThrow(IllegalStateException::new)
                    .getState().name();
        }
    }


    // ──── InfrastructureResourceDetailPanelProviderRegistryTest ────

    /** 面板注册表：产品去重 fail-fast / supports 静态判定 / require 域码翻译。 */
    static class InfrastructureResourceDetailPanelProviderRegistryTest {

        private static ResourceDetailPanelProvider provider(
                InfrastructureProductType productType,
                InfrastructureResourceType resourceType) {
            return new ResourceDetailPanelProvider() {
                @Override
                public Set<InfrastructureProductType> productTypes() {
                    return Collections.singleton(productType);
                }

                @Override
                public Set<InfrastructureResourceType> supportedResourceTypes(
                        InfrastructureProductType type) {
                    return Collections.singleton(resourceType);
                }

                @Override
                public InfrastructureResourcePanelVO buildPanels(
                        InfrastructureSource source,
                        InfrastructureVerificationTarget target) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Test
        void supportsOnlyRegisteredProductAndType() {
            InfrastructureResourceDetailPanelProviderRegistry registry = new InfrastructureResourceDetailPanelProviderRegistry(
                    Collections.singletonList(provider(
                            InfrastructureProductType.REDIS,
                            InfrastructureResourceType.INSTANCE)));
            assertTrue(registry.supports(
                    InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE));
            // 未注册资源类型：fail-closed 不支持
            assertFalse(registry.supports(
                    InfrastructureProductType.REDIS, InfrastructureResourceType.TABLE));
            // 未注册产品：不支持
            assertFalse(registry.supports(
                    InfrastructureProductType.MILVUS, InfrastructureResourceType.COLLECTION));
            // null 入参：不支持（不抛）
            assertFalse(registry.supports(null, null));
        }

        @Test
        void requireUnknownProductTranslatesToUnsupported() {
            InfrastructureResourceDetailPanelProviderRegistry registry = new InfrastructureResourceDetailPanelProviderRegistry(
                    Collections.emptyList());
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> registry.require(InfrastructureProductType.MILVUS));
            assertEquals(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE,
                    exception.getErrorCode());
        }

        @Test
        void duplicateProductFailsFast() {
            ResourceDetailPanelProvider first = provider(
                    InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX);
            ResourceDetailPanelProvider second = provider(
                    InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX);
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureResourceDetailPanelProviderRegistry(Arrays.asList(first, second)));
        }

        @Test
        void nullProductSetFailsFast() {
            ResourceDetailPanelProvider broken = new ResourceDetailPanelProvider() {
                @Override
                public Set<InfrastructureProductType> productTypes() {
                    return null;
                }

                @Override
                public Set<InfrastructureResourceType> supportedResourceTypes(
                        InfrastructureProductType productType) {
                    return Collections.emptySet();
                }

                @Override
                public InfrastructureResourcePanelVO buildPanels(
                        InfrastructureSource source,
                        InfrastructureVerificationTarget target) {
                    throw new UnsupportedOperationException();
                }
            };
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureResourceDetailPanelProviderRegistry(
                            Collections.singletonList(broken)));
        }
    }

}

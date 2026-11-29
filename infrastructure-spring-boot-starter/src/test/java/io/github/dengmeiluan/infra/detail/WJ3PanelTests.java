package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-21 波9 W-J3 面板覆盖矩阵补缺：ES INSTANCE（集群级 KV——索引/别名/数据流
 * 计数与健康汇聚，全部来自既有 _cat 详列通道）与 Database provider 的 SCHEMA/INSTANCE
 * 支持矩阵（PG 系四类型 / MySQL 系三类型，SCHEMA 只随实际产出点亮）。
 *
 * <p>域套件容器（同 InstancePanelTests/R166PanelTests 判例）：嵌套成员经
 * @SelectClasses 显式选中，由 platform suite 引擎逐类执行——surefire 默认类路径
 * 扫描会跳过带 $ 的嵌套类。</p>
 */
@org.junit.platform.suite.api.Suite
@org.junit.platform.suite.api.SelectClasses({
        WJ3PanelTests.EsInstancePanelTest.class,
        WJ3PanelTests.MilvusInstancePanelTest.class,
        WJ3PanelTests.DatabasePanelSupportMatrixTest.class})
public final class WJ3PanelTests {
    private WJ3PanelTests() {
    }

    /** 共享：直连 resolver 替身（同 R166PanelTests 范式，回调拿到内存连接）。 */
    private static InfrastructureConnectionResolver resolverOf(
            final ResolvedInfrastructureConnection connection) {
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
                return callback.apply(connection);
            }
        };
    }

    // ──── ES INSTANCE ────

    static class EsInstancePanelTest {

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

        private static InfrastructureVerificationTarget instanceTarget() {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName("mse-es-test").parentPath(null).build();
        }

        /** 详列三面可控 stub（默认 fail-closed 全空）。 */
        private static class StubPlane implements ElasticsearchCatalogDataPlane {
            List<Map<String, String>> indexRows = Collections.emptyList();
            List<Map<String, String>> aliasRows = Collections.emptyList();
            List<Map<String, String>> dataStreamRows = Collections.emptyList();
            Map<String, String> clusterHealth = Collections.emptyMap();

            @Override
            public List<String> listIndices(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listIndicesDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return indexRows;
            }

            @Override
            public List<Map<String, String>> listAliasesDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return aliasRows;
            }

            @Override
            public List<Map<String, String>> listDataStreamsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return dataStreamRows;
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
            public Map<String, String> getClusterHealth(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return clusterHealth;
            }
        }

        private static InfrastructureElasticsearchIndexDetailPanelProvider provider(
                StubPlane plane) {
            return new InfrastructureElasticsearchIndexDetailPanelProvider(
                    plane, resolverOf(connection()), new InfrastructureModuleProperties());
        }

        private static Map<String, String> kv(InfrastructureResourcePanelVO panels) {
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries()
                    .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            return kv;
        }

        @Test
        public void instancePanelAggregatesCountsAndWorstHealth() {
            StubPlane plane = new StubPlane();
            plane.indexRows = Arrays.asList(
                    row("orders-2026", "GREEN"),
                    row("payments", "GREEN"),
                    row("logs-app", "YELLOW"));
            plane.aliasRows = Arrays.asList(aliasRow("orders"), aliasRow("payments"));
            plane.dataStreamRows = Collections.singletonList(dsRow("logs-app"));
            // clusterHealth 默认空（波10 R183：_cluster/health 不可得时的降级路径）
            // ——健康按索引面汇聚取最差，hint 如实标注口径，不冒充集群级判定

            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());

            assertEquals("ELASTICSEARCH_INSTANCE", panels.getPanelKind());
            Map<String, String> kv = kv(panels);
            assertEquals("3", kv.get("索引总数"));
            assertEquals("黄色（副本分片未分配）", kv.get("集群健康（最差索引）"));
            assertEquals("2", kv.get("别名总数"));
            assertEquals("1", kv.get("数据流总数"));
            // 健康汇聚取最差：YELLOW 存在即黄（有 RED 则红——下一测钉住）
            assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                    panels.getSections().get(0).getEntries().stream()
                            .filter(entry -> "集群健康（最差索引）".equals(entry.getLabel()))
                            .findFirst().get().getState());
        }

        // ── 2026-11-21 波10 R183：集群级健康（getClusterHealth）替换「最差索引冒充」 ──

        @Test
        public void instancePanelPrefersClusterLevelHealthWhenAvailable() {
            StubPlane plane = new StubPlane();
            Map<String, String> health = new LinkedHashMap<>();
            health.put("status", "GREEN");
            health.put("numberOfNodes", "3");
            health.put("activeShards", "146");
            health.put("cluster_name", "es-uat");
            health.put("version", "8.14.3");
            plane.clusterHealth = health;
            plane.indexRows = Arrays.asList(
                    row("orders-2026", "GREEN"), row("payments", "GREEN"));
            plane.aliasRows = Collections.singletonList(aliasRow("orders"));

            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());

            Map<String, String> kv = kv(panels);
            // 集群级判定优先：键名不再带「最差索引」后缀，hint 是集群级口径
            assertEquals("绿色（全部主副分片已分配）", kv.get("集群健康"));
            assertEquals("3", kv.get("节点数"));
            assertEquals("146", kv.get("活跃分片"));
            assertEquals("es-uat", kv.get("集群名"));
            assertEquals("8.14.3", kv.get("版本"));
            assertFalse(kv.containsKey("集群健康（最差索引）"),
                    "集群级健康到手不再走索引面汇聚降级");
            // 计数维度保留（既有 _cat 详列通道）
            assertEquals("2", kv.get("索引总数"));
            assertEquals("1", kv.get("别名总数"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.OK,
                    panels.getSections().get(0).getEntries().stream()
                            .filter(entry -> "集群健康".equals(entry.getLabel()))
                            .findFirst().get().getState());
        }

        @Test
        public void clusterHealthWithEmptyIndicesShowsZeroCountInsteadOfUnreachable() {
            StubPlane plane = new StubPlane();
            Map<String, String> health = new LinkedHashMap<>();
            health.put("status", "YELLOW");
            plane.clusterHealth = health;
            // 详列空列表但集群级健康已到手：是「空集群」而非「不可达」——计数 0 如实下发
            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());
            Map<String, String> kv = kv(panels);
            assertEquals("黄色（副本分片未分配）", kv.get("集群健康"));
            assertEquals("0", kv.get("索引总数"));
            assertFalse(kv.containsKey("暂无详列数据"));
        }

        @Test
        public void redHealthWinsOverYellowAndGreen() {
            StubPlane plane = new StubPlane();
            plane.indexRows = Arrays.asList(
                    row("orders-2026", "GREEN"),
                    row("broken", "RED"));
            Map<String, String> kv = kv(provider(plane).buildPanels(source(), instanceTarget()));
            assertEquals("红色（主分片未分配）", kv.get("集群健康（最差索引）"));
        }

        @Test
        public void instancePanelDegradesHonestlyWhenDetailedListingUnavailable() {
            StubPlane plane = new StubPlane();
            // 三面全空（不可达与真空集群不可分）：WARN 如实标注，计数不发——
            // 拿 0 冒充真空集群是编造（version/节点数同理省略，数据面无现成端点）
            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                    entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                            && entry.getValue().contains("暂无详列数据")));
            Map<String, String> kv = kv(panels);
            assertFalse(kv.containsKey("索引总数"));
            assertFalse(kv.containsKey("集群健康（最差索引）"));
        }

        @Test
        public void supportsInstanceBesidesIndexAliasDataStream() {
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.INDEX,
                    InfrastructureResourceType.ALIAS,
                    InfrastructureResourceType.DATA_STREAM)),
                    provider(new StubPlane()).supportedResourceTypes(
                            InfrastructureProductType.ELASTICSEARCH));
        }

        private static Map<String, String> row(String index, String health) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("index", index);
            row.put("health", health);
            return row;
        }

        private static Map<String, String> aliasRow(String alias) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("alias", alias);
            return row;
        }

        private static Map<String, String> dsRow(String name) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("name", name);
            return row;
        }
    }

    // ──── Milvus INSTANCE（波10 R183：既有通道聚合，不新造端点） ────

    static class MilvusInstancePanelTest {

        private static final SourceLocator LOCATOR = new SourceLocator(
                "connection-milvus", "self-qa", "cn-shanghai", "mse-milvus",
                "qa-milvus-nacos", "qa", "qa", "public",
                "milvus_conn.properties", "PROPERTIES", "VECTOR_DATABASE", "MILVUS");

        private static ResolvedInfrastructureConnection connection() {
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("endpointHost", "milvus.example.invalid");
            safe.put("proxyPort", "19530");
            safe.put("rwUser", "root");
            return new ResolvedInfrastructureConnection(
                    LOCATOR, "Milvus", "milvus.example.invalid:19530", "root",
                    SecretState.AVAILABLE, "SUCCESS", null, safe,
                    Collections.singletonMap("rw_passwd", "pw"),
                    Collections.emptyMap());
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

        private static InfrastructureVerificationTarget instanceTarget() {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.MILVUS)
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName("mse-milvus").parentPath(null).build();
        }

        /** 详列多行 + 逐 collection loadState 可控 stub（v2 REST 无 overview 的聚合面）。 */
        private static class StubPlane implements io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane {
            List<Map<String, String>> detailRows = Collections.emptyList();
            Map<String, String> loadStates = Collections.emptyMap();

            @Override
            public List<String> listCollections(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                List<String> names = new java.util.ArrayList<>();
                for (Map<String, String> row : detailRows) {
                    names.add(row.get("name"));
                }
                return names;
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(
                    String baseUri, String username, char[] password, int timeoutSeconds) {
                return detailRows;
            }

            @Override
            public String getLoadState(
                    String baseUri, String username, char[] password, int timeoutSeconds,
                    String collectionName) {
                return loadStates.get(collectionName);
            }
        }

        private static InfrastructureMilvusCollectionDetailPanelProvider provider(
                StubPlane plane) {
            return new InfrastructureMilvusCollectionDetailPanelProvider(
                    plane, resolverOf(connection()), new InfrastructureModuleProperties());
        }

        private static Map<String, String> kv(InfrastructureResourcePanelVO panels) {
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries()
                    .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            return kv;
        }

        @Test
        public void instancePanelAggregatesCountRowsAndLoadState() {
            StubPlane plane = new StubPlane();
            plane.detailRows = Arrays.asList(
                    collectionRow("aigc", "1200000"),
                    collectionRow("faq", "3400"),
                    collectionRow("raw_logs", null));
            Map<String, String> states = new LinkedHashMap<>();
            states.put("aigc", "Loaded");
            states.put("faq", "Loaded");
            states.put("raw_logs", "Unloaded");
            plane.loadStates = states;

            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());

            assertEquals("MILVUS_INSTANCE", panels.getPanelKind());
            Map<String, String> kv = kv(panels);
            assertEquals("3", kv.get("Collection 总数"));
            assertEquals("1,203,400", kv.get("总行数"));
            assertEquals("已加载（可检索） 2、未加载 1", kv.get("加载态分布"));
        }

        @Test
        public void partialRowCountsAndLoadStatesHintHonestly() {
            StubPlane plane = new StubPlane();
            plane.detailRows = Arrays.asList(
                    collectionRow("aigc", "100"),
                    collectionRow("missing_stats", null));
            Map<String, String> states = new LinkedHashMap<>();
            states.put("aigc", "Loaded");
            // missing_stats 的 loadState 取不到（null）→ 分布只计可得面
            plane.loadStates = states;

            Map<String, String> kv = kv(provider(plane).buildPanels(source(), instanceTarget()));
            assertEquals("100", kv.get("总行数"));
            assertEquals("已加载（可检索） 1", kv.get("加载态分布"));
        }

        @Test
        public void instancePanelDegradesHonestlyWhenDetailedListingUnavailable() {
            StubPlane plane = new StubPlane();
            // 详列空列表（不可达与空库不可分）：WARN 如实标注，计数不发
            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget());
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                    entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                            && entry.getValue().contains("暂无详列数据")));
            assertFalse(kv(panels).containsKey("Collection 总数"));
        }

        @Test
        public void supportsInstanceBesidesCollection() {
            // 2026-11-21 波10 R183 随迁：INSTANCE 收编（既有通道聚合的集群级 KV）
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.COLLECTION)),
                    provider(new StubPlane()).supportedResourceTypes(
                            InfrastructureProductType.MILVUS));
        }

        private static Map<String, String> collectionRow(String name, String rowCount) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("name", name);
            if (rowCount != null) {
                row.put("rowCount", rowCount);
            }
            return row;
        }
    }

    // ──── Database provider 支持矩阵（SCHEMA/INSTANCE 收编） ────

    static class DatabasePanelSupportMatrixTest {

        /** scanner 替身：支持矩阵测试只看 supportedResourceTypes/分派，不触数据面。 */
        private static InfrastructureDatabaseDetailPanelProvider provider() {
            return new InfrastructureDatabaseDetailPanelProvider(
                    Mockito.mock(io.github.dengmeiluan.infra.scanner.InfrastructureDatabaseResourceScanner.class));
        }

        @Test
        public void postgresFamilySupportsSchemaAndInstance() {
            // PG 系四类型：SCHEMA 随 scanner 实际产出点亮（isPostgres 分支）
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.DATABASE,
                    InfrastructureResourceType.SCHEMA,
                    InfrastructureResourceType.TABLE)),
                    provider().supportedResourceTypes(InfrastructureProductType.POSTGRESQL));
            assertEquals(provider().supportedResourceTypes(InfrastructureProductType.POSTGRESQL),
                    provider().supportedResourceTypes(
                            InfrastructureProductType.POLARDB_POSTGRESQL));
        }

        @Test
        public void mysqlFamilyHasNoSchema() {
            // MySQL 系三类型：scanner 不产 SCHEMA（resourceTypes 判例），点亮了就是
            // 点了必空的死页签；INSTANCE 面板两系都有
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.DATABASE,
                    InfrastructureResourceType.TABLE)),
                    provider().supportedResourceTypes(InfrastructureProductType.MYSQL));
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.DATABASE,
                    InfrastructureResourceType.TABLE)),
                    provider().supportedResourceTypes(InfrastructureProductType.RDS));
        }

        @Test
        public void oracleAndSqlServerSupportAllFourDatabaseTypes() {
            // 2026-11-29 2.0.370 产线验收：ORACLE/SQLSERVER 的 INSTANCE 抽屉曾是空面板
            // （provider 支持集漏了这两种产品）。同时 scanner 自本版起真实产出 SCHEMA
            // （owner / 架构枚举），四类全亮才对得上「声明=产出=可点」。
            for (InfrastructureProductType product : Arrays.asList(
                    InfrastructureProductType.ORACLE, InfrastructureProductType.SQLSERVER)) {
                assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.DATABASE,
                        InfrastructureResourceType.SCHEMA,
                        InfrastructureResourceType.TABLE)),
                        provider().supportedResourceTypes(product), product.name());
            }
        }

        @Test
        public void everyDatabaseProductSupportsInstancePanel() {
            // 普查门禁：DB 族任一产品缺失 INSTANCE 面板 = 资源中心「有行无内容」空抽屉。
            for (InfrastructureProductType product : InfrastructureProductType.values()) {
                if (!product.isDatabase()) {
                    continue;
                }
                assertTrue(provider().supportedResourceTypes(product)
                                .contains(InfrastructureResourceType.INSTANCE),
                        product.name() + " 必须有 INSTANCE 面板（否则抽屉空面板）");
            }
        }

        @Test
        public void registryLightsUpSchemaAndInstancePanels() {
            InfrastructureResourceDetailPanelProviderRegistry registry =
                    new InfrastructureResourceDetailPanelProviderRegistry(Collections
                            .<ResourceDetailPanelProvider>singletonList(provider()));
            assertTrue(registry.supports(InfrastructureProductType.POSTGRESQL,
                    InfrastructureResourceType.SCHEMA),
                    "SCHEMA 面板点亮——前端详情抽屉的 SCHEMA 页签不再落 UNSUPPORTED_RESOURCE_TYPE");
            assertTrue(registry.supports(InfrastructureProductType.POSTGRESQL,
                    InfrastructureResourceType.INSTANCE));
            assertTrue(registry.supports(InfrastructureProductType.MYSQL,
                    InfrastructureResourceType.INSTANCE));
            assertFalse(registry.supports(InfrastructureProductType.MYSQL,
                    InfrastructureResourceType.SCHEMA),
                    "MySQL 系无 SCHEMA 资源，不点亮（fail-closed）");
        }

        @Test
        public void unsupportedTypeStillRejected() {
            // 支持面扩了但不变式还在：TABLE 之外的未支持类型（如 TOPIC）仍拒绝
            InfrastructureVerificationTarget topicTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.MYSQL)
                            .resourceType(InfrastructureResourceType.TOPIC)
                            .resourceName("t").parentPath(null).build();
            org.junit.jupiter.api.Assertions.assertThrows(
                    UnsupportedOperationException.class,
                    () -> provider().buildPanels(source(InfrastructureProductType.MYSQL), topicTarget));
        }

        private static InfrastructureSource source(InfrastructureProductType productType) {
            return InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(productType)
                    .registrationAlias("uat-config-nacos").instanceId("db-test")
                    .instanceName("db-test").namespaceId("public")
                    .group("uat").dataId("db_conn.properties")
                    .connectionLocator(new SourceLocator(
                            "connection-db", "aliyun-uat", "cn-shanghai", "db-test",
                            "uat-config-nacos", "uat", "uat", "public",
                            "db_conn.properties", "PROPERTIES", "DATABASE",
                            productType.name()))
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }
    }
}

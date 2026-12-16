package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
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

/**
 * 2026-11-21 波8 R166 B4 面板扩列：RabbitMQ QUEUE/EXCHANGE（管理 HTTP API 只读详情）
 * 与 ES ALIAS/DATA_STREAM（别名目标索引 / 数据流后备索引+时间字段）。
 * 结构面走元信息面板 SPI（definitionKindOf 不放行无端点的 kind——判例见该方法注释）。
 *
 * <p>域套件容器（同 InstancePanelTests 判例）：嵌套成员经 @SelectClasses 显式选中，
 * 由 platform suite 引擎逐类执行——surefire 默认类路径扫描会跳过带 $ 的嵌套类。</p>
 */
@org.junit.platform.suite.api.Suite
@org.junit.platform.suite.api.SelectClasses({
        R166PanelTests.InfrastructureRabbitMqDetailPanelProviderTest.class,
        R166PanelTests.EsAliasDataStreamPanelTest.class})
public final class R166PanelTests {

    private R166PanelTests() {
    }

    /** 共享：直连 resolver 替身（同 InstancePanelTests 范式，回调拿到内存连接）。 */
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

    // ──── RabbitMQ ────

    static class InfrastructureRabbitMqDetailPanelProviderTest {

        private static final SourceLocator LOCATOR = new SourceLocator(
                "connection-mq", "aliyun-uat", "cn-shanghai", "amq-mq-test",
                "uat-config-nacos", "uat", "uat", "public",
                "mq_conn.properties", "PROPERTIES", "SEARCH", "RABBITMQ");

        private static ResolvedInfrastructureConnection connection() {
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "mq.example.invalid");
            safe.put("port", "5672");
            safe.put("username", "guest");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "pw");
            return new ResolvedInfrastructureConnection(
                    LOCATOR, "RabbitMQ test", "amqp://mq.example.invalid:5672", "guest",
                    SecretState.AVAILABLE, "SUCCESS", null, safe, secrets,
                    Collections.emptyMap());
        }

        private static InfrastructureSource source(
                io.github.dengmeiluan.infra.catalog.InfrastructureProviderType providerType) {
            return InfrastructureSource.builder()
                    .providerType(providerType)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.RABBITMQ)
                    .registrationAlias("uat-config-nacos").instanceId("amq-mq-test")
                    .instanceName("amq-mq-test").namespaceId("public")
                    .group("uat").dataId("mq_conn.properties")
                    .connectionLocator(LOCATOR)
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }

        private static InfrastructureVerificationTarget target(InfrastructureResourceType type,
                String name) {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.RABBITMQ)
                    .resourceType(type).resourceName(name).parentPath(null).build();
        }

        /** 记录调用的 data plane stub（fail-closed 默认值全空）。 */
        private static class StubPlane implements RabbitMqCatalogDataPlane {
            Map<String, String> queueDetail;
            List<Map<String, String>> bindings = Collections.emptyList();
            Map<String, String> overview;
            String queuePathName;
            String exchangePathName;

            @Override
            public List<String> listQueues(String managementBaseUri, String virtualHost,
                    String username, char[] password, int timeoutSeconds) {
                return Collections.emptyList();
            }

            @Override
            public List<String> listExchanges(String managementBaseUri, String virtualHost,
                    String username, char[] password, int timeoutSeconds) {
                return Collections.emptyList();
            }

            @Override
            public Map<String, String> getQueueDetail(String managementBaseUri,
                    String virtualHost, String username, char[] password,
                    int timeoutSeconds, String queueName) {
                this.queuePathName = queueName;
                return queueDetail;
            }

            @Override
            public List<Map<String, String>> listExchangeBindings(String managementBaseUri,
                    String virtualHost, String username, char[] password,
                    int timeoutSeconds, String exchangeName) {
                this.exchangePathName = exchangeName;
                return bindings;
            }

            @Override
            public Map<String, String> getOverview(
                    String managementBaseUri, String username, char[] password,
                    int timeoutSeconds) {
                return overview;
            }
        }

        private static InfrastructureRabbitMqDetailPanelProvider provider(StubPlane plane) {
            return new InfrastructureRabbitMqDetailPanelProvider(
                    resolverOf(connection()), plane, new InfrastructureModuleProperties());
        }

        @Test
        public void registrySupportsQueueAndExchangeForRabbitMq() {
            InfrastructureResourceDetailPanelProviderRegistry registry =
                    new InfrastructureResourceDetailPanelProviderRegistry(Collections
                            .<ResourceDetailPanelProvider>singletonList(provider(new StubPlane())));
            assertTrue(registry.supports(InfrastructureProductType.RABBITMQ,
                    InfrastructureResourceType.QUEUE));
            assertTrue(registry.supports(InfrastructureProductType.RABBITMQ,
                    InfrastructureResourceType.EXCHANGE));
            // 2026-11-21 波10 R183 随迁：INSTANCE 收编（/api/overview 集群级 KV 面板）——
            // 支持集从二元变三元，断言随迁而非删除（R175 支持矩阵随迁判例）。
            assertTrue(registry.supports(InfrastructureProductType.RABBITMQ,
                    InfrastructureResourceType.INSTANCE));
        }

        // ── 2026-11-21 波10 R183 W-J3：RabbitMQ INSTANCE 集群级面板 ──────────

        @Test
        public void instancePanelAggregatesOverviewKv() {
            StubPlane plane = new StubPlane();
            Map<String, String> overview = new LinkedHashMap<>();
            overview.put("product_version", "3.12.0");
            overview.put("cluster_name", "rabbit@node-1");
            overview.put("queue_total", "12");
            overview.put("messages", "12345");
            overview.put("messages_ready", "12000");
            overview.put("messages_unacknowledged", "345");
            overview.put("publish_rate", "1.5");
            overview.put("deliver_get_rate", "0.8");
            plane.overview = overview;

            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.INSTANCE, "amq-mq-test"));
            assertEquals("RABBITMQ_INSTANCE", panels.getPanelKind());
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries()
                    .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("rabbit@node-1", kv.get("集群名"));
            assertEquals("3.12.0", kv.get("RabbitMQ 版本"));
            assertEquals("12", kv.get("队列总数"));
            assertEquals("12,345", kv.get("消息堆积"), "堆积值千分位格式化");
            assertEquals("12,000", kv.get("待投递（ready）"));
            assertEquals("345", kv.get("未确认（unacked）"));
            assertEquals("1.5", kv.get("发布速率（/s）"));
            assertEquals("0.8", kv.get("投递速率（/s）"));
        }

        @Test
        public void instancePanelDegradesHonestlyWhenOverviewUnavailable() {
            StubPlane plane = new StubPlane();
            // overview=null（管理 API 关闭/权限不足）：WARN 如实标注，不编造数值
            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.INSTANCE, "amq-mq-test"));
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                    entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                            && entry.getValue().contains("暂无集群概览")));
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries()
                    .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertFalse(kv.containsKey("队列总数"), "overview 取不到时计数不发");
        }

        @Test
        public void cloudManagedQueuePanelExplainsInsteadOfFailingClosed() {
            // 云托管队列已由云 OpenAPI 入库；点开必须是如实说明，不能抛 SOURCE_DISABLED。
            StubPlane plane = new StubPlane();
            ResolvedInfrastructureConnection cloud = connection();
            Map<String, String> safe = new LinkedHashMap<>(cloud.getSafeFields());
            safe.put("host", "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "pw");
            ResolvedInfrastructureConnection cloudConn = new ResolvedInfrastructureConnection(
                    LOCATOR, "RabbitMQ cloud", "amqp://cloud:5672", "u",
                    SecretState.AVAILABLE, "SUCCESS", null, safe,
                    secrets, Collections.emptyMap());
            InfrastructureRabbitMqDetailPanelProvider provider =
                    new InfrastructureRabbitMqDetailPanelProvider(
                            resolverOf(cloudConn), plane, new InfrastructureModuleProperties());

            InfrastructureResourcePanelVO panel = provider.buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.QUEUE, "area_news_content_queue"));

            assertEquals("RABBITMQ_QUEUE", panel.getPanelKind());
            String flat = String.valueOf(panel.getSections());
            assertTrue(flat.contains("云托管"), "必须说明这是云托管队列");
            assertTrue(flat.contains("amqp-cn-zvp2ct6pk004.***.aliyuncs.com"),
                    "接入主机必须脱敏，仅保留承载前缀与根域");
            assertFalse(flat.contains("cn-shanghai-867405-a-internal"),
                    "绝不允许在面板中暴露原始内网主机段");
            assertTrue(flat.contains("area_news_content_queue"));
            // 承载实例必须显式可读：用户要知道队列落在哪个云实例，而不只是一串域名
            assertTrue(flat.contains("承载实例"), "必须给出承载实例行");
            assertTrue(flat.contains("amqp-cn-zvp2ct6pk004"), "承载实例 = 主机首段");
            // 不触管理 HTTP：任何管理面调用都是错的（云托管无 15672）
            assertNull(plane.queuePathName, "云托管队列不得走 15672 管理面取详情");
        }

        /** 2026-11-29：云托管交换机（阿里云 ListExchanges 入库）同样不得 SOURCE_DISABLED。 */
        @Test
        public void cloudManagedExchangePanelExplainsInsteadOfFailingClosed() {
            StubPlane plane = new StubPlane();
            ResolvedInfrastructureConnection cloud = connection();
            Map<String, String> safe = new LinkedHashMap<>(cloud.getSafeFields());
            safe.put("host", "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", "pw");
            ResolvedInfrastructureConnection cloudConn = new ResolvedInfrastructureConnection(
                    LOCATOR, "RabbitMQ cloud", "amqp://cloud:5672", "u",
                    SecretState.AVAILABLE, "SUCCESS", null, safe,
                    secrets, Collections.emptyMap());
            InfrastructureRabbitMqDetailPanelProvider provider =
                    new InfrastructureRabbitMqDetailPanelProvider(
                            resolverOf(cloudConn), plane, new InfrastructureModuleProperties());

            InfrastructureResourcePanelVO panel = provider.buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.EXCHANGE, "area_news_content_exchange"));

            assertEquals("RABBITMQ_EXCHANGE", panel.getPanelKind());
            String flat = String.valueOf(panel.getSections());
            assertTrue(flat.contains("云托管"), "必须说明这是云托管交换机");
            assertTrue(flat.contains("area_news_content_exchange"));
            assertTrue(flat.contains("承载实例"), "必须给出承载实例行");
            assertTrue(flat.contains("amqp-cn-zvp2ct6pk004"), "承载实例 = 主机首段");
            assertNull(plane.exchangePathName, "云托管交换机不得走 15672 管理面取绑定");
        }

        @Test
        public void carrierInstanceComesFromHostHead() {
            assertEquals("amqp-cn-zvp2ct6pk004",
                    InfrastructureRabbitMqDetailPanelProvider.carrierInstanceFromHost(
                            "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
            assertEquals("amqp-zpqokqwp",
                    InfrastructureRabbitMqDetailPanelProvider.carrierInstanceFromHost(
                            "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            assertNull(InfrastructureRabbitMqDetailPanelProvider.carrierInstanceFromHost(null));
        }

        @Test
        public void cloudManagedHostRecognitionDistinguishesFromSelfHosted() {
            assertTrue(InfrastructureRabbitMqDetailPanelProvider.isCloudManagedHost(
                    "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
            assertTrue(InfrastructureRabbitMqDetailPanelProvider.isCloudManagedHost(
                    "amqp-zpqokqwp-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
            // 自建 RabbitMQ（任何普通主机）不得被判成云托管
            assertFalse(InfrastructureRabbitMqDetailPanelProvider.isCloudManagedHost("rabbit.internal"));
            assertFalse(InfrastructureRabbitMqDetailPanelProvider.isCloudManagedHost("mq.example.invalid"));
            assertFalse(InfrastructureRabbitMqDetailPanelProvider.isCloudManagedHost(null));
        }

        @Test
        public void instancePanelOfAliyunSourceFailsClosedWithSourceDisabled() {
            // NACOS-only 判例复用：ALIYUN 来源无管理 API 通道（QUEUE/EXCHANGE 同判）
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider(new StubPlane()).buildPanels(
                            source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN),
                            target(InfrastructureResourceType.INSTANCE, "amq-mq-test")));
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, exception.getErrorCode());
        }

        @Test
        public void queuePanelsCarryConsumersBacklogAndArguments() {
            StubPlane plane = new StubPlane();
            Map<String, String> detail = new LinkedHashMap<>();
            detail.put("name", "orders.dead");
            detail.put("type", "quorum");
            detail.put("state", "running");
            detail.put("consumers", "3");
            detail.put("messages", "12,345".replace(",", ""));
            detail.put("messages_ready", "12000");
            detail.put("messages_unacknowledged", "345");
            detail.put("durable", "true");
            detail.put("auto_delete", "false");
            detail.put("exclusive", "false");
            detail.put("arguments", "x-max-length=10000, x-queue-type=quorum");
            plane.queueDetail = detail;

            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.QUEUE, "orders.dead"));
            assertEquals("RABBITMQ_QUEUE", panels.getPanelKind());
            assertEquals("orders.dead", plane.queuePathName, "详情按队列名下钻");
            InfrastructureResourcePanelVO.Section section = panels.getSections().get(0);
            assertEquals(InfrastructureResourcePanelVO.SectionType.KV_TABLE, section.getType());
            Map<String, String> kv = new LinkedHashMap<>();
            section.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("quorum（仲裁队列）", kv.get("类型"));
            assertEquals("运行中", kv.get("运行状态"));
            assertEquals("3", kv.get("消费者数"));
            assertEquals("12,345", kv.get("消息堆积"), "堆积值千分位格式化（PanelTextFormats 口径）");
            assertEquals("12,000", kv.get("待投递（ready）"));
            assertEquals("345", kv.get("未确认（unacked）"));
            assertEquals("是", kv.get("持久化"));
            assertEquals("否", kv.get("自动删除"));
            assertTrue(kv.get("参数（arguments）").contains("x-max-length=10000"),
                    "队列参数（arguments）平铺可读");
        }

        @Test
        public void queueArgumentsAreSanitizedBeforeEnteringPanel() {
            // 2026-11-21 波9：arguments 由声明方任意填——凭据/坐标形态整值打码，超长截断
            StubPlane plane = new StubPlane();
            Map<String, String> detail = new LinkedHashMap<>();
            detail.put("name", "orders.secret");
            detail.put("arguments", "x-max-priority=5, password=hunter2");
            plane.queueDetail = detail;
            Map<String, String> kv = new LinkedHashMap<>();
            provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.QUEUE, "orders.secret"))
                    .getSections().get(0).getEntries()
                    .forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("***", kv.get("参数（arguments）"),
                    "arguments 含凭据形态必须整值打码（实际=" + kv.get("参数（arguments）") + "）");

            detail.put("arguments", "x-long=" + String.join("", Collections.nCopies(400, "a")));
            Map<String, String> kvLong = new LinkedHashMap<>();
            provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.QUEUE, "orders.secret"))
                    .getSections().get(0).getEntries()
                    .forEach(entry -> kvLong.put(entry.getLabel(), entry.getValue()));
            String shown = kvLong.get("参数（arguments）");
            assertTrue(shown.endsWith("…") && shown.length() <= 201,
                    "超长 arguments 截断到上限+尾标（实际长度=" + shown.length() + "）");
        }

        @Test
        public void queueDetailMissDegradesHonestlyWithWarnEntry() {
            StubPlane plane = new StubPlane();
            plane.queueDetail = null;
            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.QUEUE, "gone.queue"));
            InfrastructureResourcePanelVO.Entry warn = panels.getSections().get(0).getEntries()
                    .stream().filter(entry -> entry.getState()
                            == InfrastructureResourcePanelVO.EntryState.WARN)
                    .findFirst().orElse(null);
            assertNotNull(warn, "详情取不到必须出 WARN 条目（fail-closed，不编造数值）");
            assertTrue(warn.getValue().contains("暂无详列数据"));
        }

        @Test
        public void exchangePanelsListBindingsWithTranslatedTypes() {
            StubPlane plane = new StubPlane();
            Map<String, String> toQueue = new LinkedHashMap<>();
            toQueue.put("destination", "orders.dead");
            toQueue.put("destination_type", "queue");
            toQueue.put("routing_key", "order.#");
            toQueue.put("properties_key", "order.#");
            Map<String, String> toExchange = new LinkedHashMap<>();
            toExchange.put("destination", "dlx.fanout");
            toExchange.put("destination_type", "exchange");
            toExchange.put("routing_key", "#");
            toExchange.put("properties_key", "#");
            plane.bindings = Arrays.asList(toQueue, toExchange);

            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(
                    source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS),
                    target(InfrastructureResourceType.EXCHANGE, "order.topic"));
            assertEquals("RABBITMQ_EXCHANGE", panels.getPanelKind());
            assertEquals("order.topic", plane.exchangePathName, "绑定按 exchange 名下钻（source 方向）");
            InfrastructureResourcePanelVO.Section bindings = panels.getSections().get(0);
            assertEquals(InfrastructureResourcePanelVO.SectionType.CHILD_TABLE, bindings.getType());
            assertEquals(Arrays.asList(
                    Arrays.asList("orders.dead", "队列", "order.#", "order.#"),
                    Arrays.asList("dlx.fanout", "Exchange", "#", "#")),
                    bindings.getRows());
        }

        @Test
        public void aliyunSourceFailsClosedWithSourceDisabled() {
            // 云清单网关没有 RabbitMQ 队列/交换机 API——scanner 侧同判，面板如实不可用
            InfrastructureCatalogException exception = assertThrows(
                    InfrastructureCatalogException.class,
                    () -> provider(new StubPlane()).buildPanels(
                            source(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN),
                            target(InfrastructureResourceType.QUEUE, "orders.dead")));
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED, exception.getErrorCode());
        }
    }

    // ──── ES ALIAS / DATA_STREAM ────

    static class EsAliasDataStreamPanelTest {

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

        private static class StubPlane extends
                io.github.dengmeiluan.infra.core.DefaultInfrastructureElasticsearchCatalogDataPlane {
            List<Map<String, String>> aliasTargets = Collections.emptyList();
            Map<String, String> dataStreamDetail = Collections.emptyMap();
            String aliasPath;
            String dataStreamPath;

            @Override
            public List<Map<String, String>> listIndicesForAlias(
                    String baseUri, String username, char[] password, int timeoutSeconds,
                    String alias) {
                this.aliasPath = alias;
                return aliasTargets;
            }

            @Override
            public Map<String, String> getDataStreamDetail(
                    String baseUri, String username, char[] password, int timeoutSeconds,
                    String dataStream) {
                this.dataStreamPath = dataStream;
                return dataStreamDetail;
            }
        }

        private static InfrastructureElasticsearchIndexDetailPanelProvider provider(
                StubPlane plane) {
            return new InfrastructureElasticsearchIndexDetailPanelProvider(
                    plane, resolverOf(connection()), new InfrastructureModuleProperties());
        }

        @Test
        public void supportsAliasAndDataStreamBesidesIndex() {
            // 2026-11-21 波9 W-J3 随迁：INSTANCE 收编（集群级 KV 面板）——支持集从
            // 三元变四元，断言随迁而非删除（覆盖矩阵测试的随迁判例）。
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                    InfrastructureResourceType.INSTANCE,
                    InfrastructureResourceType.INDEX,
                    InfrastructureResourceType.ALIAS,
                    InfrastructureResourceType.DATA_STREAM)),
                    provider(new StubPlane()).supportedResourceTypes(
                            InfrastructureProductType.ELASTICSEARCH));
        }

        @Test
        public void aliasPanelListsTargetIndices() {
            StubPlane plane = new StubPlane();
            Map<String, String> current = new LinkedHashMap<>();
            current.put("alias", "orders-write");
            current.put("index", "orders-2026-11");
            current.put("filter", "{\"term\":\"env\"}");
            Map<String, String> previous = new LinkedHashMap<>();
            previous.put("alias", "orders-write");
            previous.put("index", "orders-2026-10");
            plane.aliasTargets = Arrays.asList(current, previous);

            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(),
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                            .resourceType(InfrastructureResourceType.ALIAS)
                            .resourceName("orders-write").parentPath(null).build());
            assertEquals("ELASTICSEARCH_ALIAS", panels.getPanelKind());
            assertEquals("orders-write", plane.aliasPath);
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries().forEach(
                    entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("2", kv.get("指向索引数"));
            assertEquals("{\"term\":\"env\"}", kv.get("过滤条件（filter）"));
            InfrastructureResourcePanelVO.Section targets = panels.getSections().get(1);
            assertEquals("目标索引", targets.getTitle());
            assertEquals(Arrays.asList(
                    Collections.singletonList("orders-2026-11"),
                    Collections.singletonList("orders-2026-10")),
                    targets.getRows(), "目标索引列表=别名的结构面（可跳转 INDEX 的子表）");
        }

        @Test
        public void dataStreamPanelCarriesGenerationTimestampAndBackingIndices() {
            StubPlane plane = new StubPlane();
            Map<String, String> detail = new LinkedHashMap<>();
            detail.put("name", "logs-app");
            detail.put("generation", "42");
            detail.put("timestamp_field", "@timestamp");
            detail.put("backing_indices", ".ds-logs-app-000042, .ds-logs-app-000041");
            plane.dataStreamDetail = detail;

            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(),
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                            .resourceType(InfrastructureResourceType.DATA_STREAM)
                            .resourceName("logs-app").parentPath(null).build());
            assertEquals("ELASTICSEARCH_DATA_STREAM", panels.getPanelKind());
            assertEquals("logs-app", plane.dataStreamPath);
            Map<String, String> kv = new LinkedHashMap<>();
            panels.getSections().get(0).getEntries().forEach(
                    entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("42", kv.get("代际（generation）"));
            assertEquals("@timestamp", kv.get("时间字段（timestamp_field）"));
            assertEquals("2", kv.get("后备索引数"));
            InfrastructureResourcePanelVO.Section backing = panels.getSections().get(1);
            assertEquals("后备索引", backing.getTitle());
            assertEquals(Arrays.asList(
                    Collections.singletonList(".ds-logs-app-000042"),
                    Collections.singletonList(".ds-logs-app-000041")),
                    backing.getRows());
        }

        @Test
        public void aliasMissDegradesHonestlyWithWarnEntry() {
            StubPlane plane = new StubPlane();
            plane.aliasTargets = Collections.emptyList();
            InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(),
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.ELASTICSEARCH)
                            .resourceType(InfrastructureResourceType.ALIAS)
                            .resourceName("gone.alias").parentPath(null).build());
            assertTrue(panels.getSections().get(0).getEntries().stream()
                            .anyMatch(entry -> entry.getState()
                                    == InfrastructureResourcePanelVO.EntryState.WARN),
                    "别名无目标索引/不可达必须 WARN 如实呈现");
        }
    }
}

package io.github.dengmeiluan.infra.detail;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaTopicPanelSnapshot;
import io.github.dengmeiluan.infra.core.MilvusCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DetailPanelSlaAndSecurityTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "conn-1", "sk-1", "cn-shanghai", "inst-1", "inst-prod",
            "ns-prod", "prod", "DEFAULT_GROUP", "demo_conn.properties",
            "properties", "MIDDLEWARE", "REDIS");

    @SuppressWarnings("unchecked")
    private static InfrastructureConnectionResolver resolverOf(ResolvedInfrastructureConnection conn) {
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        when(resolver.withResolvedConnection(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> ((Function<ResolvedInfrastructureConnection, Object>) inv.getArgument(1))
                        .apply(conn));
        return resolver;
    }

    @Test
    void redisPanelRevealsSecretPasswordAndNeverEchoesIt() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "redis-prod.internal");
        safe.put("port", "6379");
        safe.put("username", "ro_user");
        // safeFields 里是脱敏占位，绝不能把 "***" 当真密码发给 Redis
        safe.put("password", "***");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "real-ro-secret-99");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "redis-prod", "redis://redis-prod.internal:6379", "ro_user",
                SecretState.AVAILABLE, "SUCCESS", null, safe, secrets, Collections.emptyMap());

        AtomicReference<String> capturedPassword = new AtomicReference<>();
        RedisCatalogDataPlane plane = new RedisCatalogDataPlane() {
            @Override
            public Map<String, String> fetchInstanceInfo(
                    String host, int port, boolean ssl, String username, char[] password,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                return Collections.emptyMap();
            }

            @Override
            public Map<String, Map<String, String>> fetchInfoSections(
                    String host, int port, boolean ssl, String username, char[] password,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                capturedPassword.set(new String(password));
                Map<String, Map<String, String>> sections = new LinkedHashMap<>();
                Map<String, String> server = new LinkedHashMap<>();
                server.put("redis_version", "7.2.4");
                server.put("redis_mode", "standalone");
                sections.put("server", server);
                return sections;
            }
        };

        InfrastructureRedisInstanceDetailPanelProvider provider =
                new InfrastructureRedisInstanceDetailPanelProvider(
                        plane, resolverOf(conn),
                        mock(io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway.class));
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.REDIS)
                .instanceId("redis-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-redis")
                .productType(InfrastructureProductType.REDIS)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName("redis-prod")
                .build();

        InfrastructureResourcePanelVO panel = provider.buildPanels(source, target);

        assertEquals("real-ro-secret-99", capturedPassword.get(),
                "Redis 面板必须使用 connection.reveal(\"password\") 而不是 masked safeFields");
        String rendered = String.valueOf(panel.getSections());
        assertFalse(rendered.contains("real-ro-secret-99"), "密码绝不允许出现在面板输出中");
        assertTrue(rendered.contains("7.2.4"));
    }

    @Test
    void nacosPanelAlwaysShutsDownNamingServiceOnSuccessAndFailure() throws Exception {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "10.0.0.10");
        safe.put("port", "8848");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "nacos-prod", "http://10.0.0.10:8848", null,
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.emptyMap(), Collections.emptyMap());

        InfrastructureNacosServiceDetailPanelProvider provider =
                new InfrastructureNacosServiceDetailPanelProvider(
                        resolverOf(conn), new InfrastructureModuleProperties());
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.NACOS)
                .instanceId("nacos-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-svc")
                .productType(InfrastructureProductType.NACOS)
                .resourceType(InfrastructureResourceType.SERVICE)
                .resourceName("order-service")
                .build();

        NamingService okNaming = mock(NamingService.class);
        Instance inst = new Instance();
        inst.setInstanceId("i-1");
        inst.setIp("10.0.1.5");
        inst.setPort(8080);
        inst.setHealthy(true);
        inst.setWeight(1.0);
        when(okNaming.getAllInstances("order-service")).thenReturn(Collections.singletonList(inst));
        provider.setNamingServiceFactory(props -> okNaming);

        InfrastructureResourcePanelVO panel = provider.buildPanels(source, target);
        assertEquals("NACOS_SERVICE", panel.getPanelKind());
        verify(okNaming, times(1)).shutDown();

        NamingService failNaming = mock(NamingService.class);
        when(failNaming.getAllInstances("order-service")).thenThrow(new NacosException(500, "timeout"));
        provider.setNamingServiceFactory(props -> failNaming);

        assertThrows(InfrastructureCatalogException.class, () -> provider.buildPanels(source, target));
        verify(failNaming, times(1)).shutDown();
    }

    @Test
    void rabbitMqMasksRawHostAndReadsVhostDynamically() {
        assertEquals("10.*.*.56", InfrastructureRabbitMqDetailPanelProvider.maskHost("10.12.34.56"));
        assertEquals("amqp-cn-abc.***.aliyuncs.com",
                InfrastructureRabbitMqDetailPanelProvider.maskHost(
                        "amqp-cn-abc.mq-amqp.cn-shanghai-999-internal.aliyuncs.com"));

        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("host", "rmq.internal");
        safe.put("port", "5672");
        safe.put("vhost", "/trade-prod");
        safe.put("username", "ro");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "rmq", "amqp://rmq.internal:5672", "ro",
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.singletonMap("password", "pw"), Collections.emptyMap());

        AtomicReference<String> seenVhost = new AtomicReference<>();
        RabbitMqCatalogDataPlane plane = new RabbitMqCatalogDataPlane() {
            @Override
            public List<String> listQueues(String base, String vhost, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<String> listExchanges(String base, String vhost, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public Map<String, String> getQueueDetail(
                    String base, String vhost, String u, char[] p, int t, String q) {
                seenVhost.set(vhost);
                return Collections.singletonMap("state", "running");
            }
        };

        InfrastructureRabbitMqDetailPanelProvider provider =
                new InfrastructureRabbitMqDetailPanelProvider(
                        resolverOf(conn), plane, new InfrastructureModuleProperties());
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.RABBITMQ)
                .instanceId("rmq-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-q")
                .productType(InfrastructureProductType.RABBITMQ)
                .resourceType(InfrastructureResourceType.QUEUE)
                .resourceName("order.q")
                .build();
        provider.buildPanels(source, target);
        assertEquals("/trade-prod", seenVhost.get(), "必须读取连接字段中的 vhost 而非硬编码 \"/\"");

        // Tencent 分支也应从 safeAttributes 读取 vhost 而非硬编码 "/"
        InfrastructureTencentCloudReader tencentReader = mock(InfrastructureTencentCloudReader.class);
        when(tencentReader.listRabbitMqQueues("prod", "ap-shanghai", "amqp-123", "custom-vh"))
                .thenReturn(Collections.singletonList(
                        new CloudNamedResource("order.q", Collections.singletonMap("Consumers", "3"))));
        InfrastructureRabbitMqDetailPanelProvider tencentProvider =
                new InfrastructureRabbitMqDetailPanelProvider(
                        resolverOf(conn), plane, new InfrastructureModuleProperties());
        tencentProvider.setTencentReader(tencentReader);
        InfrastructureSource tencentSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("prod")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.RABBITMQ)
                .instanceId("amqp-123")
                .safeAttributes(Collections.singletonMap("vhost", "custom-vh"))
                .build();
        InfrastructureResourcePanelVO tencentPanel = tencentProvider.buildPanels(tencentSource, target);
        assertEquals("RABBITMQ_QUEUE", tencentPanel.getPanelKind());
        verify(tencentReader, times(1)).listRabbitMqQueues("prod", "ap-shanghai", "amqp-123", "custom-vh");
    }

    @Test
    void kafkaTopicPanelIncludesNormalizedConsumerHealthSummary() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("bootstrap.servers", "10.0.0.1:9092");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "kafka-prod", "10.0.0.1:9092", null,
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.emptyMap(), Collections.emptyMap());

        KafkaTopicPanelSnapshot snapshot = new KafkaTopicPanelSnapshot(
                Collections.singletonMap("cleanup.policy", "delete"),
                Arrays.asList(
                        new KafkaTopicPanelSnapshot.PartitionRow(0, 1, 3, 3, 0L, 100L),
                        new KafkaTopicPanelSnapshot.PartitionRow(1, 2, 3, 3, 0L, 200L)),
                Arrays.asList(
                        new KafkaTopicPanelSnapshot.GroupRow("grp-a", "Stable", 3, 0L, 2),
                        new KafkaTopicPanelSnapshot.GroupRow("grp-b", "Empty", 0, 42L, 2)),
                false);

        KafkaCatalogDataPlane plane = new KafkaCatalogDataPlane() {
            @Override
            public List<String> listTopics(String b, String sp, String sm, String u, char[] p, int c, int o) {
                return Collections.emptyList();
            }

            @Override
            public List<String> listConsumerGroups(String b, String sp, String sm, String u, char[] p, int c, int o) {
                return Collections.emptyList();
            }

            @Override
            public KafkaTopicPanelSnapshot describeTopicPanel(
                    String b, String sp, String sm, String u, char[] p, int c, int o, String t, int max) {
                return snapshot;
            }
        };

        InfrastructureKafkaTopicDetailPanelProvider provider =
                new InfrastructureKafkaTopicDetailPanelProvider(
                        resolverOf(conn), plane, new InfrastructureModuleProperties());
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.KAFKA)
                .instanceId("kafka-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-topic")
                .productType(InfrastructureProductType.KAFKA)
                .resourceType(InfrastructureResourceType.TOPIC)
                .resourceName("trade-events")
                .build();

        InfrastructureResourcePanelVO panel = provider.buildPanels(source, target);
        assertEquals(3, panel.getSections().size());
        Map<String, String> kv = new LinkedHashMap<>();
        panel.getSections().get(0).getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("2", kv.get("分区数"));
        assertEquals("2", kv.get("关联消费组数"));
        assertEquals("1 组在线 / 3 成员", kv.get("在线消费者"));
        assertEquals("42", kv.get("消费总堆积"));
        assertTrue(kv.get("消费健康状态").contains("存在堆积"));
    }

    @Test
    void milvusSingleCollectionAvoidsFullListNPlusOneAndIncludesIndexesAndPartitions() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("endpointHost", "milvus.internal");
        safe.put("proxyPort", "19530");
        safe.put("roUser", "ro_user");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "milvus-prod", "http://milvus.internal:19530", "ro_user",
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.singletonMap("ro_passwd", "pw"), Collections.emptyMap());

        AtomicBoolean fullListCalled = new AtomicBoolean(false);
        MilvusCatalogDataPlane plane = new MilvusCatalogDataPlane() {
            @Override
            public boolean supportsSingleCollectionLookup() {
                return true;
            }

            @Override
            public List<String> listCollections(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listCollectionsDetailed(String b, String u, char[] p, int t) {
                fullListCalled.set(true);
                throw new AssertionError("单 collection 面板绝不能触发全库 listCollectionsDetailed N+1");
            }

            @Override
            public String getCollectionRowCount(String b, String u, char[] p, int t, String name) {
                return "125000";
            }

            @Override
            public String getLoadState(String b, String u, char[] p, int t, String name) {
                return "LoadStateLoaded";
            }

            @Override
            public List<Map<String, String>> describeCollectionFields(String b, String u, char[] p, int t, String name) {
                Map<String, String> vec = new LinkedHashMap<>();
                vec.put("field", "embedding");
                vec.put("type", "FloatVector");
                vec.put("dimension", "1536");
                vec.put("primary", "");
                return Collections.singletonList(vec);
            }

            @Override
            public List<Map<String, String>> describeCollectionIndexes(String b, String u, char[] p, int t, String name) {
                Map<String, String> idx = new LinkedHashMap<>();
                idx.put("indexName", "idx_emb");
                idx.put("fieldName", "embedding");
                idx.put("indexType", "HNSW");
                idx.put("metricType", "COSINE");
                return Collections.singletonList(idx);
            }

            @Override
            public List<String> listPartitions(String b, String u, char[] p, int t, String name) {
                return Arrays.asList("_default", "p_2026_12");
            }
        };

        InfrastructureMilvusCollectionDetailPanelProvider provider =
                new InfrastructureMilvusCollectionDetailPanelProvider(
                        plane, resolverOf(conn), new InfrastructureModuleProperties());
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.MILVUS)
                .instanceId("milvus-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-col")
                .productType(InfrastructureProductType.MILVUS)
                .resourceType(InfrastructureResourceType.COLLECTION)
                .resourceName("doc_embeddings")
                .build();

        InfrastructureResourcePanelVO panel = provider.buildPanels(source, target);
        assertFalse(fullListCalled.get(), "不得调用全库 listCollectionsDetailed");
        Map<String, String> kv = new LinkedHashMap<>();
        panel.getSections().get(0).getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("125,000", kv.get("行数"));
        assertEquals("1536", kv.get("向量维度"));
        assertTrue(kv.get("向量索引").contains("HNSW") && kv.get("向量索引").contains("COSINE"));
        assertEquals("2", kv.get("分区数"));
        assertTrue(kv.get("分区列表").contains("p_2026_12"));
        assertEquals(3, panel.getSections().size(), "应含 collection / schema / indexes 三段");
    }

    @Test
    void elasticsearchPanelRunsInParallelAndIncludesIndexSettings() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("uris", "http://es.internal:9200");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                LOCATOR, "es-prod", "http://es.internal:9200", null,
                SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.emptyMap(), Collections.emptyMap());

        AtomicInteger parallelInFlight = new AtomicInteger(0);
        AtomicInteger maxInFlight = new AtomicInteger(0);
        ElasticsearchCatalogDataPlane plane = new ElasticsearchCatalogDataPlane() {
            private void recordOverlap() {
                int now = parallelInFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(60L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    parallelInFlight.decrementAndGet();
                }
            }

            @Override
            public List<String> listIndices(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listIndicesDetailed(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listAliasesDetailed(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listDataStreamsDetailed(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<String> listAliases(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public List<String> listDataStreams(String b, String u, char[] p, int t) {
                return Collections.emptyList();
            }

            @Override
            public Map<String, String> getIndexRow(String b, String u, char[] p, int t, String index) {
                recordOverlap();
                Map<String, String> row = new LinkedHashMap<>();
                row.put("index", index);
                row.put("health", "GREEN");
                row.put("status", "OPEN");
                row.put("docsCount", "100");
                return row;
            }

            @Override
            public Map<String, String> getIndexSettings(String b, String u, char[] p, int t, String index) {
                recordOverlap();
                Map<String, String> settings = new LinkedHashMap<>();
                settings.put("number_of_shards", "5");
                settings.put("number_of_replicas", "1");
                settings.put("refresh_interval", "5s");
                return settings;
            }

            @Override
            public List<Map<String, String>> listSegmentsForIndex(String b, String u, char[] p, int t, String index) {
                recordOverlap();
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listShardsForIndex(String b, String u, char[] p, int t, String index) {
                recordOverlap();
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listAliasesForIndex(String b, String u, char[] p, int t, String index) {
                recordOverlap();
                return Collections.emptyList();
            }
        };

        InfrastructureElasticsearchIndexDetailPanelProvider provider =
                new InfrastructureElasticsearchIndexDetailPanelProvider(
                        plane, resolverOf(conn), new InfrastructureModuleProperties());
        InfrastructureSource source = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("prod")
                .productType(InfrastructureProductType.ELASTICSEARCH)
                .instanceId("es-1")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureVerificationTarget target = InfrastructureVerificationTarget.builder()
                .resourceKey("rk-es")
                .productType(InfrastructureProductType.ELASTICSEARCH)
                .resourceType(InfrastructureResourceType.INDEX)
                .resourceName("orders-2026")
                .build();

        InfrastructureResourcePanelVO panel = provider.buildPanels(source, target);
        assertTrue(maxInFlight.get() >= 2, "ES 面板必须并发执行 _cat 与 _settings 探针，实际并发=" + maxInFlight.get());
        Map<String, String> kv = new LinkedHashMap<>();
        panel.getSections().get(0).getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("5", kv.get("主分片"));
        assertEquals("1", kv.get("副本分片"));
        assertEquals("5s", kv.get("刷新间隔"));
    }
}

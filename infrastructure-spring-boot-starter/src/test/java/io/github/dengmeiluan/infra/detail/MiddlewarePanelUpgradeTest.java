package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.ElasticsearchCatalogDataPlane;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaConsumerGroupPanelSnapshot;
import io.github.dengmeiluan.infra.core.RabbitMqCatalogDataPlane;
import io.github.dengmeiluan.infra.core.RocketMqTopicPanelProbe;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureTencentCloudReader;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证全中间件面板升级：RocketMQ 跨云实时订阅/客户端 IP、Kafka ALIKAFKA + 在线成员/Topic汇总、
 * RabbitMQ 阿里云面板 + Tencent 列表缓存 + 自建消费者/绑定、ES 密码副本线程隔离与多节点 URI。
 */
class MiddlewarePanelUpgradeTest {

    @Test
    void rocketMqProviderRendersLiveAliyunSubscriptionsLagAndTencentGroupConnections() {
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RocketMqTopicPanelProbe probe = mock(RocketMqTopicPanelProbe.class);
        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        InfrastructureTencentCloudReader tencentReader = mock(InfrastructureTencentCloudReader.class);
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);

        when(gateway.findRocketMqTopic(eq("prod"), eq("cn-shanghai"), eq("rmq-cn-1"), eq("orders")))
                .thenReturn(Optional.of(new CloudNamedResource("orders", Collections.singletonMap("messageType", "NORMAL"))));

        Map<String, Object> topicSubRow = new LinkedHashMap<String, Object>();
        topicSubRow.put("consumerGroupId", "GID_ORDER");
        topicSubRow.put("subscriptionStatus", "ONLINE");
        topicSubRow.put("messageModel", "CLUSTERING");
        topicSubRow.put("filterExpression", "TAG_PAY");
        topicSubRow.put("filterExpressionType", "TAG");
        Map<String, Object> subResp = new LinkedHashMap<String, Object>();
        subResp.put("available", Boolean.TRUE);
        subResp.put("result", Collections.singletonMap("data", Collections.singletonList(topicSubRow)));
        when(cloud.query(eq("aliyun"), eq("ROCKETMQ5"), eq("topic-subscriptions"), anyMap())).thenReturn(subResp);

        Map<String, Object> lagData = new LinkedHashMap<String, Object>();
        lagData.put("totalLag", Collections.singletonMap("readyCount", 15));
        lagData.put("topicLagMap", Collections.singletonMap("orders", Collections.singletonMap("readyCount", 15)));
        Map<String, Object> lagResp = new LinkedHashMap<String, Object>();
        lagResp.put("available", Boolean.TRUE);
        lagResp.put("result", Collections.singletonMap("data", lagData));
        when(cloud.query(eq("aliyun"), eq("ROCKETMQ5"), eq("consumer-lag"), anyMap())).thenReturn(lagResp);

        Map<String, Object> conn = new LinkedHashMap<String, Object>();
        conn.put("hostname", "10.0.1.9");
        conn.put("clientId", "10.0.1.9@123");
        conn.put("language", "JAVA");
        Map<String, Object> connResp = new LinkedHashMap<String, Object>();
        connResp.put("available", Boolean.TRUE);
        connResp.put("result", Collections.singletonMap("data",
                Collections.singletonMap("connections", Collections.singletonList(conn))));
        when(cloud.query(eq("aliyun"), eq("ROCKETMQ5"), eq("consumer-connections"), anyMap())).thenReturn(connResp);

        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);
        InfrastructureRocketMqTopicDetailPanelProvider provider = new InfrastructureRocketMqTopicDetailPanelProvider(
                resolver, probe, gateway,
                mock(InfrastructureResourceCatalogMapper.class),
                mock(InfrastructureResourceScanStateMapper.class),
                runtime);
        provider.setCloudMetadataService(cloud);
        provider.setTencentReader(tencentReader);

        InfrastructureSource aliyunSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .instanceId("rmq-cn-1").instanceName("uat-rmq-ali")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();

        InfrastructureResourcePanelVO topicPanels = provider.buildPanels(aliyunSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k1").productType(InfrastructureProductType.ROCKETMQ)
                        .resourceType(InfrastructureResourceType.TOPIC).resourceName("orders").build());
        assertEquals(2, topicPanels.getSections().size());
        assertEquals("GID_ORDER", topicPanels.getSections().get(1).getRows().get(0).get(0));
        assertEquals("在线", topicPanels.getSections().get(1).getRows().get(0).get(1));

        InfrastructureResourcePanelVO groupPanels = provider.buildPanels(aliyunSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k2").productType(InfrastructureProductType.ROCKETMQ)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP).resourceName("GID_ORDER").build());
        assertEquals(3, groupPanels.getSections().size());
        assertEquals("orders", groupPanels.getSections().get(1).getRows().get(0).get(0));
        assertEquals("10.0.1.9", groupPanels.getSections().get(2).getRows().get(0).get(0));

        // Tencent TROCKET consumer group live connections & topics
        when(tencentReader.findRocketMqConsumerGroup(eq("prod"), eq("ap-shanghai"), eq("rmq-tx-1"), eq("tx_grp")))
                .thenReturn(Optional.of(new CloudNamedResource("tx_grp", Collections.singletonMap("ConsumeEnable", "true"))));
        Map<String, Object> txConn = new LinkedHashMap<String, Object>();
        txConn.put("ClientAddr", "172.16.5.8:5555");
        txConn.put("ClientId", "tx-cli-1");
        Map<String, Object> txConnResp = new LinkedHashMap<String, Object>();
        txConnResp.put("available", Boolean.TRUE);
        txConnResp.put("result", Collections.singletonMap("Response",
                Collections.singletonMap("Data", Collections.singletonList(txConn))));
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("consumer-connections"), anyMap())).thenReturn(txConnResp);

        Map<String, Object> txTopic = new LinkedHashMap<String, Object>();
        txTopic.put("TopicName", "tx_orders");
        txTopic.put("ConsumerLag", 4);
        Map<String, Object> txTopicsResp = new LinkedHashMap<String, Object>();
        txTopicsResp.put("available", Boolean.TRUE);
        txTopicsResp.put("result", Collections.singletonMap("topics", Collections.singletonList(txTopic)));
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("consumer-client-topics"), anyMap())).thenReturn(txTopicsResp);

        InfrastructureSource txSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("uat").regionId("ap-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .instanceId("rmq-tx-1").instanceName("uat2-rmq-5-tx")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        InfrastructureResourcePanelVO txGroupPanels = provider.buildPanels(txSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k3").productType(InfrastructureProductType.ROCKETMQ)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP).resourceName("tx_grp").build());
        assertEquals(3, txGroupPanels.getSections().size());
        assertEquals("tx_orders", txGroupPanels.getSections().get(1).getRows().get(0).get(0));
        assertEquals("172.16.5.8:5555", txGroupPanels.getSections().get(2).getRows().get(0).get(0));
    }

    @Test
    void kafkaProviderSupportsAlikafkaLiveSectionsAndSelfHostedMembersAndTopicSummary() {
        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        KafkaCatalogDataPlane dataPlane = mock(KafkaCatalogDataPlane.class);
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);

        when(gateway.findKafkaTopic(eq("prod"), eq("cn-shanghai"), eq("alikafka_1"), eq("ticks")))
                .thenReturn(Optional.of(new CloudNamedResource("ticks", Collections.singletonMap("partitionNum", "2"))));
        Map<String, Object> offRow = new LinkedHashMap<String, Object>();
        offRow.put("partition", 0);
        offRow.put("minOffset", 10L);
        offRow.put("maxOffset", 110L);
        Map<String, Object> statusResp = new LinkedHashMap<String, Object>();
        statusResp.put("available", Boolean.TRUE);
        statusResp.put("result", Collections.singletonMap("topicStatus",
                Collections.singletonMap("offsetTable", Collections.singletonMap("offsetTable",
                        Collections.singletonList(offRow)))));
        when(cloud.query(eq("aliyun"), eq("ALIKAFKA"), eq("topic-detail"), anyMap())).thenReturn(statusResp);

        Map<String, Object> subStatus = new LinkedHashMap<String, Object>();
        subStatus.put("topic", "ticks");
        subStatus.put("consumerGroups", Arrays.asList("cg-a", "cg-b"));
        Map<String, Object> subsResp = new LinkedHashMap<String, Object>();
        subsResp.put("available", Boolean.TRUE);
        subsResp.put("result", Collections.singletonMap("topicSubscribeStatus", subStatus));
        when(cloud.query(eq("aliyun"), eq("ALIKAFKA"), eq("topic-subscriptions"), anyMap())).thenReturn(subsResp);

        InfrastructureKafkaTopicDetailPanelProvider provider = new InfrastructureKafkaTopicDetailPanelProvider(
                resolver, dataPlane, new InfrastructureModuleProperties());
        provider.setCloudGateway(gateway);
        provider.setCloudMetadataService(cloud);

        InfrastructureSource aliSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("qa").regionId("cn-shanghai")
                .productType(InfrastructureProductType.KAFKA)
                .instanceId("alikafka_1").instanceName("qa2-kafka-ali")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        InfrastructureResourcePanelVO aliTopicPanels = provider.buildPanels(aliSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k-t").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.TOPIC).resourceName("ticks").build());
        assertEquals(3, aliTopicPanels.getSections().size());
        assertEquals("partitions", aliTopicPanels.getSections().get(1).getKey());
        assertEquals("groups", aliTopicPanels.getSections().get(2).getKey());
        assertEquals(2, aliTopicPanels.getSections().get(2).getRows().size());

        // Self-hosted Kafka consumer group with new 5-arg snapshot (online members IP + uncommitted partition)
        SourceLocator loc = new SourceLocator("c", "a", "cn", "i", "i", "ns", "ns", "g", "d", "PROPERTIES", "MQ", "KAFKA");
        Map<String, String> safe = new LinkedHashMap<String, String>();
        safe.put("bootstrap.servers", "127.0.0.1:9092");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                loc, "k", "127.0.0.1:9092", "-", SecretState.AVAILABLE, "SUCCESS", null, safe,
                Collections.emptyMap(), Collections.emptyMap());
        when(resolver.withResolvedConnection(eq(loc), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Function<ResolvedInfrastructureConnection, Object> fn = inv.getArgument(1);
            return fn.apply(conn);
        });
        when(dataPlane.describeConsumerGroupPanel(anyString(), anyString(), anyString(), any(), any(),
                eq(3), eq(5), eq("grp-live"), eq(100)))
                .thenReturn(new KafkaConsumerGroupPanelSnapshot(
                        "Stable", 1,
                        Arrays.asList(
                                new KafkaConsumerGroupPanelSnapshot.PartitionRow("ticks", 0, 50L, 60L, 10L, "c-1"),
                                new KafkaConsumerGroupPanelSnapshot.PartitionRow("ticks", 1, null, 20L, null, "c-1")),
                        false,
                        Collections.singletonList(new KafkaConsumerGroupPanelSnapshot.MemberRow(
                                "client-1", "10.9.8.7", "c-1", 2))));

        InfrastructureSource nacosSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.KAFKA)
                .instanceId("kafka-self").connectionLocator(loc)
                .safeAttributes(Collections.emptyMap()).build();
        InfrastructureResourcePanelVO cgPanels = provider.buildPanels(nacosSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k-cg").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP).resourceName("grp-live").build());
        assertEquals(4, cgPanels.getSections().size());
        assertEquals("topics", cgPanels.getSections().get(2).getKey());
        assertEquals("members", cgPanels.getSections().get(3).getKey());
        assertEquals("10.9.8.7", cgPanels.getSections().get(3).getRows().get(0).get(1));
    }

    @Test
    void rabbitMqProviderSupportsAliyunCachesTencentQueuesAndEnrichesSelfHostedConsumersAndBindings() {
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        RabbitMqCatalogDataPlane dataPlane = mock(RabbitMqCatalogDataPlane.class);
        InfrastructureTencentCloudReader tencentReader = mock(InfrastructureTencentCloudReader.class);
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);

        InfrastructureRabbitMqDetailPanelProvider provider = new InfrastructureRabbitMqDetailPanelProvider(
                resolver, dataPlane, new InfrastructureModuleProperties());
        provider.setTencentReader(tencentReader);
        provider.setCloudMetadataService(cloud);

        // 1) Tencent listRabbitMqQueues cached across 2 queues on same instance
        when(tencentReader.listRabbitMqQueues("prod", "ap-shanghai", "amqp-tx", "/"))
                .thenReturn(Arrays.asList(
                        new CloudNamedResource("q1", Collections.singletonMap("Consumers", "2")),
                        new CloudNamedResource("q2", Collections.singletonMap("Consumers", "5"))));
        InfrastructureSource txSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("uat").regionId("ap-shanghai")
                .productType(InfrastructureProductType.RABBITMQ)
                .instanceId("amqp-tx").instanceName("uat2-rabbitmq-tx")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod")).build();
        provider.buildPanels(txSource, InfrastructureVerificationTarget.builder()
                .resourceKey("q1").productType(InfrastructureProductType.RABBITMQ)
                .resourceType(InfrastructureResourceType.QUEUE).resourceName("q1").build());
        provider.buildPanels(txSource, InfrastructureVerificationTarget.builder()
                .resourceKey("q2").productType(InfrastructureProductType.RABBITMQ)
                .resourceType(InfrastructureResourceType.QUEUE).resourceName("q2").build());
        verify(tencentReader, times(1)).listRabbitMqQueues("prod", "ap-shanghai", "amqp-tx", "/");

        // 2) Aliyun AMQP live panel
        Map<String, Object> qMap = new LinkedHashMap<String, Object>();
        qMap.put("name", "ali.q");
        qMap.put("autoDeleteState", Boolean.FALSE);
        Map<String, Object> aliQResp = new LinkedHashMap<String, Object>();
        aliQResp.put("available", Boolean.TRUE);
        aliQResp.put("result", Collections.singletonMap("data",
                Collections.singletonMap("queues", Collections.singletonList(qMap))));
        when(cloud.query(eq("aliyun"), eq("AMQP"), eq("queues"), anyMap())).thenReturn(aliQResp);

        InfrastructureSource aliSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("prod").regionId("cn-shanghai")
                .productType(InfrastructureProductType.RABBITMQ)
                .instanceId("amqp-cn-1").safeAttributes(Collections.emptyMap()).build();
        InfrastructureResourcePanelVO aliPanel = provider.buildPanels(aliSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("aq").productType(InfrastructureProductType.RABBITMQ)
                        .resourceType(InfrastructureResourceType.QUEUE).resourceName("ali.q").build());
        assertEquals("RABBITMQ_QUEUE", aliPanel.getPanelKind());
        assertTrue(aliPanel.getSections().get(0).getEntries().stream()
                .anyMatch(e -> "自动删除".equals(e.getLabel()) && "否".equals(e.getValue())));

        // 3) Self-hosted consumers + bindings enrichment
        SourceLocator loc = new SourceLocator("c", "a", "cn", "i", "i", "ns", "ns", "g", "d", "PROPERTIES", "MQ", "RABBITMQ");
        Map<String, String> safe = new LinkedHashMap<String, String>();
        safe.put("host", "rabbit.internal");
        safe.put("port", "5672");
        safe.put("username", "guest");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                loc, "r", "amqp://rabbit.internal:5672", "guest", SecretState.AVAILABLE, "SUCCESS", null,
                safe, Collections.singletonMap("password", "pw"), Collections.emptyMap());
        when(resolver.withResolvedConnection(eq(loc), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Function<ResolvedInfrastructureConnection, Object> fn = inv.getArgument(1);
            return fn.apply(conn);
        });
        Map<String, String> consumerRow = new LinkedHashMap<String, String>();
        consumerRow.put("peer_host", "10.3.4.5");
        consumerRow.put("peer_port", "41234");
        consumerRow.put("consumer_tag", "tag-1");
        consumerRow.put("prefetch_count", "20");
        consumerRow.put("ack_required", "true");
        consumerRow.put("active", "true");
        when(dataPlane.getQueueDetailSnapshot(anyString(), eq("/"), eq("guest"), any(), eq(5), eq("self.q")))
                .thenReturn(new RabbitMqCatalogDataPlane.QueueDetailSnapshot(
                        Collections.singletonMap("messages", "7"),
                        Collections.singletonList(consumerRow)));
        Map<String, String> bindingRow = new LinkedHashMap<String, String>();
        bindingRow.put("source", "orders.ex");
        bindingRow.put("routing_key", "order.*");
        bindingRow.put("properties_key", "order.*");
        when(dataPlane.listQueueBindings(anyString(), eq("/"), eq("guest"), any(), eq(5), eq("self.q")))
                .thenReturn(Collections.singletonList(bindingRow));

        InfrastructureSource selfSource = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.RABBITMQ)
                .instanceId("rmq-self").connectionLocator(loc)
                .safeAttributes(Collections.emptyMap()).build();
        InfrastructureResourcePanelVO selfPanel = provider.buildPanels(selfSource,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("sq").productType(InfrastructureProductType.RABBITMQ)
                        .resourceType(InfrastructureResourceType.QUEUE).resourceName("self.q").build());
        assertEquals(3, selfPanel.getSections().size());
        assertEquals("consumers", selfPanel.getSections().get(1).getKey());
        assertEquals("10.3.4.5:41234", selfPanel.getSections().get(1).getRows().get(0).get(0));
        assertEquals("bindings", selfPanel.getSections().get(2).getKey());
        assertEquals("orders.ex", selfPanel.getSections().get(2).getRows().get(0).get(0));
    }

    @Test
    void esPanelProviderIsolatesPerTaskPasswordCopiesAndPreservesMultiNodeUris() {
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("uris", "es1.internal:9200, es2.internal:9200");
        fields.put("scheme", "https");
        assertEquals("https://es1.internal:9200,https://es2.internal:9200",
                InfrastructureElasticsearchIndexDetailPanelProvider.esBaseUri(fields));

        SourceLocator loc = new SourceLocator("c", "a", "cn", "i", "i", "ns", "ns", "g", "d", "PROPERTIES", "SEARCH", "ELASTICSEARCH");
        Map<String, String> safe = new LinkedHashMap<String, String>();
        safe.put("uris", "https://es1.invalid:9200,https://es2.invalid:9200");
        safe.put("username", "reader");
        ResolvedInfrastructureConnection conn = new ResolvedInfrastructureConnection(
                loc, "es", safe.get("uris"), "reader", SecretState.AVAILABLE, "SUCCESS", null,
                safe, Collections.singletonMap("password", "top-secret-pw"), Collections.emptyMap());

        InfrastructureConnectionResolver resolver = new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery q) {
                return Collections.emptyList();
            }

            @Override
            public <T> T withResolvedConnection(SourceLocator l, Function<ResolvedInfrastructureConnection, T> cb) {
                return cb.apply(conn);
            }
        };

        AtomicBoolean sawZeroedPassword = new AtomicBoolean(false);
        ElasticsearchCatalogDataPlane plane = new io.github.dengmeiluan.infra.core.DefaultInfrastructureElasticsearchCatalogDataPlane() {
            @Override
            public Map<String, String> getIndexRow(String b, String u, char[] p, int t, String i) {
                if (!"top-secret-pw".equals(new String(p))) {
                    sawZeroedPassword.set(true);
                }
                return Collections.singletonMap("health", "GREEN");
            }

            @Override
            public Map<String, String> getIndexSettings(String b, String u, char[] p, int t, String i) {
                if (!"top-secret-pw".equals(new String(p))) {
                    sawZeroedPassword.set(true);
                }
                return Collections.emptyMap();
            }

            @Override
            public List<Map<String, String>> listShardsForIndex(String b, String u, char[] p, int t, String i) {
                if (!"top-secret-pw".equals(new String(p))) {
                    sawZeroedPassword.set(true);
                }
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listSegmentsForIndex(String b, String u, char[] p, int t, String i) {
                if (!"top-secret-pw".equals(new String(p))) {
                    sawZeroedPassword.set(true);
                }
                return Collections.emptyList();
            }

            @Override
            public List<Map<String, String>> listAliasesForIndex(String b, String u, char[] p, int t, String i) {
                try {
                    Thread.sleep(60L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                if (!"top-secret-pw".equals(new String(p))) {
                    sawZeroedPassword.set(true);
                }
                return Collections.singletonList(Collections.singletonMap("alias", "idx-alias"));
            }
        };

        InfrastructureElasticsearchIndexDetailPanelProvider provider =
                new InfrastructureElasticsearchIndexDetailPanelProvider(plane, resolver, new InfrastructureModuleProperties());
        InfrastructureSource src = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ELASTICSEARCH)
                .instanceId("es-1").connectionLocator(loc)
                .safeAttributes(Collections.emptyMap()).build();
        InfrastructureResourcePanelVO panel = provider.buildPanels(src,
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k-es").productType(InfrastructureProductType.ELASTICSEARCH)
                        .resourceType(InfrastructureResourceType.INDEX).resourceName("idx-1").build());

        assertFalse(sawZeroedPassword.get(), "每个异步任务独占 char[] 副本，绝不出现主线程提前清零竞态");
        assertEquals(4, panel.getSections().size());
    }
}

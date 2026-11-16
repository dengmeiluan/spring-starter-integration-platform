package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RocketMqTopicPanelProbe;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RocketMQ topic 面板：探针数据→三节 sections、权限位解码、消费组截断、来源分流。 */
class InfrastructureRocketMqTopicDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-rmq", "self-uat", "cn-shanghai", "rmq-cluster",
            "uat-rmq-nacos", "uat", "uat", "public",
            "rmq_conn.properties", "PROPERTIES", "MESSAGING", "ROCKETMQ");

    @Test
    void buildsTopicRouteAndGroupSectionsFromProbe() {
        Map<String, String> config = new LinkedHashMap<>();
        config.put("readQueueNums", "8");
        config.put("writeQueueNums", "8");
        config.put("perm", "6");
        config.put("order", "false");
        config.put("topicSysFlag", "0");
        List<Map<String, String>> routeRows = new java.util.ArrayList<>();
        Map<String, String> route = new LinkedHashMap<>();
        route.put("broker", "broker-a");
        route.put("readQueues", "8");
        route.put("writeQueues", "8");
        route.put("perm", "6");
        routeRows.add(route);
        List<Map<String, String>> groupRows = new java.util.ArrayList<>();
        Map<String, String> group = new LinkedHashMap<>();
        group.put("group", "order-consumer");
        group.put("brokerOffset", "12345");
        group.put("consumerOffset", "12000");
        group.put("lag", "345");
        group.put("lastTimestamp", "0");
        group.put("consumeTps", "12.3");
        groupRows.add(group);
        RocketMqTopicPanelProbe.TopicPanelData data = new RocketMqTopicPanelProbe.TopicPanelData(
                routeRows, config, groupRows, false, 1, false);

        InfrastructureResourcePanelVO panels =
                new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), probe(data), cloudGateway())
                        .buildPanels(source(), target());
        assertEquals("ROCKETMQ_TOPIC", panels.getPanelKind());
        assertEquals(3, panels.getSections().size());

        InfrastructureResourcePanelVO.Section topic = panels.getSections().get(0);
        Map<String, String> kv = new LinkedHashMap<>();
        topic.getEntries().forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("8", kv.get("读队列数"));
        assertEquals("读+写", kv.get("读写权限"));
        assertEquals("否（并发类型）", kv.get("顺序消息"));

        InfrastructureResourcePanelVO.Section routeSection = panels.getSections().get(1);
        assertEquals(Arrays.asList("broker-a", "8", "8", "读+写"), routeSection.getRows().get(0));

        InfrastructureResourcePanelVO.Section groups = panels.getSections().get(2);
        assertEquals(Arrays.asList("order-consumer", "12,345", "12,000", "345",
                "—", "12.3 条/秒"), groups.getRows().get(0));
    }

    @Test
    void groupTruncationEmitsNote() {
        RocketMqTopicPanelProbe.TopicPanelData data =
                new RocketMqTopicPanelProbe.TopicPanelData(
                        Collections.emptyList(), Collections.emptyMap(),
                        Collections.emptyList(), true, 60, false);
        InfrastructureResourcePanelVO.Section groups =
                new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), probe(data), cloudGateway())
                        .buildPanels(source(), target()).getSections().get(2);
        assertEquals("共 60 个消费组，仅展示前 50 个", groups.getNote());
    }

    @Test
    void emptyGroupsGetHonestNote() {
        RocketMqTopicPanelProbe.TopicPanelData data =
                new RocketMqTopicPanelProbe.TopicPanelData(
                        Collections.emptyList(), Collections.emptyMap(),
                        Collections.emptyList(), false, 0, false);
        InfrastructureResourcePanelVO.Section groups =
                new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), probe(data), cloudGateway())
                        .buildPanels(source(), target()).getSections().get(2);
        assertEquals(0, groups.getRows().size());
        assertTrue(groups.getNote() != null
                && groups.getNote().contains("暂无在线消费组"));
    }

    @Test
    void aliyunSourceFallsBackToCloudAttributes() {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("remark", "订单主题");
        attributes.put("instanceId", "mq-1");
        RocketMqTopicPanelProbe probeUnused = probe(new RocketMqTopicPanelProbe.TopicPanelData(
                Collections.emptyList(), Collections.emptyMap(),
                Collections.emptyList(), false, 0, false));
        AliyunCloudInventoryGateway gateway = gatewayOf(
                Optional.of(new CloudNamedResource("order-topic", attributes)));
        InfrastructureSource aliyunSource = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rmq-cloud").instanceId("mq-1")
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureResourcePanelVO panels = new InfrastructureRocketMqTopicDetailPanelProvider(
                resolver(), probeUnused, gateway).buildPanels(aliyunSource, target());
        assertEquals("ROCKETMQ_TOPIC_CLOUD", panels.getPanelKind());
        InfrastructureResourcePanelVO.Section topic = panels.getSections().get(0);
        assertTrue(topic.getEntries().stream().anyMatch(entry ->
                "remark".equals(entry.getLabel()) && "订单主题".equals(entry.getValue())));
        // 云端来源消费组子表诚实标注未接入
        assertEquals("云端来源暂未接入堆积/位点通道",
                panels.getSections().get(1).getNote());
    }

    @Test
    void selfHostedSourceIsHonestUnsupported() {
        InfrastructureSource selfHosted = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.SELF_HOSTED)
                .environment("uat").productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rmq-self").instanceId("rmq-self")
                .clusterAlias("rmq-self")
                .safeAttributes(Collections.emptyMap())
                .build();
        assertThrows(UnsupportedOperationException.class,
                () -> new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), probe(new RocketMqTopicPanelProbe.TopicPanelData(
                                Collections.emptyList(), Collections.emptyMap(),
                                Collections.emptyList(), false, 0, false)), cloudGateway())
                        .buildPanels(selfHosted, target()));
    }

    @Test
    void buildsConsumerGroupSectionsFromProbe() {
        List<Map<String, String>> queueRows = new java.util.ArrayList<>();
        queueRows.add(queueRow("order-topic", "broker-a", 0, "100", "90", "10", "0"));
        queueRows.add(queueRow("order-topic", "broker-a", 1, "100", "100", "0", "0"));
        queueRows.add(queueRow("trade-topic", "broker-b", 0, "500", "400", "100", "0"));
        List<Map<String, String>> connectionRows = new java.util.ArrayList<>();
        Map<String, String> connection = new LinkedHashMap<>();
        connection.put("clientAddr", "/10.1.1.2:55678");
        connection.put("clientId", "pod-a#123");
        connection.put("clientVersion", "V4_9_8");
        connection.put("language", "JAVA");
        connectionRows.add(connection);
        RocketMqTopicPanelProbe.GroupPanelData data =
                new RocketMqTopicPanelProbe.GroupPanelData(
                        queueRows, connectionRows, 25.5, false, false, 3, false);

        InfrastructureResourcePanelVO panels =
                new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), groupProbe(data), cloudGateway())
                        .buildPanels(source(), target(InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals("ROCKETMQ_CONSUMER_GROUP", panels.getPanelKind());
        assertEquals(4, panels.getSections().size());

        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries()
                .forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertEquals("order-consumer", kv.get("消费组"));
        assertEquals("3", kv.get("订阅队列数"));
        assertEquals("110", kv.get("总堆积"));
        assertEquals("25.5 条/秒", kv.get("消费 TPS"));

        // 订阅 topic 汇总按堆积降序：trade-topic(100) 在前
        InfrastructureResourcePanelVO.Section topics = panels.getSections().get(1);
        assertEquals(Arrays.asList("trade-topic", "1", "100", "—"), topics.getRows().get(0));
        assertEquals(Arrays.asList("order-topic", "2", "10", "—"), topics.getRows().get(1));

        // 队列位点明细保持 topic 自然序
        InfrastructureResourcePanelVO.Section queues = panels.getSections().get(2);
        assertEquals(3, queues.getRows().size());
        assertEquals("order-topic", queues.getRows().get(0).get(0));

        InfrastructureResourcePanelVO.Section connections = panels.getSections().get(3);
        assertEquals(Arrays.asList("/10.1.1.2:55678", "pod-a#123", "V4_9_8", "JAVA"),
                connections.getRows().get(0));
    }

    @Test
    void offlineGroupGetsHonestNotes() {
        RocketMqTopicPanelProbe.GroupPanelData data =
                new RocketMqTopicPanelProbe.GroupPanelData(
                        Collections.emptyList(), Collections.emptyList(),
                        0, true, false, 0, false);
        InfrastructureResourcePanelVO panels =
                new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), groupProbe(data), cloudGateway())
                        .buildPanels(source(), target(InfrastructureResourceType.CONSUMER_GROUP));
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries()
                .forEach(e -> kv.put(e.getLabel(), e.getValue()));
        assertTrue(kv.get("组状态") != null && kv.get("组状态").contains("离线"));
        assertEquals("该组当前无位点数据（组可能已下线或从未消费）",
                panels.getSections().get(1).getNote());
        // 无在线实例也是离线组的正常形态
        assertTrue(panels.getSections().get(3).getNote().contains("无在线消费实例"));
    }

    @Test
    void aliyunGroupPanelIsHonestCloudNote() {
        RocketMqTopicPanelProbe probeUnused = groupProbe(
                new RocketMqTopicPanelProbe.GroupPanelData(
                        Collections.emptyList(), Collections.emptyList(),
                        0, false, false, 0, false));
        InfrastructureSource aliyunSource = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rmq-cloud").instanceId("mq-1")
                .safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureResourcePanelVO panels = new InfrastructureRocketMqTopicDetailPanelProvider(
                resolver(), probeUnused, cloudGateway())
                .buildPanels(aliyunSource, target(InfrastructureResourceType.CONSUMER_GROUP));
        assertEquals("ROCKETMQ_CONSUMER_GROUP", panels.getPanelKind());
        assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(
                entry -> "实时面".equals(entry.getLabel())));
    }

    @Test
    void selfHostedGroupIsHonestUnsupported() {
        InfrastructureSource selfHosted = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.SELF_HOSTED)
                .environment("uat").productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rmq-self").instanceId("rmq-self")
                .clusterAlias("rmq-self")
                .safeAttributes(Collections.emptyMap())
                .build();
        assertThrows(UnsupportedOperationException.class,
                () -> new InfrastructureRocketMqTopicDetailPanelProvider(
                        resolver(), groupProbe(new RocketMqTopicPanelProbe.GroupPanelData(
                                Collections.emptyList(), Collections.emptyList(),
                                0, false, false, 0, false)), cloudGateway())
                        .buildPanels(selfHosted,
                                target(InfrastructureResourceType.CONSUMER_GROUP)));
    }

    @Test
    void permDecodingMatchesRocketMqSemantics() {
        assertEquals("读+写", InfrastructureRocketMqTopicDetailPanelProvider.permText("6"));
        assertEquals("只读（写禁止）", InfrastructureRocketMqTopicDetailPanelProvider.permText("4"));
        assertEquals("只写", InfrastructureRocketMqTopicDetailPanelProvider.permText("2"));
        assertEquals("禁止读写", InfrastructureRocketMqTopicDetailPanelProvider.permText("0"));
        assertEquals(null, InfrastructureRocketMqTopicDetailPanelProvider.permText("x"));
    }

    private static Map<String, String> queueRow(
            String topic, String broker, int queueId,
            String brokerOffset, String consumerOffset, String lag, String lastTimestamp) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("topic", topic);
        row.put("broker", broker);
        row.put("queueId", String.valueOf(queueId));
        row.put("brokerOffset", brokerOffset);
        row.put("consumerOffset", consumerOffset);
        row.put("lag", lag);
        row.put("lastTimestamp", lastTimestamp);
        return row;
    }

    private static RocketMqTopicPanelProbe probe(RocketMqTopicPanelProbe.TopicPanelData data) {
        return new RocketMqTopicPanelProbe() {
            @Override
            public TopicPanelData collect(
                    String namesrvAddr, String accessKey, char[] secretKey, char[] token,
                    String topic, int maxGroups) {
                return data;
            }

            @Override
            public GroupPanelData collectGroup(
                    String namesrvAddr, String accessKey, char[] secretKey, char[] token,
                    String group, int maxQueueRows) {
                throw new UnsupportedOperationException("not wired in topic-panel tests");
            }
        };
    }

    private static RocketMqTopicPanelProbe groupProbe(
            final RocketMqTopicPanelProbe.GroupPanelData data) {
        return new RocketMqTopicPanelProbe() {
            @Override
            public TopicPanelData collect(
                    String namesrvAddr, String accessKey, char[] secretKey, char[] token,
                    String topic, int maxGroups) {
                throw new UnsupportedOperationException("not wired in group-panel tests");
            }

            @Override
            public GroupPanelData collectGroup(
                    String namesrvAddr, String accessKey, char[] secretKey, char[] token,
                    String group, int maxQueueRows) {
                return data;
            }
        };
    }

    private static AliyunCloudInventoryGateway cloudGateway() {
        return gatewayOf(Optional.empty());
    }

    /** 云清单网关 stub：只关心 findRocketMqTopic，其余方法不可达（面板只调它）。 */
    private static AliyunCloudInventoryGateway gatewayOf(
            final Optional<CloudNamedResource> topic) {
        return new AliyunCloudInventoryGateway() {
            @Override
            public List<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                    listInstances(String environment, String regionId,
                            InfrastructureProductType productType) {
                return Collections.emptyList();
            }

            @Override
            public Optional<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                    findInstance(String environment, String regionId,
                            InfrastructureProductType productType, String instanceId) {
                return Optional.empty();
            }

            @Override
            public List<CloudNamedResource> listKafkaTopics(
                    String environment, String regionId, String instanceId) {
                return Collections.emptyList();
            }

            @Override
            public List<CloudNamedResource> listKafkaConsumerGroups(
                    String environment, String regionId, String instanceId) {
                return Collections.emptyList();
            }

            @Override
            public Optional<CloudNamedResource> findKafkaTopic(
                    String environment, String regionId, String instanceId,
                    String topicName) {
                return Optional.empty();
            }

            @Override
            public Optional<CloudNamedResource> findKafkaConsumerGroup(
                    String environment, String regionId, String instanceId,
                    String groupName) {
                return Optional.empty();
            }

            @Override
            public List<CloudNamedResource> listRocketMqTopics(
                    String environment, String regionId, String instanceId) {
                return Collections.emptyList();
            }

            @Override
            public List<CloudNamedResource> listRocketMqConsumerGroups(
                    String environment, String regionId, String instanceId) {
                return Collections.emptyList();
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqTopic(
                    String environment, String regionId, String instanceId,
                    String topicName) {
                return topic;
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                    String environment, String regionId, String instanceId,
                    String groupName) {
                return Optional.empty();
            }
        };
    }

    private static InfrastructureVerificationTarget target() {
        return target(InfrastructureResourceType.TOPIC);
    }

    private static InfrastructureVerificationTarget target(
            InfrastructureResourceType resourceType) {
        return InfrastructureVerificationTarget.builder()
                .resourceKey("k").productType(InfrastructureProductType.ROCKETMQ)
                .resourceType(resourceType)
                .resourceName("order-consumer").parentPath(null).build();
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("uat-rmq-nacos").instanceId("rmq-cluster")
                .instanceName("rmq-cluster").namespaceId("public")
                .group("uat").dataId("rmq_conn.properties")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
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
                safe.put("namesrvaddr", "127.0.0.1:9876");
                return callback.apply(new ResolvedInfrastructureConnection(
                        locator, "RMQ", "127.0.0.1:9876", "-",
                        SecretState.AVAILABLE, "SUCCESS", null, safe,
                        Collections.emptyMap(), Collections.emptyMap()));
            }
        };
    }
}

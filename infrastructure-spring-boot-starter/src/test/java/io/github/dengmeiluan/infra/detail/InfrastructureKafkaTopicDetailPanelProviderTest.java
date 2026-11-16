package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaConsumerGroupPanelSnapshot;
import io.github.dengmeiluan.infra.core.KafkaTopicPanelSnapshot;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kafka topic 面板：概览/分区/消费组三节、服务端格式化、截断 note、fail-closed 降级。 */
class InfrastructureKafkaTopicDetailPanelProviderTest {

    private static final SourceLocator LOCATOR = new SourceLocator(
            "connection-kafka", "aliyun-uat", "cn-shanghai", "alikafka-test",
            "uat-config-nacos", "uat", "uat", "default",
            "kafka_conn.properties", "PROPERTIES", "MESSAGE_QUEUE", "KAFKA");

    private static ResolvedInfrastructureConnection connection() {
        Map<String, String> safe = new LinkedHashMap<>();
        safe.put("bootstrap.servers", "broker-a:9092,broker-b:9092");
        safe.put("username", "reader");
        safe.put("security.protocol", "SASL_PLAINTEXT");
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", "pw");
        return new ResolvedInfrastructureConnection(
                LOCATOR, "Kafka test", safe.get("bootstrap.servers"), "reader",
                SecretState.AVAILABLE, "SUCCESS", null, safe, secrets,
                Collections.emptyMap());
    }

    private static InfrastructureSource source() {
        return InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").regionId("cn-shanghai")
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias("uat-config-nacos").instanceId("alikafka-test")
                .instanceName("alikafka-test").namespaceId("default")
                .group("uat").dataId("kafka_conn.properties")
                .connectionLocator(LOCATOR)
                .safeAttributes(Collections.emptyMap())
                .build();
    }

    private static InfrastructureVerificationTarget target() {
        return InfrastructureVerificationTarget.builder()
                .resourceKey("k").productType(InfrastructureProductType.KAFKA)
                .resourceType(InfrastructureResourceType.TOPIC)
                .resourceName("orders-events").parentPath(null).build();
    }

    /** 记录调用参数的 data plane stub（接口仅 listTopics/listConsumerGroups 抽象）。 */
    private static class StubPlane implements KafkaCatalogDataPlane {
        KafkaTopicPanelSnapshot snapshot = KafkaTopicPanelSnapshot.empty();
        KafkaConsumerGroupPanelSnapshot groupSnapshot = KafkaConsumerGroupPanelSnapshot.empty();
        String topicArg;
        Integer maxGroupsArg;
        String groupArg;
        Integer maxPartitionsArg;

        @Override
        public List<String> listTopics(
                String bootstrapServers, String securityProtocol, String saslMechanism,
                String username, char[] password, int connectTimeoutSeconds,
                int operationTimeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public List<String> listConsumerGroups(
                String bootstrapServers, String securityProtocol, String saslMechanism,
                String username, char[] password, int connectTimeoutSeconds,
                int operationTimeoutSeconds) {
            return Collections.emptyList();
        }

        @Override
        public KafkaTopicPanelSnapshot describeTopicPanel(
                String bootstrapServers, String securityProtocol, String saslMechanism,
                String username, char[] password, int connectTimeoutSeconds,
                int operationTimeoutSeconds, String topic, int maxGroups) {
            this.topicArg = topic;
            this.maxGroupsArg = maxGroups;
            return snapshot;
        }

        @Override
        public KafkaConsumerGroupPanelSnapshot describeConsumerGroupPanel(
                String bootstrapServers, String securityProtocol, String saslMechanism,
                String username, char[] password, int connectTimeoutSeconds,
                int operationTimeoutSeconds, String groupId, int maxPartitions) {
            this.groupArg = groupId;
            this.maxPartitionsArg = maxPartitions;
            return groupSnapshot;
        }
    }

    private static InfrastructureKafkaTopicDetailPanelProvider provider(StubPlane plane) {
        return new InfrastructureKafkaTopicDetailPanelProvider(
                resolver(), plane, new InfrastructureModuleProperties());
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
                return callback.apply(connection());
            }
        };
    }

    private static KafkaTopicPanelSnapshot fullSnapshot() {
        Map<String, String> configs = new LinkedHashMap<>();
        configs.put("cleanup.policy", "delete");
        configs.put("retention.ms", "604800000");
        configs.put("retention.bytes", "1073741824");
        configs.put("min.insync.replicas", "2");
        configs.put("max.message.bytes", "1048588");
        List<KafkaTopicPanelSnapshot.PartitionRow> partitions = Arrays.asList(
                new KafkaTopicPanelSnapshot.PartitionRow(0, 1, 3, 3, 0L, 2500L),
                new KafkaTopicPanelSnapshot.PartitionRow(1, 2, 3, 2, 0L, 2000L));
        List<KafkaTopicPanelSnapshot.GroupRow> groups = Arrays.asList(
                new KafkaTopicPanelSnapshot.GroupRow("billing-svc", "Stable", 2, 100, 2),
                new KafkaTopicPanelSnapshot.GroupRow("alert-svc", "Empty", 0, 500, 2));
        return new KafkaTopicPanelSnapshot(configs, partitions, groups, false);
    }

    @Test
    void buildsOverviewPartitionsAndGroupsSections() {
        StubPlane plane = new StubPlane();
        plane.snapshot = fullSnapshot();

        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        assertEquals("KAFKA_TOPIC", panels.getPanelKind());
        assertEquals(3, panels.getSections().size());
        assertEquals("orders-events", plane.topicArg);
        assertEquals(50, plane.maxGroupsArg);

        InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
        assertEquals(InfrastructureResourcePanelVO.SectionType.KV_TABLE, overview.getType());
        Map<String, String> kv = new LinkedHashMap<>();
        Map<String, String> hints = new LinkedHashMap<>();
        overview.getEntries().forEach(entry -> {
            kv.put(entry.getLabel(), entry.getValue());
            hints.put(entry.getLabel(), entry.getHint());
        });
        assertEquals("2", kv.get("分区数"));
        assertEquals("3", kv.get("副本因子"));
        assertEquals("4,500", kv.get("消息总量（位点差）"));
        assertEquals("delete", kv.get("清理策略"));
        assertEquals("7 天", kv.get("保留时间"));
        assertEquals("1.0 GiB", kv.get("保留大小"));
        assertEquals("2", kv.get("最小同步副本"));
        assertEquals("1.0 MiB", kv.get("最大消息"));
        assertTrue(hints.get("消息总量（位点差）") != null);

        InfrastructureResourcePanelVO.Section partitions = panels.getSections().get(1);
        assertEquals("分区与位点", partitions.getTitle());
        assertEquals(2, partitions.getRows().size());
        assertEquals(Arrays.asList("0", "1", "3/3", "0", "2,500", "2,500"),
                partitions.getRows().get(0));
        assertEquals(Arrays.asList("1", "2", "2/3", "0", "2,000", "2,000"),
                partitions.getRows().get(1));
        assertNull(partitions.getNote());

        InfrastructureResourcePanelVO.Section groups = panels.getSections().get(2);
        assertEquals("关联消费组", groups.getTitle());
        // 堆积降序：alert-svc(500) 在前
        assertEquals(Arrays.asList(
                "alert-svc", "空闲（无活跃成员）", "0", "500", "2"), groups.getRows().get(0));
        assertEquals(Arrays.asList("billing-svc", "稳定", "2", "100", "2"),
                groups.getRows().get(1));
        assertNull(groups.getNote());
    }

    @Test
    void partitionRowsTruncatedWithNote() {
        StubPlane plane = new StubPlane();
        List<KafkaTopicPanelSnapshot.PartitionRow> partitions = new ArrayList<>();
        for (int i = 0; i < 130; i++) {
            partitions.add(new KafkaTopicPanelSnapshot.PartitionRow(
                    i, 1, 3, 3, 0L, 10L));
        }
        plane.snapshot = new KafkaTopicPanelSnapshot(
                null, partitions, null, false);

        InfrastructureResourcePanelVO.Section section =
                provider(plane).buildPanels(source(), target()).getSections().get(1);
        assertEquals(100, section.getRows().size());
        assertTrue(section.getNote().contains("130"));
    }

    @Test
    void emptySnapshotDegradesHonestlyOnAllSections() {
        StubPlane plane = new StubPlane();
        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
        assertTrue(overview.getEntries().stream().anyMatch(entry ->
                entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                        && entry.getValue().contains("暂无分区数据")));
        assertTrue(panels.getSections().get(1).getNote().contains("未取得分区路由"));
        assertTrue(panels.getSections().get(2).getNote().contains("无关联消费组"));
    }

    @Test
    void groupsTruncatedNotePresent() {
        StubPlane plane = new StubPlane();
        plane.snapshot = new KafkaTopicPanelSnapshot(
                null, null, Collections.emptyList(), true);
        InfrastructureResourcePanelVO.Section section =
                provider(plane).buildPanels(source(), target()).getSections().get(2);
        assertTrue(section.getNote().contains("超过 50"));
    }

    @Test
    void partialOffsetsDropMessageTotalAndDashTheRow() {
        StubPlane plane = new StubPlane();
        List<KafkaTopicPanelSnapshot.PartitionRow> partitions = Arrays.asList(
                new KafkaTopicPanelSnapshot.PartitionRow(0, 1, 3, 3, 0L, 2500L),
                new KafkaTopicPanelSnapshot.PartitionRow(1, -1, 3, 0, null, null));
        plane.snapshot = new KafkaTopicPanelSnapshot(null, partitions, null, false);

        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), target());
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertNull(kv.get("消息总量（位点差）"));
        assertEquals(Arrays.asList("1", "无", "0/3", "—", "—", "—"),
                panels.getSections().get(1).getRows().get(1));
    }

    @Test
    void retentionForeverAndUnlimitedBytesRenderSemantics() {
        StubPlane plane = new StubPlane();
        Map<String, String> configs = new LinkedHashMap<>();
        configs.put("retention.ms", "-1");
        configs.put("retention.bytes", "-1");
        plane.snapshot = new KafkaTopicPanelSnapshot(
                configs, Collections.emptyList(), Collections.emptyList(), false);

        Map<String, String> kv = new LinkedHashMap<>();
        provider(plane).buildPanels(source(), target()).getSections().get(0)
                .getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("永久保留", kv.get("保留时间"));
        assertEquals("不限", kv.get("保留大小"));
    }

    @Test
    void consumerGroupPanelBuildsOverviewAndPartitionDetail() {
        StubPlane plane = new StubPlane();
        List<KafkaConsumerGroupPanelSnapshot.PartitionRow> partitions = Arrays.asList(
                new KafkaConsumerGroupPanelSnapshot.PartitionRow(
                        "orders-events", 0, 900L, 1000L, 100L, "consumer-a"),
                new KafkaConsumerGroupPanelSnapshot.PartitionRow(
                        "orders-events", 1, 1500L, 2000L, 500L, "consumer-b"),
                new KafkaConsumerGroupPanelSnapshot.PartitionRow(
                        "payments", 0, 2500L, null, null, null));
        plane.groupSnapshot = new KafkaConsumerGroupPanelSnapshot(
                "Stable", 2, partitions, false);

        InfrastructureVerificationTarget groupTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("g").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                        .resourceName("billing-svc").parentPath(null).build();
        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), groupTarget);
        assertEquals("KAFKA_CONSUMER_GROUP", panels.getPanelKind());
        assertEquals(2, panels.getSections().size());
        assertEquals("billing-svc", plane.groupArg);
        assertEquals(100, plane.maxPartitionsArg);

        Map<String, String> kv = new LinkedHashMap<>();
        Map<String, String> hints = new LinkedHashMap<>();
        Map<String, InfrastructureResourcePanelVO.EntryState> states = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(entry -> {
            kv.put(entry.getLabel(), entry.getValue());
            hints.put(entry.getLabel(), entry.getHint());
            states.put(entry.getLabel(), entry.getState());
        });
        assertEquals("稳定", kv.get("状态"));
        assertEquals(InfrastructureResourcePanelVO.EntryState.OK, states.get("状态"));
        assertEquals("2", kv.get("成员数"));
        assertEquals("600", kv.get("总堆积"));
        assertEquals("500", kv.get("最大分区堆积"));
        assertEquals("3", kv.get("提交分区数"));
        // 一个分区 latest 不可得 → 口径 hint 如实标注
        assertTrue(hints.get("总堆积").contains("部分分区最新位点不可得"));

        InfrastructureResourcePanelVO.Section detail = panels.getSections().get(1);
        assertEquals("分区堆积明细", detail.getTitle());
        // 堆积降序、未知堆积排最后
        assertEquals(Arrays.asList("orders-events", "1", "1,500", "2,000", "500", "consumer-b"),
                detail.getRows().get(0));
        assertEquals(Arrays.asList("orders-events", "0", "900", "1,000", "100", "consumer-a"),
                detail.getRows().get(1));
        assertEquals(Arrays.asList("payments", "0", "2,500", "—", "—", "—"),
                detail.getRows().get(2));
        assertNull(detail.getNote());
    }

    @Test
    void consumerGroupPanelEmptySnapshotDegradesHonestly() {
        StubPlane plane = new StubPlane();
        InfrastructureVerificationTarget groupTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("g").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                        .resourceName("gone-svc").parentPath(null).build();
        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), groupTarget);
        assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                        && entry.getValue().contains("暂无组数据")));
        assertTrue(panels.getSections().get(1).getNote().contains("无提交分区记录"));
    }

    @Test
    void consumerGroupPanelTruncatedNotePresent() {
        StubPlane plane = new StubPlane();
        plane.groupSnapshot = new KafkaConsumerGroupPanelSnapshot(
                "Empty", 0, Collections.emptyList(), true);
        InfrastructureVerificationTarget groupTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("g").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.CONSUMER_GROUP)
                        .resourceName("big-svc").parentPath(null).build();
        InfrastructureResourcePanelVO panels = provider(plane).buildPanels(source(), groupTarget);
        assertTrue(panels.getSections().get(1).getNote().contains("超过 100"));
        Map<String, String> kv = new LinkedHashMap<>();
        panels.getSections().get(0).getEntries().forEach(
                entry -> kv.put(entry.getLabel(), entry.getValue()));
        assertEquals("0（已截断）", kv.get("提交分区数"));
    }

    @Test
    void nonTopicTargetIsUnsupported() {
        StubPlane plane = new StubPlane();
        InfrastructureVerificationTarget instanceTarget =
                InfrastructureVerificationTarget.builder()
                        .resourceKey("k").productType(InfrastructureProductType.KAFKA)
                        .resourceType(InfrastructureResourceType.INSTANCE)
                        .resourceName("alikafka-test").parentPath(null).build();
        assertThrows(UnsupportedOperationException.class,
                () -> provider(plane).buildPanels(source(), instanceTarget));
    }

    @Test
    void missingLocatorFailsClosedWithDomainCode() {
        StubPlane plane = new StubPlane();
        InfrastructureSource broken = InfrastructureSource.builder()
                .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                .environment("uat").productType(InfrastructureProductType.KAFKA)
                .instanceId("alikafka-test").safeAttributes(Collections.emptyMap())
                .build();
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider(plane).buildPanels(broken, target()));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }

    @Test
    void unsafeSecurityProtocolFailsClosed() {
        StubPlane plane = new StubPlane();
        InfrastructureSource source = source();
        // 复用同一 locator，但连接 safeFields 由 stub resolver 固定给出，这里改用
        // 一个返回非白名单协议的 resolver 验证安全链
        InfrastructureKafkaTopicDetailPanelProvider unsafeProvider = new InfrastructureKafkaTopicDetailPanelProvider(
                new InfrastructureConnectionResolver() {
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
                        safe.put("bootstrap.servers", "broker-a:9092");
                        safe.put("security.protocol", "SASL_CUSTOM");
                        return callback.apply(new ResolvedInfrastructureConnection(
                                LOCATOR, "Kafka test", "broker-a:9092", null,
                                SecretState.AVAILABLE, "SUCCESS", null, safe,
                                Collections.emptyMap(), Collections.emptyMap()));
                    }
                }, plane, new InfrastructureModuleProperties());
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> unsafeProvider.buildPanels(source, target()));
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }
}

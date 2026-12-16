package io.github.dengmeiluan.infra.detail;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.core.RocketMqTopicPanelProbe;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceScanState;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.KafkaCatalogDataPlane;
import io.github.dengmeiluan.infra.core.KafkaConsumerGroupPanelSnapshot;
import io.github.dengmeiluan.infra.core.KafkaTopicPanelSnapshot;
import java.util.ArrayList;
import java.time.LocalDateTime;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * TopicPanelTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureRocketMqTopicDetailPanelProviderTest
 * @see InfrastructureKafkaTopicDetailPanelProviderTest
 */
@Suite
@SelectClasses({TopicPanelTests.InfrastructureRocketMqTopicDetailPanelProviderTest.class, TopicPanelTests.InfrastructureKafkaTopicDetailPanelProviderTest.class})
public final class TopicPanelTests {
    private TopicPanelTests() {
    }

    // ──── InfrastructureRocketMqTopicDetailPanelProviderTest ────

    /** RocketMQ topic 面板：探针数据→三节 sections、权限位解码、消费组截断、来源分流。 */
    static class InfrastructureRocketMqTopicDetailPanelProviderTest {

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
                    provider(probe(data), catalogMapper(Collections.emptyList()),
                            scanStateMapper(null))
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
                    provider(probe(data), catalogMapper(Collections.emptyList()),
                            scanStateMapper(null))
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
                    provider(probe(data), catalogMapper(Collections.emptyList()),
                            scanStateMapper(null))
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
            InfrastructureResourcePanelVO panels = provider(probeUnused, gateway,
                    catalogMapper(Collections.emptyList()), scanStateMapper(null))
                    .buildPanels(aliyunSource, target());
            assertEquals("ROCKETMQ_TOPIC_CLOUD", panels.getPanelKind());
            InfrastructureResourcePanelVO.Section topic = panels.getSections().get(0);
            assertTrue(topic.getEntries().stream().anyMatch(entry ->
                    "remark".equals(entry.getLabel()) && "订单主题".equals(entry.getValue())));
            // 云端来源消费组子表诚实标注未接入
            assertEquals("云端来源暂未接入堆积/位点通道",
                    panels.getSections().get(1).getNote());
        }

        @Test
        void selfHostedSourceReturnsGracefulDegradedPanel() {
            InfrastructureSource selfHosted = InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.SELF_HOSTED)
                    .environment("uat").productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rmq-self").instanceId("rmq-self")
                    .clusterAlias("rmq-self")
                    .safeAttributes(Collections.emptyMap())
                    .build();
            InfrastructureResourcePanelVO panels = provider(probe(new RocketMqTopicPanelProbe.TopicPanelData(
                    Collections.emptyList(), Collections.emptyMap(),
                    Collections.emptyList(), false, 0, false)),
                    catalogMapper(Collections.emptyList()), scanStateMapper(null))
                    .buildPanels(selfHosted, target());
            assertEquals("ROCKETMQ_TOPIC", panels.getPanelKind());
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                    "实时面".equals(entry.getLabel())
                            && entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN));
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
                    provider(groupProbe(data), catalogMapper(Collections.emptyList()),
                            scanStateMapper(null))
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
                    provider(groupProbe(data), catalogMapper(Collections.emptyList()),
                            scanStateMapper(null))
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
            InfrastructureResourcePanelVO panels = provider(probeUnused,
                    catalogMapper(Collections.emptyList()), scanStateMapper(null))
                    .buildPanels(aliyunSource, target(InfrastructureResourceType.CONSUMER_GROUP));
            assertEquals("ROCKETMQ_CONSUMER_GROUP", panels.getPanelKind());
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(
                    entry -> "实时面".equals(entry.getLabel())));
        }

        @Test
        void selfHostedGroupReturnsGracefulDegradedPanel() {
            InfrastructureSource selfHosted = InfrastructureSource.builder()
                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.SELF_HOSTED)
                    .environment("uat").productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rmq-self").instanceId("rmq-self")
                    .clusterAlias("rmq-self")
                    .safeAttributes(Collections.emptyMap())
                    .build();
            InfrastructureResourcePanelVO panels = provider(groupProbe(new RocketMqTopicPanelProbe.GroupPanelData(
                    Collections.emptyList(), Collections.emptyList(),
                    0, false, false, 0, false)),
                    catalogMapper(Collections.emptyList()), scanStateMapper(null))
                    .buildPanels(selfHosted, target(InfrastructureResourceType.CONSUMER_GROUP));
            assertEquals("ROCKETMQ_CONSUMER_GROUP", panels.getPanelKind());
            assertTrue(panels.getSections().get(0).getEntries().stream().anyMatch(entry ->
                    "实时面".equals(entry.getLabel())
                            && entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN));
        }

        @Test
        void permDecodingMatchesRocketMqSemantics() {
            assertEquals("读+写", InfrastructureRocketMqTopicDetailPanelProvider.permText("6"));
            assertEquals("只读（写禁止）", InfrastructureRocketMqTopicDetailPanelProvider.permText("4"));
            assertEquals("只写", InfrastructureRocketMqTopicDetailPanelProvider.permText("2"));
            assertEquals("禁止读写", InfrastructureRocketMqTopicDetailPanelProvider.permText("0"));
            assertEquals(null, InfrastructureRocketMqTopicDetailPanelProvider.permText("x"));
        }

        /* 2026-11-22 INSTANCE 收编：provider 新增目录/扫描态聚合依赖（catalog 只读
           COUNT + scan_state 最近态）。既有 topic/group 实时面用例不走这两条查询，
           stub 成空集；接口方法多，mockito mock 而非匿名类。 */

        private static InfrastructureRocketMqTopicDetailPanelProvider provider(
                RocketMqTopicPanelProbe probe,
                InfrastructureResourceCatalogMapper catalogMapper,
                InfrastructureResourceScanStateMapper scanStateMapper) {
            return provider(probe, cloudGateway(), catalogMapper, scanStateMapper);
        }

        private static InfrastructureRocketMqTopicDetailPanelProvider provider(
                RocketMqTopicPanelProbe probe,
                AliyunCloudInventoryGateway gateway,
                InfrastructureResourceCatalogMapper catalogMapper,
                InfrastructureResourceScanStateMapper scanStateMapper) {
            org.springframework.core.env.Environment environment =
                    mock(org.springframework.core.env.Environment.class);
            when(environment.getActiveProfiles()).thenReturn(new String[0]);
            return new InfrastructureRocketMqTopicDetailPanelProvider(
                    resolver(), probe, gateway, catalogMapper, scanStateMapper,
                    new InfrastructureCatalogRuntime(environment));
        }

        private static InfrastructureResourceCatalogMapper catalogMapper(
                List<InfrastructureFacetCountVO> counts) {
            InfrastructureResourceCatalogMapper mapper =
                    mock(InfrastructureResourceCatalogMapper.class);
            when(mapper.selectInstanceResourceCounts(
                    any(InfrastructureCatalogOrigin.class),
                    any(InfrastructureProductType.class), any())).thenReturn(counts);
            return mapper;
        }

        private static InfrastructureResourceScanStateMapper scanStateMapper(
                InfrastructureResourceScanState state) {
            InfrastructureResourceScanStateMapper mapper =
                    mock(InfrastructureResourceScanStateMapper.class);
            when(mapper.selectBySourceKeys(any(), anyList())).thenReturn(
                    state == null ? Collections.emptyList()
                            : Collections.singletonList(state));
            return mapper;
        }

        private static InfrastructureVerificationTarget instanceTarget() {
            return InfrastructureVerificationTarget.builder()
                    .resourceKey("k").productType(InfrastructureProductType.ROCKETMQ)
                    .resourceType(InfrastructureResourceType.INSTANCE)
                    .resourceName("rmq-cluster").parentPath(null).build();
        }

        private static InfrastructureSource instanceSource() {
            return InfrastructureSource.builder()
                    .sourceKey("source-key-rmq")
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("uat").regionId("cn-shanghai")
                    .productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("uat-rmq-nacos").instanceId("rmq-cluster")
                    .instanceName("rmq-cluster")
                    .safeAttributes(Collections.emptyMap())
                    .build();
        }

        @Test
        void instancePanelAggregatesCatalogCountsAndScanHealth() {
            InfrastructureFacetCountVO topics = new InfrastructureFacetCountVO();
            topics.setFacetValue("TOPIC");
            topics.setFacetCount(1234L);
            InfrastructureFacetCountVO groups = new InfrastructureFacetCountVO();
            groups.setFacetValue("CONSUMER_GROUP");
            groups.setFacetCount(3L);
            InfrastructureResourceScanState state = new InfrastructureResourceScanState();
            state.setStatus(InfrastructureScanStatus.SUCCESS);
            state.setLastAttemptAt(LocalDateTime.of(2026, 11, 22, 8, 0, 0));
            state.setConsecutiveFailures(0);
            InfrastructureResourceCatalogMapper catalogMapper =
                    mock(InfrastructureResourceCatalogMapper.class);
            when(catalogMapper.selectInstanceResourceCounts(any(), any(), any()))
                    .thenReturn(Arrays.asList(topics, groups));
            InfrastructureResourceScanStateMapper scanStateMapper =
                    mock(InfrastructureResourceScanStateMapper.class);
            when(scanStateMapper.selectBySourceKeys(any(), anyList()))
                    .thenReturn(Collections.singletonList(state));

            InfrastructureResourcePanelVO panels = provider(
                    probe(new RocketMqTopicPanelProbe.TopicPanelData(
                            Collections.emptyList(), Collections.emptyMap(),
                            Collections.emptyList(), false, 0, false)),
                    catalogMapper, scanStateMapper)
                    .buildPanels(instanceSource(), instanceTarget());

            assertEquals("ROCKETMQ_INSTANCE", panels.getPanelKind());
            assertEquals(1, panels.getSections().size());
            InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
            assertEquals(InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                    overview.getType());
            Map<String, String> kv = new LinkedHashMap<>();
            Map<String, InfrastructureResourcePanelVO.EntryState> entryStates =
                    new LinkedHashMap<>();
            overview.getEntries().forEach(entry -> {
                kv.put(entry.getLabel(), entry.getValue());
                entryStates.put(entry.getLabel(), entry.getState());
            });
            assertEquals("rmq-cluster", kv.get("实例"));
            assertEquals("rmq-cluster", kv.get("实例名"));
            assertEquals("uat", kv.get("环境"));
            assertEquals("NACOS（配置中心）", kv.get("来源"));
            assertEquals("1,234", kv.get("Topic 数"));
            assertEquals("3", kv.get("消费组数"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.NEUTRAL,
                    entryStates.get("Topic 数"));
            assertTrue(kv.get("扫描健康").startsWith("正常（最近尝试"),
                    "扫描健康应带最近尝试时间，实际: " + kv.get("扫描健康"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.OK,
                    entryStates.get("扫描健康"));
            // section note 声明非集群实时判定（目录聚合口径）
            assertTrue(overview.getNote().contains("非集群实时"));
            // 聚合下推维度锁：origin=REAL + 产品 + 实例（provider 聚合的口径证据）
            org.mockito.Mockito.verify(catalogMapper).selectInstanceResourceCounts(
                    eq(InfrastructureCatalogOrigin.REAL),
                    eq(InfrastructureProductType.ROCKETMQ), eq("rmq-cluster"));
            org.mockito.Mockito.verify(scanStateMapper).selectBySourceKeys(
                    eq(InfrastructureCatalogOrigin.REAL), eq(Collections
                            .singletonList("source-key-rmq")));
        }

        @Test
        void instancePanelOmitsAbsentFieldsAndFlagsZeroCountsHonestly() {
            // 自建来源：instanceName/environment 缺席如实省略；目录计数 0 = WARN
            // （深扫未覆盖与确无在目录面不可分）；scan_state 无行 = 从未扫描 WARN。
            InfrastructureSource bare = InfrastructureSource.builder()
                    .sourceKey("source-key-self")
                    .providerType(InfrastructureProviderType.SELF_HOSTED)
                    .productType(InfrastructureProductType.ROCKETMQ)
                    .registrationAlias("rmq-self").instanceId("rmq-self")
                    .clusterAlias("rmq-self")
                    .safeAttributes(Collections.emptyMap())
                    .build();
            InfrastructureVerificationTarget bareTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.ROCKETMQ)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("rmq-self").parentPath(null).build();

            InfrastructureResourcePanelVO panels = provider(
                    probe(new RocketMqTopicPanelProbe.TopicPanelData(
                            Collections.emptyList(), Collections.emptyMap(),
                            Collections.emptyList(), false, 0, false)),
                    catalogMapper(Collections.emptyList()), scanStateMapper(null))
                    .buildPanels(bare, bareTarget);

            assertEquals("ROCKETMQ_INSTANCE", panels.getPanelKind());
            Map<String, String> kv = new LinkedHashMap<>();
            Map<String, InfrastructureResourcePanelVO.EntryState> entryStates =
                    new LinkedHashMap<>();
            panels.getSections().get(0).getEntries().forEach(entry -> {
                kv.put(entry.getLabel(), entry.getValue());
                entryStates.put(entry.getLabel(), entry.getState());
            });
            // 字段缺席=如实省略（不编造占位值）
            assertFalse(kv.containsKey("实例名"), "instanceName 缺席不得出条目");
            assertFalse(kv.containsKey("环境"), "environment 缺席不得出条目");
            assertEquals("SELF_HOSTED（自建）", kv.get("来源"));
            // 计数 0：WARN + 如实 hint（不冒充「确无」）
            assertEquals("0", kv.get("Topic 数"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                    entryStates.get("Topic 数"));
            assertEquals("0", kv.get("消费组数"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                    entryStates.get("消费组数"));
            // 从未扫描：WARN（占位行语义）
            assertTrue(kv.get("扫描健康").contains("从未扫描"));
            assertEquals(InfrastructureResourcePanelVO.EntryState.WARN,
                    entryStates.get("扫描健康"));
            // 自建来源 INSTANCE 不再 unsupported（目录聚合面与实时面分派不同）
            assertTrue(panels.getSections().get(0).getNote().contains("非集群实时"));
        }

        @Test
        void registrySupportsRocketMqInstanceTopicAndConsumerGroupOnly() {
            InfrastructureRocketMqTopicDetailPanelProvider provider = provider(
                    probe(new RocketMqTopicPanelProbe.TopicPanelData(
                            Collections.emptyList(), Collections.emptyMap(),
                            Collections.emptyList(), false, 0, false)),
                    catalogMapper(Collections.emptyList()), scanStateMapper(null));
            InfrastructureResourceDetailPanelProviderRegistry registry =
                    new InfrastructureResourceDetailPanelProviderRegistry(
                            Collections.singletonList(provider));
            // product+type 双键：INSTANCE 收编后三类型齐，其余 fail-closed
            assertTrue(registry.supports(
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureResourceType.INSTANCE));
            assertTrue(registry.supports(
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureResourceType.TOPIC));
            assertTrue(registry.supports(
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureResourceType.CONSUMER_GROUP));
            assertFalse(registry.supports(
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureResourceType.TABLE));
            assertFalse(registry.supports(
                    InfrastructureProductType.REDIS,
                    InfrastructureResourceType.INSTANCE));
            assertFalse(registry.supports(null, null));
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


    // ──── InfrastructureKafkaTopicDetailPanelProviderTest ────

    /** Kafka topic 面板：概览/分区/消费组三节、服务端格式化、截断 note、fail-closed 降级。 */
    static class InfrastructureKafkaTopicDetailPanelProviderTest {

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
            // 2026-11-21 波9 W-J3：INSTANCE 面板（集群级计数）三面可控返回
            List<String> topics = Collections.emptyList();
            List<String> groups = Collections.emptyList();
            Map<String, io.github.dengmeiluan.infra.core.KafkaTopicMetadata> topicMetadata =
                    Collections.emptyMap();
            int describeTopicMetadataCalls;
            // 2026-11-21 波10 R183：describeCluster 集群元数据（broker 数/控制器/集群 ID）
            Map<String, String> cluster = Collections.emptyMap();

            @Override
            public List<String> listTopics(
                    String bootstrapServers, String securityProtocol, String saslMechanism,
                    String username, char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                return topics;
            }

            @Override
            public List<String> listConsumerGroups(
                    String bootstrapServers, String securityProtocol, String saslMechanism,
                    String username, char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                return groups;
            }

            @Override
            public Map<String, io.github.dengmeiluan.infra.core.KafkaTopicMetadata> describeTopicMetadata(
                    String bootstrapServers, String securityProtocol, String saslMechanism,
                    String username, char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                describeTopicMetadataCalls++;
                return topicMetadata;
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

            @Override
            public Map<String, String> describeClusterDetails(
                    String bootstrapServers, String securityProtocol, String saslMechanism,
                    String username, char[] password, int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                return cluster;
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
            // 2026-11-21 波9 W-J3 随迁：INSTANCE 已受支持（集群级 KV 面板），靶子改用
            // 真正不支持的 TABLE——「Kafka 面板只认 INSTANCE/TOPIC/CONSUMER_GROUP」的
            // 不变式不变（R166 判例：支持矩阵变了靶子随迁，不是删测试）。
            InfrastructureVerificationTarget tableTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.KAFKA)
                            .resourceType(InfrastructureResourceType.TABLE)
                            .resourceName("orders").parentPath(null).build();
            assertThrows(UnsupportedOperationException.class,
                    () -> provider(plane).buildPanels(source(), tableTarget));
        }

        // ── 2026-11-21 波9 W-J3：INSTANCE 集群级面板 ─────────────────────────

        @Test
        void instancePanelAggregatesClusterCountsFromExistingDataPlane() {
            StubPlane plane = new StubPlane();
            plane.topics = Arrays.asList("orders-events", "payments", "traces");
            plane.groups = Arrays.asList("order-consumer", "payment-consumer");
            Map<String, io.github.dengmeiluan.infra.core.KafkaTopicMetadata> metadata =
                    new LinkedHashMap<>();
            metadata.put("orders-events",
                    new io.github.dengmeiluan.infra.core.KafkaTopicMetadata(8, 3));
            metadata.put("payments",
                    new io.github.dengmeiluan.infra.core.KafkaTopicMetadata(6, 3));
            plane.topicMetadata = metadata;
            // 2026-11-21 波10 R183：describeCluster 集群元数据（broker 数/控制器/集群 ID）
            Map<String, String> cluster = new LinkedHashMap<>();
            cluster.put("brokerCount", "3");
            cluster.put("controllerId", "1");
            cluster.put("clusterId", "kafka-cluster-uat");
            plane.cluster = cluster;
            InfrastructureVerificationTarget instanceTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.KAFKA)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("alikafka-test").parentPath(null).build();

            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget);

            assertEquals("KAFKA_INSTANCE", panels.getPanelKind());
            InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
            assertEquals(InfrastructureResourcePanelVO.SectionType.KV_TABLE, overview.getType());
            Map<String, String> kv = new LinkedHashMap<>();
            overview.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertEquals("3", kv.get("Broker 数"), "describeCluster 只读元数据（波10 缺口补齐）");
            assertEquals("1", kv.get("控制器 ID"));
            assertEquals("kafka-cluster-uat", kv.get("集群 ID"));
            assertEquals("3", kv.get("Topic 总数"));
            assertEquals("14", kv.get("分区总数"), "Σ 各 topic 分区数（8+6；traces 元数据缺如实 hint）");
            assertEquals("2", kv.get("消费组总数"));
            // 元数据不完整时 hint 如实标注（不冒充全量口径）
            assertTrue(overview.getEntries().stream()
                    .filter(entry -> "分区总数".equals(entry.getLabel()))
                    .findFirst().get().getHint().contains("2 个 topic"));
        }

        @Test
        void instancePanelDegradesHonestlyWhenTopicFaceUnavailable() {
            StubPlane plane = new StubPlane();
            // topic 面空（不可达/真空集群不可分）：WARN 如实标注，计数不发，
            // 且不再发注定空的 describeTopicMetadata 手笔
            plane.topics = Collections.emptyList();
            plane.groups = Collections.emptyList();
            InfrastructureVerificationTarget instanceTarget =
                    InfrastructureVerificationTarget.builder()
                            .resourceKey("k").productType(InfrastructureProductType.KAFKA)
                            .resourceType(InfrastructureResourceType.INSTANCE)
                            .resourceName("alikafka-test").parentPath(null).build();

            InfrastructureResourcePanelVO panels =
                    provider(plane).buildPanels(source(), instanceTarget);

            InfrastructureResourcePanelVO.Section overview = panels.getSections().get(0);
            assertTrue(overview.getEntries().stream().anyMatch(entry ->
                    entry.getState() == InfrastructureResourcePanelVO.EntryState.WARN
                            && entry.getValue().contains("暂无 topic 数据")));
            Map<String, String> kv = new LinkedHashMap<>();
            overview.getEntries().forEach(entry -> kv.put(entry.getLabel(), entry.getValue()));
            assertNull(kv.get("Topic 总数"), "不可达时计数不发（0 会冒充真空集群）");
            assertEquals(0, plane.describeTopicMetadataCalls);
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

}

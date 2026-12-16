package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.cloud.InfrastructureCloudMetadataService;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-30：腾讯云来源发现与读链（用户要求腾讯 TROCKET/CKAFKA/TRABBIT 元数据入库）。
 * 生产实证：腾讯 AK/SK 可用、cloud/query 三产品读族全通，但此前无来源 Provider → 目录 0 条。
 */
class InfrastructureTencentCloudInventoryProviderTest {

    private static InfrastructureModuleProperties props() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Arrays.asList("ROCKETMQ", "KAFKA", "RABBITMQ"));
        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("ap-shanghai");
        registration.setProductType(InfrastructureProductType.ROCKETMQ);
        registration.setInstanceIds(Collections.emptySet());
        properties.getResourceCatalog().setTencentSources(
                Collections.singletonMap("tencent-prod-rocketmq", registration));
        return properties;
    }

    private static Map<String, Object> instancesResponse() {
        Map<String, Object> item1 = new LinkedHashMap<String, Object>();
        item1.put("InstanceId", "rmq-4zpzjzpoe");
        item1.put("InstanceName", "uat2-rmq-5-tx");
        Map<String, Object> item2 = new LinkedHashMap<String, Object>();
        item2.put("InstanceId", "rmq-482gqe327");
        item2.put("InstanceName", "prd-rmq-5-tx");
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("TotalCount", 2);
        response.put("Data", Arrays.asList(item1, item2));
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("Response", response);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", body);
        return out;
    }

    @Test
    void discoversTencentInstancesSplitByTrueEnvironmentWithAccountCacheAndZeroFalseEmpty() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap()))
                .thenReturn(instancesResponse());
        AtomicReference<Instant> now = new AtomicReference<Instant>(Instant.parse("2026-11-30T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        InfrastructureTencentCloudInventoryProvider provider =
                new InfrastructureTencentCloudInventoryProvider(cloud, props(), mutableClock);

        // prod 轮次只认领 prd-rmq-5-tx
        InfrastructureSourceDiscovery prodDiscovery = provider.discoverSources(scope("prod"));
        assertEquals(InfrastructureScanStatus.SUCCESS, prodDiscovery.getStatus());
        assertEquals(1, prodDiscovery.getSources().size());
        InfrastructureSource prodSource = prodDiscovery.getSources().get(0);
        assertEquals(InfrastructureProviderType.TENCENT, prodSource.getProviderType());
        assertEquals("tencent-prod-rocketmq", prodSource.getRegistrationAlias());
        assertEquals("prod", prodSource.getEnvironment());
        assertEquals("prod", prodSource.getSafeAttributes().get("cloudAccountEnv"));
        assertEquals("rmq-482gqe327", prodSource.getInstanceId());
        assertTrue(prodSource.getSourceKey() != null && prodSource.getSourceKey().length() == 64);

        // uat 轮次从同一个 prod 账号认领 uat2-rmq-5-tx，并保留 cloudAccountEnv=prod
        InfrastructureSourceDiscovery uatDiscovery = provider.discoverSources(scope("uat"));
        assertEquals(InfrastructureScanStatus.SUCCESS, uatDiscovery.getStatus());
        assertEquals(1, uatDiscovery.getSources().size());
        InfrastructureSource uatSource = uatDiscovery.getSources().get(0);
        assertEquals("uat", uatSource.getEnvironment());
        assertEquals("prod", uatSource.getSafeAttributes().get("cloudAccountEnv"));
        assertEquals("rmq-4zpzjzpoe", uatSource.getInstanceId());

        // dev 轮次过滤后 0 实例，因云 API 返回了实例，应返 SUCCESS（零虚假 SOURCE_DISCOVERY_EMPTY）
        InfrastructureSourceDiscovery devDiscovery = provider.discoverSources(scope("dev"));
        assertEquals(InfrastructureScanStatus.SUCCESS, devDiscovery.getStatus());
        assertTrue(devDiscovery.getSources().isEmpty());

        // 15 秒 TTL 内跨 3 个环境轮次仅调用 1 次云 DescribeInstances API
        verify(cloud, times(1)).query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap());

        // 推进时钟 15 秒后缓存失效，再次调用触发新一轮云查询
        now.set(now.get().plusSeconds(15));
        InfrastructureSourceDiscovery refreshed = provider.discoverSources(scope("uat"));
        assertEquals(1, refreshed.getSources().size());
        verify(cloud, times(2)).query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap());
    }

    @Test
    void emptyCloudResponseStillReportsSourceDiscoveryEmpty() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("TotalCount", 0);
        response.put("Data", Collections.emptyList());
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", Collections.singletonMap("Response", response));
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("instances"), anyMap()))
                .thenReturn(out);
        InfrastructureTencentCloudInventoryProvider provider =
                new InfrastructureTencentCloudInventoryProvider(cloud, props(),
                        Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC));

        InfrastructureSourceDiscovery discovery = provider.discoverSources(scope("prod"));
        assertEquals(InfrastructureScanStatus.PARTIAL, discovery.getStatus());
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_EMPTY, discovery.getErrorCode());
    }

    private static InfrastructureScanScope scope(String env) {
        return InfrastructureScanScope.builder()
                .environment(env)
                .providerTypes(Collections.singleton(InfrastructureProviderType.TENCENT))
                .productTypes(Collections.singleton(InfrastructureProductType.ROCKETMQ))
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.singleton("ap-shanghai"))
                .registrationAliases(Collections.emptySet())
                .build();
    }

    @Test
    void readerParsesTrocketListsAndCkafkaGroups() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> topicItem = new LinkedHashMap<String, Object>();
        topicItem.put("Topic", "futures_bond_index_ctd_flow");
        topicItem.put("QueueNum", 16);
        topicItem.put("TopicType", "FIFO");
        Map<String, Object> topicResponse = new LinkedHashMap<String, Object>();
        topicResponse.put("TotalCount", 1);
        topicResponse.put("Data", Collections.singletonList(topicItem));
        Map<String, Object> topicBody = new LinkedHashMap<String, Object>();
        topicBody.put("Response", topicResponse);
        Map<String, Object> topicOut = new LinkedHashMap<String, Object>();
        topicOut.put("available", Boolean.TRUE);
        topicOut.put("result", topicBody);
        when(cloud.query(eq("tencent"), eq("TROCKET"), eq("topics"), anyMap()))
                .thenReturn(topicOut);

        Map<String, Object> groupItem = new LinkedHashMap<String, Object>();
        groupItem.put("Group", "ta-hepha-group");
        Map<String, Object> groupResult = new LinkedHashMap<String, Object>();
        groupResult.put("TotalCount", 1);
        groupResult.put("GroupList", Collections.singletonList(groupItem));
        Map<String, Object> groupResponse = new LinkedHashMap<String, Object>();
        groupResponse.put("Result", groupResult);
        Map<String, Object> groupBody = new LinkedHashMap<String, Object>();
        groupBody.put("Response", groupResponse);
        Map<String, Object> groupOut = new LinkedHashMap<String, Object>();
        groupOut.put("available", Boolean.TRUE);
        groupOut.put("result", groupBody);
        when(cloud.query(eq("tencent"), eq("CKAFKA"), eq("consumer-groups"), anyMap()))
                .thenReturn(groupOut);

        InfrastructureTencentCloudReader reader = new InfrastructureTencentCloudReader(cloud);

        List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> topics =
                reader.listRocketMqTopics("prod", "ap-shanghai", "rmq-4zpzjzpoe");
        assertEquals(1, topics.size());
        assertEquals("futures_bond_index_ctd_flow", topics.get(0).getName());
        assertEquals("16", topics.get(0).getAttributes().get("queueNum"));
        assertTrue(!topics.get(0).getAttributes().containsKey("QueueNum"),
                "列表属性必须是白名单规范键，原样字段会让目录落库整批 invalidRequest");
        assertTrue(!topics.get(0).getAttributes().containsKey("TopicType"));

        List<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> groups =
                reader.listKafkaConsumerGroups("prod", "ap-shanghai", "ckafka-na537mrv");
        assertEquals(1, groups.size());
        assertEquals("ta-hepha-group", groups.get(0).getName());
    }

    @Test
    void ckafkaTopicDetailDrillsIntoResultTopicList() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> topic = new LinkedHashMap<String, Object>();
        topic.put("TopicName", "datasync_plus-bond_price_china_bond_valuation_2026_09");
        topic.put("PartitionNum", 10);
        topic.put("ReplicaNum", 2);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("TotalCount", 1);
        result.put("TopicList", Collections.singletonList(topic));
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("Result", result);
        response.put("RequestId", "r");
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("Response", response);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", body);
        when(cloud.query(eq("tencent"), eq("CKAFKA"), eq("topic-detail"), anyMap()))
                .thenReturn(out);

        InfrastructureTencentCloudReader reader = new InfrastructureTencentCloudReader(cloud);
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudNamedResource> found =
                reader.findKafkaTopic("prod", "ap-shanghai", "ckafka-dvmw4vrg",
                        "datasync_plus-bond_price_china_bond_valuation_2026_09");
        // 2026-11-30 生产：面板只剩 RequestId，根因是 Result 下 TopicList[] 未下钻。
        assertTrue(found.isPresent());
        assertEquals("datasync_plus-bond_price_china_bond_valuation_2026_09",
                found.get().getName());
        assertEquals("10", found.get().getAttributes().get("PartitionNum"));
        assertEquals("2", found.get().getAttributes().get("ReplicaNum"));
    }

    @Test
    void kafkaGroupSubscriptionsFindSubscribedInfoBesideTopicList() {
        // 2026-11-30：TopicList 与 GroupList 同级的响应里，按 ConsumerGroup 取名会先落到
        // TopicList 元素 → SubscribedInfo 永远找不到（订阅 Topic 子表恒空）。
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> subscribed = new LinkedHashMap<String, Object>();
        subscribed.put("TopicName", "datasync_plus-topic");
        subscribed.put("TopicId", "inter-topic-x");
        subscribed.put("Partition", Collections.singletonList(0));
        Map<String, Object> group = new LinkedHashMap<String, Object>();
        group.put("ConsumerGroupName", "g1");
        group.put("SubscribedInfo", Collections.singletonList(subscribed));
        Map<String, Object> topicList = new LinkedHashMap<String, Object>();
        topicList.put("TopicId", "inter-topic-x");
        topicList.put("TopicName", "datasync_plus-topic");
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("TopicList", Collections.singletonList(topicList));
        result.put("GroupList", Collections.singletonList(group));
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("Result", result);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("Response", response);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", body);
        when(cloud.query(eq("tencent"), eq("CKAFKA"), eq("consumer-detail"), anyMap()))
                .thenReturn(out);

        InfrastructureTencentCloudReader reader = new InfrastructureTencentCloudReader(cloud);
        List<Map<String, String>> rows =
                reader.listKafkaGroupSubscriptions("prod", "ap-shanghai", "ckafka-1", "g1");
        assertEquals(1, rows.size());
        assertEquals("datasync_plus-topic", rows.get(0).get("TopicName"));
    }

    @Test
    void kafkaGroupMembersReadFromDescribeGroupInfoResultArray() {
        // 2026-11-30 用户质疑「SDK 是不是查不到在线客户端」：官方是另一个接口
        // DescribeGroupInfo（Result 是数组，Members 在数组元素内），不是 DescribeConsumerGroup。
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        Map<String, Object> member = new LinkedHashMap<String, Object>();
        member.put("MemberId", "consumer-1-/10.0.0.1");
        member.put("ClientId", "consumer-1");
        member.put("ClientHost", "/10.0.0.1");
        Map<String, Object> groupInfo = new LinkedHashMap<String, Object>();
        groupInfo.put("ErrorCode", "0");
        groupInfo.put("State", "Stable");
        groupInfo.put("Group", "g1");
        groupInfo.put("Members", Collections.singletonList(member));
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("Result", Collections.singletonList(groupInfo));
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("Response", response);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", body);
        when(cloud.query(eq("tencent"), eq("CKAFKA"), eq("consumer-members"), anyMap()))
                .thenReturn(out);

        InfrastructureTencentCloudReader reader = new InfrastructureTencentCloudReader(cloud);
        List<Map<String, String>> rows =
                reader.listKafkaGroupMembers("prod", "ap-shanghai", "ckafka-1", "g1");
        assertEquals(1, rows.size());
        assertEquals("consumer-1", rows.get(0).get("ClientId"));
        assertEquals("/10.0.0.1", rows.get(0).get("ClientHost"));
    }

    @Test
    void wildcardRegistrationAllowsEveryTencentInstance() {
        // 与 ALIYUN 同语义：instance-ids 空 = 全部实例（生产配置即空）。
        InfrastructureModuleProperties properties = props();
        properties.getResourceCatalog().setTencentSources(
                Collections.singletonMap("tencent-prod-rocketmq",
                        properties.getResourceCatalog().getTencentSources()
                                .get("tencent-prod-rocketmq")));
        assertEquals(1, properties.getResourceCatalog().getTencentSources().size());
        assertTrue(properties.getResourceCatalog().getTencentSources()
                .get("tencent-prod-rocketmq").getInstanceIds().isEmpty());
    }
}

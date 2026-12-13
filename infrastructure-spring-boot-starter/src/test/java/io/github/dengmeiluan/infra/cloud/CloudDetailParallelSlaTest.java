package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CloudDetailParallelSlaTest {

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<T>() {
            @Override
            public T getObject(Object... args) {
                return instance;
            }

            @Override
            public T getIfAvailable() {
                return instance;
            }

            @Override
            public T getIfUnique() {
                return instance;
            }

            @Override
            public T getObject() {
                return instance;
            }
        };
    }

    @Test
    void topicLocatorAndCloudDetailBudgetsStrictlyBelowTwoSecondSla() {
        assertEquals(1750L, InfrastructureCloudTopicLocator.DEADLINE_MS);
        assertEquals(1750L, InfrastructureResourceCloudDetailService.CANDIDATE_PROBE_DEADLINE_MS);
        assertEquals(1500L, InfrastructureCloudMetadataService.TROCKET_GROUP_TOPICS_DEADLINE_MS);
    }

    @Test
    void cloudDetailProbesCandidatesInParallelWellUnderSerialSum() {
        InfrastructureResourceLocatorService locator = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-t1", "orders-topic", InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.TOPIC,
                Collections.singletonList("prod"), 1, null, null);
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-t1", "prod", InfrastructureProviderType.TENCENT, InfrastructureProductType.ROCKETMQ,
                "tencent-prod", "ap-shanghai", "custom-inst-001", "prd-rmq",
                null, null, null, null, null, Collections.emptyMap(), null);
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.emptyList(), Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(), Collections.emptyList(),
                null, null);
        when(locator.detail(eq("rk-t1"), any(InfrastructureAccessScope.class))).thenReturn(detail);

        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxInFlight = new AtomicInteger(0);
        InfrastructureCloudMetadataService fakeCloud = new InfrastructureCloudMetadataService(
                new InfrastructureCloudApiProperties(), new ObjectMapper()) {
            @Override
            public Map<String, Object> query(String provider, String product, String operation,
                                             Map<String, Object> args) {
                int now = inFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    inFlight.decrementAndGet();
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("available", Boolean.TRUE);
                if ("TROCKET".equals(product)) {
                    out.put("result", Collections.singletonMap("TopicName", "orders-topic"));
                } else {
                    out.put("code", "CLOUD_API_FAILED");
                }
                return out;
            }
        };

        InfrastructureResourceCloudDetailService svc = new InfrastructureResourceCloudDetailService(
                providerOf(locator), providerOf(fakeCloud), providerOf(null));
        long start = System.currentTimeMillis();
        Map<String, Object> out = svc.detail("rk-t1", "topic-detail", "orders-topic", null,
                null, null, "prod", new InfrastructureAccessScope(true, false));
        long elapsed = System.currentTimeMillis() - start;

        assertEquals("tencent", out.get("provider"));
        assertEquals("TROCKET", out.get("product"));
        assertTrue(maxInFlight.get() >= 2, "候选产品必须并行探测，实际最大并发=" + maxInFlight.get());
        assertTrue(elapsed < 1000L,
                "7 个 150ms 候选并行探测应远低于串行 1050ms，实际=" + elapsed + "ms");
    }

    @SuppressWarnings("unchecked")
    @Test
    void rocketMq5ConsumerLagFetchesConnectionsAndGroupDetailInParallelWithinBudget() {
        InfrastructureResourceLocatorService locator = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-cg1", "grp-order-pay", InfrastructureProductType.ROCKETMQ, InfrastructureResourceType.CONSUMER_GROUP,
                Collections.singletonList("prod"), 1, null, null);
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-cg1", "prod", InfrastructureProviderType.ALIYUN, InfrastructureProductType.ROCKETMQ,
                "aliyun-prod", "cn-shanghai", "rmq-cn-smw4ddxst08", "prd-rmq-trade",
                null, null, null, null, null, Collections.emptyMap(), null);
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.emptyList(), Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(), Collections.emptyList(),
                null, null);
        when(locator.detail(eq("rk-cg1"), any(InfrastructureAccessScope.class))).thenReturn(detail);

        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxInFlight = new AtomicInteger(0);
        InfrastructureCloudMetadataService fakeCloud = new InfrastructureCloudMetadataService(
                new InfrastructureCloudApiProperties(), new ObjectMapper()) {
            @Override
            public Map<String, Object> query(String provider, String product, String operation,
                                             Map<String, Object> args) {
                int now = inFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(120L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    inFlight.decrementAndGet();
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("available", Boolean.TRUE);
                if ("consumer-lag".equals(operation)) {
                    Map<String, Object> lag = new LinkedHashMap<String, Object>();
                    lag.put("readyCount", 12);
                    lag.put("inflightCount", 3);
                    Map<String, Object> data = new LinkedHashMap<String, Object>();
                    data.put("totalLag", lag);
                    data.put("topicLagMap", Collections.singletonMap("order_events", lag));
                    out.put("result", Collections.singletonMap("data", data));
                } else if ("consumer-connections".equals(operation)) {
                    Map<String, Object> conn = new LinkedHashMap<String, Object>();
                    conn.put("clientId", "10.0.1.5@1234#1");
                    conn.put("hostname", "10.0.1.5");
                    conn.put("language", "JAVA");
                    out.put("result", Collections.singletonMap("data",
                            Collections.singletonMap("connections", Collections.singletonList(conn))));
                } else if ("consumer-detail".equals(operation)) {
                    Map<String, Object> data = new LinkedHashMap<String, Object>();
                    data.put("consumerGroupId", "grp-order-pay");
                    data.put("deliveryOrderType", "Orderly");
                    data.put("status", "RUNNING");
                    out.put("result", Collections.singletonMap("data", data));
                } else {
                    out.put("code", "CLOUD_API_FAILED");
                }
                return out;
            }
        };

        InfrastructureResourceCloudDetailService svc = new InfrastructureResourceCloudDetailService(
                providerOf(locator), providerOf(fakeCloud), providerOf(null));
        long start = System.currentTimeMillis();
        Map<String, Object> out = svc.detail("rk-cg1", "consumer-lag", null, "grp-order-pay",
                "aliyun", "ROCKETMQ5", "prod", new InfrastructureAccessScope(true, false));
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(maxInFlight.get() >= 2, "RocketMQ5 消费组三接口必须并行拉取，实际并发=" + maxInFlight.get());
        assertTrue(elapsed < 340L, "3 个 120ms 接口并行应远低于串行 360ms，实际=" + elapsed + "ms");
        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertTrue(view != null);
        assertEquals(Boolean.TRUE, view.get("compositeEnriched"));
        Map<String, Object> groupInfo = (Map<String, Object>) view.get("groupInfo");
        assertEquals("grp-order-pay", groupInfo.get("ConsumerGroupName"));
        assertEquals("Orderly", groupInfo.get("DeliveryOrderType"));
        assertEquals(12, groupInfo.get("TotalReadyCount"));
        assertEquals(1, groupInfo.get("MemberCount"));
        java.util.List<Map<String, Object>> members = (java.util.List<Map<String, Object>>) view.get("members");
        assertEquals(1, members.size());
        assertEquals("10.0.1.5", members.get(0).get("ClientIp"));
        java.util.List<Map<String, Object>> topicLag = (java.util.List<Map<String, Object>>) view.get("topicLag");
        assertEquals(1, topicLag.size());
        assertEquals("order_events", topicLag.get(0).get("TopicName"));
        java.util.List<Map<String, Object>> subscribed =
                (java.util.List<Map<String, Object>>) view.get("subscribedTopics");
        assertEquals(1, subscribed.size());
        assertEquals("order_events", subscribed.get(0).get("TopicName"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void ckafkaGroupDetailEnrichesMembersAndPartitionOwnersInParallel() {
        InfrastructureResourceLocatorService locator = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-ck1", "ck-grp-1", InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                Collections.singletonList("prod"), 1, null, null);
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-ck1", "prod", InfrastructureProviderType.TENCENT, InfrastructureProductType.KAFKA,
                "tencent-prod", "ap-shanghai", "ckafka-abc123", "prd-ckafka",
                null, null, null, null, null, Collections.emptyMap(), null);
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.emptyList(), Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(), Collections.emptyList(),
                null, null);
        when(locator.detail(eq("rk-ck1"), any(InfrastructureAccessScope.class))).thenReturn(detail);

        InfrastructureCloudMetadataService fakeCloud = new InfrastructureCloudMetadataService(
                new InfrastructureCloudApiProperties(), new ObjectMapper()) {
            @Override
            public Map<String, Object> query(String provider, String product, String operation,
                                             Map<String, Object> args) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("available", Boolean.TRUE);
                if ("consumer-lag".equals(operation)) {
                    Map<String, Object> pOff = new LinkedHashMap<String, Object>();
                    pOff.put("Partition", 0);
                    pOff.put("Offset", 100L);
                    pOff.put("EndOffset", 108L);
                    Map<String, Object> sub = new LinkedHashMap<String, Object>();
                    sub.put("TopicName", "trade_ticks");
                    sub.put("TopicId", "topic-1");
                    sub.put("Partition", Collections.singletonList(0));
                    sub.put("PartitionOffset", Collections.singletonList(pOff));
                    Map<String, Object> grp = new LinkedHashMap<String, Object>();
                    grp.put("ConsumerGroupName", "ck-grp-1");
                    grp.put("SubscribedInfo", Collections.singletonList(sub));
                    Map<String, Object> res = Collections.singletonMap("GroupList", Collections.singletonList(grp));
                    out.put("result", Collections.singletonMap("Response", Collections.singletonMap("Result", res)));
                } else if ("consumer-members".equals(operation)) {
                    Map<String, Object> assignTopic = new LinkedHashMap<String, Object>();
                    assignTopic.put("Topic", "trade_ticks");
                    assignTopic.put("Partitions", Collections.singletonList(0));
                    Map<String, Object> member = new LinkedHashMap<String, Object>();
                    member.put("ClientId", "consumer-1");
                    member.put("ClientHost", "/172.16.10.22");
                    member.put("MemberId", "m-1");
                    member.put("Assignment", Collections.singletonMap("Topics", Collections.singletonList(assignTopic)));
                    Map<String, Object> gInfo = new LinkedHashMap<String, Object>();
                    gInfo.put("State", "Stable");
                    gInfo.put("Protocol", "range");
                    gInfo.put("Members", Collections.singletonList(member));
                    out.put("result", Collections.singletonMap("Response",
                            Collections.singletonMap("Result", Collections.singletonList(gInfo))));
                } else {
                    out.put("code", "CLOUD_API_FAILED");
                }
                return out;
            }
        };

        InfrastructureResourceCloudDetailService svc = new InfrastructureResourceCloudDetailService(
                providerOf(locator), providerOf(fakeCloud), providerOf(null));
        Map<String, Object> out = svc.detail("rk-ck1", "group-detail", null, "ck-grp-1",
                "tencent", "CKAFKA", "prod", new InfrastructureAccessScope(true, false));

        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertTrue(view != null);
        assertEquals(Boolean.TRUE, view.get("compositeEnriched"));
        java.util.List<Map<String, Object>> members = (java.util.List<Map<String, Object>>) view.get("members");
        assertEquals(1, members.size());
        assertEquals("172.16.10.22", members.get(0).get("ClientIp"));
        java.util.List<Map<String, Object>> partitionLag =
                (java.util.List<Map<String, Object>>) view.get("partitionLag");
        assertEquals(1, partitionLag.size());
        assertEquals(8L, partitionLag.get(0).get("ConsumerLag"));
        assertEquals("consumer-1", partitionLag.get(0).get("ClientId"));
        assertEquals("172.16.10.22", partitionLag.get(0).get("ClientIp"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void topicGroupsAndTopicDetailNormalizePerGroupHealthSummary() {
        Map<String, Object> subOnline = new LinkedHashMap<String, Object>();
        subOnline.put("ConsumerGroup", "grp-a");
        subOnline.put("IsOnline", Boolean.TRUE);
        subOnline.put("ConsumeType", "PUSH");
        subOnline.put("ConsumerLag", 5);
        Map<String, Object> subOffline = new LinkedHashMap<String, Object>();
        subOffline.put("ConsumerGroup", "grp-b");
        subOffline.put("IsOnline", Boolean.FALSE);
        subOffline.put("ConsumeType", "PULL");
        subOffline.put("ConsumerLag", 20);
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("Topic", "orders");
        resp.put("SubscriptionData", java.util.Arrays.asList(subOnline, subOffline));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("result", Collections.singletonMap("Response", resp));

        InfrastructureResourceCloudDetailService.attachView(out);

        Map<String, Object> view = (Map<String, Object>) out.get("view");
        Map<String, Object> topicInfo = (Map<String, Object>) view.get("topicInfo");
        assertEquals(2, topicInfo.get("GroupCount"));
        assertEquals(1, topicInfo.get("OnlineGroupCount"));
        assertEquals(25L, topicInfo.get("TotalConsumerLag"));
        java.util.List<Map<String, Object>> groups = (java.util.List<Map<String, Object>>) view.get("groups");
        assertEquals(2, groups.size());
        assertEquals("ONLINE", groups.get(0).get("OnlineStatus"));
        assertEquals("OFFLINE", groups.get(1).get("OnlineStatus"));
        assertEquals("PUSH", groups.get(0).get("ConsumeType"));
    }
}

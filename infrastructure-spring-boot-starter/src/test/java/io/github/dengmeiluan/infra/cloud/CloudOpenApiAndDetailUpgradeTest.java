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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证云 OpenAPI 20s 缓存、cloudAccountEnv 凭据回退、TRABBIT VIP 兜底、CKafka 分配补全、
 * RocketMQ5/ONS/ALIKAFKA 订阅解析及 RabbitMQ 队列匹配。
 */
class CloudOpenApiAndDetailUpgradeTest {

    @Test
    void cloudMetadataCachesReadOnlyQueryFor20SecondsAndNeverCachesErrors() {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        props.getAliyun().getProd().setEnabled(true);
        props.getAliyun().getProd().setAccessKeyId("ak-prod");
        props.getAliyun().getProd().setAccessKeySecret("sk-prod");

        AtomicInteger dispatchCalls = new AtomicInteger(0);
        InfrastructureCloudMetadataService service = new InfrastructureCloudMetadataService(
                props, new ObjectMapper()) {
            @Override
            Object dispatch(String provider, String product, String operation, String region,
                            String instanceId, String virtualHost, String topic, String groupId,
                            String workspace, String namespace, String deploymentId, String jobId,
                            String nextToken, int limit, int offset,
                            InfrastructureCloudApiProperties.Credential credential) {
                int n = dispatchCalls.incrementAndGet();
                if ("fail-topic".equals(topic)) {
                    Map<String, Object> err = new LinkedHashMap<String, Object>();
                    err.put("Error", Collections.singletonMap("Message", "transient"));
                    return Collections.singletonMap("Response", err);
                }
                Map<String, Object> payload = new LinkedHashMap<String, Object>();
                payload.put("call", n);
                payload.put("credentialAk", credential.getAccessKeyId());
                return payload;
            }
        };

        // 单云账号场景：uat 运行环境 + cloudAccountEnv=prod 自动回退 prod 只读凭据
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("region", "cn-shanghai");
        args.put("instanceId", "rmq-cn-1");
        args.put("topic", "orders");
        args.put("environment", "uat");
        args.put("cloudAccountEnv", "prod");

        Map<String, Object> first = service.query("aliyun", "ROCKETMQ5", "topic-subscriptions", args);
        Map<String, Object> second = service.query("aliyun", "ROCKETMQ5", "topic-subscriptions", args);
        assertEquals(Boolean.TRUE, first.get("available"));
        assertEquals(1, dispatchCalls.get(), "20s 缓存应命中第二次相同只读查询");
        @SuppressWarnings("unchecked")
        Map<String, Object> res1 = (Map<String, Object>) first.get("result");
        assertEquals("ak-prod", res1.get("credentialAk"));
        assertEquals(res1, second.get("result"));

        // 错误信封不入缓存
        Map<String, Object> failArgs = new LinkedHashMap<String, Object>(args);
        failArgs.put("topic", "fail-topic");
        service.query("aliyun", "ROCKETMQ5", "topic-subscriptions", failArgs);
        service.query("aliyun", "ROCKETMQ5", "topic-subscriptions", failArgs);
        assertEquals(3, dispatchCalls.get(), "含 Response.Error 的响应不得被缓存");
    }

    @Test
    void newSubscriptionOperationsValidateTopicAndGroupParametersBeforeCredentials() {
        InfrastructureCloudMetadataService svc = new InfrastructureCloudMetadataService(
                new InfrastructureCloudApiProperties(), new ObjectMapper());
        Map<String, Object> noTopic = new LinkedHashMap<String, Object>();
        noTopic.put("region", "cn-shanghai");
        noTopic.put("instanceId", "rmq-cn-1");
        assertThrows(IllegalArgumentException.class,
                () -> svc.query("aliyun", "ROCKETMQ5", "topic-subscriptions", noTopic));
        assertThrows(IllegalArgumentException.class,
                () -> svc.query("aliyun", "ROCKETMQ5", "consumer-subscriptions", noTopic));
    }

    @Test
    void trabbitVirtualHostsAndConsumersWireTdmqVipFallbackInSource() throws Exception {
        Path source = Paths.get("src/main/java/io/github/dengmeiluan/infra/cloud/"
                + "InfrastructureCloudMetadataService.java");
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        assertTrue(text.contains("describeTdmqRabbitMqVirtualHosts("));
        assertTrue(text.contains("describeTdmqRabbitMqConsumers("));
    }

    @SuppressWarnings("unchecked")
    @Test
    void ckafkaDescribeGroupInfoPopulatesSubscribedTopicsAndPartitionLagWhenSubscribedInfoEmpty() {
        InfrastructureResourceLocatorService locator = mock(InfrastructureResourceLocatorService.class);
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "rk-ck-empty", "ck-grp-live", InfrastructureProductType.KAFKA, InfrastructureResourceType.CONSUMER_GROUP,
                Collections.singletonList("prod"), 1, null, null);
        InfrastructureResourceLocationVO loc = new InfrastructureResourceLocationVO(
                "rk-ck-empty", "prod", InfrastructureProviderType.TENCENT, InfrastructureProductType.KAFKA,
                "tencent-prod", "ap-shanghai", "ckafka-xyz", "uat2-kafka-tx",
                null, null, null, null, null, Collections.singletonMap("cloudAccountEnv", "prod"), null);
        InfrastructureResourceDetailVO detail = new InfrastructureResourceDetailVO(
                group, Collections.emptyList(), Collections.singletonList(loc),
                Collections.emptyList(), null, Collections.emptyList(), Collections.emptyList(),
                null, null);
        when(locator.detail(eq("rk-ck-empty"), any(InfrastructureAccessScope.class))).thenReturn(detail);

        InfrastructureCloudMetadataService fakeCloud = new InfrastructureCloudMetadataService(
                new InfrastructureCloudApiProperties(), new ObjectMapper()) {
            @Override
            public Map<String, Object> query(String provider, String product, String operation,
                                             Map<String, Object> args) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("available", Boolean.TRUE);
                if ("consumer-lag".equals(operation)) {
                    // SubscribedInfo 为空（生产实测高频场景）
                    Map<String, Object> grp = new LinkedHashMap<String, Object>();
                    grp.put("ConsumerGroupName", "ck-grp-live");
                    grp.put("SubscribedInfo", Collections.emptyList());
                    out.put("result", Collections.singletonMap("Response",
                            Collections.singletonMap("Result", Collections.singletonMap("GroupList",
                                    Collections.singletonList(grp)))));
                } else if ("consumer-members".equals(operation)) {
                    Map<String, Object> assignTopic = new LinkedHashMap<String, Object>();
                    assignTopic.put("Topic", "quotes_realtime");
                    assignTopic.put("Partitions", Arrays.asList(0, 1));
                    Map<String, Object> member = new LinkedHashMap<String, Object>();
                    member.put("ClientId", "quote-consumer-1");
                    member.put("ClientHost", "/10.20.30.40");
                    member.put("MemberId", "m-40");
                    member.put("Assignment", Collections.singletonMap("Topics", Collections.singletonList(assignTopic)));
                    Map<String, Object> gInfo = new LinkedHashMap<String, Object>();
                    gInfo.put("State", "Stable");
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
        Map<String, Object> out = svc.detail("rk-ck-empty", "group-detail", null, "ck-grp-live",
                "tencent", "CKAFKA", "uat", new InfrastructureAccessScope(true, false));

        Map<String, Object> view = (Map<String, Object>) out.get("view");
        assertNotNull(view);
        assertNull(view.get("subscriptionsNote"), "已由 Members.Assignment 补齐订阅后应清除过期提示");
        List<Map<String, Object>> subs = (List<Map<String, Object>>) view.get("subscribedTopics");
        assertEquals(1, subs.size());
        assertEquals("quotes_realtime", subs.get(0).get("TopicName"));
        List<Map<String, Object>> parts = (List<Map<String, Object>>) view.get("partitionLag");
        assertEquals(2, parts.size());
        assertEquals("10.20.30.40", parts.get(0).get("ClientIp"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void attachViewParsesRocketMq5OnsAlikafkaSubscriptionsCamelCaseOnsAndRabbitMqQueues() {
        // 1) RocketMQ5 ListTopicSubscriptions
        Map<String, Object> rmqSub = new LinkedHashMap<String, Object>();
        rmqSub.put("consumerGroupId", "GID_ORDER");
        rmqSub.put("subscriptionStatus", "ONLINE");
        rmqSub.put("filterExpression", "TAG_A");
        rmqSub.put("filterExpressionType", "TAG");
        rmqSub.put("messageModel", "CLUSTERING");
        Map<String, Object> rmqOut = new LinkedHashMap<String, Object>();
        rmqOut.put("result", Collections.singletonMap("result",
                Collections.singletonMap("data", Collections.singletonList(rmqSub))));
        InfrastructureResourceCloudDetailService.attachView(rmqOut);
        Map<String, Object> rmqView = (Map<String, Object>) rmqOut.get("view");
        assertEquals(1, ((List<?>) rmqView.get("groups")).size());

        // 2) RocketMQ5 ListConsumerGroupSubscriptions
        Map<String, Object> cgSub = new LinkedHashMap<String, Object>();
        cgSub.put("topicName", "orders_v5");
        cgSub.put("topicCreated", Boolean.TRUE);
        cgSub.put("filterExpression", "*");
        Map<String, Object> cgSubOut = new LinkedHashMap<String, Object>();
        cgSubOut.put("groupId", "GID_ORDER");
        cgSubOut.put("result", Collections.singletonMap("result",
                Collections.singletonMap("data", Collections.singletonList(cgSub))));
        InfrastructureResourceCloudDetailService.attachView(cgSubOut);
        Map<String, Object> cgSubView = (Map<String, Object>) cgSubOut.get("view");
        assertEquals("orders_v5", ((List<Map<String, Object>>) cgSubView.get("subscribedTopics")).get(0).get("TopicName"));

        // 3) ONS OnsTopicSubDetail (camelCase)
        Map<String, Object> onsSubItem = new LinkedHashMap<String, Object>();
        onsSubItem.put("groupId", "GID_ONS_1");
        onsSubItem.put("online", "true");
        onsSubItem.put("subString", "*");
        Map<String, Object> onsSubOut = new LinkedHashMap<String, Object>();
        onsSubOut.put("result", Collections.singletonMap("result",
                Collections.singletonMap("data", Collections.singletonMap("subscriptionDataList",
                        Collections.singletonMap("subscriptionDataList", Collections.singletonList(onsSubItem))))));
        InfrastructureResourceCloudDetailService.attachView(onsSubOut);
        Map<String, Object> onsSubView = (Map<String, Object>) onsSubOut.get("view");
        assertEquals("GID_ONS_1", ((List<Map<String, Object>>) onsSubView.get("groups")).get(0).get("ConsumerGroup"));

        // 4) ALIKAFKA GetTopicSubscribeStatus
        Map<String, Object> kafkaStatus = new LinkedHashMap<String, Object>();
        kafkaStatus.put("topic", "trade_events");
        kafkaStatus.put("consumerGroups", Arrays.asList("cg-1", "cg-2"));
        Map<String, Object> kafkaOut = new LinkedHashMap<String, Object>();
        kafkaOut.put("result", Collections.singletonMap("result",
                Collections.singletonMap("topicSubscribeStatus", kafkaStatus)));
        InfrastructureResourceCloudDetailService.attachView(kafkaOut);
        Map<String, Object> kafkaView = (Map<String, Object>) kafkaOut.get("view");
        assertEquals(2, ((List<?>) kafkaView.get("groups")).size());

        // 5) ONS OnsConsumerAccumulate camelCase + per-queue lag expansion
        Map<String, Object> qStat = new LinkedHashMap<String, Object>();
        qStat.put("brokerName", "broker-a");
        qStat.put("queueId", 0);
        qStat.put("brokerOffset", 500L);
        qStat.put("consumerOffset", 480L);
        Map<String, Object> topicDo = new LinkedHashMap<String, Object>();
        topicDo.put("topic", "ons_orders");
        topicDo.put("totalDiff", 20L);
        topicDo.put("delayTime", 1500L);
        topicDo.put("queueStatInfoList", Collections.singletonList(qStat));
        Map<String, Object> onsAccData = new LinkedHashMap<String, Object>();
        onsAccData.put("online", Boolean.TRUE);
        onsAccData.put("totalDiff", 20L);
        onsAccData.put("consumeTps", 12.5);
        onsAccData.put("detailInTopicList", Collections.singletonMap("detailInTopicDo", Collections.singletonList(topicDo)));
        Map<String, Object> onsAccOut = new LinkedHashMap<String, Object>();
        onsAccOut.put("result", Collections.singletonMap("result", Collections.singletonMap("data", onsAccData)));
        InfrastructureResourceCloudDetailService.attachView(onsAccOut);
        Map<String, Object> onsAccView = (Map<String, Object>) onsAccOut.get("view");
        assertEquals(1, ((List<?>) onsAccView.get("topicLag")).size());
        assertEquals(20L, ((List<Map<String, Object>>) onsAccView.get("partitionLag")).get(0).get("ConsumerLag"));

        // 6) RabbitMQ attachQueueView matching by queue name in QueueInfoList[] and Data.Queues[]
        Map<String, Object> q1 = new LinkedHashMap<String, Object>();
        q1.put("QueueName", "other_q");
        q1.put("MessageHeapCount", 1);
        Map<String, Object> q2 = new LinkedHashMap<String, Object>();
        q2.put("QueueName", "target_q");
        q2.put("MessageHeapCount", 99);
        q2.put("VirtualHost", "/trade");
        Map<String, Object> rqOut = new LinkedHashMap<String, Object>();
        rqOut.put("topic", "target_q");
        rqOut.put("result", Collections.singletonMap("Response",
                Collections.singletonMap("QueueInfoList", Arrays.asList(q1, q2))));
        InfrastructureResourceCloudDetailService.attachView(rqOut);
        Map<String, Object> rqView = (Map<String, Object>) rqOut.get("view");
        Map<String, Object> qInfo = (Map<String, Object>) rqView.get("queueInfo");
        assertEquals("target_q", qInfo.get("QueueName"));
        assertEquals(99, qInfo.get("MessageHeapCount"));
        assertEquals("/trade", qInfo.get("VirtualHost"));
    }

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
}

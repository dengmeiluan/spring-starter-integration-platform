package io.github.dengmeiluan.infra.aliyun;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RocketMQ 5.0 官方 SDK 的真实云端只读冒烟（2026-11-27）。
 *
 * <p>需要环境变量 ALY_SDK_AK / ALY_SDK_SK（可选 ALY_SDK_REGION，默认 cn-shanghai）。
 * 未设置时整类跳过（CI 不依赖云凭据）；设置了就一定是真实网络调用，不是替身。</p>
 */
@EnabledIfEnvironmentVariable(named = "ALY_SDK_AK", matches = ".+")
class AliyunRocketMq5SdkLiveTest {

    @Test
    void listInstancesReturnsRealPayload() throws Exception {
        String ak = System.getenv("ALY_SDK_AK");
        String sk = System.getenv("ALY_SDK_SK");
        String region = System.getenv().getOrDefault("ALY_SDK_REGION", "cn-shanghai");
        assertNotNull(sk, "ALY_SDK_SK 必填");
        String json = new AliyunRocketMq5SdkClient(ak, sk, region, new ObjectMapper())
                .listInstances(1, 20);
        assertTrue(json != null && json.length() > 10, "响应不应为空");
        assertTrue(json.toLowerCase().contains("instance"),
                "ListInstances 响应应包含 instance 字段");
        assertFalse(json.contains(sk), "响应回显中绝不能出现 secret");
        System.out.println("[aliyun-sdk-live] bytes=" + json.length()
                + " head=" + json.substring(0, Math.min(220, json.length())));
    }

    @Test
    void amqpListInstancesReturnsRealPayload() throws Exception {
        String ak = System.getenv("ALY_SDK_AK");
        String sk = System.getenv("ALY_SDK_SK");
        String region = System.getenv().getOrDefault("ALY_SDK_REGION", "cn-shanghai");
        String json = new AliyunAmqpSdkClient(ak, sk, region, new ObjectMapper()).listInstances(20);
        assertTrue(json != null && json.length() > 5, "AMQP 响应不应为空");
        assertFalse(json.contains(sk), "响应回显中绝不能出现 secret");
        System.out.println("[aliyun-amqp-live] bytes=" + json.length()
                + " head=" + json.substring(0, Math.min(200, json.length())));
    }

    @Test
    void topicAndConsumerDetailReachable() throws Exception {
        String ak = System.getenv("ALY_SDK_AK");
        String sk = System.getenv("ALY_SDK_SK");
        String region = System.getenv().getOrDefault("ALY_SDK_REGION", "cn-shanghai");
        AliyunRocketMq5SdkClient client = new AliyunRocketMq5SdkClient(ak, sk, region, new ObjectMapper());
        com.fasterxml.jackson.databind.JsonNode inst = new ObjectMapper().readTree(client.listInstances(1, 10));
        com.fasterxml.jackson.databind.JsonNode list = inst.path("data").path("list");
        if (!list.isArray() || list.size() == 0) {
            return;
        }
        String instanceId = list.get(0).path("instanceId").asText(null);
        if (instanceId == null || instanceId.isEmpty()) {
            return;
        }
        com.fasterxml.jackson.databind.JsonNode topics = new ObjectMapper().readTree(client.listTopics(instanceId, 1, 10));
        com.fasterxml.jackson.databind.JsonNode tArr = topics.path("data").path("list");
        if (tArr.isArray() && tArr.size() > 0) {
            String topic = tArr.get(0).path("topicName").asText(null);
            if (topic != null && !topic.isEmpty()) {
                String detail = client.topicDetail(instanceId, topic);
                assertFalse(detail.contains(sk), "响应不得回显 secret");
                assertTrue(detail.length() > 10, "topicDetail 响应不应为空");
            }
        }
        com.fasterxml.jackson.databind.JsonNode groups = new ObjectMapper().readTree(client.listConsumerGroups(instanceId, 1, 10));
        com.fasterxml.jackson.databind.JsonNode gArr = groups.path("data").path("list");
        if (gArr.isArray() && gArr.size() > 0) {
            String group = gArr.get(0).path("consumerGroupId").asText(null);
            if (group != null && !group.isEmpty()) {
                String detail = client.consumerDetail(instanceId, group);
                assertFalse(detail.contains(sk), "响应不得回显 secret");
                assertTrue(detail.length() > 10, "consumerDetail 响应不应为空");
                String lag = client.consumerLag(instanceId, group, null);
                assertFalse(lag.contains(sk), "响应不得回显 secret");
                assertTrue(lag.length() > 10, "consumerLag 响应不应为空");
                System.out.println("[aliyun-lag-live] group=" + group + " bytes=" + lag.length()
                        + " body=" + lag.substring(0, Math.min(260, lag.length())));
            }
        }
    }
}

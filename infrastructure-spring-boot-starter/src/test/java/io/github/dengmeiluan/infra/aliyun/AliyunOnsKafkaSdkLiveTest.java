package io.github.dengmeiluan.infra.aliyun;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真网关冒烟（只读）：仅当环境变量 ALY_SDK_AK/ALY_SDK_SK 存在时运行。
 * 断言只证明「能拉到结构性字段」，不断言实例数量（环境会变）。
 */
class AliyunOnsKafkaSdkLiveTest {

    private static final String REGION = "cn-shanghai";

    @Test
    @EnabledIfEnvironmentVariable(named = "ALY_SDK_AK", matches = ".+")
    void onsInstancesReachable() throws Exception {
        AliyunOnsSdkClient client = new AliyunOnsSdkClient(
                System.getenv("ALY_SDK_AK"), System.getenv("ALY_SDK_SK"), REGION, new ObjectMapper());
        String json = client.listInstances();
        assertFalse(json.contains("AccessKey"), "响应不得回显凭据");
        JsonNode body = new ObjectMapper().readTree(json);
        assertTrue(body.has("Data") || body.has("data"), "ONS 实例响应应带 Data/data 结构");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ALY_SDK_AK", matches = ".+")
    void kafkaConsumerDetailReachable() throws Exception {
        ObjectMapper om = new ObjectMapper();
        AliyunKafkaSdkClient client = new AliyunKafkaSdkClient(
                System.getenv("ALY_SDK_AK"), System.getenv("ALY_SDK_SK"), REGION, om);
        JsonNode instances = om.readTree(client.listInstances());
        JsonNode list = instances.path("instanceList").path("instanceVO");
        if (!list.isArray() || list.size() == 0) {
            return;
        }
        String instanceId = list.get(0).path("instanceId").asText(null);
        if (instanceId == null || instanceId.isEmpty()) {
            return;
        }
        JsonNode consumers = om.readTree(client.listConsumers(instanceId, null, 1, 10));
        JsonNode groups = consumers.path("consumerList").path("consumerVO");
        if (groups.isArray() && groups.size() > 0) {
            String group = groups.get(0).path("consumerId").asText(null);
            String detail = client.consumerDetail(instanceId, group);
            assertFalse(detail.contains("AccessKey"), "响应不得回显凭据");
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ALY_SDK_AK", matches = ".+")
    void kafkaInstancesReachable() throws Exception {
        AliyunKafkaSdkClient client = new AliyunKafkaSdkClient(
                System.getenv("ALY_SDK_AK"), System.getenv("ALY_SDK_SK"), REGION, new ObjectMapper());
        String json = client.listInstances();
        assertFalse(json.contains("AccessKey"), "响应不得回显凭据");
        JsonNode body = new ObjectMapper().readTree(json);
        assertTrue(body.has("InstanceList") || body.has("instanceList") || body.has("Code") || body.has("code"),
                "Kafka 实例响应应带 InstanceList 或 Code 结构");
    }
}

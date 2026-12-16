package io.github.dengmeiluan.infra.tencent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 腾讯云深查真网关冒烟：仅当 TC_SDK_ID/TC_SDK_KEY 存在时运行（只读）。 */
class TencentDetailLiveTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "TC_SDK_ID", matches = ".+")
    void trocketTopicAndGroupDetail() throws Exception {
        String id = System.getenv("TC_SDK_ID");
        String key = System.getenv("TC_SDK_KEY");
        TencentOpenApiClient client = TencentOpenApiClient.trocket(id, key, "ap-shanghai");
        String groups = client.describeTrocketConsumerGroups("rmq-4zpzjzpoe", 1, 0);
        String group = groups.contains("\"ConsumerGroup\":\"") ? groups.split("\"ConsumerGroup\":\"")[1].split("\"")[0] : null;
        if (group != null) {
            String detail = client.describeTrocketConsumerGroup("rmq-4zpzjzpoe", group);
            assertFalse(detail.contains(key), "响应不得回显 secret");
            assertTrue(detail.length() > 20, "返回不应为空");
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TC_SDK_ID", matches = ".+")
    void ckafkaGroupsAndConsumerDetail() throws Exception {
        String id = System.getenv("TC_SDK_ID");
        String key = System.getenv("TC_SDK_KEY");
        TencentOpenApiClient client = TencentOpenApiClient.ckafka(id, key, "ap-shanghai");
        String groups = client.describeCkafkaGroups("ckafka-na537mrv", 5, 0);
        assertFalse(groups.contains(key), "响应不得回显 secret");
        if (groups.contains("GroupCountQuota") || groups.contains("GroupList")) {
            String detail = client.describeCkafkaConsumerGroup("ckafka-na537mrv", "placeholder-group");
            assertTrue(detail.contains("GroupListForMonitor") || detail.contains("Error"),
                    "DescribeConsumerGroup 应回监控组结构或明确错误：" + detail.substring(0, Math.min(160, detail.length())));
        }
        String topics = client.describeCkafkaTopics("ckafka-na537mrv", 5, 0);
        assertFalse(topics.contains(key), "响应不得回显 secret");
        if (topics.contains("\"TopicName\":\"")) {
            String topic = topics.split("\"TopicName\":\"")[1].split("\"")[0];
            String detail = client.describeCkafkaTopicDetail("ckafka-na537mrv", topic);
            assertFalse(detail.contains(key), "响应不得回显 secret");
            assertTrue(detail.contains("TopicName") || detail.contains("Error"),
                    "DescribeTopicDetail 应回明细或明确错误：" + detail.substring(0, Math.min(160, detail.length())));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TC_SDK_ID", matches = ".+")
    void trabbitVirtualHostsAndQueues() throws Exception {
        String id = System.getenv("TC_SDK_ID");
        String key = System.getenv("TC_SDK_KEY");
        TencentOpenApiClient client = TencentOpenApiClient.trabbit(id, key, "ap-shanghai");
        String instances = client.listTrabbitServerlessInstances(10, 0);
        assertFalse(instances.contains(key), "响应不得回显 secret");
        String instance = System.getenv("TC_TRABBIT_INSTANCE");
        if (instance == null || instance.isEmpty()) {
            instance = instances.contains("\"InstanceId\":\"")
                    ? instances.split("\"InstanceId\":\"")[1].split("\"")[0] : null;
        }
        if (instance == null || instance.isEmpty()) {
            System.out.println("[tencent-trabbit-live] 该账号无 RabbitMQ Serverless 实例（如实空集）");
            return;
        }
        String vhosts = client.describeTrabbitServerlessVirtualHosts(instance, 20, 0);
        assertFalse(vhosts.contains(key), "响应不得回显 secret");
        assertTrue(vhosts.contains("VirtualHostList") || vhosts.contains("Error"),
                "vhost 列表应回结构或明确错误");
        String queues = client.describeTrabbitServerlessQueues(instance, null, 20, 0);
        assertFalse(queues.contains(key), "响应不得回显 secret");
        assertTrue(queues.contains("QueueInfoList") || queues.contains("Error"),
                "队列列表应回结构或明确错误");
        System.out.println("[tencent-trabbit-live] instance=" + instance
                + " vhosts=" + vhosts.length() + " queues=" + queues.length());
    }
}

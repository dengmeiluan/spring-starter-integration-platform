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
    }
}

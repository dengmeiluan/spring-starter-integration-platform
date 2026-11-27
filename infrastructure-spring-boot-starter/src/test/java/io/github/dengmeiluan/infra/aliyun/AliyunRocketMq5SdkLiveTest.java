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
}

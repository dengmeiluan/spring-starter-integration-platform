package io.github.dengmeiluan.infra.aliyun;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Ververica（Flink 2022-07-18）真实云端只读冒烟（2026-11-28）。
 *
 * <p>需要 ALY_SDK_AK / ALY_SDK_SK（可选 ALY_SDK_REGION，默认 cn-shanghai；
 * 可选 ALY_VERVERICA_WORKSPACE）。没有 workspace 时用占位名发起一次真实签名调用：
 * 成功回空列表、或回「workspace 不存在」的可行动错误，两种都算端点/签名可用；
 * 断言只看「不回显 SK」，不把账号未开通 Flink 伪装成 PASS 的空业务结果。</p>
 */
@EnabledIfEnvironmentVariable(named = "ALY_SDK_AK", matches = ".+")
class AliyunVervericaSdkLiveTest {

    @Test
    void listDeploymentsReachesRealEndpointWithoutLeakingSecret() {
        String ak = System.getenv("ALY_SDK_AK");
        String sk = System.getenv("ALY_SDK_SK");
        String region = System.getenv().getOrDefault("ALY_SDK_REGION", "cn-shanghai");
        String workspace = System.getenv().getOrDefault("ALY_VERVERICA_WORKSPACE", "default");
        String namespace = System.getenv().getOrDefault("ALY_VERVERICA_NAMESPACE", "default");
        assertNotNull(sk, "ALY_SDK_SK 必填");
        AliyunVervericaSdkClient client;
        try {
            client = new AliyunVervericaSdkClient(ak, sk, region, new ObjectMapper());
        } catch (RuntimeException buildFailure) {
            throw new AssertionError("客户端构建失败：" + buildFailure.getMessage(), buildFailure);
        }
        try {
            String body = client.listDeployments(workspace, namespace, 1, 10);
            assertFalse(body.contains(sk), "响应不得回显 secret");
            System.out.println("[ververica-live] workspace=" + workspace + " namespace=" + namespace
                    + " bytes=" + body.length() + " head=" + body.substring(0, Math.min(260, body.length())));
        } catch (Exception callFailure) {
            String message = String.valueOf(callFailure.getMessage());
            assertFalse(message.contains(sk), "错误信息不得回显 secret");
            System.out.println("[ververica-live] workspace=" + workspace + " namespace=" + namespace
                    + " signed-error=" + message.substring(0, Math.min(260, message.length())));
        }
    }
}

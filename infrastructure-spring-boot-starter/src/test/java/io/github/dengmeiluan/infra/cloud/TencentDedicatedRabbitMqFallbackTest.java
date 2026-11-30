package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.tencent.TencentOpenApiClient;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 腾讯云「专享版」RabbitMQ(amqp-*)兜底(2026-11-28)。
 *
 * <p>生产实证:该实例对 trabbit(Serverless)API 一律回 {@code instance does not exist},
 * 而 {@code tdmq}(2020-02-17){@code DescribeRabbitMQQueues} 能列出真实队列。本门禁锁三件事:
 * 1「判据」——只有那条明确错误才触发兜底,鉴权等其它错误不误判;
 * 2「接线」——服务里 queues 分支确实调了 tdmq 兜底(源码派生,防被回退);
 * 3「工厂」——tdmq 客户端指向正确域名/版本。</p>
 */
class TencentDedicatedRabbitMqFallbackTest {

    private static Object parse(String json) throws Exception {
        return new ObjectMapper().readValue(json, Object.class);
    }

    @Test
    void detectsDedicatedInstanceError() throws Exception {
        assertTrue(InfrastructureCloudMetadataService.instanceUnknown(parse(
                "{\"Response\":{\"RequestId\":\"r\",\"Error\":{\"Code\":\"InvalidParameter\","
                        + "\"Message\":\"instance does not exist.\"}}}")),
                "专享版实例的 instance does not exist 必须被判为需要 TDMQ 兜底");
    }

    @Test
    void detectionIsCaseInsensitiveOnMessage() throws Exception {
        assertTrue(InfrastructureCloudMetadataService.instanceUnknown(parse(
                "{\"Response\":{\"Error\":{\"Message\":\"Instance Does Not Exist\"}}}")));
    }

    @Test
    void normalQueueResponseIsNotTreatedAsUnknown() throws Exception {
        assertFalse(InfrastructureCloudMetadataService.instanceUnknown(parse(
                "{\"Response\":{\"TotalCount\":1,\"QueueInfoList\":[{\"QueueName\":\"q1\"}]}}")),
                "正常队列响应不得触发兜底(否则会把 Serverless 结果也换成 tdmq 调用)");
    }

    @Test
    void otherErrorsAreNotMisreadAsUnknown() throws Exception {
        assertFalse(InfrastructureCloudMetadataService.instanceUnknown(parse(
                "{\"Response\":{\"Error\":{\"Code\":\"AuthFailure\",\"Message\":\"signature mismatch\"}}}")),
                "鉴权/签名等其它错误保持原样返回,不能误判成专享版");
    }

    @Test
    void nullAndNonMapAreSafe() {
        assertFalse(InfrastructureCloudMetadataService.instanceUnknown(null));
        assertFalse(InfrastructureCloudMetadataService.instanceUnknown("not-a-map"));
    }

    @Test
    void tdmqClientPointsAtCorrectDomainAndVersion() {
        TencentOpenApiClient client = TencentOpenApiClient.tdmq("ak", "sk", "ap-shanghai");
        assertEquals("tdmq.tencentcloudapi.com", client.host());
        assertEquals("tdmq", client.service());
        assertEquals("2020-02-17", client.version(),
                "DescribeRabbitMQQueues 只在 tdmq/2020-02-17 生效");
    }

    @Test
    void emptyServerlessInstanceListFallsBackToVipInstances() throws Exception {
        assertTrue(InfrastructureCloudMetadataService.instancesEmpty(parse(
                "{\"Response\":{\"TotalCount\":0,\"Instances\":[]}}")));
        assertTrue(InfrastructureCloudMetadataService.instancesEmpty(parse(
                "{\"Response\":{\"Error\":{\"Code\":\"FailedOperation\",\"Message\":\"x\"}}}")));
        assertFalse(InfrastructureCloudMetadataService.instancesEmpty(parse(
                "{\"Response\":{\"TotalCount\":1,\"Instances\":[{\"InstanceId\":\"amqp-825jjm79\"}]}}")),
                "有 Serverless 实例时不得再覆盖为 VIP 列表");
        // 2026-11-30 生产：账户只有专享实例 amqp-825jjm79，Serverless 返回 0，
        // 不做实例兜底则 RABBITMQ 来源盘点恒 0。
    }

    @Test
    void instancesBranchWiresTdmqVipFallbackInSource() throws Exception {
        Path source = Paths.get("src/main/java/io/github/dengmeiluan/infra/cloud/"
                + "InfrastructureCloudMetadataService.java");
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        assertTrue(text.contains("instancesEmpty(serverless)"),
                "instances 分支必须先判定 Serverless 实例列表是否为空");
        assertTrue(text.contains("describeTdmqRabbitMqVipInstances("),
                "必须调用 DescribeRabbitMQVipInstances，否则专享版实例永远不会被盘点");
    }

    @Test
    void queuesBranchWiresTdmqFallbackInSource() throws Exception {
        Path source = Paths.get("src/main/java/io/github/dengmeiluan/infra/cloud/"
                + "InfrastructureCloudMetadataService.java");
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        assertTrue(text.contains("instanceUnknown(serverless)"),
                "queues 分支必须先判定 Serverless 是否报实例不存在");
        assertTrue(text.contains("TencentOpenApiClient.tdmq("),
                "必须真的构造 tdmq 客户端,不能只留注释");
        assertTrue(text.contains("describeTdmqRabbitMqQueues("),
                "必须调用 DescribeRabbitMQQueues,否则专享版队列仍为空");
    }
}
package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阿里云 AMQP（RabbitMQ）实例枚举解析门禁（2026-11-28）。
 *
 * <p>背景：{@code InfrastructureAliyunCloudInventoryProvider.SUPPORTED_PRODUCTS} 里长期没有
 * RABBITMQ，AMQP 只能靠「RabbitMQ 连接 host 反推实例 id」进入目录——**账号里存在、
 * 但没有连接指向的实例永远不入库**。用户要求「所有 topic/consumer 等元信息正确入库」，
 * 实例本身也必须能被枚举。
 *
 * <p>样例取自真实响应（docs/audits/CLOUD-CREDENTIAL-PROOF-20261128.md），
 * 锁住 {@code data.instances[]} 这个包装层——它与其它产品的扁平列表不同，
 * 若照抄别的产品解析会静默得到 0 条。
 */
class AliyunAmqpInstanceParsingTest {

    private static final String REAL_SAMPLE = "{\"requestId\":\"01A2209B-6B77-51CA-B7C7-2C048EFFD0A6\","
            + "\"data\":{\"maxResults\":1,\"nextToken\":\"\",\"instances\":[{"
            + "\"instanceId\":\"amqp-cn-zvp2ct6pk004\","
            + "\"instanceName\":\"amqp-cn-zvp2ct6pk004\","
            + "\"instanceType\":\"PROFESSIONAL\","
            + "\"status\":\"SERVING\","
            + "\"orderType\":\"PRE_PAID\","
            + "\"privateEndpoint\":\"amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com\","
            + "\"publicEndpoint\":\"\"}]}}";

    @Test
    void parsesRealAmqpListInstancesShape() throws Exception {
        List<CloudInfrastructureInstance> instances =
                DefaultInfrastructureAliyunCloudInventoryGateway.parseAmqpInstances(REAL_SAMPLE);

        assertEquals(1, instances.size(), "真实响应必须解出 1 个实例");
        CloudInfrastructureInstance i = instances.get(0);
        assertEquals("amqp-cn-zvp2ct6pk004", i.getInstanceId());
        assertEquals("amqp-cn-zvp2ct6pk004", i.getInstanceName());
        assertEquals("SERVING", i.getStatus());
        assertEquals("PROFESSIONAL", i.getSpecification());
        assertEquals("AMQP", i.getAttributes().get("cloudProduct"));
    }

    @Test
    void emptyInstancesArrayYieldsEmptyListNotError() throws Exception {
        String empty = "{\"requestId\":\"x\",\"data\":{\"maxResults\":10,\"instances\":[]}}";
        assertTrue(DefaultInfrastructureAliyunCloudInventoryGateway
                .parseAmqpInstances(empty).isEmpty(), "空数组是合法结果，不是解析失败");
    }

    @Test
    void instancesWithoutIdAreSkipped() throws Exception {
        String partial = "{\"data\":{\"instances\":[{\"instanceName\":\"no-id\"},"
                + "{\"instanceId\":\"amqp-cn-real\",\"instanceName\":\"real\"}]}}";
        List<CloudInfrastructureInstance> instances =
                DefaultInfrastructureAliyunCloudInventoryGateway.parseAmqpInstances(partial);
        assertEquals(1, instances.size(), "缺 instanceId 的条目跳过，不产生空 id 来源");
        assertEquals("amqp-cn-real", instances.get(0).getInstanceId());
    }

    @Test
    void topLevelInstancesShapeAlsoParsed() throws Exception {
        String legacy = "{\"instances\":[{\"instanceId\":\"amqp-cn-legacy\",\"instanceName\":\"legacy\"}]}";
        List<CloudInfrastructureInstance> instances =
                DefaultInfrastructureAliyunCloudInventoryGateway.parseAmqpInstances(legacy);
        assertEquals(1, instances.size(), "顶层 instances 形态作为兜底也要能解");
        assertEquals("amqp-cn-legacy", instances.get(0).getInstanceId());
    }
}

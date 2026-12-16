package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * cloud-detail 参数说明的「声明==能力」门禁（2026-11-28）。
 *
 * <p>MCP 客户端只看 inputSchema 的 description 决定传什么。能力已经支持 RabbitMQ
 * 队列（QUEUE→queues，AMQP/TRABBIT 候选），但说明里如果只写 topic/consumer，
 * 调用方不会知道可以传 queues，也不会去试 AMQP/TRABBIT——等于能力没接出去。
 *
 * <p>本门禁读**真实 registry 产出的 schema**（不是源码字符串），锁住两处：
 * operation 必含 queues/consumers，product 必含 AMQP/TRABBIT。</p>
 */
class McpCloudDetailSchemaParityTest {

    @SuppressWarnings("unchecked")
    private static String propDescription(Map<String, Object> schema, String name) {
        Map<String, Object> props = (Map<String, Object>) schema.get("properties");
        Object prop = props == null ? null : props.get(name);
        if (!(prop instanceof Map)) {
            return "";
        }
        Object desc = ((Map<String, Object>) prop).get("description");
        return desc == null ? "" : String.valueOf(desc);
    }

    @Test
    void operationDescriptionCoversRabbitMqQueues() {
        McpToolDefinition tool = new McpToolRegistry().find("infra_resources");
        String desc = propDescription(tool.getInputSchema(), "operation");
        assertTrue(desc.contains("queues"), "operation 说明必须含 queues：" + desc);
        assertTrue(desc.contains("consumers"), "operation 说明必须含 consumers（TRABBIT）：" + desc);
        assertTrue(desc.contains("QUEUE"), "operation 说明必须点明 QUEUE 的缺省动作：" + desc);
    }

    @Test
    void productDescriptionCoversRabbitMqProducts() {
        McpToolDefinition tool = new McpToolRegistry().find("infra_resources");
        String desc = propDescription(tool.getInputSchema(), "product");
        assertTrue(desc.contains("AMQP"), "product 说明必须含 AMQP：" + desc);
        assertTrue(desc.contains("TRABBIT"), "product 说明必须含 TRABBIT：" + desc);
    }
}

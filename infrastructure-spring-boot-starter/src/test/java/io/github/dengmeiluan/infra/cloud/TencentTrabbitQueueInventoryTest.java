package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDMQ RabbitMQ 队列名单（2026-11-28）。
 *
 * <p>两个判据分开验：①「解析」——腾讯真实响应结构里的 QueueName 能取出来、
 * 空/超长/同名去重；②「不臆造」——云侧未配置凭据时**必须空列表**（不能假装成功），
 * 这是目录不能写幻行的那条底线。</p>
 */
class TencentTrabbitQueueInventoryTest {

    private static TencentTrabbitQueueInventory inventory(boolean configured) {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        if (configured) {
            props.getTencent().getTest().setEnabled(true);
            props.getTencent().getTest().setAccessKeyId("ak");
            props.getTencent().getTest().setAccessKeySecret("sk");
        }
        InfrastructureCloudMetadataService cloud =
                new InfrastructureCloudMetadataService(props, new ObjectMapper());
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("cloud", cloud);
        return new TencentTrabbitQueueInventory(factory.getBeanProvider(
                InfrastructureCloudMetadataService.class));
    }

    @Test
    void extractsQueueNamesFromTencentResponseShape() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("Response", tenantEnvelope());
        List<String> names = inventory(false).extractQueueNames(body);
        assertEquals(java.util.Arrays.asList("order-created", "order-paid"), names);
    }

    private static Map<String, Object> tenantEnvelope() {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("RequestId", "req-1");
        envelope.put("TotalCount", 2);
        Map<String, Object> queue = new LinkedHashMap<String, Object>();
        queue.put("QueueName", "order-created");
        queue.put("Messages", 12);
        Map<String, Object> queue2 = new LinkedHashMap<String, Object>();
        queue2.put("QueueName", "order-paid");
        Map<String, Object> blank = new LinkedHashMap<String, Object>();
        blank.put("QueueName", "   ");
        envelope.put("QueueInfoList", java.util.Arrays.asList(queue, queue2, blank, queue));
        return envelope;
    }

    @Test
    void missingPayloadOrGarbageYieldsEmptyList() {
        assertEquals(0, inventory(false).extractQueueNames(null).size());
        assertEquals(0, inventory(false).extractQueueNames("not-a-map").size());
    }

    @Test
    void unconfiguredDomainNeverFabricatesQueues() {
        assertTrue(inventory(false).listQueues("qa", "ap-shanghai", "amqp-xyz", "/").isEmpty(),
                "云凭据未配置时必须是空列表（目录不能写幻行）");
    }

    @Test
    void blankInstanceOrRegionShortCircuitsBeforeAnyCall() {
        assertTrue(inventory(true).listQueues("qa", "", "amqp-xyz", "/").isEmpty());
        assertTrue(inventory(true).listQueues("qa", "ap-shanghai", "  ", "/").isEmpty());
    }
}

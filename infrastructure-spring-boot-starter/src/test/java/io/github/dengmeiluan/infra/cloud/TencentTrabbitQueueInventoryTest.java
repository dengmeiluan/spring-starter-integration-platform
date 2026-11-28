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

    /**
     * 2026-11-28 生产实证：单实例 400 队列，单页 Limit=200 会把后 200 个**静默丢掉**。
     * 翻页必须真发多页请求（offest 递增），直到不满页为止。
     */
    @Test
    void paginatesUntilShortPage() {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        props.getTencent().getTest().setEnabled(true);
        props.getTencent().getTest().setAccessKeyId("ak");
        props.getTencent().getTest().setAccessKeySecret("sk");
        InfrastructureCloudMetadataService cloud =
                new InfrastructureCloudMetadataService(props, new ObjectMapper()) {
                    @Override
                    public Map<String, Object> query(String provider, String product, String operation,
                                                     Map<String, Object> args) {
                        int offset = Integer.parseInt(String.valueOf(args.get("offset")));
                        int limit = Integer.parseInt(String.valueOf(args.get("limit")));
                        List<Map<String, Object>> list = new java.util.ArrayList<Map<String, Object>>();
                        // 400 队列：0-199 与 200-399 两满页，第三页空
                        for (int i = offset; i < Math.min(offset + limit, 400); i++) {
                            Map<String, Object> q = new LinkedHashMap<String, Object>();
                            q.put("QueueName", "q" + i);
                            list.add(q);
                        }
                        Map<String, Object> inner = new LinkedHashMap<String, Object>();
                        inner.put("QueueInfoList", list);
                        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
                        envelope.put("Response", inner);
                        Map<String, Object> out = new LinkedHashMap<String, Object>();
                        out.put("available", Boolean.TRUE);
                        out.put("result", envelope);
                        return out;
                    }
                };
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("cloud", cloud);
        TencentTrabbitQueueInventory inv = new TencentTrabbitQueueInventory(factory.getBeanProvider(
                InfrastructureCloudMetadataService.class));
        List<String> names = inv.listQueues("prod", "ap-shanghai", "amqp-5xbxzjrj", "/");
        assertEquals(400, names.size(), "两满页必须都取到（单页只能拿 200，会静默截断）");
        assertEquals("q0", names.get(0));
        assertEquals("q399", names.get(names.size() - 1));
    }
}

package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阿里云 AMQP 队列名单（2026-11-28）。
 *
 * <p>解析样本取自**生产实测响应**（`amqp-cn-zvp2ct6pk004` 的 ListQueues 回包结构：
 * {@code result.data.queues[].{name,ownerId,vhostName,autoDeleteState}}）——不是编造的。
 * 另含主机识别正负样本：必须只认 {@code .mq-amqp.……aliyuncs.com}，不能把腾讯 TDMQ 抢过来。</p>
 */
class AliyunAmqpQueueInventoryTest {

    private static AliyunAmqpQueueInventory inventory(boolean configured) {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        if (configured) {
            props.getAliyun().getTest().setEnabled(true);
            props.getAliyun().getTest().setAccessKeyId("ak");
            props.getAliyun().getTest().setAccessKeySecret("sk");
        }
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("cloud", new InfrastructureCloudMetadataService(props, new ObjectMapper()));
        return new AliyunAmqpQueueInventory(factory.getBeanProvider(
                InfrastructureCloudMetadataService.class));
    }

    @Test
    void recognizesOnlyAliyunAmqpHosts() {
        assertEquals("amqp-cn-zvp2ct6pk004", AliyunAmqpQueueInventory.aliyunAmqpInstanceId(
                "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
        assertTrue(inventory(false).supports(
                "amqp-cn-zvp2ct6pk004.mq-amqp.cn-shanghai-867405-a-internal.aliyuncs.com"));
        // 负样本：腾讯 TDMQ / 内网普通 rabbitmq / 空
        assertNull(AliyunAmqpQueueInventory.aliyunAmqpInstanceId(
                "amqp-5xbxzjrj-sh-j23x50ee-02k7bjq1-d.amqp.tencenttdmq.com"));
        assertNull(AliyunAmqpQueueInventory.aliyunAmqpInstanceId("rabbit.example.invalid"));
        assertNull(AliyunAmqpQueueInventory.aliyunAmqpInstanceId(null));
        assertFalse(inventory(false).supports("rabbit.example.invalid"));
    }

    @Test
    void parsesQueuesFromProductionShape() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("queues", java.util.Arrays.asList(queue("area_news_content_queue"),
                queue("bond.abnormal.broker.deal"), queue("   "), queue("area_news_content_queue")));
        data.put("virtualHosts", java.util.Collections.singletonList(vhost("/")));
        body.put("data", data);
        List<String> names = inventory(false).extractQueueNames(body);
        assertEquals(java.util.Arrays.asList("area_news_content_queue", "bond.abnormal.broker.deal"), names,
                "队列名去重去空；vhost 的 name 不得被当队列");
    }

    private static Map<String, Object> queue(String name) {
        Map<String, Object> q = new LinkedHashMap<String, Object>();
        q.put("name", name);
        q.put("ownerId", "amqp-cn-zvp2ct6pk004");
        q.put("vhostName", "/");
        q.put("autoDeleteState", false);
        return q;
    }

    private static Map<String, Object> vhost(String name) {
        Map<String, Object> v = new LinkedHashMap<String, Object>();
        v.put("name", name);
        return v;
    }

    /** 2026-11-29：交换机响应形状（ExchangeVO：name / exchangeType / vHostName）。 */
    @Test
    void parsesExchangesFromProductionShape() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("exchanges", java.util.Arrays.asList(
                exchange("order.exchange"), exchange("dlx.exchange"), exchange("  ")));
        body.put("data", data);
        List<String> names = inventory(false).extractQueueNames(body);
        assertEquals(java.util.Arrays.asList("order.exchange", "dlx.exchange"), names,
                "交换机名去重去空；vHostName 大写 H 也要能识别");
    }

    private static Map<String, Object> exchange(String name) {
        Map<String, Object> e = new LinkedHashMap<String, Object>();
        e.put("name", name);
        e.put("exchangeType", "direct");
        e.put("vHostName", "/");
        return e;
    }

    @Test
    void nullPayloadYieldsEmpty() {
        assertEquals(0, inventory(false).extractQueueNames(null).size());
    }

    @Test
    void unconfiguredDomainNeverFabricatesQueues() {
        assertTrue(inventory(false).listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/").isEmpty(),
                "云凭据未配置时必须是空列表（不能写幻行）");
    }

    /**
     * 2026-11-28 生产实证：实例队列 >200，MaxResults 上限 100 且带 nextToken——
     * 只取首 100 会静默丢后段。翻页必须真发出下一 token 请求。
     */
    @Test
    void paginatesThroughNextToken() {
        InfrastructureCloudApiProperties props = new InfrastructureCloudApiProperties();
        props.getAliyun().getTest().setEnabled(true);
        props.getAliyun().getTest().setAccessKeyId("ak");
        props.getAliyun().getTest().setAccessKeySecret("sk");
        final int[] calls = {0};
        InfrastructureCloudMetadataService cloud =
                new InfrastructureCloudMetadataService(props, new ObjectMapper()) {
                    @Override
                    public Map<String, Object> query(String provider, String product, String operation,
                                                     Map<String, Object> args) {
                        calls[0]++;
                        String token = args.get("nextToken") == null ? null : String.valueOf(args.get("nextToken"));
                        int start = token == null ? 0 : 100;
                        int end = token == null ? 100 : 150;
                        java.util.List<Map<String, Object>> queues = new java.util.ArrayList<Map<String, Object>>();
                        for (int i = start; i < end; i++) {
                            Map<String, Object> q = new LinkedHashMap<String, Object>();
                            q.put("name", "q" + i);
                            q.put("ownerId", "1");
                            q.put("vhostName", "/");
                            queues.add(q);
                        }
                        Map<String, Object> data = new LinkedHashMap<String, Object>();
                        data.put("queues", queues);
                        if (token == null) {
                            data.put("nextToken", "TOKEN-1");
                        }
                        Map<String, Object> inner = new LinkedHashMap<String, Object>();
                        inner.put("data", data);
                        Map<String, Object> out = new LinkedHashMap<String, Object>();
                        out.put("available", Boolean.TRUE);
                        out.put("result", inner);
                        return out;
                    }
                };
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("cloud", cloud);
        AliyunAmqpQueueInventory inv = new AliyunAmqpQueueInventory(factory.getBeanProvider(
                InfrastructureCloudMetadataService.class));
        List<String> names = inv.listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/");
        assertEquals(150, names.size(), "两页（100+50）必须都取到；单页只有 100");
        assertEquals(2, calls[0], "必须真的发了第二页请求");
    }

    @Test
    void extractNextTokenReadsDataEnvelope() {
        AliyunAmqpQueueInventory inv = inventory(false);
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("nextToken", "ABC");
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("data", data);
        assertEquals("ABC", inv.extractNextToken(root));
        // 空/缺失 → null（视为最后一页）
        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("data", new LinkedHashMap<String, Object>());
        assertNull(inv.extractNextToken(empty));
        assertNull(inv.extractNextToken(null));
    }
}

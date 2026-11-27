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

    @Test
    void nullPayloadYieldsEmpty() {
        assertEquals(0, inventory(false).extractQueueNames(null).size());
    }

    @Test
    void unconfiguredDomainNeverFabricatesQueues() {
        assertTrue(inventory(false).listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/").isEmpty(),
                "云凭据未配置时必须是空列表（不能写幻行）");
    }
}

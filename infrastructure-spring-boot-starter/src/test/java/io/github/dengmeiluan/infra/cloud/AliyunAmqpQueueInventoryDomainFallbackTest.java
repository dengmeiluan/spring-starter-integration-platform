package io.github.dengmeiluan.infra.cloud;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 业务环境 → 凭据域「有界回退」（2026-11-28）。
 *
 * <p>生产事实：prod RABBITMQ 源的实例 {@code amqp-cn-zvp2ct6pk004} 只配在 **test 域**；
 * 源环境是 prod → 选中 prod 域 → {@code CLOUD_API_NOT_CONFIGURED} → 队列恒空 → 源 PARTIAL。
 * 修法只在该域未配置且另一域已配置时回退，绝不覆盖双域都配置的情形（那说明两套不同凭据）。
 */
class AliyunAmqpQueueInventoryDomainFallbackTest {

    @SuppressWarnings("unchecked")
    private static AliyunAmqpQueueInventory withCloud(InfrastructureCloudMetadataService cloud) {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("cloud", cloud);
        return new AliyunAmqpQueueInventory(factory.getBeanProvider(InfrastructureCloudMetadataService.class));
    }

    private static Map<String, Object> availability(boolean testConfigured, boolean prodConfigured) {
        Map<String, Object> aliyun = new LinkedHashMap<String, Object>();
        aliyun.put("testConfigured", testConfigured);
        aliyun.put("prodConfigured", prodConfigured);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("aliyun", aliyun);
        return out;
    }

    private static Map<String, Object> queuesResult(String... names) {
        List<Map<String, Object>> queues = new java.util.ArrayList<Map<String, Object>>();
        for (String name : names) {
            Map<String, Object> q = new LinkedHashMap<String, Object>();
            q.put("name", name);
            q.put("ownerId", "amqp-cn-zvp2ct6pk004");
            q.put("vhostName", "/");
            queues.add(q);
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("queues", queues);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("data", data);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.TRUE);
        out.put("result", result);
        return out;
    }

    private static Map<String, Object> notConfigured() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("available", Boolean.FALSE);
        out.put("code", "CLOUD_API_NOT_CONFIGURED");
        return out;
    }

    @Test
    void prodEnvironmentFallsBackToConfiguredTestDomain() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        when(cloud.availability()).thenReturn(availability(true, false));
        when(cloud.query(eq("aliyun"), eq("AMQP"), eq("queues"), any()))
                .thenReturn(notConfigured())          // domain=prod 未配置
                .thenReturn(queuesResult("area_news_content_queue")); // 回退 domain=test 命中

        List<String> names = withCloud(cloud).listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/");

        assertEquals(Collections.singletonList("area_news_content_queue"), names);
        verify(cloud, times(2)).query(eq("aliyun"), eq("AMQP"), eq("queues"), any());
    }

    @Test
    void bothDomainsConfiguredNeverFallsBack() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        when(cloud.availability()).thenReturn(availability(true, true));
        when(cloud.query(eq("aliyun"), eq("AMQP"), eq("queues"), any()))
                .thenReturn(queuesResult("prod_queue"));

        List<String> names = withCloud(cloud).listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/");

        assertEquals(Collections.singletonList("prod_queue"), names);
        // 双域都配置=两套凭据，prod 域失败也不得偷用 test 域
        verify(cloud, times(1)).query(eq("aliyun"), eq("AMQP"), eq("queues"), any());
    }

    @Test
    void configuredButEmptyDoesNotFallBack() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        when(cloud.availability()).thenReturn(availability(true, false));
        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("available", Boolean.TRUE);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("queues", Collections.emptyList());
        result.put("data", data);
        empty.put("result", result);
        when(cloud.query(eq("aliyun"), eq("AMQP"), eq("queues"), any())).thenReturn(empty);

        List<String> names = withCloud(cloud).listQueues("test", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/");

        assertEquals(Collections.emptyList(), names);
        verify(cloud, times(1)).query(eq("aliyun"), eq("AMQP"), eq("queues"), any());
    }

    @Test
    void noConfiguredDomainYieldsEmptyWithoutSecondQuery() {
        InfrastructureCloudMetadataService cloud = mock(InfrastructureCloudMetadataService.class);
        when(cloud.availability()).thenReturn(availability(false, false));
        when(cloud.query(eq("aliyun"), eq("AMQP"), eq("queues"), any())).thenReturn(notConfigured());

        List<String> names = withCloud(cloud).listQueues("prod", "cn-shanghai", "amqp-cn-zvp2ct6pk004", "/");

        assertEquals(Collections.emptyList(), names);
        verify(cloud, times(1)).query(eq("aliyun"), eq("AMQP"), eq("queues"), any());
    }
}

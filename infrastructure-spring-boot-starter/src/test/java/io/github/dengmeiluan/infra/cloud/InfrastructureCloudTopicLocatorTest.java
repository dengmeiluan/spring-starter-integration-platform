package io.github.dengmeiluan.infra.cloud;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureCloudApiProperties;
import org.junit.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 定位器判据自证（2026-11-27）：用假云服务证明
 * ① 逐个实例试 topic-detail，命中即返回并短路（不再扫后续实例）；
 * ② 全未命中时给 scanned 证据而不是假装成功；
 * ③ 命中结果进缓存，第二次零云调用。
 */
public class InfrastructureCloudTopicLocatorTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static ObjectProvider<InfrastructureCloudMetadataService> providerOf(
            InfrastructureCloudMetadataService service) {
        return new ObjectProvider<InfrastructureCloudMetadataService>() {
            @Override
            public InfrastructureCloudMetadataService getObject(Object... args) {
                return service;
            }

            @Override
            public InfrastructureCloudMetadataService getIfAvailable() {
                return service;
            }

            @Override
            public InfrastructureCloudMetadataService getIfUnique() {
                return service;
            }

            @Override
            public InfrastructureCloudMetadataService getObject() {
                return service;
            }
        };
    }

    /** 假云：ALIKAFKA 两个实例，只有 alikafka_b 有目标 topic；调用次数计入 calls。 */
    private static final class FakeCloud extends InfrastructureCloudMetadataService {
        final AtomicInteger calls = new AtomicInteger();
        final String hostedInstance;

        FakeCloud(String hostedInstance) {
            super(new InfrastructureCloudApiProperties(), new ObjectMapper());
            this.hostedInstance = hostedInstance;
        }

        @Override
        public Map<String, Object> query(String provider, String product, String operation,
                                         Map<String, Object> args) {
            calls.incrementAndGet();
            if ("instances".equals(operation)) {
                Map<String, Object> out = map("available", Boolean.TRUE);
                if ("ALIKAFKA".equals(product)) {
                    out.put("result", map("Code", "200", "InstanceList", Arrays.asList(
                            map("InstanceId", "alikafka_a"), map("InstanceId", "alikafka_b"))));
                } else {
                    out.put("result", map("Code", "200", "InstanceList", java.util.Collections.emptyList()));
                }
                return out;
            }
            if ("topic-detail".equals(operation) || "consumer-detail".equals(operation)) {
                String instanceId = String.valueOf(args.get("instanceId"));
                if (instanceId.equals(hostedInstance)) {
                    return map("available", Boolean.TRUE,
                            "result", map("Code", "200", "Body", map("Name", args.get("topic") != null
                                    ? args.get("topic") : args.get("groupId"))));
                }
                return map("available", Boolean.TRUE, "code", "CLOUD_API_FAILED");
            }
            throw new IllegalArgumentException("unsupported " + operation);
        }
    }

    @Test
    public void findsHostingInstanceAndShortCircuits() {
        FakeCloud cloud = new FakeCloud("alikafka_b");
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> hit = locator.locate("quote_sh", "cn-shanghai");
        assertEquals(Boolean.TRUE, hit.get("found"));
        assertEquals("ALIKAFKA", hit.get("product"));
        assertEquals("alikafka_b", hit.get("instanceId"));
        assertTrue("scanned 至少覆盖到命中实例", ((Number) hit.get("scanned")).intValue() >= 2);
        // 实例清单 1 次 + 两个实例各 1 次 topic-detail；命中后不再扫 ROCKETMQ5/ONS
        assertEquals(3, cloud.calls.get());
    }

    @Test
    public void cachePreventsSecondScan() throws Exception {
        FakeCloud cloud = new FakeCloud("alikafka_a");
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        locator.locate("topic-cache", "cn-shanghai");
        int afterFirst = settledCalls(cloud);
        Map<String, Object> second = locator.locate("topic-cache", "cn-shanghai");
        assertEquals(Boolean.TRUE, second.get("found"));
        assertEquals("二次命中必须零云调用", afterFirst, cloud.calls.get());
    }

    /** 并行在飞调用会晚到：等计数稳定再比对，避免把「第一次的尾巴」算进第二次。 */
    private static int settledCalls(FakeCloud cloud) throws InterruptedException {
        int last = -1;
        for (int i = 0; i < 50; i++) {
            int current = cloud.calls.get();
            if (current == last) {
                return current;
            }
            last = current;
            Thread.sleep(20L);
        }
        return last;
    }

    @Test
    public void missReportsScannedInsteadOfFakeSuccess() {
        FakeCloud cloud = new FakeCloud("nobody");
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> miss = locator.locate("missing-topic", "cn-shanghai");
        assertEquals(Boolean.FALSE, miss.get("found"));
        assertEquals("TOPIC_NOT_FOUND", miss.get("code"));
        assertTrue("scanned 必须非零", ((Number) miss.get("scanned")).intValue() > 0);
    }

    @Test
    public void blankTopicIsRejectedWithoutCloudCalls() {
        FakeCloud cloud = new FakeCloud("x");
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> out = locator.locate("  ", "cn-shanghai");
        assertEquals("TOPIC_REQUIRED", out.get("code"));
        assertEquals(0, cloud.calls.get());
    }

    @Test
    public void locatesConsumerGroupByGroupDetail() {
        FakeCloud cloud = new FakeCloud("alikafka_b");
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> hit = locator.locateConsumer("group-quote-consumer", "cn-shanghai");
        assertEquals(Boolean.TRUE, hit.get("found"));
        assertEquals("alikafka_b", hit.get("instanceId"));
        // 消费组命中与 topic 命中缓存互不串用
        Map<String, Object> again = locator.locateConsumer("group-quote-consumer", "cn-shanghai");
        assertEquals(Boolean.TRUE, again.get("found"));
    }

    @Test
    public void cloudInstancePrefixRouting() {
        assertTrue(InfrastructureResourceCloudDetailService.looksLikeCloudInstance("rmq-cn-abc"));
        assertTrue(InfrastructureResourceCloudDetailService.looksLikeCloudInstance("MQ_INST_123"));
        assertTrue(InfrastructureResourceCloudDetailService.looksLikeCloudInstance("alikafka_abc"));
        assertTrue(InfrastructureResourceCloudDetailService.looksLikeCloudInstance("ckafka-abc"));
        assertFalse(InfrastructureResourceCloudDetailService.looksLikeCloudInstance("mse-5ac47200"));
        assertFalse(InfrastructureResourceCloudDetailService.looksLikeCloudInstance(""));
        List<String> ids = InfrastructureCloudTopicLocator.collectInstanceIds(
                map("Body", map("InstanceList", Arrays.asList(map("instanceId", "a"), map("InstanceId", "b")))));
        assertEquals(Arrays.asList("a", "b"), ids);
    }
}

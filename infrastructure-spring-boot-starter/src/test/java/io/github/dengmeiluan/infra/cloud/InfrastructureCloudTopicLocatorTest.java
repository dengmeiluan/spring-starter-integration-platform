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

    @Test
    public void productFamilyNarrowsCandidates() {
        // 2026-11-30：ROCKETMQ 资源不得被同名 Kafka 组「命中」——产品族必须收窄。
        assertEquals(Arrays.asList("ROCKETMQ5", "ONS"),
                InfrastructureCloudTopicLocator.products("aliyun", "ROCKETMQ"));
        assertEquals(Arrays.asList("TROCKET"),
                InfrastructureCloudTopicLocator.products("tencent", "ROCKETMQ"));
        assertEquals(Arrays.asList("ALIKAFKA"),
                InfrastructureCloudTopicLocator.products("aliyun", "KAFKA"));
        assertEquals("无产品族时保持全量",
                InfrastructureCloudTopicLocator.PRODUCTS_BY_PROVIDER.get("aliyun"),
                InfrastructureCloudTopicLocator.products("aliyun", null));
    }

    /** 假云：阿里云 RocketMQ5 两个实例（uat/prd 各一）+ 一个 Kafka 实例；组只在 prd 实例上。 */
    private static final class FakeFamilyCloud extends InfrastructureCloudMetadataService {
        final List<String> attempted = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        final List<String> productsCalled = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());

        FakeFamilyCloud() {
            super(new InfrastructureCloudApiProperties(), new ObjectMapper());
        }

        @Override
        public Map<String, Object> query(String provider, String product, String operation,
                                         Map<String, Object> args) {
            productsCalled.add(product);
            if ("instances".equals(operation)) {
                if ("aliyun".equals(provider) && "ROCKETMQ5".equals(product)) {
                    return map("available", Boolean.TRUE, "result", map("data", map("list", Arrays.asList(
                            map("instanceId", "rmq-cn-uat", "instanceName", "uat-rmq"),
                            map("instanceId", "rmq-cn-prd", "instanceName", "prd-rmq-price")))));
                }
                if ("aliyun".equals(provider) && "ALIKAFKA".equals(product)) {
                    return map("available", Boolean.TRUE, "result", map("InstanceList",
                            Arrays.asList(map("InstanceId", "alikafka_x"))));
                }
                return map("available", Boolean.TRUE, "result", map("data", map("list",
                        java.util.Collections.emptyList())));
            }
            if ("consumer-detail".equals(operation)) {
                String instanceId = String.valueOf(args.get("instanceId"));
                attempted.add(instanceId);
                if ("rmq-cn-prd".equals(instanceId) && "group-quote".equals(args.get("groupId"))) {
                    return map("available", Boolean.TRUE, "result", map("data", map("groupId", args.get("groupId"))));
                }
                return map("available", Boolean.TRUE, "code", "CLOUD_API_FAILED");
            }
            return map("available", Boolean.TRUE, "code", "CLOUD_API_FAILED");
        }
    }

    @Test
    public void environmentScopedByNamespaceAndProductFamily() {
        // 资源位置只有 mse-*（Nacos）时按命名空间推断环境 prd：只试实例名带 prd 的云实例；
        // 且只试 ROCKETMQ 族产品（绝不拿同名 Kafka 组冒充）。
        FakeFamilyCloud cloud = new FakeFamilyCloud();
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> hit = locator.locateConsumer("group-quote", "cn-shanghai", "prod", "ROCKETMQ");
        assertEquals(Boolean.TRUE, hit.get("found"));
        assertEquals("rmq-cn-prd", hit.get("instanceId"));
        assertEquals("ROCKETMQ5", hit.get("product"));
        assertFalse("uat 实例不能被 prod 查询扫到", cloud.attempted.contains("rmq-cn-uat"));
        assertFalse("Kafka 产品不得参与 ROCKETMQ 组定位", cloud.productsCalled.contains("ALIKAFKA"));
    }

    @Test
    public void envTagIsEvidenceEvenWhenInstanceNameHasNoHint() {
        // 生产实测：阿里云 RocketMQ5 实例带 tags[rmq.env=prd]；实例名无线索时标签仍可判定环境。
        assertEquals("prd", InfrastructureCloudTopicLocator.collectEnvTags(
                map("list", Arrays.asList(map("instanceId", "rmq-cn-x",
                        "tags", Arrays.asList(map("key", "rmq.env", "value", "prd")))))).get("rmq-cn-x"));
        assertEquals("uat2-rmq-5-tx", InfrastructureCloudTopicLocator.collectInstanceNames(
                map("list", Arrays.asList(map("instanceId", "rmq-y",
                        "instanceName", "uat2-rmq-5-tx")))).get("rmq-y"));
    }

    @Test
    public void missCarriesEnvironmentAndEvidence() {
        FakeFamilyCloud cloud = new FakeFamilyCloud();
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(providerOf(cloud));
        Map<String, Object> miss = locator.locateConsumer("group-none", "cn-shanghai", "prod", "ROCKETMQ");
        assertEquals(Boolean.FALSE, miss.get("found"));
        assertEquals("prod", miss.get("environment"));
        assertEquals("ROCKETMQ", miss.get("productFamily"));
        assertTrue("未命中必须带实例证据（说明为何没定位到）", miss.get("instanceEvidence") instanceof List);
    }
}

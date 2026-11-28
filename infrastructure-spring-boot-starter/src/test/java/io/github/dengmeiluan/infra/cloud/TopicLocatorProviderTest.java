package io.github.dengmeiluan.infra.cloud;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Topic 反查的厂商覆盖门禁（2026-11-28）。
 *
 * <p>此前反查只跑阿里云产品（ALIKAFKA/ROCKETMQ5/ONS）且把 provider 写死 "aliyun"，
 * 腾讯云承载的 Topic/消费组（TROCKET/CKAFKA）永远定位不到——「腾讯云 MQ 资源打开
 * 抽屉没有实时数据」。本门禁锁三件事：两家产品都在、地域按前缀分流、
 * 不会拿 cn-* 去调腾讯、也不会拿 ap-* 去调阿里。</p>
 */
class TopicLocatorProviderTest {

    private static boolean has(List<String[]> targets, String provider, String region) {
        for (String[] t : targets) {
            if (t[0].equals(provider) && t[1].equals(region)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void bothProvidersHaveProducts() {
        assertTrue(InfrastructureCloudTopicLocator.PRODUCTS_BY_PROVIDER
                .get("aliyun").containsAll(java.util.Arrays.asList("ALIKAFKA", "ROCKETMQ5", "ONS")));
        assertTrue(InfrastructureCloudTopicLocator.PRODUCTS_BY_PROVIDER
                .get("tencent").containsAll(java.util.Arrays.asList("TROCKET", "CKAFKA")),
                "腾讯云 TROCKET/CKAFKA 必须在反查候选里");
    }

    @Test
    void cnRegionGoesToAliyunFirst() {
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(null);
        List<String[]> targets = locator.targets("cn-shanghai");
        assertEquals("aliyun", targets.get(0)[0]);
        assertEquals("cn-shanghai", targets.get(0)[1]);
        assertFalse(has(targets, "tencent", "cn-shanghai"),
                "cn-* 是阿里地域，不得拿去调腾讯");
    }

    @Test
    void apRegionGoesToTencentFirst() {
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(null);
        List<String[]> targets = locator.targets("ap-shanghai");
        assertEquals("tencent", targets.get(0)[0]);
        assertEquals("ap-shanghai", targets.get(0)[1]);
        assertFalse(has(targets, "aliyun", "ap-shanghai"),
                "ap-* 是腾讯地域，不得拿去调阿里");
    }

    @Test
    void defaultTargetsCoverBothProviders() {
        InfrastructureCloudTopicLocator locator = new InfrastructureCloudTopicLocator(null);
        List<String[]> targets = locator.targets(null);
        assertTrue(has(targets, "aliyun", "cn-shanghai"));
        assertTrue(has(targets, "tencent", "ap-shanghai"),
                "没有首选地域时也要覆盖腾讯默认区，否则腾讯资源永远不被反查");
    }
}

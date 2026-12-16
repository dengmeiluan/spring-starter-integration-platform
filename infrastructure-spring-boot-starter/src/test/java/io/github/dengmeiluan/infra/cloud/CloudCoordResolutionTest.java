package io.github.dengmeiluan.infra.cloud;

import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * 云坐标换算门禁（2026-11-28）。
 *
 * <p>RabbitMQ 队列的 location 记的是配置中心实例（mse-*），真实云 MQ 实例在
 * safeAttributes.carrierInstanceId。不换算 → 拿 mse-* 调云 OpenAPI，所有候选失败，
 * 表现是「RabbitMQ 资源打开抽屉没有实时数据」。这条门禁锁两个方向：
 * 承载坐标能补位；真实云坐标永不被覆盖。</p>
 */
class CloudCoordResolutionTest {

    private static InfrastructureResourceLocationVO loc(
            String instanceId, String regionId, Map<String, String> attrs) {
        return new InfrastructureResourceLocationVO(
                "rk", "qa", null, null, null, regionId, instanceId, null,
                null, null, null, null, null, attrs, null);
    }

    private static Map<String, String> carrier(String instance, String region) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("carrierInstanceId", instance);
        if (region != null) {
            m.put("carrierRegionId", region);
        }
        return m;
    }

    @Test
    void environmentConflictFallsBackToInstanceNameEvidence() {
        // 2026-11-30 生产实报：uat2-rmq-5-tx 被来源登记为 prod；uat 用户按登记环境
        // 取不到自己的位置。实例名是第一手环境证据——请求 uat 时应采用它，
        // 而请求 qa 时不得采用（实例名判定 uat）。
        InfrastructureResourceLocationVO vo = new InfrastructureResourceLocationVO(
                "rk", "prod", io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.TENCENT, null,
                null, "ap-shanghai", "rmq-4zpzjzpoe", "uat2-rmq-5-tx", null, null, null,
                null, null, null, null);
        java.util.List<InfrastructureResourceLocationVO> single = java.util.Arrays.asList(vo);
        InfrastructureResourceLocationVO picked =
                InfrastructureResourceCloudDetailService.pickLocation(single, "uat");
        org.junit.Assert.assertNotNull("请求 uat 时必须按实例名采用 uat2-* 位置", picked);
        org.junit.Assert.assertNull("请求 qa 时不得采用 uat2-* 位置",
                InfrastructureResourceCloudDetailService.pickLocation(single, "qa"));
        org.junit.Assert.assertNull("请求 prod 时不得采用 uat2-* 位置（登记环境冲突，实例名优先）",
                InfrastructureResourceCloudDetailService.pickLocation(single, "prod"));
    }

    @Test
    void configCenterInstanceFallsBackToCarrier() {
        InfrastructureResourceLocationVO vo = loc("mse-5ac47200", "cn-hangzhou",
                carrier("amqp-cn-zvp2ct6pk004", "cn-shanghai"));
        assertArrayEquals(new String[]{"amqp-cn-zvp2ct6pk004", "cn-shanghai"},
                InfrastructureResourceCloudDetailService.resolveCloudCoords(vo),
                "RabbitMQ 队列必须换算出真实 AMQP 实例与区域");
    }

    @Test
    void realCloudInstanceIsNeverOverridden() {
        InfrastructureResourceLocationVO vo = loc("rmq-cn-1wy4lxloi03", "cn-shanghai",
                carrier("amqp-other", "cn-beijing"));
        assertArrayEquals(new String[]{"rmq-cn-1wy4lxloi03", "cn-shanghai"},
                InfrastructureResourceCloudDetailService.resolveCloudCoords(vo),
                "真实云实例坐标优先，承载坐标不得覆盖");
    }

    @Test
    void missingCarrierKeepsOriginalCoords() {
        InfrastructureResourceLocationVO vo = loc("mse-5ac47200", "cn-hangzhou", null);
        assertArrayEquals(new String[]{"mse-5ac47200", "cn-hangzhou"},
                InfrastructureResourceCloudDetailService.resolveCloudCoords(vo));
    }

    @Test
    void carrierWithoutRegionKeepsOriginalRegion() {
        InfrastructureResourceLocationVO vo = loc("mse-5ac47200", "cn-hangzhou",
                carrier("ckafka-na537mrv", null));
        assertArrayEquals(new String[]{"ckafka-na537mrv", "cn-hangzhou"},
                InfrastructureResourceCloudDetailService.resolveCloudCoords(vo),
                "承载实例有、承载区域没有时，保留原区域而不是留空");
    }

    @Test
    void nonCloudCarrierIsIgnored() {
        InfrastructureResourceLocationVO vo = loc("mse-5ac47200", "cn-hangzhou",
                carrier("mse-other", "cn-shanghai"));
        assertArrayEquals(new String[]{"mse-5ac47200", "cn-hangzhou"},
                InfrastructureResourceCloudDetailService.resolveCloudCoords(vo),
                "承载值本身不是云实例时不采用——避免把另一个配置中心当成 MQ");
    }
}

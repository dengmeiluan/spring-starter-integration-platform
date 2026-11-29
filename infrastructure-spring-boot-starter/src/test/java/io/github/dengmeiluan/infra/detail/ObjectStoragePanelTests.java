package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OSS 桶面板门禁（2026-11-29）。
 *
 * <p>产线验收发现：OSS 只有资源行、抽屉面板 `kind=null / sections=0`（注册表里没有 provider）。
 * 本条锁三件事：面板确实产出 kind/sections；桶名与端点来自已入库安全属性；
 * 对象级清册如实说明「需云 OpenAPI、当前未接入」而不是编造数值。
 */
class ObjectStoragePanelTests {

    private static InfrastructureSource source(String endpointUrl) {
        Map<String, String> safe = new LinkedHashMap<>();
        if (endpointUrl != null) {
            safe.put("endpointUrl", endpointUrl);
        }
        return InfrastructureSource.builder()
                .sourceKey(repeat('a', 64))
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.OSS)
                .registrationAlias("tencent-qa")
                .instanceId("mse-5ac47200")
                .instanceName("dmdata-shanghai")
                .namespaceId("qa")
                .namespaceName("qa")
                .group("public")
                .dataId("oss_conn.properties")
                .safeAttributes(safe)
                .build();
    }

    private static InfrastructureVerificationTarget target(String bucket) {
        return InfrastructureVerificationTarget.builder()
                .productType(InfrastructureProductType.OSS)
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(bucket)
                .build();
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    @Test
    void bucketPanelIsProducedInsteadOfEmpty() {
        InfrastructureResourcePanelVO panel = new InfrastructureObjectStorageDetailPanelProvider()
                .buildPanels(source("https://dmdata-shanghai-1319159479.cos.ap-shanghai.myqcloud.com"),
                        target("dmdata-shanghai"));

        assertEquals("OSS_BUCKET", panel.getPanelKind(), "抽屉必须有明确 panelKind，不能是 null");
        assertFalse(panel.getSections().isEmpty(), "面板不能是空 sections（产线实测 0 段）");
        String flat = String.valueOf(panel.getSections());
        assertTrue(flat.contains("dmdata-shanghai"), "必须回显桶名");
        assertTrue(flat.contains("cos.ap-shanghai.myqcloud.com"), "必须回显已入库端点");
    }

    @Test
    void objectLevelInventoryIsHonestlyStatedAsNotWired() {
        InfrastructureResourcePanelVO panel = new InfrastructureObjectStorageDetailPanelProvider()
                .buildPanels(source(null), target("uat-sftpgo"));
        String flat = String.valueOf(panel.getSections());
        assertTrue(flat.contains("未接入"), "对象级清册未接入必须如实说明，不编造对象数");
        // 端点缺失时不给假值
        assertFalse(flat.contains("端点地址"), "无 endpointUrl 时不得出现空端点行");
    }

    @Test
    void nonInstanceTargetsAreUnsupported() {
        assertThrows(UnsupportedOperationException.class,
                () -> new InfrastructureObjectStorageDetailPanelProvider().buildPanels(
                        source(null), InfrastructureVerificationTarget.builder()
                                .productType(InfrastructureProductType.OSS)
                                .resourceType(InfrastructureResourceType.COLLECTION)
                                .resourceName("x").build()));
    }

    @Test
    void declaresOnlyInstanceForOss() {
        InfrastructureObjectStorageDetailPanelProvider provider =
                new InfrastructureObjectStorageDetailPanelProvider();
        assertEquals(Collections.singleton(InfrastructureProductType.OSS),
                provider.productTypes());
        assertEquals(Collections.singleton(InfrastructureResourceType.INSTANCE),
                provider.supportedResourceTypes(InfrastructureProductType.OSS));
        assertTrue(provider.supportedResourceTypes(InfrastructureProductType.MYSQL).isEmpty(),
                "非 OSS 产品不得声明支持");
    }
}
package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-30 回归：腾讯云注册的 region（ap-*）必须进入扫描作用域。
 * 事故：调度只取 aliyun-regions（cn-shanghai），发现 provider 的 region 过滤
 * 把 ap-shanghai 注册整批剔除 → [TENCENT-DISCOVERY] discoveredSources=0。
 */
class InfrastructureScanSchedulerRegionScopeTest {

    @SuppressWarnings("unchecked")
    private static Set<String> configuredRegions(InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            Method method = InfrastructureResourceScanScheduler.class
                    .getDeclaredMethod("configuredRegions", InfrastructureModuleProperties.ResourceCatalog.class);
            method.setAccessible(true);
            return (Set<String>) method.invoke(null, catalog);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void tencentRegistrationRegionsJoinAliyunRegionsInScanScope() {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setAliyunRegions(Arrays.asList("cn-shanghai"));

        AliyunCatalogSourceRegistration tencent =
                new AliyunCatalogSourceRegistration();
        tencent.setEnabled(true);
        tencent.setRegionId("ap-shanghai");
        LinkedHashMap<String, AliyunCatalogSourceRegistration> sources =
                new LinkedHashMap<>();
        sources.put("tencent-prod-rocketmq", tencent);
        catalog.setTencentSources(sources);

        Set<String> regions = configuredRegions(catalog);

        assertTrue(regions.contains("cn-shanghai"), "阿里云 region 必须保留");
        assertTrue(regions.contains("ap-shanghai"), "腾讯云 region 必须进入扫描作用域");
    }

    @Test
    void disabledTencentRegistrationDoesNotWidenScanScope() {
        InfrastructureModuleProperties.ResourceCatalog catalog =
                new InfrastructureModuleProperties.ResourceCatalog();
        catalog.setAliyunRegions(Collections.singletonList("cn-shanghai"));

        AliyunCatalogSourceRegistration disabled =
                new AliyunCatalogSourceRegistration();
        disabled.setEnabled(false);
        disabled.setRegionId("ap-guangzhou");
        catalog.setTencentSources(Collections.singletonMap("tencent-disabled", disabled));

        Set<String> regions = configuredRegions(catalog);

        assertEquals(Collections.singleton("cn-shanghai"), regions);
        assertFalse(regions.contains("ap-guangzhou"));
    }
}

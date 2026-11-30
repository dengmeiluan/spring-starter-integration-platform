package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 复现 2：生产 /options 在 hasBoth（含 CONFIG）时走 refreshSources(refreshAllowed)，
 * 而通配 TENCENT location 的 allowedResourceTypes 可能是空集——这里验证
 * 「用生产同形的十个 location 调 refreshSources 会不会抛」。
 */
class RefreshSourcesWildcardReproTest {

    @Test
    void refreshSourcesToleratesWildcardLocations() throws Exception {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.ResourceCatalog catalog =
                properties.getResourceCatalog();
        catalog.setEnabled(true);
        catalog.setProductionObservationEnabled(true);
        catalog.setProductionObservationProducts(Arrays.asList("ROCKETMQ", "KAFKA", "RABBITMQ"));
        catalog.setAliyunRegions(Collections.singletonList("cn-shanghai"));

        LinkedHashMap<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
        for (String product : Arrays.asList("ROCKETMQ", "KAFKA", "RABBITMQ")) {
            AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
            registration.setEnabled(true);
            registration.setEnvironment("prod");
            registration.setRegionId("ap-shanghai");
            registration.setProductType(InfrastructureProductType.valueOf(product));
            registration.setInstanceIds(Collections.emptySet());
            sources.put("tencent-prod-" + product.toLowerCase(), registration);
        }
        catalog.setTencentSources(sources);

        InfrastructureResourcePolicy policy = new InfrastructureResourcePolicy(
                properties, new io.github.dengmeiluan.infra.config
                        .InfrastructureSelfHostedRocketMqProperties(),
                org.mockito.Mockito.mock(io.github.dengmeiluan.infra.provider
                        .InfrastructureSelfHostedRocketMqCredentialGuard.class));

        // REFRESH 要求 CONFIG 权限
        List<InfrastructureAllowedLocation> refreshAllowed = policy.allowedCatalogScope(
                new InfrastructureAccessScope(true, true),
                InfrastructureCatalogAction.REFRESH,
                EnumSet.allOf(InfrastructureResourceType.class));

        Method m = Class.forName(
                        "io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl")
                .getDeclaredMethod("refreshSources", List.class);
        m.setAccessible(true);
        Object result = m.invoke(null, refreshAllowed);
        assertTrue(result instanceof List, "refreshSources 必须可算出刷新来源，不能抛异常");
    }
}

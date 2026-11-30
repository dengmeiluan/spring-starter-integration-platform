package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 复现：生产 /resource-locator/options 恒 400 INVALID_REQUEST。
 *
 * <p>生产 tencent-sources 三个注册都是 {@code instance-ids: []}（通配），
 * 由 addTencentLocations 造出的 location 没有 allowedResourceTypes；
 * refreshSources() 对空集合直接 internalError。这里只证「通配 location
 * 能否通过 options 的校验链」。</p>
 */
class TencentWildcardOptionsReproTest {

    @Test
    void wildcardTencentLocationIsInertNotFatal() {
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
        List<InfrastructureAllowedLocation> allowed = policy.allowedCatalogScope(
                new InfrastructureAccessScope(true, false),
                InfrastructureCatalogAction.OPTIONS,
                java.util.EnumSet.allOf(InfrastructureResourceType.class));
        // 只需要能算出 scope（不抛），内容由上层 facets 决定。
        assertEquals(3, allowed.size());
    }
}

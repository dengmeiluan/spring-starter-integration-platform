package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 云盘点：RABBITMQ 实例 → 来源的映射门禁（2026-11-28，线上实测）。
 *
 * <p>线上 ALIYUN-DISCOVERY 显示 `RABBITMQ discoveredSources=0`，而同一轮的
 * ALIYUN-INVENTORY 显示 `AMQP instances parsed=1`——实例有、来源没有。根因是
 * {@code source()} 的 switch 里没有 RABBITMQ 分支，落到 default 抛 SOURCE_DISABLED，
 * 被记为 itemFailure 后静默成空结果。</p>
 *
 * <p>本门禁用假 gateway 走真实 discoverSources，断言「1 个 AMQP 实例 → 1 条来源」。</p>
 */
class AliyunRabbitMqSourceMappingTest {

    @Test
    void oneAmqpInstanceBecomesOneSource() throws Exception {
        AliyunCloudInventoryGateway gateway = mock(AliyunCloudInventoryGateway.class);
        when(gateway.listInstances(eq("prod"), eq("cn-shanghai"),
                eq(InfrastructureProductType.RABBITMQ)))
                .thenReturn(Collections.singletonList(
                        new CloudInfrastructureInstance("amqp-cn-zvp2ct6pk004",
                                "amqp-prod", "SERVING", "", "PROFESSIONAL",
                                // 与真实 gateway 输出同形：AMQP 会带 cloudProduct 标注
                                Collections.singletonMap("cloudProduct", "AMQP"))));

        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        catalog.setEnabled(true);
        catalog.setAliyunRegions(Collections.singletonList("cn-shanghai"));
        catalog.setProductionObservationEnabled(true);
        catalog.setProductionObservationProducts(Arrays.asList("RABBITMQ", "ROCKETMQ", "KAFKA"));
        Map<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("cn-shanghai");
        registration.setProductType(InfrastructureProductType.RABBITMQ);
        sources.put("aliyun-prod-rabbitmq", registration);
        catalog.setAliyunSources(sources);

        InfrastructureAliyunCloudInventoryProvider provider =
                new InfrastructureAliyunCloudInventoryProvider(gateway, properties,
                        Clock.fixed(Instant.parse("2026-11-28T09:00:00Z"), ZoneOffset.UTC),
                        mock(InfrastructureConnectionResolver.class));

        InfrastructureScanScope scope = InfrastructureScanScope.builder()
                .environment("prod")
                .providerTypes(EnumSet.noneOf(InfrastructureProviderType.class))
                .productTypes(EnumSet.of(InfrastructureProductType.RABBITMQ))
                .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.<String>emptySet())
                .registrationAliases(Collections.<String>emptySet())
                .build();

        InfrastructureSourceDiscovery discovery = provider.discoverSources(scope);

        List<?> found = discovery.getSources();
        assertEquals(1, found.size(), "1 个 AMQP 实例必须产出 1 条云来源；实际 status="
                + discovery.getStatus() + " errorCode=" + discovery.getErrorCode());
        assertEquals(InfrastructureProductType.RABBITMQ,
                ((io.github.dengmeiluan.infra.catalog.InfrastructureSource) found.get(0)).getProductType());
    }
}

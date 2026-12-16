package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OSS 连接必须被扫描发现（2026-11-29 生产事故门禁）。
 *
 * <p>症状：OSS 六条连接资源恒 null、`/sources` 无 OSS 源、`/options.productTypes` 只有 10 项。
 * 定位过程连续踩到四处**独立的**产品白名单（`NACOS_CONNECTION_PRODUCTS`、
 * `policy.supports`、`locator.supportedResourceTypes`、`locatorCategoryOf`），
 * 每补一处都要重发一次版。本测试把判据固定在端到端一层：数据面实例 + OSS 连接
 * locator → 必须产出 OSS 来源，任一处白名单再漏即红。</p>
 */
class NacosOssDiscoveryTest {

    @Test
    void objectStorageConnectionIsDiscoveredFromDataPlaneInstance() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        properties.setGroups(Collections.singletonList("public"));

        InfrastructureModuleProperties.NacosDataPlaneInstance dataPlane =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        dataPlane.setEnabled(true);
        dataPlane.setEnvironment("qa");
        dataPlane.setProviderType("TENCENT_MSE");
        dataPlane.setRegionId("cn-shanghai");
        dataPlane.setInstanceId("mse-5ac47200");
        dataPlane.setInstanceName("qa2-config-nacos");
        dataPlane.setNamespaceIds(Collections.singletonList("qa"));
        // policy 的 instanceId 是从 serverAddress 正则抽取的（mse-<id>-nacos-ans...），
        // 不设会让 registeredLocations() 整体为空（连既有产品都不出）。
        dataPlane.setServerAddress("mse-5ac47200-nacos-ans.mse.aliyuncs.com:8848");
        properties.setNacosDataPlaneInstances(Collections.singletonMap("tencent-qa", dataPlane));

        // 连接目录侧 locator（字段取自生产实测，不含凭据）
        SourceLocator ossLocator = new SourceLocator(
                "infra-oss", "src-oss", "cn-shanghai", "mse-5ac47200", "qa2-config-nacos",
                "qa", "qa", "public", "oss_onshore_conn.properties", "properties",
                "OBJECT_STORAGE", "OSS");
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Collections.singletonList(ossLocator));

        InfrastructureResourcePolicy policy = new InfrastructureResourcePolicy(properties,
                new io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties(),
                null);
        InfrastructureNacosConnectionProvider provider = new InfrastructureNacosConnectionProvider(
                resolver, properties, policy,
                Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneOffset.UTC));

        InfrastructureScanScope scope = InfrastructureScanScope.builder()
                .environment("qa")
                .providerTypes(EnumSet.noneOf(InfrastructureProviderType.class))
                .productTypes(EnumSet.of(InfrastructureProductType.OSS))
                .requestedResourceTypes(EnumSet.of(InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.<String>emptySet())
                .registrationAliases(Collections.<String>emptySet())
                .build();

        // 诊断：允许位置里到底有没有 OSS
        java.util.List<InfrastructureAllowedLocation> registered = policy.registeredLocations();
        java.util.List<String> registeredAll = registered.stream()
                .map(InfrastructureAllowedLocation::getProductType).distinct()
                .map(String::valueOf).collect(java.util.stream.Collectors.toList());
        java.util.List<String> ossLocations = registered.stream()
                .filter(l -> l.getProductType() == InfrastructureProductType.OSS)
                .map(l -> l.getEnvironment() + "/" + l.getRegionId() + "/" + l.getInstanceId()
                        + "/" + l.getNamespaceId() + "/" + l.getNamespaceName() + "/" + l.getGroup())
                .collect(java.util.stream.Collectors.toList());

        InfrastructureSourceDiscovery discovery = provider.discoverSources(scope);

        List<?> found = discovery.getSources();
        assertEquals(1, found.size(), "OSS 连接必须被发现（status=" + discovery.getStatus()
                + " errorCode=" + discovery.getErrorCode()
                + " registeredAll=" + registeredAll + " ossLocs=" + ossLocations
                + "）——四处白名单任一处漏 OSS 都会在这里红");
        assertEquals(InfrastructureProductType.OSS,
                ((InfrastructureSource) found.get(0)).getProductType());
        assertTrue(java.util.Arrays.asList(InfrastructureProductType.values())
                .contains(InfrastructureProductType.OSS));
    }
}
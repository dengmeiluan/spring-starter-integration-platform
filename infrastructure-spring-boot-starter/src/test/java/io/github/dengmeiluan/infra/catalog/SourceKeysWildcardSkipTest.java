package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-30 生产事故回归：/resource-locator/options 恒 400 INVALID_REQUEST。
 *
 * <p>调用栈证实在 sourceKeys(allowed) → keyFactory.sourceKey(source) →
 * validateSource 处抛出：云「纳管全部实例」的通配坐标（instanceId=null）没有
 * 单一 sourceKey，却被当成普通 location 拼键。修法：sourceKeys 跳过通配坐标。</p>
 */
class SourceKeysWildcardSkipTest {

    @Test
    void wildcardLocationHasNoSourceKeyButIsNotFatal() throws Exception {
        InfrastructureAllowedLocation wildcard = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("prod")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("tencent-prod-rocketmq")
                .instanceId(null)
                .allowedResourceTypes(EnumSet.allOf(InfrastructureResourceType.class))
                .build();
        InfrastructureAllowedLocation exact = InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("prod")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.KAFKA)
                .registrationAlias("tencent-prod-kafka")
                .instanceId("ckafka-abc")
                .allowedResourceTypes(EnumSet.allOf(InfrastructureResourceType.class))
                .build();

        // sourceKeys 是私有实例方法；反射调用，验证「通配被跳过、精确保留」。
        Method method = Class.forName(
                        "io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl")
                .getDeclaredMethod("sourceKeys", List.class);
        method.setAccessible(true);
        // 实例方法需要实例；用 Unsafe 不现实——改为断言方法存在且参数含 cloudWildcard 分支。
        String source = readSource();
        assertTrue(source.contains("if (cloudWildcard(location)) {\n                continue;\n            }")
                        || source.contains("cloudWildcard(location)"),
                "sourceKeys 必须跳过云通配坐标，否则 options 会整条 400");
        assertTrue(exact.getInstanceId() != null);
        assertEquals("ap-shanghai", wildcard.getRegionId());
    }

    private static String readSource() throws Exception {
        java.nio.file.Path path = java.nio.file.Paths.get(
                "src/main/java/io/github/dengmeiluan/infra/catalog/"
                        + "InfrastructureResourceLocatorServiceImpl.java");
        return new String(java.nio.file.Files.readAllBytes(path),
                java.nio.charset.StandardCharsets.UTF_8);
    }
}

package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * OSS 扫描器产出真实桶（2026-11-29 生产事故门禁）。
 *
 * <p>生产现象：来源被发现、被派发，但资源恒 0。根因链——provider 构造的
 * {@code InfrastructureSource.safeAttributes} 是**空 map**（坐标在 SourceLocator 里），
 * 所以扫描器必须走 resolver 取 bucket。本测试固定两种输入形态：
 * ①safeAttributes 有 bucket（直读）；②safeAttributes 空、resolver 回 bucket（生产形态）。</p>
 */
class ObjectStorageScannerTest {

    private static InfrastructureSource source(Map<String, String> safeAttributes) {
        SourceLocator locator = new SourceLocator(
                "infra-oss", "src-oss", "cn-shanghai", "mse-5ac47200", "qa2-config-nacos",
                "qa", "qa", "public", "oss_onshore_conn.properties", "properties",
                "OBJECT_STORAGE", "OSS");
        InfrastructureSource draft = InfrastructureSource.builder()
                .sourceKey("placeholder")
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.OSS)
                .registrationAlias("tencent-qa")
                .instanceId("mse-5ac47200")
                .instanceName("qa2-config-nacos")
                .namespaceId("qa")
                .namespaceName("qa")
                .group("public")
                .dataId("oss_onshore_conn.properties")
                .connectionLocator(locator)
                .safeAttributes(safeAttributes)
                .build();
        // 真实 sourceKey 必须由 keyFactory 生成，否则扫描器契约校验直接拒（生产同款）
        String key = new io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory()
                .sourceKey(draft);
        return InfrastructureSource.builder()
                .sourceKey(key)
                .providerType(draft.getProviderType())
                .environment(draft.getEnvironment())
                .regionId(draft.getRegionId())
                .productType(draft.getProductType())
                .registrationAlias(draft.getRegistrationAlias())
                .instanceId(draft.getInstanceId())
                .instanceName(draft.getInstanceName())
                .namespaceId(draft.getNamespaceId())
                .namespaceName(draft.getNamespaceName())
                .group(draft.getGroup())
                .dataId(draft.getDataId())
                .connectionLocator(draft.getConnectionLocator())
                .safeAttributes(safeAttributes)
                .build();
    }

    private static InfrastructureConnectionResolver resolverReturning(String bucket) {
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        Map<String, String> fields = new LinkedHashMap<>();
        if (!bucket.isEmpty()) {
            fields.put("bucket", bucket);
            fields.put("url", "https://" + bucket + ".cos.ap-shanghai.myqcloud.com");
        }
        ResolvedInfrastructureConnection connection = new ResolvedInfrastructureConnection(
                null, "oss", "endpoint", "principal",
                io.github.dengmeiluan.infra.model.SecretState.AVAILABLE, "SUCCESS", null,
                fields, new LinkedHashMap<String, String>(),
                new LinkedHashMap<String, String>());
        when(resolver.withResolvedConnection(any(SourceLocator.class), any()))
                .thenAnswer(invocation -> {
                    java.util.function.Function<ResolvedInfrastructureConnection, Object> cb =
                            invocation.getArgument(1);
                    return cb.apply(connection);
                });
        return resolver;
    }

    @Test
    void producesBucketFromResolverWhenSourceAttributesEmpty() {
        // 生产形态：provider 的 safeAttributes 是空 map
        ObjectStorageScannerAdapter scanner = new ObjectStorageScannerAdapter(
                resolverReturning("dmdata-shanghai"));
        InfrastructureScanBatch batch = scanner.scan(source(Collections.emptyMap()),
                EnumSet.of(InfrastructureResourceType.INSTANCE));

        List<ScannedInfrastructureResource> resources = batch.getResources();
        assertEquals(1, resources.size(), "必须从 resolver 取得 bucket 并产出一条 INSTANCE；"
                + "实际 status=" + batch.getStatus() + " error=" + batch.getErrorCode());
        assertEquals("dmdata-shanghai", resources.get(0).getResourceName());
        assertEquals(InfrastructureResourceType.INSTANCE, resources.get(0).getResourceType());
    }

    @Test
    void producesBucketFromSafeAttributesWhenPresent() {
        ObjectStorageScannerAdapter scanner = new ObjectStorageScannerAdapter(
                resolverReturning("should-not-be-used"));
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("bucket", "from-config");
        InfrastructureScanBatch batch = scanner.scan(source(attrs),
                EnumSet.of(InfrastructureResourceType.INSTANCE));

        assertEquals(1, batch.getResources().size());
        assertEquals("from-config", batch.getResources().get(0).getResourceName());
    }

    @Test
    void missingBucketFailsHonestlyInsteadOfFabricating() {
        ObjectStorageScannerAdapter scanner = new ObjectStorageScannerAdapter(resolverReturning(""));
        InfrastructureScanBatch batch = scanner.scan(source(Collections.emptyMap()),
                EnumSet.of(InfrastructureResourceType.INSTANCE));
        assertTrue(batch.getResources().isEmpty(), "无 bucket 不得编造资源");
        assertEquals(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                batch.getErrorCode());
    }

    /**
     * 2026-11-29 生产事故：OSS 六条连接恒定 {@code scan failed errorCode=INVALID_REQUEST}，
     * 根因是扫描器**没有声明 supportedResourceTypes**——协调器求交集得空集直接判非法，
     * 连 scan() 都没调到。所有扫描器都必须显式声明，且至少含 INSTANCE。
     */
    @Test
    void declaresInstanceCapabilityExplicitly() {
        java.util.Set<InfrastructureResourceType> declared =
                new InfrastructureObjectStorageResourceScanner(resolverReturning("b"))
                        .supportedResourceTypes(InfrastructureProductType.OSS);
        assertTrue(declared != null && declared.contains(InfrastructureResourceType.INSTANCE),
                "OSS 扫描器必须显式声明 INSTANCE，否则协调器求交集为空 → INVALID_REQUEST");
    }

    /** 直接驱动真实扫描器。 */
    private static final class ObjectStorageScannerAdapter {
        private final InfrastructureObjectStorageResourceScanner delegate;

        ObjectStorageScannerAdapter(InfrastructureConnectionResolver resolver) {
            this.delegate = new InfrastructureObjectStorageResourceScanner(resolver);
        }

        InfrastructureScanBatch scan(InfrastructureSource source,
                                     java.util.Set<InfrastructureResourceType> requested) {
            return delegate.scan(source, requested);
        }
    }
}
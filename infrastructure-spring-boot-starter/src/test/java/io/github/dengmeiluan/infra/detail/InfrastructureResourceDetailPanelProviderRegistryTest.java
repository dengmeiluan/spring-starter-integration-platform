package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 面板注册表：产品去重 fail-fast / supports 静态判定 / require 域码翻译。 */
class InfrastructureResourceDetailPanelProviderRegistryTest {

    private static ResourceDetailPanelProvider provider(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        return new ResourceDetailPanelProvider() {
            @Override
            public Set<InfrastructureProductType> productTypes() {
                return Collections.singleton(productType);
            }

            @Override
            public Set<InfrastructureResourceType> supportedResourceTypes(
                    InfrastructureProductType type) {
                return Collections.singleton(resourceType);
            }

            @Override
            public InfrastructureResourcePanelVO buildPanels(
                    InfrastructureSource source,
                    InfrastructureVerificationTarget target) {
                throw new UnsupportedOperationException();
            }
        };
    }

    @Test
    void supportsOnlyRegisteredProductAndType() {
        InfrastructureResourceDetailPanelProviderRegistry registry = new InfrastructureResourceDetailPanelProviderRegistry(
                Collections.singletonList(provider(
                        InfrastructureProductType.REDIS,
                        InfrastructureResourceType.INSTANCE)));
        assertTrue(registry.supports(
                InfrastructureProductType.REDIS, InfrastructureResourceType.INSTANCE));
        // 未注册资源类型：fail-closed 不支持
        assertFalse(registry.supports(
                InfrastructureProductType.REDIS, InfrastructureResourceType.TABLE));
        // 未注册产品：不支持
        assertFalse(registry.supports(
                InfrastructureProductType.MILVUS, InfrastructureResourceType.COLLECTION));
        // null 入参：不支持（不抛）
        assertFalse(registry.supports(null, null));
    }

    @Test
    void requireUnknownProductTranslatesToUnsupported() {
        InfrastructureResourceDetailPanelProviderRegistry registry = new InfrastructureResourceDetailPanelProviderRegistry(
                Collections.emptyList());
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> registry.require(InfrastructureProductType.MILVUS));
        assertEquals(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE,
                exception.getErrorCode());
    }

    @Test
    void duplicateProductFailsFast() {
        ResourceDetailPanelProvider first = provider(
                InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX);
        ResourceDetailPanelProvider second = provider(
                InfrastructureProductType.ELASTICSEARCH, InfrastructureResourceType.INDEX);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureResourceDetailPanelProviderRegistry(Arrays.asList(first, second)));
    }

    @Test
    void nullProductSetFailsFast() {
        ResourceDetailPanelProvider broken = new ResourceDetailPanelProvider() {
            @Override
            public Set<InfrastructureProductType> productTypes() {
                return null;
            }

            @Override
            public Set<InfrastructureResourceType> supportedResourceTypes(
                    InfrastructureProductType productType) {
                return Collections.emptySet();
            }

            @Override
            public InfrastructureResourcePanelVO buildPanels(
                    InfrastructureSource source,
                    InfrastructureVerificationTarget target) {
                throw new UnsupportedOperationException();
            }
        };
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureResourceDetailPanelProviderRegistry(
                        Collections.singletonList(broken)));
    }
}

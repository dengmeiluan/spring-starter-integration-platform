package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 面板 provider 注册表：productType → provider 一对一，重复注册 fail-fast（同 scanner 注册表纪律）。 */
@Component
public class InfrastructureResourceDetailPanelProviderRegistry {
    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureResourceDetailPanelProviderRegistry.class);

    private final Map<InfrastructureProductType, ResourceDetailPanelProvider> providers;
    private final Map<InfrastructureProductType, Set<InfrastructureResourceType>> supported;

    public InfrastructureResourceDetailPanelProviderRegistry(
            List<ResourceDetailPanelProvider> providerList) {
        Map<InfrastructureProductType, ResourceDetailPanelProvider> registrations =
                new EnumMap<>(InfrastructureProductType.class);
        Map<InfrastructureProductType, Set<InfrastructureResourceType>> types =
                new EnumMap<>(InfrastructureProductType.class);
        if (providerList != null) {
            for (ResourceDetailPanelProvider provider : providerList) {
                register(registrations, types, provider);
            }
        }
        this.providers = Collections.unmodifiableMap(registrations);
        this.supported = Collections.unmodifiableMap(types);
        log.debug("[PANEL-REGISTRY] registered={}", registrations.keySet());
    }

    /** 是否有 provider 支持该产品+资源类型出面板（无注册/无类型集均视为不支持，fail-closed）。 */
    public boolean supports(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        if (productType == null || resourceType == null) {
            return false;
        }
        Set<InfrastructureResourceType> types = supported.get(productType);
        return types != null && types.contains(resourceType);
    }

    public ResourceDetailPanelProvider require(
            InfrastructureProductType productType) {
        ResourceDetailPanelProvider provider =
                productType == null ? null : providers.get(productType);
        if (provider == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE);
        }
        return provider;
    }

    private static void register(
            Map<InfrastructureProductType, ResourceDetailPanelProvider> registrations,
            Map<InfrastructureProductType, Set<InfrastructureResourceType>> types,
            ResourceDetailPanelProvider provider) {
        if (provider == null) {
            throw new IllegalArgumentException("Invalid infrastructure panel provider");
        }
        Set<InfrastructureProductType> productTypes = provider.productTypes();
        if (productTypes == null || productTypes.isEmpty()
                || productTypes.contains(null)) {
            throw new IllegalArgumentException("Invalid panel provider product set");
        }
        for (InfrastructureProductType productType : productTypes) {
            ResourceDetailPanelProvider previous =
                    registrations.putIfAbsent(productType, provider);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "Duplicate infrastructure panel provider for " + productType);
            }
            Set<InfrastructureResourceType> resourceTypes =
                    provider.supportedResourceTypes(productType);
            types.put(productType, resourceTypes == null
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(new HashSet<>(resourceTypes)));
        }
    }
}

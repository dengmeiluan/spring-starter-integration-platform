package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfrastructureResourceReadCacheTest {

    @Test
    void cachesSourceRegistryRowsAndInvalidatesThemAfterWrites() {
        InfrastructureResourceReadCache cache = new InfrastructureResourceReadCache();
        AtomicInteger loads = new AtomicInteger();
        InfrastructureSourceRegistryRow row = new InfrastructureSourceRegistryRow();

        List<InfrastructureSourceRegistryRow> first = cache.sourceRegistryRows(
                InfrastructureCatalogOrigin.REAL, Arrays.asList("a", "b"), () -> {
                    loads.incrementAndGet();
                    return Collections.singletonList(row);
                });
        List<InfrastructureSourceRegistryRow> cached = cache.sourceRegistryRows(
                InfrastructureCatalogOrigin.REAL, Arrays.asList("b", "a", "a"), () -> {
                    loads.incrementAndGet();
                    return Collections.emptyList();
                });

        assertEquals(1, loads.get());
        assertEquals(first, cached);

        cache.invalidateAll();
        cache.sourceRegistryRows(InfrastructureCatalogOrigin.REAL, Arrays.asList("a", "b"), () -> {
            loads.incrementAndGet();
            return Collections.emptyList();
        });

        assertEquals(2, loads.get());
    }

    @Test
    void cachesAllActiveSourceRegistryRowsByOriginAndInvalidatesThemAfterWrites() {
        InfrastructureResourceReadCache cache = new InfrastructureResourceReadCache();
        AtomicInteger loads = new AtomicInteger();
        InfrastructureSourceRegistryRow row = new InfrastructureSourceRegistryRow();

        List<InfrastructureSourceRegistryRow> first = cache.activeSourceRegistryRows(
                InfrastructureCatalogOrigin.REAL, () -> {
                    loads.incrementAndGet();
                    return Collections.singletonList(row);
                });
        List<InfrastructureSourceRegistryRow> cached = cache.activeSourceRegistryRows(
                InfrastructureCatalogOrigin.REAL, () -> {
                    loads.incrementAndGet();
                    return Collections.emptyList();
                });

        assertEquals(1, loads.get());
        assertEquals(first, cached);

        cache.invalidateAll();
        cache.activeSourceRegistryRows(InfrastructureCatalogOrigin.REAL, () -> {
            loads.incrementAndGet();
            return Collections.emptyList();
        });
        assertEquals(2, loads.get());
    }

    @Test
    void authorizationKeysUseImmutableCompositeCoordinatesAndInvalidateTogether() {
        InfrastructureResourceReadCache cache = new InfrastructureResourceReadCache();
        AtomicInteger loads = new AtomicInteger();
        InfrastructureAllowedLocation firstScope = location("a", "bc");
        InfrastructureAllowedLocation secondScope = location("ab", "c");

        cache.authorizedSourceKeys(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(firstScope), () -> {
                    loads.incrementAndGet();
                    return Collections.singletonList("first");
                });
        List<String> second = cache.authorizedSourceKeys(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(secondScope), () -> {
                    loads.incrementAndGet();
                    return Collections.singletonList("second");
                });

        assertEquals(Collections.singletonList("second"), second);
        assertEquals(2, loads.get());

        cache.invalidateAll();
        cache.authorizedSourceKeys(InfrastructureCatalogOrigin.REAL,
                Collections.singletonList(firstScope), () -> {
                    loads.incrementAndGet();
                    return Collections.singletonList("refreshed");
                });
        assertEquals(3, loads.get());
    }

    private static InfrastructureAllowedLocation location(String region, String alias) {
        return InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId(region)
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias(alias)
                .instanceId("instance")
                .namespaceId("namespace")
                .namespaceName("namespace")
                .group("group")
                .dataId("config.yml")
                .build();
    }
}

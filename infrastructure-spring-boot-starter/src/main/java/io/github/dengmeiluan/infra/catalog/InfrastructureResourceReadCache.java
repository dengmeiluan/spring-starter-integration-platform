package io.github.dengmeiluan.infra.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Short-lived read-through caches for resource authorization and source metadata lookups. */
@Component
public class InfrastructureResourceReadCache {

    private static final long TTL_MILLIS = 3_000L;

    private final Cache<AuthorizationKey, List<String>> authorizedSourceKeys = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(TTL_MILLIS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<RegistryKey, List<InfrastructureSourceRegistryRow>> sourceRegistryRows =
            Caffeine.newBuilder()
                    .maximumSize(1024)
                    .expireAfterWrite(TTL_MILLIS, TimeUnit.MILLISECONDS)
                    .build();

    public List<String> authorizedSourceKeys(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed,
            Supplier<List<String>> loader) {
        if (allowed == null || allowed.isEmpty()) {
            return Collections.emptyList();
        }
        AuthorizationKey key = authorizationKey(origin, allowed);
        return authorizedSourceKeys.get(key, ignored -> immutable(loader.get()));
    }

    public List<InfrastructureSourceRegistryRow> sourceRegistryRows(
            InfrastructureCatalogOrigin origin,
            List<String> sourceKeys,
            Supplier<List<InfrastructureSourceRegistryRow>> loader) {
        if (sourceKeys == null || sourceKeys.isEmpty()) {
            return Collections.emptyList();
        }
        RegistryKey key = new RegistryKey(origin, List.copyOf(new TreeSet<>(sourceKeys)));
        return sourceRegistryRows.get(key, ignored -> immutableRows(loader.get()));
    }

    /** Called after catalog source-registration writes commit and after orphan pruning. */
    public void invalidateAll() {
        authorizedSourceKeys.invalidateAll();
        sourceRegistryRows.invalidateAll();
    }

    private static AuthorizationKey authorizationKey(
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        Set<String> coordinates = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation location : allowed) {
            StringBuilder encoded = new StringBuilder();
            if (location == null) {
                append(encoded, null);
            } else {
                append(encoded, location.getProviderType());
                append(encoded, location.getEnvironment());
                append(encoded, location.getRegionId());
                append(encoded, location.getProductType());
                append(encoded, location.getRegistrationAlias());
                append(encoded, location.getInstanceId());
                append(encoded, location.getNamespaceId());
                append(encoded, location.getNamespaceName());
                append(encoded, location.getGroup());
                append(encoded, location.getDataId());
                append(encoded, Boolean.valueOf(location.isConnectionDataIds()));
                if (location.getAllowedResourceTypes() != null) {
                    new TreeSet<>(location.getAllowedResourceTypes()).forEach(type -> append(encoded, type));
                }
            }
            coordinates.add(encoded.toString());
        }
        return new AuthorizationKey(origin, Set.copyOf(coordinates));
    }

    private static void append(StringBuilder encoded, Object value) {
        String text = value == null ? null : String.valueOf(value);
        encoded.append(text == null ? -1 : text.length()).append(':');
        if (text != null) {
            encoded.append(text);
        }
    }

    private static List<String> immutable(List<String> values) {
        return values == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(values));
    }

    private static List<InfrastructureSourceRegistryRow> immutableRows(
            List<InfrastructureSourceRegistryRow> values) {
        return values == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(values));
    }

    private record AuthorizationKey(
            InfrastructureCatalogOrigin origin,
            Set<String> coordinates) {
        private AuthorizationKey {
            coordinates = Set.copyOf(coordinates);
        }
    }

    private record RegistryKey(InfrastructureCatalogOrigin origin, List<String> sourceKeys) {
        private RegistryKey {
            sourceKeys = List.copyOf(sourceKeys);
        }
    }
}

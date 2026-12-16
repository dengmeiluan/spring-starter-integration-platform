package io.github.dengmeiluan.infra.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Short-lived read-through caches for resource authorization and source metadata lookups. */
@Component
public class InfrastructureResourceReadCache {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureResourceReadCache.class);
    private static final long TTL_MILLIS = 3_000L;
    private static final Pattern SOURCE_KEY_SHAPE = Pattern.compile("[0-9a-f]{64}");

    private final Cache<AuthorizationKey, List<String>> authorizedSourceKeys = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(TTL_MILLIS, TimeUnit.MILLISECONDS)
            .build();
    private final Cache<RegistryKey, List<InfrastructureSourceRegistryRow>> sourceRegistryRows =
            Caffeine.newBuilder()
                    .maximumSize(1024)
                    .expireAfterWrite(TTL_MILLIS, TimeUnit.MILLISECONDS)
                    .build();
    private final Cache<InfrastructureCatalogOrigin, List<InfrastructureSourceRegistryRow>> activeSourceRegistryRows =
            Caffeine.newBuilder()
                    .maximumSize(16)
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

    /**
     * Canonical exact-vs-cloud-wildcard source-key resolution shared across Locator,
     * UnifiedSearch, and MCP so every caller writes identical sanitized values into the cache.
     */
    public List<String> resolveAuthorizedSourceKeys(
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureCatalogOrigin origin,
            List<InfrastructureAllowedLocation> allowed) {
        if (catalogMapper == null || allowed == null || allowed.isEmpty()) {
            return Collections.emptyList();
        }
        return authorizedSourceKeys(origin, allowed, () -> {
            List<InfrastructureAllowedLocation> exact = new ArrayList<>();
            List<InfrastructureAllowedLocation> wildcard = new ArrayList<>();
            for (InfrastructureAllowedLocation location : allowed) {
                if (isCloudWildcard(location)) {
                    wildcard.add(location);
                } else {
                    exact.add(location);
                }
            }
            List<String> keys = new ArrayList<>();
            if (!exact.isEmpty()) {
                List<String> exactKeys = catalogMapper.selectAuthorizedSourceKeys(origin, exact);
                if (exactKeys != null) {
                    keys.addAll(exactKeys);
                }
            }
            if (!wildcard.isEmpty()) {
                List<String> wildcardKeys;
                try {
                    wildcardKeys = catalogMapper.selectAuthorizedSourceKeysForWildcard(origin, wildcard);
                } catch (RuntimeException failure) {
                    log.warn("[Infrastructure] 通配来源解析失败，本次仅用精确坐标: {}",
                            failure.toString(), failure);
                    wildcardKeys = Collections.emptyList();
                }
                if (wildcardKeys != null) {
                    keys.addAll(wildcardKeys);
                }
            }
            List<String> safe = new ArrayList<>(keys.size());
            for (String key : keys) {
                String trimmed = key == null ? null : key.trim();
                if (trimmed != null && SOURCE_KEY_SHAPE.matcher(trimmed).matches() && !safe.contains(trimmed)) {
                    safe.add(trimmed);
                }
            }
            return Collections.unmodifiableList(safe);
        });
    }

    private static boolean isCloudWildcard(InfrastructureAllowedLocation location) {
        return location != null
                && location.getProviderType() == InfrastructureProviderType.ALIYUN
                && (location.getInstanceId() == null || location.getInstanceId().trim().isEmpty());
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

    /** Active registry rows used only to verify whether a caller covers every active source. */
    public List<InfrastructureSourceRegistryRow> activeSourceRegistryRows(
            InfrastructureCatalogOrigin origin,
            Supplier<List<InfrastructureSourceRegistryRow>> loader) {
        if (origin == null) {
            return Collections.emptyList();
        }
        return activeSourceRegistryRows.get(origin, ignored -> immutableRows(loader.get()));
    }

    /** Called after catalog source-registration writes commit and after orphan pruning. */
    public void invalidateAll() {
        authorizedSourceKeys.invalidateAll();
        sourceRegistryRows.invalidateAll();
        activeSourceRegistryRows.invalidateAll();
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

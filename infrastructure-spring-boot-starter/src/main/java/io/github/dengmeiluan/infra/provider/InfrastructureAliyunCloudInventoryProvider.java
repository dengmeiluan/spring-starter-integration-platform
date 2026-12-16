package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class InfrastructureAliyunCloudInventoryProvider implements InfrastructureSourceProvider {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureAliyunCloudInventoryProvider.class);

    private static final long LIST_CACHE_TTL_MILLIS = 15_000L;

    private static final Set<String> CANONICAL_ENVIRONMENTS =
            Collections.unmodifiableSet(new HashSet<>(
                    Arrays.asList("dev", "qa", "uat", "prod")));
    private static final Set<InfrastructureProductType> SUPPORTED_PRODUCTS =
            Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
                    InfrastructureProductType.RDS,
                    InfrastructureProductType.POLARDB,
                    InfrastructureProductType.KAFKA,
                    InfrastructureProductType.ROCKETMQ,
                    InfrastructureProductType.ELASTICSEARCH,
                    InfrastructureProductType.RABBITMQ,
                    InfrastructureProductType.REDIS)));

    private final AliyunCloudInventoryGateway gateway;
    private final InfrastructureModuleProperties properties;
    private final Clock clock;
    private final InfrastructureConnectionResolver connectionResolver;
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();
    private final ConcurrentHashMap<String, CachedInstances> instanceListCache =
            new ConcurrentHashMap<>();

    public InfrastructureAliyunCloudInventoryProvider(
            AliyunCloudInventoryGateway gateway,
            InfrastructureModuleProperties properties,
            Clock clock,
            InfrastructureConnectionResolver connectionResolver) {
        this.gateway = gateway;
        this.properties = properties;
        this.clock = clock;
        this.connectionResolver = connectionResolver;
    }

    @Override
    public InfrastructureProviderType providerType() {
        return InfrastructureProviderType.ALIYUN;
    }

    @Override
    public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
        Instant attemptedAt = clock.instant();
        InfrastructureModuleProperties.ResourceCatalog catalog = properties.getResourceCatalog();
        if (catalog == null || !catalog.isEnabled()) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        requireScope(scope);
        if (!matchesProvider(scope)
                || !scope.getRequestedResourceTypes().contains(
                InfrastructureResourceType.INSTANCE)
                || !validScopeFilters(scope)) {
            return InfrastructureSourceDiscovery.success(
                    Collections.emptyList(), attemptedAt);
        }

        if (!validRegistrations(catalog)) {
            log.warn("[ALIYUN-DISCOVERY] 登记校验不通过，本轮不盘点（检查 aliyun-sources 的 "
                    + "environment/region-id/product-type 与 aliyun-regions 是否一致）");
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    attemptedAt);
        }

        if (!uniqueConfiguredSourceKeys(catalog)) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    attemptedAt);
        }
        List<Registration> registrations = registrations(scope, catalog);
        if (registrations.isEmpty()) {
            return InfrastructureSourceDiscovery.success(
                    Collections.emptyList(), attemptedAt);
        }

        Map<String, InfrastructureSource> sources = new LinkedHashMap<>();
        int successfulCalls = 0;
        int failedCalls = 0;
        int totalDiscoveredFromCloud = 0;
        boolean itemFailure = false;
        for (Registration registration : registrations) {
            List<CloudInfrastructureInstance> instances;
            try {
                instances = listInstancesCached(
                        registration.accountEnvironment,
                        registration.regionId,
                        registration.productType);
            } catch (RuntimeException exception) {
                failedCalls++;
                continue;
            }
            if (instances == null) {
                failedCalls++;
                continue;
            }
            successfulCalls++;
            totalDiscoveredFromCloud += instances.size();
            for (CloudInfrastructureInstance instance : instances) {
                if (instance == null) {
                    itemFailure = true;
                    continue;
                }
                String instanceEnv = InfrastructureCloudEnvironmentResolver.resolvedCatalogEnvironment(
                        registration.accountEnvironment,
                        instance.getInstanceName(),
                        instance.getAttributes());
                if (instanceEnv == null) {
                    itemFailure = true;
                    continue;
                }
                String canonicalInstanceId;
                try {
                    canonicalInstanceId = canonicalSdkInstanceId(
                            registration, instanceEnv, instance.getInstanceId());
                } catch (InfrastructureCatalogException exception) {
                    itemFailure = true;
                    continue;
                }
                // 空 instanceIds = 纳管该产品全部实例（2026-11-28）；非空时按白名单精确过滤。
                if (!registration.instanceIds.isEmpty()
                        && !registration.instanceIds.contains(canonicalInstanceId)) {
                    continue;
                }
                if (!scope.getEnvironment().equals(instanceEnv)) {
                    continue;
                }
                InfrastructureSource source;
                try {
                    source = source(registration, instanceEnv, instance, canonicalInstanceId);
                } catch (InfrastructureCatalogException exception) {
                    itemFailure = true;
                    continue;
                }
                InfrastructureSource previous = sources.putIfAbsent(
                        source.getSourceKey(), source);
                if (previous != null && !previous.equals(source)) {
                    itemFailure = true;
                }
            }
        }

        if (failedCalls > 0 && successfulCalls == 0) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    attemptedAt);
        }
        List<InfrastructureSource> safeSources =
                new ArrayList<>(sources.values());
        log.info("[ALIYUN-DISCOVERY] env={} products={} registrations={} discoveredSources={} "
                        + "totalFromCloud={} failedCalls={} itemFailure={}",
                scope.getEnvironment(), scope.getProductTypes(), registrations.size(),
                safeSources.size(), totalDiscoveredFromCloud, failedCalls, itemFailure);
        if (failedCalls > 0 || itemFailure) {
            return InfrastructureSourceDiscovery.partial(
                    safeSources,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    attemptedAt);
        }
        if (safeSources.isEmpty()) {
            if (totalDiscoveredFromCloud > 0) {
                return InfrastructureSourceDiscovery.success(safeSources, attemptedAt);
            }
            // 调用全部成功却云 API 返回零实例：最常见成因是 region 写错——账号有资源，
            // 但不在登记的那个区，API 仍回 200 空列表。显式给 PARTIAL 让 /sources 可见。
            return InfrastructureSourceDiscovery.partial(
                    safeSources,
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_EMPTY,
                    attemptedAt);
        }
        return InfrastructureSourceDiscovery.success(safeSources, attemptedAt);
    }

    private List<CloudInfrastructureInstance> listInstancesCached(
            String accountEnvironment,
            String regionId,
            InfrastructureProductType productType) {
        String cacheKey = accountEnvironment + "|" + regionId + "|" + productType.name();
        Instant now = clock.instant();
        CachedInstances cached = instanceListCache.get(cacheKey);
        if (cached != null
                && !now.isBefore(cached.cachedAt)
                && now.isBefore(cached.cachedAt.plusMillis(LIST_CACHE_TTL_MILLIS))) {
            return cached.instances;
        }
        List<CloudInfrastructureInstance> fetched = gateway.listInstances(
                accountEnvironment, regionId, productType);
        if (fetched == null) {
            return null;
        }
        List<CloudInfrastructureInstance> immutable =
                Collections.unmodifiableList(new ArrayList<>(fetched));
        instanceListCache.put(cacheKey, new CachedInstances(immutable, now));
        return immutable;
    }

    private List<Registration> registrations(
            InfrastructureScanScope scope,
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        List<Registration> result = new ArrayList<>();
        for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                : catalog.getAliyunSources().entrySet()) {
            AliyunCatalogSourceRegistration registration = entry.getValue();
            if (registration == null || !registration.isEnabled()) {
                continue;
            }
            String alias = canonical(entry.getKey());
            String accountEnv = canonical(registration.getEnvironment());
            String regionId = canonical(registration.getRegionId());
            InfrastructureProductType productType = registration.getProductType();
            boolean envMatches = accountEnv.equals(scope.getEnvironment())
                    || (InfrastructureCloudEnvironmentResolver.isMultiEnvironmentCloudAccount(
                            accountEnv, registration.getInstanceIds())
                        && CANONICAL_ENVIRONMENTS.contains(scope.getEnvironment()));
            if (!envMatches
                    || !SUPPORTED_PRODUCTS.contains(productType)
                    || (!scope.getRegistrationAliases().isEmpty()
                    && !scope.getRegistrationAliases().contains(alias))
                    || (!scope.getRegionIds().isEmpty()
                    && !scope.getRegionIds().contains(regionId))
                    || (!scope.getProductTypes().isEmpty()
                    && !scope.getProductTypes().contains(productType))
                    || !productionAllowed(catalog, scope.getEnvironment(), productType)) {
                continue;
            }
            Set<String> instanceIds = new LinkedHashSet<>();
            for (String instanceId : registration.getInstanceIds()) {
                instanceIds.add(canonical(instanceId));
            }
            result.add(new Registration(
                    alias, accountEnv, regionId,
                    productType, Collections.unmodifiableSet(instanceIds)));
        }
        return Collections.unmodifiableList(result);
    }

    private String canonicalSdkInstanceId(
            Registration registration, String instanceEnv, String instanceId) {
        String canonicalInstanceId = canonical(instanceId);
        InfrastructureSource probe = InfrastructureSource.builder()
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment(instanceEnv)
                .regionId(registration.regionId)
                .productType(registration.productType)
                .registrationAlias(registration.alias)
                .instanceId(canonicalInstanceId)
                .safeAttributes(Collections.emptyMap())
                .build();
        identityValidator.validateSource(probe);
        return canonicalInstanceId;
    }

    private InfrastructureSource source(
            Registration registration,
            String instanceEnv,
            CloudInfrastructureInstance instance,
            String canonicalInstanceId) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (instance.getAttributes() != null) {
            attributes.putAll(instance.getAttributes());
        }
        putIfPresent(attributes, "displayName", instance.getInstanceName());
        putIfPresent(attributes, InfrastructureCloudEnvironmentResolver.CLOUD_ACCOUNT_ENV_KEY,
                registration.accountEnvironment);
        switch (registration.productType) {
            case RDS:
                putIfPresent(attributes, "status", instance.getStatus());
                putIfPresent(attributes, "engineVersion", instance.getVersion());
                putIfPresent(attributes, "instanceClass", instance.getSpecification());
                break;
            case POLARDB:
                putIfPresent(attributes, "status", instance.getStatus());
                putIfPresent(attributes, "engineVersion", instance.getVersion());
                break;
            case KAFKA:
            case ROCKETMQ:
            case ELASTICSEARCH:
            // 2026-11-28：RABBITMQ 此前落到 default 抛 SOURCE_DISABLED——AMQP 实例解析出了 1 个
            // 却永远变不成本源（线上 ALIYUN-DISCOVERY: RABBITMQ discoveredSources=0，
            // 同时 ALIYUN-INVENTORY 显示 parsed=1）。属性白名单已有同名四字段。
            case RABBITMQ:
                putIfPresent(attributes, "status", instance.getStatus());
                putIfPresent(attributes, "version", instance.getVersion());
                putIfPresent(attributes, "specification", instance.getSpecification());
                break;
            case REDIS:
                putIfPresent(attributes, "version", instance.getVersion());
                putIfPresent(attributes, "specification", instance.getSpecification());
                break;
            default:
                throw error(InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        Map<String, String> safeAttributes = attributeValidator.validate(
                registration.productType,
                InfrastructureResourceType.INSTANCE,
                attributes);
        String displayName = safeAttributes.get("displayName");
        SourceLocator connectionLocator = matchConnectionLocator(
                registration, canonicalInstanceId);
        InfrastructureSource source = InfrastructureSource.builder()
                .sourceKey(null)
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment(instanceEnv)
                .regionId(registration.regionId)
                .productType(registration.productType)
                .registrationAlias(registration.alias)
                .instanceId(canonicalInstanceId)
                .instanceName(displayName)
                .connectionLocator(connectionLocator)
                .safeAttributes(safeAttributes)
                .build();
        String sourceKey = keyFactory.sourceKey(source);
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(source.getProviderType())
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .connectionLocator(connectionLocator)
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private SourceLocator matchConnectionLocator(
            Registration registration, String canonicalInstanceId) {
        try {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            List<SourceLocator> locators = connectionResolver.discoverSources(query);
            if (locators == null) {
                return null;
            }
            for (SourceLocator locator : locators) {
                if (locator == null) {
                    continue;
                }
                String locatorProductType = locator.getProductType();
                if (locatorProductType == null) {
                    continue;
                }
                String locatorInstanceId = locator.getInstanceId();
                if (locatorInstanceId == null) {
                    continue;
                }
                if (canonicalInstanceId.equals(locatorInstanceId)
                        && registration.productType.name().equals(locatorProductType)) {
                    return locator;
                }
            }
        } catch (RuntimeException ignored) {
            // 连接快照不可用时静默降级——source 仍可发现实例，只是无法深度扫描表结构
        }
        return null;
    }

    private boolean uniqueConfiguredSourceKeys(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        Set<String> keys = new HashSet<>();
        try {
            for (Map.Entry<String, AliyunCatalogSourceRegistration> entry
                    : catalog.getAliyunSources().entrySet()) {
                AliyunCatalogSourceRegistration registration = entry.getValue();
                if (registration == null || !registration.isEnabled()) {
                    continue;
                }
                for (String instanceId : registration.getInstanceIds()) {
                    InfrastructureSource source = InfrastructureSource.builder()
                            .providerType(InfrastructureProviderType.ALIYUN)
                            .environment(registration.getEnvironment())
                            .regionId(canonical(registration.getRegionId()))
                            .productType(registration.getProductType())
                            .registrationAlias(canonical(entry.getKey()))
                            .instanceId(canonical(instanceId))
                            .safeAttributes(Collections.emptyMap())
                            .build();
                    if (!keys.add(keyFactory.sourceKey(source))) {
                        return false;
                    }
                }
            }
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private boolean validRegistrations(
            InfrastructureModuleProperties.ResourceCatalog catalog) {
        try {
            InfrastructureModuleProperties.ResourceCatalog current =
                    new InfrastructureModuleProperties.ResourceCatalog();
            current.setAliyunRegions(catalog.getAliyunRegions());
            current.setAliyunSources(catalog.getAliyunSources());
            identityValidator.validateCatalogRegistrations(current);
            for (AliyunCatalogSourceRegistration registration
                    : current.getAliyunSources().values()) {
                if (registration.isEnabled()
                        && !SUPPORTED_PRODUCTS.contains(registration.getProductType())) {
                    return false;
                }
            }
            return true;
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    /**
     * 生产环境是否允许该产品参与云盘点（2026-11-28 修正）。
     *
     * <p>此前只认 {@code production-enabled} + {@code production-products}（默认仅
     * RDS/POLARDB），**完全不看 {@code production-observation-*} 白名单**。而调度器与
     * {@link InfrastructureResourcePolicy} 用的是 observation 口径（默认开、产品白名单含
     * ROCKETMQ/RABBITMQ/KAFKA）——两边判据不一致，导致「生产观察开着、云来源也登记了，
     * 但盘点永远发现不到」（线上日志只有 NACOS-DISCOVERY，没有 ALIYUN）。</p>
     *
     * <p>现在与策略同口径：observation 白名单命中 或 legacy 的 production 白名单命中。</p>
     */
    static boolean productionAllowed(
            InfrastructureModuleProperties.ResourceCatalog catalog,
            String environment,
            InfrastructureProductType productType) {
        if (!"prod".equals(environment)) {
            return true;
        }
        String name = productType.name();
        return (catalog.isProductionObservationEnabled()
                && catalog.getProductionObservationProducts() != null
                && catalog.getProductionObservationProducts().contains(name))
                || (catalog.isProductionEnabled()
                && catalog.getProductionProducts() != null
                && catalog.getProductionProducts().contains(name));
    }

    private static boolean matchesProvider(InfrastructureScanScope scope) {
        return scope.getProviderTypes().isEmpty()
                || scope.getProviderTypes().contains(InfrastructureProviderType.ALIYUN);
    }

    private static boolean validScopeFilters(InfrastructureScanScope scope) {
        if (scope.getProviderTypes().contains(null)
                || scope.getProductTypes().contains(null)
                || scope.getRequestedResourceTypes().contains(null)
                || scope.getRegionIds().contains(null)
                || scope.getRegistrationAliases().contains(null)) {
            return false;
        }
        for (String regionId : scope.getRegionIds()) {
            if (blank(regionId) || !regionId.equals(canonical(regionId))) {
                return false;
            }
        }
        for (String alias : scope.getRegistrationAliases()) {
            if (blank(alias) || !alias.equals(canonical(alias))) {
                return false;
            }
        }
        return true;
    }

    private static void requireScope(InfrastructureScanScope scope) {
        if (scope == null || scope.getEnvironment() == null
                || scope.getRequestedResourceTypes() == null
                || scope.getRequestedResourceTypes().isEmpty()) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        String environment = canonical(scope.getEnvironment());
        if (!scope.getEnvironment().equals(environment)
                || !CANONICAL_ENVIRONMENTS.contains(environment)) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
    }

    private static void putIfPresent(
            Map<String, Object> target, String name, String value) {
        if (!blank(value)) {
            target.put(name, value);
        }
    }

    private static String canonical(String value) {
        if (blank(value)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static InfrastructureCatalogException error(
            InfrastructureCatalogErrorCode errorCode) {
        return new InfrastructureCatalogException(errorCode);
    }

    private static final class Registration {
        private final String alias;
        private final String accountEnvironment;
        private final String regionId;
        private final InfrastructureProductType productType;
        private final Set<String> instanceIds;

        private Registration(
                String alias,
                String accountEnvironment,
                String regionId,
                InfrastructureProductType productType,
                Set<String> instanceIds) {
            this.alias = alias;
            this.accountEnvironment = accountEnvironment;
            this.regionId = regionId;
            this.productType = productType;
            this.instanceIds = instanceIds;
        }
    }

    private static final class CachedInstances {
        private final List<CloudInfrastructureInstance> instances;
        private final Instant cachedAt;

        private CachedInstances(List<CloudInfrastructureInstance> instances, Instant cachedAt) {
            this.instances = instances;
            this.cachedAt = cachedAt;
        }
    }
}

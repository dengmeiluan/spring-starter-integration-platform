package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionPolicy;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class InfrastructureNacosConnectionProvider implements InfrastructureSourceProvider {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureNacosConnectionProvider.class);
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;
    private final InfrastructureResourcePolicy policy;
    private final Clock clock;
    private final InfrastructureResourceKeyFactory keyFactory =
            new InfrastructureResourceKeyFactory();

    public InfrastructureNacosConnectionProvider(
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties,
            InfrastructureResourcePolicy policy,
            Clock clock) {
        this.resolver = resolver;
        this.properties = properties;
        this.policy = policy;
        this.clock = clock;
    }

    @Override
    public InfrastructureProviderType providerType() {
        return InfrastructureProviderType.NACOS;
    }

    @Override
    public InfrastructureSourceDiscovery discoverSources(InfrastructureScanScope scope) {
        Instant attemptedAt = clock.instant();
        policy.requireCatalogEnabled();
        if (scope == null || scope.getEnvironment() == null
                || scope.getRequestedResourceTypes() == null
                || scope.getRequestedResourceTypes().isEmpty()
                || scope.getRequestedResourceTypes().contains(null)) {
            throw error(InfrastructureCatalogErrorCode.INVALID_REQUEST);
        }
        policy.requireNacosObservationEnvironment(scope.getEnvironment());
        if (!validScopeFilters(scope)) {
            return InfrastructureSourceDiscovery.success(
                    Collections.emptyList(), attemptedAt);
        }
        if (!scope.getProviderTypes().isEmpty()
                && !scope.getProviderTypes().contains(InfrastructureProviderType.NACOS)) {
            return InfrastructureSourceDiscovery.success(
                    Collections.emptyList(), attemptedAt);
        }

        List<InfrastructureAllowedLocation> registrations = registrations(scope);
        if (registrations.isEmpty()) {
            return InfrastructureSourceDiscovery.success(
                    Collections.emptyList(), attemptedAt);
        }

        InfrastructureConnectionQuery query = query(registrations);
        List<SourceLocator> locators;
        try {
            locators = resolver.discoverSources(query);
        } catch (InfrastructureCatalogException exception) {
            return InfrastructureSourceDiscovery.failed(
                    exception.getErrorCode(), attemptedAt);
        } catch (RuntimeException exception) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt);
        }
        if (locators == null) {
            log.warn("[NACOS-DISCOVERY] resolver returned null locators query={}", query);
        } else {
            log.info("[NACOS-DISCOVERY] resolver returned {} locators product={} env={}",
                    locators.size(), scope.getProductTypes(), scope.getEnvironment());
            for (SourceLocator locator : locators) {
                log.info("[NACOS-DISCOVERY] locator instance={} ns={} group={} dataId={} product={}",
                        locator.getInstanceId(), locator.getNamespaceId(),
                        locator.getGroup(), locator.getDataId(),
                        locator.getProductType());
            }
        }
        if (locators == null) {
            return InfrastructureSourceDiscovery.failed(
                    InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED, attemptedAt);
        }

        Map<String, InfrastructureSource> sources = new LinkedHashMap<>();
        for (SourceLocator locator : locators) {
            InfrastructureSource source = map(locator, registrations);
            if (source != null) {
                InfrastructureSource previous = sources.putIfAbsent(
                        source.getSourceKey(), source);
                if (previous != null && !previous.equals(source)) {
                    log.warn("[NACOS-DISCOVERY] sourceKey conflict product={} source={} previous={}",
                            source.getProductType(), source, previous);
                    return InfrastructureSourceDiscovery.failed(
                            InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                            attemptedAt);
                }
            } else {
                log.info("[NACOS-DISCOVERY] locator mapped to null product={} locator={}",
                        scope.getProductTypes(), locator);
            }
        }
        log.info("[NACOS-DISCOVERY] product={} env={} discoveredSources={}",
                scope.getProductTypes(), scope.getEnvironment(), sources.size());
        return InfrastructureSourceDiscovery.success(
                new ArrayList<>(sources.values()), attemptedAt);
    }

    private List<InfrastructureAllowedLocation> registrations(
            InfrastructureScanScope scope) {
        List<InfrastructureAllowedLocation> result = new ArrayList<>();
        for (InfrastructureAllowedLocation registration
                : policy.registeredLocations()) {
            if (registration == null
                    || registration.getProviderType() != InfrastructureProviderType.NACOS
                    || registration.getProductType() == null) {
                continue;
            }
            String alias = registration.getRegistrationAlias();
            String environment = registration.getEnvironment();
            String region = registration.getRegionId();
            if (!scope.getEnvironment().equals(environment)
                    || (!scope.getRegistrationAliases().isEmpty()
                    && !containsCanonical(scope.getRegistrationAliases(), alias))
                    || (!scope.getRegionIds().isEmpty()
                    && !containsCanonical(scope.getRegionIds(), region))) {
                continue;
            }
            InfrastructureProductType productType = registration.getProductType();
            if ((scope.getProductTypes().isEmpty()
                    || scope.getProductTypes().contains(productType))
                    && supportsAny(productType,
                    scope.getRequestedResourceTypes())) {
                result.add(registration);
            }
        }
        return Collections.unmodifiableList(result);
    }

    private InfrastructureConnectionQuery query(
            List<InfrastructureAllowedLocation> registrations) {
        Set<String> regions = new LinkedHashSet<>();
        Set<String> namespaces = new LinkedHashSet<>();
        Set<String> groups = new LinkedHashSet<>();
        Set<String> products = new LinkedHashSet<>();
        for (InfrastructureAllowedLocation registration : registrations) {
            regions.add(canonical(registration.getRegionId()));
            namespaces.add(display(registration.getNamespaceName()));
            groups.add(queryGroup(registration));
            products.add(registration.getProductType().name());
        }
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setRegions(new ArrayList<>(regions));
        query.setNamespaces(new ArrayList<>(namespaces));
        query.setGroups(new ArrayList<>(groups));
        query.setProductTypes(new ArrayList<>(products));
        return query;
    }

    private String queryGroup(InfrastructureAllowedLocation registration) {
        if (registration.isConnectionDataIds()) {
            return display(registration.getGroup());
        }
        Map<String, NacosCatalogSourceRegistration> configured =
                properties.getResourceCatalog().getNacosSources();
        if (configured != null) {
            for (Map.Entry<String, NacosCatalogSourceRegistration> entry
                    : configured.entrySet()) {
                if (entry.getValue() == null
                        || !registration.getRegistrationAlias().equals(
                        canonical(entry.getKey()))) {
                    continue;
                }
                for (String group : entry.getValue().getAllowedGroupDataIds().keySet()) {
                    if (registration.getGroup().equals(canonical(group))) {
                        return display(group);
                    }
                }
            }
        }
        return display(registration.getGroup());
    }

    private InfrastructureSource map(
            SourceLocator locator, List<InfrastructureAllowedLocation> registrations) {
        if (locator == null || blank(locator.getConnectionSourceKey())) {
            return null;
        }
        InfrastructureProductType productType;
        try {
            productType = InfrastructureProductType.require(
                    locator.getProductType());
        } catch (InfrastructureCatalogException exception) {
            return null;
        }
        for (InfrastructureAllowedLocation registration : registrations) {
            if (registration.getProductType() != productType
                    || !matches(registration, locator)) {
                continue;
            }
            try {
                InfrastructureSource source = InfrastructureSource.builder()
                        .sourceKey(null)
                        .providerType(InfrastructureProviderType.NACOS)
                        .environment(registration.getEnvironment())
                        .regionId(canonical(registration.getRegionId()))
                        .productType(productType)
                        .registrationAlias(registration.getRegistrationAlias())
                        .instanceId(canonical(registration.getInstanceId()))
                        .instanceName(display(locator.getInstanceName()))
                        .namespaceId(registration.getNamespaceId())
                        .namespaceName(display(registration.getNamespaceName()))
                        .group(canonical(locator.getGroup()))
                        .dataId(canonical(locator.getDataId()))
                        .connectionLocator(locator)
                        .safeAttributes(Collections.emptyMap())
                        .build();
                return withSourceKey(source, keyFactory.sourceKey(source));
            } catch (InfrastructureCatalogException exception) {
                return null;
            }
        }
        return null;
    }

    private static boolean matches(
            InfrastructureAllowedLocation registration, SourceLocator locator) {
        try {
            if (!registration.getEnvironment().equals(
                    registration.getEnvironment().toLowerCase(Locale.ROOT))
                    || !registration.getRegionId().equals(
                    canonical(locator.getRegionId()))
                    || !registration.getInstanceId().equals(
                    canonical(locator.getInstanceId()))
                    || !registration.getNamespaceId().equals(
                    canonical(locator.getNamespaceId()))
                    || !registration.getNamespaceName().equals(
                    display(locator.getNamespace()))
                    || !matchesRegisteredGroup(
                    registration, canonical(locator.getGroup()))) {
                return false;
            }
            if (registration.isConnectionDataIds()) {
                return registration.getDataId() == null
                        && InfrastructureConnectionPolicy.isConnectionDataId(
                        locator.getDataId());
            }
            return registration.getDataId() != null
                    && registration.getDataId().equals(
                    canonical(locator.getDataId()));
        } catch (InfrastructureCatalogException exception) {
            return false;
        }
    }

    private static boolean matchesRegisteredGroup(
            InfrastructureAllowedLocation registration, String actualGroup) {
        return registration.isConnectionDataIds()
                ? InfrastructureConnectionPolicy.matchesConfiguredGroup(
                registration.getGroup(), actualGroup)
                : registration.getGroup().equals(actualGroup);
    }

    private static InfrastructureSource withSourceKey(
            InfrastructureSource source, String sourceKey) {
        return InfrastructureSource.builder()
                .sourceKey(sourceKey)
                .providerType(source.getProviderType())
                .environment(source.getEnvironment())
                .regionId(source.getRegionId())
                .productType(source.getProductType())
                .registrationAlias(source.getRegistrationAlias())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .clusterAlias(source.getClusterAlias())
                .namespaceId(source.getNamespaceId())
                .namespaceName(source.getNamespaceName())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .connectionLocator(source.getConnectionLocator())
                .safeAttributes(source.getSafeAttributes())
                .build();
    }

    private static boolean containsCanonical(Set<String> values, String expected) {
        for (String value : values) {
            if (expected.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean validScopeFilters(InfrastructureScanScope scope) {
        if (scope.getProviderTypes().contains(null)
                || scope.getProductTypes().contains(null)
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

    private static boolean supportsAny(
            InfrastructureProductType productType,
            Set<InfrastructureResourceType> resourceTypes) {
        for (InfrastructureResourceType resourceType : resourceTypes) {
            if (supports(productType, resourceType)) {
                return true;
            }
        }
        return false;
    }

    private static boolean supports(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        if (productType == InfrastructureProductType.MYSQL
                || productType == InfrastructureProductType.POLARDB_MYSQL) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.DATABASE
                    || resourceType == InfrastructureResourceType.TABLE;
        }
        if (productType == InfrastructureProductType.POSTGRESQL
                || productType == InfrastructureProductType.POLARDB_POSTGRESQL) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.DATABASE
                    || resourceType == InfrastructureResourceType.SCHEMA
                    || resourceType == InfrastructureResourceType.TABLE;
        }
        if (productType == InfrastructureProductType.RABBITMQ) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.QUEUE
                    || resourceType == InfrastructureResourceType.EXCHANGE;
        }
        if (productType == InfrastructureProductType.MILVUS) {
            return resourceType == InfrastructureResourceType.INSTANCE
                    || resourceType == InfrastructureResourceType.COLLECTION;
        }
        return productType != null && resourceType == InfrastructureResourceType.INSTANCE;
    }

    private static String canonical(String value) {
        if (blank(value)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return display(value).toLowerCase(Locale.ROOT);
    }

    private static String display(String value) {
        if (blank(value)) {
            throw error(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
        }
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static InfrastructureCatalogException error(
            InfrastructureCatalogErrorCode errorCode) {
        return new InfrastructureCatalogException(errorCode);
    }

}

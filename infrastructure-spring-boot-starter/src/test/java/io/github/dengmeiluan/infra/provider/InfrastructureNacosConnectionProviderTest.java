package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InfrastructureNacosConnectionProviderTest {

    private static final Instant NOW = Instant.parse("2026-07-22T02:00:00Z");

    private InfrastructureConnectionResolver resolver;
    private InfrastructureModuleProperties properties;
    private InfrastructureResourcePolicy policy;
    private InfrastructureNacosConnectionProvider provider;

    @BeforeEach
    void setUp() {
        resolver = mock(InfrastructureConnectionResolver.class);
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validRegistration()));
        InfrastructureSelfHostedRocketMqProperties selfHosted = new InfrastructureSelfHostedRocketMqProperties();
        policy = new InfrastructureResourcePolicy(
                properties, selfHosted, new InfrastructureSelfHostedRocketMqCredentialGuard(selfHosted));
        provider = new InfrastructureNacosConnectionProvider(
                resolver, properties, policy, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void mapsOnlyExactTrustedRegistrationWithoutResolvingContent() {
        SourceLocator matching = locator(
                "cn-test-1", "mse-a", "ns-a", "Namespace A",
                "DATABASE_GROUP", "mysql-a", "MYSQL");
        SourceLocator wrongDataId = locator(
                "cn-test-1", "mse-a", "ns-a", "Namespace A",
                "DATABASE_GROUP", "mysql-b", "MYSQL");
        SourceLocator unknown = locator(
                "cn-test-1", "mse-a", "ns-a", "Namespace A",
                "DATABASE_GROUP", "mysql-a", "UNKNOWN");
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Arrays.asList(matching, wrongDataId, unknown));

        InfrastructureSourceDiscovery result = provider.discoverSources(scope("uat"));

        assertEquals(InfrastructureProviderType.NACOS, provider.providerType());
        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(NOW, result.getAttemptedAt());
        assertEquals(1, result.getSources().size());
        InfrastructureSource source = result.getSources().get(0);
        assertEquals(new InfrastructureResourceKeyFactory().sourceKey(source),
                source.getSourceKey());
        assertTrue(source.getSourceKey().matches("[0-9a-f]{64}"));
        assertEquals(InfrastructureProviderType.NACOS, source.getProviderType());
        assertEquals("uat", source.getEnvironment());
        assertEquals("cn-test-1", source.getRegionId());
        assertEquals(InfrastructureProductType.MYSQL, source.getProductType());
        assertEquals("nacos-a", source.getRegistrationAlias());
        assertEquals("mse-a", source.getInstanceId());
        assertEquals("Cluster Display", source.getInstanceName());
        assertEquals("ns-a", source.getNamespaceId());
        assertEquals("Namespace A", source.getNamespaceName());
        assertEquals("database_group", source.getGroup());
        assertEquals("mysql-a", source.getDataId());
        assertEquals(matching, source.getConnectionLocator());
        assertTrue(source.getSafeAttributes().isEmpty());
        verify(resolver, never()).withResolvedConnection(any(), any());

        ArgumentCaptor<InfrastructureConnectionQuery> query =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(resolver).discoverSources(query.capture());
        assertEquals(Collections.singletonList("cn-test-1"), query.getValue().getRegions());
        assertEquals(Collections.singletonList("Namespace A"), query.getValue().getNamespaces());
        assertEquals(Collections.singletonList("DATABASE_GROUP"), query.getValue().getGroups());
        assertEquals(Collections.singletonList("MYSQL"), query.getValue().getProductTypes());

        InfrastructureAllowedLocation registered = policy.registeredLocations().stream()
                .filter(location -> location.getProviderType() == InfrastructureProviderType.NACOS)
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertEquals(registered.getEnvironment(), source.getEnvironment());
        assertEquals(registered.getRegionId(), source.getRegionId());
        assertEquals(registered.getProductType(), source.getProductType());
        assertEquals(registered.getRegistrationAlias(), source.getRegistrationAlias());
        assertEquals(registered.getInstanceId(), source.getInstanceId());
        assertEquals(registered.getNamespaceId(), source.getNamespaceId());
        assertEquals(registered.getNamespaceName(), source.getNamespaceName());
        assertEquals(registered.getGroup(), source.getGroup());
        assertEquals(registered.getDataId(), source.getDataId());
    }

    @Test
    void dataPlaneRegistrationDiscoversOnlyFilteredConnectionDataIds() {
        properties.getResourceCatalog().setNacosSources(Collections.emptyMap());
        properties.setGroups(Collections.singletonList("public"));
        properties.setNacosDataPlaneInstances(Collections.singletonMap(
                "aliyun-qa", dataPlaneRegistration("qa")));
        SourceLocator matching = locator(
                "cn-test-1", "mse-a1b2c3d4", "qa", "qa",
                "public", "mysql_demo_conn.properties", "MYSQL");
        SourceLocator ordinaryConfig = locator(
                "cn-test-1", "mse-a1b2c3d4", "qa", "qa",
                "public", "application.properties", "MYSQL");
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Arrays.asList(matching, ordinaryConfig));

        InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                "qa", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "aliyun-qa"));

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(1, result.getSources().size());
        InfrastructureSource source = result.getSources().get(0);
        assertEquals("aliyun-qa", source.getRegistrationAlias());
        assertEquals("qa", source.getEnvironment());
        assertEquals("mse-a1b2c3d4", source.getInstanceId());
        assertEquals("qa", source.getNamespaceId());
        assertEquals("public", source.getGroup());
        assertEquals("mysql_demo_conn.properties", source.getDataId());
        assertEquals(matching, source.getConnectionLocator());
        assertFalse(source.toString().contains("application.properties"));
        verify(resolver, never()).withResolvedConnection(any(), any());
    }

    @Test
    void wildcardDataPlaneGroupDiscoversSafeConnectionDataIdsFromActualGroup() {
        properties.getResourceCatalog().setNacosSources(Collections.emptyMap());
        properties.setGroups(Collections.singletonList("*"));
        properties.setNacosDataPlaneInstances(Collections.singletonMap(
                "aliyun-qa", dataPlaneRegistration("qa")));
        SourceLocator matching = locator(
                "cn-test-1", "mse-a1b2c3d4", "qa", "qa",
                "database_group", "mysql_demo_conn.properties", "MYSQL");
        SourceLocator ordinaryConfig = locator(
                "cn-test-1", "mse-a1b2c3d4", "qa", "qa",
                "database_group", "application.properties", "MYSQL");
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Arrays.asList(matching, ordinaryConfig));

        InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                "qa", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, "aliyun-qa"));

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(1, result.getSources().size());
        assertEquals("database_group", result.getSources().get(0).getGroup());
        assertEquals("mysql_demo_conn.properties",
                result.getSources().get(0).getDataId());
        ArgumentCaptor<InfrastructureConnectionQuery> query =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(resolver).discoverSources(query.capture());
        assertEquals(Collections.singletonList("*"), query.getValue().getGroups());
        verify(resolver, never()).withResolvedConnection(any(), any());
    }

    @Test
    void duplicateCanonicalRegistrationAliasesAreInertBeforeResolverDiscovery() {
        NacosCatalogSourceRegistration first = validRegistration();
        NacosCatalogSourceRegistration second = validRegistration();
        second.setMseInstanceId("mse-b");
        second.setNamespaceId("ns-b");
        Map<String, NacosCatalogSourceRegistration> registrations = new LinkedHashMap<>();
        registrations.put("Nacos-A", first);
        registrations.put(" nacos-a ", second);
        properties.getResourceCatalog().setNacosSources(registrations);

        assertTrue(policy.registeredLocations().stream()
                .noneMatch(location -> location.getProviderType()
                        == InfrastructureProviderType.NACOS));
        InfrastructureSourceDiscovery result = provider.discoverSources(scope("uat"));

        assertTrue(result.getSources().isEmpty());
        verifyNoInteractions(resolver);
    }

    @Test
    void emptyAndDisabledRegistrationsRemainSuccessfulEmpty() {
        properties.getResourceCatalog().setNacosSources(Collections.emptyMap());
        InfrastructureSourceDiscovery empty = provider.discoverSources(scope("uat"));
        assertEquals(InfrastructureScanStatus.SUCCESS, empty.getStatus());
        assertTrue(empty.getSources().isEmpty());

        NacosCatalogSourceRegistration disabled = validRegistration();
        disabled.setEnabled(false);
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-disabled", disabled));
        InfrastructureSourceDiscovery disabledResult = provider.discoverSources(scope("uat"));
        assertEquals(InfrastructureScanStatus.SUCCESS, disabledResult.getStatus());
        assertTrue(disabledResult.getSources().isEmpty());
        verifyNoInteractions(resolver);
    }

    @ParameterizedTest(name = "mismatch {0}")
    @MethodSource("locatorMismatches")
    void rejectsEveryUntrustedLocatorCoordinate(
            String description, UnaryOperator<SourceLocator> mutation) {
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Collections.singletonList(mutation.apply(validLocator())));

        InfrastructureSourceDiscovery result = provider.discoverSources(scope("uat"));

        assertTrue(result.getSources().isEmpty());
        verify(resolver, never()).withResolvedConnection(any(), any());
    }

    @Test
    void scopeAliasRegionAndProductCannotWidenRegistration() {
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Collections.singletonList(validLocator()));
        InfrastructureScanScope untrustedAlias = InfrastructureScanScope.builder()
                .environment("uat")
                .providerTypes(Collections.singleton(InfrastructureProviderType.NACOS))
                .productTypes(Collections.singleton(InfrastructureProductType.MYSQL))
                .requestedResourceTypes(Collections.singleton(
                        io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.singleton("cn-test-1"))
                .registrationAliases(Collections.singleton("other"))
                .build();

        InfrastructureSourceDiscovery result = provider.discoverSources(untrustedAlias);

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(null, result.getErrorCode());
        assertTrue(result.getSources().isEmpty());
        verifyNoInteractions(resolver);
    }

    @ParameterizedTest(name = "Nacos database supports deep resource {0}")
    @MethodSource("nacosDatabaseDeepResources")
    void trustedNacosDatabaseRegistrationsCanRequestDeepResources(
            String description,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        NacosCatalogSourceRegistration registration = validRegistration();
        registration.setAllowedProducts(Collections.singleton(productType));
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", registration));
        assertTrue(policy.registeredLocations().stream()
                .anyMatch(location -> location.getProviderType()
                        == InfrastructureProviderType.NACOS
                        && location.getProductType() == productType));
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Collections.emptyList());

        InfrastructureSourceDiscovery result = provider.discoverSources(
                scope("uat", productType, resourceType));

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertEquals(NOW, result.getAttemptedAt());
        assertTrue(result.getSources().isEmpty());
        verify(resolver).discoverSources(any(InfrastructureConnectionQuery.class));
    }

    @ParameterizedTest(name = "Nacos keeps unsupported deep resource closed {0}")
    @MethodSource("nacosUnsupportedDeepResources")
    void trustedNacosRegistrationsRejectUnsupportedDeepResources(
            String description,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        NacosCatalogSourceRegistration registration = validRegistration();
        registration.setAllowedProducts(Collections.singleton(productType));
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", registration));

        InfrastructureSourceDiscovery result = provider.discoverSources(
                scope("uat", productType, resourceType));

        assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
        assertTrue(result.getSources().isEmpty());
        verifyNoInteractions(resolver);
    }

    @Test
    void mixedValidAndInvalidScopeFiltersCannotWidenRegistration() {
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        aliases.add("nacos-a");
        aliases.add(null);
        InfrastructureScanScope invalid = InfrastructureScanScope.builder()
                .environment("uat")
                .providerTypes(Collections.singleton(InfrastructureProviderType.NACOS))
                .productTypes(Collections.singleton(InfrastructureProductType.MYSQL))
                .requestedResourceTypes(Collections.singleton(
                        io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.singleton("cn-test-1"))
                .registrationAliases(aliases)
                .build();

        InfrastructureSourceDiscovery result = provider.discoverSources(invalid);

        assertTrue(result.getSources().isEmpty());
        verifyNoInteractions(resolver);
    }

    @Test
    void productionFailsBeforeResolverDiscovery() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> provider.discoverSources(scope("prod")));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                exception.getErrorCode());
        verifyNoInteractions(resolver);
    }

    @Test
    void registryRejectsDuplicatesAndExposesImmutableExactTypesOnly() {
        InfrastructureSourceProvider duplicate = mock(InfrastructureSourceProvider.class);
        when(duplicate.providerType()).thenReturn(InfrastructureProviderType.NACOS);
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureSourceProviderRegistry(
                        Arrays.asList(provider, duplicate)));

        InfrastructureSourceProviderRegistry registry =
                new InfrastructureSourceProviderRegistry(Collections.singletonList(provider));
        assertEquals(provider, registry.require(InfrastructureProviderType.NACOS));
        assertEquals(Collections.singletonList(provider), registry.all());
        assertThrows(UnsupportedOperationException.class,
                () -> registry.all().add(duplicate));
        assertThrows(InfrastructureCatalogException.class,
                () -> registry.require(InfrastructureProviderType.ALIYUN));
        assertThrows(InfrastructureCatalogException.class,
                () -> registry.require(null));
    }

    private static Stream<Arguments> locatorMismatches() {
        return Stream.of(
                Arguments.of("region", mutation(locator -> copy(locator, 2, "cn-test-2"))),
                Arguments.of("mse", mutation(locator -> copy(locator, 3, "mse-b"))),
                Arguments.of("namespace id", mutation(locator -> copy(locator, 5, "ns-b"))),
                Arguments.of("namespace name", mutation(locator -> copy(locator, 6, "Namespace B"))),
                Arguments.of("group", mutation(locator -> copy(locator, 7, "OTHER_GROUP"))),
                Arguments.of("data id", mutation(locator -> copy(locator, 8, "mysql-b"))),
                Arguments.of("product", mutation(locator -> copy(locator, 11, "POSTGRESQL"))),
                Arguments.of("ordinary kafka", mutation(locator -> copy(locator, 11, "KAFKA"))),
                Arguments.of("ordinary elasticsearch", mutation(locator -> copy(locator, 11, "ELASTICSEARCH"))),
                Arguments.of("unknown product", mutation(locator -> copy(locator, 11, "UNKNOWN"))));
    }

    private static Stream<Arguments> nacosDatabaseDeepResources() {
        return Stream.of(
                Arguments.of("MYSQL DATABASE", InfrastructureProductType.MYSQL,
                        InfrastructureResourceType.DATABASE),
                Arguments.of("MYSQL TABLE", InfrastructureProductType.MYSQL,
                        InfrastructureResourceType.TABLE),
                Arguments.of("POSTGRESQL SCHEMA", InfrastructureProductType.POSTGRESQL,
                        InfrastructureResourceType.SCHEMA),
                Arguments.of("POSTGRESQL TABLE", InfrastructureProductType.POSTGRESQL,
                        InfrastructureResourceType.TABLE));
    }

    private static Stream<Arguments> nacosUnsupportedDeepResources() {
        return Stream.of(
                Arguments.of("KAFKA TOPIC", InfrastructureProductType.KAFKA,
                        InfrastructureResourceType.TOPIC),
                Arguments.of("KAFKA CONSUMER_GROUP", InfrastructureProductType.KAFKA,
                        InfrastructureResourceType.CONSUMER_GROUP),
                Arguments.of("ROCKETMQ TOPIC", InfrastructureProductType.ROCKETMQ,
                        InfrastructureResourceType.TOPIC),
                Arguments.of("ROCKETMQ CONSUMER_GROUP", InfrastructureProductType.ROCKETMQ,
                        InfrastructureResourceType.CONSUMER_GROUP),
                Arguments.of("ELASTICSEARCH INDEX", InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureResourceType.INDEX),
                Arguments.of("ELASTICSEARCH ALIAS", InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureResourceType.ALIAS),
                Arguments.of("ELASTICSEARCH DATA_STREAM", InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureResourceType.DATA_STREAM));
    }

    private static UnaryOperator<SourceLocator> mutation(UnaryOperator<SourceLocator> mutation) {
        return mutation;
    }

    private static InfrastructureScanScope scope(String environment) {
        return scope(environment, InfrastructureProductType.MYSQL,
                InfrastructureResourceType.INSTANCE);
    }

    private static InfrastructureScanScope scope(
            String environment,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        return scope(environment, productType, resourceType, "nacos-a");
    }

    private static InfrastructureScanScope scope(
            String environment,
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType,
            String registrationAlias) {
        return InfrastructureScanScope.builder()
                .environment(environment)
                .providerTypes(Collections.singleton(InfrastructureProviderType.NACOS))
                .productTypes(Collections.singleton(productType))
                .requestedResourceTypes(Collections.singleton(resourceType))
                .regionIds(Collections.singleton("cn-test-1"))
                .registrationAliases(Collections.singleton(registrationAlias))
                .build();
    }

    private static InfrastructureModuleProperties.NacosDataPlaneInstance dataPlaneRegistration(
            String environment) {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment(environment);
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test-1");
        registration.setInstanceId("mse-a1b2c3d4");
        registration.setInstanceName("qa-config-nacos");
        registration.setServerAddress(
                "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848");
        registration.setNamespaceIds(Collections.singletonList("qa"));
        return registration;
    }

    private static NacosCatalogSourceRegistration validRegistration() {
        NacosCatalogSourceRegistration registration = new NacosCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("uat");
        registration.setRegionId("cn-test-1");
        registration.setMseInstanceId("mse-a");
        registration.setNamespaceId("ns-a");
        registration.setNamespaceName("Namespace A");
        registration.setAllowedGroupDataIds(Collections.singletonMap(
                "DATABASE_GROUP", Collections.singleton("mysql-a")));
        registration.setAllowedProducts(Collections.singleton(InfrastructureProductType.MYSQL));
        return registration;
    }

    private static SourceLocator validLocator() {
        return locator(
                "cn-test-1", "mse-a", "ns-a", "Namespace A",
                "DATABASE_GROUP", "mysql-a", "MYSQL");
    }

    private static SourceLocator locator(
            String region,
            String mseInstanceId,
            String namespaceId,
            String namespaceName,
            String group,
            String dataId,
            String productType) {
        return new SourceLocator(
                "connection-a", "source-a", region, mseInstanceId, "Cluster Display",
                namespaceId, namespaceName, group, dataId, "properties", "DATABASE",
                productType);
    }

    private static SourceLocator copy(SourceLocator locator, int fieldIndex, String replacement) {
        String[] fields = {
                locator.getConnectionId(), locator.getConnectionSourceKey(), locator.getRegionId(),
                locator.getInstanceId(), locator.getInstanceName(), locator.getNamespaceId(),
                locator.getNamespace(), locator.getGroup(), locator.getDataId(),
                locator.getConfigFormat(), locator.getCategory(), locator.getProductType()
        };
        fields[fieldIndex] = replacement;
        return new SourceLocator(
                fields[0], fields[1], fields[2], fields[3], fields[4], fields[5],
                fields[6], fields[7], fields[8], fields[9], fields[10], fields[11]);
    }
}

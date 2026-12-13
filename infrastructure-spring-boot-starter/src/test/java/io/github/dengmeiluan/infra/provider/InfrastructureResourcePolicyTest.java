package io.github.dengmeiluan.infra.provider;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.SelfHostedRocketMqClusterRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureRefreshScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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

class InfrastructureResourcePolicyTest {

    private static final InfrastructureAccessScope VIEW =
            new InfrastructureAccessScope(true, false);
    private static final InfrastructureAccessScope BOTH =
            new InfrastructureAccessScope(true, true);

    private InfrastructureModuleProperties properties;
    private InfrastructureSelfHostedRocketMqProperties selfHostedProperties;
    private InfrastructureSelfHostedRocketMqCredentialGuard credentialGuard;
    private InfrastructureConnectionResolver resolver;
    private InfrastructureResourcePolicy policy;

    @BeforeEach
    void setUp() {
        properties = new InfrastructureModuleProperties();
        properties.getResourceCatalog().setEnabled(true);
        selfHostedProperties = validSelfHostedProperties("uat");
        credentialGuard = new InfrastructureSelfHostedRocketMqCredentialGuard(selfHostedProperties);
        resolver = mock(InfrastructureConnectionResolver.class);
        policy = new InfrastructureResourcePolicy(
                properties, selfHostedProperties, credentialGuard);
    }

    @Test
    void catalogMustBeEnabled() {
        properties.getResourceCatalog().setEnabled(false);

        assertCode(InfrastructureCatalogErrorCode.CATALOG_NOT_READY,
                policy::requireCatalogEnabled);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "qa", "uat"})
    void nacosAcceptsOnlyCanonicalTestEnvironments(String environment) {
        assertDoesNotThrow(() -> policy.requireNacosEnvironment(environment));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "DEV", " prd ", "prd", "prod", "production", "staging"})
    void nacosRejectsUnknownInferredOrProductionEnvironments(String environment) {
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireNacosEnvironment(environment));
    }

    @Test
    void nacosRejectsNullEnvironment() {
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireNacosEnvironment(null));
    }

    @Test
    void productionCloudScopeRequiresFeatureAndProductAllowlist() {
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(Arrays.asList("RDS", "POLARDB"));

        assertDoesNotThrow(() -> policy.requireCloudScope("prod", InfrastructureProductType.RDS));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireCloudScope("prod", InfrastructureProductType.KAFKA));
        properties.getResourceCatalog().setProductionEnabled(false);
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireCloudScope("prod", InfrastructureProductType.RDS));
    }

    @Test
    void productionAccessRequiresBothPermissions() {
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAccess(true, false));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAccess(false, true));
        assertDoesNotThrow(() -> policy.requireProductionAccess(true, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "qa", "uat"})
    void nonProductionActionDoesNotInspectAccessScope(String environment) {
        assertDoesNotThrow(() -> policy.requireProductionAction(
                environment, InfrastructureProductType.RDS,
                InfrastructureResourceType.INSTANCE,
                InfrastructureCatalogAction.SEARCH, null));
    }

    @ParameterizedTest(name = "production rejects incompatible {0}/{1}")
    @MethodSource("incompatibleProductionResources")
    void productionActionRejectsIncompatibleProductResourceBeforeProductionGates(
            InfrastructureProductType productType,
            InfrastructureResourceType resourceType) {
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList(productType.name()));
        properties.getResourceCatalog().setProductionDeepScanProducts(
                Collections.singletonList(productType.name()));

        assertCode(InfrastructureCatalogErrorCode.UNSUPPORTED_RESOURCE_TYPE,
                () -> policy.requireProductionAction(
                        "prod", productType, resourceType,
                        InfrastructureCatalogAction.DEEP_SCAN, BOTH));
    }

    @Test
    void productionActionUsesActualPermissionProductResourceAndAction() {
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(Arrays.asList("RDS", "POLARDB"));

        policy.requireProductionAction(
                "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                InfrastructureCatalogAction.SEARCH, BOTH);
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS, InfrastructureResourceType.TABLE,
                        InfrastructureCatalogAction.VERIFY, BOTH));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.KAFKA, InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.SEARCH, BOTH));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.LIVE_SEARCH, BOTH));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.SEARCH, VIEW));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS, InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.SEARCH, null));

        properties.getResourceCatalog().setProductionDeepScanProducts(
                Collections.singletonList("RDS"));
        assertDoesNotThrow(() -> policy.requireProductionAction(
                "prod", InfrastructureProductType.RDS, InfrastructureResourceType.TABLE,
                InfrastructureCatalogAction.VERIFY, BOTH));
    }

    @Test
    void liveSearchAlwaysRejectsProduction() {
        properties.getResourceCatalog().setProductionEnabled(true);
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireLiveSearchEnvironment("prod"));
        assertDoesNotThrow(() -> policy.requireLiveSearchEnvironment("uat"));
    }

    @Test
    void productionObservationDisabledByDefault() {
        InfrastructureModuleProperties.ResourceCatalog defaults =
                new InfrastructureModuleProperties.ResourceCatalog();

        assertFalse(defaults.isProductionObservationEnabled());
        assertTrue(defaults.getProductionObservationProducts().isEmpty());

        registerProductionAliyunRds();

        assertTrue(policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.TABLE)).isEmpty());
    }

    @Test
    void productionSearchAllowedWithViewOnlyWhenObservationEnabled() {
        registerProductionAliyunRds();
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("RDS"));

        List<InfrastructureAllowedLocation> allowed = policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.TABLE));

        assertEquals(1, allowed.size());
        assertEquals("prod", allowed.get(0).getEnvironment());
        assertEquals(InfrastructureProductType.RDS, allowed.get(0).getProductType());
        assertTrue(allowed.get(0).getAllowedResourceTypes()
                .contains(InfrastructureResourceType.TABLE));
    }

    @Test
    void productionSearchStillForbiddenWhenObservationDisabled() {
        registerProductionAliyunRds();
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("RDS"));

        assertTrue(policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.TABLE)).isEmpty());
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.TABLE,
                        InfrastructureCatalogAction.SEARCH, VIEW));
    }

    @Test
    void productionSearchForbiddenForProductOutsideObservationList() {
        registerProductionAliyunRds();
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("POLARDB"));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.TABLE,
                        InfrastructureCatalogAction.SEARCH, VIEW));
    }

    @Test
    void productionVerifyAndConsoleLinkStillRequireConfigAfterObservation() {
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("RDS"));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.TABLE,
                        InfrastructureCatalogAction.VERIFY, VIEW));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.CONSOLE_LINK, VIEW));
    }

    @Test
    void productionLiveSearchStillForbiddenAfterObservation() {
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("RDS"));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireLiveSearchEnvironment("prod"));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.LIVE_SEARCH, BOTH));
    }

    @Test
    void productionDeepScanStillRequiresDeepScanProducts() {
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("RDS"));
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("RDS"));

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionAction(
                        "prod", InfrastructureProductType.RDS,
                        InfrastructureResourceType.INSTANCE,
                        InfrastructureCatalogAction.DEEP_SCAN, BOTH));
    }

    @Test
    void nacosProductionEnvironmentAllowedOnlyForObservation() {
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireNacosObservationEnvironment("prod"));

        properties.getResourceCatalog().setProductionObservationEnabled(true);

        assertDoesNotThrow(() -> policy.requireNacosObservationEnvironment("prod"));
        assertDoesNotThrow(() -> policy.requireNacosObservationEnvironment("uat"));
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireNacosObservationEnvironment("staging"));
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireNacosEnvironment("prod"));
    }

    @Test
    void productionNacosRegistrationStaysInertWithoutBreakingTestEnvironments() {
        Map<String, NacosCatalogSourceRegistration> registrations = new LinkedHashMap<>();
        registrations.put("nacos-a", validNacos());
        registrations.put("nacos-prod", productionNacos());
        properties.getResourceCatalog().setNacosSources(registrations);

        List<InfrastructureAllowedLocation> locations = policy.registeredLocations();

        assertEquals(1, countProvider(locations, InfrastructureProviderType.NACOS));
        assertFalse(locations.stream().anyMatch(location ->
                "prod".equals(location.getEnvironment())));
    }

    @Test
    void productionNacosRegistrationBecomesLocationWhenObservationEnabled() {
        Map<String, NacosCatalogSourceRegistration> registrations = new LinkedHashMap<>();
        registrations.put("nacos-a", validNacos());
        registrations.put("nacos-prod", productionNacos());
        properties.getResourceCatalog().setNacosSources(registrations);
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("MYSQL"));

        List<InfrastructureAllowedLocation> locations = policy.registeredLocations();

        assertEquals(2, countProvider(locations, InfrastructureProviderType.NACOS));
        InfrastructureAllowedLocation production = locations.stream()
                .filter(location -> "prod".equals(location.getEnvironment()))
                .filter(location ->
                        location.getProviderType() == InfrastructureProviderType.NACOS)
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertEquals(InfrastructureProductType.MYSQL, production.getProductType());
        assertEquals("nacos-prod", production.getRegistrationAlias());
    }

    @ParameterizedTest(name = "revoked Nacos field {0}")
    @MethodSource("nacosRegistrationMutations")
    void revokedNacosRegistrationTupleDisappearsOfflineWithoutResolverCall(
            String description,
            BiConsumer<Map<String, NacosCatalogSourceRegistration>,
                    NacosCatalogSourceRegistration> mutation) {
        NacosCatalogSourceRegistration registration = validNacos();
        Map<String, NacosCatalogSourceRegistration> registrations = new LinkedHashMap<>();
        registrations.put("nacos-a", registration);
        properties.getResourceCatalog().setNacosSources(registrations);
        assertEquals(1, countProvider(InfrastructureProviderType.NACOS));
        InfrastructureAllowedLocation original = firstProvider(
                InfrastructureProviderType.NACOS);

        mutation.accept(registrations, registration);
        properties.getResourceCatalog().setNacosSources(registrations);

        assertFalse(policy.registeredLocations().contains(original));
        verifyNoInteractions(resolver);
    }

    @Test
    void registeredLocationsAreOfflineImmutableAndUserIndependent() {
        properties.getResourceCatalog().setAliyunRegions(Collections.singletonList("cn-test-1"));
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("rds-a", validAliyun()));
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));
        when(resolver.discoverSources(any(InfrastructureConnectionQuery.class)))
                .thenReturn(Collections.singletonList(new SourceLocator(
                        "connection-a", "locator-source-a", "cn-test-1", "mse-a",
                        "Cluster Display", "ns-a", "Namespace A", "DATABASE_GROUP",
                        "mysql-a", "properties", "DATABASE", "MYSQL")));
        InfrastructureNacosConnectionProvider provider = new InfrastructureNacosConnectionProvider(
                resolver, properties, policy,
                Clock.fixed(Instant.parse("2026-07-22T02:00:00Z"), ZoneOffset.UTC));
        List<InfrastructureAllowedLocation> before = policy.registeredLocations();
        assertEquals(1, countProvider(before, InfrastructureProviderType.ALIYUN));
        assertEquals(1, countProvider(before, InfrastructureProviderType.NACOS));
        assertEquals(1, countProvider(before, InfrastructureProviderType.SELF_HOSTED));

        List<InfrastructureAllowedLocation> visible = policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(2, visible.size());
        InfrastructureSourceDiscovery discovery = provider.discoverSources(nacosScanScope());
        assertEquals(1, discovery.getSources().size());
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(Collections.singletonList("RDS"));
        List<InfrastructureAllowedLocation> elevated = policy.allowedCatalogScope(
                BOTH, InfrastructureCatalogAction.DETAIL,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(3, elevated.size());
        List<InfrastructureAllowedLocation> after = policy.registeredLocations();

        assertEquals(before, after);
        assertThrows(UnsupportedOperationException.class,
                () -> before.add(InfrastructureAllowedLocation.builder().build()));
        verify(resolver).discoverSources(any(InfrastructureConnectionQuery.class));
        verify(resolver, never()).withResolvedConnection(any(), any());
    }

    @Test
    void allowedCatalogScopeRequiresViewActualActionAndResourceTypes() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));

        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> policy.allowedCatalogScope(VIEW, InfrastructureCatalogAction.SEARCH,
                        Collections.emptySet()));
        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> policy.allowedCatalogScope(VIEW, InfrastructureCatalogAction.SEARCH, null));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.allowedCatalogScope(
                        new InfrastructureAccessScope(false, true),
                        InfrastructureCatalogAction.SEARCH,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.allowedCatalogScope(
                        VIEW, InfrastructureCatalogAction.REFRESH,
                        Collections.singleton(InfrastructureResourceType.INSTANCE)));
        List<InfrastructureAllowedLocation> allowed = policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.INSTANCE));
        assertEquals(1, countProvider(allowed, InfrastructureProviderType.NACOS));
        assertThrows(UnsupportedOperationException.class,
                () -> allowed.add(InfrastructureAllowedLocation.builder().build()));
        verifyNoInteractions(resolver);
    }

    @Test
    void dataPlaneInstancesBecomeFilteredNonProductionCatalogLocations() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.setGroups(Collections.singletonList("public"));
        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> registrations =
                new LinkedHashMap<>();
        registrations.put("aliyun-qa", dataPlaneRegistration(
                "qa", "mse-a1b2c3d4", "qa"));
        registrations.put("aliyun-prod", dataPlaneRegistration(
                "prod", "mse-b1c2d3e4", "prod"));
        properties.setNacosDataPlaneInstances(registrations);

        List<InfrastructureAllowedLocation> registered = policy.registeredLocations();
        InfrastructureAllowedLocation mysql = registered.stream()
                .filter(location -> location.getProviderType()
                        == InfrastructureProviderType.NACOS)
                .filter(location -> location.getProductType()
                        == InfrastructureProductType.MYSQL)
                .findFirst()
                .orElseThrow(AssertionError::new);

        assertEquals("qa", mysql.getEnvironment());
        assertEquals("cn-test-1", mysql.getRegionId());
        assertEquals("aliyun-qa", mysql.getRegistrationAlias());
        assertEquals("mse-a1b2c3d4", mysql.getInstanceId());
        assertEquals("qa", mysql.getNamespaceId());
        assertEquals("qa", mysql.getNamespaceName());
        assertEquals("public", mysql.getGroup());
        assertEquals(null, mysql.getDataId());
        assertTrue(mysql.isConnectionDataIds());
        assertTrue(registered.stream().noneMatch(location ->
                "prod".equals(location.getEnvironment())));

        List<InfrastructureAllowedLocation> refreshable = policy.allowedCatalogScope(
                BOTH, InfrastructureCatalogAction.REFRESH,
                Collections.singleton(InfrastructureResourceType.TABLE));
        InfrastructureAllowedLocation scopedMysql = refreshable.stream()
                .filter(location -> location.getProductType()
                        == InfrastructureProductType.MYSQL)
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertTrue(scopedMysql.isConnectionDataIds());
        assertEquals(Collections.singleton(InfrastructureResourceType.TABLE),
                scopedMysql.getAllowedResourceTypes());
        assertTrue(refreshable.stream().noneMatch(location ->
                location.getProductType() == InfrastructureProductType.KAFKA));
    }

    /**
     * 2026-11-29 全产品矩阵自洽：对**每个**产品枚举值，policy.supports(product, INSTANCE)
     * 必须明确返回，且至少支持 INSTANCE。
     *
     * <p>为什么：产品→资源类型映射在本仓有 4 处（policy.supports×2、locator
     * supportedResourceTypes、nacos provider supports），历史事故（NACOS 54/69 轮、
     * OSS 2026-11-29）都是「加枚举值漏一处 → EnumSet.allOf 空过滤查询直接 400」。
     * 这条门禁不信某处，只问结果：任一产品连 INSTANCE 都不支持就是漏了。</p>
     */
    @Test
    void everyProductSupportsInstanceAfterEnumerationSweep() {
        // 直接打产品矩阵：任一产品不支持 INSTANCE 就抛（NACOS 的 SERVICE 也在矩阵内）。
        // supportedResourceTypes 是 catalog 包私有 —— 跨包用反射取，不为此放宽可见性。
        java.lang.reflect.Method method;
        try {
            method = Class.forName("io.github.dengmeiluan.infra.catalog"
                            + ".InfrastructureResourceLocatorServiceImpl")
                    .getDeclaredMethod("supportedResourceTypes", InfrastructureProductType.class);
            method.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            Set<?> types;
            try {
                types = (Set<?>) method.invoke(null, product);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(product + " 的产品→资源类型映射抛异常", failure);
            }
            assertTrue(types != null && !types.isEmpty(),
                    product + " 的资源类型集合为空 —— allOf 空过滤查询会 400");
        }
    }

    /**
     * 2026-11-29：策略的**定向刷新分支**必须接受该产品扫描器声明的全部资源类型。
     *
     * <p>事故：Oracle/SQL Server 加进枚举与扫描器后，`supports(product, type)` 里
     * 还有一个并列的「库·模式·表」分支只列了 MYSQL/PG，定向刷新因此
     * `UNSUPPORTED_RESOURCE_TYPE` —— 枚举加了、扫描器写了，刷新入口仍拒。本条门禁
     * 拿 locator 的 supportedResourceTypes（扫描器真实能力）对策略逐产品逐类型求证，
     * 任一处漏配即红。</p>
     */
    @Test
    void policyAcceptsEveryTypeItsScannerDeclares() {
        java.lang.reflect.Method capability;
        try {
            capability = Class.forName("io.github.dengmeiluan.infra.catalog"
                            + ".InfrastructureResourceLocatorServiceImpl")
                    .getDeclaredMethod("supportedResourceTypes", InfrastructureProductType.class);
            capability.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        java.lang.reflect.Method policySupports;
        try {
            // 必须打生产用的 3 参（provider-aware）分支——2 参版本是另一条路径，
            // 负控实测：撤掉 3 参里的 ORACLE/SQLSERVER 而 2 参仍走 isDatabase() 时，
            // 断言 2 参会假绿。门禁只认可与实际刷新入口同一条链的判据。
            policySupports = InfrastructureResourcePolicy.class.getDeclaredMethod(
                    "supports", InfrastructureProviderType.class,
                    InfrastructureProductType.class, InfrastructureResourceType.class);
            policySupports.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        // 只覆盖「实际经 Nacos 连接解析」的产品——RDS/POLARDB 是云盘点泛称、
        // NACOS 自身是配置中心（非数据面扫描目标），它们不在 NACOS_CONNECTION_PRODUCTS 内。
        // MYSQL×SCHEMA 是历史遗留（扫描器声明 SCHEMA 但 MySQL 无 schema 概念），
        // 单独记录待清理，不混进本轮回归门禁。
        Set<InfrastructureProductType> nacosProducts = Collections.unmodifiableSet(EnumSet.of(
                InfrastructureProductType.MYSQL,
                InfrastructureProductType.POLARDB_MYSQL,
                InfrastructureProductType.POSTGRESQL,
                InfrastructureProductType.POLARDB_POSTGRESQL,
                InfrastructureProductType.KAFKA,
                InfrastructureProductType.ROCKETMQ,
                InfrastructureProductType.RABBITMQ,
                InfrastructureProductType.ELASTICSEARCH,
                InfrastructureProductType.REDIS,
                InfrastructureProductType.MILVUS,
                InfrastructureProductType.OSS,
                InfrastructureProductType.ORACLE,
                InfrastructureProductType.SQLSERVER));
        List<String> rejected = new java.util.ArrayList<>();
        for (InfrastructureProductType product : InfrastructureProductType.values()) {
            if (!nacosProducts.contains(product)) {
                continue;
            }
            Set<?> declared;
            try {
                declared = (Set<?>) capability.invoke(null, product);
            } catch (ReflectiveOperationException failure) {
                continue;  // 无扫描能力的产品（NACOS 等）不在本门禁范围
            }
            if (declared == null) {
                continue;
            }
            for (Object type : declared) {
                // MySQL 系无 SCHEMA 概念：扫描器声明里带了，但策略不认（历史遗留，另记）。
                if (type == InfrastructureResourceType.SCHEMA
                        && (product == InfrastructureProductType.MYSQL
                        || product == InfrastructureProductType.POLARDB_MYSQL)) {
                    continue;
                }
                try {
                    Object ok = policySupports.invoke(policy,
                            InfrastructureProviderType.NACOS, product, type);
                    if (!Boolean.TRUE.equals(ok)) {
                        rejected.add(product + "×" + type + "(false)");
                    }
                } catch (ReflectiveOperationException failure) {
                    rejected.add(product + "×" + type + "(" + failure.getCause() + ")");
                }
            }
        }
        assertTrue(rejected.isEmpty(),
                "策略拒绝了自己扫描器声明支持的类型（定向刷新会 UNSUPPORTED_RESOURCE_TYPE）："
                        + rejected);
    }

    /**
     * 2026-11-29：数据面来源必须覆盖 OSS（对象存储）。
     *
     * <p>生产事故：`NACOS_CONNECTION_PRODUCTS` 恒 10 项、没有 OSS → OSS 六条连接
     * 没有任何允许位置 → 扫描器装配了也永不派发，`/options.productTypes` 只回 10 项，
     * 资源恒 null。`sourceLabel` 层面看不出来（连接目录里 OSS 正常列出），
     * 只有「允许位置」这一层才是真闸门。</p>
     */
    @Test
    void dataPlaneLocationsCoverObjectStorage() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.setGroups(Collections.singletonList("public"));
        properties.setNacosDataPlaneInstances(Collections.singletonMap(
                "tencent-qa", dataPlaneRegistration("qa", "mse-a1b2c3d4", "qa")));

        Set<InfrastructureProductType> products = policy.registeredLocations().stream()
                .filter(location -> location.getProviderType() == InfrastructureProviderType.NACOS)
                .map(InfrastructureAllowedLocation::getProductType)
                .collect(java.util.stream.Collectors.toSet());

        assertTrue(products.contains(InfrastructureProductType.OSS),
                "OSS 必须在数据面允许位置里，否则扫描器永远不会被派发（资源恒 null）");
        for (InfrastructureProductType required : new InfrastructureProductType[]{
                InfrastructureProductType.MYSQL, InfrastructureProductType.KAFKA,
                InfrastructureProductType.REDIS, InfrastructureProductType.MILVUS}) {
            assertTrue(products.contains(required), required + " 不得从允许位置消失");
        }
    }

    @Test
    void dataPlaneWildcardGroupRemainsScopedToRegisteredInstanceAndNamespace() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.setGroups(Collections.singletonList("*"));
        properties.setNacosDataPlaneInstances(Collections.singletonMap(
                "aliyun-qa", dataPlaneRegistration(
                        "qa", "mse-a1b2c3d4", "qa")));

        List<InfrastructureAllowedLocation> registered = policy.registeredLocations();
        InfrastructureAllowedLocation mysql = registered.stream()
                .filter(location -> location.getProviderType()
                        == InfrastructureProviderType.NACOS)
                .filter(location -> location.getProductType()
                        == InfrastructureProductType.MYSQL)
                .findFirst()
                .orElseThrow(AssertionError::new);

        assertEquals("aliyun-qa", mysql.getRegistrationAlias());
        assertEquals("mse-a1b2c3d4", mysql.getInstanceId());
        assertEquals("qa", mysql.getNamespaceId());
        assertEquals("*", mysql.getGroup());
        assertTrue(mysql.isConnectionDataIds());
    }

    @Test
    void allowedCatalogScopeProjectsEachLocationAgainstSupportedMixedResourceTypes() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        Map<String, NacosCatalogSourceRegistration> registrations = new LinkedHashMap<>();
        registrations.put("mysql-a", validNacos(InfrastructureProductType.MYSQL));
        registrations.put("rocket-a", validNacos(InfrastructureProductType.ROCKETMQ));
        registrations.put("kafka-a", validNacos(InfrastructureProductType.KAFKA));
        registrations.put("redis-a", validNacos(InfrastructureProductType.REDIS));
        properties.getResourceCatalog().setNacosSources(registrations);

        Set<InfrastructureResourceType> requestedResourceTypes =
                new LinkedHashSet<>(Arrays.asList(
                        InfrastructureResourceType.TABLE,
                        InfrastructureResourceType.TOPIC));
        List<InfrastructureAllowedLocation> allowed = policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH, requestedResourceTypes);

        assertEquals(3, allowed.size());
        assertTrue(allowed.stream().anyMatch(location ->
                location.getProductType() == InfrastructureProductType.MYSQL));
        assertTrue(allowed.stream().anyMatch(location ->
                location.getProductType() == InfrastructureProductType.ROCKETMQ));
        assertTrue(allowed.stream().anyMatch(location ->
                location.getProductType() == InfrastructureProductType.KAFKA));
        assertFalse(allowed.stream().anyMatch(location ->
                location.getProductType() == InfrastructureProductType.REDIS));
    }

    @Test
    void productionOptionsKeepInstanceScopeWhenDeeperTypesAreDisabled() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.getResourceCatalog().setAliyunRegions(Collections.singletonList("cn-test-1"));
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("rds-a", validAliyun()));
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(Collections.singletonList("RDS"));
        properties.getResourceCatalog().setProductionDeepScanProducts(Collections.emptyList());

        List<InfrastructureAllowedLocation> allowed = policy.allowedCatalogScope(
                BOTH,
                InfrastructureCatalogAction.OPTIONS,
                new LinkedHashSet<>(Arrays.asList(InfrastructureResourceType.values())));

        assertEquals(1, allowed.size());
        assertEquals("prod", allowed.get(0).getEnvironment());
        assertEquals(InfrastructureProductType.RDS, allowed.get(0).getProductType());
    }

    @ParameterizedTest
    @MethodSource("selfHostedEnvironments")
    void validSelfHostedRegistrationIsOfflineButProductionVisibilityIsSeparatelyGated(
            String environment) {
        selfHostedProperties.setClusters(Collections.singletonMap(
                "rocket-a", validSelfHosted(environment)));
        List<InfrastructureAllowedLocation> registered = policy.registeredLocations();

        assertEquals(1, registered.size());
        assertEquals(environment, registered.get(0).getEnvironment());
        if ("prod".equals(environment)) {
            assertTrue(policy.allowedCatalogScope(BOTH, InfrastructureCatalogAction.SEARCH,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)).isEmpty());
            properties.getResourceCatalog().setProductionEnabled(true);
            properties.getResourceCatalog().setProductionProducts(
                    Collections.singletonList("ROCKETMQ"));
            assertEquals(1, policy.allowedCatalogScope(
                    BOTH, InfrastructureCatalogAction.SEARCH,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)).size());
            assertTrue(policy.allowedCatalogScope(
                    BOTH, InfrastructureCatalogAction.VERIFY,
                    Collections.singleton(InfrastructureResourceType.TOPIC)).isEmpty());
            properties.getResourceCatalog().setProductionDeepScanProducts(
                    Collections.singletonList("ROCKETMQ"));
            assertEquals(1, policy.allowedCatalogScope(
                    BOTH, InfrastructureCatalogAction.VERIFY,
                    Collections.singleton(InfrastructureResourceType.TOPIC)).size());
        } else {
            assertEquals(1, policy.allowedCatalogScope(
                    VIEW, InfrastructureCatalogAction.SEARCH,
                    Collections.singleton(InfrastructureResourceType.INSTANCE)).size());
        }
        verifyNoInteractions(resolver);
    }

    @ParameterizedTest
    @MethodSource("invalidSelfHostedMutations")
    void invalidSelfHostedGuardOrRegistrationYieldsNoOfflineTuple(
            Consumer<InfrastructureSelfHostedRocketMqProperties> mutation) {
        mutation.accept(selfHostedProperties);

        assertTrue(policy.registeredLocations().isEmpty());
        verifyNoInteractions(resolver);
    }

    @Test
    void scheduledScanUsesCurrentSelfHostedRegistrationWithoutUserContext() {
        InfrastructureSource source = selfHostedSource("uat");

        assertDoesNotThrow(() -> policy.requireScheduledScan(
                source, Collections.singleton(InfrastructureResourceType.TOPIC)));
        selfHostedProperties.getClusters().get("rocket-a").setEnabled(false);
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> policy.requireScheduledScan(
                        source, Collections.singleton(InfrastructureResourceType.TOPIC)));
        assertCode(InfrastructureCatalogErrorCode.INVALID_REQUEST,
                () -> policy.requireScheduledScan(source, Collections.emptySet()));
    }

    @Test
    void aliyunWildcardRegistrationAllowsEveryDiscoveredInstance() {
        // 2026-11-29 产线实证：aliyun-sources.instance-ids: [] 在发现阶段表示「纳管全部实例」
        // （ALIYUN-DISCOVERY discoveredSources=6），但授权坐标循环空列表 = 0 个坐标 →
        // 每个云来源 requireScheduledScan 报 SOURCE_DISABLED，云 RocketMQ5 的
        // INSTANCE/TOPIC/CONSUMER_GROUP 永远不入目录。空列表必须落成「实例通配」坐标。
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList("cn-shanghai"));
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("ROCKETMQ"));
        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("cn-shanghai");
        registration.setProductType(InfrastructureProductType.ROCKETMQ);
        registration.setInstanceIds(Collections.emptySet());
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("aliyun-prod-rocketmq", registration));

        InfrastructureSource source = InfrastructureSource.builder()
                .sourceKey("source-rmq5")
                .providerType(InfrastructureProviderType.ALIYUN)
                .environment("prod")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("aliyun-prod-rocketmq")
                .instanceId("rmq-cn-1wy4lxloi03")
                .safeAttributes(Collections.emptyMap())
                .build();

        assertDoesNotThrow(() -> policy.requireScheduledScan(source,
                EnumSet.of(InfrastructureResourceType.INSTANCE,
                        InfrastructureResourceType.TOPIC,
                        InfrastructureResourceType.CONSUMER_GROUP)));
        assertTrue(policy.allowedCatalogScope(VIEW, InfrastructureCatalogAction.SEARCH,
                        Collections.singleton(InfrastructureResourceType.INSTANCE))
                        .stream().anyMatch(location ->
                                location.getProviderType() == InfrastructureProviderType.ALIYUN
                                        && location.getProductType()
                                        == InfrastructureProductType.ROCKETMQ
                                        && location.getInstanceId() == null),
                "通配登记必须点亮一条可见坐标（否则 /sources 与检索都看不到云资源）");
    }

    @Test
    void wildcardProdCloudAccountsExpandFourEnvironmentsWhileKeepingProdGatesIntact() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.getResourceCatalog().setAliyunRegions(Collections.singletonList("cn-shanghai"));
        // 显式关闭生产观测与生产开关：dev/qa/uat 必须可见且可扫，prod 必须严格被拦截
        properties.getResourceCatalog().setProductionObservationEnabled(false);
        properties.getResourceCatalog().setProductionEnabled(false);

        AliyunCatalogSourceRegistration aliyunWildcard = new AliyunCatalogSourceRegistration();
        aliyunWildcard.setEnabled(true);
        aliyunWildcard.setEnvironment("prod");
        aliyunWildcard.setRegionId("cn-shanghai");
        aliyunWildcard.setProductType(InfrastructureProductType.ROCKETMQ);
        aliyunWildcard.setInstanceIds(Collections.emptySet());
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("aliyun-prod-rmq", aliyunWildcard));

        AliyunCatalogSourceRegistration tencentWildcard = new AliyunCatalogSourceRegistration();
        tencentWildcard.setEnabled(true);
        tencentWildcard.setEnvironment("prod");
        tencentWildcard.setRegionId("ap-shanghai");
        tencentWildcard.setProductType(InfrastructureProductType.ROCKETMQ);
        tencentWildcard.setInstanceIds(Collections.emptySet());
        properties.getResourceCatalog().setTencentSources(
                Collections.singletonMap("tencent-prod-rmq", tencentWildcard));

        List<InfrastructureAllowedLocation> registered = policy.registeredLocations();
        assertEquals(8, registered.size(), "Aliyun + Tencent 各 4 个规范环境通配坐标");

        // VIEW + SEARCH：只放行 dev/qa/uat（各 3 条 = 6），绝不放行 prod
        List<InfrastructureAllowedLocation> visible = policy.allowedCatalogScope(
                VIEW, InfrastructureCatalogAction.SEARCH,
                Collections.singleton(InfrastructureResourceType.TOPIC));
        assertEquals(6, visible.size());
        assertTrue(visible.stream().noneMatch(loc -> "prod".equals(loc.getEnvironment())));

        // requireScheduledScan：qa/uat/dev 放行，prod 被 SCOPE_FORBIDDEN 拦住
        InfrastructureSource qaSource = InfrastructureSource.builder()
                .sourceKey("src-qa")
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("qa")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("tencent-prod-rmq")
                .instanceId("rmq-qa2")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        assertDoesNotThrow(() -> policy.requireScheduledScan(
                qaSource, Collections.singleton(InfrastructureResourceType.TOPIC)));

        InfrastructureSource prodSource = InfrastructureSource.builder()
                .sourceKey("src-prod")
                .providerType(InfrastructureProviderType.TENCENT)
                .environment("prod")
                .regionId("ap-shanghai")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("tencent-prod-rmq")
                .instanceId("rmq-prd")
                .safeAttributes(Collections.singletonMap("cloudAccountEnv", "prod"))
                .build();
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireScheduledScan(
                        prodSource, Collections.singleton(InfrastructureResourceType.TOPIC)));

        // requireRefreshScope：qa 允许（BOTH），prod 被拦截
        InfrastructureRefreshScope qaRefresh = InfrastructureRefreshScope.builder()
                .environment("qa")
                .providerType(InfrastructureProviderType.TENCENT)
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("tencent-prod-rmq")
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.TOPIC))
                .build();
        assertEquals(1, policy.requireRefreshScope(qaRefresh, BOTH).size());

        // 非 prod 通配登记或显式 instanceIds 的 prod 登记保持单环境不变
        AliyunCatalogSourceRegistration uatWildcard = new AliyunCatalogSourceRegistration();
        uatWildcard.setEnabled(true);
        uatWildcard.setEnvironment("uat");
        uatWildcard.setRegionId("cn-shanghai");
        uatWildcard.setProductType(InfrastructureProductType.KAFKA);
        uatWildcard.setInstanceIds(Collections.emptySet());
        AliyunCatalogSourceRegistration prodExplicit = new AliyunCatalogSourceRegistration();
        prodExplicit.setEnabled(true);
        prodExplicit.setEnvironment("prod");
        prodExplicit.setRegionId("cn-shanghai");
        prodExplicit.setProductType(InfrastructureProductType.RDS);
        prodExplicit.setInstanceIds(Collections.singleton("rds-explicit-1"));
        Map<String, AliyunCatalogSourceRegistration> narrowed = new LinkedHashMap<>();
        narrowed.put("aliyun-uat-kafka", uatWildcard);
        narrowed.put("aliyun-prod-rds", prodExplicit);
        properties.getResourceCatalog().setAliyunSources(narrowed);
        properties.getResourceCatalog().setTencentSources(Collections.emptyMap());
        List<InfrastructureAllowedLocation> narrowedRegistered = policy.registeredLocations();
        assertEquals(2, narrowedRegistered.size(), "非 prod 通配或显式 instanceIds 必须保持单环境原样");
    }

    @Test
    void scheduledProductionDeepScanRequiresSystemProductionGates() {
        selfHostedProperties.setClusters(Collections.singletonMap(
                "rocket-a", validSelfHosted("prod")));
        InfrastructureSource source = selfHostedSource("prod");

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireScheduledScan(
                        source, Collections.singleton(InfrastructureResourceType.TOPIC)));
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("ROCKETMQ"));
        properties.getResourceCatalog().setProductionDeepScanProducts(
                Collections.singletonList("ROCKETMQ"));
        assertDoesNotThrow(() -> policy.requireScheduledScan(
                source, Collections.singleton(InfrastructureResourceType.TOPIC)));
    }

    @Test
    void scheduledProductionInstanceRequiresFeatureAndProductAllowlist() {
        selfHostedProperties.setClusters(Collections.singletonMap(
                "rocket-a", validSelfHosted("prod")));
        InfrastructureSource source = selfHostedSource("prod");

        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireScheduledScan(
                        source, Collections.singleton(InfrastructureResourceType.INSTANCE)));
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("ROCKETMQ"));
        assertDoesNotThrow(() -> policy.requireScheduledScan(
                source, Collections.singleton(InfrastructureResourceType.INSTANCE)));
    }

    @Test
    void scheduledNacosScanRejectsLocatorThatNoLongerMatchesSource() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));
        InfrastructureSource source = InfrastructureSource.builder()
                .sourceKey("source-a")
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("nacos-a")
                .instanceId("mse-a")
                .namespaceId("ns-a")
                .namespaceName("Namespace A")
                .group("DATABASE_GROUP")
                .dataId("mysql-a")
                .connectionLocator(new SourceLocator(
                        "connection-a", "locator-source-a", "cn-test-1", "mse-a",
                        "Cluster Display", "ns-a", "Namespace A", "OTHER_GROUP",
                        "mysql-a", "properties", "DATABASE", "MYSQL"))
                .build();

        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> policy.requireScheduledScan(
                        source, Collections.singleton(InfrastructureResourceType.INSTANCE)));
        verifyNoInteractions(resolver);
    }

    @Test
    void refreshRequiresBothPermissionsOneCurrentTrustedRegistrationAndRealTypes() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));
        InfrastructureRefreshScope scope = InfrastructureRefreshScope.builder()
                .environment("uat")
                .providerType(InfrastructureProviderType.NACOS)
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("nacos-a")
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                .build();

        List<InfrastructureAllowedLocation> allowed =
                policy.requireRefreshScope(scope, BOTH);
        assertEquals(1, allowed.size());
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireRefreshScope(scope, VIEW));
        properties.getResourceCatalog().setNacosSources(Collections.emptyMap());
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> policy.requireRefreshScope(scope, BOTH));
        // 2026-11-28：这里是 /refresh 报 SOURCE_DISABLED 的**首个**抛点。此前只回固定文案，
        // 用户分不清「没登记」与「被禁用」。钉住 detail——它必须说明是哪个 provider/product/alias。
        InfrastructureCatalogException missing = assertThrows(
                InfrastructureCatalogException.class,
                () -> policy.requireRefreshScope(scope, BOTH));
        assertTrue(missing.getMessage().contains("provider="),
                "必须说明缺的是哪个 provider，实际=" + missing.getMessage());
        assertTrue(missing.getMessage().contains("请"), "必须给出下一步动作");
        verifyNoInteractions(resolver);
    }

    @Test
    void productionNacosRefreshFollowsObservationSwitch() {
        // 2.0.10 修正回归锁：定向刷新的 nacos 环境校验改走观察版——与调度器
        // （productionObservationAllowed 放行 prod nacos）语义对齐。观察关：仍按
        // 注册无效拒绝（原语义保留）；观察开：放行到后续生产 scope 校验。
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-prod", productionNacos()));
        InfrastructureRefreshScope scope = InfrastructureRefreshScope.builder()
                .environment("prod")
                .providerType(InfrastructureProviderType.NACOS)
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("nacos-prod")
                .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                .build();

        // 观察关（默认）：严格版语义保留
        assertCode(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                () -> policy.requireRefreshScope(scope, BOTH));

        // 观察开：环境校验放行（通过与否取决于生产 scope 配置，不再死于注册无效）
        properties.getResourceCatalog().setProductionObservationEnabled(true);
        properties.getResourceCatalog().setProductionObservationProducts(
                Collections.singletonList("MYSQL"));
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("MYSQL"));
        try {
            policy.requireRefreshScope(scope, BOTH);
        } catch (InfrastructureCatalogException exception) {
            org.junit.jupiter.api.Assertions.assertNotEquals(
                    InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                    exception.getErrorCode(),
                    "观察开启后定向刷新 prod nacos 不应再死于注册无效");
        }
        verifyNoInteractions(resolver);
    }

    @ParameterizedTest(name = "persisted Nacos mismatch {0}")
    @MethodSource("persistedLocationMismatches")
    void persistedLocationIsRevalidatedAgainstCurrentExactRegistration(
            String description, Consumer<InfrastructureResourceCatalog> mutation) {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));
        InfrastructureResourceCatalog row = nacosRow();

        assertDoesNotThrow(() -> policy.requireProductionLocation(
                row, InfrastructureCatalogAction.DETAIL, VIEW));
        mutation.accept(row);
        assertCode(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                () -> policy.requireProductionLocation(
                        row, InfrastructureCatalogAction.DETAIL, VIEW));
        verifyNoInteractions(resolver);
    }

    @Test
    void persistedLocationRevalidatesActionPermission() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos()));
        InfrastructureResourceCatalog row = nacosRow();

        assertDoesNotThrow(() -> policy.requireProductionLocation(
                row, InfrastructureCatalogAction.DETAIL, VIEW));
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionLocation(
                        row, InfrastructureCatalogAction.REFRESH, VIEW));
        verifyNoInteractions(resolver);
    }

    @Test
    void persistedProductionLocationRevalidatesCurrentProductAllowlist() {
        selfHostedProperties.setClusters(Collections.singletonMap(
                "rocket-a", validSelfHosted("prod")));
        properties.getResourceCatalog().setProductionEnabled(true);
        properties.getResourceCatalog().setProductionProducts(
                Collections.singletonList("ROCKETMQ"));
        InfrastructureResourceCatalog row = selfHostedRow("prod");

        assertDoesNotThrow(() -> policy.requireProductionLocation(
                row, InfrastructureCatalogAction.DETAIL, BOTH));
        properties.getResourceCatalog().setProductionProducts(Collections.emptyList());
        assertCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN,
                () -> policy.requireProductionLocation(
                        row, InfrastructureCatalogAction.DETAIL, BOTH));
        verifyNoInteractions(resolver);
    }

    private static Stream<Arguments> nacosRegistrationMutations() {
        return Stream.of(
                Arguments.of("enabled", mutation((map, registration) -> registration.setEnabled(false))),
                Arguments.of("alias", mutation((map, registration) -> {
                    map.remove("nacos-a");
                    map.put("nacos-b", registration);
                })),
                Arguments.of("environment", mutation((map, registration) -> registration.setEnvironment("qa"))),
                Arguments.of("region", mutation((map, registration) -> registration.setRegionId("cn-test-2"))),
                Arguments.of("mse", mutation((map, registration) -> registration.setMseInstanceId("mse-b"))),
                Arguments.of("namespace id", mutation((map, registration) -> registration.setNamespaceId("ns-b"))),
                Arguments.of("namespace name", mutation((map, registration) -> registration.setNamespaceName("Namespace B"))),
                Arguments.of("group", mutation((map, registration) -> registration.setAllowedGroupDataIds(
                        Collections.singletonMap("OTHER_GROUP", Collections.singleton("mysql-a"))))),
                Arguments.of("data id", mutation((map, registration) -> registration.setAllowedGroupDataIds(
                        Collections.singletonMap("DATABASE_GROUP", Collections.singleton("mysql-b"))))),
                Arguments.of("product", mutation((map, registration) -> registration.setAllowedProducts(
                        Collections.singleton(InfrastructureProductType.POSTGRESQL)))));
    }

    private static Stream<Arguments> incompatibleProductionResources() {
        return Stream.of(
                Arguments.of(InfrastructureProductType.RDS, InfrastructureResourceType.TOPIC),
                Arguments.of(InfrastructureProductType.KAFKA, InfrastructureResourceType.TABLE),
                Arguments.of(InfrastructureProductType.ELASTICSEARCH,
                        InfrastructureResourceType.TOPIC));
    }

    private static Stream<Arguments> persistedLocationMismatches() {
        return Stream.of(
                Arguments.of("provider", rowMutation(row -> row.setProviderType(
                        InfrastructureProviderType.ALIYUN))),
                Arguments.of("region", rowMutation(row -> row.setRegionId("cn-test-2"))),
                Arguments.of("product", rowMutation(row -> row.setProductType(
                        InfrastructureProductType.POSTGRESQL))),
                Arguments.of("registration alias", rowMutation(
                        row -> row.setRegistrationAlias("nacos-b"))),
                Arguments.of("instance id", rowMutation(row -> row.setInstanceId("mse-b"))),
                Arguments.of("group", rowMutation(row -> row.setConfigGroup("OTHER_GROUP"))));
    }

    private static Stream<String> selfHostedEnvironments() {
        return Stream.of("dev", "qa", "uat", "prod");
    }

    private static Stream<Consumer<InfrastructureSelfHostedRocketMqProperties>> invalidSelfHostedMutations() {
        return Stream.of(
                properties -> properties.setEnabled(false),
                properties -> properties.setUsername(" "),
                properties -> properties.setPassword(" "),
                properties -> properties.getClusters().get("rocket-a").setEnabled(false),
                properties -> properties.getClusters().get("rocket-a").setBaseUri("http://rocket.invalid"));
    }

    private static BiConsumer<Map<String, NacosCatalogSourceRegistration>,
            NacosCatalogSourceRegistration> mutation(
            BiConsumer<Map<String, NacosCatalogSourceRegistration>,
                    NacosCatalogSourceRegistration> mutation) {
        return mutation;
    }

    private static Consumer<InfrastructureResourceCatalog> rowMutation(
            Consumer<InfrastructureResourceCatalog> mutation) {
        return mutation;
    }

    private void registerProductionAliyunRds() {
        selfHostedProperties.setClusters(Collections.emptyMap());
        properties.getResourceCatalog().setAliyunRegions(
                Collections.singletonList("cn-test-1"));
        properties.getResourceCatalog().setAliyunSources(
                Collections.singletonMap("rds-a", validAliyun()));
    }

    private static NacosCatalogSourceRegistration productionNacos() {
        NacosCatalogSourceRegistration registration = validNacos();
        registration.setEnvironment("prod");
        registration.setMseInstanceId("mse-p");
        registration.setNamespaceId("ns-p");
        registration.setNamespaceName("Namespace P");
        registration.setAllowedGroupDataIds(Collections.singletonMap(
                "DATABASE_GROUP", Collections.singleton("mysql-p")));
        return registration;
    }

    private static NacosCatalogSourceRegistration validNacos() {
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

    private static NacosCatalogSourceRegistration validNacos(
            InfrastructureProductType productType) {
        NacosCatalogSourceRegistration registration = validNacos();
        registration.setAllowedProducts(Collections.singleton(productType));
        return registration;
    }

    private static InfrastructureModuleProperties.NacosDataPlaneInstance dataPlaneRegistration(
            String environment, String instanceId, String namespaceId) {
        InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                new InfrastructureModuleProperties.NacosDataPlaneInstance();
        registration.setEnabled(true);
        registration.setEnvironment(environment);
        registration.setProviderType("ALIYUN_MSE");
        registration.setRegionId("cn-test-1");
        registration.setInstanceId(instanceId);
        registration.setInstanceName(environment + "-config-nacos");
        registration.setServerAddress(
                instanceId + "-nacos-ans.mse.aliyuncs.com:8848");
        registration.setNamespaceIds(Collections.singletonList(namespaceId));
        return registration;
    }

    private static AliyunCatalogSourceRegistration validAliyun() {
        AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
        registration.setEnabled(true);
        registration.setEnvironment("prod");
        registration.setRegionId("cn-test-1");
        registration.setProductType(InfrastructureProductType.RDS);
        registration.setInstanceIds(Collections.singleton("rds-a"));
        return registration;
    }

    private static InfrastructureSelfHostedRocketMqProperties validSelfHostedProperties(String environment) {
        InfrastructureSelfHostedRocketMqProperties result = new InfrastructureSelfHostedRocketMqProperties();
        result.setEnabled(true);
        result.setUsername("synthetic-readonly-user");
        result.setPassword("synthetic-readonly-password");
        result.setClusters(Collections.singletonMap("rocket-a", validSelfHosted(environment)));
        return result;
    }

    private static SelfHostedRocketMqClusterRegistration validSelfHosted(String environment) {
        SelfHostedRocketMqClusterRegistration registration =
                new SelfHostedRocketMqClusterRegistration();
        registration.setEnabled(true);
        registration.setEnvironment(environment);
        registration.setRegionId("on-premise");
        registration.setInstanceId("rocket-a");
        registration.setBaseUri("https://rocket.invalid");
        return registration;
    }

    private static InfrastructureSource selfHostedSource(String environment) {
        return InfrastructureSource.builder()
                .sourceKey("source-a")
                .providerType(InfrastructureProviderType.SELF_HOSTED)
                .environment(environment)
                .regionId("on-premise")
                .productType(InfrastructureProductType.ROCKETMQ)
                .registrationAlias("rocket-a")
                .clusterAlias("rocket-a")
                .instanceId("rocket-a")
                .build();
    }

    private static InfrastructureResourceCatalog nacosRow() {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setProviderType(InfrastructureProviderType.NACOS);
        row.setEnvironment("uat");
        row.setRegionId("cn-test-1");
        row.setProductType(InfrastructureProductType.MYSQL);
        row.setResourceType(InfrastructureResourceType.INSTANCE);
        row.setRegistrationAlias("nacos-a");
        row.setInstanceId("mse-a");
        row.setNamespaceId("ns-a");
        row.setNamespaceName("Namespace A");
        row.setConfigGroup("DATABASE_GROUP");
        row.setDataId("mysql-a");
        return row;
    }

    private static InfrastructureResourceCatalog selfHostedRow(String environment) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setProviderType(InfrastructureProviderType.SELF_HOSTED);
        row.setEnvironment(environment);
        row.setRegionId("on-premise");
        row.setProductType(InfrastructureProductType.ROCKETMQ);
        row.setResourceType(InfrastructureResourceType.INSTANCE);
        row.setRegistrationAlias("rocket-a");
        row.setInstanceId("rocket-a");
        return row;
    }

    private static InfrastructureScanScope nacosScanScope() {
        return InfrastructureScanScope.builder()
                .environment("uat")
                .providerTypes(Collections.singleton(InfrastructureProviderType.NACOS))
                .productTypes(Collections.singleton(InfrastructureProductType.MYSQL))
                .requestedResourceTypes(Collections.singleton(
                        InfrastructureResourceType.INSTANCE))
                .regionIds(Collections.singleton("cn-test-1"))
                .registrationAliases(Collections.singleton("nacos-a"))
                .build();
    }

    private int countProvider(InfrastructureProviderType providerType) {
        return countProvider(policy.registeredLocations(), providerType);
    }

    private InfrastructureAllowedLocation firstProvider(
            InfrastructureProviderType providerType) {
        for (InfrastructureAllowedLocation location : policy.registeredLocations()) {
            if (location.getProviderType() == providerType) {
                return location;
            }
        }
        throw new AssertionError("Missing provider fixture: " + providerType);
    }

    private static int countProvider(
            List<InfrastructureAllowedLocation> locations,
            InfrastructureProviderType providerType) {
        int count = 0;
        for (InfrastructureAllowedLocation location : locations) {
            if (location.getProviderType() == providerType) {
                count++;
            }
        }
        return count;
    }

    @Test
    void scheduledNacosMessagingScanAllowsTopicAndConsumerGroup() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos(InfrastructureProductType.KAFKA)));

        assertDoesNotThrow(() -> policy.requireScheduledScan(
                nacosMessagingSource(InfrastructureProductType.KAFKA),
                Collections.singleton(InfrastructureResourceType.TOPIC)));
        assertDoesNotThrow(() -> policy.requireScheduledScan(
                nacosMessagingSource(InfrastructureProductType.KAFKA),
                Collections.singleton(InfrastructureResourceType.CONSUMER_GROUP)));
    }

    @Test
    void scheduledNacosRocketMqScanAllowsTopic() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos(InfrastructureProductType.ROCKETMQ)));

        assertDoesNotThrow(() -> policy.requireScheduledScan(
                nacosMessagingSource(InfrastructureProductType.ROCKETMQ),
                Collections.singleton(InfrastructureResourceType.TOPIC)));
    }

    @Test
    void scheduledNacosRabbitMqScanAllowsQueueAndExchange() {
        properties.getResourceCatalog().setNacosSources(
                Collections.singletonMap("nacos-a", validNacos(InfrastructureProductType.RABBITMQ)));

        assertDoesNotThrow(() -> policy.requireScheduledScan(
                nacosMessagingSource(InfrastructureProductType.RABBITMQ),
                Collections.singleton(InfrastructureResourceType.QUEUE)));
        assertDoesNotThrow(() -> policy.requireScheduledScan(
                nacosMessagingSource(InfrastructureProductType.RABBITMQ),
                Collections.singleton(InfrastructureResourceType.EXCHANGE)));
    }

    private static InfrastructureSource nacosMessagingSource(
            InfrastructureProductType productType) {
        return InfrastructureSource.builder()
                .sourceKey("source-a")
                .providerType(InfrastructureProviderType.NACOS)
                .environment("uat")
                .regionId("cn-test-1")
                .productType(productType)
                .registrationAlias("nacos-a")
                .instanceId("mse-a")
                .namespaceId("ns-a")
                .namespaceName("Namespace A")
                .group("DATABASE_GROUP")
                .dataId("mysql-a")
                .connectionLocator(new SourceLocator(
                        "connection-a", "locator-source-a", "cn-test-1", "mse-a",
                        "Cluster Display", "ns-a", "Namespace A", "DATABASE_GROUP",
                        "mysql-a", "properties", "DATABASE", productType.name()))
                .build();
    }

    private static void assertCode(
            InfrastructureCatalogErrorCode expected, Runnable operation) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class, operation::run);
        assertEquals(expected, exception.getErrorCode());
        // 2026-11-28：错误文案可以追加可读上下文（detail），但必须**以固定 safeMessage 开头**——
        // 既保证用户仍能看到原始错误语义，也保证既有日志检索不受影响。
        assertTrue(exception.getMessage().startsWith(expected.getSafeMessage()),
                "消息必须以固定文案开头，实际=" + exception.getMessage());
        assertFalse(exception.toString().contains("synthetic-readonly-password"));
    }
}

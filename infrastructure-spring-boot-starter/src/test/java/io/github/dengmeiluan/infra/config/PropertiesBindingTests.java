package io.github.dengmeiluan.infra.config;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionConfiguration;
import java.util.concurrent.ExecutorService;

/**
 * PropertiesBindingTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructurePropertiesSecretSafetyTest
 * @see InfrastructureConfigCenterPropertiesTest
 * @see InfrastructureVerificationPropertiesTest
 */
@Suite
@SelectClasses({PropertiesBindingTests.InfrastructurePropertiesSecretSafetyTest.class, PropertiesBindingTests.InfrastructureConfigCenterPropertiesTest.class, PropertiesBindingTests.InfrastructureVerificationPropertiesTest.class})
public final class PropertiesBindingTests {
    private PropertiesBindingTests() {
    }

    // ──── InfrastructurePropertiesSecretSafetyTest ────

    static class InfrastructurePropertiesSecretSafetyTest {

        private final InfrastructureResourceIdentityValidator validator =
                new InfrastructureResourceIdentityValidator();

        @Test
        void catalogDefaultsAreClosedAndBounded() {
            InfrastructureModuleProperties.ResourceCatalog catalog =
                    new InfrastructureModuleProperties().getResourceCatalog();

            assertFalse(catalog.isEnabled());
            assertFalse(catalog.isProductionEnabled());
            assertEquals(Arrays.asList("RDS", "POLARDB"), catalog.getProductionProducts());
            assertTrue(catalog.getProductionDeepScanProducts().isEmpty());
            assertTrue(catalog.getAliyunRegions().isEmpty());
            assertTrue(catalog.getAliyunSources().isEmpty());
            assertTrue(catalog.getNacosSources().isEmpty());
            assertEquals(300_000, catalog.getScanFixedDelayMillis());
            // 2.0.370：墙钟 30→180——产线成功扫描实测 p99 21.7s，30s 墙在并发/大库下翻墙
            assertEquals(180, catalog.getScanTimeoutSeconds());
            assertEquals(5, catalog.getPerSourceTimeoutSeconds());
            assertEquals(4, catalog.getMaxConcurrentSources());
            assertEquals(20, catalog.getMaxLiveSearchSources());
            assertEquals(1_000_000, catalog.getMaxSearchGroups());
            assertEquals(10_000, catalog.getMaxResourcesPerSource());
        }

        @Test
        void registrationMapsAndNestedAllowlistsAreDefensivelyCopied() {
            InfrastructureModuleProperties.ResourceCatalog catalog = new InfrastructureModuleProperties.ResourceCatalog();
            AliyunCatalogSourceRegistration aliyun = validAliyun();
            NacosCatalogSourceRegistration nacos = validNacos();
            Map<String, AliyunCatalogSourceRegistration> aliyunSources = new LinkedHashMap<>();
            Map<String, NacosCatalogSourceRegistration> nacosSources = new LinkedHashMap<>();
            aliyunSources.put("rds-a", aliyun);
            nacosSources.put("nacos-a", nacos);
            catalog.setAliyunSources(aliyunSources);
            catalog.setNacosSources(nacosSources);

            aliyunSources.clear();
            nacosSources.clear();
            assertEquals(1, catalog.getAliyunSources().size());
            assertEquals(1, catalog.getNacosSources().size());
            assertThrows(UnsupportedOperationException.class,
                    () -> catalog.getAliyunSources().put("extra", validAliyun()));
            assertThrows(UnsupportedOperationException.class,
                    () -> catalog.getNacosSources().get("nacos-a")
                            .getAllowedGroupDataIds().put("extra", Collections.singleton("value")));
            assertThrows(UnsupportedOperationException.class,
                    () -> catalog.getNacosSources().get("nacos-a")
                            .getAllowedProducts().add(InfrastructureProductType.KAFKA));
        }

        @Test
        void secretBearingPropertiesAreIndependentAndSafeToString() {
            ConfigurationProperties rocketAnnotation =
                    InfrastructureSelfHostedRocketMqProperties.class.getAnnotation(ConfigurationProperties.class);
            ConfigurationProperties auditAnnotation =
                    InfrastructureAuditProperties.class.getAnnotation(ConfigurationProperties.class);
            InfrastructureSelfHostedRocketMqProperties rocket = new InfrastructureSelfHostedRocketMqProperties();
            rocket.setEnabled(true);
            rocket.setUsername("synthetic-user");
            rocket.setPassword("synthetic-password");
            SelfHostedRocketMqClusterRegistration cluster = validSelfHosted();
            cluster.setBaseUri("https://synthetic-cluster.invalid");
            rocket.setClusters(Collections.singletonMap("rocket-a", cluster));
            InfrastructureAuditProperties audit = new InfrastructureAuditProperties();
            audit.setHmacKey("synthetic-hmac-key");

            assertEquals("infrastructure.self-hosted-rocket-mq", rocketAnnotation.prefix());
            assertEquals("infrastructure.audit", auditAnnotation.prefix());
            assertFalse(rocket.toString().contains("synthetic-user"));
            assertFalse(rocket.toString().contains("synthetic-password"));
            assertFalse(rocket.toString().contains("synthetic-cluster.invalid"));
            assertFalse(audit.toString().contains("synthetic-hmac-key"));
            assertTrue(audit.toString().contains("configured=true"));
        }

        @Test
        void aliyunCredentialDomainsBindWithoutPlaintextGettersOrStringExposure() {
            ConfigurationProperties annotation = InfrastructureAliyunCredentialProperties.class
                    .getAnnotation(ConfigurationProperties.class);
            InfrastructureAliyunCredentialProperties properties =
                    new InfrastructureAliyunCredentialProperties();
            properties.getTest().setEnabled(true);
            properties.getTest().setAccessKeyId("synthetic-test-id");
            properties.getTest().setAccessKeySecret("synthetic-test-secret");
            properties.getProd().setEnabled(true);
            properties.getProd().setAccessKeyId("synthetic-prod-id");
            properties.getProd().setAccessKeySecret("synthetic-prod-secret");

            assertEquals("infrastructure.credential-domains", annotation.prefix());
            assertFalse(properties.toString().contains("synthetic-test-id"));
            assertFalse(properties.toString().contains("synthetic-test-secret"));
            assertFalse(properties.toString().contains("synthetic-prod-id"));
            assertFalse(properties.toString().contains("synthetic-prod-secret"));
            assertNoPlaintextGetter(InfrastructureAliyunCredentialProperties.Domain.class,
                    "getAccessKeyId", "getAccessKeySecret");
        }

        @Test
        void unconfiguredCredentialDomainErrorNamesTheDomainAndKeys() {
            // 2026-11-28：此前只回 SOURCE_DISABLED，调用方分不清「域没启用」还是「AK/SK 没填」。
            InfrastructureAliyunCredentialProperties properties =
                    new InfrastructureAliyunCredentialProperties();
            // prod 完全不配置
            InfrastructureCatalogException prod = org.junit.jupiter.api.Assertions.assertThrows(
                    InfrastructureCatalogException.class,
                    () -> properties.create(io.github.dengmeiluan.infra.security.AliyunCredentialDomain.PROD));
            assertTrue(prod.getMessage().contains("prod"), "必须点名是哪个域，实际=" + prod.getMessage());
            assertTrue(prod.getMessage().contains("infrastructure.credential-domains.prod"),
                    "必须给出配置键名，实际=" + prod.getMessage());

            // test 只填了 id 没填 secret，仍属未配置，且文案说明两个键都要非空
            properties.getTest().setEnabled(true);
            properties.getTest().setAccessKeyId("synthetic-test-id");
            InfrastructureCatalogException test = org.junit.jupiter.api.Assertions.assertThrows(
                    InfrastructureCatalogException.class,
                    () -> properties.create(io.github.dengmeiluan.infra.security.AliyunCredentialDomain.TEST));
            assertTrue(test.getMessage().contains("test"));
            assertTrue(test.getMessage().contains("access-key-secret"));
            // 文案不得回显密钥明文
            assertFalse(test.getMessage().contains("synthetic-test-id"));
        }

        @Test
        void registrationsCannotCarryPasswordOrTokenProperties() {
            assertNoSecretProperty(AliyunCatalogSourceRegistration.class);
            assertNoSecretProperty(NacosCatalogSourceRegistration.class);
            assertNoSecretProperty(SelfHostedRocketMqClusterRegistration.class);
        }

        @Test
        void validatesExactRegistrationIdentityAndRejectsNacosProduction() {
            InfrastructureModuleProperties.ResourceCatalog catalog = new InfrastructureModuleProperties.ResourceCatalog();
            catalog.setAliyunRegions(Collections.singletonList("cn-test-1"));
            catalog.setAliyunSources(Collections.singletonMap("rds-a", validAliyun()));
            catalog.setNacosSources(Collections.singletonMap("nacos-a", validNacos()));

            validator.validateCatalogRegistrations(catalog);

            NacosCatalogSourceRegistration prod = validNacos();
            prod.setEnvironment("prod");
            assertThrows(BizException.class, () -> validator.validateNacosRegistration("nacos-a", prod));
            SelfHostedRocketMqClusterRegistration selfHostedProd = validSelfHosted();
            selfHostedProd.setEnvironment("prod");
            validator.validateSelfHostedRegistration("rocket-a", selfHostedProd);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "", " ", "bad\u0001display", "bad\r\ndisplay",
                "https://catalog.invalid/name", "user:pass@catalog.invalid", "password=synthetic"
        })
        void rejectsUnsafeNacosNamespaceDisplayName(String namespaceName) {
            NacosCatalogSourceRegistration registration = validNacos();
            registration.setNamespaceName(namespaceName);

            assertThrows(BizException.class,
                    () -> validator.validateNacosRegistration("nacos-a", registration));
        }

        @Test
        void rejectsOverlongNacosNamespaceDisplayName() {
            NacosCatalogSourceRegistration registration = validNacos();
            registration.setNamespaceName(repeat('n', 257));

            assertThrows(BizException.class,
                    () -> validator.validateNacosRegistration("nacos-a", registration));
        }

        @ParameterizedTest
        @ValueSource(strings = {"DATABASE_*", "DATABASE_?", "?DATABASE_GROUP"})
        void rejectsEmbeddedWildcardInNacosGroup(String group) {
            NacosCatalogSourceRegistration registration = validNacos();
            registration.setAllowedGroupDataIds(
                    Collections.singletonMap(group, Collections.singleton("database-a")));

            assertThrows(BizException.class,
                    () -> validator.validateNacosRegistration("nacos-a", registration));
        }

        @ParameterizedTest
        @ValueSource(strings = {"database-*", "database-?", "?database-a"})
        void rejectsEmbeddedWildcardInNacosDataId(String dataId) {
            NacosCatalogSourceRegistration registration = validNacos();
            registration.setAllowedGroupDataIds(
                    Collections.singletonMap("DATABASE_GROUP", Collections.singleton(dataId)));

            assertThrows(BizException.class,
                    () -> validator.validateNacosRegistration("nacos-a", registration));
        }

        @Test
        void rejectsCanonicalDuplicateAliyunInstanceRegistrations() {
            String decomposed = Normalizer.normalize("rds-Caf\u00e9", Normalizer.Form.NFD);
            AliyunCatalogSourceRegistration first = validAliyun();
            first.setInstanceIds(Collections.singleton("rds-Caf\u00e9"));
            AliyunCatalogSourceRegistration second = validAliyun();
            second.setInstanceIds(Collections.singleton(" " + decomposed + " "));
            Map<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
            sources.put("rds-a", first);
            sources.put("rds-b", second);
            InfrastructureModuleProperties.ResourceCatalog catalog = new InfrastructureModuleProperties.ResourceCatalog();
            catalog.setAliyunRegions(Collections.singletonList("cn-test-1"));
            catalog.setAliyunSources(sources);

            assertThrows(BizException.class, () -> validator.validateCatalogRegistrations(catalog));
        }

        @Test
        void canonicalRegionAllowlistMatchesAndRejectsEquivalentDuplicates() {
            AliyunCatalogSourceRegistration registration = validAliyun();
            registration.setRegionId("cn-Caf\u00e9-1");
            String decomposed = Normalizer.normalize(" CN-Caf\u00e9-1 ", Normalizer.Form.NFD);
            InfrastructureModuleProperties.ResourceCatalog matching = new InfrastructureModuleProperties.ResourceCatalog();
            matching.setAliyunRegions(Collections.singletonList(decomposed));
            matching.setAliyunSources(Collections.singletonMap("rds-a", registration));

            assertDoesNotThrow(() -> validator.validateCatalogRegistrations(matching));

            InfrastructureModuleProperties.ResourceCatalog duplicate = new InfrastructureModuleProperties.ResourceCatalog();
            duplicate.setAliyunRegions(Arrays.asList("cn-Caf\u00e9-1", decomposed));
            assertThrows(BizException.class, () -> validator.validateCatalogRegistrations(duplicate));
        }

        @Test
        void rejectsCanonicalDuplicateNacosRegistrationTuple() {
            String decomposed = Normalizer.normalize("Caf\u00e9", Normalizer.Form.NFD);
            NacosCatalogSourceRegistration first = validNacos();
            first.setMseInstanceId("MSE-Caf\u00e9");
            first.setNamespaceId("Namespace-Caf\u00e9");
            first.setAllowedGroupDataIds(Collections.singletonMap(
                    "DATABASE_Caf\u00e9", Collections.singleton("database-Caf\u00e9")));
            NacosCatalogSourceRegistration second = validNacos();
            second.setMseInstanceId(" mse-" + decomposed + " ");
            second.setNamespaceId(" namespace-" + decomposed + " ");
            second.setAllowedGroupDataIds(Collections.singletonMap(
                    " database_" + decomposed + " ", Collections.singleton(" database-" + decomposed + " ")));
            Map<String, NacosCatalogSourceRegistration> sources = new LinkedHashMap<>();
            sources.put("nacos-a", first);
            sources.put("nacos-b", second);
            InfrastructureModuleProperties.ResourceCatalog catalog = new InfrastructureModuleProperties.ResourceCatalog();
            catalog.setNacosSources(sources);

            assertThrows(BizException.class, () -> validator.validateCatalogRegistrations(catalog));
        }

        @Test
        void canonicalNacosRegistrationMatchesExactAllowedLocation() {
            String decomposed = Normalizer.normalize("Caf\u00e9", Normalizer.Form.NFD);
            NacosCatalogSourceRegistration registration = validNacos();
            registration.setRegionId(" CN-Test-1 ");
            registration.setMseInstanceId(" MSE-Stable-A ");
            registration.setNamespaceId(" Namespace-" + decomposed + " ");
            registration.setNamespaceName(" Caf\u00e9 ");
            registration.setAllowedGroupDataIds(Collections.singletonMap(
                    " DATABASE_GROUP ", Collections.singleton(" Database-A ")));
            InfrastructureAllowedLocation location = InfrastructureAllowedLocation.builder()
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("uat")
                    .regionId("cn-test-1")
                    .productType(InfrastructureProductType.MYSQL)
                    .registrationAlias("nacos-a")
                    .instanceId("mse-stable-a")
                    .namespaceId("namespace-Caf\u00e9")
                    .namespaceName(decomposed)
                    .group("database_group")
                    .dataId("database-a")
                    .build();

            assertTrue(validator.matchesNacosLocation(" Nacos-A ", registration, location));
        }

        @Test
        void rejectsCanonicalDuplicateSelfHostedRegistrations() {
            SelfHostedRocketMqClusterRegistration first = validSelfHosted();
            first.setRegionId("On-Premise-Caf\u00e9");
            first.setInstanceId("Rocket-Caf\u00e9");
            SelfHostedRocketMqClusterRegistration second = validSelfHosted();
            second.setRegionId("on-premise-b");
            second.setInstanceId("rocket-b");
            Map<String, SelfHostedRocketMqClusterRegistration> duplicateAliases = new LinkedHashMap<>();
            duplicateAliases.put("Rocket-A", first);
            duplicateAliases.put(" rocket-a ", second);
            assertThrows(BizException.class,
                    () -> validator.validateSelfHostedRegistrations(duplicateAliases));

            String decomposedRegion = Normalizer.normalize(" on-premise-Caf\u00e9 ", Normalizer.Form.NFD);
            String decomposedInstance = Normalizer.normalize(" rocket-Caf\u00e9 ", Normalizer.Form.NFD);
            second.setRegionId(decomposedRegion);
            second.setInstanceId(decomposedInstance);
            Map<String, SelfHostedRocketMqClusterRegistration> duplicateProviderIdentity = new LinkedHashMap<>();
            duplicateProviderIdentity.put("rocket-a", first);
            duplicateProviderIdentity.put("rocket-b", second);
            assertThrows(BizException.class,
                    () -> validator.validateSelfHostedRegistrations(duplicateProviderIdentity));
        }

        @Test
        void exactNacosLocationStopsMatchingAfterAnyRegistrationIdentityMutation() {
            InfrastructureAllowedLocation location = InfrastructureAllowedLocation.builder()
                    .providerType(InfrastructureProviderType.NACOS)
                    .environment("uat")
                    .regionId("cn-test-1")
                    .productType(InfrastructureProductType.MYSQL)
                    .registrationAlias("nacos-a")
                    .instanceId("mse-stable-a")
                    .namespaceId("namespace-a")
                    .namespaceName("Namespace A")
                    .group("DATABASE_GROUP")
                    .dataId("database-a")
                    .build();
            assertTrue(validator.matchesNacosLocation("nacos-a", validNacos(), location));

            assertFalse(validator.matchesNacosLocation("changed", validNacos(), location));
            assertMutationDoesNotMatch(location, registration -> registration.setEnabled(false));
            assertMutationDoesNotMatch(location, registration -> registration.setEnvironment("qa"));
            assertMutationDoesNotMatch(location, registration -> registration.setRegionId("cn-test-2"));
            assertMutationDoesNotMatch(location, registration -> registration.setMseInstanceId("mse-stable-b"));
            assertMutationDoesNotMatch(location, registration -> registration.setNamespaceId("namespace-b"));
            assertMutationDoesNotMatch(location, registration -> registration.setNamespaceName("Namespace B"));
            assertMutationDoesNotMatch(location, registration -> registration.setAllowedGroupDataIds(
                    Collections.singletonMap("OTHER_GROUP", Collections.singleton("database-a"))));
            assertMutationDoesNotMatch(location, registration -> registration.setAllowedGroupDataIds(
                    Collections.singletonMap("DATABASE_GROUP", Collections.singleton("database-b"))));
            assertMutationDoesNotMatch(location, registration -> registration.setAllowedProducts(
                    Collections.singleton(InfrastructureProductType.POSTGRESQL)));
        }

        @Test
        void resourceCatalogHasNoConfigurableMissingThreshold() {
            for (Field field : InfrastructureModuleProperties.ResourceCatalog.class.getDeclaredFields()) {
                assertFalse(field.getName().toLowerCase().contains("missing"));
            }
            for (Method method : InfrastructureModuleProperties.ResourceCatalog.class.getDeclaredMethods()) {
                assertFalse(method.getName().toLowerCase().contains("missing"));
            }
        }

        private void assertMutationDoesNotMatch(
                InfrastructureAllowedLocation location,
                java.util.function.Consumer<NacosCatalogSourceRegistration> mutation) {
            NacosCatalogSourceRegistration registration = validNacos();
            mutation.accept(registration);
            assertFalse(validator.matchesNacosLocation("nacos-a", registration, location));
        }

        private static void assertNoSecretProperty(Class<?> type) {
            for (Field field : type.getDeclaredFields()) {
                String name = field.getName().toLowerCase();
                assertFalse(name.contains("password") || name.contains("token") || name.contains("secret"));
            }
            for (Method method : type.getDeclaredMethods()) {
                String name = method.getName().toLowerCase();
                assertFalse(name.contains("password") || name.contains("token") || name.contains("secret"));
            }
        }

        private static void assertNoPlaintextGetter(
                Class<?> type, String... forbiddenMethodNames) {
            Set<String> forbidden = new LinkedHashSet<>(Arrays.asList(forbiddenMethodNames));
            for (Method method : type.getMethods()) {
                assertFalse(forbidden.contains(method.getName()));
            }
        }

        private static AliyunCatalogSourceRegistration validAliyun() {
            AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
            registration.setEnabled(true);
            registration.setEnvironment("prod");
            registration.setRegionId("cn-test-1");
            registration.setProductType(InfrastructureProductType.RDS);
            registration.setInstanceIds(new LinkedHashSet<>(Collections.singleton("rds-stable-a")));
            return registration;
        }

        private static NacosCatalogSourceRegistration validNacos() {
            NacosCatalogSourceRegistration registration = new NacosCatalogSourceRegistration();
            registration.setEnabled(true);
            registration.setEnvironment("uat");
            registration.setRegionId("cn-test-1");
            registration.setMseInstanceId("mse-stable-a");
            registration.setNamespaceId("namespace-a");
            registration.setNamespaceName("Namespace A");
            Map<String, Set<String>> groupDataIds = new LinkedHashMap<>();
            groupDataIds.put("DATABASE_GROUP", new LinkedHashSet<>(Collections.singleton("database-a")));
            registration.setAllowedGroupDataIds(groupDataIds);
            registration.setAllowedProducts(new LinkedHashSet<>(Collections.singleton(InfrastructureProductType.MYSQL)));
            return registration;
        }

        private static SelfHostedRocketMqClusterRegistration validSelfHosted() {
            SelfHostedRocketMqClusterRegistration registration = new SelfHostedRocketMqClusterRegistration();
            registration.setEnabled(true);
            registration.setEnvironment("uat");
            registration.setRegionId("on-premise");
            registration.setInstanceId("rocket-instance-a");
            registration.setBaseUri("https://rocket.invalid");
            return registration;
        }

        private static String repeat(char value, int length) {
            char[] characters = new char[length];
            Arrays.fill(characters, value);
            return new String(characters);
        }
    }


    // ──── InfrastructureConfigCenterPropertiesTest ────

    static class InfrastructureConfigCenterPropertiesTest {

        @Test
        void defaultsToDisabledAndAllScope() {
            // 2026-11-13 用户确认：默认 ALL（打开就能看见所有命名空间的配置）；
            // 代价是 MSE 上新建的命名空间自动进入所有人视野——这是明确接受的风险，
            // 页面以常驻横幅把「范围=全部（含未登记）」说清楚。
            InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
            assertFalse(props.isEnabled());
            assertEquals(InfrastructureConfigCenterProperties.ConfigCenterScope.ALL, props.getScope());
            assertTrue(props.getNamespaces().isEmpty());
            assertTrue(props.getGroups().isEmpty());
        }

        @Test
        void nullCollectionsNeverEscapeAsNull() {
            InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
            props.setNamespaces(null);
            props.setGroups(null);
            assertNotNull(props.getNamespaces());
            assertNotNull(props.getGroups());
        }

        @Test
        void enabledRegisteredScopeWithoutNamespacesFailsFastAtStartup() {
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.getConfigCenter().setEnabled(true);
            // 默认已是 ALL，这里显式切回 REGISTERED 才谈得上「没登记」这个前提
            module.getConfigCenter().setScope(
                    InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED);
            IllegalStateException ex = assertThrows(IllegalStateException.class, module::validateConfigCenter);
            assertTrue(ex.getMessage().contains("infrastructure.config-center"));
        }

        @Test
        void enabledAllScopeNeedsNoRegistration() {
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            module.getConfigCenter().setEnabled(true);
            module.getConfigCenter().setScope(
                    InfrastructureConfigCenterProperties.ConfigCenterScope.ALL);
            module.validateConfigCenter();
        }

        @Test
        void registeredNamespacesAreEnoughToBoot() {
            InfrastructureModuleProperties module = new InfrastructureModuleProperties();
            InfrastructureConfigCenterProperties.Namespace ns =
                    new InfrastructureConfigCenterProperties.Namespace();
            ns.setNamespaceId("n-qa");
            ns.setNamespaceName("qa");
            module.getConfigCenter().setEnabled(true);
            module.getConfigCenter().setNamespaces(Collections.singletonList(ns));
            module.validateConfigCenter();
            assertEquals(1, module.getConfigCenter().getNamespaces().size());
        }

        @Test
        void groupsAreKeptInOrder() {
            InfrastructureConfigCenterProperties props = new InfrastructureConfigCenterProperties();
            props.setGroups(Arrays.asList("DEFAULT_GROUP", "ORDER_GROUP"));
            assertEquals(Arrays.asList("DEFAULT_GROUP", "ORDER_GROUP"), props.getGroups());
        }
    }


    // ──── InfrastructureVerificationPropertiesTest ────

    static class InfrastructureVerificationPropertiesTest {

        @Test
        void maskedSnapshotWorkspaceOutlivesShortSecretRevealWindow() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();

            assertEquals(300, properties.getCacheSeconds());
            assertEquals(30, properties.getRevealSeconds());
        }

        @Test
        void safeVerificationLimitsHaveClosedDefaults() {
            InfrastructureModuleProperties.Verification verification =
                    new InfrastructureModuleProperties().getVerification();

            assertEquals(2, verification.getMaxConcurrency());
            assertEquals(3, verification.getConnectTimeoutSeconds());
            assertEquals(5, verification.getOperationTimeoutSeconds());
            assertEquals(100, verification.getMaxSelectedRecords());
            assertEquals(24, verification.getAudit().getReuseHours());
            assertEquals(90, verification.getAudit().getRetentionDays());
            assertEquals(500, verification.getAudit().getCleanupBatchSize());
        }

        @Test
        void auditLifecycleRejectsUnsafeBounds() {
            InfrastructureModuleProperties.Verification.Audit audit =
                    new InfrastructureModuleProperties().getVerification().getAudit();

            audit.setReuseHours(0);
            assertThrows(IllegalArgumentException.class, audit::validate);
            audit.setReuseHours(24);
            audit.setRetentionDays(366);
            assertThrows(IllegalArgumentException.class, audit::validate);
            audit.setRetentionDays(90);
            audit.setCleanupBatchSize(5001);
            assertThrows(IllegalArgumentException.class, audit::validate);
        }

        @Test
        void verificationExecutorRejectsConcurrencyAboveTwo() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setMaxConcurrency(3);

            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionConfiguration()
                            .infrastructureVerificationExecutor(properties));
        }

        @Test
        void verificationExecutorUsesTheConfiguredSafeConcurrency() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setMaxConcurrency(1);
            ExecutorService executor = new InfrastructureConnectionConfiguration()
                    .infrastructureVerificationExecutor(properties);
            try {
                assertEquals(1, ((java.util.concurrent.ThreadPoolExecutor) executor)
                        .getMaximumPoolSize());
            } finally {
                executor.shutdownNow();
            }
        }
    }

}

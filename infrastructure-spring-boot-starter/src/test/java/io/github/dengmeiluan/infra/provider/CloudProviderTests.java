package io.github.dengmeiluan.infra.provider;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.config.AliyunCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureSourceDiscovery;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.provider.model.CloudNamedResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.config.NacosCatalogSourceRegistration;
import io.github.dengmeiluan.infra.config.InfrastructureSelfHostedRocketMqProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * CloudProviderTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureAliyunCloudInventoryProviderTest
 * @see InfrastructureNacosConnectionProviderTest
 */
@Suite
@SelectClasses({CloudProviderTests.InfrastructureAliyunCloudInventoryProviderTest.class, CloudProviderTests.InfrastructureNacosConnectionProviderTest.class})
public final class CloudProviderTests {
    private CloudProviderTests() {
    }

    // ──── InfrastructureAliyunCloudInventoryProviderTest ────

    static class InfrastructureAliyunCloudInventoryProviderTest {

        private static final Instant NOW = Instant.parse("2026-07-22T03:00:00Z");

        private InfrastructureModuleProperties properties;
        private FakeGateway gateway;
        private InfrastructureAliyunCloudInventoryProvider provider;

        @BeforeEach
        void setUp() {
            properties = new InfrastructureModuleProperties();
            properties.getResourceCatalog().setEnabled(true);
            properties.getResourceCatalog().setAliyunRegions(
                    Collections.singletonList("cn-hangzhou"));
            properties.getResourceCatalog().setAliyunSources(
                    Collections.singletonMap("rds-a", registration(
                            "uat", InfrastructureProductType.RDS, "rds-1")));
            gateway = new FakeGateway();
            provider = new InfrastructureAliyunCloudInventoryProvider(
                    gateway, properties, Clock.fixed(NOW, ZoneOffset.UTC),
                    new io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver() {
                        @Override
                        public java.util.List<io.github.dengmeiluan.infra.model.SourceLocator> discoverSources(
                                io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery query) {
                            return java.util.Collections.emptyList();
                        }

                        @Override
                        public <T> T withResolvedConnection(
                                io.github.dengmeiluan.infra.model.SourceLocator source,
                                java.util.function.Function<io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection, T> callback) {
                            return null;
                        }
                    });
        }

        @Test
        void defaultProductionProductsAreExactlyRdsAndPolarDb() {
            assertEquals(Arrays.asList("RDS", "POLARDB"),
                    new InfrastructureModuleProperties().getResourceCatalog().getProductionProducts());
        }

        @Test
        void emptyInstanceIdsManagesAllInstancesFoundByCloudApi() {
            // 2026-11-28：instanceIds 留空 = 纳管该产品全部实例。此前强制非空，导致新开实例
            // 永远不会被盘点来源发现，必须人工改配置才能纳入——这是「持续观察」的硬伤。
            gateway.instances.put(InfrastructureProductType.RDS, Arrays.asList(
                    instance("rds-1", "A", "RUNNING", "8.0", "s1", attrs("engine", "MYSQL")),
                    instance("rds-2", "B", "RUNNING", "8.0", "s1", attrs("engine", "MYSQL")),
                    instance("rds-3", "C", "RUNNING", "8.0", "s1", attrs("engine", "MYSQL"))));
            properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                    "rds-a", registration("uat", InfrastructureProductType.RDS)));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            Set<String> ids = new LinkedHashSet<>();
            for (InfrastructureSource source : result.getSources()) {
                ids.add(source.getInstanceId());
            }
            assertEquals(new LinkedHashSet<>(Arrays.asList("rds-1", "rds-2", "rds-3")), ids,
                    "空名单必须纳管云 API 枚举到的全部实例");
        }

        @Test
        void discoversOnlyExactEnabledStructuredRegistrationAndBuildsStableSourceKey() {
            gateway.instances.put(InfrastructureProductType.RDS, Arrays.asList(
                    instance("rds-1", "Primary RDS", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL")),
                    instance("rds-unregistered", "Other", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL"))));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureProviderType.ALIYUN, provider.providerType());
            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertEquals(NOW, result.getAttemptedAt());
            assertEquals(1, result.getSources().size());
            InfrastructureSource source = result.getSources().get(0);
            assertEquals("uat", source.getEnvironment());
            assertEquals("cn-hangzhou", source.getRegionId());
            assertEquals(InfrastructureProductType.RDS, source.getProductType());
            assertEquals("rds-a", source.getRegistrationAlias());
            assertEquals("rds-1", source.getInstanceId());
            assertEquals("Primary RDS", source.getInstanceName());
            assertEquals(new InfrastructureResourceKeyFactory().sourceKey(source),
                    source.getSourceKey());
            assertTrue(source.getSourceKey().matches("[0-9a-f]{64}"));
            assertEquals("RUNNING", source.getSafeAttributes().get("status"));
            assertEquals("MYSQL", source.getSafeAttributes().get("engine"));
            assertEquals("8.0", source.getSafeAttributes().get("engineVersion"));
            assertEquals("rds.mysql.s1", source.getSafeAttributes().get("instanceClass"));
            assertEquals(1, gateway.calls(InfrastructureProductType.RDS));
            assertEquals(Collections.singletonList("uat"), gateway.environments);
            assertFalse(source.getClass().getName().startsWith("com.aliyun."));
        }

        @Test
        void canonicalSdkInstanceIdMatchesAllowlistAndBuildsCanonicalSourceKey() {
            String canonicalId = "rds-caf\u00e9-1";
            String sdkId = Normalizer.normalize(
                    " RDS-Caf\u00e9-1 ", Normalizer.Form.NFD);
            properties.getResourceCatalog().setAliyunSources(
                    Collections.singletonMap("rds-a", registration(
                            "uat", InfrastructureProductType.RDS, canonicalId)));
            gateway.instances.put(InfrastructureProductType.RDS,
                    Collections.singletonList(instance(
                            sdkId, "Primary RDS", "RUNNING", "8.0",
                            "rds.mysql.s1", attrs("engine", "MYSQL"))));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertEquals(1, result.getSources().size());
            InfrastructureSource source = result.getSources().get(0);
            assertEquals(canonicalId, source.getInstanceId());
            InfrastructureSource expectedIdentity = InfrastructureSource.builder()
                    .providerType(InfrastructureProviderType.ALIYUN)
                    .environment("uat")
                    .regionId("cn-hangzhou")
                    .productType(InfrastructureProductType.RDS)
                    .registrationAlias("rds-a")
                    .instanceId(canonicalId)
                    .safeAttributes(Collections.emptyMap())
                    .build();
            assertEquals(new InfrastructureResourceKeyFactory().sourceKey(expectedIdentity),
                    source.getSourceKey());
        }

        @Test
        void invalidSdkInstanceIdsBecomeItemFailuresBeforeAllowlistFiltering() {
            List<String> invalidIds = Arrays.asList(
                    null,
                    "   ",
                    "https://evil.test/rds-1",
                    "token=synthetic-value",
                    "user:pass@example.test",
                    "rds-\u0000-bad",
                    String.join("", Collections.nCopies(257, "x")));
            List<Executable> assertions = new ArrayList<>();
            for (String invalidId : invalidIds) {
                assertions.add(() -> {
                    gateway.instances.put(InfrastructureProductType.RDS, Arrays.asList(
                            instance("rds-1", "Primary RDS", "RUNNING", "8.0",
                                    "rds.mysql.s1", attrs("engine", "MYSQL")),
                            instance(invalidId, "Unsafe ID", "RUNNING", "8.0",
                                    "rds.mysql.s1", attrs("engine", "MYSQL"))));

                    InfrastructureAliyunCloudInventoryProvider isolatedProvider =
                            new InfrastructureAliyunCloudInventoryProvider(
                                    gateway, properties, Clock.fixed(NOW, ZoneOffset.UTC), null);
                    InfrastructureSourceDiscovery result = isolatedProvider.discoverSources(scope(
                            "uat", InfrastructureProductType.RDS,
                            "cn-hangzhou", "rds-a"));

                    assertEquals(InfrastructureScanStatus.PARTIAL, result.getStatus());
                    assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                            result.getErrorCode());
                    assertEquals(1, result.getSources().size());
                    assertEquals("rds-1", result.getSources().get(0).getInstanceId());
                });
            }
            assertAll("each invalid SDK identity fails closed independently", assertions);
        }

        @Test
        void productionCallsOnlyExplicitlyEnabledProductionProducts() {
            Map<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
            sources.put("prod-rds", registration(
                    "prod", InfrastructureProductType.RDS, "rds-prod"));
            sources.put("prod-kafka", registration(
                    "prod", InfrastructureProductType.KAFKA, "kafka-prod"));
            properties.getResourceCatalog().setAliyunSources(sources);
            properties.getResourceCatalog().setProductionEnabled(true);
            properties.getResourceCatalog().setProductionProducts(
                    Collections.singletonList("RDS"));
            gateway.instances.put(InfrastructureProductType.RDS, Collections.singletonList(
                    instance("rds-prod", "Prod RDS", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL"))));
            gateway.instances.put(InfrastructureProductType.KAFKA, Collections.singletonList(
                    instance("kafka-prod", "Prod Kafka", "RUNNING", "3.6", "standard",
                            Collections.emptyMap())));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "prod", new LinkedHashSet<>(Arrays.asList(
                            InfrastructureProductType.RDS, InfrastructureProductType.KAFKA))));

            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertEquals(Collections.singletonList(InfrastructureProductType.RDS),
                    productTypes(result.getSources()));
            assertEquals(1, gateway.calls(InfrastructureProductType.RDS));
            assertEquals(0, gateway.calls(InfrastructureProductType.KAFKA));
            assertEquals(Collections.singletonList("prod"), gateway.environments);
        }

        @Test
        void productionKillSwitchPreventsAllSdkCalls() {
            properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                    "prod-rds", registration("prod", InfrastructureProductType.RDS, "rds-prod")));
            properties.getResourceCatalog().setProductionEnabled(false);

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "prod", InfrastructureProductType.RDS, "cn-hangzhou", "prod-rds"));

            assertEquals(InfrastructureScanStatus.SUCCESS, result.getStatus());
            assertTrue(result.getSources().isEmpty());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void invalidOrInferredEnvironmentFailsBeforeSdkCall() {
            for (String environment : Arrays.asList("", "production", "PROD", "prod-rds-1")) {
                properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                        "rds-a", registration(environment, InfrastructureProductType.RDS,
                                "prod-rds-1")));

                InfrastructureSourceDiscovery result = provider.discoverSources(
                        scope("uat", InfrastructureProductType.RDS,
                                "cn-hangzhou", "rds-a"));

                assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
                assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                        result.getErrorCode());
                assertEquals(0, gateway.totalCalls());
            }
        }

        @Test
        void duplicateCanonicalAliasesAndSourceKeysFailBeforeSdkCall() {
            Map<String, AliyunCatalogSourceRegistration> duplicates = new LinkedHashMap<>();
            duplicates.put("RDS-A", registration(
                    "uat", InfrastructureProductType.RDS, "rds-1"));
            duplicates.put(" rds-a ", registration(
                    "uat", InfrastructureProductType.RDS, "rds-1"));
            properties.getResourceCatalog().setAliyunSources(duplicates);

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void duplicateSourceKeyAcrossEnvironmentsFailsBeforeSdkCall() {
            Map<String, AliyunCatalogSourceRegistration> duplicates = new LinkedHashMap<>();
            duplicates.put("uat-rds", registration(
                    "uat", InfrastructureProductType.RDS, "rds-shared"));
            duplicates.put("prod-rds", registration(
                    "prod", InfrastructureProductType.RDS, "rds-shared"));
            properties.getResourceCatalog().setAliyunSources(duplicates);

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS,
                    "cn-hangzhou", "uat-rds"));

            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void unsupportedAliyunProductRegistrationFailsBeforeSdkCall() {
            properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                    "mysql-a", registration(
                            "uat", InfrastructureProductType.MYSQL, "mysql-1")));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.MYSQL,
                    "cn-hangzhou", "mysql-a"));

            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    result.getErrorCode());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void scopeAliasRegionAndProductCannotWidenRegistrations() {
            gateway.instances.put(InfrastructureProductType.RDS, Collections.singletonList(
                    instance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL"))));

            InfrastructureSourceDiscovery wrongAlias = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "other"));
            InfrastructureSourceDiscovery wrongRegion = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-beijing", "rds-a"));
            InfrastructureSourceDiscovery wrongProduct = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.KAFKA, "cn-hangzhou", "rds-a"));

            assertTrue(wrongAlias.getSources().isEmpty());
            assertTrue(wrongRegion.getSources().isEmpty());
            assertTrue(wrongProduct.getSources().isEmpty());
            assertEquals(0, gateway.totalCalls());
        }

        @Test
        void statusVersionAndSpecificationMustPassSafeValidator() {
            gateway.instances.put(InfrastructureProductType.RDS, Arrays.asList(
                    instance("rds-1", "Primary", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL")),
                    instance("rds-1", "Primary", "RUNNING", "8.0", "https://evil.test",
                            attrs("engine", "MYSQL"))));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureScanStatus.PARTIAL, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    result.getErrorCode());
            assertEquals(1, result.getSources().size());
            assertFalse(result.toString().contains("evil.test"));
        }

        @Test
        void oneProductFailureReturnsPartialWithoutRawException() {
            Map<String, AliyunCatalogSourceRegistration> sources = new LinkedHashMap<>();
            sources.put("rds-a", registration(
                    "uat", InfrastructureProductType.RDS, "rds-1"));
            sources.put("kafka-a", registration(
                    "uat", InfrastructureProductType.KAFKA, "kafka-1"));
            properties.getResourceCatalog().setAliyunSources(sources);
            gateway.failures.put(InfrastructureProductType.RDS,
                    new IllegalStateException("AccessKey=secret endpoint=https://private.test"));
            gateway.instances.put(InfrastructureProductType.KAFKA, Collections.singletonList(
                    instance("kafka-1", "Kafka", "RUNNING", "3.6", "standard",
                            Collections.emptyMap())));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", new LinkedHashSet<>(Arrays.asList(
                            InfrastructureProductType.RDS, InfrastructureProductType.KAFKA))));

            assertEquals(InfrastructureScanStatus.PARTIAL, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_PARTIAL,
                    result.getErrorCode());
            assertEquals(Collections.singletonList(InfrastructureProductType.KAFKA),
                    productTypes(result.getSources()));
            assertFalse(result.toString().contains("AccessKey"));
            assertFalse(result.toString().contains("private.test"));
        }

        @Test
        void allAttemptedProductsFailWithFixedFailedStatus() {
            gateway.failures.put(InfrastructureProductType.RDS,
                    new RuntimeException("raw sdk response"));

            InfrastructureSourceDiscovery result = provider.discoverSources(scope(
                    "uat", InfrastructureProductType.RDS, "cn-hangzhou", "rds-a"));

            assertEquals(InfrastructureScanStatus.FAILED, result.getStatus());
            assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISCOVERY_FAILED,
                    result.getErrorCode());
            assertTrue(result.getSources().isEmpty());
            assertFalse(result.toString().contains("raw sdk response"));
        }

        @Test
        void multiEnvProdWildcardAccountRoutesInstancesToTrueEnvAndReuses15sCache() {
            properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                    "aliyun-prod-kafka", registration("prod", InfrastructureProductType.KAFKA)));
            properties.getResourceCatalog().setProductionObservationEnabled(true);
            properties.getResourceCatalog().setProductionObservationProducts(
                    Collections.singletonList("KAFKA"));
            gateway.instances.put(InfrastructureProductType.KAFKA, Arrays.asList(
                    instance("alikafka-qa", "qa2-kafka-ali", "RUNNING", "2.2.0", "normal", Collections.emptyMap()),
                    instance("alikafka-uat", "uat2-kafka-ali", "RUNNING", "2.2.0", "normal", Collections.emptyMap()),
                    instance("alikafka-prd", "prd-kafka-ali", "RUNNING", "2.2.0", "normal", Collections.emptyMap())));

            java.util.concurrent.atomic.AtomicReference<Instant> clockRef =
                    new java.util.concurrent.atomic.AtomicReference<>(NOW);
            Clock mutableClock = new Clock() {
                @Override
                public java.time.ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(java.time.ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return clockRef.get();
                }
            };
            InfrastructureAliyunCloudInventoryProvider cachedProvider =
                    new InfrastructureAliyunCloudInventoryProvider(gateway, properties, mutableClock, null);

            InfrastructureSourceDiscovery qa = cachedProvider.discoverSources(
                    scope("qa", InfrastructureProductType.KAFKA, "cn-hangzhou", "aliyun-prod-kafka"));
            InfrastructureSourceDiscovery uat = cachedProvider.discoverSources(
                    scope("uat", InfrastructureProductType.KAFKA, "cn-hangzhou", "aliyun-prod-kafka"));
            InfrastructureSourceDiscovery prod = cachedProvider.discoverSources(
                    scope("prod", InfrastructureProductType.KAFKA, "cn-hangzhou", "aliyun-prod-kafka"));
            InfrastructureSourceDiscovery dev = cachedProvider.discoverSources(
                    scope("dev", InfrastructureProductType.KAFKA, "cn-hangzhou", "aliyun-prod-kafka"));

            assertEquals(1, qa.getSources().size());
            assertEquals("qa", qa.getSources().get(0).getEnvironment());
            assertEquals("prod", qa.getSources().get(0).getSafeAttributes().get("cloudAccountEnv"));
            assertEquals("alikafka-qa", qa.getSources().get(0).getInstanceId());

            assertEquals(1, uat.getSources().size());
            assertEquals("uat", uat.getSources().get(0).getEnvironment());
            assertEquals("alikafka-uat", uat.getSources().get(0).getInstanceId());

            assertEquals(1, prod.getSources().size());
            assertEquals("prod", prod.getSources().get(0).getEnvironment());
            assertEquals("alikafka-prd", prod.getSources().get(0).getInstanceId());

            // dev 过滤后为空但云 API 返回了实例 -> SUCCESS 而非 SOURCE_DISCOVERY_EMPTY
            assertEquals(InfrastructureScanStatus.SUCCESS, dev.getStatus());
            assertTrue(dev.getSources().isEmpty());

            // 连续 4 轮共享 15 秒账号级缓存，仅调 1 次云 listInstances API
            assertEquals(1, gateway.calls(InfrastructureProductType.KAFKA));
            assertEquals(Collections.singletonList("prod"), gateway.environments);

            // 15 秒后缓存过期触发新一轮云调用
            clockRef.set(NOW.plusSeconds(15));
            cachedProvider.discoverSources(
                    scope("qa", InfrastructureProductType.KAFKA, "cn-hangzhou", "aliyun-prod-kafka"));
            assertEquals(2, gateway.calls(InfrastructureProductType.KAFKA));
        }

        @Test
        void nonProdAccountNeverPromotesInstanceNamedPrdToProd() {
            properties.getResourceCatalog().setAliyunSources(Collections.singletonMap(
                    "uat-rds", registration("uat", InfrastructureProductType.RDS)));
            gateway.instances.put(InfrastructureProductType.RDS, Collections.singletonList(
                    instance("rds-1", "prd-looking-in-uat", "RUNNING", "8.0", "rds.mysql.s1",
                            attrs("engine", "MYSQL"))));

            InfrastructureSourceDiscovery uat = provider.discoverSources(
                    scope("uat", InfrastructureProductType.RDS, "cn-hangzhou", "uat-rds"));
            assertEquals(InfrastructureScanStatus.SUCCESS, uat.getStatus());
            assertEquals(1, uat.getSources().size());
            assertEquals("uat", uat.getSources().get(0).getEnvironment(),
                    "Fail-Closed 生产红线：非 prod 凭据域绝不允许因实例名含 prd 而提升为 prod");
        }

        private static List<InfrastructureProductType> productTypes(
                List<InfrastructureSource> sources) {
            List<InfrastructureProductType> result = new ArrayList<>();
            for (InfrastructureSource source : sources) {
                result.add(source.getProductType());
            }
            return result;
        }

        private static InfrastructureScanScope scope(
                String environment, InfrastructureProductType product,
                String region, String alias) {
            return InfrastructureScanScope.builder()
                    .environment(environment)
                    .providerTypes(Collections.singleton(InfrastructureProviderType.ALIYUN))
                    .productTypes(Collections.singleton(product))
                    .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                    .regionIds(Collections.singleton(region))
                    .registrationAliases(Collections.singleton(alias))
                    .build();
        }

        private static InfrastructureScanScope scope(
                String environment, Set<InfrastructureProductType> products) {
            return InfrastructureScanScope.builder()
                    .environment(environment)
                    .providerTypes(Collections.singleton(InfrastructureProviderType.ALIYUN))
                    .productTypes(products)
                    .requestedResourceTypes(Collections.singleton(InfrastructureResourceType.INSTANCE))
                    .regionIds(Collections.singleton("cn-hangzhou"))
                    .registrationAliases(Collections.emptySet())
                    .build();
        }

        private static AliyunCatalogSourceRegistration registration(
                String environment, InfrastructureProductType product, String... instanceIds) {
            AliyunCatalogSourceRegistration registration = new AliyunCatalogSourceRegistration();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setRegionId("cn-hangzhou");
            registration.setProductType(product);
            registration.setInstanceIds(new LinkedHashSet<>(Arrays.asList(instanceIds)));
            return registration;
        }

        private static CloudInfrastructureInstance instance(
                String id, String name, String status, String version,
                String specification, Map<String, String> attributes) {
            return new CloudInfrastructureInstance(
                    id, name, status, version, specification, attributes);
        }

        private static Map<String, String> attrs(String... values) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < values.length; index += 2) {
                result.put(values[index], values[index + 1]);
            }
            return result;
        }

        private static final class FakeGateway implements AliyunCloudInventoryGateway {
            private final Map<InfrastructureProductType, List<CloudInfrastructureInstance>> instances =
                    new EnumMap<>(InfrastructureProductType.class);
            private final Map<InfrastructureProductType, RuntimeException> failures =
                    new EnumMap<>(InfrastructureProductType.class);
            private final Map<InfrastructureProductType, Integer> counts =
                    new EnumMap<>(InfrastructureProductType.class);
            private final List<String> environments = new ArrayList<>();

            @Override
            public List<CloudInfrastructureInstance> listInstances(
                    String environment, String regionId, InfrastructureProductType productType) {
                environments.add(environment);
                counts.put(productType, calls(productType) + 1);
                RuntimeException failure = failures.get(productType);
                if (failure != null) {
                    throw failure;
                }
                return instances.getOrDefault(productType, Collections.emptyList());
            }

            @Override
            public Optional<CloudInfrastructureInstance> findInstance(
                    String environment, String regionId, InfrastructureProductType productType, String instanceId) {
                throw new AssertionError("provider discovery must use listInstances only");
            }

            @Override
            public List<CloudNamedResource> listKafkaTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("provider discovery must not deep scan");
            }

            @Override
            public List<CloudNamedResource> listKafkaConsumerGroups(String environment, String regionId, String instanceId) {
                throw new AssertionError("provider discovery must not deep scan");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("provider discovery must not verify resources");
            }

            @Override
            public Optional<CloudNamedResource> findKafkaConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("provider discovery must not verify resources");
            }

            @Override
            public List<CloudNamedResource> listRocketMqTopics(String environment, String regionId, String instanceId) {
                throw new AssertionError("provider discovery must not deep scan");
            }

            @Override
            public List<CloudNamedResource> listRocketMqConsumerGroups(
                    String environment, String regionId, String instanceId) {
                throw new AssertionError("provider discovery must not deep scan");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqTopic(
                    String environment, String regionId, String instanceId, String topicName) {
                throw new AssertionError("provider discovery must not verify resources");
            }

            @Override
            public Optional<CloudNamedResource> findRocketMqConsumerGroup(
                    String environment, String regionId, String instanceId, String groupName) {
                throw new AssertionError("provider discovery must not verify resources");
            }

            private int calls(InfrastructureProductType productType) {
                return counts.getOrDefault(productType, 0);
            }

            private int totalCalls() {
                int total = 0;
                for (Integer count : counts.values()) {
                    total += count;
                }
                return total;
            }
        }
    }


    // ──── InfrastructureNacosConnectionProviderTest ────

    static class InfrastructureNacosConnectionProviderTest {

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

}

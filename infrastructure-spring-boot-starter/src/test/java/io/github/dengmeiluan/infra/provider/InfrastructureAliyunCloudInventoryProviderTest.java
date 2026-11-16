package io.github.dengmeiluan.infra.provider;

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

class InfrastructureAliyunCloudInventoryProviderTest {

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

                InfrastructureSourceDiscovery result = provider.discoverSources(scope(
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

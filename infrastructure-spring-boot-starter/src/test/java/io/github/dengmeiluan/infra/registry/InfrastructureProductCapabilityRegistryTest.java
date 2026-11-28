package io.github.dengmeiluan.infra.registry;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionCapabilities;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCapabilityClassifier;
import io.github.dengmeiluan.infra.core.InfrastructureSecretCapabilities;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.core.InfrastructureSourceMetadata;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.ElasticsearchConnectionParser;
import io.github.dengmeiluan.infra.parser.InfrastructureConnectionParser;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.MilvusConnectionParser;
import io.github.dengmeiluan.infra.parser.RabbitMqConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import io.github.dengmeiluan.infra.parser.ServiceIntegrationConnectionParser;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureProductCapabilityRegistryTest {

    private static final Set<String> EXPECTED_PRODUCT_KEYS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                    "ORACLE", "SQLSERVER", "REDIS", "ELASTICSEARCH", "OSS", "MILVUS",
                    "NACOS", "KAFKA", "ROCKETMQ", "RABBITMQ", "CANAL", "KETTLEPACK",
                    "DINGTALK", "UNKNOWN")));

    private final InfrastructureProductCapabilityRegistry registry =
            new InfrastructureProductCapabilityRegistry();

    @Test
    void describesCoreProductsWithArchitectureAndProofKind() {
        InfrastructureProductDescriptor mysql = registry.describe("MYSQL");
        assertEquals("DATABASE", mysql.getArchitectureType());
        assertTrue(mysql.isDatabase());
        assertTrue(mysql.isParserSupported());
        assertTrue(mysql.isConnectivityVerifiable());
        assertEquals("SQL_CATALOG", mysql.getPermissionProofKind());

        InfrastructureProductDescriptor rabbitMq = registry.describe("RABBITMQ");
        assertEquals("MESSAGING", rabbitMq.getArchitectureType());
        assertFalse(rabbitMq.isDatabase());
        assertTrue(rabbitMq.isParserSupported());
        // 三百零二批：RABBITMQ 纳入 TCP 连通探针（Endpoint PRODUCTS 扩容配套）——
        // 可验证可用性；写权限证明仍为 ACL_METADATA 只读语义。
        assertTrue(rabbitMq.isConnectivityVerifiable());
        assertEquals("ACL_METADATA", rabbitMq.getPermissionProofKind());

        // 2026-11-29：OSS 纳入 TCP 端点探针（parser 已落 endpointHost/port）。
        // 此前这里 false，六条 OSS 连接恒「不适用」——「每条连接都要验证可靠性」落空。
        InfrastructureProductDescriptor oss = registry.describe("OSS");
        assertTrue(oss.isConnectivityVerifiable());
        assertEquals("UNVERIFIABLE", oss.getPermissionProofKind());

        InfrastructureProductDescriptor dingtalk = registry.describe("DINGTALK");
        assertEquals("INTEGRATION", dingtalk.getArchitectureType());
        assertFalse(dingtalk.isConnectivityVerifiable());
        assertEquals("UNVERIFIABLE", dingtalk.getPermissionProofKind());

        InfrastructureProductDescriptor nacos = registry.describe("NACOS");
        assertEquals("CONFIG_CENTER", nacos.getArchitectureType());
        assertFalse(nacos.isParserSupported());
        assertFalse(nacos.isConnectivityVerifiable());
        assertEquals("UNVERIFIABLE", nacos.getPermissionProofKind());
        assertTrue(nacos.getRevealFields().isEmpty());
        assertTrue(nacos.getCopyFormats().isEmpty());
    }

    @Test
    void permissionProofKindMappingIsCompleteAndNeverFakesProof() {
        Map<String, String> expectedProofKinds = new LinkedHashMap<>();
        for (String key : Arrays.asList(
                "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                "ORACLE", "SQLSERVER")) {
            expectedProofKinds.put(key, "SQL_CATALOG");
        }
        for (String key : Arrays.asList(
                "REDIS", "ELASTICSEARCH", "KAFKA", "ROCKETMQ", "RABBITMQ")) {
            expectedProofKinds.put(key, "ACL_METADATA");
        }
        for (String key : Arrays.asList(
                "OSS", "MILVUS", "NACOS", "CANAL", "KETTLEPACK", "DINGTALK", "UNKNOWN")) {
            expectedProofKinds.put(key, "UNVERIFIABLE");
        }
        assertEquals(expectedProofKinds.keySet(), registry.productKeys());
        for (Map.Entry<String, String> entry : expectedProofKinds.entrySet()) {
            assertEquals(entry.getValue(),
                    registry.describe(entry.getKey()).getPermissionProofKind(),
                    entry.getKey());
        }
        // Placeholder for the Task 6 service-level guarantee: until a real ACL
        // evaluator lands, only SQL_CATALOG descriptors may ever reach a proof
        // evaluator, so ACL_METADATA/UNVERIFIABLE products can never produce a
        // PROVEN_* fact through the SQL catalog evaluator.
        io.github.dengmeiluan.infra.security.InfrastructureSqlCatalogPermissionProofEvaluator
                sqlCatalogEvaluator =
                new io.github.dengmeiluan.infra.security.InfrastructureSqlCatalogPermissionProofEvaluator(
                        java.time.Duration.ofHours(24));
        for (String key : registry.productKeys()) {
            InfrastructureProductDescriptor descriptor = registry.describe(key);
            if (!"SQL_CATALOG".equals(descriptor.getPermissionProofKind())) {
                assertFalse(sqlCatalogEvaluator.supports(descriptor), key);
            }
        }
    }

    @Test
    void unknownDescriptorFailsSafeAndNeverThrows() {
        InfrastructureProductDescriptor unknown = registry.describe("UNKNOWN");
        assertEquals("UNKNOWN", unknown.getArchitectureType());
        assertFalse(unknown.isDatabase());
        assertFalse(unknown.isParserSupported());
        assertFalse(unknown.isConnectivityVerifiable());
        assertEquals("UNVERIFIABLE", unknown.getPermissionProofKind());
        assertTrue(unknown.getRevealFields().isEmpty());
        assertTrue(unknown.getCopyFormats().isEmpty());

        assertSame(unknown, registry.describeOrUnknown("bogus"));
        assertSame(unknown, registry.describeOrUnknown(null));
        assertSame(unknown, registry.describeOrUnknown("  "));
        assertThrows(IllegalArgumentException.class, () -> registry.describe("bogus"));
    }

    @Test
    void containsExactlyTheEighteenProductKeys() {
        assertEquals(EXPECTED_PRODUCT_KEYS, registry.productKeys());
        for (String key : EXPECTED_PRODUCT_KEYS) {
            assertTrue(registry.contains(key), key);
        }
        assertFalse(registry.contains("CUSTOM_PRODUCT"));
        assertFalse(registry.contains(null));
    }

    @Test
    void descriptorAllowlistsMatchSecretPolicyContract() {
        assertAllowlists("MYSQL",
                Collections.singletonList("password"),
                Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD",
                        "READ_WRITE_PROPERTIES"));
        assertAllowlists("POLARDB_POSTGRESQL",
                Collections.singletonList("password"),
                Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD",
                        "READ_WRITE_PROPERTIES"));
        assertAllowlists("REDIS",
                Collections.singletonList("password"),
                Arrays.asList("PASSWORD", "CONNECTION_URL"));
        assertAllowlists("ELASTICSEARCH",
                Arrays.asList("password", "apiKey"),
                Arrays.asList("PASSWORD", "API_KEY", "CONNECTION_PROPERTIES"));
        assertAllowlists("KAFKA",
                Collections.singletonList("password"),
                Arrays.asList("SASL_PASSWORD", "CLIENT_PROPERTIES"));
        assertAllowlists("ROCKETMQ",
                Arrays.asList("secretKey", "token"),
                Arrays.asList("SECRET_KEY", "CLIENT_PROPERTIES"));
        assertAllowlists("RABBITMQ",
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        assertAllowlists("ORACLE",
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        assertAllowlists("SQLSERVER",
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        assertAllowlists("CANAL",
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        assertAllowlists("KETTLEPACK",
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        assertAllowlists("MILVUS",
                Arrays.asList("ro_passwd", "rw_passwd"),
                Arrays.asList("READ_ONLY_PROPERTIES", "READ_WRITE_PROPERTIES"));
        assertAllowlists("OSS",
                Collections.singletonList("secretKey"),
                Collections.singletonList("CLIENT_PROPERTIES"));
        assertAllowlists("DINGTALK",
                Arrays.asList("accessToken", "syncWarnAccessToken", "updateWarnAccessToken"),
                Collections.singletonList("CLIENT_PROPERTIES"));
        assertThrows(UnsupportedOperationException.class,
                () -> registry.describe("MYSQL").getRevealFields().add("password"));
    }

    @Test
    void everyParserProductIsRegistered() {
        for (InfrastructureConnectionParser parser : allParsers()) {
            for (String type : parser.productTypes()) {
                assertTrue(registry.contains(type), type);
                InfrastructureProductDescriptor descriptor = registry.describe(type);
                assertTrue(descriptor.isParserSupported(), type);
            }
        }
    }

    @Test
    void classifierArchitectureAndVerificationMatchDescriptors() {
        InfrastructureConnectionCapabilityClassifier classifier =
                new InfrastructureConnectionCapabilityClassifier(registry);
        for (InfrastructureConnectionParser parser : allParsers()) {
            for (String type : parser.productTypes()) {
                InfrastructureProductDescriptor descriptor = registry.describe(type);
                InfrastructureConnectionCapabilities capabilities = classifier.classify(
                        connection(type), metadata(), InfrastructureSecretCapabilities.empty());
                assertEquals(descriptor.getArchitectureType(),
                        capabilities.getArchitectureType(), type);
                assertEquals(descriptor.isConnectivityVerifiable(),
                        capabilities.getAllowedActions().contains("VERIFY_CONNECTION"), type);
            }
        }
    }

    @Test
    void everyLegacyEnumValueMapsIntoRegistry() {
        for (InfrastructureProductType legacy : InfrastructureProductType.values()) {
            String canonical = registry.canonicalKeyForLegacy(legacy.name());
            assertTrue(registry.contains(canonical), legacy.name());
        }
        assertEquals("MYSQL", registry.canonicalKeyForLegacy("RDS"));
        assertEquals("POLARDB_MYSQL", registry.canonicalKeyForLegacy("POLARDB"));
        assertEquals("REDIS", registry.canonicalKeyForLegacy("REDIS"));
        assertEquals("KAFKA", registry.canonicalKeyForLegacy("KAFKA"));
    }

    @Test
    void unregisteredProductClassifiesAsUnsupportedNotUnknownArchitecture() {
        InfrastructureConnectionCapabilityClassifier classifier =
                new InfrastructureConnectionCapabilityClassifier(registry);
        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                connection("CUSTOM_PRODUCT"), metadata(),
                InfrastructureSecretCapabilities.empty());
        assertNull(capabilities.getArchitectureType());
        assertEquals("UNSUPPORTED_PRODUCT", capabilities.getReasonCode());
    }

    private void assertAllowlists(String productKey,
                                  List<String> expectedRevealFields,
                                  List<String> expectedCopyFormats) {
        InfrastructureProductDescriptor descriptor = registry.describe(productKey);
        assertEquals(expectedRevealFields, descriptor.getRevealFields(), productKey);
        assertEquals(expectedCopyFormats, descriptor.getCopyFormats(), productKey);
    }

    private static List<InfrastructureConnectionParser> allParsers() {
        InfrastructureSecretClassifier secretClassifier = new InfrastructureSecretClassifier();
        return Arrays.asList(
                new DatabaseConnectionParser(secretClassifier),
                new RedisConnectionParser(secretClassifier),
                new ElasticsearchConnectionParser(secretClassifier),
                new KafkaConnectionParser(secretClassifier),
                new RocketMqConnectionParser(secretClassifier),
                new RabbitMqConnectionParser(secretClassifier),
                new MilvusConnectionParser(secretClassifier),
                new ServiceIntegrationConnectionParser(secretClassifier));
    }

    private static InfrastructureSourceMetadata metadata() {
        return new InfrastructureSourceMetadata(
                "qa", "NACOS", "registration", "cn-test", "instance-id", "Synthetic instance",
                "nacos.example.test:8848", "namespace-id", "Synthetic namespace", null);
    }

    private static ResolvedInfrastructureConnection connection(String productType) {
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                "properties", "SYNTHETIC", productType);
        Map<String, String> safeFields = new LinkedHashMap<>();
        return new ResolvedInfrastructureConnection(
                source, "Synthetic connection", "service.example.test:1234", "synthetic-user",
                SecretState.AVAILABLE, "SUCCESS", null, safeFields,
                Collections.emptyMap(), Collections.emptyMap());
    }
}

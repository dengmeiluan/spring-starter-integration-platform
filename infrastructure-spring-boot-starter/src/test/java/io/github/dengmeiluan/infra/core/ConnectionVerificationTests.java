package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScannerRegistry;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

/**
 * ConnectionVerificationTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureConnectionVerificationRegistryTest
 * @see InfrastructureKafkaConnectionVerifierTest
 * @see InfrastructureRocketMqConnectionVerifierTest
 * @see InfrastructureElasticsearchConnectionVerifierTest
 * @see InfrastructureRedisConnectionVerifierTest
 * @see InfrastructureEndpointReachabilityConnectionVerifierTest
 * @see InfrastructureResourceScannerConnectionVerifierTest
 * @see InfrastructureConnectionDeduplicatorTest
 */
@Suite
@SelectClasses({ConnectionVerificationTests.InfrastructureConnectionVerificationRegistryTest.class, ConnectionVerificationTests.InfrastructureKafkaConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureRocketMqConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureElasticsearchConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureRedisConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureEndpointReachabilityConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureResourceScannerConnectionVerifierTest.class, ConnectionVerificationTests.InfrastructureConnectionDeduplicatorTest.class})
public final class ConnectionVerificationTests {
    private ConnectionVerificationTests() {
    }

    // ──── InfrastructureConnectionVerificationRegistryTest ────

    static class InfrastructureConnectionVerificationRegistryTest {

        private static final Instant NOW = Instant.parse("2026-07-28T03:00:00Z");

        @Test
        void registersExactProductsAndRejectsDuplicateOwnership() {
            RecordingVerifier database = new RecordingVerifier(
                    set("MYSQL", "POSTGRESQL"), reachable());
            InfrastructureConnectionVerificationRegistry registry =
                    new InfrastructureConnectionVerificationRegistry(
                            Collections.singletonList(database));

            assertSame(database, registry.require("MYSQL"));
            assertSame(database, registry.require("POSTGRESQL"));
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionVerificationRegistry(Arrays.asList(
                            database,
                            new RecordingVerifier(set("MYSQL"), reachable()))));
        }

        @Test
        void unsupportedProductReturnsAClosedSafeResult() {
            InfrastructureConnectionVerificationRegistry registry =
                    new InfrastructureConnectionVerificationRegistry(Collections.emptyList());
            ConnectionVerificationContext context = context(() -> false, NOW.plusSeconds(5));

            ConnectionVerificationResult result = registry.verify(
                    connection("UNREGISTERED", "do-not-retain"), context);

            assertEquals("UNSUPPORTED", result.getConnectivityStatus());
            assertEquals("VERIFICATION_PRODUCT_UNSUPPORTED", result.getReasonCode());
            assertEquals(NOW, result.getVerifiedAt());
            assertFalse(result.isCompletedByVerifier());
            assertFalse(result.toString().contains("do-not-retain"));
        }

        @Test
        void completedVerifierConclusionIsMarkedForAuditEligibility() {
            InfrastructureConnectionVerificationRegistry registry =
                    new InfrastructureConnectionVerificationRegistry(Collections.singletonList(
                            new RecordingVerifier(set("MYSQL"), reachable())));

            ConnectionVerificationResult result = registry.verify(
                    connection("MYSQL", "do-not-retain"), context(() -> false, NOW.plusSeconds(5)));

            assertTrue(result.isCompletedByVerifier());
            assertEquals("REACHABLE", result.getConnectivityStatus());
        }

        @Test
        void contextUsesAnAbsoluteDeadlineAndCancellationPredicate() {
            ConnectionVerificationContext timedOut = context(
                    () -> false, NOW.minusMillis(1));
            ConnectionVerificationContext cancelled = context(
                    () -> true, NOW.plusSeconds(5));

            assertTrue(timedOut.isExpired());
            assertFalse(timedOut.isCancellationRequested());
            assertFalse(cancelled.isExpired());
            assertTrue(cancelled.isCancellationRequested());
        }

        @Test
        void safeResultCannotRetainResolvedConnectionsOrRawExceptions() {
            for (Field field : ConnectionVerificationResult.class.getDeclaredFields()) {
                assertFalse(ResolvedInfrastructureConnection.class.isAssignableFrom(field.getType()),
                        field.getName());
                assertFalse(Throwable.class.isAssignableFrom(field.getType()), field.getName());
            }
            ConnectionVerificationResult result = reachable();
            assertFalse(result.toString().contains("password"));
            assertFalse(result.toString().contains("jdbc:"));
        }

        private static ConnectionVerificationContext context(
                java.util.function.BooleanSupplier cancellation,
                Instant deadline) {
            return new ConnectionVerificationContext(
                    "request-1", "job-1", deadline, cancellation,
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ConnectionVerificationResult reachable() {
            return ConnectionVerificationResult.builder()
                    .connectivityStatus("REACHABLE")
                    .verifiedAt(NOW)
                    .latencyMs(3L)
                    .message("Read-only verification succeeded")
                    .build();
        }

        private static ResolvedInfrastructureConnection connection(
                String productType, String secret) {
            SourceLocator source = new SourceLocator(
                    "connection-1", "source-1", "cn-test", "mse-test",
                    "Test instance", "namespace-1", "Test namespace",
                    "DEFAULT_GROUP", "connections.yml", "YAML",
                    "DATABASE", productType);
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", secret);
            return new ResolvedInfrastructureConnection(
                    source, "Test connection", "masked", "masked",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    Collections.emptyMap(), secrets, Collections.emptyMap());
        }

        private static Set<String> set(String... values) {
            return Collections.unmodifiableSet(
                    new java.util.LinkedHashSet<>(Arrays.asList(values)));
        }

        private static final class RecordingVerifier
                implements InfrastructureConnectionVerifier {
            private final Set<String> products;
            private final ConnectionVerificationResult result;

            private RecordingVerifier(
                    Set<String> products,
                    ConnectionVerificationResult result) {
                this.products = products;
                this.result = result;
            }

            @Override
            public Set<String> supportedProductTypes() {
                return products;
            }

            @Override
            public ConnectionVerificationResult verify(
                    ResolvedInfrastructureConnection connection,
                    ConnectionVerificationContext context) {
                return result;
            }
        }
    }


    // ──── InfrastructureKafkaConnectionVerifierTest ────

    static class InfrastructureKafkaConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T04:20:00Z");

        @Test
        void usesOnlyDescribeClusterAndClearsTheTemporarySaslPassword() {
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureKafkaConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureKafkaConnectionVerifier verifier = new InfrastructureKafkaConnectionVerifier(
                    probe, metadata("qa"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("test-password"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
            assertEquals("broker-1.example.invalid:9092,broker-2.example.invalid:9092",
                    probe.bootstrapServers);
            assertEquals("SASL_PLAINTEXT", probe.securityProtocol);
            assertEquals("PLAIN", probe.saslMechanism);
            assertEquals("reader", probe.username);
            assertEquals("test-password", probe.passwordSeen);
            for (char value : probe.passwordReference) {
                assertEquals('\0', value);
            }
        }

        @Test
        void verifiesProductionWithRealCredentialsBeforeCreatingAdminClient() {
            // 三百批：生产连接以真实凭据创建 admin client 执行只读探针（同资源扫描风险级）
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureKafkaConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureKafkaConnectionVerifier verifier = new InfrastructureKafkaConnectionVerifier(
                    probe, metadata("prd"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("production-password"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
        }

        @Test
        void mapsKafkaAuthenticationAndAuthorizationSeparately() {
            assertEquals("AUTH_FAILED", verifyOutcome(
                    InfrastructureKafkaConnectionVerifier.ProbeOutcome.AUTH_FAILED).getConnectivityStatus());
            assertEquals("PERMISSION_LIMITED", verifyOutcome(
                    InfrastructureKafkaConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED).getConnectivityStatus());
            assertEquals("UNREACHABLE", verifyOutcome(
                    InfrastructureKafkaConnectionVerifier.ProbeOutcome.UNREACHABLE).getConnectivityStatus());
        }

        private static ConnectionVerificationResult verifyOutcome(
                InfrastructureKafkaConnectionVerifier.ProbeOutcome outcome) {
            return new InfrastructureKafkaConnectionVerifier(
                    new RecordingProbe(outcome), metadata("uat"), properties())
                    .verify(connection("test-password"), context());
        }

        private static InfrastructureSourceMetadataEnricher metadata(String environment) {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("TENCENT_MSE");
            registration.setRegionId("cn-shanghai");
            registration.setInstanceId("mse-kafka-test");
            registration.setInstanceName("qa2-config-nacos");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("qa"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("test", registration));
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            properties.getVerification().setOperationTimeoutSeconds(3);
            return properties;
        }

        private static ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-kafka", "job-kafka", NOW.plusSeconds(5),
                    () -> false, Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ResolvedInfrastructureConnection connection(String password) {
            SourceLocator source = new SourceLocator(
                    "connection-kafka", "tencent-qa", "cn-shanghai",
                    "mse-kafka-test", "qa2-config-nacos", "qa", "qa",
                    "public", "kafka_conn.properties", "PROPERTIES",
                    "MESSAGING", "KAFKA");
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("bootstrap.servers",
                    "broker-1.example.invalid:9092,broker-2.example.invalid:9092");
            safe.put("security.protocol", "SASL_PLAINTEXT");
            safe.put("sasl.mechanism", "PLAIN");
            safe.put("username", "reader");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", password);
            return new ResolvedInfrastructureConnection(
                    source, "Kafka test connection", safe.get("bootstrap.servers"),
                    "reader", SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static final class RecordingProbe implements InfrastructureKafkaConnectionVerifier.Probe {
            private final InfrastructureKafkaConnectionVerifier.ProbeOutcome outcome;
            private int calls;
            private String bootstrapServers;
            private String securityProtocol;
            private String saslMechanism;
            private String username;
            private String passwordSeen;
            private char[] passwordReference;

            private RecordingProbe(InfrastructureKafkaConnectionVerifier.ProbeOutcome outcome) {
                this.outcome = outcome;
            }

            @Override
            public InfrastructureKafkaConnectionVerifier.ProbeOutcome describeCluster(
                    String bootstrapServers,
                    String securityProtocol,
                    String saslMechanism,
                    String username,
                    char[] password,
                    int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                calls++;
                this.bootstrapServers = bootstrapServers;
                this.securityProtocol = securityProtocol;
                this.saslMechanism = saslMechanism;
                this.username = username;
                this.passwordSeen = new String(password);
                this.passwordReference = password;
                return outcome;
            }
        }
    }


    // ──── InfrastructureRocketMqConnectionVerifierTest ────

    static class InfrastructureRocketMqConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T04:30:00Z");

        @Test
        void usesOnlyTheAdminClusterQueryAndClearsTemporaryCredentials() {
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureRocketMqConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureRocketMqConnectionVerifier verifier = new InfrastructureRocketMqConnectionVerifier(
                    probe, metadata("qa"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("test-secret", "test-token"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
            assertEquals("nameserver.example.invalid:9876", probe.nameserver);
            assertEquals("readonly-access-key", probe.accessKey);
            assertEquals("test-secret", probe.secretKeySeen);
            assertEquals("test-token", probe.tokenSeen);
            assertCleared(probe.secretKeyReference);
            assertCleared(probe.tokenReference);
        }

        @Test
        void verifiesProductionWithRealCredentialsBeforeStartingTheAdminClient() {
            // 三百批：生产连接以真实凭据启动只读集群查询探针（同资源扫描风险级）
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureRocketMqConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureRocketMqConnectionVerifier verifier = new InfrastructureRocketMqConnectionVerifier(
                    probe, metadata("prd"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("production-secret", null), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
        }

        @Test
        void mapsRocketMqAuthenticationAndAuthorizationSeparately() {
            assertEquals("AUTH_FAILED", verifyOutcome(
                    InfrastructureRocketMqConnectionVerifier.ProbeOutcome.AUTH_FAILED).getConnectivityStatus());
            assertEquals("PERMISSION_LIMITED", verifyOutcome(
                    InfrastructureRocketMqConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED)
                    .getConnectivityStatus());
            assertEquals("UNREACHABLE", verifyOutcome(
                    InfrastructureRocketMqConnectionVerifier.ProbeOutcome.UNREACHABLE).getConnectivityStatus());
        }

        private static ConnectionVerificationResult verifyOutcome(
                InfrastructureRocketMqConnectionVerifier.ProbeOutcome outcome) {
            return new InfrastructureRocketMqConnectionVerifier(
                    new RecordingProbe(outcome), metadata("uat"), properties())
                    .verify(connection("test-secret", null), context());
        }

        private static void assertCleared(char[] values) {
            for (char value : values) {
                assertEquals('\0', value);
            }
        }

        private static InfrastructureSourceMetadataEnricher metadata(String environment) {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("TENCENT_MSE");
            registration.setRegionId("cn-shanghai");
            registration.setInstanceId("mse-rocketmq-test");
            registration.setInstanceName("qa2-config-nacos");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("qa"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("test", registration));
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            properties.getVerification().setOperationTimeoutSeconds(3);
            return properties;
        }

        private static ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-rmq", "job-rmq", NOW.plusSeconds(5),
                    () -> false, Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ResolvedInfrastructureConnection connection(
                String secretKey, String token) {
            SourceLocator source = new SourceLocator(
                    "connection-rmq", "tencent-qa", "cn-shanghai",
                    "mse-rocketmq-test", "qa2-config-nacos", "qa", "qa",
                    "public", "rocketmq_conn.properties", "PROPERTIES",
                    "MESSAGING", "ROCKETMQ");
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("namesrvaddr", "nameserver.example.invalid:9876");
            safe.put("accesskey", "readonly-access-key");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("secretKey", secretKey);
            if (token != null) {
                secrets.put("token", token);
            }
            return new ResolvedInfrastructureConnection(
                    source, "RocketMQ test connection", safe.get("namesrvaddr"),
                    "readonly-access-key", SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static final class RecordingProbe implements InfrastructureRocketMqConnectionVerifier.Probe {
            private final InfrastructureRocketMqConnectionVerifier.ProbeOutcome outcome;
            private int calls;
            private String nameserver;
            private String accessKey;
            private String secretKeySeen;
            private String tokenSeen;
            private char[] secretKeyReference;
            private char[] tokenReference;

            private RecordingProbe(InfrastructureRocketMqConnectionVerifier.ProbeOutcome outcome) {
                this.outcome = outcome;
            }

            @Override
            public InfrastructureRocketMqConnectionVerifier.ProbeOutcome queryCluster(
                    String nameserver,
                    String accessKey,
                    char[] secretKey,
                    char[] token,
                    int connectTimeoutSeconds,
                    int operationTimeoutSeconds) {
                calls++;
                this.nameserver = nameserver;
                this.accessKey = accessKey;
                this.secretKeySeen = new String(secretKey);
                this.tokenSeen = new String(token);
                this.secretKeyReference = secretKey;
                this.tokenReference = token;
                return outcome;
            }
        }
    }


    // ──── InfrastructureElasticsearchConnectionVerifierTest ────

    static class InfrastructureElasticsearchConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T04:10:00Z");

        @Test
        void usesOnlyTheSafeRootQueryAndClearsTemporaryCredentials() {
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureElasticsearchConnectionVerifier verifier = new InfrastructureElasticsearchConnectionVerifier(
                    probe, metadata("uat"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("test-password", "test-api-key"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
            assertEquals("https://es.example.invalid:9200", probe.endpoint);
            assertEquals("reader", probe.username);
            assertEquals("test-password", probe.passwordSeen);
            assertEquals("test-api-key", probe.apiKeySeen);
            assertCleared(probe.passwordReference);
            assertCleared(probe.apiKeyReference);
        }

        @Test
        void verifiesProductionWithRealCredentialsAndClearsThemAfterwards() {
            // 三百批（用户裁决「验证的是可用性，不暴露写权限即可；资源扫描本就连着」）：
            // 生产连接以真实凭据执行只读探针；断言探针被调用、结果可达、凭据用后清零。
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureElasticsearchConnectionVerifier verifier = new InfrastructureElasticsearchConnectionVerifier(
                    probe, metadata("prod"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("production-password", "production-api-key"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
            assertCleared(probe.passwordReference);
            assertCleared(probe.apiKeyReference);
        }

        @Test
        void mapsHttpAuthenticationAndPermissionResultsSeparately() {
            assertEquals("AUTH_FAILED", verifyOutcome(
                    InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.AUTH_FAILED)
                    .getConnectivityStatus());
            assertEquals("PERMISSION_LIMITED", verifyOutcome(
                    InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED)
                    .getConnectivityStatus());
            assertEquals("UNREACHABLE", verifyOutcome(
                    InfrastructureElasticsearchConnectionVerifier.ProbeOutcome.UNREACHABLE)
                    .getConnectivityStatus());
        }

        private static ConnectionVerificationResult verifyOutcome(
                InfrastructureElasticsearchConnectionVerifier.ProbeOutcome outcome) {
            return new InfrastructureElasticsearchConnectionVerifier(
                    new RecordingProbe(outcome), metadata("qa"), properties())
                    .verify(connection("test-password", null), context());
        }

        private static void assertCleared(char[] values) {
            for (char value : values) {
                assertEquals('\0', value);
            }
        }

        private static InfrastructureSourceMetadataEnricher metadata(String environment) {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("ALIYUN_MSE");
            registration.setRegionId("cn-shanghai");
            registration.setInstanceId("mse-es-test");
            registration.setInstanceName("uat-config-nacos");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("uat"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("test", registration));
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            properties.getVerification().setOperationTimeoutSeconds(3);
            return properties;
        }

        private static ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-es", "job-es", NOW.plusSeconds(5),
                    () -> false, Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ResolvedInfrastructureConnection connection(
                String password, String apiKey) {
            SourceLocator source = new SourceLocator(
                    "connection-es", "aliyun-uat", "cn-shanghai", "mse-es-test",
                    "uat-config-nacos", "uat", "uat", "public",
                    "es_conn.properties", "PROPERTIES", "SEARCH", "ELASTICSEARCH");
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("uris", "https://es.example.invalid:9200");
            safe.put("username", "reader");
            Map<String, String> secrets = new LinkedHashMap<>();
            if (password != null) {
                secrets.put("password", password);
            }
            if (apiKey != null) {
                secrets.put("apiKey", apiKey);
            }
            return new ResolvedInfrastructureConnection(
                    source, "Elasticsearch test connection", safe.get("uris"), "reader",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static final class RecordingProbe
                implements InfrastructureElasticsearchConnectionVerifier.Probe {
            private final InfrastructureElasticsearchConnectionVerifier.ProbeOutcome outcome;
            private int calls;
            private String endpoint;
            private String username;
            private String passwordSeen;
            private String apiKeySeen;
            private char[] passwordReference;
            private char[] apiKeyReference;

            private RecordingProbe(InfrastructureElasticsearchConnectionVerifier.ProbeOutcome outcome) {
                this.outcome = outcome;
            }

            @Override
            public InfrastructureElasticsearchConnectionVerifier.ProbeOutcome getRoot(
                    String endpoint, String username, char[] password, char[] apiKey,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                calls++;
                this.endpoint = endpoint;
                this.username = username;
                this.passwordSeen = new String(password);
                this.apiKeySeen = new String(apiKey);
                this.passwordReference = password;
                this.apiKeyReference = apiKey;
                return outcome;
            }
        }
    }


    // ──── InfrastructureRedisConnectionVerifierTest ────

    static class InfrastructureRedisConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T04:00:00Z");

        @Test
        void usesOnlyPingWithTheResolvedTestCredentialAndClearsTheTemporaryPassword() {
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureRedisConnectionVerifier verifier = new InfrastructureRedisConnectionVerifier(
                    probe, metadata("qa"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("test-secret"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(1, probe.calls);
            assertEquals("192.0.2.16", probe.host);
            assertEquals(6379, probe.port);
            assertEquals(0, probe.database);
            assertEquals("test-secret", probe.passwordSeen);
            assertTrue(probe.passwordReference.length > 0);
            for (char value : probe.passwordReference) {
                assertEquals('\0', value);
            }
        }

        @Test
        void probesProductionEnvironmentWithReadOnlyPingAfterUnlockRuling() {
            // 20260921「全部解锁」裁决：只读 PING 探针与 Endpoint 同口径全环境放开，
            // 生产不再被 verifier 自身的环境检查拦成 POLICY_BLOCKED。
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureRedisConnectionVerifier verifier = new InfrastructureRedisConnectionVerifier(
                    probe, metadata("prd"), properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("production-secret"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(null, result.getReasonCode());
            assertEquals(1, probe.calls);
            assertEquals('\0', probe.passwordReference[probe.passwordReference.length - 1]);
        }

        @Test
        void stillBlocksWhenSourceMetadataIsRejected() {
            // 来源闸门显式拒绝（reasonCode，如来源未在数据面注册）仍按策略阻断。
            RecordingProbe probe = new RecordingProbe(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.REACHABLE);
            InfrastructureRedisConnectionVerifier verifier = new InfrastructureRedisConnectionVerifier(
                    probe, new InfrastructureSourceMetadataEnricher(new InfrastructureModuleProperties()),
                    properties());

            ConnectionVerificationResult result = verifier.verify(
                    connection("test-secret"), context());

            assertEquals("POLICY_BLOCKED", result.getConnectivityStatus());
            assertEquals("VERIFICATION_POLICY_BLOCKED", result.getReasonCode());
            assertEquals(0, probe.calls);
        }

        @Test
        void mapsProbeFailuresToSafeUserFacingStates() {
            assertEquals("AUTH_FAILED", verifyOutcome(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.AUTH_FAILED).getConnectivityStatus());
            assertEquals("PERMISSION_LIMITED", verifyOutcome(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.PERMISSION_LIMITED).getConnectivityStatus());
            assertEquals("UNREACHABLE", verifyOutcome(
                    InfrastructureRedisConnectionVerifier.ProbeOutcome.UNREACHABLE).getConnectivityStatus());
        }

        private static ConnectionVerificationResult verifyOutcome(
                InfrastructureRedisConnectionVerifier.ProbeOutcome outcome) {
            return new InfrastructureRedisConnectionVerifier(
                    new RecordingProbe(outcome), metadata("qa"), properties())
                    .verify(connection("test-secret"), context());
        }

        private static InfrastructureSourceMetadataEnricher metadata(String environment) {
            InfrastructureModuleProperties properties = properties();
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("TENCENT_MSE");
            registration.setRegionId("cn-shanghai");
            registration.setInstanceId("mse-5ac47200");
            registration.setInstanceName("qa2-config-nacos");
            registration.setServerAddress("nacos.example.invalid:8848");
            registration.setNamespaceIds(Collections.singletonList("qa"));
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("test", registration));
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties properties() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            properties.getVerification().setOperationTimeoutSeconds(3);
            return properties;
        }

        private static ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-redis", "job-redis", NOW.plusSeconds(5),
                    () -> false, Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ResolvedInfrastructureConnection connection(String password) {
            SourceLocator source = new SourceLocator(
                    "connection-redis", "tencent-qa", "cn-shanghai",
                    "mse-5ac47200", "qa2-config-nacos", "qa", "qa",
                    "public", "redis_conn.properties", "PROPERTIES",
                    "CACHE", "REDIS");
            Map<String, String> safe = new LinkedHashMap<>();
            safe.put("host", "192.0.2.16");
            safe.put("port", "6379");
            safe.put("database", "0");
            safe.put("ssl", "false");
            Map<String, String> secrets = new LinkedHashMap<>();
            secrets.put("password", password);
            return new ResolvedInfrastructureConnection(
                    source, "Redis test connection", "redis://192.0.2.16:6379/0",
                    null, SecretState.AVAILABLE, "SUCCESS", null,
                    safe, secrets, Collections.emptyMap());
        }

        private static final class RecordingProbe implements InfrastructureRedisConnectionVerifier.Probe {
            private final InfrastructureRedisConnectionVerifier.ProbeOutcome outcome;
            private int calls;
            private String host;
            private int port;
            private int database;
            private String passwordSeen;
            private char[] passwordReference;

            private RecordingProbe(InfrastructureRedisConnectionVerifier.ProbeOutcome outcome) {
                this.outcome = outcome;
            }

            @Override
            public InfrastructureRedisConnectionVerifier.ProbeOutcome ping(
                    String host, int port, int database, boolean ssl,
                    String username, char[] password,
                    int connectTimeoutSeconds, int operationTimeoutSeconds) {
                calls++;
                this.host = host;
                this.port = port;
                this.database = database;
                this.passwordSeen = new String(password);
                this.passwordReference = password;
                return outcome;
            }
        }
    }


    // ──── InfrastructureEndpointReachabilityConnectionVerifierTest ────

    static class InfrastructureEndpointReachabilityConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T04:00:00Z");

        @Test
        void verifiesOnlySideEffectFreeEndpointReachabilityForAdditionalProducts() {
            InfrastructureModuleProperties properties = properties("qa");
            RecordingProbe probe = new RecordingProbe(true);
            InfrastructureEndpointReachabilityConnectionVerifier verifier =
                    new InfrastructureEndpointReachabilityConnectionVerifier(
                            probe, new InfrastructureSourceMetadataEnricher(properties), properties);

            // 三百零二批：RABBITMQ 纳入 TCP 探针（用户裁决「ping 一下总可以吧」）
            assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(
                            "RABBITMQ", "ORACLE", "SQLSERVER", "MILVUS", "CANAL", "KETTLEPACK", "OSS")),
                    verifier.supportedProductTypes());
            ConnectionVerificationResult result = verifier.verify(
                    connection("ORACLE", "oracle.example.test", "1521"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals("ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED", result.getReasonCode());
            assertEquals("oracle.example.test", probe.host);
            assertEquals(1521, probe.port);
            assertTrue(probe.timeoutMillis > 0);
            assertFalse(result.toString().contains("synthetic-secret"));
        }

        /**
         * 2026-11-29 两表一致性：端点验证器声明的产品，**必须在能力注册表里也是
         * connectivityVerifiable=true**。这正是 OSS 的坑——验证器加了、能力注册表没加，
         * 界面照样显示「不适用」（能力分类器读的是注册表，不是验证器 Bean）。
         */
        @Test
        void everyEndpointProductIsMarkedVerifiableInCapabilityRegistry() {
            InfrastructureModuleProperties properties = properties("qa");
            InfrastructureEndpointReachabilityConnectionVerifier verifier =
                    new InfrastructureEndpointReachabilityConnectionVerifier(
                            new RecordingProbe(true),
                            new InfrastructureSourceMetadataEnricher(properties), properties);
            io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry registry =
                    new io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry();
            for (String product : verifier.supportedProductTypes()) {
                assertTrue(registry.describe(product).isConnectivityVerifiable(),
                        product + " 在端点验证器里可验证，但能力注册表说不可验证——"
                                + "两处必须同步，否则页面恒显示「不适用」");
            }
        }

        @Test
        void verifiesRabbitMqViaHostKeyFallback() {
            // 三百零二批：RABBITMQ 纳入 TCP 探针——parser 落的是 host 键（非 endpointHost），
            // host 回落生效则探针拿到正确地址。
            RecordingProbe probe = new RecordingProbe(true);
            InfrastructureEndpointReachabilityConnectionVerifier verifier =
                    new InfrastructureEndpointReachabilityConnectionVerifier(
                            probe, new InfrastructureSourceMetadataEnricher(properties("qa")), properties("qa"));

            ConnectionVerificationResult result = verifier.verify(
                    connection("RABBITMQ", "rabbit.example.test", "5672"), context());

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals("rabbit.example.test", probe.host);
            assertEquals(5672, probe.port);
        }

        @Test
        void mapsNetworkFailureAndInvalidCoordinatesToActionableClosedResults() {
            InfrastructureModuleProperties properties = properties("uat");
            InfrastructureEndpointReachabilityConnectionVerifier unreachable =
                    new InfrastructureEndpointReachabilityConnectionVerifier(
                            (host, port, timeoutMillis) -> false,
                            new InfrastructureSourceMetadataEnricher(properties), properties);

            ConnectionVerificationResult networkFailure = unreachable.verify(
                    connection("CANAL", "canal.example.test", "11111"), context());
            ConnectionVerificationResult invalid = unreachable.verify(
                    connection("MILVUS", "milvus.example.test", "invalid"), context());

            assertEquals("UNREACHABLE", networkFailure.getConnectivityStatus());
            assertEquals("TARGET_UNREACHABLE", networkFailure.getReasonCode());
            assertEquals("POLICY_BLOCKED", invalid.getConnectivityStatus());
            assertEquals("VERIFICATION_COORDINATES_INVALID", invalid.getReasonCode());
        }

        @Test
        void blocksEndpointProbeWhenSourceMetadataIsOutsideTheTestRegistration() {
            InfrastructureModuleProperties properties = properties("qa");
            RecordingProbe probe = new RecordingProbe(true);
            InfrastructureEndpointReachabilityConnectionVerifier verifier =
                    new InfrastructureEndpointReachabilityConnectionVerifier(
                            probe, new InfrastructureSourceMetadataEnricher(properties), properties);
            ResolvedInfrastructureConnection mismatched = connection(
                    "SQLSERVER", "sqlserver.example.test", "1433",
                    source("other-instance", "qa", "SQLSERVER"));

            ConnectionVerificationResult result = verifier.verify(mismatched, context());

            assertEquals("POLICY_BLOCKED", result.getConnectivityStatus());
            assertEquals("VERIFICATION_POLICY_BLOCKED", result.getReasonCode());
            assertFalse(probe.called);
        }

        private InfrastructureModuleProperties properties(String environment) {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.getVerification().setConnectTimeoutSeconds(2);
            InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            registration.setEnabled(true);
            registration.setEnvironment(environment);
            registration.setProviderType("TENCENT_MSE");
            registration.setRegionId("cn-test");
            registration.setInstanceId("instance-id");
            registration.setInstanceName("mse-test");
            registration.setServerAddress("nacos.example.test:8848");
            registration.setNamespaceIds(Collections.singletonList(environment));
            registration.setNamespaceId("namespace-id");
            registration.setNamespaceName(environment);
            properties.setNacosDataPlaneInstances(
                    Collections.singletonMap("registration", registration));
            return properties;
        }

        private ResolvedInfrastructureConnection connection(
                String product, String host, String port) {
            return connection(product, host, port, source("instance-id", "qa", product));
        }

        private ResolvedInfrastructureConnection connection(
                String product, String host, String port, SourceLocator source) {
            Map<String, String> safeFields = new LinkedHashMap<>();
            safeFields.put("endpointHost", host);
            safeFields.put("port", port);
            return new ResolvedInfrastructureConnection(
                    source, "Synthetic connection", host + ":" + port, "synthetic-user",
                    SecretState.AVAILABLE, "SUCCESS", null, safeFields,
                    Collections.singletonMap("password", "synthetic-secret"),
                    Collections.emptyMap());
        }

        private SourceLocator source(
                String instanceId, String environment, String product) {
            return new SourceLocator(
                    "connection-id", "source-id", "cn-test", instanceId, "mse-test",
                    "namespace-id", environment, "public",
                    product.toLowerCase() + "_synthetic_conn.properties", "properties",
                    "SYNTHETIC", product);
        }

        private ConnectionVerificationContext context() {
            return new ConnectionVerificationContext(
                    "request-id", "job-id", NOW.plusSeconds(10), () -> false,
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static final class RecordingProbe
                implements InfrastructureEndpointReachabilityConnectionVerifier.Probe {
            private final boolean result;
            private boolean called;
            private String host;
            private int port;
            private int timeoutMillis;

            private RecordingProbe(boolean result) {
                this.result = result;
            }

            @Override
            public boolean connect(String host, int port, int timeoutMillis) {
                this.called = true;
                this.host = host;
                this.port = port;
                this.timeoutMillis = timeoutMillis;
                return result;
            }
        }
    }


    // ──── InfrastructureResourceScannerConnectionVerifierTest ────

    static class InfrastructureResourceScannerConnectionVerifierTest {

        private static final Instant NOW = Instant.parse("2026-07-28T03:00:00Z");

        @Test
        void delegatesOnlyDatabaseProductsThatHaveANacosReadOnlyScannerPath() {
            InfrastructureResourceScannerConnectionVerifier verifier = verifier(
                    new RecordingScanner(null));

            assertEquals(new LinkedHashSet<>(java.util.Arrays.asList(
                    "MYSQL", "POSTGRESQL", "POLARDB_MYSQL",
                    "POLARDB_POSTGRESQL", "RDS", "POLARDB")),
                    verifier.supportedProductTypes());
        }

        @Test
        void delegatesOnlyAnInstanceResourceVerificationToTheTypedScanner() {
            RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                    .status(InfrastructureVerificationStatus.FOUND)
                    .attemptedAt(NOW)
                    .durationMillis(7L)
                    .build());
            InfrastructureResourceScannerConnectionVerifier verifier = verifier(scanner);
            ResolvedInfrastructureConnection connection = connection();

            ConnectionVerificationResult result = verifier.verify(connection, context(
                    () -> false, NOW.plusSeconds(5)));

            assertEquals("REACHABLE", result.getConnectivityStatus());
            assertEquals(7L, result.getLatencyMs());
            assertSame(connection.getSource(), scanner.source.getConnectionLocator());
            assertEquals(InfrastructureProviderType.NACOS, scanner.source.getProviderType());
            assertEquals(InfrastructureProductType.MYSQL, scanner.source.getProductType());
            assertEquals(InfrastructureResourceType.INSTANCE, scanner.target.getResourceType());
            assertEquals(connection.getSource().getInstanceId(), scanner.target.getResourceName());
            assertEquals(InfrastructureVerifyScope.RESOURCE_ONLY, scanner.scope);
            assertEquals(1, scanner.calls.get());
        }

        @Test
        void usesConfiguredRegistrationAliasForNacosPolicyIdentity() {
            RecordingScanner scanner = new RecordingScanner(
                    InfrastructureVerificationResult.builder()
                            .status(InfrastructureVerificationStatus.FOUND)
                            .attemptedAt(NOW)
                            .durationMillis(1L)
                            .build());

            verifier(scanner).verify(connection(), context(
                    () -> false, NOW.plusSeconds(5)));

            assertEquals("qa", scanner.source.getRegistrationAlias());
        }

        @Test
        void cancellationAndDeadlineStopBeforeTheScannerBoundary() {
            RecordingScanner scanner = new RecordingScanner(null);
            InfrastructureResourceScannerConnectionVerifier verifier = verifier(scanner);

            ConnectionVerificationResult cancelled = verifier.verify(connection(), context(
                    () -> true, NOW.plusSeconds(5)));
            ConnectionVerificationResult timedOut = verifier.verify(connection(), context(
                    () -> false, NOW.minusMillis(1)));

            assertEquals("POLICY_BLOCKED", cancelled.getConnectivityStatus());
            assertEquals("JOB_CANCELLED", cancelled.getReasonCode());
            assertEquals("UNREACHABLE", timedOut.getConnectivityStatus());
            assertEquals("JOB_TIMEOUT", timedOut.getReasonCode());
            assertEquals(0, scanner.calls.get());
        }

        @Test
        void scannerFailuresMapToSafeDiagnosticStatesWithoutRawMessages() {
            RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                    .status(InfrastructureVerificationStatus.PARTIAL)
                    .errorCode(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED)
                    .attemptedAt(NOW)
                    .durationMillis(4L)
                    .build());

            ConnectionVerificationResult result = verifier(scanner).verify(
                    connection(), context(() -> false, NOW.plusSeconds(5)));

            assertEquals("PERMISSION_LIMITED", result.getConnectivityStatus());
            assertEquals("AUTH_PERMISSION_LIMITED", result.getReasonCode());
            assertNotNull(result.getMessage());
            assertEquals(1, scanner.calls.get());
        }

        @Test
        void incompleteReadOnlyCredentialShapeIsNotReportedAsAuthPermissionLimited() {
            // 20260921 校准：READONLY_CREDENTIAL_REQUIRED = 只读凭据形态不完整
            // （如 ro_user/ro_passwd 在而 ro_host 缺的混合形态）——探针根本没连上，
            // 不能译成「可连接但查询权限受限」（该叙事与事实不符且永远无法自愈）。
            RecordingScanner scanner = new RecordingScanner(InfrastructureVerificationResult.builder()
                    .status(InfrastructureVerificationStatus.PARTIAL)
                    .errorCode(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED)
                    .attemptedAt(NOW)
                    .durationMillis(4L)
                    .build());

            ConnectionVerificationResult result = verifier(scanner).verify(
                    connection(), context(() -> false, NOW.plusSeconds(5)));

            assertEquals("PERMISSION_LIMITED", result.getConnectivityStatus());
            assertEquals("READONLY_CREDENTIAL_INCOMPLETE", result.getReasonCode());
            assertNotNull(result.getMessage());
        }

        private static InfrastructureResourceScannerConnectionVerifier verifier(RecordingScanner scanner) {
            InfrastructureResourceScannerRegistry registry =
                    new InfrastructureResourceScannerRegistry(Collections.singletonList(scanner));
            InfrastructurePropertiesFixture fixture = new InfrastructurePropertiesFixture();
            return new InfrastructureResourceScannerConnectionVerifier(
                    registry, new InfrastructureSourceMetadataEnricher(fixture.properties));
        }

        private static ConnectionVerificationContext context(
                java.util.function.BooleanSupplier cancellation,
                Instant deadline) {
            return new ConnectionVerificationContext(
                    "request-1", "job-1", deadline, cancellation,
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private static ResolvedInfrastructureConnection connection() {
            SourceLocator source = new SourceLocator(
                    "connection-1", "source-1", "cn-test", "mse-test",
                    "Test instance", "namespace-1", "Test namespace",
                    "DEFAULT_GROUP", "connections.yml", "YAML",
                    "DATABASE", "MYSQL");
            return new ResolvedInfrastructureConnection(
                    source, "Test connection", "masked", "masked",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
        }

        private static final class InfrastructurePropertiesFixture {
            private final io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties =
                    new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties();

            private InfrastructurePropertiesFixture() {
                io.github.dengmeiluan.infra.config.InfrastructureModuleProperties.NacosDataPlaneInstance registration =
                        new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties.NacosDataPlaneInstance();
                registration.setEnabled(true);
                registration.setEnvironment("qa");
                registration.setProviderType("ALIYUN");
                registration.setRegionId("cn-test");
                registration.setInstanceId("mse-test");
                registration.setInstanceName("Test instance");
                registration.setServerAddress("nacos.example.invalid:8848");
                registration.setNamespaceIds(Collections.singletonList("namespace-1"));
                properties.setNacosDataPlaneInstances(
                        Collections.singletonMap("qa", registration));
            }
        }

        private static final class RecordingScanner implements InfrastructureResourceScanner {
            private final InfrastructureVerificationResult result;
            private final AtomicInteger calls = new AtomicInteger();
            private InfrastructureSource source;
            private InfrastructureVerificationTarget target;
            private InfrastructureVerifyScope scope;

            private RecordingScanner(InfrastructureVerificationResult result) {
                this.result = result;
            }

            @Override
            public Set<InfrastructureProductType> productTypes() {
                return Collections.singleton(InfrastructureProductType.MYSQL);
            }

            @Override
            public io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch scan(
                    InfrastructureSource source,
                    Set<InfrastructureResourceType> requestedResourceTypes) {
                throw new AssertionError("Connection verification must not run a resource scan");
            }

            @Override
            public InfrastructureVerificationResult verify(
                    InfrastructureSource source,
                    InfrastructureVerificationTarget target,
                    InfrastructureVerifyScope scope) {
                calls.incrementAndGet();
                this.source = source;
                this.target = target;
                this.scope = scope;
                return result;
            }
        }
    }


    // ──── InfrastructureConnectionDeduplicatorTest ────

    static class InfrastructureConnectionDeduplicatorTest {

        private final InfrastructureConnectionDeduplicator deduplicator =
                new InfrastructureConnectionDeduplicator();

        @Test
        void uniqueConnectionModeMergesRepeatedNacosReferencesToTheSameSafeConnection() {
            InfrastructureConnectionVO first = record(
                    "reference-a", "data-a.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO second = record(
                    "reference-b", "data-b.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(first, second),
                    InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                    null);

            assertEquals(2, result.getInputReferenceCount());
            assertEquals(1, result.getUniqueConnectionCount());
            assertEquals(1, result.getDuplicateReferenceCount());
            assertEquals(Collections.singletonList("reference-a"),
                    Collections.singletonList(result.getRecords().get(0).getConnectionId()));
            assertEquals(Arrays.asList("reference-a", "reference-b"),
                    result.getReferenceIdsByRepresentative().get("reference-a"));
        }

        @Test
        void conservativeIdentityKeepsDifferentDatabasePrincipalAndAccessModesSeparate() {
            InfrastructureConnectionVO base = record(
                    "base", "base.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO otherDatabase = record(
                    "database", "database.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "risk", "readonly", "READ_ONLY");
            InfrastructureConnectionVO otherPrincipal = record(
                    "principal", "principal.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "developer", "READ_ONLY");
            InfrastructureConnectionVO otherAccess = record(
                    "access", "access.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_WRITE");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(base, otherDatabase, otherPrincipal, otherAccess),
                    InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                    null);

            assertEquals(4, result.getUniqueConnectionCount());
            assertEquals(0, result.getDuplicateReferenceCount());
        }

        @Test
        void preferredProviderWinsWhenExactDuplicateReferencesExistAcrossSources() {
            InfrastructureConnectionVO aliyun = record(
                    "aliyun", "aliyun.properties", "ALIYUN_MSE",
                    "shared.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO tencent = record(
                    "tencent", "tencent.properties", "TENCENT_MSE",
                    "shared.example.test:3306", "quotehub", "readonly", "READ_ONLY");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(aliyun, tencent),
                    InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                    "TENCENT_MSE");

            assertEquals("tencent", result.getRecords().get(0).getConnectionId());
            assertEquals(Arrays.asList("aliyun", "tencent"),
                    result.getReferenceIdsByRepresentative().get("tencent"));
        }

        @Test
        void sourceReferenceModeKeepsEverySelectedConfigurationOccurrence() {
            InfrastructureConnectionVO first = record(
                    "reference-a", "data-a.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO second = record(
                    "reference-b", "data-b.properties", "ALIYUN_MSE",
                    "db.example.test:3306", "quotehub", "readonly", "READ_ONLY");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(first, second),
                    InfrastructureExportDeduplicationMode.SOURCE_REFERENCE,
                    null);

            assertEquals(2, result.getUniqueConnectionCount());
            assertEquals(0, result.getDuplicateReferenceCount());
        }

        @Test
        void preferredProviderModeKeepsFallbackConnectionsAndReportsCoverage() {
            InfrastructureConnectionVO aliyunOnly = record(
                    "aliyun-only", "aliyun.properties", "ALIYUN_MSE",
                    "aliyun.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO tencentOnly = record(
                    "tencent-only", "tencent.properties", "TENCENT_MSE",
                    "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(aliyunOnly, tencentOnly),
                    InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                    "TENCENT_MSE",
                    InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK);

            assertEquals(2, result.getCandidateReferenceCount());
            assertEquals(0, result.getProviderExcludedReferenceCount());
            assertEquals(1, result.getPreferredProviderConnectionCount());
            assertEquals(1, result.getFallbackProviderConnectionCount());
        }

        @Test
        void strictProviderModeKeepsOnlyTargetProviderBeforeDeduplication() {
            InfrastructureConnectionVO aliyun = record(
                    "aliyun", "aliyun.properties", "ALIYUN_MSE",
                    "aliyun.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO tencentFirst = record(
                    "tencent-a", "tencent-a.properties", "TENCENT_MSE",
                    "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");
            InfrastructureConnectionVO tencentSecond = record(
                    "tencent-b", "tencent-b.properties", "TENCENT_MSE",
                    "tencent.example.test:3306", "quotehub", "readonly", "READ_ONLY");

            InfrastructureConnectionDeduplicator.Result result = deduplicator.deduplicate(
                    Arrays.asList(aliyun, tencentFirst, tencentSecond),
                    InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION,
                    "TENCENT_MSE",
                    InfrastructureProviderSelectionMode.ONLY_PREFERRED);

            assertEquals(3, result.getInputReferenceCount());
            assertEquals(2, result.getCandidateReferenceCount());
            assertEquals(1, result.getProviderExcludedReferenceCount());
            assertEquals(1, result.getUniqueConnectionCount());
            assertEquals(1, result.getDuplicateReferenceCount());
            assertEquals(1, result.getPreferredProviderConnectionCount());
            assertEquals(0, result.getFallbackProviderConnectionCount());
            assertEquals(Collections.singletonList("tencent-a"),
                    Collections.singletonList(result.getRecords().get(0).getConnectionId()));
        }

        private InfrastructureConnectionVO record(
                String id,
                String dataId,
                String provider,
                String endpoint,
                String database,
                String principal,
                String accessMode) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("database", database);
            return InfrastructureConnectionVO.builder()
                    .connectionId(id)
                    .environment("qa")
                    .providerType(provider)
                    .productType("MYSQL")
                    .architectureType("DATABASE")
                    .endpointSummary(endpoint)
                    .principalSummary(principal)
                    .accessMode(accessMode)
                    .dataId(dataId)
                    .detailFields(details)
                    .secretState(SecretState.AVAILABLE)
                    .allowedExportFormats(Collections.singletonList("SAFE_METADATA_JSON"))
                    .allowedActions(Collections.singletonList("EXPORT_SAFE_METADATA"))
                    .build();
        }
    }

}

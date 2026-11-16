package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InfrastructureKafkaConnectionVerifierTest {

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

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

class InfrastructureElasticsearchConnectionVerifierTest {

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

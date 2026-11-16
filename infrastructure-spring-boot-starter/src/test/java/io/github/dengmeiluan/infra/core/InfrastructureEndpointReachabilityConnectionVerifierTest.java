package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureEndpointReachabilityConnectionVerifierTest {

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
                        "RABBITMQ", "ORACLE", "SQLSERVER", "MILVUS", "CANAL", "KETTLEPACK")),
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

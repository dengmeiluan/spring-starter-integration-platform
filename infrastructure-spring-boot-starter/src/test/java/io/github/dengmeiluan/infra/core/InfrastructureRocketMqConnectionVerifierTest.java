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

class InfrastructureRocketMqConnectionVerifierTest {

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

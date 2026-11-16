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
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureRedisConnectionVerifierTest {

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

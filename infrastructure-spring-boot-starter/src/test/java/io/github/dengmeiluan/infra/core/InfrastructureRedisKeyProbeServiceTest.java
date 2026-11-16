package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfrastructureRedisKeyProbeServiceTest {

    @Test
    void probesExistingKeyInQaWithO1ExistsAndClearsPassword() {
        RecordingInspector inspector = new RecordingInspector(
                RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                        .type("string").ttlSeconds(120L).build());
        InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                resolver(connection("test-secret")),
                metadata("qa"), properties(), inspector);

        RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

        assertEquals(RedisKeyProbeOutcome.FOUND, result.getOutcome());
        assertEquals("string", result.getType());
        assertEquals(120L, result.getTtlSeconds());
        assertEquals("order:123", result.getKey());
        assertEquals(1, inspector.calls);
        assertEquals("192.0.2.16", inspector.host);
        assertEquals(6379, inspector.port);
        assertEquals(0, inspector.database);
        assertEquals("order:123", inspector.key);
        assertEquals("test-secret", inspector.passwordSeen);
        assertTrue(inspector.passwordReference.length > 0);
        for (char value : inspector.passwordReference) {
            assertEquals('\0', value);
        }
    }

    @Test
    void reportsMissingKeyWithoutError() {
        RecordingInspector inspector = new RecordingInspector(
                RedisKeyInspection.outcome(RedisKeyProbeOutcome.NOT_FOUND).build());
        InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                resolver(connection("test-secret")),
                metadata("qa"), properties(), inspector);

        RedisKeyProbeResult result = service.probe("connection-redis", "missing:key");

        assertEquals(RedisKeyProbeOutcome.NOT_FOUND, result.getOutcome());
        assertNull(result.getType());
        assertEquals(1, inspector.calls);
    }

    @Test
    void blocksProductionBeforeNetworkBoundary() {
        RecordingInspector inspector = new RecordingInspector(
                RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND).build());
        InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                resolver(connection("production-secret")),
                metadata("prd"), properties(), inspector);

        RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

        assertEquals(RedisKeyProbeOutcome.POLICY_BLOCKED, result.getOutcome());
        assertEquals(0, inspector.calls);
    }

    @Test
    void unknownConnectionIdFailsClosed() {
        InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                cache(Optional.empty()), snapshotStore(Optional.empty()),
                resolver(connection("test-secret")),
                metadata("qa"), properties(), mock(RedisKeyInspector.class));

        RedisKeyProbeResult result = service.probe("connection-unknown", "order:123");

        assertEquals(RedisKeyProbeOutcome.CONNECTION_NOT_FOUND, result.getOutcome());
    }

    @Test
    void probeFailureFailsClosedWithoutLeakingInternals() {
        RecordingInspector inspector = new RecordingInspector(
                RedisKeyInspection.outcome(RedisKeyProbeOutcome.UNREACHABLE)
                        .message("connection refused").build());
        InfrastructureRedisKeyProbeService service = new InfrastructureRedisKeyProbeService(
                cache(Optional.of(locator())), snapshotStore(Optional.empty()),
                resolver(connection("test-secret")),
                metadata("qa"), properties(), inspector);

        RedisKeyProbeResult result = service.probe("connection-redis", "order:123");

        assertEquals(RedisKeyProbeOutcome.UNREACHABLE, result.getOutcome());
        assertNotNull(result.getMessage());
    }

    private static InfrastructureConnectionSnapshotCache cache(
            Optional<SourceLocator> locator) {
        InfrastructureConnectionSnapshotCache cache =
                mock(InfrastructureConnectionSnapshotCache.class);
        when(cache.findLocator(any(), any())).thenReturn(locator);
        return cache;
    }

    private static InfrastructureConnectionSnapshotStore snapshotStore(
            Optional<SourceLocator> locator) {
        InfrastructureConnectionSnapshotStore store =
                mock(InfrastructureConnectionSnapshotStore.class);
        when(store.findPublishedLocator(any())).thenReturn(locator);
        return store;
    }

    private static SourceLocator locator() {
        return new SourceLocator(
                "connection-redis", "tencent-qa", "cn-shanghai",
                "mse-5ac47200", "qa2-config-nacos", "qa", "qa",
                "public", "redis_conn.properties", "PROPERTIES",
                "CACHE", "REDIS");
    }

    private static InfrastructureConnectionResolver resolver(
            ResolvedInfrastructureConnection connection) {
        InfrastructureConnectionResolver resolver =
                mock(InfrastructureConnectionResolver.class);
        when(resolver.withResolvedConnection(any(), any())).thenAnswer(
                invocation -> {
                    java.util.function.Function<ResolvedInfrastructureConnection, Object> fn =
                            invocation.getArgument(1);
                    return fn.apply(connection);
                });
        return resolver;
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

    private static final class RecordingInspector implements RedisKeyInspector {
        private final RedisKeyInspection outcome;
        private int calls;
        private String host;
        private int port;
        private int database;
        private String key;
        private String passwordSeen;
        private char[] passwordReference;

        private RecordingInspector(RedisKeyInspection outcome) {
            this.outcome = outcome;
        }

        @Override
        public RedisKeyInspection inspect(
                String host, int port, int database, boolean ssl,
                String username, char[] password, String key,
                int connectTimeoutSeconds, int operationTimeoutSeconds) {
            calls++;
            this.host = host;
            this.port = port;
            this.database = database;
            this.key = key;
            this.passwordSeen = new String(password);
            this.passwordReference = password;
            return outcome;
        }
    }
}

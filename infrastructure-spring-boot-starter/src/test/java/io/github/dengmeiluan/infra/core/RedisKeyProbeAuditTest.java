package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 Redis Key 探针审计闭环：记录 connectionId / environment / outcome，且绝不泄露 key 值。
 */
class RedisKeyProbeAuditTest {

    @Test
    void recordsAuditWithConnectionIdEnvironmentAndOutcomeWithoutLoggingKeyValues() {
        SourceLocator locator = new SourceLocator(
                "conn-redis-qa", "aliyun-qa", "cn-shanghai", "r-qa",
                "qa-nacos", "qa", "qa", "public",
                "redis.properties", "PROPERTIES", "CACHE", "REDIS");
        Map<String, String> safeFields = new LinkedHashMap<String, String>();
        safeFields.put("host", "10.0.0.50");
        safeFields.put("port", "6379");
        safeFields.put("database", "0");
        ResolvedInfrastructureConnection resolved = new ResolvedInfrastructureConnection(
                locator, "Redis QA", "10.0.0.50:6379", "",
                SecretState.AVAILABLE, "SUCCESS", null, safeFields,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap());

        InfrastructureConnectionSnapshotCache cache = mock(InfrastructureConnectionSnapshotCache.class);
        when(cache.findLocator(anyString(), any())).thenReturn(Optional.of(locator));
        InfrastructureConnectionSnapshotStore snapshotStore = mock(InfrastructureConnectionSnapshotStore.class);
        @SuppressWarnings("unchecked")
        InfrastructureConnectionResolver resolver = mock(InfrastructureConnectionResolver.class);
        when(resolver.withResolvedConnection(any(SourceLocator.class), any(Function.class)))
                .thenAnswer(inv -> ((Function<ResolvedInfrastructureConnection, Object>) inv.getArgument(1))
                        .apply(resolved));
        InfrastructureSourceMetadataEnricher enricher = mock(InfrastructureSourceMetadataEnricher.class);
        InfrastructureSourceMetadata meta = new InfrastructureSourceMetadata(
                "qa", "NACOS", "qa-nacos", "cn-shanghai", "r-qa", "Redis QA",
                "10.0.0.1:8848", "public", "public", null);
        when(enricher.enrich(locator)).thenReturn(meta);

        RedisKeyInspector inspector = mock(RedisKeyInspector.class);
        when(inspector.inspect(anyString(), anyInt(), anyInt(), anyBoolean(), any(), any(), anyString(),
                anyBoolean(), anyInt(), anyInt()))
                .thenReturn(RedisKeyInspection.outcome(RedisKeyProbeOutcome.FOUND)
                        .type("string")
                        .ttlSeconds(120L)
                        .value("SENSITIVE_KEY_VALUE_999", false)
                        .build());

        List<InfraAuditEvent> events = new ArrayList<InfraAuditEvent>();
        InfrastructureRedisKeyProbeService probeService = new InfrastructureRedisKeyProbeService(
                cache, snapshotStore, resolver, enricher, new InfrastructureModuleProperties(),
                inspector, Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC));
        probeService.setAuditLogger(events::add);
        probeService.setSecurityContext(new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(5L, "probe-user", Collections.singleton("infra:connection:view"));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        });

        RedisKeyProbeResult res = probeService.probe("conn-redis-qa", "session:token:12345");
        assertEquals(RedisKeyProbeOutcome.FOUND, res.getOutcome());
        assertEquals(1, events.size());
        InfraAuditEvent ev = events.get(0);
        assertEquals("REDIS_KEY_PROBE", ev.getAction());
        assertTrue(ev.isSuccess());
        assertTrue(ev.getResource().contains("connectionId=conn-redis-qa"));
        assertTrue(ev.getResource().contains("env=qa"));
        assertTrue(ev.getResource().contains("outcome=FOUND"));
        assertFalse(ev.getResource().contains("SENSITIVE_KEY_VALUE_999"), "审计绝不得记录 Redis 键值");
        assertFalse(String.valueOf(ev.getErrorMsg()).contains("SENSITIVE_KEY_VALUE_999"));
    }
}

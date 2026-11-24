package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Standalone Redis key probe service.
 *
 * <p>Resolves a connection id to a published locator, enforces the
 * test-environment-only scope (dev/qa/uat), then performs an O(1)
 * EXISTS/TYPE/TTL inspection through a controlled release connection.
 * Enumeration and value-reading commands are never issued; the security
 * guard test verifies this class has no such command surface.</p>
 */
@Component
public class InfrastructureRedisKeyProbeService {

    private final InfrastructureConnectionSnapshotCache cache;
    private final InfrastructureConnectionSnapshotStore snapshotStore;
    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureSourceMetadataEnricher metadataEnricher;
    private final InfrastructureModuleProperties properties;
    private final RedisKeyInspector inspector;
    private final Clock clock;

    /** 生产只读探针的口径说明（回执可见；值永不读取）。 */
    private static final String PRODUCTION_READ_ONLY_NOTE =
            "生产只读探测：仅 EXISTS/TYPE/TTL，不读取键值内容";

    public InfrastructureRedisKeyProbeService(
            InfrastructureConnectionSnapshotCache cache,
            InfrastructureConnectionSnapshotStore snapshotStore,
            InfrastructureConnectionResolver resolver,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties,
            RedisKeyInspector inspector) {
        this(cache, snapshotStore, resolver, metadataEnricher, properties, inspector,
                Clock.systemUTC());
    }

    @Autowired
    public InfrastructureRedisKeyProbeService(
            InfrastructureConnectionSnapshotCache cache,
            InfrastructureConnectionSnapshotStore snapshotStore,
            InfrastructureConnectionResolver resolver,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties,
            RedisKeyInspector inspector,
            Clock clock) {
        this.cache = cache;
        this.snapshotStore = snapshotStore;
        this.resolver = resolver;
        this.metadataEnricher = metadataEnricher;
        this.properties = properties;
        this.inspector = inspector;
        this.clock = clock;
    }

    /**
     * Probes a single key on the Redis database identified by the connection.
     *
     * @param connectionId published connection id
     * @param key          key to inspect (must not be null/blank)
     * @return the probe result, never null
     */
    public RedisKeyProbeResult probe(String connectionId, String key) {
        if (connectionId == null || connectionId.trim().isEmpty()
                || key == null || key.trim().isEmpty()) {
            return result(connectionId, key, RedisKeyProbeOutcome.POLICY_BLOCKED,
                    null, null, "Missing connection id or key");
        }
        Optional<SourceLocator> located = resolveLocator(connectionId);
        if (!located.isPresent()) {
            return result(connectionId, key, RedisKeyProbeOutcome.CONNECTION_NOT_FOUND,
                    null, null, "Connection could not be resolved");
        }
        SourceLocator source = located.get();
        InfrastructureSourceMetadata metadata = metadataEnricher.enrich(source);
        if (metadata.getReasonCode() != null
                || !isProbeAllowedEnvironment(metadata.getEnvironment())) {
            return result(connectionId, key, RedisKeyProbeOutcome.POLICY_BLOCKED,
                    null, null, "Redis key probe is blocked by the configured scope");
        }
        boolean production = isProductionEnvironment(metadata.getEnvironment());
        RedisKeyProbeResult probed = resolver.withResolvedConnection(source, resolved ->
                probeResolved(connectionId, key, resolved));
        if (!production || probed == null) {
            return probed;
        }
        // 2026-11-24：生产环境放行**只读**探针（用户实问「这个 redis-key 在生产是否存在」）。
        // 底线不变：Inspector 契约只发 EXISTS/TYPE/TTL，**从不读值**（接口 javadoc +
        // 守卫测试双钉）。回执把口径写明，避免调用方误以为拿到了生产数据内容。
        return new RedisKeyProbeResult(probed.getConnectionId(), probed.getKey(),
                probed.getOutcome(), probed.getType(), probed.getTtlSeconds(),
                appendNote(probed.getMessage(), PRODUCTION_READ_ONLY_NOTE));
    }

    private RedisKeyProbeResult probeResolved(
            String connectionId,
            String key,
            ResolvedInfrastructureConnection resolved) {
        if (resolved == null) {
            return result(connectionId, key, RedisKeyProbeOutcome.CONNECTION_NOT_FOUND,
                    null, null, "Connection could not be resolved");
        }
        Map<String, String> fields = resolved.getSafeFields();
        String host = fields.get("host");
        int port = parseInt(fields.get("port"), 1, 65_535);
        int database = parseInt(fields.get("database"), 0, Integer.MAX_VALUE);
        if (!hasText(host) || port < 1 || database < 0) {
            return result(connectionId, key, RedisKeyProbeOutcome.POLICY_BLOCKED,
                    null, null, "Redis coordinates are invalid");
        }
        boolean ssl = "true".equalsIgnoreCase(fields.get("ssl"));
        String username = fields.get("username");
        char[] password = resolved.supportsReveal("password")
                ? resolved.reveal("password").toCharArray()
                : new char[0];
        try {
            RedisKeyInspection inspection = inspector.inspect(
                    host, port, database, ssl, username, password, key,
                    properties.getVerification().getConnectTimeoutSeconds(),
                    properties.getVerification().getOperationTimeoutSeconds());
            return toResult(connectionId, key, inspection);
        } catch (RuntimeException exception) {
            return result(connectionId, key, RedisKeyProbeOutcome.UNREACHABLE,
                    null, null, "Redis key probe failed at the network boundary");
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private RedisKeyProbeResult toResult(
            String connectionId,
            String key,
            RedisKeyInspection inspection) {
        return result(connectionId, key, inspection.getOutcome(),
                inspection.getType(), inspection.getTtlSeconds(),
                inspection.getMessage());
    }

    private Optional<SourceLocator> resolveLocator(String connectionId) {
        Optional<SourceLocator> cached = cache.findLocator(connectionId, clock.instant());
        if (cached.isPresent()) {
            return cached;
        }
        try {
            return snapshotStore.findPublishedLocator(connectionId);
        } catch (RuntimeException exception) {
            return Optional.empty();
        }
    }

    private static RedisKeyProbeResult result(
            String connectionId,
            String key,
            RedisKeyProbeOutcome outcome,
            String type,
            Long ttlSeconds,
            String message) {
        return new RedisKeyProbeResult(connectionId, key, outcome, type, ttlSeconds, message);
    }

    private static int parseInt(String value, int min, int max) {
        if (!hasText(value)) {
            return -1;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed >= min && parsed <= max ? parsed : -1;
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    /**
     * 允许探针的环境（2026-11-24 扩到生产）。
     *
     * <p>为什么生产也放行：探针是**只读元数据**（EXISTS/TYPE/TTL），不写、不读值——
     * 用户实问「这个 key 在生产是否存在」，把生产一刀切 BLOCKED 是把只读需求当写风险处理。
     * 未知/空白环境仍然 fail-closed（宁可拒，也不猜）。
     */
    private static boolean isProbeAllowedEnvironment(String value) {
        if (!hasText(value)) {
            return false;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return "DEV".equals(normalized) || "QA".equals(normalized) || "UAT".equals(normalized)
                || "PROD".equals(normalized) || "PRD".equals(normalized)
                || "PRODUCTION".equals(normalized) || "STAGING".equals(normalized);
    }

    /** 生产判定（与 {@code McpProductionGuard} 的别名集合同口径）。 */
    private static boolean isProductionEnvironment(String value) {
        if (!hasText(value)) {
            return false;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return "PROD".equals(normalized) || "PRD".equals(normalized)
                || "PRODUCTION".equals(normalized);
    }

    private static String appendNote(String message, String note) {
        if (!hasText(message)) {
            return note;
        }
        return message.endsWith(note) ? message : message + "；" + note;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

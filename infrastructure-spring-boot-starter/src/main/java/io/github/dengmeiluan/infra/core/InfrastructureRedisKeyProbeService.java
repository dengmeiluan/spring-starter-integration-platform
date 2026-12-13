package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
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
    private InfrastructureAuditLogger auditLogger;
    private InfrastructureSecurityContext securityContext;

    /** 生产回执口径：只读探针不给值内容（测试域才开放 key-value 查询）。 */
    private static final String PRODUCTION_READ_ONLY_NOTE =
            "生产只读探测：仅 EXISTS/TYPE/TTL；取值查询只在测试域（dev/qa/uat）开放";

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

    @Autowired(required = false)
    void setAuditLogger(InfrastructureAuditLogger auditLogger) {
        this.auditLogger = auditLogger;
    }

    @Autowired(required = false)
    void setSecurityContext(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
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
            RedisKeyProbeResult blocked = result(connectionId, key, RedisKeyProbeOutcome.POLICY_BLOCKED,
                    null, null, "Missing connection id or key");
            auditProbe(connectionId, null, blocked.getOutcome(), false, "POLICY_BLOCKED");
            return blocked;
        }
        Optional<SourceLocator> located = resolveLocator(connectionId);
        if (!located.isPresent()) {
            RedisKeyProbeResult notFound = result(connectionId, key, RedisKeyProbeOutcome.CONNECTION_NOT_FOUND,
                    null, null, "Connection could not be resolved");
            auditProbe(connectionId, null, notFound.getOutcome(), false, "CONNECTION_NOT_FOUND");
            return notFound;
        }
        SourceLocator source = located.get();
        InfrastructureSourceMetadata metadata = metadataEnricher.enrich(source);
        /*
         * 2026-11-24 宿主实测补强：环境门此前**只看** Nacos 数据面登记元数据。
         * 宿主未启用 nacos-data-plane-instances（或连接不是 Nacos 配置解析而来）时
         * 元数据恒不可得 → 探针一律 POLICY_BLOCKED，用户问「这个 key 在哪个环境存在」
         * 能力形同虚设。回退顺序：登记元数据 → 可发布快照里的连接行 environment
         * （连接中心展示与 DBX 生产只读标记共用的同一个事实）→ 都没有才 fail-closed。
         */
        String environment = metadata.getEnvironment();
        if (!isProbeAllowedEnvironment(environment)) {
            environment = cache.findConnectionEnvironment(connectionId, clock.instant())
                    .orElse(null);
        }
        if (!isProbeAllowedEnvironment(environment)) {
            // 冷启动（L1 尚未被 list 预热）时从持久快照恢复同一事实——探针不应要求
            // 「先 list 一次才能问 key」。
            environment = publishedEnvironment(connectionId);
        }
        if (!isProbeAllowedEnvironment(environment)) {
            RedisKeyProbeResult blocked = result(connectionId, key, RedisKeyProbeOutcome.POLICY_BLOCKED,
                    null, null, "Redis key probe is blocked by the configured scope");
            auditProbe(connectionId, environment, blocked.getOutcome(), false, "BLOCKED_BY_POLICY");
            return blocked;
        }
        // 统一以 EnvironmentDomains 裁决：仅白名单测试域（dev/qa/uat）允许下推 readValue=true；
        // 生产、预发（staging/pre/gray）、多套环境（qa2/uat2/intl-prd/spider）及未知环境一律
        // readValue=false，探针层不发任何取值命令，零字节值内容离开 Redis。
        boolean production = EnvironmentDomains.isProductionDomain(environment);
        boolean readValue = EnvironmentDomains.isTestEnvironment(environment);
        RedisKeyProbeResult probed = resolver.withResolvedConnection(source, resolved ->
                probeResolved(connectionId, key, readValue, resolved));
        if (probed == null) {
            auditProbe(connectionId, environment, null, false, "PROBE_NULL");
            return null;
        }
        RedisKeyProbeResult finalResult;
        if (!production) {
            // 测试域（dev/qa/uat）：key-value 查询开放，值为 string 键的（已打码/截断）实际内容，
            // 集合类型附 O(1) 基数。
            finalResult = probed;
        } else {
            // 纵深防御：即使自定义 inspector 误回传了值或基数，服务层仍强制剥离并附生产只读口径。
            finalResult = new RedisKeyProbeResult(probed.getConnectionId(), probed.getKey(),
                    probed.getOutcome(), probed.getType(), probed.getTtlSeconds(), null, false, null,
                    appendNote(probed.getMessage(), PRODUCTION_READ_ONLY_NOTE));
        }
        RedisKeyProbeOutcome outcome = finalResult.getOutcome();
        boolean ok = outcome == RedisKeyProbeOutcome.FOUND || outcome == RedisKeyProbeOutcome.NOT_FOUND;
        auditProbe(connectionId, environment, outcome, ok, ok || outcome == null ? null : outcome.name());
        return finalResult;
    }

    private void auditProbe(String connectionId, String environment, RedisKeyProbeOutcome outcome,
                            boolean success, String errorMsg) {
        if (auditLogger == null) {
            return;
        }
        try {
            InfraUser user = securityContext == null ? null : securityContext.currentUser();
            String safeConnId = safeAuditToken(connectionId);
            String safeEnv = safeAuditToken(environment);
            String outcomeName = outcome == null ? "UNKNOWN" : outcome.name();
            String resource = "connectionId=" + safeConnId
                    + ";env=" + safeEnv
                    + ";outcome=" + outcomeName;
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure-connections")
                    .action("REDIS_KEY_PROBE")
                    .userId(user == null ? null : user.getId())
                    .username(user == null ? null : user.getUsername())
                    .method("POST")
                    .url("/api/infrastructure/connections/" + safeConnId + "/redis-key/probe")
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(resource)
                    .build());
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断探测返回
        }
    }

    private static String safeAuditToken(String raw) {
        if (!hasText(raw)) {
            return "-";
        }
        String sanitized = raw.replaceAll("[\\r\\n\\t,; ]+", "_").trim();
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }

    private RedisKeyProbeResult probeResolved(
            String connectionId,
            String key,
            boolean readValue,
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
                    host, port, database, ssl, username, password, key, readValue,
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
        return new RedisKeyProbeResult(connectionId, key, inspection.getOutcome(),
                inspection.getType(), inspection.getTtlSeconds(), inspection.getValue(),
                inspection.isValueTruncated(), inspection.getCardinality(),
                inspection.getMessage());
    }

    /** 持久快照里的连接行环境（冷启动回退；任何读失败都按「不可得」处理）。 */
    private String publishedEnvironment(String connectionId) {
        try {
            Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> snapshot =
                    snapshotStore.loadPublished(clock.instant());
            if (!snapshot.isPresent() || snapshot.get().getList() == null
                    || snapshot.get().getList().getRecords() == null) {
                return null;
            }
            for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO record
                    : snapshot.get().getList().getRecords()) {
                if (record != null && connectionId.equals(record.getConnectionId())) {
                    String environment = record.getEnvironment();
                    if (environment != null && !environment.trim().isEmpty()) {
                        return environment.trim();
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 快照损坏/不可达 → 环境不可得，保持 fail-closed
        }
        return null;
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
        return new RedisKeyProbeResult(connectionId, key, outcome, type, ttlSeconds,
                null, false, message);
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
     * 允许探针的环境（只读元数据 EXISTS/TYPE/PTTL）：覆盖全部可识别环境标签
     * （dev/qa/uat/qa2/uat2/prod/prd/production/intl-prd/spider/staging/pre/gray 等）。
     * 未知/空白/占位值仍 fail-closed 拒探；取值能力则严格受 {@link EnvironmentDomains#isTestEnvironment}
     * 白名单约束，STAGING/PRE/GRAY/intl-prd/spider/qa2/uat2 一律只读元数据不读值。
     */
    private static boolean isProbeAllowedEnvironment(String value) {
        if (!hasText(value)) {
            return false;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if ("UNKNOWN".equals(normalized) || "NONE".equals(normalized)
                || "N/A".equals(normalized) || "NULL".equals(normalized)
                || "UNSPECIFIED".equals(normalized)) {
            return false;
        }
        if (EnvironmentDomains.isTestEnvironment(normalized)) {
            return true;
        }
        if (normalized.contains("生产") || normalized.contains("测试") || normalized.contains("预发")) {
            return true;
        }
        String[] tokens = normalized.split("[^A-Z0-9]+");
        for (String token : tokens) {
            if (isRecognizedEnvironmentToken(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRecognizedEnvironmentToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        return token.matches("(?:DEV|QA|UAT|TEST|SIT|PROD|PRD|STAGING|STAGE|PRE|GRAY|GREY|CANARY|SPIDER|LIVE|BETA|DEMO)\\d*")
                || "PRODUCTION".equals(token)
                || "PREPROD".equals(token)
                || "ONLINE".equals(token)
                || "SANDBOX".equals(token)
                || "PERF".equals(token)
                || "STRESS".equals(token)
                || "DR".equals(token);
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

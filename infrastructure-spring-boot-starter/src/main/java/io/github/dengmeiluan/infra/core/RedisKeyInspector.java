package io.github.dengmeiluan.infra.core;

/**
 * Single-key Redis inspector.
 *
 * <p><b>2026-11-29 契约变更</b>（用户裁决「REDIS 仅仅提供 key-value 查询即可」）：
 * 允许对 <b>string</b> 类型键读取一次值（GET），用于 key-value 查询；值必须经
 * {@link RedisValueMasker} 截断与凭据形态打码后才可外露。仍然禁止：
 * 枚举（KEYS/SCAN）、非 string 类型的多字段读取（HGETALL/LRANGE/ZRANGE 等）、
 * 任何写命令。生产环境是否开放取值由上层服务按环境裁决（见
 * {@code InfrastructureRedisKeyProbeService}），本接口不自行判断环境。</p>
 */
public interface RedisKeyInspector {

    /**
     * Inspects a single key in read-only metadata mode (fail-closed: never reads values).
     *
     * @param host                     redis host
     * @param port                     redis port
     * @param database                 logical database index
     * @param ssl                      whether the connection uses TLS
     * @param username                 optional ACL username (may be null)
     * @param password                 credential (caller owns and clears it)
     * @param key                      key to inspect (must not be null/blank)
     * @param connectTimeoutSeconds    connect timeout cap
     * @param operationTimeoutSeconds  per-command timeout cap
     * @return the inspection outcome, never null
     */
    RedisKeyInspection inspect(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            String key,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds);

    /**
     * Inspects a single key with explicit value-reading control.
     *
     * <p>When {@code readValue == false} (production / staging / unknown environments),
     * implementations MUST NOT issue value-reading commands (only EXISTS/TYPE/PTTL/STRLEN
     * metadata — zero value bytes may leave Redis). When {@code readValue == true}
     * (test environments only), string keys may read a masked/truncated preview and
     * collection types may report O(1) cardinality.</p>
     */
    default RedisKeyInspection inspect(
            String host,
            int port,
            int database,
            boolean ssl,
            String username,
            char[] password,
            String key,
            boolean readValue,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        RedisKeyInspection inspection = inspect(
                host, port, database, ssl, username, password, key,
                connectTimeoutSeconds, operationTimeoutSeconds);
        if (!readValue && inspection != null
                && (inspection.getValue() != null || inspection.getCardinality() != null)) {
            return RedisKeyInspection.outcome(inspection.getOutcome())
                    .type(inspection.getType())
                    .ttlSeconds(inspection.getTtlSeconds())
                    .message(inspection.getMessage())
                    .build();
        }
        return inspection;
    }
}

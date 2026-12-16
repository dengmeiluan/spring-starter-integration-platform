package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO;

import java.util.Objects;

/**
 * User-facing result of a Redis key probe request.
 *
 * <p>2026-11-29：新增 {@code value}/{@code valueTruncated}（测试域 key-value 查询）。
 * 手写不可变类而非 {@code @Value}——后者只生成全参构造器，旧 6 参调用点（MCP 与
 * 多个测试替身）会被迫改签名，而这里只是「多了一个可选信息」。</p>
 */
public final class RedisKeyProbeResult {

    private final String connectionId;
    private final String key;
    private final RedisKeyProbeOutcome outcome;
    private final String type;
    private final Long ttlSeconds;
    private final String value;
    private final boolean valueTruncated;
    private final Long cardinality;
    private final String message;

    public RedisKeyProbeResult(String connectionId, String key, RedisKeyProbeOutcome outcome,
                               String type, Long ttlSeconds, String value,
                               boolean valueTruncated, Long cardinality, String message) {
        this.connectionId = connectionId;
        this.key = key;
        this.outcome = outcome;
        this.type = type;
        this.ttlSeconds = ttlSeconds;
        this.value = value;
        this.valueTruncated = valueTruncated;
        this.cardinality = cardinality;
        this.message = message;
    }

    public RedisKeyProbeResult(String connectionId, String key, RedisKeyProbeOutcome outcome,
                               String type, Long ttlSeconds, String value,
                               boolean valueTruncated, String message) {
        this(connectionId, key, outcome, type, ttlSeconds, value, valueTruncated, null, message);
    }

    /** 无值形态（非 string 键 / 生产只读回执 / 各类失败）。 */
    public RedisKeyProbeResult(String connectionId, String key, RedisKeyProbeOutcome outcome,
                               String type, Long ttlSeconds, String message) {
        this(connectionId, key, outcome, type, ttlSeconds, null, false, null, message);
    }

    public String getConnectionId() {
        return connectionId;
    }

    public String getKey() {
        return key;
    }

    public RedisKeyProbeOutcome getOutcome() {
        return outcome;
    }

    public String getType() {
        return type;
    }

    public Long getTtlSeconds() {
        return ttlSeconds;
    }

    public String getValue() {
        return value;
    }

    public boolean isValueTruncated() {
        return valueTruncated;
    }

    public Long getCardinality() {
        return cardinality;
    }

    public String getMessage() {
        return message;
    }

    public RedisKeyProbeResultVO toVO() {
        return new RedisKeyProbeResultVO(
                connectionId, key, outcome.name(), type, ttlSeconds,
                value, valueTruncated, cardinality, message);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof RedisKeyProbeResult)) {
            return false;
        }
        RedisKeyProbeResult that = (RedisKeyProbeResult) other;
        return valueTruncated == that.valueTruncated
                && Objects.equals(connectionId, that.connectionId)
                && Objects.equals(key, that.key)
                && outcome == that.outcome
                && Objects.equals(type, that.type)
                && Objects.equals(ttlSeconds, that.ttlSeconds)
                && Objects.equals(value, that.value)
                && Objects.equals(cardinality, that.cardinality)
                && Objects.equals(message, that.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(connectionId, key, outcome, type, ttlSeconds, value,
                valueTruncated, cardinality, message);
    }

    @Override
    public String toString() {
        return "RedisKeyProbeResult(connectionId=" + connectionId + ", key=" + key
                + ", outcome=" + outcome + ", type=" + type + ", ttlSeconds=" + ttlSeconds
                + ", valueTruncated=" + valueTruncated + ", cardinality=" + cardinality
                + ", message=" + message + ")";
    }
}

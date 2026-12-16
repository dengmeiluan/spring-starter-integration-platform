package io.github.dengmeiluan.infra.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Objects;

public final class RedisKeyProbeResultVO {
    private final String connectionId;
    private final String key;
    private final String outcome;
    private final String type;
    private final Long ttlSeconds;
    private final String value;
    private final boolean valueTruncated;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final Long cardinality;
    private final String message;

    public RedisKeyProbeResultVO(
            String connectionId,
            String key,
            String outcome,
            String type,
            Long ttlSeconds,
            String value,
            boolean valueTruncated,
            String message) {
        this(connectionId, key, outcome, type, ttlSeconds, value, valueTruncated, null, message);
    }

    public RedisKeyProbeResultVO(
            String connectionId,
            String key,
            String outcome,
            String type,
            Long ttlSeconds,
            String value,
            boolean valueTruncated,
            Long cardinality,
            String message) {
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

    public String getConnectionId() {
        return connectionId;
    }

    public String getKey() {
        return key;
    }

    public String getOutcome() {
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

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof RedisKeyProbeResultVO)) {
            return false;
        }
        RedisKeyProbeResultVO that = (RedisKeyProbeResultVO) other;
        return valueTruncated == that.valueTruncated
                && Objects.equals(connectionId, that.connectionId)
                && Objects.equals(key, that.key)
                && Objects.equals(outcome, that.outcome)
                && Objects.equals(type, that.type)
                && Objects.equals(ttlSeconds, that.ttlSeconds)
                && Objects.equals(value, that.value)
                && Objects.equals(cardinality, that.cardinality)
                && Objects.equals(message, that.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(connectionId, key, outcome, type, ttlSeconds,
                value, valueTruncated, cardinality, message);
    }

    @Override
    public String toString() {
        return "RedisKeyProbeResultVO(connectionId=" + connectionId + ", key=" + key
                + ", outcome=" + outcome + ", type=" + type + ", ttlSeconds=" + ttlSeconds
                + ", valueTruncated=" + valueTruncated + ", cardinality=" + cardinality
                + ", message=" + message + ")";
    }
}

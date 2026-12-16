package io.github.dengmeiluan.infra.core;

/**
 * Raw outcome of a single key inspection on a Redis database.
 *
 * <p>2026-11-29（用户裁决「REDIS 仅仅提供 key-value 查询即可」）：在 EXISTS/TYPE/TTL
 * 之外增加 {@code value}——仅 string 类型按键读取一次，供测试域 key-value 查询使用。
 * 值由探针侧截断与凭据形态打码（{@link RedisValueMasker}），本类只承载结果。</p>
 */
public final class RedisKeyInspection {

    private final RedisKeyProbeOutcome outcome;
    private final String type;
    private final Long ttlSeconds;
    private final String message;
    private final String value;
    private final boolean valueTruncated;
    private final Long cardinality;

    private RedisKeyInspection(
            RedisKeyProbeOutcome outcome,
            String type,
            Long ttlSeconds,
            String message,
            String value,
            boolean valueTruncated,
            Long cardinality) {
        this.outcome = outcome;
        this.type = type;
        this.ttlSeconds = ttlSeconds;
        this.message = message;
        this.value = value;
        this.valueTruncated = valueTruncated;
        this.cardinality = cardinality;
    }

    public static Builder outcome(RedisKeyProbeOutcome outcome) {
        if (outcome == null) {
            throw new IllegalArgumentException("outcome is required");
        }
        return new Builder(outcome);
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

    public String getMessage() {
        return message;
    }

    /** string 类型的键值（已截断/打码）；非 string 或未读取时为 null。 */
    public String getValue() {
        return value;
    }

    /** 值是否因超出上限被截断（true 时界面必须显式提示「已截断」）。 */
    public boolean isValueTruncated() {
        return valueTruncated;
    }

    /** 非生产环境下集合类型（hash/list/set/zset）的元素基数；生产或非集合类型为 null。 */
    public Long getCardinality() {
        return cardinality;
    }

    public static final class Builder {
        private final RedisKeyProbeOutcome outcome;
        private String type;
        private Long ttlSeconds;
        private String message;
        private String value;
        private boolean valueTruncated;
        private Long cardinality;

        private Builder(RedisKeyProbeOutcome outcome) {
            this.outcome = outcome;
        }

        public Builder type(String value) {
            this.type = value;
            return this;
        }

        public Builder ttlSeconds(Long value) {
            this.ttlSeconds = value;
            return this;
        }

        public Builder message(String value) {
            this.message = value;
            return this;
        }

        public Builder value(String value, boolean truncated) {
            this.value = value;
            this.valueTruncated = truncated;
            return this;
        }

        public Builder cardinality(Long value) {
            this.cardinality = value;
            return this;
        }

        public RedisKeyInspection build() {
            return new RedisKeyInspection(outcome, type, ttlSeconds, message, value, valueTruncated, cardinality);
        }
    }
}

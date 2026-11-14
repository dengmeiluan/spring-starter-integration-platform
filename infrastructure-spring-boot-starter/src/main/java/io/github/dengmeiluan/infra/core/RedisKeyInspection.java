package io.github.dengmeiluan.infra.core;

/**
 * Raw outcome of a single O(1) key inspection on a Redis database.
 */
public final class RedisKeyInspection {

    private final RedisKeyProbeOutcome outcome;
    private final String type;
    private final Long ttlSeconds;
    private final String message;

    private RedisKeyInspection(
            RedisKeyProbeOutcome outcome,
            String type,
            Long ttlSeconds,
            String message) {
        this.outcome = outcome;
        this.type = type;
        this.ttlSeconds = ttlSeconds;
        this.message = message;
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

    public static final class Builder {
        private final RedisKeyProbeOutcome outcome;
        private String type;
        private Long ttlSeconds;
        private String message;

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

        public RedisKeyInspection build() {
            return new RedisKeyInspection(outcome, type, ttlSeconds, message);
        }
    }
}

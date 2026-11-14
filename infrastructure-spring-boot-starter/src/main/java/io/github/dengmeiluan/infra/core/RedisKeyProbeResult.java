package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO;
import lombok.Value;

/**
 * User-facing result of a Redis key probe request.
 */
@Value
public class RedisKeyProbeResult {

    String connectionId;
    String key;
    RedisKeyProbeOutcome outcome;
    String type;
    Long ttlSeconds;
    String message;

    public RedisKeyProbeResultVO toVO() {
        return new RedisKeyProbeResultVO(
                connectionId, key, outcome.name(), type, ttlSeconds, message);
    }
}

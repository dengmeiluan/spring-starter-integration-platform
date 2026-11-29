package io.github.dengmeiluan.infra.vo;

import lombok.Value;

@Value
public class RedisKeyProbeResultVO {
    String connectionId;
    String key;
    String outcome;
    String type;
    Long ttlSeconds;
    String value;
    boolean valueTruncated;
    String message;
}

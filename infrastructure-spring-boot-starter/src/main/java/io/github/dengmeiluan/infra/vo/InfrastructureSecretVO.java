package io.github.dengmeiluan.infra.vo;

import lombok.ToString;
import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructureSecretVO {
    @ToString.Exclude
    String value;
    Instant expiresAt;
}

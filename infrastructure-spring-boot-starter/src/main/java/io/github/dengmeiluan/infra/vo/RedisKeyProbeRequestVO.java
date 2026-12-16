package io.github.dengmeiluan.infra.vo;

import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Data
public class RedisKeyProbeRequestVO {
    @NotBlank
    @Size(max = 512)
    private String key;
}

package io.github.dengmeiluan.infra.vo;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
public class RedisKeyProbeRequestVO {
    @NotBlank
    @Size(max = 512)
    private String key;
}

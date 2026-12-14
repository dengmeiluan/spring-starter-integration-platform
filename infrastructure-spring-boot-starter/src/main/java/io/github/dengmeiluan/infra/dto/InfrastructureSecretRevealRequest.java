package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import jakarta.validation.constraints.NotBlank;

@Data
public class InfrastructureSecretRevealRequest {
    @NotBlank
    private String field;
}

package io.github.dengmeiluan.infra.mcp.action;


import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;

/** Input contract for the read-only one-hop diagnostic action. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpDiagnoseRequest(
        @NotBlank String action,
        String serviceId,
        String resourceKey,
        String connectionId,
        String environment,
        String depth) {
}

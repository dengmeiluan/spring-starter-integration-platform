package io.github.dengmeiluan.infra.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.github.dengmeiluan.infra.core.InfrastructureTemplateKey;
import io.github.dengmeiluan.infra.core.InfrastructureExportDeduplicationMode;
import io.github.dengmeiluan.infra.core.InfrastructureProviderSelectionMode;
import lombok.Data;
import lombok.ToString;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import java.util.ArrayList;
import java.util.List;

@Data
public class InfrastructureExportRequest {

    @NotBlank
    private String requestId;

    @Valid
    @NotNull
    private InfrastructureBatchSelectionRequest selection;

    @NotEmpty
    @Size(max = 20)
    private List<InfrastructureTemplateKey> templateKeys = new ArrayList<>();

    private boolean includeCredentials;

    @NotNull
    private InfrastructureExportDeduplicationMode deduplicationMode =
            InfrastructureExportDeduplicationMode.UNIQUE_CONNECTION;

    @Size(max = 64)
    @Pattern(regexp = "[A-Za-z0-9_]*")
    private String preferredProvider;

    @NotNull
    private InfrastructureProviderSelectionMode providerSelectionMode =
            InfrastructureProviderSelectionMode.PREFER_WITH_FALLBACK;

    @ToString.Exclude
    private String confirmationToken;

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("导出请求包含不支持的字段");
    }
}

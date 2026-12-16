package io.github.dengmeiluan.infra.dto;

import io.github.dengmeiluan.infra.core.InfrastructureTemplateKey;
import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** 导出模板内容预览请求（复制/导出前「先看后拿」）。 */
@Data
public class InfrastructureConnectionTemplatePreviewRequest {

    @NotBlank
    private String connectionId;

    @NotBlank
    private String snapshotVersion;

    @NotNull
    private InfrastructureTemplateKey templateKey;
}

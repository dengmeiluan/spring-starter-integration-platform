package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 导出模板内容预览结果。renderable=false 时 blockReason 给出分档原因，
 * content 为 null——预览绝不触碰凭据字段（safeFields only）。
 */
@Value
public class InfrastructureExportTemplatePreviewVO {
    boolean renderable;
    String blockReason;
    String filename;
    String content;
    boolean truncated;

    public static InfrastructureExportTemplatePreviewVO blocked(String reason) {
        return new InfrastructureExportTemplatePreviewVO(false, reason, null, null, false);
    }
}

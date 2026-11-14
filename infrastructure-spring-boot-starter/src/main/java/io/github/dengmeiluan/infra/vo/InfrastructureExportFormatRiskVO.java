package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * Registry-owned risk metadata for one export template format, surfaced in
 * export preflight so the client can explain and default-untick risky formats.
 */
@Value
public class InfrastructureExportFormatRiskVO {
    String formatKey;
    String targetTool;
    String riskLevel;
    boolean containsShortLivedSecret;
}

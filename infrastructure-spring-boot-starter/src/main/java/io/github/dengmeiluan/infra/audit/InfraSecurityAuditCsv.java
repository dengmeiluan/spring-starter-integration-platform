package io.github.dengmeiluan.infra.audit;

import java.time.Instant;
import java.util.List;

/**
 * 统一安全审计 CSV 导出渲染器（UTF-8 BOM + 防公式注入）。
 *
 * <p>防公式注入口径：单元格文本若以 {@code =} / {@code +} / {@code -} / {@code @} / {@code \t} / {@code \r}
 * 开头，在 RFC-4180 引号转义之前统一前缀单引号 {@code '}，杜绝恶意 payload 在 Excel / Sheets /
 * LibreOffice 打开时被当成公式执行。</p>
 */
public final class InfraSecurityAuditCsv {

    public static final String SCHEMA_VERSION = "1";

    private static final String[] COLUMNS = {
            "occurredAt", "id", "channel", "actorType", "actorId", "actorName", "actorOwner", "keyId",
            "domain", "module", "action", "resource", "environment", "method", "path",
            "outcome", "riskLevel", "guardTriggered", "clientIp", "remoteIp", "requestId",
            "durationMs", "credentialScope", "argsDigest", "errorCode", "errorSummary",
            "integrityHash"
    };

    private InfraSecurityAuditCsv() {
    }

    public static String render(List<InfraSecurityAuditRecord> records) {
        StringBuilder out = new StringBuilder();
        out.append('\uFEFF');
        out.append(String.join(",", COLUMNS)).append("\r\n");
        if (records == null || records.isEmpty()) {
            return out.toString();
        }
        for (InfraSecurityAuditRecord record : records) {
            if (record == null) {
                continue;
            }
            String[] values = {
                    formatInstant(record.getOccurredAt()),
                    record.getId(),
                    record.getChannel(),
                    record.getActorType(),
                    record.getActorId(),
                    record.getActorName(),
                    record.getActorOwner(),
                    record.getKeyId(),
                    record.getDomain(),
                    record.getModule(),
                    record.getAction(),
                    record.getResource(),
                    record.getEnvironment(),
                    record.getMethod(),
                    record.getPath(),
                    record.getOutcome(),
                    record.getRiskLevel(),
                    record.getGuardTriggered(),
                    record.getClientIp(),
                    record.getRemoteIp(),
                    record.getRequestId(),
                    String.valueOf(record.getDurationMs()),
                    record.getCredentialScope(),
                    record.getArgsDigest(),
                    record.getErrorCode(),
                    record.getErrorSummary(),
                    record.getIntegrityHash()
            };
            for (int i = 0; i < values.length; i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(escapeCell(values[i]));
            }
            out.append("\r\n");
        }
        return out.toString();
    }

    static String formatInstant(long epochMs) {
        if (epochMs <= 0L) {
            return "";
        }
        return Instant.ofEpochMilli(epochMs).toString();
    }

    /**
     * 公式注入防护 + RFC-4180 CSV 转义。
     */
    public static String escapeCell(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String value = raw;
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            value = "'" + value;
        }
        boolean needsQuote = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        if (!needsQuote) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}

package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.UUID;

@Service
public class InfrastructureConnectionAuditService {

    private final InfrastructureAuditLogger auditLogger;
    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructureConnectionAuditService(InfrastructureAuditLogger auditLogger,
                                                InfrastructureAuditEnrichment auditEnrichment) {
        this.auditLogger = auditLogger;
        this.auditEnrichment = auditEnrichment;
    }

    public String newReceiptId() {
        return "infra-" + UUID.randomUUID().toString().replace("-", "");
    }

    public void record(String receiptId,
                       InfraUser user,
                       String action,
                       String requestId,
                       String selectionDigest,
                       Map<String, Integer> counts,
                       boolean productionReadOnly,
                       boolean success) {
        String resource = safeSummary(receiptId, requestId, selectionDigest,
                total(counts), productionReadOnly);
        auditEnrichment.setResource(resource);

        InfraAuditEvent event = InfraAuditEvent.builder()
                .module("基础设施")
                .action(clipAction(action, 64))
                .userId(user == null ? null : user.getId())
                .username(user == null ? null : user.getUsername())
                .method("INTERNAL")
                .url("/api/infrastructure/connections/export")
                .success(success)
                .resource(resource)
                .build();
        try {
            auditLogger.audit(event);
        } catch (RuntimeException ignored) {
            // Audit persistence must not put rendered content into an exception path.
        }
    }

    /**
     * SAFE-12: every single or batch credential handoff decision (allow and
     * deny) leaves one audit row with operator, connection, environment,
     * product, format, capability profile and result — never secret bodies.
     */
    public void recordHandoff(InfraUser user,
                              String action,
                              String connectionId,
                              String environment,
                              String product,
                              String format,
                              String capabilityProfile,
                              boolean allowed,
                              String reasonCode) {
        String resource = "connection=" + clip(connectionId, 64)
                + ";env=" + clip(environment, 16)
                + ";product=" + clip(product, 32)
                + ";format=" + clip(format, 40)
                + ";profile=" + clip(capabilityProfile, 40)
                + ";result=" + (allowed ? "ALLOW" : "DENY");
        // Not mirrored into the enrichment channel: reveal field names such as
        // "ro_passwd" would trip the host audit secret-keyword guard; this
        // dedicated event is the decision audit and the HTTP aspect row stays
        // as-is.

        InfraAuditEvent.Builder event = InfraAuditEvent.builder()
                .module("基础设施")
                .action(clipAction(action, 64))
                .userId(user == null ? null : user.getId())
                .username(user == null ? null : user.getUsername())
                .method("INTERNAL")
                .url("/api/infrastructure/connections/handoff")
                .success(allowed)
                .resource(resource);
        if (!allowed) {
            event.errorMsg(clip(reasonCode, 64));
        }
        try {
            auditLogger.audit(event.build());
        } catch (RuntimeException ignored) {
            // Audit persistence must not put secret material into an exception path.
        }
    }

    public void recordWebSocket(String receiptId,
                                InfraUser user,
                                String action,
                                String requestId,
                                String jobId,
                                String reasonCode,
                                boolean success) {
        InfraAuditEvent.Builder event = InfraAuditEvent.builder()
                .module("基础设施")
                .action(clipAction(action, 64))
                .userId(user == null ? null : user.getId())
                .username(user == null ? null : user.getUsername())
                .method("WS")
                .url("/ws/infrastructure#" + clip(action, 64))
                .success(success)
                .resource("receipt=" + clip(receiptId, 40)
                        + ";request=" + digest(requestId)
                        + ";job=" + clip(jobId, 48));
        if (!success) {
            event.errorMsg(clip(reasonCode, 64));
        }
        try {
            auditLogger.audit(event.build());
        } catch (RuntimeException ignored) {
            // Audit persistence must not expose request payloads through an error path.
        }
    }

    private String safeSummary(String receiptId,
                               String requestId,
                               String selectionDigest,
                               int count,
                               boolean productionReadOnly) {
        return "receipt=" + clip(receiptId, 40)
                + ";request=" + digest(requestId)
                + ";selection=" + clip(selectionDigest, 12)
                + ";count=" + count
                + ";prodRO=" + productionReadOnly;
    }

    private int total(Map<String, Integer> counts) {
        if (counts == null) {
            return 0;
        }
        int total = 0;
        for (Integer value : counts.values()) {
            if (value != null && value > 0) {
                total += value;
            }
        }
        return total;
    }

    private String clip(String value, int length) {
        if (value == null) {
            return "";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._-]", "_");
        return safe.length() <= length ? safe : safe.substring(0, length);
    }

    /**
     * 动作字段消毒裁剪：保留中文、Unicode 字母/数字与常见分隔符（{@code ._-:/ }），
     * 仅剔除控制字符（{@code \r\n\t} 等）与引号/分号，杜绝中文动作被破坏为 {@code _______}。
     */
    static String clipAction(String value, int length) {
        if (value == null || length <= 0) {
            return "";
        }
        int cap = length + 16;
        StringBuilder sb = new StringBuilder(Math.min(value.length(), length));
        for (int i = 0; i < value.length() && sb.length() < cap; i++) {
            char ch = value.charAt(i);
            if (ch == '"' || ch == '\'' || ch == ';') {
                continue;
            }
            if (Character.isISOControl(ch)) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
                    sb.append(' ');
                }
                continue;
            }
            sb.append(ch);
        }
        String safe = sb.toString().trim();
        return safe.length() <= length ? safe : safe.substring(0, length);
    }

    private String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(12);
            for (int index = 0; index < 6; index++) {
                result.append(String.format("%02x", bytes[index] & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}

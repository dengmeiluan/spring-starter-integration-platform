package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public class InfrastructureRedisConnectionVerifier implements InfrastructureConnectionVerifier {

    interface Probe {
        ProbeOutcome ping(
                String host,
                int port,
                int database,
                boolean ssl,
                String username,
                char[] password,
                int connectTimeoutSeconds,
                int operationTimeoutSeconds);
    }

    enum ProbeOutcome {
        REACHABLE,
        AUTH_FAILED,
        PERMISSION_LIMITED,
        UNREACHABLE
    }

    private final Probe probe;
    private final InfrastructureSourceMetadataEnricher metadataEnricher;
    private final InfrastructureModuleProperties properties;

    public InfrastructureRedisConnectionVerifier(
            Probe probe,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties) {
        this.probe = Objects.requireNonNull(probe, "Redis read-only probe is required");
        this.metadataEnricher = Objects.requireNonNull(
                metadataEnricher, "Infrastructure source metadata enricher is required");
        this.properties = Objects.requireNonNull(
                properties, "Infrastructure properties are required");
    }

    @Override
    public Set<String> supportedProductTypes() {
        return Collections.singleton("REDIS");
    }

    @Override
    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException("Redis verification connection and context are required");
        }
        if (context.isCancellationRequested()) {
            return result("POLICY_BLOCKED", "JOB_CANCELLED",
                    "Verification was cancelled at a safe boundary", context, 0L);
        }
        if (context.isExpired()) {
            return result("UNREACHABLE", "JOB_TIMEOUT",
                    "Verification exceeded its deadline", context, 0L);
        }
        InfrastructureSourceMetadata metadata = metadataEnricher.enrich(connection.getSource());
        // 只读 PING 探针与 Endpoint 同口径全环境放开（三百批先例+20260921「全部解锁」裁决），
        // 仅来源闸门显式拒绝（reasonCode）时仍按策略阻断。
        if (metadata.getReasonCode() != null) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Redis verification is blocked by the configured scope", context, 0L);
        }

        Map<String, String> fields = connection.getSafeFields();
        String host = fields.get("host");
        int port = parseInt(fields.get("port"), 1, 65535);
        int database = parseInt(fields.get("database"), 0, Integer.MAX_VALUE);
        if (!hasText(host) || port < 0 || database < 0) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Redis verification coordinates are invalid", context, 0L);
        }

        char[] password = new char[0];
        if (connection.supportsReveal("password")) {
            password = connection.reveal("password").toCharArray();
        }
        long started = System.nanoTime();
        try {
            ProbeOutcome outcome = probe.ping(
                    host, port, database, Boolean.parseBoolean(fields.get("ssl")),
                    fields.get("username"), password,
                    properties.getVerification().getConnectTimeoutSeconds(),
                    properties.getVerification().getOperationTimeoutSeconds());
            return map(outcome, context, elapsedMillis(started));
        } catch (RuntimeException exception) {
            return result("UNREACHABLE", "TARGET_UNREACHABLE",
                    "Redis read-only PING could not reach the target",
                    context, elapsedMillis(started));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private ConnectionVerificationResult map(
            ProbeOutcome outcome,
            ConnectionVerificationContext context,
            long latency) {
        if (outcome == ProbeOutcome.REACHABLE) {
            return result("REACHABLE", null,
                    "Redis read-only PING succeeded", context, latency);
        }
        if (outcome == ProbeOutcome.AUTH_FAILED) {
            return result("AUTH_FAILED", "AUTH_FAILED",
                    "Redis authentication failed", context, latency);
        }
        if (outcome == ProbeOutcome.PERMISSION_LIMITED) {
            return result("PERMISSION_LIMITED", "AUTH_PERMISSION_LIMITED",
                    "Redis PING permission is unavailable", context, latency);
        }
        return result("UNREACHABLE", "TARGET_UNREACHABLE",
                "Redis read-only PING could not reach the target", context, latency);
    }

    private ConnectionVerificationResult result(
            String status,
            String reasonCode,
            String message,
            ConnectionVerificationContext context,
            long latency) {
        return ConnectionVerificationResult.builder()
                .connectivityStatus(status)
                .reasonCode(reasonCode)
                .verifiedAt(context.getClock().instant())
                .latencyMs(Math.max(0L, latency))
                .message(message)
                .build();
    }

    private static int parseInt(String value, int minimum, int maximum) {
        try {
            int parsed = Integer.parseInt(value);
            return parsed >= minimum && parsed <= maximum ? parsed : -1;
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static long elapsedMillis(long started) {
        return Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
    }
}

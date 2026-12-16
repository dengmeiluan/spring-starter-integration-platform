package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public class InfrastructureKafkaConnectionVerifier implements InfrastructureConnectionVerifier {

    interface Probe {
        ProbeOutcome describeCluster(
                String bootstrapServers,
                String securityProtocol,
                String saslMechanism,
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

    public InfrastructureKafkaConnectionVerifier(
            Probe probe,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties) {
        this.probe = Objects.requireNonNull(probe, "Kafka read-only probe is required");
        this.metadataEnricher = Objects.requireNonNull(
                metadataEnricher, "Infrastructure source metadata enricher is required");
        this.properties = Objects.requireNonNull(
                properties, "Infrastructure properties are required");
    }

    @Override
    public Set<String> supportedProductTypes() {
        return Collections.singleton("KAFKA");
    }

    @Override
    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException("Kafka verification connection and context are required");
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
        // 三百批（用户裁决「验证的是可用性，不暴露写权限即可；资源扫描本就连着」）：
        // 只读连通探针全环境放开——生产连接同样可验证可用性；探针仅集群查询/cat/
        // metadata，不涉写入；写权限证明仍仅测试环境（InfrastructurePermissionProofService 链不动）。
        if (metadata.getReasonCode() != null) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Kafka verification is blocked by the configured scope", context, 0L);
        }

        Map<String, String> fields = connection.getSafeFields();
        String bootstrapServers = fields.get("bootstrap.servers");
        String securityProtocol = normalized(
                fields.get("security.protocol"), "PLAINTEXT");
        String saslMechanism = normalized(fields.get("sasl.mechanism"), "PLAIN");
        if (!hasText(bootstrapServers) || !safeSecurityProtocol(securityProtocol)
                || !safeSaslMechanism(saslMechanism)) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Kafka verification coordinates are invalid", context, 0L);
        }

        char[] password = connection.supportsReveal("password")
                ? connection.reveal("password").toCharArray() : new char[0];
        long started = System.nanoTime();
        try {
            ProbeOutcome outcome = probe.describeCluster(
                    bootstrapServers, securityProtocol, saslMechanism,
                    fields.get("username"), password,
                    properties.getVerification().getConnectTimeoutSeconds(),
                    properties.getVerification().getOperationTimeoutSeconds());
            return map(outcome, context, elapsedMillis(started));
        } catch (RuntimeException exception) {
            return result("UNREACHABLE", "TARGET_UNREACHABLE",
                    "Kafka read-only cluster metadata query could not reach the target",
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
                    "Kafka read-only cluster metadata query succeeded", context, latency);
        }
        if (outcome == ProbeOutcome.AUTH_FAILED) {
            return result("AUTH_FAILED", "AUTH_FAILED",
                    "Kafka authentication failed", context, latency);
        }
        if (outcome == ProbeOutcome.PERMISSION_LIMITED) {
            return result("PERMISSION_LIMITED", "AUTH_PERMISSION_LIMITED",
                    "Kafka cluster metadata permission is unavailable", context, latency);
        }
        return result("UNREACHABLE", "TARGET_UNREACHABLE",
                "Kafka read-only cluster metadata query could not reach the target",
                context, latency);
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

    private static boolean safeSecurityProtocol(String value) {
        return "PLAINTEXT".equals(value) || "SSL".equals(value)
                || "SASL_PLAINTEXT".equals(value) || "SASL_SSL".equals(value);
    }

    private static boolean safeSaslMechanism(String value) {
        return "PLAIN".equals(value) || "SCRAM-SHA-256".equals(value)
                || "SCRAM-SHA-512".equals(value);
    }

    private static String normalized(String value, String fallback) {
        return hasText(value) ? value.trim().toUpperCase(Locale.ROOT) : fallback;
    }

    private static boolean isTestEnvironment(String value) {
        if (!hasText(value)) {
            return false;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return "DEV".equals(normalized) || "QA".equals(normalized) || "UAT".equals(normalized);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static long elapsedMillis(long started) {
        return Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
    }
}

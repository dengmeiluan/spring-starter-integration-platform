package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public class InfrastructureElasticsearchConnectionVerifier implements InfrastructureConnectionVerifier {

    interface Probe {
        ProbeOutcome getRoot(
                String endpoint,
                String username,
                char[] password,
                char[] apiKey,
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

    public InfrastructureElasticsearchConnectionVerifier(
            Probe probe,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties) {
        this.probe = Objects.requireNonNull(
                probe, "Elasticsearch read-only probe is required");
        this.metadataEnricher = Objects.requireNonNull(
                metadataEnricher, "Infrastructure source metadata enricher is required");
        this.properties = Objects.requireNonNull(
                properties, "Infrastructure properties are required");
    }

    @Override
    public Set<String> supportedProductTypes() {
        return Collections.singleton("ELASTICSEARCH");
    }

    @Override
    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException(
                    "Elasticsearch verification connection and context are required");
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
                    "Elasticsearch verification is blocked by the configured scope",
                    context, 0L);
        }

        Map<String, String> fields = connection.getSafeFields();
        String endpoint = firstEndpoint(fields.get("uris"));
        if (!safeRootEndpoint(endpoint)) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Elasticsearch verification endpoint is invalid", context, 0L);
        }
        char[] password = reveal(connection, "password");
        char[] apiKey = reveal(connection, "apiKey");
        long started = System.nanoTime();
        try {
            ProbeOutcome outcome = probe.getRoot(
                    endpoint, fields.get("username"), password, apiKey,
                    properties.getVerification().getConnectTimeoutSeconds(),
                    properties.getVerification().getOperationTimeoutSeconds());
            return map(outcome, context, elapsedMillis(started));
        } catch (RuntimeException exception) {
            return result("UNREACHABLE", "TARGET_UNREACHABLE",
                    "Elasticsearch read-only root query could not reach the target",
                    context, elapsedMillis(started));
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(apiKey, '\0');
        }
    }

    private ConnectionVerificationResult map(
            ProbeOutcome outcome,
            ConnectionVerificationContext context,
            long latency) {
        if (outcome == ProbeOutcome.REACHABLE) {
            return result("REACHABLE", null,
                    "Elasticsearch read-only root query succeeded", context, latency);
        }
        if (outcome == ProbeOutcome.AUTH_FAILED) {
            return result("AUTH_FAILED", "AUTH_FAILED",
                    "Elasticsearch authentication failed", context, latency);
        }
        if (outcome == ProbeOutcome.PERMISSION_LIMITED) {
            return result("PERMISSION_LIMITED", "AUTH_PERMISSION_LIMITED",
                    "Elasticsearch root query permission is unavailable", context, latency);
        }
        return result("UNREACHABLE", "TARGET_UNREACHABLE",
                "Elasticsearch read-only root query could not reach the target",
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

    private static char[] reveal(
            ResolvedInfrastructureConnection connection, String field) {
        return connection.supportsReveal(field)
                ? connection.reveal(field).toCharArray() : new char[0];
    }

    private static String firstEndpoint(String value) {
        if (!hasText(value)) {
            return null;
        }
        return value.split(",", 2)[0].trim();
    }

    private static boolean safeRootEndpoint(String value) {
        if (!hasText(value)) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            String path = uri.getPath();
            return ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null
                    && (path == null || path.isEmpty() || "/".equals(path));
        } catch (RuntimeException exception) {
            return false;
        }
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

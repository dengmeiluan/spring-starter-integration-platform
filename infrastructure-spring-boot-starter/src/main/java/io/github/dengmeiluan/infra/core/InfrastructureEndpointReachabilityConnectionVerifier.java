package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Component
public class InfrastructureEndpointReachabilityConnectionVerifier
        implements InfrastructureConnectionVerifier {

    interface Probe {
        boolean connect(String host, int port, int timeoutMillis);
    }

    private static final Set<String> PRODUCTS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "ORACLE", "SQLSERVER", "MILVUS", "CANAL", "KETTLEPACK",
                    // 三百零二批（用户裁决「ping 一下总可以吧/有没有开源 SDK」）：
                    // RabbitMQ 走 TCP 探针（parser 已落 host/port safeFields，
                    // 地址与端口形态天然支撑）——此前无验证器注册，prod 恒 NOT_VERIFIED。
                    "RABBITMQ",
                    // 2026-11-29：OSS 桶端点（阿里云 OSS / 腾讯 COS）。parser 已落
                    // endpointHost/port；此前六条连接恒「不适用」，可靠性无从谈起。
                    // 注意：TCP 可达 ≠ 桶可读，凭证层需云 OpenAPI（尚未接入）。
                    "OSS")));

    private final Probe probe;
    private final InfrastructureSourceMetadataEnricher metadataEnricher;
    private final InfrastructureModuleProperties properties;

    @Autowired
    public InfrastructureEndpointReachabilityConnectionVerifier(
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties) {
        this(InfrastructureEndpointReachabilityConnectionVerifier::connectSocket,
                metadataEnricher, properties);
    }

    InfrastructureEndpointReachabilityConnectionVerifier(
            Probe probe,
            InfrastructureSourceMetadataEnricher metadataEnricher,
            InfrastructureModuleProperties properties) {
        this.probe = Objects.requireNonNull(probe, "Endpoint reachability probe is required");
        this.metadataEnricher = Objects.requireNonNull(
                metadataEnricher, "Infrastructure source metadata enricher is required");
        this.properties = Objects.requireNonNull(
                properties, "Infrastructure properties are required");
    }

    @Override
    public Set<String> supportedProductTypes() {
        return PRODUCTS;
    }

    @Override
    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException(
                    "Endpoint verification connection and context are required");
        }
        if (context.isCancellationRequested()) {
            return result("POLICY_BLOCKED", "JOB_CANCELLED",
                    "Verification was cancelled at a safe boundary", context, 0L);
        }
        if (context.isExpired()) {
            return result("UNREACHABLE", "JOB_TIMEOUT",
                    "Verification exceeded its deadline", context, 0L);
        }
        InfrastructureSourceMetadata metadata = metadataEnricher.enrich(
                connection.getSource());
        // 三百批：只读 TCP 连通探针全环境放开（与资源扫描器同风险级，不涉写入）
        if (metadata.getReasonCode() != null) {
            return result("POLICY_BLOCKED", "VERIFICATION_POLICY_BLOCKED",
                    "Endpoint verification is blocked by the configured scope",
                    context, 0L);
        }

        Map<String, String> fields = connection.getSafeFields();
        // 三百零二批：endpointHost 为空时回落 host——RABBITMQ 等 parser 落的是 host 键
        String host = fields.get("endpointHost");
        if (host == null || host.trim().isEmpty()) {
            host = fields.get("host");
        }
        int port = parsePort(fields.get("port"));
        if (!validHost(host) || port < 0) {
            return result("POLICY_BLOCKED", "VERIFICATION_COORDINATES_INVALID",
                    "Endpoint verification coordinates are invalid", context, 0L);
        }

        long started = System.nanoTime();
        try {
            boolean connected = probe.connect(
                    host, port, connectTimeoutMillis());
            if (connected) {
                return result("REACHABLE", "ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED",
                        "Endpoint is reachable; authentication and query permissions were not exercised",
                        context, elapsedMillis(started));
            }
        } catch (RuntimeException exception) {
            // The closed diagnostic below intentionally does not retain the exception or endpoint.
        }
        return result("UNREACHABLE", "TARGET_UNREACHABLE",
                "Endpoint connection could not reach the target",
                context, elapsedMillis(started));
    }

    private int connectTimeoutMillis() {
        int seconds = properties.getVerification().getConnectTimeoutSeconds();
        if (seconds < 1 || seconds > 30) {
            return 3_000;
        }
        return seconds * 1_000;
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

    private static boolean connectSocket(String host, int port, int timeoutMillis) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMillis);
            return socket.isConnected();
        } catch (Exception exception) {
            return false;
        }
    }

    private static int parsePort(String value) {
        try {
            int port = Integer.parseInt(value);
            return port >= 1 && port <= 65_535 ? port : -1;
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    private static boolean validHost(String host) {
        if (host == null || host.isEmpty() || !host.equals(host.trim())
                || host.length() > 253) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        return !"localhost".equals(normalized)
                && !normalized.endsWith(".localhost")
                && !normalized.equals("0.0.0.0")
                && !normalized.equals("::")
                && !normalized.equals("::1")
                && normalized.matches("[A-Za-z0-9._:-]+");
    }

    private static boolean isTestEnvironment(String environment) {
        if (environment == null) {
            return false;
        }
        String normalized = environment.trim().toUpperCase(Locale.ROOT);
        return "DEV".equals(normalized)
                || "QA".equals(normalized)
                || "UAT".equals(normalized);
    }

    private static long elapsedMillis(long started) {
        return Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
    }
}

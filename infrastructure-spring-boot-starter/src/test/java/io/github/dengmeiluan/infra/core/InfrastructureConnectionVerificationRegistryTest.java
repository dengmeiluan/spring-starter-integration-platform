package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionVerificationRegistryTest {

    private static final Instant NOW = Instant.parse("2026-07-28T03:00:00Z");

    @Test
    void registersExactProductsAndRejectsDuplicateOwnership() {
        RecordingVerifier database = new RecordingVerifier(
                set("MYSQL", "POSTGRESQL"), reachable());
        InfrastructureConnectionVerificationRegistry registry =
                new InfrastructureConnectionVerificationRegistry(
                        Collections.singletonList(database));

        assertSame(database, registry.require("MYSQL"));
        assertSame(database, registry.require("POSTGRESQL"));
        assertThrows(IllegalArgumentException.class,
                () -> new InfrastructureConnectionVerificationRegistry(Arrays.asList(
                        database,
                        new RecordingVerifier(set("MYSQL"), reachable()))));
    }

    @Test
    void unsupportedProductReturnsAClosedSafeResult() {
        InfrastructureConnectionVerificationRegistry registry =
                new InfrastructureConnectionVerificationRegistry(Collections.emptyList());
        ConnectionVerificationContext context = context(() -> false, NOW.plusSeconds(5));

        ConnectionVerificationResult result = registry.verify(
                connection("UNREGISTERED", "do-not-retain"), context);

        assertEquals("UNSUPPORTED", result.getConnectivityStatus());
        assertEquals("VERIFICATION_PRODUCT_UNSUPPORTED", result.getReasonCode());
        assertEquals(NOW, result.getVerifiedAt());
        assertFalse(result.isCompletedByVerifier());
        assertFalse(result.toString().contains("do-not-retain"));
    }

    @Test
    void completedVerifierConclusionIsMarkedForAuditEligibility() {
        InfrastructureConnectionVerificationRegistry registry =
                new InfrastructureConnectionVerificationRegistry(Collections.singletonList(
                        new RecordingVerifier(set("MYSQL"), reachable())));

        ConnectionVerificationResult result = registry.verify(
                connection("MYSQL", "do-not-retain"), context(() -> false, NOW.plusSeconds(5)));

        assertTrue(result.isCompletedByVerifier());
        assertEquals("REACHABLE", result.getConnectivityStatus());
    }

    @Test
    void contextUsesAnAbsoluteDeadlineAndCancellationPredicate() {
        ConnectionVerificationContext timedOut = context(
                () -> false, NOW.minusMillis(1));
        ConnectionVerificationContext cancelled = context(
                () -> true, NOW.plusSeconds(5));

        assertTrue(timedOut.isExpired());
        assertFalse(timedOut.isCancellationRequested());
        assertFalse(cancelled.isExpired());
        assertTrue(cancelled.isCancellationRequested());
    }

    @Test
    void safeResultCannotRetainResolvedConnectionsOrRawExceptions() {
        for (Field field : ConnectionVerificationResult.class.getDeclaredFields()) {
            assertFalse(ResolvedInfrastructureConnection.class.isAssignableFrom(field.getType()),
                    field.getName());
            assertFalse(Throwable.class.isAssignableFrom(field.getType()), field.getName());
        }
        ConnectionVerificationResult result = reachable();
        assertFalse(result.toString().contains("password"));
        assertFalse(result.toString().contains("jdbc:"));
    }

    private static ConnectionVerificationContext context(
            java.util.function.BooleanSupplier cancellation,
            Instant deadline) {
        return new ConnectionVerificationContext(
                "request-1", "job-1", deadline, cancellation,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ConnectionVerificationResult reachable() {
        return ConnectionVerificationResult.builder()
                .connectivityStatus("REACHABLE")
                .verifiedAt(NOW)
                .latencyMs(3L)
                .message("Read-only verification succeeded")
                .build();
    }

    private static ResolvedInfrastructureConnection connection(
            String productType, String secret) {
        SourceLocator source = new SourceLocator(
                "connection-1", "source-1", "cn-test", "mse-test",
                "Test instance", "namespace-1", "Test namespace",
                "DEFAULT_GROUP", "connections.yml", "YAML",
                "DATABASE", productType);
        Map<String, String> secrets = new LinkedHashMap<>();
        secrets.put("password", secret);
        return new ResolvedInfrastructureConnection(
                source, "Test connection", "masked", "masked",
                SecretState.AVAILABLE, "SUCCESS", null,
                Collections.emptyMap(), secrets, Collections.emptyMap());
    }

    private static Set<String> set(String... values) {
        return Collections.unmodifiableSet(
                new java.util.LinkedHashSet<>(Arrays.asList(values)));
    }

    private static final class RecordingVerifier
            implements InfrastructureConnectionVerifier {
        private final Set<String> products;
        private final ConnectionVerificationResult result;

        private RecordingVerifier(
                Set<String> products,
                ConnectionVerificationResult result) {
            this.products = products;
            this.result = result;
        }

        @Override
        public Set<String> supportedProductTypes() {
            return products;
        }

        @Override
        public ConnectionVerificationResult verify(
                ResolvedInfrastructureConnection connection,
                ConnectionVerificationContext context) {
            return result;
        }
    }
}

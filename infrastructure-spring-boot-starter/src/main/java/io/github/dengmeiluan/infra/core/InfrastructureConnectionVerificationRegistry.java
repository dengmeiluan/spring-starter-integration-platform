package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class InfrastructureConnectionVerificationRegistry {

    private final Map<String, InfrastructureConnectionVerifier> verifiers;

    public InfrastructureConnectionVerificationRegistry(
            List<InfrastructureConnectionVerifier> verifiers) {
        Map<String, InfrastructureConnectionVerifier> registrations = new LinkedHashMap<>();
        if (verifiers != null) {
            for (InfrastructureConnectionVerifier verifier : verifiers) {
                register(registrations, verifier);
            }
        }
        this.verifiers = Collections.unmodifiableMap(registrations);
    }

    public InfrastructureConnectionVerifier require(String productType) {
        InfrastructureConnectionVerifier verifier = verifiers.get(canonical(productType));
        if (verifier == null) {
            throw new IllegalArgumentException("Infrastructure connection verifier is not registered");
        }
        return verifier;
    }

    public ConnectionVerificationResult verify(
            ResolvedInfrastructureConnection connection,
            ConnectionVerificationContext context) {
        if (connection == null || context == null) {
            throw new IllegalArgumentException("Verification connection and context are required");
        }
        InfrastructureConnectionVerifier verifier = verifiers.get(
                canonical(connection.getProductType()));
        if (verifier == null) {
            return ConnectionVerificationResult.builder()
                    .connectivityStatus("UNSUPPORTED")
                    .reasonCode("VERIFICATION_PRODUCT_UNSUPPORTED")
                    .verifiedAt(context.getClock().instant())
                    .latencyMs(0L)
                    .message("This product does not have a read-only verifier")
                    .build();
        }
        ConnectionVerificationResult result = verifier.verify(connection, context);
        if (result == null) {
            return null;
        }
        return ConnectionVerificationResult.builder()
                .connectivityStatus(result.getConnectivityStatus())
                .reasonCode(result.getReasonCode())
                .verifiedAt(result.getVerifiedAt())
                .latencyMs(result.getLatencyMs())
                .message(result.getMessage())
                .completedByVerifier(true)
                .build();
    }

    private static void register(
            Map<String, InfrastructureConnectionVerifier> registrations,
            InfrastructureConnectionVerifier verifier) {
        if (verifier == null) {
            throw new IllegalArgumentException("Infrastructure connection verifier is required");
        }
        Set<String> products = verifier.supportedProductTypes();
        if (products == null || products.isEmpty() || products.contains(null)) {
            throw new IllegalArgumentException("Infrastructure verifier product set is invalid");
        }
        for (String product : products) {
            String key = canonical(product);
            if (!key.equals(product)) {
                throw new IllegalArgumentException("Infrastructure verifier product must be canonical");
            }
            if (registrations.putIfAbsent(key, verifier) != null) {
                throw new IllegalArgumentException("Duplicate infrastructure connection verifier");
            }
        }
    }

    private static String canonical(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}

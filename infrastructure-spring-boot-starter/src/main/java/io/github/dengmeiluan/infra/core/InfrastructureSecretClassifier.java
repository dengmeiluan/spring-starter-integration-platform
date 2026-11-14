package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.SecretState;

public class InfrastructureSecretClassifier {

    public SecretState classify(String value) {
        if (value == null || value.trim().isEmpty()) {
            return SecretState.MISSING;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("ENC(") && trimmed.endsWith(")")) {
            return SecretState.ENCRYPTED;
        }
        if (trimmed.startsWith("${") && trimmed.endsWith("}")) {
            return SecretState.EXTERNAL_REFERENCE;
        }
        return SecretState.AVAILABLE;
    }
}

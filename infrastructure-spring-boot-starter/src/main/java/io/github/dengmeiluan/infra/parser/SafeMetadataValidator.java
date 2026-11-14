package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class SafeMetadataValidator {

    private static final Set<String> KAFKA_PROTOCOLS = new HashSet<>(Arrays.asList(
            "PLAINTEXT", "SSL", "SASL_PLAINTEXT", "SASL_SSL"));

    private SafeMetadataValidator() {
    }

    static String optionalText(String value, int maxLength, String errorMessage) {
        if (value == null) {
            return null;
        }
        if (value.trim().isEmpty() || value.length() > maxLength) {
            throw invalid(errorMessage);
        }
        requireValidCharacters(value, errorMessage);
        return value;
    }

    static String kafkaProtocol(String value, String errorMessage) {
        if (value == null) {
            return null;
        }
        String normalized = optionalText(value, 32, errorMessage).toUpperCase(Locale.ROOT);
        if (!KAFKA_PROTOCOLS.contains(normalized)) {
            throw invalid(errorMessage);
        }
        return normalized;
    }

    static String boundedToken(String value, int maxLength, String errorMessage) {
        String validated = optionalText(value, maxLength, errorMessage);
        if (validated != null && !validated.matches("[A-Za-z0-9._-]+")) {
            throw invalid(errorMessage);
        }
        return validated;
    }

    private static void requireValidCharacters(String value, String errorMessage) {
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (Character.isISOControl(current)) {
                throw invalid(errorMessage);
            }
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw invalid(errorMessage);
                }
                index++;
            } else if (Character.isLowSurrogate(current)) {
                throw invalid(errorMessage);
            }
        }
    }

    private static BizException invalid(String errorMessage) {
        return new BizException(errorMessage);
    }
}

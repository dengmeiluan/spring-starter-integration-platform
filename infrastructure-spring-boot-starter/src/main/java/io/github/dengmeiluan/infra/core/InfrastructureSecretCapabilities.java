package io.github.dengmeiluan.infra.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class InfrastructureSecretCapabilities {

    private static final InfrastructureSecretCapabilities EMPTY =
            new InfrastructureSecretCapabilities(Collections.emptyList(), Collections.emptyList());

    private final List<String> allowedRevealFields;
    private final List<String> allowedCopyFormats;

    private InfrastructureSecretCapabilities(List<String> allowedRevealFields,
                                             List<String> allowedCopyFormats) {
        this.allowedRevealFields = Collections.unmodifiableList(
                new ArrayList<>(allowedRevealFields));
        this.allowedCopyFormats = Collections.unmodifiableList(
                new ArrayList<>(allowedCopyFormats));
    }

    public static InfrastructureSecretCapabilities empty() {
        return EMPTY;
    }

    static InfrastructureSecretCapabilities of(List<String> revealFields,
                                                 List<String> copyFormats) {
        if (revealFields.isEmpty() && copyFormats.isEmpty()) {
            return EMPTY;
        }
        return new InfrastructureSecretCapabilities(revealFields, copyFormats);
    }

    public List<String> getAllowedRevealFields() {
        return allowedRevealFields;
    }

    public List<String> getAllowedCopyFormats() {
        return allowedCopyFormats;
    }

    boolean allowsReveal(String field) {
        return allowedRevealFields.contains(field);
    }

    boolean allowsCopy(String format) {
        return allowedCopyFormats.contains(format);
    }
}

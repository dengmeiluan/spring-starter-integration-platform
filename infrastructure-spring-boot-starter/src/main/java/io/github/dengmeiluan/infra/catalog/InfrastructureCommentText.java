package io.github.dengmeiluan.infra.catalog;

/**
 * Sanitizes free-form database comments before they leave the scanner.
 *
 * <p>Comments are operator-authored text read straight from the target database, so they are
 * treated as untrusted input: control characters are folded into single spaces, credential-shaped
 * text is dropped instead of masked, and the result is truncated to a bounded length.</p>
 */
public final class InfrastructureCommentText {

    public static final int MAX_COMMENT_LENGTH = 512;

    private InfrastructureCommentText() {
    }

    public static String sanitize(String raw, int maxLength) {
        if (raw == null) {
            return null;
        }
        StringBuilder builder = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int index = 0; index < raw.length(); index++) {
            char current = raw.charAt(index);
            if (Character.isISOControl(current) || current == ' ') {
                pendingSpace = builder.length() > 0;
                continue;
            }
            if (pendingSpace) {
                builder.append(' ');
                pendingSpace = false;
            }
            builder.append(current);
            if (builder.length() >= maxLength) {
                break;
            }
        }
        String value = builder.toString();
        if (value.isEmpty() || InfrastructureSafeText.isCredentialShaped(value)) {
            return null;
        }
        return value;
    }
}

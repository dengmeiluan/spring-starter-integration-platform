package io.github.dengmeiluan.infra.catalog;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class InfrastructureSafeText {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)^[a-z][a-z0-9+.-]*://.*$");
    private static final Pattern USERINFO_PATTERN = Pattern.compile(
            ".*[^\\s/:]+:[^\\s@]+@[^\\s]+.*");
    private static final Pattern CREDENTIAL_PATTERN = Pattern.compile(
            "(?i).*(?:^|[?&;\\s])(?:password|passwd|pwd|token|secret|credential|access[_-]?key|username|user)\\s*[:=].*");
    private static final Pattern CREDENTIAL_KEY_PATTERN = Pattern.compile(
            ".*(password|passwd|pwd|token|secret|credential|access[_-]?key|username|user).*");

    private InfrastructureSafeText() {
    }

    static String normalize(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
    }

    static boolean isUrl(String value) {
        return URL_PATTERN.matcher(value).matches();
    }

    static boolean hasUserInfo(String value) {
        return USERINFO_PATTERN.matcher(value).matches();
    }

    static boolean isCredentialShaped(String value) {
        return CREDENTIAL_PATTERN.matcher(value).matches();
    }

    static boolean isCredentialKey(String value) {
        return CREDENTIAL_KEY_PATTERN.matcher(normalize(value).toLowerCase(Locale.ROOT)).matches();
    }

    static boolean hasIsoControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}

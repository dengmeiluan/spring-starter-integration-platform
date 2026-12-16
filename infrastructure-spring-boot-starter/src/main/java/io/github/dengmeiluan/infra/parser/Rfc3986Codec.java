package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

final class Rfc3986Codec {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private Rfc3986Codec() {
    }

    static UserInfo parseUserInfo(String rawUserInfo, String errorMessage) {
        if (rawUserInfo == null || rawUserInfo.isEmpty()) {
            return new UserInfo(null, null);
        }
        int separator = rawUserInfo.indexOf(':');
        if (separator < 0) {
            return new UserInfo(null, decodeComponent(rawUserInfo, errorMessage));
        }
        String username = decodeComponent(rawUserInfo.substring(0, separator), errorMessage);
        String password = decodeComponent(rawUserInfo.substring(separator + 1), errorMessage);
        return new UserInfo(username.isEmpty() ? null : username, password);
    }

    static String decodeComponent(String value, String errorMessage) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
        for (int index = 0; index < value.length();) {
            char current = value.charAt(index);
            if (current == '%') {
                if (index + 2 >= value.length()) {
                    throw invalid(errorMessage);
                }
                int high = Character.digit(value.charAt(index + 1), 16);
                int low = Character.digit(value.charAt(index + 2), 16);
                if (high < 0 || low < 0) {
                    throw invalid(errorMessage);
                }
                bytes.write((high << 4) + low);
                index += 3;
            } else {
                int codePoint;
                if (Character.isHighSurrogate(current)) {
                    if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                        throw invalid(errorMessage);
                    }
                    codePoint = Character.toCodePoint(current, value.charAt(index + 1));
                } else if (Character.isLowSurrogate(current)) {
                    throw invalid(errorMessage);
                } else {
                    codePoint = current;
                }
                byte[] encoded = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                index += Character.charCount(codePoint);
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray()))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw invalid(errorMessage);
        }
    }

    static String requireSafePrincipal(String value, int maxLength, String errorMessage) {
        if (value == null) {
            return null;
        }
        if (value.trim().isEmpty() || value.length() > maxLength) {
            throw invalid(errorMessage);
        }
        requireWellFormedSurrogates(value, errorMessage);
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (Character.isISOControl(current)) {
                throw invalid(errorMessage);
            }
        }
        return value;
    }

    static String encodeComponent(String value, String errorMessage) {
        requireWellFormedSurrogates(value, errorMessage);
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length);
        for (byte current : bytes) {
            int unsigned = current & 0xff;
            if (isUnreserved(unsigned)) {
                encoded.append((char) unsigned);
            } else {
                encoded.append('%')
                        .append(HEX[unsigned >>> 4])
                        .append(HEX[unsigned & 0x0f]);
            }
        }
        return encoded.toString();
    }

    private static void requireWellFormedSurrogates(String value, String errorMessage) {
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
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

    private static boolean isUnreserved(int value) {
        return value >= 'A' && value <= 'Z'
                || value >= 'a' && value <= 'z'
                || value >= '0' && value <= '9'
                || value == '-'
                || value == '.'
                || value == '_'
                || value == '~';
    }

    private static BizException invalid(String errorMessage) {
        return new BizException(errorMessage);
    }

    static final class UserInfo {
        private final String username;
        private final String password;

        private UserInfo(String username, String password) {
            this.username = username;
            this.password = password;
        }

        String getUsername() {
            return username;
        }

        String getPassword() {
            return password;
        }
    }
}

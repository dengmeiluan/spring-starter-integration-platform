package io.github.dengmeiluan.infra.parser;

import java.util.Map;
import java.util.stream.Collectors;

public final class JavaPropertiesEncoder {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private JavaPropertiesEncoder() {
    }

    public static String render(Map<String, String> properties) {
        return properties.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + encodeValue(entry.getValue(), true))
                .collect(Collectors.joining("\n"));
    }

    public static String renderTemplate(Map<String, String> properties) {
        return properties.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + encodeValue(entry.getValue(), false))
                .collect(Collectors.joining("\n"));
    }

    private static String encodeValue(String value, boolean escapeSeparators) {
        StringBuilder encoded = new StringBuilder(value.length());
        boolean leading = true;
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '\\':
                    encoded.append("\\\\");
                    break;
                case '\t':
                    encoded.append("\\t");
                    break;
                case '\n':
                    encoded.append("\\n");
                    break;
                case '\r':
                    encoded.append("\\r");
                    break;
                case '\f':
                    encoded.append("\\f");
                    break;
                case '=':
                case ':':
                case '#':
                case '!':
                    if (escapeSeparators) {
                        encoded.append('\\');
                    }
                    encoded.append(current);
                    break;
                case ' ':
                    if (leading) {
                        encoded.append("\\ ");
                    } else {
                        encoded.append(' ');
                    }
                    break;
                default:
                    if (current < 0x20 || current == 0x7f || Character.isSurrogate(current)) {
                        appendUnicodeEscape(encoded, current);
                    } else {
                        encoded.append(current);
                    }
                    break;
            }
            if (current != ' ') {
                leading = false;
            }
        }
        return encoded.toString();
    }

    private static void appendUnicodeEscape(StringBuilder target, char value) {
        target.append("\\u")
                .append(HEX[(value >>> 12) & 0x0f])
                .append(HEX[(value >>> 8) & 0x0f])
                .append(HEX[(value >>> 4) & 0x0f])
                .append(HEX[value & 0x0f]);
    }
}

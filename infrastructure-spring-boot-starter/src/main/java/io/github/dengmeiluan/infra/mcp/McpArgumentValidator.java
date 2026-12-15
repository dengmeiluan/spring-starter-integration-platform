package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 面向 AI Agent 的宽容参数解析与自愈校验器。
 *
 * <p>一次性根治审计发现的参数陷阱：
 * <ul>
 *   <li>{@link #strings} 兼容单字符串（{@code "qa"}）、逗号分隔（{@code "qa,uat"}）与数组，绝不静默吞参；</li>
 *   <li>{@link #enumValue} 大小写不敏感自动归一（{@code "mysql" -> "MYSQL"}），非法时抛出带完整
 *       {@code validValues} 清单的 {@link InvalidArgumentException}；</li>
 *   <li>{@link #keyword} 跨工具互认 {@code keyword}、{@code q} 与 {@code query} 别名；</li>
 *   <li>{@link #pageSize} 统一默认 {@value #DEFAULT_PAGE_SIZE}、硬顶 {@value #MAX_PAGE_SIZE}。</li>
 * </ul>
 */
public final class McpArgumentValidator {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private McpArgumentValidator() {
    }

    public static final class InvalidArgumentException extends RuntimeException {
        private final String errorCode;
        private final List<String> validValues;

        public InvalidArgumentException(String errorCode, String message, List<String> validValues) {
            super(message);
            this.errorCode = errorCode;
            this.validValues = validValues == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(validValues));
        }

        public String getErrorCode() {
            return errorCode;
        }

        public List<String> getValidValues() {
            return validValues;
        }
    }

    /** 宽容读取字符串列表：兼容 Collection、单字符串与逗号分隔字符串（永不静默吞单字符串）。 */
    public static List<String> strings(Map<String, Object> args, String key) {
        if (args == null || key == null) {
            return Collections.emptyList();
        }
        Object raw = args.get(key);
        if (raw == null) {
            return Collections.emptyList();
        }
        Set<String> out = new LinkedHashSet<String>();
        if (raw instanceof Collection) {
            for (Object item : (Collection<?>) raw) {
                addSplitTokens(out, item);
            }
        } else if (raw instanceof String) {
            addSplitTokens(out, raw);
        } else {
            throw new InvalidArgumentException("INVALID_ARGUMENT",
                    "参数 " + key + " 必须为字符串或字符串数组", null);
        }
        return new ArrayList<String>(out);
    }

    /** 读取单字符串（trim，空白返回 null）。 */
    public static String string(Map<String, Object> args, String key) {
        if (args == null || key == null) {
            return null;
        }
        Object raw = args.get(key);
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? null : text;
    }

    /** 跨工具互认搜索词别名：优先 {@code keyword}，缺省回落 {@code q}。 */
    public static String keyword(Map<String, Object> args) {
        String kw = string(args, "keyword");
        if (kw != null) {
            return kw;
        }
        String q = string(args, "q");
        return q != null ? q : string(args, "query");
    }

    /** 大小写不敏感枚举解析；非法时返回完整 {@code validValues} 列表供 AI 一次纠偏。 */
    public static String enumValue(Map<String, Object> args, String key, List<String> validValues) {
        String raw = string(args, key);
        if (raw == null) {
            return null;
        }
        if (validValues == null || validValues.isEmpty()) {
            return raw.toUpperCase(Locale.ROOT);
        }
        String normalized = raw.toUpperCase(Locale.ROOT);
        for (String candidate : validValues) {
            if (candidate != null && candidate.equalsIgnoreCase(normalized)) {
                return candidate;
            }
        }
        throw new InvalidArgumentException("ENUM_INVALID",
                "参数 " + key + " 值 \"" + raw + "\" 不合法；合法枚举值：" + validValues,
                validValues);
    }

    /** 统一分页大小：默认 20、钳制到 [1, 100]。 */
    public static int pageSize(Map<String, Object> args) {
        return pageSize(args, DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
    }

    public static int pageSize(Map<String, Object> args, int defaultSize, int maxSize) {
        Integer raw = integer(args, "pageSize");
        if (raw == null) {
            raw = integer(args, "limit");
        }
        if (raw == null || raw.intValue() <= 0) {
            return defaultSize;
        }
        return Math.min(maxSize, raw.intValue());
    }

    public static Integer integer(Map<String, Object> args, String key) {
        if (args == null || key == null) {
            return null;
        }
        Object raw = args.get(key);
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return Integer.valueOf(((Number) raw).intValue());
        }
        if (raw instanceof String && !((String) raw).trim().isEmpty()) {
            try {
                return Integer.valueOf(Integer.parseInt(((String) raw).trim()));
            } catch (NumberFormatException ex) {
                throw new InvalidArgumentException("INVALID_ARGUMENT",
                        "参数 " + key + " 必须为整数，收到：" + raw, null);
            }
        }
        return null;
    }

    public static boolean bool(Map<String, Object> args, String key, boolean defaultValue) {
        if (args == null || key == null || !args.containsKey(key) || args.get(key) == null) {
            return defaultValue;
        }
        Object raw = args.get(key);
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue();
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim().toLowerCase(Locale.ROOT);
            if ("true".equals(s) || "1".equals(s) || "yes".equals(s)) {
                return true;
            }
            if ("false".equals(s) || "0".equals(s) || "no".equals(s)) {
                return false;
            }
        }
        return defaultValue;
    }

    private static void addSplitTokens(Set<String> out, Object raw) {
        if (raw == null) {
            return;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return;
        }
        if (text.contains(",")) {
            for (String part : text.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    out.add(trimmed);
                }
            }
        } else {
            out.add(text);
        }
    }
}

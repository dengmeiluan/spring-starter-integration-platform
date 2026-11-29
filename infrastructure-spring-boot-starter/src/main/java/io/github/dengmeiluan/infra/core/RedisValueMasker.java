package io.github.dengmeiluan.infra.core;

/**
 * Redis string 值的展示净化（2026-11-29，用户裁决「REDIS 仅仅提供 key-value 查询即可」）。
 *
 * <p>取值本身是用户明确要的能力，但「读得到」不等于「原样照抄到界面与回执」：
 * JSON/JWT/Bearer/密码形态的子串一旦原样回显，就从「查值」变成「泄密通道」。
 * 本类做两件事，均无 IO、可单测：</p>
 * <ul>
 *   <li><b>截断</b>：超过 {@link #MAX_VALUE_LENGTH} 字符即截断并标记，避免大 value
 *       撑爆回执/界面；</li>
 *   <li><b>打码</b>：命中凭据形态（JWT、Bearer、password/secret/token/accessKey 键值）
 *       的片段替换为 {@code ***}。</li>
 * </ul>
 *
 * <p>边界：非 string 类型（hash/list/set/zset/stream）不取值——本类只服务 string 值，
 * 其余类型由调用方如实不给 value（单键多字段读取不在本轮范围）。</p>
 */
public final class RedisValueMasker {

    /** 单值展示上限：超过即截断（界面会显式提示「已截断」）。 */
    public static final int MAX_VALUE_LENGTH = 2048;

    private static final java.util.regex.Pattern JWT = java.util.regex.Pattern.compile(
            "eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}");
    private static final java.util.regex.Pattern BEARER = java.util.regex.Pattern.compile(
            "(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}");
    private static final java.util.regex.Pattern KEYED_SECRET = java.util.regex.Pattern.compile(
            "(?i)(\"?(?:password|passwd|pwd|secret|secretKey|accessKey|accessKeySecret"
                    + "|token|apiKey)\"?\\s*[:=]\\s*\"?)([^\",\\s}]{4,})");

    private RedisValueMasker() {
    }

    /** 净化结果：值 + 是否被截断。 */
    public static final class Masked {
        private final String value;
        private final boolean truncated;

        private Masked(String value, boolean truncated) {
            this.value = value;
            this.truncated = truncated;
        }

        public String getValue() {
            return value;
        }

        public boolean isTruncated() {
            return truncated;
        }
    }

    public static Masked mask(String raw) {
        if (raw == null) {
            return new Masked(null, false);
        }
        String masked = KEYED_SECRET.matcher(raw).replaceAll("$1***");
        masked = BEARER.matcher(masked).replaceAll("$1***");
        masked = JWT.matcher(masked).replaceAll("***");
        if (masked.length() <= MAX_VALUE_LENGTH) {
            return new Masked(masked, false);
        }
        return new Masked(masked.substring(0, MAX_VALUE_LENGTH), true);
    }
}

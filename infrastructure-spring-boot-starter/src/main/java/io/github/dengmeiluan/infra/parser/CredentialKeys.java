package io.github.dengmeiluan.infra.parser;

import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 统一凭据键抽取（20260921 运维实报根治）。各解析器的精确键字典只认固定形态
 * （username / spring.datasource.password…），配置键带业务前缀（jdbc.username /
 * rocketmq.access-key / spring.data.redis.password）或凭据内嵌在 JDBC URL query
 * （?user=&password=）时一律漏收，连接详情落在「账号摘要:未提供账号」。两层兜底：
 * ①键名后缀段匹配——键最后一段（去 -/_ 归一）是 username/user/account/login/
 *   accesskey（账号侧）或 password/passwd/pwd/pass/secretkey（密码侧）即候选；
 *   同前缀优先配对（jdbc.username+jdbc.password 成对），避免抓到孤儿键；
 * ②JDBC URL query 凭据提取（参数名归一匹配，值做一次 URL 解码）。
 * 契约：账号=标识符，进 principalSummary 如实交付（生产受限也显示）；
 * 密码=秘钥，只进各解析器既有秘钥通道（状态分类/reveal/copy），交付面 URL 恒无凭据。
 * 精确键命中恒优先于兜底，形态规范的配置行为零变化。
 */
public final class CredentialKeys {

    private static final String[] USERNAME_SUFFIXES = {
            "username", "user", "account", "login", "loginname",
            "accesskey", "accesskeyid"};
    private static final String[] PASSWORD_SUFFIXES = {
            "password", "passwd", "passw", "pwd", "pass", "secretkey", "secret"};

    private CredentialKeys() {
    }

    /** 精确键优先，缺口由后缀段配对兜底；返回 {username, password}，未命中位为 null。 */
    public static String[] findPair(Map<String, String> values,
                                    String[] usernameExactKeys,
                                    String[] passwordExactKeys) {
        String username = firstOf(values, usernameExactKeys);
        String password = firstOf(values, passwordExactKeys);
        if (hasText(username) && hasText(password)) {
            return new String[]{username, password};
        }
        String[] fallback = scanPairedSuffixes(values);
        if (!hasText(username)) {
            username = fallback[0];
        }
        if (!hasText(password)) {
            password = fallback[1];
        }
        return new String[]{username, password};
    }

    /** 单字段形态：精确键优先，后缀段兜底；usernameSide 取账号侧（true）或密码侧。 */
    public static String findValue(Map<String, String> values,
                                   String[] exactKeys,
                                   boolean usernameSide) {
        String exact = firstOf(values, exactKeys);
        if (hasText(exact)) {
            return exact;
        }
        return scanPairedSuffixes(values)[usernameSide ? 0 : 1];
    }

    /**
     * 多段后缀键查找：键（归一后）以 suffixKey 结尾且边界为段起点即命中，
     * 供 sasl.jaas.config 这类带命名空间前缀的配置键兜底。
     */
    public static String findEnding(Map<String, String> values, String... suffixKeys) {
        String[] normalizedSuffixes = new String[suffixKeys.length];
        for (int index = 0; index < suffixKeys.length; index++) {
            normalizedSuffixes[index] = normalize(suffixKeys[index]);
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!hasText(entry.getValue())) {
                continue;
            }
            String normalizedKey = normalize(entry.getKey());
            for (String suffix : normalizedSuffixes) {
                if (!normalizedKey.endsWith(suffix)) {
                    continue;
                }
                int boundary = normalizedKey.length() - suffix.length();
                if (boundary == 0 || normalizedKey.charAt(boundary - 1) == '.') {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    /** JDBC URL query 中的 user/username 与 password/passwd 参数提取，未命中位为 null。 */
    public static String[] jdbcUrlQueryCredentials(String url) {
        if (url == null) {
            return new String[]{null, null};
        }
        int queryStart = url.indexOf('?');
        if (queryStart < 0) {
            return new String[]{null, null};
        }
        String user = null;
        String password = null;
        for (String part : url.substring(queryStart + 1).split("&")) {
            int eq = part.indexOf('=');
            String name = normalize(eq < 0 ? part : part.substring(0, eq));
            String value = eq < 0 ? "" : decodeQuietly(part.substring(eq + 1));
            if ("user".equals(name) || "username".equals(name)) {
                if (user == null) {
                    user = value;
                }
            } else if ("password".equals(name) || "passwd".equals(name)) {
                if (password == null) {
                    password = value;
                }
            }
        }
        return new String[]{user, password};
    }

    /**
     * 后缀段扫描：同前缀既有账号又有密码的键对最优先（如 jdbc.*），否则取
     * 首个账号候选与首个密码候选。按插入序遍历，结果确定。
     */
    private static String[] scanPairedSuffixes(Map<String, String> values) {
        String firstUsername = null;
        String firstPassword = null;
        Map<String, String> usernamesByPrefix = new LinkedHashMap<>();
        Map<String, String> passwordsByPrefix = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (!hasText(value)) {
                continue;
            }
            String key = entry.getKey();
            String segment = lastSegment(key);
            boolean usernameSide = matches(segment, USERNAME_SUFFIXES);
            boolean passwordSide = matches(segment, PASSWORD_SUFFIXES);
            if (!usernameSide && !passwordSide) {
                continue;
            }
            String prefix = prefixOf(key);
            if (usernameSide) {
                usernamesByPrefix.putIfAbsent(prefix, value);
                if (firstUsername == null) {
                    firstUsername = value;
                }
            }
            if (passwordSide) {
                passwordsByPrefix.putIfAbsent(prefix, value);
                if (firstPassword == null) {
                    firstPassword = value;
                }
            }
        }
        for (Map.Entry<String, String> username : usernamesByPrefix.entrySet()) {
            String paired = passwordsByPrefix.get(username.getKey());
            if (paired != null) {
                return new String[]{username.getValue(), paired};
            }
        }
        return new String[]{firstUsername, firstPassword};
    }

    private static String lastSegment(String key) {
        int dot = key.lastIndexOf('.');
        return normalize(dot < 0 ? key : key.substring(dot + 1));
    }

    private static String prefixOf(String key) {
        int dot = key.lastIndexOf('.');
        return dot < 0 ? "" : key.substring(0, dot);
    }

    /** 键片段归一：小写、去 -/_（decoder 已整键小写，此处防御宿主直接调用的形态）。 */
    private static String normalize(String value) {
        return value.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }

    private static boolean matches(String segment, String[] suffixes) {
        for (String suffix : suffixes) {
            if (suffix.equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String firstOf(Map<String, String> values, String... keys) {
        if (keys == null) {
            return null;
        }
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
    }

    private static String decodeQuietly(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception exception) {
            return value;
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

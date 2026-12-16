package io.github.dengmeiluan.infra.configcenter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 凭证剥离式安全主机坐标提取器（仅在内存瞬态窗口内处理配置原文，绝不持久化任何密码/账号/Token/查询参数）。
 *
 * <p>解决安全红线与依赖图/检索的耦合矛盾：保持 {@link ConfigSecretMasker} 既有整串打码规则 100% 不动，
 * 同时在脱敏前仅抽取纯 {@code host} 与 {@code port} + 键名证据，支撑 {@code CONFIG_REFS_CONN} 建边与
 * {@code referenced_hosts} 安全主机索引。</p>
 */
public final class ConfigSafeHostExtractor {

    /** 匹配行内键值对 `key = value` 或 `key: value`。 */
    private static final Pattern KV_LINE = Pattern.compile(
            "^\\s*(?:-\\s+)?['\"]?([A-Za-z0-9_.\\-\\[\\]]+)['\"]?\\s*(?:=|:(?!//))\\s*(.+?)\\s*$");

    /** 匹配标准 URL / JDBC URL 中的 authority 段（显式忽略 user:pass@ 与 ?query）。 */
    private static final Pattern URI_AUTHORITY = Pattern.compile(
            "(?i)(?:jdbc:[a-z0-9+._-]+:|(?:redis|rediss|mongodb(?:\\+srv)?|amqp|amqps|mysql|postgresql|postgres|http|https|kafka|elasticsearch|es|milvus|clickhouse|sqlserver|oracle)://)(?://)?(?:[^/@\\s]+@)?([A-Za-z0-9._-]+)(?::(\\d{2,5}))?");

    /** 独立 host:port 形式（如 bootstrap-servers=10.0.0.1:9092,10.0.0.2:9092 或 namesrvAddr=...）。 */
    private static final Pattern BARE_HOST_PORT = Pattern.compile(
            "(?<![A-Za-z0-9._:/@-])([A-Za-z0-9][A-Za-z0-9._-]{2,}\\.[A-Za-z0-9._-]+|\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d{2,5})(?![0-9])");

    private static final Pattern HOST_KEY_SUFFIX = Pattern.compile("(?i)(?:^|[._-])(host|hostname|endpoint|server|address)$");
    private static final Pattern PORT_KEY_SUFFIX = Pattern.compile("(?i)(?:^|[._-])port$");
    private static final Pattern VALID_HOST_VALUE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{2,250}$");
    private static final Pattern EXT_SUFFIX = Pattern.compile("(?i)\\.(yml|yaml|properties|json|xml|toml|conf|cfg|txt)$");
    private static final Pattern ENV_PREFIX = Pattern.compile("(?i)^(?:intl[-_])?(?:dev|qa|qa2|uat|uat2|prd|prod|staging|test)[-_]");
    private static final Pattern ENV_SUFFIX = Pattern.compile("(?i)[-_](?:intl[-_])?(?:dev|qa|qa2|uat|uat2|prd|prod|staging|test)$");

    private ConfigSafeHostExtractor() {
    }

    public static final class HostReference {
        private final String host;
        private final Integer port;
        private final String keyName;
        private final int lineNumber;

        public HostReference(String host, Integer port, String keyName, int lineNumber) {
            this.host = host;
            this.port = port;
            this.keyName = keyName;
            this.lineNumber = lineNumber;
        }

        public String getHost() {
            return host;
        }

        public Integer getPort() {
            return port;
        }

        public String getKeyName() {
            return keyName;
        }

        public int getLineNumber() {
            return lineNumber;
        }

        public String hostPort() {
            return port == null ? host : host + ":" + port;
        }
    }

    /**
     * 从原始配置文本中提取纯主机/端口坐标（严格剥离全部凭据与查询串）。
     */
    public static List<HostReference> extractHosts(String rawContent) {
        if (rawContent == null || rawContent.isEmpty()) {
            return new ArrayList<HostReference>();
        }
        String[] lines = rawContent.split("\n", -1);
        Map<String, HostReference> dedup = new LinkedHashMap<String, HostReference>();
        Map<String, String> pendingHosts = new LinkedHashMap<String, String>();
        Map<String, Integer> pendingHostLines = new LinkedHashMap<String, Integer>();
        Map<String, Integer> pendingPorts = new LinkedHashMap<String, Integer>();

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                continue;
            }
            String keyName = null;
            String value = line;
            Matcher kv = KV_LINE.matcher(line);
            if (kv.matches()) {
                keyName = kv.group(1);
                value = stripQuotes(kv.group(2));
            }
            // 1. 提取 URL / JDBC URL（强制跳过 user:pass@ 和 ?query）
            Matcher uriMatcher = URI_AUTHORITY.matcher(value);
            boolean foundInLine = false;
            while (uriMatcher.find()) {
                String host = normalizeHost(uriMatcher.group(1));
                Integer port = parsePort(uriMatcher.group(2));
                if (host != null) {
                    addDedup(dedup, new HostReference(host, port, safeKey(keyName), lineNo));
                    foundInLine = true;
                }
            }
            // 2. 提取裸 host:port（如 Kafka/RocketMQ/Redis cluster nodes），跳过含 :// 的已匹配串以防把密码当 host
            if (!foundInLine && !value.contains("://")) {
                Matcher bare = BARE_HOST_PORT.matcher(value);
                while (bare.find()) {
                    String host = normalizeHost(bare.group(1));
                    Integer port = parsePort(bare.group(2));
                    if (host != null && port != null) {
                        addDedup(dedup, new HostReference(host, port, safeKey(keyName), lineNo));
                        foundInLine = true;
                    }
                }
            }
            // 3. 配对分离式 *.host + *.port 键
            if (!foundInLine && keyName != null) {
                if (HOST_KEY_SUFFIX.matcher(keyName).find()) {
                    String host = normalizeHost(value);
                    if (host != null) {
                        String prefix = keyPrefix(keyName);
                        pendingHosts.put(prefix, host);
                        pendingHostLines.put(prefix, Integer.valueOf(lineNo));
                    }
                } else if (PORT_KEY_SUFFIX.matcher(keyName).find()) {
                    Integer port = parsePort(value);
                    if (port != null) {
                        pendingPorts.put(keyPrefix(keyName), port);
                    }
                }
            }
        }
        for (Map.Entry<String, String> entry : pendingHosts.entrySet()) {
            String prefix = entry.getKey();
            String host = entry.getValue();
            Integer port = pendingPorts.get(prefix);
            Integer lineNo = pendingHostLines.get(prefix);
            String keyLabel = prefix.isEmpty() ? "host" : prefix + ".host";
            addDedup(dedup, new HostReference(host, port, safeKey(keyLabel), lineNo == null ? 1 : lineNo.intValue()));
        }
        return new ArrayList<HostReference>(dedup.values());
    }

    /** 拼装写入 {@code infra_config_snapshot.referenced_hosts} 的纯安全主机词串（无任何凭据）。 */
    public static String toSafeReferencedHostsIndex(List<HostReference> refs) {
        if (refs == null || refs.isEmpty()) {
            return "";
        }
        Set<String> tokens = new LinkedHashSet<String>();
        for (HostReference ref : refs) {
            if (ref == null || ref.getHost() == null) {
                continue;
            }
            tokens.add(ref.hostPort());
            tokens.add(ref.getHost());
        }
        StringBuilder sb = new StringBuilder();
        for (String token : tokens) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(token);
        }
        return sb.toString();
    }

    /**
     * 将 Nacos dataId 规范化为应用名（剥离扩展名与环境前后缀）；共享连接文件（{@code *_conn.*}）返回 null。
     */
    public static String normalizeAppName(String dataId) {
        if (dataId == null || dataId.trim().isEmpty()) {
            return null;
        }
        String base = EXT_SUFFIX.matcher(dataId.trim()).replaceAll("");
        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.endsWith("_conn") || lower.endsWith("-conn")
                || lower.contains("_conn_") || lower.contains("-conn-")
                || lower.startsWith("public_") || lower.startsWith("common_conn")) {
            return null;
        }
        String cleaned = ENV_PREFIX.matcher(base).replaceFirst("");
        cleaned = ENV_SUFFIX.matcher(cleaned).replaceFirst("");
        cleaned = cleaned.replaceAll("^[-_]+|[-_]+$", "");
        return cleaned.isEmpty() ? null : cleaned.toLowerCase(Locale.ROOT);
    }

    /** 计算原始文本与脱敏文本差异行号（1-based），用于精确屏蔽涉密行搜索片段。 */
    public static List<Integer> detectSecretLineNumbers(String rawContent, String maskedContent) {
        List<Integer> lines = new ArrayList<Integer>();
        if (rawContent == null || maskedContent == null) {
            return lines;
        }
        String[] rawArr = rawContent.split("\n", -1);
        String[] maskedArr = maskedContent.split("\n", -1);
        int max = Math.min(rawArr.length, maskedArr.length);
        for (int i = 0; i < max; i++) {
            if (!rawArr[i].equals(maskedArr[i])) {
                lines.add(Integer.valueOf(i + 1));
            }
        }
        return lines;
    }

    private static void addDedup(Map<String, HostReference> dedup, HostReference ref) {
        String key = ref.hostPort().toLowerCase(Locale.ROOT);
        if (!dedup.containsKey(key)) {
            dedup.put(key, ref);
        }
    }

    private static String stripQuotes(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.endsWith(",")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String normalizeHost(String candidate) {
        if (candidate == null) {
            return null;
        }
        String h = candidate.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.equals("localhost") || h.equals("127.0.0.1") || h.equals("0.0.0.0")) {
            return null;
        }
        if (!VALID_HOST_VALUE.matcher(h).matches()) {
            return null;
        }
        // 排除纯数字或纯单词（非域名/非 IP）
        if (!h.contains(".")) {
            return null;
        }
        return h;
    }

    private static Integer parsePort(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            int p = Integer.parseInt(raw.trim());
            return (p >= 1 && p <= 65535) ? Integer.valueOf(p) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String keyPrefix(String keyName) {
        int idx = Math.max(keyName.lastIndexOf('.'), Math.max(keyName.lastIndexOf('_'), keyName.lastIndexOf('-')));
        return idx > 0 ? keyName.substring(0, idx) : "";
    }

    private static String safeKey(String keyName) {
        if (keyName == null || keyName.trim().isEmpty()) {
            return "config";
        }
        String trimmed = keyName.trim();
        return trimmed.length() <= 128 ? trimmed : trimmed.substring(0, 128);
    }
}

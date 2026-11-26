package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * DBX 一键导入配置导出器（2026-11-24）。
 *
 * <h3>为什么是 {format:"dbx-config"} 而不是 DBeaver 格式</h3>
 * DBX 的 {@code parseConnectionConfigObject} 原生接受 {@code {format:"dbx-config", connections:[...]}}，
 * 只有它的 {@code ConnectionConfig} 才带 <b>read_only / is_production / production_badge_scope</b>
 * 三枚「生产只读」标记；DBeaver 导入通道不映射只读，导进去的连接全是可写——与底线冲突。
 *
 * <h3>安全</h3>
 * 文件里<b>永不出现密码与任何凭据</b>（password 恒空、save_password=false）。
 * username 属于连接坐标（连接中心本就按凭据口径可见），不受此限；
 * 端点不可见（detailFields 为空）的连接<b>如实跳过</b>并给出理由，不猜、不补。
 *
 * <h3>去重与环境标识</h3>
 * 按 (db_type, host, port, database) 合并同一物理连接的多个环境行；
 * 名称前缀合并全部环境标签（如 {@code [PROD/TEST]}）；任一环境命中生产域 →
 * 整条 read_only+is_production（DBX 里连它只能读），并在 note 里说明。
 */
public final class InfrastructureDbxConfigExporter {

    private InfrastructureDbxConfigExporter() {
    }

    static final String NOTE =
            "由基础设施控制台导出；文件不含密码（首次连接需补录）。";
    static final String NOTE_PROD =
            "该连接在连接中心登记了生产环境，已标记为只读并打生产徽标。";
    static final String NOTE_UNKNOWN =
            "该连接未标注环境，按只读导出（如需写入，请先确认来源并自行在 DBX 中调整）。";

    public static ExportResult export(List<InfrastructureConnectionVO> records, Clock clock) {
        Map<String, Merged> merged = new LinkedHashMap<>();
        List<Skipped> skipped = new ArrayList<>();
        /*
         * 2.0.203：skipped 带 environment/connectionId 并按 (name,env,id,reason) 去重。
         * 生产实测 skipped 62 条仅 32 个唯一——并非分页重复，而是同一连接名在 qa/uat
         * 各有一条独立记录（此前载荷不带环境，看起来像重复）。环境一列让两份可区分；
         * 真正的重复行仍会被同一个去重键收敛。
         */
        java.util.Set<String> skippedSeen = new java.util.HashSet<>();
        for (InfrastructureConnectionVO record : records) {
            if (record == null) {
                continue;
            }
            Mapped mapped = map(record);
            if (mapped.skipReason != null) {
                String name = displayName(record);
                String skipKey = name + '|' + record.getEnvironment() + '|'
                        + record.getConnectionId() + '|' + mapped.skipReason;
                if (skippedSeen.add(skipKey)) {
                    skipped.add(new Skipped(name, record.getEnvironment(),
                            record.getConnectionId(), mapped.skipReason));
                }
                continue;
            }
            String key = mapped.dbType + '|' + mapped.host.toLowerCase(Locale.ROOT) + '|'
                    + mapped.port + '|' + (mapped.database == null ? "" : mapped.database.toLowerCase(Locale.ROOT));
            Merged target = merged.get(key);
            if (target == null) {
                target = new Merged(key, mapped);
                merged.put(key, target);
            }
            target.merge(record, mapped);
        }
        List<DbxConnection> connections = new ArrayList<>();
        for (Merged item : merged.values()) {
            connections.add(item.toConnection());
        }
        return new ExportResult(connections, skipped, clock == null ? Instant.now() : clock.instant());
    }

    // ── 映射 ────────────────────────────────────────────────────────────────

    static final class Mapped {
        final String dbType;
        final String host;
        final int port;
        final String username;
        final String database;
        final String skipReason;
        final Map<String, Object> externalConfig;

        Mapped(String dbType, String host, int port, String username, String database,
               String skipReason, Map<String, Object> externalConfig) {
            this.dbType = dbType;
            this.host = host;
            this.port = port;
            this.username = username;
            this.database = database;
            this.skipReason = skipReason;
            this.externalConfig = externalConfig;
        }

        static Mapped skip(String reason) {
            return new Mapped(null, null, 0, null, null, reason, null);
        }
    }

    static Mapped map(InfrastructureConnectionVO record) {
        String product = record.getProductType() == null ? "" : record.getProductType().trim().toUpperCase(Locale.ROOT);
        String dbType;
        switch (product) {
            case "MYSQL":
            case "POLARDB_MYSQL":
                dbType = "mysql";
                break;
            case "POSTGRESQL":
            case "POLARDB_POSTGRESQL":
                dbType = "postgres";
                break;
            case "REDIS":
                dbType = "redis";
                break;
            case "ELASTICSEARCH":
                dbType = "elasticsearch";
                break;
            case "NACOS":
                dbType = "nacos";
                break;
            case "MILVUS":
                dbType = "milvus";
                break;
            case "KAFKA":
            case "ROCKETMQ":
                dbType = "mq";
                break;
            case "RABBITMQ":
                return Mapped.skip("RabbitMQ 控制台需要管理 API 端口（如 15672），连接目录未登记该坐标");
            case "RDS":
            case "POLARDB":
                return Mapped.skip("产品泛称（RDS/POLARDB）无方言，无法确定 DBX 驱动");
            default:
                return Mapped.skip("未支持的产品类型：" + (product.isEmpty() ? "（空）" : product));
        }
        Map<String, String> fields = record.getDetailFields();
        Endpoint endpoint = resolveEndpoint(product, fields);
        if (endpoint == null) {
            return Mapped.skip("端点不可见或缺少 host/port（凭据口径受限时属正常）");
        }
        String username = firstNonBlank(fields,
                "username", "rwUser", "roUser", "accessKey");
        String database = firstNonBlank(fields, "database", "serviceName", "dbName");
        Map<String, Object> external = null;
        if ("mq".equals(dbType)) {
            external = new LinkedHashMap<>();
            external.put("systemKind", "KAFKA".equals(product) ? "kafka" : "rocketmq");
            external.put("adminUrl", "");
            external.put("auth", kindNone());
            String servers = endpoint.serversText != null
                    ? endpoint.serversText : endpoint.host + ':' + endpoint.port;
            Map<String, Object> extra = new LinkedHashMap<>();
            if ("KAFKA".equals(product)) {
                extra.put("bootstrapServers", servers);
            } else {
                extra.put("connectionMode", "remoting");
                extra.put("namesrvAddr", servers);
            }
            external.put("extra", extra);
        }
        return new Mapped(dbType, endpoint.host, endpoint.port,
                username == null ? "" : username, database, null, external);
    }

    // ── 端点解析 ────────────────────────────────────────────────────────────

    /**
     * 真实连接的端点形态并不统一（2026-11-24 用宿主 329 条实测）：MySQL/PG 的
     * {@code host} 常是 "host:port" 合一体且无 {@code port} 键、只读库只有
     * {@code roHost}、Kafka 只有 {@code bootstrap.servers}、RocketMQ 只有
     * {@code namesrvaddr}、ES 只有 {@code uris}、Redis 有的只有 {@code url}。
     * 早期只认 host+port 两个键，实测 329 条里 146 条被误判「端点不可见」而跳过
     * ——能力形同虚设。这里按「结构事实优先、产品默认端口兜底」逐级回退。
     */
    static final class Endpoint {
        final String host;
        final int port;
        /** MQ 场景的完整服务器列表（bootstrap.servers / namesrvaddr 原值）。 */
        final String serversText;

        Endpoint(String host, int port, String serversText) {
            this.host = host;
            this.port = port;
            this.serversText = serversText;
        }
    }

    private static Endpoint resolveEndpoint(String product, Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) {
            return null;
        }
        String port = trimToNull(fields.get("port"));
        Endpoint fromHost = endpointFrom(firstNonBlank(fields, "host"), port, product);
        if (fromHost != null) {
            return fromHost;
        }
        Endpoint fromEndpointHost = endpointFrom(firstNonBlank(fields, "endpointHost"), port, product);
        if (fromEndpointHost != null) {
            return fromEndpointHost;
        }
        Endpoint fromRo = endpointFrom(firstNonBlank(fields, "roHost"), port, product);
        if (fromRo != null) {
            return fromRo;
        }
        // MQ：列表形（逗号分隔多 broker）——首条作坐标，整串原样进 external extra
        String servers = firstNonBlank(fields, "bootstrap.servers", "bootstrapServers", "namesrvaddr", "namesrvAddr");
        if (servers != null) {
            Endpoint first = endpointFrom(firstServer(servers), port, product);
            if (first != null) {
                return new Endpoint(first.host, first.port, servers.trim());
            }
        }
        String uris = firstNonBlank(fields, "uris", "url", "endpoint");
        if (uris != null) {
            Endpoint first = endpointFrom(firstServer(uris), port, product);
            if (first != null) {
                return new Endpoint(first.host, first.port, null);
            }
        }
        return null;
    }

    /** 单端点解析：scheme://host:port / [v6]:port / host:port / host（补产品默认端口）。 */
    private static Endpoint endpointFrom(String value, String explicitPort, String product) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        String scheme = null;
        int schemeAt = text.indexOf("://");
        if (schemeAt > 0) {
            scheme = text.substring(0, schemeAt).toLowerCase(Locale.ROOT);
            text = text.substring(schemeAt + 3);
        }
        // 去掉路径/查询（uri 形态）
        int slash = text.indexOf('/');
        if (slash >= 0) {
            text = text.substring(0, slash);
        }
        String host = text;
        Integer port = null;
        if (text.startsWith("[")) {
            int close = text.indexOf(']');
            if (close > 0) {
                host = text.substring(1, close);
                if (close + 1 < text.length() && text.charAt(close + 1) == ':') {
                    port = parseIntOrNull(text.substring(close + 2));
                }
            }
        } else {
            int colon = text.lastIndexOf(':');
            if (colon > 0 && colon == text.indexOf(':')) {
                Integer candidate = parseIntOrNull(text.substring(colon + 1));
                if (candidate != null) {
                    host = text.substring(0, colon);
                    port = candidate;
                }
            }
        }
        host = trimToNull(host);
        if (host == null) {
            return null;
        }
        if (port == null) {
            port = parseIntOrNull(explicitPort);
        }
        if (port == null) {
            port = defaultPort(product, scheme);
        }
        if (port == null) {
            return null;
        }
        return new Endpoint(host, port, null);
    }

    /** 未知产品返回 null（不拿猜测端口冒充端点）；已知产品按官方默认端口兜底。 */
    private static Integer defaultPort(String product, String scheme) {
        switch (product) {
            case "MYSQL":
            case "POLARDB_MYSQL":
                return 3306;
            case "POSTGRESQL":
            case "POLARDB_POSTGRESQL":
                return 5432;
            case "REDIS":
                return 6379;
            case "ELASTICSEARCH":
                return "https".equals(scheme) ? 9243 : 9200;
            case "KAFKA":
                return 9092;
            case "ROCKETMQ":
                return 9876;
            case "NACOS":
                return 8848;
            case "MILVUS":
                return 19530;
            default:
                return null;
        }
    }

    private static String firstServer(String list) {
        int comma = list.indexOf(',');
        return comma >= 0 ? list.substring(0, comma).trim() : list.trim();
    }

    private static String firstNonBlank(Map<String, String> fields, String... keys) {
        if (fields == null) {
            return null;
        }
        for (String key : keys) {
            String value = trimToNull(fields.get(key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Integer parseIntOrNull(String text) {
        String value = trimToNull(text);
        if (value == null || !value.matches("\\d{1,5}")) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Map<String, Object> kindNone() {
        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("kind", "none");
        return auth;
    }

    // ── 合并 ────────────────────────────────────────────────────────────────

    static final class Merged {
        final String key;
        final Mapped mapped;
        final TreeSet<String> environments = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        final List<String> names = new ArrayList<>();
        boolean production;
        boolean environmentUnknown;

        Merged(String key, Mapped mapped) {
            this.key = key;
            this.mapped = mapped;
        }

        void merge(InfrastructureConnectionVO record, Mapped ignored) {
            String environment = trimToNull(record.getEnvironment());
            if (environment != null) {
                environments.add(environment);
            }
            // 注意不能用 EnvironmentDomains.isProductionDomain：它是**凭据域**的 fail-closed
            // 白名单（DEV/QA/UAT 之外全算生产），会把 TEST/STAGING 也导成只读。这里要的是
            // 「用户说的是不是生产」——显式标签判定；环境为空时按只读兜底（底线优先），
            // 并由 note 如实说明「未标注」。
            String environmentText = trimToNull(record.getEnvironment());
            if (environmentText == null) {
                environmentUnknown = true;
            } else if (looksProduction(environmentText)) {
                production = true;
            }
            String name = displayName(record);
            if (!names.contains(name)) {
                names.add(name);
            }
        }

        DbxConnection toConnection() {
            String envTag = environments.isEmpty() ? "未标环境" : String.join("/", uppercaseAll(environments));
            String baseName = names.isEmpty() ? "连接" : String.join(" / ", names);
            boolean readOnly = production || environmentUnknown;
            String note = NOTE
                    + (production ? " " + NOTE_PROD : "")
                    + (environmentUnknown ? " " + NOTE_UNKNOWN : "");
            return new DbxConnection(
                    "infra-dbx-" + sha1(key).substring(0, 12),
                    "[" + envTag + "] " + baseName,
                    mapped.dbType,
                    mapped.host,
                    mapped.port,
                    mapped.username,
                    mapped.database,
                    readOnly,
                    production,
                    note,
                    new ArrayList<>(uppercaseAll(environments)),
                    mapped.externalConfig);
        }
    }

    private static List<String> uppercaseAll(Iterable<String> values) {
        List<String> out = new ArrayList<>();
        for (String value : values) {
            out.add(value.toUpperCase(Locale.ROOT));
        }
        return out;
    }

    // ── 产物 ────────────────────────────────────────────────────────────────

    public static final class ExportResult {
        private final List<DbxConnection> connections;
        private final List<Skipped> skipped;
        private final Instant generatedAt;

        ExportResult(List<DbxConnection> connections, List<Skipped> skipped, Instant generatedAt) {
            this.connections = connections;
            this.skipped = skipped;
            this.generatedAt = generatedAt;
        }

        @JsonProperty("format")
        public String getFormat() {
            return "dbx-config";
        }

        @JsonProperty("connections")
        public List<DbxConnection> getConnections() {
            return connections;
        }

        @JsonProperty("skipped")
        public List<Skipped> getSkipped() {
            return skipped;
        }

        @JsonProperty("generatedAt")
        public String getGeneratedAt() {
            return generatedAt.toString();
        }
    }

    /** DBX ConnectionConfig 的最小子集；字段名即 DBX 的机器可读键。 */
    public static final class DbxConnection {
        private final String id;
        private final String name;
        private final String dbType;
        private final String host;
        private final int port;
        private final String username;
        private final String database;
        private final boolean readOnly;
        private final boolean production;
        private final String note;
        private final List<String> environments;
        private final Map<String, Object> externalConfig;

        DbxConnection(String id, String name, String dbType, String host, int port, String username,
                      String database, boolean readOnly, boolean production, String note,
                      List<String> environments, Map<String, Object> externalConfig) {
            this.id = id;
            this.name = name;
            this.dbType = dbType;
            this.host = host;
            this.port = port;
            this.username = username;
            this.database = database;
            this.readOnly = readOnly;
            this.production = production;
            this.note = note;
            this.environments = environments;
            this.externalConfig = externalConfig;
        }

        @JsonProperty("id")
        public String getId() {
            return id;
        }

        @JsonProperty("name")
        public String getName() {
            return name;
        }

        @JsonProperty("db_type")
        public String getDbType() {
            return dbType;
        }

        @JsonProperty("host")
        public String getHost() {
            return host;
        }

        @JsonProperty("port")
        public int getPort() {
            return port;
        }

        @JsonProperty("username")
        public String getUsername() {
            return username;
        }

        /** 恒空：文件永不含密码。 */
        @JsonProperty("password")
        public String getPassword() {
            return "";
        }

        @JsonProperty("save_password")
        public boolean isSavePassword() {
            return false;
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("database")
        public String getDatabase() {
            return database;
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("read_only")
        public Boolean getReadOnly() {
            return readOnly ? Boolean.TRUE : null;
        }

        /** 只有显式生产标签才打生产徽标；「未标环境」只读兜底但不冒充生产。 */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("is_production")
        public Boolean getIsProduction() {
            return production ? Boolean.TRUE : null;
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("production_badge_scope")
        public String getProductionBadgeScope() {
            return production ? "connection" : null;
        }

        @JsonProperty("note")
        public String getNote() {
            return note;
        }

        /**
         * 结构化环境标识（2026-11-26，2.0.233）：此前环境只出现在 {@code name} 的
         * {@code [QA]} 前缀里，机器侧无法可靠识别——「环境标识打通识别」要求一个
         * 稳定字段。多连接合并时给出全部环境的升序去重清单；未标注环境时缺省。
         * DBX 侧容忍未知键；保留 name 前缀是为了人工在列表里一眼分辨。
         */
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @JsonProperty("environment")
        public List<String> getEnvironments() {
            return environments;
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("external_config")
        public Map<String, Object> getExternalConfig() {
            return externalConfig;
        }
    }

    public static final class Skipped {
        private final String name;
        private final String environment;
        private final String connectionId;
        private final String reason;

        Skipped(String name, String environment, String connectionId, String reason) {
            this.name = name;
            this.environment = environment;
            this.connectionId = connectionId;
            this.reason = reason;
        }

        @JsonProperty("name")
        public String getName() {
            return name;
        }

        @JsonProperty("environment")
        public String getEnvironment() {
            return environment;
        }

        @JsonProperty("connectionId")
        public String getConnectionId() {
            return connectionId;
        }

        @JsonProperty("reason")
        public String getReason() {
            return reason;
        }
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private static String displayName(InfrastructureConnectionVO record) {
        String name = trimToNull(record.getDisplayName());
        if (name != null) {
            return name;
        }
        name = trimToNull(record.getInstanceName());
        if (name != null) {
            return name;
        }
        name = trimToNull(record.getInstanceId());
        if (name != null) {
            return name;
        }
        name = trimToNull(record.getConnectionId());
        return name == null ? "（未命名连接）" : name;
    }

    /** 显式生产标签：prod/prd/production/intl-prd/live/生产。大小写与分隔符不敏感。 */
    static boolean looksProduction(String environment) {
        String normalized = environment.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("生产")) {
            return true;
        }
        String compact = normalized.replaceAll("[^a-z0-9]", "");
        return compact.contains("prd") || compact.contains("prod") || compact.equals("live");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(String.format("%02x", b));
            }
            return out.toString();
        } catch (Exception exception) {
            return Integer.toHexString(value.hashCode());
        }
    }
}

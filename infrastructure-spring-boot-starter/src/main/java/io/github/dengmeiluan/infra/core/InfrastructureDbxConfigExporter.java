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
        for (InfrastructureConnectionVO record : records) {
            if (record == null) {
                continue;
            }
            Mapped mapped = map(record);
            if (mapped.skipReason != null) {
                skipped.add(new Skipped(displayName(record), mapped.skipReason));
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
        String host = trimToNull(fields == null ? null : fields.get("host"));
        String portText = trimToNull(fields == null ? null : fields.get("port"));
        if (host == null || portText == null) {
            return Mapped.skip("端点不可见或缺少 host/port（凭据口径受限时属正常）");
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException exception) {
            return Mapped.skip("端口不是数字：" + portText);
        }
        String username = fields.get("username");
        String database = trimToNull(fields.get("database"));
        if (database == null) {
            database = trimToNull(fields.get("serviceName"));
        }
        Map<String, Object> external = null;
        if ("mq".equals(dbType)) {
            external = new LinkedHashMap<>();
            external.put("systemKind", "KAFKA".equals(product) ? "kafka" : "rocketmq");
            external.put("adminUrl", "");
            external.put("auth", kindNone());
            Map<String, Object> extra = new LinkedHashMap<>();
            if ("KAFKA".equals(product)) {
                extra.put("bootstrapServers", host + ":" + port);
            } else {
                extra.put("connectionMode", "remoting");
                extra.put("namesrvAddr", host + ":" + port);
            }
            external.put("extra", extra);
        }
        return new Mapped(dbType, host, port, username == null ? "" : username, database, null, external);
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
        private final Map<String, Object> externalConfig;

        DbxConnection(String id, String name, String dbType, String host, int port, String username,
                      String database, boolean readOnly, boolean production, String note,
                      Map<String, Object> externalConfig) {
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

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("external_config")
        public Map<String, Object> getExternalConfig() {
            return externalConfig;
        }
    }

    public static final class Skipped {
        private final String name;
        private final String reason;

        Skipped(String name, String reason) {
            this.name = name;
            this.reason = reason;
        }

        @JsonProperty("name")
        public String getName() {
            return name;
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

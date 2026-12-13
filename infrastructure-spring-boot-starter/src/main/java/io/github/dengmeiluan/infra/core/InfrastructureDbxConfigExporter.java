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
import java.util.TreeSet;

/**
 * DBX 一键导入配置导出器（2026-11-24；2026-12-07 安全收口与全中间件覆盖）。
 *
 * <h3>为什么是 {format:"dbx-config"} 而不是 DBeaver 格式</h3>
 * DBX 的 {@code parseConnectionConfigObject} 原生接受 {@code {format:"dbx-config", connections:[...]}}，
 * 只有它的 {@code ConnectionConfig} 才带 <b>read_only / is_production / production_badge_scope</b>
 * 三枚「生产只读」标记；DBeaver 导入通道不映射只读，导进去的连接全是可写——与底线冲突。
 *
 * <h3>安全</h3>
 * <ul>
 *   <li>文件里<b>永不出现密码与任何凭据</b>（password 恒空、save_password=false）；</li>
 *   <li>生产/预发/未知环境严格只读：端点优先 {@code roHost}，账号优先 {@code roUser} 且<b>绝不选用 {@code rwUser}</b>
 *       （若仅存在 {@code rwUser} 则置空账号并在 {@code note} 注明已隐藏读写账号）；</li>
 *   <li>端点不可见（detailFields 为空）的连接<b>如实跳过</b>并给出理由，不猜、不补。</li>
 * </ul>
 *
 * <h3>去重与环境标识</h3>
 * 按 (db_type[:driver_profile], host, port, database) 合并同一物理连接的多个环境行；
 * 名称前缀合并全部环境标签（如 {@code [PROD/TEST]}）；任一环境命中生产域 →
 * 整条 read_only+is_production（DBX 里连它只能读），且剥离任何来自测试行的 {@code rwUser}。
 */
public final class InfrastructureDbxConfigExporter {

    private InfrastructureDbxConfigExporter() {
    }

    static final String NOTE =
            "由基础设施控制台导出；文件不含密码（首次连接需补录）。";
    static final String NOTE_PROD =
            "该连接在连接中心登记了生产环境，已标记为只读并打生产徽标。";
    static final String NOTE_PROTECTED =
            "该连接属于预发/灰度/非测试保护环境，已按只读导出。";
    static final String NOTE_UNKNOWN =
            "该连接未标注环境，按只读导出（如需写入，请先确认来源并自行在 DBX 中调整）。";
    static final String NOTE_RW_WITHHELD =
            "写账号（rwUser）已按只读安全底线隐藏，请使用只读账号连接。";
    static final String NOTE_RABBITMQ_MGMT_INFERRED =
            "RabbitMQ 管理 API 端口未登记，已按默认 15672 推断 adminUrl（如实际端口不同请在 DBX 中调整）。";
    static final String NOTE_RABBITMQ_MGMT_SSL_INFERRED =
            "RabbitMQ 管理 API 端口未登记（SSL），已按默认 15671 推断 adminUrl（如实际端口不同请在 DBX 中调整）。";

    public static ExportResult export(List<InfrastructureConnectionVO> records, Clock clock) {
        Map<String, Merged> merged = new LinkedHashMap<>();
        List<Skipped> skipped = new ArrayList<>();
        /*
         * 2.0.203：skipped 带 environment/connectionId 并按 (name,env,id,reason) 去重。
         */
        java.util.Set<String> skippedSeen = new java.util.HashSet<>();
        if (records != null) {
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
                String typeKey = mapped.driverProfile == null
                        ? mapped.dbType
                        : mapped.dbType + ':' + mapped.driverProfile;
                String key = typeKey + '|' + mapped.host.toLowerCase(Locale.ROOT) + '|'
                        + mapped.port + '|'
                        + (mapped.database == null ? "" : mapped.database.toLowerCase(Locale.ROOT));
                Merged target = merged.get(key);
                if (target == null) {
                    target = new Merged(key, mapped);
                    merged.put(key, target);
                }
                target.merge(record, mapped);
            }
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
        final String driverProfile;
        final String host;
        final int port;
        final String username;
        /** 严格只读安全账号（绝不含 rwUser），用于跨环境合并升级为只读时兜底替换。 */
        final String readOnlySafeUsername;
        final boolean rwUserWithheld;
        final boolean hadRwUser;
        final String database;
        final boolean useSsl;
        final boolean rabbitMgmtInferred;
        final int rabbitMgmtInferredPort;
        final String skipReason;
        final Map<String, Object> externalConfig;

        Mapped(String dbType, String driverProfile, String host, int port,
               String username, String readOnlySafeUsername,
               boolean rwUserWithheld, boolean hadRwUser,
               String database, boolean useSsl, boolean rabbitMgmtInferred,
               int rabbitMgmtInferredPort,
               String skipReason, Map<String, Object> externalConfig) {
            this.dbType = dbType;
            this.driverProfile = driverProfile;
            this.host = host;
            this.port = port;
            this.username = username;
            this.readOnlySafeUsername = readOnlySafeUsername;
            this.rwUserWithheld = rwUserWithheld;
            this.hadRwUser = hadRwUser;
            this.database = database;
            this.useSsl = useSsl;
            this.rabbitMgmtInferred = rabbitMgmtInferred;
            this.rabbitMgmtInferredPort = rabbitMgmtInferredPort;
            this.skipReason = skipReason;
            this.externalConfig = externalConfig;
        }

        static Mapped skip(String reason) {
            return new Mapped(null, null, null, 0, null, null, false, false, null, false, false, 0, reason, null);
        }
    }

    static Mapped map(InfrastructureConnectionVO record) {
        String product = record.getProductType() == null
                ? ""
                : record.getProductType().trim().toUpperCase(Locale.ROOT);
        String dbType;
        String driverProfile = null;
        switch (product) {
            case "MYSQL":
            case "POLARDB_MYSQL":
            case "TIDB":
            case "MARIADB":
                dbType = "mysql";
                break;
            case "POSTGRESQL":
            case "POLARDB_POSTGRESQL":
            case "OPENGAUSS":
                dbType = "postgres";
                break;
            case "ORACLE":
                dbType = "oracle";
                break;
            case "SQLSERVER":
                dbType = "sqlserver";
                break;
            case "MONGODB":
                dbType = "mongodb";
                break;
            case "CLICKHOUSE":
                dbType = "clickhouse";
                break;
            case "DORIS":
                dbType = "doris";
                break;
            case "STARROCKS":
                dbType = "starrocks";
                break;
            case "REDIS":
                dbType = "redis";
                break;
            case "ELASTICSEARCH":
                dbType = "elasticsearch";
                break;
            case "MILVUS":
                dbType = "milvus";
                break;
            case "NACOS":
                dbType = "nacos";
                break;
            case "ZOOKEEPER":
                dbType = "zookeeper";
                break;
            case "ETCD":
                dbType = "etcd";
                break;
            case "CONSUL":
                dbType = "consul";
                break;
            case "KAFKA":
                dbType = "mq";
                driverProfile = "kafka";
                break;
            case "ROCKETMQ":
                dbType = "mq";
                driverProfile = "rocketmq";
                break;
            case "RABBITMQ":
                dbType = "mq";
                driverProfile = "rabbitmq";
                break;
            case "RDS":
            case "POLARDB":
                return Mapped.skip("产品泛称（RDS/POLARDB）无方言，无法确定 DBX 驱动");
            default:
                return Mapped.skip("未支持的产品类型：" + (product.isEmpty() ? "（空）" : product));
        }
        Map<String, String> fields = record.getDetailFields();
        boolean strictReadOnly = isStrictReadOnlyEnvironment(record.getEnvironment());
        Endpoint endpoint = resolveEndpoint(product, fields, strictReadOnly);
        if (endpoint == null) {
            return Mapped.skip("端点不可见或缺少 host/port（凭据口径受限时属正常）");
        }

        // 账号选取：生产/预发/未知环境优先 roUser 且绝不选用 rwUser；RocketMQ 兼顾小写 accesskey。
        String roSafeUser = firstNonBlank(fields, "roUser", "username", "accessKey", "accesskey");
        boolean hasRwUser = trimToNull(fields == null ? null : fields.get("rwUser")) != null;
        String username;
        boolean rwUserWithheld = false;
        if (strictReadOnly) {
            if (roSafeUser != null) {
                username = roSafeUser;
            } else {
                username = "";
                rwUserWithheld = hasRwUser;
            }
        } else {
            String picked = firstNonBlank(fields, "username", "rwUser", "roUser", "accessKey", "accesskey");
            username = picked == null ? "" : picked;
        }

        String database = resolveDatabase(product, fields, endpoint);
        boolean useSsl = resolveUseSsl(product, fields, endpoint);
        boolean rabbitMgmtInferred = false;
        int rabbitMgmtInferredPort = 0;
        Map<String, Object> external = null;

        if ("mq".equals(dbType)) {
            external = new LinkedHashMap<>();
            external.put("systemKind", driverProfile);
            String adminUrl = "";
            Map<String, Object> extra = new LinkedHashMap<>();
            if ("kafka".equals(driverProfile)) {
                String servers = endpoint.serversText != null
                        ? endpoint.serversText : endpoint.host + ':' + endpoint.port;
                extra.put("bootstrapServers", sanitizeNodeList(servers));
                String securityProtocol = firstNonBlank(fields,
                        "security.protocol", "securityProtocol", "kafkaSecurityProtocol");
                if (securityProtocol != null) {
                    extra.put("securityProtocol", securityProtocol);
                    String upperProto = securityProtocol.toUpperCase(Locale.ROOT);
                    if (upperProto.contains("SSL")) {
                        useSsl = true;
                    }
                }
                String saslMechanism = firstNonBlank(fields,
                        "sasl.mechanism", "saslMechanism", "kafkaSaslMechanism");
                if (saslMechanism != null) {
                    extra.put("saslMechanism", saslMechanism);
                }
            } else if ("rocketmq".equals(driverProfile)) {
                String proxyAddr = firstNonBlank(fields,
                        "proxyAddr", "proxyEndpoint", "endpoints", "grpcEndpoint", "rocketmqProxyAddr");
                String namesrvAddr = firstNonBlank(fields, "namesrvaddr", "namesrvAddr");
                if (proxyAddr != null) {
                    extra.put("connectionMode", "proxy");
                    extra.put("proxyAddr", sanitizeNodeList(proxyAddr));
                    if (namesrvAddr != null) {
                        extra.put("namesrvAddr", sanitizeNodeList(namesrvAddr));
                    }
                } else {
                    String servers = endpoint.serversText != null
                            ? endpoint.serversText : endpoint.host + ':' + endpoint.port;
                    extra.put("connectionMode", "remoting");
                    extra.put("namesrvAddr", sanitizeNodeList(servers));
                }
                String rmqNamespace = firstNonBlank(fields, "namespace", "namespaceId", "instanceNamespace");
                if (rmqNamespace != null) {
                    extra.put("namespace", rmqNamespace);
                }
                boolean aclEnabled = "true".equalsIgnoreCase(firstNonBlank(fields, "aclEnabled", "enableAcl", "acl"))
                        || firstNonBlank(fields, "accessKey", "accesskey") != null;
                if (aclEnabled) {
                    extra.put("aclEnabled", Boolean.TRUE);
                }
            } else if ("rabbitmq".equals(driverProfile)) {
                String explicitMgmtUrl = firstNonBlank(fields, "managementUrl", "adminUrl");
                if (explicitMgmtUrl != null) {
                    adminUrl = stripUrlCredentials(explicitMgmtUrl);
                } else {
                    String explicitMgmtPort = firstNonBlank(fields, "adminPort", "managementPort", "httpPort");
                    Integer mgmtPort = parseIntOrNull(explicitMgmtPort);
                    if (mgmtPort == null) {
                        mgmtPort = useSsl ? 15671 : 15672;
                        rabbitMgmtInferred = true;
                        rabbitMgmtInferredPort = mgmtPort;
                    }
                    String mgmtScheme = useSsl ? "https" : "http";
                    adminUrl = mgmtScheme + "://" + formatHostForUrl(endpoint.host) + ':' + mgmtPort;
                }
                String vhost = firstNonBlank(fields, "virtualHost", "vhost");
                extra.put("vhost", vhost == null ? "/" : vhost);
            }
            external.put("adminUrl", adminUrl);
            external.put("auth", kindNone());
            external.put("extra", extra);
        } else if ("REDIS".equals(product)) {
            external = buildRedisExternalConfig(fields);
        } else if ("NACOS".equals(product)) {
            external = buildNacosExternalConfig(fields);
        } else if ("MONGODB".equals(product)) {
            external = buildMongoExternalConfig(fields, endpoint);
        } else if ("ELASTICSEARCH".equals(product)) {
            external = buildEsExternalConfig(fields);
        }

        return new Mapped(
                dbType,
                driverProfile,
                endpoint.host,
                endpoint.port,
                username,
                roSafeUser == null ? "" : roSafeUser,
                rwUserWithheld,
                hasRwUser,
                database,
                useSsl,
                rabbitMgmtInferred,
                rabbitMgmtInferredPort,
                null,
                external);
    }

    private static String resolveDatabase(String product, Map<String, String> fields, Endpoint endpoint) {
        if ("REDIS".equals(product)) {
            String raw = firstNonBlank(fields, "database", "db", "dbIndex");
            if (raw != null && raw.matches("\\d{1,3}")) {
                return raw;
            }
            if (endpoint.urlPathDatabase != null && endpoint.urlPathDatabase.matches("\\d{1,3}")) {
                return endpoint.urlPathDatabase;
            }
            return null;
        }
        String raw = firstNonBlank(fields, "database", "serviceName", "sid", "dbName", "schema");
        if (raw != null) {
            return raw;
        }
        return endpoint.urlPathDatabase;
    }

    private static boolean resolveUseSsl(String product, Map<String, String> fields, Endpoint endpoint) {
        if (fields != null && "true".equalsIgnoreCase(trimToNull(fields.get("ssl")))) {
            return true;
        }
        if (fields != null && "true".equalsIgnoreCase(trimToNull(fields.get("useSsl")))) {
            return true;
        }
        if (fields != null && "true".equalsIgnoreCase(trimToNull(fields.get("tls")))) {
            return true;
        }
        String scheme = fields == null ? null : trimToNull(fields.get("scheme"));
        if (scheme == null) {
            scheme = endpoint.scheme;
        }
        if (scheme != null) {
            String lower = scheme.toLowerCase(Locale.ROOT);
            if ("https".equals(lower) || "rediss".equals(lower) || "amqps".equals(lower)
                    || "tcps".equals(lower)) {
                return true;
            }
        }
        if ("MONGODB".equals(product)) {
            String rawUri = firstNonBlank(fields, "uri", "url", "uris");
            String tlsParam = extractQueryParam(rawUri, "tls");
            String sslParam = extractQueryParam(rawUri, "ssl");
            if ("true".equalsIgnoreCase(tlsParam) || "true".equalsIgnoreCase(sslParam)
                    || "mongodb+srv".equalsIgnoreCase(scheme)) {
                return true;
            }
        }
        return "ELASTICSEARCH".equals(product) && endpoint.port == 9243;
    }

    private static Map<String, Object> buildRedisExternalConfig(Map<String, String> fields) {
        String sentinelMaster = firstNonBlank(fields,
                "sentinelMaster", "sentinel.master", "spring.redis.sentinel.master", "masterName");
        String sentinelNodes = firstNonBlank(fields,
                "sentinelNodes", "sentinel.nodes", "spring.redis.sentinel.nodes");
        String clusterNodes = firstNonBlank(fields,
                "clusterNodes", "cluster.nodes", "spring.redis.cluster.nodes");
        String explicitMode = firstNonBlank(fields, "redisMode", "mode", "architectureType");
        String redisMode = null;
        if (sentinelMaster != null || sentinelNodes != null) {
            redisMode = "sentinel";
        } else if (clusterNodes != null) {
            redisMode = "cluster";
        } else if (explicitMode != null
                && ("sentinel".equalsIgnoreCase(explicitMode) || "cluster".equalsIgnoreCase(explicitMode))) {
            redisMode = explicitMode.toLowerCase(Locale.ROOT);
        }
        if (redisMode == null) {
            return null;
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("redisMode", redisMode);
        if (sentinelMaster != null) {
            extra.put("sentinelMaster", sentinelMaster);
        }
        if (sentinelNodes != null) {
            extra.put("sentinelNodes", sanitizeNodeList(sentinelNodes));
        }
        if (clusterNodes != null) {
            extra.put("clusterNodes", sanitizeNodeList(clusterNodes));
        }
        Map<String, Object> external = new LinkedHashMap<>();
        external.put("systemKind", "redis");
        external.put("extra", extra);
        return external;
    }

    private static Map<String, Object> buildNacosExternalConfig(Map<String, String> fields) {
        String namespace = firstNonBlank(fields, "namespace", "namespaceId", "tenant");
        String namespaceId = firstNonBlank(fields, "namespaceId", "namespace", "tenant");
        String contextPath = firstNonBlank(fields, "contextPath", "context-path");
        String serverAddr = firstNonBlank(fields, "serverAddr", "server-addr", "serverAddresses");
        boolean multiNode = serverAddr != null && serverAddr.indexOf(',') >= 0;
        if (namespace == null && namespaceId == null && contextPath == null && !multiNode) {
            return null;
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        if (namespace != null) {
            extra.put("namespace", namespace);
        }
        if (namespaceId != null) {
            extra.put("namespaceId", namespaceId);
        }
        if (contextPath != null) {
            extra.put("contextPath", contextPath);
        }
        if (serverAddr != null) {
            extra.put("serverAddr", sanitizeNodeList(serverAddr));
        }
        Map<String, Object> external = new LinkedHashMap<>();
        external.put("systemKind", "nacos");
        external.put("extra", extra);
        return external;
    }

    private static Map<String, Object> buildMongoExternalConfig(Map<String, String> fields, Endpoint endpoint) {
        String rawUri = firstNonBlank(fields, "uri", "url", "uris");
        boolean isSrv = "mongodb+srv".equalsIgnoreCase(endpoint.scheme)
                || "true".equalsIgnoreCase(firstNonBlank(fields, "srv", "mongodbSrv"));
        String authSource = firstNonBlank(fields, "authSource", "authenticationDatabase");
        if (authSource == null) {
            authSource = extractQueryParam(rawUri, "authSource");
        }
        String replicaSet = firstNonBlank(fields, "replicaSet", "replica-set");
        if (replicaSet == null) {
            replicaSet = extractQueryParam(rawUri, "replicaSet");
        }
        if (!isSrv && authSource == null && replicaSet == null) {
            return null;
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        if (isSrv) {
            extra.put("scheme", "mongodb+srv");
            extra.put("srv", Boolean.TRUE);
        }
        if (authSource != null) {
            extra.put("authSource", authSource);
        }
        if (replicaSet != null) {
            extra.put("replicaSet", replicaSet);
        }
        Map<String, Object> external = new LinkedHashMap<>();
        external.put("systemKind", "mongodb");
        external.put("extra", extra);
        return external;
    }

    private static Map<String, Object> buildEsExternalConfig(Map<String, String> fields) {
        String rawUris = firstNonBlank(fields, "uris", "nodes", "hosts", "addresses");
        if (rawUris == null || rawUris.indexOf(',') < 0) {
            return null;
        }
        List<String> sanitized = new ArrayList<>();
        for (String part : rawUris.split(",")) {
            String trimmed = trimToNull(part);
            if (trimmed != null) {
                sanitized.add(stripUrlCredentials(trimmed));
            }
        }
        if (sanitized.size() < 2) {
            return null;
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("uris", sanitized);
        Map<String, Object> external = new LinkedHashMap<>();
        external.put("systemKind", "elasticsearch");
        external.put("extra", extra);
        return external;
    }

    private static String sanitizeNodeList(String rawList) {
        if (rawList == null) {
            return null;
        }
        String[] parts = rawList.split(",");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            String trimmed = trimToNull(part);
            if (trimmed == null) {
                continue;
            }
            String cleaned = stripUrlCredentials(trimmed);
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(cleaned);
        }
        return sb.toString();
    }

    private static String extractQueryParam(String rawUrl, String paramName) {
        if (rawUrl == null || paramName == null) {
            return null;
        }
        int q = rawUrl.indexOf('?');
        if (q < 0 || q + 1 >= rawUrl.length()) {
            return null;
        }
        String query = rawUrl.substring(q + 1);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = pair.substring(0, eq).trim();
            if (paramName.equalsIgnoreCase(key)) {
                return trimToNull(pair.substring(eq + 1));
            }
        }
        return null;
    }

    // ── 端点解析 ────────────────────────────────────────────────────────────

    static final class Endpoint {
        final String host;
        final int port;
        final String scheme;
        /** MQ 场景的完整服务器列表（bootstrap.servers / namesrvaddr 原值）。 */
        final String serversText;
        /** URL 路径中提取出的数据库名/库号（如 redis://host:6379/2 -> "2"）。 */
        final String urlPathDatabase;

        Endpoint(String host, int port, String scheme, String serversText, String urlPathDatabase) {
            this.host = host;
            this.port = port;
            this.scheme = scheme;
            this.serversText = serversText;
            this.urlPathDatabase = urlPathDatabase;
        }
    }

    private static Endpoint resolveEndpoint(String product, Map<String, String> fields, boolean preferReadOnly) {
        if (fields == null || fields.isEmpty()) {
            return null;
        }
        String explicitPort = "MILVUS".equals(product)
                ? firstNonBlank(fields, "proxyPort", "port")
                : trimToNull(fields.get("port"));
        String roPort = firstNonBlank(fields, "roPort", "port");

        // 生产/保护/未知环境严格优先只读端点 roHost，避免把写库主节点坐标导给用户。
        if (preferReadOnly) {
            Endpoint fromRo = endpointFrom(firstNonBlank(fields, "roHost"), roPort, product);
            if (fromRo != null) {
                return fromRo;
            }
        }

        Endpoint fromHost = endpointFrom(firstNonBlank(fields, "host"), explicitPort, product);
        if (fromHost != null) {
            return fromHost;
        }
        Endpoint fromEndpointHost = endpointFrom(firstNonBlank(fields, "endpointHost"), explicitPort, product);
        if (fromEndpointHost != null) {
            return fromEndpointHost;
        }
        if (!preferReadOnly) {
            Endpoint fromRo = endpointFrom(firstNonBlank(fields, "roHost"), roPort, product);
            if (fromRo != null) {
                return fromRo;
            }
        }
        // MQ / RocketMQ 5.x proxy / Redis cluster & sentinel 列表形：首条作坐标，整串进 external extra
        String servers = firstNonBlank(fields,
                "bootstrap.servers", "bootstrapServers", "namesrvaddr", "namesrvAddr",
                "proxyAddr", "proxyEndpoint", "endpoints", "grpcEndpoint", "rocketmqProxyAddr",
                "sentinelNodes", "sentinel.nodes", "spring.redis.sentinel.nodes",
                "clusterNodes", "cluster.nodes", "spring.redis.cluster.nodes",
                "addresses");
        if (servers != null) {
            Endpoint first = endpointFrom(firstServer(servers), explicitPort, product);
            if (first != null) {
                return new Endpoint(first.host, first.port, first.scheme, servers.trim(), first.urlPathDatabase);
            }
        }
        String uris = firstNonBlank(fields, "uris", "uri", "url", "jdbcUrl", "endpoint",
                "serverAddr", "server-addr", "serverAddresses");
        if (uris != null) {
            Endpoint first = endpointFrom(firstServer(uris), explicitPort, product);
            if (first != null) {
                String multi = uris.indexOf(',') >= 0 ? uris.trim() : null;
                return new Endpoint(first.host, first.port, first.scheme, multi, first.urlPathDatabase);
            }
        }
        return null;
    }

    /** 单端点解析：jdbc:* / scheme://[user:pass@]host:port/db / [v6]:port / host:port / host。 */
    private static Endpoint endpointFrom(String value, String explicitPort, String product) {
        String text = trimToNull(value);
        if (text == null) {
            return null;
        }
        // Oracle JDBC 常见形态：jdbc:oracle:thin:@//host:1521/service 或 jdbc:oracle:thin:@host:1521:sid
        if (text.toLowerCase(Locale.ROOT).startsWith("jdbc:oracle:")) {
            int at = text.indexOf('@');
            if (at > 0 && at + 1 < text.length()) {
                text = text.substring(at + 1);
                if (text.startsWith("//")) {
                    text = text.substring(2);
                }
            }
        } else if (text.toLowerCase(Locale.ROOT).startsWith("jdbc:")) {
            text = text.substring(5);
        }

        String scheme = null;
        int schemeAt = text.indexOf("://");
        if (schemeAt > 0) {
            scheme = text.substring(0, schemeAt).toLowerCase(Locale.ROOT);
            text = text.substring(schemeAt + 3);
        }
        // 剥除 URL 内嵌 user:pass@ 凭据段，绝不让凭据进入 host 字段
        int authorityEnd = firstDelimiter(text, '/', '?', ';');
        String authority = authorityEnd >= 0 ? text.substring(0, authorityEnd) : text;
        String tail = authorityEnd >= 0 ? text.substring(authorityEnd) : "";
        int atInAuthority = authority.lastIndexOf('@');
        if (atInAuthority >= 0) {
            authority = authority.substring(atInAuthority + 1);
        }
        text = authority;

        String urlPathDatabase = extractPathDatabase(tail);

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
            int firstColon = text.indexOf(':');
            int lastColon = text.lastIndexOf(':');
            if (firstColon > 0 && firstColon == lastColon) {
                Integer candidate = parseIntOrNull(text.substring(firstColon + 1));
                if (candidate != null) {
                    host = text.substring(0, firstColon);
                    port = candidate;
                }
            } else if (firstColon > 0 && lastColon > firstColon) {
                // Oracle thin host:1521:orcl 形态（两个冒号，中间为端口、末段为 SID）
                String middle = text.substring(firstColon + 1, lastColon);
                Integer candidate = parseIntOrNull(middle);
                if (candidate != null) {
                    host = text.substring(0, firstColon);
                    port = candidate;
                    if (urlPathDatabase == null) {
                        urlPathDatabase = trimToNull(text.substring(lastColon + 1));
                    }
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
        return new Endpoint(host, port, scheme, null, urlPathDatabase);
    }

    private static int firstDelimiter(String text, char a, char b, char c) {
        int best = -1;
        for (char ch : new char[]{a, b, c}) {
            int idx = text.indexOf(ch);
            if (idx >= 0 && (best < 0 || idx < best)) {
                best = idx;
            }
        }
        return best;
    }

    private static String extractPathDatabase(String tail) {
        if (tail == null || tail.isEmpty()) {
            return null;
        }
        if (tail.startsWith("/")) {
            String path = tail.substring(1);
            int end = firstDelimiter(path, '/', '?', ';');
            String segment = end >= 0 ? path.substring(0, end) : path;
            return trimToNull(segment);
        }
        // SQL Server JDBC: ;databaseName=foo
        String lower = tail.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf("databasename=");
        if (idx >= 0) {
            String rest = tail.substring(idx + "databasename=".length());
            int end = firstDelimiter(rest, ';', '&', '/');
            return trimToNull(end >= 0 ? rest.substring(0, end) : rest);
        }
        return null;
    }

    private static String stripUrlCredentials(String url) {
        int schemeAt = url.indexOf("://");
        if (schemeAt < 0) {
            return url;
        }
        String prefix = url.substring(0, schemeAt + 3);
        String rest = url.substring(schemeAt + 3);
        int slash = rest.indexOf('/');
        String authority = slash >= 0 ? rest.substring(0, slash) : rest;
        String suffix = slash >= 0 ? rest.substring(slash) : "";
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        return prefix + authority + suffix;
    }

    private static String formatHostForUrl(String host) {
        return host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    /** 未知产品返回 null（不拿猜测端口冒充端点）；已知产品按官方默认端口兜底。 */
    private static Integer defaultPort(String product, String scheme) {
        switch (product) {
            case "MYSQL":
            case "POLARDB_MYSQL":
            case "TIDB":
            case "MARIADB":
                return 3306;
            case "POSTGRESQL":
            case "POLARDB_POSTGRESQL":
            case "OPENGAUSS":
                return 5432;
            case "ORACLE":
                return 1521;
            case "SQLSERVER":
                return 1433;
            case "MONGODB":
                return 27017;
            case "CLICKHOUSE":
                return 8123;
            case "DORIS":
            case "STARROCKS":
                return 9030;
            case "REDIS":
                return 6379;
            case "ELASTICSEARCH":
                return "https".equals(scheme) ? 9243 : 9200;
            case "KAFKA":
                return 9092;
            case "ROCKETMQ":
                return 9876;
            case "RABBITMQ":
                return "amqps".equals(scheme) ? 5671 : 5672;
            case "NACOS":
                return 8848;
            case "MILVUS":
                return 19530;
            case "ZOOKEEPER":
                return 2181;
            case "ETCD":
                return 2379;
            case "CONSUL":
                return 8500;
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
            int parsed = Integer.parseInt(value);
            return parsed >= 1 && parsed <= 65535 ? parsed : null;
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
        boolean protectedReadOnly;
        boolean environmentUnknown;
        boolean useSsl;
        boolean rabbitMgmtInferred;
        int rabbitMgmtInferredPort;
        boolean rwUserWithheld;
        boolean anyHadRwUser;
        String username;
        String readOnlySafeUsername;
        Map<String, Object> externalConfig;

        Merged(String key, Mapped mapped) {
            this.key = key;
            this.mapped = mapped;
            this.useSsl = mapped.useSsl;
            this.rabbitMgmtInferred = mapped.rabbitMgmtInferred;
            this.rabbitMgmtInferredPort = mapped.rabbitMgmtInferredPort;
            this.rwUserWithheld = mapped.rwUserWithheld;
            this.anyHadRwUser = mapped.hadRwUser;
            this.username = mapped.username == null ? "" : mapped.username;
            this.readOnlySafeUsername = mapped.readOnlySafeUsername == null ? "" : mapped.readOnlySafeUsername;
            this.externalConfig = mapped.externalConfig;
        }

        void merge(InfrastructureConnectionVO record, Mapped incoming) {
            String environmentText = trimToNull(record.getEnvironment());
            if (environmentText == null) {
                environmentUnknown = true;
            } else {
                environments.add(environmentText);
                if (looksProduction(environmentText)) {
                    production = true;
                } else if (looksProtectedReadOnly(environmentText) || !looksTestEnvironment(environmentText)) {
                    protectedReadOnly = true;
                }
            }
            if (incoming != null) {
                if (incoming.useSsl) {
                    this.useSsl = true;
                }
                if (incoming.rabbitMgmtInferred) {
                    this.rabbitMgmtInferred = true;
                    if (incoming.rabbitMgmtInferredPort > 0) {
                        this.rabbitMgmtInferredPort = incoming.rabbitMgmtInferredPort;
                    }
                }
                if (this.externalConfig == null && incoming.externalConfig != null) {
                    this.externalConfig = incoming.externalConfig;
                }
                if (incoming.rwUserWithheld) {
                    this.rwUserWithheld = true;
                }
                if (incoming.hadRwUser) {
                    this.anyHadRwUser = true;
                }
                if (this.readOnlySafeUsername.isEmpty()
                        && incoming.readOnlySafeUsername != null
                        && !incoming.readOnlySafeUsername.isEmpty()) {
                    this.readOnlySafeUsername = incoming.readOnlySafeUsername;
                }
                if (this.username.isEmpty() && incoming.username != null && !incoming.username.isEmpty()) {
                    this.username = incoming.username;
                }
            }
            String name = displayName(record);
            if (!names.contains(name)) {
                names.add(name);
            }
        }

        DbxConnection toConnection() {
            String envTag = environments.isEmpty() ? "未标环境" : String.join("/", uppercaseAll(environments));
            String baseName = names.isEmpty() ? "连接" : String.join(" / ", names);
            boolean readOnly = production || protectedReadOnly || environmentUnknown;
            String effectiveUsername = username;
            boolean effectiveRwWithheld = rwUserWithheld;
            if (readOnly) {
                // 若合并后命中生产/保护/未知环境，绝不继承来自测试行的 rwUser
                if (!readOnlySafeUsername.isEmpty()) {
                    effectiveUsername = readOnlySafeUsername;
                } else {
                    if (!effectiveUsername.isEmpty() || anyHadRwUser) {
                        effectiveRwWithheld = true;
                    }
                    effectiveUsername = "";
                }
            }
            Map<String, Object> effectiveExternal = externalConfig;
            int effectiveRabbitPort = rabbitMgmtInferredPort;
            if (rabbitMgmtInferred && useSsl && effectiveRabbitPort != 15671) {
                effectiveRabbitPort = 15671;
                if (effectiveExternal != null && "rabbitmq".equals(effectiveExternal.get("systemKind"))) {
                    Map<String, Object> copy = new LinkedHashMap<>(effectiveExternal);
                    copy.put("adminUrl", "https://" + formatHostForUrl(mapped.host) + ":15671");
                    effectiveExternal = copy;
                }
            }
            StringBuilder note = new StringBuilder(NOTE);
            if (production) {
                note.append(' ').append(NOTE_PROD);
            } else if (protectedReadOnly) {
                note.append(' ').append(NOTE_PROTECTED);
            }
            if (environmentUnknown) {
                note.append(' ').append(NOTE_UNKNOWN);
            }
            if (effectiveRwWithheld) {
                note.append(' ').append(NOTE_RW_WITHHELD);
            }
            if (rabbitMgmtInferred) {
                note.append(' ').append(effectiveRabbitPort == 15671
                        ? NOTE_RABBITMQ_MGMT_SSL_INFERRED : NOTE_RABBITMQ_MGMT_INFERRED);
            }
            return new DbxConnection(
                    "infra-dbx-" + sha1(key).substring(0, 12),
                    "[" + envTag + "] " + baseName,
                    mapped.dbType,
                    mapped.driverProfile,
                    mapped.host,
                    mapped.port,
                    effectiveUsername,
                    mapped.database,
                    useSsl,
                    readOnly,
                    production,
                    note.toString(),
                    new ArrayList<>(uppercaseAll(environments)),
                    effectiveExternal);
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
        private final String driverProfile;
        private final String host;
        private final int port;
        private final String username;
        private final String database;
        private final boolean useSsl;
        private final boolean readOnly;
        private final boolean production;
        private final String note;
        private final List<String> environments;
        private final Map<String, Object> externalConfig;

        DbxConnection(String id, String name, String dbType, String driverProfile,
                      String host, int port, String username,
                      String database, boolean useSsl,
                      boolean readOnly, boolean production, String note,
                      List<String> environments, Map<String, Object> externalConfig) {
            this.id = id;
            this.name = name;
            this.dbType = dbType;
            this.driverProfile = driverProfile;
            this.host = host;
            this.port = port;
            this.username = username;
            this.database = database;
            this.useSsl = useSsl;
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

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("driver_profile")
        public String getDriverProfile() {
            return driverProfile;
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
        @JsonProperty("use_ssl")
        public Boolean getUseSsl() {
            return useSsl ? Boolean.TRUE : null;
        }

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("read_only")
        public Boolean getReadOnly() {
            return readOnly ? Boolean.TRUE : null;
        }

        /** 只有显式生产标签才打生产徽标；预发/未标环境只读兜底但不冒充生产。 */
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

    // ── 环境与工具 ───────────────────────────────────────────────────────────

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

    /**
     * 显式生产标签（词边界敏感）：prod/prd/production/intl-prd/prod-cn/live/spider/online/生产。
     * 词边界切分避免把 {@code product-qa} 中的 {@code prod} 误判成生产。
     */
    static boolean looksProduction(String environment) {
        String text = trimToNull(environment);
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("生产")) {
            return true;
        }
        String[] tokens = lower.split("[^a-z0-9]+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.matches("(?:prod|prd|spider)\\d*")
                    || "production".equals(token)
                    || "live".equals(token)
                    || "online".equals(token)) {
                return true;
            }
        }
        return false;
    }

    /** 预发/灰度/准生产保护环境（词边界敏感）：必须导出为只读，但不冒充生产徽标。 */
    static boolean looksProtectedReadOnly(String environment) {
        String text = trimToNull(environment);
        if (text == null) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("预发") || lower.contains("灰度")) {
            return true;
        }
        String[] tokens = lower.split("[^a-z0-9]+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.matches("(?:staging|stage|pre|gray|grey|canary)\\d*")
                    || "preprod".equals(token)) {
                return true;
            }
        }
        return false;
    }

    /** 显式测试环境（词边界敏感）：dev/qa/uat/test/sit 等且不带生产/预发标记。 */
    static boolean looksTestEnvironment(String environment) {
        String text = trimToNull(environment);
        if (text == null || looksProduction(text) || looksProtectedReadOnly(text)) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("测试")) {
            return true;
        }
        String[] tokens = lower.split("[^a-z0-9]+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.matches("(?:dev|qa|uat|test|sit|demo)\\d*")
                    || "local".equals(token)
                    || "sandbox".equals(token)) {
                return true;
            }
        }
        return false;
    }

    /** 严格只读判定（fail-closed）：非显式测试环境一律只读并优先 roHost/roUser、隐藏 rwUser。 */
    static boolean isStrictReadOnlyEnvironment(String environment) {
        return !looksTestEnvironment(environment);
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

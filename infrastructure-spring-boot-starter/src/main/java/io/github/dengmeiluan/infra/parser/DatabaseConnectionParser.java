package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class DatabaseConnectionParser implements InfrastructureConnectionParser {

    private static final Set<String> PRODUCTS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
            "ORACLE", "SQLSERVER")));
    private static final String[] URL_KEYS = {
            "url", "jdbcurl", "jdbc.url", "datasource.url", "spring.datasource.url"};
    private static final String[] USERNAME_KEYS = {
            "username", "user", "datasource.username", "spring.datasource.username"
    };
    private static final String[] PASSWORD_KEYS = {
            "password", "datasource.password", "spring.datasource.password"
    };
    // 20260921 连接文件校准：ro_/rw_ 凭据键存在 passw 变体（真实文件 polar_tool_conn）
    private static final String[] READ_ONLY_KEYS = {"ro_host", "ro_user"};
    private static final String[] READ_ONLY_PASSWORD_KEYS = {"ro_passwd", "ro_passw"};
    private static final String[] READ_WRITE_KEYS = {"host", "rw_user"};
    private static final String[] READ_WRITE_PASSWORD_KEYS = {"rw_passwd", "rw_passw"};
    private static final String READ_WRITE_ERROR =
            "\u6570\u636e\u5e93\u8bfb\u5199\u8fde\u63a5\u5b57\u6bb5\u4e0d\u5b8c\u6574"
                    + "\u6216\u683c\u5f0f\u4e0d\u6b63\u786e";
    private static final String READ_ONLY_ERROR = "数据库只读连接配置格式不正确";
    private static final String STANDARD_HOST_PORT_ERROR =
            "数据库主机端口连接字段不完整或格式不正确";

    private final InfrastructureSecretClassifier secretClassifier;

    public DatabaseConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return PRODUCTS;
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        if ("ORACLE".equals(source.getProductType())
                || "SQLSERVER".equals(source.getProductType())) {
            return parseStandardHostPort(source, values);
        }
        if (hasReadOnlyShape(values)) {
            try {
                ResolvedInfrastructureConnection readOnly = parseReadOnly(source, values);
                boolean hollow = !hasText(readOnly.getPrincipalSummary())
                        && readOnly.getState() != SecretState.AVAILABLE;
                if (!hollow || !hasReadWriteShape(values)) {
                    return readOnly;
                }
                // 20260921 连接文件校准：ro_ 键空壳（凭据被注释/缺值）但 rw_ 凭据
                // 完好——回落读写解析，不丢真实账号（产线 qa mysql_innodealing_conn 实锤）
                return parseReadWrite(source, values);
            } catch (BizException exception) {
                if (hasReadWriteShape(values)) {
                    return parseReadWrite(source, values);
                }
                throw exception;
            }
        }
        String url = first(values, URL_KEYS);
        if (!hasText(url) && hasReadWriteShape(values)) {
            return parseReadWrite(source, values);
        }
        if (containsAny(values, READ_ONLY_KEYS) && !hasText(url)) {
            throw new BizException(READ_ONLY_ERROR);
        }
        if (!matchesScheme(source.getProductType(), url)) {
            throw new BizException("数据库连接地址类型不匹配");
        }
        String safeUrl = sanitizeUrl(url);
        // 20260921 统一凭据抽取：精确键之外，补后缀段配对（jdbc.username 等）
        // 与 URL query 内嵌凭据（?user=&password=）兜底——交付面 URL 仍经
        // sanitizeUrl 去凭据，密码只进既有秘钥通道。
        String[] keyedPair = CredentialKeys.findPair(values, USERNAME_KEYS, PASSWORD_KEYS);
        String[] urlPair = CredentialKeys.jdbcUrlQueryCredentials(url);
        String username = SafeMetadataValidator.optionalText(
                firstNonBlank(keyedPair[0], urlPair[0]), 256, "数据库连接元数据格式不正确");
        String password = firstNonBlank(keyedPair[1], urlPair[1]);
        SecretState state = secretClassifier.classify(password);

        Map<String, String> safeFields = new LinkedHashMap<>();
        putIfPresent(safeFields, "url", safeUrl);
        putIfPresent(safeFields, "username", username);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        copies.put("CONNECTION_URL", safeUrl);
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("PASSWORD", password);
            if (hasText(username)) {
                Map<String, String> credentials = new LinkedHashMap<>();
                credentials.put("username", username);
                credentials.put("password", password);
                copies.put("USERNAME_PASSWORD", JavaPropertiesEncoder.render(credentials));
            }
        }
        return resolved(source, safeUrl, username, state, safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseStandardHostPort(
            SourceLocator source, Map<String, String> values) {
        String productType = source.getProductType();
        String endpointReason = "ORACLE".equals(productType)
                ? "ORACLE_ENDPOINT_EMPTY" : "SQLSERVER_ENDPOINT_EMPTY";
        if (!hasText(values.get("host"))) {
            throw parseFailure(STANDARD_HOST_PORT_ERROR, endpointReason);
        }
        int port;
        String endpoint;
        try {
            port = parsePort(values.get("port"), defaultPort(productType));
            endpoint = HostPortListParser.normalizeSingle(
                    values.get("host"), port, STANDARD_HOST_PORT_ERROR);
        } catch (BizException exception) {
            throw parseFailure(STANDARD_HOST_PORT_ERROR, endpointReason);
        }
        String databaseIdentity;
        if ("ORACLE".equals(productType)) {
            // 20260921 连接文件校准：datasync 形态（oracle_datasync_conn）没有
            // service_name——库名缺失时诚实解析端点+凭据，不再解析失败
            databaseIdentity = SafeMetadataValidator.optionalText(first(values,
                    "service_name", "servicename", "service", "sid", "database", "id"),
                    256, STANDARD_HOST_PORT_ERROR);
        } else {
            databaseIdentity = SafeMetadataValidator.optionalText(first(values,
                    "database", "database_name", "databasename", "catalog", "id"),
                    256, STANDARD_HOST_PORT_ERROR);
        }
        // 20260921 统一凭据抽取：user/passwd 精确键外补后缀段兜底（db.user 等）
        String[] credentials = CredentialKeys.findPair(values,
                new String[]{"user"}, new String[]{"passwd"});
        String username = SafeMetadataValidator.optionalText(
                credentials[0], 256, STANDARD_HOST_PORT_ERROR);
        if (!hasText(username)) {
            throw new BizException(STANDARD_HOST_PORT_ERROR);
        }
        String password = credentials[1];
        SecretState state = secretClassifier.classify(password);

        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("host", endpoint);
        safeFields.put("endpointHost", endpointHost(endpoint));
        safeFields.put("port", String.valueOf(port));
        safeFields.put("username", username);
        putIfPresent(safeFields, "ORACLE".equals(productType) ? "serviceName" : "database",
                databaseIdentity);
        safeFields.put("credentialMode", "STANDARD_HOST_PORT");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            Map<String, String> properties = new LinkedHashMap<>();
            properties.put("host", endpoint);
            if (hasText(databaseIdentity)) {
                properties.put("ORACLE".equals(productType) ? "service_name" : "database",
                        databaseIdentity);
            }
            properties.put("user", username);
            properties.put("passwd", password);
            copies.put("CONNECTION_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        return resolved(source, endpoint, username, state, safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseReadWrite(SourceLocator source,
                                                             Map<String, String> values) {
        int port = parsePort(values.get("port"), defaultPort(source.getProductType()));
        String endpoint = HostPortListParser.normalizeSingle(
                values.get("host"), port, READ_WRITE_ERROR);
        String username = SafeMetadataValidator.optionalText(
                values.get("rw_user"), 256, READ_WRITE_ERROR);
        if (!hasText(username)) {
            throw new BizException(READ_WRITE_ERROR);
        }
        String database = SafeMetadataValidator.optionalText(first(values,
                "database", "database_name", "databasename", "db", "id"), 256, READ_WRITE_ERROR);
        if (hasText(database) && !database.matches("[A-Za-z0-9._-]+")) {
            throw new BizException(READ_WRITE_ERROR);
        }
        String password = firstNonBlank(values.get("rw_passwd"), values.get("rw_passw"));
        SecretState state = secretClassifier.classify(password);

        // 20260921 运维二次实报：ro_ 凭据在文件内但缺 ro_host（prd mysql_inter_conn
        // 实锤 ro_user=ops_readonly）——读写分支此前静默丢弃只读账号。口径=有可用
        // 只读凭据即暴露：账号摘要翻转+credentialMode=READ_ONLY_PREFIX（走既有只读
        // 直通交付通道，与 ro_host 形态同一交付语义）；账号名在而密码缺/ENC 只展示
        // 标识不翻转（不放宽也不收窄）；ro_ 空壳维持 2.0.88 回落现状。
        String rawReadOnlyUser = values.get("ro_user");
        String readOnlyUser = SafeMetadataValidator.optionalText(
                hasText(rawReadOnlyUser) ? rawReadOnlyUser : null, 256, READ_WRITE_ERROR);
        String readOnlyPassword = firstNonBlank(values.get("ro_passwd"), values.get("ro_passw"));
        SecretState readOnlyState = secretClassifier.classify(readOnlyPassword);
        boolean readOnlyAvailable = hasText(readOnlyUser)
                && readOnlyState == SecretState.AVAILABLE;

        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("host", endpoint);
        putIfPresent(safeFields, "database", database);
        safeFields.put("rwUser", username);
        putIfPresent(safeFields, "roUser", readOnlyUser);
        safeFields.put("credentialMode",
                readOnlyAvailable ? "READ_ONLY_PREFIX" : "READ_WRITE_PREFIX");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("PASSWORD", password);
            Map<String, String> credentials = new LinkedHashMap<>();
            credentials.put("username", username);
            credentials.put("password", password);
            copies.put("USERNAME_PASSWORD", JavaPropertiesEncoder.render(credentials));

            Map<String, String> properties = new LinkedHashMap<>();
            properties.put("host", endpoint);
            if (hasText(database)) {
                properties.put("id", database);
            }
            properties.put("rw_user", username);
            properties.put("rw_passwd", password);
            copies.put("READ_WRITE_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        if (readOnlyAvailable) {
            secrets.put("ro_passwd", readOnlyPassword);
            Map<String, String> readOnlyProperties = new LinkedHashMap<>();
            readOnlyProperties.put("host", endpoint);
            readOnlyProperties.put("ro_user", readOnlyUser);
            readOnlyProperties.put("ro_passwd", readOnlyPassword);
            copies.put("READ_ONLY_PROPERTIES", JavaPropertiesEncoder.render(readOnlyProperties));
        }
        return resolved(source, endpoint,
                readOnlyAvailable ? readOnlyUser : username,
                readOnlyAvailable ? readOnlyState : state,
                safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseReadOnly(SourceLocator source,
                                                            Map<String, String> values) {
        if (!hasReadOnlyShape(values)) {
            throw new BizException(READ_ONLY_ERROR);
        }
        int defaultPort = defaultPort(source.getProductType());
        String endpoint = HostPortListParser.normalizeSingle(
                values.get("ro_host"), defaultPort, READ_ONLY_ERROR);
        // 20260921 校准：键存在但值为空的半配置文件（optionalText 会拒空串），按缺省处理
        String rawReadOnlyUser = values.get("ro_user");
        String username = SafeMetadataValidator.optionalText(
                hasText(rawReadOnlyUser) ? rawReadOnlyUser : null, 256, READ_ONLY_ERROR);
        String password = firstNonBlank(values.get("ro_passwd"), values.get("ro_passw"));
        SecretState state = secretClassifier.classify(password);
        // database 键消费（产线实锤 2026-08-14：polarpg_general_conn.database=qa 从未被读，
        // PG 扫描硬兜底连 postgres 维护库，业务库全漏收）。PG catalog 库级隔离，库名必须下传。
        String database = SafeMetadataValidator.optionalText(
                firstNonBlank(hasText(values.get("database")) ? values.get("database") : null,
                        hasText(values.get("database_name")) ? values.get("database_name") : null,
                        hasText(values.get("databasename")) ? values.get("databasename") : null,
                        hasText(values.get("db")) ? values.get("db") : null),
                256, READ_ONLY_ERROR);
        // 20260921 连接文件校准：ro_ 键存在但值为空（运维注释掉凭据的半配置
        // 文件，如 polar_coze_conn）——诚实解析端点+MISSING（补配置），不再解析失败

        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("roHost", endpoint);
        putIfPresent(safeFields, "roUser", username);
        putIfPresent(safeFields, "database", database);
        safeFields.put("credentialMode", "READ_ONLY_PREFIX");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("ro_passwd", password);
            Map<String, String> readOnlyProperties = new LinkedHashMap<>();
            readOnlyProperties.put("ro_host", endpoint);
            readOnlyProperties.put("ro_user", username);
            readOnlyProperties.put("ro_passwd", password);
            copies.put("READ_ONLY_PROPERTIES", JavaPropertiesEncoder.render(readOnlyProperties));
        }
        return resolved(source, endpoint, username, state, safeFields, secrets, copies);
    }

    private int defaultPort(String productType) {
        if ("MYSQL".equals(productType) || "POLARDB_MYSQL".equals(productType)) {
            return 3306;
        }
        if ("POSTGRESQL".equals(productType) || "POLARDB_POSTGRESQL".equals(productType)) {
            return 5432;
        }
        if ("ORACLE".equals(productType)) {
            return 1521;
        }
        if ("SQLSERVER".equals(productType)) {
            return 1433;
        }
        throw new BizException(READ_ONLY_ERROR);
    }

    private int parsePort(String value, int defaultPort) {
        if (!hasText(value)) {
            return defaultPort;
        }
        String normalized = value.trim();
        if (!normalized.matches("[0-9]{1,5}")) {
            throw new BizException(READ_WRITE_ERROR);
        }
        int port = Integer.parseInt(normalized);
        if (port < 1 || port > 65_535) {
            throw new BizException(READ_WRITE_ERROR);
        }
        return port;
    }

    private boolean matchesScheme(String productType, String url) {
        if (!hasText(url)) {
            return false;
        }
        String normalizedUrl = url.toLowerCase(Locale.ROOT);
        if ("MYSQL".equals(productType) || "POLARDB_MYSQL".equals(productType)) {
            return normalizedUrl.startsWith("jdbc:mysql:");
        }
        if ("POSTGRESQL".equals(productType) || "POLARDB_POSTGRESQL".equals(productType)) {
            return normalizedUrl.startsWith("jdbc:postgresql:");
        }
        return false;
    }

    private String sanitizeUrl(String url) {
        try {
            URI uri = new URI(url.substring("jdbc:".length()));
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (!("mysql".equals(scheme) || "postgresql".equals(scheme))
                    || !hasText(uri.getHost())
                    || !isValidPort(uri.getPort())
                    || !isApprovedDatabasePath(uri.getRawPath())) {
                throw new BizException("数据库连接地址类型不匹配");
            }
            URI safeUri = new URI(scheme, null, uri.getHost(), uri.getPort(),
                    uri.getRawPath(), null, null);
            return "jdbc:" + safeUri.toString();
        } catch (URISyntaxException | RuntimeException exception) {
            if (exception instanceof BizException) {
                throw (BizException) exception;
            }
            throw new BizException("数据库连接地址类型不匹配");
        }
    }

    private boolean isApprovedDatabasePath(String path) {
        return path != null && path.matches("/[A-Za-z0-9._-]+");
    }

    private boolean isValidPort(int port) {
        return port == -1 || port >= 1 && port <= 65_535;
    }

    private ResolvedInfrastructureConnection resolved(SourceLocator source,
                                                        String endpoint,
                                                        String principal,
                                                        SecretState state,
                                                        Map<String, String> safeFields,
                                                        Map<String, String> secrets,
                                                        Map<String, String> copies) {
        return new ResolvedInfrastructureConnection(
                source, displayName(source), endpoint, principal, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private String first(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
    }

    private String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (hasText(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private boolean containsAny(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    /** ro_/rw_ 形态判定：键组全在 + passw 变体密码键任一在（20260921 连接文件校准）。 */
    private boolean hasReadOnlyShape(Map<String, String> values) {
        return containsAll(values, READ_ONLY_KEYS)
                && containsAny(values, READ_ONLY_PASSWORD_KEYS);
    }

    private boolean hasReadWriteShape(Map<String, String> values) {
        return containsAll(values, READ_WRITE_KEYS)
                && containsAny(values, READ_WRITE_PASSWORD_KEYS);
    }

    private boolean containsAll(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (!values.containsKey(key)) {
                return false;
            }
        }
        return true;
    }

    private void putIfPresent(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, value);
        }
    }

    private String endpointHost(String endpoint) {
        if (endpoint.startsWith("[")) {
            return endpoint.substring(1, endpoint.indexOf(']'));
        }
        return endpoint.substring(0, endpoint.lastIndexOf(':'));
    }

    private String displayName(SourceLocator source) {
        return ConnectionDisplayName.of(source);
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private InfrastructureConnectionParseException parseFailure(
            String message, String reasonCode) {
        return new InfrastructureConnectionParseException(message, reasonCode);
    }
}

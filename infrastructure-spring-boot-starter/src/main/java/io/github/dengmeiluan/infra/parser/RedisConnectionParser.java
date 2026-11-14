package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class RedisConnectionParser implements InfrastructureConnectionParser {

    private static final int DEFAULT_PORT = 6379;
    private static final int MAX_DATABASE = 1_000_000;
    private static final String INVALID_ADDRESS_MESSAGE = "Redis连接地址格式不正确";
    private static final String[] REDIS_USERNAME_KEYS = {"username", "spring.redis.username",
            "spring.data.redis.username"};
    private static final String[] REDIS_PASSWORD_KEYS = {
            "password", "passwd", "spring.redis.password", "spring.data.redis.password"};

    private final InfrastructureSecretClassifier secretClassifier;

    public RedisConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("REDIS");
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        String configuredUrl = first(values, "url", "spring.redis.url",
                "spring.data.redis.url");
        RedisAddress address = hasText(configuredUrl) ? parseUrl(configuredUrl) : fromFields(values);
        // 20260921 统一凭据抽取：精确键外补后缀段兜底（spring.data.redis.password 等）
        String username = Rfc3986Codec.requireSafePrincipal(
                firstNonBlank(CredentialKeys.findValue(values, REDIS_USERNAME_KEYS, true),
                        address.username),
                256, INVALID_ADDRESS_MESSAGE);
        String password = firstNonBlank(
                CredentialKeys.findValue(values, REDIS_PASSWORD_KEYS, false),
                address.password);
        // 二百九十七批：无密码 Redis 是合法形态（内网受信环境常态）→ NONE，
        // 不再判 MISSING（曾致健康 BLOCKED「凭据里缺 password」撒谎）。
        SecretState classified = secretClassifier.classify(password);
        SecretState state = classified == SecretState.MISSING ? SecretState.NONE : classified;

        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("url", address.safeUrl);
        safeFields.put("host", address.host);
        safeFields.put("port", String.valueOf(address.port));
        safeFields.put("database", address.database);
        safeFields.put("ssl", String.valueOf(address.ssl));
        putIfPresent(safeFields, "username", username);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("PASSWORD", password);
            copies.put("CONNECTION_URL", authenticatedUrl(address, username, password));
        } else {
            copies.put("CONNECTION_URL", address.safeUrl);
        }
        return new ResolvedInfrastructureConnection(
                source, displayName(source), address.safeUrl, username, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private RedisAddress fromFields(Map<String, String> values) {
        // 20260921 连接文件校准：Spring Boot 3 把 redis 配置从 spring.redis.*
        // 迁到 spring.data.redis.*，两种键位都要认，否则整连接解析失败。
        String host = first(values, "host", "spring.redis.host", "spring.data.redis.host");
        if (!hasText(host)) {
            throw new BizException("Redis连接地址格式不正确");
        }
        String portValue = first(values, "port", "spring.redis.port",
                "spring.data.redis.port");
        int port = containsAny(values, "port", "spring.redis.port",
                "spring.data.redis.port")
                ? parsePort(portValue) : DEFAULT_PORT;
        String databaseValue = first(values, "database", "db", "spring.redis.database",
                "spring.data.redis.database");
        String database = containsAny(values, "database", "db", "spring.redis.database",
                "spring.data.redis.database")
                ? parseDatabase(databaseValue) : "0";
        boolean ssl = Boolean.parseBoolean(defaultIfBlank(first(values, "ssl",
                "spring.redis.ssl", "spring.data.redis.ssl"), "false"));
        String scheme = ssl ? "rediss" : "redis";
        return new RedisAddress(host, port, database, ssl, null, null,
                buildUrl(scheme, null, host, port, database));
    }

    private RedisAddress parseUrl(String configuredUrl) {
        try {
            URI uri = new URI(configuredUrl);
            String scheme = uri.getScheme();
            if (!("redis".equalsIgnoreCase(scheme) || "rediss".equalsIgnoreCase(scheme))
                    || !hasText(uri.getHost())) {
                throw invalidAddress();
            }
            if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw invalidAddress();
            }
            int port = parseUrlPort(uri);
            String database = parseDatabasePath(uri.getRawPath());
            String username = null;
            String password = null;
            Rfc3986Codec.UserInfo userInfo = Rfc3986Codec.parseUserInfo(
                    uri.getRawUserInfo(), INVALID_ADDRESS_MESSAGE);
            username = userInfo.getUsername();
            password = userInfo.getPassword();
            boolean ssl = "rediss".equalsIgnoreCase(scheme);
            return new RedisAddress(uri.getHost(), port, database, ssl, username, password,
                    buildUrl(ssl ? "rediss" : "redis", null, uri.getHost(), port, database));
        } catch (URISyntaxException exception) {
            throw invalidAddress();
        }
    }

    private String authenticatedUrl(RedisAddress address, String username, String password) {
        String scheme = address.ssl ? "rediss" : "redis";
        String userInfo = (hasText(username)
                ? Rfc3986Codec.encodeComponent(username, INVALID_ADDRESS_MESSAGE) : "")
                + ":" + Rfc3986Codec.encodeComponent(password, INVALID_ADDRESS_MESSAGE);
        return scheme + "://" + userInfo + "@"
                + address.safeUrl.substring((scheme + "://").length());
    }

    private String buildUrl(String scheme, String userInfo, String host, int port, String database) {
        try {
            return new URI(scheme, userInfo, host, port, "/" + database, null, null).toString();
        } catch (URISyntaxException exception) {
            throw invalidAddress();
        }
    }

    private int parseUrlPort(URI uri) {
        String authority = uri.getRawAuthority();
        int userInfoEnd = authority.lastIndexOf('@');
        String hostPort = userInfoEnd >= 0 ? authority.substring(userInfoEnd + 1) : authority;
        String portText = null;
        if (hostPort.startsWith("[")) {
            int bracketEnd = hostPort.indexOf(']');
            if (bracketEnd < 0) {
                throw invalidAddress();
            }
            String suffix = hostPort.substring(bracketEnd + 1);
            if (!suffix.isEmpty()) {
                if (suffix.charAt(0) != ':' || suffix.length() == 1) {
                    throw invalidAddress();
                }
                portText = suffix.substring(1);
            }
        } else {
            int separator = hostPort.lastIndexOf(':');
            if (separator >= 0) {
                if (separator == hostPort.length() - 1) {
                    throw invalidAddress();
                }
                portText = hostPort.substring(separator + 1);
            }
        }
        return portText == null ? DEFAULT_PORT : parsePort(portText);
    }

    private int parsePort(String value) {
        if (value == null || !value.matches("[0-9]{1,5}")) {
            throw invalidAddress();
        }
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65_535) {
                throw invalidAddress();
            }
            return port;
        } catch (NumberFormatException exception) {
            throw invalidAddress();
        }
    }

    private String parseDatabasePath(String path) {
        if (path == null || path.isEmpty()) {
            return "0";
        }
        if (!path.matches("/[0-9]+")) {
            throw invalidAddress();
        }
        return parseDatabase(path.substring(1));
    }

    private String parseDatabase(String value) {
        if (value == null || !value.matches("[0-9]+")) {
            throw invalidAddress();
        }
        try {
            int database = Integer.parseInt(value);
            if (database > MAX_DATABASE) {
                throw invalidAddress();
            }
            return String.valueOf(database);
        } catch (NumberFormatException exception) {
            throw invalidAddress();
        }
    }

    private String first(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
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

    private String firstNonBlank(String preferred, String fallback) {
        return hasText(preferred) ? preferred : fallback;
    }

    private String defaultIfBlank(String value, String defaultValue) {
        return hasText(value) ? value : defaultValue;
    }

    private void putIfPresent(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, value);
        }
    }

    private String displayName(SourceLocator source) {
        return ConnectionDisplayName.of(source);
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private BizException invalidAddress() {
        return new BizException(INVALID_ADDRESS_MESSAGE);
    }

    private static final class RedisAddress {
        private final String host;
        private final int port;
        private final String database;
        private final boolean ssl;
        private final String username;
        private final String password;
        private final String safeUrl;

        private RedisAddress(String host, int port, String database, boolean ssl,
                             String username, String password, String safeUrl) {
            this.host = host;
            this.port = port;
            this.database = database;
            this.ssl = ssl;
            this.username = username;
            this.password = password;
            this.safeUrl = safeUrl;
        }
    }
}

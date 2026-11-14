package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ElasticsearchConnectionParser implements InfrastructureConnectionParser {

    private final InfrastructureSecretClassifier secretClassifier;

    public ElasticsearchConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("ELASTICSEARCH");
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        String configuredNodes = first(values, "uris", "resturis", "nodes", "hosts");
        if (!hasText(configuredNodes)) {
            configuredNodes = legacyNode(first(values, "host"), first(values, "port"));
        }
        if (!hasText(configuredNodes)) {
            throw parseFailure("ELASTICSEARCH_ENDPOINT_EMPTY");
        }
        String defaultScheme;
        ParsedNodes nodes;
        try {
            defaultScheme = normalizeScheme(
                    defaultIfBlank(first(values, "scheme", "protocol"), "http"));
            nodes = parseNodes(configuredNodes, defaultScheme);
        } catch (BizException exception) {
            throw parseFailure("ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED");
        }
        // 20260921 统一凭据抽取：elasticsearch.username / es.password 等
        // 带前缀形态由后缀段兜底。
        String username = Rfc3986Codec.requireSafePrincipal(
                firstNonBlank(CredentialKeys.findValue(values,
                        new String[]{"username", "user"}, true), nodes.username),
                256, "Elasticsearch连接地址格式不正确");
        String password = firstNonBlank(
                CredentialKeys.findValue(values, new String[]{"password", "passwd"}, false),
                nodes.password);
        String apiKey = firstNonBlank(first(values, "apikey"), nodes.apiKey);
        SecretState passwordState = secretClassifier.classify(password);
        SecretState apiKeyState = secretClassifier.classify(apiKey);
        // 二百九十七批：password/apiKey 全缺=无认证集群，合法形态 → NONE
        SecretState state;
        if (apiKeyState == SecretState.AVAILABLE || passwordState == SecretState.AVAILABLE) {
            state = SecretState.AVAILABLE;
        } else if (apiKeyState == SecretState.MISSING && passwordState == SecretState.MISSING) {
            state = SecretState.NONE;
        } else if (apiKeyState != SecretState.MISSING) {
            state = apiKeyState;
        } else {
            state = passwordState;
        }

        String endpoint = String.join(",", nodes.safeUrls);
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("uris", endpoint);
        safeFields.put("scheme", defaultScheme);
        putIfPresent(safeFields, "username", username);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (passwordState == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("PASSWORD", password);
        }
        if (apiKeyState == SecretState.AVAILABLE) {
            secrets.put("apiKey", apiKey);
            copies.put("API_KEY", apiKey);
        }
        copies.put("CONNECTION_PROPERTIES", connectionProperties(endpoint, username,
                passwordState == SecretState.AVAILABLE ? password : null,
                apiKeyState == SecretState.AVAILABLE ? apiKey : null));
        return new ResolvedInfrastructureConnection(
                source, displayName(source), endpoint, username, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private String legacyNode(String host, String port) {
        if (!hasText(host)) {
            return null;
        }
        return hasText(port) ? host.trim() + ':' + port.trim() : host.trim();
    }

    private ParsedNodes parseNodes(String configuredNodes, String defaultScheme) {
        if (!hasText(configuredNodes)) {
            throw new BizException("Elasticsearch连接地址格式不正确");
        }
        List<String> safeUrls = new ArrayList<>();
        String username = null;
        String password = null;
        String apiKey = null;
        for (String configuredNode : configuredNodes.split(",", -1)) {
            String candidate = configuredNode.trim();
            if (!candidate.contains("://")) {
                candidate = defaultScheme + "://" + candidate;
            }
            try {
                URI uri = new URI(candidate);
                String scheme = normalizeScheme(uri.getScheme());
                if (!hasText(uri.getHost()) || !isValidPort(uri.getPort())
                        || !isApprovedPath(uri.getRawPath())) {
                    throw new BizException("Elasticsearch连接地址格式不正确");
                }
                Rfc3986Codec.UserInfo userInfo = Rfc3986Codec.parseUserInfo(
                        uri.getRawUserInfo(), "Elasticsearch连接地址格式不正确");
                if (!hasText(username) && hasText(userInfo.getUsername())) {
                    username = userInfo.getUsername();
                }
                if (!hasText(password) && hasText(userInfo.getPassword())) {
                    password = userInfo.getPassword();
                }
                QueryParts query = splitQuery(uri.getRawQuery());
                if (!hasText(username)) {
                    username = query.username;
                }
                if (!hasText(password)) {
                    password = query.password;
                }
                if (!hasText(apiKey)) {
                    apiKey = query.apiKey;
                }
                safeUrls.add(new URI(scheme, null, uri.getHost(), uri.getPort(),
                        emptyToNull(uri.getRawPath()), null, null).toString());
            } catch (URISyntaxException exception) {
                throw new BizException("Elasticsearch连接地址格式不正确");
            }
        }
        return new ParsedNodes(safeUrls, username, password, apiKey);
    }

    private QueryParts splitQuery(String rawQuery) {
        if (!hasText(rawQuery)) {
            return new QueryParts(null, null, null);
        }
        String username = null;
        String password = null;
        String apiKey = null;
        for (String parameter : rawQuery.split("&")) {
            String[] parts = parameter.split("=", 2);
            String key = Rfc3986Codec.decodeComponent(
                    parts[0], "Elasticsearch连接地址格式不正确").toLowerCase(java.util.Locale.ROOT);
            String value = parts.length == 2
                    ? Rfc3986Codec.decodeComponent(parts[1], "Elasticsearch连接地址格式不正确") : "";
            if ("username".equals(key) || "user".equals(key)) {
                username = value;
            } else if ("password".equals(key)) {
                password = value;
            } else if ("apikey".equals(key) || "api_key".equals(key)) {
                apiKey = value;
            }
        }
        return new QueryParts(username, password, apiKey);
    }

    private String connectionProperties(String endpoint, String username, String password, String apiKey) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("uris", endpoint);
        putIfPresent(properties, "username", username);
        putIfPresent(properties, "password", password);
        putIfPresent(properties, "apiKey", apiKey);
        return JavaPropertiesEncoder.render(properties);
    }

    private String first(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
    }

    private String firstNonBlank(String preferred, String fallback) {
        return hasText(preferred) ? preferred : fallback;
    }

    private String defaultIfBlank(String value, String defaultValue) {
        return hasText(value) ? value : defaultValue;
    }

    private String normalizeScheme(String scheme) {
        if (!hasText(scheme)) {
            throw new BizException("Elasticsearch连接地址格式不正确");
        }
        String normalized = scheme.toLowerCase(java.util.Locale.ROOT);
        if (!("http".equals(normalized) || "https".equals(normalized))) {
            throw new BizException("Elasticsearch连接地址格式不正确");
        }
        return normalized;
    }

    private boolean isApprovedPath(String path) {
        return path == null || path.isEmpty() || path.matches("(?:/[A-Za-z0-9._~-]+)*");
    }

    private boolean isValidPort(int port) {
        return port == -1 || port >= 1 && port <= 65_535;
    }

    private String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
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

    private InfrastructureConnectionParseException parseFailure(String reasonCode) {
        return new InfrastructureConnectionParseException(
                "Elasticsearch连接地址格式不正确", reasonCode);
    }

    private static final class ParsedNodes {
        private final List<String> safeUrls;
        private final String username;
        private final String password;
        private final String apiKey;

        private ParsedNodes(List<String> safeUrls, String username, String password, String apiKey) {
            this.safeUrls = safeUrls;
            this.username = username;
            this.password = password;
            this.apiKey = apiKey;
        }
    }

    private static final class QueryParts {
        private final String username;
        private final String password;
        private final String apiKey;

        private QueryParts(String username, String password, String apiKey) {
            this.username = username;
            this.password = password;
            this.apiKey = apiKey;
        }
    }
}

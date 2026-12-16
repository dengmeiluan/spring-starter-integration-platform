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
import java.util.Map;
import java.util.Set;

public class ServiceIntegrationConnectionParser implements InfrastructureConnectionParser {

    private static final Set<String> PRODUCTS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("CANAL", "KETTLEPACK", "OSS", "DINGTALK")));
    private static final String[] OSS_ACCESSKEY_KEYS = {
            "accesskey", "accessKey", "accessKeyId", "accesskeyid",
            "access-key-id", "oss.accessKeyId",
            "aliyun.access-key", "spring.cloud.alicloud.access-key"};
    private static final String[] OSS_SECRETKEY_KEYS = {
            "serectkey", "secretkey", "secretKey", "accessKeySecret",
            "accesskeysecret", "access-key-secret",
            "oss.accessKeySecret", "aliyun.secret-key", "spring.cloud.alicloud.secret-key"};
    private final InfrastructureSecretClassifier secretClassifier;

    public ServiceIntegrationConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return PRODUCTS;
    }

    @Override
    public ResolvedInfrastructureConnection parse(
            SourceLocator source, Map<String, String> values) {
        switch (source.getProductType()) {
            case "CANAL":
                return parseCanal(source, values);
            case "KETTLEPACK":
                return parseKettlePack(source, values);
            case "OSS":
                return parseOss(source, values);
            case "DINGTALK":
                return parseDingTalk(source, values);
            default:
                throw new BizException("服务集成类型不受支持");
        }
    }

    private ResolvedInfrastructureConnection parseCanal(
            SourceLocator source, Map<String, String> values) {
        String error = "Canal连接字段不完整或格式不正确";
        String host = values.get("host");
        if (!hasText(host)) {
            throw parseFailure(error, "CANAL_ENDPOINT_EMPTY");
        }
        int port;
        try {
            port = requirePort(values.get("port"), error);
        } catch (BizException exception) {
            throw parseFailure(error, "CANAL_PORT_INVALID");
        }
        String endpoint;
        try {
            endpoint = HostPortListParser.normalizeSingle(host, port, error);
        } catch (BizException exception) {
            throw parseFailure(error, "CANAL_ENDPOINT_EMPTY");
        }
        // 20260921 统一凭据抽取：canal.user / canal.passwd 等带前缀形态由后缀段兜底
        String[] credentials = CredentialKeys.findPair(values,
                new String[]{"user"}, new String[]{"passwd"});
        String username = requireText(credentials[0], 256, error);
        String password = credentials[1];
        SecretState state = secretClassifier.classify(password);
        Map<String, String> safeFields = hostPortFields(endpoint, port, username);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("CONNECTION_PROPERTIES",
                    standardProperties(endpoint, username, password));
        }
        return resolved(source, endpoint, username, state, safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseKettlePack(
            SourceLocator source, Map<String, String> values) {
        String error = "KettlePack连接地址缺失或格式不正确";
        String rawUrl = values.get("url");
        if (!hasText(rawUrl)) {
            throw parseFailure(error, "KETTLEPACK_ENDPOINT_EMPTY");
        }
        if (secretClassifier.classify(rawUrl) == SecretState.EXTERNAL_REFERENCE) {
            throw parseFailure(error, "KETTLEPACK_EXTERNAL_REFERENCE");
        }
        SafeHttpEndpoint endpoint;
        try {
            endpoint = safeHttpEndpoint(rawUrl, error);
        } catch (BizException exception) {
            throw parseFailure(error, "KETTLEPACK_ENDPOINT_EMPTY");
        }
        // 20260921 统一凭据抽取：kettlepack.user / app.passwd 等带前缀形态由后缀段兜底
        String[] credentials = CredentialKeys.findPair(values,
                new String[]{"user"}, new String[]{"passwd"});
        String username = requireText(credentials[0], 256, error);
        String password = credentials[1];
        SecretState state = secretClassifier.classify(password);
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("url", endpoint.safeUrl);
        safeFields.put("host", endpoint.host);
        safeFields.put("endpointHost", endpoint.host);
        safeFields.put("port", String.valueOf(endpoint.port));
        safeFields.put("username", username);
        safeFields.put("credentialMode", "STANDARD_URL");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            Map<String, String> properties = new LinkedHashMap<>();
            properties.put("url", endpoint.safeUrl);
            properties.put("user", username);
            properties.put("passwd", password);
            copies.put("CONNECTION_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        return resolved(source, endpoint.safeUrl, username, state,
                safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseOss(
            SourceLocator source, Map<String, String> values) {
        String error = "OSS连接字段不完整或格式不正确";
        String rawEndpoint = first(values,
                "shanghai_url", "endpoint", "url", "oss.endpoint", "aliyun.oss.endpoint",
                "spring.cloud.alicloud.oss.endpoint");
        if (!hasText(rawEndpoint)) {
            throw parseFailure(error, "OSS_ENDPOINT_EMPTY");
        }
        SafeHttpEndpoint endpoint;
        try {
            endpoint = safeOssEndpoint(rawEndpoint, error);
        } catch (BizException exception) {
            throw parseFailure(error, "OSS_ENDPOINT_EMPTY");
        }
        String bucket = SafeMetadataValidator.boundedToken(
                first(values, "bucketname", "bucketName", "bucket", "oss.bucket",
                        "aliyun.oss.bucket", "spring.cloud.alicloud.oss.bucket"), 256, error);
        // 20260921 统一凭据抽取：myapp.oss.access-key 等带业务前缀形态由后缀段兜底
        String accessKey = requireText(CredentialKeys.findValue(values,
                OSS_ACCESSKEY_KEYS, true), 256, error);
        if (!hasText(bucket)) {
            throw parseFailure(error, "OSS_BUCKET_EMPTY");
        }
        String secretKey = CredentialKeys.findValue(values, OSS_SECRETKEY_KEYS, false);
        SecretState state = secretClassifier.classify(secretKey);
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("url", endpoint.safeUrl);
        safeFields.put("bucket", bucket);
        // 2026-11-29：落 host/port（与 KETTLEPACK 同款），让通用端点探针能对这个桶端点
        // 做 TCP 可达验证——此前 OSS 六条连接没有任何验证器，恒显示「不适用」，
        // 用户看到的「可靠性」是空白。云侧 AK/SK 列举桶仍未实现（见审计台账）。
        safeFields.put("endpointHost", endpoint.host);
        safeFields.put("host", endpoint.host);
        safeFields.put("port", String.valueOf(endpoint.port));
        safeFields.put("accessKey", accessKey);
        safeFields.put("credentialMode", "ACCESS_KEY");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("secretKey", secretKey);
            Map<String, String> properties = new LinkedHashMap<>();
            properties.put("endpoint", endpoint.safeUrl);
            properties.put("bucket", bucket);
            properties.put("accessKey", accessKey);
            properties.put("secretKey", secretKey);
            copies.put("CLIENT_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        return resolved(source, endpoint.safeUrl, accessKey, state,
                safeFields, secrets, copies);
    }

    private ResolvedInfrastructureConnection parseDingTalk(
            SourceLocator source, Map<String, String> values) {
        String primary = values.get("access_token");
        String sync = values.get("sync_warn_access_token");
        String update = values.get("update_warn_access_token");
        SecretState state = firstAvailableState(primary, sync, update);
        if (state == SecretState.MISSING) {
            throw parseFailure("钉钉机器人Token缺失", "DINGTALK_TOKEN_EMPTY");
        }
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("integrationType", "DINGTALK_ROBOT");
        safeFields.put("credentialMode", "TOKEN");
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        putAvailableSecret(secrets, "accessToken", primary);
        putAvailableSecret(secrets, "syncWarnAccessToken", sync);
        putAvailableSecret(secrets, "updateWarnAccessToken", update);
        if (!secrets.isEmpty()) {
            Map<String, String> properties = new LinkedHashMap<>();
            putIfPresent(properties, "access_token", primary);
            putIfPresent(properties, "sync_warn_access_token", sync);
            putIfPresent(properties, "update_warn_access_token", update);
            copies.put("CLIENT_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        return resolved(source, null, null, state, safeFields, secrets, copies);
    }

    private Map<String, String> hostPortFields(
            String endpoint, int port, String username) {
        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("host", endpoint);
        safeFields.put("endpointHost", endpointHost(endpoint));
        safeFields.put("port", String.valueOf(port));
        safeFields.put("username", username);
        safeFields.put("credentialMode", "STANDARD_HOST_PORT");
        return safeFields;
    }

    private String endpointHost(String endpoint) {
        if (endpoint.startsWith("[")) {
            return endpoint.substring(1, endpoint.indexOf(']'));
        }
        return endpoint.substring(0, endpoint.lastIndexOf(':'));
    }

    private String standardProperties(String endpoint, String username, String password) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("host", endpoint);
        properties.put("user", username);
        properties.put("passwd", password);
        return JavaPropertiesEncoder.render(properties);
    }

    private SafeHttpEndpoint safeHttpEndpoint(String value, String error) {
        if (!hasText(value)) {
            throw new BizException(error);
        }
        try {
            URI uri = new URI(value.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!("http".equals(scheme) || "https".equals(scheme))
                    || !hasText(uri.getHost())
                    || uri.getRawUserInfo() != null
                    || !validPort(uri.getPort())
                    || !validPath(uri.getRawPath())) {
                throw new BizException(error);
            }
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equals(scheme) ? 443 : 80);
            String safeUrl = new URI(scheme, null, uri.getHost(), uri.getPort(),
                    emptyToNull(uri.getRawPath()), null, null).toString();
            return new SafeHttpEndpoint(safeUrl, uri.getHost().toLowerCase(), port);
        } catch (URISyntaxException exception) {
            throw new BizException(error);
        }
    }

    private SafeHttpEndpoint safeOssEndpoint(String value, String error) {
        if (!hasText(value)) {
            throw new BizException(error);
        }
        String normalized = value.trim();
        if (!normalized.contains("://")) {
            normalized = "https://" + normalized;
        }
        return safeHttpEndpoint(normalized, error);
    }

    private SecretState firstAvailableState(String... values) {
        SecretState fallback = SecretState.MISSING;
        for (String value : values) {
            SecretState state = secretClassifier.classify(value);
            if (state == SecretState.AVAILABLE) {
                return state;
            }
            if (fallback == SecretState.MISSING && state != SecretState.MISSING) {
                fallback = state;
            }
        }
        return fallback;
    }

    private void putAvailableSecret(
            Map<String, String> target, String key, String value) {
        if (secretClassifier.classify(value) == SecretState.AVAILABLE) {
            target.put(key, value);
        }
    }

    private ResolvedInfrastructureConnection resolved(
            SourceLocator source,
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

    private int requirePort(String value, String error) {
        if (!hasText(value) || !value.matches("[0-9]{1,5}")) {
            throw new BizException(error);
        }
        int port = Integer.parseInt(value);
        if (port < 1 || port > 65_535) {
            throw new BizException(error);
        }
        return port;
    }

    private String requireText(String value, int maxLength, String error) {
        String result = SafeMetadataValidator.optionalText(value, maxLength, error);
        if (!hasText(result)) {
            throw new BizException(error);
        }
        return result;
    }

    private boolean validPort(int port) {
        return port == -1 || port >= 1 && port <= 65_535;
    }

    private boolean validPath(String path) {
        return path == null || path.isEmpty() || path.matches("(?:/[A-Za-z0-9._~-]+)*");
    }

    private String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private void putIfPresent(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, value);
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

    private static final class SafeHttpEndpoint {
        private final String safeUrl;
        private final String host;
        private final int port;

        private SafeHttpEndpoint(String safeUrl, String host, int port) {
            this.safeUrl = safeUrl;
            this.host = host;
            this.port = port;
        }
    }
}

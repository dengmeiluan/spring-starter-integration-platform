package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

public class RabbitMqConnectionParser implements InfrastructureConnectionParser {

    private static final int DEFAULT_PORT = 5672;
    private static final String INVALID_CONNECTION_MESSAGE = "RabbitMQ连接字段不完整或格式不正确";

    private final InfrastructureSecretClassifier secretClassifier;

    public RabbitMqConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("RABBITMQ");
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        String endpoint = normalizeEndpoint(first(values,
                "host", "hostname", "address", "spring.rabbitmq.host", "rabbitmq.host",
                "addresses", "spring.rabbitmq.addresses", "rabbitmq.addresses", "rabbitmq.hosts"),
                requestedPort(values));
        // 20260921 统一凭据抽取：rmq.username / mq.password 等带前缀形态由后缀段兜底
        String username = SafeMetadataValidator.optionalText(CredentialKeys.findValue(values,
                new String[]{"username", "user", "spring.rabbitmq.username",
                        "rabbitmq.username"}, true),
                256, INVALID_CONNECTION_MESSAGE);
        String password = CredentialKeys.findValue(values,
                new String[]{"password", "passwd", "spring.rabbitmq.password",
                        "rabbitmq.password"}, false);
        String virtualHost = SafeMetadataValidator.optionalText(first(values,
                "virtual-host", "virtual_host", "virtualhost", "vhost",
                "spring.rabbitmq.virtual-host", "spring.rabbitmq.virtualhost",
                "rabbitmq.virtual-host", "rabbitmq.virtualhost"),
                256, INVALID_CONNECTION_MESSAGE);
        boolean ssl = parseBoolean(first(values,
                "ssl.enabled", "ssl", "spring.rabbitmq.ssl.enabled", "rabbitmq.ssl.enabled"));
        SecretState state = secretClassifier.classify(password);

        Map<String, String> safeFields = new LinkedHashMap<>();
        if (endpoint.indexOf(',') >= 0) {
            safeFields.put("addresses", endpoint);
            safeFields.put("credentialMode", "STANDARD_ADDRESSES");
        } else {
            safeFields.put("host", endpointHost(endpoint));
            safeFields.put("port", String.valueOf(endpointPort(endpoint)));
            safeFields.put("credentialMode", "STANDARD_HOST_PORT");
        }
        putIfPresent(safeFields, "username", username);
        putIfPresent(safeFields, "virtualHost", virtualHost);
        safeFields.put("ssl", String.valueOf(ssl));

        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            Map<String, String> properties = new LinkedHashMap<>();
            if (endpoint.indexOf(',') >= 0) {
                properties.put("addresses", endpoint);
            } else {
                properties.put("host", endpointHost(endpoint));
                properties.put("port", String.valueOf(endpointPort(endpoint)));
            }
            putIfPresent(properties, "username", username);
            properties.put("password", password);
            putIfPresent(properties, "virtual-host", virtualHost);
            properties.put("ssl.enabled", String.valueOf(ssl));
            copies.put("CONNECTION_PROPERTIES", JavaPropertiesEncoder.render(properties));
        }
        return new ResolvedInfrastructureConnection(
                source, displayName(source), endpoint, username, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private String normalizeEndpoint(String value, int defaultPort) {
        if (value == null || value.trim().isEmpty()) {
            throw invalidConnection();
        }
        if (value.indexOf(';') >= 0) {
            throw invalidConnection();
        }
        if (value.indexOf(',') < 0) {
            return HostPortListParser.normalizeSingle(value, defaultPort, INVALID_CONNECTION_MESSAGE);
        }
        String[] addresses = value.split(",", -1);
        if (addresses.length > 128) {
            throw invalidConnection();
        }
        StringJoiner normalized = new StringJoiner(",");
        for (String address : addresses) {
            normalized.add(HostPortListParser.normalizeSingle(
                    address, defaultPort, INVALID_CONNECTION_MESSAGE));
        }
        return normalized.toString();
    }

    private int requestedPort(Map<String, String> values) {
        String value = first(values, "port", "spring.rabbitmq.port", "rabbitmq.port");
        if (!hasText(value)) {
            return DEFAULT_PORT;
        }
        if (!value.matches("[0-9]{1,5}")) {
            throw invalidConnection();
        }
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65_535) {
                throw invalidConnection();
            }
            return port;
        } catch (NumberFormatException exception) {
            throw invalidConnection();
        }
    }

    private boolean parseBoolean(String value) {
        if (!hasText(value)) {
            return false;
        }
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw invalidConnection();
    }

    private String endpointHost(String endpoint) {
        if (endpoint.startsWith("[")) {
            return endpoint.substring(1, endpoint.indexOf(']'));
        }
        return endpoint.substring(0, endpoint.lastIndexOf(':'));
    }

    private int endpointPort(String endpoint) {
        return Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1));
    }

    private String first(Map<String, String> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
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

    private BizException invalidConnection() {
        return new BizException(INVALID_CONNECTION_MESSAGE);
    }
}

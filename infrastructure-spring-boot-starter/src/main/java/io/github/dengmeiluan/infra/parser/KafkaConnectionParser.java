package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class KafkaConnectionParser implements InfrastructureConnectionParser {

    private static final int MAX_JAAS_LENGTH = 16_384;
    private static final int MAX_JAAS_OPTIONS = 128;
    private static final String INVALID_METADATA_MESSAGE = "Kafka连接元数据格式不正确";

    private final InfrastructureSecretClassifier secretClassifier;

    public KafkaConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("KAFKA");
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        String bootstrapServers = HostPortListParser.normalize(
                first(values, "bootstrap.servers", "bootstrapservers", "servers"),
                ',', "Kafka连接地址格式不正确");
        String securityProtocol = SafeMetadataValidator.kafkaProtocol(
                first(values, "security.protocol", "securityprotocol"), INVALID_METADATA_MESSAGE);
        String mechanism = SafeMetadataValidator.boundedToken(
                first(values, "sasl.mechanism", "saslmechanism"), 64, INVALID_METADATA_MESSAGE);
        // 20260921 统一凭据抽取：spring.kafka.properties.sasl.jaas.config 等
        // 带前缀形态由多段后缀兜底；账号/密码键同样补后缀段兜底。
        String jaas = firstNonBlank(first(values, "sasl.jaas.config"),
                CredentialKeys.findEnding(values, "sasl.jaas.config", "jaas.config"));
        JaasCredentials jaasCredentials = parseJaas(jaas);
        String username = SafeMetadataValidator.optionalText(
                firstNonBlank(CredentialKeys.findValue(values,
                        new String[]{"username"}, true), jaasCredentials.username),
                256, INVALID_METADATA_MESSAGE);
        String password = firstNonBlank(
                CredentialKeys.findValue(values, new String[]{"password"}, false),
                jaasCredentials.password);
        // 二百九十七批：PLAINTEXT（非 SASL）免密是合法形态 → NONE；SASL 而缺密码
        // 才是 MISSING（该补 SASL 凭据）。此前一律 MISSING → 健康 BLOCKED 撒谎。
        boolean saslRequired = (securityProtocol != null && securityProtocol.contains("SASL"))
                || (mechanism != null && !mechanism.trim().isEmpty())
                || jaas != null;
        SecretState classified = secretClassifier.classify(password);
        SecretState state = (classified == SecretState.MISSING && !saslRequired)
                ? SecretState.NONE : classified;

        Map<String, String> safeFields = new LinkedHashMap<>();
        putIfPresent(safeFields, "bootstrap.servers", bootstrapServers);
        putIfPresent(safeFields, "security.protocol", securityProtocol);
        putIfPresent(safeFields, "sasl.mechanism", mechanism);
        putIfPresent(safeFields, "username", username);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (state == SecretState.AVAILABLE) {
            secrets.put("password", password);
            copies.put("SASL_PASSWORD", password);
        }
        copies.put("CLIENT_PROPERTIES", clientProperties(
                bootstrapServers, securityProtocol, mechanism, username,
                state == SecretState.AVAILABLE ? password : null));
        return new ResolvedInfrastructureConnection(
                source, displayName(source), bootstrapServers, username, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private JaasCredentials parseJaas(String jaas) {
        if (!hasText(jaas)) {
            return new JaasCredentials(null, null);
        }
        if (jaas.length() > MAX_JAAS_LENGTH) {
            throw invalidJaas();
        }
        List<JaasToken> tokens = tokenize(jaas);
        if (tokens.size() < 3
                || tokens.get(0).type != JaasTokenType.VALUE
                || tokens.get(0).quoted
                || tokens.get(1).type != JaasTokenType.VALUE
                || tokens.get(1).quoted
                || !isControlFlag(tokens.get(1).value)) {
            throw invalidJaas();
        }
        String username = null;
        String password = null;
        int index = 2;
        int optionCount = 0;
        boolean terminated = false;
        while (index < tokens.size()) {
            JaasToken token = tokens.get(index);
            if (token.type == JaasTokenType.SEMICOLON) {
                terminated = true;
                index++;
                break;
            }
            if (token.type != JaasTokenType.VALUE
                    || token.quoted
                    || index + 2 >= tokens.size()
                    || tokens.get(index + 1).type != JaasTokenType.EQUALS
                    || tokens.get(index + 2).type != JaasTokenType.VALUE) {
                throw invalidJaas();
            }
            optionCount++;
            if (optionCount > MAX_JAAS_OPTIONS) {
                throw invalidJaas();
            }
            String key = token.value;
            String value = tokens.get(index + 2).value;
            if ("username".equals(key)) {
                if (username != null || !hasText(value)) {
                    throw invalidJaas();
                }
                username = value;
            } else if ("password".equals(key)) {
                if (password != null || !hasText(value)) {
                    throw invalidJaas();
                }
                password = value;
            }
            index += 3;
        }
        if (!terminated || index != tokens.size()) {
            throw invalidJaas();
        }
        return new JaasCredentials(username, password);
    }

    private List<JaasToken> tokenize(String jaas) {
        List<JaasToken> tokens = new ArrayList<>();
        int index = 0;
        while (index < jaas.length()) {
            char current = jaas.charAt(index);
            if (Character.isWhitespace(current)) {
                index++;
                continue;
            }
            if (Character.isISOControl(current)) {
                throw invalidJaas();
            }
            if (current == '=') {
                tokens.add(new JaasToken(JaasTokenType.EQUALS, null, false));
                index++;
                continue;
            }
            if (current == ';') {
                tokens.add(new JaasToken(JaasTokenType.SEMICOLON, null, false));
                index++;
                continue;
            }
            StringBuilder value = new StringBuilder();
            boolean quoted = false;
            if (current == '\"' || current == '\'') {
                quoted = true;
                char quote = current;
                index++;
                boolean closed = false;
                while (index < jaas.length()) {
                    current = jaas.charAt(index++);
                    if (current == '\\') {
                        if (index >= jaas.length()) {
                            throw invalidJaas();
                        }
                        char escaped = jaas.charAt(index++);
                        if (Character.isISOControl(escaped)) {
                            throw invalidJaas();
                        }
                        value.append(escaped);
                    } else if (current == quote) {
                        closed = true;
                        break;
                    } else if (Character.isISOControl(current)) {
                        throw invalidJaas();
                    } else {
                        value.append(current);
                    }
                }
                if (!closed) {
                    throw invalidJaas();
                }
            } else {
                while (index < jaas.length()) {
                    current = jaas.charAt(index);
                    if (Character.isWhitespace(current) || current == '=' || current == ';') {
                        break;
                    }
                    if (Character.isISOControl(current) || current == '\"' || current == '\'') {
                        throw invalidJaas();
                    }
                    if (current == '\\') {
                        index++;
                        if (index >= jaas.length()) {
                            throw invalidJaas();
                        }
                        value.append(jaas.charAt(index++));
                    } else {
                        value.append(current);
                        index++;
                    }
                }
            }
            if (!quoted && value.length() == 0) {
                throw invalidJaas();
            }
            tokens.add(new JaasToken(JaasTokenType.VALUE, value.toString(), quoted));
        }
        return tokens;
    }

    private boolean isControlFlag(String value) {
        String normalized = value.toLowerCase(Locale.ROOT);
        return "required".equals(normalized)
                || "requisite".equals(normalized)
                || "sufficient".equals(normalized)
                || "optional".equals(normalized);
    }

    private BizException invalidJaas() {
        return new BizException("Kafka JAAS配置格式不正确");
    }

    private String clientProperties(String bootstrapServers,
                                    String securityProtocol,
                                    String mechanism,
                                    String username,
                                    String password) {
        Map<String, String> properties = new LinkedHashMap<>();
        putIfPresent(properties, "bootstrap.servers", bootstrapServers);
        putIfPresent(properties, "security.protocol", securityProtocol);
        putIfPresent(properties, "sasl.mechanism", mechanism);
        putIfPresent(properties, "username", username);
        putIfPresent(properties, "password", password);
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

    private static final class JaasCredentials {
        private final String username;
        private final String password;

        private JaasCredentials(String username, String password) {
            this.username = username;
            this.password = password;
        }
    }

    private enum JaasTokenType {
        VALUE,
        EQUALS,
        SEMICOLON
    }

    private static final class JaasToken {
        private final JaasTokenType type;
        private final String value;
        private final boolean quoted;

        private JaasToken(JaasTokenType type, String value, boolean quoted) {
            this.type = type;
            this.value = value;
            this.quoted = quoted;
        }
    }
}

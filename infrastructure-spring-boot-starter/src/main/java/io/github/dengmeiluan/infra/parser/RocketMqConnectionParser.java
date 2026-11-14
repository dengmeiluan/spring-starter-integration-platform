package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class RocketMqConnectionParser implements InfrastructureConnectionParser {

    private static final String INVALID_METADATA_MESSAGE = "RocketMQ连接元数据格式不正确";

    private final InfrastructureSecretClassifier secretClassifier;

    public RocketMqConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("ROCKETMQ");
    }

    @Override
    public ResolvedInfrastructureConnection parse(SourceLocator source, Map<String, String> values) {
        String rawNameserver = first(values, "namesrvaddr", "nameserver");
        if (!hasText(rawNameserver)) {
            throw parseFailure("RocketMQ连接地址格式不正确",
                    "ROCKETMQ_NAMESERVER_EMPTY");
        }
        String nameserver;
        try {
            nameserver = HostPortListParser.normalize(
                    rawNameserver, ';', "RocketMQ连接地址格式不正确", true);
        } catch (io.github.dengmeiluan.infra.common.BizException exception) {
            throw parseFailure(exception.getMessage(),
                    "ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED");
        }
        String namespace = optionalText(first(values, "namespace"));
        // 20260921 统一凭据抽取：rocketmq.access-key / rocketmq.secret-key 等
        // 带前缀形态由后缀段兜底（账号=标识符进 principalSummary）。
        String accessKey = optionalText(CredentialKeys.findValue(values,
                new String[]{"accesskey"}, true));
        String secretKey = CredentialKeys.findValue(values,
                new String[]{"secretkey"}, false);
        String token = first(values, "token");
        SecretState secretKeyState = secretClassifier.classify(secretKey);
        SecretState tokenState = secretClassifier.classify(token);
        // 二百九十七批：免密合法化——secretKey/token 全缺时本就是合法连接形态
        //（自建免密 RocketMQ），不再判 MISSING（曾致健康 BLOCKED「凭据里缺
        // password 字段」——RocketMQ 本无 password 字段概念，文案撒谎）。
        SecretState state;
        if (secretKeyState == SecretState.AVAILABLE || tokenState == SecretState.AVAILABLE) {
            state = SecretState.AVAILABLE;
        } else if (secretKeyState == SecretState.MISSING && tokenState == SecretState.MISSING) {
            state = SecretState.NONE;
        } else if (secretKeyState != SecretState.MISSING) {
            state = secretKeyState;
        } else {
            state = tokenState;
        }

        Map<String, String> safeFields = new LinkedHashMap<>();
        putIfPresent(safeFields, "namesrvaddr", nameserver);
        putIfPresent(safeFields, "namespace", namespace);
        putIfPresent(safeFields, "accesskey", accessKey);
        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (secretKeyState == SecretState.AVAILABLE) {
            secrets.put("secretKey", secretKey);
            copies.put("SECRET_KEY", secretKey);
        }
        if (tokenState == SecretState.AVAILABLE) {
            secrets.put("token", token);
        }
        copies.put("CLIENT_PROPERTIES", clientProperties(
                nameserver, namespace, accessKey,
                secretKeyState == SecretState.AVAILABLE ? secretKey : null,
                tokenState == SecretState.AVAILABLE ? token : null));
        return new ResolvedInfrastructureConnection(
                source, displayName(source), nameserver, accessKey, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private String clientProperties(String nameserver,
                                    String namespace,
                                    String accessKey,
                                    String secretKey,
                                    String token) {
        Map<String, String> properties = new LinkedHashMap<>();
        putIfPresent(properties, "namesrvAddr", nameserver);
        putIfPresent(properties, "namespace", namespace);
        putIfPresent(properties, "accessKey", accessKey);
        putIfPresent(properties, "secretKey", secretKey);
        putIfPresent(properties, "token", token);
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

    private void putIfPresent(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, value);
        }
    }

    private String optionalText(String value) {
        return hasText(value)
                ? SafeMetadataValidator.optionalText(value, 256, INVALID_METADATA_MESSAGE)
                : null;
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

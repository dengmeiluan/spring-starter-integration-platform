package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.core.InfrastructureSecretClassifier;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class MilvusConnectionParser implements InfrastructureConnectionParser {

    private static final String INVALID = "Milvus连接字段不完整或格式不正确";
    private final InfrastructureSecretClassifier secretClassifier;

    public MilvusConnectionParser(InfrastructureSecretClassifier secretClassifier) {
        this.secretClassifier = secretClassifier;
    }

    @Override
    public Set<String> productTypes() {
        return Collections.singleton("MILVUS");
    }

    @Override
    public ResolvedInfrastructureConnection parse(
            SourceLocator source, Map<String, String> values) {
        if (!hasText(values.get("host"))) {
            throw parseFailure("MILVUS_HOST_EMPTY");
        }
        int proxyPort = requirePort(values.get("proxy_port"));
        String endpoint;
        try {
            endpoint = HostPortListParser.normalizeSingle(
                    values.get("host"), proxyPort, INVALID);
        } catch (io.github.dengmeiluan.infra.common.BizException exception) {
            // 二百九十七批逐一验证发现：host 键存在但值非法时也报 HOST_EMPTY，
            // 维护人按「没配」排查会空手——细分 FORMAT 让诊断指向值格式
            throw parseFailure("MILVUS_HOST_FORMAT_INVALID");
        }
        String readOnlyUser = optionalText(values.get("ro_user"));
        String readWriteUser = optionalText(values.get("rw_user"));
        // 20260921 连接文件校准：ro_passw/rw_passw 变体（真实文件 milvus_general_conn）
        String readOnlyPassword = firstNonBlank(
                values.get("ro_passwd"), values.get("ro_passw"));
        String readWritePassword = firstNonBlank(
                values.get("rw_passwd"), values.get("rw_passw"));
        // 20260921 统一凭据抽取：ro_/rw_ 约定键全缺时，从通用 username/password
        // 形态兜底识别账号。归入读写档=fail-closed——权限闸门按更严口径裁决，
        // 不会因识别形态放宽任何交付动作。
        if (!hasText(readOnlyUser) && !hasText(readWriteUser)) {
            String[] fallback = CredentialKeys.findPair(values,
                    new String[]{"rw_user"}, new String[]{"rw_passwd"});
            if (hasText(fallback[0])) {
                readWriteUser = SafeMetadataValidator.optionalText(fallback[0], 256, INVALID);
                readWritePassword = fallback[1];
            }
        }
        SecretState readOnlyState = secretClassifier.classify(readOnlyPassword);
        SecretState readWriteState = secretClassifier.classify(readWritePassword);
        boolean hasReadOnlyAccount = hasText(readOnlyUser);
        boolean hasReadWriteAccount = hasText(readWriteUser);
        if (!hasReadOnlyAccount && !hasReadWriteAccount) {
            throw parseFailure("MILVUS_ACCOUNT_EMPTY");
        }
        boolean hasReadOnlyIdentity = hasReadOnlyAccount
                && readOnlyState != SecretState.MISSING;
        boolean hasReadWriteIdentity = hasReadWriteAccount
                && readWriteState != SecretState.MISSING;
        if (!hasReadOnlyIdentity && !hasReadWriteIdentity) {
            throw parseFailure("MILVUS_CREDENTIAL_EMPTY");
        }

        Map<String, String> safeFields = new LinkedHashMap<>();
        safeFields.put("host", endpoint);
        safeFields.put("endpointHost", endpointHost(endpoint));
        safeFields.put("port", String.valueOf(proxyPort));
        safeFields.put("proxyPort", String.valueOf(proxyPort));
        putOptionalPort(safeFields, "attuPort", values.get("attu_port"));
        putOptionalToken(safeFields, "collectionName", values.get("collection_name"));
        putOptionalToken(safeFields, "partitionName", values.get("partition_name"));
        putIfPresent(safeFields, "roUser", readOnlyUser);
        putIfPresent(safeFields, "rwUser", readWriteUser);
        safeFields.put("credentialMode",
                hasReadOnlyIdentity ? "READ_ONLY_PREFIX" : "READ_WRITE_PREFIX");

        Map<String, String> secrets = new LinkedHashMap<>();
        Map<String, String> copies = new LinkedHashMap<>();
        if (readOnlyState == SecretState.AVAILABLE && hasText(readOnlyUser)) {
            secrets.put("ro_passwd", readOnlyPassword);
            copies.put("READ_ONLY_PROPERTIES", credentialProperties(
                    endpoint, readOnlyUser, readOnlyPassword, "ro"));
        }
        if (readWriteState == SecretState.AVAILABLE && hasText(readWriteUser)) {
            secrets.put("rw_passwd", readWritePassword);
            copies.put("READ_WRITE_PROPERTIES", credentialProperties(
                    endpoint, readWriteUser, readWritePassword, "rw"));
        }
        SecretState state = hasReadOnlyIdentity ? readOnlyState : readWriteState;
        String principal = hasReadOnlyIdentity ? readOnlyUser : readWriteUser;
        return new ResolvedInfrastructureConnection(
                source, displayName(source), endpoint, principal, state, "SUCCESS", null,
                safeFields, secrets, copies);
    }

    private String credentialProperties(
            String endpoint, String username, String password, String prefix) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("host", endpoint);
        properties.put(prefix + "_user", username);
        properties.put(prefix + "_passwd", password);
        return JavaPropertiesEncoder.render(properties);
    }

    private int requirePort(String value) {
        if (!hasText(value) || !value.matches("[0-9]{1,5}")) {
            throw parseFailure("MILVUS_PROXY_PORT_INVALID");
        }
        int port = Integer.parseInt(value);
        if (port < 1 || port > 65_535) {
            throw parseFailure("MILVUS_PROXY_PORT_INVALID");
        }
        return port;
    }

    private void putOptionalPort(Map<String, String> target, String key, String value) {
        if (hasText(value)) {
            target.put(key, String.valueOf(requirePort(value)));
        }
    }

    private void putOptionalToken(Map<String, String> target, String key, String value) {
        if (!hasText(value)) {
            return;
        }
        String safeValue = SafeMetadataValidator.boundedToken(value, 256, INVALID);
        putIfPresent(target, key, safeValue);
    }

    private String optionalText(String value) {
        return hasText(value)
                ? SafeMetadataValidator.optionalText(value, 256, INVALID) : null;
    }

    private String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (hasText(candidate)) {
                return candidate;
            }
        }
        return null;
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

    private InfrastructureConnectionParseException parseFailure(String reasonCode) {
        return new InfrastructureConnectionParseException(INVALID, reasonCode);
    }
}

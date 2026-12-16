package io.github.dengmeiluan.infra.parser;

import io.github.dengmeiluan.infra.common.BizException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class InfrastructureConnectionParseException extends BizException {

    private static final int MAX_FIELD_NAMES = 64;
    private static final int MAX_FIELD_NAME_LENGTH = 128;
    private static final Set<String> ALLOWED_REASON_CODES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "ENDPOINT_FIELD_MISSING",
                    "ENDPOINT_VALUE_MISSING",
                    "ENDPOINT_FORMAT_UNSUPPORTED",
                    "PORT_VALUE_INVALID",
                    "PRINCIPAL_VALUE_MISSING",
                    "CREDENTIAL_VALUE_MISSING",
                    "CONFIG_VALUE_INVALID",
                    "ENVIRONMENT_NOT_CONFIGURED",
                    "SOURCE_RETIRED_OR_UNAVAILABLE",
                    "REQUIRED_FIELDS_MISSING",
                    "ROCKETMQ_NAMESERVER_EMPTY",
                    "ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED",
                    "MILVUS_HOST_EMPTY",
                    "MILVUS_PROXY_PORT_INVALID",
                    "MILVUS_ACCOUNT_EMPTY",
                    "MILVUS_CREDENTIAL_EMPTY",
                    "DINGTALK_TOKEN_EMPTY",
                    "CANAL_ENDPOINT_EMPTY",
                    "CANAL_PORT_INVALID",
                    "KETTLEPACK_ENDPOINT_EMPTY",
                    "KETTLEPACK_EXTERNAL_REFERENCE",
                    "ORACLE_ENDPOINT_EMPTY",
                    "ORACLE_SERVICE_NAME_EMPTY",
                    "SQLSERVER_ENDPOINT_EMPTY",
                    "SQLSERVER_DATABASE_EMPTY",
                    "ELASTICSEARCH_ENDPOINT_EMPTY",
                    "ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED",
                    "OSS_ENDPOINT_EMPTY",
                    "OSS_BUCKET_EMPTY")));

    private final String reasonCode;
    private final String parserType;
    private final List<String> observedFieldNames;

    public InfrastructureConnectionParseException(
            String message, String parserType, Iterable<String> observedFieldNames) {
        this(message, "CONFIG_VALUE_INVALID", parserType, observedFieldNames);
    }

    public InfrastructureConnectionParseException(String message, String reasonCode) {
        this(message, reasonCode, null, Collections.emptyList());
    }

    public InfrastructureConnectionParseException(
            String message,
            String reasonCode,
            String parserType,
            Iterable<String> observedFieldNames) {
        super(message);
        this.reasonCode = ALLOWED_REASON_CODES.contains(reasonCode)
                ? reasonCode : "CONFIG_VALUE_INVALID";
        this.parserType = parserType;
        Set<String> uniqueNames = new LinkedHashSet<>();
        if (observedFieldNames != null) {
            for (String name : observedFieldNames) {
                if (isSafeFieldName(name)) {
                    uniqueNames.add(name);
                    if (uniqueNames.size() == MAX_FIELD_NAMES) {
                        break;
                    }
                }
            }
        }
        List<String> names = new ArrayList<>(uniqueNames);
        Collections.sort(names);
        this.observedFieldNames = Collections.unmodifiableList(names);
    }

    public String getReasonCode() {
        return reasonCode;
    }

    /**
     * 解析失败码白名单的只读视图。白名单外的码在构造时被兜底成 CONFIG_VALUE_INVALID，
     * 因此这就是用户可见解析失败码的全集；供文案覆盖度守卫测试遍历，避免硬编码抄写失真。
     */
    public static Set<String> allowedReasonCodes() {
        return ALLOWED_REASON_CODES;
    }

    public String getParserType() {
        return parserType;
    }

    public List<String> getObservedFieldNames() {
        return observedFieldNames;
    }

    private boolean isSafeFieldName(String name) {
        return name != null
                && name.length() >= 1
                && name.length() <= MAX_FIELD_NAME_LENGTH
                && name.matches("[A-Za-z0-9._-]+");
    }

    @Override
    public String toString() {
        return "InfrastructureConnectionParseException(message=" + getMessage()
                + ", reasonCode=" + reasonCode
                + ", parserType=" + parserType
                + ", observedFieldNames=" + observedFieldNames + ")";
    }
}

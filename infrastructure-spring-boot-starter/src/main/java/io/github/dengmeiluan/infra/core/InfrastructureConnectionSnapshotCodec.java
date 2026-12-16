package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionOptionsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Requirements: EXEC-06, SAFE-10, SAFE-11, SAFE-13, SAFE-15, SNAP-09, DB-03.
 *
 * Sole serialization boundary between masked connection facts and the durable
 * snapshot tables. Encoding fails closed on any secret-bearing value (URI
 * user-info, credential assignments, PEM markers), raw multi-line
 * configuration bodies, detail keys outside the masked contract, and
 * oversized payloads. Rejection messages carry only field labels and reason
 * codes, never the rejected raw value.
 */
@Component
public class InfrastructureConnectionSnapshotCodec {

    private static final String SERIALIZATION_FAILED = "Infrastructure snapshot serialization failed";

    private static final int MAX_RECORD_JSON_CHARS = 64 * 1024;
    private static final int MAX_OPTIONS_JSON_CHARS = 64 * 1024;
    private static final int MAX_WARNINGS_JSON_CHARS = 256 * 1024;

    private static final Pattern URI_USER_INFO = Pattern.compile("://[^/\\s]*@");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)(?:pass(?:word|wd)?|pwd|secret(?:[_-]?key)?|token|"
                    + "access[_-]?key|api[_-]?key|private[_-]?key|credentials?|"
                    + "\\bak|\\bsk)\\s*[:=]");
    private static final Pattern PROPERTY_ASSIGNMENT_LINE = Pattern.compile(
            "^\\s*[A-Za-z0-9_.\\-\\[\\]]+\\s*[:=]");

    /** Masked detail keys produced by the connection parsers (safeFields contract). */
    private static final Set<String> SAFE_DETAIL_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "accessKey", "accesskey", "addresses", "attuPort", "bootstrap.servers",
            "bucket", "collectionName", "credentialMode", "database", "endpointHost",
            "host", "integrationType", "namespace", "namesrvaddr", "partitionName",
            "port", "proxyPort", "roHost", "roUser", "rwUser", "sasl.mechanism",
            "scheme", "security.protocol", "serviceName", "ssl", "uris", "url",
            "username", "virtualHost")));

    private final ObjectMapper objectMapper;

    public InfrastructureConnectionSnapshotCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String encodeRecord(InfrastructureConnectionVO record) {
        if (record == null) {
            throw new IllegalArgumentException("Infrastructure snapshot payload rejected: RECORD_REQUIRED");
        }
        validateRecord(record);
        String json = write(toPayload(record));
        checkSize(json, MAX_RECORD_JSON_CHARS, "record");
        return json;
    }

    public InfrastructureConnectionVO decodeRecord(String json) {
        try {
            RecordPayload p = objectMapper.readValue(json, RecordPayload.class);
            return InfrastructureConnectionVO.builder()
                    .connectionId(p.connectionId)
                    .regionId(p.regionId)
                    .instanceId(p.instanceId)
                    .instanceName(p.instanceName)
                    .namespace(p.namespace)
                    .group(p.group)
                    .dataId(p.dataId)
                    .configFormat(p.configFormat)
                    .category(p.category)
                    .productType(p.productType)
                    .displayName(p.displayName)
                    .endpointSummary(p.endpointSummary)
                    .principalSummary(p.principalSummary)
                    .secretState(p.secretState == null ? null : SecretState.valueOf(p.secretState))
                    .parseStatus(p.parseStatus)
                    .warning(p.warning)
                    .parserType(p.parserType)
                    .observedFieldNames(p.observedFieldNames)
                    .detailFields(p.detailFields)
                    .allowedRevealFields(p.allowedRevealFields)
                    .allowedCopyFormats(p.allowedCopyFormats)
                    .environment(p.environment)
                    .providerType(p.providerType)
                    .nacosServerAddress(p.nacosServerAddress)
                    .namespaceId(p.namespaceId)
                    .namespaceName(p.namespaceName)
                    .architectureType(p.architectureType)
                    .accessMode(p.accessMode)
                    .connectivityStatus(p.connectivityStatus)
                    .permissionProofStatus(p.permissionProofStatus)
                    // SAFE-07: the platform action profile is a constant, so stored rows
                    // never get to widen it; re-assert it instead of trusting the payload.
                    .platformActionProfile(
                            InfrastructureConnectionCapabilities.PLATFORM_ACTION_PROFILE_OBSERVE_ONLY)
                    .credentialHandoffProfile(p.credentialHandoffProfile)
                    .reasonCode(p.reasonCode)
                    .lastVerifiedAt(parseInstant(p.lastVerifiedAt))
                    .latencyMs(p.latencyMs)
                    .verificationOrigin(p.verificationOrigin)
                    .verificationReusableUntil(parseInstant(p.verificationReusableUntil))
                    .snapshotVersion(p.snapshotVersion)
                    .sourceUpdatedAt(parseInstant(p.sourceUpdatedAt))
                    .stale(Boolean.TRUE.equals(p.stale))
                    .allowedExportFormats(p.allowedExportFormats)
                    .allowedActions(p.allowedActions)
                    .build();
        } catch (Exception ex) {
            throw new IllegalStateException(SERIALIZATION_FAILED);
        }
    }

    /**
     * 把 record_json 反序列化为通用 Map（连接检索投影用：search_text 坐标拼接与
     * credential_status/architecture 状态列提升直接按 payload 键取值）。
     * 键名即 RecordPayload 字段名（camelCase）；失败语义与 decodeRecord 一致。
     */
    public Map<String, Object> decodeRecordAsMap(String json) {
        try {
            return objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
        } catch (Exception ex) {
            throw new IllegalStateException(SERIALIZATION_FAILED);
        }
    }

    public String encodeOptions(InfrastructureConnectionOptionsVO options) {
        if (options == null) {
            throw new IllegalArgumentException("Infrastructure snapshot payload rejected: OPTIONS_REQUIRED");
        }
        OptionsPayload p = new OptionsPayload();
        p.regions = options.getRegions();
        p.instances = options.getInstances();
        p.namespaces = options.getNamespaces();
        p.groups = options.getGroups();
        p.categories = options.getCategories();
        p.productTypes = options.getProductTypes();
        p.environments = options.getEnvironments();
        p.providerTypes = options.getProviderTypes();
        p.architectureTypes = options.getArchitectureTypes();
        p.accessModes = options.getAccessModes();
        p.parseStatuses = options.getParseStatuses();
        p.connectivityStatuses = options.getConnectivityStatuses();
        p.exportFormats = options.getExportFormats();
        validateSingleLineEntries("options.regions", p.regions);
        validateSingleLineEntries("options.instances", p.instances);
        validateSingleLineEntries("options.namespaces", p.namespaces);
        validateSingleLineEntries("options.groups", p.groups);
        validateSingleLineEntries("options.categories", p.categories);
        validateSingleLineEntries("options.productTypes", p.productTypes);
        validateSingleLineEntries("options.environments", p.environments);
        validateSingleLineEntries("options.providerTypes", p.providerTypes);
        validateSingleLineEntries("options.architectureTypes", p.architectureTypes);
        validateSingleLineEntries("options.accessModes", p.accessModes);
        validateSingleLineEntries("options.parseStatuses", p.parseStatuses);
        validateSingleLineEntries("options.connectivityStatuses", p.connectivityStatuses);
        validateSingleLineEntries("options.exportFormats", p.exportFormats);
        String json = write(p);
        checkSize(json, MAX_OPTIONS_JSON_CHARS, "options");
        return json;
    }

    public InfrastructureConnectionOptionsVO decodeOptions(String json) {
        try {
            OptionsPayload p = objectMapper.readValue(json, OptionsPayload.class);
            return new InfrastructureConnectionOptionsVO(
                    p.regions, p.instances, p.namespaces, p.groups,
                    p.categories, p.productTypes, p.environments, p.providerTypes,
                    p.architectureTypes, p.accessModes, p.parseStatuses,
                    p.connectivityStatuses, p.exportFormats);
        } catch (Exception ex) {
            throw new IllegalStateException(SERIALIZATION_FAILED);
        }
    }

    public String encodeWarnings(List<String> warnings) {
        List<String> safe = warnings == null ? Collections.<String>emptyList() : warnings;
        for (String warning : safe) {
            validateMultilineAllowed("warnings", warning);
        }
        String json = write(safe);
        checkSize(json, MAX_WARNINGS_JSON_CHARS, "warnings");
        return json;
    }

    public List<String> decodeWarnings(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException(SERIALIZATION_FAILED);
        }
    }

    private void validateRecord(InfrastructureConnectionVO record) {
        validateSingleLine("connectionId", record.getConnectionId());
        validateSingleLine("regionId", record.getRegionId());
        validateSingleLine("instanceId", record.getInstanceId());
        validateSingleLine("instanceName", record.getInstanceName());
        validateSingleLine("namespace", record.getNamespace());
        validateSingleLine("group", record.getGroup());
        validateSingleLine("dataId", record.getDataId());
        validateSingleLine("configFormat", record.getConfigFormat());
        validateSingleLine("category", record.getCategory());
        validateSingleLine("productType", record.getProductType());
        validateSingleLine("displayName", record.getDisplayName());
        validateSingleLine("endpointSummary", record.getEndpointSummary());
        validateSingleLine("principalSummary", record.getPrincipalSummary());
        validateSingleLine("parseStatus", record.getParseStatus());
        validateMultilineAllowed("warning", record.getWarning());
        validateSingleLine("parserType", record.getParserType());
        validateSingleLineEntries("observedFieldNames", record.getObservedFieldNames());
        validateDetailFields(record.getDetailFields());
        validateSingleLineEntries("allowedRevealFields", record.getAllowedRevealFields());
        validateSingleLineEntries("allowedCopyFormats", record.getAllowedCopyFormats());
        validateSingleLine("environment", record.getEnvironment());
        validateSingleLine("providerType", record.getProviderType());
        validateSingleLine("nacosServerAddress", record.getNacosServerAddress());
        validateSingleLine("namespaceId", record.getNamespaceId());
        validateSingleLine("namespaceName", record.getNamespaceName());
        validateSingleLine("architectureType", record.getArchitectureType());
        validateSingleLine("accessMode", record.getAccessMode());
        validateSingleLine("connectivityStatus", record.getConnectivityStatus());
        validateSingleLine("permissionProofStatus", record.getPermissionProofStatus());
        validateSingleLine("platformActionProfile", record.getPlatformActionProfile());
        validateSingleLine("credentialHandoffProfile", record.getCredentialHandoffProfile());
        validateSingleLine("reasonCode", record.getReasonCode());
        validateSingleLine("verificationOrigin", record.getVerificationOrigin());
        validateSingleLine("snapshotVersion", record.getSnapshotVersion());
        validateSingleLineEntries("allowedExportFormats", record.getAllowedExportFormats());
        validateSingleLineEntries("allowedActions", record.getAllowedActions());
    }

    private void validateDetailFields(Map<String, String> details) {
        if (details == null) {
            return;
        }
        for (Map.Entry<String, String> entry : details.entrySet()) {
            String value = entry.getValue();
            boolean hasValue = value != null && !value.isEmpty();
            if (hasValue && !SAFE_DETAIL_KEYS.contains(entry.getKey())) {
                reject("detailFields." + safeKeyLabel(entry.getKey()), "DETAIL_KEY_NOT_ALLOWED");
            }
            validateSingleLine("detailFields", value);
        }
    }

    /**
     * SAFE-11: detail keys are parser contract labels, never configuration
     * values, so a sanitized and truncated key name may appear in the fixed
     * rejection message to keep contract drift diagnosable.
     */
    private static String safeKeyLabel(String key) {
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < key.length() && label.length() < 40; i++) {
            char c = key.charAt(i);
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            label.append(safe ? c : '_');
        }
        return label.toString();
    }

    private void validateSingleLineEntries(String field, List<String> values) {
        if (values == null) {
            return;
        }
        for (String value : values) {
            validateSingleLine(field, value);
        }
    }

    private void validateSingleLine(String field, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            reject(field, "RAW_MULTILINE_BODY");
        }
        validateCommon(field, value);
    }

    private void validateMultilineAllowed(String field, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        validateCommon(field, value);
        if (value.indexOf('\n') >= 0 && countAssignmentLines(value) >= 2) {
            reject(field, "RAW_CONFIGURATION_BODY");
        }
    }

    private void validateCommon(String field, String value) {
        if (value.contains("-----BEGIN")) {
            reject(field, "PEM_CONTENT");
        }
        if (URI_USER_INFO.matcher(value).find()) {
            reject(field, "URI_USER_INFO");
        }
        if (SECRET_ASSIGNMENT.matcher(value).find()) {
            reject(field, "SECRET_ASSIGNMENT");
        }
    }

    private int countAssignmentLines(String value) {
        int count = 0;
        for (String line : value.split("\\r?\\n")) {
            if (PROPERTY_ASSIGNMENT_LINE.matcher(line).find()) {
                count++;
            }
        }
        return count;
    }

    private void checkSize(String json, int maxChars, String label) {
        if (json.length() > maxChars) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot payload rejected: PAYLOAD_TOO_LARGE (" + label + ")");
        }
    }

    private void reject(String field, String reasonCode) {
        throw new IllegalArgumentException(
                "Infrastructure snapshot payload rejected: " + reasonCode + " (" + field + ")");
    }

    private String write(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException(SERIALIZATION_FAILED);
        }
    }

    private RecordPayload toPayload(InfrastructureConnectionVO record) {
        RecordPayload p = new RecordPayload();
        p.connectionId = record.getConnectionId();
        p.regionId = record.getRegionId();
        p.instanceId = record.getInstanceId();
        p.instanceName = record.getInstanceName();
        p.namespace = record.getNamespace();
        p.group = record.getGroup();
        p.dataId = record.getDataId();
        p.configFormat = record.getConfigFormat();
        p.category = record.getCategory();
        p.productType = record.getProductType();
        p.displayName = record.getDisplayName();
        p.endpointSummary = record.getEndpointSummary();
        p.principalSummary = record.getPrincipalSummary();
        p.secretState = record.getSecretState() == null ? null : record.getSecretState().name();
        p.parseStatus = record.getParseStatus();
        p.warning = record.getWarning();
        p.parserType = record.getParserType();
        p.observedFieldNames = record.getObservedFieldNames();
        p.detailFields = record.getDetailFields() == null
                ? null : new LinkedHashMap<>(record.getDetailFields());
        p.allowedRevealFields = record.getAllowedRevealFields();
        p.allowedCopyFormats = record.getAllowedCopyFormats();
        p.environment = record.getEnvironment();
        p.providerType = record.getProviderType();
        p.nacosServerAddress = record.getNacosServerAddress();
        p.namespaceId = record.getNamespaceId();
        p.namespaceName = record.getNamespaceName();
        p.architectureType = record.getArchitectureType();
        p.accessMode = record.getAccessMode();
        p.connectivityStatus = record.getConnectivityStatus();
        p.permissionProofStatus = record.getPermissionProofStatus();
        p.platformActionProfile = record.getPlatformActionProfile();
        p.credentialHandoffProfile = record.getCredentialHandoffProfile();
        p.reasonCode = record.getReasonCode();
        p.lastVerifiedAt = formatInstant(record.getLastVerifiedAt());
        p.latencyMs = record.getLatencyMs();
        p.verificationOrigin = record.getVerificationOrigin();
        p.verificationReusableUntil = formatInstant(record.getVerificationReusableUntil());
        p.snapshotVersion = record.getSnapshotVersion();
        p.sourceUpdatedAt = formatInstant(record.getSourceUpdatedAt());
        p.stale = record.isStale();
        p.allowedExportFormats = record.getAllowedExportFormats();
        p.allowedActions = record.getAllowedActions();
        return p;
    }

    private static String formatInstant(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    private static Instant parseInstant(String value) {
        return value == null ? null : Instant.parse(value);
    }

    /** Jackson payload mirroring the masked record contract; Instants as ISO-8601 strings. */
    public static class RecordPayload {
        public String connectionId;
        public String regionId;
        public String instanceId;
        public String instanceName;
        public String namespace;
        public String group;
        public String dataId;
        public String configFormat;
        public String category;
        public String productType;
        public String displayName;
        public String endpointSummary;
        public String principalSummary;
        public String secretState;
        public String parseStatus;
        public String warning;
        public String parserType;
        public List<String> observedFieldNames;
        public Map<String, String> detailFields;
        public List<String> allowedRevealFields;
        public List<String> allowedCopyFormats;
        public String environment;
        public String providerType;
        public String nacosServerAddress;
        public String namespaceId;
        public String namespaceName;
        public String architectureType;
        public String accessMode;
        public String connectivityStatus;
        public String permissionProofStatus;
        public String platformActionProfile;
        public String credentialHandoffProfile;
        public String reasonCode;
        public String lastVerifiedAt;
        public Long latencyMs;
        public String verificationOrigin;
        public String verificationReusableUntil;
        public String snapshotVersion;
        public String sourceUpdatedAt;
        public Boolean stale;
        public List<String> allowedExportFormats;
        public List<String> allowedActions;
    }

    /** Jackson payload for the filter option dimensions. */
    public static class OptionsPayload {
        public List<String> regions;
        public List<String> instances;
        public List<String> namespaces;
        public List<String> groups;
        public List<String> categories;
        public List<String> productTypes;
        public List<String> environments;
        public List<String> providerTypes;
        public List<String> architectureTypes;
        public List<String> accessModes;
        public List<String> parseStatuses;
        public List<String> connectivityStatuses;
        public List<String> exportFormats;
    }
}

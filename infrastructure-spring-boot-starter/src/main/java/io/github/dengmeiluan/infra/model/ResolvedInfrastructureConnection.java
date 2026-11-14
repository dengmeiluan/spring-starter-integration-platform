package io.github.dengmeiluan.infra.model;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureSecretCapabilities;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import javax.crypto.Mac;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.Instant;

public final class ResolvedInfrastructureConnection implements AutoCloseable {

    private final SourceLocator source;
    private final String displayName;
    private final String endpointSummary;
    private final String principalSummary;
    private final SecretState state;
    private final String parseStatus;
    private final String warning;
    private final Map<String, String> safeFields;
    private final transient Map<String, String> secretFields;
    private final transient Map<String, String> copyPayloads;

    public ResolvedInfrastructureConnection(SourceLocator source,
                                            String displayName,
                                            String endpointSummary,
                                            String principalSummary,
                                            SecretState state,
                                            String parseStatus,
                                            String warning,
                                            Map<String, String> safeFields,
                                            Map<String, String> secretFields,
                                            Map<String, String> copyPayloads) {
        this.source = source;
        this.displayName = displayName;
        this.endpointSummary = endpointSummary;
        this.principalSummary = principalSummary;
        this.state = state;
        this.parseStatus = parseStatus;
        this.warning = warning;
        this.safeFields = Collections.unmodifiableMap(new LinkedHashMap<>(safeFields));
        this.secretFields = new LinkedHashMap<>(secretFields);
        this.copyPayloads = new LinkedHashMap<>(copyPayloads);
    }

    public SourceLocator getSource() {
        return source;
    }

    public String getProductType() {
        return source.getProductType();
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getEndpointSummary() {
        return endpointSummary;
    }

    public String getPrincipalSummary() {
        return principalSummary;
    }

    public SecretState getState() {
        return state;
    }

    public String getParseStatus() {
        return parseStatus;
    }

    public String getWarning() {
        return warning;
    }

    public Map<String, String> getSafeFields() {
        return safeFields;
    }

    public boolean supportsReveal(String field) {
        return field != null && secretFields.containsKey(field);
    }

    public boolean supportsCopy(String format) {
        return format != null && copyPayloads.containsKey(format);
    }

    public void contributeVerificationFingerprint(Mac mac) {
        if (mac == null) {
            throw new IllegalArgumentException("Verification MAC is required");
        }
        update(mac, source.getConnectionSourceKey());
        update(mac, source.getProductType());
        update(mac, endpointSummary);
        update(mac, principalSummary);
        update(mac, state == null ? null : state.name());
        update(mac, parseStatus);
        updateSortedMap(mac, safeFields);
        updateSortedMap(mac, secretFields);
    }

    public String reveal(String field) {
        String value = secretFields.get(field);
        if (value == null) {
            throw new BizException("秘密字段不可用");
        }
        return value;
    }

    public String copy(String format) {
        String value = copyPayloads.get(format);
        if (value == null) {
            throw new BizException("复制格式不受支持");
        }
        return value;
    }

    public InfrastructureConnectionVO toMaskedView() {
        return toMaskedView(InfrastructureSecretCapabilities.empty());
    }

    public InfrastructureConnectionVO toMaskedView(InfrastructureSecretCapabilities capabilities) {
        InfrastructureSecretCapabilities effective = capabilities == null
                ? InfrastructureSecretCapabilities.empty() : capabilities;
        return InfrastructureConnectionVO.builder()
                .connectionId(source.getConnectionId())
                .regionId(source.getRegionId())
                .instanceId(source.getInstanceId())
                .instanceName(source.getInstanceName())
                .namespace(source.getNamespace())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .configFormat(source.getConfigFormat())
                .category(source.getCategory())
                .productType(source.getProductType())
                .displayName(displayName)
                .endpointSummary(endpointSummary)
                .principalSummary(principalSummary)
                .secretState(state)
                .parseStatus(parseStatus)
                .warning(warning)
                .detailFields(Collections.unmodifiableMap(new LinkedHashMap<>(safeFields)))
                .allowedRevealFields(effective.getAllowedRevealFields())
                .allowedCopyFormats(effective.getAllowedCopyFormats())
                .verificationOrigin("NONE")
                .build();
    }

    private void updateSortedMap(Mac mac, Map<String, String> values) {
        List<String> keys = new ArrayList<>(values == null
                ? Collections.<String>emptySet() : values.keySet());
        Collections.sort(keys);
        update(mac, String.valueOf(keys.size()));
        for (String key : keys) {
            update(mac, key);
            update(mac, values.get(key));
        }
    }

    private void update(Mac mac, String value) {
        if (value == null) {
            mac.update((byte) 0);
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        mac.update((byte) 1);
        mac.update((byte) (bytes.length >>> 24));
        mac.update((byte) (bytes.length >>> 16));
        mac.update((byte) (bytes.length >>> 8));
        mac.update((byte) bytes.length);
        mac.update(bytes);
    }

    public InfrastructureConnectionVO toMaskedView(
            InfrastructureSecretCapabilities secretCapabilities,
            io.github.dengmeiluan.infra.core.InfrastructureSourceMetadata sourceMetadata,
            io.github.dengmeiluan.infra.core.InfrastructureConnectionCapabilities capabilities,
            String snapshotVersion,
            Instant sourceUpdatedAt) {
        InfrastructureSecretCapabilities effectiveSecrets = secretCapabilities == null
                ? InfrastructureSecretCapabilities.empty() : secretCapabilities;
        boolean hideReusableArtifacts = isProductionRestricted(sourceMetadata, capabilities);
        boolean revealAllowed = capabilities.getAllowedActions().contains("REVEAL_SECRET");
        boolean copyAllowed = capabilities.getAllowedActions().contains("COPY_CONNECTION");
        List<String> maskedActions = productionRestrictedActions(capabilities, hideReusableArtifacts);
        return InfrastructureConnectionVO.builder()
                .connectionId(source.getConnectionId())
                .regionId(source.getRegionId())
                .instanceId(source.getInstanceId())
                .instanceName(sourceMetadata.getInstanceName())
                .namespace(source.getNamespace())
                .group(source.getGroup())
                .dataId(source.getDataId())
                .configFormat(source.getConfigFormat())
                .category(source.getCategory())
                .productType(source.getProductType())
                .displayName(displayName)
                // 20260920 用户裁决：连接 URL 属可交付面——端点与 Nacos 地址不再随
                // 生产受限剥离（端点在解析期已经 sanitizeUrl 去凭据，地址本身非秘钥）。
                // 20260921 运维实报再放开账号摘要：账号是标识符不是可复用秘钥，
                // 只读账号审计必须看见它（此前 prd 连接恒显示「未提供账号」）；
                // detailFields/秘钥 reveal/copy/导出凭据文件的红线不变，
                // 密码仍只在权限门内交付。
                .endpointSummary(endpointSummary)
                .principalSummary(principalSummary)
                .secretState(state)
                .parseStatus(parseStatus)
                .warning(warning)
                .detailFields(hideReusableArtifacts ? Collections.emptyMap() : safeFields)
                .allowedRevealFields(!hideReusableArtifacts && revealAllowed
                        ? effectiveSecrets.getAllowedRevealFields() : Collections.emptyList())
                .allowedCopyFormats(!hideReusableArtifacts && copyAllowed
                        ? effectiveSecrets.getAllowedCopyFormats() : Collections.emptyList())
                .environment(sourceMetadata.getEnvironment())
                .providerType(sourceMetadata.getProviderType())
                .nacosServerAddress(sourceMetadata.getNacosServerAddress())
                .namespaceId(sourceMetadata.getNamespaceId())
                .namespaceName(sourceMetadata.getNamespaceName())
                .architectureType(capabilities.getArchitectureType())
                .accessMode(capabilities.getAccessMode())
                .connectivityStatus(capabilities.getConnectivityStatus())
                .permissionProofStatus(capabilities.getPermissionProofStatus())
                .platformActionProfile(capabilities.getPlatformActionProfile())
                .credentialHandoffProfile(capabilities.getCredentialHandoffProfile())
                .reasonCode(capabilities.getReasonCode())
                .verificationOrigin("NONE")
                .snapshotVersion(snapshotVersion)
                .sourceUpdatedAt(sourceUpdatedAt)
                .stale(false)
                .allowedExportFormats(hideReusableArtifacts
                        ? Collections.singletonList("SAFE_METADATA_JSON")
                        : capabilities.getAllowedExportFormats())
                .allowedActions(hideReusableArtifacts
                        ? maskedActions : capabilities.getAllowedActions())
                .build();
    }

    private List<String> productionRestrictedActions(
            io.github.dengmeiluan.infra.core.InfrastructureConnectionCapabilities capabilities,
            boolean hideReusableArtifacts) {
        if (!hideReusableArtifacts) {
            return capabilities.getAllowedActions();
        }
        List<String> actions = new ArrayList<>();
        actions.add("EXPORT_SAFE_METADATA");
        if (capabilities.getAllowedActions().contains("VERIFY_CONNECTION")) {
            actions.add("VERIFY_CONNECTION");
        }
        // 坐标只是地址+定位信息（无凭据），与连接 URL 同属可交付面
        if (capabilities.getAllowedActions().contains("COPY_NACOS_COORDINATES")) {
            actions.add("COPY_NACOS_COORDINATES");
        }
        return Collections.unmodifiableList(actions);
    }

    private boolean isProductionRestricted(
            io.github.dengmeiluan.infra.core.InfrastructureSourceMetadata sourceMetadata,
            io.github.dengmeiluan.infra.core.InfrastructureConnectionCapabilities capabilities) {
        if (sourceMetadata == null || capabilities == null
                || !"RESTRICTED".equals(capabilities.getAccessMode())) {
            return false;
        }
        String environment = sourceMetadata.getEnvironment();
        return "prd".equalsIgnoreCase(environment)
                || "prod".equalsIgnoreCase(environment)
                || "production".equalsIgnoreCase(environment);
    }

    @Override
    public void close() {
        secretFields.clear();
        copyPayloads.clear();
    }

    @Override
    public String toString() {
        return "ResolvedInfrastructureConnection(connectionId=" + source.getConnectionId()
                + ", productType=" + source.getProductType()
                + ", state=" + state
                + ", parseStatus=" + parseStatus
                + ", hasWarning=" + (warning != null) + ")";
    }
}

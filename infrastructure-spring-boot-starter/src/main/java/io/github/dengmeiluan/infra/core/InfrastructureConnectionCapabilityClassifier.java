package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.registry.InfrastructureProductDescriptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

@Component
public final class InfrastructureConnectionCapabilityClassifier {

    private static final Set<String> TEST_ENVIRONMENTS = immutableSet("DEV", "QA", "UAT");

    private final InfrastructureProductCapabilityRegistry productRegistry;

    @Autowired
    public InfrastructureConnectionCapabilityClassifier(
            InfrastructureProductCapabilityRegistry productRegistry) {
        this.productRegistry = Objects.requireNonNull(productRegistry,
                "Infrastructure product capability registry is required");
    }

    public InfrastructureConnectionCapabilityClassifier() {
        this(new InfrastructureProductCapabilityRegistry());
    }

    public InfrastructureConnectionCapabilities classify(
            ResolvedInfrastructureConnection connection,
            InfrastructureSourceMetadata sourceMetadata,
            InfrastructureSecretCapabilities secretCapabilities) {
        return classify(connection, sourceMetadata, secretCapabilities,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
    }

    public InfrastructureConnectionCapabilities classify(
            ResolvedInfrastructureConnection connection,
            InfrastructureSourceMetadata sourceMetadata,
            InfrastructureSecretCapabilities secretCapabilities,
            PermissionProofFact permissionProof) {
        Objects.requireNonNull(connection, "Infrastructure connection is required");
        Objects.requireNonNull(sourceMetadata, "Infrastructure source metadata is required");
        InfrastructureSecretCapabilities effectiveSecretCapabilities = secretCapabilities == null
                ? InfrastructureSecretCapabilities.empty() : secretCapabilities;
        PermissionProofFact proof = permissionProof == null
                ? PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED") : permissionProof;

        List<String> allowedFormats = new ArrayList<>();
        allowedFormats.add("SAFE_METADATA_JSON");
        List<String> allowedActions = new ArrayList<>();
        allowedActions.add("EXPORT_SAFE_METADATA");
        allowedActions.add("GENERATE_PLACEHOLDER_TEMPLATE");

        String architectureType = architectureType(connection.getProductType());
        if (sourceMetadata.getReasonCode() != null) {
            return capabilities(architectureType, "METADATA_ONLY", proof, "NONE",
                    sourceMetadata.getReasonCode(), allowedFormats, allowedActions);
        }
        if (architectureType == null) {
            return capabilities(null, "RESTRICTED", proof, "NONE",
                    "UNSUPPORTED_PRODUCT", allowedFormats, allowedActions);
        }

        boolean verificationAvailable = productRegistry
                .describeOrUnknown(connection.getProductType())
                .isConnectivityVerifiable();
        if (verificationAvailable) {
            allowedActions.add("VERIFY_CONNECTION");
        }
        if (hasText(sourceMetadata.getNacosServerAddress())
                && hasText(sourceMetadata.getNamespaceId())) {
            allowedActions.add("COPY_NACOS_COORDINATES");
            allowedFormats.add("NACOS_COORDINATES");
            allowedFormats.add("SPRING_BOOT_2_3_PROPERTIES");
        }

        boolean hasBackendSecretCapability =
                !effectiveSecretCapabilities.getAllowedRevealFields().isEmpty()
                        || !effectiveSecretCapabilities.getAllowedCopyFormats().isEmpty();
        String credentialMode = connection.getSafeFields().get("credentialMode");
        boolean readOnly = "READ_ONLY_PREFIX".equals(credentialMode);

        if (!hasBackendSecretCapability) {
            String accessMode = connection.getState() == SecretState.AVAILABLE
                    ? "RESTRICTED" : "METADATA_ONLY";
            return capabilities(architectureType, accessMode, proof, "NONE",
                    verificationAvailable
                            ? "CREDENTIAL_CAPABILITY_NOT_AVAILABLE"
                            : "VERIFICATION_NOT_APPLICABLE",
                    allowedFormats, allowedActions);
        }

        String accessMode = readOnly ? "READ_ONLY" : "READ_WRITE";
        if (isTestEnvironment(sourceMetadata.getEnvironment())) {
            allowedActions.add("REVEAL_SECRET");
            allowedActions.add("COPY_CONNECTION");
            allowedActions.add("EXPORT_CREDENTIALS");
            return capabilities(architectureType, accessMode, proof,
                    readOnly ? "TEST_READ_ONLY" : "TEST_READ_WRITE",
                    verificationAvailable ? null : "VERIFICATION_NOT_APPLICABLE",
                    allowedFormats, allowedActions);
        }

        // 生产环境只读账号（如 ops_readonly, credentialMode=READ_ONLY_PREFIX）：
        // 凭据可安全揭示用于本地调试，不需要额外审批。
        // 但如果 proof 证明该账号实际有写权限（PROVEN_READ_WRITE），仍需阻断——
        // credentialMode 标注只读不代表实际权限只读，以 proof 为准。
        boolean provenReadWrite = PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus());
        // 2.0.21（用户决策）：生产只读凭证可显示/复制——准入 = ro_ 标注或已证只读，
        // 二者任一且未被证实写权限即放行；写入凭证不交付（红线不变）。
        if (!provenReadWrite && (readOnly || isProvenObserveOnly(proof))) {
            allowedActions.add("REVEAL_SECRET");
            allowedActions.add("COPY_CONNECTION");
            allowedActions.add("EXPORT_CREDENTIALS");
            // 有新鲜只读证明时如实标注“已验证”；仅凭标注交付时用专属 profile，
            // 避免前端把“可交付”与“已阻断”两种矛盾状态同时呈现。
            String handoffProfile = isProvenObserveOnly(proof)
                    ? "PROD_OBSERVE_PROVEN" : "PROD_READ_ONLY_ANNOTATED";
            return capabilities(architectureType, "READ_ONLY", proof,
                    handoffProfile, null,
                    allowedFormats, allowedActions);
        }
        // 2.0.21 终支三分：已证实写/显式写标注（未被只读证明推翻）→ 红线阻断交付；
        // 其余未证明（无标注或未知）→ 验证解锁通道。
        boolean writeAnnotated = "READ_WRITE_PREFIX".equals(
                connection.getSafeFields().get("credentialMode"));
        String handoffProfile = "BLOCKED";
        String reasonCode = (provenReadWrite || (writeAnnotated && !isProvenObserveOnly(proof)))
                ? "PRODUCTION_SECRET_BLOCKED"
                : "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED";
        return capabilities(architectureType, readOnly ? "READ_ONLY" : "RESTRICTED",
                proof, handoffProfile, reasonCode, allowedFormats, allowedActions);
    }

    private static boolean isProvenObserveOnly(PermissionProofFact proof) {
        return PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())
                && !proof.isExpired(Instant.now());
    }

    private static InfrastructureConnectionCapabilities capabilities(
            String architectureType,
            String accessMode,
            PermissionProofFact proof,
            String credentialHandoffProfile,
            String reasonCode,
            List<String> allowedFormats,
            List<String> allowedActions) {
        return new InfrastructureConnectionCapabilities(
                architectureType, accessMode, "NOT_VERIFIED", proof.getProofStatus(),
                credentialHandoffProfile, reasonCode, allowedFormats, allowedActions);
    }

    private String architectureType(String productType) {
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(productType);
        if (InfrastructureProductCapabilityRegistry.UNKNOWN_PRODUCT_KEY
                .equals(descriptor.getProductKey())) {
            return null;
        }
        return descriptor.getArchitectureType();
    }

    private static boolean isTestEnvironment(String environment) {
        // 2026-09-04 收口：判定基准统一到 EnvironmentDomains（口径单一事实源）。
        return EnvironmentDomains.isTestEnvironment(environment);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static Set<String> immutableSet(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }
}

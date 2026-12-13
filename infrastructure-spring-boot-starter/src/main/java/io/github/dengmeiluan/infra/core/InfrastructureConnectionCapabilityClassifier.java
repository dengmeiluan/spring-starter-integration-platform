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
        return classify(connection, sourceMetadata, secretCapabilities, permissionProof, Instant.now());
    }

    public InfrastructureConnectionCapabilities classify(
            ResolvedInfrastructureConnection connection,
            InfrastructureSourceMetadata sourceMetadata,
            InfrastructureSecretCapabilities secretCapabilities,
            PermissionProofFact permissionProof,
            Instant now) {
        Instant effectiveNow = now == null ? Instant.now() : now;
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
        boolean writeAnnotated = "READ_WRITE_PREFIX".equals(credentialMode);
        boolean provenReadWrite = PermissionProofFact.PROVEN_READ_WRITE.equals(proof.getProofStatus());
        boolean provenObserveOnly = isProvenObserveOnly(proof, effectiveNow);
        InfrastructureProductDescriptor descriptor =
                productRegistry.describeOrUnknown(connection.getProductType());
        boolean readOnlyChannel = (readOnly && InfrastructureSecretAccessPolicy.supportsReadOnlyPrefix(descriptor))
                || (descriptor.isDatabase() && !writeAnnotated && provenObserveOnly);

        if (!hasBackendSecretCapability
                && connection.getState() != SecretState.AVAILABLE
                && !provenReadWrite) {
            return capabilities(architectureType, "METADATA_ONLY", proof, "NONE",
                    verificationAvailable
                            ? "CREDENTIAL_CAPABILITY_NOT_AVAILABLE"
                            : "VERIFICATION_NOT_APPLICABLE",
                    allowedFormats, allowedActions);
        }

        if (isTestEnvironment(sourceMetadata.getEnvironment())) {
            if (!hasBackendSecretCapability) {
                return capabilities(architectureType, "METADATA_ONLY", proof, "NONE",
                        verificationAvailable
                                ? "CREDENTIAL_CAPABILITY_NOT_AVAILABLE"
                                : "VERIFICATION_NOT_APPLICABLE",
                        allowedFormats, allowedActions);
            }
            allowedActions.add("REVEAL_SECRET");
            allowedActions.add("COPY_CONNECTION");
            allowedActions.add("EXPORT_CREDENTIALS");
            if (readOnly && !provenReadWrite) {
                return capabilities(architectureType, "READ_ONLY", proof,
                        "TEST_READ_ONLY",
                        verificationAvailable ? null : "VERIFICATION_NOT_APPLICABLE",
                        allowedFormats, allowedActions);
            }
            return capabilities(architectureType, "READ_WRITE", proof,
                    "TEST_READ_WRITE",
                    verificationAvailable ? null : "VERIFICATION_NOT_APPLICABLE",
                    allowedFormats, allowedActions);
        }

        boolean readOnlyAllowed = hasBackendSecretCapability && !provenReadWrite && readOnlyChannel;
        // 生产环境（及 null/空/未知环境，Fail-Closed）只读账号（如 ops_readonly,
        // credentialMode=READ_ONLY_PREFIX 或已证只读）：凭据可安全揭示用于本地调试，不需要额外审批；
        // 若 proof 证明有写权限（PROVEN_READ_WRITE），一票否决。
        if (readOnlyAllowed) {
            allowedActions.add("REVEAL_SECRET");
            allowedActions.add("COPY_CONNECTION");
            allowedActions.add("EXPORT_CREDENTIALS");
            String handoffProfile = provenObserveOnly
                    ? "PROD_OBSERVE_PROVEN" : "PROD_READ_ONLY_ANNOTATED";
            return capabilities(architectureType, "READ_ONLY", proof,
                    handoffProfile, null,
                    allowedFormats, allowedActions);
        }
        String reasonCode = (provenReadWrite || writeAnnotated || !readOnly)
                ? "PRODUCTION_SECRET_BLOCKED"
                : "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED";
        return capabilities(architectureType, "RESTRICTED",
                proof, "BLOCKED", reasonCode, allowedFormats, allowedActions);
    }

    private static boolean isProvenObserveOnly(PermissionProofFact proof, Instant now) {
        return PermissionProofFact.PROVEN_OBSERVE_ONLY.equals(proof.getProofStatus())
                && !proof.isExpired(now);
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

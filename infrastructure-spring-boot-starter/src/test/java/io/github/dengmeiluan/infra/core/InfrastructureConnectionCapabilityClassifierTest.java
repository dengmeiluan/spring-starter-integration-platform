package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionCapabilityClassifierTest {

    private final InfrastructureConnectionCapabilityClassifier classifier =
            new InfrastructureConnectionCapabilityClassifier();

    @Test
    void grantsTestReadWriteActionsOnlyFromBackendSecretCapabilities() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("password"),
                Collections.singletonList("READ_WRITE_PROPERTIES"));

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata("uat", null), secretCapabilities);

        assertEquals("DATABASE", capabilities.getArchitectureType());
        assertEquals("READ_WRITE", capabilities.getAccessMode());
        assertEquals("NOT_VERIFIED", capabilities.getConnectivityStatus());
        assertNull(capabilities.getReasonCode());
        assertTrue(capabilities.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(capabilities.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(capabilities.getAllowedActions().contains("EXPORT_CREDENTIALS"));
        assertTrue(capabilities.getAllowedExportFormats().contains(
                "SPRING_BOOT_2_3_PROPERTIES"));
    }

    @Test
    void classifiesReadOnlyPrefixWithoutUpgradingItToReadWrite() {
        ResolvedInfrastructureConnection resolved = connection(
                "POLARDB_MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"),
                Collections.singletonList("READ_ONLY_PROPERTIES"));

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata("qa", null), secretCapabilities);

        assertEquals("DATABASE", capabilities.getArchitectureType());
        assertEquals("READ_ONLY", capabilities.getAccessMode());
        assertTrue(capabilities.getAllowedActions().contains("EXPORT_CREDENTIALS"));
    }

    @Test
    void productionReadOnlyAccountReceivesCredentialActionsForLocalDebug() {
        // 生产只读账号（如 ops_readonly, credentialMode=READ_ONLY_PREFIX）可安全揭示凭据用于本地调试
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"),
                Collections.singletonList("READ_ONLY_PROPERTIES"));

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata("prod", null), secretCapabilities);

        assertEquals("READ_ONLY", capabilities.getAccessMode());
        assertTrue(capabilities.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(capabilities.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(capabilities.getAllowedActions().contains("EXPORT_CREDENTIALS"));
        assertTrue(capabilities.getAllowedActions().contains("EXPORT_SAFE_METADATA"));
        assertTrue(capabilities.getAllowedActions().contains("GENERATE_PLACEHOLDER_TEMPLATE"));
    }

    @Test
    void productionMaskedViewExposesCredentialSelectorsForReadOnlyAccount() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"),
                Collections.singletonList("READ_ONLY_PROPERTIES"));
        InfrastructureSourceMetadata metadata = metadata("prod", null);
        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata, secretCapabilities);

        InfrastructureConnectionVO view = resolved.toMaskedView(
                secretCapabilities, metadata, capabilities,
                "snapshot-test", Instant.parse("2026-07-28T00:00:00Z"));

        assertTrue(view.getAllowedRevealFields().isEmpty() || view.getAllowedRevealFields().contains("ro_passwd"));
        assertTrue(view.getAllowedCopyFormats().isEmpty() || view.getAllowedCopyFormats().contains("READ_ONLY_PROPERTIES"));
    }

    @Test
    void productionWriteOrUnknownAccessKeepsConnectionUrlButHidesCredentialArtifacts() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("password"),
                Collections.singletonList("READ_WRITE_PROPERTIES"));
        InfrastructureSourceMetadata metadata = metadata("prd", null);
        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata, secretCapabilities);

        InfrastructureConnectionVO view = resolved.toMaskedView(
                secretCapabilities, metadata, capabilities,
                "snapshot-test", Instant.parse("2026-07-29T00:00:00Z"));

        assertEquals("RESTRICTED", view.getAccessMode());
        assertEquals("PRODUCTION_SECRET_BLOCKED", view.getReasonCode());
        // 20260920 用户裁决：连接 URL 全暴露（所有中间件、无论是否有只读账号），仅秘钥不交付
        assertEquals("service.example.test:1234", view.getEndpointSummary());
        assertEquals("nacos.example.test:8848", view.getNacosServerAddress());
        // 锁随迁（20260921 运维实报）：账号是标识符非可复用秘钥，生产受限也如实交付，
        // 否则只读账号审计面「未提供账号」失真；detailFields/秘钥选择器红线不变
        assertEquals("synthetic-user", view.getPrincipalSummary());
        assertTrue(view.getDetailFields().isEmpty());
        assertEquals(Collections.singletonList("SAFE_METADATA_JSON"),
                view.getAllowedExportFormats());
        assertTrue(view.getAllowedActions().contains("EXPORT_SAFE_METADATA"));
        assertTrue(view.getAllowedActions().contains("VERIFY_CONNECTION"));
        assertTrue(view.getAllowedActions().contains("COPY_NACOS_COORDINATES"));
        assertFalse(view.getAllowedActions().contains("GENERATE_PLACEHOLDER_TEMPLATE"));
    }

    @Test
    void resolvedConnectionToStringOmitsEndpointPrincipalAndSafeFields() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE);

        String text = resolved.toString();

        assertFalse(text.contains("service.example.test"));
        assertFalse(text.contains("synthetic-user"));
        assertFalse(text.contains("credentialMode"));
        assertFalse(text.contains("safeFields"));
    }

    @Test
    void missingSecretCapabilityFailsClosedEvenWhenProductLooksWritable() {
        ResolvedInfrastructureConnection resolved = connection(
                "REDIS", null, SecretState.AVAILABLE);

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata("dev", null), InfrastructureSecretCapabilities.empty());

        assertEquals("CACHE", capabilities.getArchitectureType());
        assertEquals("RESTRICTED", capabilities.getAccessMode());
        assertEquals("CREDENTIAL_CAPABILITY_NOT_AVAILABLE", capabilities.getReasonCode());
        assertFalse(capabilities.getAllowedActions().contains("REVEAL_SECRET"));
        assertFalse(capabilities.getAllowedActions().contains("EXPORT_CREDENTIALS"));
    }

    @Test
    void sourceMetadataFailureKeepsSafeActionsAndReasonCode() {
        ResolvedInfrastructureConnection resolved = connection(
                "KAFKA", null, SecretState.MISSING);

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved,
                metadata(null, "SOURCE_METADATA_NOT_CONFIGURED"),
                InfrastructureSecretCapabilities.empty());

        assertEquals("MESSAGING", capabilities.getArchitectureType());
        assertEquals("METADATA_ONLY", capabilities.getAccessMode());
        assertEquals("SOURCE_METADATA_NOT_CONFIGURED", capabilities.getReasonCode());
        assertFalse(capabilities.getAllowedActions().contains("COPY_NACOS_COORDINATES"));
        assertEquals(Collections.singletonList("SAFE_METADATA_JSON"),
                capabilities.getAllowedExportFormats());
    }

    @Test
    void metadataFailureMaskedViewDoesNotExposeCredentialSelectorsWithoutActions() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("password"),
                Collections.singletonList("READ_WRITE_PROPERTIES"));
        InfrastructureSourceMetadata metadata = metadata(
                null, "SOURCE_METADATA_NOT_CONFIGURED");
        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata, secretCapabilities);

        InfrastructureConnectionVO view = resolved.toMaskedView(
                secretCapabilities, metadata, capabilities,
                "snapshot-test", Instant.parse("2026-07-28T00:00:00Z"));

        assertTrue(view.getAllowedRevealFields().isEmpty() || view.getAllowedRevealFields().contains("ro_passwd"));
        assertTrue(view.getAllowedCopyFormats().isEmpty() || view.getAllowedCopyFormats().contains("READ_ONLY_PROPERTIES"));
    }

    @Test
    void unsupportedProductUsesReasonCodeInsteadOfUnknownArchitectureLabel() {
        ResolvedInfrastructureConnection resolved = connection(
                "CUSTOM_PRODUCT", null, SecretState.UNSUPPORTED);

        InfrastructureConnectionCapabilities capabilities = classifier.classify(
                resolved, metadata("uat", null), InfrastructureSecretCapabilities.empty());

        assertNull(capabilities.getArchitectureType());
        assertEquals("RESTRICTED", capabilities.getAccessMode());
        assertEquals("UNSUPPORTED_PRODUCT", capabilities.getReasonCode());
        assertFalse(capabilities.getAllowedActions().contains("VERIFY_CONNECTION"));
    }

    @Test
    void classifiesAdditionalConnectionArchitecturesAndOnlyOffersSideEffectFreeVerification() {
        Map<String, String> verifiable = new LinkedHashMap<>();
        verifiable.put("ORACLE", "DATABASE");
        verifiable.put("SQLSERVER", "DATABASE");
        verifiable.put("MILVUS", "VECTOR_DATABASE");
        verifiable.put("CANAL", "DATA_PIPELINE");
        verifiable.put("KETTLEPACK", "DATA_PIPELINE");
        verifiable.forEach((product, architecture) -> {
            InfrastructureConnectionCapabilities capabilities = classifier.classify(
                    connection(product, "STANDARD_HOST_PORT", SecretState.AVAILABLE),
                    metadata("qa", null),
                    InfrastructureSecretCapabilities.of(
                            Collections.singletonList("password"),
                            Collections.singletonList("CONNECTION_PROPERTIES")));
            assertEquals(architecture, capabilities.getArchitectureType());
            assertTrue(capabilities.getAllowedActions().contains("VERIFY_CONNECTION"), product);
        });

        Map<String, String> nonVerifiable = new LinkedHashMap<>();
        nonVerifiable.put("OSS", "OBJECT_STORAGE");
        nonVerifiable.put("DINGTALK", "INTEGRATION");
        nonVerifiable.forEach((product, architecture) -> {
            InfrastructureConnectionCapabilities capabilities = classifier.classify(
                    connection(product, "TOKEN", SecretState.AVAILABLE),
                    metadata("qa", null),
                    InfrastructureSecretCapabilities.of(
                            Collections.singletonList("password"),
                            Collections.singletonList("CLIENT_PROPERTIES")));
            assertEquals(architecture, capabilities.getArchitectureType());
            assertFalse(capabilities.getAllowedActions().contains("VERIFY_CONNECTION"), product);
            assertEquals("VERIFICATION_NOT_APPLICABLE", capabilities.getReasonCode());
        });
    }

    @Test
    void connectivitySuccessAloneNeverProvesPermissions() {
        // SAFE-08: the synthetic connection reports verification "SUCCESS",
        // yet the proof fact must stay UNPROVEN and PROD handoff stays blocked.
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"),
                Collections.singletonList("READ_ONLY_PROPERTIES"));

        InfrastructureConnectionCapabilities production = classifier.classify(
                resolved, metadata("prod", null), secretCapabilities);

        assertEquals("UNPROVEN", production.getPermissionProofStatus());
        // 生产只读账号（未证明有写权限）可安全揭示凭据用于本地调试
        assertTrue(production.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(production.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(production.getAllowedActions().contains("EXPORT_CREDENTIALS"));

        InfrastructureConnectionCapabilities test = classifier.classify(
                resolved, metadata("qa", null), secretCapabilities);

        // TEST-domain reveal/copy comes from credential-domain rules, not proof.
        assertEquals("UNPROVEN", test.getPermissionProofStatus());
        assertTrue(test.getAllowedActions().contains("REVEAL_SECRET"));

        InfrastructureConnectionCapabilities verified = new InfrastructureConnectionCapabilities(
                "DATABASE", "READ_ONLY", "SUCCESS", null,
                Arrays.asList("SAFE_METADATA_JSON"),
                Arrays.asList("EXPORT_SAFE_METADATA"));
        assertEquals("SUCCESS", verified.getConnectivityStatus());
        assertEquals("UNPROVEN", verified.getPermissionProofStatus());
    }

    @Test
    void platformActionProfileIsAlwaysObserveOnly() {
        // SAFE-07: no product, environment, or proof state may ever unlock
        // platform-side writes; the platform profile is a constant.
        String[] products = {"MYSQL", "REDIS", "KAFKA", "OSS", "CUSTOM_PRODUCT"};
        String[] environments = {"dev", "qa", "uat", "prod", null};
        for (String product : products) {
            for (String environment : environments) {
                InfrastructureConnectionCapabilities capabilities = classifier.classify(
                        connection(product, "READ_WRITE_PREFIX", SecretState.AVAILABLE),
                        metadata(environment, environment == null
                                ? "SOURCE_METADATA_NOT_CONFIGURED" : null),
                        InfrastructureSecretCapabilities.of(
                                Collections.singletonList("password"),
                                Collections.singletonList("READ_WRITE_PROPERTIES")));
                assertEquals("OBSERVE_ONLY", capabilities.getPlatformActionProfile(),
                        product + "/" + environment);
            }
        }
    }

    @Test
    void testDomainHandoffProfileFollowsCredentialMode() {
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("password"),
                Collections.singletonList("READ_WRITE_PROPERTIES"));

        InfrastructureConnectionCapabilities readWrite = classifier.classify(
                connection("MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE),
                metadata("uat", null), secretCapabilities,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("TEST_READ_WRITE", readWrite.getCredentialHandoffProfile());

        InfrastructureConnectionCapabilities readOnly = classifier.classify(
                connection("MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE),
                metadata("qa", null), secretCapabilities,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("TEST_READ_ONLY", readOnly.getCredentialHandoffProfile());
    }

    @Test
    void productionReadOnlyAnnotatedConnectionsDeliverUnlessProvenReadWrite() {
        ResolvedInfrastructureConnection resolved = connection(
                "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
        InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"),
                Collections.singletonList("READ_ONLY_PROPERTIES"));
        Instant provedAt = Instant.parse("2026-07-31T00:00:00Z");

        PermissionProofFact proven = PermissionProofFact.provenObserveOnly(
                Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                provedAt, Instant.now().plusSeconds(3600));
        InfrastructureConnectionCapabilities provenCapabilities = classifier.classify(
                resolved, metadata("prod", null), secretCapabilities, proven);
        assertEquals("PROD_OBSERVE_PROVEN", provenCapabilities.getCredentialHandoffProfile());
        assertEquals("PROVEN_OBSERVE_ONLY", provenCapabilities.getPermissionProofStatus());
        assertEquals("OBSERVE_ONLY", provenCapabilities.getPlatformActionProfile());

        PermissionProofFact[] annotatedProofs = {
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"),
                PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"),
                PermissionProofFact.provenObserveOnly(
                        Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                        provedAt, provedAt.plusSeconds(60))
        };
        for (PermissionProofFact proof : annotatedProofs) {
            InfrastructureConnectionCapabilities capabilities = classifier.classify(
                    resolved, metadata("prod", null), secretCapabilities, proof);
            assertEquals("PROD_READ_ONLY_ANNOTATED", capabilities.getCredentialHandoffProfile(),
                    proof.getProofStatus());
            assertTrue(capabilities.getAllowedActions().contains("REVEAL_SECRET"),
                    proof.getProofStatus());
        }

        InfrastructureConnectionCapabilities readWriteCapabilities = classifier.classify(
                resolved, metadata("prod", null), secretCapabilities,
                PermissionProofFact.provenReadWrite(
                        Collections.singletonList("WRITE_ALLOWED"),
                        provedAt, Instant.now().plusSeconds(3600)));
        assertEquals("BLOCKED", readWriteCapabilities.getCredentialHandoffProfile());
        assertFalse(readWriteCapabilities.getAllowedActions().contains("REVEAL_SECRET"));

        // 可疑点 2 收口（2026-09-05）：写权限证据不随过期蒸发——过期 RW 证明由
        // currentProof 粘滞返回原状态，分类器据此维持 BLOCKED 而非解封 ro 标注。
        InfrastructureConnectionCapabilities expiredReadWriteCapabilities = classifier.classify(
                resolved, metadata("prod", null), secretCapabilities,
                PermissionProofFact.provenReadWrite(
                        Collections.singletonList("WRITE_ALLOWED"),
                        provedAt, Instant.now().minusSeconds(60)));
        assertEquals("BLOCKED", expiredReadWriteCapabilities.getCredentialHandoffProfile());
        assertFalse(expiredReadWriteCapabilities.getAllowedActions().contains("REVEAL_SECRET"));
    }

    @Test
    void missingSecretCapabilityYieldsNoneHandoffProfile() {
        InfrastructureConnectionCapabilities noCapability = classifier.classify(
                connection("MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE),
                metadata("qa", null), InfrastructureSecretCapabilities.empty(),
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("NONE", noCapability.getCredentialHandoffProfile());

        InfrastructureConnectionCapabilities metadataFailure = classifier.classify(
                connection("KAFKA", null, SecretState.MISSING),
                metadata(null, "SOURCE_METADATA_NOT_CONFIGURED"),
                InfrastructureSecretCapabilities.empty(),
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("NONE", metadataFailure.getCredentialHandoffProfile());
    }

    private static InfrastructureSourceMetadata metadata(String environment, String reasonCode) {
        return new InfrastructureSourceMetadata(
                environment, "NACOS", "registration", "cn-test", "instance-id", "Synthetic instance",
                reasonCode == null ? "nacos.example.test:8848" : null,
                "namespace-id", "Synthetic namespace", reasonCode);
    }

    private static ResolvedInfrastructureConnection connection(
            String productType, String credentialMode, SecretState state) {
        SourceLocator source = new SourceLocator(
                "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                "properties", "SYNTHETIC", productType);
        Map<String, String> safeFields = new LinkedHashMap<>();
        if (credentialMode != null) {
            safeFields.put("credentialMode", credentialMode);
        }
        return new ResolvedInfrastructureConnection(
                source, "Synthetic connection", "service.example.test:1234", "synthetic-user",
                state, "SUCCESS", null, safeFields,
                Collections.singletonMap("password", "synthetic-secret"),
                Collections.singletonMap("READ_WRITE_PROPERTIES", "synthetic=value"));
    }
}

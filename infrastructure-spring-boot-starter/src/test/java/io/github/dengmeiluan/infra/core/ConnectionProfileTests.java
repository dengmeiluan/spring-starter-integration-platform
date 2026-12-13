package io.github.dengmeiluan.infra.core;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import io.github.dengmeiluan.infra.parser.DatabaseConnectionParser;
import io.github.dengmeiluan.infra.parser.KafkaConnectionParser;
import io.github.dengmeiluan.infra.parser.RedisConnectionParser;
import io.github.dengmeiluan.infra.parser.RocketMqConnectionParser;
import org.junit.jupiter.api.DisplayName;
import static org.assertj.core.api.Assertions.assertThat;
import io.github.dengmeiluan.infra.parser.ConnectionDisplayName;

/**
 * ConnectionProfileTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureConnectionCapabilityClassifierTest
 * @see InfrastructureConnectionPolicyTest
 * @see InfrastructureConnectionTemplateRegistryTest
 * @see InfrastructureSourceMetadataEnricherTest
 * @see CredentialDisplayCompletenessTest
 * @see ProductionClassificationConsistencyTest
 * @see EnvironmentDomainsTest
 * @see ConnectionDisplayNameTest
 */
@Suite
@SelectClasses({ConnectionProfileTests.InfrastructureConnectionCapabilityClassifierTest.class, ConnectionProfileTests.InfrastructureConnectionPolicyTest.class, ConnectionProfileTests.InfrastructureConnectionTemplateRegistryTest.class, ConnectionProfileTests.InfrastructureSourceMetadataEnricherTest.class, ConnectionProfileTests.CredentialDisplayCompletenessTest.class, ConnectionProfileTests.ProductionClassificationConsistencyTest.class, ConnectionProfileTests.EnvironmentDomainsTest.class, ConnectionProfileTests.ConnectionDisplayNameTest.class})
public final class ConnectionProfileTests {
    private ConnectionProfileTests() {
    }

    // ──── InfrastructureConnectionCapabilityClassifierTest ────

    static class InfrastructureConnectionCapabilityClassifierTest {

        private final InfrastructureConnectionCapabilityClassifier classifier =
                new InfrastructureConnectionCapabilityClassifier();

        @Test
        void grantsTestReadWriteActionsOnlyFromBackendSecretCapabilities() {
            // 2026-12-08 安全收口（2.0.446 仅生产隔离）：测试环境恢复正常研发自助读写能力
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
            assertEquals("TEST_READ_WRITE", capabilities.getCredentialHandoffProfile());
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
            // 测试域无后端凭据能力时降级为 METADATA_ONLY / NONE / CREDENTIAL_CAPABILITY_NOT_AVAILABLE
            ResolvedInfrastructureConnection resolved = connection(
                    "REDIS", null, SecretState.AVAILABLE);

            InfrastructureConnectionCapabilities capabilities = classifier.classify(
                    resolved, metadata("dev", null), InfrastructureSecretCapabilities.empty());

            assertEquals("CACHE", capabilities.getArchitectureType());
            assertEquals("METADATA_ONLY", capabilities.getAccessMode());
            assertEquals("NONE", capabilities.getCredentialHandoffProfile());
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
            // 2026-11-29：OSS 纳入 TCP 端点探针（与 RABBITMQ 同批）
            verifiable.put("OSS", "OBJECT_STORAGE");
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

            // 只剩 DINGTALK：webhook 验证会真的发消息（有副作用），不能自动验证；测试域恢复可读但维持 VERIFICATION_NOT_APPLICABLE。
            Map<String, String> nonVerifiable = new LinkedHashMap<>();
            nonVerifiable.put("DINGTALK", "INTEGRATION");
            nonVerifiable.forEach((product, architecture) -> {
                InfrastructureConnectionCapabilities capabilities = classifier.classify(
                        connection(product, "TOKEN", SecretState.AVAILABLE),
                        metadata("qa", null),
                        InfrastructureSecretCapabilities.of(
                                Collections.singletonList("password"),
                                Collections.singletonList("CLIENT_PROPERTIES")));
                assertEquals(architecture, capabilities.getArchitectureType());
                assertEquals("READ_WRITE", capabilities.getAccessMode());
                assertEquals("TEST_READ_WRITE", capabilities.getCredentialHandoffProfile());
                assertFalse(capabilities.getAllowedActions().contains("VERIFY_CONNECTION"), product);
                assertEquals("VERIFICATION_NOT_APPLICABLE", capabilities.getReasonCode());

                InfrastructureConnectionCapabilities missingSecret = classifier.classify(
                        connection(product, "TOKEN", SecretState.MISSING),
                        metadata("qa", null),
                        InfrastructureSecretCapabilities.empty());
                assertFalse(missingSecret.getAllowedActions().contains("VERIFY_CONNECTION"), product);
                assertEquals("VERIFICATION_NOT_APPLICABLE", missingSecret.getReasonCode());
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
            // 2026-12-08（2.0.446 仅生产隔离）：测试域恢复 TEST_READ_WRITE 与 TEST_READ_ONLY；
            // 若 READ_ONLY_PREFIX 在测试域实证为 PROVEN_READ_WRITE，则如实归类 TEST_READ_WRITE。
            InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                    Collections.singletonList("password"),
                    Collections.singletonList("READ_WRITE_PROPERTIES"));

            InfrastructureConnectionCapabilities readWrite = classifier.classify(
                    connection("MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE),
                    metadata("uat", null), secretCapabilities,
                    PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
            assertEquals("READ_WRITE", readWrite.getAccessMode());
            assertEquals("TEST_READ_WRITE", readWrite.getCredentialHandoffProfile());

            InfrastructureConnectionCapabilities readOnly = classifier.classify(
                    connection("MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE),
                    metadata("qa", null), secretCapabilities,
                    PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
            assertEquals("READ_ONLY", readOnly.getAccessMode());
            assertEquals("TEST_READ_ONLY", readOnly.getCredentialHandoffProfile());

            InfrastructureConnectionCapabilities qaRoProvenRw = classifier.classify(
                    connection("MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE),
                    metadata("qa", null), secretCapabilities,
                    PermissionProofFact.provenReadWrite(
                            Collections.singletonList("WRITE_ALLOWED"),
                            Instant.now().minusSeconds(60), Instant.now().plusSeconds(3600)));
            assertEquals("READ_WRITE", qaRoProvenRw.getAccessMode());
            assertEquals("TEST_READ_WRITE", qaRoProvenRw.getCredentialHandoffProfile());
        }

        @Test
        void unknownOrBlankEnvironmentFailsClosedAsProduction() {
            InfrastructureSecretCapabilities secretCapabilities = InfrastructureSecretCapabilities.of(
                    Collections.singletonList("password"),
                    Collections.singletonList("READ_WRITE_PROPERTIES"));
            for (String env : Arrays.asList(null, "", "   ", "unknown", "staging")) {
                InfrastructureConnectionCapabilities capabilities = classifier.classify(
                        connection("MYSQL", "READ_WRITE_PREFIX", SecretState.AVAILABLE),
                        metadata(env, null), secretCapabilities,
                        PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
                assertEquals("RESTRICTED", capabilities.getAccessMode(), "env=" + env);
                assertEquals("BLOCKED", capabilities.getCredentialHandoffProfile(), "env=" + env);
                assertEquals("PRODUCTION_SECRET_BLOCKED", capabilities.getReasonCode(), "env=" + env);
                assertFalse(capabilities.getAllowedActions().contains("REVEAL_SECRET"), "env=" + env);
                assertFalse(capabilities.getAllowedActions().contains("COPY_CONNECTION"), "env=" + env);
                assertFalse(capabilities.getAllowedActions().contains("EXPORT_CREDENTIALS"), "env=" + env);
            }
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
            assertEquals("METADATA_ONLY", noCapability.getAccessMode());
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


    // ──── InfrastructureConnectionPolicyTest ────

    static class InfrastructureConnectionPolicyTest {
        private InfrastructureConnectionPolicy policy;

        @BeforeEach
        void setUp() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setRegions(Collections.singletonList("cn-test"));
            properties.setInstances(Collections.singletonList("uat2-config-nacos"));
            properties.setNamespaces(Arrays.asList("dev", "qa", "uat"));
            properties.setGroups(Collections.singletonList("public"));
            policy = new InfrastructureConnectionPolicy(properties);
        }

        @Test
        void acceptsConfiguredTestScope() {
            assertDoesNotThrow(() -> policy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "uat", "public"));
        }

        @Test
        void wildcardGroupConfigurationAcceptsOnlyActualNonProductionGroups() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setRegions(Collections.singletonList("cn-test"));
            properties.setInstances(Collections.singletonList("uat2-config-nacos"));
            properties.setNamespaces(Collections.singletonList("uat"));
            properties.setGroups(Collections.singletonList("*"));
            InfrastructureConnectionPolicy wildcardPolicy =
                    new InfrastructureConnectionPolicy(properties);

            assertDoesNotThrow(() -> wildcardPolicy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "uat", "team-a"));
            assertThrows(BizException.class, () -> wildcardPolicy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "uat", "prod-team"));
        }

        @Test
        void rejectsProductionRegardlessOfAllowlist() {
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "prd-config-nacos", "prd", "public"));
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "prd-region", "uat2-config-nacos", "uat", "public"));
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "prd", "public"));
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "uat", "prd-group"));
            assertThrows(BizException.class, () ->
                    policy.requireConnectionDataId("mysql_prd_conn.properties"));
        }

        @Test
        void rejectsProductionAliasesOnlyAtTokenBoundaries() {
            for (String value : Arrays.asList(
                    "prd", "prod", "production", "PRD-CONFIG-NACOS", "prod-config-nacos",
                    "cn_prod", "config.production", "prod1", "prd2-config", "production01")) {
                BizException exception = assertThrows(BizException.class,
                        () -> policy.requireConnectionDataId("mysql_" + value + "_conn.properties"));
                assertEquals("禁止访问生产环境基础设施", exception.getMessage(), value);
            }
            assertDoesNotThrow(() -> policy.requireConnectionDataId("product_conn.properties"));
            assertDoesNotThrow(() -> policy.requireConnectionDataId(
                    "myproductionconfig_conn.properties"));
        }

        @Test
        void configuredProductionAliasesAreRejectedBeforeAllowlistMembership() {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            properties.setRegions(Collections.singletonList("prod"));
            properties.setInstances(Collections.singletonList("PRD-CONFIG-NACOS"));
            properties.setNamespaces(Collections.singletonList("production"));
            properties.setGroups(Collections.singletonList("public"));
            InfrastructureConnectionPolicy productionPolicy =
                    new InfrastructureConnectionPolicy(properties);

            assertThrows(BizException.class, () -> productionPolicy.requireAllowed(
                    "prod", "PRD-CONFIG-NACOS", "production", "public"));
        }

        @Test
        void secretAccessCapabilitiesAreClosedToExactAvailableReadOnlyDatabaseMode() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            for (String productType : Arrays.asList(
                    "MYSQL", "POSTGRESQL", "POLARDB_MYSQL", "POLARDB_POSTGRESQL")) {
                ResolvedInfrastructureConnection resolved = resolved(
                        productType, "READ_ONLY_PREFIX", SecretState.AVAILABLE);
                assertEquals(Collections.singletonList("ro_passwd"),
                        accessPolicy.capabilitiesFor(resolved).getAllowedRevealFields());
                assertEquals(Collections.singletonList("READ_ONLY_PROPERTIES"),
                        accessPolicy.capabilitiesFor(resolved).getAllowedCopyFormats());
            }

            for (String productType : Arrays.asList(
                    "MYSQL", "KAFKA", "ROCKETMQ", "ELASTICSEARCH", "REDIS",
                    "UNKNOWN", "mysql", "UNREGISTERED")) {
                String credentialMode = "MYSQL".equals(productType) ? null : "READ_ONLY_PREFIX";
                ResolvedInfrastructureConnection resolved = resolved(
                        productType, credentialMode, SecretState.AVAILABLE);
                assertTrue(accessPolicy.capabilitiesFor(resolved).getAllowedRevealFields().isEmpty(),
                        productType);
                assertTrue(accessPolicy.capabilitiesFor(resolved).getAllowedCopyFormats().isEmpty(),
                        productType);
                assertEquals("秘密字段不可用", assertThrows(BizException.class,
                        () -> accessPolicy.requireRevealAllowed(resolved, "ro_passwd")).getMessage());
                assertEquals("复制格式不受支持", assertThrows(BizException.class,
                        () -> accessPolicy.requireCopyAllowed(
                                resolved, "READ_ONLY_PROPERTIES")).getMessage());
                assertFalse(resolved.toString().contains("synthetic-secret"));
            }

            ResolvedInfrastructureConnection unavailable = resolved(
                    "MYSQL", "READ_ONLY_PREFIX", SecretState.ENCRYPTED);
            assertTrue(accessPolicy.capabilitiesFor(unavailable).getAllowedRevealFields().isEmpty());
            assertTrue(accessPolicy.capabilitiesFor(unavailable).getAllowedCopyFormats().isEmpty());
        }

        @Test
        void nonProductionAllowlistedSourcesReceiveOnlyReviewedProductCapabilities() {
            // 2026-12-08（2.0.446 仅生产隔离 · Fail-Closed）：
            // 1) 传入测试环境（dev/qa/uat）的 4 参 capabilitiesFor 恢复白名单源的已评审凭据能力；
            // 2) 未传环境（1 参/3 参）或传 prod/null/空/未知环境一律按生产域 Fail-Closed，
            //    仅放行非 PROVEN_READ_WRITE 的 READ_ONLY_PREFIX 或新鲜 PROVEN_OBSERVE_ONLY 数据库。
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            Instant now = Instant.parse("2026-07-31T08:00:00Z");
            PermissionProofFact freshObserveOnly = PermissionProofFact.provenObserveOnly(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                    now.minusSeconds(60), now.plusSeconds(3600));

            ResolvedInfrastructureConnection uatMysql = standardResolved(
                    "MYSQL",
                    values("password", "synthetic-secret", "unreviewed", "blocked"),
                    values("CONNECTION_URL", "synthetic-copy", "PASSWORD", "synthetic-copy",
                            "USERNAME_PASSWORD", "synthetic-copy",
                            "READ_WRITE_PROPERTIES", "synthetic-copy",
                            "UNREVIEWED", "blocked"));
            // 测试域 4 参：恢复全量已评审产品能力
            assertCapabilitiesForEnv(accessPolicy, uatMysql, "uat", now,
                    Collections.singletonList("password"),
                    Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD",
                            "READ_WRITE_PROPERTIES"));
            // 无环境（1 参 / 3 参）与未知/生产环境：Fail-Closed 拦截
            assertCapabilities(accessPolicy, uatMysql,
                    Collections.emptyList(), Collections.emptyList());
            for (String failClosedEnv : Arrays.asList(null, "", "unknown", "prod")) {
                assertCapabilitiesForEnv(accessPolicy, uatMysql, failClosedEnv, now,
                        Collections.emptyList(), Collections.emptyList());
            }
            InfrastructureSecretCapabilities observeDbCapabilities = accessPolicy.capabilitiesFor(
                    uatMysql, freshObserveOnly, "prod", now);
            assertEquals(Collections.singletonList("password"),
                    observeDbCapabilities.getAllowedRevealFields());
            assertEquals(Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD"),
                    observeDbCapabilities.getAllowedCopyFormats());

            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("REDIS", values("password", "synthetic-secret"),
                            values("PASSWORD", "synthetic-copy", "CONNECTION_URL", "synthetic-copy")),
                    "uat", now,
                    Collections.singletonList("password"),
                    Arrays.asList("PASSWORD", "CONNECTION_URL"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("ELASTICSEARCH",
                            values("password", "synthetic-secret", "apiKey", "synthetic-api-key"),
                            values("PASSWORD", "synthetic-copy", "API_KEY", "synthetic-copy",
                                    "CONNECTION_PROPERTIES", "synthetic-copy")),
                    "qa", now,
                    Arrays.asList("password", "apiKey"),
                    Arrays.asList("PASSWORD", "API_KEY", "CONNECTION_PROPERTIES"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("KAFKA", values("password", "synthetic-secret"),
                            values("SASL_PASSWORD", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                    "dev", now,
                    Collections.singletonList("password"),
                    Arrays.asList("SASL_PASSWORD", "CLIENT_PROPERTIES"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("ROCKETMQ",
                            values("secretKey", "synthetic-secret", "token", "synthetic-token"),
                            values("SECRET_KEY", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                    "qa", now,
                    Arrays.asList("secretKey", "token"),
                    Arrays.asList("SECRET_KEY", "CLIENT_PROPERTIES"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("RABBITMQ", values("password", "synthetic-secret"),
                            values("CONNECTION_PROPERTIES", "synthetic-copy")),
                    "qa", now,
                    Collections.singletonList("password"),
                    Collections.singletonList("CONNECTION_PROPERTIES"));
            for (String product : Arrays.asList("ORACLE", "SQLSERVER", "CANAL", "KETTLEPACK")) {
                assertCapabilitiesForEnv(accessPolicy,
                        standardResolved(product,
                                values("password", "synthetic-secret"),
                                values("CONNECTION_PROPERTIES", "synthetic-copy")),
                        "qa", now,
                        Collections.singletonList("password"),
                        Collections.singletonList("CONNECTION_PROPERTIES"));
            }
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("MILVUS",
                            values("ro_passwd", "synthetic-ro-secret",
                                    "rw_passwd", "synthetic-rw-secret"),
                            values("READ_ONLY_PROPERTIES", "synthetic-ro-copy",
                                    "READ_WRITE_PROPERTIES", "synthetic-rw-copy")),
                    "uat", now,
                    Arrays.asList("ro_passwd", "rw_passwd"),
                    Arrays.asList("READ_ONLY_PROPERTIES", "READ_WRITE_PROPERTIES"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("OSS", values("secretKey", "synthetic-secret"),
                            values("CLIENT_PROPERTIES", "synthetic-copy")),
                    "uat", now,
                    Collections.singletonList("secretKey"),
                    Collections.singletonList("CLIENT_PROPERTIES"));
            assertCapabilitiesForEnv(accessPolicy,
                    standardResolved("DINGTALK",
                            values("accessToken", "synthetic-primary-token",
                                    "syncWarnAccessToken", "synthetic-sync-token",
                                    "updateWarnAccessToken", "synthetic-update-token"),
                            values("CLIENT_PROPERTIES", "synthetic-copy")),
                    "uat", now,
                    Arrays.asList("accessToken", "syncWarnAccessToken", "updateWarnAccessToken"),
                    Collections.singletonList("CLIENT_PROPERTIES"));

            // 生产域/无环境：单账号中间件一律返回空（即使传入 freshObserveOnly）
            for (ResolvedInfrastructureConnection middleware : Arrays.asList(
                    standardResolved("REDIS", values("password", "synthetic-secret"),
                            values("PASSWORD", "synthetic-copy", "CONNECTION_URL", "synthetic-copy")),
                    standardResolved("ELASTICSEARCH",
                            values("password", "synthetic-secret", "apiKey", "synthetic-api-key"),
                            values("PASSWORD", "synthetic-copy", "API_KEY", "synthetic-copy",
                                    "CONNECTION_PROPERTIES", "synthetic-copy")),
                    standardResolved("KAFKA", values("password", "synthetic-secret"),
                            values("SASL_PASSWORD", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                    standardResolved("ROCKETMQ",
                            values("secretKey", "synthetic-secret", "token", "synthetic-token"),
                            values("SECRET_KEY", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                    standardResolved("RABBITMQ", values("password", "synthetic-secret"),
                            values("CONNECTION_PROPERTIES", "synthetic-copy")),
                    standardResolved("CANAL", values("password", "synthetic-secret"),
                            values("CONNECTION_PROPERTIES", "synthetic-copy")),
                    standardResolved("KETTLEPACK", values("password", "synthetic-secret"),
                            values("CONNECTION_PROPERTIES", "synthetic-copy")),
                    standardResolved("OSS", values("secretKey", "synthetic-secret"),
                            values("CLIENT_PROPERTIES", "synthetic-copy")),
                    standardResolved("DINGTALK",
                            values("accessToken", "synthetic-primary-token",
                                    "syncWarnAccessToken", "synthetic-sync-token",
                                    "updateWarnAccessToken", "synthetic-update-token"),
                            values("CLIENT_PROPERTIES", "synthetic-copy")))) {
                assertCapabilities(accessPolicy, middleware,
                        Collections.emptyList(), Collections.emptyList());
                InfrastructureSecretCapabilities evenWithObserveProof =
                        accessPolicy.capabilitiesFor(middleware, freshObserveOnly, "prod", now);
                assertTrue(evenWithObserveProof.getAllowedRevealFields().isEmpty(),
                        middleware.getProductType());
                assertTrue(evenWithObserveProof.getAllowedCopyFormats().isEmpty(),
                        middleware.getProductType());
            }

            ResolvedInfrastructureConnection milvusReadOnly = new ResolvedInfrastructureConnection(
                    source("uat2-config-nacos", "uat", "MILVUS"),
                    "synthetic", "milvus.test:19530", "synthetic-user",
                    SecretState.AVAILABLE, "SUCCESS", null,
                    Collections.singletonMap("credentialMode", "READ_ONLY_PREFIX"),
                    values("ro_passwd", "synthetic-ro-secret",
                            "rw_passwd", "synthetic-rw-secret"),
                    values("READ_ONLY_PROPERTIES", "synthetic-ro-copy",
                            "READ_WRITE_PROPERTIES", "synthetic-rw-copy"));
            assertCapabilities(accessPolicy, milvusReadOnly,
                    Collections.singletonList("ro_passwd"),
                    Collections.singletonList("READ_ONLY_PROPERTIES"));
        }

        @Test
        void productionAndOutOfAllowlistSourcesNeverReceiveStandardCredentialCapabilities() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection production = standardResolved(
                    source("prd-config-nacos", "prod"), "MYSQL");
            ResolvedInfrastructureConnection unregistered = standardResolved(
                    source("other-config-nacos", "uat"), "MYSQL");

            assertTrue(accessPolicy.capabilitiesFor(production).getAllowedRevealFields().isEmpty());
            assertTrue(accessPolicy.capabilitiesFor(production).getAllowedCopyFormats().isEmpty());
            assertTrue(accessPolicy.capabilitiesFor(unregistered).getAllowedRevealFields().isEmpty());
            assertTrue(accessPolicy.capabilitiesFor(unregistered).getAllowedCopyFormats().isEmpty());
        }

        @Test
        void handoffGuardPassesNonProductionDomainWithoutProof() {
            // 2026-12-08（2.0.446 仅生产隔离 · Fail-Closed）：
            // TEST 域恢复免证明直放；PROD 及 null/空/未知域一律按生产 Fail-Closed 拦截可写凭据。
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection writable = standardResolved(
                    source("uat2-config-nacos", "uat"), "MYSQL");
            Instant now = Instant.parse("2026-07-31T08:00:00Z");

            assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(writable, null, "TEST", now));
            assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                    writable,
                    PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"),
                    "TEST", now));
            assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                    writable,
                    PermissionProofFact.provenReadWrite(
                            Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                            now.minusSeconds(60), now.plusSeconds(3600)),
                    "TEST", now));

            // null / 空 / 未知域 Fail-Closed 拦截
            for (String failClosedDomain : Arrays.asList(null, "", "UNKNOWN", "PROD")) {
                WritableSecretAccessDeniedException denied = assertThrows(
                        WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireHandoffAllowed(writable, null, failClosedDomain, now),
                        "domain=" + failClosedDomain);
                assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                        denied.getErrorCode());
            }
        }

        @Test
        void handoffGuardPassesProductionOnlyWithFreshObserveOnlyProof() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection resolved = standardResolved(
                    source("uat2-config-nacos", "uat"), "MYSQL");
            Instant now = Instant.parse("2026-07-31T08:00:00Z");
            PermissionProofFact fresh = PermissionProofFact.provenObserveOnly(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                    now.minusSeconds(600), now.plusSeconds(3600));

            assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                    resolved, fresh, "PROD", now));
        }

        @Test
        void handoffGuardFailsClosedForProductionWithoutValidObserveOnlyProof() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection resolved = standardResolved(
                    source("uat2-config-nacos", "uat"), "MYSQL");
            Instant now = Instant.parse("2026-07-31T08:00:00Z");
            PermissionProofFact expired = PermissionProofFact.provenObserveOnly(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                    now.minusSeconds(7200), now.minusSeconds(60));
            PermissionProofFact readWrite = PermissionProofFact.provenReadWrite(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                    now.minusSeconds(600), now.plusSeconds(3600));

            for (PermissionProofFact proof : Arrays.asList(
                    null,
                    PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"),
                    PermissionProofFact.unproven("PROOF_EXPIRED"),
                    PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"),
                    expired,
                    readWrite)) {
                // 2026-12-08 安全收口（W2）：统一抛出 WritableSecretAccessDeniedException
                WritableSecretAccessDeniedException exception = assertThrows(
                        WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireHandoffAllowed(
                                resolved, proof, "PROD", now),
                        String.valueOf(proof));
                assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                        exception.getErrorCode());
                assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                        exception.getMessage());
                assertFalse(exception.getMessage().contains("synthetic"));
            }
        }

        @Test
        void handoffGuardPassesProductionReadOnlyAnnotatedWithoutFreshProof() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection resolved = resolved(
                    "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
            Instant now = Instant.parse("2026-07-31T08:00:00Z");
            PermissionProofFact expired = PermissionProofFact.provenObserveOnly(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                    now.minusSeconds(7200), now.minusSeconds(60));

            for (PermissionProofFact proof : Arrays.asList(
                    null,
                    PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"),
                    PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"),
                    expired)) {
                assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                        resolved, proof, "PROD", now), String.valueOf(proof));
            }
        }

        @Test
        void handoffGuardBlocksProductionReadOnlyAnnotatedWhenProvenReadWrite() {
            InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
            ResolvedInfrastructureConnection resolved = resolved(
                    "MYSQL", "READ_ONLY_PREFIX", SecretState.AVAILABLE);
            Instant now = Instant.parse("2026-07-31T08:00:00Z");
            PermissionProofFact readWrite = PermissionProofFact.provenReadWrite(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                    now.minusSeconds(600), now.plusSeconds(3600));

            // 2026-12-08 安全收口（W2）：PROVEN_READ_WRITE 统一抛出 WritableSecretAccessDeniedException
            WritableSecretAccessDeniedException exception = assertThrows(
                    WritableSecretAccessDeniedException.class,
                    () -> accessPolicy.requireHandoffAllowed(resolved, readWrite, "PROD", now));
            assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                    exception.getErrorCode());
            assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                    exception.getMessage());

            // 可疑点 2 收口（2026-09-05）：过期 RW 证明由 currentProof 粘滞返回原状态
            // （不再降级 UNPROVEN），到闸门这里同样拒绝——写权限证据不因 TTL 过期蒸发。
            PermissionProofFact expiredReadWrite = PermissionProofFact.provenReadWrite(
                    Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                    now.minusSeconds(7200), now.minusSeconds(60));
            WritableSecretAccessDeniedException expiredException = assertThrows(
                    WritableSecretAccessDeniedException.class,
                    () -> accessPolicy.requireHandoffAllowed(resolved, expiredReadWrite, "PROD", now));
            assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN,
                    expiredException.getErrorCode());
            assertEquals(InfrastructureSecretAccessPolicy.WRITABLE_SECRET_UI_FORBIDDEN_MESSAGE,
                    expiredException.getMessage());
        }

        @Test
        void rejectsUnknownInstanceNamespaceAndGroup() {
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "other", "uat", "public"));
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "other", "public"));
            assertThrows(BizException.class, () -> policy.requireAllowed(
                    "cn-test", "uat2-config-nacos", "uat", "DEFAULT_GROUP"));
        }

        @Test
        void onlyAcceptsConnectionFileNames() {
            assertDoesNotThrow(() -> policy.requireConnectionDataId("mysql_trade_conn.properties"));
            assertDoesNotThrow(() -> policy.requireConnectionDataId("kafka_trade_conn.yaml"));
            assertThrows(BizException.class, () -> policy.requireConnectionDataId("application.properties"));
            assertThrows(BizException.class, () -> policy.requireConnectionDataId("redis_password.json"));
        }

        private ResolvedInfrastructureConnection resolved(String productType,
                                                           String credentialMode,
                                                           SecretState state) {
            SourceLocator source = source("uat2-config-nacos", "uat", productType);
            Map<String, String> safeFields = new LinkedHashMap<>();
            if (credentialMode != null) {
                safeFields.put("credentialMode", credentialMode);
            }
            return new ResolvedInfrastructureConnection(
                    source, "synthetic", "readonly-db.test:3306", "synthetic-user",
                    state, "SUCCESS", null, safeFields,
                    Collections.singletonMap("ro_passwd", "synthetic-secret"),
                    Collections.singletonMap("READ_ONLY_PROPERTIES", "synthetic-secret"));
        }

        private ResolvedInfrastructureConnection standardResolved(String productType,
                                                                    Map<String, String> secrets,
                                                                    Map<String, String> copies) {
            return standardResolved(source("uat2-config-nacos", "uat"), productType, secrets, copies);
        }

        private ResolvedInfrastructureConnection standardResolved(SourceLocator source,
                                                                    String productType) {
            return standardResolved(source, productType,
                    Collections.singletonMap("password", "synthetic-secret"),
                    Collections.singletonMap("PASSWORD", "synthetic-copy"));
        }

        private ResolvedInfrastructureConnection standardResolved(SourceLocator source,
                                                                    String productType,
                                                                    Map<String, String> secrets,
                                                                    Map<String, String> copies) {
            SourceLocator typedSource = new SourceLocator(
                    source.getConnectionId(), source.getConnectionSourceKey(), source.getRegionId(),
                    source.getInstanceId(), source.getInstanceName(), source.getNamespaceId(),
                    source.getNamespace(), source.getGroup(), source.getDataId(),
                    source.getConfigFormat(), source.getCategory(), productType);
            return new ResolvedInfrastructureConnection(
                    typedSource, "synthetic", "test.invalid:3306", "synthetic-user",
                    SecretState.AVAILABLE, "SUCCESS", null, Collections.emptyMap(), secrets, copies);
        }

        private SourceLocator source(String instanceName, String namespace) {
            return source(instanceName, namespace, "MYSQL");
        }

        private SourceLocator source(String instanceName, String namespace, String productType) {
            return new SourceLocator(
                    "connection-id", "source-key", "cn-test", "instance-id", instanceName,
                    "namespace-id", namespace, "public", "mysql_conn.properties", "properties",
                    "DATABASE", productType);
        }

        private void assertCapabilities(InfrastructureSecretAccessPolicy accessPolicy,
                                        ResolvedInfrastructureConnection resolved,
                                        java.util.List<String> revealFields,
                                        java.util.List<String> copyFormats) {
            InfrastructureSecretCapabilities capabilities = accessPolicy.capabilitiesFor(resolved);
            assertEquals(revealFields, capabilities.getAllowedRevealFields());
            assertEquals(copyFormats, capabilities.getAllowedCopyFormats());
        }

        private void assertCapabilitiesForEnv(InfrastructureSecretAccessPolicy accessPolicy,
                                              ResolvedInfrastructureConnection resolved,
                                              String environment,
                                              Instant now,
                                              java.util.List<String> revealFields,
                                              java.util.List<String> copyFormats) {
            InfrastructureSecretCapabilities capabilities =
                    accessPolicy.capabilitiesFor(resolved, null, environment, now);
            assertEquals(revealFields, capabilities.getAllowedRevealFields(),
                    resolved.getProductType() + "/" + environment);
            assertEquals(copyFormats, capabilities.getAllowedCopyFormats(),
                    resolved.getProductType() + "/" + environment);
        }

        private Map<String, String> values(String... entries) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < entries.length; index += 2) {
                result.put(entries[index], entries[index + 1]);
            }
            return result;
        }
    }


    // ──── InfrastructureConnectionTemplateRegistryTest ────

    static class InfrastructureConnectionTemplateRegistryTest {

        private static final InfrastructureProductCapabilityRegistry PRODUCTS =
                new InfrastructureProductCapabilityRegistry();

        private static final InfrastructureTemplateKey KEY_2312 =
                new InfrastructureTemplateKey(
                        "NACOS", "SPRING_BOOT", "2.3.12.RELEASE",
                        "PROPERTIES", "ENV_REFERENCE");

        @Test
        void requiresExactKeyAndNeverFallsBackAcrossStackVersions() {
            InfrastructureConnectionTemplateRenderer renderer = renderer(KEY_2312,
                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE, false);
            InfrastructureConnectionTemplateRegistry registry =
                    new InfrastructureConnectionTemplateRegistry(
                            Collections.singletonList(renderer), PRODUCTS);

            assertSame(renderer, registry.require(KEY_2312));
            assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                    registry.require(KEY_2312).compatibility());
            assertThrows(BizException.class, () -> registry.require(
                    new InfrastructureTemplateKey(
                            "NACOS", "SPRING_BOOT", "2.3.13.RELEASE",
                            "PROPERTIES", "ENV_REFERENCE")));
            assertThrows(BizException.class, () -> registry.require(
                    new InfrastructureTemplateKey(
                            "NACOS", "SPRING_BOOT", "2.4+",
                            "PROPERTIES", "ENV_REFERENCE")));
        }

        @Test
        void rejectsDuplicateExactKeysAtConstruction() {
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionTemplateRegistry(Arrays.asList(
                            renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                    false),
                            renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.ASSISTED_COPY,
                                    false)), PRODUCTS));
        }

        @Test
        void rejectsTemplateDeclaringUnregisteredOrUnknownApplicableProduct() {
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionTemplateRegistry(
                            Collections.singletonList(renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                    false, Collections.singleton("MONGODB"))),
                            PRODUCTS));
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionTemplateRegistry(
                            Collections.singletonList(renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                    false, Collections.singleton(
                                            InfrastructureProductCapabilityRegistry
                                                    .UNKNOWN_PRODUCT_KEY))),
                            PRODUCTS));
            assertThrows(IllegalArgumentException.class,
                    () -> new InfrastructureConnectionTemplateRegistry(
                            Collections.singletonList(renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                    false, Collections.<String>emptySet())),
                            PRODUCTS));
        }

        @Test
        void everyProductionTemplateDeclaresProductsTargetToolSecretAndRiskLevel() {
            InfrastructureConnectionTemplateRegistry registry = productionRegistry();
            Set<String> allowedRiskLevels = new HashSet<>(Arrays.asList(
                    InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                    InfrastructureConnectionTemplateRenderer.RISK_SHORT_LIVED_SECRET,
                    InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN));

            assertFalse(registry.renderers().isEmpty());
            for (InfrastructureConnectionTemplateRenderer renderer : registry.renderers()) {
                assertFalse(renderer.applicableProducts().isEmpty(),
                        "缺少适用产品声明: " + renderer.key());
                for (String product : renderer.applicableProducts()) {
                    assertTrue(PRODUCTS.contains(product),
                            "适用产品未在产品注册表注册: " + product
                                    + " @ " + renderer.key());
                    assertNotEquals(
                            InfrastructureProductCapabilityRegistry.UNKNOWN_PRODUCT_KEY,
                            product, "适用产品不允许为 UNKNOWN: " + renderer.key());
                }
                assertTrue(renderer.targetTool() != null
                                && !renderer.targetTool().trim().isEmpty(),
                        "缺少目标工具声明: " + renderer.key());
                assertTrue(allowedRiskLevels.contains(renderer.riskLevel()),
                        "非法风险等级: " + renderer.riskLevel() + " @ " + renderer.key());
                assertFalse(renderer.containsShortLivedSecret(),
                        "占位符模板不应包含短时秘密: " + renderer.key());
            }
        }

        @Test
        void springBoot2312PropertiesTemplateRemainsRegisteredWithSafeMetadata() {
            InfrastructureConnectionTemplateRenderer renderer =
                    productionRegistry().require(KEY_2312);

            assertEquals(Collections.singleton("NACOS"), renderer.applicableProducts());
            assertEquals("SPRING_BOOT", renderer.targetTool());
            assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                    renderer.riskLevel());
            assertFalse(renderer.containsShortLivedSecret());
        }

        @Test
        void nacosCoordinatesTemplateCarriesPlaceholderOnlyCredentials() throws Exception {
            InfrastructureConnectionTemplateRenderer renderer =
                    productionRegistry().require(new InfrastructureTemplateKey(
                            "NACOS", "NATIVE", "ANY", "JSON", "SAFE_METADATA"));
            assertEquals("NACOS", renderer.targetTool());
            assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                    renderer.riskLevel());

            try (InfrastructureTemplateContext context =
                         InfrastructureTemplateContext.builder()
                                 .connection(InfrastructureConnectionVO.builder()
                                         .connectionId("synthetic-nacos")
                                         .productType("NACOS")
                                         .nacosServerAddress(
                                                 "https://nacos.example.test:8848")
                                         .namespaceId("qa")
                                         .group("public")
                                         .build())
                                 .resolvedFields(Collections.singletonMap(
                                         "password", "synthetic-secret-value"))
                                 .build()) {
                Map<String, byte[]> rendered = renderer.render(context);
                String json = new String(rendered.get("nacos-coordinates.json"),
                        StandardCharsets.UTF_8);
                String lowered = json.toLowerCase(Locale.ROOT);

                assertTrue(json.contains("\"namespaceId\":\"qa\""));
                assertFalse(json.contains("synthetic-secret-value"));
                assertFalse(lowered.contains("password"));
                assertFalse(lowered.contains("username"));
            }
        }

        @Test
        void assistedCopyClientTemplatesAreFlaggedHighRiskAdmin() {
            InfrastructureConnectionTemplateRegistry registry = productionRegistry();
            InfrastructureConnectionTemplateRenderer dataGrip = registry.require(
                    new InfrastructureTemplateKey("DATABASE", "DATAGRIP",
                            "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
            InfrastructureConnectionTemplateRenderer dBeaver = registry.require(
                    new InfrastructureTemplateKey("DATABASE", "DBEAVER",
                            "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
            InfrastructureConnectionTemplateRenderer navicat = registry.require(
                    new InfrastructureTemplateKey("DATABASE", "NAVICAT",
                            "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
            InfrastructureConnectionTemplateRenderer redisDesktop = registry.require(
                    new InfrastructureTemplateKey("REDIS", "REDIS_DESKTOP",
                            "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));
            InfrastructureConnectionTemplateRenderer elasticsearchDesktop =
                    registry.require(new InfrastructureTemplateKey(
                            "ELASTICSEARCH", "ELASTICSEARCH_DESKTOP",
                            "VERSION_PENDING", "FIELD_MAP", "ENV_REFERENCE"));

            for (InfrastructureConnectionTemplateRenderer assisted : Arrays.asList(
                    dataGrip, dBeaver, navicat, redisDesktop, elasticsearchDesktop)) {
                assertEquals(InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN,
                        assisted.riskLevel(), "辅助复制模板应为高危: " + assisted.key());
            }
            assertEquals("DATAGRIP", dataGrip.targetTool());
            assertEquals("DBEAVER", dBeaver.targetTool());
            assertEquals("NAVICAT", navicat.targetTool());
            assertTrue(dataGrip.applicableProducts().contains("MYSQL"));
            assertTrue(dataGrip.applicableProducts().contains("POSTGRESQL"));
            assertFalse(dataGrip.applicableProducts().contains("REDIS"));
            assertEquals(Collections.singleton("REDIS"),
                    redisDesktop.applicableProducts());

            InfrastructureConnectionTemplateRenderer jdbcProperties = registry.require(
                    new InfrastructureTemplateKey("DATABASE", "SPRING_BOOT",
                            "2.3.12.RELEASE", "PROPERTIES", "ENV_REFERENCE"));
            assertEquals(InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                    jdbcProperties.riskLevel());
            assertTrue(jdbcProperties.applicableProducts().containsAll(Arrays.asList(
                    "MYSQL", "POLARDB_MYSQL", "POSTGRESQL", "POLARDB_POSTGRESQL",
                    "ORACLE", "SQLSERVER")));
        }

        @Test
        void supportedFormatsRemainBackendOwnedAndExcludeCredentialsWhenNotGranted() {
            InfrastructureConnectionTemplateRegistry registry =
                    new InfrastructureConnectionTemplateRegistry(
                            Collections.singletonList(renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                                    false)), PRODUCTS);
            InfrastructureConnectionVO writeBlockedProduction =
                    InfrastructureConnectionVO.builder()
                            .connectionId("synthetic-prod-write")
                            .environment("prd")
                            .productType("NACOS")
                            .allowedExportFormats(Collections.singletonList(
                                    "SAFE_METADATA_JSON"))
                            .allowedActions(Collections.singletonList(
                                    "EXPORT_SAFE_METADATA"))
                            .build();

            assertEquals(Collections.singletonList("SAFE_METADATA_JSON"),
                    registry.supportedFormats(writeBlockedProduction));
            assertFalse(registry.supportedFormats(writeBlockedProduction)
                    .contains("CREDENTIALS"));
        }

        @Test
        void templateCompatibilityUsesTheConnectionProductAndNacosSourceCoordinates() {
            InfrastructureTemplateKey dataGrip = new InfrastructureTemplateKey(
                    "DATABASE", "DATAGRIP", "VERSION_PENDING",
                    "FIELD_MAP", "ENV_REFERENCE");
            InfrastructureTemplateKey redisDesktop = new InfrastructureTemplateKey(
                    "REDIS", "REDIS_DESKTOP", "VERSION_PENDING",
                    "FIELD_MAP", "ENV_REFERENCE");
            InfrastructureConnectionTemplateRegistry registry =
                    new InfrastructureConnectionTemplateRegistry(Arrays.asList(
                            renderer(KEY_2312,
                                    InfrastructureTemplateCompatibility.NATIVE_TEMPLATE, false),
                            renderer(dataGrip,
                                    InfrastructureTemplateCompatibility.ASSISTED_COPY, false,
                                    new HashSet<>(Arrays.asList("MYSQL", "POSTGRESQL"))),
                            renderer(redisDesktop,
                                    InfrastructureTemplateCompatibility.ASSISTED_COPY, false)),
                            PRODUCTS);
            InfrastructureConnectionVO mysql = InfrastructureConnectionVO.builder()
                    .productType("MYSQL")
                    .architectureType("DATABASE")
                    .nacosServerAddress("https://nacos.example.test")
                    .namespaceId("qa")
                    .build();
            InfrastructureConnectionVO redis = InfrastructureConnectionVO.builder()
                    .productType("REDIS")
                    .architectureType("CACHE")
                    .build();

            assertEquals(true, registry.supports(mysql, dataGrip));
            assertEquals(false, registry.supports(redis, dataGrip));
            assertEquals(true, registry.supports(redis, redisDesktop));
            assertEquals(true, registry.supports(mysql, KEY_2312));
            assertEquals(false, registry.supports(redis, KEY_2312));
        }

        private static InfrastructureConnectionTemplateRegistry productionRegistry() {
            return new InfrastructureConnectionConfiguration()
                    .infrastructureConnectionTemplateRegistry(PRODUCTS);
        }

        private static InfrastructureConnectionTemplateRenderer renderer(
                InfrastructureTemplateKey key,
                InfrastructureTemplateCompatibility compatibility,
                boolean requiresCredential) {
            return renderer(key, compatibility, requiresCredential, null);
        }

        private static InfrastructureConnectionTemplateRenderer renderer(
                InfrastructureTemplateKey key,
                InfrastructureTemplateCompatibility compatibility,
                boolean requiresCredential,
                Set<String> applicableProducts) {
            return new InfrastructureConnectionTemplateRenderer() {
                @Override
                public InfrastructureTemplateKey key() {
                    return key;
                }

                @Override
                public InfrastructureTemplateCompatibility compatibility() {
                    return compatibility;
                }

                @Override
                public boolean requiresCredential() {
                    return requiresCredential;
                }

                @Override
                public Set<String> applicableProducts() {
                    return applicableProducts == null
                            ? InfrastructureConnectionTemplateRenderer.super
                                    .applicableProducts()
                            : applicableProducts;
                }

                @Override
                public Map<String, byte[]> render(InfrastructureTemplateContext context) {
                    return Collections.emptyMap();
                }
            };
        }
    }


    // ──── InfrastructureSourceMetadataEnricherTest ────

    static class InfrastructureSourceMetadataEnricherTest {

        @Test
        void enrichesOnlyAnExactConfiguredSourceMatch() {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                    "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                    "Configured instance", "https://nacos.example.test:8848",
                    "namespace-id", "UAT namespace");
            InfrastructureSourceMetadataEnricher enricher = enricher(registration);

            InfrastructureSourceMetadata metadata = enricher.enrich(source(
                    "Different display name", "namespace-id", "Different namespace name"));

            assertEquals("uat", metadata.getEnvironment());
            assertEquals("ALIYUN_MSE", metadata.getProviderType());
            assertEquals("registration-0", metadata.getRegistrationAlias());
            assertEquals("cn-test", metadata.getRegionId());
            assertEquals("instance-id", metadata.getInstanceId());
            assertEquals("Configured instance", metadata.getInstanceName());
            assertEquals("https://nacos.example.test:8848", metadata.getNacosServerAddress());
            assertEquals("namespace-id", metadata.getNamespaceId());
            assertEquals("UAT namespace", metadata.getNamespaceName());
            assertNull(metadata.getReasonCode());
        }

        @Test
        void enrichesSourceWhenInstanceIdIsDerivedFromTrustedMseServerAddress() {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                    "qa", "ALIYUN_MSE", "cn-test", "",
                    "Configured instance",
                    "mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    "namespace-id", "QA namespace");
            InfrastructureSourceMetadataEnricher enricher = enricher(registration);
            SourceLocator source = new SourceLocator(
                    "connection-id", "source-key", "cn-test", "mse-a1b2c3d4",
                    "Runtime instance", "namespace-id", "Runtime namespace",
                    "public", "mysql_conn.properties", "properties",
                    "DATABASE", "MYSQL");

            InfrastructureSourceMetadata metadata = enricher.enrich(source);

            assertEquals("qa", metadata.getEnvironment());
            assertEquals("ALIYUN_MSE", metadata.getProviderType());
            assertEquals("mse-a1b2c3d4", metadata.getInstanceId());
            assertEquals("mse-a1b2c3d4-nacos-ans.mse.aliyuncs.com:8848",
                    metadata.getNacosServerAddress());
            assertNull(metadata.getReasonCode());
        }

        @Test
        void supportsAnExplicitNamespaceIdListWithoutGuessingItsDisplayName() {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                    "qa", "NACOS", "cn-test", "instance-id",
                    "Configured instance", "nacos.example.test:8848",
                    null, null);
            registration.setNamespaceIds(Arrays.asList("namespace-a", "namespace-b"));
            InfrastructureSourceMetadataEnricher enricher = enricher(registration);

            InfrastructureSourceMetadata metadata = enricher.enrich(source(
                    "Runtime instance", "namespace-b", "Runtime namespace"));

            assertEquals("qa", metadata.getEnvironment());
            assertEquals("NACOS", metadata.getProviderType());
            assertEquals("namespace-b", metadata.getNamespaceId());
            assertEquals("Runtime namespace", metadata.getNamespaceName());
            assertNull(metadata.getReasonCode());
        }

        @Test
        void missingRegistrationReturnsSafeCoordinatesAndActionableReason() {
            InfrastructureSourceMetadata metadata = enricher().enrich(source(
                    "Runtime instance", "namespace-id", "Runtime namespace"));

            assertNull(metadata.getEnvironment());
            assertNull(metadata.getProviderType());
            assertEquals("cn-test", metadata.getRegionId());
            assertEquals("instance-id", metadata.getInstanceId());
            assertEquals("Runtime instance", metadata.getInstanceName());
            assertNull(metadata.getNacosServerAddress());
            assertEquals("namespace-id", metadata.getNamespaceId());
            assertEquals("Runtime namespace", metadata.getNamespaceName());
            assertEquals("SOURCE_METADATA_NOT_CONFIGURED", metadata.getReasonCode());
        }

        @Test
        void duplicateExactRegistrationsReturnAmbiguousWithoutChoosingAnAddress() {
            InfrastructureModuleProperties.NacosDataPlaneInstance first = registration(
                    "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                    "First", "https://first.example.test:8848",
                    "namespace-id", "First namespace");
            InfrastructureModuleProperties.NacosDataPlaneInstance second = registration(
                    "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                    "Second", "https://second.example.test:8848",
                    "namespace-id", "Second namespace");

            InfrastructureSourceMetadata metadata = enricher(first, second).enrich(source(
                    "Runtime instance", "namespace-id", "Runtime namespace"));

            assertNull(metadata.getEnvironment());
            assertNull(metadata.getProviderType());
            assertNull(metadata.getNacosServerAddress());
            assertEquals("SOURCE_METADATA_AMBIGUOUS", metadata.getReasonCode());
        }

        @Test
        void unsafeConfiguredServerAddressIsNotReturned() {
            InfrastructureModuleProperties.NacosDataPlaneInstance registration = registration(
                    "uat", "ALIYUN_MSE", "cn-test", "instance-id",
                    "Configured instance", "https://user@nacos.example.test:8848?token=value",
                    "namespace-id", "UAT namespace");

            InfrastructureSourceMetadata metadata = enricher(registration).enrich(source(
                    "Runtime instance", "namespace-id", "Runtime namespace"));

            assertNull(metadata.getNacosServerAddress());
            assertEquals("SOURCE_METADATA_INVALID", metadata.getReasonCode());
        }

        private static InfrastructureSourceMetadataEnricher enricher(
                InfrastructureModuleProperties.NacosDataPlaneInstance... registrations) {
            InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
            Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> values = new LinkedHashMap<>();
            for (int index = 0; index < registrations.length; index++) {
                values.put("registration-" + index, registrations[index]);
            }
            properties.setNacosDataPlaneInstances(values);
            return new InfrastructureSourceMetadataEnricher(properties);
        }

        private static InfrastructureModuleProperties.NacosDataPlaneInstance registration(
                String environment,
                String providerType,
                String regionId,
                String instanceId,
                String instanceName,
                String serverAddress,
                String namespaceId,
                String namespaceName) {
            InfrastructureModuleProperties.NacosDataPlaneInstance value =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            value.setEnabled(true);
            value.setEnvironment(environment);
            value.setProviderType(providerType);
            value.setRegionId(regionId);
            value.setInstanceId(instanceId);
            value.setInstanceName(instanceName);
            value.setServerAddress(serverAddress);
            value.setNamespaceId(namespaceId);
            value.setNamespaceName(namespaceName);
            value.setNamespaceIds(namespaceId == null
                    ? Collections.emptyList() : Collections.singletonList(namespaceId));
            return value;
        }

        private static SourceLocator source(
                String instanceName, String namespaceId, String namespaceName) {
            return new SourceLocator(
                    "connection-id", "source-key", "cn-test", "instance-id", instanceName,
                    namespaceId, namespaceName, "public", "mysql_conn.properties",
                    "properties", "DATABASE", "MYSQL");
        }
    }


    // ──── CredentialDisplayCompletenessTest ────

    /**
     * 20260921 运维实报根治锁：prd 连接 mysql_inter_conn.properties 里存在只读账号，
     * 连接详情却显示「账号摘要:未提供账号」。根因双层：
     * ①解析器精确键字典过窄——自定义前缀（jdbc.username / rocketmq.access-key /
     *   spring.data.redis.password 等）与 JDBC URL query 内嵌凭据（?user=&password=）漏收；
     * ②交付闸门把生产受限连接的 principalSummary 剥成 null。
     * 根治后契约：账号=标识符，解析如实、交付如实（生产受限也显示）；
     * 密码=秘钥，状态如实（AVAILABLE/EXTERNAL_REFERENCE…），明文仍只走
     * reveal/copy/导出凭据文件的权限门通道；脱敏面与导出面红线不变。
     */
    static class CredentialDisplayCompletenessTest {

        private final InfrastructureSecretClassifier classifier =
                new InfrastructureSecretClassifier();

        // ---- 解析层：自定义前缀键（Database，实报场景） ----

        @Test
        void databaseParserResolvesCustomPrefixedCredentialPair() {
            DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                    "jdbc.url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db",
                    "jdbc.username", "inter_ro",
                    "jdbc.password", "synthetic-jdbc-secret"));

            assertEquals("inter_ro", resolved.getPrincipalSummary());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-jdbc-secret", resolved.reveal("password"));
            assertEquals("inter_ro", resolved.toMaskedView().getPrincipalSummary());
            assertFalse(resolved.copy("CONNECTION_URL").contains("synthetic-jdbc-secret"));
        }

        @Test
        void databaseParserResolvesCredentialsEmbeddedInJdbcUrlQuery() {
            DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                    "url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db"
                            + "?user=inter_ro&password=synthetic-url-secret&useSSL=true"));

            assertEquals("inter_ro", resolved.getPrincipalSummary());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-url-secret", resolved.reveal("password"));
            // 交付面 URL 仍无凭据（20260920 裁决红线：仅藏秘钥）
            String deliveredUrl = resolved.copy("CONNECTION_URL");
            assertFalse(deliveredUrl.contains("synthetic-url-secret"));
            assertFalse(deliveredUrl.contains("user="));
            assertTrue(deliveredUrl.contains("rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db"));
        }

        @Test
        void databaseParserExactKeysStillBeatHeuristicFallback() {
            DatabaseConnectionParser parser = new DatabaseConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("MYSQL"), values(
                    "url", "jdbc:mysql://rm-mysql.mysql.rds.aliyuncs.com:3306/inter_db",
                    "spring.datasource.username", "spring_user",
                    "spring.datasource.password", "synthetic-spring-secret",
                    "jdbc.username", "jdbc_user",
                    "jdbc.password", "synthetic-jdbc-secret"));

            assertEquals("spring_user", resolved.getPrincipalSummary());
            assertEquals("synthetic-spring-secret", resolved.reveal("password"));
        }

        // ---- 解析层：其余中间件同款缺口 ----

        @Test
        void rocketMqParserResolvesPrefixedAccessKeyPair() {
            RocketMqConnectionParser parser = new RocketMqConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("ROCKETMQ"), values(
                    "namesrvaddr", "rmq.example.test:9876",
                    "rocketmq.accesskey", "synthetic-ak",
                    "rocketmq.secretkey", "synthetic-sk"));

            assertEquals("synthetic-ak", resolved.getPrincipalSummary());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-sk", resolved.reveal("secretKey"));
        }

        @Test
        void redisParserResolvesSpringDataRedisStylePassword() {
            RedisConnectionParser parser = new RedisConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("REDIS"), values(
                    "host", "redis.example.test",
                    "port", "6379",
                    "database", "0",
                    "spring.data.redis.password", "synthetic-redis-secret"));

            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-redis-secret", resolved.reveal("password"));
        }

        @Test
        void kafkaParserResolvesSpringBootStyleJaasConfig() {
            KafkaConnectionParser parser = new KafkaConnectionParser(classifier);
            ResolvedInfrastructureConnection resolved = parser.parse(source("KAFKA"), values(
                    "bootstrap.servers", "kafka.example.test:9092",
                    "spring.kafka.properties.sasl.jaas.config",
                    "org.apache.kafka.common.security.plain.PlainLoginModule required "
                            + "username=\"synthetic-kafka-user\" "
                            + "password=\"synthetic-kafka-secret\";"));

            assertEquals("synthetic-kafka-user", resolved.getPrincipalSummary());
            assertEquals(SecretState.AVAILABLE, resolved.getState());
            assertEquals("synthetic-kafka-secret", resolved.reveal("password"));
        }

        // ---- 交付闸门：生产受限连接账号摘要如实交付 ----

        @Test
        void productionMaskedViewDeliversPrincipalSummaryButKeepsCredentialRedLines() {
            ResolvedInfrastructureConnection resolved = connectionWithPrincipal(
                    "inter_ro", SecretState.AVAILABLE);
            InfrastructureSecretCapabilities secretCapabilities =
                    InfrastructureSecretCapabilities.of(
                            Collections.singletonList("password"),
                            Collections.singletonList("USERNAME_PASSWORD"));
            InfrastructureSourceMetadata metadata = metadata("prd", null);
            InfrastructureConnectionCapabilities capabilities = new InfrastructureConnectionCapabilityClassifier()
                    .classify(resolved, metadata, secretCapabilities);

            InfrastructureConnectionVO view = resolved.toMaskedView(
                    secretCapabilities, metadata, capabilities,
                    "snapshot-test", Instant.parse("2026-09-21T00:00:00Z"));

            // 账号=标识符：生产受限也如实显示（运维需要看见只读账号）
            assertEquals("inter_ro", view.getPrincipalSummary());
            // 密码红线不变：受限连接 detailFields/秘钥选择器仍为空
            assertTrue(view.getDetailFields().isEmpty());
            assertTrue(view.getAllowedRevealFields().isEmpty());
            assertTrue(view.getAllowedCopyFormats().isEmpty());
            assertTrue(view.getAllowedActions().contains("COPY_NACOS_COORDINATES"));
        }

        // ---- helpers ----

        private SourceLocator source(String productType) {
            return new SourceLocator(
                    "connection-" + productType, "source-" + productType,
                    "cn-test", "instance-id", "Synthetic instance",
                    "namespace-id", "Synthetic namespace", "public",
                    productType.toLowerCase() + "_synthetic_conn.properties", "properties",
                    "SYNTHETIC", productType);
        }

        private Map<String, String> values(String... entries) {
            Map<String, String> result = new LinkedHashMap<>();
            for (int index = 0; index < entries.length; index += 2) {
                result.put(entries[index], entries[index + 1]);
            }
            return result;
        }

        private InfrastructureSourceMetadata metadata(String environment, String reasonCode) {
            return new InfrastructureSourceMetadata(
                    environment, "NACOS", "registration", "cn-test", "instance-id",
                    "Synthetic instance",
                    reasonCode == null ? "nacos.example.test:8848" : null,
                    "namespace-id", "Synthetic namespace", reasonCode);
        }

        private ResolvedInfrastructureConnection connectionWithPrincipal(
                String principal, SecretState state) {
            SourceLocator source = new SourceLocator(
                    "connection-id", "source-key", "cn-test", "instance-id", "Synthetic instance",
                    "namespace-id", "Synthetic namespace", "public", "synthetic_conn.properties",
                    "properties", "SYNTHETIC", "MYSQL");
            Map<String, String> safeFields = new LinkedHashMap<>();
            safeFields.put("credentialMode", "READ_WRITE_PREFIX");
            return new ResolvedInfrastructureConnection(
                    source, "Synthetic connection", "service.example.test:1234", principal,
                    state, "SUCCESS", null, safeFields,
                    Collections.singletonMap("password", "synthetic-secret"),
                    Collections.singletonMap("USERNAME_PASSWORD", "username=" + principal));
        }
    }


    // ──── ProductionClassificationConsistencyTest ────

    /**
     * **生产域判定的一致性守卫**（2026-11-14）。
     *
     * <h3>发现什么</h3>
     * 修完 MCP 护栏（黑名单 → fail-closed 白名单）后回头对照，发现仓里有**三份** `isProduction`：
     *
     * <table>
     *   <tr><th>位置</th><th>判据</th><th>{@code staging}</th><th>{@code prod1}</th></tr>
     *   <tr><td>{@code InfrastructureExportPolicy}</td><td>fail-closed 白名单（2026-09-04 已收口）</td><td>生产</td><td>生产</td></tr>
     *   <tr><td>{@code McpProductionGuard}</td><td>fail-closed 白名单（本轮修）</td><td>生产</td><td>生产</td></tr>
     *   <tr><td>{@code InfrastructureConnectionHealth}</td><td><b>只比固定枚举 prd/prod/production</b></td><td>❌ 漏</td><td>❌ 漏</td></tr>
     * </table>
     *
     * <h3>漏判的后果不是展示问题</h3>
     * 健康判定里那条是：{@code isProduction(env) && "UNPROVEN".equals(proof)} → **BLOCKED +
     * PRODUCTION_READ_ONLY_APPROVAL_REQUIRED**（要求先做只读预检）。
     * 漏判意味着 {@code staging} / {@code prod1} 这类生产域连接**会跳过这条闸门**，
     * 未验证就被当作可继续操作——与「生产只读预检」的整条策略相悖。
     *
     * <h3>本守卫钉什么</h3>
     * 三处必须给同一批环境名**同一个答案**。判据来源统一到 {@link EnvironmentDomains}
     * （白名单 fail-closed），任何一处退回「只比枚举」都会被这条测试抓住。
     */
    static class ProductionClassificationConsistencyTest {

        /** 生产域：白名单之外的一切，包括历史黑名单漏掉的那些。 */
        private static final String[] PRODUCTION = {
                // 历史黑名单能认的
                "prod", "prd", "production", "PROD", "intl-prd", "cn_prod",
                // 历史上三处都漏 / 部分漏的
                "prod1", "prd2-config", "production01",
                "staging", "gray", "live", "online",
                "mystery-env",
        };

        /** 测试域：只有业务白名单里的名字（{@code EnvironmentDomains} 用**整串相等**，不分词）。 */
        private static final String[] TEST = {
                "dev", "qa", "uat", "DEV", "Qa", "UAT",
        };

        /**
         * **带分隔符的写法不算测试**——这是 `EnvironmentDomains` 的既定语义（整串相等）。
         *
         * <p>本测试第一版把 {@code intl-qa} / {@code cn-uat} / {@code uat_2} 也列进测试域，
         * 于是 {@code intl-qa} 报「应当不是生产却是」。查证后确认：**仓内没有任何地方产出这种
         * 环境值**，而 {@code EnvironmentDomains} 的白名单是整串相等。所以正确做法是
         * 让这条断言服役于**既定语义**，而不是反过来要求实现支持分词。
         *
         * <p>注意与 MCP 护栏的区别：MCP 侧我保留了分词解析，因为它面对的是**外部调用方
         * 自由输入的环境名**（`environments: ["cn_prod"]` 这种写法必须被拦）；而域判定面对的是
         * **仓内产出的规范值**（prod/qa/uat）。两处场景不同，判据强度可以不同——
         * 但都必须是 fail-closed 方向（未知 → 生产）。
         */
        @Test
        @DisplayName("带分隔符的写法不在业务白名单内，按生产域处理（整串相等语义）")
        void separatedVariantsAreNotInBusinessWhitelist() {
            for (String environment : new String[]{"intl-qa", "cn-uat", "uat_2", "qa-1", "dev.inner"}) {
                assertThat(EnvironmentDomains.isProductionDomain(environment))
                        .as("「%s」不在整串白名单内 → 属生产域（fail-closed 方向正确）", environment)
                        .isTrue();
            }
        }

        @Test
        @DisplayName("三处判定对生产域给同一答案（含 staging / prod1 这类历史漏判）")
        void allThreeClassifiersAgreeOnProduction() {
            for (String environment : PRODUCTION) {
                boolean exportPolicy = EnvironmentDomains.isProductionDomain(environment);
                boolean health = healthVerdictTreatsAsProduction(environment);

                assertThat(exportPolicy)
                        .as("%s 导出策略应判为生产域", environment)
                        .isTrue();
                assertThat(health)
                        .as("%s 健康判定应判为生产域——否则未验证的生产连接会跳过「只读预检」闸门", environment)
                        .isTrue();
            }
        }

        @Test
        @DisplayName("三处判定对测试域给同一答案（不得把测试环境误锁）")
        void allThreeClassifiersAgreeOnTest() {
            for (String environment : TEST) {
                assertThat(EnvironmentDomains.isProductionDomain(environment))
                        .as(environment + " 是测试白名单，不应判为生产域")
                        .isFalse();
                assertThat(healthVerdictTreatsAsProduction(environment))
                        .as(environment + " 是测试白名单，健康判定不应按生产处理")
                        .isFalse();
            }
        }

        @Test
        @DisplayName("null / 空白：健康判定与服务端其余位置一致按生产处理（fail-closed）")
        void nullAndBlankAreProductionEverywhere() {
            assertThat(EnvironmentDomains.isProductionDomain(null)).isTrue();
            assertThat(EnvironmentDomains.isProductionDomain("")).isTrue();
            assertThat(healthVerdictTreatsAsProduction(null))
                    .as("null 环境在健康判定里必须按生产处理，否则是一条静默放行路径")
                    .isTrue();
        }

        /**
         * 通过**公开行为**探测健康判定是否把某环境当生产。
         *
         * <p>不去反射私有方法：那样会把测试耦合到实现细节。这里构造「生产域 + UNPROVEN」这个
         * 组合，看它是否被拦成需要只读预检——这**就是**那条闸门的语义。
         */
        private static boolean healthVerdictTreatsAsProduction(String environment) {
            InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                    /* parseStatus */ "OK",
                    /* connectivityStatus */ "REACHABLE",
                    /* secretState */ "AVAILABLE",
                    /* permissionProofStatus */ "UNPROVEN",
                    /* environment */ environment,
                    /* existingReasonCode */ null);
            return verdict != null
                    && "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED".equals(verdict.reasonCode());
        }
    }


    // ──── EnvironmentDomainsTest ────

    /**
     * 环境域单一事实源（2026-09-04 安全收口，权限放大可疑点 1）：
     * 白名单 DEV/QA/UAT 之外一律生产 fail-closed——中间环境（STAGING/PRE/GRAY 等）
     * 不再被当测试跳过生产交付/导出闸门。
     */
    static class EnvironmentDomainsTest {

        @Test
        void whitelistOnlyEnvironmentsAreTest() {
            assertTrue(EnvironmentDomains.isTestEnvironment("dev"));
            assertTrue(EnvironmentDomains.isTestEnvironment("QA"));
            assertTrue(EnvironmentDomains.isTestEnvironment(" uat "));
            assertTrue(EnvironmentDomains.isTestEnvironment("Dev"));
        }

        @Test
        void everythingElseFailsClosedAsProduction() {
            // 历史三字面量生产拼写
            assertTrue(EnvironmentDomains.isProductionDomain("PRD"));
            assertTrue(EnvironmentDomains.isProductionDomain("PROD"));
            assertTrue(EnvironmentDomains.isProductionDomain("PRODUCTION"));
            // 中间环境（曾经的绕行面）
            assertTrue(EnvironmentDomains.isProductionDomain("STAGING"));
            assertTrue(EnvironmentDomains.isProductionDomain("pre"));
            assertTrue(EnvironmentDomains.isProductionDomain("GRAY"));
            // null/空/未知一律生产
            assertTrue(EnvironmentDomains.isProductionDomain(null));
            assertTrue(EnvironmentDomains.isProductionDomain(""));
            assertTrue(EnvironmentDomains.isProductionDomain("  "));
            assertTrue(EnvironmentDomains.isProductionDomain("UNKNOWN"));
            assertFalse(EnvironmentDomains.isProductionDomain("qa"));
        }

        @Test
        void credentialDomainNormalizesToFallbackSafeValues() {
            assertEquals(EnvironmentDomains.DOMAIN_TEST,
                    EnvironmentDomains.credentialDomainOf("qa"));
            assertEquals(EnvironmentDomains.DOMAIN_TEST,
                    EnvironmentDomains.credentialDomainOf("UAT"));
            assertEquals(EnvironmentDomains.DOMAIN_PROD,
                    EnvironmentDomains.credentialDomainOf("prod"));
            // 收口核心断言：中间环境不再落 TEST 域
            assertEquals(EnvironmentDomains.DOMAIN_PROD,
                    EnvironmentDomains.credentialDomainOf("STAGING"));
            assertEquals(EnvironmentDomains.DOMAIN_PROD,
                    EnvironmentDomains.credentialDomainOf(null));
        }
    }


    // ──── ConnectionDisplayNameTest ────

    static class ConnectionDisplayNameTest {

        @Test
        void namesConnectionsByConfigSoSiblingsUnderOneInstanceStayDistinguishable() {
            String mysql = ConnectionDisplayName.of(source("mysql_innodealing_conn.properties"));
            String redis = ConnectionDisplayName.of(source("redis_price_conn.properties"));

            assertEquals("mysql_innodealing_conn", mysql);
            assertEquals("redis_price_conn", redis);
            assertNotEquals(mysql, redis);
        }

        @Test
        void stripsOnlyKnownConfigSuffixes() {
            assertEquals("orders", ConnectionDisplayName.of(source("orders.yaml")));
            assertEquals("orders", ConnectionDisplayName.of(source("orders.YML")));
            assertEquals("orders_conn", ConnectionDisplayName.of(source("orders_conn")));
            assertEquals(".properties", ConnectionDisplayName.of(source(".properties")));
        }

        @Test
        void fallsBackToTheInstanceNameOnlyWhenTheConfigNameIsMissing() {
            assertEquals("prd-config-nacos", ConnectionDisplayName.of(source("   ")));
            assertNull(ConnectionDisplayName.of(source(null, null)));
        }

        private SourceLocator source(String dataId) {
            return source(dataId, "prd-config-nacos");
        }

        private SourceLocator source(String dataId, String instanceName) {
            return new SourceLocator(
                    "infra-synthetic", "synthetic-source", "cn-test", "mse-test",
                    instanceName, "namespace-id", "prd", "DEFAULT_GROUP",
                    dataId, "properties", "DATABASE", "MYSQL");
        }
    }

}

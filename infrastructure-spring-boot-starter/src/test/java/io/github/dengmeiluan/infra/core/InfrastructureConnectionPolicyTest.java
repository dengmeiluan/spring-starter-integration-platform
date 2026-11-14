package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionPolicyTest {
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
        InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);

        assertCapabilities(accessPolicy, standardResolved(
                        "MYSQL",
                        values("password", "synthetic-secret", "unreviewed", "blocked"),
                        values("CONNECTION_URL", "synthetic-copy", "PASSWORD", "synthetic-copy",
                                "USERNAME_PASSWORD", "synthetic-copy",
                                "READ_WRITE_PROPERTIES", "synthetic-copy",
                                "UNREVIEWED", "blocked")),
                Arrays.asList("password"),
                Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD",
                        "READ_WRITE_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "REDIS", values("password", "synthetic-secret"),
                        values("PASSWORD", "synthetic-copy", "CONNECTION_URL", "synthetic-copy")),
                Arrays.asList("password"), Arrays.asList("PASSWORD", "CONNECTION_URL"));
        assertCapabilities(accessPolicy, standardResolved(
                        "ELASTICSEARCH",
                        values("password", "synthetic-secret", "apiKey", "synthetic-api-key"),
                        values("PASSWORD", "synthetic-copy", "API_KEY", "synthetic-copy",
                                "CONNECTION_PROPERTIES", "synthetic-copy")),
                Arrays.asList("password", "apiKey"),
                Arrays.asList("PASSWORD", "API_KEY", "CONNECTION_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "KAFKA", values("password", "synthetic-secret"),
                        values("SASL_PASSWORD", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                Arrays.asList("password"), Arrays.asList("SASL_PASSWORD", "CLIENT_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "ROCKETMQ",
                        values("secretKey", "synthetic-secret", "token", "synthetic-token"),
                        values("SECRET_KEY", "synthetic-copy", "CLIENT_PROPERTIES", "synthetic-copy")),
                Arrays.asList("secretKey", "token"),
                Arrays.asList("SECRET_KEY", "CLIENT_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "RABBITMQ", values("password", "synthetic-secret"),
                        values("CONNECTION_PROPERTIES", "synthetic-copy")),
                Collections.singletonList("password"),
                Collections.singletonList("CONNECTION_PROPERTIES"));
        for (String product : Arrays.asList(
                "ORACLE", "SQLSERVER", "CANAL", "KETTLEPACK")) {
            assertCapabilities(accessPolicy, standardResolved(
                            product,
                            values("password", "synthetic-secret"),
                            values("CONNECTION_PROPERTIES", "synthetic-copy")),
                    Collections.singletonList("password"),
                    Collections.singletonList("CONNECTION_PROPERTIES"));
        }
        assertCapabilities(accessPolicy, standardResolved(
                        "MILVUS",
                        values("ro_passwd", "synthetic-ro-secret",
                                "rw_passwd", "synthetic-rw-secret"),
                        values("READ_ONLY_PROPERTIES", "synthetic-ro-copy",
                                "READ_WRITE_PROPERTIES", "synthetic-rw-copy")),
                Arrays.asList("ro_passwd", "rw_passwd"),
                Arrays.asList("READ_ONLY_PROPERTIES", "READ_WRITE_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "OSS", values("secretKey", "synthetic-secret"),
                        values("CLIENT_PROPERTIES", "synthetic-copy")),
                Collections.singletonList("secretKey"),
                Collections.singletonList("CLIENT_PROPERTIES"));
        assertCapabilities(accessPolicy, standardResolved(
                        "DINGTALK",
                        values("accessToken", "synthetic-primary-token",
                                "syncWarnAccessToken", "synthetic-sync-token",
                                "updateWarnAccessToken", "synthetic-update-token"),
                        values("CLIENT_PROPERTIES", "synthetic-copy")),
                Arrays.asList("accessToken", "syncWarnAccessToken", "updateWarnAccessToken"),
                Collections.singletonList("CLIENT_PROPERTIES"));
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
        InfrastructureSecretAccessPolicy accessPolicy = new InfrastructureSecretAccessPolicy(policy);
        ResolvedInfrastructureConnection resolved = standardResolved(
                source("uat2-config-nacos", "uat"), "MYSQL");
        Instant now = Instant.parse("2026-07-31T08:00:00Z");

        assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                resolved, null, "TEST", now));
        assertDoesNotThrow(() -> accessPolicy.requireHandoffAllowed(
                resolved,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"),
                "TEST", now));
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
            BizException exception = assertThrows(BizException.class,
                    () -> accessPolicy.requireHandoffAllowed(
                            resolved, proof, "PROD", now),
                    String.valueOf(proof));
            assertEquals("生产凭据交付需要有效的只读权限证明", exception.getMessage());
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

        BizException exception = assertThrows(BizException.class,
                () -> accessPolicy.requireHandoffAllowed(resolved, readWrite, "PROD", now));
        assertEquals("生产凭据交付需要有效的只读权限证明", exception.getMessage());

        // 可疑点 2 收口（2026-09-05）：过期 RW 证明由 currentProof 粘滞返回原状态
        // （不再降级 UNPROVEN），到闸门这里同样拒绝——写权限证据不因 TTL 过期蒸发。
        PermissionProofFact expiredReadWrite = PermissionProofFact.provenReadWrite(
                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                now.minusSeconds(7200), now.minusSeconds(60));
        BizException expiredException = assertThrows(BizException.class,
                () -> accessPolicy.requireHandoffAllowed(resolved, expiredReadWrite, "PROD", now));
        assertEquals("生产凭据交付需要有效的只读权限证明", expiredException.getMessage());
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

    private Map<String, String> values(String... entries) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            result.put(entries[index], entries[index + 1]);
        }
        return result;
    }
}

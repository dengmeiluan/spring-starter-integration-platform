package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfraUnifiedSearchDocMaintainer;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.dto.InfrastructureBatchSelectionRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureExportPreflightRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureExportRequest;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.entity.InfrastructurePlatformLink;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkServiceImpl;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightItemVO;
import io.github.dengmeiluan.infra.vo.InfrastructureExportPreflightVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSecretVO;
import io.github.dengmeiluan.infra.web.InfrastructureConnectionController;
import io.github.dengmeiluan.infra.web.InfrastructureExceptionHandler;
import io.github.dengmeiluan.infra.web.InfrastructurePlatformLinkController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 2.0.446 生产域可写隔离 + 未知环境 Fail-Closed + 测试域自助恢复全链测试：
 * 1. SecretAccessPolicy：生产域及 null/空/未知环境仅放行未触发 PROVEN_READ_WRITE 的 READ_ONLY_PREFIX 与新鲜
 *    PROVEN_OBSERVE_ONLY 库（PROVEN_READ_WRITE 一票否决）；测试域（dev/qa/uat）恢复正常读写与单账号中间件能力；
 * 2. CapabilityClassifier：测试域恢复 TEST_READ_WRITE / TEST_READ_ONLY；生产及未知/空环境维持 RESTRICTED / BLOCKED / PRODUCTION_SECRET_BLOCKED；
 * 3. ConnectionServiceImpl：refresh 传环境入 4 参 capabilitiesFor；生产与未知环境 reveal/copy 抛 403 并写 HMAC 审计；
 *    qa/uat 可写正常 reveal/copy；revealForAutomation 始终不受 UI 禁令影响；
 * 4. ExportPolicy & BatchExportService：qa/uat 读写与只读均可 EXPORTABLE 写入凭据；生产可写/PROVEN_READ_WRITE 与未知环境降级 METADATA_ONLY；
 * 5. HealthNarrative：WRITABLE_SECRET_UI_FORBIDDEN 文案明确指向生产环境可写连接隔离；
 * 6. ExceptionHandler：映射 403 + Cache-Control: no-store + Pragma: no-cache + enrichment.setErrorCode；
 * 7. PlatformLinkServiceImpl：prod 平台链接禁止 reveal/copy 并写 PROD_PLATFORM_LINK_SECRET_FORBIDDEN 审计，qa 放行。
 */
class WritableSecretIsolationTest {

    private static final Instant NOW = Instant.parse("2026-12-08T08:00:00Z");

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ───────────────────────── 1. InfrastructureSecretAccessPolicy ─────────────────────────

    @Test
    void secretAccessPolicyIsolatesProductionAndUnknownEnvsFailClosedWhileRestoringTestEnvs() {
        InfrastructureSecretAccessPolicy accessPolicy =
                new InfrastructureSecretAccessPolicy(allowlistedTestPolicy());

        PermissionProofFact unproven = PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED");
        PermissionProofFact freshObserveOnly = PermissionProofFact.provenObserveOnly(
                Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                NOW.minusSeconds(300), NOW.plusSeconds(3600));
        PermissionProofFact expiredObserveOnly = PermissionProofFact.provenObserveOnly(
                Arrays.asList("SELECT_ALLOWED", "WRITE_DENIED"),
                NOW.minusSeconds(7200), NOW.minusSeconds(60));
        PermissionProofFact freshReadWrite = PermissionProofFact.provenReadWrite(
                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                NOW.minusSeconds(300), NOW.plusSeconds(3600));
        PermissionProofFact expiredReadWrite = PermissionProofFact.provenReadWrite(
                Arrays.asList("SELECT_ALLOWED", "WRITE_ALLOWED"),
                NOW.minusSeconds(7200), NOW.minusSeconds(60));

        // 1) Review Focus #2：生产环境标注 READ_ONLY_PREFIX（ro_passwd）但实证 PROVEN_READ_WRITE（含过期粘滞）：一票否决
        ResolvedInfrastructureConnection prodRoDual = resolved(
                source("prod-ro-rw", "prod", "MYSQL", "mysql_dual_conn.properties"),
                "READ_ONLY_PREFIX",
                SecretState.AVAILABLE,
                mapOf("ro_passwd", "ro-secret", "password", "rw-secret", "rw_passwd", "rw-secret"),
                mapOf("READ_ONLY_PROPERTIES", "ro_passwd=ro-secret",
                        "READ_WRITE_PROPERTIES", "rw_passwd=rw-secret",
                        "USERNAME_PASSWORD", "password=rw-secret"));
        for (PermissionProofFact rwProof : Arrays.asList(freshReadWrite, expiredReadWrite)) {
            for (String env : Arrays.asList("prod", "prd", "intl-prd", "spider", null, "", "unknown")) {
                InfrastructureSecretCapabilities caps =
                        accessPolicy.capabilitiesFor(prodRoDual, rwProof, env, NOW);
                assertTrue(caps.getAllowedRevealFields().isEmpty(), "PROVEN_READ_WRITE 必须一票否决 reveal: " + env);
                assertTrue(caps.getAllowedCopyFormats().isEmpty(), "PROVEN_READ_WRITE 必须一票否决 copy: " + env);
                WritableSecretAccessDeniedException exReveal = assertThrows(
                        WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireUiReadOnlyRevealAllowed(prodRoDual, rwProof, env, "ro_passwd", NOW),
                        "env=" + env);
                assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN, exReveal.getErrorCode());
                WritableSecretAccessDeniedException exCopy = assertThrows(
                        WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireUiReadOnlyCopyAllowed(prodRoDual, rwProof, env, "READ_ONLY_PROPERTIES", NOW),
                        "env=" + env);
                assertEquals(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN, exCopy.getErrorCode());
                assertThrows(WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireHandoffAllowed(prodRoDual, rwProof,
                                EnvironmentDomains.credentialDomainOf(env), NOW));
            }
        }

        // 2) 生产合法 READ_ONLY_PREFIX（未触发 PROVEN_READ_WRITE）：仅放行 ro_passwd 与 READ_ONLY_PROPERTIES，严禁 rw/password
        InfrastructureSecretCapabilities roCaps = accessPolicy.capabilitiesFor(prodRoDual, unproven, "prod", NOW);
        assertEquals(Collections.singletonList("ro_passwd"), roCaps.getAllowedRevealFields());
        assertEquals(Collections.singletonList("READ_ONLY_PROPERTIES"), roCaps.getAllowedCopyFormats());
        accessPolicy.requireUiReadOnlyRevealAllowed(prodRoDual, unproven, "prod", "ro_passwd", NOW);
        accessPolicy.requireUiReadOnlyCopyAllowed(prodRoDual, unproven, "prod", "READ_ONLY_PROPERTIES", NOW);
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> accessPolicy.requireUiReadOnlyRevealAllowed(prodRoDual, unproven, "prod", "password", NOW));
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> accessPolicy.requireUiReadOnlyRevealAllowed(prodRoDual, unproven, "prod", "rw_passwd", NOW));
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> accessPolicy.requireUiReadOnlyCopyAllowed(prodRoDual, unproven, "prod", "READ_WRITE_PROPERTIES", NOW));

        // 3) 生产/未知环境非 READ_WRITE_PREFIX 的白名单 DB + 新鲜 PROVEN_OBSERVE_ONLY：放行但剔除 rw_passwd / READ_WRITE_*
        ResolvedInfrastructureConnection observedDb = resolved(
                source("obs-db", "qa", "MYSQL", "mysql_obs_conn.properties"),
                null,
                SecretState.AVAILABLE,
                mapOf("password", "obs-secret", "rw_passwd", "must-strip"),
                mapOf("CONNECTION_URL", "jdbc:mysql://db.test:3306/app",
                        "PASSWORD", "obs-secret",
                        "USERNAME_PASSWORD", "username=obs\npassword=obs-secret",
                        "READ_WRITE_PROPERTIES", "rw_passwd=must-strip"));
        InfrastructureSecretCapabilities obsCaps =
                accessPolicy.capabilitiesFor(observedDb, freshObserveOnly, "prod", NOW);
        assertEquals(Collections.singletonList("password"), obsCaps.getAllowedRevealFields());
        assertEquals(Arrays.asList("CONNECTION_URL", "PASSWORD", "USERNAME_PASSWORD"),
                obsCaps.getAllowedCopyFormats());
        accessPolicy.requireUiReadOnlyRevealAllowed(observedDb, freshObserveOnly, "prod", "password", NOW);
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> accessPolicy.requireUiReadOnlyCopyAllowed(
                        observedDb, freshObserveOnly, "prod", "READ_WRITE_PROPERTIES", NOW));

        // 3b) 生产/未知环境：过期 PROVEN_OBSERVE_ONLY 或显式 READ_WRITE_PREFIX 均封死
        assertTrue(accessPolicy.capabilitiesFor(observedDb, expiredObserveOnly, "prod", NOW)
                .getAllowedRevealFields().isEmpty());
        ResolvedInfrastructureConnection explicitRwDb = resolved(
                source("rw-db", "qa", "MYSQL", "mysql_rw_conn.properties"),
                "READ_WRITE_PREFIX",
                SecretState.AVAILABLE,
                mapOf("password", "rw-secret"),
                mapOf("READ_WRITE_PROPERTIES", "rw_passwd=rw-secret"));
        for (String failClosedEnv : Arrays.asList("prod", null, "", "   ", "unknown")) {
            assertTrue(accessPolicy.capabilitiesFor(explicitRwDb, freshObserveOnly, failClosedEnv, NOW)
                    .getAllowedRevealFields().isEmpty(), "env=" + failClosedEnv);
            assertThrows(WritableSecretAccessDeniedException.class,
                    () -> accessPolicy.requireUiReadOnlyRevealAllowed(
                            explicitRwDb, freshObserveOnly, failClosedEnv, "password", NOW),
                    "env=" + failClosedEnv);
        }
        // 测试域（dev/qa/uat）常规 READ_WRITE DB 恢复正常能力
        for (String testEnv : Arrays.asList("dev", "qa", "uat")) {
            InfrastructureSecretCapabilities testRwCaps =
                    accessPolicy.capabilitiesFor(explicitRwDb, unproven, testEnv, NOW);
            assertEquals(Collections.singletonList("password"), testRwCaps.getAllowedRevealFields(), testEnv);
            assertEquals(Collections.singletonList("READ_WRITE_PROPERTIES"), testRwCaps.getAllowedCopyFormats(), testEnv);
            accessPolicy.requireUiReadOnlyRevealAllowed(explicitRwDb, unproven, testEnv, "password", NOW);
            accessPolicy.requireUiReadOnlyCopyAllowed(explicitRwDb, unproven, testEnv, "READ_WRITE_PROPERTIES", NOW);
            accessPolicy.requireHandoffAllowed(explicitRwDb, freshReadWrite, "TEST", NOW);
        }

        // 4) 单账号中间件（Redis/MQ/ES/OSS/Canal/DingTalk）：
        //    - 生产域与 null/空/unknown（Fail-Closed）一律封死；
        //    - dev/qa/uat 测试域恢复正常开发自助访问！
        List<String> singleAccountProducts = Arrays.asList(
                "REDIS", "ROCKETMQ", "RABBITMQ", "KAFKA", "ELASTICSEARCH", "OSS", "CANAL", "KETTLEPACK", "DINGTALK");
        for (String product : singleAccountProducts) {
            for (String blockedEnv : Arrays.asList("prod", "prd", "intl-prd", "spider", null, "", "unknown")) {
                ResolvedInfrastructureConnection middleware = resolved(
                        source("mw-" + product, "qa", product, product.toLowerCase() + "_conn.properties"),
                        "STANDARD_HOST_PORT",
                        SecretState.AVAILABLE,
                        mapOf("password", "mw-secret", "secretKey", "mw-secret", "accessToken", "mw-secret"),
                        mapOf("PASSWORD", "mw-secret", "CONNECTION_URL", "mw://host",
                                "CLIENT_PROPERTIES", "k=v", "CONNECTION_PROPERTIES", "k=v",
                                "SASL_PASSWORD", "mw-secret", "SECRET_KEY", "mw-secret"));
                InfrastructureSecretCapabilities caps =
                        accessPolicy.capabilitiesFor(middleware, freshObserveOnly, blockedEnv, NOW);
                assertTrue(caps.getAllowedRevealFields().isEmpty(), product + "/" + blockedEnv);
                assertTrue(caps.getAllowedCopyFormats().isEmpty(), product + "/" + blockedEnv);
                assertThrows(WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireUiReadOnlyRevealAllowed(middleware, freshObserveOnly, blockedEnv, "password", NOW),
                        product + "/" + blockedEnv);
                assertThrows(WritableSecretAccessDeniedException.class,
                        () -> accessPolicy.requireUiReadOnlyCopyAllowed(middleware, freshObserveOnly, blockedEnv, "CLIENT_PROPERTIES", NOW),
                        product + "/" + blockedEnv);
            }
            for (String testEnv : Arrays.asList("dev", "qa", "uat")) {
                ResolvedInfrastructureConnection middleware = resolved(
                        source(testEnv + "-" + product, testEnv, product, product.toLowerCase() + "_conn.properties"),
                        "STANDARD_HOST_PORT",
                        SecretState.AVAILABLE,
                        mapOf("password", "mw-secret", "secretKey", "mw-secret", "accessToken", "mw-secret"),
                        mapOf("PASSWORD", "mw-secret", "CONNECTION_URL", "mw://host",
                                "CLIENT_PROPERTIES", "k=v", "CONNECTION_PROPERTIES", "k=v",
                                "SASL_PASSWORD", "mw-secret", "SECRET_KEY", "mw-secret"));
                InfrastructureSecretCapabilities caps =
                        accessPolicy.capabilitiesFor(middleware, unproven, testEnv, NOW);
                assertFalse(caps.getAllowedRevealFields().isEmpty(), "测试域应恢复单账号中间件能力: " + product + "/" + testEnv);
                String firstField = caps.getAllowedRevealFields().get(0);
                accessPolicy.requireUiReadOnlyRevealAllowed(middleware, unproven, testEnv, firstField, NOW);
            }
        }

        // 5) Milvus：生产 rw_passwd 封死、生产 READ_ONLY_PREFIX 仅放行 ro_passwd；qa rw_passwd 恢复可用
        ResolvedInfrastructureConnection milvusRw = resolved(
                source("milvus-rw", "qa", "MILVUS", "milvus_rw_conn.properties"),
                "READ_WRITE_PREFIX",
                SecretState.AVAILABLE,
                mapOf("rw_passwd", "milvus-rw"),
                mapOf("READ_WRITE_PROPERTIES", "rw_passwd=milvus-rw"));
        assertTrue(accessPolicy.capabilitiesFor(milvusRw, unproven, "prod", NOW).getAllowedRevealFields().isEmpty());
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> accessPolicy.requireUiReadOnlyRevealAllowed(milvusRw, unproven, "prod", "rw_passwd", NOW));
        assertEquals(Collections.singletonList("rw_passwd"),
                accessPolicy.capabilitiesFor(milvusRw, unproven, "qa", NOW).getAllowedRevealFields());
        accessPolicy.requireUiReadOnlyRevealAllowed(milvusRw, unproven, "qa", "rw_passwd", NOW);

        ResolvedInfrastructureConnection prodMilvusRo = resolved(
                source("prod-milvus-ro", "prod", "MILVUS", "milvus_ro_conn.properties"),
                "READ_ONLY_PREFIX",
                SecretState.AVAILABLE,
                mapOf("ro_passwd", "milvus-ro", "rw_passwd", "milvus-rw"),
                mapOf("READ_ONLY_PROPERTIES", "ro_passwd=milvus-ro",
                        "READ_WRITE_PROPERTIES", "rw_passwd=milvus-rw"));
        InfrastructureSecretCapabilities milvusRoCaps =
                accessPolicy.capabilitiesFor(prodMilvusRo, unproven, "prod", NOW);
        assertEquals(Collections.singletonList("ro_passwd"), milvusRoCaps.getAllowedRevealFields());
        assertEquals(Collections.singletonList("READ_ONLY_PROPERTIES"), milvusRoCaps.getAllowedCopyFormats());

        // 6) SecretState != AVAILABLE 时保持原有 BizException("秘密字段不可用")
        ResolvedInfrastructureConnection missingSecret = resolved(
                source("prod-missing", "prod", "REDIS", "redis_conn.properties"),
                "STANDARD_HOST_PORT",
                SecretState.MISSING,
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap());
        BizException missingEx = assertThrows(BizException.class,
                () -> accessPolicy.requireUiReadOnlyRevealAllowed(missingSecret, unproven, "prod", "password", NOW));
        assertFalse(missingEx instanceof WritableSecretAccessDeniedException);
        assertEquals("秘密字段不可用", missingEx.getMessage());
    }

    // ───────────────────────── 2. InfrastructureConnectionCapabilityClassifier ─────────────────────────

    @Test
    void capabilityClassifierIsolatesProductionAndUnknownEnvsWhileRestoringTestSelfService() {
        InfrastructureConnectionCapabilityClassifier classifier =
                new InfrastructureConnectionCapabilityClassifier();

        // 测试环境可写 / 单账号中间件（持后端凭据能力）→ 恢复 READ_WRITE + TEST_READ_WRITE
        ResolvedInfrastructureConnection qaRedis = resolved(
                source("qa-redis", "qa", "REDIS", "redis_conn.properties"),
                "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "secret"), mapOf("PASSWORD", "secret"));
        InfrastructureSecretCapabilities redisSecretCaps = InfrastructureSecretCapabilities.of(
                Collections.singletonList("password"), Collections.singletonList("PASSWORD"));
        InfrastructureConnectionCapabilities redisCaps = classifier.classify(
                qaRedis, metadata("qa"), redisSecretCaps,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("READ_WRITE", redisCaps.getAccessMode());
        assertEquals("TEST_READ_WRITE", redisCaps.getCredentialHandoffProfile());
        assertTrue(redisCaps.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(redisCaps.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(redisCaps.getAllowedActions().contains("EXPORT_CREDENTIALS"));

        // 测试环境 READ_ONLY_PREFIX + PROVEN_READ_WRITE → 如实标 READ_WRITE / TEST_READ_WRITE，仍允许测试域操作
        ResolvedInfrastructureConnection qaRoButRw = resolved(
                source("qa-ro-rw", "qa", "MYSQL", "mysql_conn.properties"),
                "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "secret"), mapOf("READ_ONLY_PROPERTIES", "ro_passwd=secret"));
        InfrastructureSecretCapabilities roSecretCaps = InfrastructureSecretCapabilities.of(
                Collections.singletonList("ro_passwd"), Collections.singletonList("READ_ONLY_PROPERTIES"));
        PermissionProofFact rwProof = PermissionProofFact.provenReadWrite(
                Collections.singletonList("WRITE_ALLOWED"), NOW.minusSeconds(60), NOW.plusSeconds(3600));
        InfrastructureConnectionCapabilities qaRoRwCaps = classifier.classify(
                qaRoButRw, metadata("qa"), roSecretCaps, rwProof);
        assertEquals("READ_WRITE", qaRoRwCaps.getAccessMode());
        assertEquals("TEST_READ_WRITE", qaRoRwCaps.getCredentialHandoffProfile());
        assertTrue(qaRoRwCaps.getAllowedActions().contains("REVEAL_SECRET"));

        // 测试环境合法只读账号 → READ_ONLY + TEST_READ_ONLY + 保留只读动作
        InfrastructureConnectionCapabilities qaRoCaps = classifier.classify(
                qaRoButRw, metadata("qa"), roSecretCaps,
                PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        assertEquals("READ_ONLY", qaRoCaps.getAccessMode());
        assertEquals("TEST_READ_ONLY", qaRoCaps.getCredentialHandoffProfile());
        assertTrue(qaRoCaps.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(qaRoCaps.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(qaRoCaps.getAllowedActions().contains("EXPORT_CREDENTIALS"));

        // 生产环境及 null/空/未知环境：可写 / PROVEN_READ_WRITE → Fail-Closed 隔离为 RESTRICTED + BLOCKED + PRODUCTION_SECRET_BLOCKED
        for (String blockedEnv : Arrays.asList("prod", "prd", null, "", "unknown")) {
            InfrastructureConnectionCapabilities prodVetoedCaps = classifier.classify(
                    qaRoButRw, metadata(blockedEnv), InfrastructureSecretCapabilities.empty(), rwProof);
            assertEquals("RESTRICTED", prodVetoedCaps.getAccessMode(), "env=" + blockedEnv);
            assertEquals("BLOCKED", prodVetoedCaps.getCredentialHandoffProfile(), "env=" + blockedEnv);
            assertEquals("PRODUCTION_SECRET_BLOCKED", prodVetoedCaps.getReasonCode(), "env=" + blockedEnv);
            assertFalse(prodVetoedCaps.getAllowedActions().contains("REVEAL_SECRET"), "env=" + blockedEnv);
            assertFalse(prodVetoedCaps.getAllowedActions().contains("COPY_CONNECTION"), "env=" + blockedEnv);
            assertFalse(prodVetoedCaps.getAllowedActions().contains("EXPORT_CREDENTIALS"), "env=" + blockedEnv);
        }
    }

    // ───────────────────────── 3. InfrastructureConnectionServiceImpl (refresh/reveal/copy/automation/audit) ─────────────────────────

    @Test
    void serviceBlocksProductionAndUnknownWritableWithHmacAuditWhileRestoringQaAndAutomation() {
        InMemoryInfraSecurityAuditStore auditStore = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService securityAuditService = securityAuditService(auditStore);
        InfrastructureAuditLogger legacyLogger = mock(InfrastructureAuditLogger.class);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);

        SourceLocator prodRoWithRwProofLoc = source("prod-ro-rw", "prod", "MYSQL", "mysql_ro_rw_conn.properties");
        SourceLocator prodRoValidLoc = source("prod-ro-ok", "prod", "MYSQL", "mysql_ro_ok_conn.properties");
        SourceLocator prodRedisLoc = source("prod-redis", "prod", "REDIS", "redis_conn.properties");
        SourceLocator prodMilvusRwLoc = source("prod-milvus-rw", "prod", "MILVUS", "milvus_rw_conn.properties");
        SourceLocator qaRedisLoc = source("qa-redis", "qa", "REDIS", "redis_conn.properties");
        SourceLocator qaMilvusRwLoc = source("qa-milvus-rw", "qa", "MILVUS", "milvus_rw_conn.properties");
        SourceLocator qaRoWithRwProofLoc = source("qa-ro-rw", "qa", "MYSQL", "mysql_ro_rw_conn.properties");

        Map<String, ResolvedInfrastructureConnection> byId = new LinkedHashMap<String, ResolvedInfrastructureConnection>();
        byId.put("prod-ro-rw", resolved(prodRoWithRwProofLoc, "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "secret-prod-ro-rw"),
                mapOf("READ_ONLY_PROPERTIES", "ro_passwd=secret-prod-ro-rw")));
        byId.put("prod-ro-ok", resolved(prodRoValidLoc, "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "secret-prod-ro-ok"),
                mapOf("READ_ONLY_PROPERTIES", "ro_passwd=secret-prod-ro-ok")));
        byId.put("prod-redis", resolved(prodRedisLoc, "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "secret-prod-redis"),
                mapOf("PASSWORD", "secret-prod-redis")));
        byId.put("prod-milvus-rw", resolved(prodMilvusRwLoc, "READ_WRITE_PREFIX", SecretState.AVAILABLE,
                mapOf("rw_passwd", "secret-prod-milvus-rw"),
                mapOf("READ_WRITE_PROPERTIES", "rw_passwd=secret-prod-milvus-rw")));
        byId.put("qa-redis", resolved(qaRedisLoc, "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "secret-qa-redis"),
                mapOf("PASSWORD", "secret-qa-redis")));
        byId.put("qa-milvus-rw", resolved(qaMilvusRwLoc, "READ_WRITE_PREFIX", SecretState.AVAILABLE,
                mapOf("rw_passwd", "secret-qa-milvus-rw"),
                mapOf("READ_WRITE_PROPERTIES", "rw_passwd=secret-qa-milvus-rw")));
        byId.put("qa-ro-rw", resolved(qaRoWithRwProofLoc, "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "secret-qa-ro-rw"),
                mapOf("READ_ONLY_PROPERTIES", "ro_passwd=secret-qa-ro-rw")));

        when(proofService.currentProof(eq("prod-ro-rw"), eq("PROD"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Collections.singletonList("WRITE_ALLOWED"),
                                NOW.minusSeconds(60), NOW.plusSeconds(3600)),
                        "synthetic-user"));
        when(proofService.currentProof(eq("prod-ro-ok"), eq("PROD"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.unproven("PROOF_NOT_ATTEMPTED"));
        when(proofService.currentProof(eq("prod-redis"), eq("PROD"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"));
        when(proofService.currentProof(eq("prod-milvus-rw"), eq("PROD"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"));
        when(proofService.currentProof(eq("qa-ro-rw"), eq("TEST"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Collections.singletonList("WRITE_ALLOWED"),
                                NOW.minusSeconds(60), NOW.plusSeconds(3600)),
                        "synthetic-user"));
        when(proofService.currentProof(eq("qa-redis"), eq("TEST"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"));
        when(proofService.currentProof(eq("qa-milvus-rw"), eq("TEST"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.unverifiable("PRODUCT_PROOF_UNSUPPORTED"));

        InfrastructureConnectionServiceImpl service = connectionService(
                byId, proofService, legacyLogger, securityAuditService, true);

        InfrastructureConnectionListVO refreshed = service.refresh(new InfrastructureConnectionQuery());
        Map<String, InfrastructureConnectionVO> voById = new LinkedHashMap<String, InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO vo : refreshed.getRecords()) {
            voById.put(vo.getConnectionId(), vo);
        }

        // refresh 视图校验：生产可写与 PROVEN_READ_WRITE 严格隔离
        InfrastructureConnectionVO prodRoRwVo = voById.get("prod-ro-rw");
        assertEquals("RESTRICTED", prodRoRwVo.getAccessMode());
        assertEquals("BLOCKED", prodRoRwVo.getCredentialHandoffProfile());
        assertEquals("PRODUCTION_SECRET_BLOCKED", prodRoRwVo.getReasonCode());
        assertTrue(prodRoRwVo.getAllowedRevealFields().isEmpty());
        assertTrue(prodRoRwVo.getAllowedCopyFormats().isEmpty());
        assertFalse(prodRoRwVo.getAllowedActions().contains("REVEAL_SECRET"));
        assertFalse(prodRoRwVo.getAllowedActions().contains("EXPORT_CREDENTIALS"));

        InfrastructureConnectionVO prodRedisVo = voById.get("prod-redis");
        assertEquals("RESTRICTED", prodRedisVo.getAccessMode());
        assertEquals("BLOCKED", prodRedisVo.getCredentialHandoffProfile());
        assertEquals("PRODUCTION_SECRET_BLOCKED", prodRedisVo.getReasonCode());
        assertTrue(prodRedisVo.getAllowedRevealFields().isEmpty());

        InfrastructureConnectionVO prodRoOkVo = voById.get("prod-ro-ok");
        assertEquals("READ_ONLY", prodRoOkVo.getAccessMode());
        assertEquals("PROD_READ_ONLY_ANNOTATED", prodRoOkVo.getCredentialHandoffProfile());
        assertEquals(Collections.singletonList("ro_passwd"), prodRoOkVo.getAllowedRevealFields());
        assertTrue(prodRoOkVo.getAllowedActions().contains("REVEAL_SECRET"));

        // refresh 视图校验：qa 恢复正常 TEST_READ_WRITE 能力
        InfrastructureConnectionVO qaRedisVo = voById.get("qa-redis");
        assertEquals("READ_WRITE", qaRedisVo.getAccessMode());
        assertEquals("TEST_READ_WRITE", qaRedisVo.getCredentialHandoffProfile());
        assertEquals(Collections.singletonList("password"), qaRedisVo.getAllowedRevealFields());
        assertTrue(qaRedisVo.getAllowedActions().contains("REVEAL_SECRET"));
        assertTrue(qaRedisVo.getAllowedActions().contains("COPY_CONNECTION"));
        assertTrue(qaRedisVo.getAllowedActions().contains("EXPORT_CREDENTIALS"));

        InfrastructureConnectionVO qaMilvusVo = voById.get("qa-milvus-rw");
        assertEquals("READ_WRITE", qaMilvusVo.getAccessMode());
        assertEquals("TEST_READ_WRITE", qaMilvusVo.getCredentialHandoffProfile());
        assertEquals(Collections.singletonList("rw_passwd"), qaMilvusVo.getAllowedRevealFields());

        InfrastructureConnectionVO qaRoRwVo = voById.get("qa-ro-rw");
        assertEquals("READ_WRITE", qaRoRwVo.getAccessMode());
        assertEquals("TEST_READ_WRITE", qaRoRwVo.getCredentialHandoffProfile());
        assertEquals(Collections.singletonList("ro_passwd"), qaRoRwVo.getAllowedRevealFields());

        // 生产 UI reveal/copy 阻断 + HMAC 审计落盘
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/infrastructure/connections/prod-redis/secret/reveal");
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("X-Forwarded-For", "192.168.10.25");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        assertThrows(WritableSecretAccessDeniedException.class,
                () -> service.reveal("prod-ro-rw", "ro_passwd"));
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> service.copy("prod-ro-rw", "READ_ONLY_PROPERTIES"));
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> service.reveal("prod-redis", "password"));
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> service.reveal("prod-milvus-rw", "rw_passwd"));

        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN);
        List<InfraSecurityAuditRecord> auditRows = securityAuditService.query(filter);
        assertEquals(4, auditRows.size());
        for (InfraSecurityAuditRecord row : auditRows) {
            assertEquals(InfraSecurityAuditRecord.CHANNEL_UI, row.getChannel());
            assertEquals(InfraSecurityAuditRecord.ACTOR_HUMAN, row.getActorType());
            assertEquals(InfraSecurityAuditRecord.DOMAIN_CONNECTIONS, row.getDomain());
            assertEquals(InfraSecurityAuditRecord.OUTCOME_DENIED, row.getOutcome());
            assertEquals("prod", row.getEnvironment());
            assertEquals("192.168.10.25", row.getClientIp());
            assertTrue(securityAuditService.verifyIntegrity(row), "拒绝审计必须有合法 HMAC 封签");
            assertFalse(row.toMap().toString().contains("secret-prod-"), "审计不得泄漏明文密码");
        }
        assertEquals(Boolean.TRUE, req.getAttribute(InfraSecurityAuditService.ATTR_AUDITED));

        // 生产合法只读 + qa 测试可写均正常放行
        assertEquals("secret-prod-ro-ok", service.reveal("prod-ro-ok", "ro_passwd").getValue());
        assertEquals("secret-qa-redis", service.reveal("qa-redis", "password").getValue());
        assertEquals("secret-qa-redis", service.copy("qa-redis", "PASSWORD").getValue());
        assertEquals("secret-qa-milvus-rw", service.reveal("qa-milvus-rw", "rw_passwd").getValue());
        assertEquals("secret-qa-ro-rw", service.reveal("qa-ro-rw", "ro_passwd").getValue());

        // 恶意 target 注入字符与超长裁剪（recordGuardDenialQuietly 消毒 ; / = / \r / \n 并限长 64）
        StringBuilder longInjected = new StringBuilder("pwd;env=qa\r\ninjected=");
        for (int i = 0; i < 80; i++) {
            longInjected.append('z');
        }
        assertThrows(WritableSecretAccessDeniedException.class,
                () -> service.reveal("prod-redis", longInjected.toString()));
        List<InfraSecurityAuditRecord> afterInjection = securityAuditService.query(filter);
        assertEquals(5, afterInjection.size());
        InfraSecurityAuditRecord injectedRec = afterInjection.get(0);
        assertEquals("prod", injectedRec.getEnvironment(), "恶意 target=..;env=qa 绝不可污染审计环境或键值结构");
        String res = injectedRec.getResource();
        int targetIdx = res.indexOf(";target=");
        assertTrue(targetIdx > 0);
        String loggedTarget = res.substring(targetIdx + ";target=".length());
        assertTrue(loggedTarget.length() <= 64, "target 必须限长 64, actual=" + loggedTarget.length());
        assertFalse(loggedTarget.contains(";"));
        assertFalse(loggedTarget.contains("="));
        assertFalse(loggedTarget.contains("\r"));
        assertFalse(loggedTarget.contains("\n"));

        // revealForAutomation() 不受生产 UI 禁令影响
        assertEquals("secret-prod-redis", service.revealForAutomation("prod-redis", "password").getValue());
        assertEquals("secret-prod-milvus-rw", service.revealForAutomation("prod-milvus-rw", "rw_passwd").getValue());
    }

    // ───────────────────────── 4. InfrastructureExportPolicy & BatchExportService ─────────────────────────

    @Test
    void exportPolicyBlocksProductionAndUnknownWritableWhileAllowingTestSelfService() throws Exception {
        InfrastructureModuleProperties props = testProperties();
        InfrastructureConnectionPolicy connectionPolicy = new InfrastructureConnectionPolicy(props);
        InfrastructureConnectionTemplateRegistry templateRegistry = new InfrastructureConnectionTemplateRegistry(
                Arrays.asList(new SpringBoot2312PropertiesTemplateRenderer()),
                new InfrastructureProductCapabilityRegistry());
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);

        SourceLocator qaRoLoc = source("qa-ro", "qa", "MYSQL", "mysql_ro_conn.properties");
        SourceLocator qaRwLoc = source("qa-rw", "qa", "MYSQL", "mysql_rw_conn.properties");
        SourceLocator qaRedisLoc = source("qa-redis", "qa", "REDIS", "redis_conn.properties");
        SourceLocator qaMissingLoc = source("qa-missing", "qa", "REDIS", "redis_missing_conn.properties");
        SourceLocator prodVetoedLoc = source("prod-vetoed", "prod", "MYSQL", "mysql_vetoed_conn.properties");
        SourceLocator prodRwLoc = source("prod-rw", "prod", "MYSQL", "mysql_prod_rw_conn.properties");
        SourceLocator unknownRwLoc = source("unknown-rw", "qa", "MYSQL", "mysql_unknown_conn.properties");

        Map<String, ResolvedInfrastructureConnection> resolvedMap =
                new LinkedHashMap<String, ResolvedInfrastructureConnection>();
        resolvedMap.put("qa-ro", resolved(qaRoLoc, "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "ro-secret-value"), mapOf("READ_ONLY_PROPERTIES", "ro_passwd=ro-secret-value")));
        resolvedMap.put("qa-rw", resolved(qaRwLoc, "READ_WRITE_PREFIX", SecretState.AVAILABLE,
                mapOf("password", "rw-secret-value"), mapOf("READ_WRITE_PROPERTIES", "rw_passwd=rw-secret-value")));
        resolvedMap.put("qa-redis", resolved(qaRedisLoc, "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "redis-secret-value"), mapOf("PASSWORD", "redis-secret-value")));
        resolvedMap.put("qa-missing", resolved(qaMissingLoc, "STANDARD_HOST_PORT", SecretState.MISSING,
                Collections.<String, String>emptyMap(), Collections.<String, String>emptyMap()));
        resolvedMap.put("prod-vetoed", resolved(prodVetoedLoc, "READ_ONLY_PREFIX", SecretState.AVAILABLE,
                mapOf("ro_passwd", "vetoed-secret-value"), mapOf("READ_ONLY_PROPERTIES", "ro_passwd=vetoed-secret-value")));
        resolvedMap.put("prod-rw", resolved(prodRwLoc, "READ_WRITE_PREFIX", SecretState.AVAILABLE,
                mapOf("password", "prod-secret-value"), mapOf("READ_WRITE_PROPERTIES", "rw_passwd=prod-secret-value")));
        resolvedMap.put("unknown-rw", resolved(unknownRwLoc, "READ_WRITE_PREFIX", SecretState.AVAILABLE,
                mapOf("password", "unknown-secret-value"), mapOf("READ_WRITE_PROPERTIES", "rw_passwd=unknown-secret-value")));

        Instant proofWindowStart = Instant.now().minusSeconds(60);
        Instant proofWindowEnd = Instant.now().plusSeconds(3600);
        when(proofService.currentProof(eq("prod-vetoed"), eq("PROD"), any(), any(Instant.class)))
                .thenReturn(PermissionProofFact.withPrincipal(
                        PermissionProofFact.provenReadWrite(
                                Collections.singletonList("WRITE_ALLOWED"),
                                proofWindowStart, proofWindowEnd),
                        "synthetic-user"));

        InfrastructureConnectionResolver resolver = mapResolver(resolvedMap);
        InfrastructureExportPolicy exportPolicy = new InfrastructureExportPolicy(
                resolver, templateRegistry, connectionPolicy, proofService);

        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        InfrastructureConnectionVO qaRoVo = exportVo("qa-ro", "qa", "MYSQL", "READ_ONLY", "TEST_READ_ONLY", null,
                Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"));
        InfrastructureConnectionVO qaRwVo = exportVo("qa-rw", "qa", "MYSQL", "READ_WRITE", "TEST_READ_WRITE", null,
                Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"));
        InfrastructureConnectionVO qaRedisVo = exportVo("qa-redis", "qa", "REDIS", "READ_WRITE", "TEST_READ_WRITE", null,
                Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"));
        InfrastructureConnectionVO qaMissingVo = exportVo("qa-missing", "qa", "REDIS", "METADATA_ONLY", "NONE",
                "CREDENTIAL_CAPABILITY_NOT_AVAILABLE", Collections.singletonList("EXPORT_SAFE_METADATA"))
                .toBuilder().secretState(SecretState.MISSING).build();
        // 模拟旧快照 VO 仍标注 READ_ONLY + EXPORT_CREDENTIALS：ExportPolicy 必须在生产域二次拦截 PROVEN_READ_WRITE
        InfrastructureConnectionVO prodVetoedVo = exportVo("prod-vetoed", "prod", "MYSQL", "READ_ONLY",
                "PROD_READ_ONLY_ANNOTATED", null, Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"));
        InfrastructureConnectionVO prodRwVo = exportVo("prod-rw", "prod", "MYSQL", "RESTRICTED", "BLOCKED",
                "PRODUCTION_SECRET_BLOCKED", Collections.singletonList("EXPORT_SAFE_METADATA"));
        // 未知环境 Fail-Closed：即便 VO 标 READ_WRITE + EXPORT_CREDENTIALS 也必须按生产阻断
        InfrastructureConnectionVO unknownRwVo = exportVo("unknown-rw", "unknown", "MYSQL", "READ_WRITE",
                "TEST_READ_WRITE", null, Arrays.asList("EXPORT_SAFE_METADATA", "EXPORT_CREDENTIALS"));

        String snapshotVersion = "snapshot-20261208-080000-1";
        Map<String, SourceLocator> locators = new LinkedHashMap<String, SourceLocator>();
        locators.put("qa-ro", qaRoLoc);
        locators.put("qa-rw", qaRwLoc);
        locators.put("qa-redis", qaRedisLoc);
        locators.put("qa-missing", qaMissingLoc);
        locators.put("prod-vetoed", prodVetoedLoc);
        locators.put("prod-rw", prodRwLoc);
        locators.put("unknown-rw", unknownRwLoc);
        InfrastructureConnectionListVO listVo = new InfrastructureConnectionListVO(
                Arrays.asList(qaRoVo, qaRwVo, qaRedisVo, qaMissingVo, prodVetoedVo, prodRwVo, unknownRwVo),
                null, Collections.<String>emptyList(), NOW.plusSeconds(300), false,
                snapshotVersion, NOW, NOW, Collections.emptyList());
        cache.put(emptyDiscoveryKey(), new InfrastructureConnectionSnapshotCache.CachedSnapshot(
                listVo, locators, NOW.plusSeconds(300)));

        InfrastructureBatchExportService batchExportService = new InfrastructureBatchExportService(
                new InfrastructureBatchSelectionResolver(
                        mock(InfrastructureConnectionService.class), cache,
                        Clock.fixed(NOW, ZoneOffset.UTC), new ObjectMapper()),
                resolver,
                templateRegistry,
                exportPolicy,
                mock(InfrastructureExportConfirmationService.class),
                new InfrastructureConnectionAuditService(
                        mock(InfrastructureAuditLogger.class), mock(InfrastructureAuditEnrichment.class)),
                props,
                new ObjectMapper(),
                proofService);

        InfrastructureBatchSelectionRequest selection = new InfrastructureBatchSelectionRequest();
        selection.setSelectionMode(InfrastructureBatchSelectionRequest.SelectionMode.EXPLICIT_IDS);
        selection.setConnectionIds(Arrays.asList(
                "qa-ro", "qa-rw", "qa-redis", "qa-missing", "prod-vetoed", "prod-rw", "unknown-rw"));
        selection.setSnapshotVersion(snapshotVersion);

        InfrastructureTemplateKey springKey = new InfrastructureTemplateKey(
                "NACOS", "SPRING_BOOT", "2.3.12.RELEASE", "PROPERTIES", "ENV_REFERENCE");
        InfrastructureExportPreflightRequest preflightReq = new InfrastructureExportPreflightRequest();
        preflightReq.setRequestId("req-export-isolation");
        preflightReq.setSelection(selection);
        preflightReq.setTemplateKeys(Collections.singletonList(springKey));
        preflightReq.setIncludeCredentials(true);
        preflightReq.setDeduplicationMode(InfrastructureExportDeduplicationMode.SOURCE_REFERENCE);

        InfraUser admin = new InfraUser(1L, "superadmin",
                new LinkedHashSet<String>(Arrays.asList("infra:connection:view", "infra:connection:config")));
        InfrastructureExportPreflightVO preflight = batchExportService.preflight(preflightReq, admin);

        Map<String, InfrastructureExportPreflightItemVO> items =
                new LinkedHashMap<String, InfrastructureExportPreflightItemVO>();
        for (InfrastructureExportPreflightItemVO item : preflight.getItems()) {
            items.put(item.getConnectionId(), item);
        }

        // 测试域恢复 EXPORTABLE（READ_ONLY + READ_WRITE + REDIS）
        assertEquals("EXPORTABLE", items.get("qa-ro").getCategory());
        assertTrue(exportPolicy.mayWriteCredentialFile(qaRoVo, items.get("qa-ro"), true, false));
        assertEquals("EXPORTABLE", items.get("qa-rw").getCategory());
        assertTrue(exportPolicy.mayWriteCredentialFile(qaRwVo, items.get("qa-rw"), true, false));
        assertEquals("EXPORTABLE", items.get("qa-redis").getCategory());
        assertTrue(exportPolicy.mayWriteCredentialFile(qaRedisVo, items.get("qa-redis"), true, false));

        // 无可用凭据保持 CREDENTIAL_CAPABILITY_NOT_AVAILABLE
        assertEquals("METADATA_ONLY", items.get("qa-missing").getCategory());
        assertEquals("CREDENTIAL_CAPABILITY_NOT_AVAILABLE", items.get("qa-missing").getReasonCode());
        assertFalse(exportPolicy.mayWriteCredentialFile(qaMissingVo, items.get("qa-missing"), true, false));

        // 生产域与未知环境均阻断为 METADATA_ONLY + PRODUCTION_SECRET_BLOCKED
        for (String blockedId : Arrays.asList("prod-vetoed", "prod-rw", "unknown-rw")) {
            assertEquals("METADATA_ONLY", items.get(blockedId).getCategory(), blockedId);
            assertEquals("PRODUCTION_SECRET_BLOCKED", items.get(blockedId).getReasonCode(), blockedId);
        }
        assertFalse(exportPolicy.mayWriteCredentialFile(prodVetoedVo, items.get("prod-vetoed"), true, true));
        assertFalse(exportPolicy.mayWriteCredentialFile(prodRwVo, items.get("prod-rw"), true, true));
        assertFalse(exportPolicy.mayWriteCredentialFile(unknownRwVo, items.get("unknown-rw"), true, true));

        // 真实导出 zip 校验：qa 三条产出凭据，prod 与 unknown 绝不产出 secrets/
        InfrastructureExportRequest exportReq = new InfrastructureExportRequest();
        exportReq.setRequestId("req-export-zip");
        exportReq.setSelection(selection);
        exportReq.setTemplateKeys(Collections.singletonList(springKey));
        exportReq.setIncludeCredentials(true);
        exportReq.setDeduplicationMode(InfrastructureExportDeduplicationMode.SOURCE_REFERENCE);
        MockHttpServletResponse response = new MockHttpServletResponse();
        batchExportService.export(exportReq, response, admin);

        Map<String, byte[]> zip = unzip(response.getContentAsByteArray());
        assertTrue(zip.containsKey("secrets/qa-ro/credentials.properties"));
        assertEquals("ro_passwd=ro-secret-value",
                new String(zip.get("secrets/qa-ro/credentials.properties"), StandardCharsets.UTF_8));
        assertTrue(zip.containsKey("secrets/qa-rw/credentials.properties"));
        assertEquals("password=rw-secret-value",
                new String(zip.get("secrets/qa-rw/credentials.properties"), StandardCharsets.UTF_8));
        assertTrue(zip.containsKey("secrets/qa-redis/credentials.properties"));
        assertEquals("password=redis-secret-value",
                new String(zip.get("secrets/qa-redis/credentials.properties"), StandardCharsets.UTF_8));
        assertFalse(zip.containsKey("secrets/qa-missing/credentials.properties"));
        assertFalse(zip.containsKey("secrets/prod-vetoed/credentials.properties"));
        assertFalse(zip.containsKey("secrets/prod-rw/credentials.properties"));
        assertFalse(zip.containsKey("secrets/unknown-rw/credentials.properties"));
    }

    // ───────────────────────── 5. InfrastructureHealthNarrative ─────────────────────────

    @Test
    void healthNarrativeIncludesWritableSecretIsolationCopy() {
        assertEquals(
                "生产环境可写连接凭据受安全隔离保护：控制台（含超级管理员）不可查看、复制或导出明文密码，仅允许已登记生产服务器通过受控内部通道使用",
                InfrastructureHealthNarrative.reasonText("WRITABLE_SECRET_UI_FORBIDDEN"));
    }

    // ───────────────────────── 6 & 7. InfrastructureExceptionHandler + PlatformLinkServiceImpl ─────────────────────────

    @Test
    void exceptionHandlerReturns403NoStoreForProdWhileAllowingQaAndPlatformLinkMatches() throws Exception {
        InMemoryInfraSecurityAuditStore auditStore = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService securityAuditService = securityAuditService(auditStore);
        InfrastructurePermissionProofService proofService = mock(InfrastructurePermissionProofService.class);

        SourceLocator prodRedisLoc = source("prod-redis", "prod", "REDIS", "redis_conn.properties");
        SourceLocator qaRedisLoc = source("qa-redis", "qa", "REDIS", "redis_conn.properties");
        Map<String, ResolvedInfrastructureConnection> resolvedMap = new LinkedHashMap<String, ResolvedInfrastructureConnection>();
        resolvedMap.put("prod-redis", resolved(prodRedisLoc, "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "prod-redis-secret"), mapOf("PASSWORD", "prod-redis-secret")));
        resolvedMap.put("qa-redis", resolved(qaRedisLoc, "STANDARD_HOST_PORT", SecretState.AVAILABLE,
                mapOf("password", "qa-redis-secret"), mapOf("PASSWORD", "qa-redis-secret")));
        InfrastructureConnectionServiceImpl connectionService = connectionService(
                resolvedMap, proofService, mock(InfrastructureAuditLogger.class), securityAuditService, false);
        connectionService.refresh(new InfrastructureConnectionQuery());

        // Platform link: id=10 prod (blocked), id=11 qa (allowed)
        InfrastructurePlatformLinkMapper linkMapper = mock(InfrastructurePlatformLinkMapper.class);
        InfrastructureModuleProperties linkProps = testProperties();
        linkProps.getPlatformLink().setSecretKey("task2-platform-link-key");
        InfrastructurePlatformLinkCipher cipher = new InfrastructurePlatformLinkCipher(linkProps);

        InfrastructurePlatformLink prodLink = new InfrastructurePlatformLink();
        prodLink.setId(10L);
        prodLink.setPlatformGroup("nacos");
        prodLink.setLinkName("Nacos Prod");
        prodLink.setEnvironment("prod");
        prodLink.setUrl("https://nacos-prod.example.test");
        prodLink.setSecretCipher(cipher.encrypt("prod-link-secret"));
        prodLink.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));

        InfrastructurePlatformLink qaLink = new InfrastructurePlatformLink();
        qaLink.setId(11L);
        qaLink.setPlatformGroup("nacos");
        qaLink.setLinkName("Nacos QA");
        qaLink.setEnvironment("qa");
        qaLink.setUrl("https://nacos-qa.example.test");
        qaLink.setSecretCipher(cipher.encrypt("qa-link-secret"));
        qaLink.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));

        when(linkMapper.selectActiveById(10L)).thenReturn(prodLink);
        when(linkMapper.selectActiveById(11L)).thenReturn(qaLink);

        InfrastructureSecurityContext secCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(99L, "superadmin", new LinkedHashSet<String>(
                        Arrays.asList("infra:connection:config", "infra:resource-locator:config")));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };

        InfrastructurePlatformLinkServiceImpl platformLinkService = new InfrastructurePlatformLinkServiceImpl(
                linkMapper, cipher, linkProps, Clock.fixed(NOW, ZoneOffset.UTC),
                secCtx, mock(InfraUnifiedSearchDocMaintainer.class));
        platformLinkService.setSecurityAuditService(securityAuditService);

        // 7a) PlatformLink qa 正常揭示
        InfrastructureSecretVO qaSecret = platformLinkService.reveal(11L);
        assertEquals("qa-link-secret", qaSecret.getValue());

        // 7b) PlatformLink prod 直接调用也拦截 + HMAC 审计
        WritableSecretAccessDeniedException linkDenied = assertThrows(
                WritableSecretAccessDeniedException.class,
                () -> platformLinkService.reveal(10L));
        assertEquals(WritableSecretAccessDeniedException.CODE_PROD_PLATFORM_LINK_SECRET_FORBIDDEN,
                linkDenied.getErrorCode());

        // 6) MockMvc 验证 Controller -> ExceptionHandler 403 + Cache-Control: no-store + Pragma: no-cache + errorCode
        InfrastructureAuditEnrichment enrichment = mock(InfrastructureAuditEnrichment.class);
        InfrastructureConnectionController connController = new InfrastructureConnectionController(
                connectionService, new ObjectMapper(), null, null, secCtx, null, null);
        InfrastructurePlatformLinkController linkController = new InfrastructurePlatformLinkController(
                platformLinkService, enrichment);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(connController, linkController)
                .setControllerAdvice(new InfrastructureExceptionHandler(enrichment))
                .build();

        // prod-redis 返回 403 WRITABLE_SECRET_UI_FORBIDDEN
        mockMvc.perform(post("/api/infrastructure/connections/prod-redis/secret/reveal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"field\":\"password\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.code", is(403)))
                .andExpect(jsonPath("$.message", containsString("生产环境可写连接凭据受安全隔离保护")));
        verify(enrichment).setErrorCode(WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN);

        mockMvc.perform(post("/api/infrastructure/connections/prod-redis/secret/copy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"PASSWORD\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.code", is(403)));

        // qa-redis 恢复 200 自助访问
        mockMvc.perform(post("/api/infrastructure/connections/qa-redis/secret/reveal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"field\":\"password\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.value", is("qa-redis-secret")));

        mockMvc.perform(post("/api/infrastructure/platform-links/10/secret/reveal"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.code", is(403)))
                .andExpect(jsonPath("$.message", containsString("生产环境平台链接凭据禁止通过控制台查看或复制")));
        verify(enrichment).setErrorCode(WritableSecretAccessDeniedException.CODE_PROD_PLATFORM_LINK_SECRET_FORBIDDEN);

        mockMvc.perform(post("/api/infrastructure/platform-links/10/secret/copy"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Pragma", "no-cache"))
                .andExpect(jsonPath("$.code", is(403)));

        InfraSecurityAuditFilter plFilter = new InfraSecurityAuditFilter();
        plFilter.setGuardTriggered(InfraSecurityAuditService.GUARD_PROD_PLATFORM_LINK_SECRET_FORBIDDEN);
        List<InfraSecurityAuditRecord> plAudits = securityAuditService.query(plFilter);
        assertEquals(3, plAudits.size());
        for (InfraSecurityAuditRecord rec : plAudits) {
            assertEquals("prod", rec.getEnvironment());
            assertEquals(InfraSecurityAuditRecord.OUTCOME_DENIED, rec.getOutcome());
            assertTrue(securityAuditService.verifyIntegrity(rec));
            assertFalse(rec.toMap().toString().contains("prod-link-secret"));
        }
    }

    // ───────────────────────── Helpers ─────────────────────────

    private static InfraSecurityAuditService securityAuditService(InMemoryInfraSecurityAuditStore store) {
        InfrastructureAuditProperties auditProps = new InfrastructureAuditProperties();
        auditProps.setHmacKey("task2-writable-secret-isolation-hmac-key");
        return new InfraSecurityAuditService(
                store, new InfrastructureAuditDigestService(auditProps), new McpProperties(), null);
    }

    private static InfrastructureModuleProperties testProperties() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        properties.setEnabled(true);
        properties.setRegions(Collections.singletonList("cn-test"));
        properties.setInstances(Collections.singletonList("qa-config-nacos"));
        properties.setNamespaces(Arrays.asList("dev", "qa", "uat"));
        properties.setGroups(Collections.singletonList("public"));
        properties.setCacheSeconds(60);
        properties.setRevealSeconds(30);
        properties.getExport().setMaxRecords(1000);
        properties.getExport().setMaxBytes(1024 * 1024);

        Map<String, InfrastructureModuleProperties.NacosDataPlaneInstance> instances =
                new LinkedHashMap<String, InfrastructureModuleProperties.NacosDataPlaneInstance>();
        for (String env : Arrays.asList("dev", "qa", "uat", "prod")) {
            InfrastructureModuleProperties.NacosDataPlaneInstance reg =
                    new InfrastructureModuleProperties.NacosDataPlaneInstance();
            reg.setEnabled(true);
            reg.setEnvironment(env);
            reg.setProviderType("ALIYUN_MSE");
            reg.setRegionId("cn-test");
            reg.setInstanceId("inst-" + env);
            reg.setInstanceName(env + "-config-nacos");
            reg.setServerAddress("https://nacos.example.test:8848");
            reg.setNamespaceId("ns-" + env);
            reg.setNamespaceName(env.toUpperCase() + " namespace");
            reg.setNamespaceIds(Collections.singletonList("ns-" + env));
            instances.put("reg-" + env, reg);
        }
        properties.setNacosDataPlaneInstances(instances);
        return properties;
    }

    private static InfrastructureConnectionPolicy allowlistedTestPolicy() {
        return new InfrastructureConnectionPolicy(testProperties());
    }

    private static InfrastructureConnectionServiceImpl connectionService(
            Map<String, ResolvedInfrastructureConnection> byId,
            InfrastructurePermissionProofService proofService,
            InfrastructureAuditLogger auditLogger,
            InfraSecurityAuditService securityAuditService,
            boolean automationEnabled) {
        InfrastructureModuleProperties properties = testProperties();
        InfrastructureConnectionPolicy policy = new InfrastructureConnectionPolicy(properties);
        InfrastructureConnectionSnapshotCache cache = new InfrastructureConnectionSnapshotCache();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        InfrastructureConnectionSnapshotCodec codec = new InfrastructureConnectionSnapshotCodec(new ObjectMapper());
        InfrastructureConnectionSearchDocMapper docMapper = new SimpleMirrorDocMapper(cache, codec);
        InfrastructureSecurityContext secCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(1L, "superadmin", Collections.singleton("infra:connection:config"));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };
        InfrastructureConnectionServiceImpl service = new InfrastructureConnectionServiceImpl(
                mapResolver(byId),
                cache,
                properties,
                policy,
                clock,
                new InfrastructureSourceMetadataEnricher(properties),
                new InfrastructureConnectionCapabilityClassifier(),
                null,
                InfrastructureConnectionSnapshotStore.noOp(),
                proofService,
                new InfrastructureConnectionAuditService(auditLogger, mock(InfrastructureAuditEnrichment.class)),
                secCtx,
                docMapper,
                codec,
                null);
        service.setSecurityAuditService(securityAuditService);
        ReflectionTestUtils.setField(service, "credentialAutomationEnabled", automationEnabled);
        return service;
    }

    private static InfrastructureConnectionResolver mapResolver(
            final Map<String, ResolvedInfrastructureConnection> byId) {
        return new InfrastructureConnectionResolver() {
            @Override
            public List<SourceLocator> discoverSources(InfrastructureConnectionQuery query) {
                List<SourceLocator> sources = new ArrayList<SourceLocator>();
                for (ResolvedInfrastructureConnection conn : byId.values()) {
                    sources.add(conn.getSource());
                }
                return sources;
            }

            @Override
            public <T> T withResolvedConnection(
                    SourceLocator locator,
                    Function<ResolvedInfrastructureConnection, T> callback) {
                ResolvedInfrastructureConnection conn = byId.get(locator.getConnectionId());
                if (conn == null) {
                    throw new BizException("连接不存在");
                }
                return callback.apply(conn);
            }
        };
    }

    private static SourceLocator source(String id, String env, String productType, String dataId) {
        String instanceName = "prod".equals(env) ? "prod-config-nacos" : "qa-config-nacos";
        String ns = "prod".equals(env) ? "prod" : env;
        return new SourceLocator(
                id, "src-" + id, "cn-test", "inst-" + env, instanceName,
                "ns-" + env, ns, "public", dataId, "properties", "SYNTHETIC", productType);
    }

    private static InfrastructureSourceMetadata metadata(String env) {
        return new InfrastructureSourceMetadata(
                env, "ALIYUN_MSE", "reg-" + env, "cn-test", "inst-" + env,
                env + "-config-nacos", "https://nacos.example.test:8848",
                "ns-" + env, env + " namespace", null);
    }

    private static ResolvedInfrastructureConnection resolved(
            SourceLocator source,
            String credentialMode,
            SecretState state,
            Map<String, String> secrets,
            Map<String, String> copies) {
        Map<String, String> safeFields = new LinkedHashMap<String, String>();
        if (credentialMode != null) {
            safeFields.put("credentialMode", credentialMode);
        }
        return new ResolvedInfrastructureConnection(
                source, source.getDataId(), "service.example.test:3306", "synthetic-user",
                state, "SUCCESS", null, safeFields, secrets, copies);
    }

    private static InfrastructureConnectionVO exportVo(
            String id,
            String env,
            String productType,
            String accessMode,
            String handoffProfile,
            String reasonCode,
            List<String> allowedActions) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .environment(env)
                .providerType("ALIYUN_MSE")
                .regionId("cn-test")
                .instanceId("inst-" + env)
                .instanceName("qa-config-nacos")
                .namespace(env)
                .namespaceId("ns-" + env)
                .namespaceName(env + " namespace")
                .group("public")
                .dataId(id + "_conn.properties")
                .configFormat("properties")
                .category("DATABASE")
                .productType(productType)
                .displayName(id)
                .endpointSummary("service.example.test:3306")
                .principalSummary("synthetic-user")
                .detailFields(Collections.singletonMap("database", "app"))
                .secretState(SecretState.AVAILABLE)
                .parseStatus("SUCCESS")
                .architectureType("DATABASE")
                .accessMode(accessMode)
                .connectivityStatus("REACHABLE")
                .credentialHandoffProfile(handoffProfile)
                .reasonCode(reasonCode)
                .snapshotVersion("snapshot-20261208-080000-1")
                .allowedExportFormats(Arrays.asList("SAFE_METADATA_JSON", "SPRING_BOOT_2_3_PROPERTIES"))
                .allowedActions(allowedActions)
                .build();
    }

    private static InfrastructureConnectionSnapshotCache.DiscoveryKey emptyDiscoveryKey() {
        return new InfrastructureConnectionSnapshotCache.DiscoveryKey(
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), "");
    }

    private static Map<String, String> mapOf(String... entries) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], entries[i + 1]);
        }
        return map;
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                while ((n = input.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                entries.put(entry.getName(), out.toByteArray());
            }
        }
        return entries;
    }

    private static final class SimpleMirrorDocMapper implements InfrastructureConnectionSearchDocMapper {
        private final InfrastructureConnectionSnapshotCache cache;
        private final InfrastructureConnectionSnapshotCodec codec;

        SimpleMirrorDocMapper(InfrastructureConnectionSnapshotCache cache,
                              InfrastructureConnectionSnapshotCodec codec) {
            this.cache = cache;
            this.codec = codec;
        }

        private List<InfrastructureConnectionSearchDoc> docs(String snapshotVersion) {
            Optional<InfrastructureConnectionSnapshotCache.CachedSnapshot> snap =
                    cache.findSnapshot(snapshotVersion, NOW);
            if (!snap.isPresent()) {
                return Collections.emptyList();
            }
            List<InfrastructureConnectionSearchDoc> out = new ArrayList<InfrastructureConnectionSearchDoc>();
            for (InfrastructureConnectionVO vo : snap.get().getList().getRecords()) {
                InfrastructureConnectionSearchDoc doc = new InfrastructureConnectionSearchDoc();
                doc.setConnectionId(vo.getConnectionId());
                doc.setSnapshotVersion(snapshotVersion);
                doc.setEnvironment(vo.getEnvironment());
                doc.setProductType(vo.getProductType());
                doc.setCategory(vo.getCategory());
                doc.setParseStatus(vo.getParseStatus());
                doc.setConnectivityStatus(vo.getConnectivityStatus());
                doc.setDetailJson(codec.encodeRecord(vo));
                out.add(doc);
            }
            return out;
        }

        @Override public int upsertBatch(List<InfrastructureConnectionSearchDoc> docs) { return 0; }
        @Override public InfrastructureConnectionScopeSummaryVO selectScopeSummary(String o, String s, String w) {
            long total = docs(s).size();
            return new InfrastructureConnectionScopeSummaryVO(total, 0L, 0L, 0L, 0L);
        }
        @Override public int deleteByOrigin(String origin) { return 0; }
        @Override public InfrastructureConnectionSearchDoc selectByConnectionId(String origin, String id) { return null; }
        @Override public List<InfrastructureConnectionSearchDoc> selectPage(
                String origin, String snapshotVersion, String whereSql, String orderBySql, int offset, int pageSize) {
            List<InfrastructureConnectionSearchDoc> all = docs(snapshotVersion);
            int from = Math.min(Math.max(offset, 0), all.size());
            int to = Math.min(from + Math.max(pageSize, 0), all.size());
            return new ArrayList<InfrastructureConnectionSearchDoc>(all.subList(from, to));
        }
        @Override public long count(String origin, String snapshotVersion, String whereSql) { return docs(snapshotVersion).size(); }
        @Override public List<InfrastructureFacetCountVO> environmentFacets(String o, String s) { return Collections.emptyList(); }
        @Override public List<InfrastructureFacetCountVO> productTypeFacets(String o, String s) { return Collections.emptyList(); }
        @Override public List<InfrastructureFacetCountVO> parseStatusFacets(String o, String s) { return Collections.emptyList(); }
        @Override public List<InfrastructureFacetCountVO> credentialStatusFacets(String o, String s) { return Collections.emptyList(); }
        @Override public List<InfrastructureFacetCountVO> architectureFacets(String o, String s) { return Collections.emptyList(); }
        @Override public int updateVerificationColumns(String o, String c, String s, String cs, Long l, LocalDateTime lv,
                String hs, String hrc, String hrt, String hna) { return 0; }
    }
}

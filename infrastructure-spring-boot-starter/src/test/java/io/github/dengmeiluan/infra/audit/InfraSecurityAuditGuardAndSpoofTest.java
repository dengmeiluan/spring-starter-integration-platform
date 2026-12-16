package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.security.IpAllowlistMatcher;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 4（W5）单元测试：统一 HMAC 安全审计防伪造 IP、统一守卫落账与快筛增强。
 */
class InfraSecurityAuditGuardAndSpoofTest {

    @AfterEach
    void cleanupRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static DataSource h2(String name, String mode) {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:mem:" + name + "_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUsername("sa");
        ds.setPassword("");
        return ds;
    }

    private static InfrastructureAuditDigestService configuredDigest(String key) {
        InfrastructureAuditProperties props = new InfrastructureAuditProperties();
        props.setHmacKey(key);
        return new InfrastructureAuditDigestService(props);
    }

    private static InfrastructureSecurityContext overviewContext(final String username) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(1L, username, Collections.singleton(McpKeyPermissions.OVERVIEW));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };
    }

    @Test
    void untrustedDirectPeerSpoofingXffIsIgnoredMarkedCriticalAndHmacSealed() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("task4-spoof-hmac-key"), new McpProperties(), null);

        // 1) 非可信直连（172.16.100.55）伪造 XFF: 127.0.0.1
        MockHttpServletRequest directSpoofReq = new MockHttpServletRequest("GET", "/api/infrastructure/connections/1/secret/reveal");
        directSpoofReq.setRemoteAddr("172.16.100.55");
        directSpoofReq.addHeader("X-Forwarded-For", "127.0.0.1");
        directSpoofReq.addHeader("X-Request-Id", "req-spoof-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(directSpoofReq));

        InfraUser human = new InfraUser(7L, "alice", Collections.singleton("infra:connection:view"));
        InfraSecurityAuditRecord httpDenial = service.recordHttpDenial(directSpoofReq, 403, human, 12L);
        assertEquals("172.16.100.55", httpDenial.getClientIp());
        assertEquals("172.16.100.55", httpDenial.getRemoteIp());
        assertTrue(httpDenial.isXffSpoofSuspected());
        assertEquals(Boolean.TRUE, httpDenial.toMap().get("xffSpoofSuspected"));
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, httpDenial.getRiskLevel());
        assertTrue(httpDenial.getArgsDigest().contains("xffSpoof=true"));
        assertTrue(httpDenial.getArgsDigest().contains("claimedXff=127.0.0.1"));
        assertTrue(service.verifyIntegrity(httpDenial));

        // 2) SPI 事件与人类 UI 兜底路径同样走抗伪造解析并拦截伪造头
        InfraSecurityAuditRecord uiAction = service.recordHumanUiAction(directSpoofReq, 200, "RESOURCE_REFRESH", human, 5L);
        assertEquals("172.16.100.55", uiAction.getClientIp());
        assertEquals("172.16.100.55", uiAction.getRemoteIp());
        assertTrue(uiAction.isXffSpoofSuspected());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, uiAction.getRiskLevel());
        assertTrue(service.verifyIntegrity(uiAction));

        // 3) 恶意 XFF 首跳包含敏感词形如 password=secret123 时：不得因整串判凭据而吞掉 xffSpoof=true 标记
        MockHttpServletRequest secretShapedXff = new MockHttpServletRequest("POST", "/api/infrastructure/config-center/publish");
        secretShapedXff.setRemoteAddr("172.16.100.55");
        secretShapedXff.addHeader("X-Forwarded-For", ";password=SuperSecret999");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(secretShapedXff));

        InfraSecurityAuditRecord infraEvent = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("config-center")
                .action("CONFIG_PUBLISH")
                .userId(7L)
                .username("alice")
                .method("POST")
                .url("/api/infrastructure/config-center/publish")
                .success(true)
                .build());
        assertEquals("172.16.100.55", infraEvent.getClientIp());
        assertTrue(infraEvent.isXffSpoofSuspected());
        assertFalse(infraEvent.getArgsDigest().contains("SuperSecret999"));
        assertTrue(service.verifyIntegrity(infraEvent));
    }

    @Test
    void corporateProxyMultiHopViaNginxNeverFalsePositivesWhileLeftLoopbackSpoofIsCaught() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("task4-corp-hmac-key"), new McpProperties(), null);

        // 1) 正常办公网公司代理多跳经本机 Nginx（左侧无回环/白名单特权 IP）：零误报
        MockHttpServletRequest corpReq = new MockHttpServletRequest("POST", "/api/infrastructure/resource-locator/refresh");
        corpReq.setRemoteAddr("127.0.0.1");
        corpReq.addHeader("X-Forwarded-For", "10.1.2.3, 116.231.1.2");
        corpReq.addHeader("X-Request-Id", "req-corp-1");
        InfraUser bob = new InfraUser(12L, "bob", Collections.singleton("infra:resource-locator:refresh"));

        InfraSecurityAuditRecord corpRecord = service.recordHumanUiAction(corpReq, 200, "RESOURCE_REFRESH", bob, 18L);
        assertEquals("116.231.1.2", corpRecord.getClientIp());
        assertEquals("127.0.0.1", corpRecord.getRemoteIp());
        assertFalse(corpRecord.isXffSpoofSuspected(), "正常办公网多跳绝不能误报 xffSpoofSuspected");
        assertEquals(Boolean.FALSE, corpRecord.toMap().get("xffSpoofSuspected"));
        assertEquals(InfraSecurityAuditRecord.RISK_HIGH, corpRecord.getRiskLevel());
        assertTrue(service.verifyIntegrity(corpRecord));

        // 2) 经可信 Nginx 但左侧注入回环 IP 127.0.0.1：必须识破伪造并升格 CRITICAL
        MockHttpServletRequest spoofViaNginx = new MockHttpServletRequest("GET", "/api/infrastructure/connections/c1/secret/reveal");
        spoofViaNginx.setRemoteAddr("127.0.0.1");
        spoofViaNginx.addHeader("X-Forwarded-For", "127.0.0.1, 192.168.10.175");
        InfraSecurityAuditRecord spoofRec = service.recordHttpDenial(spoofViaNginx, 403, bob, 9L);
        assertEquals("192.168.10.175", spoofRec.getClientIp());
        assertEquals("127.0.0.1", spoofRec.getRemoteIp());
        assertTrue(spoofRec.isXffSpoofSuspected());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, spoofRec.getRiskLevel());
        assertTrue(service.verifyIntegrity(spoofRec));

        // 3) 支持自定义 trustedProxies
        service.setClientIpResolver(new TrustedClientIpResolver(Arrays.asList("127.0.0.1", "10.0.0.5")));
        MockHttpServletRequest customProxyReq = new MockHttpServletRequest("GET", "/api/infrastructure/connections/c1/secret/reveal");
        customProxyReq.setRemoteAddr("10.0.0.5");
        customProxyReq.addHeader("X-Forwarded-For", "192.168.10.22, 10.0.0.5");
        InfraSecurityAuditRecord customRec = service.recordHttpDenial(customProxyReq, 403, bob, 3L);
        assertEquals("192.168.10.22", customRec.getClientIp());
        assertEquals("10.0.0.5", customRec.getRemoteIp());
        assertFalse(customRec.isXffSpoofSuspected());
    }

    @Test
    void recordGuardDenialWritesAllGuardCodesWithHmacAndRequestContextFallback() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("task4-guard-hmac-key"), new McpProperties(), null);

        // 1) 通过 RequestContextHolder 自动补齐 request（request=null, resolvedIp=null）
        MockHttpServletRequest uiReq = new MockHttpServletRequest("GET", "/api/infrastructure/connections/conn-1/secret/reveal");
        uiReq.setRemoteAddr("127.0.0.1");
        uiReq.addHeader("X-Forwarded-For", "192.168.10.88");
        uiReq.addHeader("X-Request-Id", "req-ui-guard");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(uiReq));

        service.recordGuardDenial(
                InfraSecurityAuditRecord.CHANNEL_UI,
                InfraSecurityAuditRecord.ACTOR_HUMAN,
                "42",
                "superadmin",
                InfraSecurityAuditRecord.DOMAIN_CONNECTIONS,
                "infrastructure-connection",
                "CONNECTION_SECRET_REVEAL",
                "connectionId=conn-1;product=REDIS;target=password",
                "qa",
                InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN,
                InfraSecurityAuditRecord.RISK_HIGH,
                "可写连接凭据受安全隔离保护",
                null,
                null,
                false);
        assertEquals(Boolean.TRUE, uiReq.getAttribute(InfraSecurityAuditService.ATTR_AUDITED));
        RequestContextHolder.resetRequestAttributes();

        // 2) MCP IP 白名单拒绝（传入显式 request + resolvedIp，并触发特权 allowlist 左侧伪造检测）
        TrustedClientIpResolver resolver = TrustedClientIpResolver.defaultLocalProxy();
        IpAllowlistMatcher prodAllowlist = IpAllowlistMatcher.of(Collections.singletonList("172.16.21.230"));
        MockHttpServletRequest mcpReq = new MockHttpServletRequest("POST", "/mcp");
        mcpReq.setRemoteAddr("127.0.0.1");
        mcpReq.addHeader("X-Forwarded-For", "172.16.21.230, 192.168.10.175");
        mcpReq.addHeader("X-Request-Id", "req-mcp-ip");
        TrustedClientIpResolver.ResolvedClientIp mcpResolved = resolver.resolve(mcpReq);
        boolean mcpSpoof = mcpResolved.isSpoofSuspected(prodAllowlist);
        assertTrue(mcpSpoof);

        service.recordGuardDenial(
                InfraSecurityAuditRecord.CHANNEL_MCP,
                InfraSecurityAuditRecord.ACTOR_AI_AGENT,
                null,
                "anonymous",
                InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS,
                "infrastructure-mcp",
                "MCP_HTTP_ACCESS",
                "path=/mcp",
                null,
                InfraSecurityAuditService.GUARD_MCP_IP_DENIED,
                InfraSecurityAuditRecord.RISK_HIGH,
                "当前来源 IP 不在 MCP 允许访问的登记服务器白名单内",
                mcpReq,
                mcpResolved,
                mcpSpoof);

        // 3) INTERNAL_SYNC_IP_DENIED & DBX_EXPORT_IP_DENIED & PROD_PLATFORM_LINK_SECRET_FORBIDDEN & MASKED_CONFIG_WRITE_FORBIDDEN
        MockHttpServletRequest syncReq = new MockHttpServletRequest("GET", "/internal/sync/es-connections");
        syncReq.setRemoteAddr("192.168.10.59");
        service.recordGuardDenial(
                InfraSecurityAuditRecord.CHANNEL_SYSTEM,
                InfraSecurityAuditRecord.ACTOR_MACHINE,
                null,
                "internal-sync",
                InfraSecurityAuditRecord.DOMAIN_SECURITY,
                "infrastructure-sync",
                "INTERNAL_SYNC_ES_CONNECTIONS",
                "path=/internal/sync/es-connections",
                "prod",
                InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED,
                InfraSecurityAuditRecord.RISK_CRITICAL,
                "内部同步来源 IP 未授权",
                syncReq,
                null,
                false);

        MockHttpServletRequest dbxReq = new MockHttpServletRequest("GET", "/api/infrastructure/connections/dbx-config");
        dbxReq.setRemoteAddr("172.16.100.55");
        service.recordGuardDenial(
                InfraSecurityAuditRecord.CHANNEL_UI,
                InfraSecurityAuditRecord.ACTOR_HUMAN,
                "88",
                "ops",
                InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT,
                "infrastructure-export",
                "DBX_CONFIG_EXPORT",
                "scope=non-production",
                "qa",
                InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED,
                InfraSecurityAuditRecord.RISK_HIGH,
                "DBX 导出来源 IP 未授权",
                dbxReq,
                null,
                false);

        List<InfraSecurityAuditRecord> all = service.query(new InfraSecurityAuditFilter());
        assertEquals(4, all.size());
        for (InfraSecurityAuditRecord rec : all) {
            assertEquals(InfraSecurityAuditRecord.OUTCOME_DENIED, rec.getOutcome());
            assertEquals(rec.getGuardTriggered(), rec.getErrorCode());
            assertTrue(service.verifyIntegrity(rec), "guard=" + rec.getGuardTriggered() + " 必须 HMAC 验签通过");
        }

        InfraSecurityAuditRecord mcpSaved = all.stream()
                .filter(r -> InfraSecurityAuditService.GUARD_MCP_IP_DENIED.equals(r.getGuardTriggered()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("192.168.10.175", mcpSaved.getClientIp());
        assertEquals("127.0.0.1", mcpSaved.getRemoteIp());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, mcpSaved.getRiskLevel(),
                "存在 XFF 伪造特征时风险等级必须强制升格为 CRITICAL");
        assertTrue(mcpSaved.isXffSpoofSuspected());
        assertTrue(mcpSaved.getArgsDigest().contains("claimedXff=172.16.21.230"));

        InfraSecurityAuditRecord uiSaved = all.stream()
                .filter(r -> InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN.equals(r.getGuardTriggered()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("192.168.10.88", uiSaved.getClientIp());
        assertEquals("127.0.0.1", uiSaved.getRemoteIp());
        assertEquals("req-ui-guard", uiSaved.getRequestId());
        assertFalse(uiSaved.isXffSpoofSuspected());
    }

    @Test
    void inMemoryAndJdbcStoresFilterGuardTriggersXffSpoofOnlyAndCountProdGuards() {
        InfraSecurityAuditFilter normTest = new InfraSecurityAuditFilter();
        assertTrue(normTest.normalizedGuardTriggers().isEmpty());
        normTest.setGuardTriggered("  ALL ");
        assertTrue(normTest.normalizedGuardTriggers().isEmpty());
        normTest.setGuardTriggered(" , , ");
        assertTrue(normTest.normalizedGuardTriggers().isEmpty());
        normTest.setGuardTriggered("mcp_ip_denied, dbx_export_ip_denied , MCP_IP_DENIED");
        assertEquals(Arrays.asList("MCP_IP_DENIED", "DBX_EXPORT_IP_DENIED"), normTest.normalizedGuardTriggers());

        for (String mode : Arrays.asList("InMemory", "PostgreSQL", "MySQL")) {
            InfraSecurityAuditStore store = "InMemory".equals(mode)
                    ? new InMemoryInfraSecurityAuditStore()
                    : new JdbcInfraSecurityAuditStore(h2("task4_filter_" + mode.toLowerCase(), mode));
            InfraSecurityAuditService service = new InfraSecurityAuditService(
                    store, configuredDigest("task4-store-key"), new McpProperties(), null);

            long now = System.currentTimeMillis();
            // 4 条新守卫拦截 + 3 条旧生产守卫 + 1 条普通 PERMISSION_DENIED + 1 条正常无守卫记录
            service.recordGuardDenial("UI", "HUMAN", "1", "alice", "CONNECTIONS", "m", "REVEAL",
                    "r1", "qa", InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN,
                    "HIGH", "blocked", directRequest("10.0.0.1", null), null, false);
            service.recordGuardDenial("UI", "HUMAN", "1", "alice", "PLATFORM_LINKS", "m", "PL_REVEAL",
                    "r2", "prod", InfraSecurityAuditService.GUARD_PROD_PLATFORM_LINK_SECRET_FORBIDDEN,
                    "HIGH", "blocked", directRequest("10.0.0.2", null), null, false);
            service.recordGuardDenial("UI", "HUMAN", "1", "alice", "CONFIG_CENTER", "m", "PUBLISH",
                    "r3", "qa", InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN,
                    "HIGH", "blocked", directRequest("10.0.0.3", null), null, false);
            service.recordGuardDenial("MCP", "AI_AGENT", null, "anonymous", "MCP_ACCESS", "m", "MCP_CALL",
                    "r4", null, InfraSecurityAuditService.GUARD_MCP_IP_DENIED,
                    "HIGH", "ip denied", directRequest("172.16.100.55", "127.0.0.1"), null, false);
            service.recordGuardDenial("SYSTEM", "MACHINE", null, "internal-sync", "SECURITY", "m", "SYNC",
                    "r5", "prod", InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED,
                    "CRITICAL", "sync ip denied", directRequest("192.168.10.59", "127.0.0.1"), null, false);
            service.recordGuardDenial("UI", "HUMAN", "2", "bob", "DBX_EXPORT", "m", "DBX",
                    "r6", "qa", InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED,
                    "HIGH", "dbx ip denied", directRequest("10.0.0.6", null), null, false);

            store.append(legacyRecord("old-prod-ban", now - 500, "PROD_WRITE_BAN", null));
            store.append(legacyRecord("old-export-guard", now - 400, "EXPORT_GUARD", null));
            store.append(legacyRecord("old-ip-not-allowed", now - 300, "IP_NOT_ALLOWED", null));
            store.append(legacyRecord("normal-perm-denied", now - 200, "PERMISSION_DENIED", null));
            store.append(legacyRecord("normal-ok", now - 100, null, null));

            // 1) 单值 guardTriggered
            InfraSecurityAuditFilter singleGuard = new InfraSecurityAuditFilter();
            singleGuard.setGuardTriggered("writable_secret_ui_forbidden");
            assertEquals(1L, store.count(singleGuard), "mode=" + mode);
            assertEquals("WRITABLE_SECRET_UI_FORBIDDEN", store.query(singleGuard).get(0).getGuardTriggered());

            // 2) 逗号多值 guardTriggered
            InfraSecurityAuditFilter multiGuard = new InfraSecurityAuditFilter();
            multiGuard.setGuardTriggered("MCP_IP_DENIED, INTERNAL_SYNC_IP_DENIED, DBX_EXPORT_IP_DENIED");
            assertEquals(3L, store.count(multiGuard), "mode=" + mode);
            assertEquals(3, store.query(multiGuard).size(), "mode=" + mode);

            // 3) xffSpoofOnly=true
            InfraSecurityAuditFilter spoofOnly = new InfraSecurityAuditFilter();
            spoofOnly.setXffSpoofOnly(true);
            assertEquals(2L, store.count(spoofOnly), "mode=" + mode);
            List<InfraSecurityAuditRecord> spoofRows = store.query(spoofOnly);
            assertEquals(2, spoofRows.size(), "mode=" + mode);
            for (InfraSecurityAuditRecord r : spoofRows) {
                assertTrue(r.isXffSpoofSuspected(), "mode=" + mode);
            }

            // 4) 组合筛选：guardTriggered + xffSpoofOnly=true
            InfraSecurityAuditFilter combined = new InfraSecurityAuditFilter();
            combined.setGuardTriggered("MCP_IP_DENIED,DBX_EXPORT_IP_DENIED");
            combined.setXffSpoofOnly(true);
            assertEquals(1L, store.count(combined), "mode=" + mode);
            assertEquals("MCP_IP_DENIED", store.query(combined).get(0).getGuardTriggered());

            // 5) 参数化 SQL 防注入：含引号 payload 不抛异常且返回 0
            InfraSecurityAuditFilter injectionFilter = new InfraSecurityAuditFilter();
            injectionFilter.setGuardTriggered("MCP_IP_DENIED' OR '1'='1");
            assertEquals(0L, store.count(injectionFilter), "mode=" + mode);

            // 6) summary.prodGuardCount 统计 6 个新守卫 + 3 个既有生产守卫 = 9
            InfraSecurityAuditSummary sum = store.summary(null, null);
            assertEquals(9L, sum.getProdGuardCount(), "mode=" + mode);
        }
    }

    @Test
    void legacyRecordsWithoutXffSpoofTagPassJdbcRoundTripHmacVerification() {
        InfrastructureAuditDigestService digest = configuredDigest("task4-legacy-hmac-key");
        for (String mode : Arrays.asList("PostgreSQL", "MySQL")) {
            JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(
                    h2("task4_legacy_" + mode.toLowerCase(), mode));
            InfraSecurityAuditService service = new InfraSecurityAuditService(
                    store, digest, new McpProperties(), null);

            long now = System.currentTimeMillis();
            InfraSecurityAuditRecord legacyNoArgs = legacyRecord("leg-no-args", now - 2000L, "PROD_WRITE_BAN", null);
            legacyNoArgs.setIntegrityHash(digest.digest(InfraSecurityAuditService.canonicalSealInput(legacyNoArgs)));

            InfraSecurityAuditRecord legacyWithJsonArgs = legacyRecord(
                    "leg-json-args", now - 1000L, null, "{\"action\":\"list\",\"environments\":[\"qa\"]}");
            legacyWithJsonArgs.setActorOwner("alice");
            legacyWithJsonArgs.setIntegrityHash(digest.digest(InfraSecurityAuditService.canonicalSealInput(legacyWithJsonArgs)));

            store.append(legacyNoArgs);
            store.append(legacyWithJsonArgs);

            // 新增一条含 xffSpoof=true 标记的守卫拒绝记录混合同表存储
            service.recordGuardDenial("MCP", "AI_AGENT", null, "anonymous", "MCP_ACCESS", "mcp",
                    "MCP_CALL", "path=/mcp", null, InfraSecurityAuditService.GUARD_MCP_IP_DENIED,
                    "HIGH", "ip denied", directRequest("172.16.100.55", "127.0.0.1"), null, false);

            List<InfraSecurityAuditRecord> all = service.query(new InfraSecurityAuditFilter());
            assertEquals(3, all.size(), "mode=" + mode);
            for (InfraSecurityAuditRecord rec : all) {
                assertTrue(service.verifyIntegrity(rec), "存量行与新行 HMAC 必须 100% 验签通过, id=" + rec.getId() + ", mode=" + mode);
            }
            InfraSecurityAuditRecord fetchedLegacy = all.stream()
                    .filter(r -> "leg-json-args".equals(r.getId()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertFalse(fetchedLegacy.isXffSpoofSuspected());
            assertEquals(Boolean.FALSE, fetchedLegacy.toMap().get("xffSpoofSuspected"));
        }
    }

    @Test
    void controllerSupportsGuardTriggeredAndXffSpoofOnlyParamsAndPreservesLegacyOverloads() throws Exception {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("task4-ctrl-hmac-key"), new McpProperties(), null);

        service.recordGuardDenial("UI", "HUMAN", "1", "alice", "CONNECTIONS", "m", "REVEAL",
                "conn=c1", "qa", InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN,
                "HIGH", "blocked", directRequest("10.0.0.1", null), null, false);
        service.recordGuardDenial("MCP", "AI_AGENT", null, "anonymous", "MCP_ACCESS", "m", "MCP_CALL",
                "path=/mcp", null, InfraSecurityAuditService.GUARD_MCP_IP_DENIED,
                "HIGH", "ip denied", directRequest("172.16.100.55", "127.0.0.1"), null, false);

        InfrastructureSecurityAuditController controller =
                new InfrastructureSecurityAuditController(service, overviewContext("auditor"));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        // 1) GET /events?guardTriggered=...&xffSpoofOnly=true
        mockMvc.perform(get("/api/infrastructure/audit/events")
                        .param("guardTriggered", "MCP_IP_DENIED,DBX_EXPORT_IP_DENIED")
                        .param("xffSpoofOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.records[0].guardTriggered", is("MCP_IP_DENIED")))
                .andExpect(jsonPath("$.data.records[0].xffSpoofSuspected", is(true)));

        // 2) GET /events?guardTriggered=WRITABLE_SECRET_UI_FORBIDDEN
        mockMvc.perform(get("/api/infrastructure/audit/events")
                        .param("guardTriggered", "WRITABLE_SECRET_UI_FORBIDDEN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.records[0].xffSpoofSuspected", is(false)));

        // 3) GET /export.csv?guardTriggered=MCP_IP_DENIED&xffSpoofOnly=true
        MvcResult csvRes = mockMvc.perform(get("/api/infrastructure/audit/export.csv")
                        .param("guardTriggered", "MCP_IP_DENIED")
                        .param("xffSpoofOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Infra-Audit-Export-Rows", "1"))
                .andReturn();
        String csvText = csvRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(csvText.contains("MCP_IP_DENIED"));
        assertFalse(csvText.contains("WRITABLE_SECRET_UI_FORBIDDEN"));

        // 4) 旧重载直接 Java 调用向后兼容
        Map<String, Object> legacyEventsBody = controller.events(
                1, 50, null, null, null, null, null, null, null, null, false, null, null)
                .getBody().getData();
        assertNotNull(legacyEventsBody);
        assertTrue(((Number) legacyEventsBody.get("total")).longValue() >= 2L);
        assertEquals(200, controller.exportCsv(null, null, null, null, null, null, null, null,
                false, null, null, 100).getStatusCodeValue());
    }

    @Test
    void auditAutoConfigurationWiresTrustedProxiesIntoSecurityAuditService() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureSecurityAuditAutoConfiguration.class))
                .withUserConfiguration(AuditPropertiesTestConfig.class)
                .withPropertyValues(
                        "infrastructure.audit.hmac-key=autoconfig-trusted-proxy-hmac",
                        "infrastructure.audit.trusted-proxies=127.0.0.1,10.0.0.5")
                .run(ctx -> {
                    InfraSecurityAuditService auditService = ctx.getBean(InfraSecurityAuditService.class);
                    MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/infrastructure/connections/c1/secret/reveal");
                    req.setRemoteAddr("10.0.0.5");
                    req.addHeader("X-Forwarded-For", "172.16.21.230");
                    InfraSecurityAuditRecord rec = auditService.recordHttpDenial(
                            req, 403, new InfraUser(1L, "alice", Collections.singleton("infra:connection:view")), 5L);
                    assertEquals("172.16.21.230", rec.getClientIp());
                    assertEquals("10.0.0.5", rec.getRemoteIp());
                    assertFalse(rec.isXffSpoofSuspected(), "配置在 infrastructure.audit.trusted-proxies 内的代理不得误报伪造");
                });
    }

    @EnableConfigurationProperties(InfrastructureAuditProperties.class)
    static class AuditPropertiesTestConfig {
    }

    private static MockHttpServletRequest directRequest(String remoteAddr, String xff) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/infrastructure/test");
        req.setRemoteAddr(remoteAddr);
        if (xff != null) {
            req.addHeader("X-Forwarded-For", xff);
        }
        return req;
    }

    private static InfraSecurityAuditRecord legacyRecord(String id, long at, String guard, String argsDigest) {
        InfraSecurityAuditRecord r = new InfraSecurityAuditRecord();
        r.setId(id);
        r.setOccurredAt(at);
        r.setChannel(InfraSecurityAuditRecord.CHANNEL_UI);
        r.setActorType(InfraSecurityAuditRecord.ACTOR_HUMAN);
        r.setActorId("1");
        r.setActorName("alice");
        r.setDomain(InfraSecurityAuditRecord.DOMAIN_CONNECTIONS);
        r.setModule("test");
        r.setAction("TEST_ACTION");
        r.setEnvironment("qa");
        r.setMethod("POST");
        r.setPath("/api/infrastructure/test");
        r.setOutcome(guard == null ? InfraSecurityAuditRecord.OUTCOME_SUCCESS : InfraSecurityAuditRecord.OUTCOME_DENIED);
        r.setRiskLevel(guard == null ? InfraSecurityAuditRecord.RISK_LOW : InfraSecurityAuditRecord.RISK_CRITICAL);
        r.setGuardTriggered(guard);
        r.setClientIp("10.0.0.1");
        r.setRemoteIp("10.0.0.1");
        r.setRequestId("req-" + id);
        r.setDurationMs(5L);
        r.setArgsDigest(argsDigest);
        return r;
    }
}

package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyStore;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.sql.DataSource;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 统一基础设施安全与 MCP 审计底座端到端单元测试。
 */
class UnifiedSecurityAuditPlaneTest {

    @AfterEach
    void cleanRequestContext() {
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

    private static InfrastructureSecurityContext stubSecurityContext(final Long id, final String username) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(id, username, Collections.singleton(McpKeyPermissions.OVERVIEW));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };
    }

    @Test
    void bridgingLoggerDelegatesToHostEnrichesHttpContextAndPreservesNoOpType() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("unit-test-hmac-secret-key"), new McpProperties(), null);
        // 2026-12-08 安全收口：默认仅信任本机环回反代（127.0.0.1 / ::1），此处显式声明测试反代 10.0.0.5 为可信反代
        service.setClientIpResolver(new TrustedClientIpResolver(Arrays.asList("127.0.0.1", "::1", "10.0.0.5")));

        List<InfraAuditEvent> hostCaptured = new ArrayList<InfraAuditEvent>();
        InfrastructureAuditLogger hostLogger = hostCaptured::add;
        BridgingInfrastructureAuditLogger bridging =
                new BridgingInfrastructureAuditLogger(hostLogger, () -> service);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/infrastructure/connections/dbx-config");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "192.168.10.22, 10.0.0.5");
        request.addHeader("X-Request-Id", "req-bridge-001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        bridging.audit(InfraAuditEvent.builder()
                .module("infrastructure")
                .action("DBX_PRODUCTION_EXPORT")
                .userId(42L)
                .username("alice")
                .method("GET")
                .url("/api/infrastructure/connections/dbx-config")
                .success(true)
                .resource("scope=all,env=prod,connections=12")
                .build());

        assertEquals(1, hostCaptured.size(), "宿主审计 logger 必须透明收到原始事件");
        assertEquals(Boolean.TRUE, request.getAttribute(InfraSecurityAuditService.ATTR_AUDITED),
                "HTTP 请求应标记已审计（防止兜底过滤器重复记录）");

        List<InfraSecurityAuditRecord> records = service.query(new InfraSecurityAuditFilter());
        assertEquals(1, records.size());
        InfraSecurityAuditRecord rec = records.get(0);
        assertEquals(InfraSecurityAuditRecord.CHANNEL_UI, rec.getChannel());
        assertEquals(InfraSecurityAuditRecord.ACTOR_HUMAN, rec.getActorType());
        assertEquals("42", rec.getActorId());
        assertEquals("alice", rec.getActorName());
        assertEquals(InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT, rec.getDomain());
        assertEquals("prod", rec.getEnvironment());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, rec.getRiskLevel());
        assertEquals("192.168.10.22", rec.getClientIp());
        assertEquals("10.0.0.5", rec.getRemoteIp());
        assertEquals("req-bridge-001", rec.getRequestId());
        assertNotNull(rec.getIntegrityHash());
        assertTrue(service.verifyIntegrity(rec), "HMAC 封签必须通过常量时间核验");

        // NoOp 包装子类保持 instanceof NoOpInfrastructureAuditLogger 契约
        BridgingInfrastructureAuditLogger.BridgingNoOp noOpWrapped =
                new BridgingInfrastructureAuditLogger.BridgingNoOp(
                        new NoOpInfrastructureAuditLogger(), () -> service);
        assertTrue(noOpWrapped instanceof NoOpInfrastructureAuditLogger);
        noOpWrapped.audit(InfraAuditEvent.builder()
                .module("基础设施")
                .action("VERIFY")
                .method("WS")
                .url("/ws/infrastructure#VERIFY")
                .success(true)
                .resource("receipt=r-1;job=j-1")
                .build());
        assertEquals(2, service.count(new InfraSecurityAuditFilter()));
    }

    @Test
    void mcpRecorderBridgesCallsAndDenialsAndMirrorsHighRiskBackToHostWithoutRecursion() {
        InMemoryInfraSecurityAuditStore unifiedStore = new InMemoryInfraSecurityAuditStore();
        List<InfraAuditEvent> hostMirrorSink = new ArrayList<InfraAuditEvent>();
        final BridgingInfrastructureAuditLogger[] wrappedHolder = new BridgingInfrastructureAuditLogger[1];

        InfraSecurityAuditService service = new InfraSecurityAuditService(
                unifiedStore,
                configuredDigest("mcp-hmac-key"),
                new McpProperties(),
                () -> wrappedHolder[0]);
        // 刻意传包装后的 BridgingInfrastructureAuditLogger，验证双向镜像绝不触发无限递归或重复落库
        wrappedHolder[0] = new BridgingInfrastructureAuditLogger(hostMirrorSink::add, () -> service);

        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), new McpProperties(), System::currentTimeMillis, service);

        // 1. 普通低危只读调用：进统一审计，不镜像宿主 sys_audit_log
        McpCallAudit lowRead = new McpCallAudit();
        lowRead.setMethod("tools/call");
        lowRead.setTool("infra_connections");
        lowRead.setAt(System.currentTimeMillis());
        lowRead.setOk(true);
        lowRead.setMs(25L);
        lowRead.setKeyId("kid-ro");
        lowRead.setKeyName("cursor-ro");
        lowRead.setIp("10.1.2.3");
        lowRead.setRequestId("req-mcp-ro");
        lowRead.setCredentialScope("endpoint");
        lowRead.setArgsDigest("{\"action\":\"list\",\"environments\":[\"qa\"]}");
        recorder.record(lowRead);

        // 2. 生产写红线拦截：进统一审计 (CRITICAL + PROD_WRITE_BAN) 且镜像回宿主
        McpCallAudit blockedWrite = new McpCallAudit();
        blockedWrite.setMethod("tools/call");
        blockedWrite.setTool("infra_config_center");
        blockedWrite.setAt(System.currentTimeMillis() + 1L);
        blockedWrite.setOk(false);
        blockedWrite.setMs(8L);
        blockedWrite.setKeyId("kid-ops");
        blockedWrite.setKeyName("ops-agent");
        blockedWrite.setIp("10.1.2.9");
        blockedWrite.setRequestId("req-mcp-prod-ban");
        blockedWrite.setArgsDigest("{\"action\":\"publish-config\",\"namespaceId\":\"prod\",\"content\":\"***\"}");
        recorder.record(blockedWrite);

        // 3. 安全拒绝链 logDenied：持久落盘 (outcome=DENIED, risk=CRITICAL/HIGH) 且镜像回宿主
        recorder.logDenied(403, -32003, "kid-op",
                new McpCallAuditRecorder.McpCallContextView("req-denied-1", "10.1.2.9", "curl/8", "POST /mcp"),
                "tools/call", "POST /mcp");

        // 4. 桥接器遇到 McpAccessService 通用 tool.action 行时跳过重复记录（因 recorder 已挂载）
        wrappedHolder[0].audit(InfraAuditEvent.builder()
                .module("infrastructure-mcp")
                .action("infra_connections.list")
                .username("cursor-ro")
                .method("MCP")
                .url("/mcp#infra_connections.list")
                .success(true)
                .resource("ok")
                .build());

        assertEquals(3L, service.count(new InfraSecurityAuditFilter()),
                "统一账本应精确收录 3 条（低危读 + 生产写拦截 + logDenied），不因双向镜像或通用桥接产生重复");
        assertEquals(3, hostMirrorSink.size(),
                "宿主 logger 收到：2 条高危/拦截 MCP 镜像（基础设施-MCP）+ 1 条直接透传的 McpAccessService.audit");
        long mirroredCount = hostMirrorSink.stream()
                .filter(e -> "基础设施-MCP".equals(e.getModule()))
                .count();
        assertEquals(2L, mirroredCount, "高危生产写拦截 + logDenied 必须镜像回宿主 sys_audit_log（module=基础设施-MCP）");

        InfraSecurityAuditFilter guardFilter = new InfraSecurityAuditFilter();
        guardFilter.setGuardOnly(true);
        List<InfraSecurityAuditRecord> guarded = service.query(guardFilter);
        assertEquals(2, guarded.size());
        assertTrue(guarded.stream().anyMatch(r -> "PROD_WRITE_BAN".equals(r.getGuardTriggered())));
        assertTrue(guarded.stream().anyMatch(r -> "PERMISSION_DENIED".equals(r.getGuardTriggered())
                && InfraSecurityAuditRecord.OUTCOME_DENIED.equals(r.getOutcome())));
    }

    @Test
    void jdbcStoreSupportsH2PgAndMysqlDialectsWithFilterPaginationSummaryAndPrune() {
        for (String mode : Arrays.asList("PostgreSQL", "MySQL")) {
            DataSource ds = h2("sec_audit_" + mode.toLowerCase(), mode);
            JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(ds);
            // 幂等二次初始化不得报错
            store.ensureSchema();

            long now = System.currentTimeMillis();
            long old = now - 40L * 86_400_000L;

            store.append(record("id-1", now - 3000, "UI", "HUMAN", "alice", "DBX_EXPORT",
                    "DBX_PRODUCTION_EXPORT", "prod", "SUCCESS", "CRITICAL", null, "10.0.0.1", "req-1"));
            store.append(record("id-2", now - 2000, "MCP", "AI_AGENT", "ops-bot", "CONFIG_CENTER",
                    "infra_config_center.publish-config", "prod", "DENIED", "CRITICAL", "PROD_WRITE_BAN", "10.0.0.2", "req-2"));
            store.append(record("id-3", now - 1000, "WS", "HUMAN", "bob", "CONNECTIONS",
                    "VERIFY", "qa", "SUCCESS", "MEDIUM", null, "10.0.0.3", "req-3"));
            store.append(record("id-old", old, "UI", "HUMAN", "legacy", "SECURITY",
                    "OLD_OP", "qa", "FAILED", "LOW", null, "10.0.0.4", "req-old"));

            assertEquals(4L, store.count(new InfraSecurityAuditFilter()), "dialect=" + mode);

            // 分页 + 风险组合筛选 HIGH_CRITICAL
            InfraSecurityAuditFilter highFilter = new InfraSecurityAuditFilter();
            highFilter.setRiskLevel("HIGH_CRITICAL");
            highFilter.setPageNum(1);
            highFilter.setPageSize(1);
            assertEquals(2L, store.count(highFilter));
            List<InfraSecurityAuditRecord> page1 = store.query(highFilter);
            assertEquals(1, page1.size());
            assertEquals("id-2", page1.get(0).getId());
            highFilter.setPageNum(2);
            List<InfraSecurityAuditRecord> page2 = store.query(highFilter);
            assertEquals(1, page2.size());
            assertEquals("id-1", page2.get(0).getId());

            // 关键词 + guardOnly + channel
            InfraSecurityAuditFilter mcpGuard = new InfraSecurityAuditFilter();
            mcpGuard.setChannel("MCP");
            mcpGuard.setGuardOnly(true);
            mcpGuard.setKeyword("publish");
            assertEquals(1L, store.count(mcpGuard));

            // 汇总 KPI
            InfraSecurityAuditSummary sum = store.summary(null, null);
            assertEquals(4L, sum.getTotal());
            assertEquals(2L, sum.getUiCount());
            assertEquals(1L, sum.getMcpCount());
            assertEquals(1L, sum.getWsCount());
            assertEquals(1L, sum.getDeniedCount());
            assertEquals(2L, sum.getHighRiskCount());
            assertEquals(1L, sum.getProdGuardCount());
            assertEquals(Long.valueOf(1L), sum.getByDomain().get("DBX_EXPORT"));

            // Prune 清理过期数据
            int removed = store.prune(30);
            assertEquals(1, removed);
            assertEquals(3L, store.count(new InfraSecurityAuditFilter()));
        }
    }

    @Test
    void hmacIntegrityDetectsTamperingAndMasksAllSecretMaterial() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("super-secret-hmac-key-2026"), new McpProperties(), null);

        InfraSecurityAuditRecord saved = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("基础设施")
                .action("CONNECTION_REVEAL")
                .username("alice")
                .method("POST")
                .url("/api/infrastructure/connections/c1/secret/reveal")
                .success(false)
                .errorMsg("Bearer eyJhbGciOiJIUzI1NiJ9.secret password=MyRawPassword99! imcp_abcdef1234567890")
                .resource("conn=c1;passwd=SuperSecretValue;token=tok_xyz999")
                .build());

        assertNotNull(saved.getIntegrityHash());
        assertEquals(64, saved.getIntegrityHash().length());
        assertTrue(service.verifyIntegrity(saved));

        // 零秘钥泄露断言
        assertFalse(saved.getResource().contains("SuperSecretValue"));
        assertFalse(saved.getResource().contains("tok_xyz999"));
        assertFalse(saved.getErrorSummary().contains("MyRawPassword99!"));
        assertFalse(saved.getErrorSummary().contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(saved.getErrorSummary().contains("imcp_abcdef1234567890"));

        // 篡改任一字段，HMAC 验签立即失败
        saved.setOutcome(InfraSecurityAuditRecord.OUTCOME_SUCCESS);
        assertFalse(service.verifyIntegrity(saved), "篡改 outcome 后防篡改封签必须失效");

        // 未配置 hmacKey 时 integrityHash 诚实留 null
        InfraSecurityAuditService noHmac = new InfraSecurityAuditService(
                new InMemoryInfraSecurityAuditStore(), null, new McpProperties(), null);
        InfraSecurityAuditRecord unsealed = noHmac.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("基础设施").action("TEST").method("GET").url("/api/infrastructure/test").success(true).build());
        assertFalse(noHmac.isHmacEnabled());
        assertNull(unsealed.getIntegrityHash());
    }

    @Test
    void csvExportPreventsFormulaInjectionAndControllerServesNoStoreEndpoints() throws Exception {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("csv-hmac-key"), new McpProperties(), null);

        store.append(record("id-csv", System.currentTimeMillis(), "UI", "HUMAN", "=CMD|' /C calc'!A0",
                "SECURITY", "+MALICIOUS_ACTION", "qa", "DENIED", "HIGH", "PERMISSION_DENIED", "10.0.0.9", "req-csv"));

        InfrastructureSecurityAuditController controller = new InfrastructureSecurityAuditController(
                service, stubSecurityContext(1L, "auditor"));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(get("/api/infrastructure/audit/events")
                        .param("channel", "UI")
                        .param("guardOnly", "true")
                        .param("pageNum", "1")
                        .param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.code", is(200)))
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.hmacEnabled", is(true)))
                .andExpect(jsonPath("$.data.records[0].id", is("id-csv")));

        mockMvc.perform(get("/api/infrastructure/audit/summary"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.deniedCount", is(1)))
                .andExpect(jsonPath("$.data.hmacEnabled", is(true)));

        MvcResult csvRes = mockMvc.perform(get("/api/infrastructure/audit/export.csv")
                        .param("channel", "UI"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().string("X-Infra-Audit-Export-Rows", "1"))
                .andReturn();
        String csvText = csvRes.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csvText.startsWith("\uFEFFoccurredAt,id,channel,"), "CSV 必须带 UTF-8 BOM 与固定列头");
        assertTrue(csvText.contains("'=CMD|' /C calc'!A0"), "以 = 开头的单元格必须前缀单引号防公式注入");
        assertTrue(csvText.contains("'+MALICIOUS_ACTION"), "以 + 开头的单元格必须前缀单引号防公式注入");
    }

    @Test
    void auditControllerRestrictsConnectionViewOnlyToSelfExactActorAndBlocksSummaryAndNullUser() throws Exception {
        DataSource ds = h2("sec_audit_rbac", "PostgreSQL");
        JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(ds);
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, null, new McpProperties(), null);
        long now = System.currentTimeMillis();
        store.append(record("r-alice", now - 300, "UI", "HUMAN", "alice",
                "CONNECTIONS", "VIEW", "qa", "SUCCESS", "LOW", null, "10.0.0.1", "req-1"));
        store.append(record("r-alice-admin", now - 200, "UI", "HUMAN", "alice_admin",
                "DBX_EXPORT", "DBX_PRODUCTION_EXPORT", "prod", "SUCCESS", "CRITICAL", null, "10.0.0.2", "req-2"));
        store.append(record("r-bob", now - 100, "UI", "HUMAN", "bob",
                "CONNECTIONS", "REVEAL", "prod", "DENIED", "HIGH", "PERMISSION_DENIED", "10.0.0.3", "req-3"));

        // 1) 仅持 infra:connection:view（无 infra:mcp:overview）：严格精确限定本人 actorName，且 /summary 403
        InfrastructureSecurityContext viewOnlyCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(10L, "alice", Collections.singleton("infra:connection:view"));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentUser();
            }
        };
        MockMvc viewOnlyMvc = MockMvcBuilders.standaloneSetup(
                new InfrastructureSecurityAuditController(service, viewOnlyCtx)).build();

        viewOnlyMvc.perform(get("/api/infrastructure/audit/events").param("actor", "bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.scope", is("self")))
                .andExpect(jsonPath("$.data.records[0].id", is("r-alice")))
                .andExpect(jsonPath("$.data.records[0].actorName", is("alice")));

        MvcResult selfCsv = viewOnlyMvc.perform(get("/api/infrastructure/audit/export.csv").param("actor", "bob"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Infra-Audit-Export-Rows", "1"))
                .andReturn();
        String selfCsvText = selfCsv.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(selfCsvText.contains("r-alice"));
        assertFalse(selfCsvText.contains("r-alice-admin"), "精确 actorName 匹配不得泄露前缀同名的 alice_admin");
        assertFalse(selfCsvText.contains("r-bob"), "不得导出他人审计记录");

        viewOnlyMvc.perform(get("/api/infrastructure/audit/summary"))
                .andExpect(status().isForbidden());

        // 2) 无当前用户（fail-closed）：全部 403
        InfrastructureSecurityContext anonymousCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return null;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
        MockMvc anonMvc = MockMvcBuilders.standaloneSetup(
                new InfrastructureSecurityAuditController(service, anonymousCtx)).build();
        anonMvc.perform(get("/api/infrastructure/audit/events")).andExpect(status().isForbidden());
        anonMvc.perform(get("/api/infrastructure/audit/summary")).andExpect(status().isForbidden());
        anonMvc.perform(get("/api/infrastructure/audit/export.csv")).andExpect(status().isForbidden());
    }

    @Test
    void denialFilterCapturesUnaudited401And403AndSkipsAlreadyAuditedRequests() throws Exception {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, null, new McpProperties(), null);
        InfrastructureSecurityDenialAuditFilter filter = new InfrastructureSecurityDenialAuditFilter(
                () -> service, () -> stubSecurityContext(99L, "bob"));

        // 1. 401 未认证拦截
        MockHttpServletRequest req401 = new MockHttpServletRequest("GET", "/api/infrastructure/connections");
        req401.setRemoteAddr("10.9.8.7");
        MockHttpServletResponse res401 = new MockHttpServletResponse();
        filter.doFilter(req401, res401, new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) {
                resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            }
        }));

        // 2. 403 越权拦截
        MockHttpServletRequest req403 = new MockHttpServletRequest("POST", "/api/infrastructure/mcp/keys");
        req403.setRemoteAddr("10.9.8.8");
        MockHttpServletResponse res403 = new MockHttpServletResponse();
        filter.doFilter(req403, res403, new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) {
                resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            }
        }));

        // 3. 已经由业务审计记录过的 403 不重复写入
        MockHttpServletRequest reqAlreadyAudited = new MockHttpServletRequest("POST", "/api/infrastructure/connections/export");
        reqAlreadyAudited.setAttribute(InfraSecurityAuditService.ATTR_AUDITED, Boolean.TRUE);
        MockHttpServletResponse resAlreadyAudited = new MockHttpServletResponse();
        filter.doFilter(reqAlreadyAudited, resAlreadyAudited, new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) {
                resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            }
        }));

        // 4. 非 /api/infrastructure 路径忽略
        MockHttpServletRequest reqOther = new MockHttpServletRequest("GET", "/other/api");
        MockHttpServletResponse resOther = new MockHttpServletResponse();
        filter.doFilter(reqOther, resOther, new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
                resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            }
        }));

        List<InfraSecurityAuditRecord> records = service.query(new InfraSecurityAuditFilter());
        assertEquals(2, records.size(), "仅记录未审计过的 /api/infrastructure 401/403");
        assertTrue(records.stream().anyMatch(r -> "AUTH_FAILED".equals(r.getGuardTriggered())
                && "HTTP_401".equals(r.getErrorCode())));
        assertTrue(records.stream().anyMatch(r -> "PERMISSION_DENIED".equals(r.getGuardTriggered())
                && "HTTP_403".equals(r.getErrorCode())
                && "bob".equals(r.getActorName())));
    }

    @Test
    void mcpSessionSecurityAuditActionRequiresOverviewPermissionAndReturnsUnifiedEvents() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, configuredDigest("mcp-session-key"), new McpProperties(), null);
        store.append(record("u-1", System.currentTimeMillis() - 100, "UI", "HUMAN", "admin",
                "DBX_EXPORT", "DBX_PRODUCTION_EXPORT", "prod", "SUCCESS", "CRITICAL", null, "10.0.0.1", "r1"));
        store.append(record("m-1", System.currentTimeMillis(), "MCP", "AI_AGENT", "ops-bot",
                "CONFIG_CENTER", "infra_config_center.publish-config", "prod", "DENIED", "CRITICAL",
                "PROD_WRITE_BAN", "10.0.0.2", "r2"));

        McpToolInvoker invoker = new McpToolInvoker(null, null, null);
        invoker.setSecurityAuditService(service);

        // 缺 infra:mcp:overview 权限 → -32003 拒绝
        McpPrincipal noOverview = new McpPrincipal("reader",
                new HashSet<String>(Collections.singletonList("infra:connection:view")), false);
        McpException denied = assertThrows(McpException.class, () ->
                invoker.invoke(noOverview, "infra_session", "security-audit", new HashMap<String, Object>()));
        assertEquals(-32003, denied.getCode());

        // 持 infra:mcp:overview 权限 → 查询 UI + MCP 统一事件与汇总
        McpPrincipal auditor = new McpPrincipal("auditor",
                new HashSet<String>(Collections.singletonList(McpKeyPermissions.OVERVIEW)), false);
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("guardOnly", Boolean.TRUE);
        args.put("limit", Integer.valueOf(10));
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) invoker.invoke(
                auditor, "infra_session", "security-audit", args);

        assertEquals(Boolean.TRUE, result.get("available"));
        assertEquals(Long.valueOf(1L), result.get("total"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("records");
        assertEquals(1, rows.size());
        assertEquals("PROD_WRITE_BAN", rows.get(0).get("guardTriggered"));
        @SuppressWarnings("unchecked")
        Map<String, Object> sum = (Map<String, Object>) result.get("summary");
        assertEquals(Long.valueOf(2L), sum.get("total"));
        assertEquals(Long.valueOf(1L), sum.get("uiCount"));
        assertEquals(Long.valueOf(1L), sum.get("mcpCount"));

        // 超限 limit → -32602
        Map<String, Object> badArgs = new HashMap<String, Object>();
        badArgs.put("limit", Integer.valueOf(500));
        McpException invalid = assertThrows(McpException.class, () ->
                invoker.invoke(auditor, "infra_session", "security-audit", badArgs));
        assertEquals(-32602, invalid.getCode());
    }

    @Test
    void systemAndInternalSyncTasksAreClassifiedAsSystemMachineNeverUi() {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, null, new McpProperties(), null);

        // 1. /internal/sync/** 端点请求（即使存在活跃 HttpServletRequest 且 method=GET）→ SYSTEM / MACHINE
        MockHttpServletRequest internalReq = new MockHttpServletRequest("GET", "/internal/sync/es-connections");
        internalReq.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(internalReq));

        InfraSecurityAuditRecord syncRec = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("infrastructure-internal-sync")
                .action("INTERNAL_SYNC_ES_CONNECTIONS")
                .username("internal-sync")
                .method("GET")
                .url("/internal/sync/es-connections")
                .success(true)
                .resource("endpoint=es-connections;total=3;delivered=3")
                .build());
        assertEquals(InfraSecurityAuditRecord.CHANNEL_SYSTEM, syncRec.getChannel());
        assertEquals(InfraSecurityAuditRecord.ACTOR_MACHINE, syncRec.getActorType());

        // 2. /internal/sync 内部触发的系统自动化凭据拉取（method=INTERNAL, user=null）→ SYSTEM / MACHINE + 完整中文动作
        InfraSecurityAuditRecord internalHandoff = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("基础设施")
                .action("系统自动化凭据拉取")
                .method("INTERNAL")
                .url("/api/infrastructure/connections/handoff")
                .success(false)
                .errorMsg("HANDOFF_DENIED")
                .resource("connection=es-prod;env=prod;product=ELASTICSEARCH;result=DENY")
                .build());
        assertEquals(InfraSecurityAuditRecord.CHANNEL_SYSTEM, internalHandoff.getChannel());
        assertEquals(InfraSecurityAuditRecord.ACTOR_MACHINE, internalHandoff.getActorType());
        assertEquals("系统自动化凭据拉取", internalHandoff.getAction());

        // 3. 无 HTTP 请求的定时任务（method=INTERNAL, user=null）→ SYSTEM / MACHINE
        RequestContextHolder.resetRequestAttributes();
        InfraSecurityAuditRecord scheduledHandoff = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("基础设施")
                .action("系统自动化凭据拉取")
                .method("INTERNAL")
                .url("/api/infrastructure/connections/handoff")
                .success(true)
                .resource("connection=es-qa;env=qa;result=ALLOW")
                .build());
        assertEquals(InfraSecurityAuditRecord.CHANNEL_SYSTEM, scheduledHandoff.getChannel());
        assertEquals(InfraSecurityAuditRecord.ACTOR_MACHINE, scheduledHandoff.getActorType());

        // 4. 真实登录人类发起的 handoff（显示只读秘密）→ UI / HUMAN
        InfraSecurityAuditRecord humanHandoff = service.recordFromInfraEvent(InfraAuditEvent.builder()
                .module("基础设施")
                .action("显示只读秘密")
                .userId(7L)
                .username("zhangsan")
                .method("INTERNAL")
                .url("/api/infrastructure/connections/handoff")
                .success(true)
                .resource("connection=mysql-prod;env=prod;result=ALLOW")
                .build());
        assertEquals(InfraSecurityAuditRecord.CHANNEL_UI, humanHandoff.getChannel());
        assertEquals(InfraSecurityAuditRecord.ACTOR_HUMAN, humanHandoff.getActorType());
        assertEquals("7", humanHandoff.getActorId());
        assertEquals("zhangsan", humanHandoff.getActorName());
        assertEquals("显示只读秘密", humanHandoff.getAction());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, humanHandoff.getRiskLevel());
    }

    @Test
    void mcpKeyOwnerResolutionPopulatesAtWriteTimeBackfillsLegacyRowsAndPreservesHmac() {
        InMemoryMcpKeyStore keyStore = new InMemoryMcpKeyStore();
        McpKeyRecord key = new McpKeyRecord();
        key.setId("uIDZiu99887766");
        key.setPrefix("infra_mcp_uIDZiu");
        key.setName("e2e-sd-tmp");
        key.setOwner("zhangsan");
        keyStore.create(key);

        Function<String, String> resolver =
                InfrastructureSecurityAuditAutoConfiguration.buildKeyOwnerResolver(() -> keyStore);

        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfrastructureAuditDigestService digest = configuredDigest("owner-hmac-key-2026");

        // 1) 先模拟历史存量记录（写入时尚无 keyOwnerResolver，actorOwner=null，按旧口径封签）
        InfraSecurityAuditService legacyService = new InfraSecurityAuditService(
                store, digest, new McpProperties(), null);
        McpCallAudit legacyCall = new McpCallAudit();
        legacyCall.setMethod("tools/call");
        legacyCall.setTool("infra_connections");
        legacyCall.setAt(System.currentTimeMillis() - 5000L);
        legacyCall.setOk(true);
        legacyCall.setKeyId("uIDZiu99887766");
        legacyCall.setKeyName("e2e-sd-tmp");
        InfraSecurityAuditRecord legacySaved = legacyService.recordFromMcpCall(legacyCall);
        assertNull(legacySaved.getActorOwner());
        assertTrue(legacyService.verifyIntegrity(legacySaved));

        // 2) 升级后挂载 keyOwnerResolver
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, digest, new McpProperties(), null, null, System::currentTimeMillis, resolver);

        // 2a) 新 MCP 调用：写时自动解析 actorOwner 并纳入 HMAC 防篡改保护
        McpCallAudit newCall = new McpCallAudit();
        newCall.setMethod("tools/call");
        newCall.setTool("infra_resources");
        newCall.setAt(System.currentTimeMillis() - 1000L);
        newCall.setOk(true);
        newCall.setKeyId("uIDZiu99887766");
        newCall.setKeyName("e2e-sd-tmp");
        InfraSecurityAuditRecord newSaved = service.recordFromMcpCall(newCall);
        assertEquals("zhangsan", newSaved.getActorOwner());
        assertTrue(service.verifyIntegrity(newSaved));
        InfraSecurityAuditRecord tampered = newSaved.copy();
        tampered.setActorOwner("lisi");
        assertFalse(service.verifyIntegrity(tampered), "篡改新记录的 actorOwner 必须令 HMAC 失效");

        // 2b) MCP 拒绝（只传 6 位 id 前缀 uIDZiu → actorName=key:uIDZiu）：同样解析出归属人 zhangsan
        InfraSecurityAuditRecord deniedSaved = service.recordFromMcpDenied(403, -32003, "uIDZiu",
                new McpCallAuditRecorder.McpCallContextView("req-d1", "10.0.0.5", "cursor", "POST /mcp"),
                "tools/call", "POST /mcp");
        assertEquals("key:uIDZiu", deniedSaved.getActorName());
        assertEquals("zhangsan", deniedSaved.getActorOwner());

        // 2c) 读时对历史行懒补全展示用 actorOwner，不修改底层 store 且不破坏历史封签
        List<InfraSecurityAuditRecord> queried = service.query(new InfraSecurityAuditFilter());
        assertEquals(3, queried.size());
        InfraSecurityAuditRecord legacyQueried = queried.stream()
                .filter(r -> legacySaved.getId().equals(r.getId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("zhangsan", legacyQueried.getActorOwner(), "历史 MCP 记录查询时应懒补全归属人");
        assertNull(legacySaved.getActorOwner(), "懒补全不得原地篡改底层 store 中的历史记录");
        assertTrue(service.verifyIntegrity(legacyQueried), "历史行懒补全后原有 HMAC 仍必须 100% 通过验签");

        // 2d) 异常 store 零故障降级为 null
        McpKeyStore brokenStore = new McpKeyStore() {
            @Override public List<McpKeyRecord> list() { throw new IllegalStateException("db down"); }
            @Override public McpKeyRecord findById(String id) { throw new IllegalStateException("db down"); }
            @Override public McpKeyRecord findByHash(String keyHash) { return null; }
            @Override public McpKeyRecord create(McpKeyRecord record) { return null; }
            @Override public McpKeyRecord update(McpKeyRecord record) { return null; }
            @Override public McpKeyRecord revoke(String id, long revokedAt) { return null; }
            @Override public void recordCall(McpKeyRecord record) { }
        };
        Function<String, String> brokenResolver =
                InfrastructureSecurityAuditAutoConfiguration.buildKeyOwnerResolver(() -> brokenStore);
        assertNull(brokenResolver.apply("uIDZiu99887766"));
    }

    @Test
    void jdbcUpgradeFromLegacySchemaSupportsActorOwnerActorTypeFilterDistinctHumansAndTopActors() {
        for (String mode : Arrays.asList("PostgreSQL", "MySQL")) {
            DataSource ds = h2("sec_audit_upgrade_" + mode.toLowerCase(), mode);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            // 先创建不含 actor_owner 的旧版表并写入历史行，验证零停机增量 ALTER TABLE
            jdbc.execute("CREATE TABLE infra_security_audit ("
                    + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
                    + "occurred_at BIGINT NOT NULL,"
                    + "channel VARCHAR(16) NOT NULL,"
                    + "actor_type VARCHAR(16) NOT NULL,"
                    + "actor_id VARCHAR(64),"
                    + "actor_name VARCHAR(128),"
                    + "key_id VARCHAR(64),"
                    + "domain VARCHAR(32) NOT NULL,"
                    + "module VARCHAR(64),"
                    + "action VARCHAR(96) NOT NULL,"
                    + "resource VARCHAR(256),"
                    + "environment VARCHAR(16),"
                    + "method VARCHAR(16),"
                    + "path VARCHAR(256),"
                    + "outcome VARCHAR(16) NOT NULL,"
                    + "risk_level VARCHAR(16) NOT NULL,"
                    + "guard_triggered VARCHAR(64),"
                    + "client_ip VARCHAR(64),"
                    + "remote_ip VARCHAR(64),"
                    + "request_id VARCHAR(128),"
                    + "duration_ms BIGINT NOT NULL,"
                    + "credential_scope VARCHAR(32),"
                    + "args_digest VARCHAR(512),"
                    + "error_code VARCHAR(64),"
                    + "error_summary VARCHAR(128),"
                    + "integrity_hash VARCHAR(64))");
            long now = System.currentTimeMillis();
            jdbc.update("INSERT INTO infra_security_audit (id, occurred_at, channel, actor_type, actor_name,"
                    + " key_id, domain, action, outcome, risk_level, duration_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    "legacy-mcp-1", Long.valueOf(now - 5000L), "MCP", "AI_AGENT", "legacy-bot",
                    "legacy-kid", "CONNECTIONS", "infra_connections.list", "SUCCESS", "LOW", Long.valueOf(5L));

            JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(ds);
            // 幂等二次初始化不得报错
            store.ensureSchema();

            // 写入 HUMAN / AI_AGENT（带 actorOwner）/ MACHINE（system & anonymous）记录
            InfraSecurityAuditRecord rHuman1 = record("h-1", now - 4000, "UI", "HUMAN", "alice",
                    "CONNECTIONS", "显示只读秘密", "prod", "SUCCESS", "CRITICAL", null, "10.0.0.1", "r1");
            InfraSecurityAuditRecord rHuman2 = record("h-2", now - 3500, "UI", "HUMAN", "alice",
                    "RESOURCES", "RESOURCE_REFRESH", "qa", "SUCCESS", "HIGH", null, "10.0.0.1", "r2");
            InfraSecurityAuditRecord rAnon401 = record("h-anon", now - 3200, "UI", "HUMAN", "anonymous",
                    "SECURITY", "HTTP_401_GET", "qa", "DENIED", "HIGH", "AUTH_FAILED", "10.0.0.9", "r-anon");
            InfraSecurityAuditRecord rAiAlice = record("ai-1", now - 3000, "MCP", "AI_AGENT", "alice-cursor",
                    "CONFIG_CENTER", "infra_config_center.publish-config", "prod", "DENIED", "CRITICAL",
                    "PROD_WRITE_BAN", "10.0.0.2", "r3");
            rAiAlice.setActorOwner("alice");
            rAiAlice.setKeyId("kid-alice");
            InfraSecurityAuditRecord rAiBob = record("ai-2", now - 2000, "MCP", "AI_AGENT", "bob-agent",
                    "RESOURCES", "infra_resources.search", "qa", "SUCCESS", "LOW", null, "10.0.0.3", "r4");
            rAiBob.setActorOwner("bob");
            rAiBob.setKeyId("kid-bob");
            InfraSecurityAuditRecord rSys = record("sys-1", now - 1000, "SYSTEM", "MACHINE", "internal-sync",
                    "CONNECTIONS", "INTERNAL_SYNC_ES_CONNECTIONS", "prod", "SUCCESS", "LOW", null, "127.0.0.1", "r5");

            store.append(rHuman1);
            store.append(rHuman2);
            store.append(rAnon401);
            store.append(rAiAlice);
            store.append(rAiBob);
            store.append(rSys);

            // 按 actorType 精准筛选
            InfraSecurityAuditFilter humanFilter = new InfraSecurityAuditFilter();
            humanFilter.setActorType("HUMAN");
            assertEquals(3L, store.count(humanFilter), "dialect=" + mode);

            InfraSecurityAuditFilter aiFilter = new InfraSecurityAuditFilter();
            aiFilter.setActorType("AI_AGENT");
            assertEquals(3L, store.count(aiFilter), "dialect=" + mode);

            InfraSecurityAuditFilter machineFilter = new InfraSecurityAuditFilter();
            machineFilter.setActorType("MACHINE");
            assertEquals(1L, store.count(machineFilter), "dialect=" + mode);

            // actor 模糊查询匹配 actorOwner（查 "bob" 命中 bob-agent）
            InfraSecurityAuditFilter ownerSearch = new InfraSecurityAuditFilter();
            ownerSearch.setActor("bob");
            List<InfraSecurityAuditRecord> bobRows = store.query(ownerSearch);
            assertEquals(1, bobRows.size(), "dialect=" + mode);
            assertEquals("ai-2", bobRows.get(0).getId());
            assertEquals("bob", bobRows.get(0).getActorOwner());

            // 汇总 KPI + distinctHumanCount（alice ∪ bob = 2；排除 anonymous / internal-sync）+ 历史行服务层补全 charlie → 3
            InfraSecurityAuditService svc = new InfraSecurityAuditService(
                    store, null, new McpProperties(), null, null, System::currentTimeMillis,
                    k -> "legacy-kid".equals(k) || "legacy-bot".equals(k) ? "charlie" : null);
            InfraSecurityAuditSummary sum = svc.summary(null, null);
            assertEquals(7L, sum.getTotal(), "dialect=" + mode);
            assertEquals(3L, sum.getHumanCount(), "dialect=" + mode);
            assertEquals(3L, sum.getAiCount(), "dialect=" + mode);
            assertEquals(1L, sum.getMachineCount(), "dialect=" + mode);
            assertEquals(3L, sum.getDistinctHumanCount(),
                    "去重活跃人数应为 {alice, bob, charlie}=3（排除 anonymous 与 internal-sync）, dialect=" + mode);

            assertFalse(sum.getTopActors().isEmpty());
            InfraSecurityAuditSummary.ActorStat top1 = sum.getTopActors().get(0);
            assertEquals("alice", top1.getActorName());
            assertEquals("HUMAN", top1.getActorType());
            assertEquals(2L, top1.getTotalCount());
            assertEquals(2L, top1.getHighRiskCount());

            InfraSecurityAuditSummary.ActorStat legacyBotStat = sum.getTopActors().stream()
                    .filter(s -> "legacy-bot".equals(s.getActorName()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals("charlie", legacyBotStat.getActorOwner(), "topActors 中存量 AI 行也应补全归属人");
        }
    }

    @Test
    void twoLayerFiltersCaptureRealHumanAcrossSecurityContextClearingAndAuditUiActions() throws Exception {
        InMemoryInfraSecurityAuditStore store = new InMemoryInfraSecurityAuditStore();
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, null, new McpProperties(), null);

        // 模拟真实 Spring Security 的 ThreadLocal 生命周期：进入过滤链时设认证态，退出 finally 立即清空！
        final AtomicReference<InfraUser> currentSecurityHolder = new AtomicReference<InfraUser>();
        InfrastructureSecurityContext threadLocalSecCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return currentSecurityHolder.get();
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return currentSecurityHolder.get();
            }
        };

        InfrastructureSecurityDenialAuditFilter outerFilter =
                new InfrastructureSecurityDenialAuditFilter(() -> service, () -> threadLocalSecCtx);
        InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter innerFilter =
                new InfrastructureSecurityDenialAuditFilter.HumanActivityAuditFilter(() -> service, () -> threadLocalSecCtx);

        final InfraUser zhangsan = new InfraUser(88L, "zhangsan", Collections.singleton("infra:resource-locator:refresh"));

        // 模拟 Spring Security 过滤链（认证 → 放行到 innerFilter → 捕获 AccessDeniedException 写 403 → finally 清空上下文）
        Filter simulatedSpringSecurity = new Filter() {
            @Override public void init(FilterConfig filterConfig) { }
            @Override public void destroy() { }
            @Override
            public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                    throws IOException, ServletException {
                HttpServletRequest httpReq = (HttpServletRequest) req;
                HttpServletResponse httpRes = (HttpServletResponse) res;
                if ("Bearer valid-token".equals(httpReq.getHeader("Authorization"))) {
                    currentSecurityHolder.set(zhangsan);
                }
                try {
                    chain.doFilter(req, res);
                } catch (AccessDeniedException denied) {
                    httpRes.setStatus(HttpServletResponse.SC_FORBIDDEN);
                } catch (ServletException se) {
                    if (se.getCause() instanceof AccessDeniedException) {
                        httpRes.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    } else {
                        throw se;
                    }
                } finally {
                    // 关键：模拟 SecurityContextPersistenceFilter 在返回外层 filter 之前清空 SecurityContextHolder！
                    currentSecurityHolder.set(null);
                }
            }
        };

        // 1) @PreAuthorize 抛 AccessDeniedException → 冒泡到 ExceptionTranslationFilter 写 403 且清空上下文
        //    外层 filter 必须依然拿到真实操作人 zhangsan（而非 anonymous）！
        MockHttpServletRequest req403 = new MockHttpServletRequest("POST", "/api/infrastructure/mcp/keys");
        req403.addHeader("Authorization", "Bearer valid-token");
        req403.setRemoteAddr("10.2.3.4");
        MockHttpServletResponse res403 = new MockHttpServletResponse();
        MockFilterChain chain403 = new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) {
                throw new AccessDeniedException("missing permission");
            }
        }, simulatedSpringSecurity, innerFilter);
        outerFilter.doFilter(req403, res403, chain403);
        assertEquals(403, res403.getStatus());

        // 2) 已认证人类写操作：POST /resource-locator/refresh?environment=prod → 语义动作 RESOURCE_REFRESH
        MockHttpServletRequest reqRefresh = new MockHttpServletRequest("POST", "/api/infrastructure/resource-locator/refresh");
        reqRefresh.addHeader("Authorization", "Bearer valid-token");
        reqRefresh.addParameter("environment", "prod");
        reqRefresh.setRemoteAddr("10.2.3.5");
        outerFilter.doFilter(reqRefresh, new MockHttpServletResponse(),
                new MockFilterChain(okServlet(200), simulatedSpringSecurity, innerFilter));

        // 3) 已认证人类敏感只读 GET：/config-center/diff?env=uat 和 /cloud/resource-detail
        MockHttpServletRequest reqDiff = new MockHttpServletRequest("GET", "/api/infrastructure/config-center/diff");
        reqDiff.addHeader("Authorization", "Bearer valid-token");
        reqDiff.addParameter("env", "uat");
        outerFilter.doFilter(reqDiff, new MockHttpServletResponse(),
                new MockFilterChain(okServlet(200), simulatedSpringSecurity, innerFilter));

        MockHttpServletRequest reqCloudDetail = new MockHttpServletRequest("GET", "/api/infrastructure/cloud/resource-detail");
        reqCloudDetail.addHeader("Authorization", "Bearer valid-token");
        outerFilter.doFilter(reqCloudDetail, new MockHttpServletResponse(),
                new MockFilterChain(okServlet(200), simulatedSpringSecurity, innerFilter));

        // 4) 已认证人类失败写操作（HTTP 500）→ outcome=FAILED
        MockHttpServletRequest reqFail = new MockHttpServletRequest("PUT", "/api/infrastructure/resource-locator/note");
        reqFail.addHeader("Authorization", "Bearer valid-token");
        outerFilter.doFilter(reqFail, new MockHttpServletResponse(),
                new MockFilterChain(okServlet(500), simulatedSpringSecurity, innerFilter));

        // 5) 噪音/轮询/纯查询双轨 POST 必须一律排除，绝不产生审计行
        for (String[] ignoredCase : new String[][] {
                {"POST", "/api/infrastructure/connections"},
                {"POST", "/api/infrastructure/resource-locator/search"},
                {"POST", "/api/infrastructure/recents/CONNECTION/c1"},
                {"GET", "/api/infrastructure/audit/events"},
                {"GET", "/api/infrastructure/audit/summary"},
                {"GET", "/api/infrastructure/events/stream"},
                {"GET", "/api/infrastructure/resource-locator/options"},
                {"GET", "/api/infrastructure/resource-locator/catalog-stats"},
                {"GET", "/api/infrastructure/connections"}
        }) {
            MockHttpServletRequest r = new MockHttpServletRequest(ignoredCase[0], ignoredCase[1]);
            r.addHeader("Authorization", "Bearer valid-token");
            outerFilter.doFilter(r, new MockHttpServletResponse(),
                    new MockFilterChain(okServlet(200), simulatedSpringSecurity, innerFilter));
        }

        // 6) 已被业务侧写过审计（ATTR_AUDITED=true）的写请求绝不重复记
        MockHttpServletRequest reqAlready = new MockHttpServletRequest("POST", "/api/infrastructure/connections/c1/secret/reveal");
        reqAlready.addHeader("Authorization", "Bearer valid-token");
        outerFilter.doFilter(reqAlready, new MockHttpServletResponse(),
                new MockFilterChain(new HttpServlet() {
                    @Override
                    protected void service(HttpServletRequest req, HttpServletResponse resp) {
                        req.setAttribute(InfraSecurityAuditService.ATTR_AUDITED, Boolean.TRUE);
                        resp.setStatus(200);
                    }
                }, simulatedSpringSecurity, innerFilter));

        List<InfraSecurityAuditRecord> all = service.query(new InfraSecurityAuditFilter());
        assertEquals(5, all.size(), "应精确记录 5 条（403 拒绝 + refresh + diff + cloud-detail + note 失败），零噪音零重复");

        assertTrue(all.stream().anyMatch(r -> "HTTP_403_POST".equals(r.getAction())
                && "DENIED".equals(r.getOutcome())
                && "88".equals(r.getActorId())
                && "zhangsan".equals(r.getActorName())
                && "HUMAN".equals(r.getActorType())),
                "即使 SecurityContextHolder 已被清空，外层 403 兜底仍必须保留真实人类 zhangsan");
        assertTrue(all.stream().anyMatch(r -> "RESOURCE_REFRESH".equals(r.getAction())
                && "UI".equals(r.getChannel())
                && "HUMAN".equals(r.getActorType())
                && "zhangsan".equals(r.getActorName())
                && "prod".equals(r.getEnvironment())
                && "SUCCESS".equals(r.getOutcome())));
        assertTrue(all.stream().anyMatch(r -> "CONFIG_DIFF_VIEW".equals(r.getAction())
                && "uat".equals(r.getEnvironment())
                && "SUCCESS".equals(r.getOutcome())));
        assertTrue(all.stream().anyMatch(r -> "CLOUD_LIVE_DETAIL_QUERY".equals(r.getAction())
                && "RESOURCES".equals(r.getDomain())));
        assertTrue(all.stream().anyMatch(r -> "RESOURCE_NOTE_SAVE".equals(r.getAction())
                && "FAILED".equals(r.getOutcome())
                && "HTTP_500".equals(r.getErrorCode())));
    }

    @Test
    void controllerSupportsActorTypeFilterSelfScopeOwnMcpKeysAndCsvActorOwner() throws Exception {
        DataSource ds = h2("sec_audit_actor_ctrl", "PostgreSQL");
        JdbcInfraSecurityAuditStore store = new JdbcInfraSecurityAuditStore(ds);
        InfraSecurityAuditService service = new InfraSecurityAuditService(
                store, null, new McpProperties(), null);
        long now = System.currentTimeMillis();

        store.append(record("u-alice", now - 400, "UI", "HUMAN", "alice",
                "CONNECTIONS", "显示只读秘密", "qa", "SUCCESS", "HIGH", null, "10.0.0.1", "r1"));
        InfraSecurityAuditRecord mcpAlice = record("m-alice", now - 300, "MCP", "AI_AGENT", "alice-cursor",
                "RESOURCES", "infra_resources.search", "qa", "SUCCESS", "LOW", null, "10.0.0.2", "r2");
        mcpAlice.setActorOwner("alice");
        store.append(mcpAlice);

        InfraSecurityAuditRecord mcpBob = record("m-bob", now - 200, "MCP", "AI_AGENT", "bob-cursor",
                "RESOURCES", "infra_resources.search", "qa", "SUCCESS", "LOW", null, "10.0.0.3", "r3");
        mcpBob.setActorOwner("=CMD|' /C calc'!A0");
        store.append(mcpBob);

        store.append(record("sys-1", now - 100, "SYSTEM", "MACHINE", "internal-sync",
                "CONNECTIONS", "INTERNAL_SYNC_ES_CONNECTIONS", "prod", "SUCCESS", "LOW", null, "127.0.0.1", "r4"));

        // 1) 普通用户仅持 infra:connection:view：可见本人 UI 行 + 本人签发的 MCP 密钥调用，绝不可见他人行
        InfrastructureSecurityContext aliceCtx = new InfrastructureSecurityContext() {
            @Override public InfraUser currentUser() {
                return new InfraUser(10L, "alice", Collections.singleton("infra:connection:view"));
            }
            @Override public InfraUser authenticateToken(String token) { return currentUser(); }
        };
        MockMvc aliceMvc = MockMvcBuilders.standaloneSetup(
                new InfrastructureSecurityAuditController(service, aliceCtx)).build();
        aliceMvc.perform(get("/api/infrastructure/audit/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope", is("self")))
                .andExpect(jsonPath("$.data.total", is(2)));
        aliceMvc.perform(get("/api/infrastructure/audit/events").param("actorType", "AI_AGENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.records[0].id", is("m-alice")))
                .andExpect(jsonPath("$.data.records[0].actorOwner", is("alice")));

        // 2) Overview 用户按 actorType 过滤 + summary 返回人类维度 KPI & topActors + CSV 含 actorOwner 且防公式注入
        MockMvc overviewMvc = MockMvcBuilders.standaloneSetup(
                new InfrastructureSecurityAuditController(service, stubSecurityContext(1L, "auditor"))).build();
        overviewMvc.perform(get("/api/infrastructure/audit/events").param("actorType", "MACHINE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total", is(1)))
                .andExpect(jsonPath("$.data.records[0].id", is("sys-1")));

        overviewMvc.perform(get("/api/infrastructure/audit/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.humanCount", is(1)))
                .andExpect(jsonPath("$.data.aiCount", is(2)))
                .andExpect(jsonPath("$.data.machineCount", is(1)))
                .andExpect(jsonPath("$.data.topActors").isArray());

        MvcResult csvRes = overviewMvc.perform(get("/api/infrastructure/audit/export.csv")
                        .param("actorType", "AI_AGENT"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Infra-Audit-Export-Rows", "2"))
                .andReturn();
        String csvText = csvRes.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csvText.contains(",actorName,actorOwner,keyId,"), "CSV 列头必须包含 actorOwner");
        assertTrue(csvText.contains("'=CMD|' /C calc'!A0"), "actorOwner 列同样必须防公式注入");
    }

    @Test
    void jdbcEscapeLikeWorksAcrossMysqlAndPostgresAndNormalizesLegacySystemRowsWithoutBreakingHmac() {
        InfrastructureAuditDigestService digest = configuredDigest("legacy-sys-hmac-key");
        for (String mode : Arrays.asList("PostgreSQL", "MySQL", "InMemory")) {
            InfraSecurityAuditStore store = "InMemory".equals(mode)
                    ? new InMemoryInfraSecurityAuditStore()
                    : new JdbcInfraSecurityAuditStore(h2("sec_audit_esc_" + mode.toLowerCase(), mode));
            InfraSecurityAuditService service = new InfraSecurityAuditService(
                    store, digest, new McpProperties(), null);

            long now = System.currentTimeMillis();
            // 1) 历史 2.0.440 前存量行：system / internal-sync 无 actorId，被旧版误记为 UI + HUMAN 并已封签
            InfraSecurityAuditRecord legacySys = record("leg-sys", now - 4000, "UI", "HUMAN", "system",
                    "CONNECTIONS", "_______", "prod", "SUCCESS", "MEDIUM", null, "127.0.0.1", "r-leg-sys");
            legacySys.setIntegrityHash(digest.digest(InfraSecurityAuditService.canonicalSealInput(legacySys)));
            InfraSecurityAuditRecord legacySync = record("leg-sync", now - 3500, "UI", "HUMAN", "internal-sync",
                    "CONNECTIONS", "INTERNAL_SYNC_MYSQL", "prod", "SUCCESS", "LOW", null, "127.0.0.1", "r-leg-sync");
            legacySync.setIntegrityHash(digest.digest(InfraSecurityAuditService.canonicalSealInput(legacySync)));
            // 2) 新版 SYSTEM / MACHINE system 行（应与历史 system 在 topActors 中合并为单一 MACHINE 项）
            InfraSecurityAuditRecord newSys = record("new-sys", now - 3000, "SYSTEM", "MACHINE", "system",
                    "CONNECTIONS", "系统自动化凭据拉取", "prod", "SUCCESS", "HIGH", null, "127.0.0.1", "r-new-sys");
            // 3) 真实人类与含特殊通配符（_ / % / !）的行动/名称，验证 ESCAPE '!' 精准字面匹配
            InfraSecurityAuditRecord human = record("real-human", now - 2000, "UI", "HUMAN", "alice_100%!ops",
                    "RESOURCES", "CLOUD_LIVE_DETAIL_QUERY", "qa", "SUCCESS", "LOW", null, "10.0.0.8", "r-human");
            human.setActorId("7");
            InfraSecurityAuditRecord mcp = record("mcp-special", now - 1000, "MCP", "AI_AGENT", "verify-20441-ro",
                    "RESOURCES", "infra_resources.topic-health", "qa", "SUCCESS", "LOW", null, "10.0.0.9", "r-mcp");
            mcp.setActorOwner("alice_100%!ops");

            store.append(legacySys);
            store.append(legacySync);
            store.append(newSys);
            store.append(human);
            store.append(mcp);

            // ESCAPE '!' 精准字面匹配（覆盖 actor 与 keyword 两条 LIKE 链）
            InfraSecurityAuditFilter actorSpecial = new InfraSecurityAuditFilter();
            actorSpecial.setActor("alice_100%!");
            assertEquals(2L, store.count(actorSpecial), "actor LIKE ESCAPE '!' 必须同时命中 actorName 与 actorOwner, mode=" + mode);
            assertEquals(2, store.query(actorSpecial).size(), "mode=" + mode);

            InfraSecurityAuditFilter actorUnderscoreOnly = new InfraSecurityAuditFilter();
            actorUnderscoreOnly.setActor("100%_");
            assertEquals(0L, store.count(actorUnderscoreOnly), "_ 与 % 必须按字面转义而非通配符, mode=" + mode);

            InfraSecurityAuditFilter kwSpecial = new InfraSecurityAuditFilter();
            kwSpecial.setKeyword("CLOUD_LIVE");
            assertEquals(1L, store.count(kwSpecial), "keyword LIKE ESCAPE '!' 必须命中下划线动作, mode=" + mode);
            assertEquals("real-human", store.query(kwSpecial).get(0).getId(), "mode=" + mode);

            // 历史 system / internal-sync 读侧归一化：仅人工操作 / UI 筛选绝不混入后台任务
            InfraSecurityAuditFilter onlyHuman = new InfraSecurityAuditFilter();
            onlyHuman.setActorType("HUMAN");
            assertEquals(1L, store.count(onlyHuman), "actorType=HUMAN 必须排除历史 system/internal-sync, mode=" + mode);
            assertEquals("real-human", store.query(onlyHuman).get(0).getId(), "mode=" + mode);

            InfraSecurityAuditFilter onlyUi = new InfraSecurityAuditFilter();
            onlyUi.setChannel("UI");
            assertEquals(1L, store.count(onlyUi), "channel=UI 必须排除历史 system/internal-sync, mode=" + mode);

            InfraSecurityAuditFilter onlyMachine = new InfraSecurityAuditFilter();
            onlyMachine.setActorType("MACHINE");
            assertEquals(3L, store.count(onlyMachine), "actorType=MACHINE 必须收拢历史 + 新版后台任务, mode=" + mode);

            InfraSecurityAuditFilter onlySystem = new InfraSecurityAuditFilter();
            onlySystem.setChannel("SYSTEM");
            assertEquals(3L, store.count(onlySystem), "channel=SYSTEM 必须收拢历史 + 新版后台任务, mode=" + mode);

            // 历史行落库字段未篡改，HMAC 封签 100% 有效
            List<InfraSecurityAuditRecord> sysRows = store.query(onlySystem);
            InfraSecurityAuditRecord fetchedLegacy = sysRows.stream()
                    .filter(r -> "leg-sys".equals(r.getId()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertTrue(service.verifyIntegrity(fetchedLegacy), "历史行读侧归一化不得破坏既有 HMAC 封签, mode=" + mode);

            // Summary KPI 与 topActors 合并
            InfraSecurityAuditSummary sum = store.summary(null, null);
            assertEquals(5L, sum.getTotal(), "mode=" + mode);
            assertEquals(1L, sum.getUiCount(), "mode=" + mode);
            assertEquals(1L, sum.getMcpCount(), "mode=" + mode);
            assertEquals(3L, sum.getSystemCount(), "mode=" + mode);
            assertEquals(1L, sum.getHumanCount(), "mode=" + mode);
            assertEquals(1L, sum.getAiCount(), "mode=" + mode);
            assertEquals(3L, sum.getMachineCount(), "mode=" + mode);
            assertEquals(1L, sum.getDistinctHumanCount(), "mode=" + mode);
            long systemBuckets = sum.getTopActors().stream()
                    .filter(a -> "system".equals(a.getActorName()))
                    .count();
            assertEquals(1L, systemBuckets, "历史与新版 system 应在 topActors 中合并为单一 MACHINE 项, mode=" + mode);
            InfraSecurityAuditSummary.ActorStat sysStat = sum.getTopActors().stream()
                    .filter(a -> "system".equals(a.getActorName()))
                    .findFirst().orElseThrow(AssertionError::new);
            assertEquals("MACHINE", sysStat.getActorType(), "mode=" + mode);
            assertEquals(2L, sysStat.getTotalCount(), "mode=" + mode);
        }
    }

    private static HttpServlet okServlet(final int status) {
        return new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) {
                resp.setStatus(status);
            }
        };
    }

    private static InfraSecurityAuditRecord record(String id, long at, String channel, String actorType,
                                                   String actorName, String domain, String action, String env,
                                                   String outcome, String risk, String guard, String ip, String reqId) {
        InfraSecurityAuditRecord r = new InfraSecurityAuditRecord();
        r.setId(id);
        r.setOccurredAt(at);
        r.setChannel(channel);
        r.setActorType(actorType);
        r.setActorName(actorName);
        r.setDomain(domain);
        r.setModule("test");
        r.setAction(action);
        r.setEnvironment(env);
        r.setMethod(channel.equals("MCP") ? "MCP" : "POST");
        r.setPath("/api/infrastructure/test");
        r.setOutcome(outcome);
        r.setRiskLevel(risk);
        r.setGuardTriggered(guard);
        r.setClientIp(ip);
        r.setRequestId(reqId);
        r.setDurationMs(10L);
        return r;
    }
}

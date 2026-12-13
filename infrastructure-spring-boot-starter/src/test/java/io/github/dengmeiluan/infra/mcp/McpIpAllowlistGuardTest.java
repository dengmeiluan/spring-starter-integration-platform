package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditFilter;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.config.InfrastructureAuditProperties;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService;
import io.github.dengmeiluan.infra.export.ProductionExportGuard;
import io.github.dengmeiluan.infra.export.ProductionExportProperties;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Task 5（W4）通道一单元测试：MCP 网关 Fail-Closed IP 白名单、抗 XFF 伪造与态势零泄漏。
 */
class McpIpAllowlistGuardTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "mcp-allowlist-test-token";
    private static final List<String> PROD_FIVE_IPS = Arrays.asList(
            "127.0.0.1",
            "::1",
            "172.16.100.248",
            "139.196.51.46",
            "172.16.21.230"
    );

    private static McpProperties properties(boolean ipAllowlistEnabled, List<String> allowedCidrs) {
        McpProperties props = new McpProperties();
        props.setEnabled(true);
        props.setIpAllowlistEnabled(ipAllowlistEnabled);
        props.setAllowedCidrs(allowedCidrs);
        McpProperties.Key key = new McpProperties.Key();
        key.setName("allowlist-tester");
        key.setToken(TOKEN);
        key.setPermissions(Collections.singletonList("infra:connection:view"));
        props.setKeys(Collections.singletonList(key));
        return props;
    }

    private static InfraSecurityAuditService auditService() {
        InfrastructureAuditProperties auditProps = new InfrastructureAuditProperties();
        auditProps.setHmacKey("task5-mcp-allowlist-hmac-key");
        return new InfraSecurityAuditService(
                new InMemoryInfraSecurityAuditStore(),
                new InfrastructureAuditDigestService(auditProps),
                new McpProperties(),
                null);
    }

    private static MockMvc mvc(McpProperties props,
                               InfraSecurityAuditService auditService,
                               AtomicInteger toolCalls) {
        McpAccessService accessService = new McpAccessService(props, new NoOpInfrastructureAuditLogger());
        McpToolDispatcher dispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                toolCalls.incrementAndGet();
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("ok", Boolean.TRUE);
                return result;
            }
        };
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), props);
        recorder.setSecurityAuditService(auditService);
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), accessService, dispatcher, JSON,
                recorder, null, props, props.getPath());
        McpIpAllowlistGuard guard = new McpIpAllowlistGuard(props);
        McpController controller = new McpController(
                handler, props.getPath(), props, recorder, guard, auditService);
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static String callBody() {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"infra_connections\",\"arguments\":{\"action\":\"list\"}}}";
    }

    @Test
    void enabledAllowlistWithEmptyOrInvalidCidrsFailsClosedWith403OnBothPostAndGet() throws Exception {
        McpProperties props = properties(true, Arrays.asList(" ", "localhost", "invalid-host"));
        InfraSecurityAuditService audit = auditService();
        AtomicInteger calls = new AtomicInteger();
        MockMvc mockMvc = mvc(props, audit, calls);

        MvcResult postRes = mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists(McpCallContext.REQUEST_ID_HEADER))
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.error.code").value(-32003))
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"))
                .andReturn();
        assertTrue(postRes.getResponse().getHeader(McpCallContext.REQUEST_ID_HEADER).length() > 0);

        mockMvc.perform(get("/mcp")
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists(McpCallContext.REQUEST_ID_HEADER))
                .andExpect(jsonPath("$.error.code").value(-32003))
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));

        assertEquals(0, calls.get(), "IP 门禁拦截必须在认证和工具派发之前");

        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_MCP_IP_DENIED);
        List<InfraSecurityAuditRecord> rows = audit.query(filter);
        assertEquals(2, rows.size());
        for (InfraSecurityAuditRecord r : rows) {
            assertTrue(audit.verifyIntegrity(r));
            assertEquals(InfraSecurityAuditRecord.CHANNEL_MCP, r.getChannel());
            assertEquals(InfraSecurityAuditRecord.OUTCOME_DENIED, r.getOutcome());
        }
    }

    @Test
    void enforcesFiveProdIpsAndBlocksNonAllowlistedAndSpoofedXffWithCriticalAudit() throws Exception {
        McpProperties props = properties(true, PROD_FIVE_IPS);
        InfraSecurityAuditService audit = auditService();
        AtomicInteger calls = new AtomicInteger();
        MockMvc mockMvc = mvc(props, audit, calls);

        // 1) DM-Crew 172.16.21.230 经本机 Nginx (127.0.0.1) 访问 POST & GET -> 200
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Forwarded-For", "172.16.21.230")
                        .header("X-Real-IP", "172.16.21.230")
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.structuredContent.ok").value(true));

        mockMvc.perform(get("/mcp")
                        .header("X-Forwarded-For", "172.16.21.230")
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transport").value("streamable-http"));

        // 2) 非压缩 IPv6 回环 0:0:0:0:0:0:0:1 与映射 ::ffff:172.16.21.230 -> 200
        mockMvc.perform(get("/mcp")
                        .with(req -> {
                            req.setRemoteAddr("0:0:0:0:0:0:0:1");
                            return req;
                        }))
                .andExpect(status().isOk());

        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("::ffff:172.16.21.230");
                            return req;
                        }))
                .andExpect(status().isOk());
        assertEquals(2, calls.get());

        // 3) 未登记 IP 192.168.10.59（即便不带 Bearer key，也早于 Bearer 校验返回 403 而非 -32001）
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("192.168.10.59");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));

        // 4) 经本机 Nginx 伪造 XFF: 127.0.0.1, 192.168.10.175 -> 403 + xffSpoofSuspected=true + CRITICAL
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Forwarded-For", "127.0.0.1, 192.168.10.175")
                        .header("X-Request-Id", "mcp-spoof-trace-1")
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(header().string(McpCallContext.REQUEST_ID_HEADER, "mcp-spoof-trace-1"))
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));

        // 5) 经本机 Nginx 伪造白名单内 IP 左侧跳 XFF: 172.16.21.230, 192.168.10.175 -> 403 + xffSpoofSuspected=true
        mockMvc.perform(get("/mcp")
                        .header("X-Forwarded-For", "172.16.21.230, 192.168.10.175")
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));

        // 6) 正常公司代理多跳经 Nginx (10.20.30.40, 116.231.5.6) -> 403 但不得误报 xffSpoofSuspected
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(callBody())
                        .with(req -> {
                            req.setRemoteAddr("127.0.0.1");
                            req.addHeader("X-Forwarded-For", "10.20.30.40, 116.231.5.6");
                            return req;
                        }))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));

        InfraSecurityAuditFilter filter = new InfraSecurityAuditFilter();
        filter.setGuardTriggered(InfraSecurityAuditService.GUARD_MCP_IP_DENIED);
        List<InfraSecurityAuditRecord> deniedRows = audit.query(filter);
        assertEquals(4, deniedRows.size());
        for (InfraSecurityAuditRecord r : deniedRows) {
            assertTrue(audit.verifyIntegrity(r));
        }

        InfraSecurityAuditRecord spoofRow = deniedRows.stream()
                .filter(r -> "mcp-spoof-trace-1".equals(r.getRequestId()))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("192.168.10.175", spoofRow.getClientIp());
        assertEquals("127.0.0.1", spoofRow.getRemoteIp());
        assertTrue(spoofRow.isXffSpoofSuspected());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, spoofRow.getRiskLevel());

        InfraSecurityAuditRecord corpRow = deniedRows.stream()
                .filter(r -> "116.231.5.6".equals(r.getClientIp()))
                .findFirst().orElseThrow(AssertionError::new);
        assertFalse(corpRow.isXffSpoofSuspected(), "正常多跳代理不得误报伪造");
    }

    @Test
    void mcpCallContextUsesTrustedClientIpResolverAndPreservesActorFields() {
        MockHttpServletRequest spoofReq = new MockHttpServletRequest("POST", "/mcp");
        spoofReq.setRemoteAddr("172.16.100.55");
        spoofReq.addHeader("X-Forwarded-For", "127.0.0.1");

        McpCallContext ctx = McpCallContext.of(spoofReq);
        assertEquals("172.16.100.55", ctx.getIp(), "直连非可信反代必须忽略伪造 XFF");
        assertEquals("172.16.100.55", ctx.getRemoteIp());
        ctx.setActorKeyId("k-1");
        ctx.setActorKeyName("agent-key");
        assertEquals("k-1", ctx.getActorKeyId());
        assertEquals("agent-key", ctx.getActorKeyName());

        MockHttpServletRequest customProxyReq = new MockHttpServletRequest("POST", "/mcp");
        customProxyReq.setRemoteAddr("10.0.0.5");
        customProxyReq.addHeader("X-Forwarded-For", "172.16.21.230");
        McpCallContext customCtx = McpCallContext.of(
                customProxyReq, new TrustedClientIpResolver(Collections.singletonList("10.0.0.5")));
        assertEquals("172.16.21.230", customCtx.getIp());
        assertEquals("10.0.0.5", customCtx.getRemoteIp());
        assertTrue(customCtx.isViaTrustedProxy());
        assertEquals("172.16.21.230", customCtx.effectiveClientIp(true));
        assertEquals("10.0.0.5", customCtx.effectiveClientIp(false));

        // 畸形 XFF 来自可信反代：getIp() 为 null，effectiveClientIp(true) 必须 fail-closed 返回 null（绝不回落 remoteIp）
        MockHttpServletRequest malformedProxyReq = new MockHttpServletRequest("POST", "/mcp");
        malformedProxyReq.setRemoteAddr("127.0.0.1");
        malformedProxyReq.addHeader("X-Forwarded-For", "127.0.0.1, bad-host.local");
        McpCallContext malformedCtx = McpCallContext.of(malformedProxyReq);
        assertTrue(malformedCtx.isViaTrustedProxy());
        assertNull(malformedCtx.getIp());
        assertEquals("127.0.0.1", malformedCtx.getRemoteIp());
        assertNull(malformedCtx.effectiveClientIp(true), "畸形 XFF 经可信反代必须 fail-closed，绝不回落 remoteIp");
        assertEquals("127.0.0.1", malformedCtx.effectiveClientIp(false));

        // 非可信直连：viaTrustedProxy=false，即使 trustForwardedFor=true 也只认 remoteIp
        assertFalse(ctx.isViaTrustedProxy());
        assertEquals("172.16.100.55", ctx.effectiveClientIp(true));
        McpCallContext untrustedManual = new McpCallContext();
        untrustedManual.setIp("10.20.1.2");
        untrustedManual.setRemoteIp("192.168.10.55");
        untrustedManual.setViaTrustedProxy(false);
        assertEquals("192.168.10.55", untrustedManual.effectiveClientIp(true));
    }

    @Test
    @SuppressWarnings("unchecked")
    void invokeDbxConfigFailsClosedForHttpMissingClientIpWhileKeepingPureStdioExempt() {
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.30.40");
        fields.put("port", "3306");
        fields.put("database", "order_db");
        fields.put("username", "ro_user");
        InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                .environment("prod").detailFields(fields).build();
        InfrastructureConnectionVO qa = InfrastructureConnectionVO.builder()
                .connectionId("c-qa").displayName("订单库").productType("MYSQL")
                .environment("qa").detailFields(fields).build();
        when(connSvc.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(prod, qa), null, null, null, false));

        ProductionExportProperties exportProps = new ProductionExportProperties();
        exportProps.setEnabled(true);
        exportProps.setTrustForwardedFor(true);
        exportProps.setAllowMcpProductionExport(true);
        exportProps.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard guard = new ProductionExportGuard(exportProps, cache, JSON);
        ConnectionExportAuthorizationService authSvc = mock(ConnectionExportAuthorizationService.class);
        when(authSvc.consumeMachineTicket("ticket-valid")).thenReturn(true);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                connSvc,
                mock(InfrastructureResourceLocatorService.class));
        invoker.setProductionExportGateway(authSvc, exportProps);
        invoker.setProductionExportGuard(guard);
        invoker.setObjectMapper(JSON);

        McpPrincipal superAdmin = new McpPrincipal("ops-admin",
                new HashSet<String>(Arrays.asList("infra:connection:view", ProductionExportProperties.PERMISSION)),
                false);

        // 1) HTTP 上下文（getHttp() != null）但畸形 XFF 导致 clientIp == null -> 即使携带 exportToken 也必须 fail-closed 拦截，且不消耗票据
        MockHttpServletRequest badXffHttpReq = new MockHttpServletRequest("POST", "/mcp");
        badXffHttpReq.setRemoteAddr("127.0.0.1");
        badXffHttpReq.addHeader("X-Forwarded-For", "127.0.0.1, bad-host.local");
        McpCallContext badHttpCtx = McpCallContext.of(badXffHttpReq);
        McpCallContext prev = McpCallContext.enter(badHttpCtx);
        try {
            Map<String, Object> httpBlocked = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config",
                    Collections.<String, Object>singletonMap("exportToken", "ticket-valid"));
            assertEquals("non-production", httpBlocked.get("scope"));
            assertEquals(Integer.valueOf(1), httpBlocked.get("omittedProduction"));
            assertTrue(String.valueOf(httpBlocked.get("note")).contains(ProductionExportGuard.REASON_IP_NOT_ALLOWED));
        } finally {
            McpCallContext.restore(prev);
        }
        verify(authSvc, never()).consumeMachineTicket(anyString());

        // 2) 纯 stdio 上下文（http == null 且无 IP）仍豁免 IP 校验，合法票据可放行
        McpCallContext stdioCtx = new McpCallContext();
        stdioCtx.setHttp(null);
        prev = McpCallContext.enter(stdioCtx);
        try {
            Map<String, Object> stdioAllowed = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config",
                    Collections.<String, Object>singletonMap("exportToken", "ticket-valid"));
            assertEquals("all", stdioAllowed.get("scope"));
            assertEquals(Integer.valueOf(0), stdioAllowed.get("omittedProduction"));
        } finally {
            McpCallContext.restore(prev);
        }
        verify(authSvc).consumeMachineTicket("ticket-valid");
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminOverviewExposesPostureWithoutLeakingAnyIpAddress() throws Exception {
        McpProperties defaultProps = new McpProperties();
        assertFalse(defaultProps.isIpAllowlistEnabled(), "starter 默认 false 兼容嵌入式单测");
        assertEquals(TrustedClientIpResolver.DEFAULT_TRUSTED_PROXIES, defaultProps.getTrustedProxies());

        Map<String, Object> disabledOverview = McpAdminOverview.of(defaultProps, new McpToolRegistry());
        Map<String, Object> disabledPosture = (Map<String, Object>) disabledOverview.get("ipAllowlist");
        assertNotNull(disabledPosture);
        assertEquals(Boolean.FALSE, disabledPosture.get("enabled"));
        assertEquals("DISABLED", disabledPosture.get("mode"));
        assertEquals(Integer.valueOf(0), disabledPosture.get("allowedCount"));
        assertEquals(Boolean.FALSE, disabledPosture.get("failClosed"));

        McpProperties emptyEnforced = properties(true, Collections.<String>emptyList());
        Map<String, Object> emptyPosture = (Map<String, Object>)
                McpAdminOverview.of(emptyEnforced, new McpToolRegistry()).get("ipAllowlist");
        assertEquals(Boolean.TRUE, emptyPosture.get("enabled"));
        assertEquals("FAIL_CLOSED_EMPTY", emptyPosture.get("mode"));
        assertEquals(Integer.valueOf(0), emptyPosture.get("allowedCount"));
        assertEquals(Boolean.TRUE, emptyPosture.get("failClosed"));

        McpProperties enforcedFive = properties(true, PROD_FIVE_IPS);
        Map<String, Object> enforcedOverview = McpAdminOverview.of(enforcedFive, new McpToolRegistry());
        Map<String, Object> enforcedPosture = (Map<String, Object>) enforcedOverview.get("ipAllowlist");
        assertEquals(Boolean.TRUE, enforcedPosture.get("enabled"));
        assertEquals("ENFORCED", enforcedPosture.get("mode"));
        assertEquals(Integer.valueOf(5), enforcedPosture.get("allowedCount"));
        assertEquals(Boolean.FALSE, enforcedPosture.get("failClosed"));

        String json = JSON.writeValueAsString(enforcedOverview);
        for (String secretIp : PROD_FIVE_IPS) {
            assertFalse(json.contains(secretIp), "McpAdminOverview 严禁回显具体 IP: " + secretIp);
        }
        JsonNode root = JSON.readTree(json);
        assertEquals("ENFORCED", root.path("ipAllowlist").path("mode").asText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void officeNetworkAllowedOnMcpStillCannotExportProductionDbxAndExternalIpIsBlocked() throws Exception {
        // Review Focus #4/#5：MCP 允许双生产机 5 IP + 办公网段 192.168.0.0/16，
        // 但 ProductionExportGuard 仍严格锁死精确 5 IP（不含 192.168.0.0/16）：
        // 1) 办公网 192.168.10.175 经 Nginx 访问 /mcp 返回 200，但调 dbx-config 试图导出生产连接被拒并降级仅测试域；
        // 2) 外部陌生公网 IP 203.0.113.9 与伪造 XFF 127.0.0.1, 203.0.113.9 仍返回 403 MCP_IP_DENIED + CRITICAL 审计。
        List<String> mcpWithOffice = Arrays.asList(
                "127.0.0.1", "::1", "172.16.100.248", "139.196.51.46", "172.16.21.230", "192.168.0.0/16");
        McpProperties mcpProps = properties(true, mcpWithOffice);
        InfraSecurityAuditService audit = auditService();
        AtomicInteger toolCalls = new AtomicInteger();
        MockMvc mockMvc = mvc(mcpProps, audit, toolCalls);

        // 办公网 192.168.10.175 经可信 Nginx 访问 /mcp -> 200
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Forwarded-For", "192.168.10.175")
                        .with(r -> {
                            r.setRemoteAddr("127.0.0.1");
                            return r;
                        })
                        .content(callBody()))
                .andExpect(status().isOk());
        assertEquals(1, toolCalls.get());

        // 外部陌生公网 IP 伪造 XFF -> 403 MCP_IP_DENIED + CRITICAL 审计
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Forwarded-For", "127.0.0.1, 203.0.113.9")
                        .with(r -> {
                            r.setRemoteAddr("127.0.0.1");
                            return r;
                        })
                        .content(callBody()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.data.errorCode").value("MCP_IP_DENIED"));
        InfraSecurityAuditFilter mcpDenyFilter = new InfraSecurityAuditFilter();
        mcpDenyFilter.setGuardTriggered(InfraSecurityAuditService.GUARD_MCP_IP_DENIED);
        List<InfraSecurityAuditRecord> deniedRows = audit.query(mcpDenyFilter);
        assertEquals(1, deniedRows.size());
        assertTrue(deniedRows.get(0).isXffSpoofSuspected());
        assertEquals(InfraSecurityAuditRecord.RISK_CRITICAL, deniedRows.get(0).getRiskLevel());

        // 办公网 192.168.10.175 调 infra_connections.dbx-config：ProductionExportGuard 仅允许精确 5 IP -> 拒绝生产导出并降级 non-production
        InfrastructureConnectionService connSvc = mock(InfrastructureConnectionService.class);
        Map<String, String> fields = new LinkedHashMap<String, String>();
        fields.put("host", "10.20.30.40");
        fields.put("port", "3306");
        fields.put("database", "order_db");
        fields.put("username", "order_app");
        InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                .environment("prod").detailFields(fields).build();
        InfrastructureConnectionVO qa = InfrastructureConnectionVO.builder()
                .connectionId("c-qa").displayName("测试库").productType("MYSQL")
                .environment("qa").detailFields(fields).build();
        when(connSvc.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(prod, qa), null, null, null, false));

        ProductionExportProperties exportProps = new ProductionExportProperties();
        exportProps.setEnabled(true);
        exportProps.setTrustForwardedFor(true);
        exportProps.setAllowMcpProductionExport(true);
        exportProps.setAllowedCidrs(PROD_FIVE_IPS);
        InMemoryInfrastructureCache cache = new InMemoryInfrastructureCache();
        ProductionExportGuard exportGuard = new ProductionExportGuard(exportProps, cache, JSON);
        ConnectionExportAuthorizationService authSvc = mock(ConnectionExportAuthorizationService.class);
        when(authSvc.consumeMachineTicket("ticket-valid")).thenReturn(true);

        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                connSvc,
                mock(InfrastructureResourceLocatorService.class));
        invoker.setProductionExportGateway(authSvc, exportProps);
        invoker.setProductionExportGuard(exportGuard);
        invoker.setObjectMapper(JSON);

        McpPrincipal superAdmin = new McpPrincipal("ops-admin",
                new HashSet<String>(Arrays.asList("infra:connection:view", ProductionExportProperties.PERMISSION)),
                false);

        MockHttpServletRequest officeMcpReq = new MockHttpServletRequest("POST", "/mcp");
        officeMcpReq.setRemoteAddr("127.0.0.1");
        officeMcpReq.addHeader("X-Forwarded-For", "192.168.10.175");
        McpCallContext officeCtx = McpCallContext.of(officeMcpReq);
        McpCallContext prev = McpCallContext.enter(officeCtx);
        try {
            Map<String, Object> downgraded = (Map<String, Object>) invoker.invoke(
                    superAdmin, "infra_connections", "dbx-config",
                    Collections.<String, Object>singletonMap("exportToken", "ticket-valid"));
            assertEquals("non-production", downgraded.get("scope"));
            assertEquals(Integer.valueOf(1), downgraded.get("omittedProduction"));
            assertTrue(String.valueOf(downgraded.get("note")).contains(ProductionExportGuard.REASON_IP_NOT_ALLOWED));
            List<?> conns = (List<?>) downgraded.get("connections");
            assertEquals(1, conns.size());
            String downgradedJson = JSON.writeValueAsString(downgraded);
            assertFalse(downgradedJson.contains("订单库"));
            assertTrue(downgradedJson.contains("测试库"));
        } finally {
            McpCallContext.restore(prev);
        }
        verify(authSvc, never()).consumeMachineTicket(anyString());
    }
}

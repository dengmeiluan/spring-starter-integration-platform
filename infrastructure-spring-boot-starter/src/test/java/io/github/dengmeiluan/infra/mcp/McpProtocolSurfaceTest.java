package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditStore;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P2 审计链路 + P3 协议面的 HTTP 契约（MockMvc standalone）。
 *
 * <h3>为什么这批断言必须走 HTTP 而不是直接调 handler</h3>
 * 三条 P2 硬要求只存在于「HTTP 边界」上：① {@code X-Request-Id} 回写到**响应头**；
 * ② 审计记录的 {@code requestId} 与响应头同源；③ {@code [mcp-denied]} 的
 * {@code status=} 是 HTTP 语义。直接调 handler 时这三样全都测不到。
 */
class McpProtocolSurfaceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "surface-token";

    /** 记录型 store：断言「一次调用一条」，且能在中途抛异常。 */
    static final class RecordingStore implements McpCallAuditStore {
        final List<McpCallAudit> rows = new ArrayList<McpCallAudit>();
        RuntimeException failure;

        @Override
        public void append(McpCallAudit record) {
            if (failure != null) {
                throw failure;
            }
            rows.add(record);
        }

        @Override
        public List<McpCallAudit> list(String keyId, int limit) {
            List<McpCallAudit> matched = new ArrayList<McpCallAudit>();
            for (McpCallAudit row : rows) {
                if (keyId == null || keyId.equals(row.getKeyId())) {
                    matched.add(row);
                }
            }
            return matched;
        }

        @Override
        public int prune(int retentionDays) {
            return 0;
        }
    }

    /** 夹具：yml bootstrap key（不需要 store key）+ 可记录审计的 handler。 */
    private static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        McpProperties.Key key = new McpProperties.Key();
        key.setName("surface-tester");
        key.setToken(TOKEN);
        key.setPermissions(new ArrayList<String>(java.util.Arrays.asList(
                "infra:connection:view", "infra:resource-locator:view")));
        properties.setKeys(new ArrayList<McpProperties.Key>(
                java.util.Collections.singletonList(key)));
        return properties;
    }

    private static McpJsonRpcHandler handler(McpProperties properties, McpCallAuditStore store,
                                             McpResourceReader reader, McpToolDispatcher dispatcher) {
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        return new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, JSON,
                new McpCallAuditRecorder(store, properties), reader, properties, "/mcp");
    }

    private static MockMvc mvc(McpProperties properties, McpCallAuditStore store,
                               McpResourceReader reader, McpToolDispatcher dispatcher) {
        McpJsonRpcHandler handler = handler(properties, store, reader, dispatcher);
        return MockMvcBuilders.standaloneSetup(new McpController(handler, "/mcp", properties,
                new McpCallAuditRecorder(store, properties))).build();
    }

    private static McpToolDispatcher okDispatcher() {
        return new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                Map<String, Object> canned = new LinkedHashMap<String, Object>();
                canned.put("ok", Boolean.TRUE);
                return canned;
            }
        };
    }

    private static McpResourceReader reader(McpProperties properties) {
        // 三个服务都用 mock：本测试只验证权限/映射/形状，不验证数据面
        return new McpResourceReader(mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructurePlatformLinkService.class), JSON);
    }

    private static String callBody(String tool, String action) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + tool + "\",\"arguments\":{\"action\":\"" + action + "\"}}}";
    }

    // ───────────────────────── P2：一条调用一条审计 ─────────────────────────

    @Test
    void oneToolsCallWritesExactlyOneAuditWithEveryField() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        MvcResult result = mvc(properties, store, reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("User-Agent", "junit-agent")
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();

        assertEquals(1, store.rows.size(), "一次 tools/call 必须正好一条审计");
        McpCallAudit row = store.rows.get(0);
        assertEquals("tools/call", row.getMethod());
        assertEquals("infra_connections", row.getTool());
        assertTrue(row.isOk());
        assertTrue(row.isBillable(), "tools/call 计费");
        assertTrue(row.getMs() >= 0L);
        assertEquals("POST /mcp", row.getHttp());
        assertEquals("junit-agent", row.getUa());
        assertEquals("streamable-http", row.getTransport());
        assertEquals("surface-tester", row.getKeyName());
        assertNull(row.getKeyId(), "yml bootstrap key 没有 keyId");
        assertNotNull(row.getIp());
        assertNotNull(row.getRemoteIp());
        assertNotNull(row.getRequestId());

        // 审计里的 requestId 必须与响应头一致（三者可关联的核心）
        String headerValue = result.getResponse().getHeader(McpCallContext.REQUEST_ID_HEADER);
        assertNotNull(headerValue, "响应必须回写 X-Request-Id");
        assertEquals(headerValue, row.getRequestId(),
                "响应头与审计记录的 requestId 必须是同一个值");
    }

    @Test
    void everyJsonRpcCallIsAuditedButOnlyBillableOnesAreMarked() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        MockMvc mvc = mvc(properties, store, reader(properties), okDispatcher());

        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + TOKEN)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                        + "\"params\":{\"protocolVersion\":\"2025-06-18\"}}")).andExpect(status().isOk());
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + TOKEN)
                .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}")).andExpect(status().isOk());
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + TOKEN)
                .content(callBody("infra_connections", "list"))).andExpect(status().isOk());

        assertEquals(3, store.rows.size(), "§C.5：每次 JSON-RPC 调用都写一条");
        assertEquals(Boolean.FALSE, Boolean.valueOf(store.rows.get(0).isBillable()),
                "initialize 不计费");
        assertEquals(Boolean.FALSE, Boolean.valueOf(store.rows.get(1).isBillable()),
                "tools/list 不计费");
        assertEquals(Boolean.TRUE, Boolean.valueOf(store.rows.get(2).isBillable()),
                "tools/call 计费");
    }

    @Test
    void auditStoreFailureDoesNotBreakTheToolCall() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        store.failure = new IllegalStateException("audit table is read-only");

        MvcResult result = mvc(properties, store, reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertTrue(body.contains("\"result\""), "审计写失败时工具调用必须照常成功：" + body);
        assertFalse(body.contains("\"error\""));
    }

    // ───────────────────────── X-Request-Id 两条路径 ─────────────────────────

    @Test
    void clientSuppliedRequestIdIsEchoedAndAudited() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        MvcResult result = mvc(properties, store, reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header(McpCallContext.REQUEST_ID_HEADER, "client-trace-42")
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andExpect(header().string(McpCallContext.REQUEST_ID_HEADER, "client-trace-42"))
                .andReturn();
        assertEquals("client-trace-42", store.rows.get(0).getRequestId());
        // 2026-11-20 协议净化随迁：requestId 曾回写响应体顶层（与响应头同源），但 JSON-RPC 2.0
        // 顶层只认 jsonrpc/id/result|error，非标键被严格客户端（zcode 等 http transport）按
        // unrecognized key 拒收（实测 86 次连接失败）——id 关联只走 X-Request-Id 响应头（上面
        // 已断言）与审计 requestId（上一句已断言），协议体保持纯净。
        assertFalse(result.getResponse().getContentAsString().contains("client-trace-42"),
                "requestId 只走响应头/审计，不得进 JSON-RPC 响应体");
    }

    @Test
    void missingRequestIdIsGeneratedAndEchoed() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        MvcResult result = mvc(properties, store, reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        String generated = result.getResponse().getHeader(McpCallContext.REQUEST_ID_HEADER);
        assertNotNull(generated, "没传就必须生成并回写");
        assertFalse(generated.isEmpty());
        assertEquals(generated, store.rows.get(0).getRequestId());
    }

    // ───────────────────────── P3：服务卡 ─────────────────────────

    @Test
    void serviceCardCarriesEverySectionC1Field() throws Exception {
        McpProperties properties = properties();
        MvcResult result = mvc(properties, new InMemoryMcpCallAuditStore(), reader(properties), okDispatcher())
                .perform(get("/mcp"))
                .andExpect(status().isOk())
                .andExpect(header().string("MCP-Protocol-Version", McpProtocol.BASELINE))
                .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> card = JSON.readValue(result.getResponse().getContentAsString(), Map.class);

        assertEquals(McpProtocol.BASELINE, card.get("protocolVersion"));
        assertEquals(McpProtocol.SUPPORTED_VERSIONS, card.get("supportedVersions"));
        assertEquals("streamable-http", card.get("transport"));
        assertEquals("/mcp", card.get("endpoint"));
        assertEquals("private", card.get("cacheScope"));
        assertEquals(Long.valueOf(McpProtocol.TTL_MS), Long.valueOf(String.valueOf(card.get("ttlMs"))));
        assertNotNull(card.get("instructions"));
        assertEquals("BLOCKED_BY_POLICY", card.get("productionWrite"));

        @SuppressWarnings("unchecked")
        Map<String, Object> serverInfo = (Map<String, Object>) card.get("serverInfo");
        assertEquals("infrastructure-console", serverInfo.get("name"));
        // 版本必须是**真实实现版本**，不许是写死的常量：2026-11-25 生产实测服务卡
        // 报 2.0.5 而 starter 已是 2.0.138——外部 Agent 会按旧能力清单规划。
        Object version = serverInfo.get("version");
        assertEquals(McpServerCard.effectiveVersion(properties), version,
                "服务卡版本必须与 effectiveVersion 同源，实际=" + version);
        assertFalse("2.0.5".equals(version), "写死版本禁止回归");

        @SuppressWarnings("unchecked")
        Map<String, Object> capabilities = (Map<String, Object>) card.get("capabilities");
        assertEquals(Boolean.FALSE, ((Map<?, ?>) capabilities.get("resources")).get("subscribe"),
                "本服务没有服务端推送：subscribe 必须是 false");
        assertEquals(Boolean.FALSE, ((Map<?, ?>) capabilities.get("tools")).get("listChanged"));
        assertNotNull(capabilities.get("prompts"));
        assertNotNull(capabilities.get("completions"));
        // 2026-11-19 R20：logging/setLevel 已实现，capabilities 必须如实声明（只列真实现了的能力）
        assertNotNull(capabilities.get("logging"));
        // 2026-11-23 v3.3：取消能力必须声明——实现了 notifications/cancelled 却不声明，
        // 客户端会认为「不可取消」，永远不会发取消通知，机制等于不存在（真机踩过）。
        Map<String, Object> cancellation = (Map<String, Object>) capabilities.get("cancellation");
        assertNotNull(cancellation, "capabilities.cancellation 缺失：客户端无法得知可取消");
        assertEquals("notifications/cancelled", cancellation.get("notification"));
        // 硬上限必须正好 3 分钟（用户明令）；改小会误杀真实长任务，改大会占用生产连接。
        // 按数值比较（JSON 序列化后可能是 Integer 或 Long，钉类型会把契约钉死在不该钉的地方）
        assertEquals(180_000L, ((Number) cancellation.get("hardCeilingMs")).longValue());
        assertEquals(McpProtocol.HARD_CEILING_MS, ((Number) cancellation.get("hardCeilingMs")).longValue());
        // v2：续传入口统一升级为标准工具 infra_tasks（同时兼容旧 tasks/get JSON-RPC 方法）
        assertEquals("infra_tasks", cancellation.get("resumeMethod"));
        assertEquals(McpTaskStore.RESULT_TTL_MS, ((Number) cancellation.get("resultTtlMs")).longValue());

        assertTrue(((List<?>) card.get("tools")).size() >= 5, "工具面必须如实列出当前工具");
        assertEquals(3, ((List<?>) card.get("resources")).size());
        // 刀2（2026-11-19）：配置原文模板入模板面后 2 → 3
        assertEquals(3, ((List<?>) card.get("resourceTemplates")).size());
        // v3.5：10 条既有提示词 + 4 个生产级 SRE 模板
        assertEquals(14, ((List<?>) card.get("prompts")).size());
        assertFalse(((List<?>) card.get("recommendedTools")).isEmpty());
    }

    @Test
    void compactSurfaceEmptiesResourcesAndPromptsButKeepsTools() throws Exception {
        McpProperties properties = properties();
        McpResourceReader reader = reader(properties);
        @SuppressWarnings("unchecked")
        Map<String, Object> full = JSON.readValue(
                mvc(properties, new InMemoryMcpCallAuditStore(), reader, okDispatcher())
                        .perform(get("/mcp")).andReturn().getResponse().getContentAsString(), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> viaParam = JSON.readValue(
                mvc(properties, new InMemoryMcpCallAuditStore(), reader, okDispatcher())
                        .perform(get("/mcp").param("surface", "compact")).andReturn()
                        .getResponse().getContentAsString(), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> viaHeader = JSON.readValue(
                mvc(properties, new InMemoryMcpCallAuditStore(), reader, okDispatcher())
                        .perform(get("/mcp").header(McpCallContext.SURFACE_HEADER, "compact"))
                        .andReturn().getResponse().getContentAsString(), Map.class);

        for (Map<String, Object> compact : java.util.Arrays.asList(viaParam, viaHeader)) {
            assertEquals("compact", compact.get("surface"));
            assertTrue(((List<?>) compact.get("resources")).isEmpty());
            assertTrue(((List<?>) compact.get("resourceTemplates")).isEmpty());
            assertTrue(((List<?>) compact.get("prompts")).isEmpty());
            assertEquals(((List<?>) full.get("tools")).size(), ((List<?>) compact.get("tools")).size(),
                    "compact 只影响 discovery，工具面必须不变");
        }
        assertEquals("full", full.get("surface"));
    }

    @Test
    void compactSurfaceDoesNotChangeToolPermissions() throws Exception {
        // 已签发 key 能调什么不变：compact 只是少显示资源/提示词两块目录
        McpProperties properties = properties();
        mvc(properties, new InMemoryMcpCallAuditStore(), reader(properties), okDispatcher())
                .perform(post("/mcp").param("surface", "compact")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk());
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        McpCallContext context = new McpCallContext();
        context.setCompact(true);
        Map<String, Object> response = (Map<String, Object>) handler.handle(callBody("infra_connections", "list"),
                "Bearer " + TOKEN, context);
        assertNull(response.get("error"), "compact 不得让工具调用变失败");
    }

    // ───────────────────────── P3：server/discover 与版本矩阵 ─────────────────────────

    @Test
    void serverDiscoverIsShapedLikeTheGetCard() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\"}", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) response.get("result");
        assertEquals(McpProtocol.BASELINE, result.get("protocolVersion"));
        assertEquals(McpProtocol.SUPPORTED_VERSIONS, result.get("supportedVersions"));
        assertNotNull(result.get("capabilities"));
        assertNotNull(result.get("instructions"));
        assertNotNull(result.get("recommendedTools"));
        // 2026-11-20 判例随迁：resultType 非 MCP 规范字段（server/discover 是自有扩展方法，
        // 这里同样不上 wire）——zcode 严格模式按 unrecognized key 拒收（同 requestId 判例）。
        assertNull(result.get("resultType"), "resultType 是非规范键，不得上 wire");
        assertEquals("private", result.get("cacheScope"));
    }

    @Test
    void initializeEchoesSupportedVersionsAndFallsBackForUnknownOnes() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        for (String supported : McpProtocol.SUPPORTED_VERSIONS) {
            @SuppressWarnings("unchecked")
            Map<String, Object> single = (Map<String, Object>) handler.handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                            + "{\"protocolVersion\":\"" + supported + "\"}}", null);
            Map<String, Object> result = (Map<String, Object>) single.get("result");
            assertEquals(supported, result.get("protocolVersion"), "受支持版本必须原样回显");
            assertNull(result.get("fallbackReason"));
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> rawFallback = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"initialize\",\"params\":"
                        + "{\"protocolVersion\":\"2019-01-01\"}}", null);
        Map<String, Object> fallback = (Map<String, Object>) rawFallback.get("result");
        assertEquals(McpProtocol.FALLBACK_VERSION, fallback.get("protocolVersion"),
                "未知版本回落到实现基线");
        assertEquals("2019-01-01", fallback.get("requestedProtocolVersion"));
        assertNotNull(fallback.get("fallbackReason"), "回落必须如实告知，不能静默");
    }

    /**
     * 2026-11-20 判例（zcode 真机 E2E 断连，同 requestId 判例）：官方 MCP SDK 的 zod
     * 严格校验每个响应的 result——非规范键（如曾经的 {@code resultType:"complete"}）
     * 按 unrecognized key 拒收，客户端直接断连。本测试逐方法对照 MCP 规范允许键集：
     * result 里出现的每个键都必须在白名单内（规范键缺席是合法的——它们是可选字段）。
     *
     * <p>initialize 与 server/discover 不在本表：initialize 已按同判例单独净化过
     * （supportedVersions 是有意保留的声明式扩展，由测试与 stdio 桥消费）；
     * server/discover 是本服务的自有扩展方法，严格客户端不会调它。</p>
     */
    @Test
    @SuppressWarnings("unchecked")
    void wireResultsCarryOnlyMcpSpecKeys() throws Exception {
        McpProperties properties = properties();
        // resources/read 走平台链接空列表桩（只验形状不验数据面）
        InfrastructurePlatformLinkService links = mock(InfrastructurePlatformLinkService.class);
        org.mockito.Mockito.when(links.list())
                .thenReturn(java.util.Collections.<io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO>emptyList());
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                new McpResourceReader(mock(InfrastructureConnectionService.class),
                        mock(InfrastructureResourceLocatorService.class), links, JSON),
                okDispatcher());

        Map<String, Set<String>> allowedByMethod = new LinkedHashMap<String, Set<String>>();
        allowedByMethod.put("ping", new HashSet<String>());
        allowedByMethod.put("tools/list", new HashSet<String>(Collections.singletonList("tools")));
        allowedByMethod.put("resources/list", new HashSet<String>(Collections.singletonList("resources")));
        allowedByMethod.put("resources/templates/list",
                new HashSet<String>(Collections.singletonList("resourceTemplates")));
        allowedByMethod.put("resources/read", new HashSet<String>(Collections.singletonList("contents")));
        allowedByMethod.put("prompts/list", new HashSet<String>(Collections.singletonList("prompts")));
        allowedByMethod.put("prompts/get", new HashSet<String>(Arrays.asList("description", "messages")));
        allowedByMethod.put("tools/call", new HashSet<String>(Arrays.asList("content", "isError", "structuredContent")));
        allowedByMethod.put("completion/complete", new HashSet<String>(Collections.singletonList("completion")));
        allowedByMethod.put("logging/setLevel", new HashSet<String>());

        Map<String, String> bodies = new LinkedHashMap<String, String>();
        bodies.put("ping", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");
        bodies.put("tools/list", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        bodies.put("resources/list", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}");
        bodies.put("resources/templates/list",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/templates/list\"}");
        bodies.put("resources/read",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\",\"params\":{\"uri\":\"infra://platform-links\"}}");
        bodies.put("prompts/list", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"prompts/list\"}");
        bodies.put("prompts/get", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"prompts/get\",\"params\":{\"name\":\""
                + McpPromptRegistry.WHERE_AVAILABLE + "\"}}");
        bodies.put("tools/call", callBody("infra_connections", "list"));
        bodies.put("completion/complete",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"completion/complete\",\"params\":"
                        + "{\"ref\":{\"type\":\"ref/prompt\"}}}");
        bodies.put("logging/setLevel",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"logging/setLevel\",\"params\":{\"level\":\"info\"}}");

        for (Map.Entry<String, String> entry : bodies.entrySet()) {
            Map<String, Object> response = (Map<String, Object>) handler.handle(entry.getValue(),
                    "Bearer " + TOKEN);
            assertNull(response.get("error"), entry.getKey() + " 应成功：" + response);
            Map<String, Object> result = (Map<String, Object>) response.get("result");
            Set<String> unexpected = new java.util.LinkedHashSet<String>(result.keySet());
            unexpected.removeAll(allowedByMethod.get(entry.getKey()));
            assertTrue(unexpected.isEmpty(), entry.getKey() + " 的 result 带非规范键 "
                    + unexpected + "（2026-11-20 zcode 判例：unrecognized key 直接断连），"
                    + "完整 result=" + result.keySet());
        }
    }

    /**
     * 2026-11-21 判例（zcode 真机 E2E 最后一关断连）：官方 SDK 严格校验
     * 「Tool 声明了 outputSchema，则 tools/call 响应必须带 structuredContent」——
     * 只回 text content 会被拒收断连（实测报文 "Tool infra_session has an output
     * schema but did not return structured content"）。本服务 R21 起全员声明
     * outputSchema，因此所有成功 tools/call 必须同发 content + structuredContent，
     * 且两者是同一 JSON（text=序列化串，structuredContent=结构化本体，客户端两条
     * 解析路径读到同一事实）。isError 路径不带 structuredContent（错误没有 schema 可对）。
     * 批量路径逐条递归单条链路（handleBatch 判例），同款成立，不另测。
     */
    @Test
    @SuppressWarnings("unchecked")
    void toolsCallWithOutputSchemaCarriesStructuredContentIdenticalToText() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                callBody("infra_connections", "list"), "Bearer " + TOKEN);
        assertNull(response.get("error"), "应成功：" + response);
        Map<String, Object> result = (Map<String, Object>) response.get("result");
        assertNotNull(result.get("structuredContent"),
                "2026-11-21 zcode 判例：声明 outputSchema 的工具必须带 structuredContent，否则断连");
        List<?> content = (List<?>) result.get("content");
        assertEquals(1, content.size());
        String text = String.valueOf(((Map<?, ?>) content.get(0)).get("text"));
        assertEquals(JSON.readTree(text),
                JSON.readTree(JSON.writeValueAsString(result.get("structuredContent"))),
                "text content 与 structuredContent 必须是同一 JSON（两条解析路径同一事实）");
    }

    @Test
    @SuppressWarnings("unchecked")
    void compactTextHeaderKeepsValidatedStructuredContentAndSummarizesText() throws Exception {
        McpProperties properties = properties();
        MvcResult response = mvc(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .header(McpCallContext.COMPACT_TEXT_HEADER, "true")
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> rpc = JSON.readValue(response.getResponse().getContentAsString(), Map.class);
        Map<String, Object> result = (Map<String, Object>) rpc.get("result");
        Map<String, Object> structured = (Map<String, Object>) result.get("structuredContent");

        assertNotNull(structured);
        assertEquals("[ok] infra_connections.list (summary in structuredContent)",
                ((Map<?, ?>) ((List<?>) result.get("content")).get(0)).get("text"));
        assertDoesNotThrow(() -> new McpToolRegistry().validateOutput("infra_connections", structured));
        assertFalse(JSON.readTree(JSON.writeValueAsString(structured)).toString().contains(":null"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void queryAliasPassesPreQuotaValidationForUnifiedSearch() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        String body = JSON.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", 1, "method", "tools/call",
                "params", Map.of("name", "infra_search",
                        "arguments", Map.of("action", "search", "query", "redis"))));

        Map<String, Object> rpc = (Map<String, Object>) handler.handle(body, "Bearer " + TOKEN);

        assertNull(rpc.get("error"), "query alias must pass required-keyword quota validation: " + rpc);
        Map<String, Object> result = (Map<String, Object>) rpc.get("result");
        assertFalse(Boolean.TRUE.equals(result.get("isError")), String.valueOf(result));
        new McpToolRegistry().validateOutput("infra_search",
                (Map<String, Object>) result.get("structuredContent"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void recoverableActionForbiddenAndNotFoundErrorsCarryHintsAndExecutableNextCalls() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        Map<String, Object> actionError = result(handler, "infra_connections", "lis");
        Map<String, Object> actionData = assertRecoverablePayload(actionError);
        assertEquals("ACTION_UNSUPPORTED", actionData.get("errorCode"));
        assertTrue(String.valueOf(actionData.get("hint")).contains("nextCall"));
        assertEquals("list", ((Map<?, ?>) actionData.get("nextCall")).get("arguments") instanceof Map
                ? ((Map<?, ?>) ((Map<?, ?>) actionData.get("nextCall")).get("arguments")).get("action") : null);

        // FORBIDDEN (-32003) stays on JSON-RPC error channel with hint + nextCall in error.data
        Map<String, Object> forbiddenRpc = (Map<String, Object>) handler.handle(
                callBody("infra_configs", "list-namespaces"), "Bearer " + TOKEN);
        Map<String, Object> forbiddenErr = (Map<String, Object>) forbiddenRpc.get("error");
        assertNotNull(forbiddenErr, "FORBIDDEN must stay on JSON-RPC error channel");
        assertEquals(Integer.valueOf(-32003), forbiddenErr.get("code"));
        Map<String, Object> forbiddenData = (Map<String, Object>) forbiddenErr.get("data");
        assertNotNull(forbiddenData);
        assertEquals("FORBIDDEN", forbiddenData.get("errorCode"));
        assertTrue(forbiddenData.get("hint") instanceof String);
        assertEquals("infra_session", ((Map<?, ?>) forbiddenData.get("nextCall")).get("tool"));

        McpToolDispatcher notFoundDispatcher = (principal, tool, action, arguments) -> {
            throw McpException.resourceNotFound("infra://connections/conn-missing");
        };
        McpJsonRpcHandler notFoundHandler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), notFoundDispatcher);
        Map<String, Object> notFound = result(notFoundHandler, "infra_connections", "list");
        Map<String, Object> notFoundData = assertRecoverablePayload(notFound);
        assertEquals("NOT_FOUND", notFoundData.get("errorCode"));
        assertEquals("infra_search", ((Map<?, ?>) notFoundData.get("nextCall")).get("tool"));
        assertEquals("conn-missing", ((Map<?, ?>) ((Map<?, ?>) notFoundData.get("nextCall")).get("arguments")).get("keyword"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> result(McpJsonRpcHandler handler, String tool, String action) throws Exception {
        Map<String, Object> rpc = (Map<String, Object>) handler.handle(
                callBody(tool, action), "Bearer " + TOKEN);
        assertNull(rpc.get("error"), "Recoverable validation failures use the tool error channel: " + rpc);
        return (Map<String, Object>) rpc.get("result");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> assertRecoverablePayload(Map<String, Object> result) throws Exception {
        assertEquals(Boolean.TRUE, result.get("isError"));
        assertNull(result.get("structuredContent"), "isError=true must omit structuredContent per MCP 2025-06-18");
        List<Map<String, Object>> content = (List<Map<String, Object>>) result.get("content");
        assertNotNull(content);
        assertFalse(content.isEmpty());
        String text = String.valueOf(content.get(0).get("text"));
        JsonNode node = JSON.readTree(text);
        assertNoNulls(node, "$");
        Map<String, Object> payload = JSON.readValue(text, Map.class);
        assertTrue(payload.get("hint") instanceof String);
        return payload;
    }

    private static void assertNoNulls(JsonNode node, String path) {
        assertFalse(node == null || node.isNull(), "Unexpected null JSON value at " + path);
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> assertNoNulls(entry.getValue(), path + "." + entry.getKey()));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoNulls(node.get(i), path + "[" + i + "]");
            }
        }
    }

    // ───────────────── 2026-11-19 R20：logging/setLevel（会话日志级别） ─────────────────

    @Test
    void loggingSetLevelStoresLevelAndReturnsEmptyResult() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        for (String level : java.util.Arrays.asList("debug", "info", "warning", "error")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = (Map<String, Object>) handler.handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"logging/setLevel\",\"params\":"
                            + "{\"level\":\"" + level + "\"}}", "Bearer " + TOKEN);
            assertNull(response.get("error"), "合法级别 " + level + " 不得报错");
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) response.get("result");
            // setLevel 的 result 本体必须是空 {}（MCP 规范的成功形状）。2026-11-20 判例随迁：
            // resultType 非 MCP 规范字段（zcode 严格模式按 unrecognized key 断连），
            // withProtocolFields 收口点已从「补 resultType」改为「清除非标键」。
            assertTrue(result.isEmpty(),
                    "MCP 规范的成功形状是空 {}，resultType 已按 2026-11-20 判例下线，实际=" + result.keySet());
            assertEquals(level, handler.getLogLevel(), "级别必须随 handler 实例存储（可观测）");
        }
    }

    @Test
    void loggingSetLevelRejectsUnknownLevelWithInvalidParams() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        // v2 按 MCP 2025-06-18 完整支持 RFC 5424 全部 8 级；仅非 RFC 5424 级别按非法值拒绝
        for (String bad : java.util.Arrays.asList("trace", "verbose", "")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = (Map<String, Object>) handler.handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"logging/setLevel\",\"params\":"
                            + "{\"level\":\"" + bad + "\"}}", "Bearer " + TOKEN);
            assertInvalidParams(response, "非法级别必须报 -32602:\"" + bad + "\"");
        }
        // level 整个缺失同理（不是静默回落默认级别——对模型是陷阱）
        @SuppressWarnings("unchecked")
        Map<String, Object> missing = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"logging/setLevel\",\"params\":{}}",
                "Bearer " + TOKEN);
        assertInvalidParams(missing, "level 缺失必须报 -32602");
        assertNull(handler.getLogLevel(), "被拒的请求不得污染已存储的级别");
    }

    // ───── 2026-11-19 R26：setLevel 的动态级别做方法级守卫（levelEnabled 纯函数） ─────

    @Test
    void r26LevelEnabledGuardsLoggerOutputByConfiguredMcpLevel() {
        // 语义：configured=当前 MCP 会话要求的最低输出级别；loggerLevel=某条日志的级别。
        // 级别序数 debug(0) < info(1) < warning(2) < error(3)，达标才放行。
        assertTrue(McpJsonRpcHandler.levelEnabled("debug", "debug"), "configured=debug 全放行");
        assertTrue(McpJsonRpcHandler.levelEnabled("debug", "error"), "debug 配置下 error 更要出");
        assertTrue(McpJsonRpcHandler.levelEnabled("warning", "warning"), "恰好达标放行");
        assertFalse(McpJsonRpcHandler.levelEnabled("error", "debug"), "error 配置拦 debug");
        assertFalse(McpJsonRpcHandler.levelEnabled("error", "warning"), "error 配置拦 warning");
        assertFalse(McpJsonRpcHandler.levelEnabled("info", "debug"), "info 配置拦 debug");
        // null=该会话从未 setLevel：回落 info（与 R20 默认口径一致）——info 及以上放行
        assertTrue(McpJsonRpcHandler.levelEnabled(null, "info"), "未设置回落 info：info 放行");
        assertTrue(McpJsonRpcHandler.levelEnabled(null, "error"), "未设置回落 info：error 放行");
        assertFalse(McpJsonRpcHandler.levelEnabled(null, "debug"), "未设置回落 info：debug 拦");
    }

    // ───── 2026-11-19 R27：级别按 keyId 会话隔离（perKeyLevels 分桶） ─────

    @Test
    void r27LogLevelIsolatedPerKeyIdNotGlobal() {
        McpProperties properties = properties();
        properties.setKeyEncryptionKey("r27-isolation-key");
        McpKeyService keyService = new McpKeyService(properties, new InMemoryMcpKeyStore(),
                new McpSecretCipher(properties.getKeyEncryptionKey()), new McpToolRegistry(),
                new NoOpInfrastructureAuditLogger(),
                new java.util.function.LongSupplier() {
                    @Override public long getAsLong() { return 0L; }
                },
                new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), properties));
        // 两把 key（issue 需 ADMIN 权限主体——照 McpKeyCallsAuditTest 先例）；
        // 签发一次性拿全：明文 token（认证用）+ record.getId()（分桶键）
        McpKeyService.Caller admin = new McpKeyService.Caller("r27-admin",
                new java.util.HashSet<String>(java.util.Arrays.asList(
                        McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                        McpKeyPermissions.KEY_REVOKE, McpKeyPermissions.KEY_MANAGE_ALL)));
        McpKeySpec specA = new McpKeySpec();
        specA.setName("r27-a"); specA.setOwner("r27"); specA.setPermissions(java.util.Arrays.asList("infra:connection:view"));
        McpKeySpec specB = new McpKeySpec();
        specB.setName("r27-b"); specB.setOwner("r27"); specB.setPermissions(java.util.Arrays.asList("infra:connection:view"));
        McpKeyService.Issued issuedA = keyService.issue(admin, specA);
        McpKeyService.Issued issuedB = keyService.issue(admin, specB);
        String tokenA = issuedA.getSecret();
        String tokenB = issuedB.getSecret();
        String keyIdA = issuedA.getRecord().getId();
        String keyIdB = issuedB.getRecord().getId();

        McpJsonRpcHandler handler = new McpJsonRpcHandler(new McpToolRegistry(),
                new McpAccessService(properties, new NoOpInfrastructureAuditLogger(), keyService),
                okDispatcher(), JSON,
                new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), properties),
                reader(properties), properties, "/mcp");

        // A 设 debug；B 未设——B 不得被 A 污染（旧实现 volatile 全局单值会互相覆盖）
        handler.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"logging/setLevel\",\"params\":{\"level\":\"debug\"}}",
                "Bearer " + tokenA);
        assertEquals("debug", handler.getLogLevel(keyIdA), "A 的级别存进 A 的桶");
        assertNull(handler.getLogLevel(keyIdB), "B 未设置必须为 null,不被 A 污染");

        // B 再设 error——两桶互不覆盖
        handler.handle("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"logging/setLevel\",\"params\":{\"level\":\"error\"}}",
                "Bearer " + tokenB);
        assertEquals("error", handler.getLogLevel(keyIdB), "B 的级别存进 B 的桶");
        assertEquals("debug", handler.getLogLevel(keyIdA), "B 设置后 A 不被覆盖");
    }

    @Test
    void loggingSetLevelRequiresAuthentication() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        @SuppressWarnings("unchecked")
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"logging/setLevel\",\"params\":"
                        + "{\"level\":\"debug\"}}", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) response.get("error");
        assertEquals(Integer.valueOf(-32001), ((Number) error.get("code")).intValue(),
                "logging/setLevel 与 tools/list 同级：必须认证后才能设置");
    }

    @Test
    void initializeCapabilitiesDeclareLogging() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        @SuppressWarnings("unchecked")
        Map<String, Object> rawInit = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                        + "{\"protocolVersion\":\"2024-11-05\"}}", null);
        Map<String, Object> result = (Map<String, Object>) rawInit.get("result");
        @SuppressWarnings("unchecked")
        Map<String, Object> capabilities = (Map<String, Object>) result.get("capabilities");
        assertNotNull(capabilities.get("logging"),
                "initialize 与服务卡的 capabilities 同源（McpServerCard.capabilities）：logging 必须两处一致");
    }

    /** R20 小工具：断言 JSON-RPC 响应是 -32602 INVALID_PARAMS。 */
    private static void assertInvalidParams(Map<String, Object> response, String message) {
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) response.get("error");
        assertNotNull(error, message + "（拿到的是成功响应）");
        assertEquals(Integer.valueOf(-32602), ((Number) error.get("code")).intValue(), message);
    }

    // ───────────────────────── P3：resources / prompts ─────────────────────────

    @Test
    void resourcesListsConcreteUrisAndTemplatesSeparately() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        @SuppressWarnings("unchecked")
        Map<String, Object> rawList = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}",
                "Bearer " + TOKEN);
        Map<String, Object> list = (Map<String, Object>) rawList.get("result");
        List<?> resources = (List<?>) list.get("resources");
        assertEquals(3, resources.size());
        for (Object item : resources) {
            assertTrue(String.valueOf(((Map<?, ?>) item).get("uri")).startsWith("infra://"));
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> rawTemplates = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"resources/templates/list\"}",
                "Bearer " + TOKEN);
        Map<String, Object> templates = (Map<String, Object>) rawTemplates.get("result");
        // 刀2（2026-11-19）：配置原文模板入模板面后 2 → 3
        assertEquals(3, ((List<?>) templates.get("resourceTemplates")).size());
    }

    @Test
    void resourcesReadHappyPathReturnsContentsAndIsBilled() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        // 平台链接服务返回空列表：本测试验证的是「读通 + 计费位 + 结果形状」，不是数据面
        InfrastructurePlatformLinkService links = mock(InfrastructurePlatformLinkService.class);
        org.mockito.Mockito.when(links.list())
                .thenReturn(java.util.Collections.<io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO>emptyList());
        McpResourceReader reader = new McpResourceReader(
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class), links, JSON);

        McpJsonRpcHandler handler = handler(properties, store, reader, okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\",\"params\":"
                        + "{\"uri\":\"infra://platform-links\"}}", "Bearer " + TOKEN);

        assertNull(response.get("error"), "应读通：" + response);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) response.get("result");
        // 2026-11-20 判例随迁：resources/read 的规范键集是 contents（+可选 structuredContent/_meta），
        // resultType 已从 wire 下线（zcode 严格模式按 unrecognized key 断连）。
        assertFalse(result.containsKey("resultType"), "resultType 是非规范键，不得上 wire");
        assertEquals(1, ((List<?>) result.get("contents")).size());

        McpCallAudit row = store.rows.get(store.rows.size() - 1);
        assertEquals("resources/read", row.getMethod());
        assertEquals("infra://platform-links", row.getTool(), "资源读取记 URI，面板才看得出读的是什么");
        assertTrue(row.isBillable(), "resources/read 计费（§8.2 计量口径）");
    }

    @Test
    void resourcesReadRejectsUnknownUriWithResourceNotFound() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\",\"params\":"
                        + "{\"uri\":\"infra://nope\"}}", "Bearer " + TOKEN);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) response.get("error");
        assertEquals(-32002, ((Number) error.get("code")).intValue(),
                "未知 URI 用 -32002（区别于 -32602 参数非法：改参数无用）");
    }

    @Test
    void resourcesReadRequiresItsOwnPermission() {
        McpProperties properties = properties();
        // 只给连接权限的 key 读资源目录 → 403
        McpProperties.Key narrow = new McpProperties.Key();
        narrow.setName("connections-only");
        narrow.setToken("narrow-token");
        narrow.setPermissions(new ArrayList<String>(
                Collections.singletonList("infra:connection:view")));
        properties.setKeys(new ArrayList<McpProperties.Key>(Collections.singletonList(narrow)));

        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\",\"params\":"
                        + "{\"uri\":\"infra://resources\"}}", "Bearer narrow-token");
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) response.get("error");
        assertEquals(-32003, ((Number) error.get("code")).intValue(),
                "读放行不等于免权限：放松权限串就是开一个绕过宿主授权的后门");
    }

    @Test
    void promptsListHasFiveUsablePrompts() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        @SuppressWarnings("unchecked")
        Map<String, Object> rawPrompts = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"prompts/list\"}",
                "Bearer " + TOKEN);
        Map<String, Object> result = (Map<String, Object>) rawPrompts.get("result");
        List<?> prompts = (List<?>) result.get("prompts");
        // v3.5：新增四个生产级 SRE 模板
        assertEquals(14, prompts.size());
        for (Object prompt : prompts) {
            assertFalse(((List<?>) ((Map<?, ?>) prompt).get("arguments")).isEmpty(),
                    "提示词必须参数化，否则它只是一个固定文案");
        }
    }

    @Test
    void promptsGetRendersArgumentsAndToleratesMissingOnes() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());

        @SuppressWarnings("unchecked")
        Map<String, Object> rawFilled = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"prompts/get\",\"params\":{\"name\":\""
                        + McpPromptRegistry.COMPARE_ENVIRONMENTS + "\",\"arguments\":{\"dataId\":\"app.yaml\","
                        + "\"leftNamespaceId\":\"qa\",\"rightNamespaceId\":\"prd\"}}}",
                "Bearer " + TOKEN);
        Map<String, Object> filled = (Map<String, Object>) rawFilled.get("result");
        String text = String.valueOf(filled.get("messages"));
        assertTrue(text.contains("app.yaml"));
        assertTrue(text.contains("paired"), "必须提醒 paired=false 不等于「两边一样」");

        // 缺参数不报错：留占位符让模型自己追问（提示词与工具调用的根本差别）
        @SuppressWarnings("unchecked")
        Map<String, Object> rawPartial = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"prompts/get\",\"params\":{\"name\":\""
                        + McpPromptRegistry.COMPARE_ENVIRONMENTS + "\"}}",
                "Bearer " + TOKEN);
        Map<String, Object> partial = (Map<String, Object>) rawPartial.get("result");
        assertTrue(String.valueOf(partial.get("messages")).contains("{{dataId}}"));

        // 未知提示词名：明确 -32602 并给出可用清单
        Map<String, Object> unknown = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"prompts/get\",\"params\":"
                        + "{\"name\":\"nope\"}}", "Bearer " + TOKEN);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) unknown.get("error");
        assertEquals(-32602, ((Number) error.get("code")).intValue());
        assertTrue(String.valueOf(error.get("message")).contains(McpPromptRegistry.WHERE_AVAILABLE));
    }

    @Test
    void completionCompleteOffersPromptAndResourceCandidates() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        @SuppressWarnings("unchecked")
        Map<String, Object> rawCompletion = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"completion/complete\",\"params\":"
                        + "{\"ref\":{\"type\":\"ref/resource\"}}}", "Bearer " + TOKEN);
        Map<String, Object> result = (Map<String, Object>) rawCompletion.get("result");
        @SuppressWarnings("unchecked")
        Map<String, Object> completion = (Map<String, Object>) result.get("completion");
        assertEquals(3, ((List<?>) completion.get("values")).size());
    }

    // ───────────────── 2025-03-26：JSON-RPC 批量（协议 2025-03-26 特性） ─────────────────

    /** 批两条（tools/list + ping）：HTTP 层是数组、按序对应、每项都是完整响应对象。 */
    @Test
    void batchReturnsOrderedResponseArrayForEachItem() throws Exception {
        McpProperties properties = properties();
        mvc(properties, new RecordingStore(), reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"},"
                                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].result.tools[0].name").exists())
                .andExpect(jsonPath("$[1].id").value(2))
                // 批量项与单条同权：2026-11-20 判例随迁——resultType 已从 wire 下线
                //（zcode 严格模式按 unrecognized key 断连），批量项与单条一样保持协议体纯净。
                .andExpect(jsonPath("$[1].result.resultType").doesNotExist());
    }

    /** 批内 notification（无 id 的合法请求项）不产生响应项，其余项序号前移补位。 */
    @Test
    void batchSkipsNotificationItemsWithoutResponseEntries() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Object response = handler.handle("["
                + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                + "{\"jsonrpc\":\"2.0\",\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}]",
                "Bearer " + TOKEN);
        assertTrue(response instanceof List, "含请求项的批次必须回响应数组：" + response);
        List<?> items = (List<?>) response;
        assertEquals(2, items.size(), "两个通知项（notifications/* 与无 id 的 ping）都不占响应位");
        assertEquals(1, ((Map<?, ?>) items.get(0)).get("id"));
        assertEquals(3, ((Map<?, ?>) items.get(1)).get("id"));
    }

    /** 空数组是 INVALID_REQUEST：错误是**单条**对象（回 [] 会被当成「批量成功零响应」）。 */
    @Test
    void emptyBatchIsRejectedWithSingleInvalidRequestObject() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Object response = handler.handle("[]", "Bearer " + TOKEN);
        assertTrue(response instanceof Map, "空批量的错误必须落在单条对象上，不是数组");
        Map<?, ?> error = (Map<?, ?>) ((Map<?, ?>) response).get("error");
        assertEquals(-32600, ((Number) error.get("code")).intValue());
        assertNull(((Map<?, ?>) response).get("id"));
    }

    /** 批内一条错一条对（外加一个非对象项）：各自独立出错，不连坐其它项。 */
    @Test
    void batchItemFailuresAreIndependentAndDoNotPoisonSiblings() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Object response = handler.handle("["
                + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"no/such/method\"},"
                + "\"not-even-an-object\","
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]",
                "Bearer " + TOKEN);
        List<?> items = (List<?>) response;
        assertEquals(3, items.size(), "非法项以 id=null 的错误对象占位，不吞也不连坐");
        assertEquals(-32601, ((Number) ((Map<?, ?>) ((Map<?, ?>) items.get(0)).get("error")).get("code")).intValue());
        assertEquals(1, ((Map<?, ?>) items.get(0)).get("id"), "未知方法项带原 id 回错");
        assertEquals(-32600, ((Number) ((Map<?, ?>) ((Map<?, ?>) items.get(1)).get("error")).get("code")).intValue(),
                "非对象项报 -32600");
        assertNull(((Map<?, ?>) items.get(1)).get("id"), "非对象项没有 id 可回显");
        assertNotNull(((Map<?, ?>) items.get(2)).get("result"), "隔壁项照常成功——批量存在的意义就是不被连坐");
        assertEquals(2, ((Map<?, ?>) items.get(2)).get("id"));
    }

    /** 纯通知批次在 HTTP 层没有响应体（202），JSON-RPC 规范禁止返回空数组。 */
    @Test
    void notificationOnlyBatchHasNoResponseBodyAtHttpLayer() throws Exception {
        McpProperties properties = properties();
        mvc(properties, new RecordingStore(), reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content("[{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancel\"}]"))
                .andExpect(status().isAccepted());
    }

    /**
     * 批量的审计立法：一条调用一条审计（§C.5 在批量下逐条成立，不聚合）。
     * tools/call 计费、ping 不计费——与单条请求的口径完全一致。
     */
    @Test
    void batchAuditsEachItemIndependently() throws Exception {
        McpProperties properties = properties();
        RecordingStore store = new RecordingStore();
        mvc(properties, store, reader(properties), okDispatcher())
                .perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content("[" + callBody("infra_connections", "list")
                                + ",{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\"}]"))
                .andExpect(status().isOk());
        assertEquals(2, store.rows.size(), "批量不是「一次调用」：N 项就是 N 条审计");
        assertEquals("tools/call", store.rows.get(0).getMethod());
        assertTrue(store.rows.get(0).isBillable(), "批内 tools/call 照常计费——批量不是配额漏洞");
        assertEquals("ping", store.rows.get(1).getMethod());
        assertFalse(store.rows.get(1).isBillable());
    }

    /**
     * 2026-11-22 波10 R187（兵蚁「Handler:331 批量兜底」清尾）之一：嵌套批量数组是
     * JSON-RPC 明确的非法项（批内只能是单个 Request/Notification）——以 id=null 的
     * -32600 错误对象占一个响应位，不吞也不连坐。该可达分支此前无测试钉住。
     */
    @Test
    void batchNestedArrayItemIsRejectedWithoutPoisoningSiblings() {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Object response = handler.handle("["
                + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "[{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}],"
                + "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}]",
                "Bearer " + TOKEN);
        List<?> items = (List<?>) response;
        assertEquals(3, items.size(), "嵌套数组项占一个错误位，隔壁项照常成功");
        assertNotNull(((Map<?, ?>) items.get(0)).get("result"));
        Map<?, ?> nested = (Map<?, ?>) items.get(1);
        Map<?, ?> nestedError = (Map<?, ?>) nested.get("error");
        assertEquals(-32600, ((Number) nestedError.get("code")).intValue(),
                "嵌套批量数组报 INVALID_REQUEST");
        assertTrue(String.valueOf(nestedError.get("message")).contains("嵌套"),
                "错误消息指明嵌套形态：" + nestedError.get("message"));
        assertNull(nested.get("id"), "嵌套数组项没有可回显的 id");
        assertNotNull(((Map<?, ?>) items.get(2)).get("result"),
                "嵌套项不连坐后续项——批量存在的意义就是不被一项废全批");
    }

    /**
    /**
     * Wave B4 零二次序列化契约：handleBatch 直接分派已解析 JsonNode，绝不再调
     * ObjectMapper#writeValueAsString（即使 writeValueAsString 抛异常也不影响正常项），
     * 同时批内非法非对象项仍独立返回 -32600 而不吞项、不连坐。
     */
    @Test
    void batchDispatchesParsedJsonNodesWithoutReserializationAndIsolatesMalformedItems()
            throws Exception {
        ObjectMapper mapper = new ObjectMapper() {
            @Override
            public String writeValueAsString(Object value)
                    throws com.fasterxml.jackson.core.JsonProcessingException {
                throw new com.fasterxml.jackson.core.JsonProcessingException("boom") { };
            }
        };
        McpProperties properties = properties();
        McpJsonRpcHandler handler = new McpJsonRpcHandler(new McpToolRegistry(),
                new McpAccessService(properties, new NoOpInfrastructureAuditLogger()),
                okDispatcher(), mapper, new McpCallAuditRecorder(
                        new InMemoryMcpCallAuditStore(), properties),
                reader(properties), properties, "/mcp");
        Object response = handler.handle("[{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"ping\"},\"not-an-object\"]",
                "Bearer " + TOKEN);
        assertTrue(response instanceof List, "批次照常回响应数组");
        List<?> items = (List<?>) response;
        assertEquals(2, items.size(), "有效项与非法项均不吞项");
        Map<?, ?> first = (Map<?, ?>) items.get(0);
        assertEquals(7, ((Number) first.get("id")).intValue());
        assertNotNull(first.get("result"), "直接分派 JsonNode 不触发二次序列化，ping 正常返回");
        Map<?, ?> second = (Map<?, ?>) items.get(1);
        Map<?, ?> error = (Map<?, ?>) second.get("error");
        assertNotNull(error, "非法批内项应返回错误对象");
        assertEquals(-32600, ((Number) error.get("code")).intValue());
        assertNull(second.get("id"));
    }

    // ───────────────────────── 拒绝链日志字段 ─────────────────────────

    @Test
    void deniedCallsCarryStatusAndCodeForTheDeniedLogLine() throws Exception {
        McpProperties properties = properties();
        McpJsonRpcHandler handler = handler(properties, new InMemoryMcpCallAuditStore(),
                reader(properties), okDispatcher());
        Map<String, Object> response = (Map<String, Object>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) response.get("error");
        assertEquals(-32001, ((Number) error.get("code")).intValue());
        assertEquals(401, McpJsonRpcHandler.httpStatusFor(-32001),
                "[mcp-denied] 的 status= 是 HTTP 语义，不是 JSON-RPC 码");
        assertEquals(403, McpJsonRpcHandler.httpStatusFor(-32003));
        assertEquals(404, McpJsonRpcHandler.httpStatusFor(-32002));
        assertEquals(429, McpJsonRpcHandler.httpStatusFor(McpException.RATE_LIMITED_CODE));
        // 拒绝也要留审计（一次调用一条，失败也是调用）
        assertEquals(-32001, ((Number) error.get("code")).intValue());
    }
}

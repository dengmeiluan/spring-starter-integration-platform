package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpResourceRegistry;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 认证主链：**store 优先、yml bootstrap 兜底**（docs/MCP.md §8.4 P1 验收口径）。
 *
 * <p>这组断言要守住的是「升级不破门」：宿主把 key 迁到面板之后，yml 里那把老的
 * bootstrap key 必须还能进门（否则升级即锁死），而面板撤销/轮换必须**真的**生效
 * （否则「撤销」只是个显示状态）。
 */
class McpKeyAuthenticationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BOOTSTRAP_TOKEN = "bootstrap-token-from-yml";
    private static final long T0 = 1_700_000_000_000L;

    private final KeyFixtures.TestClock clock = new KeyFixtures.TestClock(T0);
    private final McpProperties properties = KeyFixtures.properties();
    private final McpKeyStore store = new InMemoryMcpKeyStore();
    private final McpKeyService keyService = KeyFixtures.service(store, properties, clock);
    private final McpToolRegistry registry = KeyFixtures.registry();

    private McpAccessService accessService() {
        return new McpAccessService(properties, new NoOpInfrastructureAuditLogger(), keyService);
    }

    private McpJsonRpcHandler handler() {
        McpToolDispatcher dispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                Map<String, Object> canned = new LinkedHashMap<String, Object>();
                canned.put("ok", Boolean.TRUE);
                canned.put("tool", tool);
                return canned;
            }
        };
        return new McpJsonRpcHandler(registry, accessService(), dispatcher, JSON);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new McpController(handler(), "/mcp")).build();
    }

    private void configureBootstrapKey() {
        McpProperties.Key key = new McpProperties.Key();
        key.setName("bootstrap");
        key.setToken(BOOTSTRAP_TOKEN);
        key.setPermissions(Arrays.asList("infra:connection:view"));
        properties.setKeys(Arrays.asList(key));
    }

    private static String callBody(String tool, String action) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\""
                + tool + "\",\"arguments\":{\"action\":\"" + action + "\"}}}";
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    // ───────────── bootstrap key ─────────────

    @Test
    void ymlBootstrapKeyStillWorksWhenStoreIsEmpty() throws Exception {
        configureBootstrapKey();
        McpPrincipal principal = accessService().authenticate("Bearer " + BOOTSTRAP_TOKEN);
        assertEquals(McpPrincipal.SOURCE_CONFIG, principal.getSource(),
                "yml key 必须标 source=config（配额语义不同，混成一个数字会误导运维）");
        assertNull(principal.getKeyId());

        MvcResult result = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + BOOTSTRAP_TOKEN)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(body(result).get("error"), "bootstrap key 必须能调工具（升级不破门）");
    }

    @Test
    void ymlBootstrapKeyIsNotMeteredOrIssuable() throws Exception {
        configureBootstrapKey();
        // 打十次都不产生记录，也不受默认 60/min 配额影响（yml key 无配额）
        for (int index = 0; index < 10; index++) {
            mvc().perform(post("/mcp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", "Bearer " + BOOTSTRAP_TOKEN)
                            .content(callBody("infra_connections", "list")))
                    .andExpect(status().isOk());
        }
        assertEquals(0, store.list().size(), "yml key 不得被写进 store");
    }

    // ───────────── store key ─────────────

    @Test
    void storeKeyAuthenticatesWithSourceMarker() {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(keyService, KeyFixtures.operator());
        McpPrincipal principal = accessService().authenticate("Bearer " + issued.getSecret());

        assertEquals(McpPrincipal.SOURCE_KEY_STORE, principal.getSource());
        assertEquals(issued.getRecord().getId(), principal.getKeyId());
        assertTrue(principal.getPermissions().contains("infra:connection:view"));
        assertEquals(Boolean.FALSE, Boolean.valueOf(principal.isAllowWrite()),
                "只读权限串 → allowWrite=false（写门禁对 store key 与 yml key 同构）");
    }

    @Test
    void rotateInvalidatesOldPlaintextThroughTheJsonRpcSurface() throws Exception {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(keyService, KeyFixtures.operator());
        McpKeyService.Issued rotated = keyService.rotate(
                KeyFixtures.operator(), issued.getRecord().getId());

        MvcResult oldKey = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + issued.getSecret())
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-32001, body(oldKey).path("error").path("code").asInt(),
                "轮换后旧明文必须 401（JSON-RPC -32001）");

        MvcResult newKey = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + rotated.getSecret())
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(body(newKey).get("error"), "新明文必须可用");
    }

    @Test
    void revokedKeyIsRejectedAsUnauthorized() throws Exception {
        McpKeyService.Issued issued = KeyFixtures.issueReadOnly(keyService, KeyFixtures.operator());
        keyService.revoke(KeyFixtures.operator(), issued.getRecord().getId());

        MvcResult result = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + issued.getSecret())
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-32001, body(result).path("error").path("code").asInt());
        assertNull(keyService.authenticate(issued.getSecret()));
    }

    // ───────────── 计量与配额 ─────────────

    @Test
    void toolsListIsNotMeteredButToolsCallIs() throws Exception {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("one-per-minute");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setRequestsPerMinute(Integer.valueOf(1));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.operator(), spec);
        String bearer = "Bearer " + issued.getSecret();

        // 列表 / 发现不计费：刷十次也不该消耗额度
        for (int index = 0; index < 10; index++) {
            mvc().perform(post("/mcp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", bearer)
                            .content("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/list\"}"))
                    .andExpect(status().isOk());
        }
        assertEquals(0L, keyService.findById(issued.getRecord().getId()).getRequestCount(),
                "tools/list 不计费（§C.4 计量口径）");

        mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk());
        assertEquals(1L, keyService.findById(issued.getRecord().getId()).getRequestCount(),
                "tools/call 计费");
    }

    @Test
    void quotaOverflowBecomes429WithRetryAfterOnTheMcpEndpoint() throws Exception {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("one-per-minute");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setRequestsPerMinute(Integer.valueOf(1));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.operator(), spec);
        String bearer = "Bearer " + issued.getSecret();

        mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk());

        MvcResult limited = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andReturn();
        JsonNode error = body(limited).path("error");
        assertEquals(-32029, error.path("code").asInt(),
                "限流用独立码 -32029：与 -32003（永久无权限）区分开，客户端才知道该重试");
        assertEquals("MCP_RATE_LIMITED", error.path("data").path("quotaCode").asText());
        assertTrue(error.path("data").path("retryAfter").asInt() >= 1);
    }

    @Test
    void allowedToolsWhitelistNarrowsBothListAndCall() throws Exception {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("session-only");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setAllowedTools(Arrays.asList("infra_session"));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.operator(), spec);
        String bearer = "Bearer " + issued.getSecret();

        MvcResult listed = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode tools = body(listed).path("result").path("tools");
        assertEquals(1, tools.size(), "工具面必须按白名单收窄：列表层不展示调不动的工具");
        assertEquals("infra_session", tools.get(0).path("name").asText());

        MvcResult denied = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-32003, body(denied).path("error").path("code").asInt(),
                "执行层再校验一次（fail-closed 双保险）");
        assertTrue(body(denied).path("error").path("message").asText().contains("allowedTools"),
                "报文要说明白名单这件事");
    }

    // ───────────── 2026-11-22 波14 W-J1b：资源协议面同受 allowedTools 收窄 ─────────────

    /**
     * resources/list 与 resources/templates/list 按 allowedTools 收窄：资源与工具是
     * 同一份数据的两个协议面（resources/read 的工具门判例），列表层回全量会让客户端
     * 看到读不动的资源然后逐个撞 -32003。两把 key 钉两个方向：
     * <ul>
     *   <li>只给 infra_session：没有任何资源 URI 映射到它 → 两个列表都为空数组
     *       （协议合法形态，不是错误）；</li>
     *   <li>只给 infra_connections：列表只剩 infra://connections、模板只剩单连接模板
     *       （resources/platform-links/configs 模板全部不可见）。</li>
     * </ul>
     */
    @Test
    void allowedToolsWhitelistAlsoNarrowsResourcesListAndTemplatesList() throws Exception {
        McpKeySpec sessionOnly = new McpKeySpec();
        sessionOnly.setName("session-only-res");
        sessionOnly.setPermissions(Arrays.asList("infra:connection:view"));
        sessionOnly.setAllowedTools(Arrays.asList("infra_session"));
        String emptyBearer = "Bearer "
                + keyService.issue(KeyFixtures.operator(), sessionOnly).getSecret();

        MvcResult emptyResources = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", emptyBearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(0, body(emptyResources).path("result").path("resources").size(),
                "零条目返回空列表（协议合法），不是回全量");

        MvcResult emptyTemplates = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", emptyBearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/templates/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(0, body(emptyTemplates).path("result").path("resourceTemplates").size(),
                "零条目模板同理：空数组而非错误");

        McpKeySpec connOnly = new McpKeySpec();
        connOnly.setName("conn-only-res");
        connOnly.setPermissions(Arrays.asList("infra:connection:view"));
        connOnly.setAllowedTools(Arrays.asList("infra_connections"));
        String connBearer = "Bearer "
                + keyService.issue(KeyFixtures.operator(), connOnly).getSecret();

        MvcResult resources = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", connBearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rows = body(resources).path("result").path("resources");
        assertEquals(1, rows.size(), "只留映射到 infra_connections 的资源（infra://connections）");
        assertEquals("infra://connections", rows.get(0).path("uri").asText());

        MvcResult templates = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", connBearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/templates/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode templateRows = body(templates).path("result").path("resourceTemplates");
        assertEquals(1, templateRows.size(),
                "只留单连接模板（resources/resourceKey 与 configs 模板对应的工具都不在白名单）");
        assertEquals(McpResourceRegistry.CONNECTION_TEMPLATE,
                templateRows.get(0).path("uriTemplate").asText());
    }

    // ───────────── 2026-11-22：action 级白名单矩阵（tool:action 条目）─────────────
    // 条目「工具名」= 该工具全部 action；「工具名:动作名」= 仅该 action。
    // 矩阵：纯工具条目全放 / tool:action 条目只放命中 / 混合条目 / 纯工具条目主导 / 空清单全放。

    private McpKeyService.Issued issueWithTools(String name, String... allowedTools) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setAllowedTools(Arrays.asList(allowedTools));
        return keyService.issue(KeyFixtures.operator(), spec);
    }

    /** 断言 tools/call（tool,action）在当前白名单下放行（result 无 error）。 */
    private void assertCallAdmitted(String bearer, String tool, String action) throws Exception {
        MvcResult result = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody(tool, action)))
                .andExpect(status().isOk())
                .andReturn();
        assertNull(body(result).get("error"), tool + ":" + action + " 应放行");
    }

    /** 断言 tools/call（tool,action）按 -32003 拒绝且报文带 allowedTools（工具:动作全集）。 */
    private void assertCallDenied(String bearer, String tool, String action) throws Exception {
        MvcResult result = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content(callBody(tool, action)))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-32003, body(result).path("error").path("code").asInt(),
                tool + ":" + action + " 应按白名单拒绝（与工具门同码）");
        assertTrue(body(result).path("error").path("message").asText().contains("allowedTools"),
                "报文要带工具:动作全集（实际=" + body(result).path("error").path("message").asText() + "）");
    }

    @Test
    void emptyWhitelistAdmitsEveryAction() throws Exception {
        // 空 = 不限制（现状语义钉住：store key 未收窄时全工具全动作放行）
        String bearer = "Bearer " + issueWithTools("unrestricted").getSecret();
        assertCallAdmitted(bearer, "infra_connections", "list");
        assertCallAdmitted(bearer, "infra_connections", "get");
    }

    @Test
    void toolLevelEntryAdmitsAllActionsOfThatTool() throws Exception {
        String bearer = "Bearer " + issueWithTools("conn-full", "infra_connections").getSecret();
        assertCallAdmitted(bearer, "infra_connections", "list");
        assertCallAdmitted(bearer, "infra_connections", "get");
        assertCallAdmitted(bearer, "infra_connections", "verification-history");
        assertCallDenied(bearer, "infra_resources", "search");
    }

    @Test
    void toolActionEntryAdmitsOnlyMatchingActionAndToolStaysVisible() throws Exception {
        // 「只给 get 不给 list」——工具级仍可见（tools/list 不收窄工具，动作在派发门收）
        String bearer = "Bearer "
                + issueWithTools("get-only", "infra_connections:get").getSecret();

        MvcResult listed = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode tools = body(listed).path("result").path("tools");
        assertEquals(1, tools.size(), "action 级条目意味着该工具至少有一个动作可调，工具必须可见");
        assertEquals("infra_connections", tools.get(0).path("name").asText());

        assertCallAdmitted(bearer, "infra_connections", "get");
        assertCallDenied(bearer, "infra_connections", "list");
        assertCallDenied(bearer, "infra_connections", "refresh");
    }

    @Test
    void mixedActionEntriesAdmitEachMatchingAction() throws Exception {
        // 同工具多条 tool:action 条目：各自动作各放行，未列动作拒绝
        String bearer = "Bearer " + issueWithTools("get-and-history",
                "infra_connections:get", "infra_connections:verification-history").getSecret();
        assertCallAdmitted(bearer, "infra_connections", "get");
        assertCallAdmitted(bearer, "infra_connections", "verification-history");
        assertCallDenied(bearer, "infra_connections", "list");
    }

    @Test
    void toolLevelEntryDominatesActionEntriesOfSameTool() throws Exception {
        // 纯工具条目与 tool:action 条目并存：纯工具条目语义是「全部 action」，主导判定
        String bearer = "Bearer " + issueWithTools("dominant",
                "infra_connections", "infra_connections:get").getSecret();
        assertCallAdmitted(bearer, "infra_connections", "list");
        assertCallAdmitted(bearer, "infra_connections", "get");
    }

    @Test
    void crossToolActionEntryDoesNotLeakToOtherTools() throws Exception {
        // 大小写敏感 + 工具名必须精确：拼大小写不同的条目在签发链 400，运行期同样不放行
        String bearer = "Bearer "
                + issueWithTools("session-only-again", "infra_session:session").getSecret();
        assertCallAdmitted(bearer, "infra_session", "session");
        assertCallDenied(bearer, "infra_connections", "get");
    }

    @Test
    void expiredKeyIsRejectedThroughTheJsonRpcSurface() throws Exception {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("short");
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        spec.setExpiresInDays(Integer.valueOf(1));
        McpKeyService.Issued issued = keyService.issue(KeyFixtures.operator(), spec);
        clock.advance(3L * 86_400_000L);

        MvcResult result = mvc().perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + issued.getSecret())
                        .content(callBody("infra_connections", "list")))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(-32001, body(result).path("error").path("code").asInt());
    }

    @Test
    void unknownBearerIsUnauthorizedAndMissingHeaderToo() {
        try {
            accessService().authenticate("Bearer nope");
            throw new AssertionError("未知 token 必须抛 401");
        } catch (RuntimeException ex) {
            assertTrue(ex instanceof io.github.dengmeiluan.infra.mcp.McpException);
            assertEquals(-32001, ((io.github.dengmeiluan.infra.mcp.McpException) ex).getCode());
        }
        try {
            accessService().authenticate(null);
            throw new AssertionError("缺 Authorization 必须抛 401");
        } catch (RuntimeException ex) {
            assertTrue(ex instanceof io.github.dengmeiluan.infra.mcp.McpException);
        }
    }
}

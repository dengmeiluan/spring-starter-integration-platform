package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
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

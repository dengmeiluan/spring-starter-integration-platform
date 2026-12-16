package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
import io.github.dengmeiluan.infra.mcp.key.McpKeyAdminController;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.mcp.key.McpKeySpec;
import io.github.dengmeiluan.infra.mcp.key.McpSecretCipher;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/infrastructure/mcp/keys/calls} 的 P2 契约：**读独立审计存储**，
 * 响应带 {@code source}、{@code retentionDays}、{@code count}；非 ADMIN 指定他人 key → 403；
 * {@code limit} 夹 1..2000。
 *
 * <p>与 {@code McpKeyAdminControllerTest.callsEndpointReportsSourceAndRetention} 的分工：
 * 那条钉的是**未装配审计存储时的回落**（{@code source=key-recent-calls}）；
 * 这条钉的是**装配之后的主路径**（{@code source=persistent/memory}）。
 * 两条并存，是因为「回落」本身也是一个必须被声明的行为——静默回落到预览会让面板
 * 把 100 条预览当成全量账本。
 */
class McpKeyCallsAuditTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long T0 = 1_700_000_000_000L;
    private static final String OP = "alice";
    private static final String OTHER = "bob";
    private static final String ADMIN = "ops-admin";

    private final InMemoryMcpCallAuditStore auditStore = new InMemoryMcpCallAuditStore();
    private final McpProperties properties = properties();
    private final McpKeyService keyService = keyService();

    private static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        properties.setKeyEncryptionKey("calls-audit-test-key");
        properties.setAuditRetentionDays(14);
        return properties;
    }

    private McpKeyService keyService() {
        McpKeyService service = new McpKeyService(properties, new InMemoryMcpKeyStore(),
                new McpSecretCipher(properties.getKeyEncryptionKey()), new McpToolRegistry(),
                new NoOpInfrastructureAuditLogger(),
                new java.util.function.LongSupplier() {
                    @Override
                    public long getAsLong() {
                        return T0;
                    }
                },
                new McpCallAuditRecorder(auditStore, properties));
        return service;
    }

    private static McpKeyService.Caller caller(String username, String... permissions) {
        return new McpKeyService.Caller(username, new HashSet<String>(Arrays.asList(permissions)));
    }

    private static McpKeyService.Caller operator() {
        return caller(OP, McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE);
    }

    private static McpKeyService.Caller admin() {
        return caller(ADMIN, McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE, McpKeyPermissions.KEY_MANAGE_ALL);
    }

    private McpKeyRecord issue(String owner) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName("calls-" + owner);
        spec.setOwner(owner);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        return keyService.issue(admin(), spec).getRecord();
    }

    private void append(String keyId, long at, boolean ok) {
        McpCallAudit record = new McpCallAudit();
        record.setMethod("tools/call");
        record.setTool("infra_connections");
        record.setAt(at);
        record.setOk(ok);
        record.setMs(3L);
        record.setBillable(true);
        record.setRequestId("req-" + at);
        record.setTransport("streamable-http");
        record.setHttp("POST /mcp");
        record.setKeyId(keyId);
        record.setKeyName("calls-key");
        auditStore.append(record);
    }

    private MockMvc mvc(McpKeyService.Caller caller) {
        return MockMvcBuilders.standaloneSetup(new McpKeyAdminController(keyService,
                securityContext(caller))).build();
    }

    private static InfrastructureSecurityContext securityContext(final McpKeyService.Caller caller) {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(Long.valueOf(1L), caller.getUsername(), caller.getPermissions());
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
    }

    @Test
    void callsReadFromTheAuditStoreWithSourceAndRetention() throws Exception {
        McpKeyRecord record = issue(OP);
        append(record.getId(), T0, true);
        append(record.getId(), T0 + 1000L, false);

        mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.source").value("memory"))
                .andExpect(jsonPath("$.data.retentionDays").value(14))
                .andExpect(jsonPath("$.data.count").value(2))
                .andExpect(jsonPath("$.data.durable").value(false))
                .andExpect(jsonPath("$.data.calls[0].method").value("tools/call"))
                .andExpect(jsonPath("$.data.calls[0].requestId").value("req-1700000001000"))
                // 2026-11-20：argsDigest 读面透出（append 夹具不设该字段＝存量形态）——
                // null 诚实，不伪造空串
                .andExpect(jsonPath("$.data.calls[0].argsDigest").value(
                        org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void adminSeesEveryKeyAndCanFilterByKeyId() throws Exception {
        McpKeyRecord mine = issue(OP);
        McpKeyRecord others = issue(OTHER);
        append(mine.getId(), T0, true);
        append(others.getId(), T0 + 5L, true);

        MvcResult all = mvc(admin()).perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(2))
                .andReturn();
        assertNotNull(JSON.readTree(all.getResponse().getContentAsString()));

        mvc(admin()).perform(get("/api/infrastructure/mcp/keys/calls").param("keyId", others.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1))
                .andExpect(jsonPath("$.data.calls[0].keyId").value(others.getId()));
    }

    @Test
    void nonAdminSeesOnlyOwnKeys() throws Exception {
        McpKeyRecord mine = issue(OP);
        McpKeyRecord others = issue(OTHER);
        append(mine.getId(), T0, true);
        append(others.getId(), T0 + 5L, true);

        mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1))
                .andExpect(jsonPath("$.data.calls[0].keyId").value(mine.getId()));
    }

    @Test
    void nonAdminAskingForAnotherOwnersKeyIsForbidden() throws Exception {
        McpKeyRecord others = issue(OTHER);
        append(others.getId(), T0, true);

        mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls")
                        .param("keyId", others.getId()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.errorCode").value("MCP_KEY_FORBIDDEN"));
    }

    @Test
    void unknownKeyIdIsNotFound() throws Exception {
        mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls").param("keyId", "nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.errorCode").value("MCP_KEY_NOT_FOUND"));
    }

    @Test
    void limitIsClampedToOneThroughTwoThousand() throws Exception {
        McpKeyRecord record = issue(OP);
        for (int index = 0; index < 5; index++) {
            append(record.getId(), T0 + index, true);
        }
        // limit=0 夹到 1
        mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls").param("limit", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.count").value(1));
        // limit=99999 夹到 2000（这里数据只有 5 条，能验证的是「不报错且不超过 2000」）
        MvcResult result = mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls")
                        .param("limit", "99999"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        assertTrue(body.path("data").path("count").asInt() <= 2000);
        assertEquals(5, body.path("data").path("count").asInt());
    }

    @Test
    void rowsAreNewestFirst() throws Exception {
        McpKeyRecord record = issue(OP);
        append(record.getId(), T0, true);
        append(record.getId(), T0 + 2000L, true);

        MvcResult result = mvc(operator()).perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode calls = JSON.readTree(result.getResponse().getContentAsString())
                .path("data").path("calls");
        assertTrue(calls.get(0).path("at").asLong() > calls.get(1).path("at").asLong(),
                "面板按时间倒序展示：最新一条在最前");
    }
}

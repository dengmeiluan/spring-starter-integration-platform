package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 2026-11-20 G4②：{@code GET /keys/calls} 的行透出 credentialScope（口径快照）。
 *
 * <p>两条数据源都要钉：
 * <ol>
 *   <li><b>审计存储主路径</b>（source=memory/persistent）：行上带调用时刻落账的口径；</li>
 *   <li><b>回落路径</b>（source=key-recent-calls，未装配审计存储）：行从 key 记录补
 *       当前口径（归一化 wire 名）——recentCalls 预览没有快照，key 记录就是它唯一的
 *       事实源，且该路径只有 store key 会进来（yml key 不计量）。</li>
 * </ol>
 * 两条路径行形状保持一致（前端不必按 source 分支取字段），判例与 argsDigest 补 null 键相同。
 */
class McpKeyCallsScopeTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final String OP = "alice";

    private static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        properties.setKeyEncryptionKey("calls-scope-test-key");
        properties.setAuditRetentionDays(14);
        return properties;
    }

    private static McpKeyService.Caller operator() {
        return new McpKeyService.Caller(OP, new HashSet<String>(Arrays.asList(
                McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE, "infra:connection:view")));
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

    private static McpKeyService serviceWithoutRecorder(McpProperties properties) {
        return new McpKeyService(properties, new InMemoryMcpKeyStore(),
                new McpSecretCipher(properties.getKeyEncryptionKey()), new McpToolRegistry(),
                new NoOpInfrastructureAuditLogger(),
                new java.util.function.LongSupplier() {
                    @Override
                    public long getAsLong() {
                        return T0;
                    }
                });
    }

    private static McpKeySpec spec(String name, String scope) {
        McpKeySpec spec = new McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        if (scope != null) {
            spec.setCredentialScope(scope);
        }
        return spec;
    }

    // ───────────────────────── 审计存储主路径（REST 透出） ─────────────────────────

    @Test
    void callsRowsExposeScopeSnapshotThroughTheRestEndpoint() throws Exception {
        McpProperties properties = properties();
        InMemoryMcpCallAuditStore auditStore = new InMemoryMcpCallAuditStore();
        McpKeyService keyService = new McpKeyService(properties, new InMemoryMcpKeyStore(),
                new McpSecretCipher(properties.getKeyEncryptionKey()), new McpToolRegistry(),
                new NoOpInfrastructureAuditLogger(),
                new java.util.function.LongSupplier() {
                    @Override
                    public long getAsLong() {
                        return T0;
                    }
                },
                new McpCallAuditRecorder(auditStore, properties));
        McpKeyRecord record = keyService.issue(operator(), spec("scoped", "endpoint")).getRecord();

        McpCallAudit row = new McpCallAudit();
        row.setMethod("tools/call");
        row.setTool("infra_connections");
        row.setAt(T0);
        row.setOk(true);
        row.setMs(3L);
        row.setBillable(true);
        row.setRequestId("req-scope");
        row.setKeyId(record.getId());
        row.setKeyName(record.getName());
        row.setCredentialScope("endpoint");
        auditStore.append(row);

        // REST 面：McpKeyAdminController 原样序列化 calls 行，口径快照必须出现在 JSON 里
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new io.github.dengmeiluan.infra.mcp.key.McpKeyAdminController(
                        keyService, securityContext(operator()))).build();
        mvc.perform(get("/api/infrastructure/mcp/keys/calls"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.calls[0].keyId").value(record.getId()))
                .andExpect(jsonPath("$.data.calls[0].credentialScope").value("endpoint"));
    }

    // ───────────────────────── 回落路径（key-recent-calls） ─────────────────────────

    @Test
    @SuppressWarnings("unchecked")
    void legacyCallsRowsCarryTheKeysScope() {
        McpProperties properties = properties();
        McpKeyService keyService = serviceWithoutRecorder(properties);
        McpKeyRecord scoped = keyService.issue(operator(), spec("legacy-scoped", "meta"))
                .getRecord();
        McpKeyRecord legacy = keyService.issue(operator(), spec("legacy-null", null))
                .getRecord();
        keyService.recordCall(scoped, "infra_connections", true, 5L);
        keyService.recordCall(legacy, "infra_connections", true, 5L);

        Map<String, Object> view = keyService.calls(operator(), null, 10);
        assertEquals("key-recent-calls", view.get("source"), "前提：走的是回落路径");
        List<Map<String, Object>> calls = (List<Map<String, Object>>) view.get("calls");
        assertEquals(2, calls.size());
        for (Map<String, Object> call : calls) {
            if (legacy.getId().equals(call.get("keyId"))) {
                assertEquals("endpoint", call.get("credentialScope"),
                        "无口径值 key 回落行按默认 endpoint 解释（归一化 wire 名）");
            } else {
                assertEquals("meta", call.get("credentialScope"),
                        "回落行从 key 记录补当前口径——行形状与审计路径一致");
            }
        }
    }
}

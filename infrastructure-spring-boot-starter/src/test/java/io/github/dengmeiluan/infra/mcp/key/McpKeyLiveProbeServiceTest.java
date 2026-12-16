package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.audit.InMemoryMcpCallAuditStore;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Task 10 TDD：浏览器「在线验证 Key / 只读试调」服务端端点 + 按 PG 覆盖索引聚合的 7 天用量趋势接口。
 */
class McpKeyLiveProbeServiceTest {

    private static final long NOW_MS = 1_765_000_000_000L; // 固定基准时间（UTC）

    private static Set<String> perms(String... p) {
        return new HashSet<String>(Arrays.asList(p));
    }

    private static McpKeyService.Caller caller(String user, String... permissions) {
        return new McpKeyService.Caller(user, perms(permissions));
    }

    private static McpKeySpec spec(String name, List<String> permissions) {
        McpKeySpec s = new McpKeySpec();
        s.setName(name);
        s.setPermissions(permissions);
        s.setAllowWrite(Boolean.FALSE);
        s.setRequestsPerMinute(Integer.valueOf(60));
        s.setDailyQuota(Long.valueOf(1000L));
        s.setMonthlyQuota(Long.valueOf(10000L));
        return s;
    }

    @Test
    void liveProbeRejectsUnauthorizedCallerWith403WithoutTouchingRpcHandler() {
        McpProperties props = new McpProperties();
        McpToolRegistry registry = new McpToolRegistry();
        InMemoryMcpKeyStore keyStore = new InMemoryMcpKeyStore();
        McpKeyService keyService = new McpKeyService(
                props, keyStore, new McpSecretCipher("test-master-key-live-probe"),
                registry, new NoOpInfrastructureAuditLogger(), () -> NOW_MS, null);

        McpKeyService.Caller alice = caller("alice", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                "infra:connection:view");
        McpKeyService.Issued issued = keyService.issue(alice,
                spec("alice-key", Collections.singletonList("infra:connection:view")));

        AtomicInteger rpcCalls = new AtomicInteger(0);
        McpToolDispatcher spyDispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                rpcCalls.incrementAndGet();
                return Collections.singletonMap("ok", Boolean.TRUE);
            }
        };
        McpAccessService accessService = new McpAccessService(props, new NoOpInfrastructureAuditLogger(), keyService);
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                registry, accessService, spyDispatcher, new ObjectMapper(), null, null, props, "/mcp");
        McpKeyLiveProbeService probeService = new McpKeyLiveProbeService(keyService, handler, new ObjectMapper());

        McpKeyService.Caller bob = caller("bob", McpKeyPermissions.OVERVIEW);
        McpKeyException ex = assertThrows(McpKeyException.class,
                () -> probeService.liveProbe(bob, issued.getRecord().getId()));
        assertEquals(403, ex.getStatus().value(), "非属主且无 manage-all 必须 403 拒绝");
        assertEquals(0, rpcCalls.get(), "越权时不得触达 MCP RPC 执行链");
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveProbeExecutesFourReadOnlyStepsAndNeverLeaksPlaintextSecret() throws Exception {
        McpProperties props = new McpProperties();
        McpToolRegistry registry = new McpToolRegistry();
        InMemoryMcpKeyStore keyStore = new InMemoryMcpKeyStore();
        McpKeyService keyService = new McpKeyService(
                props, keyStore, new McpSecretCipher("test-master-key-live-probe-2"),
                registry, new NoOpInfrastructureAuditLogger(), () -> NOW_MS, null);

        McpKeyService.Caller alice = caller("alice", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                "infra:connection:view", "infra:config:view");
        McpKeyService.Issued issued = keyService.issue(alice,
                spec("alice-probe", Arrays.asList("infra:connection:view", "infra:config:view")));
        final String secret = issued.getSecret();

        McpToolDispatcher dispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                if ("infra_session".equals(tool) && "session".equals(action)) {
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("keyName", principal.getName());
                    out.put("allowWrite", Boolean.valueOf(principal.isAllowWrite()));
                    out.put("credentialScope", "masked");
                    out.put("echoedNoise", "debug=" + secret); // 即使下游意外带出敏感串也必须被擦除
                    return out;
                }
                if ("infra_connections".equals(tool) && "list".equals(action)) {
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("connectionId", "conn-qa-mysql-1");
                    row.put("displayName", "QA Orders MySQL");
                    row.put("productType", "MYSQL");
                    row.put("environment", "qa");
                    row.put("healthState", "HEALTHY");
                    Map<String, Object> page = new LinkedHashMap<String, Object>();
                    page.put("records", Collections.singletonList(row));
                    page.put("total", Integer.valueOf(1));
                    return page;
                }
                throw new AssertionError("Unexpected read-only probe tool call: " + tool + "." + action);
            }
        };
        McpAccessService accessService = new McpAccessService(props, new NoOpInfrastructureAuditLogger(), keyService);
        ObjectMapper om = new ObjectMapper();
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                registry, accessService, dispatcher, om, null, null, props, "/mcp");
        McpKeyLiveProbeService probeService = new McpKeyLiveProbeService(keyService, handler, om);

        Map<String, Object> report = probeService.liveProbe(alice, issued.getRecord().getId());
        assertEquals(Boolean.TRUE, report.get("ok"));
        assertNotNull(report.get("totalMs"));
        List<Map<String, Object>> steps = (List<Map<String, Object>>) report.get("steps");
        assertEquals(4, steps.size());
        assertEquals("initialize", steps.get(0).get("name"));
        assertEquals("tools/list", steps.get(1).get("name"));
        assertEquals("infra_session", steps.get(2).get("name"));
        assertEquals("infra_connections", steps.get(3).get("name"));
        for (Map<String, Object> step : steps) {
            assertEquals(Boolean.TRUE, step.get("ok"), "步骤应通过: " + step);
        }
        List<String> visibleTools = (List<String>) report.get("visibleTools");
        assertTrue(visibleTools.contains("infra_session"));
        assertTrue(visibleTools.contains("infra_connections"));
        assertNotNull(report.get("scopeSummary"));
        List<Map<String, Object>> samples = (List<Map<String, Object>>) report.get("sampleConnections");
        assertEquals(1, samples.size());
        assertEquals("conn-qa-mysql-1", samples.get(0).get("connectionId"));

        String serialized = om.writeValueAsString(report);
        assertFalse(serialized.contains(secret), "在线试调响应体绝不能包含任何 Key 明文");
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveProbeSkipsConnectionsGracefullyWhenKeyHasNoConnectionPermission() {
        McpProperties props = new McpProperties();
        McpToolRegistry registry = new McpToolRegistry();
        InMemoryMcpKeyStore keyStore = new InMemoryMcpKeyStore();
        McpKeyService keyService = new McpKeyService(
                props, keyStore, new McpSecretCipher("test-master-key-live-probe-3"),
                registry, new NoOpInfrastructureAuditLogger(), () -> NOW_MS, null);

        McpKeyService.Caller alice = caller("alice", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                "infra:config:view");
        McpKeyService.Issued issued = keyService.issue(alice,
                spec("alice-config-only", Collections.singletonList("infra:config:view")));

        McpToolDispatcher dispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
                if ("infra_session".equals(tool)) {
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("keyName", principal.getName());
                    out.put("allowWrite", Boolean.FALSE);
                    return out;
                }
                throw new AssertionError("Should not invoke " + tool + " when not visible to key");
            }
        };
        McpAccessService accessService = new McpAccessService(props, new NoOpInfrastructureAuditLogger(), keyService);
        ObjectMapper om = new ObjectMapper();
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                registry, accessService, dispatcher, om, null, null, props, "/mcp");
        McpKeyLiveProbeService probeService = new McpKeyLiveProbeService(keyService, handler, om);

        Map<String, Object> report = probeService.liveProbe(alice, issued.getRecord().getId());
        assertEquals(Boolean.TRUE, report.get("ok"));
        List<Map<String, Object>> steps = (List<Map<String, Object>>) report.get("steps");
        assertEquals(4, steps.size());
        assertEquals(Boolean.TRUE, steps.get(3).get("skipped"));
        assertEquals(Boolean.TRUE, steps.get(3).get("ok"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void usageTrendAggregatesPerKeyAndGlobalAndEnforcesOwnerIsolation() {
        McpProperties props = new McpProperties();
        McpToolRegistry registry = new McpToolRegistry();
        InMemoryMcpKeyStore keyStore = new InMemoryMcpKeyStore();
        InMemoryMcpCallAuditStore auditStore = new InMemoryMcpCallAuditStore();
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(auditStore, props, () -> NOW_MS);
        McpKeyService keyService = new McpKeyService(
                props, keyStore, new McpSecretCipher("test-master-key-trend"),
                registry, new NoOpInfrastructureAuditLogger(), () -> NOW_MS, recorder);

        McpKeyService.Caller admin = caller("admin", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_MANAGE_ALL, "infra:connection:view");
        McpKeyService.Caller alice = caller("alice", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                "infra:connection:view");
        McpKeyService.Caller bob = caller("bob", McpKeyPermissions.OVERVIEW, McpKeyPermissions.KEY_ISSUE,
                "infra:connection:view");

        String kAlice = keyService.issue(alice, spec("k-alice", Collections.singletonList("infra:connection:view")))
                .getRecord().getId();
        String kBob = keyService.issue(bob, spec("k-bob", Collections.singletonList("infra:connection:view")))
                .getRecord().getId();

        // Alice: 2 calls today (1 ok, 1 fail), 1 call yesterday
        auditStore.append(callRow(kAlice, "infra_connections", NOW_MS - 1_000L, true));
        auditStore.append(callRow(kAlice, "infra_connections", NOW_MS - 2_000L, false));
        auditStore.append(callRow(kAlice, "infra_resources", NOW_MS - 86_400_000L, true));
        // Bob: 3 calls today
        auditStore.append(callRow(kBob, "infra_configs", NOW_MS - 500L, true));
        auditStore.append(callRow(kBob, "infra_configs", NOW_MS - 600L, true));
        auditStore.append(callRow(kBob, "infra_configs", NOW_MS - 700L, true));

        // 1. Per-key for Alice
        Map<String, Object> aliceTrend = keyService.usageTrendView(alice, kAlice, Integer.valueOf(7));
        assertEquals(Integer.valueOf(7), aliceTrend.get("days"));
        assertEquals(Long.valueOf(3L), aliceTrend.get("totalCalls"));
        assertEquals(Long.valueOf(1L), aliceTrend.get("failedCalls"));
        List<Map<String, Object>> aliceDaily = (List<Map<String, Object>>) aliceTrend.get("daily");
        assertEquals(7, aliceDaily.size(), "必须连续返回 7 天桶供折线/柱图渲染");
        Map<String, Long> aliceTools = (Map<String, Long>) aliceTrend.get("toolCounts");
        assertEquals(Long.valueOf(2L), aliceTools.get("infra_connections"));
        assertEquals(Long.valueOf(1L), aliceTools.get("infra_resources"));

        // 2. Bob requesting Alice's key -> 403
        McpKeyException forbidden = assertThrows(McpKeyException.class,
                () -> keyService.usageTrendView(bob, kAlice, Integer.valueOf(7)));
        assertEquals(403, forbidden.getStatus().value());

        // 3. Admin global trend -> all 6 calls
        Map<String, Object> globalTrend = keyService.usageTrendView(admin, null, Integer.valueOf(7));
        assertEquals(Long.valueOf(6L), globalTrend.get("totalCalls"));
        assertEquals(Long.valueOf(1L), globalTrend.get("failedCalls"));

        // 4. Non-admin global trend (keyId=null) -> ONLY own keys (3 calls for Alice, never Bob's)
        Map<String, Object> aliceOwnAll = keyService.usageTrendView(alice, null, Integer.valueOf(7));
        assertEquals(Long.valueOf(3L), aliceOwnAll.get("totalCalls"));

        // 5. Controller endpoint contract: no-store cache control & HTTP 200
        InfrastructureSecurityContext secCtx = new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return new InfraUser(Long.valueOf(1L), "alice", perms(McpKeyPermissions.OVERVIEW, "infra:connection:view"));
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
        McpAccessService accessService = new McpAccessService(props, new NoOpInfrastructureAuditLogger(), keyService);
        McpJsonRpcHandler rpcHandler = new McpJsonRpcHandler(
                registry, accessService, (p, t, a, args) -> Collections.singletonMap("ok", Boolean.TRUE),
                new ObjectMapper(), null, null, props, "/mcp");
        McpKeyLiveProbeService liveProbeSvc = new McpKeyLiveProbeService(keyService, rpcHandler, new ObjectMapper());
        McpKeyAdminController controller = new McpKeyAdminController(keyService, secCtx, liveProbeSvc);
        ResponseEntity<Result<Map<String, Object>>> resp = controller.usageTrend(kAlice, Integer.valueOf(7));
        assertEquals(200, resp.getStatusCodeValue());
        assertTrue(String.valueOf(resp.getHeaders().getCacheControl()).contains("no-store"));
        assertEquals(Long.valueOf(3L), resp.getBody().getData().get("totalCalls"));

        ResponseEntity<Result<Map<String, Object>>> probeResp = controller.liveProbe(kAlice);
        assertEquals(200, probeResp.getStatusCodeValue());
        assertTrue(String.valueOf(probeResp.getHeaders().getCacheControl()).contains("no-store"));
        assertEquals(Boolean.TRUE, probeResp.getBody().getData().get("ok"));
        // 越权调用 controller.liveProbe(kBob) 必须回 403
        ResponseEntity<Result<Map<String, Object>>> deniedResp = controller.liveProbe(kBob);
        assertEquals(403, deniedResp.getStatusCodeValue());
    }

    private static McpCallAudit callRow(String keyId, String tool, long atMs, boolean ok) {
        McpCallAudit row = new McpCallAudit();
        row.setKeyId(keyId);
        row.setMethod("tools/call");
        row.setTool(tool);
        row.setAction("list");
        row.setAt(atMs);
        row.setOk(ok);
        row.setMs(12L);
        row.setBillable(true);
        return row;
    }
}

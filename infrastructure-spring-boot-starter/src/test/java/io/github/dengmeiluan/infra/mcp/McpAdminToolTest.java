package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-19 刀3：infra_mcp_admin（面向 ADMIN key 的审计查询工具）的契约锁。
 * 2026-11-20 起两个 action：calls（留档分页）+ call-stats（三份聚合）。
 *
 * <p>四条必须钉住的事：
 * <ol>
 *   <li><b>双保险权限门</b>：列表层（tools/list / 服务卡）非 ADMIN 不可见；
 *       执行层（invoker）非 ADMIN 调用被拒——两层独立存在，互不信任；</li>
 *   <li><b>同源语义</b>：筛选/分页/越权判定复用 {@link McpKeyService#calls}
 *       （REST /keys/calls 的同一条链），本测试只验透传，不复制判定；
 *       call-stats 的三份聚合就是该 view 的三个键（summarizeBy* 输出），零第二套口径；</li>
 *   <li><b>参数严格化</b>：window/status 越出 McpCallFilter 取值域、limit 超上限、
 *       offset 为负一律 -32602（静默回落对模型是陷阱——P0 判例）；
 *       call-stats 白名单只收五个筛选位（limit/offset 属于 calls）；</li>
 *   <li><b>返回形状</b>：records + total + 翻页/来源诚实位（calls）/
 *       byKey/byTool/byHour + 窗口诚实位（call-stats），与 outputSchema 声明一致。</li>
 * </ol>
 */
class McpAdminToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    // ───────────────────────── 夹具 ─────────────────────────

    private static final String ADMIN_TOKEN = "admin-token";
    private static final String VIEWER_TOKEN = "viewer-token";

    /** yml 双 key：admin（含 manage-all → McpKeyRole.of 推导 ADMIN）与 viewer（只有查看权）。 */
    private static McpProperties properties() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        McpProperties.Key admin = new McpProperties.Key();
        admin.setName("ops-admin");
        admin.setToken(ADMIN_TOKEN);
        admin.setPermissions(new ArrayList<String>(Arrays.asList(
                McpKeyPermissions.KEY_MANAGE_ALL, "infra:connection:view")));
        McpProperties.Key viewer = new McpProperties.Key();
        viewer.setName("app-viewer");
        viewer.setToken(VIEWER_TOKEN);
        viewer.setPermissions(new ArrayList<String>(
                Collections.singletonList("infra:connection:view")));
        properties.setKeys(new ArrayList<McpProperties.Key>(Arrays.asList(admin, viewer)));
        return properties;
    }

    private static McpToolDispatcher cannedDispatcher() {
        return new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                return Collections.emptyMap();
            }
        };
    }

    private static McpJsonRpcHandler handler() {
        return new McpJsonRpcHandler(new McpToolRegistry(),
                new McpAccessService(properties(), new NoOpInfrastructureAuditLogger()),
                cannedDispatcher(), JSON);
    }

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("tester", new HashSet<String>(Arrays.asList(permissions)), false);
    }

    private static McpToolInvoker invoker(McpKeyService keyService) {
        return new McpToolInvoker(mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                mock(InfrastructureConfigCenterService.class), null, keyService);
    }

    /** REST /keys/calls 的 view 形状（calls/count/truncated/source/durable…）。 */
    private static Map<String, Object> callsView() {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("method", "tools/call");
        row.put("tool", "infra_connections");
        row.put("at", Long.valueOf(1760000000000L));
        row.put("ok", Boolean.TRUE);
        row.put("ms", Long.valueOf(42L));
        row.put("billable", Boolean.TRUE);
        row.put("requestId", "req-1");
        row.put("ip", "10.0.0.1");
        row.put("ua", "junit");
        row.put("http", "POST /mcp");
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("calls", Collections.singletonList(row));
        view.put("count", Integer.valueOf(1));
        view.put("truncated", Boolean.FALSE);
        view.put("source", "persistent");
        view.put("durable", Boolean.TRUE);
        return view;
    }

    /** call-stats 视角的 view 形状：calls 的 view + 三份聚合（summarizeBy* 的输出键）。 */
    private static Map<String, Object> statsView() {
        Map<String, Object> view = callsView();
        Map<String, Object> byKey = new LinkedHashMap<String, Object>();
        byKey.put("keyId", "k-1");
        byKey.put("keyName", "ops");
        byKey.put("count", Integer.valueOf(1));
        byKey.put("failed", Integer.valueOf(0));
        byKey.put("avgMs", Long.valueOf(42L));
        byKey.put("maxMs", Long.valueOf(42L));
        Map<String, Object> byTool = new LinkedHashMap<String, Object>();
        byTool.put("tool", "infra_connections");
        byTool.put("method", "tools/call");
        byTool.put("count", Integer.valueOf(1));
        byTool.put("failed", Integer.valueOf(0));
        byTool.put("avgMs", Long.valueOf(42L));
        byTool.put("maxMs", Long.valueOf(42L));
        Map<String, Object> byHour = new LinkedHashMap<String, Object>();
        byHour.put("hour", Long.valueOf(1759999200000L));
        byHour.put("count", Integer.valueOf(1));
        byHour.put("failed", Integer.valueOf(0));
        byHour.put("avgMs", Long.valueOf(42L));
        byHour.put("maxMs", Long.valueOf(42L));
        view.put("byKey", Collections.singletonList(byKey));
        view.put("byTool", Collections.singletonList(byTool));
        view.put("byHour", Collections.singletonList(byHour));
        view.put("byKeyScope", "window");
        return view;
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static List<String> toolNames(Map<String, Object> toolsListResponse) {
        List<String> names = new ArrayList<String>();
        for (Object tool : (List<Object>) ((Map<String, Object>) toolsListResponse.get("result")).get("tools")) {
            names.add(String.valueOf(((Map<String, Object>) tool).get("name")));
        }
        return names;
    }

    // ───────────────────────── ① 权限门：列表层 + 执行层双保险 ─────────────────────────

    /** 列表层：ADMIN 的 tools/list 看得见 infra_mcp_admin，非 ADMIN 与匿名发现看不见。 */
    @Test
    void toolsListAndDiscoveryCardHideAdminToolFromNonAdminPrincipals() {
        assertTrue(toolNames((Map<String, Object>) handler().handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}",
                "Bearer " + ADMIN_TOKEN)).contains("infra_mcp_admin"),
                "ADMIN（权限串含 manage-all）必须看得见审计工具");

        assertFalse(toolNames((Map<String, Object>) handler().handle(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}",
                "Bearer " + VIEWER_TOKEN)).contains("infra_mcp_admin"),
                "非 ADMIN 看不见它——展示一个调不动的工具只是噪声（白名单收窄同判例）");

        // 服务卡（GET /mcp / server/discover 的工具面）：匿名发现同样不可见
        McpToolRegistry registry = new McpToolRegistry();
        List<String> anonymousNames = new ArrayList<String>();
        for (Map<String, Object> tool : McpServerCard.tools(registry, null)) {
            anonymousNames.add(String.valueOf(tool.get("name")));
        }
        assertFalse(anonymousNames.contains("infra_mcp_admin"), "匿名发现不得看到 ADMIN 工具");
        // ADMIN principal 的服务卡面与 tools/list 同口径（两种客户端不能看到两种工具面）
        McpPrincipal admin = principal(McpKeyPermissions.KEY_MANAGE_ALL);
        List<String> adminNames = new ArrayList<String>();
        for (Map<String, Object> tool : McpServerCard.tools(registry, admin)) {
            adminNames.add(String.valueOf(tool.get("name")));
        }
        assertTrue(adminNames.contains("infra_mcp_admin"));
    }

    /** 执行层：非 ADMIN（含 OPERATOR 档）调用一律 -32003，且不触 keyService。 */
    @Test
    void nonAdminCallsAreRejectedAtExecutionLayerBeforeTouchingTheStore() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpToolInvoker invoker = invoker(keyService);

        for (McpPrincipal nonAdmin : Arrays.asList(
                principal("infra:connection:view"),
                principal(McpKeyPermissions.KEY_ISSUE, McpKeyPermissions.KEY_REVOKE))) {
            McpException ex = assertThrows(McpException.class, () -> invoker.invoke(
                    nonAdmin, "infra_mcp_admin", "calls", args()));
            assertEquals(-32003, ex.getCode(),
                    "执行层是独立硬门：OPERATOR（有 issue/revoke 但无 manage-all）同样拒");
            assertTrue(ex.getMessage().contains(McpKeyPermissions.KEY_MANAGE_ALL),
                    "报错要给出判定依据，让签发人知道怎么修：" + ex.getMessage());
        }
        verify(keyService, org.mockito.Mockito.never()).calls(any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    /** 未装配密钥面：明确报「未装配」而不是「工具没实现」（排查方向不跑偏）。 */
    @Test
    void adminCallsWithoutKeyServiceRefusesGracefully() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker(null).invoke(principal(McpKeyPermissions.KEY_MANAGE_ALL),
                        "infra_mcp_admin", "calls", args()));
        assertEquals(-32003, ex.getCode());
        assertTrue(ex.getMessage().contains("未装配"));
    }

    // ───────────────────────── ② 过滤透传 + 返回形状 ─────────────────────────

    /** ADMIN 调用：七个参数原样透传给 McpKeyService#calls（同源语义，不复制判定）。 */
    @Test
    void adminCallPassesEveryFilterThroughToTheSameServiceMethod() {
        McpKeyService keyService = mock(McpKeyService.class);
        final String[] received = new String[8];
        when(keyService.calls(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    for (int i = 0; i < 8; i++) {
                        // 先落 Object 再 valueOf：泛型 T 直接进 String.valueOf 会被重载推断
                        // 成 char[] 版本，运行时 ClassCast（编译器不报错的坑）
                        Object argument = invocation.getArgument(i);
                        received[i] = String.valueOf(argument);
                    }
                    return callsView();
                });
        McpToolInvoker invoker = invoker(keyService);

        Map<String, Object> result = (Map<String, Object>) invoker.invoke(
                principal(McpKeyPermissions.KEY_MANAGE_ALL), "infra_mcp_admin", "calls",
                args("keyId", "k-1", "window", "24h", "status", "fail",
                        "minMs", 500, "keyword", "infra_", "limit", 50, "offset", 10));

        assertEquals("k-1", received[1]);
        assertEquals("50", received[2]);
        assertEquals("10", received[3]);
        assertEquals("infra_", received[4]);
        assertEquals("24h", received[5]);
        assertEquals("fail", received[6]);
        assertEquals("500", received[7], "minMs 透传（阈值筛选在 McpCallFilter 里做，这里不复制）");

        // 形状：records + total + 诚实位
        List<?> records = (List<?>) result.get("records");
        assertEquals(1, records.size());
        Map<?, ?> row = (Map<?, ?>) records.get(0);
        assertEquals("tools/call", row.get("method"));
        assertEquals("infra_connections", row.get("tool"));
        assertEquals(Boolean.TRUE, row.get("ok"));
        assertEquals(Long.valueOf(42L), Long.valueOf(String.valueOf(row.get("ms"))));
        assertEquals(1, ((Number) result.get("total")).intValue());
        assertEquals(Boolean.FALSE, result.get("truncated"));
        assertEquals(Integer.valueOf(50), result.get("limit"));
        assertEquals(Integer.valueOf(10), result.get("offset"));
        assertEquals("persistent", result.get("source"));
        assertEquals(Boolean.TRUE, result.get("durable"));
    }

    /** 缺省值：limit 默认 20、offset 默认 0、window/status/minMs/keyId 缺省不过滤。 */
    @Test
    void adminCallDefaultsAreLimitTwentyOffsetZeroAndNoFilters() {
        McpKeyService keyService = mock(McpKeyService.class);
        ArgumentCaptor<Integer> limitCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> offsetCaptor = ArgumentCaptor.forClass(Integer.class);
        when(keyService.calls(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(callsView());
        invoker(keyService).invoke(principal(McpKeyPermissions.KEY_MANAGE_ALL),
                "infra_mcp_admin", "calls", args());

        verify(keyService).calls(any(), org.mockito.ArgumentMatchers.<String>isNull(),
                limitCaptor.capture(), offsetCaptor.capture(),
                org.mockito.ArgumentMatchers.<String>isNull(),
                org.mockito.ArgumentMatchers.<String>isNull(),
                org.mockito.ArgumentMatchers.<String>isNull(), any());
        assertEquals(20, limitCaptor.getValue().intValue(), "limit 默认 20（模型一页的合理量）");
        assertEquals(0, offsetCaptor.getValue().intValue());
    }

    // ───────────────────────── ③ 参数严格化 ─────────────────────────

    /** 越界/非法值一律 -32602 且报出合法值/上限——静默收敛会把模型翻到的页换成另一页。 */
    @Test
    void limitCapOffsetFloorAndEnumValuesAreStrictlyValidated() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpToolInvoker invoker = invoker(keyService);
        McpPrincipal admin = principal(McpKeyPermissions.KEY_MANAGE_ALL);

        McpException overLimit = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("limit", 201)));
        assertEquals(-32602, overLimit.getCode());
        assertTrue(overLimit.getMessage().contains("200"), "报错带上限：" + overLimit.getMessage());

        McpException zeroLimit = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("limit", 0)));
        assertEquals(-32602, zeroLimit.getCode());

        McpException negativeOffset = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("offset", -1)));
        assertEquals(-32602, negativeOffset.getCode());

        // window/status 越出 McpCallFilter 取值域：REST 侧 filter 对未知 window 静默按 all
        // 处理（导出语义），MCP 层必须报错——模型拿到 200 会以为「1d」生效了
        McpException badWindow = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("window", "1d")));
        assertEquals(-32602, badWindow.getCode());
        assertTrue(badWindow.getMessage().contains("1h"), "报合法值全集：" + badWindow.getMessage());

        McpException badStatus = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("status", "error")));
        assertEquals(-32602, badStatus.getCode());

        McpException badMinMs = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("minMs", "abc")));
        assertEquals(-32602, badMinMs.getCode());

        // 未知参数名（拼错）被 KNOWN_ARGUMENTS 白名单拦下（四同步之一）
        McpException typo = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "calls", args("keyid", "k-1")));
        assertEquals(-32602, typo.getCode());
        assertTrue(typo.getMessage().contains("keyid"));

        verify(keyService, org.mockito.Mockito.never()).calls(any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    /** 密钥面异常翻译：keyId 不存在 → -32602（不是 -32603 内部错误——那是调用方的参数问题）。 */
    @Test
    void unknownKeyIdTranslatesToInvalidParamsInsteadOfInternalError() {
        McpKeyService keyService = mock(McpKeyService.class);
        when(keyService.calls(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(McpKeyException.notFound("no-such-key"));
        McpException ex = assertThrows(McpException.class, () ->
                invoker(keyService).invoke(principal(McpKeyPermissions.KEY_MANAGE_ALL),
                        "infra_mcp_admin", "calls", args("keyId", "no-such-key")));
        assertEquals(-32602, ex.getCode(), "404 类（keyId 不存在）翻成 INVALID_PARAMS");
    }

    // ───────────────────────── ④ call-stats（2026-11-20：三份聚合 action） ─────────────────────────

    /** 执行层：非 ADMIN 调 call-stats 同样 -32003 且不触 keyService（与 calls 同一道硬门）。 */
    @Test
    void callStatsNonAdminIsRejectedAtExecutionLayer() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpToolInvoker invoker = invoker(keyService);
        McpException ex = assertThrows(McpException.class, () -> invoker.invoke(
                principal("infra:connection:view"), "infra_mcp_admin", "call-stats", args()));
        assertEquals(-32003, ex.getCode(), "call-stats 与 calls 共用 ADMIN 角色门（adminOnly 位是工具级）");
        verify(keyService, org.mockito.Mockito.never()).calls(any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    /**
     * 正常路径：五个筛选参数原样透传 McpKeyService#calls（同一条链），
     * 取数窗口取最宽 2000（聚合按窗口行计算，窄窗口的统计是说谎），
     * 返回三份聚合 + 诚实位（scope/rows/truncated/source/durable）。
     */
    @Test
    void callStatsReturnsThreeAggregatesFromTheSameServiceCall() {
        McpKeyService keyService = mock(McpKeyService.class);
        ArgumentCaptor<Integer> limitCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> offsetCaptor = ArgumentCaptor.forClass(Integer.class);
        when(keyService.calls(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(statsView());

        Map<String, Object> result = (Map<String, Object>) invoker(keyService).invoke(
                principal(McpKeyPermissions.KEY_MANAGE_ALL), "infra_mcp_admin", "call-stats",
                args("keyId", "k-1", "window", "24h", "status", "fail", "minMs", 500,
                        "keyword", "infra_"));

        verify(keyService).calls(any(), org.mockito.ArgumentMatchers.eq("k-1"),
                limitCaptor.capture(), offsetCaptor.capture(),
                org.mockito.ArgumentMatchers.eq("infra_"),
                org.mockito.ArgumentMatchers.eq("24h"),
                org.mockito.ArgumentMatchers.eq("fail"),
                org.mockito.ArgumentMatchers.eq(Integer.valueOf(500)));
        assertEquals(2000, limitCaptor.getValue().intValue(),
                "聚合窗口取服务端最宽（与 REST 面板同一上限），不随 calls 的 20 默认走");
        assertEquals(0, offsetCaptor.getValue().intValue(), "聚合不做 offset 翻页");

        // 三份聚合原样透传 view 的三个键（零新口径：summarizeBy* 的输出）
        assertEquals(1, ((List<?>) result.get("byKey")).size());
        assertEquals("k-1", ((Map<?, ?>) ((List<?>) result.get("byKey")).get(0)).get("keyId"));
        assertEquals(1, ((List<?>) result.get("byTool")).size());
        assertEquals("infra_connections",
                ((Map<?, ?>) ((List<?>) result.get("byTool")).get(0)).get("tool"));
        assertEquals(1, ((List<?>) result.get("byHour")).size());
        assertEquals(Long.valueOf(1759999200000L),
                ((Map<?, ?>) ((List<?>) result.get("byHour")).get(0)).get("hour"));
        // 诚实位：窗口内口径必须随聚合一起给出
        assertEquals("window", result.get("scope"));
        assertEquals(1, ((Number) result.get("rows")).intValue());
        assertEquals(Boolean.FALSE, result.get("truncated"));
        assertEquals("persistent", result.get("source"));
        assertEquals(Boolean.TRUE, result.get("durable"));
        assertFalse(result.containsKey("records"), "call-stats 不返回留档行——逐条翻用 calls");
    }

    /**
     * 白名单只收五个筛选位：limit/offset 是 calls 的翻页参数（call-stats 聚合窗口
     * 服务端定死），拼错参数名一律 -32602 带合法参数全集。
     */
    @Test
    void callStatsWhitelistIsTheFiveFilterParamsOnly() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpToolInvoker invoker = invoker(keyService);
        McpPrincipal admin = principal(McpKeyPermissions.KEY_MANAGE_ALL);

        McpException limit = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "call-stats", args("limit", 50)));
        assertEquals(-32602, limit.getCode(), "limit 不属于 call-stats（聚合不翻页），报错指路 calls");
        assertTrue(limit.getMessage().contains("limit"));

        McpException typo = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "call-stats", args("keyid", "k-1")));
        assertEquals(-32602, typo.getCode());
        assertTrue(typo.getMessage().contains("keyid"));

        // window/status/minMs 的枚举/格式校验与 calls 同一道（共用 helper）
        McpException badWindow = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "call-stats", args("window", "1d")));
        assertEquals(-32602, badWindow.getCode());

        verify(keyService, org.mockito.Mockito.never()).calls(any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    // ───────────────────────── ④ keys-*：密钥台账四动作（2026-11-20） ─────────────────

    /** 真实密钥面（内存档）：keys-* 与 REST /keys 同一条 McpKeyService 链，这里验链不验桩。 */
    private static McpKeyService realKeyService() {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        properties.setKeyEncryptionKey("admin-keys-test");
        return new McpKeyService(properties,
                new io.github.dengmeiluan.infra.mcp.key.InMemoryMcpKeyStore(),
                new io.github.dengmeiluan.infra.mcp.key.McpSecretCipher("admin-keys-test"),
                new McpToolRegistry(), new NoOpInfrastructureAuditLogger());
    }

    private static McpPrincipal adminKeyPrincipal() {
        return new McpPrincipal("ops-admin", new HashSet<String>(Arrays.asList(
                McpKeyPermissions.KEY_MANAGE_ALL, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE, "infra:connection:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "admin-key-record");
    }

    private static McpKeyService.Issued issueKey(McpKeyService service, String name, String scope) {
        io.github.dengmeiluan.infra.mcp.key.McpKeySpec spec =
                new io.github.dengmeiluan.infra.mcp.key.McpKeySpec();
        spec.setName(name);
        spec.setPermissions(Arrays.asList("infra:connection:view"));
        if (scope != null) {
            spec.setCredentialScope(scope);
        }
        return service.issue(new McpKeyService.Caller("ops-admin", new HashSet<String>(Arrays.asList(
                McpKeyPermissions.KEY_MANAGE_ALL, McpKeyPermissions.KEY_ISSUE,
                McpKeyPermissions.KEY_REVOKE, "infra:connection:view"))), spec);
    }

    /** 执行层：四个 keys-* 动作非 ADMIN 一律 -32003，且不触密钥面（与 calls 同一道硬门）。 */
    @Test
    void keysActionsRejectNonAdminPrincipalsBeforeTouchingTheStore() {
        McpKeyService keyService = mock(McpKeyService.class);
        McpToolInvoker invoker = invoker(keyService);
        McpPrincipal viewer = principal("infra:connection:view");
        // 参数按各动作白名单给（未知参数的 -32602 在角色门之前，别让它抢戏）：
        // keys-list 零参、keys-get 只 keyId、两个写动作 keyId+confirm
        McpException list = assertThrows(McpException.class, () -> invoker.invoke(viewer,
                "infra_mcp_admin", "keys-list", args()));
        assertEquals(-32003, list.getCode(), "keys-list 非 ADMIN 必须 -32003");
        McpException get = assertThrows(McpException.class, () -> invoker.invoke(viewer,
                "infra_mcp_admin", "keys-get", args("keyId", "k-1")));
        assertEquals(-32003, get.getCode(), "keys-get 非 ADMIN 必须 -32003");
        for (String action : Arrays.asList("keys-rotate", "keys-revoke")) {
            McpException ex = assertThrows(McpException.class, () -> invoker.invoke(viewer,
                    "infra_mcp_admin", action, args("keyId", "k-1", "confirm", Boolean.TRUE)));
            assertEquals(-32003, ex.getCode(), action + " 非 ADMIN 必须 -32003");
        }
        verify(keyService, org.mockito.Mockito.never()).list(any());
        verify(keyService, org.mockito.Mockito.never()).findById(any());
        verify(keyService, org.mockito.Mockito.never()).rotate(any(), any());
        verify(keyService, org.mockito.Mockito.never()).revoke(any(), any());
    }

    @Test
    void keysListReturnsPagedRedactedLedgerEchoingCredentialScope() {
        McpKeyService keyService = realKeyService();
        issueKey(keyService, "cursor-full", null);
        issueKey(keyService, "cursor-limited", "endpoint-account");
        issueKey(keyService, "cursor-meta", "meta");

        Map<String, Object> result = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-list", args());
        assertEquals(Integer.valueOf(3), result.get("total"), "全量台账三条");
        assertEquals(Integer.valueOf(1), result.get("pageNum"));
        assertEquals(Integer.valueOf(20), result.get("pageSize"), "默认页大小与 calls 同一副（20）");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("records");
        assertEquals(3, rows.size());
        Set<String> scopes = new java.util.LinkedHashSet<String>();
        for (Map<String, Object> row : rows) {
            assertFalse(row.containsKey("keyHash"), "台账永不回显哈希");
            assertFalse(row.containsKey("secretEncrypted"), "台账永不回显密文");
            assertFalse(row.containsKey("secret"), "台账永不回显明文（明文只在 keys-rotate 响应出现一次）");
            scopes.add(String.valueOf(row.get("credentialScope")));
        }
        assertEquals(new HashSet<String>(Arrays.asList("full", "endpoint-account", "meta")),
                scopes, "keys list 回显 credentialScope（归一后 wire 名）");

        // keyword 过滤（name/owner/prefix 三路）+ 分页
        Map<String, Object> filtered = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-list",
                args("keyword", "limited"));
        assertEquals(Integer.valueOf(1), filtered.get("total"), "keyword 命中一条");
        Map<String, Object> paged = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-list",
                args("pageSize", 2));
        assertEquals(Integer.valueOf(3), paged.get("total"), "total 是过滤后真值（分页前口径）");
        assertEquals(2, ((List<?>) paged.get("records")).size(), "pageSize 切片生效");
    }

    @Test
    void keysListValidatesPagingBoundsAndRejectsUnknownArguments() {
        McpToolInvoker invoker = invoker(realKeyService());
        McpPrincipal admin = adminKeyPrincipal();
        McpException badSize = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "keys-list", args("pageSize", 201)));
        assertEquals(-32602, badSize.getCode(), "pageSize 上限 200 超限报错而非静默收敛");
        McpException badPage = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "keys-list", args("pageNum", 0)));
        assertEquals(-32602, badPage.getCode(), "pageNum ≥ 1");
        McpException typo = assertThrows(McpException.class, () -> invoker.invoke(admin,
                "infra_mcp_admin", "keys-list", args("pagenum", 1)));
        assertEquals(-32602, typo.getCode(), "未知参数名被 KNOWN_ARGUMENTS 白名单拦下（四同步之一）");
        assertTrue(typo.getMessage().contains("pagenum"));
    }

    @Test
    void keysGetReturnsSingleRedactedRecordAndUnknownKeyIsInvalidParams() {
        McpKeyService keyService = realKeyService();
        McpKeyService.Issued issued = issueKey(keyService, "single", "endpoint");

        Map<String, Object> result = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-get",
                args("keyId", issued.getRecord().getId()));
        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) result.get("key");
        assertEquals(issued.getRecord().getId(), row.get("id"));
        assertEquals("endpoint", row.get("credentialScope"), "keys-get 回显 credentialScope");
        assertFalse(row.containsKey("keyHash"));

        McpException missing = assertThrows(McpException.class, () ->
                invoker(keyService).invoke(adminKeyPrincipal(), "infra_mcp_admin", "keys-get",
                        args("keyId", "no-such-key")));
        assertEquals(-32602, missing.getCode(), "404 翻译成 -32602（与 calls 的 keyId 判例同款）");
        assertTrue(missing.getMessage().contains("no-such-key"));

        McpException noId = assertThrows(McpException.class, () ->
                invoker(keyService).invoke(adminKeyPrincipal(), "infra_mcp_admin", "keys-get", args()));
        assertEquals(-32602, noId.getCode(), "keyId 必填");
    }

    @Test
    void keysRotateRequiresConfirmAndReturnsSecretExactlyOnce() {
        McpKeyService keyService = realKeyService();
        McpKeyService.Issued issued = issueKey(keyService, "rotating", "endpoint-account");
        String keyId = issued.getRecord().getId();

        McpException noConfirm = assertThrows(McpException.class, () ->
                invoker(keyService).invoke(adminKeyPrincipal(), "infra_mcp_admin", "keys-rotate",
                        args("keyId", keyId)));
        assertEquals(-32602, noConfirm.getCode(), "rotate 是写动作：confirm=true 显式确认");

        Map<String, Object> rotated = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-rotate",
                args("keyId", keyId, "confirm", Boolean.TRUE));
        String secret = String.valueOf(rotated.get("secret"));
        assertTrue(secret.startsWith(McpKeyRecord.PLAINTEXT_PREFIX),
                "新明文只随本次响应出现一次（对齐 REST no-store 纪律）");
        assertNull(keyService.authenticate(issued.getSecret()), "旧明文立即失效（哈希已被替换）");
        assertNotNull(keyService.authenticate(secret), "新明文可认证");
        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) rotated.get("key");
        assertEquals("endpoint-account", row.get("credentialScope"), "轮换保留口径边界");
        assertFalse(row.containsKey("keyHash"));
    }

    @Test
    void keysRevokeRequiresConfirmAndDisablesTheKey() {
        McpKeyService keyService = realKeyService();
        McpKeyService.Issued issued = issueKey(keyService, "revoking", null);

        McpException noConfirm = assertThrows(McpException.class, () ->
                invoker(keyService).invoke(adminKeyPrincipal(), "infra_mcp_admin", "keys-revoke",
                        args("keyId", issued.getRecord().getId())));
        assertEquals(-32602, noConfirm.getCode(), "revoke 是写动作：confirm=true 显式确认");

        Map<String, Object> result = (Map<String, Object>) invoker(keyService).invoke(
                adminKeyPrincipal(), "infra_mcp_admin", "keys-revoke",
                args("keyId", issued.getRecord().getId(), "confirm", Boolean.TRUE));
        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) result.get("key");
        assertEquals(Boolean.FALSE, row.get("enabled"), "撤销后 enabled=false");
        assertNotNull(row.get("revokedAt"), "撤销记录 revokedAt（审计事实）");
        assertNull(keyService.authenticate(issued.getSecret()), "撤销后明文不再可认证");
    }

    // ───────────────────────── ⑤ 注册契约（四同步的 schema 半边） ─────────────────────────

    /**
     * 注册表：adminOnly、action={calls, call-stats, keys-list, keys-get, keys-rotate,
     * keys-revoke}、readOnly=false（2026-11-20 起 keys-rotate/revoke 是写动作）、
     * inputSchema 覆盖六动作参数并集、outputSchema 按 action 分 six-variant oneOf。
     */
    @Test
    void registryDeclaresReadOnlyCallsActionAndAlignedSchemas() {
        McpToolRegistry registry = new McpToolRegistry();
        McpToolDefinition definition = registry.find("infra_mcp_admin");
        assertNotNull(definition, "infra_mcp_admin 必须已注册");
        assertFalse(definition.isReadOnly(),
                "keys-rotate/keys-revoke 是写动作——readOnly 位如实标 false（协议 annotations 同源）");
        assertTrue(definition.isAdminOnly(), "定义位必须标记 adminOnly（列表/执行层读同一个位）");
        assertEquals(new HashSet<String>(Arrays.asList(
                        "calls", "call-stats", "keys-list", "keys-get", "keys-rotate", "keys-revoke")),
                definition.getActions());

        Map<String, Object> inputSchema = definition.getInputSchema();
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) inputSchema.get("properties");
        for (String parameter : Arrays.asList(
                "keyId", "window", "status", "minMs", "keyword", "limit", "offset",
                "pageNum", "pageSize", "confirm")) {
            assertTrue(properties.containsKey(parameter),
                    "inputSchema 缺参数 " + parameter + "（与 KNOWN_ARGUMENTS 四同步）");
        }
        // 2026-11-20 起 schema 是六动作参数**并集**（calls/call-stats/keys-*），
        // 「schema 声明 ⊇ 每个动作的白名单」才是可持续的对账方向——要求全等会让
        // keys-list 的 pageNum 挤进 calls 的白名单（那是越权放宽）。
        for (String action : Arrays.asList("calls", "call-stats",
                "keys-list", "keys-get", "keys-rotate", "keys-revoke")) {
            for (String parameter : McpToolInvoker.completionArgumentNames("infra_mcp_admin", action)) {
                assertTrue(properties.containsKey(parameter),
                        "infra_mcp_admin." + action + " 白名单参数 " + parameter + " 未在 inputSchema 声明");
            }
        }
        // calls 侧白名单仍然只收审计查询七个参数（keys 的分页/确认位不得混入）
        assertEquals(new HashSet<String>(Arrays.asList(
                        "keyId", "window", "status", "minMs", "keyword", "limit", "offset")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames("infra_mcp_admin", "calls")),
                "calls 白名单只收审计查询参数");
        // call-stats 侧：白名单是 calls 的五个筛选位子集，inputSchema 已全部声明
        assertEquals(new HashSet<String>(Arrays.asList(
                "keyId", "window", "status", "minMs", "keyword")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_mcp_admin", "call-stats")),
                "call-stats 白名单只收五个筛选位（limit/offset 属于 calls）");
        // keys-* 侧白名单（2026-11-20）：台账分页 / 单查 / 写确认
        assertEquals(new HashSet<String>(Arrays.asList("keyword", "pageNum", "pageSize")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_mcp_admin", "keys-list")),
                "keys-list 白名单只收 keyword/pageNum/pageSize");
        assertEquals(new HashSet<String>(Arrays.asList("keyId")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_mcp_admin", "keys-get")),
                "keys-get 白名单只收 keyId");
        assertEquals(new HashSet<String>(Arrays.asList("keyId", "confirm")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_mcp_admin", "keys-rotate")),
                "keys-rotate 白名单只收 keyId/confirm");
        assertEquals(new HashSet<String>(Arrays.asList("keyId", "confirm")),
                new HashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_mcp_admin", "keys-revoke")),
                "keys-revoke 白名单只收 keyId/confirm");

        // outputSchema：oneOf 第一支 = calls（records/total + 翻页/来源诚实位）
        Map<String, Object> callsBranch = outputVariant(definition, 0);
        @SuppressWarnings("unchecked")
        Map<String, Object> outProperties = (Map<String, Object>) callsBranch.get("properties");
        assertTrue(outProperties.containsKey("records"));
        assertTrue(outProperties.containsKey("total"));
        @SuppressWarnings("unchecked")
        Map<String, Object> rowSchema = (Map<String, Object>)
                ((Map<String, Object>) outProperties.get("records")).get("items");
        @SuppressWarnings("unchecked")
        Map<String, Object> rowFields = (Map<String, Object>) rowSchema.get("properties");
        for (String field : Arrays.asList(
                "method", "tool", "at", "ok", "ms", "requestId", "ip", "ua", "http",
                "argsDigest")) {
            assertTrue(rowFields.containsKey(field), "records 行声明缺字段 " + field);
        }
        // 第二支 = call-stats：三份聚合 + 诚实位，聚合行字段与 summarizeBy* 输出键同集
        Map<String, Object> statsBranch = outputVariant(definition, 1);
        @SuppressWarnings("unchecked")
        Map<String, Object> statsProperties = (Map<String, Object>) statsBranch.get("properties");
        for (String aggregate : Arrays.asList("byKey", "byTool", "byHour",
                "scope", "rows", "truncated", "source", "durable")) {
            assertTrue(statsProperties.containsKey(aggregate),
                    "call-stats 分支缺字段 " + aggregate);
        }
        for (String aggregate : Arrays.asList("byKey", "byTool", "byHour")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> items = (Map<String, Object>)
                    ((Map<String, Object>) statsProperties.get(aggregate)).get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> itemFields = (Map<String, Object>) items.get("properties");
            assertTrue(containsAll(itemFields, "count", "failed", "avgMs", "maxMs"),
                    aggregate + " 行声明缺 count/failed/avgMs/maxMs");
        }
        // 2026-11-20 第三~六支 = keys-*：台账分页 / 单查 / 轮换（secret 一次性）/ 撤销
        Map<String, Object> keysListBranch = outputVariant(definition, 2);
        @SuppressWarnings("unchecked")
        Map<String, Object> keysListProperties =
                (Map<String, Object>) keysListBranch.get("properties");
        assertTrue(containsAll(keysListProperties, "records", "total", "pageNum", "pageSize"),
                "keys-list 分支缺分页字段");
        Map<String, Object> rotateBranch = outputVariant(definition, 4);
        @SuppressWarnings("unchecked")
        Map<String, Object> rotateProperties =
                (Map<String, Object>) rotateBranch.get("properties");
        assertTrue(rotateProperties.containsKey("secret"),
                "keys-rotate 分支必须声明 secret（明文一次性回显位）");
    }

    private static boolean containsAll(Map<String, Object> fields, String... names) {
        for (String name : names) {
            if (!fields.containsKey(name)) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> outputVariant(McpToolDefinition definition, int index) {
        List<Map<String, Object>> variants =
                (List<Map<String, Object>>) definition.getOutputSchema().get("oneOf");
        assertNotNull(variants, "outputSchema 必须是按 action 分支的 oneOf");
        return variants.get(index);
    }
}

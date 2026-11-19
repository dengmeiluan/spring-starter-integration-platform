package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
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
 * 2026-11-19 刀3：infra_mcp_admin.calls（面向 ADMIN key 的审计查询工具）的契约锁。
 *
 * <p>四条必须钉住的事：
 * <ol>
 *   <li><b>双保险权限门</b>：列表层（tools/list / 服务卡）非 ADMIN 不可见；
 *       执行层（invoker）非 ADMIN 调用被拒——两层独立存在，互不信任；</li>
 *   <li><b>同源语义</b>：筛选/分页/越权判定复用 {@link McpKeyService#calls}
 *       （REST /keys/calls 的同一条链），本测试只验透传，不复制判定；</li>
 *   <li><b>参数严格化</b>：window/status 越出 McpCallFilter 取值域、limit 超上限、
 *       offset 为负一律 -32602（静默回落对模型是陷阱——P0 判例）；</li>
 *   <li><b>返回形状</b>：records + total + 翻页/来源诚实位，与 outputSchema 声明一致。</li>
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

    // ───────────────────────── ④ 注册契约（四同步的 schema 半边） ─────────────────────────

    /** 注册表：只读、唯一 action=calls、inputSchema 七参、outputSchema 声明 records/total。 */
    @Test
    void registryDeclaresReadOnlyCallsActionAndAlignedSchemas() {
        McpToolRegistry registry = new McpToolRegistry();
        McpToolDefinition definition = registry.find("infra_mcp_admin");
        assertNotNull(definition, "infra_mcp_admin 必须已注册");
        assertTrue(definition.isReadOnly(), "纯只读——审计查询没有写动作，写确认纪律不适用");
        assertTrue(definition.isAdminOnly(), "定义位必须标记 adminOnly（列表/执行层读同一个位）");
        assertEquals(Collections.singleton("calls"), definition.getActions());

        Map<String, Object> inputSchema = definition.getInputSchema();
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) inputSchema.get("properties");
        for (String parameter : Arrays.asList(
                "keyId", "window", "status", "minMs", "keyword", "limit", "offset")) {
            assertTrue(properties.containsKey(parameter),
                    "inputSchema 缺参数 " + parameter + "（与 KNOWN_ARGUMENTS 四同步）");
        }
        // KNOWN_ARGUMENTS 与 inputSchema 同集：completion 候选读的就是 KNOWN_ARGUMENTS，
        // 两处集合不相等说明四同步漏了一边
        Set<String> declared = new HashSet<String>(properties.keySet());
        declared.remove("action");
        assertEquals(declared, new HashSet<String>(
                        McpToolInvoker.completionArgumentNames("infra_mcp_admin", "calls")),
                "completion 候选（读 KNOWN_ARGUMENTS）与 inputSchema 声明必须同集");

        Map<String, Object> outputSchema = definition.getOutputSchema();
        @SuppressWarnings("unchecked")
        Map<String, Object> outProperties = (Map<String, Object>) outputSchema.get("properties");
        assertTrue(outProperties.containsKey("records"));
        assertTrue(outProperties.containsKey("total"));
        @SuppressWarnings("unchecked")
        Map<String, Object> rowSchema = (Map<String, Object>)
                ((Map<String, Object>) outProperties.get("records")).get("items");
        @SuppressWarnings("unchecked")
        Map<String, Object> rowFields = (Map<String, Object>) rowSchema.get("properties");
        for (String field : Arrays.asList(
                "method", "tool", "at", "ok", "ms", "requestId", "ip", "ua", "http")) {
            assertTrue(rowFields.containsKey(field), "records 行声明缺字段 " + field);
        }
    }
}

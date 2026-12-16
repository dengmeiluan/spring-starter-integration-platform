package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接中心「实例聚合」动作的契约（2026-11-25）。
 *
 * <p>页面（REST /connections/instances）与 Agent（MCP infra_connections.instances）必须是
 * 同一条能力：用户在页面上问「这条连接下有哪些配置」，Agent 也要回答得出。本测试钉住
 * 四件：动作已在工具册登记；工具级 readOnly 声明与会写动作共存的真实形态不被误改；
 * 参数名拼错要报错（不得静默返回全量）；pageSize 显式超限也必须收敛到 100。</p>
 */
class McpConnectionInstancesActionTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
    private final McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);

    @Test
    void instancesActionIsRegisteredAsReadOnly() {
        McpToolRegistry registry = new McpToolRegistry();
        McpToolDefinition connectionsTool = null;
        for (McpToolDefinition definition : registry.listDefinitions()) {
            if ("infra_connections".equals(definition.getName())) {
                connectionsTool = definition;
                break;
            }
        }
        assertTrue(connectionsTool != null, "infra_connections 工具必须存在");
        assertTrue(connectionsTool.getActions().contains("instances"),
                "infra_connections 必须声明 instances 动作，否则 Agent 侧 -32602：" + connectionsTool.getActions());
        // readOnly 是**工具级**声明，infra_connections 同时含 refresh/dbx-config 等写/导出
        // 动作，整工具不能标只读；实例动作只读由调用分支只调 listInstances 保证。
        assertTrue(connectionsTool.isReadOnly(),
                "MCP v2 读写分离后 infra_connections 为纯只读工具（刷新已拆至 infra_ops_write）");
        List<String> expectedReadOnly = Arrays.asList("list", "instances", "get");
        for (String action : expectedReadOnly) {
            assertTrue(connectionsTool.getActions().contains(action), "只读骨架动作缺失：" + action);
        }
    }

    @Test
    void mistypedArgumentNameIsRejectedInsteadOfSilentlyReturningEverything() {
        // 分页/筛选拼错被静默忽略 = 模型把全量当「筛选后」；与 list 同一条 fail-fast 判例。
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal("infra:connection:view"), "infra_connections", "instances",
                        args("keyWord", "nacos", "page_Size", 5)));
        assertEquals(-32602, ex.getCode(), "实际=" + ex.getMessage());
        // 命中哪个错参取决于 Map 遍历顺序（HashMap），所以只钉两件：报出了具体错名、
        // 并列出了合法参数名供模型自纠。
        String message = String.valueOf(ex.getMessage());
        assertTrue(message.contains("keyWord") || message.contains("page_Size"), "实际=" + message);
        assertTrue(message.contains("pageSize"), "报错要列出合法参数名，实际=" + message);
        verify(connections, never()).listInstances(
                any(InfrastructureConnectionInstanceQuery.class), any(), any());
    }

    @Test
    void explicitPageSizeAboveLimitIsClampedBeforeItReachesTheService() {
        when(connections.listInstances(any(InfrastructureConnectionInstanceQuery.class), any(), any()))
                .thenReturn(new InfrastructureConnectionInstanceListVO(
                        Collections.emptyList(), 0L, 0L, "snap", false, null,
                        Collections.emptyList(), Collections.emptyList()));

        invoker.invoke(principal("infra:connection:view"), "infra_connections", "instances",
                args("pageSize", 500));

        ArgumentCaptor<InfrastructureConnectionInstanceQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionInstanceQuery.class);
        verify(connections).listInstances(captor.capture(), any(), any());
        assertEquals(100, captor.getValue().getPageSize(),
                "显式 pageSize=500 必须收敛到 100：否则调用方看到 500 却只回 100 条");
    }

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}

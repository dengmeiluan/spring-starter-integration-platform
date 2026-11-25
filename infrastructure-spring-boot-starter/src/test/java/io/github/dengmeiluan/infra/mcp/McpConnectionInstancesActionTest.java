package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连接中心「实例聚合」动作的契约（2026-11-25）。
 *
 * <p>页面（REST /connections/instances）与 Agent（MCP infra_connections.instances）必须是
 * 同一条能力：用户在页面上问「这条连接下有哪些配置」，Agent 也要回答得出。本测试钉住
 * 两件：动作已在工具册登记（否则 Agent 只会收到 -32602）；工具级 readOnly 声明与会
 * 写动作共存的真实形态不被误改（实例专线只读由调用分支保证，不靠工具级标签）。</p>
 */
class McpConnectionInstancesActionTest {

    @Test
    void instancesActionIsRegisteredAsReadOnly() {
        McpToolRegistry registry = new McpToolRegistry();
        McpToolDefinition connections = null;
        for (McpToolDefinition definition : registry.listDefinitions()) {
            if ("infra_connections".equals(definition.getName())) {
                connections = definition;
                break;
            }
        }
        assertTrue(connections != null, "infra_connections 工具必须存在");
        assertTrue(connections.getActions().contains("instances"),
                "infra_connections 必须声明 instances 动作，否则 Agent 侧 -32602：" + connections.getActions());
        // readOnly 是**工具级**声明，infra_connections 同时含 refresh/dbx-config 等写/导出
        // 动作，整工具不能标只读；实例动作只读由调用分支只调 listInstances 保证。
        assertTrue(!connections.isReadOnly(),
                "infra_connections 含写动作（refresh），整工具不得标 readOnly——标了就是谎报");
        List<String> expectedReadOnly = Arrays.asList("list", "instances", "get");
        for (String action : expectedReadOnly) {
            assertTrue(connections.getActions().contains(action), "只读骨架动作缺失：" + action);
        }
    }
}
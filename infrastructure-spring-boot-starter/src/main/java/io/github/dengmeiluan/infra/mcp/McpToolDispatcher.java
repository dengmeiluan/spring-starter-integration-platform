package io.github.dengmeiluan.infra.mcp;

import java.util.Map;

/** MCP 工具派发口。实现类把 (tool, action, arguments) 映射到后端服务调用。 */
public interface McpToolDispatcher {

    Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments);
}

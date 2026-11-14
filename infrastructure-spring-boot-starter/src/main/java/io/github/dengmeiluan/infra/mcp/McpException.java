package io.github.dengmeiluan.infra.mcp;

/** MCP/JSON-RPC 错误：携带协议错误码（-32xxx 语义见构造工厂）。 */
public class McpException extends RuntimeException {

    private final int code;

    public McpException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static McpException unauthorized() {
        return new McpException(-32001, "UNAUTHORIZED: 缺少或无效的 MCP 访问令牌");
    }

    public static McpException forbidden(String message) {
        return new McpException(-32003, "FORBIDDEN: " + message);
    }

    public static McpException toolNotFound(String tool) {
        return new McpException(-32601, "TOOL_NOT_FOUND: " + tool);
    }

    public static McpException actionUnsupported(String tool, String action) {
        return new McpException(-32602, "ACTION_UNSUPPORTED: " + tool + "." + action);
    }

    public static McpException invalidParams(String message) {
        return new McpException(-32602, "INVALID_PARAMS: " + message);
    }

    public static McpException internal(String message) {
        return new McpException(-32603, "INTERNAL_ERROR: " + message);
    }
}

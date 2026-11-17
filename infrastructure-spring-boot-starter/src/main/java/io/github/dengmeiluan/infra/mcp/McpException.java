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

    /**
     * 资源不存在（P3 新增，MCP 规范预留的 -32002）。
     *
     * <p>为什么与 -32602 INVALID_PARAMS 分开：客户端对两者的反应不同——
     * 参数非法意味着「改参数再试」，资源不存在意味着「这个 URI 根本不该请求」
     * （通常是模板拼错或引用了已被删除的连接）。合成一个码会让客户端反复重试一个
     * 永远不存在的地址。
     */
    public static McpException resourceNotFound(String uri) {
        return new McpException(-32002, "RESOURCE_NOT_FOUND: " + uri);
    }

    public static McpException promptNotFound(String name) {
        return new McpException(-32602, "PROMPT_NOT_FOUND: " + name);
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

    /**
     * 配额/限流超限（P1 新增）。
     *
     * <p><b>为什么单列一个码而不是复用 -32003 FORBIDDEN</b>：两者对客户端的含义完全不同——
     * 403 是「你这把 key 永远做不了这件事」（改参数无用），429 是「过 X 秒再来」。
     * 用同一个码会让 MCP 客户端把可重试的限流当成永久拒绝，直接放弃该工具。
     *
     * <p>{@link #RATE_LIMITED_CODE} 与其它 {@code -32xxx} 不冲突（MCP 规范里 -32000..-32099
     * 属于「服务端自定义错误」区间）。{@link McpController} 据此把 HTTP 状态落成 429 +
     * {@code Retry-After}，其余错误仍走 200 + JSON-RPC error。
     */
    public static final int RATE_LIMITED_CODE = -32029;

    /** 限流时的 Retry-After 秒数；0 = 不适用。 */
    private int retryAfterSeconds;
    /** 429 的细分稳定码（MCP_RATE_LIMITED / MCP_DAILY_QUOTA_EXCEEDED / MCP_MONTHLY_QUOTA_EXCEEDED）。 */
    private String quotaCode;

    public static McpException rateLimited(String quotaCode, String message, int retryAfterSeconds) {
        McpException exception = new McpException(RATE_LIMITED_CODE, message);
        exception.retryAfterSeconds = Math.max(1, retryAfterSeconds);
        exception.quotaCode = quotaCode;
        return exception;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public String getQuotaCode() {
        return quotaCode;
    }
}

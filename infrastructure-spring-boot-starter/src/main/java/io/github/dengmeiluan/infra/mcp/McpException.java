package io.github.dengmeiluan.infra.mcp;

import java.util.Map;

/** MCP/JSON-RPC 错误：携带协议错误码（-32xxx 语义见构造工厂）。 */
public class McpException extends RuntimeException {

    private final int code;
    /**
     * 结构化补充（2026-11-25）：JSON-RPC 规范允许 error.data。给客户端**机读**字段，
     * 不再要求从中文 message 里正则抠 taskId（实测确有客户端这么做，且解析一改就断）。
     */
    private final Map<String, Object> data;

    public McpException(int code, String message) {
        this(code, message, null);
    }

    public McpException(int code, String message, Map<String, Object> data) {
        super(message);
        this.code = code;
        this.data = data;
    }

    public int getCode() {
        return code;
    }

    /** null = 无结构化补充（绝大多数错误）；非空对象原样进 error.data。 */
    public Map<String, Object> getData() {
        return data;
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

    /**
     * 2026-11-23：MCP 工具调用 2 秒预算。超时返回明确的可行动错误，而不是让客户端
     * 无限等——外部 AI 客户端把「无响应」当作服务消失，会重试并放大数据面压力。
     */
    public static McpException toolTimeout(String tool, String action) {
        return timeout(tool + ":" + action);
    }

    /** 通用 2 秒预算超时（resources/read 等非 tools/call 面同用）。 */
    public static McpException timeout(String label) {
        return new McpException(-32603,
                "TOOL_TIMEOUT: " + label
                        + " 超过 2 秒预算；请缩小 pageSize/增加筛选条件，或稍后重试（服务端已取消本次执行）");
    }

    /**
     * 客户端取消（2026-11-23 v3.3）：{@code notifications/cancelled} 命中在飞请求后，
     * 工作线程被中断并以本错误结束——调用方看到的终态是「已取消」，不是「服务端故障」。
     */
    public static McpException cancelled(String label) {
        return new McpException(-32800,
                "REQUEST_CANCELLED: " + label
                        + " 已被客户端取消（notifications/cancelled），服务端已中断本次执行"
                        + "——不再占用数据面连接；需要结果请重新发起");
    }

    /**
     * 软预算超时转异步续传（2026-11-23 v3.3）。
     *
     * <p>为什么不是直接失败：真实的大表统计 / 全分区扫描 > 2s 是常态，一刀切 timeout
     * 会让 agent 得不到任何结果，也会让服务端白跑一遍。这里返回**可续传的 taskId**，
     * 后台工作继续，最长 {@code hardCeilingMs} 后被强制掐断（防影响生产中间件）。
     */
    public static McpException asyncAccepted(String label, String requestId, long hardCeilingMs) {
        java.util.LinkedHashMap<String, Object> data = new java.util.LinkedHashMap<String, Object>();
        data.put("asyncAccepted", Boolean.TRUE);
        data.put("taskId", requestId);
        data.put("resumeMethod", "tasks/get");
        data.put("hardCeilingMs", Long.valueOf(hardCeilingMs));
        return new McpException(-32004,
                "ASYNC_ACCEPTED: " + label + " 超过 2 秒软预算，已转为异步执行"
                        + "（taskId=" + (requestId == null ? "unknown" : requestId) + "）。"
                        + "可用 notifications/cancelled(requestId) 随时取消；"
                        + "服务端最长执行 " + (hardCeilingMs / 1000L) + " 秒后强制中断，"
                        + "不会无限占用生产连接。", data);
    }

    public static McpException actionUnsupported(String tool, String action) {
        String suggestion = closestAction(tool, action);
        return new McpException(-32602, "ACTION_UNSUPPORTED: " + tool + "." + action
                + (suggestion == null ? "" : "; didYouMean=" + suggestion));
    }

    private static final class ActionDirectoryHolder {
        private static final McpToolRegistry REGISTRY = new McpToolRegistry();
    }

    private static String closestAction(String tool, String action) {
        if (action == null) return null;
        McpToolDefinition definition = ActionDirectoryHolder.REGISTRY.find(tool);
        if (definition == null) return null;
        String best = null;
        int distance = Integer.MAX_VALUE;
        for (String candidate : definition.getActions()) {
            int d = editDistance(action.toLowerCase(java.util.Locale.ROOT), candidate.toLowerCase(java.util.Locale.ROOT));
            if (d < distance) { distance = d; best = candidate; }
        }
        return distance <= Math.max(2, action.length() / 2) ? best : null;
    }

    private static int editDistance(String left, String right) {
        int[] row = new int[right.length() + 1];
        for (int i = 0; i <= right.length(); i++) row[i] = i;
        for (int i = 1; i <= left.length(); i++) {
            int diagonal = row[0]; row[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int prior = row[j];
                row[j] = Math.min(Math.min(row[j] + 1, row[j - 1] + 1),
                        diagonal + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1));
                diagonal = prior;
            }
        }
        return row[right.length()];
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

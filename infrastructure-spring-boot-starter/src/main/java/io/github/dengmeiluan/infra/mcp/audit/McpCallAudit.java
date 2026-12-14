package io.github.dengmeiluan.infra.mcp.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条 MCP 调用审计（字段一一对应 {@code .recon/mcp-alignment.md} §C.5）。
 *
 * <p><b>为什么是独立记录而不是复用 key 记录上的 {@code recentCalls}</b>：
 * P1 的 {@code recentCalls} 只是「每把 key 最近 100 条」的预览尾巴，挂在 key 文档里。
 * 它有两个做不到的事：① {@code initialize}/{@code ping}/{@code tools/list} 这类没有 key
 * 归属的调用无处可放；② key 被删除/轮换后尾巴跟着走。审计是**事实账本**，必须独立成表，
 * 且保留期由 prune 管，而不是被「最近 100 条」这种环形缓冲悄悄截断。
 *
 * <p>字段口径（§C.5）刻意保留：{@code method / tool / at / ok / ms / requestId / ip /
 * remoteIp / ua / http / origin / transport / keyId / keyName}。
 * {@code tool} 为空时回填 {@code method}——列表页要能「按工具筛选」，
 * 而 {@code initialize} 这类调用没有工具名，留空会让它们在任何筛选下都消失。
 *
 * <p>{@code billable} 是本仓在 §C.5 之外显式加的一列：§8.2 的计量口径是
 * 「{@code tools/call} + {@code resources/read} 计费，列表不计」。字段里如果不记这一位，
 * 「这条调用为什么没吃配额」就只能靠 method 字符串在面板侧硬编码推断——那是把契约
 * 复制到前端。这里由服务端落定，面板直接读。
 *
 * <p>纯 POJO，无 Spring 依赖：{@link InMemoryMcpCallAuditStore} 与
 * {@link JdbcMcpCallAuditStore} 都直接持有它，也便于测试逐字段断言。
 */
public class McpCallAudit {

    /** JSON-RPC 方法名（{@code tools/call} / {@code resources/read} / {@code initialize} …）。 */
    private String method;
    /** 工具名；非工具调用时回填 {@link #method}（见类注释）。 */
    private String tool;
    /** 动作名（如 list / search / get）；非 tools/call 时可为空。 */
    private String action;
    /** 发生时刻（epoch millis）。 */
    private long at;
    private boolean ok;
    /** 耗时毫秒。 */
    private long ms;
    /** 是否计入配额（§8.2 计量口径）。 */
    private boolean billable;
    private String requestId;
    /** 客户端 IP：优先 {@code X-Forwarded-For} 首跳。 */
    private String ip;
    /** 直连对端地址（{@code HttpServletRequest#getRemoteAddr}），与 {@link #ip} 并存。 */
    private String remoteIp;
    private String ua;
    /** {@code METHOD /path}（如 {@code POST /mcp}）。 */
    private String http;
    private String origin;
    private String transport;
    /** store key 主键；yml bootstrap key 为 null。 */
    private String keyId;
    private String keyName;
    /**
     * 调用时刻该 key 的凭据口径快照（2026-11-20，wire 名如 {@code endpoint}）。
     * 口径可原地改（PUT /keys/{id}），复盘「这批调用当时看得到多深」只能信快照——
     * key 当前档会随时间漂移。yml key 记其装配口径；存量留档（升级前）为 null——
     * null 是「当时没记」，不是「full」。
     */
    private String credentialScope;
    /**
     * 本次 {@code tools/call} 的参数 JSON 串（脱敏 + 截断后的形态，见
     * {@link McpCallAuditRecorder#argsDigest}）。非 tools/call 调用与升级前的存量
     * 留档为 null——null 是「这次没有（或当时没记）」，不是「空参数」。
     */
    private String argsDigest;

    public McpCallAudit() {
    }

    /**
     * 面板 / 接口形状。
     *
     * <p>字段名用 camelCase（与 §C.5 一致），不是列名——列名只属于 JDBC 实现，
     * 换存储不该改变对外 JSON。
     */
    public Map<String, Object> toMap() {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("method", method);
        row.put("tool", tool == null || tool.isEmpty() ? method : tool);
        if (action != null && !action.isEmpty()) {
            row.put("action", action);
        }
        row.put("at", Long.valueOf(at));
        row.put("ok", Boolean.valueOf(ok));
        row.put("ms", Long.valueOf(ms));
        row.put("billable", Boolean.valueOf(billable));
        row.put("requestId", requestId);
        row.put("ip", ip);
        row.put("remoteIp", remoteIp);
        row.put("ua", ua);
        row.put("http", http);
        row.put("origin", origin);
        row.put("transport", transport);
        row.put("keyId", keyId);
        row.put("keyName", keyName);
        row.put("credentialScope", credentialScope);
        row.put("argsDigest", argsDigest);
        return row;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getTool() {
        return tool;
    }

    public void setTool(String tool) {
        this.tool = tool;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public long getAt() {
        return at;
    }

    public void setAt(long at) {
        this.at = at;
    }

    public boolean isOk() {
        return ok;
    }

    public void setOk(boolean ok) {
        this.ok = ok;
    }

    public long getMs() {
        return ms;
    }

    public void setMs(long ms) {
        this.ms = ms;
    }

    public boolean isBillable() {
        return billable;
    }

    public void setBillable(boolean billable) {
        this.billable = billable;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public String getRemoteIp() {
        return remoteIp;
    }

    public void setRemoteIp(String remoteIp) {
        this.remoteIp = remoteIp;
    }

    public String getUa() {
        return ua;
    }

    public void setUa(String ua) {
        this.ua = ua;
    }

    public String getHttp() {
        return http;
    }

    public void setHttp(String http) {
        this.http = http;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public String getKeyId() {
        return keyId;
    }

    public void setKeyId(String keyId) {
        this.keyId = keyId;
    }

    public String getKeyName() {
        return keyName;
    }

    public void setKeyName(String keyName) {
        this.keyName = keyName;
    }

    public String getCredentialScope() {
        return credentialScope;
    }

    public void setCredentialScope(String credentialScope) {
        this.credentialScope = credentialScope;
    }

    public String getArgsDigest() {
        return argsDigest;
    }

    public void setArgsDigest(String argsDigest) {
        this.argsDigest = argsDigest;
    }
}

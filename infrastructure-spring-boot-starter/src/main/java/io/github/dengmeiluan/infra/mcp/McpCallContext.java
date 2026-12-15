package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;

/**
 * 一次 MCP 请求的传输层事实（已从 {@code HttpServletRequest} 抽出来）。
 *
 * <p><b>为什么要在 handler 参数里传一个对象，而不是直接传 Servlet 请求</b>：
 * {@code McpJsonRpcHandler} 的定位是「不依赖 Spring 的纯协议层」（见其类注释），
 * 单测直接 new 出来跑。把 {@code HttpServletRequest} 塞进去，这一层就只能靠
 * MockHttpServletRequest 测了。这里只搬运 handler 真正会用的七个字符串，
 * 协议的输入输出仍然与容器无关。
 *
 * <h3>X-Request-Id 的三处一致性（P2 硬要求）</h3>
 * 客户端传了就用客户端那个（便于跨系统串联 trace），没传就生成一个；
 * <b>同一个值必须同时出现在</b>：① 响应头 {@code X-Request-Id}、② 审计记录
 * {@code requestId} 列、③ {@code [mcp-call]}/{@code [mcp-denied]} 日志行。
 * 三者对不上时，「用户拿着一次失败请求的 id 来找你」这件事就无从查起——
 * 而这正是审计存在的唯一理由。
 *
 * <p>{@code ip} 与 {@code remoteIp} 是两个字段而不是一个：{@code ip} 取
 * {@code X-Forwarded-For} 首跳（客户端真实地址），{@code remoteIp} 取直连对端地址
 * （网关/负载均衡）。只留一个的话，判断「是不是有人在伪造 XFF」就没有对照物了。
 */
public class McpCallContext {

    /** 请求头名；响应回写用同一个名字。 */
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** 精简面开关：{@code ?surface=compact} 或请求头 {@code X-MCP-Surface: compact}。 */
    public static final String SURFACE_HEADER = "X-MCP-Surface";
    public static final String COMPACT_TEXT_HEADER = "X-MCP-Compact-Text";

    private static final ThreadLocal<McpCallContext> CURRENT = new ThreadLocal<McpCallContext>();

    private String requestId;
    private String ip;
    private String remoteIp;
    private String ua;
    private String http;
    private String origin;
    private String transport = "streamable-http";
    /** discovery 的精简面：只保留工具面（GUI 客户端的人不想要一屏资源/提示词）。 */
    private boolean compact;
    /** Tool-result content text may summarize validated structuredContent when explicitly requested. */
    private boolean compactText;
    /** 当前请求是否经由可信反代接入（用于决定是否可采信 XFF 首跳）。 */
    private boolean viaTrustedProxy;
    /** 认证通过后的 MCP Key ID（bootstrap yml key 时可为 null）。 */
    private String actorKeyId;
    /** 认证通过后的 MCP Key 名称（用于安全审计还原真实操作者）。 */
    private String actorKeyName;

    public McpCallContext() {
    }

    /** 当前线程绑定的 MCP 传输层上下文（供 invoker 读取调用方 IP 等安全事实，测试未绑定时为 null）。 */
    public static McpCallContext current() {
        return CURRENT.get();
    }

    /** 绑定当前线程上下文并返回先前值，调用方必须在 {@code finally} 中用 {@link #restore} 归还。 */
    public static McpCallContext enter(McpCallContext context) {
        McpCallContext previous = CURRENT.get();
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
        }
        return previous;
    }

    public static void restore(McpCallContext previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    /**
     * 按宿主 {@code trustForwardedFor} 策略解析调用方有效 IP：
     * 仅当 {@code trustForwardedFor} 为真且经由可信反代（{@code viaTrustedProxy}）时才采信解析出的
     * {@code ip}（若畸形 XFF 导致 {@code ip == null} 则按 fail-closed 返回 null，绝不回落到 {@code remoteIp}）；
     * 否则只认 TCP 直连 {@code remoteIp}（防伪造 X-Forwarded-For）。
     */
    public String effectiveClientIp(boolean trustForwardedFor) {
        if (trustForwardedFor && viaTrustedProxy) {
            return ip != null && !ip.isEmpty() ? ip : null;
        }
        return remoteIp != null && !remoteIp.isEmpty() ? remoteIp : null;
    }

    /** 从 Servlet 请求抽取（默认仅信任本机环回反代的抗伪造 IP 解析）。 */
    public static McpCallContext of(HttpServletRequest request) {
        return of(request, TrustedClientIpResolver.defaultLocalProxy());
    }

    /** 从 Servlet 请求抽取（使用指定 {@link TrustedClientIpResolver} 从右向左解析可信来源 IP）。 */
    public static McpCallContext of(HttpServletRequest request, TrustedClientIpResolver resolver) {
        McpCallContext context = new McpCallContext();
        if (request == null) {
            return context;
        }
        TrustedClientIpResolver effectiveResolver = resolver == null
                ? TrustedClientIpResolver.defaultLocalProxy() : resolver;
        TrustedClientIpResolver.ResolvedClientIp resolved = effectiveResolver.resolve(request);
        context.requestId = trimToNull(request.getHeader(REQUEST_ID_HEADER));
        context.remoteIp = trimToNull(resolved.getRemoteIp());
        context.ip = trimToNull(resolved.getClientIp());
        context.viaTrustedProxy = resolved.isViaTrustedProxy();
        context.ua = trimToNull(request.getHeader("User-Agent"));
        context.origin = trimToNull(request.getHeader("Origin"));
        context.http = request.getMethod() + " " + request.getRequestURI();
        context.compact = isCompact(request.getParameter("surface"),
                request.getHeader(SURFACE_HEADER));
        context.compactText = isCompactText(request.getHeader(COMPACT_TEXT_HEADER));
        return context;
    }

    /**
     * 「客户端给了就用、没给就生成」的唯一实现。
     *
     * <p>长度夹到 128：{@code X-Request-Id} 是外部可控的输入，直接落库/落日志时
     * 超长值会把审计行撑爆（也给了日志注入的余地）。
     */
    public String ensureRequestId() {
        if (requestId == null || requestId.isEmpty()) {
            requestId = UUID.randomUUID().toString();
        }
        return requestId;
    }

    static boolean isCompact(String surfaceParam, String surfaceHeader) {
        return "compact".equalsIgnoreCase(trimToNull(surfaceParam))
                || "compact".equalsIgnoreCase(trimToNull(surfaceHeader));
    }

    static boolean isCompactText(String header) {
        return "true".equalsIgnoreCase(trimToNull(header));
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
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

    public boolean isCompact() {
        return compact;
    }

    public void setCompact(boolean compact) {
        this.compact = compact;
    }

    public boolean isCompactText() {
        return compactText;
    }

    public void setCompactText(boolean compactText) {
        this.compactText = compactText;
    }

    public boolean isViaTrustedProxy() {
        return viaTrustedProxy;
    }

    public void setViaTrustedProxy(boolean viaTrustedProxy) {
        this.viaTrustedProxy = viaTrustedProxy;
    }

    public String getActorKeyId() {
        return actorKeyId;
    }

    public void setActorKeyId(String actorKeyId) {
        this.actorKeyId = actorKeyId;
    }

    public String getActorKeyName() {
        return actorKeyName;
    }

    public void setActorKeyName(String actorKeyName) {
        this.actorKeyName = actorKeyName;
    }
}

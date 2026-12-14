package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP streamable-HTTP 端点。POST 承载 JSON-RPC；GET 返回**服务卡**（P3）。
 * 认证在 handler 内按请求头 Bearer 校验（非 Spring Security 会话）。
 *
 * <p><b>刻意不用 @RestController/@Controller 构造型</b>：构造型会让组件扫描无条件注册本类，
 * 导致 infrastructure.mcp.enabled=false 的宿主/测试上下文里 McpController 被扫到却拿不到
 * McpJsonRpcHandler 而启动失败（实测 8 个 config 测试红）。改为类级 @RequestMapping +
 * @ResponseBody（非构造型，不被扫描），仅由 InfrastructureMcpAutoConfiguration 的 @Bean 在
 * 开关开启时注册；Spring MVC 的 AbstractHandlerMethodMapping 依据类级 @RequestMapping 仍能
 * 把它识别为 handler。请求映射/JSON 序列化行为不变。
 *
 * <h3>P2：X-Request-Id 三处一致</h3>
 * 客户端传了就用、没传就生成，然后**必须**回写到响应头（见 {@link McpCallContext}）。
 * 响应头 + 审计记录 + {@code [mcp-call]}/{@code [mcp-denied]} 日志三处同源，
 * 「用户拿着一个 id 来问这次请求怎么了」才有答案。
 *
 * <h3>P3：GET /mcp 是服务卡；{@code Accept: text/event-stream} 不做 SSE</h3>
 * 发现信息从 P1 的三字段升级成完整服务卡（协议/能力/工具/资源/模板/提示词/推荐工具）。
 * 参考实现在 {@code Accept: text/event-stream} 时自动切 SSE 推送，本仓**不做**：
 * 本端点是无状态的 request/response，没有任何服务端推送（{@code resources.subscribe=false}），
 * 开一条 SSE 通道只会让客户端以为「有事件会来」而一直挂着等。
 * 响应仍是 JSON，{@code transport} 如实报 {@code streamable-http}。
 */
@RequestMapping
@ResponseBody
public class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);
    private static final String ATTR_REQUEST_ID = McpController.class.getName() + ".requestId";

    private final McpJsonRpcHandler handler;
    /** 实际端点路径（来自 infrastructure.mcp.path）——发现文档必须如实回报，不能写死。 */
    private final String endpointPath;
    private final McpProperties properties;
    /** 可为 null（未装配审计时仍要能出服务卡）。 */
    private final McpCallAuditRecorder auditRecorder;
    private volatile McpIpAllowlistGuard ipAllowlistGuard;
    private volatile InfraSecurityAuditService securityAuditService;

    public McpController(McpJsonRpcHandler handler, String endpointPath) {
        this(handler, endpointPath, null, null, null, null);
    }

    public McpController(McpJsonRpcHandler handler,
                         @Value("${infrastructure.mcp.path:/mcp}") String endpointPath,
                         McpProperties properties,
                         McpCallAuditRecorder auditRecorder) {
        this(handler, endpointPath, properties, auditRecorder, null, null);
    }

    public McpController(McpJsonRpcHandler handler,
                         @Value("${infrastructure.mcp.path:/mcp}") String endpointPath,
                         McpProperties properties,
                         McpCallAuditRecorder auditRecorder,
                         McpIpAllowlistGuard ipAllowlistGuard,
                         InfraSecurityAuditService securityAuditService) {
        this.handler = handler;
        this.endpointPath = endpointPath;
        this.properties = properties;
        this.auditRecorder = auditRecorder;
        this.ipAllowlistGuard = ipAllowlistGuard != null
                ? ipAllowlistGuard
                : (properties == null ? null : new McpIpAllowlistGuard(properties));
        this.securityAuditService = securityAuditService;
    }

    @Autowired(required = false)
    public void setIpAllowlistGuard(McpIpAllowlistGuard ipAllowlistGuard) {
        if (ipAllowlistGuard != null) {
            this.ipAllowlistGuard = ipAllowlistGuard;
        }
    }

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    /**
     * POST 承载 JSON-RPC。2025-03-26 起体可为**批量数组**：单条 → 响应对象，
     * 批量 → 响应数组（{@code ResponseEntity<Object>} 按 Jackson 运行期类型序列化），
     * 单条/纯通知批量的 null → 202（无响应体）。
     *
     * <p>批量响应恒 200：批内某项配额超限时，错误落在该项的 JSON-RPC error
     * （含 retryAfter 数据）里——一个批里可能有多项各自不同的超限，HTTP 层只能给
     * 一个状态码与一个 Retry-After，用它覆盖整批反而误导客户端把**其它成功项**也重试。
     * HTTP 429 升格仍保留给单条请求（那里一对一，语义精确）。
     */
    /** 兼容既有 3 参直接调用（从 request 自动回读 X-Mcp-Token / X-Infra-Mcp-Key）。 */
    public ResponseEntity<Object> handle(String body, String authorization, HttpServletRequest request) {
        return handle(body, authorization,
                request == null ? null : request.getHeader("X-Mcp-Token"),
                request == null ? null : request.getHeader("X-Infra-Mcp-Key"),
                request);
    }

    @PostMapping(value = "${infrastructure.mcp.path:/mcp}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> handle(
            @RequestBody(required = false) String body,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "X-Mcp-Token", required = false) String xMcpToken,
            @RequestHeader(value = "X-Infra-Mcp-Key", required = false) String xInfraMcpKey,
            HttpServletRequest request) {
        McpIpAllowlistGuard effectiveGuard = this.ipAllowlistGuard;
        McpCallContext context = effectiveGuard != null
                ? McpCallContext.of(request, effectiveGuard.getClientIpResolver())
                : McpCallContext.of(request);
        String requestId = context.ensureRequestId();
        if (request != null) {
            request.setAttribute(ATTR_REQUEST_ID, requestId);
        }
        if (effectiveGuard != null) {
            McpIpAllowlistGuard.Decision decision = effectiveGuard.evaluate(request);
            if (!decision.allowed) {
                String method = request != null && request.getMethod() != null ? request.getMethod() : "POST";
                recordIpDenial(request, context, requestId, method, decision);
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .cacheControl(CacheControl.noStore())
                        .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body((Object) ipDeniedBody());
            }
        }
        if (!isOriginAllowed(request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body((Object) originDeniedBody(request == null ? null : request.getHeader("Origin")));
        }
        String effectiveAuth = resolveAuthorization(authorization, xMcpToken, xInfraMcpKey, request);
        Object response;
        try {
            response = handler.handle(body, effectiveAuth, context);
        } catch (RuntimeException ex) {
            if (isClientDisconnect(ex) || Thread.currentThread().isInterrupted()) {
                InfrastructureCancelContext.cancelByRequestId(requestId, "http-client-disconnect");
            }
            throw ex;
        }
        if (Thread.currentThread().isInterrupted()) {
            InfrastructureCancelContext.cancelByRequestId(requestId, "http-request-interrupted");
        }
        String protocolVersion = resolveProtocolVersion(request, response);
        if (response == null) {
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .header("MCP-Protocol-Version", protocolVersion)
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .build();
        }
        if (response instanceof Map && isRateLimited((Map<String, Object>) response)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(retryAfterSeconds((Map<String, Object>) response)))
                    .header("MCP-Protocol-Version", protocolVersion)
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .body(response);
        }
        return ResponseEntity.ok()
                .header("MCP-Protocol-Version", protocolVersion)
                .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                .body(response);
    }

    /** 兼容既有 4 参直接调用。 */
    public ResponseEntity<Map<String, Object>> discovery(
            String authorization, String surfaceHeader, String surfaceParam, HttpServletRequest request) {
        return discovery(authorization,
                request == null ? null : request.getHeader("X-Mcp-Token"),
                request == null ? null : request.getHeader("X-Infra-Mcp-Key"),
                surfaceHeader, surfaceParam, request);
    }

    /**
     * 服务卡（GET /mcp）。
     * Streamable HTTP 2025-06-18 合规：若客户端仅请求 {@code Accept: text/event-stream}（不含 application/json 或 *&#47;*），
     * 显式返回 {@code 405 Method Not Allowed}（Allow: POST, DELETE, GET），避免客户端把 JSON 服务卡误作 SSE 流挂死。
     */
    @GetMapping(value = "${infrastructure.mcp.path:/mcp}")
    public ResponseEntity<Map<String, Object>> discovery(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "X-Mcp-Token", required = false) String xMcpToken,
            @RequestHeader(value = "X-Infra-Mcp-Key", required = false) String xInfraMcpKey,
            @RequestHeader(value = "X-MCP-Surface", required = false) String surfaceHeader,
            @RequestParam(value = "surface", required = false) String surfaceParam,
            HttpServletRequest request) {
        McpIpAllowlistGuard effectiveGuard = this.ipAllowlistGuard;
        McpCallContext context = effectiveGuard != null
                ? McpCallContext.of(request, effectiveGuard.getClientIpResolver())
                : McpCallContext.of(request);
        context.setCompact(McpCallContext.isCompact(surfaceParam, surfaceHeader));
        String requestId = context.ensureRequestId();
        if (request != null) {
            request.setAttribute(ATTR_REQUEST_ID, requestId);
        }
        if (effectiveGuard != null) {
            McpIpAllowlistGuard.Decision decision = effectiveGuard.evaluate(request);
            if (!decision.allowed) {
                String method = request != null && request.getMethod() != null ? request.getMethod() : "GET";
                recordIpDenial(request, context, requestId, method, decision);
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .cacheControl(CacheControl.noStore())
                        .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(ipDeniedBody());
            }
        }
        if (!isOriginAllowed(request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(originDeniedBody(request == null ? null : request.getHeader("Origin")));
        }
        if (isSseOnlyAccept(request)) {
            return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                    .header("Allow", "POST, DELETE, GET")
                    .header("MCP-Protocol-Version", resolveProtocolVersion(request, null))
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .build();
        }

        String effectiveAuth = resolveAuthorization(authorization, xMcpToken, xInfraMcpKey, request);
        McpPrincipal principal = null;
        if (properties != null) {
            principal = handler.authenticateForDiscovery(effectiveAuth);
        }
        Map<String, Object> card = McpServerCard.build(properties, handler.getRegistry(), principal,
                context.isCompact(), endpointPath);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                .header("MCP-Protocol-Version", resolveProtocolVersion(request, null))
                .header("Cache-Control", "private, max-age=" + (McpProtocol.TTL_MS / 1000L))
                .body(card);
    }

    /** Streamable HTTP 2025-06-18 会话终止端点（无状态服务幂等返回 204 No Content）。 */
    @DeleteMapping(value = "${infrastructure.mcp.path:/mcp}")
    public ResponseEntity<Void> deleteSession(HttpServletRequest request) {
        McpIpAllowlistGuard effectiveGuard = this.ipAllowlistGuard;
        McpCallContext context = effectiveGuard != null
                ? McpCallContext.of(request, effectiveGuard.getClientIpResolver())
                : McpCallContext.of(request);
        String requestId = context.ensureRequestId();
        if (effectiveGuard != null) {
            McpIpAllowlistGuard.Decision decision = effectiveGuard.evaluate(request);
            if (!decision.allowed) {
                recordIpDenial(request, context, requestId, "DELETE", decision);
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                        .build();
            }
        }
        if (!isOriginAllowed(request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                    .build();
        }
        return ResponseEntity.noContent()
                .header(McpCallContext.REQUEST_ID_HEADER, requestId)
                .header("MCP-Protocol-Version", resolveProtocolVersion(request, null))
                .build();
    }

    private static String resolveAuthorization(String authorization, String xMcpToken,
                                               String xInfraMcpKey, HttpServletRequest request) {
        if (authorization != null && !authorization.trim().isEmpty()) {
            return authorization;
        }
        String token = firstNonBlank(xMcpToken,
                request == null ? null : request.getHeader("X-Mcp-Token"),
                xInfraMcpKey,
                request == null ? null : request.getHeader("X-Infra-Mcp-Key"));
        if (token == null) {
            return null;
        }
        return token.regionMatches(true, 0, "Bearer ", 0, 7) ? token : "Bearer " + token;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }

    private static boolean isSseOnlyAccept(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String accept = request.getHeader("Accept");
        if (accept == null || accept.trim().isEmpty()) {
            return false;
        }
        String lower = accept.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("text/event-stream")
                && !lower.contains("application/json")
                && !lower.contains("*/*");
    }

    private boolean isOriginAllowed(HttpServletRequest request) {
        if (request == null) {
            return true;
        }
        String origin = request.getHeader("Origin");
        if (origin == null || origin.trim().isEmpty()) {
            return true;
        }
        String trimmed = origin.trim();
        if (properties != null && properties.getAllowedOrigins() != null) {
            for (String allowed : properties.getAllowedOrigins()) {
                if (allowed != null && ("*".equals(allowed.trim())
                        || trimmed.equalsIgnoreCase(allowed.trim()))) {
                    return true;
                }
            }
        }
        try {
            java.net.URI uri = java.net.URI.create(trimmed);
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            String serverName = request.getServerName();
            if (serverName != null && host.equalsIgnoreCase(serverName)) {
                return true;
            }
            return "localhost".equalsIgnoreCase(host)
                    || "127.0.0.1".equals(host)
                    || "::1".equals(host)
                    || "[::1]".equals(host);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static Map<String, Object> originDeniedBody(String origin) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("errorCode", "ORIGIN_FORBIDDEN");
        if (origin != null) {
            data.put("origin", origin);
        }
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", Integer.valueOf(-32003));
        error.put("message", "ORIGIN_FORBIDDEN: Origin 不在允许列表内");
        error.put("data", data);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("jsonrpc", "2.0");
        body.put("id", null);
        body.put("error", error);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static String resolveProtocolVersion(HttpServletRequest request, Object response) {
        if (response instanceof Map) {
            Object res = ((Map<String, Object>) response).get("result");
            if (res instanceof Map) {
                Object pv = ((Map<String, Object>) res).get("protocolVersion");
                if (pv instanceof String && McpProtocol.isSupported((String) pv)) {
                    return (String) pv;
                }
            }
        }
        if (request != null) {
            String header = request.getHeader("MCP-Protocol-Version");
            if (header != null && McpProtocol.isSupported(header)) {
                return header.trim();
            }
        }
        return McpProtocol.BASELINE;
    }

    /**
     * 客户端 HTTP 断连（broken pipe / ClientAbortException）时立即取消绑定的底层 CancelToken，
     * 触发 JDBC Statement.cancel() / HttpURLConnection.disconnect()，杜绝断连后孤儿查询。
     */
    @ExceptionHandler(IOException.class)
    public void onClientIoDisconnect(IOException ex, HttpServletRequest request) {
        Object attr = request == null ? null : request.getAttribute(ATTR_REQUEST_ID);
        if (attr instanceof String && !((String) attr).isEmpty()) {
            InfrastructureCancelContext.cancelByRequestId((String) attr, "http-client-disconnect");
        }
    }

    private static boolean isClientDisconnect(Throwable throwable) {
        Throwable cursor = throwable;
        for (int depth = 0; cursor != null && depth < 12; depth++) {
            if (cursor instanceof IOException) {
                return true;
            }
            String name = cursor.getClass().getSimpleName();
            if (name.contains("ClientAbort") || name.contains("EOFException")) {
                return true;
            }
            String message = cursor.getMessage();
            if (message != null && (message.contains("Broken pipe")
                    || message.contains("Connection reset")
                    || message.contains("An established connection was aborted"))) {
                return true;
            }
            if (cursor.getCause() == cursor) {
                break;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void recordIpDenial(HttpServletRequest request,
                                McpCallContext context,
                                String requestId,
                                String method,
                                McpIpAllowlistGuard.Decision decision) {
        InfraSecurityAuditService audit = resolveSecurityAuditService();
        String effectiveEndpoint = endpointPath == null || endpointPath.trim().isEmpty()
                ? "/mcp" : endpointPath.trim();
        if (audit != null) {
            McpCallContext previous = McpCallContext.enter(context);
            try {
                audit.recordGuardDenial(
                        InfraSecurityAuditRecord.CHANNEL_MCP,
                        InfraSecurityAuditRecord.ACTOR_MACHINE,
                        null,
                        "mcp-untrusted-ip",
                        InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS,
                        "infrastructure-mcp",
                        "MCP_IP_BLOCKED",
                        "path=" + effectiveEndpoint + ";method=" + method,
                        null,
                        InfraSecurityAuditService.GUARD_MCP_IP_DENIED,
                        InfraSecurityAuditRecord.RISK_HIGH,
                        "MCP 来源 IP 不在允许白名单内",
                        request,
                        decision == null ? null : decision.resolvedIp,
                        decision != null && decision.spoofSuspected);
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 统一安全审计 MCP IP 拒绝落盘失败（不影响 403 拦截）：{}", ex.getMessage());
            } finally {
                McpCallContext.restore(previous);
            }
        }
        String clientIp = decision != null && decision.resolvedIp != null
                ? decision.resolvedIp.getClientIp() : context.getIp();
        if (audit == null && auditRecorder != null) {
            auditRecorder.logDenied(
                    403,
                    -32003,
                    null,
                    new McpCallAuditRecorder.McpCallContextView(
                            requestId, clientIp, context.getUa(), context.getHttp()),
                    method,
                    effectiveEndpoint);
        } else {
            log.warn("[mcp-denied] status=403 code=-32003 keyPrefix=- requestId={} ip={} method={} path={} ua={}",
                    requestId,
                    clientIp == null ? "-" : clientIp,
                    method,
                    effectiveEndpoint,
                    context.getUa() == null ? "-" : context.getUa());
        }
    }

    private InfraSecurityAuditService resolveSecurityAuditService() {
        if (securityAuditService != null) {
            return securityAuditService;
        }
        return auditRecorder == null ? null : auditRecorder.getSecurityAuditService();
    }

    private static Map<String, Object> ipDeniedBody() {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("errorCode", McpIpAllowlistGuard.REASON_IP_DENIED);

        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", Integer.valueOf(-32003));
        error.put("message", "当前来源 IP 不在 MCP 允许访问的登记服务器白名单内");
        error.put("data", data);

        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("jsonrpc", "2.0");
        body.put("id", null);
        body.put("error", error);
        return body;
    }

    private boolean isRateLimited(Map<String, Object> response) {
        Object error = response.get("error");
        if (!(error instanceof Map)) {
            return false;
        }
        Object code = ((Map<?, ?>) error).get("code");
        return code instanceof Integer && ((Integer) code).intValue() == McpException.RATE_LIMITED_CODE;
    }

    private int retryAfterSeconds(Map<String, Object> response) {
        Object error = response.get("error");
        if (error instanceof Map) {
            Object data = ((Map<?, ?>) error).get("data");
            if (data instanceof Map) {
                Object retryAfter = ((Map<?, ?>) data).get("retryAfter");
                if (retryAfter instanceof Number) {
                    return Math.max(1, ((Number) retryAfter).intValue());
                }
            }
        }
        return 1;
    }
}

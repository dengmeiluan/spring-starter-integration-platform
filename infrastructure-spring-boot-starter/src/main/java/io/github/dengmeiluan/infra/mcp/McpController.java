package io.github.dengmeiluan.infra.mcp;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP streamable-HTTP 端点。POST /mcp 承载 JSON-RPC；GET /mcp 给发现信息。
 * 认证在 handler 内按请求头 Bearer 校验（非 Spring Security 会话）。
 *
 * <p><b>刻意不用 @RestController/@Controller 构造型</b>：构造型会让组件扫描无条件注册本类，
 * 导致 infrastructure.mcp.enabled=false 的宿主/测试上下文里 McpController 被扫到却拿不到
 * McpJsonRpcHandler 而启动失败（实测 8 个 config 测试红）。改为类级 @RequestMapping +
 * @ResponseBody（非构造型，不被扫描），仅由 InfrastructureMcpAutoConfiguration 的 @Bean 在
 * 开关开启时注册；Spring MVC 的 AbstractHandlerMethodMapping 依据类级 @RequestMapping 仍能
 * 把它识别为 handler。请求映射/JSON 序列化行为不变。
 */
@RequestMapping
@ResponseBody
public class McpController {

    private final McpJsonRpcHandler handler;
    /** 实际端点路径（来自 infrastructure.mcp.path）——发现文档必须如实回报，不能写死。 */
    private final String endpointPath;

    public McpController(McpJsonRpcHandler handler,
                         @Value("${infrastructure.mcp.path:/mcp}") String endpointPath) {
        this.handler = handler;
        this.endpointPath = endpointPath;
    }

    @PostMapping(value = "${infrastructure.mcp.path:/mcp}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> handle(
            @RequestBody(required = false) String body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> response = handler.handle(body, authorization);
        if (response == null) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        if (isRateLimited(response)) {
            // 配额超限必须落成 HTTP 429 + Retry-After（docs/MCP.md §8.2）：MCP 客户端的
            // 重试策略读的是 HTTP 状态与 Retry-After，只给 JSON-RPC error 会被当成逻辑错误
            // 而不重试；反过来，把其它业务错误也变成非 200，则会破坏既有客户端对
            // 「HTTP 200 + error 体」的解析假设。
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(retryAfterSeconds(response)))
                    .header("MCP-Protocol-Version", McpJsonRpcHandler.PROTOCOL_VERSION)
                    .body(response);
        }
        return ResponseEntity.ok()
                .header("MCP-Protocol-Version", McpJsonRpcHandler.PROTOCOL_VERSION)
                .body(response);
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

    @GetMapping(value = "${infrastructure.mcp.path:/mcp}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> discovery() {
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        info.put("mcp", true);
        info.put("transport", "streamable-http");
        info.put("endpoint", endpointPath);
        info.put("protocolVersion", McpJsonRpcHandler.PROTOCOL_VERSION);
        return info;
    }
}

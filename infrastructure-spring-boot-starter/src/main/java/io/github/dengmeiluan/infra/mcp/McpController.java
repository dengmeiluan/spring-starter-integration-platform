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
        return ResponseEntity.ok()
                .header("MCP-Protocol-Version", McpJsonRpcHandler.PROTOCOL_VERSION)
                .body(response);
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

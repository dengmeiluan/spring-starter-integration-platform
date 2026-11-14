package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON-RPC 2.0 / MCP streamable-HTTP 处理器（不依赖 Spring，便于单测）。
 *
 * <p>协议面：initialize / ping / tools/list / tools/call / notifications/*。
 * 认证 fail-closed：tools/list 与 tools/call 必须携带有效 Bearer key；initialize/ping 允许匿名
 * （客户端先协商再带 key），但不会泄露工具面以外的能力。
 * 通知（notifications/*，无 id）返回 null，调用方回 202 空体。
 */
public class McpJsonRpcHandler {

    public static final String PROTOCOL_VERSION = "2024-11-05";

    private final McpToolRegistry registry;
    private final McpAccessService accessService;
    private final McpToolDispatcher dispatcher;
    private final ObjectMapper objectMapper;

    public McpJsonRpcHandler(McpToolRegistry registry, McpAccessService accessService,
                             McpToolDispatcher dispatcher, ObjectMapper objectMapper) {
        this.registry = registry;
        this.accessService = accessService;
        this.dispatcher = dispatcher;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> handle(String body, String authorizationHeader) {
        Object id = null;
        try {
            JsonNode root = objectMapper.readTree(body == null ? "" : body);
            if (root == null || !root.isObject()) {
                throw new McpException(-32600, "INVALID_REQUEST: 请求体不是 JSON 对象");
            }
            JsonNode idNode = root.get("id");
            id = idNode == null || idNode.isNull() ? null : objectMapper.convertValue(idNode, Object.class);
            JsonNode methodNode = root.get("method");
            if (methodNode == null || !methodNode.isTextual()) {
                throw new McpException(-32600, "INVALID_REQUEST: method 缺失");
            }
            String method = methodNode.asText();
            JsonNode params = root.get("params");

            if (method.startsWith("notifications/")) {
                return null;
            }
            if ("initialize".equals(method)) {
                return success(id, initializeResult(params));
            }
            if ("ping".equals(method)) {
                return success(id, new LinkedHashMap<String, Object>());
            }
            if ("tools/list".equals(method)) {
                accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("tools", registry.list());
                return success(id, result);
            }
            if ("tools/call".equals(method)) {
                return toolCall(id, params, authorizationHeader);
            }
            throw new McpException(-32601, "METHOD_NOT_FOUND: " + method);
        } catch (McpException ex) {
            return failure(id, ex.getCode(), ex.getMessage());
        } catch (JsonProcessingException ex) {
            return failure(id, -32700, "PARSE_ERROR: " + ex.getOriginalMessage());
        } catch (RuntimeException ex) {
            return failure(id, -32603, "INTERNAL_ERROR: " + ex.getMessage());
        }
    }

    private Map<String, Object> toolCall(Object id, JsonNode params, String authorizationHeader)
            throws JsonProcessingException {
        McpPrincipal principal = accessService.authenticate(authorizationHeader);
        if (params == null || !params.hasNonNull("name")) {
            throw McpException.invalidParams("name 缺失");
        }
        String tool = params.get("name").asText();
        Map<String, Object> arguments = params.has("arguments") && params.get("arguments").isObject()
                ? objectMapper.convertValue(params.get("arguments"),
                        new TypeReference<Map<String, Object>>() { })
                : new LinkedHashMap<String, Object>();
        Object actionValue = arguments.get("action");
        String action = actionValue == null ? null : String.valueOf(actionValue);

        McpToolDefinition definition = registry.find(tool);
        if (definition == null) {
            throw McpException.toolNotFound(tool);
        }
        if (action == null || !definition.getActions().contains(action)) {
            throw McpException.actionUnsupported(tool, action);
        }

        Object data;
        try {
            data = dispatcher.invoke(principal, tool, action, arguments);
        } catch (McpException ex) {
            accessService.audit(principal, tool, action, false, ex.getMessage());
            throw ex;
        }
        accessService.audit(principal, tool, action, true, "ok");

        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("type", "text");
        content.put("text", objectMapper.writeValueAsString(data));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("content", Collections.singletonList(content));
        result.put("isError", false);
        return success(id, result);
    }

    private Map<String, Object> initializeResult(JsonNode params) {
        String requested = params != null && params.hasNonNull("protocolVersion")
                ? params.get("protocolVersion").asText() : PROTOCOL_VERSION;
        Map<String, Object> toolsCapability = new LinkedHashMap<String, Object>();
        toolsCapability.put("listChanged", false);
        Map<String, Object> capabilities = new LinkedHashMap<String, Object>();
        capabilities.put("tools", toolsCapability);
        Map<String, Object> serverInfo = new LinkedHashMap<String, Object>();
        serverInfo.put("name", "infrastructure-console");
        serverInfo.put("version", "2.0.5");
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("protocolVersion", requested);
        result.put("capabilities", capabilities);
        result.put("serverInfo", serverInfo);
        return result;
    }

    private Map<String, Object> success(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private Map<String, Object> failure(Object id, int code, String message) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }
}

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
                McpPrincipal principal = accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("tools", visibleTools(principal));
                return success(id, result);
            }
            if ("tools/call".equals(method)) {
                return toolCall(id, params, authorizationHeader);
            }
            throw new McpException(-32601, "METHOD_NOT_FOUND: " + method);
        } catch (McpException ex) {
            return failure(id, ex);
        } catch (JsonProcessingException ex) {
            return failure(id, -32700, "PARSE_ERROR: " + ex.getOriginalMessage());
        } catch (RuntimeException ex) {
            return failure(id, -32603, "INTERNAL_ERROR: " + ex.getMessage());
        }
    }

    /**
     * 工具面按 key 白名单收窄。
     *
     * <p>「签发的范围 = 执行的边界」（docs/MCP.md §8.1 的信号链）：白名单若只在执行时校验，
     * 客户端 {@code tools/list} 仍会看到自己调不动的工具，于是每次都撞一次 403——
     * 那不是安全，是噪声。列表层直接不展示，执行层再校验一次（fail-closed 双保险）。
     */
    private java.util.List<Map<String, Object>> visibleTools(McpPrincipal principal) {
        java.util.List<Map<String, Object>> tools = registry.list();
        if (principal == null || principal.getAllowedTools().isEmpty()) {
            return tools;
        }
        java.util.List<Map<String, Object>> filtered =
                new java.util.ArrayList<Map<String, Object>>();
        for (Map<String, Object> tool : tools) {
            if (principal.allowsTool(String.valueOf(tool.get("name")))) {
                filtered.add(tool);
            }
        }
        return filtered;
    }

    private Map<String, Object> toolCall(Object id, JsonNode params, String authorizationHeader)
            throws JsonProcessingException {
        // authorizeCall 而不是 authenticate：tools/call 是唯一计费口径（§C.4），
        // 配额在这里预占，超限直接抛 -32029（控制器落成 HTTP 429 + Retry-After）
        McpPrincipal principal = accessService.authorizeCall(authorizationHeader);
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
        if (!principal.allowsTool(tool)) {
            throw McpException.forbidden("该 key 的工具白名单不包含 " + tool
                    + "（allowedTools=" + principal.getAllowedTools()
                    + "）：请让签发人 PUT /api/infrastructure/mcp/keys/" + principal.getKeyId()
                    + " 把 " + tool + " 加进 allowedTools，或换一把具备该工具的 key");
        }
        if (action == null || !definition.getActions().contains(action)) {
            throw McpException.actionUnsupported(tool, action);
        }

        long startedAt = System.currentTimeMillis();
        Object data;
        try {
            data = dispatcher.invoke(principal, tool, action, arguments);
        } catch (McpException ex) {
            accessService.audit(principal, tool, action, false, ex.getMessage());
            accessService.recordCall(principal, tool, false, System.currentTimeMillis() - startedAt);
            throw ex;
        } catch (RuntimeException ex) {
            // 非领域异常也要落账：错误计数是「这把 key 不好用」的唯一证据
            accessService.recordCall(principal, tool, false, System.currentTimeMillis() - startedAt);
            throw ex;
        }
        accessService.audit(principal, tool, action, true, "ok");
        accessService.recordCall(principal, tool, true, System.currentTimeMillis() - startedAt);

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

    /**
     * 带配额细节的错误响应：{@code data} 里放 {@code quotaCode} 与 {@code retryAfter}，
     * 让客户端与 {@link McpController}（落 HTTP 429 + {@code Retry-After}）都能据实行动，
     * 而不是从一句中文里猜「要等多久」。
     */
    private Map<String, Object> failure(Object id, McpException ex) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", ex.getCode());
        error.put("message", ex.getMessage());
        if (ex.getCode() == McpException.RATE_LIMITED_CODE) {
            Map<String, Object> data = new LinkedHashMap<String, Object>();
            data.put("quotaCode", ex.getQuotaCode());
            data.put("retryAfter", ex.getRetryAfterSeconds());
            error.put("data", data);
        }
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }
}

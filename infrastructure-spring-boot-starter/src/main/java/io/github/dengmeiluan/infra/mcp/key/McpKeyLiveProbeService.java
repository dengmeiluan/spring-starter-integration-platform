package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpProtocol;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 浏览器「在线验证 Key / 只读试调」服务端编排器（Task 10）。
 *
 * <p>严格安全不变量：
 * <ul>
 *   <li>仅属主本人或具备 {@code infra:mcp:key:manage-all} 的管理员可触发，越权 403 且零 RPC 副作用；</li>
 *   <li>进程内直调 {@link McpJsonRpcHandler}，全程只读 4 步：{@code initialize} → {@code tools/list}
 *       → {@code infra_session.session} → {@code infra_connections.list(pageSize=3)}；</li>
 *   <li>明文凭据只在服务端内存瞬时用于构造内部鉴权头，响应体递归擦除任何意外回显，绝不落浏览器或日志。</li>
 * </ul>
 */
public class McpKeyLiveProbeService {

    private final McpKeyService keyService;
    private final McpJsonRpcHandler rpcHandler;
    private final ObjectMapper objectMapper;

    public McpKeyLiveProbeService(McpKeyService keyService,
                                  McpJsonRpcHandler rpcHandler,
                                  ObjectMapper objectMapper) {
        this.keyService = keyService;
        this.rpcHandler = rpcHandler;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    /**
     * 对指定 Key 执行 4 步只读在线试调。
     */
    public Map<String, Object> liveProbe(McpKeyService.Caller caller, String keyId) {
        if (caller == null) {
            throw McpKeyException.forbidden("在线试调需要认证身份");
        }
        if (rpcHandler == null) {
            throw McpKeyException.invalidRequest("当前宿主未装配 MCP JSON-RPC 处理器，无法执行在线试调");
        }
        McpKeyRecord record = keyService.requireAccessibleRecord(caller, keyId);
        String secret = keyService.decryptSecretForLiveProbe(caller, keyId);
        String authHeader = "Bearer " + secret;

        long startAll = System.currentTimeMillis();
        List<Map<String, Object>> steps = new ArrayList<Map<String, Object>>(4);
        List<String> visibleTools = new ArrayList<String>();
        Map<String, Object> scopeSummary = new LinkedHashMap<String, Object>();
        List<Map<String, Object>> sampleConnections = new ArrayList<Map<String, Object>>();
        boolean allOk = true;

        // Step 1: initialize
        StepOutcome initOutcome = executeRpcStep("initialize", authHeader,
                buildRequest(1, "initialize", initParams()));
        steps.add(initOutcome.step);
        if (!initOutcome.ok) {
            allOk = false;
        } else {
            Object pv = initOutcome.result == null ? null : initOutcome.result.get("protocolVersion");
            initOutcome.step.put("summary", "协议握手成功（" + (pv == null ? McpProtocol.BASELINE : pv) + "）");
        }

        // Step 2: tools/list
        StepOutcome listOutcome = executeRpcStep("tools/list", authHeader,
                buildRequest(2, "tools/list", Collections.<String, Object>emptyMap()));
        steps.add(listOutcome.step);
        if (!listOutcome.ok) {
            allOk = false;
        } else {
            extractVisibleTools(listOutcome.result, visibleTools);
            listOutcome.step.put("summary", "当前 Key 可见 " + visibleTools.size() + " 个 MCP 工具");
        }

        // Step 3: infra_session.session
        Map<String, Object> sessionArgs = new LinkedHashMap<String, Object>();
        sessionArgs.put("action", "session");
        StepOutcome sessionOutcome = executeToolStep("infra_session", authHeader,
                3, McpToolRegistry.TOOL_SESSION, sessionArgs);
        steps.add(sessionOutcome.step);
        if (!sessionOutcome.ok) {
            allOk = false;
        } else {
            Map<String, Object> data = extractStructuredData(sessionOutcome.result);
            scopeSummary.putAll(buildScopeSummary(record, data));
            sessionOutcome.step.put("summary", "身份与权限边界校验通过（scope="
                    + scopeSummary.get("credentialScope") + "，allowWrite=" + scopeSummary.get("allowWrite") + "）");
        }

        // Step 4: infra_connections.list(pageSize=3, compact=true)
        if (!visibleTools.contains(McpToolRegistry.TOOL_CONNECTIONS)
                || !recordAllowsAction(record, McpToolRegistry.TOOL_CONNECTIONS, "list")) {
            Map<String, Object> skipped = new LinkedHashMap<String, Object>();
            skipped.put("name", McpToolRegistry.TOOL_CONNECTIONS);
            skipped.put("ok", Boolean.TRUE);
            skipped.put("skipped", Boolean.TRUE);
            skipped.put("ms", Long.valueOf(0L));
            skipped.put("summary", "该 Key 未授权 infra_connections:list，已跳过只读样本探查");
            steps.add(skipped);
        } else {
            Map<String, Object> connArgs = new LinkedHashMap<String, Object>();
            connArgs.put("action", "list");
            connArgs.put("pageSize", Integer.valueOf(3));
            connArgs.put("compact", Boolean.TRUE);
            StepOutcome connOutcome = executeToolStep(McpToolRegistry.TOOL_CONNECTIONS, authHeader,
                    4, McpToolRegistry.TOOL_CONNECTIONS, connArgs);
            steps.add(connOutcome.step);
            if (!connOutcome.ok) {
                allOk = false;
            } else {
                Map<String, Object> data = extractStructuredData(connOutcome.result);
                extractSampleConnections(data, sampleConnections);
                connOutcome.step.put("summary", "只读连接样本探查通过（返回 " + sampleConnections.size() + " 条脱敏样本）");
            }
        }

        long totalMs = Math.max(0L, System.currentTimeMillis() - startAll);
        keyService.recordLiveProbeAudit(caller, record, allOk, totalMs);

        Map<String, Object> report = new LinkedHashMap<String, Object>();
        report.put("ok", Boolean.valueOf(allOk));
        report.put("totalMs", Long.valueOf(totalMs));
        report.put("keyId", record.getId());
        report.put("keyName", record.getName());
        report.put("steps", steps);
        report.put("visibleTools", visibleTools);
        report.put("scopeSummary", scopeSummary);
        report.put("sampleConnections", sampleConnections);
        @SuppressWarnings("unchecked")
        Map<String, Object> scrubbed = (Map<String, Object>) scrubSecret(report, secret);
        return scrubbed;
    }

    private static boolean recordAllowsAction(McpKeyRecord record, String tool, String action) {
        if (record == null) {
            return false;
        }
        List<String> allowed = record.getAllowedTools();
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        for (String entry : allowed) {
            if (entry == null) {
                continue;
            }
            String trimmed = entry.trim();
            if (tool.equals(trimmed) || (tool + ":*").equals(trimmed) || (tool + ":" + action).equals(trimmed)) {
                return true;
            }
        }
        return false;
    }

    private StepOutcome executeRpcStep(String stepName, String authHeader, String payloadJson) {
        long t0 = System.currentTimeMillis();
        Map<String, Object> step = new LinkedHashMap<String, Object>();
        step.put("name", stepName);
        try {
            Object raw = rpcHandler.handle(payloadJson, authHeader);
            long ms = Math.max(0L, System.currentTimeMillis() - t0);
            step.put("ms", Long.valueOf(ms));
            Map<String, Object> resp = asMap(raw);
            Map<String, Object> error = asMap(resp == null ? null : resp.get("error"));
            if (error != null) {
                step.put("ok", Boolean.FALSE);
                step.put("errorCode", String.valueOf(error.get("code")));
                step.put("summary", String.valueOf(error.get("message")));
                return new StepOutcome(false, step, null);
            }
            Map<String, Object> result = asMap(resp == null ? null : resp.get("result"));
            if (result == null) {
                step.put("ok", Boolean.FALSE);
                step.put("errorCode", "EMPTY_RESULT");
                step.put("summary", "RPC 响应缺少 result");
                return new StepOutcome(false, step, null);
            }
            step.put("ok", Boolean.TRUE);
            return new StepOutcome(true, step, result);
        } catch (RuntimeException ex) {
            long ms = Math.max(0L, System.currentTimeMillis() - t0);
            step.put("ms", Long.valueOf(ms));
            step.put("ok", Boolean.FALSE);
            step.put("errorCode", "INTERNAL_ERROR");
            step.put("summary", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            return new StepOutcome(false, step, null);
        }
    }

    private StepOutcome executeToolStep(String stepName, String authHeader, int id,
                                        String toolName, Map<String, Object> toolArgs) {
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("name", toolName);
        params.put("arguments", toolArgs);
        StepOutcome outcome = executeRpcStep(stepName, authHeader, buildRequest(id, "tools/call", params));
        if (!outcome.ok || outcome.result == null) {
            return outcome;
        }
        if (Boolean.TRUE.equals(outcome.result.get("isError"))) {
            outcome.step.put("ok", Boolean.FALSE);
            outcome.step.put("errorCode", "TOOL_ERROR");
            outcome.step.put("summary", extractFirstText(outcome.result));
            return new StepOutcome(false, outcome.step, outcome.result);
        }
        return outcome;
    }

    private String buildRequest(int id, String method, Map<String, Object> params) {
        Map<String, Object> req = new LinkedHashMap<String, Object>();
        req.put("jsonrpc", "2.0");
        req.put("id", Integer.valueOf(id));
        req.put("method", method);
        req.put("params", params);
        try {
            return objectMapper.writeValueAsString(req);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化在线试调 JSON-RPC 请求失败", ex);
        }
    }

    private static Map<String, Object> initParams() {
        Map<String, Object> clientInfo = new LinkedHashMap<String, Object>();
        clientInfo.put("name", "infra-console-live-probe");
        clientInfo.put("version", "2.1.0");
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("protocolVersion", McpProtocol.BASELINE);
        params.put("capabilities", Collections.emptyMap());
        params.put("clientInfo", clientInfo);
        return params;
    }

    private static void extractVisibleTools(Map<String, Object> result, List<String> out) {
        if (result == null) {
            return;
        }
        Object rawTools = result.get("tools");
        if (!(rawTools instanceof List)) {
            return;
        }
        for (Object item : (List<?>) rawTools) {
            Map<String, Object> map = asMap(item);
            if (map != null && map.get("name") != null) {
                out.add(String.valueOf(map.get("name")));
            }
        }
    }

    private static Map<String, Object> extractStructuredData(Map<String, Object> rpcResult) {
        if (rpcResult == null) {
            return Collections.emptyMap();
        }
        Map<String, Object> structured = asMap(rpcResult.get("structuredContent"));
        if (structured != null) {
            Map<String, Object> data = asMap(structured.get("data"));
            if (data != null) {
                return data;
            }
            return structured;
        }
        return Collections.emptyMap();
    }

    private static Map<String, Object> buildScopeSummary(McpKeyRecord record, Map<String, Object> sessionData) {
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("keyId", record.getId());
        summary.put("keyName", record.getName());
        summary.put("allowWrite", Boolean.valueOf(record.isAllowWrite()));
        summary.put("credentialScope", McpCredentialScope.ofStored(record.getCredentialScope()).wireName());
        summary.put("environments", record.getEnvironments() == null
                ? Collections.<String>emptyList() : record.getEnvironments());
        summary.put("namespaces", record.getNamespaces() == null
                ? Collections.<String>emptyList() : record.getNamespaces());
        summary.put("permissionsCount", Integer.valueOf(
                record.getPermissions() == null ? 0 : record.getPermissions().size()));
        if (sessionData != null && sessionData.get("quota") != null) {
            summary.put("quota", sessionData.get("quota"));
        }
        return summary;
    }

    private static void extractSampleConnections(Map<String, Object> data, List<Map<String, Object>> out) {
        if (data == null) {
            return;
        }
        Object rawRecords = data.get("records");
        if (!(rawRecords instanceof List)) {
            return;
        }
        int count = 0;
        for (Object item : (List<?>) rawRecords) {
            if (count >= 3) {
                break;
            }
            Map<String, Object> row = asMap(item);
            if (row == null) {
                continue;
            }
            Map<String, Object> safe = new LinkedHashMap<String, Object>();
            copyIfPresent(row, safe, "connectionId");
            copyIfPresent(row, safe, "displayName");
            copyIfPresent(row, safe, "productType");
            copyIfPresent(row, safe, "environment");
            copyIfPresent(row, safe, "healthState");
            copyIfPresent(row, safe, "endpointSummary");
            out.add(safe);
            count++;
        }
    }

    private static void copyIfPresent(Map<String, Object> src, Map<String, Object> dst, String key) {
        if (src.containsKey(key) && src.get(key) != null) {
            dst.put(key, src.get(key));
        }
    }

    private static String extractFirstText(Map<String, Object> result) {
        Object content = result.get("content");
        if (content instanceof List && !((List<?>) content).isEmpty()) {
            Map<String, Object> first = asMap(((List<?>) content).get(0));
            if (first != null && first.get("text") != null) {
                return String.valueOf(first.get("text"));
            }
        }
        return "工具执行返回错误";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        if (raw instanceof Map) {
            return (Map<String, Object>) raw;
        }
        return null;
    }

    /** 纵深防御：递归擦除响应树中任何意外出现的明文 Secret。 */
    private static Object scrubSecret(Object value, String secret) {
        if (value == null || secret == null || secret.isEmpty()) {
            return value;
        }
        if (value instanceof String) {
            String text = (String) value;
            return text.contains(secret) ? text.replace(secret, "[REDACTED]") : text;
        }
        if (value instanceof Map) {
            Map<?, ?> src = (Map<?, ?>) value;
            Map<String, Object> out = new LinkedHashMap<String, Object>(src.size());
            for (Map.Entry<?, ?> entry : src.entrySet()) {
                out.put(String.valueOf(entry.getKey()), scrubSecret(entry.getValue(), secret));
            }
            return out;
        }
        if (value instanceof List) {
            List<?> src = (List<?>) value;
            List<Object> out = new ArrayList<Object>(src.size());
            for (Object item : src) {
                out.add(scrubSecret(item, secret));
            }
            return out;
        }
        return value;
    }

    private static final class StepOutcome {
        final boolean ok;
        final Map<String, Object> step;
        final Map<String, Object> result;

        StepOutcome(boolean ok, Map<String, Object> step, Map<String, Object> result) {
            this.ok = ok;
            this.step = step;
            this.result = result;
        }
    }
}

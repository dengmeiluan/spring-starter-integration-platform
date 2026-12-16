package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 异步任务终态契约（2026-11-26，用户生产实测缺陷回归）。
 *
 * <p>生产 AI 客户端实测：任务底层撞上共享 RDS 的 statement timeout 后，
 * {@code tasks/get} 回了 JSON-RPC error（-32003/驱动报文原文），调用方把「轮询回错」
 * 当成临时噪音继续轮询到 180s；文案里还带着 {@code ### Error querying database}。
 *
 * <p>本类钉两条口径，均带负控：
 * <ol>
 *   <li>FAILED 必须以 <b>result</b> 形式回（status=FAILED + errorCode + reasonCode +
 *       retryAfterMs），调用方可枚举分支；回成 error 则第一条断言红。</li>
 *   <li>数据面失败文案不得包含驱动/SQL 原文；把映射去掉则在文案里能搜到
 *       {@code Error querying database}，第二条断言红。</li>
 * </ol>
 */
class McpTaskTerminalStateTest {

    private static McpJsonRpcHandler handlerWith(McpToolDispatcher dispatcher) {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(java.util.Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(java.util.Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        return new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, new ObjectMapper());
    }

    private static DataAccessResourceFailureException dbTimeout() {
        return new DataAccessResourceFailureException(
                "### Error querying database. Cause: org.postgresql.util.PSQLException: "
                        + "ERROR: canceling statement due to statement timeout",
                new SQLException("canceling statement due to statement timeout", "57014"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return (Map<String, Object>) raw;
    }

    @Test
    void asyncDataStoreFailureEndsAsResultWithReasonCodeAndNoSqlText() throws Exception {
        final McpToolDispatcher failing = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw dbTimeout();
            }
        };
        McpJsonRpcHandler handler = handlerWith(failing).useSoftBudgetForTest(100L);
        assertInstanceOf(Map.class, new LinkedHashMap<String, Object>());
        String call = "{\"jsonrpc\":\"2.0\",\"id\":77,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Map<String, Object> accepted = asMap(handler.handle(call, "Bearer s3cret"));
        Map<String, Object> sc = asMap(asMap(accepted.get("result")).get("structuredContent"));
        assertEquals(Boolean.TRUE, sc.get("async"), "超软预算必须转合规异步信封：" + accepted);
        Map<String, Object> data = asMap(sc.get("data"));
        String taskId = String.valueOf(data.get("taskId"));
        assertTrue(taskId.startsWith("task-"), "回执必须带 taskId");

        Thread.sleep(700L);
        Map<String, Object> polled = asMap(handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":79,\"method\":\"tasks/get\",\"params\":{\"taskId\":\""
                        + taskId + "\"}}", "Bearer s3cret"));
        // 口径①：终态必须是 result（有 result 字段），不是 JSON-RPC error
        assertFalse(polled.containsKey("error"), "FAILED 不得回成 JSON-RPC error：" + polled);
        Map<String, Object> result = asMap(polled.get("result"));
        assertEquals("FAILED", result.get("status"));
        assertEquals("DATA_STORE_UNAVAILABLE", result.get("reasonCode"));
        assertEquals(5_000L, ((Number) result.get("retryAfterMs")).longValue());
        assertFalse(Boolean.TRUE.equals(result.get("resultAvailable")));
        String message = String.valueOf(result.get("error"));
        // 口径②：驱动/SQL 原文不得外泄
        assertFalse(message.contains("Error querying database"), "失败文案泄露 SQL：" + message);
        assertFalse(message.contains("statement timeout"), "失败文案泄露驱动报文：" + message);
        assertTrue(message.contains("DATA_STORE_UNAVAILABLE"), "必须带可枚举域码：" + message);
    }

    @Test
    void domainDataStoreErrorGainsRetryHintWhenMissing() {
        final McpToolDispatcher failing = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                throw McpException.internal(
                        "数据面错误 DATA_STORE_UNAVAILABLE：The infrastructure data store is unavailable");
            }
        };
        McpJsonRpcHandler handler = handlerWith(failing);
        String call = "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Map<String, Object> response = asMap(handler.handle(call, "Bearer s3cret"));
        String message = String.valueOf(asMap(response.get("error")).get("message"));
        assertTrue(message.contains("reasonCode=DATA_STORE_UNAVAILABLE"), "缺机读域码：" + message);
        assertTrue(message.contains("retryAfterMs=5000"), "缺机读重试节奏：" + message);
    }

    @Test
    void asyncBusinessFailureAlsoCarriesReasonCode() throws Exception {
        // 2026-11-27（巡检实测）：业务失败路径此前 tasks.fail 只给 code+message，
        // tasks/get 回 FAILED 却没有 reasonCode——轮询方无从判断「重试有用」还是「改请求」。
        final McpToolDispatcher failing = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("业务侧失败（模拟）");
            }
        };
        McpJsonRpcHandler handler = handlerWith(failing).useSoftBudgetForTest(100L);
        String call = "{\"jsonrpc\":\"2.0\",\"id\":88,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Map<String, Object> accepted = asMap(handler.handle(call, "Bearer s3cret"));
        Map<String, Object> sc = asMap(asMap(accepted.get("result")).get("structuredContent"));
        assertEquals(Boolean.TRUE, sc.get("async"), "超软预算必须转合规异步信封：" + accepted);
        String taskId = String.valueOf(asMap(sc.get("data")).get("taskId"));

        Thread.sleep(700L);
        Map<String, Object> polled = asMap(handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":89,\"method\":\"tasks/get\",\"params\":{\"taskId\":\""
                        + taskId + "\"}}", "Bearer s3cret"));
        Map<String, Object> result = asMap(polled.get("result"));
        assertEquals("FAILED", result.get("status"));
        assertEquals("TOOL_FAILED", result.get("reasonCode"), "业务失败必须带可枚举域码：" + polled);
        assertEquals(0L, ((Number) result.get("retryAfterMs")).longValue(), "业务失败明确不要原样重试");
    }

    @Test
    void syncDataStoreFailureIsMappedToDomainCodeWithoutSqlText() {
        final McpToolDispatcher failing = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                throw dbTimeout();
            }
        };
        McpJsonRpcHandler handler = handlerWith(failing);
        String call = "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{"
                + "\"name\":\"infra_resources\",\"arguments\":{\"action\":\"search\","
                + "\"keyword\":\"x\",\"pageSize\":1}}}";
        Map<String, Object> response = asMap(handler.handle(call, "Bearer s3cret"));
        Map<String, Object> error = asMap(response.get("error"));
        String message = String.valueOf(error.get("message"));
        assertTrue(message.contains("DATA_STORE_UNAVAILABLE"), "同步失败同样要带域码：" + message);
        assertTrue(message.contains("retryAfterMs=5000"), "同步失败要给重试节奏：" + message);
        assertFalse(message.contains("Error querying database"), "同步失败泄露 SQL：" + message);
    }
}

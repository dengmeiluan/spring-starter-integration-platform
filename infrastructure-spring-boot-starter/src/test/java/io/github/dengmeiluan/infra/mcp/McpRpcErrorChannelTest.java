package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-21 波10 R182：JSON-RPC 兜底错误通道的文本收口（-32603 / -32700）。
 *
 * <p>斥候判例：handler 的 catch(RuntimeException) 把任意异常 message 拼进
 * {@code INTERNAL_ERROR: ...} 透给调用方（Nacos SDK 原文带 serverAddr/user 坐标）；
 * PARSE_ERROR 分支回显 Jackson originalMessage——接入方把密钥放畸形 JSON 时，
 * 报错文案会**第二次回显**该密钥片段（Jackson 的 Unrecognized token 消息含原文 token）。
 * 收口后：-32603 固定文案 + requestId 关联字样（完整栈在服务端日志，凭 requestId 对账）；
 * -32700 只留异常类名/行-列位置，不回显 originalMessage。</p>
 */
class McpRpcErrorChannelTest {

    private static final String AUTH = "Bearer s3cret";

    /** Nacos SDK 报错原文形态（真实样本脱敏改写）：坐标齐活。 */
    private static final String NACOS_RAW =
            "ErrCode:403, ErrMsg:user not found, serverAddr:11.163.16.24:8848, userName:nacos";

    private final ObjectMapper mapper = new ObjectMapper();

    /** dispatcher 抛任意 RuntimeException 的 handler（cannedFailure 替身注入）。 */
    private McpJsonRpcHandler handlerWithFailure(final RuntimeException cannedFailure) {
        McpProperties properties = new McpProperties();
        McpProperties.Key key = new McpProperties.Key();
        key.setName("tester");
        key.setToken("s3cret");
        key.setPermissions(Collections.singletonList("infra:resource-locator:view"));
        properties.setKeys(Collections.singletonList(key));
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
        McpToolDispatcher dispatcher = new McpToolDispatcher() {
            @Override
            public Object invoke(McpPrincipal principal, String tool, String action,
                                 Map<String, Object> arguments) {
                throw cannedFailure;
            }
        };
        return new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, mapper);
    }

    private static Map<String, Object> errorOf(Object response) {
        return (Map<String, Object>) ((Map<?, ?>) response).get("error");
    }

    // ───────────────────────── ① INTERNAL_ERROR 固定文案 ─────────────────────────

    @Test
    void internalErrorNeverLeaksExceptionMessageButCarriesRequestId() {
        Map<?, ?> response = (Map<?, ?>) handlerWithFailure(
                new IllegalStateException(NACOS_RAW)).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"list\"}}}",
                AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32603, error.get("code"));
        String message = String.valueOf(error.get("message"));
        assertFalse(message.contains("serverAddr"), "INTERNAL_ERROR 不得透出异常原文（实际=" + message + "）");
        assertFalse(message.contains("userName:nacos"), "INTERNAL_ERROR 不得透出坐标（实际=" + message + "）");
        assertTrue(message.contains("requestId"), "固定文案必须带 requestId 关联字样（对账通道）");
        assertNotNull(message, "message 必须存在");
    }

    @Test
    void internalErrorFromToolsCallRethrowFallsIntoSameFixedMessage() {
        // toolCall 内层 catch(RuntimeException) 记账后 rethrow，外层同一条 catch 落同款
        // 固定文案——rethrow 通道（非 McpException 家族）同样不透原文
        Map<?, ?> response = (Map<?, ?>) handlerWithFailure(
                new RuntimeException("jdbc:postgresql://secret-host:5432/app?user=root&password=Hunter2"))
                .handle("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":"
                                + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"list\"}}}",
                        AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32603, error.get("code"));
        String message = String.valueOf(error.get("message"));
        assertFalse(message.contains("Hunter2"), "tools/call rethrow 通道同样不透原文（实际=" + message + "）");
        assertFalse(message.contains("secret-host"), "连接坐标不透（实际=" + message + "）");
        assertTrue(message.contains("requestId"), "固定文案带 requestId 对账通道");
    }

    /**
     * 2026-11-22 波14 W-J1：DataAccessException 的稳定码分支（对照 REST 面
     * InfrastructureExceptionHandler#handleDataAccess 的 DATA_STORE_UNAVAILABLE）。
     * code 维持 -32603（JSON-RPC 无 503 家族），message 带固定码；异常原文
     * （JDBC 报文含连接坐标/绑定参数）不得上 wire——判例同 R182 收口。
     */
    @Test
    void dataAccessExceptionCarriesStableDataStoreUnavailableCode() {
        Map<?, ?> response = (Map<?, ?>) handlerWithFailure(
                new org.springframework.dao.DataAccessResourceFailureException(
                        "jdbc:postgresql://secret-host:5432/app?user=root&password=Hunter2"))
                .handle("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\",\"params\":"
                                + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"list\"}}}",
                        AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32603, error.get("code"), "JSON-RPC 没有 503 家族，码维持 -32603");
        String message = String.valueOf(error.get("message"));
        assertTrue(message.contains("DATA_STORE_UNAVAILABLE"),
                "message 必须带 DATA_STORE_UNAVAILABLE 固定码（与笼统 INTERNAL_ERROR 可区分），实际="
                        + message);
        assertFalse(message.contains("secret-host"), "JDBC 连接坐标不得上 wire（实际=" + message + "）");
        assertFalse(message.contains("Hunter2"), "绑定参数不得上 wire（实际=" + message + "）");
        // 2.0.197：同步错误也带机读重试节奏（此前只在 message 文本里）
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) error.get("data");
        assertEquals("DATA_STORE_UNAVAILABLE", data.get("reasonCode"));
        assertEquals(Long.valueOf(5000L), ((Number) data.get("retryAfterMs")).longValue());
    }

    /** auth 链同样落稳定码分支：存储不可用不是认证失败，不得吞成 401 语义。 */
    @Test
    void dataAccessExceptionOnAuthChainIsNotSwallowedAsUnauthorized() {
        McpProperties properties = new McpProperties();
        properties.setKeys(Collections.<McpProperties.Key>emptyList());
        McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger()) {
            @Override
            public McpPrincipal authenticate(String authorizationHeader) {
                throw new org.springframework.dao.DataAccessResourceFailureException(
                        "Connection refused: key-store-db:5432");
            }
        };
        McpJsonRpcHandler handler = new McpJsonRpcHandler(new McpToolRegistry(), access,
                new McpToolDispatcher() {
                    @Override
                    public Object invoke(McpPrincipal principal, String tool, String action,
                                         Map<String, Object> arguments) {
                        return new java.util.HashMap<String, Object>();
                    }
                }, mapper);
        Map<?, ?> response = (Map<?, ?>) handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/list\"}", AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32603, error.get("code"),
                "key 存储不可用 ≠ key 无效：码是 -32603（两码两事实），不得落 401/-32001");
        assertTrue(String.valueOf(error.get("message")).contains("DATA_STORE_UNAVAILABLE"));
    }

    // ───────────────────────── ② PARSE_ERROR 不回显原文 ─────────────────────────

    @Test
    void parseErrorDoesNotEchoJacksonOriginalMessage() {
        // 接入方把密钥当 token 写进畸形 JSON：Jackson 的 Unrecognized token 消息会回显
        // SUPERSECRET123——收口后报错只留类名+位置，不回显第二遍
        Map<?, ?> response = (Map<?, ?>) handlerWithFailure(null).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\",\"extra\":SUPERSECRET123}", AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32700, error.get("code"));
        String message = String.valueOf(error.get("message"));
        assertFalse(message.contains("SUPERSECRET123"),
                "PARSE_ERROR 不得回显输入片段（Jackson originalMessage 含原 token），实际=" + message);
        assertTrue(message.contains("line"), "保留行列位置供排障定位，实际=" + message);
    }

    @Test
    void parseErrorKeepsExceptionClassName() {
        Map<?, ?> response = (Map<?, ?>) handlerWithFailure(null).handle("{not json", AUTH);
        Map<String, Object> error = errorOf(response);
        assertEquals(-32700, error.get("code"));
        String message = String.valueOf(error.get("message"));
        assertTrue(message.contains("JsonParseException") || message.contains("Exception"),
                "保留异常类名（不含原文），实际=" + message);
        assertFalse(message.contains("not json"), "不回显原始报文片段，实际=" + message);
    }

    // ───────────────── ③ PARSE_ERROR 服务端留痕（2026-11-21 波10 P2-3）─────────────────

    @Test
    void parseErrorLeavesServerSideTraceWithOriginalMessage() {
        // wire 面不回显（上两个测试钉住）≠ 服务端零日志——「谁发来了畸形 JSON」的排查
        // 线索（originalMessage 含输入 token）只能留在日志（日志是可信面）。
        // ListAppender 抓真实日志行——不是断言源码里有那么一句（判例同 McpKeyAdminControllerTest）
        ch.qos.logback.classic.Logger handlerLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(McpJsonRpcHandler.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        handlerLogger.addAppender(appender);
        ch.qos.logback.classic.Level previousLevel = handlerLogger.getLevel();
        handlerLogger.setLevel(ch.qos.logback.classic.Level.INFO);
        try {
            Map<?, ?> response = (Map<?, ?>) handlerWithFailure(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"ping\",\"extra\":SUPERSECRET123}", AUTH);
            assertEquals(-32700, errorOf(response).get("code"), "wire 面行为不变");
            boolean traced = false;
            for (ch.qos.logback.classic.spi.ILoggingEvent event : appender.list) {
                String formatted = event.getFormattedMessage();
                if (formatted.contains("[mcp-parse-error]")) {
                    traced = formatted.contains("SUPERSECRET123");
                    break;
                }
            }
            assertTrue(traced, "服务端必须留 [mcp-parse-error] 痕迹且含 originalMessage"
                    + "（排查线索只在日志），实际事件=" + appender.list);
        } finally {
            handlerLogger.detachAppender(appender);
            handlerLogger.setLevel(previousLevel);
        }
    }
}

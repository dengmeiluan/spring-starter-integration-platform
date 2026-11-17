package io.github.dengmeiluan.infra.mcp.audit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 两族日志的**字段格式**（§C.5），以及保留期告警只打一次。
 *
 * <p>为什么逐字段断言而不是「包含 mcp-call」：日志是运维的查询接口，
 * 字段名/顺序一改，所有既有看板与 grep 都会静默失效——那种失效不会有人报障，
 * 只会某天发现「查不到上周的事故」。断言到键名粒度才能把格式钉住。
 *
 * <p>日志捕获用仓内既有 ListAppender 基建（同 {@code AuditDefaultsTests}），
 * 并且**显式设级别**：root 被别的测试抬到 WARN 时只挂 appender 会捕获到空
 * （本仓实测过的「全量红、单跑绿」）。
 */
class McpCallAuditLogTest {

    private Logger logger;
    private ch.qos.logback.classic.Level previousLevel;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attach() {
        logger = (Logger) LoggerFactory.getLogger(McpCallAuditRecorder.class);
        logs = new ListAppender<ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        previousLevel = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.TRACE);
    }

    @AfterEach
    void detach() {
        logger.setLevel(previousLevel);
        logger.detachAppender(logs);
        logs.stop();
    }

    private static McpProperties properties(int retentionDays) {
        McpProperties properties = new McpProperties();
        properties.setAuditRetentionDays(retentionDays);
        return properties;
    }

    private static McpCallAuditRecorder.McpCallContextView view() {
        return new McpCallAuditRecorder.McpCallContextView(
                "req-1", "10.1.2.3", "cursor/0.44", "POST /mcp");
    }

    private String single(boolean warn) {
        for (ILoggingEvent event : logs.list) {
            boolean isWarn = event.getLevel() == ch.qos.logback.classic.Level.WARN;
            if (warn == isWarn) {
                return event.getFormattedMessage();
            }
        }
        return null;
    }

    @Test
    void callLineCarriesEverySectionC5Field() {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(30));
        recorder.logCall("cursor-readonly", "tools/call", "infra_connections", view(), 12L);

        String line = single(false);
        assertNotNull(line, "必须打一行 [mcp-call]");
        assertTrue(line.startsWith("[mcp-call]"), "族名前缀固定（grep 的锚点）：" + line);
        for (String field : new String[] {"key=cursor-readonly", "method=tools/call",
                "tool=infra_connections", "requestId=req-1", "ip=10.1.2.3",
                "ua=cursor/0.44", "http=POST /mcp", "ms=12"}) {
            assertTrue(line.contains(field), "日志缺少字段 " + field + "；实际：" + line);
        }
    }

    @Test
    void deniedLineCarriesStatusAndPrefixButNeverTheWholeKey() {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(30));
        recorder.logDenied(403, -32003, "infra_m", view(), "tools/call", "POST /mcp");

        String line = single(true);
        assertNotNull(line);
        assertTrue(line.startsWith("[mcp-denied]"), line);
        for (String field : new String[] {"status=403", "code=-32003", "keyPrefix=infra_m",
                "requestId=req-1", "ip=10.1.2.3", "method=tools/call", "path=POST /mcp",
                "ua=cursor/0.44"}) {
            assertTrue(line.contains(field), "日志缺少字段 " + field + "；实际：" + line);
        }
        assertTrue(line.contains("keyPrefix="), "只有前缀，没有完整 key");
    }

    @Test
    void missingContextDegradesToDashInsteadOfNull() {
        McpCallAuditRecorder recorder = new McpCallAuditRecorder(
                new InMemoryMcpCallAuditStore(), properties(30));
        recorder.logCall(null, "initialize", null, null, 0L);
        String line = single(false);
        assertNotNull(line);
        assertTrue(line.contains("key=-"), "空值必须写成 -，不能出现 \"null\"（日志检索会误判）：" + line);
        assertTrue(line.contains("tool=initialize"), "tool 为空回填 method");
    }

    @Test
    void retentionWarningIsEmittedOnceAtConstruction() {
        new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), properties(3));
        long warns = 0;
        for (ILoggingEvent event : logs.list) {
            if (event.getLevel() == ch.qos.logback.classic.Level.WARN) {
                warns++;
            }
        }
        assertEquals(1, warns, "配置被夹只喊一次——每次请求都喊会把日志刷成不可读");

        // 再构造一次（同一个 JVM 的另一处装配）也只算一次/实例，不再叠加
        new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), properties(3)).retentionDays();
        long after = 0;
        for (ILoggingEvent event : logs.list) {
            if (event.getLevel() == ch.qos.logback.classic.Level.WARN) {
                after++;
            }
        }
        assertEquals(2, after, "每个 recorder 实例告警一次");
    }

    @Test
    void noWarningWhenRetentionIsValid() {
        new McpCallAuditRecorder(new InMemoryMcpCallAuditStore(), properties(30)).retentionDays();
        long warns = 0;
        for (ILoggingEvent event : logs.list) {
            if (event.getLevel() == ch.qos.logback.classic.Level.WARN) {
                warns++;
            }
        }
        assertEquals(0, warns, "合法配置不得打扰运维");
    }
}

package io.github.dengmeiluan.infra.spi;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F2 审计 no-op 静默防护（DEBUG 粒度）：默认 no-op 实现每丢弃一条审计事件/一组
 * 增强字段必须留 DEBUG 痕迹（事件经 InfraAuditEvent 手写 toString 输出字段摘要），
 * 供排障时确认「事件确实到达适配点但被丢弃」。日志捕获用仓内既有 ListAppender
 * 基建（同 InfrastructureSelfHostedRocketMqCredentialGuardTest）。
 */
class NoOpInfrastructureAuditDefaultsTest {

    @Test
    void noOpAuditLoggerDropsEventWithDebugTrail() {
        InfraAuditEvent event = InfraAuditEvent.builder()
                .module("基础设施")
                .action("REFRESH")
                .userId(7L)
                .username("synthetic-user")
                .method("WS")
                .success(true)
                .resource("receipt=r-1;count=3")
                .build();
        ListAppender<ILoggingEvent> logs = capture(NoOpInfrastructureAuditLogger.class);
        try {
            new NoOpInfrastructureAuditLogger().audit(event);

            assertEquals(1, logs.list.size(), "丢弃一条审计事件应留一行 DEBUG 痕迹");
            ILoggingEvent line = logs.list.get(0);
            assertEquals(Level.DEBUG, line.getLevel());
            assertTrue(line.getFormattedMessage().contains("REFRESH"),
                    "DEBUG 行应含事件 action 摘要：" + line.getFormattedMessage());
            assertTrue(line.getFormattedMessage().contains("receipt=r-1;count=3"),
                    "DEBUG 行应含 SAFE-12 resource 摘要：" + line.getFormattedMessage());
        } finally {
            detach(NoOpInfrastructureAuditLogger.class, logs);
        }
    }

    @Test
    void noOpEnrichmentDropsFieldsWithDebugTrail() {
        ListAppender<ILoggingEvent> logs = capture(NoOpInfrastructureAuditEnrichment.class);
        try {
            NoOpInfrastructureAuditEnrichment enrichment =
                    new NoOpInfrastructureAuditEnrichment();
            enrichment.setResource("receipt=r-2;count=5");
            enrichment.setOutcomeCounts(5, 3, 1, 1);
            enrichment.setErrorCode("SCOPE_FORBIDDEN");

            assertEquals(3, logs.list.size(),
                    "setResource/setOutcomeCounts/setErrorCode 应各留一行 DEBUG 痕迹");
            for (ILoggingEvent line : logs.list) {
                assertEquals(Level.DEBUG, line.getLevel());
            }
            assertTrue(logs.list.get(0).getFormattedMessage()
                    .contains("receipt=r-2;count=5"));
            assertTrue(logs.list.get(1).getFormattedMessage().contains("5"));
            assertTrue(logs.list.get(2).getFormattedMessage()
                    .contains("SCOPE_FORBIDDEN"));
        } finally {
            detach(NoOpInfrastructureAuditEnrichment.class, logs);
        }
    }

    private ListAppender<ILoggingEvent> capture(Class<?> type) {
        Logger logger = (Logger) LoggerFactory.getLogger(type);
        logger.setLevel(Level.DEBUG);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private void detach(Class<?> type, ListAppender<ILoggingEvent> appender) {
        Logger logger = (Logger) LoggerFactory.getLogger(type);
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(null);
    }
}

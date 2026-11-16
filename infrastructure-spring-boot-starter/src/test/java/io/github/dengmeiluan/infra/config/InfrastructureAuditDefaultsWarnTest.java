package io.github.dengmeiluan.infra.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F2 审计 no-op 静默防护：宿主未提供审计 SPI 而走默认 no-op 注册分支时，启动期
 * 必须各打一行 WARN（审计事件被丢弃是 SAFE-12 合规风险，不得静默）；宿主提供
 * 实现时一行都不打。日志捕获用仓内既有 ListAppender 基建
 * （同 InfrastructureSelfHostedRocketMqCredentialGuardTest），切片配方同
 * InfrastructureAutoConfigurationOrderingTest（关注点非迁移，显式关闭 Flyway）。
 */
class InfrastructureAuditDefaultsWarnTest {

    /** LEVEL-GUARD：捕获前的 logger 级别，供 teardown 还原（字段而非局部——teardown 在别的作用域）。 */
    private ch.qos.logback.classic.Level __prevLevel;

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attachLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(
                InfrastructureAutoConfiguration.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        // LEVEL-GUARD：级别过滤发生在源头——root 被别的测试抬到 WARN 时，
        // 只挂 appender 会捕获到空（实测「全量红、单跑绿」）。这里显式设级别并记录原值。
        __prevLevel = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // LEVEL-RESTORE 由下方 teardown 负责（若缺失将在守卫中报出）。
    }

    @AfterEach
    void detachLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(
                InfrastructureAutoConfiguration.class);
        logger.detachAppender(logs);
        // LEVEL-RESTORE applied：还原捕获前的级别，避免把 TRACE 留给后面的测试
        logger.setLevel(__prevLevel);
        logs.stop();
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    MybatisAutoConfiguration.class, InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean(DataSource.class,
                    () -> InfrastructureSpiGuardTest.h2("infra_audit_warn_host"),
                    // 双数据源下宿主 MyBatis 的 @ConditionalOnSingleCandidate 需要 primary 裁定
                    beanDefinition -> beanDefinition.setPrimary(true))
            // 1.0.17：infra 侧独立数据源（按名注册；宿主 MyBatis 按类型只见宿主数据源）
            .withBean("infrastructureDataSource", DataSource.class,
                    () -> InfrastructureSpiGuardTest.h2("infra_audit_warn"));

    @Test
    void defaultAuditSpiRegistrationEmitsStartupWarn() {
        runner.run(context -> {
            assertNull(context.getStartupFailure(),
                    "上下文不应启动失败：" + context.getStartupFailure());
            assertTrue(context.getBean(InfrastructureAuditLogger.class)
                            instanceof NoOpInfrastructureAuditLogger,
                    "默认分支应注册 NoOpInfrastructureAuditLogger");
            assertTrue(context.getBean(InfrastructureAuditEnrichment.class)
                            instanceof NoOpInfrastructureAuditEnrichment,
                    "默认分支应注册 NoOpInfrastructureAuditEnrichment");
            assertTrue(warnCount("宿主未提供 InfrastructureAuditLogger 实现") > 0,
                    "默认注册分支应出现 WARN：宿主未提供 InfrastructureAuditLogger 实现");
            assertTrue(warnCount("宿主未提供 InfrastructureAuditEnrichment 实现") > 0,
                    "默认注册分支应出现 WARN：宿主未提供 InfrastructureAuditEnrichment 实现");
        });
    }

    @Test
    void hostProvidedAuditSpiRegistrationSkipsWarn() {
        runner.withBean(InfrastructureAuditLogger.class,
                        () -> org.mockito.Mockito.mock(InfrastructureAuditLogger.class))
                .withBean(InfrastructureAuditEnrichment.class,
                        () -> org.mockito.Mockito.mock(InfrastructureAuditEnrichment.class))
                .run(context -> {
                    assertNull(context.getStartupFailure(),
                            "上下文不应启动失败：" + context.getStartupFailure());
                    assertEquals(0, warnCount("宿主未提供 InfrastructureAuditLogger 实现"),
                            "宿主提供 InfrastructureAuditLogger 时不应打默认分支 WARN");
                    assertEquals(0, warnCount("宿主未提供 InfrastructureAuditEnrichment 实现"),
                            "宿主提供 InfrastructureAuditEnrichment 时不应打默认分支 WARN");
                });
    }

    private long warnCount(String fragment) {
        return logs.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .filter(event -> event.getFormattedMessage().contains(fragment))
                .count();
    }
}

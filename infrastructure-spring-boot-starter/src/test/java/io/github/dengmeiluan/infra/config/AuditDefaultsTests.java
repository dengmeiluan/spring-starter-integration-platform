package io.github.dengmeiluan.infra.config;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.audit.RequestAttributeInfrastructureAuditEnrichment;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * AuditDefaultsTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureAuditDefaultsWarnTest
 * @see InfrastructureLoggingContractTest
 */
@Suite
@SelectClasses({AuditDefaultsTests.InfrastructureAuditDefaultsWarnTest.class, AuditDefaultsTests.InfrastructureLoggingContractTest.class})
public final class AuditDefaultsTests {
    private AuditDefaultsTests() {
    }

    // ──── InfrastructureAuditDefaultsWarnTest ────

    /**
     * F2 审计 no-op 静默防护：宿主未提供审计 SPI 而走默认 no-op 注册分支时，启动期
     * 必须各打一行 WARN（审计事件被丢弃是 SAFE-12 合规风险，不得静默）；宿主提供
     * 实现时一行都不打。日志捕获用仓内既有 ListAppender 基建
     * （同 InfrastructureSelfHostedRocketMqCredentialGuardTest），切片配方同
     * InfrastructureAutoConfigurationOrderingTest（关注点非迁移，显式关闭 Flyway）。
     */
    static class InfrastructureAuditDefaultsWarnTest {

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
                        GuardChainTests.InfrastructureSpiGuardTest::stubSecurityContext)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(TransactionTemplate.class,
                        () -> org.mockito.Mockito.mock(TransactionTemplate.class))
                .withBean(DataSource.class,
                        () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_audit_warn_host"),
                        // 双数据源下宿主 MyBatis 的 @ConditionalOnSingleCandidate 需要 primary 裁定
                        beanDefinition -> beanDefinition.setPrimary(true))
                // 1.0.17：infra 侧独立数据源（按名注册；宿主 MyBatis 按类型只见宿主数据源）
                .withBean("infrastructureDataSource", DataSource.class,
                        () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_audit_warn"));

        @Test
        void defaultAuditSpiRegistrationEmitsStartupWarn() {
            runner.run(context -> {
                assertNull(context.getStartupFailure(),
                        "上下文不应启动失败：" + context.getStartupFailure());
                assertTrue(context.getBean(InfrastructureAuditLogger.class)
                                instanceof NoOpInfrastructureAuditLogger,
                        "默认分支应注册 NoOpInfrastructureAuditLogger");
                assertTrue(context.getBean(InfrastructureAuditEnrichment.class)
                                instanceof RequestAttributeInfrastructureAuditEnrichment,
                        "默认分支应注册 RequestAttributeInfrastructureAuditEnrichment");
                assertTrue(warnCount("宿主未提供 InfrastructureAuditLogger 实现") > 0,
                        "默认注册分支应出现 WARN：宿主未提供 InfrastructureAuditLogger 实现");
                assertEquals(0, warnCount("宿主未提供 InfrastructureAuditEnrichment 实现"),
                        "默认 RequestAttributeInfrastructureAuditEnrichment 已内建生效，不应再打启动 WARN");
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


    // ──── InfrastructureLoggingContractTest ────

    static class InfrastructureLoggingContractTest {

        @Test
        void infrastructureCatalogMappersDoNotEmitSqlParametersAtDebugLevel()
                throws IOException {
            String applicationYaml;
            try (java.io.InputStream input = new ClassPathResource(
                    "application.yml").getInputStream()) {
                applicationYaml = StreamUtils.copyToString(
                        input, StandardCharsets.UTF_8);
            }

            assertTrue(applicationYaml.contains(
                    "io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper: info"));
            assertTrue(applicationYaml.contains(
                    "io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper: info"));
        }
    }

}

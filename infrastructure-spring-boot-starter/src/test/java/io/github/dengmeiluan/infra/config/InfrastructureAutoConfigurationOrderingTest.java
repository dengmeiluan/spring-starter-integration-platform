package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditEnrichment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 自动配置排序回归锁（F1）：starter 注册了 SqlSessionFactory 类型 Bean，
 * 必须先声明排在宿主 MybatisAutoConfiguration 之后处理，否则其
 * sqlSessionFactory 的 @ConditionalOnMissingBean 判定被 starter 抢跑，
 * 宿主 mapper 按类型注入时被静默接管。
 */
public class InfrastructureAutoConfigurationOrderingTest {

    // 本类关注点为自动配置排序而非迁移：显式关闭 starter Flyway，避免默认
    // locations（classpath:infra-schema）下 MySQL 方言业务脚本在 H2 上执行。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    MybatisAutoConfiguration.class, InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            // Task 3 组件全图含 ObjectMapper 注入点（catalog/export/ws 等）；
            // 生产宿主由 JacksonAutoConfiguration 提供，runner 切片显式补位。
            .withBean(ObjectMapper.class, ObjectMapper::new)
            // SnapshotStoreImpl 需要容器 TransactionTemplate；生产宿主由 DataSourceTransactionManager
            // 体系提供，runner 切片以 mock 补位（本类不断言事务行为，仅要求装配图完整）。
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean(DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_ordering_host"),
                    // 双数据源下宿主 MyBatis 的 @ConditionalOnSingleCandidate 需要 primary 裁定
                    beanDefinition -> beanDefinition.setPrimary(true))
            // 1.0.17：infra 侧独立数据源（按名注册；宿主 MyBatis 按类型只见宿主数据源）
            .withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_ordering"));

    @Test
    public void hostSqlSessionFactoryNotSuppressedByStarter() {
        runner.run(context -> {
            assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                    context.getStartupFailure());
            Object host = context.getBean("sqlSessionFactory");
            assertNotNull("宿主 sqlSessionFactory 应存在（MybatisAutoConfiguration 未 back off）", host);
            Object infra = context.getBean("infrastructureSqlSessionFactory");
            assertNotNull("infrastructureSqlSessionFactory 应存在", infra);
            assertTrue("宿主 sqlSessionFactory 类型应为 SqlSessionFactory，实际：" + host.getClass(),
                    host instanceof SqlSessionFactory);
            assertTrue("infrastructureSqlSessionFactory 类型应为 SqlSessionFactory，实际：" + infra.getClass(),
                    infra instanceof SqlSessionFactory);
            assertNotSame("两个 SqlSessionFactory 不得为同一实例", host, infra);
        });
    }

    @Test
    public void defaultAuditEnrichmentRegisteredWhenHostAbsent() {
        runner.run(context -> {
            assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                    context.getStartupFailure());
            InfrastructureAuditEnrichment bean = context.getBean(InfrastructureAuditEnrichment.class);
            assertNotNull("宿主未装配时应注册默认 InfrastructureAuditEnrichment", bean);
            assertTrue("默认实现应为 NoOpInfrastructureAuditEnrichment，实际：" + bean.getClass(),
                    bean instanceof NoOpInfrastructureAuditEnrichment);
        });
    }
}

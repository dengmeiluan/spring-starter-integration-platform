package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 独立 SqlSessionFactory：Bean 名 infrastructureSqlSessionFactory，
 * 注入宿主 DataSource（不加 @Qualifier），openSession 可用。
 */
public class InfrastructureMyBatisConfigTest {

    // 本类关注点为 SqlSessionFactory 装配而非迁移：显式关闭 starter Flyway，
    // 避免默认 locations（classpath:infra-schema）下 MySQL 方言业务脚本在 H2 上执行。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            // Task 3 组件全图含 ObjectMapper 注入点；生产宿主由 JacksonAutoConfiguration
            // 提供，runner 切片显式补位。
            .withBean(ObjectMapper.class, ObjectMapper::new)
            // SnapshotStoreImpl 需要容器 TransactionTemplate；生产宿主由事务管理器体系
            // 提供，runner 切片以 mock 补位（本类不断言事务行为）。
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            .withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mybatis"));

    @Test
    public void infrastructureSqlSessionFactoryExistsAndUsable() {
        runner.run(context -> {
            assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                    context.getStartupFailure());
            Object bean = context.getBean("infrastructureSqlSessionFactory");
            assertNotNull("应存在名为 infrastructureSqlSessionFactory 的 Bean", bean);
            assertTrue("Bean 类型应为 SqlSessionFactory，实际：" + bean.getClass(),
                    bean instanceof SqlSessionFactory);
            try (SqlSession session = ((SqlSessionFactory) bean).openSession()) {
                assertNotNull(session);
                assertNotNull(session.getConnection());
            }
        });
    }
}

package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.Test;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * 宿主 MyBatis 自动配置共存回归：宿主上下文已存在名为 sqlSessionFactory 的
 * SqlSessionFactory Bean（MybatisAutoConfiguration 形态）时，
 * starter 的 infrastructureSqlSessionFactory 必须退出按类型自动注入候选
 *（@Bean defaultCandidate=false）——否则宿主 mapper 按类型注入
 * SqlSessionFactory 时两个候选无法裁决，NoUniqueBeanDefinitionException。
 * starter 自身 @MapperScan(sqlSessionFactoryRef = "infrastructureSqlSessionFactory")
 * 按名显式引用，不受候选标记影响。
 */
public class InfrastructureMyBatisHostCoexistenceTest {

    // 关注点为 SqlSessionFactory 候选裁决而非迁移：关闭 starter Flyway（同 InfrastructureMyBatisConfigTest）。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            // Task 3 组件全图注入点补位（同 InfrastructureMyBatisConfigTest）。
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            .withBean(DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mybatis_host"))
            // 1.0.17：infra 侧独立 PG 数据源（按名注册，生产语义=强制 PG；测试以 H2 顶替）
            .withBean("infrastructureDataSource", DataSource.class,
                    () -> InfrastructureSpiGuardTest.h2("infra_mybatis_coexist"))
            // 模拟宿主 MybatisAutoConfiguration 产物：Bean 名 sqlSessionFactory。
            .withBean("sqlSessionFactory", SqlSessionFactory.class,
                    () -> org.mockito.Mockito.mock(SqlSessionFactory.class));

    @Test
    public void contextStartsAndInfrastructureFactoryAddressableByName() {
        runner.run(context -> {
            // ① 上下文启动成功
            assertNull("宿主 sqlSessionFactory 共存时不应启动失败：" + context.getStartupFailure(),
                    context.getStartupFailure());
            // ③ starter 的 Bean 存在、可按名获取且类型正确
            Object bean = context.getBean("infrastructureSqlSessionFactory");
            assertNotNull("应存在名为 infrastructureSqlSessionFactory 的 Bean", bean);
            assertTrue("Bean 类型应为 SqlSessionFactory，实际：" + bean.getClass(),
                    bean instanceof SqlSessionFactory);
        });
    }

    @Test
    public void infrastructureSqlSessionFactoryIsNotAutowireCandidate() {
        runner.run(context -> {
            assertNull("宿主 sqlSessionFactory 共存时不应启动失败：" + context.getStartupFailure(),
                    context.getStartupFailure());
            SqlSessionFactory host = (SqlSessionFactory) context.getBean("sqlSessionFactory");
            // ②a 行为面：getIfUnique 走注入裁决（过滤 autowireCandidate=false），
            //    唯一候选必须恰为宿主实例；infrastructureSqlSessionFactory 不参与。
            //   （ObjectProvider.stream() 不过滤候选标记，不作此断言依据。）
            SqlSessionFactory unique = context.getBeanProvider(SqlSessionFactory.class).getIfUnique();
            assertSame("按类型唯一自动注入候选应为宿主 sqlSessionFactory", host, unique);
            // ②b 机制面：Bean 定义级 autowireCandidate 标记直接钉死。
            ConfigurableListableBeanFactory beanFactory = context.getBeanFactory();
            assertFalse("infrastructureSqlSessionFactory 应为非自动装配候选（autowireCandidate=false）",
                    beanFactory.getBeanDefinition("infrastructureSqlSessionFactory").isAutowireCandidate());
            assertTrue("宿主 sqlSessionFactory 应保持自动装配候选",
                    beanFactory.getBeanDefinition("sqlSessionFactory").isAutowireCandidate());
        });
    }
}

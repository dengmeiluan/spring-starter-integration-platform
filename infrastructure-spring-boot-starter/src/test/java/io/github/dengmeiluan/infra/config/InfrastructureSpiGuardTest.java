package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * SPI 守卫：宿主未提供 {@link InfrastructureSecurityContext} Bean 时启动必须失败，
 * 且失败信息给出明确指引；提供后上下文正常启动。
 * enabled=false 总开关：starter 全部 Bean 不注册，上下文正常启动。
 */
public class InfrastructureSpiGuardTest {

    static DataSource h2(String name) {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        // Task 2：pg_search 探针在 flyway/auto-ddl 开启时真查 pg_extension，H2 无 PG 系统目录，
        // 共享基座统一预建 stub 声明「扩展已装」（extname 主键 + MERGE 幂等，DB_CLOSE_DELAY=-1
        // 下同名库跨 runner 复用不重复插行），探针走通过路径，迁移/auto-ddl 测试不受装配干扰。
        try (Connection conn = ds.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS pg_extension "
                    + "(extname VARCHAR(64) PRIMARY KEY, extversion VARCHAR(32))");
            st.execute("MERGE INTO pg_extension KEY(extname) VALUES ('pg_search', '0.22.6')");
        } catch (SQLException ex) {
            throw new IllegalStateException("H2 基座 pg_extension stub 初始化失败", ex);
        }
        return ds;
    }

    static InfrastructureSecurityContext stubSecurityContext() {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return null;
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return null;
            }
        };
    }

    // 本类关注点为 SPI 守卫而非迁移：显式关闭 starter Flyway，避免默认
    // locations（classpath:infra-schema）下 MySQL 方言业务脚本在 H2 上执行。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            // Task 3 组件全图含 ObjectMapper 注入点；生产宿主由 JacksonAutoConfiguration
            // 提供，runner 切片显式补位。
            .withBean(ObjectMapper.class, ObjectMapper::new)
            // SnapshotStoreImpl 需要容器 TransactionTemplate；生产宿主由事务管理器体系
            // 提供，runner 切片以 mock 补位（守卫断言不涉事务行为）。
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean("infrastructureDataSource", DataSource.class, () -> h2("infra_guard"));

    @Test
    public void contextFailsWithoutSecurityContext() {
        runner.run(context -> {
            Throwable failure = context.getStartupFailure();
            assertNotNull("缺少 InfrastructureSecurityContext Bean 时上下文应启动失败", failure);
            // 允许被包装，沿 cause 链找失败根因且 message 含 SPI 类名。两形态均可：
            // ① IllegalStateException——守卫在 afterSingletons 阶段主动抛（Task 2 形态）；
            // ② NoSuchBeanDefinitionException——Task 3 起 ServiceImpl 构造器含 SecurityContext
            //    注入点，缺失时 bean 创建期先行装配失败（守卫阶段不可达）。
            Throwable t = failure;
            boolean matched = false;
            while (t != null) {
                if ((t instanceof IllegalStateException
                        || t instanceof NoSuchBeanDefinitionException)
                        && String.valueOf(t.getMessage()).contains("InfrastructureSecurityContext")) {
                    matched = true;
                    break;
                }
                t = t.getCause();
            }
            if (!matched) {
                fail("启动失败应含 IllegalStateException/NoSuchBeanDefinitionException 且 message 含「InfrastructureSecurityContext」，实际：" + failure);
            }
        });
    }

    @Test
    public void contextStartsWithSecurityContext() {
        runner.withBean(InfrastructureSecurityContext.class, InfrastructureSpiGuardTest::stubSecurityContext)
                .run(context -> {
                    assertNull("提供 SPI Bean 后不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertNotNull(context.getBean(InfrastructureSpiGuard.class));
                });
    }

    @Test
    public void disabledMasterSwitchRegistersNothing() {
        runner.withPropertyValues("infrastructure.enabled=false")
                .run(context -> {
                    assertNull("enabled=false 时不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertFalse("enabled=false 时不应注册 infrastructureSpiGuard Bean",
                            context.containsBean("infrastructureSpiGuard"));
                    assertTrue("enabled=false 时不应注册 InfrastructureCache Bean",
                            context.getBeansOfType(InfrastructureCache.class).isEmpty());
                    assertTrue("enabled=false 时不应注册 InfrastructureAuditLogger Bean",
                            context.getBeansOfType(InfrastructureAuditLogger.class).isEmpty());
                    assertTrue("enabled=false 时不应注册 InfrastructureAuditEnrichment Bean",
                            context.getBeansOfType(InfrastructureAuditEnrichment.class).isEmpty());
                });
    }
}

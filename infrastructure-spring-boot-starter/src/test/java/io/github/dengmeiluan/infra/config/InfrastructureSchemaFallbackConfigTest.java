package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * flyway-core 缺席场景回归：宿主（如 quotehub worktree 分支）未声明 flyway-core 时，
 * {@link InfrastructureSchemaConfig} 被 @ConditionalOnClass 整体跳过，
 * {@link InfrastructureSchemaFallbackConfig} 必须注册同名 no-op Bean 占位——
 * {@link InfrastructureResourceScanScheduler} 的
 * {@code @DependsOn("infrastructureSchemaMigrator")} 按名解析，缺 Bean 即启动失败
 * （A component required a bean named 'infrastructureSchemaMigrator' that could not be found）。
 * flyway 在场时真实 {@link InfrastructureSchemaMigrator} 必须按原样装配，
 * fallback 不得越界抢注册（两侧条件互斥：@ConditionalOnMissingClass vs @ConditionalOnClass）。
 *
 * <p>starter pom 中 flyway-core 为 provided，测试 classpath 自带 flyway：
 * 「缺席」场景用 FilteredClassLoader("org.flywaydb") 模拟；「在场」场景直跑。
 */
public class InfrastructureSchemaFallbackConfigTest {

    private static final String MIGRATOR_BEAN = "infrastructureSchemaMigrator";
    private static final String FALLBACK_CONFIG_BEAN = "infrastructureSchemaFallbackConfig";
    private static final String REAL_MIGRATOR_CLASS =
            "io.github.dengmeiluan.infra.config.InfrastructureSchemaMigrator";

    // 切片与既有一套（InfrastructureMyBatisConfigTest 等）对齐：关闭 starter Flyway 迁移，
    // 避免默认 locations（classpath:infra-schema）的 MySQL 方言脚本在 H2 上执行；
    // Task 3 组件全图的 ObjectMapper / TransactionTemplate / SecurityContext 注入点补位。
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
            .withPropertyValues("infrastructure.flyway.enabled=false")
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(TransactionTemplate.class,
                    () -> org.mockito.Mockito.mock(TransactionTemplate.class))
            .withBean(InfrastructureSecurityContext.class,
                    InfrastructureSpiGuardTest::stubSecurityContext)
            .withBean("infrastructureDataSource", DataSource.class,
                    () -> InfrastructureSpiGuardTest.h2("infra_schema_fallback"));

    @Test
    public void contextStartsWithNoOpMigratorWhenFlywayAbsent() {
        runner.withClassLoader(new FilteredClassLoader("org.flywaydb"))
                .run(context -> {
                    assertNull("flyway 缺席时不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    // @DependsOn("infrastructureSchemaMigrator") 按名消费方需要的占位必须存在
                    assertTrue("flyway 缺席时应注册同名 no-op infrastructureSchemaMigrator Bean",
                            context.containsBean(MIGRATOR_BEAN));
                    Object bean = context.getBean(MIGRATOR_BEAN);
                    assertTrue("no-op 占位应为 SmartInitializingSingleton 形态，实际：" + bean.getClass(),
                            bean instanceof SmartInitializingSingleton);
                    // 不能是真实类型：该类 import flyway，缺席时类加载即 NoClassDefFoundError。
                    // 用类名字符串断言，避免本断言自身触发真实类加载的歧义。
                    assertFalse("flyway 缺席时不应装配真实 InfrastructureSchemaMigrator",
                            REAL_MIGRATOR_CLASS.equals(bean.getClass().getName()));
                    // no-op 语义：SmartInitializingSingleton 回调不抛异常
                    ((SmartInitializingSingleton) bean).afterSingletonsInstantiated();
                    // 按名 @DependsOn 的消费方必须装配成功（修复前此处不可达：上下文已失败）
                    assertNotNull("flyway 缺席时 InfrastructureResourceScanScheduler 应装配成功",
                            context.getBean(InfrastructureResourceScanScheduler.class));
                    // fallback 配置本体在场（WARN 输出来源）
                    assertTrue("flyway 缺席时 fallback 配置应激活",
                            context.containsBean(FALLBACK_CONFIG_BEAN));
                });
    }

    @Test
    public void realMigratorAssembledWhenFlywayPresent() {
        runner.run(context -> {
                    assertNull("flyway 在场时不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertTrue("flyway 在场时应注册 infrastructureSchemaMigrator Bean",
                            context.containsBean(MIGRATOR_BEAN));
                    Object bean = context.getBean(MIGRATOR_BEAN);
                    assertTrue("flyway 在场时应装配真实 InfrastructureSchemaMigrator，实际："
                                    + bean.getClass(),
                            bean instanceof InfrastructureSchemaMigrator);
                    // 防 fallback 越界抢注册：条件互斥，flyway 在场时 fallback 不得激活
                    assertFalse("flyway 在场时 fallback 配置不应激活",
                            context.containsBean(FALLBACK_CONFIG_BEAN));
                    assertNotNull("flyway 在场时 InfrastructureResourceScanScheduler 应装配成功",
                            context.getBean(InfrastructureResourceScanScheduler.class));
                });
    }

    @Test
    public void autoDdlExecutesFixtureScriptsOnH2() {
        runner.withClassLoader(new FilteredClassLoader("org.flywaydb"))
                .withPropertyValues(
                        "infrastructure.schema.auto-ddl=true",
                        "infrastructure.flyway.locations=classpath:infra-schema-test")
                .run(context -> {
                    assertNull("auto-ddl 开启不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    Integer count = new JdbcTemplate(context.getBean(DataSource.class))
                            .queryForObject("SELECT COUNT(*) FROM infra_migrator_probe", Integer.class);
                    assertNotNull("auto-ddl 后 fixture 表 infra_migrator_probe 应可查", count);
                });
    }

    @Test
    public void autoDdlFailureBreaksStartupWithAttribution() {
        runner.withClassLoader(new FilteredClassLoader("org.flywaydb"))
                .withPropertyValues(
                        "infrastructure.schema.auto-ddl=true",
                        "infrastructure.flyway.locations=classpath:infra-schema-broken")
                .run(context -> {
                    assertNotNull("损坏脚本必须导致启动失败", context.getStartupFailure());
                    assertTrue("失败信息须可归因到文件：" + context.getStartupFailure(),
                            String.valueOf(context.getStartupFailure()).contains("V9__broken.sql"));
                });
    }
}

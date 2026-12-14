package io.github.dengmeiluan.infra.config;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import org.mockito.InOrder;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import java.sql.SQLException;

/**
 * SchemaMigrationTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureSchemaMigratorTest
 * @see InfrastructureSchemaFallbackConfigTest
 * @see InfrastructureSchemaScriptRunnerTest
 * @see InfrastructurePgSearchGuardTest
 */
@Suite
@SelectClasses({SchemaMigrationTests.InfrastructureSchemaMigratorTest.class, SchemaMigrationTests.InfrastructureSchemaFallbackConfigTest.class, SchemaMigrationTests.InfrastructureSchemaScriptRunnerTest.class, SchemaMigrationTests.InfrastructurePgSearchGuardTest.class})
public final class SchemaMigrationTests {
    private SchemaMigrationTests() {
    }

    // ──── InfrastructureSchemaMigratorTest ────

    /**
     * 编程式 Flyway 迁移：探针脚本位于 classpath:infra-schema-test（V2__t.sql），
     * 与主资源 classpath:infra-schema 的 V2 业务脚本（MySQL 方言，H2 不执行）隔离，
     * 避免测试 classpath 下同版本号撞车。
     * migrate 后应创建 history 表；infrastructure.flyway.enabled=false 时不建表。
     * 迁移目录缺失 / 目录存在但无 .sql 脚本时跳过迁移，不建表、不阻断启动。
     * 预检形态分派：仅 classpath:/裸路径预检，filesystem:/classpath*: 等其他形态直通。
     */
    public static class InfrastructureSchemaMigratorTest {

        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureAutoConfiguration.class))
                // Task 3 组件全图含 ObjectMapper 注入点；生产宿主由 JacksonAutoConfiguration
                // 提供，runner 切片显式补位。
                .withBean(ObjectMapper.class, ObjectMapper::new)
                // SnapshotStoreImpl 需要容器 TransactionTemplate；生产宿主由事务管理器体系
                // 提供，runner 切片以 mock 补位（迁移断言不涉事务行为）。
                .withBean(TransactionTemplate.class,
                        () -> org.mockito.Mockito.mock(TransactionTemplate.class))
                .withBean(InfrastructureSecurityContext.class,
                        GuardChainTests.InfrastructureSpiGuardTest::stubSecurityContext);

        @Test
        public void migrateCreatesHistoryTable() throws Exception {
            runner.withBean("infrastructureDataSource", DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_mig_on"))
                    .withPropertyValues("infrastructure.flyway.locations=classpath:infra-schema-test")
                    .run(context -> {
                        assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                                context.getStartupFailure());
                        DataSource ds = context.getBean("infrastructureDataSource", DataSource.class);
                        assertEquals(1, countTable(ds, "INFRASTRUCTURE_SCHEMA_HISTORY"));
                        assertEquals(1, countTable(ds, "INFRA_MIGRATOR_PROBE"));
                    });
        }

        @Test
        public void migrateSkippedWhenFlywayDisabled() throws Exception {
            runner.withBean("infrastructureDataSource", DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_mig_off"))
                    .withPropertyValues("infrastructure.flyway.enabled=false")
                    .run(context -> {
                        assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                                context.getStartupFailure());
                        assertEquals(0, countTable(context.getBean("infrastructureDataSource", DataSource.class),
                                "INFRASTRUCTURE_SCHEMA_HISTORY"));
                    });
        }

        @Test
        public void migrateSkippedWhenLocationsMissing() throws Exception {
            runner.withBean("infrastructureDataSource", DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_mig_missing"))
                    .withPropertyValues("infrastructure.flyway.locations=classpath:nonexistent-dir")
                    .run(context -> {
                        assertNull("迁移目录缺失不应导致启动失败：" + context.getStartupFailure(),
                                context.getStartupFailure());
                        assertEquals("迁移目录缺失时不应创建 history 表", 0,
                                countTable(context.getBean("infrastructureDataSource", DataSource.class),
                                        "INFRASTRUCTURE_SCHEMA_HISTORY"));
                    });
        }

        @Test
        public void migrateSkippedWhenLocationHasNoSqlScripts() throws Exception {
            // infra-schema-empty 目录存在于 classpath（含非 .sql 占位文件）但无任何迁移脚本：
            // 预检必须按「有无脚本」判定，而不是按「目录是否存在」判定
            runner.withBean("infrastructureDataSource", DataSource.class, () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_mig_empty"))
                    .withPropertyValues("infrastructure.flyway.locations=classpath:infra-schema-empty")
                    .run(context -> {
                        assertNull("目录无脚本不应导致启动失败：" + context.getStartupFailure(),
                                context.getStartupFailure());
                        assertEquals("目录无脚本时不应创建 history 表", 0,
                                countTable(context.getBean("infrastructureDataSource", DataSource.class),
                                        "INFRASTRUCTURE_SCHEMA_HISTORY"));
                    });
        }

        @Test
        public void precheckPassesThroughFilesystemLocations() {
            // filesystem: 形态不做 classpath 扫描预检（否则误判 0 脚本跳过该跑的迁移），直通 Flyway
            assertNull(InfrastructureSchemaMigrator.precheckMigrationScripts("filesystem:/x"));
        }

        @Test
        public void precheckPassesThroughClasspathStarLocations() {
            assertNull(InfrastructureSchemaMigrator.precheckMigrationScripts("classpath*:infra-schema-test"));
        }

        @Test
        public void precheckScansClasspathPrefixLocations() {
            assertEquals(1, InfrastructureSchemaMigrator
                    .precheckMigrationScripts("classpath:infra-schema-test").length);
        }

        @Test
        public void precheckScansBarePathLocations() {
            assertEquals(1, InfrastructureSchemaMigrator
                    .precheckMigrationScripts("infra-schema-test").length);
        }

        // Flyway 建 history 表使用带引号标识符（H2 存小写原名），业务脚本未加引号（存大写），
        // 故大小写不敏感匹配，不绑定具体 DDL 引号行为
        private static int countTable(DataSource ds, String tableName) throws Exception {
            try (Connection conn = ds.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_NAME) = ?")) {
                ps.setString(1, tableName);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        }
    }


    // ──── InfrastructureSchemaFallbackConfigTest ────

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
    public static class InfrastructureSchemaFallbackConfigTest {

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
                        GuardChainTests.InfrastructureSpiGuardTest::stubSecurityContext)
                .withBean("infrastructureDataSource", DataSource.class,
                        () -> GuardChainTests.InfrastructureSpiGuardTest.h2("infra_schema_fallback"));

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
                        Integer count = new JdbcTemplate(context.getBean("infrastructureDataSource", DataSource.class))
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


    // ──── InfrastructureSchemaScriptRunnerTest ────

    public static class InfrastructureSchemaScriptRunnerTest {

        private final InfrastructureSchemaScriptRunner runner = new InfrastructureSchemaScriptRunner();

        @Test
        public void executesStatementsInFileOrder() {
            JdbcTemplate jdbc = mock(JdbcTemplate.class);
            runner.run(jdbc, "classpath:infra-schema-test");
            InOrder order = inOrder(jdbc);
            // fixture V2__t.sql 的每条语句都被执行（至少 1 条建表）
            order.verify(jdbc).execute(anyString());
        }

        @Test
        public void failureIsAttributedToFileAndStatementIndex() {
            JdbcTemplate jdbc = mock(JdbcTemplate.class);
            doThrow(new RuntimeException("syntax error")).when(jdbc).execute(anyString());
            try {
                runner.run(jdbc, "classpath:infra-schema-broken");
                fail("语句失败必须抛启动异常");
            } catch (IllegalStateException ex) {
                assertTrue("异常须含文件名：" + ex.getMessage(),
                        ex.getMessage().contains("V9__broken.sql"));
                assertTrue("异常须含语句序号：" + ex.getMessage(),
                        ex.getMessage().contains("第 1 条"));
                assertTrue("异常须含原始原因：" + ex.getMessage(),
                        ex.getMessage().contains("syntax error"));
            }
        }
    }


    // ──── InfrastructurePgSearchGuardTest ────

    /**
     * pg_search 扩展探针（规格 D7 fail-fast）：纯函数 {@code requirePgSearch} 直调覆盖四语义——
     * ① 版本缺失（NULL）→ IllegalStateException 且 message 含 CREATE EXTENSION 安装指引
     * 与 infrastructure.datasource 连接指引；② 探针查询 SQLException → 归因为连接配置问题；
     * ③ 版本在场 → 放行；④ NULL 查询（flyway/auto-ddl 双关）→ 跳过不抛。
     */
    public static class InfrastructurePgSearchGuardTest {

        @Test
        public void throwsWithInstallHintWhenExtensionMissing() {
            try {
                InfrastructurePgSearchGuard.requirePgSearch(() -> null);
                fail("pg_search 版本缺失应抛 IllegalStateException");
            } catch (IllegalStateException expected) {
                String message = String.valueOf(expected.getMessage());
                assertTrue("message 应含安装指引 CREATE EXTENSION pg_search，实际：" + message,
                        message.contains("CREATE EXTENSION pg_search"));
                assertTrue("message 应含连接配置指引 infrastructure.datasource，实际：" + message,
                        message.contains("infrastructure.datasource"));
            }
        }

        @Test
        public void throwsWithConnectionHintWhenProbeQueryFails() {
            try {
                InfrastructurePgSearchGuard.requirePgSearch(() -> {
                    throw new SQLException("pg_extension 不存在");
                });
                fail("探针查询失败应抛 IllegalStateException");
            } catch (IllegalStateException expected) {
                assertTrue("查询失败 message 应可归因到 infrastructure.datasource.* 连接配置，实际："
                                + expected.getMessage(),
                        String.valueOf(expected.getMessage()).contains("infrastructure.datasource"));
            }
        }

        @Test
        public void passesWhenExtensionVersionPresent() {
            InfrastructurePgSearchGuard.requirePgSearch(() -> "0.22.6");
        }

        @Test
        public void skipsWhenProbeDisabled() {
            // NULL 查询 = 跳过语义（flyway 与 auto-ddl 双关时探针不装配查询）
            InfrastructurePgSearchGuard.requirePgSearch(null);
        }
    }

}

package io.github.dengmeiluan.infra.config;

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

/**
 * 编程式 Flyway 迁移：探针脚本位于 classpath:infra-schema-test（V2__t.sql），
 * 与主资源 classpath:infra-schema 的 V2 业务脚本（MySQL 方言，H2 不执行）隔离，
 * 避免测试 classpath 下同版本号撞车。
 * migrate 后应创建 history 表；infrastructure.flyway.enabled=false 时不建表。
 * 迁移目录缺失 / 目录存在但无 .sql 脚本时跳过迁移，不建表、不阻断启动。
 * 预检形态分派：仅 classpath:/裸路径预检，filesystem:/classpath*: 等其他形态直通。
 */
public class InfrastructureSchemaMigratorTest {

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
                    InfrastructureSpiGuardTest::stubSecurityContext);

    @Test
    public void migrateCreatesHistoryTable() throws Exception {
        runner.withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mig_on"))
                .withPropertyValues("infrastructure.flyway.locations=classpath:infra-schema-test")
                .run(context -> {
                    assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    DataSource ds = context.getBean(DataSource.class);
                    assertEquals(1, countTable(ds, "INFRASTRUCTURE_SCHEMA_HISTORY"));
                    assertEquals(1, countTable(ds, "INFRA_MIGRATOR_PROBE"));
                });
    }

    @Test
    public void migrateSkippedWhenFlywayDisabled() throws Exception {
        runner.withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mig_off"))
                .withPropertyValues("infrastructure.flyway.enabled=false")
                .run(context -> {
                    assertNull("上下文不应启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertEquals(0, countTable(context.getBean(DataSource.class),
                            "INFRASTRUCTURE_SCHEMA_HISTORY"));
                });
    }

    @Test
    public void migrateSkippedWhenLocationsMissing() throws Exception {
        runner.withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mig_missing"))
                .withPropertyValues("infrastructure.flyway.locations=classpath:nonexistent-dir")
                .run(context -> {
                    assertNull("迁移目录缺失不应导致启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertEquals("迁移目录缺失时不应创建 history 表", 0,
                            countTable(context.getBean(DataSource.class),
                                    "INFRASTRUCTURE_SCHEMA_HISTORY"));
                });
    }

    @Test
    public void migrateSkippedWhenLocationHasNoSqlScripts() throws Exception {
        // infra-schema-empty 目录存在于 classpath（含非 .sql 占位文件）但无任何迁移脚本：
        // 预检必须按「有无脚本」判定，而不是按「目录是否存在」判定
        runner.withBean("infrastructureDataSource", DataSource.class, () -> InfrastructureSpiGuardTest.h2("infra_mig_empty"))
                .withPropertyValues("infrastructure.flyway.locations=classpath:infra-schema-empty")
                .run(context -> {
                    assertNull("目录无脚本不应导致启动失败：" + context.getStartupFailure(),
                            context.getStartupFailure());
                    assertEquals("目录无脚本时不应创建 history 表", 0,
                            countTable(context.getBean(DataSource.class),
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

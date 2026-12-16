package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-26 生产事故回归（QA PolarDB 存储楔死期部署）：连接级故障不得拖垮整个门户。
 *
 * <p>事故链：Flyway/探针在 {@code getConnection()} 上撞
 * {@code PSQLException: I/O error occurred while sending to the backend}（SQLState 08006）
 * → 判启动失败 → 与 PG 无关的门户也一起不可用，且失败 JVM 因非守护线程悬着不退出。
 *
 * <p>本测试钉三件事：① 连接级 vs 确定性失败的分类；② 迁移在连接级失败时降级并后台补跑；
 * ③ pg_search 探针在连接级失败时跳过、扩展真缺失时仍 fail-fast。
 */
class InfrastructureStartupResilienceTest {

    // ── 分类器 ────────────────────────────────────────────────────────────

    @Test
    void connectivityClassifierRecognizesDriverIoAndAdminShutdown() {
        assertTrue(InfrastructureConnectivityFailures.isConnectivity(
                new PSQLException("An I/O error occurred while sending to the backend.",
                        PSQLState.CONNECTION_FAILURE)));
        assertTrue(InfrastructureConnectivityFailures.isConnectivity(
                new SQLException("terminating connection due to administrator command", "57P01")));
        assertTrue(InfrastructureConnectivityFailures.isConnectivity(
                new RuntimeException("wrapped", new SQLException("Connection refused", PSQLState.CONNECTION_FAILURE.getState()))));
        assertTrue(InfrastructureConnectivityFailures.isConnectivity(
                new IllegalStateException("cause chain", new RuntimeException("EOFException"))));
        assertTrue(InfrastructureConnectivityFailures.isConnectivity(
                new IllegalStateException("pg_search probe", new PSQLException(
                        "ERROR: canceling statement due to statement timeout",
                        PSQLState.QUERY_CANCELED))));
    }

    @Test
    void connectivityClassifierKeepsDeterministicFailuresFatal() {
        assertFalse(InfrastructureConnectivityFailures.isConnectivity(
                new IllegalStateException("[Infrastructure] 2.0.0 起检索依赖 pg_search（BM25）……未安装")));
        assertFalse(InfrastructureConnectivityFailures.isConnectivity(
                new RuntimeException("FlywayValidateException: checksum mismatch for V5")));
        assertFalse(InfrastructureConnectivityFailures.isConnectivity(
                new PSQLException("duplicate key value violates unique constraint",
                        PSQLState.UNIQUE_VIOLATION)));
    }

    // ── 迁移器：连接级失败 → 降级 + 后台补跑 ─────────────────────────────

    private static InfrastructureSchemaMigrator migrator(FakeMigrator fake) {
        return fake;
    }

    /** 用子类截断真实 Flyway：首轮抛连接级故障，补跑成功。 */
    private static final class FakeMigrator extends InfrastructureSchemaMigrator {
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch retried = new CountDownLatch(1);
        private final RuntimeException firstFailure;

        FakeMigrator(RuntimeException firstFailure) {
            super(null, flywayEnabledProperties());
            this.firstFailure = firstFailure;
            overrideRetryDelaysForTest(10, 10);
        }

        @Override
        void runMigration(InfrastructureProperties.Flyway flyway) {
            if (calls.incrementAndGet() == 1 && firstFailure != null) {
                throw firstFailure;
            }
            retried.countDown();
        }
    }

    private static InfrastructureProperties flywayEnabledProperties() {
        InfrastructureProperties properties = new InfrastructureProperties();
        properties.getFlyway().setEnabled(true);
        return properties;
    }

    @Test
    void migrationDegradesAndRetriesWhenDatabaseIsUnreachable() throws Exception {
        FakeMigrator fake = new FakeMigrator(new RuntimeException("boot",
                new PSQLException("An I/O error occurred while sending to the backend.",
                        PSQLState.CONNECTION_FAILURE)));
        assertDoesNotThrow(fake::afterSingletonsInstantiated,
                "连接级故障必须降级启动，而不是抛给 Spring 上下文");
        assertTrue(fake.retried.await(3, TimeUnit.SECONDS), "后台补跑没有发生");
        assertEquals(2, fake.calls.get());
    }

    @Test
    void migrationStillFailsFastOnDeterministicError() {
        FakeMigrator fake = new FakeMigrator(
                new RuntimeException("FlywayValidateException: checksum mismatch for V5"));
        assertThrows(RuntimeException.class, fake::afterSingletonsInstantiated,
                "确定性失败（checksum/SQL）必须保持 fail-fast");
        assertEquals(1, fake.calls.get());
    }

    // ── pg_search 探针：连不上降级 / 扩展缺失仍失败 ─────────────────────

    @Test
    void guardSkipsWhenDatabaseIsUnreachable() {
        DataSource unreachable = failingDataSource(
                new PSQLException("An I/O error occurred while sending to the backend.",
                        PSQLState.CONNECTION_FAILURE));
        assertDoesNotThrow(() -> new InfrastructurePgSearchGuard(unreachable, true)
                .afterSingletonsInstantiated());
    }

    @Test
    void guardStillFailsWhenExtensionIsMissing() {
        DataSource withoutExtension = emptyExtensionDataSource();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new InfrastructurePgSearchGuard(withoutExtension, true)
                        .afterSingletonsInstantiated());
        assertTrue(failure.getMessage().contains("pg_search"),
                "扩展缺失的文案必须点名扩展：" + failure.getMessage());
    }

    // ── 总开关关闭：MCP 端点独立可用，调度器缺席但不拖垮启动 ──

    @Test
    void mcpContextSurvivesWithCoreDataPlaneDisabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureMcpAutoConfiguration.class))
                .withPropertyValues("infrastructure.enabled=false", "infrastructure.mcp.enabled=true")
                .withBean(io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger.class,
                        () -> (io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger) event -> { })
                .withBean(com.fasterxml.jackson.databind.ObjectMapper.class,
                        com.fasterxml.jackson.databind.ObjectMapper::new)
                .run(context -> {
                    assertFalse(context.containsBean("infrastructureMcpToolDispatcher"),
                            "核心数据面关闭时调度器不得装配（缺核心 Bean 会导致启动失败）");
                    assertTrue(context.containsBean("infrastructureMcpJsonRpcHandler"),
                            "端点处理器必须在（MCP 独立开门是既定合法形态）");
                });
    }

    // ── 数据源替身（Proxy，免 Mockito） ─────────────────────────────────

    private static DataSource failingDataSource(SQLException failure) {
        return (DataSource) Proxy.newProxyInstance(
                InfrastructureStartupResilienceTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        throw failure;
                    }
                    return null;
                });
    }

    private static DataSource emptyExtensionDataSource() {
        ResultSet resultSet = (ResultSet) Proxy.newProxyInstance(
                InfrastructureStartupResilienceTest.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    if ("next".equals(method.getName())) {
                        return Boolean.FALSE;
                    }
                    return null;
                });
        Statement statement = (Statement) Proxy.newProxyInstance(
                InfrastructureStartupResilienceTest.class.getClassLoader(),
                new Class<?>[]{Statement.class},
                (proxy, method, args) -> {
                    if ("executeQuery".equals(method.getName())) {
                        return resultSet;
                    }
                    return null;
                });
        Connection connection = (Connection) Proxy.newProxyInstance(
                InfrastructureStartupResilienceTest.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("createStatement".equals(method.getName())) {
                        return statement;
                    }
                    if ("close".equals(method.getName())) {
                        return null;
                    }
                    return null;
                });
        return (DataSource) Proxy.newProxyInstance(
                InfrastructureStartupResilienceTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    if ("getConnection".equals(method.getName())) {
                        return connection;
                    }
                    return null;
                });
    }
}

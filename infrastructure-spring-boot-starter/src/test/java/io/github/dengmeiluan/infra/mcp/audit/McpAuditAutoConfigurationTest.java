package io.github.dengmeiluan.infra.mcp.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureMcpAutoConfiguration;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpResourceReader;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * P2/P3 的**装配面**契约：审计存储选档（jdbc / memory）+ 新组件的注入关系。
 *
 * <p>为什么单列：这些 bean 之间的「谁软取、谁硬依赖」决定了宿主缺组件时是
 * 优雅降级还是启动即炸。{@code McpEndpointTests} 那组只覆盖了 P1 的三件套，
 * P2/P3 新增的 {@code auditStore / recorder / resourceReader} 一条都没被装配面验证过。
 */
class McpAuditAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureMcpAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(InfrastructureAuditLogger.class, NoOpInfrastructureAuditLogger::new)
            .withBean(InfrastructurePlatformLinkService.class,
                    () -> mock(InfrastructurePlatformLinkService.class))
            .withBean(InfrastructureConnectionService.class,
                    () -> mock(InfrastructureConnectionService.class))
            .withBean(InfrastructureResourceLocatorService.class,
                    () -> mock(InfrastructureResourceLocatorService.class))
            .withPropertyValues("infrastructure.enabled=false");

    private static DataSource h2(String name) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:" + name
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    @Test
    void disabledMcpRegistersNoAuditComponents() {
        runner.withPropertyValues("infrastructure.mcp.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(McpCallAuditStore.class));
    }

    @Test
    void withoutDataSourceFallsBackToInMemoryAndSaysSo() {
        runner.withPropertyValues("infrastructure.mcp.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(McpCallAuditStore.class);
            assertThat(context.getBean(McpCallAuditStore.class))
                    .isInstanceOf(InMemoryMcpCallAuditStore.class);
            McpCallAuditRecorder recorder = context.getBean(McpCallAuditRecorder.class);
            assertThat(recorder.source()).isEqualTo("memory");
            assertThat(recorder.isDurable()).isFalse();
        });
    }

    @Test
    void withHostDataSourceSwitchesToJdbcAndReportsPersistent() {
        runner.withBean("dataSource", DataSource.class, () -> h2("mcp_audit_wiring"))
                .withPropertyValues("infrastructure.mcp.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(McpCallAuditStore.class);
                    assertThat(context.getBean(McpCallAuditStore.class))
                            .isInstanceOf(JdbcMcpCallAuditStore.class);
                    McpCallAuditRecorder recorder = context.getBean(McpCallAuditRecorder.class);
                    assertThat(recorder.source()).isEqualTo("persistent");
                    assertThat(recorder.isDurable()).isTrue();

                    // 真的能写进去（证明建表成功、映射可用，而不只是 Bean 类型对）
                    McpCallAudit record = new McpCallAudit();
                    record.setMethod("tools/call");
                    record.setTool("infra_connections");
                    record.setAt(System.currentTimeMillis());
                    record.setOk(true);
                    record.setRequestId("wiring-req");
                    recorder.record(record);
                    assertThat(recorder.list(null, 10)).hasSize(1);
                });
    }

    @Test
    void brokenDataSourceDegradesToMemoryInsteadOfFailingStartup() {
        // URL 指向不可达的库：建表必然失败 → 必须降级内存档，而不是让宿主起不来
        DriverManagerDataSource broken = new DriverManagerDataSource();
        broken.setDriverClassName("org.h2.Driver");
        broken.setUrl("jdbc:h2:tcp://127.0.0.1:1/never;IFEXISTS=TRUE");
        broken.setUsername("sa");
        broken.setPassword("");

        runner.withBean("dataSource", DataSource.class, () -> broken)
                .withPropertyValues("infrastructure.mcp.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(McpCallAuditStore.class);
                    assertThat(context.getBean(McpCallAuditStore.class))
                            .as("建表失败必须降级内存档：审计丢的是历史，不该让应用起不来")
                            .isInstanceOf(InMemoryMcpCallAuditStore.class);
                });
    }

    @Test
    void handlerAndControllerGetTheAuditRecorderWired() {
        runner.withPropertyValues("infrastructure.mcp.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(McpCallAuditRecorder.class);
            assertThat(context).hasSingleBean(McpJsonRpcHandler.class);
            assertThat(context).hasSingleBean(McpController.class);
            assertThat(context).hasSingleBean(McpResourceReader.class);
            assertThat(context).hasSingleBean(McpToolDispatcher.class);
        });
    }
}

package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureMcpAutoConfiguration;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 自动配置接线契约：infrastructure.mcp.enabled 默认关闭时 MCP 端点不装配（fail-closed）；
 * 开启后 McpController/Handler/Registry 单例就位。补足「组件各自单测」未覆盖的装配面。
 */
class InfrastructureMcpAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureMcpAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(InfrastructureAuditLogger.class, NoOpInfrastructureAuditLogger::new)
            .withBean(InfrastructurePlatformLinkService.class,
                    () -> mock(InfrastructurePlatformLinkService.class))
            .withBean(InfrastructureConnectionService.class,
                    () -> mock(InfrastructureConnectionService.class))
            .withBean(InfrastructureResourceLocatorService.class,
                    () -> mock(InfrastructureResourceLocatorService.class));

    @Test
    void mcpBeansAbsentWhenDisabled() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(McpController.class);
            assertThat(context).doesNotHaveBean(McpJsonRpcHandler.class);
        });
    }

    @Test
    void mcpBeansPresentWhenEnabled() {
        runner.withPropertyValues("infrastructure.mcp.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(McpController.class);
            assertThat(context).hasSingleBean(McpJsonRpcHandler.class);
            assertThat(context).hasSingleBean(McpToolRegistry.class);
            assertThat(context).hasSingleBean(McpAccessService.class);
        });
    }
}

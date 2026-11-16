package io.github.dengmeiluan.infra.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpAccessService;
import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.mcp.McpJsonRpcHandler;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpToolDispatcher;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP 外部接入自动装配。默认关闭：仅当 infrastructure.mcp.enabled=true 时装配。
 * 所有 bean 均 @ConditionalOnMissingBean——宿主可替换（如自定义 McpToolDispatcher 接自有能力）。
 */
@Configuration
@ConditionalOnProperty(prefix = "infrastructure.mcp", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(McpProperties.class)
public class InfrastructureMcpAutoConfiguration {

    @Bean("infrastructureMcpToolRegistry")
    @ConditionalOnMissingBean
    public McpToolRegistry mcpToolRegistry() {
        return new McpToolRegistry();
    }

    @Bean("infrastructureMcpAccessService")
    @ConditionalOnMissingBean
    public McpAccessService mcpAccessService(McpProperties properties,
                                             InfrastructureAuditLogger auditLogger) {
        return new McpAccessService(properties, auditLogger);
    }

    @Bean("infrastructureMcpToolDispatcher")
    @ConditionalOnMissingBean
    public McpToolDispatcher mcpToolDispatcher(ObjectProvider<InfrastructurePlatformLinkService> platformLinkProvider,
                                               InfrastructureConnectionService connectionService,
                                               InfrastructureResourceLocatorService resourceLocatorService,
                                               ObjectProvider<InfrastructureConfigCenterService> configCenterProvider) {
        // 配置中心默认关闭：用 ObjectProvider 取值，未装配时传 null——
        // infra_config_center 的每个 action 都会 fail-closed，不会误放行
        // 平台链接同理软注入（2026-11-16 真实宿主 boot 实证）：MCP 允许独立于核心开门
        // （infrastructure.enabled=false + mcp.enabled=true 是合法形态，见
        // McpProductionWriteE2ETest），核心未装配时平台链接工具优雅拒绝而非炸启动。
        return new McpToolInvoker(platformLinkProvider == null ? null : platformLinkProvider.getIfAvailable(),
                connectionService, resourceLocatorService,
                configCenterProvider == null ? null : configCenterProvider.getIfAvailable());
    }

    @Bean("infrastructureMcpJsonRpcHandler")
    @ConditionalOnMissingBean
    public McpJsonRpcHandler mcpJsonRpcHandler(McpToolRegistry registry,
                                               McpAccessService accessService,
                                               McpToolDispatcher dispatcher,
                                               ObjectMapper objectMapper) {
        return new McpJsonRpcHandler(registry, accessService, dispatcher, objectMapper);
    }

    @Bean("infrastructureMcpController")
    @ConditionalOnMissingBean
    public McpController mcpController(McpJsonRpcHandler handler, McpProperties properties) {
        // 端点路径随 infrastructure.mcp.path 走（宿主可能与其它 MCP 共存，需可配置）
        return new McpController(handler, properties.getPath());
    }

    /**
     * 运营面板的只读数据面。**刻意也挂在 mcp.enabled 闸门内**：
     * 但注意它与 MCP 端点不同——即使 MCP 关着，宿主也可能需要看到「它关着」这件事，
     * 所以当前实现随开关走；若将来需要「关闭状态下也能检查」，把本 bean 移到
     * 非条件装配即可，面板自身已能正确表达 enabled=false。
     */
    @Bean("infrastructureMcpAdminController")
    @ConditionalOnMissingBean
    public io.github.dengmeiluan.infra.mcp.McpAdminController mcpAdminController(
            McpProperties properties, McpToolRegistry registry) {
        return new io.github.dengmeiluan.infra.mcp.McpAdminController(properties, registry);
    }
}

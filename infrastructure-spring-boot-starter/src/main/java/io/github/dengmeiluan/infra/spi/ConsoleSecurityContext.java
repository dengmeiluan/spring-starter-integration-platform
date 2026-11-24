package io.github.dengmeiluan.infra.spi;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 独立模式（infrastructure.mode=console）内置鉴权：返回固定控制台用户，授予全部 infra:* 权限。
 *
 * <p><b>安全边界</b>：仅由 {@code InfrastructureConsoleModeAutoConfiguration} 在
 * {@code infrastructure.mode=console} 且宿主未提供 {@link InfrastructureSecurityContext} 时装配；
 * 用于独立/本机运行（如 demo-host、独立 server），**切勿在生产宿主启用此模式**。
 * 宿主自有实现经 {@code @ConditionalOnMissingBean} 优先，永远不会被本类顶替。
 */
public class ConsoleSecurityContext implements InfrastructureSecurityContext {

    /**
     * 独立模式内置用户的权限全集。
     *
     * <p><b>2026-11-16 修正</b>：这里此前只给了 5 个（connection:view/config/refresh、
     * resource-locator:view/config），但类注释写的是「授予全部 infra:* 权限」——
     * 实测后果是独立/demo 模式下有两个页面直接变成权限死页：
     * <ul>
     *   <li>服务配置中心页（{@code InfrastructureConfigCenterController} 要 {@code infra:config:view}）</li>
     *   <li>MCP 工具面（{@code McpAdminController} 要 {@code infra:mcp:overview}）</li>
     * </ul>
     * 还差一个 {@code infra:resource-locator:refresh}（WS 资源刷新）。
     * 现在按「全量」补齐，并有一条守卫测试（console 的 spiContractAccuracy）
     * 要求本集合覆盖主代码里出现的每一个 {@code infra:*} 权限串——再漏就会红。
     */
    static final Set<String> ALL_INFRA_PERMISSIONS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "infra:connection:view",
                    "infra:connection:config",
                    "infra:connection:refresh",
                    // 2026-11-24：生产导出（DBX 全量/生产行）——超管专属，独立模式一并授予
                    "infra:connection:export-production",
                    "infra:resource-locator:view",
                    "infra:resource-locator:config",
                    "infra:resource-locator:refresh",
                    "infra:config:view",
                    "infra:config:write",
                    "infra:mcp:overview")));

    private final InfraUser consoleUser =
            new InfraUser(0L, "console", ALL_INFRA_PERMISSIONS);

    @Override
    public InfraUser currentUser() {
        return consoleUser;
    }

    @Override
    public InfraUser authenticateToken(String token) {
        // 独立模式：任意非空 token 视为合法（仍拒绝空 token，保持 fail-closed 形状）。
        return token == null || token.trim().isEmpty() ? null : consoleUser;
    }
}

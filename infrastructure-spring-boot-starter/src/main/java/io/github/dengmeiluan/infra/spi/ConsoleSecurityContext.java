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

    static final Set<String> ALL_INFRA_PERMISSIONS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "infra:connection:view",
                    "infra:connection:config",
                    "infra:connection:refresh",
                    "infra:resource-locator:view",
                    "infra:resource-locator:config")));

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

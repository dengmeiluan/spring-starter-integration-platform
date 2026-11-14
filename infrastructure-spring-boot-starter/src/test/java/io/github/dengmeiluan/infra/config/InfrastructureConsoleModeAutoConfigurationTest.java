package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.spi.ConsoleSecurityContext;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 独立模式内置鉴权接线：mode=client（默认）不装配；mode=console 补内置控制台用户。
 * 直接单测 ConsoleSecurityContext 的鉴权形状（非空 token 通过、空 token 拒绝）。
 */
class InfrastructureConsoleModeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InfrastructureConsoleModeAutoConfiguration.class));

    @Test
    void noBuiltInContextInClientMode() {
        runner.run(context -> assertThat(context).doesNotHaveBean(InfrastructureSecurityContext.class));
    }

    @Test
    void builtInContextProvidedInConsoleMode() {
        runner.withPropertyValues("infrastructure.mode=console").run(context -> {
            assertThat(context).hasSingleBean(InfrastructureSecurityContext.class);
            InfraUser user = context.getBean(InfrastructureSecurityContext.class).currentUser();
            assertTrue(user.hasPermission("infra:connection:view"));
            assertTrue(user.hasPermission("infra:resource-locator:config"));
        });
    }

    @Test
    void consoleContextGrantsAllPermissionsButRejectsBlankToken() {
        ConsoleSecurityContext context = new ConsoleSecurityContext();
        assertTrue(context.currentUser().hasPermission("infra:connection:refresh"));
        assertNull(context.authenticateToken(null));
        assertNull(context.authenticateToken("   "));
        assertTrue(context.authenticateToken("any").hasPermission("infra:connection:view"));
    }
}

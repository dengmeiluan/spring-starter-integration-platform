package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.spi.ConsoleSecurityContext;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 独立模式（infrastructure.mode=console）内置鉴权装配。
 *
 * <p>默认 mode=client：不装配本类，宿主必须提供 {@link InfrastructureSecurityContext}，
 * 缺失由 InfrastructureSpiGuard 启动期 fail-fast（既有契约不变）。
 * mode=console：宿主未提供 SPI 时补一个内置控制台用户，使 SpiGuard 可用，
 * 支撑独立/本机运行（demo-host / 独立 server）。宿主自有实现仍经
 * {@code @ConditionalOnMissingBean} 优先。
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "infrastructure", name = "mode", havingValue = "console")
public class InfrastructureConsoleModeAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureConsoleModeAutoConfiguration.class);

    @Bean("infrastructureConsoleModeSecurityContext")
    @ConditionalOnMissingBean(InfrastructureSecurityContext.class)
    public InfrastructureSecurityContext consoleSecurityContext() {
        log.warn("[Infrastructure] infrastructure.mode=console：已启用内置控制台鉴权（授予全部 infra:* 权限）。"
                + "仅限独立/本机运行，切勿在生产宿主启用此模式。");
        return new ConsoleSecurityContext();
    }
}

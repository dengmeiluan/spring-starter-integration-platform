package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.spi.ConsoleSecurityContext;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 独立模式（{@code infrastructure.mode=console}）内置鉴权装配。
 *
 * <p>默认 {@code mode=client}：不装配本类，宿主必须提供 {@link InfrastructureSecurityContext}，
 * 缺失由 {@code InfrastructureSpiGuard} 启动期 fail-fast。
 * {@code mode=console}：仅限独立/本机演示运行（如 {@code infrastructure-demo-host}）；
 * 若检测到激活了生产 Spring Profile（如 {@code prod} / {@code prd} / {@code production} /
 * {@code pro} / {@code live} / {@code online}），直接启动期 fail-fast 拒绝装配。
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "infrastructure", name = "mode", havingValue = "console")
public class InfrastructureConsoleModeAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureConsoleModeAutoConfiguration.class);

    private static final Set<String> PRODUCTION_PROFILE_TOKENS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("prod", "prd", "production", "pro", "live", "online")));

    @Bean("infrastructureConsoleModeSecurityContext")
    @ConditionalOnMissingBean(InfrastructureSecurityContext.class)
    public InfrastructureSecurityContext consoleSecurityContext(Environment environment) {
        String blockedProfile = findProductionProfile(environment);
        if (blockedProfile != null) {
            throw new IllegalStateException("[Infrastructure] 检测到生产 Spring Profile（"
                    + blockedProfile
                    + "），禁止启用 infrastructure.mode=console 匿名内置鉴权。"
                    + "生产环境必须使用默认 mode=client 并提供自定义 InfrastructureSecurityContext Bean。");
        }
        log.warn("[Infrastructure] infrastructure.mode=console：已启用内置控制台鉴权。"
                + "仅限独立/本机演示运行，切勿暴露于生产网络。");
        return new ConsoleSecurityContext();
    }

    static String findProductionProfile(Environment environment) {
        if (environment == null) {
            return null;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (isProductionProfile(profile)) {
                return profile;
            }
        }
        return null;
    }

    static boolean isProductionProfile(String profile) {
        if (profile == null || profile.trim().isEmpty()) {
            return false;
        }
        String normalized = profile.trim().toLowerCase(Locale.ROOT)
                .replace('_', '-').replace('.', '-').replace('/', '-')
                .replace('\\', '-').replace(':', '-').replace(' ', '-');
        for (String token : normalized.split("-")) {
            if (token.isEmpty()) {
                continue;
            }
            if (PRODUCTION_PROFILE_TOKENS.contains(token)) {
                return true;
            }
            if ((token.startsWith("prod") || token.startsWith("prd"))
                    && token.length() > (token.startsWith("prod") ? 4 : 3)
                    && Character.isDigit(token.charAt(token.startsWith("prod") ? 4 : 3))) {
                return true;
            }
        }
        return false;
    }
}

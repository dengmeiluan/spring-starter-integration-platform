package io.github.dengmeiluan.testapp;

import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.util.Arrays;
import java.util.LinkedHashSet;

/**
 * 测试专用最小启动类（@SpringBootTest 场景）。
 * 提供 SPI 测试桩：固定 InfraUser(1, "test", 全 4 权限)。
 * 当前随迁测试均为单元/切片测试，未直接引用本类；基建预留给后续集成测试形态。
 *
 * <p>包名刻意置于 io.github.dengmeiluan.testapp（非 io.github.dengmeiluan.infra 子包）：
 * starter 自动配置上的 @ComponentScan("io.github.dengmeiluan.infra") 在
 * ApplicationContextRunner 测试中会连 test-classes 一起扫描，若本类在扫描包内，
 * 其 @EnableAutoConfiguration 会把 Boot 全部自动配置（含 FlywayAutoConfiguration）
 * 涌入 runner 切片上下文、其 SPI 桩 Bean 与 runner withBean 注册的同类型桩撞车
 * （NoUniqueBeanDefinitionException）。挪包后由引用方显式 import 使用。
 */
@SpringBootApplication
public class TestApplication {

    @Bean
    public InfrastructureSecurityContext testInfrastructureSecurityContext() {
        return new InfrastructureSecurityContext() {
            @Override
            public InfraUser currentUser() {
                return testUser();
            }

            @Override
            public InfraUser authenticateToken(String token) {
                return testUser();
            }

            private InfraUser testUser() {
                return new InfraUser(1L, "test", new LinkedHashSet<>(Arrays.asList(
                        "infra:connection:view",
                        "infra:connection:config",
                        "infra:connection:refresh",
                        "infra:resource-locator:view",
                        "infra:resource-locator:config",
                        "infra:resource-locator:refresh")));
            }
        };
    }
}

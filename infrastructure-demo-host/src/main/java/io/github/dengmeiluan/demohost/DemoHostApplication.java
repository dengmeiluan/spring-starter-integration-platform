package io.github.dengmeiluan.demohost;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;

/**
 * 最小宿主示例。放在 io.github.dengmeiluan.demohost（**不在** io.github.dengmeiluan.infra 下），
 * 避免被 starter 自身的 {@code @ComponentScan("io.github.dengmeiluan.infra")} 扫到主类。
 *
 * <p>启动：{@code mvn spring-boot:run}（或 java -jar）。默认 mode=console + H2 + flyway 关闭，
 * 免 quotehub 亦可跑三中心控制台与 MCP（/mcp，key 见 application.yml）。
 */
@SpringBootApplication
@EnableWebSocket
public class DemoHostApplication {

    public static void main(String[] args) {
        SpringApplication.run(DemoHostApplication.class, args);
    }

    /**
     * 宿主提供 InfrastructureCache（SPI 覆盖）：强制进程内缓存，免 Redis。
     * 多实例生产部署应改为共享存储实现（RedisTemplate 等）。
     */
    @Bean
    public InfrastructureCache demoInfrastructureCache() {
        return new InMemoryInfrastructureCache();
    }
}

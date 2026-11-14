package io.github.dengmeiluan.infra.web.ws;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 注册基础设施域 WebSocket 端点 /ws/infrastructure（随 starter ComponentScan 装配）。
 * 宿主应用需标注 @EnableWebSocket（quotehub 已具备），starter 不重复标注。
 *
 * <p>放行来源用 setAllowedOrigins 而非 setAllowedOriginPatterns：后者是 Spring 5.3 新增 API，
 * 而 starter 的编译基线历史上是 Boot 2.3（Spring 5.2）——保持 5.2 API 让 starter 在
 * 2.3 / 2.7 两条宿主线上都能编。未开启 allowCredentials 时两者运行期行为一致
 * （响应 Access-Control-Allow-Origin: *）。
 */
@Configuration
public class InfrastructureWebSocketConfig implements WebSocketConfigurer {

    private final InfrastructureConnectionWebSocketHandler handler;

    public InfrastructureWebSocketConfig(InfrastructureConnectionWebSocketHandler handler) {
        this.handler = handler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/infrastructure").setAllowedOrigins("*");
    }
}

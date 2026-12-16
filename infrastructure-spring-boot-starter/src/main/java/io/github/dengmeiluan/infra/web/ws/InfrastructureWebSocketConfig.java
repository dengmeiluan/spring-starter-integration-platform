package io.github.dengmeiluan.infra.web.ws;

import io.github.dengmeiluan.infra.config.InfrastructureProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * 注册基础设施域 WebSocket 端点 {@code /ws/infrastructure}（随 starter ComponentScan 装配）。
 * 宿主应用需标注 {@code @EnableWebSocket}，starter 不重复标注。
 *
 * <p>来源校验默认 fail-closed（仅允许同源连接，不再硬编码 {@code "*"}）；
 * 需跨站接入时通过 {@code infrastructure.websocket.allowed-origin-patterns} 显式声明可信来源。
 */
@Configuration
public class InfrastructureWebSocketConfig implements WebSocketConfigurer {

    private final InfrastructureConnectionWebSocketHandler handler;
    private final InfrastructureProperties properties;

    public InfrastructureWebSocketConfig(InfrastructureConnectionWebSocketHandler handler) {
        this(handler, (InfrastructureProperties) null);
    }

    @Autowired
    public InfrastructureWebSocketConfig(InfrastructureConnectionWebSocketHandler handler,
                                         ObjectProvider<InfrastructureProperties> propertiesProvider) {
        this(handler, propertiesProvider == null ? null : propertiesProvider.getIfAvailable());
    }

    InfrastructureWebSocketConfig(InfrastructureConnectionWebSocketHandler handler,
                                  InfrastructureProperties properties) {
        this.handler = handler;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        WebSocketHandlerRegistration registration = registry.addHandler(handler, "/ws/infrastructure");
        List<String> patterns = normalizeOriginPatterns(properties);
        if (!patterns.isEmpty()) {
            registration.setAllowedOriginPatterns(patterns.toArray(new String[0]));
        }
    }

    static List<String> normalizeOriginPatterns(InfrastructureProperties properties) {
        List<String> normalized = new ArrayList<String>();
        if (properties == null || properties.getWebsocket() == null
                || properties.getWebsocket().getAllowedOriginPatterns() == null) {
            return normalized;
        }
        for (String raw : properties.getWebsocket().getAllowedOriginPatterns()) {
            if (raw != null && !raw.trim().isEmpty()) {
                normalized.add(raw.trim());
            }
        }
        return normalized;
    }
}

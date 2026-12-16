package io.github.dengmeiluan.infra.web.ws;

import io.github.dengmeiluan.infra.config.InfrastructureProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.Arrays;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WebSocket 端点来源白名单契约测试：默认同源（严禁硬编码 "*"），显式配置时走 setAllowedOriginPatterns。
 */
class InfrastructureWebSocketConfigTest {

    @Test
    void defaultsToSameOriginWithoutWildcard() {
        InfrastructureConnectionWebSocketHandler handler = mock(InfrastructureConnectionWebSocketHandler.class);
        WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
        WebSocketHandlerRegistration registration = mock(WebSocketHandlerRegistration.class);
        when(registry.addHandler(handler, "/ws/infrastructure")).thenReturn(registration);

        new InfrastructureWebSocketConfig(handler, new InfrastructureProperties())
                .registerWebSocketHandlers(registry);

        verify(registry).addHandler(handler, "/ws/infrastructure");
        verify(registration, never()).setAllowedOrigins(any(String[].class));
        verify(registration, never()).setAllowedOriginPatterns(any(String[].class));
    }

    @Test
    void appliesConfiguredAllowedOriginPatternsTrimmed() {
        InfrastructureConnectionWebSocketHandler handler = mock(InfrastructureConnectionWebSocketHandler.class);
        WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
        WebSocketHandlerRegistration registration = mock(WebSocketHandlerRegistration.class);
        when(registry.addHandler(handler, "/ws/infrastructure")).thenReturn(registration);

        InfrastructureProperties properties = new InfrastructureProperties();
        properties.getWebsocket().setAllowedOriginPatterns(Arrays.asList(
                " https://portal.example.com ", "  ", "https://*.internal.example.com"));

        new InfrastructureWebSocketConfig(handler, properties).registerWebSocketHandlers(registry);

        verify(registration, never()).setAllowedOrigins(any(String[].class));
        verify(registration).setAllowedOriginPatterns(
                "https://portal.example.com", "https://*.internal.example.com");
    }
}

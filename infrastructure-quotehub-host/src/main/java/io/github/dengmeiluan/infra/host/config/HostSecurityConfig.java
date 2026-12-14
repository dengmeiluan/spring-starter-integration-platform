package io.github.dengmeiluan.infra.host.config;

import io.github.dengmeiluan.infra.host.security.HostAuthenticationService;
import io.github.dengmeiluan.infra.host.security.HostJwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import jakarta.servlet.http.HttpServletResponse;

/**
 * 本服务的 HTTP 安全边界。
 *
 * <p><b>与 QuoteHub 主站的边界差异</b>：主站是「登录页 + 表单 + 一堆业务 API」，
 * 这里是「无登录页、只认 QuoteHub 签发的 Bearer token」——所以 csrf 关闭、会话无状态、
 * 不做 formLogin/httpBasic（否则会多出一个用不上的默认登录框）。</p>
 *
 * <p>放行面（每一条都有明确理由，不要顺手加宽）：</p>
 * <ul>
 *   <li>{@code /console/**}：starter 自带静态控制台，数据接口另受权限点保护；</li>
 *   <li>{@code /ws/infrastructure}：握手阶段由 {@code InfrastructureSecurityContext#authenticateToken}
 *       验 token（Servlet 过滤器拿不到 WS 帧里的凭据）；</li>
 *   <li>{@code /mcp}、{@code /mcp/**}：MCP 外部接入，鉴权是 starter 自己的 API key 体系；</li>
 *   <li>{@code /internal/sync/**}：只给同机 ES 独立服务拉取的内部端点，
 *       自身用 {@code X-Infra-Sync-Token} 常量时间比较（nginx 不应把它暴露到公网）；</li>
 *   <li>OPTIONS 与 {@code /error}：CORS 预检与 Spring Boot 错误转发。</li>
 * </ul>
 *
 * <p><b>{@code /api/**} 一律 authenticated</b>——绝不放行。
 * 其余未列出的路径 {@code denyAll}：本服务没有别的业务面，默认拒绝比默认放行安全。</p>
 */
@Configuration
@EnableWebSecurity
public class HostSecurityConfig {

    @Bean
    public SecurityFilterChain hostSecurityFilterChain(HttpSecurity http,
                                                       HostAuthenticationService authenticationService)
            throws Exception {
        http
                // 无 Cookie 会话：token 在 Authorization 头里，CSRF 无从谈起
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 控制台里有同源 iframe/预览场景，保留 sameOrigin
                .headers(headers -> headers
                        .frameOptions(frameOptions -> frameOptions.sameOrigin()))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/error", "/favicon.ico").permitAll()
                        .requestMatchers("/console", "/console/**").permitAll()
                        .requestMatchers("/ws/infrastructure").permitAll()
                        .requestMatchers("/mcp", "/mcp/**").permitAll()
                        .requestMatchers("/internal/sync/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, authException) ->
                                writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "{\"code\":401,\"message\":\"未登录或会话已失效\"}"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeJson(response, HttpServletResponse.SC_FORBIDDEN,
                                        "{\"code\":403,\"message\":\"无权访问\"}")))
                .addFilterBefore(new HostJwtAuthenticationFilter(authenticationService),
                        UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void writeJson(HttpServletResponse response, int status, String body) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(body);
    }
}

package io.github.dengmeiluan.infra.config;

import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * HTTP 请求 = 交互读（2.0.185）：进请求标 INTERACTIVE、出请求清除，保证请求线程及其
 * 提交的异步查询都走独立 read 池，不被扫描/预热/自愈占用。
 */
public class InfrastructureInteractiveRouteFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        InfrastructureReadRoute.enter();
        try {
            chain.doFilter(request, response);
        } finally {
            InfrastructureReadRoute.exit();
        }
    }
}

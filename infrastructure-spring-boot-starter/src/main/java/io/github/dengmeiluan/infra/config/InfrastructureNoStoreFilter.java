package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.common.InfrastructureRequestPath;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public final class InfrastructureNoStoreFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        boolean infrastructureRequest = InfrastructureRequestPath.matches(request);
        if (infrastructureRequest) {
            setNoStore(response);
        }
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (infrastructureRequest) {
                setNoStore(response);
            }
        }
    }

    private void setNoStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Pragma", "no-cache");
    }
}

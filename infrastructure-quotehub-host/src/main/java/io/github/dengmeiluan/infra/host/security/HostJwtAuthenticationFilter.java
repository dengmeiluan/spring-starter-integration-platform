package io.github.dengmeiluan.infra.host.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 复用 QuoteHub JWT 的 Bearer 认证过滤器。
 *
 * <p>行为契约：</p>
 * <ol>
 *   <li>没有 {@code Authorization: Bearer ...} 时<b>不</b>拦截，继续走链路由后面的授权规则裁决
 *       （控制台静态页、WS 握手、MCP、内部同步端点本来就该匿名可达）；</li>
 *   <li>有 token 但验签失败/过期/已拉黑/用户停用时<b>不抛异常</b>，只保持未认证——
 *       响应统一由 {@code AuthenticationEntryPoint} 给出 401，避免把「token 无效」渲染成 500；</li>
 *   <li>认证通过则把权限点塞进 {@link SimpleGrantedAuthority}，principal 用 {@link HostUser}，
 *       供 starter 的 {@code @PreAuthorize} 做按钮级门禁。</li>
 * </ol>
 *
 * <p>过滤器只读不写：不改 token、不进 Redis、不打印 Authorization 头。</p>
 */
public class HostJwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HostJwtAuthenticationFilter.class);

    private static final String BEARER_PREFIX = "Bearer ";

    private final HostAuthenticationService authenticationService;

    public HostJwtAuthenticationFilter(HostAuthenticationService authenticationService) {
        this.authenticationService = authenticationService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String header = request.getHeader("Authorization");
            if (header != null && header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                String token = header.substring(BEARER_PREFIX.length()).trim();
                HostUser user = authenticationService.authenticate(token);
                if (user != null) {
                    List<GrantedAuthority> authorities = new ArrayList<>(user.getPermissions().size());
                    for (String permission : user.getPermissions()) {
                        authorities.add(new SimpleGrantedAuthority(permission));
                    }
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(user, null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                    log.debug("JWT 认证通过: {} ({} 个权限点)", user.getUsername(), authorities.size());
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}

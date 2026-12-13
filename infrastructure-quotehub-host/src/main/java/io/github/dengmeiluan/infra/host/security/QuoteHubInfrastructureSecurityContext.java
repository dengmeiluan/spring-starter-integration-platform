package io.github.dengmeiluan.infra.host.security;

import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * starter 安全 SPI（{@code InfrastructureSecurityContext}）的本宿主实现。
 *
 * <p>两个入口语义必须一致（QuoteHub 主站嵌入时的既有口径）：</p>
 * <ul>
 *   <li>{@link #currentUser()}：HTTP 请求线程——过滤器已把 {@link HostUser} 放进
 *       SecurityContext，这里只做投影，不再查库；</li>
 *   <li>{@link #authenticateToken(String)}：WebSocket 握手（{@code /ws/infrastructure}）
 *       与 MCP 等非 Servlet 上下文——握手阶段没有 SecurityContext，
 *       需要重新验签 + 查黑名单 + 查库。</li>
 * </ul>
 *
 * <p>{@link InfraUser#getUsername()} 传 nickname：starter 只用它做审计事件的展示名
 * （与 QuoteHub 现有审计行约定一致），不参与任何鉴权判断。</p>
 *
 * <p>{@link #authenticateToken(String)} 从不抛异常、从不打印 token——
 * 失败一律返回 {@code null}，由 starter 侧按「会话失效」处理。</p>
 */
@Component
public class QuoteHubInfrastructureSecurityContext implements InfrastructureSecurityContext {

    private final HostAuthenticationService authenticationService;

    public QuoteHubInfrastructureSecurityContext(HostAuthenticationService authenticationService) {
        this.authenticationService = authenticationService;
    }

    @Override
    public InfraUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof HostUser)) {
            return null;
        }
        return toInfraUser((HostUser) authentication.getPrincipal());
    }

    @Override
    public InfraUser authenticateToken(String token) {
        return toInfraUser(authenticationService.authenticate(token));
    }

    private static InfraUser toInfraUser(HostUser hostUser) {
        if (hostUser == null) {
            return null;
        }
        // 保持 displayName()（优先 nickname，缺失回退登录名）作为审计展示名兼容既有契约；
        // OAuth 导出票据等安全主体绑定在 starter 侧严格使用不可变的 hostUser.getId()。
        return new InfraUser(hostUser.getId(), hostUser.displayName(), hostUser.getPermissions());
    }
}

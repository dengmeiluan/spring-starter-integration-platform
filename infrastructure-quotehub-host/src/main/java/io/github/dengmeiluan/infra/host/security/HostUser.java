package io.github.dengmeiluan.infra.host.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 本服务的安全主体：QuoteHub 用户在本进程内的只读投影。
 *
 * <p>只带 starter 真正需要的三样东西——id（审计 user_id）、显示名（nickname）、权限点集合
 * （{@code @PreAuthorize} 的 authority）。密码、邮箱、角色等一概不过河。</p>
 */
public final class HostUser {

    private final Long id;
    private final String username;
    private final String nickname;
    private final Set<String> permissions;

    public HostUser(Long id, String username, String nickname, Set<String> permissions) {
        this.id = id;
        this.username = username;
        this.nickname = nickname;
        this.permissions = permissions == null
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
    }

    public Long getId() {
        return id;
    }

    /** 登录名（sys_user.username），日志与审计里用它定位「是谁」。 */
    public String getUsername() {
        return username;
    }

    /** 显示名（sys_user.nickname），starter 的 InfraUser.username 口径取这个值。 */
    public String getNickname() {
        return nickname;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    /** 展示用名字：nickname 缺失时退回 username，避免审计出现空白操作人。 */
    public String displayName() {
        return nickname == null || nickname.trim().isEmpty() ? username : nickname;
    }

    @Override
    public String toString() {
        // 不含任何凭据；仅用于调试输出
        return "HostUser{id=" + id + ", username='" + username + "', permissions=" + permissions.size() + "}";
    }
}

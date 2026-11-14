package io.github.dengmeiluan.infra.spi;

import java.util.Set;

/** 宿主当前用户的最小投影。permissions 为宿主权限串全集（如 infra:connection:view）。 */
public class InfraUser {
    private final Long id;
    private final String username;
    private final Set<String> permissions;

    public InfraUser(Long id, String username, Set<String> permissions) {
        this.id = id;
        this.username = username;
        this.permissions = permissions;
    }
    public Long getId() { return id; }
    public String getUsername() { return username; }
    public Set<String> getPermissions() { return permissions; }
    public boolean hasPermission(String perm) {
        return permissions != null && permissions.contains(perm);
    }
}

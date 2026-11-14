package io.github.dengmeiluan.infra.mcp;

import java.util.Collections;
import java.util.Set;

/** MCP API-key 认证后的调用主体。permissions 为 infra:* 权限串子集。 */
public final class McpPrincipal {

    private final String name;
    private final Set<String> permissions;
    private final boolean allowWrite;

    public McpPrincipal(String name, Set<String> permissions, boolean allowWrite) {
        this.name = name;
        this.permissions = permissions == null ? Collections.<String>emptySet() : permissions;
        this.allowWrite = allowWrite;
    }

    public String getName() {
        return name;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    public boolean isAllowWrite() {
        return allowWrite;
    }

    public boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }
}

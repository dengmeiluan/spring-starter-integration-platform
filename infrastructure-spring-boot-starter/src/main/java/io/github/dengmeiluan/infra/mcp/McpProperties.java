package io.github.dengmeiluan.infra.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * MCP 外部接入配置。默认关闭（fail-closed）：未显式开启且未配置 key 时不会装配任何 MCP 端点。
 * 前缀：infrastructure.mcp
 */
@ConfigurationProperties(prefix = "infrastructure.mcp")
public class McpProperties {

    /** 总开关。false（默认）时 MCP 端点完全不装配。 */
    private boolean enabled = false;

    private String serverName = "infrastructure-console";

    private String serverVersion = "2.0.5";

    /**
     * MCP 端点的 HTTP 路径（默认 {@code /mcp}）。
     *
     * <p>**为什么可配置**（2026-11-16 宿主实测）：宿主可能同时引入多个各自提供 MCP 的
     * starter。若两者都写死 {@code /mcp}，Spring MVC 启动期即报
     * {@code Ambiguous mapping ... to {GET [/mcp]}} —— 应用直接起不来。
     * 这类冲突无法由任一方在框架层「协调」，只能让路径可配置，由宿主分配。
     *
     * <p>实例：quotehub 同时引入 esquerystudio console starter（它的 MCP 已占 {@code /mcp}），
     * 本 starter 配成 {@code /infra-mcp} 后两者共存。
     */
    private String path = "/mcp";

    /** API-key 清单：每个 key 绑定权限串子集与是否允许写。 */
    private List<Key> keys = new ArrayList<>();

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getServerName() {
        return serverName;
    }

    public void setServerName(String serverName) {
        this.serverName = serverName;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public void setServerVersion(String serverVersion) {
        this.serverVersion = serverVersion;
    }

    public List<Key> getKeys() {
        return keys;
    }

    public void setKeys(List<Key> keys) {
        this.keys = keys == null ? new ArrayList<Key>() : keys;
    }

    /** 单个 MCP API-key。permissions 为 infra:* 权限串（如 infra:resource-locator:view）。 */
    public static class Key {

        private String name;
        private String token;
        private List<String> permissions = new ArrayList<>();
        private boolean allowWrite = false;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public List<String> getPermissions() {
            return permissions;
        }

        public void setPermissions(List<String> permissions) {
            this.permissions = permissions == null ? new ArrayList<String>() : permissions;
        }

        public boolean isAllowWrite() {
            return allowWrite;
        }

        public void setAllowWrite(boolean allowWrite) {
            this.allowWrite = allowWrite;
        }
    }
}

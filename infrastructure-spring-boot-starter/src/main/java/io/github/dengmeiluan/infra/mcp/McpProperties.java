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

    /**
     * yml 声明式 API-key 清单——P1 起**降级为 bootstrap key**：
     * 面板签发的 key 走 {@code McpKeyStore}，认证时先查 store、未命中再回落这里。
     *
     * <p>为什么保留而不是删掉：宿主升级到 P1 的那一刻，面板里一把 store key 都还没有，
     * 删掉 yml key 就是「升级即锁死自己」。bootstrap key 因此不受配额约束（它的作用是
     * 保证「总有一把能进门的钥匙」），但与 store key 走同一套写门禁与生产写禁令。
     */
    private List<Key> keys = new ArrayList<>();

    /**
     * key 明文回显用的主密钥（AES-256-GCM 派生源）。
     *
     * <p>留空 = 进程内随机生成并 WARN：**重启后旧密文不可解**，面板取回会返回
     * 409 {@code MCP_KEY_SECRET_UNREADABLE}，只能轮换重签。生产应配置固定值
     * （建议 {@code ${INFRA_MCP_KEY_ENCRYPTION_KEY}} 从环境变量/密管注入）。
     * 认证只认 SHA-256，不受本项影响——配错主密钥不会让人进不来，只会让明文取不回。
     */
    private String keyEncryptionKey;

    /** 调用审计保留天数：默认 30，最小 7（低于 7 会被夹到 7——事故复盘期不够等于没留）。 */
    private int auditRetentionDays = 30;

    /** 每个 owner 的活跃 key 数上限（不含已撤销/已过期）。 */
    private int maxKeysPerOwner = 10;

    /** 持 {@code infra:mcp:key:manage-all} 的身份（宿主 ADMIN 的投影）的活跃 key 上限。 */
    private int adminMaxKeysPerOwner = 100;

    /**
     * 全局默认凭据口径（2026-11-20 G3，四档 wire 名之一：full / endpoint-account /
     * endpoint / meta；默认 null = full）。
     *
     * <p>为什么要有全局默认：口径逐把显式给的话，宿主「所有新 key 一律 endpoint」的
     * 诉求要靠签发人每次记得传——漏传一次就是一把 full key。配了它，签发**缺省**跟走；
     * spec 显式给值（含显式 full）仍逐把生效，已签 key 不追溯。留空 = full，
     * 存量宿主升级零变化；配了未知值由签发链 WARN 后回落 full（判例见
     * {@code McpKeyService#defaultCredentialScope}），不阻断签发。
     */
    private String defaultCredentialScope;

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

    public String getKeyEncryptionKey() {
        return keyEncryptionKey;
    }

    public void setKeyEncryptionKey(String keyEncryptionKey) {
        this.keyEncryptionKey = keyEncryptionKey;
    }

    /** 保留期最小 7 天：配置成 1 天时夹到 7，而不是照着错误配置丢审计。 */
    public int getAuditRetentionDays() {
        return Math.max(7, auditRetentionDays);
    }

    /**
     * 配置里**原样**写的保留期（未夹取）。
     *
     * <p>为什么单独开一个 getter：{@link #getAuditRetentionDays()} 静默夹取，
     * 运维写了个无效值（比如 3）却永远不会知道——「配置错了但没人发现」是这类问题
     * 最典型的失败形态。P2 的 {@code McpCallAuditRecorder} 用原值判断是否需要 WARN，
     * 夹取与告警由此分开：对外行为统一（>=7），对内可解释（你写错了，这是修法）。
     */
    public int rawAuditRetentionDays() {
        return auditRetentionDays;
    }

    public void setAuditRetentionDays(int auditRetentionDays) {
        this.auditRetentionDays = auditRetentionDays;
    }

    public int getMaxKeysPerOwner() {
        return maxKeysPerOwner;
    }

    public void setMaxKeysPerOwner(int maxKeysPerOwner) {
        this.maxKeysPerOwner = maxKeysPerOwner;
    }

    public int getAdminMaxKeysPerOwner() {
        return adminMaxKeysPerOwner;
    }

    public void setAdminMaxKeysPerOwner(int adminMaxKeysPerOwner) {
        this.adminMaxKeysPerOwner = adminMaxKeysPerOwner;
    }

    public String getDefaultCredentialScope() {
        return defaultCredentialScope;
    }

    public void setDefaultCredentialScope(String defaultCredentialScope) {
        this.defaultCredentialScope = defaultCredentialScope;
    }

    /** 单个 MCP API-key。permissions 为 infra:* 权限串（如 infra:resource-locator:view）。 */
    public static class Key {

        private String name;
        private String token;
        private List<String> permissions = new ArrayList<>();
        private boolean allowWrite = false;
        /**
         * 凭据口径（2026-11-20，四档 wire 名：full / endpoint-account / endpoint / meta）。
         *
         * <p>为什么 yml key 也要有：四档口径此前只随面板签发的 store key 走，yml bootstrap key
         * 一律 full——宿主用 bootstrap key 接外包/排障工单时没有第二层可收。
         * 留空 = full（存量 key 行为零变化）；非空但未知由装配侧 WARN 后回落 full
         * （判例见 {@code McpAccessService#principalFromConfig}），不阻断启动。
         */
        private String credentialScope;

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

        public String getCredentialScope() {
            return credentialScope;
        }

        public void setCredentialScope(String credentialScope) {
            this.credentialScope = credentialScope;
        }
    }
}

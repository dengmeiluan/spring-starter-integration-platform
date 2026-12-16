package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 外部接入配置。默认关闭（fail-closed）：未显式开启且未配置 key 时不会装配任何 MCP 端点。
 * 前缀：infrastructure.mcp
 */
@ConfigurationProperties(prefix = "infrastructure.mcp")
public class McpProperties {

    /** 总开关。false（默认）时 MCP 端点完全不装配。 */
    private boolean enabled = false;

    private String serverName = "infrastructure-console";

    /**
     * 留空 = 报 jar 清单里的真实实现版本（2026-11-25：此前写死 2.0.5，升版后服务卡还在骗外部 Agent）。
     */
    private String serverVersion;

    /**
     * MCP 端点的 HTTP 路径（默认 {@code /mcp}）。
     *
     * <p>**为什么可配置**（2026-11-16 宿主实测）：宿主可能同时引入多个各自提供 MCP 的
     * starter。若两者都写死 {@code /mcp}，Spring MVC 启动期即报
     * {@code Ambiguous mapping ... to {GET [/mcp]}} —— 应用直接起不来。
     * 这类冲突无法由任一方在框架层「协调」，只能让路径可配置，由宿主分配。
     *
     * <p>实例：当宿主同时引入多个提供 MCP 端点的 starter（其中一个已占 {@code /mcp}）时，
     * 本 starter 可配置为 {@code /infra-mcp} 实现共存。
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

    private String keyEncryptionActiveKeyId = "default";

    private Map<String, String> keyEncryptionKeyring = new LinkedHashMap<>();

    /** 调用审计保留天数：默认 30，最小 7（低于 7 会被夹到 7——事故复盘期不够等于没留）。 */
    private int auditRetentionDays = 30;

    /** 每个 owner 的活跃 key 数上限（不含已撤销/已过期）。 */
    private int maxKeysPerOwner = 10;

    /** 持 {@code infra:mcp:key:manage-all} 的身份（宿主 ADMIN 的投影）的活跃 key 上限。 */
    private int adminMaxKeysPerOwner = 100;

    /**
     * 全局默认凭据口径（四档 wire 名之一：full / endpoint-account / endpoint / meta；
     * 默认 null = {@code endpoint}，仅暴露连接坐标、不默认暴露账号与明文口令）。
     *
     * <p>spec 显式给值（含显式 {@code full}）仍逐把生效，已签 key 不追溯；
     * 若配了无法识别的值，签发链与概览按 fail-closed 记 WARN 并回落 {@code meta}，绝不静默放大为 {@code full}。
     */
    private String defaultCredentialScope;

    /**
     * MCP HTTP 端点来源 IP 白名单开关。
     * starter 默认 {@code false} 保持极简嵌入与既有单测零破坏；
     * 生产宿主建议显式设为 {@code true} 且空表按 fail-closed 全拒处理。
     */
    private boolean ipAllowlistEnabled = false;

    /** 允许访问 MCP 端点的 IPv4/IPv6 或 CIDR 列表（启用白名单时留空 = fail-closed 全拒）。 */
    private List<String> allowedCidrs = new ArrayList<String>();

    /** 可信反代 IP/CIDR 列表（仅当 TCP 直连对端命中本集合时才从右向左解析 XFF/X-Real-IP）。 */
    private List<String> trustedProxies =
            new ArrayList<String>(TrustedClientIpResolver.DEFAULT_TRUSTED_PROXIES);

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

    public String getKeyEncryptionActiveKeyId() {
        return keyEncryptionActiveKeyId;
    }

    public void setKeyEncryptionActiveKeyId(String keyEncryptionActiveKeyId) {
        this.keyEncryptionActiveKeyId = keyEncryptionActiveKeyId;
    }

    public Map<String, String> getKeyEncryptionKeyring() {
        return keyEncryptionKeyring;
    }

    public void setKeyEncryptionKeyring(Map<String, String> keyEncryptionKeyring) {
        this.keyEncryptionKeyring = keyEncryptionKeyring == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(keyEncryptionKeyring);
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

    public boolean isIpAllowlistEnabled() {
        return ipAllowlistEnabled;
    }

    public void setIpAllowlistEnabled(boolean ipAllowlistEnabled) {
        this.ipAllowlistEnabled = ipAllowlistEnabled;
    }

    public List<String> getAllowedCidrs() {
        return allowedCidrs;
    }

    public void setAllowedCidrs(List<String> allowedCidrs) {
        this.allowedCidrs = allowedCidrs == null ? new ArrayList<String>() : allowedCidrs;
    }

    public List<String> getTrustedProxies() {
        return trustedProxies;
    }

    public void setTrustedProxies(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies == null ? new ArrayList<String>() : trustedProxies;
    }

    /** MCP Streamable HTTP 允许的浏览器 Origin 白名单（空 = 仅放行同源与无 Origin 的非浏览器客户端）。 */
    private List<String> allowedOrigins = new ArrayList<String>();

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? new ArrayList<String>() : allowedOrigins;
    }

    /** 单个 MCP API-key。permissions 为 infra:* 权限串（如 infra:resource-locator:view）。 */
    public static class Key {

        private String name;
        private String token;
        private List<String> permissions = new ArrayList<>();
        private boolean allowWrite = false;
        /**
         * 凭据口径（四档 wire 名：full / endpoint-account / endpoint / meta）。
         *
         * <p>留空默认 {@code endpoint}（secure-by-default，仅暴露连接坐标、不暴露账号与口令）；
         * 显式配置 {@code full} 时按显式值生效；非空但未知（或 fieldAllowlist / namespaces
         * 任一非法）由装配侧 WARN 后 fail-closed 回落 <b>meta 最严档</b>
         * （详见 {@code McpAccessService#configKeyPolicy} 的 javadoc），不阻断启动。
         */
        private String credentialScope;
        /**
         * 字段级白名单（与 store key 的 {@code McpKeySpec.fieldAllowlist} 共用
         * {@link io.github.dengmeiluan.infra.mcp.key.McpKeyFieldCatalog} 词汇表）。
         *
         * <p>留空表示不额外做字段级收窄；配置了未知字段或密码类字段时，yml 装配链会 WARN
         * 后回落最严档（REST 签发链直接 400 拒绝）。
         */
        private List<String> fieldAllowlist = new ArrayList<>();
        /**
         * 命名空间作用域（与 store key 同语义）：null/空表示不限制；非空表示
         * 该 key 只能触达所列 namespaceId（仅约束连接/配置两面）。含空白项按非法处理
         * （WARN 后回落最严档并保留合法子集）。
         */
        private List<String> namespaces = new ArrayList<>();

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

        public List<String> getFieldAllowlist() {
            return fieldAllowlist;
        }

        public void setFieldAllowlist(List<String> fieldAllowlist) {
            this.fieldAllowlist = fieldAllowlist == null
                    ? new ArrayList<String>() : fieldAllowlist;
        }

        public List<String> getNamespaces() {
            return namespaces;
        }

        public void setNamespaces(List<String> namespaces) {
            this.namespaces = namespaces == null
                    ? new ArrayList<String>() : namespaces;
        }
    }
}

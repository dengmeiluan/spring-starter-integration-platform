package io.github.dengmeiluan.infra.host.sync;

/**
 * 内部同步端点（{@code GET /internal/sync/es-connections（context-path /quotehub/infra）}）的单条载荷：
 * 一条 Elasticsearch 连接 + 已揭示的凭据。
 *
 * <p>字段口径对齐 QuoteHub 主站 {@code ConnectionCenterEsConnContributor.ContributedEsCluster}
 * 的落地需要：{@code uris} 是逗号分隔的节点列表（第一个即首选节点），
 * {@code authType} 区分 BASIC / API_KEY，{@code minRole} 当前恒为 null（保留字段，
 * 供下游按角色收敛时使用）。</p>
 *
 * <p><b>密码只存在于响应体</b>：本对象不覆写 {@code toString()}（避免被随手打进日志），
 * 序列化交给 Jackson；日志侧只打 connectionId / displayName / skipReason。</p>
 */
public class EsConnectionSyncItem {

    private String connectionId;
    private String displayName;
    /** 逗号分隔的 host:port 列表。 */
    private String uris;
    private String username;
    private String password;
    /** PROD / UAT / QA 等原始环境标识。 */
    private String env;
    /** BASIC / API_KEY；无认证时为 null。 */
    private String authType;
    /** 预留：下游可据此收敛可见范围，当前恒为 null。 */
    private String minRole;
    /** 非空表示本条被跳过（凭据不可交付、无可解析节点等），其余字段可能为空。 */
    private String skipReason;

    public String getConnectionId() {
        return connectionId;
    }

    public void setConnectionId(String connectionId) {
        this.connectionId = connectionId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getUris() {
        return uris;
    }

    public void setUris(String uris) {
        this.uris = uris;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getEnv() {
        return env;
    }

    public void setEnv(String env) {
        this.env = env;
    }

    public String getAuthType() {
        return authType;
    }

    public void setAuthType(String authType) {
        this.authType = authType;
    }

    public String getMinRole() {
        return minRole;
    }

    public void setMinRole(String minRole) {
        this.minRole = minRole;
    }

    public String getSkipReason() {
        return skipReason;
    }

    public void setSkipReason(String skipReason) {
        this.skipReason = skipReason;
    }

    /** 刻意不输出 password。 */
    @Override
    public String toString() {
        return "EsConnectionSyncItem{connectionId='" + connectionId + "', displayName='" + displayName
                + "', env='" + env + "', authType='" + authType + "', skipReason='" + skipReason + "'}";
    }
}

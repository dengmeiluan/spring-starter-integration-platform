package io.github.dengmeiluan.infra.host.sync;

/**
 * 内部同步端点（{@code GET /internal/sync/mysql-connection（context-path /quotehub/infra）}）的响应载荷：
 * 一条 MYSQL / POLARDB_MYSQL 连接 + 已揭示的只读凭据，供 QuoteHub 主站期货发布使用。
 *
 * <p>主站已移除 infrastructure starter，不能再进程内调 {@code InfrastructureConnectionService}；
 * 改用本服务令牌鉴权的内部接口。字段口径对齐主站
 * {@code FuturesPublishDbAccessor.resolveConn} 的落地需要：host/port/username/password。</p>
 *
 * <p><b>密码只存在于响应体</b>：{@link #toString()} 刻意不输出 password。</p>
 */
public class MysqlConnectionSyncItem {

    private String connectionId;
    private String displayName;
    private String host;
    private String port;
    private String username;
    private String password;
    private String env;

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

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public String getPort() {
        return port;
    }

    public void setPort(String port) {
        this.port = port;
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

    @Override
    public String toString() {
        return "MysqlConnectionSyncItem{connectionId='" + connectionId + "', displayName='" + displayName
                + "', host='" + host + "', port='" + port + "', env='" + env + "'}";
    }
}

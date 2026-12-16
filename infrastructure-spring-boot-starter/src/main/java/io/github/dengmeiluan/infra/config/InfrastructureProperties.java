package io.github.dengmeiluan.infra.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "infrastructure")
public class InfrastructureProperties {
    /** 总开关。宿主引入 starter 但未完成切换时置 false，端点/WS/迁移全部不注册。 */
    private boolean enabled = true;
    private final Flyway flyway = new Flyway();
    private final Schema schema = new Schema();
    private final Datasource datasource = new Datasource();
    private final Websocket websocket = new Websocket();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Flyway getFlyway() {
        return flyway;
    }

    public Schema getSchema() {
        return schema;
    }

    public Datasource getDatasource() {
        return datasource;
    }

    public Websocket getWebsocket() {
        return websocket;
    }

    /**
     * 1.0.17：infra 存储底座强制 PG——starter 独立数据源（不再跟随宿主 MySQL）。
     * 资源目录检索迁 PG 后内存检索退役（POC 实证：87 万行任意子串 LIKE/归并分页均 <200ms）。
     * url 缺省时装配期校验失败并给出接入指引；测试基座可配 H2（MODE=PostgreSQL）+ H2 驱动。
     */
    public static class Datasource {
        private String url;
        private String username;
        private String password;
        /** PG 检索对象落位 schema（独立于宿主业务表；Flyway 同步 defaultSchema）。 */
        private String schema = "infra";
        /** 默认 PG 驱动；测试基座（H2 PG 模式）可覆盖为 org.h2.Driver。 */
        private String driverClassName = "org.postgresql.Driver";
        /** 交互读池最大连接数（默认 12，保障高并发只读查询零排队）。 */
        private int readMaxPoolSize = 12;
        /** 维护/异步写池最大连接数（默认 8）。 */
        private int maintenanceMaxPoolSize = 8;
        /** 交互读池语句超时毫秒（默认 5000ms，防慢查询拖垮读池）。 */
        private int readStatementTimeoutMs = 5_000;
        /** 维护/异步写池语句超时毫秒（默认 120000ms，保障 Flyway/批量回填不被 5s 误杀）。 */
        private int maintenanceStatementTimeoutMs = 120_000;
        /** 空闲连接回收时间毫秒（默认 240000ms，严格小于 maxLifetime 600000ms）。 */
        private long idleTimeoutMs = 240_000L;
        /** 连接最大存活时间毫秒（默认 600000ms）。 */
        private long maxLifetimeMs = 600_000L;

        public int getReadMaxPoolSize() {
            return readMaxPoolSize;
        }

        public void setReadMaxPoolSize(int readMaxPoolSize) {
            this.readMaxPoolSize = readMaxPoolSize;
        }

        public int getMaintenanceMaxPoolSize() {
            return maintenanceMaxPoolSize;
        }

        public void setMaintenanceMaxPoolSize(int maintenanceMaxPoolSize) {
            this.maintenanceMaxPoolSize = maintenanceMaxPoolSize;
        }

        public int getReadStatementTimeoutMs() {
            return readStatementTimeoutMs;
        }

        public void setReadStatementTimeoutMs(int readStatementTimeoutMs) {
            this.readStatementTimeoutMs = readStatementTimeoutMs;
        }

        public int getMaintenanceStatementTimeoutMs() {
            return maintenanceStatementTimeoutMs;
        }

        public void setMaintenanceStatementTimeoutMs(int maintenanceStatementTimeoutMs) {
            this.maintenanceStatementTimeoutMs = maintenanceStatementTimeoutMs;
        }

        public long getIdleTimeoutMs() {
            return idleTimeoutMs;
        }

        public void setIdleTimeoutMs(long idleTimeoutMs) {
            this.idleTimeoutMs = idleTimeoutMs;
        }

        public long getMaxLifetimeMs() {
            return maxLifetimeMs;
        }

        public void setMaxLifetimeMs(long maxLifetimeMs) {
            this.maxLifetimeMs = maxLifetimeMs;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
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

        public String getSchema() {
            return schema;
        }

        public void setSchema(String schema) {
            this.schema = schema;
        }

        public String getDriverClassName() {
            return driverClassName;
        }

        public void setDriverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
        }
    }

    public static class Flyway {
        private boolean enabled = true;
        /**
         * 不得落在 classpath:db/migration 下：宿主 flyway locations 递归扫描子目录会撞 history。
         * 单值，不支持逗号分隔多路径。
         * 1.0.17：默认切 PG 方言目录（infra-schema-pg）；旧 infra-schema（MySQL 方言）废弃保留，
         * 仅供存量 MySQL 库的历史追溯，不再被默认装配执行。
         */
        private String locations = "classpath:infra-schema-pg";
        private String table = "infrastructure_schema_history";
        // 1.0.17：PG 版版本序自 V1 起（全新库）——baseline 0 保证 V1 不被基线跳过
        // （MySQL 时代 baseline=1 是因 V1 归宿主迁移，PG 切换后该前提不存）
        private String baselineVersion = "0";
        private boolean baselineOnMigrate = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getLocations() {
            return locations;
        }

        public void setLocations(String locations) {
            this.locations = locations;
        }

        public String getTable() {
            return table;
        }

        public void setTable(String table) {
            this.table = table;
        }

        public String getBaselineVersion() {
            return baselineVersion;
        }

        public void setBaselineVersion(String baselineVersion) {
            this.baselineVersion = baselineVersion;
        }

        public boolean isBaselineOnMigrate() {
            return baselineOnMigrate;
        }

        public void setBaselineOnMigrate(boolean baselineOnMigrate) {
            this.baselineOnMigrate = baselineOnMigrate;
        }
    }

    public static class Schema {
        /**
         * flyway-core 缺席宿主的自动建表开关：true 时启动期按版本序执行
         * flyway.locations（默认 classpath:infra-schema）下的 V*.sql；默认 false 仅 WARN。
         */
        private boolean autoDdl = false;

        public boolean isAutoDdl() {
            return autoDdl;
        }

        public void setAutoDdl(boolean autoDdl) {
            this.autoDdl = autoDdl;
        }
    }

    public static class Websocket {
        /**
         * 允许建立 {@code /ws/infrastructure} 连接的跨站来源模式白名单（Spring {@code setAllowedOriginPatterns}）。
         * 默认空列表：仅放行同源请求（fail-closed 拒绝跨站来源）；如需跨站嵌入控制台，请显式配置可信来源（如 {@code https://portal.example.com}）。
         */
        private List<String> allowedOriginPatterns = new ArrayList<String>();

        public List<String> getAllowedOriginPatterns() {
            return allowedOriginPatterns;
        }

        public void setAllowedOriginPatterns(List<String> allowedOriginPatterns) {
            this.allowedOriginPatterns = allowedOriginPatterns == null
                    ? new ArrayList<String>()
                    : new ArrayList<String>(allowedOriginPatterns);
        }
    }
}

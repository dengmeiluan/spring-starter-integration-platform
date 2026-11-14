package io.github.dengmeiluan.infra.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * 2.0.0：检索底座强制 pg_search（规格 D7 fail-fast，不留 pg_trgm 双路径）。
 * 依赖 Flyway 迁移完成后执行（@DependsOn schemaMigrator 由装配层保证）。
 */
public class InfrastructurePgSearchGuard implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(InfrastructurePgSearchGuard.class);
    private final javax.sql.DataSource dataSource;
    private final boolean enabled;

    public InfrastructurePgSearchGuard(javax.sql.DataSource dataSource, boolean enabled) {
        this.dataSource = dataSource;
        this.enabled = enabled;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!enabled) {
            log.info("[Infrastructure] flyway/auto-ddl 关闭，pg_search 探针跳过");
            return;
        }
        requirePgSearch(() -> {
            try (Connection conn = dataSource.getConnection();
                 Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT extversion FROM pg_extension WHERE extname = 'pg_search'")) {
                return rs.next() ? rs.getString(1) : null;
            }
        });
        log.info("[Infrastructure] pg_search 探针通过");
    }

    /** 包内可见纯函数，供测试直调；探针查询由调用方注入，NULL 查询 = 跳过。 */
    static void requirePgSearch(ExtensionQuery query) {
        if (query == null) {
            return;
        }
        String version;
        try {
            version = query.run();
        } catch (SQLException ex) {
            throw new IllegalStateException(
                    "[Infrastructure] pg_search 扩展探针查询失败，请检查 infrastructure.datasource.* 连接配置", ex);
        }
        if (version == null || version.isEmpty()) {
            throw new IllegalStateException("[Infrastructure] 2.0.0 起检索依赖 pg_search（BM25），"
                    + "当前库未安装。请 DBA 执行: CREATE EXTENSION pg_search; 后重启。"
                    + "连接配置见 infrastructure.datasource.url/username/password。");
        }
    }

    interface ExtensionQuery {
        String run() throws SQLException;
    }
}

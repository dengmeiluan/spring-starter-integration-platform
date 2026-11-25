package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

/**
 * 目录跨源收养索引的<strong>在线</strong>初始化（2026-11-26，2.0.173）。
 *
 * <p>为什么不在 Flyway 里建：1.3M 行索引构建在宿主 PG 的会话 {@code statement_timeout} 下被取消，
 * 迁移失败直接让实例**启动失败**（2.0.172 生产事故）。索引是性能优化、不是正确性前置，
 * 没资格拦启动。这里改为应用就绪后单线程异步执行 {@code CREATE INDEX CONCURRENTLY}
 * （不阻塞扫描写、失败只告警并在下次启动重试；{@code IF NOT EXISTS} 幂等）。</p>
 *
 * <p>连接取 {@code infrastructureDataSource}（BeanFactory 按名，绕开
 * {@code setAutowireCandidate(false)} 的类型注入守卫）；{@code CONCURRENTLY} 要求自动提交，
 * Hikari 默认即自动提交，因此不包事务。</p>
 */
public class InfrastructureCatalogIndexInitializer {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureCatalogIndexInitializer.class);

    private static final String[] DDLS = {
            "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_infra_resource_catalog_shard_sibling "
                    + "ON infra_resource_catalog "
                    + "(catalog_origin, product_type, logical_resource_name, parent_path) "
                    + "WHERE active = true AND resource_type = 'TABLE' "
                    + "AND shard_pattern <> 'PHYSICAL_ONLY'",
            "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_infra_resource_catalog_shard_peer_prefix "
                    + "ON infra_resource_catalog "
                    + "(catalog_origin, product_type, resource_name text_pattern_ops) "
                    + "WHERE active = true AND resource_type = 'TABLE' "
                    + "AND shard_pattern = 'PHYSICAL_ONLY'"
    };

    private final DataSource dataSource;

    public InfrastructureCatalogIndexInitializer(DataSource dataSource) {
        if (dataSource == null) {
            throw new IllegalArgumentException("Infrastructure data source is required");
        }
        this.dataSource = dataSource;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void schedule() {
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                ensureIndexes();
            }
        }, "infra-catalog-index-init");
        worker.setDaemon(true);
        worker.start();
    }

    void ensureIndexes() {
        for (String ddl : DDLS) {
            long started = System.currentTimeMillis();
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                // 在线构建可能持续数十秒；放宽本会话超时（只影响这条索引构建连接）。
                statement.execute("SET statement_timeout = 0");
                statement.execute("SET lock_timeout = 0");
                statement.execute(ddl);
                log.info("[INDEX-INIT] ensured in {}ms: {}", System.currentTimeMillis() - started,
                        indexName(ddl));
            } catch (Exception failure) {
                // 性能优化不拦启动：下次启动 IF NOT EXISTS 自动重试。
                log.warn("[INDEX-INIT] skipped/failed index={} in {}ms: {}",
                        indexName(ddl), System.currentTimeMillis() - started,
                        failure.getMessage());
            }
        }
    }

    private static String indexName(String ddl) {
        int start = ddl.indexOf("idx_infra_resource_catalog_");
        int end = ddl.indexOf(' ', start);
        return end > start ? ddl.substring(start, end) : "unknown";
    }
}
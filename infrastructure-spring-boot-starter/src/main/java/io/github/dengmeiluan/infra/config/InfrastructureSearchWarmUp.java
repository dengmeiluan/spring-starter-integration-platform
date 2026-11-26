package io.github.dengmeiluan.infra.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * 检索冷启动预热（2.0.13 性能优化）：SmartInitializingSingleton 时机（全部单例
 * 就绪后）异步预执行常见检索语句——PG 侧将 BM25 索引页与执行计划载入 shared
 * buffers，应用侧完成 JDBC/连接池热身。
 *
 * <p>实测冷启动首查 25s（BM25 索引冷读 + JIT C1 编译），预热后首查显著缩短。
 * 覆盖：count 全量（stats 前置）、字典序第一页（默认列表 sort index）、
 * BM25 关键词（pg_search 索引 buffer 载入）。失败 log.warn 静默降级——预热是
 * best-effort，不是启动门控。
 *
 * <p>DataSource 按名 getBean 直取（与 infrastructureSqlSessionFactory 同款）：
 * infrastructureDataSource 被标记 setAutowireCandidate(false)，候选标记连
 * @Qualifier 也一并屏蔽。</p>
 */
@Component
public class InfrastructureSearchWarmUp implements SmartInitializingSingleton {

    private static final Logger log =
            LoggerFactory.getLogger(InfrastructureSearchWarmUp.class);

    private final BeanFactory beanFactory;
    /** 2.0.192：启动洪峰错峰——预热不必抢在用户请求前面，先让交互读拿到热池与热缓存。 */
    private final long warmupDelayMillis;

    @Autowired
    public InfrastructureSearchWarmUp(
            BeanFactory beanFactory,
            @org.springframework.beans.factory.annotation.Value(
                    "${infrastructure.search.warmup-delay-millis:15000}") long warmupDelayMillis) {
        this.beanFactory = beanFactory;
        this.warmupDelayMillis = Math.max(0L, warmupDelayMillis);
    }

    @Override
    public void afterSingletonsInstantiated() {
        Thread warmer = new Thread(this::warmUp, "infrastructure-search-warmup");
        warmer.setDaemon(true);
        warmer.start();
    }

    private void warmUp() {
        if (warmupDelayMillis > 0L) {
            try {
                Thread.sleep(warmupDelayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        DataSource dataSource;
        try {
            dataSource = beanFactory.getBean(
                    InfrastructureDataSourceConfig.DATASOURCE_BEAN, DataSource.class);
        } catch (Exception resolutionFailure) {
            log.warn("[SEARCH-WARMUP] infra DataSource unavailable, skip: {}",
                    String.valueOf(resolutionFailure.getMessage()));
            return;
        }
        long started = System.currentTimeMillis();
        int warmed = 0;
        warmed += probe(dataSource, "dictionary first page",
                "select display_name from infra_resource_search_doc "
                        + "where catalog_origin = 'REAL' and active = true "
                        + "order by display_name limit 20");
        warmed += probe(dataSource, "BM25 keyword",
                "select id from infra_resource_search_doc "
                        + "where catalog_origin = 'REAL' "
                        + "and search_text @@@ 'bond' limit 20");
        warmed += probe(dataSource, "stats aggregate",
                "select resource_type, count(1) from infra_resource_search_doc "
                        + "where catalog_origin = 'REAL' and active = true "
                        + "group by grouping sets ((resource_type), ())");
        // 2.0.205：检索的真实冷读路径——trgm 关键词页与 positions 装配（用户实测
        // users/order 首查撞 5s 语句超时，而这两段正是它们的累计 IO）。
        warmed += probe(dataSource, "trigram keyword page",
                "select id, display_name from infra_resource_search_doc "
                        + "where catalog_origin = 'REAL' and active = true "
                        + "and search_text ilike '%bond%' "
                        + "order by display_name asc, id asc limit 20");
        warmed += probe(dataSource, "positions assembly",
                "select id, logical_identity, source_key from ( "
                        + "select id, logical_identity, source_key from infra_resource_catalog "
                        + "where catalog_origin = 'REAL' and active = true "
                        + "and logical_identity in (select logical_identity from "
                        + "infra_resource_search_doc where catalog_origin = 'REAL' "
                        + "order by display_name limit 18) offset 0) infra_resource_catalog "
                        + "order by logical_identity, id limit 40");
        if (warmed > 0) {
            log.info("[SEARCH-WARMUP] {} queries completed in {}ms",
                    warmed, System.currentTimeMillis() - started);
        } else {
            log.warn("[SEARCH-WARMUP] all probes failed in {}ms (best-effort)",
                    System.currentTimeMillis() - started);
        }
    }

    private int probe(DataSource dataSource, String label, String sql) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            int rows = 0;
            while (rs.next() && rows < 25) {
                rows++;
            }
            return 1;
        } catch (Exception failure) {
            log.warn("[SEARCH-WARMUP] {} skipped: {}", label,
                    String.valueOf(failure.getMessage()));
            return 0;
        }
    }
}

package io.github.dengmeiluan.infra.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * 「包含」检索已改为多重 LIKE（2026-11-24），{@code ILIKE '%词%'} 无法走 B-tree，只能顺序扫。
 *
 * <p>QA 实测 4.8 万行 32–37ms（2s 预算内）；但目录是百万行级时，顺序扫会逼近/超过 2s。
 * 本探针在启动期按 {@code pg_class.reltuples} 估算：行数 ≥ {@value #ADVISE_ROWS} 且
 * {@code search_text} 无 trgm GIN 索引时打一条**可执行** WARN（不在启动事务里建大表索引——
 * V19 判例：大表建索引必须 DBA 并发建）。探针失败一律不阻断启动。
 */
public class InfrastructureSearchLikeIndexAdvisor implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureSearchLikeIndexAdvisor.class);

    /** 触发建议的估算行数阈值：低于此值顺序扫在 2s 预算内（QA 4.8 万实测 ~35ms）。 */
    static final long ADVISE_ROWS = 200_000L;

    private final DataSource dataSource;
    private final boolean enabled;

    public InfrastructureSearchLikeIndexAdvisor(DataSource dataSource, boolean enabled) {
        this.dataSource = dataSource;
        this.enabled = enabled;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!enabled) {
            return;
        }
        try (Connection conn = dataSource.getConnection()) {
            long estimatedRows = queryLong(conn,
                    "select coalesce((select reltuples::bigint from pg_class c "
                            + "join pg_namespace n on n.oid = c.relnamespace "
                            + "where c.relname = 'infra_resource_search_doc' "
                            + "and n.nspname = current_schema()), 0)");
            boolean hasTrgmIndex = queryLong(conn,
                    "select count(*) from pg_indexes where schemaname = current_schema() "
                            + "and tablename = 'infra_resource_search_doc' "
                            + "and indexdef ilike '%gin%' and indexdef ilike '%search_text%'") > 0;
            if (shouldAdvise(estimatedRows, hasTrgmIndex)) {
                String schema = currentSchema(conn);
                log.warn("[Infrastructure] 资源检索投影估算 {} 行，search_text 缺 trgm GIN 索引："
                        + "「包含」检索走顺序扫，百万级可能超 2s 预算。请 DBA 预建（不在启动事务内建）："
                        + "CREATE EXTENSION IF NOT EXISTS pg_trgm; "
                        + "CREATE INDEX CONCURRENTLY idx_res_doc_search_text_trgm ON {}.infra_resource_search_doc "
                        + "USING gin (search_text gin_trgm_ops);", Long.valueOf(estimatedRows), schema);
            } else if (!hasTrgmIndex) {
                log.info("[Infrastructure] 资源检索投影估算 {} 行（< {}），多重 LIKE 顺序扫在 2s 预算内；"
                        + "超过该规模前建议预建 trgm GIN 索引", Long.valueOf(estimatedRows), Long.valueOf(ADVISE_ROWS));
            }
        } catch (SQLException | RuntimeException ex) {
            // 探针只做建议：任何失败都不阻断启动（与 pg_search 强制探针的 fail-fast 语义不同）
            log.debug("[Infrastructure] trgm 索引建议探针跳过：{}", ex.getMessage());
        }
    }

    /** 纯判据（可单测）：估算行数过阈值且没有 trgm GIN 索引才建议。 */
    static boolean shouldAdvise(long estimatedRows, boolean hasTrgmIndex) {
        return estimatedRows >= ADVISE_ROWS && !hasTrgmIndex;
    }

    private static long queryLong(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private static String currentSchema(Connection conn) {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("select current_schema()")) {
            return rs.next() ? rs.getString(1) : "public";
        } catch (SQLException ex) {
            return "public";
        }
    }
}

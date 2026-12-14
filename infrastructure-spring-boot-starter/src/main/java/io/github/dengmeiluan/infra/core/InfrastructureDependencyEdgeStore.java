package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Infra PG 物化依赖图存储（表 {@code infra_dependency_edge}）。
 *
 * <p>双向覆盖索引 {@code idx_infra_dep_edge_src} / {@code idx_infra_dep_edge_tgt} 保障
 * {@code app-dependencies} 与 {@code connection-impact} 100% 走 Index-Only Scan。</p>
 */
public class InfrastructureDependencyEdgeStore {

    public static final String TYPE_APP = "APP";
    public static final String TYPE_CONFIG = "CONFIG";
    public static final String TYPE_CONNECTION = "CONNECTION";

    public static final String EDGE_APP_USES_CONFIG = "APP_USES_CONFIG";
    public static final String EDGE_CONFIG_DEFINES_CONN = "CONFIG_DEFINES_CONN";
    public static final String EDGE_CONFIG_REFS_CONN = "CONFIG_REFS_CONN";

    static final String TABLE = "infra_dependency_edge";

    private static final String CREATE_H2_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
            + "source_type VARCHAR(24) NOT NULL,"
            + "source_key VARCHAR(256) NOT NULL,"
            + "edge_type VARCHAR(32) NOT NULL,"
            + "target_type VARCHAR(24) NOT NULL,"
            + "target_key VARCHAR(256) NOT NULL,"
            + "environment VARCHAR(32),"
            + "product_type VARCHAR(64),"
            + "source_label VARCHAR(256),"
            + "target_label VARCHAR(256),"
            + "confidence SMALLINT NOT NULL DEFAULT 100,"
            + "evidence VARCHAR(256),"
            + "update_time TIMESTAMP NOT NULL,"
            + "CONSTRAINT uk_infra_dep_edge_h2 UNIQUE (source_type, source_key, edge_type, target_type, target_key)"
            + ")";

    private static final String PG_UPSERT_SQL = "INSERT INTO " + TABLE
            + " (source_type, source_key, edge_type, target_type, target_key,"
            + "  environment, product_type, source_label, target_label, confidence, evidence, update_time)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)"
            + " ON CONFLICT (source_type, source_key, edge_type, target_type, target_key) DO UPDATE SET"
            + "  environment = EXCLUDED.environment,"
            + "  product_type = EXCLUDED.product_type,"
            + "  source_label = EXCLUDED.source_label,"
            + "  target_label = EXCLUDED.target_label,"
            + "  confidence = EXCLUDED.confidence,"
            + "  evidence = EXCLUDED.evidence,"
            + "  update_time = EXCLUDED.update_time"
            + " WHERE " + TABLE + ".confidence IS DISTINCT FROM EXCLUDED.confidence"
            + "    OR " + TABLE + ".evidence IS DISTINCT FROM EXCLUDED.evidence"
            + "    OR " + TABLE + ".product_type IS DISTINCT FROM EXCLUDED.product_type";

    private static final String H2_MERGE_SQL = "MERGE INTO " + TABLE
            + " (source_type, source_key, edge_type, target_type, target_key,"
            + "  environment, product_type, source_label, target_label, confidence, evidence, update_time)"
            + " KEY (source_type, source_key, edge_type, target_type, target_key)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public InfrastructureDependencyEdgeStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            jdbc.execute(CREATE_H2_SQL);
        }
    }

    public static final class DependencyEdge {
        private final String sourceType;
        private final String sourceKey;
        private final String edgeType;
        private final String targetType;
        private final String targetKey;
        private final String environment;
        private final String productType;
        private final String sourceLabel;
        private final String targetLabel;
        private final int confidence;
        private final String evidence;

        public DependencyEdge(String sourceType, String sourceKey, String edgeType,
                              String targetType, String targetKey, String environment,
                              String productType, String sourceLabel, String targetLabel,
                              int confidence, String evidence) {
            this.sourceType = sourceType;
            this.sourceKey = sourceKey;
            this.edgeType = edgeType;
            this.targetType = targetType;
            this.targetKey = targetKey;
            this.environment = environment;
            this.productType = productType;
            this.sourceLabel = sourceLabel;
            this.targetLabel = targetLabel;
            this.confidence = confidence;
            this.evidence = evidence;
        }

        public String getSourceType() { return sourceType; }
        public String getSourceKey() { return sourceKey; }
        public String getEdgeType() { return edgeType; }
        public String getTargetType() { return targetType; }
        public String getTargetKey() { return targetKey; }
        public String getEnvironment() { return environment; }
        public String getProductType() { return productType; }
        public String getSourceLabel() { return sourceLabel; }
        public String getTargetLabel() { return targetLabel; }
        public int getConfidence() { return confidence; }
        public String getEvidence() { return evidence; }
    }

    /** 原子替换某条配置关联的全部依赖边（删除旧边 + 批量写入新边，PG 启用 synchronous_commit=off）。 */
    public void replaceEdgesForConfig(final String configCoordinateKey, final List<DependencyEdge> edges) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            boolean prevAuto = connection.getAutoCommit();
            try {
                connection.setAutoCommit(false);
                if (postgres) {
                    try (PreparedStatement setSync = connection.prepareStatement("SET LOCAL synchronous_commit = off")) {
                        setSync.execute();
                    }
                }
                try (PreparedStatement delSrc = connection.prepareStatement(
                        "DELETE FROM " + TABLE + " WHERE (source_type = 'CONFIG' AND source_key = ?)"
                                + " OR (target_type = 'CONFIG' AND target_key = ?)")) {
                    delSrc.setString(1, configCoordinateKey);
                    delSrc.setString(2, configCoordinateKey);
                    delSrc.executeUpdate();
                }
                if (edges != null && !edges.isEmpty()) {
                    String sql = postgres ? PG_UPSERT_SQL : H2_MERGE_SQL;
                    Timestamp now = new Timestamp(System.currentTimeMillis());
                    try (PreparedStatement ps = connection.prepareStatement(sql)) {
                        for (DependencyEdge edge : edges) {
                            ps.setString(1, edge.getSourceType());
                            ps.setString(2, edge.getSourceKey());
                            ps.setString(3, edge.getEdgeType());
                            ps.setString(4, edge.getTargetType());
                            ps.setString(5, edge.getTargetKey());
                            ps.setString(6, edge.getEnvironment());
                            ps.setString(7, edge.getProductType());
                            ps.setString(8, edge.getSourceLabel());
                            ps.setString(9, edge.getTargetLabel());
                            ps.setInt(10, edge.getConfidence());
                            ps.setString(11, edge.getEvidence());
                            ps.setTimestamp(12, now);
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                }
                connection.commit();
            } catch (SQLException ex) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // ignore
                }
                throw ex;
            } finally {
                try {
                    connection.setAutoCommit(prevAuto);
                } catch (SQLException ignored) {
                    // ignore
                }
            }
            return null;
        });
    }

    public List<DependencyEdge> findBySource(String sourceType, String sourceKey, List<String> environments) {
        if (sourceType == null || sourceKey == null) {
            return Collections.emptyList();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT source_type, source_key, edge_type, target_type, target_key,"
                        + " environment, product_type, source_label, target_label, confidence, evidence"
                        + " FROM " + TABLE + " WHERE source_type = ? AND source_key = ?");
        List<Object> params = new ArrayList<Object>();
        params.add(sourceType);
        params.add(sourceKey);
        appendEnvFilter(sql, params, environments);
        return jdbc.query(sql.toString(), params.toArray(), (rs, rowNum) -> mapEdge(rs));
    }

    public List<DependencyEdge> findBySources(String sourceType, List<String> sourceKeys, List<String> environments) {
        if (sourceType == null || sourceKeys == null || sourceKeys.isEmpty()) {
            return Collections.emptyList();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT source_type, source_key, edge_type, target_type, target_key,"
                        + " environment, product_type, source_label, target_label, confidence, evidence"
                        + " FROM " + TABLE + " WHERE source_type = ? AND source_key IN (");
        List<Object> params = new ArrayList<Object>();
        params.add(sourceType);
        for (int i = 0; i < sourceKeys.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
            params.add(sourceKeys.get(i));
        }
        sql.append(')');
        appendEnvFilter(sql, params, environments);
        return jdbc.query(sql.toString(), params.toArray(), (rs, rowNum) -> mapEdge(rs));
    }

    public List<DependencyEdge> findByTarget(String targetType, String targetKey, List<String> environments) {
        if (targetType == null || targetKey == null) {
            return Collections.emptyList();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT source_type, source_key, edge_type, target_type, target_key,"
                        + " environment, product_type, source_label, target_label, confidence, evidence"
                        + " FROM " + TABLE + " WHERE target_type = ? AND target_key = ?");
        List<Object> params = new ArrayList<Object>();
        params.add(targetType);
        params.add(targetKey);
        appendEnvFilter(sql, params, environments);
        return jdbc.query(sql.toString(), params.toArray(), (rs, rowNum) -> mapEdge(rs));
    }

    public List<String> findMatchingApps(String appQuery, List<String> environments, int limit) {
        if (appQuery == null || appQuery.trim().isEmpty()) {
            return Collections.emptyList();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT source_key FROM " + TABLE
                        + " WHERE source_type = 'APP' AND LOWER(source_key) LIKE ? ESCAPE '!'");
        List<Object> params = new ArrayList<Object>();
        String q = appQuery.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        params.add("%" + q + "%");
        appendEnvFilter(sql, params, environments);
        sql.append(" ORDER BY source_key ASC LIMIT ").append(Math.max(1, Math.min(50, limit)));
        return jdbc.queryForList(sql.toString(), params.toArray(), String.class);
    }

    public long countAll() {
        Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE, Long.class);
        return cnt == null ? 0L : cnt.longValue();
    }

    private static void appendEnvFilter(StringBuilder sql, List<Object> params, List<String> environments) {
        if (environments == null || environments.isEmpty()) {
            return;
        }
        sql.append(" AND LOWER(environment) IN (");
        for (int i = 0; i < environments.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
            params.add(environments.get(i).trim().toLowerCase(Locale.ROOT));
        }
        sql.append(')');
    }

    private static DependencyEdge mapEdge(ResultSet rs) throws SQLException {
        return new DependencyEdge(
                rs.getString("source_type"),
                rs.getString("source_key"),
                rs.getString("edge_type"),
                rs.getString("target_type"),
                rs.getString("target_key"),
                rs.getString("environment"),
                rs.getString("product_type"),
                rs.getString("source_label"),
                rs.getString("target_label"),
                rs.getInt("confidence"),
                rs.getString("evidence"));
    }
}

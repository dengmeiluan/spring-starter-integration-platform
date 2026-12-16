package io.github.dengmeiluan.infra.mcp.audit;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Infra PG 原生 MCP 调用审计存储（表 {@code infra_mcp_call}）。
 *
 * <p>极致读写性能设计：
 * <ul>
 *   <li>PG 模式下由 Flyway {@code V28} 独占建表与索引（跳过运行期 DDL，零 WARN）；</li>
 *   <li>{@link #appendBatch} 在单事务内启用 {@code SET LOCAL synchronous_commit = off}
 *       并配合 pgjdbc {@code reWriteBatchedInserts=true} 做多值批量插入；</li>
 *   <li>{@link #summarizeKeyUsage} 直接扫描双覆盖索引
 *       {@code (key_id, at_ms DESC) INCLUDE (tool, action, ok, ms)} /
 *       {@code (at_ms DESC) INCLUDE (key_id, tool, action, ok, ms)}，零回表计算趋势与工具分布。</li>
 * </ul>
 */
public class JdbcMcpCallAuditStore implements McpCallAuditStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcMcpCallAuditStore.class);

    static final String TABLE = "infra_mcp_call";

    static final String CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "method VARCHAR(96),"
            + "tool VARCHAR(96),"
            + "action VARCHAR(64),"
            + "at_ms BIGINT NOT NULL,"
            + "ok BOOLEAN,"
            + "ms BIGINT NOT NULL,"
            + "billable BOOLEAN,"
            + "request_id VARCHAR(128),"
            + "ip VARCHAR(64),"
            + "remote_ip VARCHAR(64),"
            + "ua VARCHAR(255),"
            + "http VARCHAR(160),"
            + "origin VARCHAR(160),"
            + "transport VARCHAR(32),"
            + "key_id VARCHAR(64),"
            + "key_name VARCHAR(128),"
            + "credential_scope VARCHAR(32),"
            + "args_digest VARCHAR(512)"
            + ")";

    private static final String INSERT_SQL = "INSERT INTO " + TABLE
            + " (id, method, tool, action, at_ms, ok, ms, billable, request_id, ip, remote_ip,"
            + " ua, http, origin, transport, key_id, key_name, credential_scope, args_digest)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SELECT_COLUMNS = "SELECT method, tool, action, at_ms, ok, ms, billable,"
            + " request_id, ip, remote_ip, ua, http, origin, transport, key_id, key_name,"
            + " credential_scope, args_digest"
            + " FROM " + TABLE;

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public JdbcMcpCallAuditStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            ensureH2Schema();
        }
    }

    public boolean isPostgreSql() {
        return postgres;
    }

    @Override
    public boolean prefersAsyncBatch() {
        return postgres;
    }

    void ensureH2Schema() {
        jdbc.execute(CREATE_TABLE_SQL);
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_at ON " + TABLE + " (at_ms)");
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_key ON " + TABLE + " (key_id, at_ms)");
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] infra_mcp_call 索引创建跳过：{}", ex.getMessage());
        }
        Set<String> cols = existingColumns();
        ensureColumnIfMissing(cols, "action", "VARCHAR(64)");
        ensureColumnIfMissing(cols, "args_digest", "VARCHAR(512)");
        ensureColumnIfMissing(cols, "credential_scope", "VARCHAR(32)");
    }

    private Set<String> existingColumns() {
        Set<String> names = new HashSet<String>();
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            DatabaseMetaData meta = connection.getMetaData();
            readColumnNames(meta, TABLE, names);
            readColumnNames(meta, TABLE.toUpperCase(Locale.ROOT), names);
            return null;
        });
        return names;
    }

    private static void readColumnNames(DatabaseMetaData meta, String tablePattern, Set<String> out)
            throws SQLException {
        try (ResultSet rs = meta.getColumns(null, null, tablePattern, null)) {
            while (rs.next()) {
                String col = rs.getString("COLUMN_NAME");
                if (col != null) {
                    out.add(col.toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    private void ensureColumnIfMissing(Set<String> existing, String column, String typeDef) {
        if (existing.contains(column.toLowerCase(Locale.ROOT))) {
            return;
        }
        try {
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN " + column + " " + typeDef);
            existing.add(column.toLowerCase(Locale.ROOT));
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] infra_mcp_call 补列 {} 跳过：{}", column, ex.getMessage());
        }
    }

    @Override
    public void append(McpCallAudit record) {
        if (record == null) {
            return;
        }
        String id = UUID.randomUUID().toString();
        jdbc.update(INSERT_SQL, new Object[] {
                id,
                record.getMethod(),
                record.getTool(),
                record.getAction(),
                Long.valueOf(record.getAt()),
                Boolean.valueOf(record.isOk()),
                Long.valueOf(record.getMs()),
                Boolean.valueOf(record.isBillable()),
                record.getRequestId(),
                record.getIp(),
                record.getRemoteIp(),
                record.getUa(),
                record.getHttp(),
                record.getOrigin(),
                record.getTransport(),
                record.getKeyId(),
                record.getKeyName(),
                record.getCredentialScope(),
                record.getArgsDigest()
        });
    }

    @Override
    public void appendBatch(final List<McpCallAudit> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        if (postgres) {
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                boolean prevAutoCommit = connection.getAutoCommit();
                try {
                    connection.setAutoCommit(false);
                    try (PreparedStatement setSync = connection.prepareStatement("SET LOCAL synchronous_commit = off")) {
                        setSync.execute();
                    }
                    try (PreparedStatement ps = connection.prepareStatement(INSERT_SQL)) {
                        for (McpCallAudit record : batch) {
                            if (record == null) {
                                continue;
                            }
                            bindInsert(ps, record);
                            ps.addBatch();
                        }
                        ps.executeBatch();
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
                        connection.setAutoCommit(prevAutoCommit);
                    } catch (SQLException ignored) {
                        // ignore
                    }
                }
                return null;
            });
            return;
        }
        final List<McpCallAudit> nonNull = new ArrayList<McpCallAudit>(batch.size());
        for (McpCallAudit item : batch) {
            if (item != null) {
                nonNull.add(item);
            }
        }
        if (nonNull.isEmpty()) {
            return;
        }
        jdbc.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                bindInsert(ps, nonNull.get(i));
            }

            @Override
            public int getBatchSize() {
                return nonNull.size();
            }
        });
    }

    private static void bindInsert(PreparedStatement ps, McpCallAudit record) throws SQLException {
        ps.setString(1, UUID.randomUUID().toString());
        ps.setString(2, record.getMethod());
        ps.setString(3, record.getTool());
        ps.setString(4, record.getAction());
        ps.setLong(5, record.getAt());
        ps.setBoolean(6, record.isOk());
        ps.setLong(7, record.getMs());
        ps.setBoolean(8, record.isBillable());
        ps.setString(9, record.getRequestId());
        ps.setString(10, record.getIp());
        ps.setString(11, record.getRemoteIp());
        ps.setString(12, record.getUa());
        ps.setString(13, record.getHttp());
        ps.setString(14, record.getOrigin());
        ps.setString(15, record.getTransport());
        ps.setString(16, record.getKeyId());
        ps.setString(17, record.getKeyName());
        ps.setString(18, record.getCredentialScope());
        ps.setString(19, record.getArgsDigest());
    }

    @Override
    public List<McpCallAudit> list(String keyId, int limit) {
        int effective = Math.max(1, limit);
        if (keyId == null) {
            return jdbc.query(SELECT_COLUMNS + " ORDER BY at_ms DESC LIMIT " + effective,
                    (rs, rowNum) -> toRecord(rs));
        }
        return jdbc.query(SELECT_COLUMNS + " WHERE key_id = ? ORDER BY at_ms DESC LIMIT " + effective,
                (rs, rowNum) -> toRecord(rs), keyId);
    }

    @Override
    public List<McpCallAudit> list(String keyId, int limit, int offset) {
        int effective = Math.max(1, limit);
        int skip = Math.max(0, offset);
        if (skip == 0) {
            return list(keyId, effective);
        }
        if (keyId == null) {
            return jdbc.query(SELECT_COLUMNS + " ORDER BY at_ms DESC LIMIT " + effective + " OFFSET " + skip,
                    (rs, rowNum) -> toRecord(rs));
        }
        return jdbc.query(SELECT_COLUMNS + " WHERE key_id = ? ORDER BY at_ms DESC LIMIT " + effective + " OFFSET " + skip,
                (rs, rowNum) -> toRecord(rs), keyId);
    }

    @Override
    public KeyUsageSummary summarizeKeyUsage(String keyId, int days, int recentLimit, long nowMs) {
        int safeDays = Math.max(1, Math.min(31, days));
        int safeRecent = Math.max(0, Math.min(100, recentLimit));
        long floorMs = nowMs - safeDays * 86_400_000L;

        // 覆盖索引列投影查询（PG 100% Index-Only Scan，不碰堆表与 args_digest）
        String filterSql = keyId == null
                ? "SELECT at_ms, tool, action, ok, ms FROM " + TABLE + " WHERE at_ms >= ? ORDER BY at_ms DESC"
                : "SELECT at_ms, tool, action, ok, ms FROM " + TABLE + " WHERE key_id = ? AND at_ms >= ? ORDER BY at_ms DESC";
        Object[] params = keyId == null
                ? new Object[] { Long.valueOf(floorMs) }
                : new Object[] { keyId, Long.valueOf(floorMs) };

        final Map<String, Long> dailyCounts = new LinkedHashMap<String, Long>();
        final Map<String, Long> toolCounts = new LinkedHashMap<String, Long>();
        final List<Map<String, Object>> recentCalls = new ArrayList<Map<String, Object>>();
        final long[] totals = new long[2];

        jdbc.query(filterSql, params, rs -> {
            long at = rs.getLong("at_ms");
            String tool = rs.getString("tool");
            String action = rs.getString("action");
            boolean ok = rs.getBoolean("ok");
            long ms = rs.getLong("ms");

            totals[0]++;
            if (!ok) {
                totals[1]++;
            }
            String dayKey = McpKeyRecord.utcDayKey(at);
            Long prevDay = dailyCounts.get(dayKey);
            dailyCounts.put(dayKey, Long.valueOf(prevDay == null ? 1L : prevDay.longValue() + 1L));
            if (tool != null && !tool.isEmpty()) {
                Long prevTool = toolCounts.get(tool);
                toolCounts.put(tool, Long.valueOf(prevTool == null ? 1L : prevTool.longValue() + 1L));
            }
            if (recentCalls.size() < safeRecent) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("at", Long.valueOf(at));
                item.put("tool", tool);
                if (action != null && !action.isEmpty()) {
                    item.put("action", action);
                }
                item.put("ok", Boolean.valueOf(ok));
                item.put("ms", Long.valueOf(ms));
                recentCalls.add(item);
            }
        });

        return new KeyUsageSummary(totals[0], totals[1], dailyCounts, toolCounts, recentCalls);
    }

    @Override
    public int prune(int retentionDays) {
        long floor = System.currentTimeMillis() - Math.max(1, retentionDays) * 86_400_000L;
        return jdbc.update("DELETE FROM " + TABLE + " WHERE at_ms < ?", Long.valueOf(floor));
    }

    public int count() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE, Integer.class);
        return count == null ? 0 : count.intValue();
    }

    private McpCallAudit toRecord(ResultSet rs) throws SQLException {
        McpCallAudit record = new McpCallAudit();
        record.setMethod(rs.getString("method"));
        record.setTool(rs.getString("tool"));
        record.setAction(rs.getString("action"));
        record.setAt(rs.getLong("at_ms"));
        record.setOk(rs.getBoolean("ok"));
        record.setMs(rs.getLong("ms"));
        record.setBillable(rs.getBoolean("billable"));
        record.setRequestId(rs.getString("request_id"));
        record.setIp(rs.getString("ip"));
        record.setRemoteIp(rs.getString("remote_ip"));
        record.setUa(rs.getString("ua"));
        record.setHttp(rs.getString("http"));
        record.setOrigin(rs.getString("origin"));
        record.setTransport(rs.getString("transport"));
        record.setKeyId(rs.getString("key_id"));
        record.setKeyName(rs.getString("key_name"));
        record.setCredentialScope(rs.getString("credential_scope"));
        record.setArgsDigest(rs.getString("args_digest"));
        return record;
    }

    static List<McpCallAudit> empty() {
        return new ArrayList<McpCallAudit>();
    }
}

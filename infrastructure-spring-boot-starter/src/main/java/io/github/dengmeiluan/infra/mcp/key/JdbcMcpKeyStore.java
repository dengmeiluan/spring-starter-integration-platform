package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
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
import java.util.concurrent.ConcurrentHashMap;

/**
 * Infra PG 原生 MCP Key 存储实现（表 {@code infra_mcp_key}）。
 *
 * <p>极致读写性能设计：
 * <ul>
 *   <li>PG 模式下由 Flyway {@code V28} 独占建表与索引（跳过运行期 DDL，零 WARN）；</li>
 *   <li>策略字段原生 {@code JSONB}，彻底剥离原每次调用都要重写的大 JSON 账本列；</li>
 *   <li>配额预占走单条原子 HOT {@code UPDATE ... RETURNING}（{@code fillfactor=80} 零索引膨胀），
 *       且内置 {@code enabled=TRUE AND revoked_at=0 AND expires_at} 校验保证撤销瞬时生效；</li>
 *   <li>统计更新走批量写合并 + PG {@code SET LOCAL synchronous_commit = off}；</li>
 *   <li>非 PG（H2 离线单测）自动切 ANSI SQL + 按 {@code keyId} 分段锁兜底。</li>
 * </ul>
 */
public class JdbcMcpKeyStore implements McpKeyStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcMcpKeyStore.class);

    static final String TABLE = "infra_mcp_key";
    private static final long WINDOW_MILLIS = 60_000L;

    private static final String CREATE_TABLE_H2_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "prefix VARCHAR(64),"
            + "name VARCHAR(128),"
            + "owner_name VARCHAR(128),"
            + "role_name VARCHAR(32),"
            + "credential_scope VARCHAR(32),"
            + "allow_write BOOLEAN NOT NULL DEFAULT FALSE,"
            + "key_hash VARCHAR(128),"
            + "secret_encrypted TEXT,"
            + "allowed_tools TEXT,"
            + "permissions TEXT,"
            + "field_allowlist TEXT,"
            + "namespaces TEXT,"
            + "environments TEXT,"
            + "scope_overrides TEXT,"
            + "requests_per_minute INT NOT NULL,"
            + "daily_quota BIGINT NOT NULL,"
            + "monthly_quota BIGINT NOT NULL,"
            + "enabled BOOLEAN NOT NULL,"
            + "created_at BIGINT NOT NULL,"
            + "expires_at BIGINT NOT NULL,"
            + "last_used_at BIGINT NOT NULL,"
            + "revoked_at BIGINT NOT NULL,"
            + "request_count BIGINT NOT NULL,"
            + "error_count BIGINT NOT NULL,"
            + "audit_log TEXT,"
            + "last_tool VARCHAR(128),"
            + "window_start BIGINT NOT NULL,"
            + "window_count BIGINT NOT NULL,"
            + "day_key VARCHAR(16),"
            + "day_count BIGINT NOT NULL,"
            + "month_key VARCHAR(16),"
            + "month_count BIGINT NOT NULL"
            + ")";

    private static final String INSERT_COLUMNS =
            "(id, prefix, name, owner_name, role_name, credential_scope, allow_write, key_hash,"
            + " secret_encrypted, allowed_tools, permissions, field_allowlist, namespaces,"
            + " environments, scope_overrides, requests_per_minute, daily_quota, monthly_quota,"
            + " enabled, created_at, expires_at, last_used_at, revoked_at, request_count,"
            + " error_count, audit_log, last_tool, window_start, window_count, day_key,"
            + " day_count, month_key, month_count)";

    private static final String INSERT_SQL_PG = "INSERT INTO " + TABLE + " " + INSERT_COLUMNS
            + " VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?::jsonb,"
            + "?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?)";

    private static final String INSERT_SQL_ANSI = "INSERT INTO " + TABLE + " " + INSERT_COLUMNS
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String UPDATE_SQL_PG = "UPDATE " + TABLE
            + " SET prefix=?, name=?, owner_name=?, role_name=?, credential_scope=?, allow_write=?,"
            + " key_hash=?, secret_encrypted=?, allowed_tools=?::jsonb, permissions=?::jsonb,"
            + " field_allowlist=?::jsonb, namespaces=?::jsonb, environments=?::jsonb,"
            + " scope_overrides=?::jsonb, requests_per_minute=?, daily_quota=?, monthly_quota=?,"
            + " enabled=?, created_at=?, expires_at=?, last_used_at=?, revoked_at=?,"
            + " request_count=?, error_count=?, audit_log=?::jsonb, last_tool=?,"
            + " window_start=?, window_count=?, day_key=?, day_count=?, month_key=?, month_count=?"
            + " WHERE id=?";

    private static final String UPDATE_SQL_ANSI = "UPDATE " + TABLE
            + " SET prefix=?, name=?, owner_name=?, role_name=?, credential_scope=?, allow_write=?,"
            + " key_hash=?, secret_encrypted=?, allowed_tools=?, permissions=?,"
            + " field_allowlist=?, namespaces=?, environments=?, scope_overrides=?,"
            + " requests_per_minute=?, daily_quota=?, monthly_quota=?, enabled=?, created_at=?,"
            + " expires_at=?, last_used_at=?, revoked_at=?, request_count=?, error_count=?,"
            + " audit_log=?, last_tool=?, window_start=?, window_count=?, day_key=?, day_count=?,"
            + " month_key=?, month_count=?"
            + " WHERE id=?";

    private static final String SELECT_COLUMNS = "SELECT id, prefix, name, owner_name, role_name,"
            + " credential_scope, allow_write, key_hash, secret_encrypted, allowed_tools, permissions,"
            + " field_allowlist, namespaces, environments, scope_overrides,"
            + " requests_per_minute, daily_quota, monthly_quota, enabled, created_at, expires_at,"
            + " last_used_at, revoked_at, request_count, error_count, audit_log, last_tool,"
            + " window_start, window_count, day_key, day_count, month_key, month_count"
            + " FROM " + TABLE;

    /** 单条 HOT 原子配额预占 SQL（PG 原生，非索引列更新零索引膨胀，含撤销/过期实时检查）。 */
    private static final String PG_ATOMIC_RESERVE_SQL = "UPDATE " + TABLE
            + " SET window_start = CASE WHEN ? - window_start >= 60000 OR window_start = 0 THEN ? ELSE window_start END,"
            + "     window_count = CASE WHEN ? - window_start >= 60000 OR window_start = 0 THEN 1 ELSE window_count + 1 END,"
            + "     day_key      = CASE WHEN day_key = ? THEN day_key ELSE ? END,"
            + "     day_count    = CASE WHEN day_key = ? THEN day_count + 1 ELSE 1 END,"
            + "     month_key    = CASE WHEN month_key = ? THEN month_key ELSE ? END,"
            + "     month_count  = CASE WHEN month_key = ? THEN month_count + 1 ELSE 1 END,"
            + "     request_count = request_count + 1"
            + " WHERE id = ?"
            + "   AND enabled = TRUE"
            + "   AND revoked_at = 0"
            + "   AND (expires_at = 0 OR expires_at > ?)"
            + "   AND (requests_per_minute <= 0 OR (CASE WHEN ? - window_start >= 60000 OR window_start = 0 THEN 0 ELSE window_count END) < requests_per_minute)"
            + "   AND (daily_quota <= 0 OR (CASE WHEN day_key = ? THEN day_count ELSE 0 END) < daily_quota)"
            + "   AND (monthly_quota <= 0 OR (CASE WHEN month_key = ? THEN month_count ELSE 0 END) < monthly_quota)"
            + " RETURNING window_start, window_count, day_key, day_count, month_key, month_count, request_count";

    private static final String BATCH_STATS_SQL = "UPDATE " + TABLE
            + " SET last_used_at = CASE WHEN ? > last_used_at THEN ? ELSE last_used_at END,"
            + "     last_tool = COALESCE(?, last_tool),"
            + "     error_count = error_count + ?"
            + " WHERE id = ?";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final boolean postgres;
    private final ConcurrentHashMap<String, Object> localKeyLocks = new ConcurrentHashMap<String, Object>();

    public JdbcMcpKeyStore(DataSource dataSource, ObjectMapper objectMapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            ensureH2Schema();
        }
    }

    public boolean isPostgreSql() {
        return postgres;
    }

    @Override
    public boolean prefersStatCoalescing() {
        return true;
    }

    /** 仅非 PG 离线单测（H2）走元数据预判建表/补列，彻底消除运行期 DDL 噪音。 */
    private void ensureH2Schema() {
        jdbc.execute(CREATE_TABLE_H2_SQL);
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_key_hash ON " + TABLE + " (key_hash)");
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] infra_mcp_key 索引创建跳过：{}", ex.getMessage());
        }
        Set<String> columns = existingColumns();
        ensureColumnIfMissing(columns, "credential_scope", "VARCHAR(32)");
        ensureColumnIfMissing(columns, "allow_write", "BOOLEAN NOT NULL DEFAULT FALSE");
        ensureColumnIfMissing(columns, "field_allowlist", "TEXT");
        ensureColumnIfMissing(columns, "namespaces", "TEXT");
        ensureColumnIfMissing(columns, "environments", "TEXT");
        ensureColumnIfMissing(columns, "scope_overrides", "TEXT");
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
            log.debug("[Infrastructure] infra_mcp_key 补列 {} 跳过：{}", column, ex.getMessage());
        }
    }

    @Override
    public List<McpKeyRecord> list() {
        return jdbc.query(SELECT_COLUMNS + " ORDER BY created_at DESC",
                (rs, rowNum) -> toRecord(rs));
    }

    @Override
    public McpKeyRecord findById(String id) {
        if (id == null) {
            return null;
        }
        List<McpKeyRecord> rows = jdbc.query(SELECT_COLUMNS + " WHERE id = ?",
                (rs, rowNum) -> toRecord(rs), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public McpKeyRecord findByHash(String keyHash) {
        if (keyHash == null) {
            return null;
        }
        List<McpKeyRecord> rows = jdbc.query(SELECT_COLUMNS + " WHERE key_hash = ?",
                (rs, rowNum) -> toRecord(rs), keyHash);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public McpKeyRecord create(McpKeyRecord record) {
        jdbc.update(postgres ? INSERT_SQL_PG : INSERT_SQL_ANSI, insertArgs(record));
        return record;
    }

    @Override
    public McpKeyRecord update(McpKeyRecord record) {
        int rows = jdbc.update(postgres ? UPDATE_SQL_PG : UPDATE_SQL_ANSI, updateArgs(record));
        return rows == 0 ? null : record;
    }

    @Override
    public McpKeyRecord revoke(String id, long revokedAt) {
        int rows = jdbc.update("UPDATE " + TABLE + " SET enabled=?, revoked_at=? WHERE id=?",
                Boolean.FALSE, Long.valueOf(revokedAt), id);
        return rows == 0 ? null : findById(id);
    }

    @Override
    public void recordCall(McpKeyRecord record) {
        if (record == null) {
            return;
        }
        jdbc.update(BATCH_STATS_SQL,
                Long.valueOf(record.getLastUsedAt()),
                Long.valueOf(record.getLastUsedAt()),
                record.getLastTool(),
                Long.valueOf(0L),
                record.getId());
    }

    @Override
    public QuotaReservationResult reserveQuotaAtomic(String keyId, long nowMs, String dayKey, String monthKey) {
        if (keyId == null) {
            return QuotaReservationResult.unusable();
        }
        if (postgres) {
            return reserveQuotaPostgres(keyId, nowMs, dayKey, monthKey);
        }
        return reserveQuotaAnsiLocked(keyId, nowMs, dayKey, monthKey);
    }

    private QuotaReservationResult reserveQuotaPostgres(String keyId, long nowMs, String dayKey, String monthKey) {
        Long now = Long.valueOf(nowMs);
        List<QuotaReservationResult> updated = jdbc.query(PG_ATOMIC_RESERVE_SQL,
                (rs, rowNum) -> QuotaReservationResult.allowed(
                        rs.getLong("window_start"),
                        rs.getLong("window_count"),
                        rs.getString("day_key"),
                        rs.getLong("day_count"),
                        rs.getString("month_key"),
                        rs.getLong("month_count"),
                        rs.getLong("request_count")),
                now, now, now, dayKey, dayKey, dayKey, monthKey, monthKey, monthKey,
                keyId, now, now, dayKey, monthKey);
        if (!updated.isEmpty()) {
            return updated.get(0);
        }
        return diagnoseQuotaRejection(keyId, nowMs, dayKey, monthKey);
    }

    private QuotaReservationResult reserveQuotaAnsiLocked(String keyId, long nowMs, String dayKey, String monthKey) {
        Object lock = localKeyLocks.computeIfAbsent(keyId, ignored -> new Object());
        synchronized (lock) {
            McpKeyRecord current = findById(keyId);
            if (current == null || !current.isUsable(nowMs)) {
                return QuotaReservationResult.unusable();
            }
            long windowStart = current.getWindowStart();
            long windowCount = current.getWindowCount();
            if (nowMs - windowStart >= WINDOW_MILLIS || windowStart == 0L) {
                windowStart = nowMs;
                windowCount = 0L;
            }
            int rpm = current.getRequestsPerMinute();
            if (rpm > 0 && windowCount >= rpm) {
                long elapsed = Math.max(0L, nowMs - windowStart);
                int retryAfter = (int) Math.max(1L, (WINDOW_MILLIS - elapsed + 999L) / 1000L);
                return QuotaReservationResult.rateLimited(retryAfter, rpm);
            }
            long dayCount = dayKey.equals(current.getDayKey()) ? current.getDayCount() : 0L;
            if (current.getDailyQuota() > 0 && dayCount >= current.getDailyQuota()) {
                return QuotaReservationResult.dailyQuotaExceeded(current.getDailyQuota());
            }
            long monthCount = monthKey.equals(current.getMonthKey()) ? current.getMonthCount() : 0L;
            if (current.getMonthlyQuota() > 0 && monthCount >= current.getMonthlyQuota()) {
                return QuotaReservationResult.monthlyQuotaExceeded(current.getMonthlyQuota());
            }
            long nextWindowCount = windowCount + 1L;
            long nextDayCount = dayCount + 1L;
            long nextMonthCount = monthCount + 1L;
            long nextRequestCount = current.getRequestCount() + 1L;
            int rows = jdbc.update(
                    "UPDATE " + TABLE + " SET window_start=?, window_count=?, day_key=?, day_count=?,"
                            + " month_key=?, month_count=?, request_count=? WHERE id=? AND enabled=TRUE AND revoked_at=0",
                    Long.valueOf(windowStart), Long.valueOf(nextWindowCount),
                    dayKey, Long.valueOf(nextDayCount),
                    monthKey, Long.valueOf(nextMonthCount),
                    Long.valueOf(nextRequestCount), keyId);
            if (rows == 0) {
                return QuotaReservationResult.unusable();
            }
            return QuotaReservationResult.allowed(windowStart, nextWindowCount, dayKey, nextDayCount,
                    monthKey, nextMonthCount, nextRequestCount);
        }
    }

    private QuotaReservationResult diagnoseQuotaRejection(String keyId, long nowMs, String dayKey, String monthKey) {
        McpKeyRecord current = findById(keyId);
        if (current == null || !current.isUsable(nowMs)) {
            return QuotaReservationResult.unusable();
        }
        int rpm = current.getRequestsPerMinute();
        if (rpm > 0 && current.getWindowStart() > 0L
                && nowMs - current.getWindowStart() < WINDOW_MILLIS
                && current.getWindowCount() >= rpm) {
            long elapsed = Math.max(0L, nowMs - current.getWindowStart());
            int retryAfter = (int) Math.max(1L, (WINDOW_MILLIS - elapsed + 999L) / 1000L);
            return QuotaReservationResult.rateLimited(retryAfter, rpm);
        }
        if (current.getDailyQuota() > 0
                && dayKey.equals(current.getDayKey())
                && current.getDayCount() >= current.getDailyQuota()) {
            return QuotaReservationResult.dailyQuotaExceeded(current.getDailyQuota());
        }
        if (current.getMonthlyQuota() > 0
                && monthKey.equals(current.getMonthKey())
                && current.getMonthCount() >= current.getMonthlyQuota()) {
            return QuotaReservationResult.monthlyQuotaExceeded(current.getMonthlyQuota());
        }
        return QuotaReservationResult.unusable();
    }

    @Override
    public void batchRecordStats(Map<String, KeyStatDelta> deltas) {
        if (deltas == null || deltas.isEmpty()) {
            return;
        }
        final List<Map.Entry<String, KeyStatDelta>> entries =
                new ArrayList<Map.Entry<String, KeyStatDelta>>(deltas.entrySet());
        if (postgres) {
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                boolean prevAutoCommit = connection.getAutoCommit();
                try {
                    connection.setAutoCommit(false);
                    try (PreparedStatement setSync = connection.prepareStatement("SET LOCAL synchronous_commit = off")) {
                        setSync.execute();
                    }
                    try (PreparedStatement ps = connection.prepareStatement(BATCH_STATS_SQL)) {
                        for (Map.Entry<String, KeyStatDelta> entry : entries) {
                            KeyStatDelta delta = entry.getValue();
                            ps.setLong(1, delta.getLastUsedAt());
                            ps.setLong(2, delta.getLastUsedAt());
                            ps.setString(3, delta.getLastTool());
                            ps.setLong(4, delta.getErrorIncrement());
                            ps.setString(5, entry.getKey());
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                    connection.commit();
                } catch (SQLException ex) {
                    try {
                        connection.rollback();
                    } catch (SQLException ignored) {
                        // ignore rollback failure
                    }
                    throw ex;
                } finally {
                    try {
                        connection.setAutoCommit(prevAutoCommit);
                    } catch (SQLException ignored) {
                        // ignore restore failure
                    }
                }
                return null;
            });
            return;
        }
        jdbc.batchUpdate(BATCH_STATS_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                Map.Entry<String, KeyStatDelta> entry = entries.get(i);
                KeyStatDelta delta = entry.getValue();
                ps.setLong(1, delta.getLastUsedAt());
                ps.setLong(2, delta.getLastUsedAt());
                ps.setString(3, delta.getLastTool());
                ps.setLong(4, delta.getErrorIncrement());
                ps.setString(5, entry.getKey());
            }

            @Override
            public int getBatchSize() {
                return entries.size();
            }
        });
    }

    // ───────────── 行 ↔ 记录 ─────────────

    private McpKeyRecord toRecord(ResultSet rs) throws SQLException {
        McpKeyRecord record = new McpKeyRecord();
        record.setId(rs.getString("id"));
        record.setPrefix(rs.getString("prefix"));
        record.setName(rs.getString("name"));
        record.setOwner(rs.getString("owner_name"));
        record.setRole(rs.getString("role_name"));
        record.setCredentialScope(rs.getString("credential_scope"));
        record.setAllowWrite(rs.getBoolean("allow_write"));
        record.setKeyHash(rs.getString("key_hash"));
        record.setSecretEncrypted(rs.getString("secret_encrypted"));
        record.setAllowedTools(readList(rs.getString("allowed_tools")));
        record.setPermissions(readList(rs.getString("permissions")));
        List<String> fieldAllowlist = readList(rs.getString("field_allowlist"));
        record.setFieldAllowlist(fieldAllowlist.isEmpty() ? null : fieldAllowlist);
        List<String> namespaces = readList(rs.getString("namespaces"));
        record.setNamespaces(namespaces.isEmpty() ? null : namespaces);
        List<String> environments = readList(rs.getString("environments"));
        record.setEnvironments(environments.isEmpty() ? null : environments);
        List<Map<String, Object>> scopeOverrides = readMapList(rs.getString("scope_overrides"));
        record.setScopeOverrides(scopeOverrides.isEmpty() ? null : scopeOverrides);
        record.setRequestsPerMinute(rs.getInt("requests_per_minute"));
        record.setDailyQuota(rs.getLong("daily_quota"));
        record.setMonthlyQuota(rs.getLong("monthly_quota"));
        record.setEnabled(rs.getBoolean("enabled"));
        record.setCreatedAt(rs.getLong("created_at"));
        record.setExpiresAt(rs.getLong("expires_at"));
        record.setLastUsedAt(rs.getLong("last_used_at"));
        record.setRevokedAt(rs.getLong("revoked_at"));
        record.setRequestCount(rs.getLong("request_count"));
        record.setErrorCount(rs.getLong("error_count"));
        record.setAuditLog(readMapList(rs.getString("audit_log")));
        record.setLastTool(rs.getString("last_tool"));
        record.setWindowStart(rs.getLong("window_start"));
        record.setWindowCount(rs.getLong("window_count"));
        record.setDayKey(rs.getString("day_key"));
        record.setDayCount(rs.getLong("day_count"));
        record.setMonthKey(rs.getString("month_key"));
        record.setMonthCount(rs.getLong("month_count"));
        return record;
    }

    private Object[] insertArgs(McpKeyRecord record) {
        List<Object> args = new ArrayList<Object>();
        args.add(record.getId());
        args.addAll(java.util.Arrays.asList(commonArgs(record)));
        return args.toArray();
    }

    private Object[] updateArgs(McpKeyRecord record) {
        List<Object> args = new ArrayList<Object>(java.util.Arrays.asList(commonArgs(record)));
        args.add(record.getId());
        return args.toArray();
    }

    private Object[] commonArgs(McpKeyRecord record) {
        return new Object[] {
                record.getPrefix(),
                record.getName(),
                record.getOwner(),
                record.getRole(),
                record.getCredentialScope(),
                Boolean.valueOf(record.allowWrite()),
                record.getKeyHash(),
                record.getSecretEncrypted(),
                writeJson(record.getAllowedTools(), "[]"),
                writeJson(record.getPermissions(), "[]"),
                record.getFieldAllowlist() == null || record.getFieldAllowlist().isEmpty()
                        ? null : writeJson(record.getFieldAllowlist(), "[]"),
                record.getNamespaces() == null || record.getNamespaces().isEmpty()
                        ? null : writeJson(record.getNamespaces(), "[]"),
                record.getEnvironments() == null || record.getEnvironments().isEmpty()
                        ? null : writeJson(record.getEnvironments(), "[]"),
                record.getScopeOverrides() == null || record.getScopeOverrides().isEmpty()
                        ? null : writeJson(record.getScopeOverrides(), "[]"),
                Integer.valueOf(record.getRequestsPerMinute()),
                Long.valueOf(record.getDailyQuota()),
                Long.valueOf(record.getMonthlyQuota()),
                Boolean.valueOf(record.isEnabled()),
                Long.valueOf(record.getCreatedAt()),
                Long.valueOf(record.getExpiresAt()),
                Long.valueOf(record.getLastUsedAt()),
                Long.valueOf(record.getRevokedAt()),
                Long.valueOf(record.getRequestCount()),
                Long.valueOf(record.getErrorCount()),
                writeJson(record.getAuditLog(), "[]"),
                record.getLastTool(),
                Long.valueOf(record.getWindowStart()),
                Long.valueOf(record.getWindowCount()),
                record.getDayKey(),
                Long.valueOf(record.getDayCount()),
                record.getMonthKey(),
                Long.valueOf(record.getMonthCount())
        };
    }

    private String writeJson(Object value, String fallback) {
        try {
            return objectMapper.writeValueAsString(value == null ? new ArrayList<Object>() : value);
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key JSON 字段序列化失败，回落默认值：{}", ex.getMessage());
            return fallback;
        }
    }

    private List<String> readList(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<String>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() { });
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key 列表字段反序列化失败，按空集合处理：{}", ex.getMessage());
            return new ArrayList<String>();
        }
    }

    private List<Map<String, Object>> readMapList(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<Map<String, Object>>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() { });
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key 列表对象反序列化失败，按空集合处理：{}", ex.getMessage());
            return new ArrayList<Map<String, Object>>();
        }
    }
}

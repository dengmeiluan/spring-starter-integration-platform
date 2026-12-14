package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 宿主主 {@code DataSource} 上的统一安全审计持久化实现（表 {@code infra_security_audit}）。
 *
 * <p>与 {@code JdbcMcpCallAuditStore} 遵循同一套零停机启动安全范式：
 * <ul>
 *   <li>三方言（H2 / MySQL / PostgreSQL）通用列类型（仅用 {@code VARCHAR} / {@code BIGINT}）；</li>
 *   <li>启动期幂等 {@code CREATE TABLE IF NOT EXISTS}，四条索引逐条 try-catch 创建（缺索引只影响排序性能，
 *       不阻断启动）；</li>
 *   <li>建表失败由自动配置捕获并降级到 {@link InMemoryInfraSecurityAuditStore} + WARN，绝不拖死宿主启动。</li>
 * </ul>
 */
public class JdbcInfraSecurityAuditStore implements InfraSecurityAuditStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcInfraSecurityAuditStore.class);

    public static final String TABLE = "infra_security_audit";

    public static final String CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "occurred_at BIGINT NOT NULL,"
            + "channel VARCHAR(16) NOT NULL,"
            + "actor_type VARCHAR(16) NOT NULL,"
            + "actor_id VARCHAR(64),"
            + "actor_name VARCHAR(128),"
            + "actor_owner VARCHAR(128),"
            + "key_id VARCHAR(64),"
            + "domain VARCHAR(32) NOT NULL,"
            + "module VARCHAR(64),"
            + "action VARCHAR(96) NOT NULL,"
            + "resource VARCHAR(256),"
            + "environment VARCHAR(16),"
            + "method VARCHAR(16),"
            + "path VARCHAR(256),"
            + "outcome VARCHAR(16) NOT NULL,"
            + "risk_level VARCHAR(16) NOT NULL,"
            + "guard_triggered VARCHAR(64),"
            + "client_ip VARCHAR(64),"
            + "remote_ip VARCHAR(64),"
            + "request_id VARCHAR(128),"
            + "duration_ms BIGINT NOT NULL,"
            + "credential_scope VARCHAR(32),"
            + "args_digest VARCHAR(512),"
            + "error_code VARCHAR(64),"
            + "error_summary VARCHAR(128),"
            + "integrity_hash VARCHAR(64)"
            + ")";

    private static final String INSERT_SQL = "INSERT INTO " + TABLE
            + " (id, occurred_at, channel, actor_type, actor_id, actor_name, actor_owner, key_id, domain, module,"
            + " action, resource, environment, method, path, outcome, risk_level, guard_triggered,"
            + " client_ip, remote_ip, request_id, duration_ms, credential_scope, args_digest,"
            + " error_code, error_summary, integrity_hash)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SELECT_COLUMNS = "SELECT id, occurred_at, channel, actor_type, actor_id,"
            + " actor_name, actor_owner, key_id, domain, module, action, resource, environment, method, path,"
            + " outcome, risk_level, guard_triggered, client_ip, remote_ip, request_id, duration_ms,"
            + " credential_scope, args_digest, error_code, error_summary, integrity_hash"
            + " FROM " + TABLE;

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public JdbcInfraSecurityAuditStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            ensureSchema();
        }
    }

    public boolean isPostgreSql() {
        return postgres;
    }

    void ensureSchema() {
        jdbc.execute(CREATE_TABLE_SQL);
        addColumnQuietly("actor_owner", "VARCHAR(128)");
        createIndexQuietly("idx_infra_sec_audit_at", "(occurred_at)");
        createIndexQuietly("idx_infra_sec_audit_channel_at", "(channel, occurred_at)");
        createIndexQuietly("idx_infra_sec_audit_outcome_at", "(outcome, occurred_at)");
        createIndexQuietly("idx_infra_sec_audit_domain_at", "(domain, occurred_at)");
        createIndexQuietly("idx_infra_sec_audit_actor_at", "(actor_name, occurred_at)");
        createIndexQuietly("idx_infra_sec_audit_actor_type_at", "(actor_type, occurred_at)");
    }

    private void addColumnQuietly(String columnName, String columnType) {
        try {
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN " + columnName + " " + columnType);
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] {} 列 {} 增量添加跳过（列已存在或无 DDL 权限）：{}",
                    TABLE, columnName, ex.getMessage());
        }
    }

    private void createIndexQuietly(String name, String columns) {
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS " + name + " ON " + TABLE + " " + columns);
        } catch (RuntimeException ex) {
            log.debug("[Infrastructure] {} 索引 {} 创建跳过（方言不支持 IF NOT EXISTS 或已存在）：{}",
                    TABLE, name, ex.getMessage());
        }
    }

    @Override
    public void append(InfraSecurityAuditRecord record) {
        if (record == null) {
            return;
        }
        String id = record.getId();
        if (id == null || id.trim().isEmpty()) {
            id = UUID.randomUUID().toString();
            record.setId(id);
        }
        jdbc.update(INSERT_SQL,
                clip(id, 64),
                Long.valueOf(record.getOccurredAt()),
                clip(nonEmpty(record.getChannel(), InfraSecurityAuditRecord.CHANNEL_SYSTEM), 16),
                clip(nonEmpty(record.getActorType(), InfraSecurityAuditRecord.ACTOR_MACHINE), 16),
                clip(record.getActorId(), 64),
                clip(record.getActorName(), 128),
                clip(emptyToNull(record.getActorOwner()), 128),
                clip(record.getKeyId(), 64),
                clip(nonEmpty(record.getDomain(), InfraSecurityAuditRecord.DOMAIN_SECURITY), 32),
                clip(record.getModule(), 64),
                clip(nonEmpty(record.getAction(), "UNKNOWN"), 96),
                clip(record.getResource(), 256),
                clip(record.getEnvironment(), 16),
                clip(record.getMethod(), 16),
                clip(record.getPath(), 256),
                clip(nonEmpty(record.getOutcome(), InfraSecurityAuditRecord.OUTCOME_SUCCESS), 16),
                clip(nonEmpty(record.getRiskLevel(), InfraSecurityAuditRecord.RISK_LOW), 16),
                clip(record.getGuardTriggered(), 64),
                clip(record.getClientIp(), 64),
                clip(record.getRemoteIp(), 64),
                clip(record.getRequestId(), 128),
                Long.valueOf(Math.max(0L, record.getDurationMs())),
                clip(record.getCredentialScope(), 32),
                clip(record.getArgsDigest(), 512),
                clip(record.getErrorCode(), 64),
                clip(record.getErrorSummary(), 128),
                clip(record.getIntegrityHash(), 64));
    }

    @Override
    public void appendBatch(final List<InfraSecurityAuditRecord> batch, final boolean asyncCommit) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        final List<InfraSecurityAuditRecord> nonNull = new ArrayList<InfraSecurityAuditRecord>(batch.size());
        for (InfraSecurityAuditRecord rec : batch) {
            if (rec != null) {
                if (rec.getId() == null || rec.getId().trim().isEmpty()) {
                    rec.setId(UUID.randomUUID().toString());
                }
                nonNull.add(rec);
            }
        }
        if (nonNull.isEmpty()) {
            return;
        }
        if (postgres) {
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                boolean prevAutoCommit = connection.getAutoCommit();
                try {
                    connection.setAutoCommit(false);
                    if (asyncCommit) {
                        try (PreparedStatement setSync = connection.prepareStatement("SET LOCAL synchronous_commit = off")) {
                            setSync.execute();
                        }
                    }
                    try (PreparedStatement ps = connection.prepareStatement(INSERT_SQL)) {
                        for (InfraSecurityAuditRecord rec : nonNull) {
                            bindInsert(ps, rec);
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

    private static void bindInsert(PreparedStatement ps, InfraSecurityAuditRecord record) throws SQLException {
        ps.setString(1, clip(record.getId(), 64));
        ps.setLong(2, record.getOccurredAt());
        ps.setString(3, clip(nonEmpty(record.getChannel(), InfraSecurityAuditRecord.CHANNEL_SYSTEM), 16));
        ps.setString(4, clip(nonEmpty(record.getActorType(), InfraSecurityAuditRecord.ACTOR_MACHINE), 16));
        ps.setString(5, clip(record.getActorId(), 64));
        ps.setString(6, clip(record.getActorName(), 128));
        ps.setString(7, clip(emptyToNull(record.getActorOwner()), 128));
        ps.setString(8, clip(record.getKeyId(), 64));
        ps.setString(9, clip(nonEmpty(record.getDomain(), InfraSecurityAuditRecord.DOMAIN_SECURITY), 32));
        ps.setString(10, clip(record.getModule(), 64));
        ps.setString(11, clip(nonEmpty(record.getAction(), "UNKNOWN"), 96));
        ps.setString(12, clip(record.getResource(), 256));
        ps.setString(13, clip(record.getEnvironment(), 16));
        ps.setString(14, clip(record.getMethod(), 16));
        ps.setString(15, clip(record.getPath(), 256));
        ps.setString(16, clip(nonEmpty(record.getOutcome(), InfraSecurityAuditRecord.OUTCOME_SUCCESS), 16));
        ps.setString(17, clip(nonEmpty(record.getRiskLevel(), InfraSecurityAuditRecord.RISK_LOW), 16));
        ps.setString(18, clip(record.getGuardTriggered(), 64));
        ps.setString(19, clip(record.getClientIp(), 64));
        ps.setString(20, clip(record.getRemoteIp(), 64));
        ps.setString(21, clip(record.getRequestId(), 128));
        ps.setLong(22, Math.max(0L, record.getDurationMs()));
        ps.setString(23, clip(record.getCredentialScope(), 32));
        ps.setString(24, clip(record.getArgsDigest(), 512));
        ps.setString(25, clip(record.getErrorCode(), 64));
        ps.setString(26, clip(record.getErrorSummary(), 128));
        ps.setString(27, clip(record.getIntegrityHash(), 64));
    }

    @Override
    public List<InfraSecurityAuditRecord> query(InfraSecurityAuditFilter filter) {
        InfraSecurityAuditFilter effective = filter == null ? new InfraSecurityAuditFilter() : filter;
        WhereClause where = buildWhere(effective);
        int limit = effective.normalizedPageSize();
        int offset = effective.offset();
        String sql = SELECT_COLUMNS + where.sql + " ORDER BY occurred_at DESC LIMIT " + limit + " OFFSET " + offset;
        return jdbc.query(sql, where.params.toArray(), (rs, rowNum) -> toRecord(rs));
    }

    @Override
    public long count(InfraSecurityAuditFilter filter) {
        InfraSecurityAuditFilter effective = filter == null ? new InfraSecurityAuditFilter() : filter;
        WhereClause where = buildWhere(effective);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE + where.sql,
                where.params.toArray(), Long.class);
        return total == null ? 0L : total.longValue();
    }

    @Override
    public InfraSecurityAuditSummary summary(Long from, Long to) {
        StringBuilder where = new StringBuilder();
        List<Object> params = new ArrayList<Object>(2);
        if (from != null) {
            where.append(where.length() == 0 ? " WHERE " : " AND ").append("occurred_at >= ?");
            params.add(from);
        }
        if (to != null) {
            where.append(where.length() == 0 ? " WHERE " : " AND ").append("occurred_at <= ?");
            params.add(to);
        }
        String whereSql = where.toString();
        Object[] args = params.toArray();

        String aggSql = "SELECT COUNT(*) AS total,"
                + " SUM(CASE WHEN channel = 'UI' THEN 1 ELSE 0 END) AS ui_cnt,"
                + " SUM(CASE WHEN channel = 'MCP' THEN 1 ELSE 0 END) AS mcp_cnt,"
                + " SUM(CASE WHEN channel = 'WS' THEN 1 ELSE 0 END) AS ws_cnt,"
                + " SUM(CASE WHEN channel NOT IN ('UI','MCP','WS') THEN 1 ELSE 0 END) AS sys_cnt,"
                + " SUM(CASE WHEN actor_type = 'HUMAN' THEN 1 ELSE 0 END) AS human_cnt,"
                + " SUM(CASE WHEN actor_type = 'AI_AGENT' THEN 1 ELSE 0 END) AS ai_cnt,"
                + " SUM(CASE WHEN actor_type NOT IN ('HUMAN','AI_AGENT') THEN 1 ELSE 0 END) AS machine_cnt,"
                + " SUM(CASE WHEN outcome = 'DENIED' THEN 1 ELSE 0 END) AS denied_cnt,"
                + " SUM(CASE WHEN outcome = 'FAILED' THEN 1 ELSE 0 END) AS failed_cnt,"
                + " SUM(CASE WHEN risk_level IN ('HIGH','CRITICAL') THEN 1 ELSE 0 END) AS high_risk_cnt,"
                + " SUM(CASE WHEN guard_triggered IN ("
                + "'PROD_WRITE_BAN','EXPORT_GUARD','IP_NOT_ALLOWED',"
                + "'WRITABLE_SECRET_UI_FORBIDDEN','PROD_PLATFORM_LINK_SECRET_FORBIDDEN',"
                + "'MASKED_CONFIG_WRITE_FORBIDDEN','MCP_IP_DENIED',"
                + "'INTERNAL_SYNC_IP_DENIED','DBX_EXPORT_IP_DENIED'"
                + ") THEN 1 ELSE 0 END) AS prod_guard_cnt"
                + " FROM " + TABLE + whereSql;

        InfraSecurityAuditSummary summary = jdbc.queryForObject(aggSql, args, (rs, rowNum) -> {
            InfraSecurityAuditSummary s = new InfraSecurityAuditSummary();
            s.setTotal(rs.getLong("total"));
            s.setUiCount(rs.getLong("ui_cnt"));
            s.setMcpCount(rs.getLong("mcp_cnt"));
            s.setWsCount(rs.getLong("ws_cnt"));
            s.setSystemCount(rs.getLong("sys_cnt"));
            s.setHumanCount(rs.getLong("human_cnt"));
            s.setAiCount(rs.getLong("ai_cnt"));
            s.setMachineCount(rs.getLong("machine_cnt"));
            s.setDeniedCount(rs.getLong("denied_cnt"));
            s.setFailedCount(rs.getLong("failed_cnt"));
            s.setHighRiskCount(rs.getLong("high_risk_cnt"));
            s.setProdGuardCount(rs.getLong("prod_guard_cnt"));
            return s;
        });
        if (summary == null) {
            summary = new InfraSecurityAuditSummary();
        }

        // 去重活跃人数：HUMAN 操作人 ∪ MCP 密钥归属人（排除 anonymous / system / internal-sync）
        String timeCond = whereSql.isEmpty() ? "" : (whereSql.substring(" WHERE ".length()) + " AND ");
        String unionBody = "SELECT actor_name AS human_name FROM " + TABLE + " WHERE " + timeCond
                + "actor_type = 'HUMAN' AND actor_name IS NOT NULL AND actor_name <> '' "
                + "AND LOWER(actor_name) NOT IN ('anonymous','system','internal-sync')"
                + " UNION "
                + "SELECT actor_owner AS human_name FROM " + TABLE + " WHERE " + timeCond
                + "actor_owner IS NOT NULL AND actor_owner <> '' "
                + "AND LOWER(actor_owner) NOT IN ('anonymous','system','internal-sync')";
        List<Object> unionParams = new ArrayList<Object>(params.size() * 2);
        unionParams.addAll(params);
        unionParams.addAll(params);
        Object[] unionArgs = unionParams.toArray();
        List<String> distinctNames = jdbc.query("SELECT human_name FROM (" + unionBody + ") t LIMIT 2001",
                unionArgs, (rs, rowNum) -> rs.getString("human_name"));
        if (distinctNames.size() <= 2000) {
            Set<String> nameSet = new LinkedHashSet<String>();
            for (String n : distinctNames) {
                if (InfraSecurityAuditSummary.isCountableHumanName(n)) {
                    nameSet.add(n.trim());
                }
            }
            summary.setDistinctHumanNames(nameSet);
        } else {
            Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM (" + unionBody + ") t", unionArgs, Long.class);
            summary.setDistinctHumanCount(cnt == null ? 0L : cnt.longValue());
        }

        Map<String, Long> byDomain = new LinkedHashMap<String, Long>();
        jdbc.query("SELECT domain, COUNT(*) AS cnt FROM " + TABLE + whereSql + " GROUP BY domain ORDER BY cnt DESC",
                args, rs -> {
                    String key = rs.getString("domain");
                    if (key != null) {
                        byDomain.put(key, Long.valueOf(rs.getLong("cnt")));
                    }
                });
        summary.setByDomain(byDomain);

        Map<String, Long> byChannel = new LinkedHashMap<String, Long>();
        jdbc.query("SELECT channel, COUNT(*) AS cnt FROM " + TABLE + whereSql
                        + " GROUP BY channel ORDER BY cnt DESC",
                args, rs -> {
                    String key = rs.getString("channel");
                    if (key != null) {
                        byChannel.put(key, Long.valueOf(rs.getLong("cnt")));
                    }
                });
        summary.setByChannel(byChannel);

        String topActorsSql = "SELECT actor_name, actor_type,"
                + " MAX(actor_owner) AS actor_owner, MAX(key_id) AS sample_key_id,"
                + " COUNT(*) AS total_cnt,"
                + " SUM(CASE WHEN outcome = 'DENIED' THEN 1 ELSE 0 END) AS denied_cnt,"
                + " SUM(CASE WHEN risk_level IN ('HIGH','CRITICAL') THEN 1 ELSE 0 END) AS high_risk_cnt,"
                + " MAX(occurred_at) AS last_at"
                + " FROM " + TABLE + whereSql
                + " GROUP BY actor_name, actor_type"
                + " ORDER BY total_cnt DESC, last_at DESC LIMIT 15";
        List<InfraSecurityAuditSummary.ActorStat> topActors = jdbc.query(topActorsSql, args, (rs, rowNum) -> {
            InfraSecurityAuditSummary.ActorStat stat = new InfraSecurityAuditSummary.ActorStat(
                    nonEmpty(rs.getString("actor_name"), "unknown"),
                    nonEmpty(rs.getString("actor_type"), InfraSecurityAuditRecord.ACTOR_MACHINE),
                    emptyToNull(rs.getString("actor_owner")),
                    rs.getLong("total_cnt"),
                    rs.getLong("denied_cnt"),
                    rs.getLong("high_risk_cnt"),
                    rs.getLong("last_at"));
            stat.setSampleKeyId(emptyToNull(rs.getString("sample_key_id")));
            return stat;
        });
        summary.setTopActors(topActors);
        return summary;
    }

    @Override
    public int prune(int retentionDays) {
        long floor = System.currentTimeMillis() - Math.max(1, retentionDays) * 86_400_000L;
        return jdbc.update("DELETE FROM " + TABLE + " WHERE occurred_at < ?", Long.valueOf(floor));
    }

    private WhereClause buildWhere(InfraSecurityAuditFilter filter) {
        StringBuilder sb = new StringBuilder();
        List<Object> params = new ArrayList<Object>();
        if (filter.getFrom() != null) {
            appendAnd(sb).append("occurred_at >= ?");
            params.add(filter.getFrom());
        }
        if (filter.getTo() != null) {
            appendAnd(sb).append("occurred_at <= ?");
            params.add(filter.getTo());
        }
        String channel = filter.normalizedChannel();
        if (channel != null) {
            appendAnd(sb).append("channel = ?");
            params.add(channel);
        }
        String actorType = filter.normalizedActorType();
        if (actorType != null) {
            appendAnd(sb).append("actor_type = ?");
            params.add(actorType);
        }
        String domain = filter.normalizedDomain();
        if (domain != null) {
            appendAnd(sb).append("domain = ?");
            params.add(domain);
        }
        String outcome = filter.normalizedOutcome();
        if (outcome != null) {
            appendAnd(sb).append("outcome = ?");
            params.add(outcome);
        }
        List<String> riskLevels = filter.normalizedRiskLevels();
        if (!riskLevels.isEmpty()) {
            if (riskLevels.size() == 1) {
                appendAnd(sb).append("risk_level = ?");
                params.add(riskLevels.get(0));
            } else {
                appendAnd(sb).append("risk_level IN (");
                for (int i = 0; i < riskLevels.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append('?');
                    params.add(riskLevels.get(i));
                }
                sb.append(')');
            }
        }
        String environment = filter.normalizedEnvironment();
        if (environment != null) {
            appendAnd(sb).append("environment = ?");
            params.add(environment);
        }
        if (filter.isGuardOnly()) {
            appendAnd(sb).append("guard_triggered IS NOT NULL AND guard_triggered <> ''");
        }
        List<String> guardTriggers = filter.normalizedGuardTriggers();
        if (!guardTriggers.isEmpty()) {
            if (guardTriggers.size() == 1) {
                appendAnd(sb).append("guard_triggered = ?");
                params.add(guardTriggers.get(0));
            } else {
                appendAnd(sb).append("guard_triggered IN (");
                for (int i = 0; i < guardTriggers.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append('?');
                    params.add(guardTriggers.get(i));
                }
                sb.append(')');
            }
        }
        if (filter.isXffSpoofOnly()) {
            appendAnd(sb).append("args_digest LIKE ?");
            params.add("%xffSpoof=true%");
        }
        String exactActor = filter.normalizedExactActorName();
        if (exactActor != null) {
            appendAnd(sb).append("(actor_name = ? OR actor_owner = ?)");
            params.add(exactActor);
            params.add(exactActor);
        }
        // 使用 ANSI 兼容转义符 '!' 而非 '\\'：MySQL 默认开启反斜杠转义（无 NO_BACKSLASH_ESCAPES），
        // ESCAPE '\' 会转义闭合单引号并吞掉后续 ? 占位符导致 Parameter index out of range。
        String actor = filter.normalizedActor();
        if (actor != null) {
            String like = "%" + escapeLike(actor.toLowerCase(Locale.ROOT)) + "%";
            appendAnd(sb).append("(LOWER(actor_name) LIKE ? ESCAPE '!' OR LOWER(actor_id) LIKE ? ESCAPE '!' OR LOWER(actor_owner) LIKE ? ESCAPE '!' OR LOWER(key_id) LIKE ? ESCAPE '!')");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        String keyword = filter.normalizedKeyword();
        if (keyword != null) {
            String like = "%" + escapeLike(keyword.toLowerCase(Locale.ROOT)) + "%";
            if (postgres) {
                // V28's pg_search index covers every searchable text field. Query its
                // indexed fields directly so PostgreSQL can use BM25 access paths rather
                // than evaluating eleven LOWER/LIKE expressions over the full table.
                String[] bm25Fields = {"action", "resource", "path", "actor_name", "actor_owner",
                        "request_id", "client_ip", "guard_triggered", "error_code", "error_summary", "args_digest"};
                appendAnd(sb).append('(');
                for (int i = 0; i < bm25Fields.length; i++) {
                    if (i > 0) {
                        sb.append(" OR ");
                    }
                    sb.append(bm25Fields[i]).append(" @@@ pdb.phrase_prefix(ARRAY[?::text])");
                    params.add(keyword.toLowerCase(Locale.ROOT));
                }
                sb.append(')');
            } else {
                appendAnd(sb).append("(LOWER(action) LIKE ? ESCAPE '!'"
                        + " OR LOWER(resource) LIKE ? ESCAPE '!'"
                        + " OR LOWER(path) LIKE ? ESCAPE '!'"
                        + " OR LOWER(actor_name) LIKE ? ESCAPE '!'"
                        + " OR LOWER(actor_owner) LIKE ? ESCAPE '!'"
                        + " OR LOWER(request_id) LIKE ? ESCAPE '!'"
                        + " OR LOWER(client_ip) LIKE ? ESCAPE '!'"
                        + " OR LOWER(guard_triggered) LIKE ? ESCAPE '!'"
                        + " OR LOWER(error_code) LIKE ? ESCAPE '!'"
                        + " OR LOWER(error_summary) LIKE ? ESCAPE '!'"
                        + " OR LOWER(args_digest) LIKE ? ESCAPE '!')");
                for (int i = 0; i < 11; i++) {
                    params.add(like);
                }
            }
        }
        return new WhereClause(sb.toString(), params);
    }

    private static StringBuilder appendAnd(StringBuilder sb) {
        return sb.append(sb.length() == 0 ? " WHERE " : " AND ");
    }

    private static String escapeLike(String raw) {
        return raw.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static InfraSecurityAuditRecord toRecord(ResultSet rs) throws SQLException {
        InfraSecurityAuditRecord r = new InfraSecurityAuditRecord();
        r.setId(rs.getString("id"));
        r.setOccurredAt(rs.getLong("occurred_at"));
        r.setChannel(rs.getString("channel"));
        r.setActorType(rs.getString("actor_type"));
        r.setActorId(rs.getString("actor_id"));
        r.setActorName(rs.getString("actor_name"));
        r.setActorOwner(emptyToNull(rs.getString("actor_owner")));
        r.setKeyId(rs.getString("key_id"));
        r.setDomain(rs.getString("domain"));
        r.setModule(rs.getString("module"));
        r.setAction(rs.getString("action"));
        r.setResource(rs.getString("resource"));
        r.setEnvironment(rs.getString("environment"));
        r.setMethod(rs.getString("method"));
        r.setPath(rs.getString("path"));
        r.setOutcome(rs.getString("outcome"));
        r.setRiskLevel(rs.getString("risk_level"));
        r.setGuardTriggered(rs.getString("guard_triggered"));
        r.setClientIp(rs.getString("client_ip"));
        r.setRemoteIp(rs.getString("remote_ip"));
        r.setRequestId(rs.getString("request_id"));
        r.setDurationMs(rs.getLong("duration_ms"));
        r.setCredentialScope(rs.getString("credential_scope"));
        r.setArgsDigest(rs.getString("args_digest"));
        r.setErrorCode(rs.getString("error_code"));
        r.setErrorSummary(rs.getString("error_summary"));
        r.setIntegrityHash(rs.getString("integrity_hash"));
        return r;
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private static String clip(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private static final class WhereClause {
        final String sql;
        final List<Object> params;

        WhereClause(String sql, List<Object> params) {
            this.sql = sql;
            this.params = params;
        }
    }
}

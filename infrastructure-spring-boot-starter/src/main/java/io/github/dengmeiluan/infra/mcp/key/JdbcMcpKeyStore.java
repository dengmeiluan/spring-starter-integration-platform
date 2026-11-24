package io.github.dengmeiluan.infra.mcp.key;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 宿主主 {@code DataSource} 上的实现（表名 {@code infra_mcp_key}）。
 *
 * <p>出处：{@code .recon/mcp-alignment.md} §C.6 末条「{@code store=jdbc} 时改用宿主 DataSource
 * 的 {@code esquerystudio_mcp_key} 表」；本仓按 §8.3 的差异表**反向保留 jdbc 档、砍掉 ES 档**——
 * 本仓是连接/资源目录控制台，ES 不是它的控制点。
 *
 * <h3>为什么自己建表，而不是写一个 Flyway 迁移</h3>
 * starter 的迁移链（{@code classpath:infra-schema-pg}）属于 **starter 自己的 PG 库**，
 * 而这张表要落在**宿主主库**上。宿主未启 Flyway、或 Flyway 的 locations 被宿主接管时，
 * 把「宿主库的建表」塞进 starter 的迁移目录里根本跑不到；写在宿主的 {@code db/migration}
 * 更不可能（分布式 starter 无法预知宿主目录）。所以启动期用
 * {@code CREATE TABLE IF NOT EXISTS} 兜住，**幂等且与迁移工具解耦**——先有表，再谈演进；
 * 真要加列，宿主用自有迁移体系改这张表即可（DDL 已按通用方言书写）。
 *
 * <h3>方言口径</h3>
 * 只用 {@code VARCHAR / BIGINT / INT / BOOLEAN / TEXT} 与 {@code CREATE TABLE IF NOT EXISTS}，
 * PG / MySQL / H2 三处都能跑。索引单独 try-catch：MySQL 8 不支持
 * {@code CREATE INDEX IF NOT EXISTS}，缺索引只是慢，不该让「签发 key」这件事启动即失败。
 *
 * <p>复杂字段（工具白名单、权限串、日账、审计尾巴、最近调用）以 JSON 文本落列：
 * 这些字段是「整块读写、不参与检索」的账本，拆成关系表只会增加迁移面而不增加能力。
 */
public class JdbcMcpKeyStore implements McpKeyStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcMcpKeyStore.class);

    static final String TABLE = "infra_mcp_key";

    private static final String CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "prefix VARCHAR(64),"
            + "name VARCHAR(128),"
            + "owner_name VARCHAR(128),"
            + "role_name VARCHAR(32),"
            + "credential_scope VARCHAR(32),"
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
            + "tool_counts TEXT,"
            + "daily_counts TEXT,"
            + "audit_log TEXT,"
            + "recent_calls TEXT,"
            + "last_tool VARCHAR(128),"
            + "window_start BIGINT NOT NULL,"
            + "window_count BIGINT NOT NULL,"
            + "day_key VARCHAR(16),"
            + "day_count BIGINT NOT NULL,"
            + "month_key VARCHAR(16),"
            + "month_count BIGINT NOT NULL"
            + ")";

    private static final String INSERT_SQL = "INSERT INTO " + TABLE
            + " (id, prefix, name, owner_name, role_name, credential_scope, key_hash, secret_encrypted,"
            + " allowed_tools, permissions, field_allowlist, namespaces, environments, scope_overrides,"
            + " requests_per_minute,"
            + " daily_quota, monthly_quota, enabled,"
            + " created_at, expires_at, last_used_at, revoked_at, request_count, error_count, tool_counts,"
            + " daily_counts, audit_log, recent_calls, last_tool, window_start, window_count,"
            + " day_key, day_count, month_key, month_count)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String UPDATE_SQL = "UPDATE " + TABLE
            + " SET prefix=?, name=?, owner_name=?, role_name=?, credential_scope=?, key_hash=?,"
            + " secret_encrypted=?, allowed_tools=?, permissions=?, field_allowlist=?, namespaces=?,"
            + " environments=?, scope_overrides=?, requests_per_minute=?,"
            + " daily_quota=?, monthly_quota=?, enabled=?, created_at=?, expires_at=?, last_used_at=?,"
            + " revoked_at=?, request_count=?, error_count=?, tool_counts=?, daily_counts=?,"
            + " audit_log=?, recent_calls=?, last_tool=?, window_start=?, window_count=?,"
            + " day_key=?, day_count=?, month_key=?, month_count=?"
            + " WHERE id=?";

    private static final String SELECT_COLUMNS = "SELECT id, prefix, name, owner_name, role_name,"
            + " credential_scope, key_hash, secret_encrypted, allowed_tools, permissions,"
            + " field_allowlist, namespaces, environments, scope_overrides,"
            + " requests_per_minute, daily_quota, monthly_quota, enabled, created_at, expires_at,"
            + " last_used_at, revoked_at, request_count, error_count, tool_counts, daily_counts,"
            + " audit_log, recent_calls, last_tool, window_start, window_count, day_key, day_count,"
            + " month_key, month_count"
            + " FROM " + TABLE;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcMcpKeyStore(DataSource dataSource, ObjectMapper objectMapper) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        ensureSchema();
    }

    /** 幂等建表（见类注释：不能依赖宿主侧 Flyway 迁移）。 */
    private void ensureSchema() {
        jdbc.execute(CREATE_TABLE_SQL);
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_key_hash ON " + TABLE + " (key_hash)");
        } catch (RuntimeException ex) {
            // MySQL 8 无 IF NOT EXISTS 语法：索引缺失只影响认证时的全表扫描，不影响正确性
            log.debug("[Infrastructure] infra_mcp_key 索引创建跳过（方言不支持 IF NOT EXISTS）：{}",
                    ex.getMessage());
        }
        try {
            // 2026-11-20 加列：CREATE TABLE IF NOT EXISTS 不会给**已存在**的旧表补列，
            // 没这列的旧表在读写该列时会整体失败。新表（DDL 已含该列）这里报「列已存在」。
            // 终审 P2-1：索引缺失只损性能可全吞，但补列失败=该表读写整体失败——
            // 「列已存在」属预期幂等走 debug，其余（账号无 ALTER 权限/方言拒绝）升 warn
            // 留线索，别让口径字段静默丢失后才在运行期响亮炸。
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN credential_scope VARCHAR(32)");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            boolean alreadyExists = message.contains("already exists")
                    || message.contains("已存在") || message.contains("duplicate column");
            if (alreadyExists) {
                log.debug("[Infrastructure] infra_mcp_key 补列 credential_scope 跳过（列已存在）：{}", message);
            } else {
                log.warn("[Infrastructure] infra_mcp_key 补列 credential_scope 失败（credential_scope 口径字段"
                        + "可能不可用，读写该表将整体失败，请检查 DB 账号 ALTER 权限/方言）：{}", message);
            }
        }
        // 2026-11-21 加列（字段白名单/命名空间作用域，JSON 数组文本，null 保持 null）：
        // 判例同 credential_scope，但幂等判断按 mcp/audit/JdbcMcpCallAuditStore 的小写化
        // 写法（MySQL 报「Duplicate column name」大写 D，旧 contains 匹配不上会每次启动
        // 打 WARN 噪声——不抄上面 credential_scope 的旧写法，那是已知债）。
        ensureColumn("field_allowlist");
        ensureColumn("namespaces");
        // 2026-11-24：环境作用域（「一键环境标识」）——判例同上。
        ensureColumn("environments");
        // 2026-11-21 波8：按连接粒度口径覆盖（JSON 数组文本，条目含 match/fieldAllowlist/
        // expiresAt）。判例同上——CREATE TABLE IF NOT EXISTS 不给已存在的旧表补列。
        ensureColumn("scope_overrides");
    }

    /** 单列幂等补列：已存在（小写化判 duplicate column / already exists / 已存在）走 debug，其余 warn。 */
    private void ensureColumn(String column) {
        try {
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN " + column + " TEXT");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            boolean alreadyExists = lower.contains("duplicate column")
                    || lower.contains("already exists") || message.contains("已存在");
            if (alreadyExists) {
                log.debug("[Infrastructure] infra_mcp_key 补列 {} 跳过（列已存在）：{}", column, message);
            } else {
                log.warn("[Infrastructure] infra_mcp_key 补列 {} 失败（作用域字段可能不可用，"
                        + "读写该表将整体失败，请检查 DB 账号 ALTER 权限/方言）：{}", column, message);
            }
        }
    }

    @Override
    public List<McpKeyRecord> list() {
        return jdbc.query(SELECT_COLUMNS + " ORDER BY created_at DESC",
                (rs, rowNum) -> toRecord(rs));
    }

    @Override
    public McpKeyRecord findById(String id) {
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
        jdbc.update(INSERT_SQL, insertArgs(record));
        return record;
    }

    @Override
    public McpKeyRecord update(McpKeyRecord record) {
        Object[] args = updateArgs(record);
        int rows = jdbc.update(UPDATE_SQL, args);
        if (rows == 0) {
            // 宿主手工删过行 / 并发撤销：按「未命中」返回，由 service 决定报文（不静默复活）
            return null;
        }
        return record;
    }

    @Override
    public McpKeyRecord revoke(String id, long revokedAt) {
        int rows = jdbc.update("UPDATE " + TABLE + " SET enabled=?, revoked_at=? WHERE id=?",
                Boolean.FALSE, revokedAt, id);
        return rows == 0 ? null : findById(id);
    }

    @Override
    public void recordCall(McpKeyRecord record) {
        update(record);
    }

    // ───────────── 行 ↔ 记录 ─────────────

    private McpKeyRecord toRecord(java.sql.ResultSet rs) throws java.sql.SQLException {
        McpKeyRecord record = new McpKeyRecord();
        record.setId(rs.getString("id"));
        record.setPrefix(rs.getString("prefix"));
        record.setName(rs.getString("name"));
        record.setOwner(rs.getString("owner_name"));
        record.setRole(rs.getString("role_name"));
        // null = 存量 key：保持字段为 null，读取侧按 full 解释（零行为变化）
        record.setCredentialScope(rs.getString("credential_scope"));
        record.setKeyHash(rs.getString("key_hash"));
        record.setSecretEncrypted(rs.getString("secret_encrypted"));
        record.setAllowedTools(readList(rs.getString("allowed_tools")));
        record.setPermissions(readList(rs.getString("permissions")));
        // 2026-11-21：字段白名单/命名空间（JSON 数组文本）。列值为 null（存量行）或
        // 空串都读成 null——「不限制」在记录上的表示是 null，别把空清单当第二态。
        List<String> fieldAllowlist = readList(rs.getString("field_allowlist"));
        record.setFieldAllowlist(fieldAllowlist.isEmpty() ? null : fieldAllowlist);
        List<String> namespaces = readList(rs.getString("namespaces"));
        record.setNamespaces(namespaces.isEmpty() ? null : namespaces);
        List<String> environments = readList(rs.getString("environments"));
        record.setEnvironments(environments.isEmpty() ? null : environments);
        // 按连接粒度覆盖（2026-11-21 波8）：空清单归一 null（不启用），判例同上两列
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
        record.setToolCounts(readCounts(rs.getString("tool_counts")));
        record.setDailyCounts(readCounts(rs.getString("daily_counts")));
        record.setAuditLog(readMapList(rs.getString("audit_log")));
        record.setRecentCalls(readMapList(rs.getString("recent_calls")));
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

    /** INSERT 与 UPDATE 的列序一致部分（id 除外）。 */
    private Object[] commonArgs(McpKeyRecord record) {
        return new Object[] {
                record.getPrefix(),
                record.getName(),
                record.getOwner(),
                record.getRole(),
                record.getCredentialScope(),
                record.getKeyHash(),
                record.getSecretEncrypted(),
                writeJson(record.getAllowedTools()),
                writeJson(record.getPermissions()),
                // null 保持 null（沿「存量行 = 不限制」的落库形态；writeJson 的
                // null→空对象兜底会破坏该语义，这里单独判空）
                record.getFieldAllowlist() == null || record.getFieldAllowlist().isEmpty()
                        ? null : writeJson(record.getFieldAllowlist()),
                record.getNamespaces() == null || record.getNamespaces().isEmpty()
                        ? null : writeJson(record.getNamespaces()),
                record.getEnvironments() == null || record.getEnvironments().isEmpty()
                        ? null : writeJson(record.getEnvironments()),
                // 覆盖条目同款「null 保持 null」判例（空清单 = 不启用，不是第二态）
                record.getScopeOverrides() == null || record.getScopeOverrides().isEmpty()
                        ? null : writeJson(record.getScopeOverrides()),
                record.getRequestsPerMinute(),
                record.getDailyQuota(),
                record.getMonthlyQuota(),
                Boolean.valueOf(record.isEnabled()),
                record.getCreatedAt(),
                record.getExpiresAt(),
                record.getLastUsedAt(),
                record.getRevokedAt(),
                record.getRequestCount(),
                record.getErrorCount(),
                writeJson(record.getToolCounts()),
                writeJson(record.getDailyCounts()),
                writeJson(record.getAuditLog()),
                writeJson(record.getRecentCalls()),
                record.getLastTool(),
                record.getWindowStart(),
                record.getWindowCount(),
                record.getDayKey(),
                record.getDayCount(),
                record.getMonthKey(),
                record.getMonthCount()
        };
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? new LinkedHashMap<String, Object>() : value);
        } catch (Exception ex) {
            // 账本类字段序列化失败不该让一次签发/一次调用失败：落 null，读回时按空集合处理
            log.warn("[Infrastructure] MCP key 账本字段序列化失败，按空值落库：{}", ex.getMessage());
            return null;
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

    private Map<String, Long> readCounts(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new LinkedHashMap<String, Long>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Long>>() { });
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key 计数账本反序列化失败，按空账本处理：{}", ex.getMessage());
            return new LinkedHashMap<String, Long>();
        }
    }

    private List<Map<String, Object>> readMapList(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<Map<String, Object>>();
        }
        try {
            return objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() { });
        } catch (Exception ex) {
            log.warn("[Infrastructure] MCP key 审计尾巴反序列化失败，按空集合处理：{}", ex.getMessage());
            return new ArrayList<Map<String, Object>>();
        }
    }
}

package io.github.dengmeiluan.infra.mcp.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

/**
 * 宿主主 {@code DataSource} 上的实现（表 {@code infra_mcp_call}）。
 *
 * <p>与 {@code JdbcMcpKeyStore} 同一套判定与同一套理由（见那个类的类注释），此处不重复：
 * ① 表在**宿主主库**上，starter 自己的 Flyway locations 跑不到它，只能启动期
 * {@code CREATE TABLE IF NOT EXISTS} 兜底；② 只用 {@code VARCHAR / BIGINT / BOOLEAN}
 * 这类三方言通用类型；③ 索引单独 try-catch，缺索引只是慢。
 *
 * <h3>为什么审计表只做三件事就够</h3>
 * 审计的读路径只有两条：面板「最近 N 条」与「某把 key 最近 N 条」。
 * 两者都是「按时间倒序取前 N」，所以索引只需 {@code (at)} 与 {@code (key_id, at)}；
 * 不做时间窗聚合、不做 JSON 列——P2 的验收口径里没有一项需要它，
 * 而每多一列就多一分迁移面。真需要聚合的宿主应当把这张表接进自己的数仓。
 *
 * <h3>失败姿态</h3>
 * 建表失败**不阻断启动**：{@code InfrastructureMcpAutoConfiguration} 捕获后 WARN 并降级
 * {@link InMemoryMcpCallAuditStore}（审计丢的是历史，不该让应用起不来）。
 * 而单条 append 失败由 {@link McpCallAuditRecorder} 吞掉——见 §C.5 末条。
 */
public class JdbcMcpCallAuditStore implements McpCallAuditStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcMcpCallAuditStore.class);

    static final String TABLE = "infra_mcp_call";

    /**
     * 建表 DDL（宿主可据此自行加迁移，见 {@code McpJdbcKeyStore#CREATE_TABLE_SQL} 同一约定）。
     *
     * <p>{@code request_id} 给 128 长度：客户端可控输入，§C.5 要求「传了就用」，
     * 但服务侧在 {@code McpCallContext} 里已夹到 128，这里只是列宽对齐。
     */
    static final String CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "method VARCHAR(96),"
            + "tool VARCHAR(96),"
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
            // 2026-11-20 G4：口径快照列，列宽与 JdbcMcpKeyStore.credential_scope 同款 VARCHAR(32)
            + "credential_scope VARCHAR(32),"
            + "args_digest VARCHAR(512)"
            + ")";

    private static final String INSERT_SQL = "INSERT INTO " + TABLE
            + " (id, method, tool, at_ms, ok, ms, billable, request_id, ip, remote_ip, ua, http,"
            + " origin, transport, key_id, key_name, credential_scope, args_digest)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SELECT_COLUMNS = "SELECT method, tool, at_ms, ok, ms, billable,"
            + " request_id, ip, remote_ip, ua, http, origin, transport, key_id, key_name,"
            + " credential_scope, args_digest"
            + " FROM " + TABLE;

    private final JdbcTemplate jdbc;

    public JdbcMcpCallAuditStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        ensureSchema();
    }

    /** 幂等建表（见类注释：不能依赖宿主侧 Flyway 迁移）。 */
    void ensureSchema() {
        jdbc.execute(CREATE_TABLE_SQL);
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_at ON " + TABLE + " (at_ms)");
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_mcp_call_key ON " + TABLE
                    + " (key_id, at_ms)");
        } catch (RuntimeException ex) {
            // MySQL 8 无 IF NOT EXISTS 语法：缺索引只影响面板拉取的排序性能，不影响正确性
            log.debug("[Infrastructure] infra_mcp_call 索引创建跳过（方言不支持 IF NOT EXISTS）：{}",
                    ex.getMessage());
        }
        try {
            // 2026-11-20 加列（argsDigest 参数留档）：CREATE TABLE IF NOT EXISTS 不会给
            // **已存在**的旧表补列，没这列的旧表会让 INSERT 整体失败——而失败被
            // Recorder 吞掉只 WARN，等于升级后审计静默全丢（最难发现的那种）。
            // 新表（DDL 已含该列）这里报「列已存在」属预期幂等走 debug；
            // 其余（账号无 ALTER 权限/方言拒绝）升 warn 留线索，判例同 JdbcMcpKeyStore。
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN args_digest VARCHAR(512)");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            // 2026-11-21 兵蚁审查：MySQL 报「Duplicate column name」首字母大写，
            // 小写 contains 匹配不上会每次启动打 WARN 噪声——统一小写化再判。
            boolean alreadyExists = message.toLowerCase(java.util.Locale.ROOT).contains("already exists")
                    || message.contains("已存在")
                    || message.toLowerCase(java.util.Locale.ROOT).contains("duplicate column");
            if (alreadyExists) {
                log.debug("[Infrastructure] infra_mcp_call 补列 args_digest 跳过（列已存在）：{}", message);
            } else {
                log.warn("[Infrastructure] infra_mcp_call 补列 args_digest 失败（参数留档字段可能"
                        + "不可用，写入该表将整体失败，请检查 DB 账号 ALTER 权限/方言）：{}", message);
            }
        }
        try {
            // 2026-11-20 G4 补列（credential_scope 口径快照）：判例与上面 args_digest 完全
            // 相同——CREATE TABLE IF NOT EXISTS 不给已存在的旧表补列，没这列 INSERT 整体
            // 失败且被 Recorder 吞掉只 WARN，等于升级后审计静默全丢。
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN credential_scope VARCHAR(32)");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            // 2026-11-21 兵蚁审查：MySQL「Duplicate column name」大写 D，小写化再判（同上）。
            boolean alreadyExists = message.toLowerCase(java.util.Locale.ROOT).contains("already exists")
                    || message.contains("已存在")
                    || message.toLowerCase(java.util.Locale.ROOT).contains("duplicate column");
            if (alreadyExists) {
                log.debug("[Infrastructure] infra_mcp_call 补列 credential_scope 跳过（列已存在）：{}", message);
            } else {
                log.warn("[Infrastructure] infra_mcp_call 补列 credential_scope 失败（口径快照字段"
                        + "可能不可用，写入该表将整体失败，请检查 DB 账号 ALTER 权限/方言）：{}", message);
            }
        }
    }

    @Override
    public void append(McpCallAudit record) {
        if (record == null) {
            return;
        }
        // 主键自己发（不依赖任何序列/自增）：审计是「只追加」的，冲突概率为 0，
        // 而自增列在三方言上的写法差异（SERIAL / AUTO_INCREMENT / IDENTITY）正是迁移面。
        String id = java.util.UUID.randomUUID().toString();
        jdbc.update(INSERT_SQL, new Object[] {
                id,
                record.getMethod(),
                record.getTool(),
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
    public List<McpCallAudit> list(String keyId, int limit) {
        int effective = Math.max(1, limit);
        if (keyId == null) {
            return jdbc.query(SELECT_COLUMNS + " ORDER BY at_ms DESC LIMIT " + effective,
                    (rs, rowNum) -> toRecord(rs));
        }
        return jdbc.query(SELECT_COLUMNS + " WHERE key_id = ? ORDER BY at_ms DESC LIMIT " + effective,
                (rs, rowNum) -> toRecord(rs), keyId);
    }

    /** 真分页：LIMIT ? OFFSET ?（默认实现是「多读再跳过」，offset 大时会白读很多行）。 */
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
    public int prune(int retentionDays) {
        long floor = System.currentTimeMillis() - Math.max(1, retentionDays) * 86_400_000L;
        return jdbc.update("DELETE FROM " + TABLE + " WHERE at_ms < ?", Long.valueOf(floor));
    }

    /** 全量条数（测试与面板 KPI 用）。 */
    public int count() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + TABLE, Integer.class);
        return count == null ? 0 : count.intValue();
    }

    private McpCallAudit toRecord(java.sql.ResultSet rs) throws java.sql.SQLException {
        McpCallAudit record = new McpCallAudit();
        record.setMethod(rs.getString("method"));
        record.setTool(rs.getString("tool"));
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

    /** 供面板/运维脚本参考的空结果（不参与契约）。 */
    static List<McpCallAudit> empty() {
        return new ArrayList<McpCallAudit>();
    }
}

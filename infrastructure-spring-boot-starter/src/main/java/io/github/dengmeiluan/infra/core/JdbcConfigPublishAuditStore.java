package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.config.InfrastructureDataSourceResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 配置发布审计的 starter 内置 JDBC 表（2026-11-21 写侧闭环，表 {@code infra_config_publish_audit}）。
 *
 * <p>形态照 {@link JdbcMcpCallAuditStore}（mcp/audit）同一套判定与理由：① 表在**宿主主库**上，
 * starter 自己的 Flyway locations 跑不到它，只能启动期 {@code CREATE TABLE IF NOT EXISTS} 兜底；
 * ② 只用 {@code VARCHAR / BIGINT / BOOLEAN} 三方言通用类型；③ 索引/补列单独 try-catch，
 * 缺了只是慢/字段缺省，不阻断。
 *
 * <h3>与既有 SPI 审计（InfrastructureAuditLogger）的关系：双写并存</h3>
 * 既有 INTERNAL SPI 账继续写（兼容宿主审计链）；本表是**starter 自带的可查询账**——
 * 控制台「发布记录」面板直接读它，不依赖宿主是否实现了审计查询能力。
 *
 * <h3>凭据纪律（与 SPI 账同一铁令）</h3>
 * 只落坐标（ns/group/dataId）+ 内容 **MD5 摘要** + 操作人 + 结果码——
 * <b>绝不落原文</b>：发布的内容可能就是新口令本身，复制进表等于把配置内容外泄一份。
 * dataId 原文入库（过滤检索需要，Nacos dataId 上限 256 字符，列宽对齐）。
 */
public class JdbcConfigPublishAuditStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcConfigPublishAuditStore.class);

    static final String TABLE = "infra_config_publish_audit";

    /** 建表 DDL（宿主可据此自行加迁移，JdbcMcpCallAuditStore 同一约定）。 */
    static final String CREATE_TABLE_SQL = "CREATE TABLE IF NOT EXISTS " + TABLE + " ("
            + "id VARCHAR(64) NOT NULL PRIMARY KEY,"
            + "at_ms BIGINT NOT NULL,"
            + "namespace_id VARCHAR(128),"
            + "group_name VARCHAR(128),"
            + "data_id VARCHAR(256),"
            // 内容摘要只有 MD5（digest），绝不回原文/存原文
            + "content_md5 VARCHAR(64),"
            + "operator VARCHAR(128),"
            + "success BOOLEAN,"
            + "reason_code VARCHAR(64),"
            // 2026-11-21 波10 DELETE 链：PUBLISH/DELETE 二值（见 InfrastructureConfigPublishAuditService#OP_TYPE_*）
            + "op_type VARCHAR(16)"
            + ")";

    private static final String INSERT_SQL = "INSERT INTO " + TABLE
            + " (id, at_ms, namespace_id, group_name, data_id, content_md5, operator, success,"
            + " reason_code, op_type)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?)";

    private static final String SELECT_COLUMNS = "SELECT at_ms, namespace_id, group_name, data_id,"
            + " content_md5, operator, success, reason_code, op_type"
            + " FROM " + TABLE;

    /** 一条发布审计记录（查询返回形态；写入侧由 InfrastructureConfigPublishAuditService 组装）。 */
    public static final class PublishAuditRecord {
        private final long atEpochMs;
        private final String namespaceId;
        private final String group;
        private final String dataId;
        private final String contentMd5;
        private final String operator;
        private final boolean success;
        private final String reasonCode;
        private final String opType;

        /**
         * 旧形态（2026-11-21 波10 之前的九参）：语义恒 PUBLISH——兼容既有调用方
         * （含测试夹具），不为兼容面引入「未知操作」第三态。
         */
        public PublishAuditRecord(long atEpochMs, String namespaceId, String group, String dataId,
                                  String contentMd5, String operator, boolean success, String reasonCode) {
            this(atEpochMs, namespaceId, group, dataId, contentMd5, operator, success, reasonCode,
                    InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH);
        }

        public PublishAuditRecord(long atEpochMs, String namespaceId, String group, String dataId,
                                  String contentMd5, String operator, boolean success,
                                  String reasonCode, String opType) {
            this.atEpochMs = atEpochMs;
            this.namespaceId = namespaceId;
            this.group = group;
            this.dataId = dataId;
            this.contentMd5 = contentMd5;
            this.operator = operator;
            this.success = success;
            this.reasonCode = reasonCode;
            this.opType = opType;
        }

        public long getAtEpochMs() {
            return atEpochMs;
        }

        public String getNamespaceId() {
            return namespaceId;
        }

        public String getGroup() {
            return group;
        }

        public String getDataId() {
            return dataId;
        }

        public String getContentMd5() {
            return contentMd5;
        }

        public String getOperator() {
            return operator;
        }

        public boolean isSuccess() {
            return success;
        }

        public String getReasonCode() {
            return reasonCode;
        }

        /** 操作类型（PUBLISH/DELETE）；读侧对旧行 NULL 兜底为 PUBLISH。 */
        public String getOpType() {
            return opType;
        }
    }

    private static final RowMapper<PublishAuditRecord> ROW_MAPPER = new RowMapper<PublishAuditRecord>() {
        @Override
        public PublishAuditRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
            String opType = rs.getString("op_type");
            return new PublishAuditRecord(
                    rs.getLong("at_ms"),
                    rs.getString("namespace_id"),
                    rs.getString("group_name"),
                    rs.getString("data_id"),
                    rs.getString("content_md5"),
                    rs.getString("operator"),
                    rs.getBoolean("success"),
                    rs.getString("reason_code"),
                    // 旧行（补列前的历史流水）op_type 为 NULL——「那时只有发布」是事实，
                    // 读侧兜底 PUBLISH 而不是透传 null 让面板出现第三种语义
                    opType == null || opType.trim().isEmpty()
                            ? InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH : opType);
        }
    };

    private final JdbcTemplate jdbc;
    private final boolean postgres;

    public JdbcConfigPublishAuditStore(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.postgres = InfrastructureDataSourceResolver.isPostgreSql(dataSource);
        if (!this.postgres) {
            ensureSchema();
        }
    }

    /** 幂等建表（判例同 JdbcMcpCallAuditStore：不能依赖宿主侧 Flyway 迁移）。 */
    void ensureSchema() {
        jdbc.execute(CREATE_TABLE_SQL);
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_cfg_pub_audit_at ON " + TABLE + " (at_ms)");
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_infra_cfg_pub_audit_ns ON " + TABLE
                    + " (namespace_id, group_name, data_id, at_ms)");
        } catch (RuntimeException ex) {
            // MySQL 8 无 IF NOT EXISTS 语法：缺索引只影响面板拉取的排序/过滤性能
            log.debug("[Infrastructure] {} 索引创建跳过（方言不支持 IF NOT EXISTS）：{}",
                    TABLE, ex.getMessage());
        }
        try {
            // 2026-11-21 波10 DELETE 链加列（op_type）：CREATE TABLE IF NOT EXISTS 不会给
            // **已存在**的旧表补列，没这列的旧表会让 INSERT 整体失败——失败被
            // InfrastructureConfigPublishAuditService 吞掉只 debug，等于升级后审计静默全丢。
            // 判例逐字照 JdbcMcpCallAuditStore#ensureSchema 的 args_digest 补列
            //（含「已存在」判定的消息小写化，MySQL「Duplicate column name」首字母大写）。
            jdbc.execute("ALTER TABLE " + TABLE + " ADD COLUMN op_type VARCHAR(16)");
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? "" : ex.getMessage();
            boolean alreadyExists = message.toLowerCase(java.util.Locale.ROOT).contains("already exists")
                    || message.contains("已存在")
                    || message.toLowerCase(java.util.Locale.ROOT).contains("duplicate column");
            if (alreadyExists) {
                log.debug("[Infrastructure] {} 补列 op_type 跳过（列已存在）：{}", TABLE, message);
            } else {
                log.warn("[Infrastructure] {} 补列 op_type 失败（操作类型字段可能不可用，"
                        + "写入该表将整体失败，请检查 DB 账号 ALTER 权限/方言）：{}", TABLE, message);
            }
        }
    }

    /** 追加一条（主键自发 UUID：审计只追加，无冲突；不依赖三方言差异的自增列）。 */
    public void append(PublishAuditRecord record) {
        if (record == null) {
            return;
        }
        jdbc.update(INSERT_SQL, new Object[] {
                java.util.UUID.randomUUID().toString(),
                Long.valueOf(record.getAtEpochMs()),
                clip(record.getNamespaceId(), 128),
                clip(record.getGroup(), 128),
                clip(record.getDataId(), 256),
                clip(record.getContentMd5(), 64),
                clip(record.getOperator(), 128),
                Boolean.valueOf(record.isSuccess()),
                clip(record.getReasonCode(), 64),
                // 写入侧兜底：null 不落库（读侧对旧行已有同值兜底，这里防新行出现第三态）
                clip(record.getOpType() == null
                        ? InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH : record.getOpType(), 16)
        });
    }

    /**
     * 按坐标过滤的分页查询（时间倒序）：ns/group/dataId 三个过滤参都可空 = 只按时间倒序。
     */
    public List<PublishAuditRecord> list(
            String namespaceId, String group, String dataId, int limit, int offset) {
        int effective = Math.max(1, limit);
        int skip = Math.max(0, offset);
        StringBuilder sql = new StringBuilder(SELECT_COLUMNS);
        List<String> conditions = new ArrayList<String>();
        List<Object> params = new ArrayList<Object>();
        if (namespaceId != null && !namespaceId.trim().isEmpty()) {
            conditions.add("namespace_id = ?");
            params.add(namespaceId.trim());
        }
        if (group != null && !group.trim().isEmpty()) {
            conditions.add("group_name = ?");
            params.add(group.trim());
        }
        if (dataId != null && !dataId.trim().isEmpty()) {
            conditions.add("data_id = ?");
            params.add(dataId.trim());
        }
        if (!conditions.isEmpty()) {
            sql.append(" WHERE ").append(String.join(" AND ", conditions));
        }
        sql.append(" ORDER BY at_ms DESC LIMIT ").append(effective).append(" OFFSET ").append(skip);
        return jdbc.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    /** 列宽对齐裁剪：超长值截断而不是让整条 INSERT 失败（判例同 clip 的 SPI 侧同款）。 */
    private static String clip(String value, int length) {
        if (value == null) {
            return null;
        }
        return value.length() <= length ? value : value.substring(0, length);
    }
}

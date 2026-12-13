package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.catalog.InfrastructureSafeText;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.detail.PanelTextFormats;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCloudEnvironmentResolver;
import io.github.dengmeiluan.infra.catalog.InfrastructureCommentText;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceKeyFactory;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceIdentityValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.LogicalTableNameClassifier;
import io.github.dengmeiluan.infra.catalog.SafeResourceAttributeValidator;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationResult;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.catalog.ScannedInfrastructureResource;
import io.github.dengmeiluan.infra.model.PermissionProofFact;
import io.github.dengmeiluan.infra.model.ResolvedInfrastructureConnection;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.model.SourceLocator;
import io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance;
import io.github.dengmeiluan.infra.security.InfrastructurePermissionProofService;
import io.github.dengmeiluan.infra.security.ReadOnlyCredentialVerifier;
import io.github.dengmeiluan.infra.vo.InfrastructureTableColumnVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableIndexVO;
import io.github.dengmeiluan.infra.vo.InfrastructureTableMetadataVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO;
import io.github.dengmeiluan.infra.vo.NameText;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;

/** Fixed, read-only metadata scanner for the supported database products. */
@Component
public class InfrastructureDatabaseResourceScanner implements InfrastructureResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(InfrastructureDatabaseResourceScanner.class);
    public static final String MYSQL_SCHEMATA_SQL =
            "SELECT schema_name FROM information_schema.schemata "
                    + "WHERE schema_name NOT IN ('information_schema','mysql','performance_schema','sys')";
    public static final String MYSQL_TABLES_SQL =
            "SELECT table_schema, table_name FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' "
                    + "AND table_schema NOT IN ('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY table_schema, table_name";
    public static final String MYSQL_COLUMNS_SQL =
            "SELECT table_schema, table_name, ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, is_nullable, "
                    + "extra, generation_expression FROM information_schema.columns "
                    + "WHERE table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY table_schema, table_name, ordinal_position";
    /**
     * Fallback for MySQL &lt; 5.7 where information_schema.columns has no
     * generation_expression column. Returns NULL in its place so column
     * position alignment is preserved.
     */
    public static final String MYSQL_COLUMNS_SQL_LEGACY =
            "SELECT table_schema, table_name, ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, is_nullable, "
                    + "extra, CAST(NULL AS CHAR) AS generation_expression FROM information_schema.columns "
                    + "WHERE table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY table_schema, table_name, ordinal_position";
    /**
     * Capability probe that detects whether the connected MySQL server exposes the
     * {@code information_schema.columns.generation_expression} column (MySQL &gt;= 5.7).
     * A single indexed COUNT row, executed read-only before any metadata query.
     */
    public static final String MYSQL_GENERATION_EXPRESSION_PROBE_SQL =
            "SELECT COUNT(*) FROM information_schema.COLUMNS "
                    + "WHERE TABLE_SCHEMA = 'information_schema' "
                    + "AND TABLE_NAME = 'columns' "
                    + "AND COLUMN_NAME = 'generation_expression'";
    public static final String MYSQL_INDEXES_SQL =
            "SELECT table_schema, table_name, index_name, non_unique, seq_in_index, "
                    + "column_name, sub_part FROM information_schema.statistics "
                    + "WHERE table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY table_schema, table_name, index_name, seq_in_index";
    public static final String POSTGRES_CURRENT_DATABASE_SQL = "SELECT current_database()";
    /**
     * Oracle 表枚举（2026-11-29）：{@code ALL_TABLES} 权限中立（不受当前账号 USAGE 过滤，
     * 与 PG 用 pg_class 而非 information_schema 同一判例）。SID/Service 即 catalog 维度。
     */
    /** Oracle 系统属主过滤串（表/属主枚举共用，保持「目录中立」口径一致）。 */
    private static final String ORACLE_SYSTEM_OWNER_FILTER =
            "owner NOT IN ('SYS','SYSTEM','OUTLN','DBSNMP','APPQOSSYS','XDB',"
                    + "'WMSYS','ORDSYS','CTXSYS','MDSYS','OLAPSYS','LBACSYS','AUDSYS','GSMADMIN_INTERNAL')";
    public static final String ORACLE_TABLES_SQL =
            "SELECT owner, table_name FROM all_tables "
                    + "WHERE " + ORACLE_SYSTEM_OWNER_FILTER + " "
                    + "ORDER BY owner, table_name";
    /** Oracle 属主（=schema）枚举：与表枚举同源同过滤，避免「声明 SCHEMA 却零产出」。 */
    public static final String ORACLE_SCHEMAS_SQL =
            "SELECT DISTINCT owner FROM all_tables "
                    + "WHERE " + ORACLE_SYSTEM_OWNER_FILTER + " "
                    + "ORDER BY owner";
    public static final String ORACLE_CURRENT_SCHEMA_SQL =
            "SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual";
    /**
     * SQL Server 表枚举（2026-11-29）：{@code sys.tables}+{@code sys.schemas} 只列当前库，
     * 系统库/系统架构剔除。多库枚举需逐库切换（当前实现只扫连接指定库，如实边界）。
     */
    public static final String SQLSERVER_TABLES_SQL =
            "SELECT s.name AS schema_name, t.name AS table_name "
                    + "FROM sys.tables t JOIN sys.schemas s ON t.schema_id = s.schema_id "
                    + "WHERE s.name NOT IN ('sys','INFORMATION_SCHEMA') "
                    + "ORDER BY s.name, t.name";
    /** SQL Server 架构枚举（与表枚举同口径：系统架构/guest 剔除）。 */
    public static final String SQLSERVER_SCHEMAS_SQL =
            "SELECT name FROM sys.schemas "
                    + "WHERE name NOT IN ('sys','INFORMATION_SCHEMA','guest') "
                    + "ORDER BY name";
    public static final String SQLSERVER_CURRENT_DATABASE_SQL = "SELECT DB_NAME()";
    /**
     * PG schema 枚举：走 {@code pg_namespace}（对所有角色可见）。
     *
     * <p>2026-11-28 生产实证：{@code information_schema.schemata/tables} **按当前账号权限过滤**。
     * 只读账号 ops_readonly 在同一台库上 {@code information_schema.tables}=0，而
     * {@code pg_class} 有 2850 个关系（表在 {@code __dst__tencentdb__sync_*} schema，账号无
     * USAGE/SELECT）——扫描器因此把「有 2850 张表」误判成「空库（3 项）」。目录是「有什么」，
     * 不是「我能读什么」，必须用权限中立的系统目录。</p>
     */
    public static final String POSTGRES_SCHEMATA_SQL =
            "SELECT nspname FROM pg_namespace "
                    + "WHERE nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND nspname NOT LIKE 'pg_toast%' "
                    + "AND nspname NOT LIKE 'pg_temp%' "
                    + "ORDER BY nspname";
    /** PG 表枚举：{@code pg_class} + {@code pg_namespace}（权限中立，见上）。 */
    public static final String POSTGRES_TABLES_SQL =
            "SELECT n.nspname, c.relname FROM pg_class c "
                    + "JOIN pg_namespace n ON n.oid = c.relnamespace "
                    + "WHERE c.relkind IN ('r','p') "
                    + "AND n.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND n.nspname NOT LIKE 'pg_toast%' "
                    + "AND n.nspname NOT LIKE 'pg_temp%' "
                    + "ORDER BY n.nspname, c.relname";
    public static final String POSTGRES_COLUMNS_SQL =
            "SELECT columns.table_schema, columns.table_name, columns.ordinal_position, "
                    + "columns.column_name, columns.udt_name, columns.character_maximum_length, "
                    + "columns.numeric_precision, columns.numeric_scale, columns.is_nullable, "
                    + "columns.is_generated, columns.identity_generation "
                    + "FROM information_schema.columns columns "
                    + "JOIN information_schema.tables tables "
                    + "ON tables.table_schema = columns.table_schema "
                    + "AND tables.table_name = columns.table_name "
                    + "WHERE tables.table_type = 'BASE TABLE' "
                    + "AND columns.table_schema NOT IN ('information_schema','pg_catalog') "
                    + "AND columns.table_schema NOT LIKE 'pg_toast%' "
                    + "ORDER BY columns.table_schema, columns.table_name, columns.ordinal_position";
    /** 2026-09-01 Day 4:PG 视图/物化视图列结构——视图列不在 information_schema.columns(BASE TABLE 过滤),
     *  走 pg_catalog 系提取(含列注释);relkind 限定 v/m,普通表命中为空由调用方回退主表路径。 */
    public static final String POSTGRES_VIEW_COLUMNS_SQL =
            "SELECT a.attnum AS ordinal_position, a.attname AS column_name, "
            + "format_type(a.atttypid, a.atttypmod) AS data_type, "
            + "a.attnotnull AS is_not_null, "
            + "pg_get_expr(d.adbin, d.adrelid) AS column_default, "
            + "col_description(c.oid, a.attnum) AS column_comment "
            + "FROM pg_class c "
            + "JOIN pg_namespace n ON n.oid = c.relnamespace "
            + "JOIN pg_attribute a ON a.attrelid = c.oid "
            + "LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum "
            + "WHERE n.nspname = ? AND c.relname = ? "
            + "  AND a.attnum > 0 AND NOT a.attisdropped "
            + "  AND c.relkind IN ('v', 'm') "
            + "ORDER BY a.attnum";
    public static final String POSTGRES_INDEXES_SQL =
            "SELECT namespace.nspname, table_class.relname, index_class.relname, "
                    + "index_meta.indisprimary, index_meta.indisunique, index_column.ordinality, "
                    + "COALESCE(attribute.attname, "
                    + "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality::integer, false)) "
                    + "FROM pg_catalog.pg_index index_meta "
                    + "JOIN pg_catalog.pg_class table_class "
                    + "ON table_class.oid = index_meta.indrelid "
                    + "JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.oid = table_class.relnamespace "
                    + "JOIN pg_catalog.pg_class index_class "
                    + "ON index_class.oid = index_meta.indexrelid "
                    + "CROSS JOIN LATERAL unnest(index_meta.indkey) WITH ORDINALITY "
                    + "AS index_column(attribute_number, ordinality) "
                    + "LEFT JOIN pg_catalog.pg_attribute attribute "
                    + "ON attribute.attrelid = table_class.oid "
                    + "AND attribute.attnum = index_column.attribute_number "
                    + "WHERE table_class.relkind IN ('r','p') "
                    + "AND namespace.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND namespace.nspname NOT LIKE 'pg_toast%' "
                    + "ORDER BY namespace.nspname, table_class.relname, "
                    + "index_class.relname, index_column.ordinality";
    /**
     * 元信息增强查询（关系种类/引擎/预估行数/创建时间/表注释/视图收录）。命中
     * information_schema 系统目录，只读、与数据表无关，对库零压力。独立成查询（而非扩
     * TABLES_SQL 列）是为了任何目录差异都能整体降级为基础收录，不炸整轮扫描。
     */
    public static final String MYSQL_TABLES_META_SQL =
            "SELECT table_schema, table_name, table_type, engine, table_rows, create_time, "
                    + "table_comment, auto_increment, table_collation, "
                    + "(COALESCE(data_length, 0) + COALESCE(index_length, 0)) AS size_bytes, "
                    + "update_time "
                    + "FROM information_schema.tables "
                    + "WHERE table_type IN ('BASE TABLE','VIEW') "
                    + "AND table_schema NOT IN ('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY table_schema, table_name";
    /**
     * PG 元信息增强查询：relkind 区分普通表(r)/分区表(p)/视图(v)/物化视图(m)，reltuples 为
     * 优化器预估行数（-1 表示从未 ANALYZE，调用方不得谎报为 0）。物化视图不在
     * information_schema.tables 中，靠本查询补收录。PG 系统目录不记录对象创建时间。
     */
    public static final String POSTGRES_TABLES_META_SQL =
            "SELECT namespace.nspname, table_class.relname, table_class.relkind, "
                    + "table_class.reltuples::bigint "
                    + "FROM pg_catalog.pg_class table_class "
                    + "JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.oid = table_class.relnamespace "
                    + "WHERE table_class.relkind IN ('r','p','v','m') "
                    + "AND namespace.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND namespace.nspname NOT LIKE 'pg_toast%' "
                    + "ORDER BY namespace.nspname, table_class.relname";
    public static final String MYSQL_DATABASE_IDENTITY_SQL =
            "SELECT schema_name FROM information_schema.schemata "
                    + "WHERE schema_name = ? AND schema_name NOT IN "
                    + "('information_schema','mysql','performance_schema','sys')";
    public static final String MYSQL_TABLE_IDENTITY_SQL =
            "SELECT table_schema, table_name FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' AND table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN ('information_schema','mysql','performance_schema','sys')";
    public static final String MYSQL_TABLE_COMMENT_SQL =
            "SELECT table_comment FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' AND table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys')";
    public static final String MYSQL_TABLE_COLUMNS_SQL =
            "SELECT ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, "
                    + "is_nullable, extra, generation_expression, column_comment, "
                    + "column_default "
                    + "FROM information_schema.columns "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY ordinal_position";
    /**
     * Fallback for MySQL &lt; 5.7 (no generation_expression column).
     */
    public static final String MYSQL_TABLE_COLUMNS_SQL_LEGACY =
            "SELECT ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, "
                    + "is_nullable, extra, CAST(NULL AS CHAR) AS generation_expression, column_comment, "
                    + "column_default "
                    + "FROM information_schema.columns "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY ordinal_position";
    /**
     * v3.3 数据量估算 + 存储体量（MySQL/MariaDB）：statistics 目录一条 SELECT。
     * TABLE_ROWS 是 InnoDB 的采样估算，**不是 COUNT(*)**；DATA_LENGTH/INDEX_LENGTH 供 AI-Agent
     * 与抽屉评估表体积；视图/权限不足时不可得。
     */
    public static final String MYSQL_TABLE_ROW_ESTIMATE_SQL =
            "SELECT t.table_rows, NULL, t.data_length, t.index_length FROM information_schema.tables t "
                    + "WHERE t.table_schema = ? AND t.table_name = ? "
                    + "AND t.table_type = 'BASE TABLE'";

    /**
     * v3.3 数据量估算 + 存储体量（PostgreSQL）：pg_class.reltuples（ANALYZE/VACUUM 后统计）
     * + 最近统计时间 + pg_relation_size/pg_indexes_size/pg_total_relation_size。同样**不是 COUNT(*)**。
     */
    public static final String POSTGRES_TABLE_ROW_ESTIMATE_SQL =
            "SELECT c.reltuples::bigint AS estimated_rows, "
                    + "GREATEST(s.last_analyze, s.last_vacuum, s.last_autovacuum) AS stats_at, "
                    + "pg_relation_size(c.oid) AS data_bytes, "
                    + "pg_indexes_size(c.oid) AS index_bytes, "
                    + "pg_total_relation_size(c.oid) AS total_bytes "
                    + "FROM pg_catalog.pg_class c "
                    + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                    + "LEFT JOIN pg_catalog.pg_stat_user_tables s ON s.relid = c.oid "
                    + "WHERE n.nspname = ? AND c.relname = ?";

    /** Oracle 只读表结构（列/注释/默认/虚拟列/自增列）。 */
    public static final String ORACLE_TABLE_COLUMNS_SQL =
            "SELECT c.column_id, c.column_name, c.data_type, "
                    + "c.char_length, c.data_precision, c.data_scale, "
                    + "c.nullable, c.virtual_column, c.identity_column, "
                    + "m.comments, c.data_default "
                    + "FROM all_tab_columns c "
                    + "LEFT JOIN all_col_comments m "
                    + "ON m.owner = c.owner AND m.table_name = c.table_name AND m.column_name = c.column_name "
                    + "WHERE c.owner = ? AND c.table_name = ? "
                    + "ORDER BY c.column_id";
    /** Oracle &lt; 12c 兼容回退（无 identity_column 列）。 */
    public static final String ORACLE_TABLE_COLUMNS_SQL_LEGACY =
            "SELECT c.column_id, c.column_name, c.data_type, "
                    + "c.char_length, c.data_precision, c.data_scale, "
                    + "c.nullable, c.virtual_column, 'NO' AS identity_column, "
                    + "m.comments, c.data_default "
                    + "FROM all_tab_columns c "
                    + "LEFT JOIN all_col_comments m "
                    + "ON m.owner = c.owner AND m.table_name = c.table_name AND m.column_name = c.column_name "
                    + "WHERE c.owner = ? AND c.table_name = ? "
                    + "ORDER BY c.column_id";
    public static final String ORACLE_TABLE_COMMENT_SQL =
            "SELECT comments FROM all_tab_comments WHERE owner = ? AND table_name = ?";
    public static final String ORACLE_TABLE_INDEXES_SQL =
            "SELECT i.index_name, "
                    + "CASE WHEN cons.constraint_type = 'P' THEN 'true' ELSE 'false' END AS is_primary, "
                    + "CASE WHEN i.uniqueness = 'UNIQUE' THEN 'true' ELSE 'false' END AS is_unique, "
                    + "ic.column_position, ic.column_name "
                    + "FROM all_indexes i "
                    + "JOIN all_ind_columns ic "
                    + "ON ic.index_owner = i.owner AND ic.index_name = i.index_name "
                    + "AND ic.table_owner = i.table_owner AND ic.table_name = i.table_name "
                    + "LEFT JOIN all_constraints cons "
                    + "ON cons.owner = i.table_owner AND cons.table_name = i.table_name "
                    + "AND cons.index_name = i.index_name AND cons.constraint_type = 'P' "
                    + "WHERE i.table_owner = ? AND i.table_name = ? "
                    + "ORDER BY i.index_name, ic.column_position";
    public static final String ORACLE_TABLE_ROW_ESTIMATE_SQL =
            "SELECT num_rows, last_analyzed, NVL(blocks, 0) * 8192 AS data_bytes "
                    + "FROM all_tables WHERE owner = ? AND table_name = ?";

    /** SQL Server 只读表结构（INFORMATION_SCHEMA.COLUMNS + sys.columns/extended_properties）。 */
    public static final String SQLSERVER_TABLE_COLUMNS_SQL =
            "SELECT c.ORDINAL_POSITION, c.COLUMN_NAME, c.DATA_TYPE, "
                    + "c.CHARACTER_MAXIMUM_LENGTH, c.NUMERIC_PRECISION, c.NUMERIC_SCALE, "
                    + "c.IS_NULLABLE, "
                    + "CASE WHEN sc.is_computed = 1 THEN 'COMPUTED' ELSE '' END AS generation_kind, "
                    + "CASE WHEN sc.is_identity = 1 THEN 'IDENTITY' ELSE '' END AS identity_kind, "
                    + "CAST(ep.value AS NVARCHAR(4000)) AS column_comment, "
                    + "c.COLUMN_DEFAULT "
                    + "FROM INFORMATION_SCHEMA.COLUMNS c "
                    + "LEFT JOIN sys.schemas s ON s.name = c.TABLE_SCHEMA "
                    + "LEFT JOIN sys.tables t ON t.schema_id = s.schema_id AND t.name = c.TABLE_NAME "
                    + "LEFT JOIN sys.columns sc ON sc.object_id = t.object_id AND sc.name = c.COLUMN_NAME "
                    + "LEFT JOIN sys.extended_properties ep "
                    + "ON ep.major_id = t.object_id AND ep.minor_id = sc.column_id "
                    + "AND ep.name = 'MS_Description' AND ep.class = 1 "
                    + "WHERE c.TABLE_SCHEMA = ? AND c.TABLE_NAME = ? "
                    + "ORDER BY c.ORDINAL_POSITION";
    public static final String SQLSERVER_TABLE_COMMENT_SQL =
            "SELECT CAST(ep.value AS NVARCHAR(4000)) "
                    + "FROM sys.tables t "
                    + "JOIN sys.schemas s ON s.schema_id = t.schema_id "
                    + "JOIN sys.extended_properties ep "
                    + "ON ep.major_id = t.object_id AND ep.minor_id = 0 "
                    + "AND ep.name = 'MS_Description' AND ep.class = 1 "
                    + "WHERE s.name = ? AND t.name = ?";
    public static final String SQLSERVER_TABLE_INDEXES_SQL =
            "SELECT i.name AS index_name, "
                    + "CASE WHEN i.is_primary_key = 1 THEN 'true' ELSE 'false' END AS is_primary, "
                    + "CASE WHEN i.is_unique = 1 THEN 'true' ELSE 'false' END AS is_unique, "
                    + "ic.key_ordinal AS column_position, col.name AS column_name "
                    + "FROM sys.indexes i "
                    + "JOIN sys.tables t ON t.object_id = i.object_id "
                    + "JOIN sys.schemas s ON s.schema_id = t.schema_id "
                    + "JOIN sys.index_columns ic "
                    + "ON ic.object_id = i.object_id AND ic.index_id = i.index_id AND ic.is_included_column = 0 "
                    + "JOIN sys.columns col "
                    + "ON col.object_id = ic.object_id AND col.column_id = ic.column_id "
                    + "WHERE s.name = ? AND t.name = ? AND i.name IS NOT NULL "
                    + "ORDER BY i.is_primary_key DESC, i.name, ic.key_ordinal";
    public static final String SQLSERVER_TABLE_ROW_ESTIMATE_SQL =
            "SELECT SUM(CASE WHEN ps.index_id IN (0, 1) THEN ps.row_count ELSE 0 END) AS estimated_rows, "
                    + "SUM(CASE WHEN ps.index_id IN (0, 1) THEN ps.used_page_count ELSE 0 END) * 8192 AS data_bytes, "
                    + "SUM(CASE WHEN ps.index_id > 1 THEN ps.used_page_count ELSE 0 END) * 8192 AS index_bytes, "
                    + "SUM(ps.used_page_count) * 8192 AS total_bytes "
                    + "FROM sys.dm_db_partition_stats ps "
                    + "JOIN sys.tables t ON t.object_id = ps.object_id "
                    + "JOIN sys.schemas s ON s.schema_id = t.schema_id "
                    + "WHERE s.name = ? AND t.name = ?";

    public static final String MYSQL_TABLE_INDEXES_SQL =
            "SELECT index_name, non_unique, seq_in_index, column_name, sub_part "
                    + "FROM information_schema.statistics "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "AND column_name IS NOT NULL "
                    + "ORDER BY (index_name = 'PRIMARY') DESC, index_name, seq_in_index";
    /** 2026-09-15 表级增量（GC 治理）：列定义与 bulk 扫描同列序（11 列），仅按表名收窄。 */
    public static final String MYSQL_TABLE_SCAN_COLUMNS_SQL =
            "SELECT table_schema, table_name, ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, is_nullable, "
                    + "extra, generation_expression FROM information_schema.columns "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY ordinal_position";
    public static final String MYSQL_TABLE_SCAN_COLUMNS_SQL_LEGACY =
            "SELECT table_schema, table_name, ordinal_position, column_name, data_type, "
                    + "character_maximum_length, numeric_precision, numeric_scale, is_nullable, "
                    + "extra, CAST(NULL AS CHAR) AS generation_expression "
                    + "FROM information_schema.columns "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY ordinal_position";
    /** 2026-09-15 表级增量：索引定义与 bulk 同列序（7 列），仅按表名收窄。 */
    public static final String MYSQL_TABLE_SCAN_INDEXES_SQL =
            "SELECT table_schema, table_name, index_name, non_unique, seq_in_index, "
                    + "column_name, sub_part FROM information_schema.statistics "
                    + "WHERE table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN "
                    + "('information_schema','mysql','performance_schema','sys') "
                    + "ORDER BY index_name, seq_in_index";
    public static final String POSTGRES_DATABASE_IDENTITY_SQL =
            "SELECT current_database() WHERE current_database() = ?";
    public static final String POSTGRES_SCHEMA_IDENTITY_SQL =
            "SELECT schema_name FROM information_schema.schemata "
                    + "WHERE schema_name = ? AND schema_name NOT IN ('information_schema','pg_catalog') "
                    + "AND schema_name NOT LIKE 'pg_toast%'";
    public static final String POSTGRES_TABLE_IDENTITY_SQL =
            "SELECT table_schema, table_name FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' AND table_schema = ? AND table_name = ? "
                    + "AND table_schema NOT IN ('information_schema','pg_catalog') "
                    + "AND table_schema NOT LIKE 'pg_toast%'";
    public static final String POSTGRES_TABLE_COMMENT_SQL =
            "SELECT table_description.description "
                    + "FROM pg_catalog.pg_class table_class "
                    + "JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.oid = table_class.relnamespace "
                    + "LEFT JOIN pg_catalog.pg_description table_description "
                    + "ON table_description.objoid = table_class.oid "
                    + "AND table_description.objsubid = 0 "
                    + "WHERE table_class.relkind IN ('r','p') "
                    + "AND namespace.nspname = ? AND table_class.relname = ? "
                    + "AND namespace.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND namespace.nspname NOT LIKE 'pg_toast%'";
    public static final String POSTGRES_TABLE_COLUMNS_SQL =
            "SELECT columns.ordinal_position, columns.column_name, columns.udt_name, "
                    + "columns.character_maximum_length, columns.numeric_precision, "
                    + "columns.numeric_scale, columns.is_nullable, columns.is_generated, "
                    + "columns.identity_generation, column_description.description, "
                    + "pg_get_expr(column_default_def.adbin, column_default_def.adrelid) "
                    + "FROM information_schema.columns columns "
                    + "JOIN information_schema.tables tables "
                    + "ON tables.table_schema = columns.table_schema "
                    + "AND tables.table_name = columns.table_name "
                    + "LEFT JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.nspname = columns.table_schema "
                    + "LEFT JOIN pg_catalog.pg_class table_class "
                    + "ON table_class.relnamespace = namespace.oid "
                    + "AND table_class.relname = columns.table_name "
                    + "LEFT JOIN pg_catalog.pg_attribute attribute "
                    + "ON attribute.attrelid = table_class.oid "
                    + "AND attribute.attname = columns.column_name "
                    + "LEFT JOIN pg_catalog.pg_description column_description "
                    + "ON column_description.objoid = table_class.oid "
                    + "AND column_description.objsubid = attribute.attnum "
                    + "LEFT JOIN pg_catalog.pg_attrdef column_default_def "
                    + "ON column_default_def.adrelid = attribute.attrelid "
                    + "AND column_default_def.adnum = attribute.attnum "
                    + "WHERE tables.table_type = 'BASE TABLE' "
                    + "AND columns.table_schema = ? AND columns.table_name = ? "
                    + "AND columns.table_schema NOT IN ('information_schema','pg_catalog') "
                    + "AND columns.table_schema NOT LIKE 'pg_toast%' "
                    + "ORDER BY columns.ordinal_position";
    public static final String POSTGRES_TABLE_INDEXES_SQL =
            "SELECT index_class.relname, index_meta.indisprimary, "
                    + "index_meta.indisunique, index_column.ordinality, attribute.attname "
                    + "FROM pg_catalog.pg_index index_meta "
                    + "JOIN pg_catalog.pg_class table_class "
                    + "ON table_class.oid = index_meta.indrelid "
                    + "JOIN pg_catalog.pg_namespace namespace "
                    + "ON namespace.oid = table_class.relnamespace "
                    + "JOIN pg_catalog.pg_class index_class "
                    + "ON index_class.oid = index_meta.indexrelid "
                    + "CROSS JOIN LATERAL unnest(index_meta.indkey) WITH ORDINALITY "
                    + "AS index_column(attribute_number, ordinality) "
                    + "JOIN pg_catalog.pg_attribute attribute "
                    + "ON attribute.attrelid = table_class.oid "
                    + "AND attribute.attnum = index_column.attribute_number "
                    + "WHERE table_class.relkind IN ('r','p') "
                    + "AND namespace.nspname = ? AND table_class.relname = ? "
                    + "AND namespace.nspname NOT IN ('information_schema','pg_catalog') "
                    + "AND namespace.nspname NOT LIKE 'pg_toast%' "
                    + "ORDER BY index_meta.indisprimary DESC, "
                    + "index_class.relname, index_column.ordinality";

    private static final Set<InfrastructureProductType> PRODUCTS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    InfrastructureProductType.MYSQL,
                    InfrastructureProductType.POLARDB_MYSQL,
                    InfrastructureProductType.POSTGRESQL,
                    InfrastructureProductType.POLARDB_POSTGRESQL,
                    InfrastructureProductType.RDS,
                    InfrastructureProductType.POLARDB,
                    // 2026-11-29：Oracle / SQL Server 走同一 JDBC 扫描链（方言分派见 listMetadata）
                    InfrastructureProductType.ORACLE,
                    InfrastructureProductType.SQLSERVER)));
    private static final Map<InfrastructureProductType, Set<InfrastructureResourceType>> RESOURCE_TYPES =
            resourceTypes();
    /** 面板子表行数上限与 TTL（第十六轮元信息面板）。 */
    private static final int PANEL_TABLE_ROWS = 20;
    private static final long PANEL_TTL_SECONDS = 60;
    private static final Set<String> MYSQL_SYSTEM_SCHEMAS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "information_schema", "mysql", "performance_schema", "sys")));
    private static final Set<String> POSTGRES_SYSTEM_SCHEMAS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("information_schema", "pg_catalog")));

    private final InfrastructureConnectionResolver resolver;
    private final AliyunCloudInventoryGateway cloudGateway;
    private final Map<InfrastructureProductType, ReadOnlyCredentialVerifier> verifiers;
    private final ConnectionFactory connectionFactory;
    private final Clock clock;
    private final InfrastructureResourceKeyFactory keyFactory = new InfrastructureResourceKeyFactory();
    private final InfrastructureResourceIdentityValidator identityValidator =
            new InfrastructureResourceIdentityValidator();
    private final SafeResourceAttributeValidator attributeValidator =
            new SafeResourceAttributeValidator();
    private final InfrastructureResourcePolicy policy;
    private final InfrastructurePermissionProofService permissionProofService;
    private final StructureSnapshotSink structureSnapshotSink;
    private final LogicalTableNameClassifier tableNameClassifier =
            new LogicalTableNameClassifier();
    /** T15 单源扫描时长预算（秒）：超出即中断记 PARTIAL，防单点卡死全链。 */
    private final int scanSourceBudgetSeconds;
    /**
     * 2026-09-14 GC 治理：结构签名缓存 TTL（秒）。DDL 信号（表清单/类型/引擎/创建与
     * 更新时间/注释/排序规则）与上一轮全量扫描一致期间，跳过 columns/indexes 两条
     * 大结果集重枚举——分配洪水是产线 Full GC 死亡螺旋的根因（存活集仅 ~160MB，
     * 单轮全量枚举 ~26 万资源对象）。<=0 关闭跳过。TTL 兜底防御 MySQL INPLACE DDL
     * 不更新 create_time 的极端 staleness。
     */
    private final int structureSkipTtlSeconds;
    /**
     * 2026-12-01：单源结构枚举表数上限。超过则只收录表清单与轻量元信息，跳过
     * 列/索引枚举——防止 12k/17k 表共享库在并发扫描时把列指纹对象图堆爆。
     */
    private final int structureEnumerationMaxTables;
    /**
     * 2026-12-01：超大源分片游标（sourceKey → 下一片起点）。每个扫描轮次只投影
     * 一片（上限 2000 表），下一轮从上一片末尾继续，多轮覆盖全部表；避免每次
     * 都只刷新前 2000 张、尾部表永远不更新。进程重启后退回 0 重新轮转。
     */
    private final ConcurrentHashMap<String, Integer> oversizeCursors =
            new ConcurrentHashMap<>();
    /** 源级结构签名缓存：key=sourceKey\u0000productType，value=最近一次全量扫描的签名+表级指纹 sha。 */
    private final ConcurrentHashMap<String, CachedStructureScan> structureScanCache =
            new ConcurrentHashMap<>();
    /** 手动刷新穿透标记：ThreadLocal 防并发扫描的源互相串扰（scan 全程同线程）。 */
    private final ThreadLocal<Boolean> forceRescan = new ThreadLocal<>();
    /** 结构签名持久化仓（可空）：重启/发版后从 PG 恢复缓存，首轮即跳过全量枚举。 */
    private final StructureSignatureStore structureSignatureStore;
    /** 缓存条目上限：源数突变时整体清空退回一轮全量，不做精细淘汰（安全优先）。 */
    private static final int STRUCTURE_SCAN_CACHE_MAX_ENTRIES = 256;

    @Autowired
    public InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            InfrastructureModuleProperties properties,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink,
            StructureSignatureStore structureSignatureStore) {
        this(resolver, cloudGateway, policy, verifiers,
                // 2026-11-29：扫描连接的读超时与验证解耦——验证 5s（接口要快），
                // 扫描要大库容得下的值（生产 POLARDB 40,206 表 > 5s）。取 catalog 配置。
                new DriverManagerConnectionFactory(
                        properties.getVerification().getConnectTimeoutSeconds(),
                        scanOperationTimeoutSeconds(properties)),
                Clock.systemUTC(), permissionProofService, structureSnapshotSink,
                properties.getResourceCatalog() == null
                        ? 600 : properties.getResourceCatalog().getScanSourceBudgetSeconds(),
                properties.getResourceCatalog() == null
                        ? 1800 : properties.getResourceCatalog().getScanStructureSkipTtlSeconds(),
                structureSignatureStore,
                properties.getResourceCatalog() == null
                        ? 2_000
                        : properties.getResourceCatalog().getScanStructureMaxTables());
    }

    /** 扫描连接的读超时（秒）：大库 catalog 查询需要 >5s；未配置/非法时退 120。 */
    private static int scanOperationTimeoutSeconds(InfrastructureModuleProperties properties) {
        int value = 120;
        if (properties.getResourceCatalog() != null) {
            int configured = properties.getResourceCatalog().getScanOperationTimeoutSeconds();
            if (configured >= 1) {
                value = configured;
            }
        }
        return Math.min(value, 600);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock) {
        this(resolver, cloudGateway, null, verifiers, connectionFactory, clock);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock, null);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock, permissionProofService, null);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock,
                permissionProofService, structureSnapshotSink, 600);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink,
            int scanSourceBudgetSeconds) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock,
                permissionProofService, structureSnapshotSink, scanSourceBudgetSeconds, 1800, null);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink,
            int scanSourceBudgetSeconds,
            int structureSkipTtlSeconds) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock,
                permissionProofService, structureSnapshotSink, scanSourceBudgetSeconds,
                structureSkipTtlSeconds, null);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink,
            int scanSourceBudgetSeconds,
            int structureSkipTtlSeconds,
            StructureSignatureStore structureSignatureStore) {
        this(resolver, cloudGateway, policy, verifiers, connectionFactory, clock,
                permissionProofService, structureSnapshotSink, scanSourceBudgetSeconds,
                structureSkipTtlSeconds, structureSignatureStore, 5_000);
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            InfrastructureResourcePolicy policy,
            Collection<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory,
            Clock clock,
            InfrastructurePermissionProofService permissionProofService,
            StructureSnapshotSink structureSnapshotSink,
            int scanSourceBudgetSeconds,
            int structureSkipTtlSeconds,
            StructureSignatureStore structureSignatureStore,
            int structureEnumerationMaxTables) {
        this.resolver = resolver;
        this.cloudGateway = cloudGateway;
        this.policy = policy;
        this.verifiers = verifierMap(verifiers);
        this.connectionFactory = require(connectionFactory);
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.permissionProofService = permissionProofService;
        this.structureSnapshotSink = structureSnapshotSink;
        this.scanSourceBudgetSeconds = Math.max(60, scanSourceBudgetSeconds);
        this.structureSkipTtlSeconds = structureSkipTtlSeconds;
        this.structureSignatureStore = structureSignatureStore;
        this.structureEnumerationMaxTables = structureEnumerationMaxTables <= 0
                ? Integer.MAX_VALUE : structureEnumerationMaxTables;
    }

    InfrastructureDatabaseResourceScanner(
            InfrastructureConnectionResolver resolver,
            AliyunCloudInventoryGateway cloudGateway,
            Set<ReadOnlyCredentialVerifier> verifiers,
            ConnectionFactory connectionFactory) {
        this(resolver, cloudGateway, verifiers, connectionFactory, Clock.systemUTC());
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return PRODUCTS;
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        // 与 validateRequested 同源（RESOURCE_TYPES）：MySQL 系无 SCHEMA，PG/RDS 系含 SCHEMA。
        // 协调器据此对「最大请求」求交集，MySQL 系不再被 SCHEMA 触发的 INVALID_REQUEST 静默打断。
        return RESOURCE_TYPES.get(productType);
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes) {
        return scan(source, requestedResourceTypes, ignored -> { });
    }

    /**
     * 2026-11-24 手动刷新：本轮跳过结构签名复用（内存与持久化仓同失效），
     * 全量重枚举列/索引。自动扫描仍走 3 参版本继续复用。
     */
    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Consumer<InfrastructureScanProgress> progressObserver,
            boolean bypassReuseCaches) {
        if (!bypassReuseCaches) {
            return scan(source, requestedResourceTypes, progressObserver);
        }
        forceRescan.set(Boolean.TRUE);
        try {
            log.info("[DEEP-SCAN] manual refresh bypasses structure-skip sourceKey={}",
                    source == null ? "null" : source.getSourceKey());
            return scan(source, requestedResourceTypes, progressObserver);
        } finally {
            forceRescan.remove();
        }
    }

    @Override
    public InfrastructureScanBatch scan(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requestedResourceTypes,
            Consumer<InfrastructureScanProgress> progressObserver) {
        Instant started = clock.instant();
        log.info("[DEEP-SCAN] scan() called sourceKey={} product={} provider={} environment={} requestedTypes={}",
                source.getSourceKey(), source.getProductType(), source.getProviderType(),
                source.getEnvironment(), requestedResourceTypes);
        Consumer<InfrastructureScanProgress> observer = progressObserver == null
                ? ignored -> { } : progressObserver;
        Set<InfrastructureResourceType> requested = validateRequested(source, requestedResourceTypes);
        log.info("[DEEP-SCAN] validateRequested returned requested={}", requested);
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(source, requested);
        if (policyError != null) {
            log.warn("[DEEP-SCAN] policy rejected sourceKey={} errorCode={}", source.getSourceKey(), policyError);
            return InfrastructureScanBatch.failed(policyError, started);
        }
        if (!supportedSource(source)) {
            log.warn("[DEEP-SCAN] unsupportedSource sourceKey={} provider={} product={}",
                    source.getSourceKey(), source.getProviderType(), source.getProductType());
            return InfrastructureScanBatch.failed(InfrastructureCatalogErrorCode.SOURCE_DISABLED, started);
        }

        List<ScannedInfrastructureResource> resources = new ArrayList<>();
        resources.add(instance(source));
        Set<InfrastructureResourceType> deeper = EnumSet.copyOf(requested);
        deeper.remove(InfrastructureResourceType.INSTANCE);
        if (deeper.isEmpty()) {
            log.warn("[DEEP-SCAN] deeper is EMPTY, returning success with INSTANCE only sourceKey={} requested={}",
                    source.getSourceKey(), requested);
            return success(resources, started);
        }
        log.info("[DEEP-SCAN] deeper types={} sourceKey={}", deeper, source.getSourceKey());
        if (source.getProviderType() == InfrastructureProviderType.NACOS) {
            validateSourceIdentity(source, true);
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            log.info("[DEEP-SCAN] ALIYUN provider, returning partial READONLY_CREDENTIAL_REQUIRED sourceKey={}",
                    source.getSourceKey());
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    started, elapsed(started));
        }
        if (source.getConnectionLocator() == null) {
            log.warn("[DEEP-SCAN] connectionLocator is NULL, returning partial READONLY_CREDENTIAL_REQUIRED sourceKey={}",
                    source.getSourceKey());
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED,
                    started, elapsed(started));
        }
        log.info("[DEEP-SCAN] entering scanInsideResolver sourceKey={} connectionLocator={}",
                source.getSourceKey(), source.getConnectionLocator());

        try {
            scanInsideResolver(source, deeper, resources, observer);
            log.info("[DEEP-SCAN] scanInsideResolver completed, resourceCount={} sourceKey={}",
                    resources.size(), source.getSourceKey());
            return success(resources, started);
        } catch (InfrastructureCatalogException exception) {
            // 2026-09-18 告警降噪（用户裁决）：scanInsideResolver 内每个抛点均已先行
            // 落日志（metadata listing failed / SQLException 带堆栈、预算点带 WARN），
            // 此处降 WARN 且不再重复打堆栈——同一次失败只进一次日志，不进 ERROR 面板。
            log.warn("[DEEP-SCAN] InfrastructureCatalogException in scanInsideResolver sourceKey={} errorCode={} msg={}",
                    source.getSourceKey(), exception.getErrorCode(), exception.getMessage());
            return InfrastructureScanBatch.partial(resources, exception.getErrorCode(), started, elapsed(started));
        } catch (BizException exception) {
            // 凭据/配置类失败同为长期运行态，降 WARN（resolver 层不落日志，此处保留堆栈）。
            // 2026-11-21 波10 R182：文案过 maskCredentialShaped（MySQL 拒绝形态等凭据文本
            // 整值 ***）；堆栈 throwable 参数不动——堆栈本身无凭据，文案才有
            log.warn("[DEEP-SCAN] BizException in scanInsideResolver sourceKey={} msg={}",
                    source.getSourceKey(),
                    InfrastructureSafeText.maskCredentialShaped(exception.getMessage()), exception);
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                    started, elapsed(started));
        } catch (RuntimeException exception) {
            log.error("[DEEP-SCAN] RuntimeException in scanInsideResolver sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(exception.getMessage()), exception);
            return InfrastructureScanBatch.partial(resources,
                    InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED,
                    started, elapsed(started));
        }
    }

    @Override
    public InfrastructureVerificationResult verify(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerifyScope scope) {
        Instant started = clock.instant();
        validateTarget(source, target, scope);
        if (scope == InfrastructureVerifyScope.ALL_LOCATIONS) {
            throw invalidRequest();
        }
        InfrastructureCatalogErrorCode policyError = scheduledPolicyError(
                source, Collections.singleton(target.getResourceType()));
        if (policyError != null) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    policyError, null, started);
        }
        if (!supportedSource(source)) {
            return result(source, target, InfrastructureVerificationStatus.FAILED,
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED, null, started);
        }
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            return verifyCloudInstance(source, target, started);
        }
        if (source.getConnectionLocator() == null) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, null, started);
        }
        try {
            return resolver.withResolvedConnection(rebuildLocator(source),
                    resolved -> verifyResolved(source, target, resolved, started));
        } catch (InfrastructureCatalogException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    exception.getErrorCode(), null, started);
        } catch (BizException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED, null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED, null, started);
        }
    }

    private void scanInsideResolver(
            InfrastructureSource source,
            Set<InfrastructureResourceType> requested,
            List<ScannedInfrastructureResource> resources,
            Consumer<InfrastructureScanProgress> progressObserver) {
        resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            log.info("[DEEP-SCAN] resolver returned resolved state={} safeFieldKeys={}",
                    resolved.getState(), resolved.getSafeFields() != null
                            ? resolved.getSafeFields().keySet() : "null");
            try (Connection connection = openConnection(source, resolved)) {
                log.info("[DEEP-SCAN] connection opened successfully sourceKey={}", source.getSourceKey());
                // 政策修订（2026-08-21）：只读会话为纵深防御非门控——setReadOnly
                // 失败在方法内告警后继续（仅元数据 SELECT 的结构性无写保证）。
                prepareReadOnlySession(source, connection);
                log.info("[DEEP-SCAN] readonly session prepared sourceKey={}", source.getSourceKey());
                try {
                    requireProductionObservation(source, resolved, connection);
                    Instant capturedAt = clock.instant();
                    listMetadata(source, capturedAt, source.getProductType(), connection,
                            requested, resources, progressObserver);
                } catch (SQLException exception) {
                    // 缺陷 C 收窄：元数据读取失败（如 PG 42883 函数签名不存在）不是只读验证
                    // 失败，译 SOURCE_PARTIAL；sqlState 留在日志供追查。
                    // 2026-09-18 降 WARN：不可达/超时是运行态而非缺陷，不进 ERROR 告警面板。
                    log.warn("[DEEP-SCAN] metadata listing failed sourceKey={} sqlState={} "
                                    + "errorCode={} msg={}",
                            source.getSourceKey(), exception.getSQLState(), exception.getErrorCode(),
                            exception.getMessage(), exception);
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
                }
            } catch (SQLException exception) {
                // 缺陷 H：连接建立失败按 sqlState 分档，不再一律误译凭据失败。
                // 2026-09-18 降 WARN：网络不可达是运行态而非缺陷，不进 ERROR 告警面板。
                log.warn("[DEEP-SCAN] SQLException in scanInsideResolver sourceKey={} sqlState={} errorCode={} msg={}",
                        source.getSourceKey(), exception.getSQLState(), exception.getErrorCode(),
                        exception.getMessage(), exception);
                throw new InfrastructureCatalogException(connectionFailureCode(exception));
            }
            if (structureSnapshotSink != null) {
                structureSnapshotSink.flush();
            }
            return null;
        });
    }

    private InfrastructureVerificationResult verifyResolved(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            ResolvedInfrastructureConnection resolved,
            Instant started) {
        try (Connection connection = openConnection(source, resolved)) {
            prepareReadOnlySession(source, connection);
            captureProof(source, resolved, connection);
            if (target.getResourceType() == InfrastructureResourceType.INSTANCE) {
                ScannedInfrastructureResource resource = instance(source);
                return resourceMatches(target, source, resource)
                        ? result(source, target, InfrastructureVerificationStatus.FOUND, null, resource, started)
                        : result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
            }
            return verifyMetadataTarget(source, target, connection, started);
        } catch (SQLException exception) {
            // 缺陷 H：verify 路径同款分档——连接不可达译 SOURCE_UNREACHABLE，不谎报凭据失败。
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    connectionFailureCode(exception), null, started);
        }
    }

    /**
     * Observation-only proof capture right after the read-only session is
     * established. Failures never break verification: a missing proof simply
     * keeps PROD handoff fail-closed (SAFE-06/SAFE-10).
     */
    private void captureProof(InfrastructureSource source,
                              ResolvedInfrastructureConnection resolved,
                              Connection connection) {
        if (permissionProofService == null) {
            return;
        }
        try {
            // 末参 provenPrincipal = 探针实际认证的账号（证明账号维度：历史残留
            // 证明曾因无账号维度永久误杀）。传值与 openConnection 的账号选择分支一致。
            permissionProofService.proveAndStore(resolved,
                    credentialDomain(source.getEnvironment()), unwrapConnection(connection), null,
                    provenPrincipal(resolved));
        } catch (RuntimeException exception) {
            // proof capture must never fail the verification itself
        }
    }

    /**
     * 探针实际认证的账号（证明账号维度）。分支与 {@link #openConnection} 的
     * 账号选择一一对应：只读分支（含无 ro_host 回退 host 的混合形态）= roUser；
     * 读写分支 = username/rwUser。
     */
    private static String provenPrincipal(ResolvedInfrastructureConnection resolved) {
        Map<String, String> fields = resolved.getSafeFields();
        if ("READ_ONLY_PREFIX".equals(fields.get("credentialMode"))) {
            return fields.get("roUser");
        }
        String username = fields.get("username");
        if (username == null || username.trim().isEmpty()) {
            username = fields.get("rwUser");
        }
        return username;
    }

    private static String credentialDomain(String environment) {
        String value = environment == null ? ""
                : environment.trim().toUpperCase(Locale.ROOT);
        boolean production = "PRD".equals(value) || "PROD".equals(value)
                || "PRODUCTION".equals(value);
        return production ? "PROD" : "TEST";
    }

    private static boolean productionDomain(InfrastructureSource source) {
        return "PROD".equals(credentialDomain(source.getEnvironment()));
    }


    /**
     * 生产证据采集（政策修订 2026-08-21）：生产带写权限的连接允许元数据扫描——
     * 本方法不再门控，只采集权限证据供凭据状态展示（observe-only / read-write
     * 如实记录）；采集失败告警不中断。无写保证由结构性约束承担（仅元数据 SELECT）。
     */
    private void requireProductionObservation(
            InfrastructureSource source,
            ResolvedInfrastructureConnection resolved,
            Connection connection) {
        // 政策修订（2026-08-21 产品 owner 确认）：生产环境带写权限的连接允许用于
        // 元数据扫描（资源定位/生成）——本方法不再是门控。权限证据仍然采集
        // （凭据状态展示保持真实：observe-only / read-write 如实记录），采集失败
        // 仅告警（证据是展示语义，不应中断扫描）。无写保证由结构性约束承担：
        // 扫描器对源库只发元数据 SELECT。
        if (!productionDomain(source)) {
            return;
        }
        if (permissionProofService == null) {
            return;
        }
        try {
            captureProof(source, resolved, connection);
        } catch (RuntimeException proofCaptureFailure) {
            log.warn("[DEEP-SCAN] production proof capture failed (non-fatal, "
                            + "display-only evidence) sourceKey={} msg={}",
                    source.getSourceKey(), String.valueOf(proofCaptureFailure.getMessage()));
        }
    }

    private InfrastructureVerificationResult verifyCloudInstance(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Instant started) {
        if (target.getResourceType() != InfrastructureResourceType.INSTANCE || cloudGateway == null) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED, null, started);
        }
        try {
            Optional<CloudInfrastructureInstance> found = cloudGateway.findInstance(
                    InfrastructureCloudEnvironmentResolver.credentialEnvironment(source),
                    source.getRegionId(),
                    source.getProductType(), source.getInstanceId());
            if (!found.isPresent()) {
                return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                        InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
            }
            CloudInfrastructureInstance cloud = found.get();
            if (!source.getInstanceId().equals(cloud.getInstanceId())) {
                return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                        InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
            }
            ScannedInfrastructureResource resource = instance(source);
            return resourceMatches(target, source, resource)
                    ? result(source, target, InfrastructureVerificationStatus.FOUND, null, resource, started)
                    : result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
        } catch (RuntimeException exception) {
            return result(source, target, InfrastructureVerificationStatus.PARTIAL,
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL, null, started);
        }
    }

    private InfrastructureVerificationResult verifyMetadataTarget(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection,
            Instant started) throws SQLException {
        String sql;
        if (target.getResourceType() == InfrastructureResourceType.DATABASE) {
            sql = isPostgres(source.getProductType())
                    ? POSTGRES_DATABASE_IDENTITY_SQL : MYSQL_DATABASE_IDENTITY_SQL;
        } else if (target.getResourceType() == InfrastructureResourceType.SCHEMA) {
            sql = POSTGRES_SCHEMA_IDENTITY_SQL;
        } else {
            sql = isPostgres(source.getProductType())
                    ? POSTGRES_TABLE_IDENTITY_SQL : MYSQL_TABLE_IDENTITY_SQL;
        }
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (target.getResourceType() == InfrastructureResourceType.TABLE) {
                statement.setString(1, parent(target));
                statement.setString(2, target.getResourceName());
            } else {
                statement.setString(1, target.getResourceName());
            }
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
                }
                String actualName = target.getResourceType() == InfrastructureResourceType.TABLE
                        ? rows.getString(2) : rows.getString(1);
                String actualParent = target.getResourceType() == InfrastructureResourceType.TABLE
                        ? rows.getString(1) : target.getParentPath();
                if (!target.getResourceName().equals(actualName)
                        || (target.getResourceType() == InfrastructureResourceType.TABLE
                        && !parent(target).equals(actualParent))) {
                    throw verificationFailure();
                }
                if (rows.next()) {
                    throw verificationFailure();
                }
                ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                        .resourceType(target.getResourceType())
                        .resourceName(target.getResourceName())
                        .parentPath(normalizedParent(target.getParentPath()))
                        .safeAttributes(Collections.emptyMap())
                        .build();
                if (!resourceMatches(target, source, resource)) {
                    return result(source, target, InfrastructureVerificationStatus.NOT_FOUND,
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND, null, started);
                }
                return result(source, target, InfrastructureVerificationStatus.FOUND, null, resource, started);
            }
        }
    }

    private void listMetadata(
            InfrastructureSource source,
            Instant capturedAt,
            InfrastructureProductType product,
            Connection connection,
            Set<InfrastructureResourceType> requested,
            List<ScannedInfrastructureResource> resources,
            Consumer<InfrastructureScanProgress> progressObserver) throws SQLException {
        // T15：单源扫描预算起点——元数据阶段是耗时主体（连接/会话准备在此之前且很快）
        Instant budgetStarted = clock.instant();
        if (isPostgres(product)) {
            if (requested.contains(InfrastructureResourceType.DATABASE)) {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery(POSTGRES_CURRENT_DATABASE_SQL)) {
                    while (rows.next()) {
                        add(resources, InfrastructureResourceType.DATABASE, rows.getString(1), null);
                    }
                }
            }
            if (requested.contains(InfrastructureResourceType.SCHEMA)) {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery(POSTGRES_SCHEMATA_SQL)) {
                    while (rows.next()) {
                        String schema = rows.getString(1);
                        if (!postgresSystem(schema)) {
                            add(resources, InfrastructureResourceType.SCHEMA, schema, null);
                        }
                    }
                }
            }
            if (requested.contains(InfrastructureResourceType.TABLE)) {
                requireScanBudget(source, budgetStarted);
                addPostgresTables(source, capturedAt, connection, resources, progressObserver);
            }
            backfillDatabaseTableCounts(resources, product);
            return;
        }
        // 2026-11-29：Oracle / SQL Server 方言（与 MySQL/PG 同结构，SQL 与目录表不同）。
        // catalog（DATABASE）= 当前库/Service；schema = owner（Oracle）或 schema（SQL Server）；
        // table = 实际表名。均走权限中立的系统目录（all_tables / sys.tables）。
        if (isOracle(product) || isSqlServer(product)) {
            if (requested.contains(InfrastructureResourceType.DATABASE)) {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery(
                             isOracle(product) ? ORACLE_CURRENT_SCHEMA_SQL
                                     : SQLSERVER_CURRENT_DATABASE_SQL)) {
                    while (rows.next()) {
                        add(resources, InfrastructureResourceType.DATABASE, rows.getString(1), null);
                    }
                }
            }
            if (requested.contains(InfrastructureResourceType.SCHEMA)) {
                try (Statement statement = connection.createStatement();
                     ResultSet rows = statement.executeQuery(
                             isOracle(product) ? ORACLE_SCHEMAS_SQL : SQLSERVER_SCHEMAS_SQL)) {
                    while (rows.next()) {
                        String schema = rows.getString(1);
                        if (schema != null && !schema.trim().isEmpty()) {
                            add(resources, InfrastructureResourceType.SCHEMA, schema.trim(), null);
                        }
                    }
                }
            }
            if (requested.contains(InfrastructureResourceType.TABLE)) {
                requireScanBudget(source, budgetStarted);
                addOwnerTables(source, capturedAt, product, connection, resources, progressObserver);
            }
            backfillDatabaseTableCounts(resources, product);
            return;
        }
        if (requested.contains(InfrastructureResourceType.DATABASE)) {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(MYSQL_SCHEMATA_SQL)) {
                while (rows.next()) {
                    add(resources, InfrastructureResourceType.DATABASE, rows.getString(1), null);
                }
            }
        }
        if (requested.contains(InfrastructureResourceType.TABLE)) {
            requireScanBudget(source, budgetStarted);
            addMysqlTables(source, capturedAt, budgetStarted, connection, resources, progressObserver);
        }
        backfillDatabaseTableCounts(resources, product);
    }

    /**
     * T15 预算检查点：超出单源时长预算即中断。抛出的 SOURCE_PARTIAL 由 scan() 上层
     * 统一收尾为 PARTIAL（已收资源入库）——中断点选择在大结果集 SQL 之间，
     * 单条 SQL 执行中不可中断（由 socketTimeout 看管）。
     */
    private void requireScanBudget(InfrastructureSource source, Instant budgetStarted) {
        long elapsedSeconds = java.time.Duration.between(budgetStarted, clock.instant()).getSeconds();
        if (elapsedSeconds > scanSourceBudgetSeconds) {
            log.warn("[DEEP-SCAN] scan budget exhausted sourceKey={} elapsedSeconds={}",
                    source.getSourceKey(), elapsedSeconds);
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
    }

    /**
     * 2026-09-04 元信息面板（第十六轮）：DATABASE 实时面——实例状态 KV + 库表体量子表。
     * 连接/只读会话/生产观察纪律与 tableMetadata 完全同链（复用同一套辅助方法，
     * 不在 scanner 外重建第二套 JDBC 纪律）。只发元数据 SELECT/SHOW，无任何写语义。
     * detail 包的面板 provider 是 SPI 薄壳，领域逻辑在此。
     */
    static final long PANEL_QUERY_BUDGET_MS = 1500L;
    private static final int PANEL_QUERY_TIMEOUT_SECONDS = 2;
    private static final java.util.concurrent.ScheduledExecutorService PANEL_DEADLINE_WATCHDOG =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "infra-db-panel-watchdog");
                thread.setDaemon(true);
                return thread;
            });

    private static InfrastructureCancelContext.Scope enterPanelQueryBudget() {
        long budgetMs = Math.min(PANEL_QUERY_BUDGET_MS, Math.max(1L, InfrastructureCancelContext.remainingMillis()));
        final InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create(null, budgetMs);
        final InfrastructureCancelContext.Scope scope = InfrastructureCancelContext.enter(token);
        final java.util.concurrent.ScheduledFuture<?> watchdog = PANEL_DEADLINE_WATCHDOG.schedule(
                new Runnable() {
                    @Override
                    public void run() {
                        token.cancel("database panel query exceeded " + PANEL_QUERY_BUDGET_MS + "ms budget");
                    }
                }, budgetMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        return new InfrastructureCancelContext.Scope() {
            @Override
            public void close() {
                watchdog.cancel(false);
                scope.close();
            }
        };
    }

    private static InfrastructureCancelContext.Scope bindPanelStatement(Statement statement) {
        InfrastructureCancelContext.applyQueryTimeout(statement, PANEL_QUERY_TIMEOUT_SECONDS);
        return InfrastructureCancelContext.registerStatement(statement);
    }

    public InfrastructureResourcePanelVO databaseDetailPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.DATABASE
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (InfrastructureCancelContext.Scope panelBudget = enterPanelQueryBudget();
                 Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);
                if (isOracle(source.getProductType())) {
                    return oracleDatabasePanels(source, target, connection);
                }
                if (isSqlServer(source.getProductType())) {
                    return sqlServerDatabasePanels(source, target, connection);
                }
                return isPostgres(source.getProductType())
                        ? postgresDatabasePanels(source, target, connection)
                        : mysqlDatabasePanels(source, target, connection);
            } catch (SQLException exception) {
                log.warn("[DB-PANEL] query failed product={} database={} reason={}",
                        source.getProductType(), target.getResourceName(),
                        exception.getMessage());
                throw new InfrastructureCatalogException(connectionFailureCode(exception));
            }
        });
    }

    /**
     * 2026-09-05 元信息面板（第二十五轮）：TABLE 实时面——行数/引擎/字符集/体量 +
     * 索引子表。与 databaseDetailPanels 同链（只读会话/生产观察纪律复用）；
     * definition（列结构/DDL）不在面板重复——面板聚焦实时统计。
     */
    public InfrastructureResourcePanelVO tableDetailPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.TABLE
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (InfrastructureCancelContext.Scope panelBudget = enterPanelQueryBudget();
                 Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);
                if (isOracle(source.getProductType())) {
                    return oracleTablePanels(source, target, connection);
                }
                if (isSqlServer(source.getProductType())) {
                    return sqlServerTablePanels(source, target, connection);
                }
                return isPostgres(source.getProductType())
                        ? postgresTablePanels(source, target, connection)
                        : mysqlTablePanels(source, target, connection);
            } catch (SQLException exception) {
                log.warn("[DB-TABLE-PANEL] query failed product={} table={} reason={}",
                        source.getProductType(), target.getResourceName(),
                        exception.getMessage());
                throw new InfrastructureCatalogException(connectionFailureCode(exception));
            }
        });
    }

    /**
     * 2026-11-21 波9 W-J3：SCHEMA 实时面（PG 系专属——MySQL 系无 SCHEMA 资源类型）。
     * 该 schema 下的表清单+计数（复用 TABLE 面板同款 pg_stat_user_tables 数据面与
     * 连接/只读会话/生产观察纪律）。只发元数据 SELECT，无任何写语义。
     */
    public InfrastructureResourcePanelVO schemaDetailPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        boolean schemaCapable = isPostgres(source.getProductType())
                || isOracle(source.getProductType())
                || isSqlServer(source.getProductType());
        if (target.getResourceType() != InfrastructureResourceType.SCHEMA
                || !schemaCapable
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (InfrastructureCancelContext.Scope panelBudget = enterPanelQueryBudget();
                 Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);
                if (isOracle(source.getProductType())) {
                    return oracleSchemaPanels(source, target, connection);
                }
                if (isSqlServer(source.getProductType())) {
                    return sqlServerSchemaPanels(source, target, connection);
                }
                return postgresSchemaPanels(source, target, connection);
            } catch (SQLException exception) {
                log.warn("[DB-SCHEMA-PANEL] query failed product={} schema={} reason={}",
                        source.getProductType(), target.getResourceName(),
                        exception.getMessage());
                throw new InfrastructureCatalogException(connectionFailureCode(exception));
            }
        });
    }

    /**
     * 2026-11-21 波9 W-J3：INSTANCE 实时面（实例级 KV）——版本/连接数等现成低成本
     * 查询（MySQL 系 SHOW GLOBAL STATUS + VERSION()；PG 系 pg_stat_database +
     * server_version，与 DATABASE 面板「实例状态」节同源同款）。与 DATABASE 面板的
     * 分工：DATABASE 讲「这 个库」，INSTANCE 讲「这台实例」——后者不含库维度子表。
     */
    public InfrastructureResourcePanelVO instanceDetailPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.INSTANCE
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (InfrastructureCancelContext.Scope panelBudget = enterPanelQueryBudget();
                 Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);
                if (isOracle(source.getProductType())) {
                    return oracleInstancePanels(source, target, connection);
                }
                if (isSqlServer(source.getProductType())) {
                    return sqlServerInstancePanels(source, target, connection);
                }
                return isPostgres(source.getProductType())
                        ? postgresInstancePanels(source, target, connection)
                        : mysqlInstancePanels(source, target, connection);
            } catch (SQLException exception) {
                log.warn("[DB-INSTANCE-PANEL] query failed product={} instance={} reason={}",
                        source.getProductType(), target.getResourceName(),
                        exception.getMessage());
                throw new InfrastructureCatalogException(connectionFailureCode(exception));
            }
        });
    }

    /** PG SCHEMA 面板：概览 KV（表数/行数/体量）+ 表体量子表（与库面板同款数据面收窄到 schema）。 */
    private InfrastructureResourcePanelVO postgresSchemaPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        String schema = target.getResourceName();
        long tableCount = 0;
        long rowEstimate = 0;
        long totalBytes = 0;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT count(1), coalesce(sum(n_live_tup), 0), "
                        + "coalesce(sum(pg_total_relation_size(quote_ident(schemaname) || '.' || quote_ident(relname))), 0) "
                        + "FROM pg_stat_user_tables WHERE schemaname = ?");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            statement.setString(1, schema);
            try (ResultSet rs = statement.executeQuery()) {
                if (rs.next()) {
                    tableCount = rs.getLong(1);
                    rowEstimate = rs.getLong(2);
                    totalBytes = rs.getLong(3);
                }
            }
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "Schema", schema);
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "表数量", String.valueOf(tableCount), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "行数（估算）", PanelTextFormats.formatCount(String.valueOf(rowEstimate)),
                "统计器估算值（n_live_tup），非精确 COUNT",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "总体量（含索引）", PanelTextFormats.formatBytes(totalBytes), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "Schema 概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        // 表体量子表（体量降序；与 postgresDatabasePanels 库表体量子表同款查询按 schema 收窄）
        List<List<String>> rows = new ArrayList<>();
        boolean truncated = false;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT relname, n_live_tup, "
                        + "pg_total_relation_size(quote_ident(schemaname) || '.' || quote_ident(relname)) "
                        + "FROM pg_stat_user_tables WHERE schemaname = ? "
                        + "ORDER BY pg_total_relation_size(quote_ident(schemaname) || '.' || quote_ident(relname)) "
                        + "DESC LIMIT 21");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            statement.setString(1, schema);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    if (rows.size() >= PANEL_TABLE_ROWS) {
                        truncated = true;
                        break;
                    }
                    rows.add(Arrays.asList(
                            rs.getString(1),
                            nullableCount(rs.getString(2)),
                            PanelTextFormats.formatBytes(rs.getLong(3))));
                }
            }
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("表名", "行数(估算)", "总大小(含索引)"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_SCHEMA", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** MySQL 实例面板：SHOW GLOBAL STATUS 精选 + VERSION()（与 mysqlDatabasePanels 实例状态节同款查询）。 */
    private InfrastructureResourcePanelVO mysqlInstancePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        Map<String, String> status = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SHOW GLOBAL STATUS WHERE Variable_name IN "
                        + "('Threads_connected','Connections','Max_used_connections',"
                        + "'Questions','Slow_queries','Uptime')");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    status.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        String version = null;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery("SELECT VERSION()")) {
            if (rs.next()) {
                version = rs.getString(1);
            }
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "实例", target.getResourceName());
        panelEntry(entries, "数据库版本", version);
        panelEntry(entries, "运行天数", uptimeDays(status.get("Uptime")));
        panelEntry(entries, "当前连接数", status.get("Threads_connected"));
        panelEntry(entries, "峰值连接数", status.get("Max_used_connections"));
        panelEntry(entries, "累计查询数", PanelTextFormats.formatCount(status.get("Questions")));
        panelEntry(entries, "慢查询累计", PanelTextFormats.formatCount(status.get("Slow_queries")));
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "status", "实例状态", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "DATABASE_INSTANCE", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** PG 实例面板：pg_stat_database 实例汇聚行 + server_version（与 postgresDatabasePanels 同款查询）。 */
    private InfrastructureResourcePanelVO postgresInstancePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        long hitBlocks = 0;
        long readBlocks = 0;
        long commitCount = 0;
        long rollbackCount = 0;
        int backends = 0;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery(
                     "SELECT numbackends, xact_commit, xact_rollback, blks_hit, blks_read "
                             + "FROM pg_stat_database WHERE datname = current_database()")) {
            if (rs.next()) {
                backends = rs.getInt(1);
                commitCount = rs.getLong(2);
                rollbackCount = rs.getLong(3);
                hitBlocks = rs.getLong(4);
                readBlocks = rs.getLong(5);
            }
        }
        String version = null;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery("SHOW server_version")) {
            if (rs.next()) {
                version = rs.getString(1);
            }
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "实例", target.getResourceName());
        panelEntry(entries, "数据库版本", version);
        panelEntry(entries, "当前后端连接", String.valueOf(backends));
        panelEntry(entries, "累计事务提交", String.valueOf(commitCount));
        panelEntry(entries, "累计事务回滚", String.valueOf(rollbackCount));
        long totalBlocks = hitBlocks + readBlocks;
        if (totalBlocks > 0) {
            panelEntry(entries, "缓冲命中率", String.format(java.util.Locale.ROOT, "%.1f%%",
                    hitBlocks * 100.0 / totalBlocks));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "status", "实例状态", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        return new InfrastructureResourcePanelVO(
                "DATABASE_INSTANCE_PG", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    // ── 2026-11-29 2.0.370：Oracle / SQL Server 方言实时面 ─────────────────────
    //
    // 产线验收发现：ORACLE/SQLSERVER 的 INSTANCE 抽屉返回 panelKind=null/sections=0
    // （有行、无内容）——provider 支持集未含这两种产品，scanner 也只有 MySQL/PG 分支。
    // 本块补齐 INSTANCE/DATABASE/SCHEMA/TABLE 四类实时面。逐条查询走 panelRow 容错：
    // v$*/sys.dm_* 视图在只读账号缺少授权时对应条目如实降级为「— + 所需权限」，
    // 不让单个无权限视图拖垮整个面板（口径同「空要有证据」）。

    /** 单行只读查询（失败或无行返回 null）：面板逐条降级，不抛错。 */
    private static List<String> panelRow(Connection connection, String sql, String... params) {
        List<List<String>> rows = panelRows(connection, sql, 1, params);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 有界只读查询（失败返回已取到的行/空集）：列按 1..n 顺序取字符串。 */
    private static List<List<String>> panelRows(Connection connection, String sql,
                                                int maxRows, String... params) {
        List<List<String>> rows = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            for (int i = 0; i < params.length; i++) {
                statement.setString(i + 1, params[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                int columns = rs.getMetaData().getColumnCount();
                while (rows.size() < maxRows && rs.next()) {
                    List<String> row = new ArrayList<>(columns);
                    for (int i = 1; i <= columns; i++) {
                        row.add(rs.getString(i));
                    }
                    rows.add(row);
                }
            }
        } catch (SQLException failure) {
            return rows;
        } catch (RuntimeException failure) {
            // 驱动在无权限视图上抛运行时异常（非 SQLException）同样逐条降级——
            // 面板是观察面，不能因单条查询把整抽屉打成 500。
            return rows;
        }
        return rows;
    }

    private static InfrastructureResourcePanelVO.Section kvSection(
            String key, String title, List<InfrastructureResourcePanelVO.Entry> entries) {
        return new InfrastructureResourcePanelVO.Section(
                key, title, InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null);
    }

    /** 有值如实、无值「—」并给出为什么（权限/未收集），不静默跳行。 */
    private static void panelEntryOrDash(
            List<InfrastructureResourcePanelVO.Entry> entries, String label,
            String value, String hint) {
        if (value == null || value.trim().isEmpty()) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    label, "—", hint, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, hint, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    /** 字节串 → 可读体量（非法/空回「—」，面板不因统计值异常整块失败）。 */
    private static String panelBytes(String bytes) {
        if (bytes == null || !bytes.trim().matches("\\d+")) {
            return "—";
        }
        return PanelTextFormats.formatBytes(Long.parseLong(bytes.trim()));
    }

    /** Oracle 数据块估算体量（ALL_TABLES.BLOCKS × 8K，Oracle 默认块大小）。 */
    private static String oracleBlocks(String blocks) {
        if (blocks == null || !blocks.trim().matches("\\d+")) {
            return "—";
        }
        return PanelTextFormats.formatBytes(Long.parseLong(blocks.trim()) * 8192L);
    }

    /** Oracle 实例面板：版本/库/实例名/主机 + v$instance 状态 + 会话数（v$ 缺授权时降级）。 */
    private InfrastructureResourcePanelVO oracleInstancePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "实例", target.getResourceName());
        List<String> version = panelRow(connection,
                "SELECT version FROM product_component_version "
                        + "WHERE product LIKE 'Oracle%' AND ROWNUM = 1");
        panelEntryOrDash(entries, "数据库版本", version == null ? null : version.get(0), null);
        List<String> env = panelRow(connection,
                "SELECT SYS_CONTEXT('USERENV','DB_NAME'), SYS_CONTEXT('USERENV','INSTANCE_NAME'), "
                        + "SYS_CONTEXT('USERENV','SERVER_HOST') FROM dual");
        if (env != null) {
            panelEntry(entries, "数据库", env.get(0));
            panelEntry(entries, "实例名", env.get(1));
            panelEntry(entries, "主机", env.get(2));
        }
        List<String> instance = panelRow(connection,
                "SELECT status, TO_CHAR(startup_time,'YYYY-MM-DD HH24:MI:SS') FROM v$instance");
        panelEntryOrDash(entries, "运行状态", instance == null ? null : instance.get(0),
                "需只读账号具备 v$instance SELECT 权限");
        panelEntry(entries, "启动时间", instance == null ? null : instance.get(1));
        List<String> sessions = panelRow(connection, "SELECT COUNT(*) FROM v$session");
        panelEntryOrDash(entries, "当前会话数", sessions == null ? null : sessions.get(0),
                "需只读账号具备 v$session SELECT 权限");
        return new InfrastructureResourcePanelVO(
                "DATABASE_INSTANCE_ORA", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                Collections.singletonList(kvSection("status", "实例状态", entries)));
    }

    /** Oracle 库/Schema 面板：属主维度表清单 + 体量估算（ALL_TABLES，权限中立）。 */
    private InfrastructureResourcePanelVO oracleDatabasePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String database = target.getResourceName();
        List<InfrastructureResourcePanelVO.Entry> status = new ArrayList<>();
        panelEntry(status, "数据库", database);
        List<String> env = panelRow(connection,
                "SELECT SYS_CONTEXT('USERENV','SERVICE_NAME'), SYS_CONTEXT('USERENV','DB_NAME') FROM dual");
        if (env != null) {
            panelEntry(status, "服务名", env.get(0));
            panelEntry(status, "数据库名", env.get(1));
        }
        List<InfrastructureResourcePanelVO.Entry> summary = new ArrayList<>();
        List<String> totals = panelRow(connection,
                "SELECT COUNT(*), COUNT(DISTINCT owner), NVL(SUM(num_rows),0), NVL(SUM(blocks),0) "
                        + "FROM all_tables");
        if (totals != null) {
            summary.add(new InfrastructureResourcePanelVO.Entry(
                    "表数量", totals.get(0), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            summary.add(new InfrastructureResourcePanelVO.Entry(
                    "属主数量", totals.get(1), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            summary.add(new InfrastructureResourcePanelVO.Entry(
                    "行数（估算）", nullableCount(totals.get(2)),
                    "ALL_TABLES.NUM_ROWS 统计器估算值", InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            summary.add(new InfrastructureResourcePanelVO.Entry(
                    "体量（估算）", oracleBlocks(totals.get(3)),
                    "按 8K 数据块（ALL_TABLES.BLOCKS）估算", InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<List<String>> rows = new ArrayList<>();
        List<List<String>> fetched = panelRows(connection,
                "SELECT owner, table_name, NVL(num_rows,0), NVL(blocks,0) FROM all_tables "
                        + "ORDER BY blocks DESC NULLS LAST", PANEL_TABLE_ROWS + 1);
        boolean truncated = fetched.size() > PANEL_TABLE_ROWS;
        for (List<String> row : fetched) {
            if (rows.size() >= PANEL_TABLE_ROWS) {
                break;
            }
            rows.add(Arrays.asList(row.get(0), row.get(1),
                    nullableCount(row.get(2)), oracleBlocks(row.get(3))));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(kvSection("status", "库概览", status));
        sections.add(kvSection("summary", "库汇总", summary));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "属主表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("属主", "表名", "行数(估算)", "体量(估算)"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_PANEL_ORA", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** Oracle Schema（属主）面板：该属主下表的计数/体量与明细。 */
    private InfrastructureResourcePanelVO oracleSchemaPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String owner = target.getResourceName();
        List<InfrastructureResourcePanelVO.Entry> overview = new ArrayList<>();
        panelEntry(overview, "属主（Schema）", owner);
        List<String> totals = panelRow(connection,
                "SELECT COUNT(*), NVL(SUM(num_rows),0), NVL(SUM(blocks),0) "
                        + "FROM all_tables WHERE owner = ?", owner);
        if (totals != null) {
            overview.add(new InfrastructureResourcePanelVO.Entry(
                    "表数量", totals.get(0), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            overview.add(new InfrastructureResourcePanelVO.Entry(
                    "行数（估算）", nullableCount(totals.get(1)),
                    "ALL_TABLES.NUM_ROWS 统计器估算值", InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            overview.add(new InfrastructureResourcePanelVO.Entry(
                    "体量（估算）", oracleBlocks(totals.get(2)),
                    "按 8K 数据块估算", InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<List<String>> rows = new ArrayList<>();
        List<List<String>> fetched = panelRows(connection,
                "SELECT table_name, NVL(num_rows,0), NVL(blocks,0) FROM all_tables "
                        + "WHERE owner = ? ORDER BY blocks DESC NULLS LAST",
                PANEL_TABLE_ROWS + 1, owner);
        boolean truncated = fetched.size() > PANEL_TABLE_ROWS;
        for (List<String> row : fetched) {
            if (rows.size() >= PANEL_TABLE_ROWS) {
                break;
            }
            rows.add(Arrays.asList(row.get(0),
                    nullableCount(row.get(1)), oracleBlocks(row.get(2))));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(kvSection("overview", "Schema 概览", overview));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, Arrays.asList("表名", "行数(估算)", "体量(估算)"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_SCHEMA_ORA", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** Oracle 表面板：行数/块/平均行长/表空间/统计时间 + 列数/索引数（ALL_TABLES 口径）。 */
    private InfrastructureResourcePanelVO oracleTablePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String table = target.getResourceName();
        String owner = parent(target);
        List<String> meta = panelRow(connection,
                "SELECT NVL(num_rows,0), NVL(blocks,0), NVL(avg_row_len,0), tablespace_name, "
                        + "TO_CHAR(last_analyzed,'YYYY-MM-DD HH24:MI:SS') FROM all_tables "
                        + "WHERE owner = ? AND table_name = ?", owner, table);
        if (meta == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "表", table);
        panelEntry(entries, "所属属主", owner.isEmpty() ? null : owner);
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "行数（估算）", nullableCount(meta.get(0)),
                "ALL_TABLES.NUM_ROWS 统计器估算值（非精确 COUNT）",
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        entries.add(new InfrastructureResourcePanelVO.Entry(
                "体量（估算）", oracleBlocks(meta.get(1)),
                "按 8K 数据块估算", InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        panelEntryOrDash(entries, "平均行长",
                meta.get(2) == null ? null : meta.get(2) + " B", null);
        panelEntry(entries, "表空间", meta.get(3));
        panelEntryOrDash(entries, "最后统计时间", meta.get(4), "未收集统计信息（DBMS_STATS）");
        List<String> columns = panelRow(connection,
                "SELECT COUNT(*) FROM all_tab_columns WHERE owner = ? AND table_name = ?",
                owner, table);
        panelEntry(entries, "列数", columns == null ? null : columns.get(0));
        List<String> indexes = panelRow(connection,
                "SELECT COUNT(*) FROM all_indexes WHERE table_owner = ? AND table_name = ?",
                owner, table);
        panelEntryOrDash(entries, "索引数", indexes == null ? null : indexes.get(0),
                "需 ALL_INDEXES 可见性（按当前账号权限过滤）");
        return new InfrastructureResourcePanelVO(
                "DATABASE_TABLE_ORA", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                Collections.singletonList(kvSection("status", "表状态", entries)));
    }

    /** SQL Server 实例面板：SERVERPROPERTY 身份 + 会话/库计数（sys.dm_* 缺授权时降级）。 */
    private InfrastructureResourcePanelVO sqlServerInstancePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "实例", target.getResourceName());
        List<String> identity = panelRow(connection,
                "SELECT CONVERT(varchar(128), SERVERPROPERTY('ServerName')), "
                        + "CONVERT(varchar(64), SERVERPROPERTY('ProductVersion')), "
                        + "CONVERT(varchar(128), SERVERPROPERTY('Edition'))");
        if (identity != null) {
            panelEntry(entries, "服务器名", identity.get(0));
            panelEntry(entries, "数据库版本", identity.get(1));
            panelEntry(entries, "版本类型", identity.get(2));
        }
        List<String> sessions = panelRow(connection, "SELECT COUNT(*) FROM sys.dm_exec_sessions");
        panelEntryOrDash(entries, "当前会话数", sessions == null ? null : sessions.get(0),
                "需 VIEW SERVER STATE 权限");
        List<String> databases = panelRow(connection, "SELECT COUNT(*) FROM sys.databases");
        panelEntry(entries, "数据库数", databases == null ? null : databases.get(0));
        List<String> uptime = panelRow(connection,
                "SELECT DATEDIFF(SECOND, sqlserver_start_time, GETDATE()) FROM sys.dm_os_sys_info");
        panelEntryOrDash(entries, "运行天数",
                uptime == null ? null : uptimeDays(uptime.get(0)),
                "需 VIEW SERVER STATE 权限");
        return new InfrastructureResourcePanelVO(
                "DATABASE_INSTANCE_MSSQL", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                Collections.singletonList(kvSection("status", "实例状态", entries)));
    }

    /** SQL Server 库面板：sys.databases 身份 + 文件体量 + 当前库表体量（连接库≠目标库时如实说明）。 */
    private InfrastructureResourcePanelVO sqlServerDatabasePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String database = target.getResourceName();
        List<String> meta = panelRow(connection,
                "SELECT state_desc, recovery_model_desc, collation_name, "
                        + "CONVERT(varchar(19), create_date, 120) FROM sys.databases WHERE name = ?",
                database);
        if (meta == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> status = new ArrayList<>();
        panelEntry(status, "数据库", database);
        panelEntry(status, "状态", meta.get(0));
        panelEntry(status, "恢复模式", meta.get(1));
        panelEntry(status, "排序规则", meta.get(2));
        panelEntry(status, "创建时间", meta.get(3));
        List<InfrastructureResourcePanelVO.Entry> summary = new ArrayList<>();
        List<String> bytes = panelRow(connection,
                "SELECT SUM(CAST(size AS BIGINT)) * 8 FROM sys.master_files WHERE database_id = DB_ID(?)",
                database);
        panelEntryOrDash(summary, "文件总大小",
                bytes == null ? null : panelBytes(bytes.get(0)),
                "需对 sys.master_files 可见");
        List<String> current = panelRow(connection, "SELECT DB_NAME()");
        boolean sameDatabase = current != null && current.get(0) != null
                && current.get(0).equalsIgnoreCase(database);
        String note = null;
        boolean truncated = false;
        List<List<String>> rows = new ArrayList<>();
        if (sameDatabase) {
            List<String> tables = panelRow(connection, "SELECT COUNT(*) FROM sys.tables");
            panelEntry(summary, "表数量", tables == null ? null : tables.get(0));
            List<String> rowEstimate = panelRow(connection,
                    "SELECT SUM(CAST(rows AS BIGINT)) FROM sys.dm_db_partition_stats "
                            + "WHERE index_id IN (0,1)");
            panelEntryOrDash(summary, "行数（估算）",
                    rowEstimate == null ? null : nullableCount(rowEstimate.get(0)),
                    "需 VIEW DATABASE STATE 权限");
            List<List<String>> fetched = panelRows(connection,
                    "SELECT s.name, t.name, SUM(CAST(p.rows AS BIGINT)), "
                            + "SUM(CAST(p.used_page_count AS BIGINT)) * 8 "
                            + "FROM sys.tables t JOIN sys.schemas s ON t.schema_id = s.schema_id "
                            + "LEFT JOIN sys.dm_db_partition_stats p "
                            + "ON p.object_id = t.object_id AND p.index_id IN (0,1) "
                            + "GROUP BY s.name, t.name "
                            + "ORDER BY SUM(CAST(p.used_page_count AS BIGINT)) DESC",
                    PANEL_TABLE_ROWS + 1);
            truncated = fetched.size() > PANEL_TABLE_ROWS;
            for (List<String> row : fetched) {
                if (rows.size() >= PANEL_TABLE_ROWS) {
                    break;
                }
                rows.add(Arrays.asList(row.get(0), row.get(1),
                        nullableCount(row.get(2)), panelBytes(row.get(3))));
            }
        } else {
            note = "连接的当前库=" + (current == null ? "未知" : current.get(0))
                    + "，与目标库不同——表级统计需连接目标库（如实边界）";
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(kvSection("status", "库概览", status));
        sections.add(kvSection("summary", "库汇总", summary));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "库表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, Arrays.asList("架构", "表名", "行数(估算)", "体量"),
                rows, note != null ? note : tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_PANEL_MSSQL", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** SQL Server Schema 面板：该架构下表的计数/体量与明细（sys.dm_db_partition_stats 口径）。 */
    private InfrastructureResourcePanelVO sqlServerSchemaPanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String schema = target.getResourceName();
        List<InfrastructureResourcePanelVO.Entry> overview = new ArrayList<>();
        panelEntry(overview, "架构（Schema）", schema);
        List<String> totals = panelRow(connection,
                "SELECT COUNT(*), SUM(CAST(p.rows AS BIGINT)) "
                        + "FROM sys.tables t JOIN sys.schemas s ON t.schema_id = s.schema_id "
                        + "LEFT JOIN sys.dm_db_partition_stats p "
                        + "ON p.object_id = t.object_id AND p.index_id IN (0,1) "
                        + "WHERE s.name = ?", schema);
        if (totals != null) {
            overview.add(new InfrastructureResourcePanelVO.Entry(
                    "表数量", totals.get(0), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            overview.add(new InfrastructureResourcePanelVO.Entry(
                    "行数（估算）", nullableCount(totals.get(1)),
                    "需 VIEW DATABASE STATE 权限（sys.dm_db_partition_stats）",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<List<String>> rows = new ArrayList<>();
        List<List<String>> fetched = panelRows(connection,
                "SELECT t.name, SUM(CAST(p.rows AS BIGINT)), "
                        + "SUM(CAST(p.used_page_count AS BIGINT)) * 8 "
                        + "FROM sys.tables t JOIN sys.schemas s ON t.schema_id = s.schema_id "
                        + "LEFT JOIN sys.dm_db_partition_stats p "
                        + "ON p.object_id = t.object_id AND p.index_id IN (0,1) "
                        + "WHERE s.name = ? GROUP BY t.name "
                        + "ORDER BY SUM(CAST(p.used_page_count AS BIGINT)) DESC",
                PANEL_TABLE_ROWS + 1, schema);
        boolean truncated = fetched.size() > PANEL_TABLE_ROWS;
        for (List<String> row : fetched) {
            if (rows.size() >= PANEL_TABLE_ROWS) {
                break;
            }
            rows.add(Arrays.asList(row.get(0), nullableCount(row.get(1)), panelBytes(row.get(2))));
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(kvSection("overview", "Schema 概览", overview));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, Arrays.asList("表名", "行数(估算)", "体量"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_SCHEMA_MSSQL", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    /** SQL Server 表面板：行数/体量 + 列数/索引数（OBJECT_ID 解析 schema.table）。 */
    private InfrastructureResourcePanelVO sqlServerTablePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) {
        String table = target.getResourceName();
        String schema = parent(target);
        List<String> exists = panelRow(connection,
                "SELECT COUNT(*) FROM sys.objects o JOIN sys.schemas s ON o.schema_id = s.schema_id "
                        + "WHERE s.name = ? AND o.name = ? AND o.type IN ('U')", schema, table);
        if (exists == null || exists.get(0) == null || "0".equals(exists.get(0).trim())) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "表", table);
        panelEntry(entries, "所属架构", schema.isEmpty() ? null : schema);
        List<String> stats = panelRow(connection,
                "SELECT SUM(CAST(p.rows AS BIGINT)), "
                        + "SUM(CAST(p.used_page_count AS BIGINT)) * 8, "
                        + "SUM(CAST(p.reserved_page_count AS BIGINT)) * 8 "
                        + "FROM sys.dm_db_partition_stats p "
                        + "JOIN sys.objects o ON p.object_id = o.object_id "
                        + "JOIN sys.schemas s ON o.schema_id = s.schema_id "
                        + "WHERE s.name = ? AND o.name = ? AND p.index_id IN (0,1)",
                schema, table);
        if (stats == null) {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "行数（估算）", "—", "需 VIEW DATABASE STATE 权限",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        } else {
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "行数（估算）", nullableCount(stats.get(0)),
                    "sys.dm_db_partition_stats 分区行合计（非精确 COUNT）",
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "数据体量", panelBytes(stats.get(1)), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
            entries.add(new InfrastructureResourcePanelVO.Entry(
                    "预留体量", panelBytes(stats.get(2)), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        List<String> columns = panelRow(connection,
                "SELECT COUNT(*) FROM sys.columns "
                        + "WHERE object_id = OBJECT_ID(QUOTENAME(?) + '.' + QUOTENAME(?))",
                schema, table);
        panelEntryOrDash(entries, "列数", columns == null ? null : columns.get(0),
                "需对 sys.columns 可见");
        List<String> indexes = panelRow(connection,
                "SELECT COUNT(*) FROM sys.indexes "
                        + "WHERE object_id = OBJECT_ID(QUOTENAME(?) + '.' + QUOTENAME(?))",
                schema, table);
        panelEntryOrDash(entries, "索引数", indexes == null ? null : indexes.get(0),
                "需对 sys.indexes 可见");
        return new InfrastructureResourcePanelVO(
                "DATABASE_TABLE_MSSQL", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                Collections.singletonList(kvSection("status", "表状态", entries)));
    }

    private InfrastructureResourcePanelVO mysqlTablePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "表", target.getResourceName());
        panelEntry(entries, "所在库", parent(target));
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT TABLE_ROWS, DATA_LENGTH, INDEX_LENGTH, ENGINE, TABLE_COLLATION, "
                        + "CREATE_TIME, UPDATE_TIME, TABLE_COMMENT "
                        + "FROM information_schema.TABLES "
                        + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            bindTable(statement, target);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                }
                String rows = rs.getString(1);
                long dataBytes = rs.getLong(2);
                long indexBytes = rs.getLong(3);
                if (rows != null && rows.matches("\\d+")) {
                    entries.add(new InfrastructureResourcePanelVO.Entry(
                            "行数", PanelTextFormats.formatCount(rows),
                            "存储引擎统计估算值（InnoDB 非精确 COUNT，以 COUNT(*) 为准）",
                            InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                }
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "数据大小", PanelTextFormats.formatBytes(dataBytes), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "索引大小", PanelTextFormats.formatBytes(indexBytes), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "总大小", PanelTextFormats.formatBytes(dataBytes + indexBytes), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                panelEntry(entries, "引擎", rs.getString(4));
                panelEntry(entries, "排序规则", rs.getString(5));
                panelEntry(entries, "建表时间", rs.getString(6));
                panelEntry(entries, "最近更新时间", rs.getString(7));
                panelEntry(entries, "表注释", rs.getString(8));
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "表概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(mysqlTableIndexesSection(connection, target));
        return new InfrastructureResourcePanelVO(
                "DATABASE_TABLE", System.currentTimeMillis(), 60, sections);
    }

    /** MySQL 索引子表：复用 MYSQL_TABLE_INDEXES_SQL（PRIMARY 优先），列串+前缀长度。 */
    private InfrastructureResourcePanelVO.Section mysqlTableIndexesSection(
            Connection connection,
            InfrastructureVerificationTarget target) throws SQLException {
        Map<String, String> typeByIndex = new LinkedHashMap<>();
        Map<String, StringBuilder> columnsByIndex = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(MYSQL_TABLE_INDEXES_SQL);
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            bindTable(statement, target);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    boolean nonUnique = "1".equals(rs.getString(2));
                    String column = rs.getString(4);
                    String subPart = rs.getString(5);
                    if (subPart != null && subPart.matches("\\d+")) {
                        column += "(" + subPart + ")";
                    }
                    appendIndexColumn(columnsByIndex, name, column);
                    typeByIndex.putIfAbsent(name, "PRIMARY".equalsIgnoreCase(name)
                            ? "主键" : nonUnique ? "普通索引" : "唯一索引");
                }
            }
        }
        return indexesSection(typeByIndex, columnsByIndex);
    }

    private InfrastructureResourcePanelVO postgresTablePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "表", target.getResourceName());
        panelEntry(entries, "所在 Schema", parent(target));
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT c.reltuples::bigint, pg_total_relation_size(c.oid), "
                        + "pg_indexes_size(c.oid), c.relkind, "
                        + "obj_description(c.oid, 'pg_class') "
                        + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                        + "WHERE n.nspname = ? AND c.relname = ?");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            bindTable(statement, target);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                }
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "行数", PanelTextFormats.formatCount(rs.getString(1)),
                        "ANALYZE 统计估算值（非精确 COUNT）",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                long totalBytes = rs.getLong(2);
                long indexBytes = rs.getLong(3);
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "总大小", PanelTextFormats.formatBytes(totalBytes), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "索引大小", PanelTextFormats.formatBytes(indexBytes), null,
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                entries.add(new InfrastructureResourcePanelVO.Entry(
                        "数据大小", PanelTextFormats.formatBytes(totalBytes - indexBytes),
                        "总大小含 TOAST，减索引为近似数据体量",
                        InfrastructureResourcePanelVO.EntryState.NEUTRAL));
                panelEntry(entries, "表类型", postgresTableKind(rs.getString(4)));
                panelEntry(entries, "表注释", rs.getString(5));
            }
        }
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "表概览", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        sections.add(postgresTableIndexesSection(connection, target));
        return new InfrastructureResourcePanelVO(
                "DATABASE_TABLE", System.currentTimeMillis(), 60, sections);
    }

    /** PG 索引子表：复用 POSTGRES_TABLE_INDEXES_SQL（主键优先序在 SQL 内）。 */
    private InfrastructureResourcePanelVO.Section postgresTableIndexesSection(
            Connection connection,
            InfrastructureVerificationTarget target) throws SQLException {
        Map<String, String> typeByIndex = new LinkedHashMap<>();
        Map<String, StringBuilder> columnsByIndex = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(POSTGRES_TABLE_INDEXES_SQL);
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            bindTable(statement, target);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    boolean primary = Boolean.parseBoolean(rs.getString(2));
                    boolean unique = Boolean.parseBoolean(rs.getString(3));
                    String column = rs.getString(5);
                    appendIndexColumn(columnsByIndex, name, column);
                    typeByIndex.putIfAbsent(name, primary
                            ? "主键" : unique ? "唯一索引" : "普通索引");
                }
            }
        }
        return indexesSection(typeByIndex, columnsByIndex);
    }

    /** 列串追加（computeIfAbsent 后 containsKey 恒真，首列逗号要用先查后加分隔）。 */
    private static void appendIndexColumn(
            Map<String, StringBuilder> columnsByIndex, String name, String column) {
        StringBuilder builder = columnsByIndex.get(name);
        if (builder == null) {
            builder = new StringBuilder();
            columnsByIndex.put(name, builder);
        } else {
            builder.append(',');
        }
        builder.append(column);
    }

    /** 索引子表公共组装：索引/类型/列（列串已含前缀长度标注），空集如实留白。 */
    private static InfrastructureResourcePanelVO.Section indexesSection(
            Map<String, String> typeByIndex,
            Map<String, StringBuilder> columnsByIndex) {
        List<List<String>> table = new ArrayList<>();
        for (Map.Entry<String, String> type : typeByIndex.entrySet()) {
            table.add(java.util.Arrays.asList(
                    type.getKey(),
                    type.getValue(),
                    columnsByIndex.getOrDefault(type.getKey(), new StringBuilder()).toString()));
        }
        return new InfrastructureResourcePanelVO.Section(
                "indexes", "索引",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                java.util.Arrays.asList("索引", "类型", "列"),
                table, table.isEmpty() ? "无索引" : null);
    }

    private static String postgresTableKind(String relkind) {
        if ("r".equals(relkind)) {
            return "普通表";
        }
        if ("p".equals(relkind)) {
            return "分区父表";
        }
        return relkind;
    }

    private InfrastructureResourcePanelVO mysqlDatabasePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        String database = target.getResourceName();
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        // 实例状态：SHOW GLOBAL STATUS 精选 + VERSION()（实例级口径）
        Map<String, String> status = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SHOW GLOBAL STATUS WHERE Variable_name IN "
                        + "('Threads_connected','Connections','Max_used_connections',"
                        + "'Questions','Slow_queries','Uptime')")) {
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    status.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "数据库", database);
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT VERSION()")) {
            if (rs.next()) {
                panelEntry(entries, "数据库版本", rs.getString(1));
            }
        }
        panelEntry(entries, "运行天数", uptimeDays(status.get("Uptime")));
        panelEntry(entries, "当前连接数", status.get("Threads_connected"));
        panelEntry(entries, "峰值连接数", status.get("Max_used_connections"));
        panelEntry(entries, "累计查询数", PanelTextFormats.formatCount(status.get("Questions")));
        panelEntry(entries, "慢查询累计", PanelTextFormats.formatCount(status.get("Slow_queries")));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "status", "实例状态", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        // 库汇总：表数量/数据体量/索引体量（一次聚合）
        long tableCount;
        long dataBytes;
        long indexBytes;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT COUNT(1), COALESCE(SUM(data_length),0), COALESCE(SUM(index_length),0) "
                        + "FROM information_schema.tables WHERE table_schema = ?");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            statement.setString(1, database);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new InfrastructureCatalogException(
                            InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                }
                tableCount = rs.getLong(1);
                dataBytes = rs.getLong(2);
                indexBytes = rs.getLong(3);
            }
        }
        List<InfrastructureResourcePanelVO.Entry> summary = new ArrayList<>();
        summary.add(new InfrastructureResourcePanelVO.Entry(
                "表数量", String.valueOf(tableCount), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        summary.add(new InfrastructureResourcePanelVO.Entry(
                "数据体量", PanelTextFormats.formatBytes(dataBytes), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        summary.add(new InfrastructureResourcePanelVO.Entry(
                "索引体量", PanelTextFormats.formatBytes(indexBytes), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "summary", "库汇总", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                summary, null, null, null, null));
        // 库表体量子表（data_length+index_length 降序；行数为存储引擎估算值）
        List<List<String>> rows = new ArrayList<>();
        boolean truncated = false;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT table_name, table_rows, data_length, index_length "
                        + "FROM information_schema.tables "
                        + "WHERE table_schema = ? "
                        + "ORDER BY (data_length + index_length) DESC LIMIT 21");
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement)) {
            statement.setString(1, database);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    if (rows.size() >= PANEL_TABLE_ROWS) {
                        truncated = true;
                        break;
                    }
                    long dataLength = rs.getLong(3);
                    long indexLength = rs.getLong(4);
                    rows.add(Arrays.asList(
                            String.valueOf(rs.getObject(1)),
                            nullableCount(rs.getString(2)),
                            PanelTextFormats.formatBytes(dataLength),
                            PanelTextFormats.formatBytes(indexLength),
                            PanelTextFormats.formatBytes(dataLength + indexLength)));
                }
            }
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "库表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("表名", "行数(估算)", "数据量", "索引量", "总量"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_PANEL", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    private InfrastructureResourcePanelVO postgresDatabasePanels(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        String database = target.getResourceName();
        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        long hitBlocks = 0;
        long readBlocks = 0;
        long commitCount = 0;
        long rollbackCount = 0;
        int backends = 0;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery(
                     "SELECT numbackends, xact_commit, xact_rollback, blks_hit, blks_read "
                             + "FROM pg_stat_database WHERE datname = current_database()")) {
            if (rs.next()) {
                backends = rs.getInt(1);
                commitCount = rs.getLong(2);
                rollbackCount = rs.getLong(3);
                hitBlocks = rs.getLong(4);
                readBlocks = rs.getLong(5);
            }
        }
        String version = null;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery("SHOW server_version")) {
            if (rs.next()) {
                version = rs.getString(1);
            }
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        panelEntry(entries, "数据库", database);
        panelEntry(entries, "数据库版本", version);
        panelEntry(entries, "当前后端连接", String.valueOf(backends));
        panelEntry(entries, "累计事务提交", String.valueOf(commitCount));
        panelEntry(entries, "累计事务回滚", String.valueOf(rollbackCount));
        long totalBlocks = hitBlocks + readBlocks;
        if (totalBlocks > 0) {
            panelEntry(entries, "缓冲命中率", String.format(java.util.Locale.ROOT, "%.1f%%",
                    hitBlocks * 100.0 / totalBlocks));
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "status", "实例状态", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        long totalBytes = 0;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery(
                     "SELECT pg_database_size(current_database())")) {
            if (rs.next()) {
                totalBytes = rs.getLong(1);
            }
        }
        Long totalTables = null;
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery("SELECT count(1) FROM pg_stat_user_tables")) {
            if (rs != null && rs.next()) {
                totalTables = Long.valueOf(rs.getLong(1));
            }
        } catch (SQLException | RuntimeException ignored) {
            totalTables = null;
        }
        List<InfrastructureResourcePanelVO.Entry> summary = new ArrayList<>();
        if (totalTables != null) {
            summary.add(new InfrastructureResourcePanelVO.Entry(
                    "表数量", PanelTextFormats.formatCount(String.valueOf(totalTables.longValue())), null,
                    InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        }
        summary.add(new InfrastructureResourcePanelVO.Entry(
                "库总大小", PanelTextFormats.formatBytes(totalBytes), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "summary", "库汇总", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                summary, null, null, null, null));
        List<List<String>> rows = new ArrayList<>();
        boolean truncated = false;
        // 用户表体量（pg_stat_user_tables 只含用户 schema；quote_ident(schemaname) 避免大小写/连字符 schema 名报错）
        try (Statement statement = connection.createStatement();
             InfrastructureCancelContext.Scope stmtScope = bindPanelStatement(statement);
             ResultSet rs = statement.executeQuery(
                     "SELECT schemaname, relname, n_live_tup, "
                             + "pg_total_relation_size(quote_ident(schemaname) || '.' || quote_ident(relname)) "
                             + "FROM pg_stat_user_tables "
                             + "ORDER BY pg_total_relation_size(quote_ident(schemaname) || '.' || quote_ident(relname)) "
                             + "DESC LIMIT 21")) {
            while (rs.next()) {
                if (rows.size() >= PANEL_TABLE_ROWS) {
                    truncated = true;
                    break;
                }
                rows.add(Arrays.asList(
                        rs.getString(1) + "." + rs.getString(2),
                        nullableCount(rs.getString(3)),
                        PanelTextFormats.formatBytes(rs.getLong(4))));
            }
        }
        sections.add(new InfrastructureResourcePanelVO.Section(
                "tables", "库表体量", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null,
                Arrays.asList("schema.表", "行数(估算)", "总大小(含索引)"),
                rows, tableNote(truncated, rows.size())));
        return new InfrastructureResourcePanelVO(
                "DATABASE_PANEL_PG", System.currentTimeMillis(), PANEL_TTL_SECONDS,
                sections);
    }

    private static void panelEntry(
            List<InfrastructureResourcePanelVO.Entry> entries, String label, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    private static String uptimeDays(String uptimeSeconds) {
        if (uptimeSeconds == null || !uptimeSeconds.matches("\\d+")) {
            return null;
        }
        return String.valueOf(Long.parseLong(uptimeSeconds) / 86_400L) + " 天";
    }

    private static String nullableCount(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "—";
        }
        String formatted = PanelTextFormats.formatCount(raw.trim());
        return formatted == null ? raw : formatted;
    }

    private static String tableNote(boolean truncated, int rowCount) {
        if (truncated) {
            return "仅展示体量前 " + PANEL_TABLE_ROWS + " 张（行数为存储引擎/统计器估算值）";
        }
        if (rowCount == 0) {
            return "未取得表体量数据（空库或统计视图不可达）";
        }
        return "行数为存储引擎/统计器估算值";
    }

    @Override
    public InfrastructureTableMetadataVO tableMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        if (target.getResourceType() != InfrastructureResourceType.TABLE
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);
                return readTableMetadata(source, target, connection);
            } catch (SQLException exception) {
                throw verificationFailure();
            }
        });
    }

    @Override
    public InfrastructureResourceDefinitionVO viewDefinition(
            InfrastructureSource source,
            InfrastructureVerificationTarget target) {
        validateTarget(source, target, InfrastructureVerifyScope.RESOURCE_ONLY);
        // 视图资源被归类为 TABLE 类型（scan 时 table_type='VIEW' 也收录为 TABLE）
        if (target.getResourceType() != InfrastructureResourceType.TABLE
                || !supportedSource(source)) {
            throw invalidRequest();
        }
        if (source.getConnectionLocator() == null) {
            throw requiredCredential();
        }
        return resolver.withResolvedConnection(rebuildLocator(source), resolved -> {
            try (Connection connection = openConnection(source, resolved)) {
                prepareReadOnlySession(source, connection);
                requireProductionObservation(source, resolved, connection);

                boolean postgres = isPostgres(source.getProductType());
                String viewName = target.getResourceName();
                String schemaOrDatabase = target.getParentPath();

                if (postgres) {
                    // PostgreSQL: pg_get_viewdef(oid)
                    String sql = "SELECT pg_get_viewdef(c.oid, true) AS view_definition " +
                                "FROM pg_class c " +
                                "JOIN pg_namespace n ON n.oid = c.relnamespace " +
                                "WHERE c.relkind = 'v' AND n.nspname = ? AND c.relname = ?";
                    try (PreparedStatement statement = connection.prepareStatement(sql)) {
                        statement.setString(1, schemaOrDatabase);
                        statement.setString(2, viewName);
                        try (ResultSet rs = statement.executeQuery()) {
                            if (rs.next()) {
                                String definition = rs.getString(1);
                                return new InfrastructureResourceDefinitionVO(definition);
                            } else {
                                throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                            }
                        }
                    }
                } else {
                    // MySQL: 先验证是否为视图
                    String checkSql = "SELECT table_type FROM information_schema.tables " +
                                     "WHERE table_schema = ? AND table_name = ?";
                    try (PreparedStatement checkStmt = connection.prepareStatement(checkSql)) {
                        checkStmt.setString(1, schemaOrDatabase);
                        checkStmt.setString(2, viewName);
                        try (ResultSet rs = checkStmt.executeQuery()) {
                            if (!rs.next() || !"VIEW".equals(rs.getString(1))) {
                                throw new InfrastructureCatalogException(
                                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                            }
                        }
                    }

                    // MySQL: SHOW CREATE VIEW
                    String sql = "SHOW CREATE VIEW " +
                                quoteIdentifier(schemaOrDatabase) + "." +
                                quoteIdentifier(viewName);
                    try (Statement statement = connection.createStatement();
                         ResultSet rs = statement.executeQuery(sql)) {
                        if (rs.next()) {
                            // 结果集第2列是 Create View 语句
                            String definition = rs.getString(2);
                            return new InfrastructureResourceDefinitionVO(definition);
                        } else {
                            throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
                        }
                    }
                }
            } catch (SQLException exception) {
                throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
        });
    }

    private String quoteIdentifier(String identifier) {
        // MySQL 标识符反引号转义
        return "`" + identifier.replace("`", "``") + "`";
    }

    private InfrastructureTableMetadataVO readTableMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        if (isOracle(source.getProductType())) {
            return readOracleTableMetadata(source, target, connection);
        }
        if (isSqlServer(source.getProductType())) {
            return readSqlServerTableMetadata(source, target, connection);
        }
        boolean postgres = isPostgres(source.getProductType());
        if (postgres) {
            /* Day 4:PG 视图/物化视图列结构——命中(v/m)即按视图组装返回(无索引),
               未命中(普通表)为 null,回退下方主表路径 */
            InfrastructureTableMetadataVO viewMetadata =
                    readPostgresViewMetadata(source, target, connection);
            if (viewMetadata != null) {
                return viewMetadata;
            }
        }
        String columnsSql = postgres
                ? POSTGRES_TABLE_COLUMNS_SQL : resolveMysqlTableColumnsSql(connection);
        String indexesSql = postgres
                ? POSTGRES_TABLE_INDEXES_SQL : MYSQL_TABLE_INDEXES_SQL;
        String tableComment = readTableComment(target, connection, postgres);
        List<TableColumnMetadata> columns = new ArrayList<>();
        Map<String, TableColumnMetadata> columnsByName = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(columnsSql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String generation = rows.getString(8);
                    String identity = rows.getString(9);
                    TableColumnMetadata column = new TableColumnMetadata(
                            requiredPositiveInt(rows.getString(1)),
                            required(rows.getString(2)),
                            required(rows.getString(3)).toLowerCase(Locale.ROOT),
                            optionalLong(rows.getString(4)),
                            optionalInt(rows.getString(5)),
                            optionalInt(rows.getString(6)),
                            "YES".equalsIgnoreCase(rows.getString(7)),
                            postgres
                                    ? generatedPostgres(generation, identity)
                                    : generated(generation, identity),
                            postgres
                                    ? hasText(identity)
                                    : containsIgnoreCase(generation, "auto_increment"),
                            InfrastructureCommentText.sanitize(
                                    rows.getString(10),
                                    InfrastructureCommentText.MAX_COMMENT_LENGTH),
                            rows.getString(11));
                    if (!columns.isEmpty()
                            && columns.get(columns.size() - 1).position >= column.position
                            || columnsByName.putIfAbsent(column.name, column) != null) {
                        throw verificationFailure();
                    }
                    columns.add(column);
                }
            }
        }
        if (columns.isEmpty()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }

        Map<String, TableIndexMetadata> indexes = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(indexesSql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = required(rows.getString(1));
                    boolean primary = postgres
                            ? Boolean.parseBoolean(rows.getString(2))
                            : "PRIMARY".equalsIgnoreCase(name);
                    boolean unique = postgres
                            ? Boolean.parseBoolean(rows.getString(3))
                            : "0".equals(rows.getString(2));
                    int position = requiredPositiveInt(
                            rows.getString(postgres ? 4 : 3));
                    String columnName = required(
                            rows.getString(postgres ? 5 : 4));
                    Integer prefixLength = postgres
                            ? null : optionalInt(rows.getString(5));
                    TableColumnMetadata column = columnsByName.get(columnName);
                    if (column == null) {
                        throw verificationFailure();
                    }
                    TableIndexMetadata index = indexes.computeIfAbsent(
                            name, ignored -> new TableIndexMetadata(
                                    name, primary, unique));
                    index.add(position, columnName, prefixLength);
                    if (primary) {
                        column.primaryKeyPosition = position;
                    }
                }
            }
        }

        List<InfrastructureTableColumnVO> columnVOs = new ArrayList<>();
        for (TableColumnMetadata column : columns) {
            columnVOs.add(column.toVO());
        }
        List<InfrastructureTableIndexVO> indexVOs = new ArrayList<>();
        for (TableIndexMetadata index : indexes.values()) {
            indexVOs.add(index.toVO());
        }
        // 1.0.5 DDL：MySQL 系 SHOW CREATE 直通；PG 系 PgDdlBuilder 分段拼装（段级降级）。
        // 拉取失败仅留白（ddl=null），字段/索引/注释照常返回——降级不断链。
        DdlFetch ddlFetch = postgres
                ? readPostgresDdl(target, connection, tableComment)
                : readMysqlDdl(target, connection);
        // v3.3：数据量估算 + 存储体量——只读统计目录一条 SELECT，绝不对业务表 COUNT(*)。
        RowEstimate estimate = readRowEstimate(target, connection, postgres);
        return new InfrastructureTableMetadataVO(
                target.getResourceName(), source.getEnvironment(),
                source.getProviderType(), source.getInstanceId(),
                source.getInstanceName(), target.getParentPath(), clock.instant(),
                tableComment, columnVOs, indexVOs,
                ddlFetch.text, ddlFetch.sections, ddlFetch.truncated,
                estimate.rows, estimate.source, estimate.statisticsUpdatedAt,
                estimate.dataBytes, estimate.indexBytes, estimate.totalBytes);
    }

    /** Oracle 只读表结构（ALL_TAB_COLUMNS / ALL_INDEXES / ALL_IND_COLUMNS / ALL_TABLES.NUM_ROWS）。 */
    private InfrastructureTableMetadataVO readOracleTableMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        String tableComment = readSimpleTableComment(target, connection, ORACLE_TABLE_COMMENT_SQL);
        List<TableColumnMetadata> columns = new ArrayList<>();
        Map<String, TableColumnMetadata> columnsByName = new LinkedHashMap<>();
        try {
            loadOracleColumns(target, connection, ORACLE_TABLE_COLUMNS_SQL, columns, columnsByName);
        } catch (SQLException exception) {
            if (!isOracleUnknownColumn(exception)) {
                throw exception;
            }
            columns.clear();
            columnsByName.clear();
            loadOracleColumns(target, connection, ORACLE_TABLE_COLUMNS_SQL_LEGACY, columns, columnsByName);
        }
        if (columns.isEmpty()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        Map<String, TableIndexMetadata> indexes = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(ORACLE_TABLE_INDEXES_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = required(rows.getString(1));
                    boolean primary = Boolean.parseBoolean(rows.getString(2));
                    boolean unique = Boolean.parseBoolean(rows.getString(3)) || primary;
                    int position = requiredPositiveInt(rows.getString(4));
                    String columnName = required(rows.getString(5));
                    TableColumnMetadata column = columnsByName.get(columnName);
                    if (column == null) {
                        continue;
                    }
                    TableIndexMetadata index = indexes.computeIfAbsent(
                            name, ignored -> new TableIndexMetadata(name, primary, unique));
                    index.add(position, columnName, null);
                    if (primary) {
                        column.primaryKeyPosition = position;
                    }
                }
            }
        } catch (SQLException ignored) {
            // ALL_INDEXES / ALL_CONSTRAINTS 权限受限时保留列信息，不阻断表结构展示
        }
        RowEstimate estimate = readOracleRowEstimate(target, connection);
        return buildMetadataVO(source, target, tableComment, columns, indexes,
                DdlFetch.empty(), estimate);
    }

    private void loadOracleColumns(
            InfrastructureVerificationTarget target,
            Connection connection,
            String sql,
            List<TableColumnMetadata> columns,
            Map<String, TableColumnMetadata> columnsByName) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    boolean nullable = "Y".equalsIgnoreCase(rows.getString(7))
                            || "YES".equalsIgnoreCase(rows.getString(7));
                    boolean generated = "YES".equalsIgnoreCase(rows.getString(8));
                    boolean autoIncrement = "YES".equalsIgnoreCase(rows.getString(9));
                    TableColumnMetadata column = new TableColumnMetadata(
                            requiredPositiveInt(rows.getString(1)),
                            required(rows.getString(2)),
                            required(rows.getString(3)).toLowerCase(Locale.ROOT),
                            optionalLong(rows.getString(4)),
                            optionalInt(rows.getString(5)),
                            optionalInt(rows.getString(6)),
                            nullable,
                            generated,
                            autoIncrement,
                            InfrastructureCommentText.sanitize(
                                    rows.getString(10),
                                    InfrastructureCommentText.MAX_COMMENT_LENGTH),
                            rows.getString(11));
                    if (!columns.isEmpty()
                            && columns.get(columns.size() - 1).position >= column.position
                            || columnsByName.putIfAbsent(column.name, column) != null) {
                        throw verificationFailure();
                    }
                    columns.add(column);
                }
            }
        }
    }

    /** SQL Server 只读表结构（INFORMATION_SCHEMA.COLUMNS / sys.indexes / sys.dm_db_partition_stats）。 */
    private InfrastructureTableMetadataVO readSqlServerTableMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        String tableComment = readSimpleTableComment(target, connection, SQLSERVER_TABLE_COMMENT_SQL);
        List<TableColumnMetadata> columns = new ArrayList<>();
        Map<String, TableColumnMetadata> columnsByName = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(SQLSERVER_TABLE_COLUMNS_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    boolean nullable = "YES".equalsIgnoreCase(rows.getString(7));
                    boolean generated = hasText(rows.getString(8));
                    boolean autoIncrement = hasText(rows.getString(9));
                    TableColumnMetadata column = new TableColumnMetadata(
                            requiredPositiveInt(rows.getString(1)),
                            required(rows.getString(2)),
                            required(rows.getString(3)).toLowerCase(Locale.ROOT),
                            optionalLong(rows.getString(4)),
                            optionalInt(rows.getString(5)),
                            optionalInt(rows.getString(6)),
                            nullable,
                            generated,
                            autoIncrement,
                            InfrastructureCommentText.sanitize(
                                    rows.getString(10),
                                    InfrastructureCommentText.MAX_COMMENT_LENGTH),
                            rows.getString(11));
                    if (!columns.isEmpty()
                            && columns.get(columns.size() - 1).position >= column.position
                            || columnsByName.putIfAbsent(column.name, column) != null) {
                        throw verificationFailure();
                    }
                    columns.add(column);
                }
            }
        }
        if (columns.isEmpty()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        Map<String, TableIndexMetadata> indexes = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(SQLSERVER_TABLE_INDEXES_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String name = required(rows.getString(1));
                    boolean primary = Boolean.parseBoolean(rows.getString(2));
                    boolean unique = Boolean.parseBoolean(rows.getString(3)) || primary;
                    int position = requiredPositiveInt(rows.getString(4));
                    String columnName = required(rows.getString(5));
                    TableColumnMetadata column = columnsByName.get(columnName);
                    if (column == null) {
                        continue;
                    }
                    TableIndexMetadata index = indexes.computeIfAbsent(
                            name, ignored -> new TableIndexMetadata(name, primary, unique));
                    index.add(position, columnName, null);
                    if (primary) {
                        column.primaryKeyPosition = position;
                    }
                }
            }
        } catch (SQLException ignored) {
            // sys.indexes 权限受限时保留列信息
        }
        RowEstimate estimate = readSqlServerRowEstimate(target, connection);
        return buildMetadataVO(source, target, tableComment, columns, indexes,
                DdlFetch.empty(), estimate);
    }

    private InfrastructureTableMetadataVO buildMetadataVO(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            String tableComment,
            List<TableColumnMetadata> columns,
            Map<String, TableIndexMetadata> indexes,
            DdlFetch ddlFetch,
            RowEstimate estimate) {
        List<InfrastructureTableColumnVO> columnVOs = new ArrayList<>(columns.size());
        for (TableColumnMetadata column : columns) {
            columnVOs.add(column.toVO());
        }
        List<InfrastructureTableIndexVO> indexVOs = new ArrayList<>(indexes.size());
        for (TableIndexMetadata index : indexes.values()) {
            indexVOs.add(index.toVO());
        }
        return new InfrastructureTableMetadataVO(
                target.getResourceName(), source.getEnvironment(),
                source.getProviderType(), source.getInstanceId(),
                source.getInstanceName(), target.getParentPath(), clock.instant(),
                tableComment, columnVOs, indexVOs,
                ddlFetch.text, ddlFetch.sections, ddlFetch.truncated,
                estimate.rows, estimate.source, estimate.statisticsUpdatedAt,
                estimate.dataBytes, estimate.indexBytes, estimate.totalBytes);
    }

    private String readSimpleTableComment(
            InfrastructureVerificationTarget target, Connection connection, String sql) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                return InfrastructureCommentText.sanitize(
                        rows.getString(1), InfrastructureCommentText.MAX_COMMENT_LENGTH);
            }
        } catch (SQLException | RuntimeException ignored) {
            return null;
        }
    }

    private RowEstimate readOracleRowEstimate(
            InfrastructureVerificationTarget target, Connection connection) {
        try (PreparedStatement statement = connection.prepareStatement(ORACLE_TABLE_ROW_ESTIMATE_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return RowEstimate.empty();
                }
                Long estimatedRows = nonNegativeLong(optionalLong(safeColumnString(rows, 1)));
                java.time.Instant statsAt = safeTimestamp(rows, 2);
                Long dataBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 3)));
                return new RowEstimate(
                        estimatedRows,
                        estimatedRows != null ? "ALL_TABLES.NUM_ROWS" : null,
                        statsAt,
                        dataBytes,
                        null,
                        dataBytes);
            }
        } catch (SQLException | RuntimeException ignored) {
            return RowEstimate.empty();
        }
    }

    private RowEstimate readSqlServerRowEstimate(
            InfrastructureVerificationTarget target, Connection connection) {
        try (PreparedStatement statement = connection.prepareStatement(SQLSERVER_TABLE_ROW_ESTIMATE_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return RowEstimate.empty();
                }
                Long estimatedRows = nonNegativeLong(optionalLong(safeColumnString(rows, 1)));
                Long dataBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 2)));
                Long indexBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 3)));
                Long totalBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 4)));
                if (totalBytes == null && (dataBytes != null || indexBytes != null)) {
                    totalBytes = Long.valueOf((dataBytes == null ? 0L : dataBytes.longValue())
                            + (indexBytes == null ? 0L : indexBytes.longValue()));
                }
                return new RowEstimate(
                        estimatedRows,
                        estimatedRows != null ? "sys.dm_db_partition_stats" : null,
                        null,
                        dataBytes,
                        indexBytes,
                        totalBytes);
            }
        } catch (SQLException | RuntimeException ignored) {
            return RowEstimate.empty();
        }
    }

    /** 行数估算 + 存储体量（统计目录口径）；任何一步不可得都返回 null——不伪填 0。 */
    private static final class RowEstimate {
        final Long rows;
        final String source;
        final java.time.Instant statisticsUpdatedAt;
        final Long dataBytes;
        final Long indexBytes;
        final Long totalBytes;

        private RowEstimate(Long rows, String source, java.time.Instant statisticsUpdatedAt,
                            Long dataBytes, Long indexBytes, Long totalBytes) {
            this.rows = rows;
            this.source = source;
            this.statisticsUpdatedAt = statisticsUpdatedAt;
            this.dataBytes = dataBytes;
            this.indexBytes = indexBytes;
            this.totalBytes = totalBytes;
        }

        private static RowEstimate empty() {
            return new RowEstimate(null, null, null, null, null, null);
        }
    }

    private static Long nonNegativeLong(Long value) {
        return value == null || value.longValue() < 0L ? null : value;
    }

    private static String safeColumnString(ResultSet rows, int columnIndex) {
        try {
            return rows.getString(columnIndex);
        } catch (SQLException | RuntimeException ignored) {
            return null;
        }
    }

    private static java.time.Instant safeTimestamp(ResultSet rows, int columnIndex) {
        try {
            java.sql.Timestamp timestamp = rows.getTimestamp(columnIndex);
            return timestamp == null ? null : timestamp.toInstant();
        } catch (SQLException | RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 2026-11-23 v3.3：表数据量**估算** + 存储体量（用户问「这个表预估数据量多少/多大」）。
     *
     * <p>口径与纪律：
     * <ul>
     *   <li>MySQL/MariaDB：{@code information_schema.tables}（TABLE_ROWS + DATA_LENGTH + INDEX_LENGTH）；</li>
     *   <li>PostgreSQL：{@code pg_class.reltuples} + {@code pg_stat_user_tables} + {@code pg_relation_size/pg_indexes_size/pg_total_relation_size}；</li>
     *   <li>只发统计目录 SELECT（元数据表，秒级）；**不对业务表发 COUNT(*)** ——
     *       大表 COUNT 在生产会打爆 IO 与连接池，这是硬纪律。</li>
     *   <li>权限不足/视图/统计缺失 → 返回 null（诚实留白），不吞异常成 0。</li>
     * </ul>
     */
    private RowEstimate readRowEstimate(
            InfrastructureVerificationTarget target, Connection connection, boolean postgres) {
        String sql = postgres ? POSTGRES_TABLE_ROW_ESTIMATE_SQL : MYSQL_TABLE_ROW_ESTIMATE_SQL;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return RowEstimate.empty();
                }
                // 用 getString + optionalLong（与本类列属性读取同款），不用 getLong：
                // 驱动在某些统计列上返回科学计数/空串，getLong 会静默给 0（把未知当空表）。
                Long value = nonNegativeLong(optionalLong(safeColumnString(rows, 1)));
                java.time.Instant statsAt = postgres ? safeTimestamp(rows, 2) : null;
                Long dataBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 3)));
                Long indexBytes = nonNegativeLong(optionalLong(safeColumnString(rows, 4)));
                Long totalBytes = postgres
                        ? nonNegativeLong(optionalLong(safeColumnString(rows, 5)))
                        : null;
                if (totalBytes == null && (dataBytes != null || indexBytes != null)) {
                    totalBytes = Long.valueOf((dataBytes == null ? 0L : dataBytes.longValue())
                            + (indexBytes == null ? 0L : indexBytes.longValue()));
                }
                String rowsSource = value == null ? null
                        : (postgres ? "pg_class.reltuples" : "information_schema.tables.TABLE_ROWS");
                return new RowEstimate(value, rowsSource, statsAt, dataBytes, indexBytes, totalBytes);
            }
        } catch (SQLException | RuntimeException ignored) {
            // 统计不可得是常态（权限/视图/未 ANALYZE）：留白不断链。
            return RowEstimate.empty();
        }
    }

    /** Day 4:PG 视图/物化视图列结构快照——非视图(查询空行)返回 null 由调用方回退主表路径。 */
    private InfrastructureTableMetadataVO readPostgresViewMetadata(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            Connection connection) throws SQLException {
        List<TableColumnMetadata> columns = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(POSTGRES_VIEW_COLUMNS_SQL)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    /* 列序=POSTGRES_VIEW_COLUMNS_SQL 投影: ordinal/name/type/notnull/default/comment */
                    boolean nullable = !"t".equalsIgnoreCase(rows.getString(4));
                    TableColumnMetadata column = new TableColumnMetadata(
                            requiredPositiveInt(rows.getString(1)),
                            required(rows.getString(2)),
                            required(rows.getString(3)),
                            null, null, null,
                            nullable,
                            false, false,
                            InfrastructureCommentText.sanitize(
                                    rows.getString(6),
                                    InfrastructureCommentText.MAX_COMMENT_LENGTH),
                            rows.getString(5));
                    if (!columns.isEmpty()
                            && columns.get(columns.size() - 1).position >= column.position) {
                        throw verificationFailure();
                    }
                    columns.add(column);
                }
            }
        }
        if (columns.isEmpty()) {
            return null;
        }
        List<InfrastructureTableColumnVO> columnVOs = new ArrayList<>();
        for (TableColumnMetadata column : columns) {
            columnVOs.add(column.toVO());
        }
        String tableComment = readTableComment(target, connection, true);
        return new InfrastructureTableMetadataVO(
                target.getResourceName(), source.getEnvironment(),
                source.getProviderType(), source.getInstanceId(),
                source.getInstanceName(), target.getParentPath(), clock.instant(),
                tableComment, columnVOs, new ArrayList<>(),
                null, null, false);
    }

    /** DDL 拉取结果（text 可空 + PG 附加段 + 截断标记）。 */
    private static final class DdlFetch {
        private final String text;
        private final java.util.List<NameText> sections;
        private final boolean truncated;

        private DdlFetch(String text, java.util.List<NameText> sections, boolean truncated) {
            this.text = text;
            this.sections = sections;
            this.truncated = truncated;
        }

        private static DdlFetch empty() {
            return new DdlFetch(null, null, false);
        }
    }

    /** DDL 防御上限：512KB（真实表 DDL 一般 <20KB；超出截断并置标记，前端诚实标注）。 */
    static final int MAX_DDL_CHARS = 512 * 1024;

    // ---------- 1.0.5 PG DDL 拼装链（PgDdlBuilder 行集来源；段级降级——任一段失败仅该段留白） ----------

    /** 段1 列：format_type 完整类型 + 默认值 + identity + 序列 owned 判定 + 列注释。 */
    static final String PG_DDL_COLUMNS_SQL =
            "SELECT a.attname, format_type(a.atttypid, a.atttypmod) AS type, "
            + "a.attnotnull, pg_get_expr(d.adbin, d.adrelid) AS default_expr, "
            + "a.attidentity::text, "
            + "EXISTS (SELECT 1 FROM pg_depend dep JOIN pg_class s ON s.oid = dep.objid "
            + "        WHERE dep.refobjid = a.attrelid AND dep.refobjsubid = a.attnum "
            + "          AND s.relkind = 'S' AND dep.deptype IN ('a','i')) AS serial_owned, "
            + "col_description(a.attrelid, a.attnum) AS col_comment "
            + "FROM pg_attribute a "
            + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum "
            + "WHERE a.attrelid = ?::regclass AND a.attnum > 0 AND NOT a.attisdropped "
            + "ORDER BY a.attnum";

    /**
     * 段1 老引擎兼容版（PG&lt;10 / 老 PolarDB 无 pg_attribute.attidentity 列——42704）。
     * 列序与主版对齐但无 identity：attname, type, attnotnull, default_expr,
     * serial_owned, col_comment；identity 语义在老库本就不存在，读取侧补空串。
     */
    static final String PG_DDL_COLUMNS_LEGACY_SQL =
            "SELECT a.attname, format_type(a.atttypid, a.atttypmod) AS type, "
            + "a.attnotnull, pg_get_expr(d.adbin, d.adrelid) AS default_expr, "
            + "EXISTS (SELECT 1 FROM pg_depend dep JOIN pg_class s ON s.oid = dep.objid "
            + "        WHERE dep.refobjid = a.attrelid AND dep.refobjsubid = a.attnum "
            + "          AND s.relkind = 'S' AND dep.deptype IN ('a','i')) AS serial_owned, "
            + "col_description(a.attrelid, a.attnum) AS col_comment "
            + "FROM pg_attribute a "
            + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum "
            + "WHERE a.attrelid = ?::regclass AND a.attnum > 0 AND NOT a.attisdropped "
            + "ORDER BY a.attnum";

    /** 段2 约束：定义文本 + 类别（PK→UK→FK→CHECK 由 builder 排序，此处也保底）。 */
    static final String PG_DDL_CONSTRAINTS_SQL =
            "SELECT conname, contype, pg_get_constraintdef(oid) AS def "
            + "FROM pg_constraint WHERE conrelid = ?::regclass "
            + "ORDER BY CASE contype WHEN 'p' THEN 0 WHEN 'u' THEN 1 WHEN 'f' THEN 2 ELSE 3 END, conname";

    /** 段3 二级索引：排除约束自带（conindid）。 */
    static final String PG_DDL_INDEXES_SQL =
            "SELECT pg_get_indexdef(i.indexrelid) AS def "
            + "FROM pg_index i WHERE i.indrelid = ?::regclass "
            + "AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = i.indexrelid) "
            + "ORDER BY i.indexrelid::regclass::text";

    /** 段4 表属性：分区键/继承/reloptions/表空间/RLS/表注释/子分区计数。 */
    static final String PG_DDL_TABLEINFO_SQL =
            "SELECT pg_get_partkeydef(c.oid) AS partkey, "
            + "(SELECT string_agg(pn.nspname || '.' || p.relname, ', ' ORDER BY pn.nspname || '.' || p.relname) "
            + "  FROM pg_inherits inh JOIN pg_class p ON p.oid = inh.inhparent "
            + "  JOIN pg_namespace pn ON pn.oid = p.relnamespace "
            + " WHERE inh.inhrelid = c.oid) AS parents, "
            + "c.reloptions::text, t.spcname AS tablespace, c.relrowsecurity, "
            + "obj_description(c.oid, 'pg_class') AS table_comment, "
            + "(SELECT COUNT(1) FROM pg_inherits ch WHERE ch.inhparent = c.oid) AS child_count "
            + "FROM pg_class c LEFT JOIN pg_tablespace t ON t.oid = c.reltablespace "
            + "WHERE c.oid = ?::regclass";

    /** 段5 触发器（排除系统内部）。 */
    static final String PG_DDL_TRIGGERS_SQL =
            "SELECT tgname, pg_get_triggerdef(oid) AS def FROM pg_trigger "
            + "WHERE tgrelid = ?::regclass AND NOT tgisinternal ORDER BY tgname";

    /** 段6 规则（排除 _RETURN）。 */
    static final String PG_DDL_RULES_SQL =
            "SELECT r.rulename, pg_get_ruledef(r.oid) AS def FROM pg_rewrite r "
            + "WHERE r.ev_class = ?::regclass AND r.rulename <> '_RETURN' ORDER BY r.rulename";

    /**
     * PG 系 DDL：分六段读 catalog 后交 PgDdlBuilder 拼装。任一段失败仅该段留白（WARN）——
     * 列段失败则整体留白（无列无 DDL 意义）；42883 兼容性教训：段级降级而非全或无。
     */
    private DdlFetch readPostgresDdl(
            InfrastructureVerificationTarget target,
            Connection connection,
            String tableComment) {
        String qualified = target.getParentPath() + "." + target.getResourceName();
        List<PgDdlBuilder.ColumnRow> columns = readPostgresDdlColumns(
                connection, qualified, target.getResourceName());
        if (columns == null || columns.isEmpty()) {
            return DdlFetch.empty();
        }
        List<PgDdlBuilder.ConstraintRow> constraints = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(PG_DDL_CONSTRAINTS_SQL)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    constraints.add(new PgDdlBuilder.ConstraintRow(
                            rows.getString(1), rows.getString(2), rows.getString(3)));
                }
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] pg ddl constraints section failed table={} reason={}",
                    target.getResourceName(), exception.getMessage());
        }
        List<String> indexDefs = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(PG_DDL_INDEXES_SQL)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    indexDefs.add(rows.getString(1));
                }
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] pg ddl indexes section failed table={} reason={}",
                    target.getResourceName(), exception.getMessage());
        }
        PgDdlBuilder.TableInfo info = null;
        try (PreparedStatement statement = connection.prepareStatement(PG_DDL_TABLEINFO_SQL)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    String reloptionsText = rows.getString(3);
                    List<String> reloptions = null;
                    if (reloptionsText != null && reloptionsText.startsWith("{")
                            && reloptionsText.length() > 2) {
                        reloptions = Arrays.asList(reloptionsText.substring(
                                1, reloptionsText.length() - 1).split(","));
                    }
                    int childCount = (int) parseLongOrZero(rows.getString(7));
                    info = new PgDdlBuilder.TableInfo(
                            rows.getString(1), rows.getString(2), reloptions,
                            rows.getString(4), pgTruth(rows.getString(5)),
                            rows.getString(6) != null ? rows.getString(6) : tableComment,
                            childCount > 0 ? childCount : null);
                }
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] pg ddl tableinfo section failed table={} reason={}",
                    target.getResourceName(), exception.getMessage());
        }
        List<NameText> sections = new ArrayList<>();
        collectNameTexts(connection, PG_DDL_TRIGGERS_SQL, qualified, "triggers",
                target.getResourceName(), sections);
        collectNameTexts(connection, PG_DDL_RULES_SQL, qualified, "rules",
                target.getResourceName(), sections);
        PgDdlBuilder.BuiltDdl built = PgDdlBuilder.build(
                target.getParentPath(), target.getResourceName(),
                columns, constraints, indexDefs, info, null, null);
        sections.addAll(built.getSections());
        String text = built.getText();
        if (text.length() > MAX_DDL_CHARS) {
            return new DdlFetch(text.substring(0, MAX_DDL_CHARS), sections, true);
        }
        return new DdlFetch(text, sections.isEmpty() ? null : sections, false);
    }

    /**
     * 列段读取：主版含 attidentity（PG10+）；命中 42704（老 PG/老 PolarDB 无该列）时
     * 退到 legacy 兼容版重试——identity 语义在老库本就不存在，补空串，serial 折叠
     * 不受影响。列段失败（含 legacy 再败）返回 null，由调用方整体留白。
     */
    private List<PgDdlBuilder.ColumnRow> readPostgresDdlColumns(
            Connection connection, String qualified, String table) {
        try (PreparedStatement statement = connection.prepareStatement(PG_DDL_COLUMNS_SQL)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                List<PgDdlBuilder.ColumnRow> columns = new ArrayList<>();
                while (rows.next()) {
                    columns.add(new PgDdlBuilder.ColumnRow(
                            rows.getString(1), rows.getString(2),
                            pgTruth(rows.getString(3)), rows.getString(4),
                            rows.getString(5), pgTruth(rows.getString(6)),
                            rows.getString(7)));
                }
                return columns;
            }
        } catch (Exception exception) {
            if (!isMissingIdentityColumn(exception)) {
                log.warn("[DEEP-SCAN] pg ddl columns section failed table={} reason={}",
                        table, exception.getMessage());
                return null;
            }
            log.warn("[DEEP-SCAN] pg ddl columns: attidentity missing (pre-10 engine), "
                    + "retry with legacy sql table={}", table);
        }
        try (PreparedStatement statement = connection.prepareStatement(PG_DDL_COLUMNS_LEGACY_SQL)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                List<PgDdlBuilder.ColumnRow> columns = new ArrayList<>();
                while (rows.next()) {
                    columns.add(new PgDdlBuilder.ColumnRow(
                            rows.getString(1), rows.getString(2),
                            pgTruth(rows.getString(3)), rows.getString(4),
                            "", pgTruth(rows.getString(5)),
                            rows.getString(6)));
                }
                return columns;
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] pg ddl columns legacy section failed table={} reason={}",
                    table, exception.getMessage());
            return null;
        }
    }

    /** 42704 undefined_column 且指向 attidentity（老引擎特征；桩无 SQLState 时按消息兜底）。 */
    private static boolean isMissingIdentityColumn(Exception exception) {
        if (exception instanceof SQLException
                && "42704".equals(((SQLException) exception).getSQLState())) {
            return true;
        }
        String message = exception.getMessage();
        return message != null && message.contains("attidentity");
    }

    /** PG 布尔文本解析（pg-jdbc getString 对 bool 返回 t/f；桩友好）。 */
    private static boolean pgTruth(String value) {
        return "t".equalsIgnoreCase(value) || "true".equalsIgnoreCase(value);
    }

    private static long parseLongOrZero(String value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    /** 触发器/规则附加段采集（独立降级——失败仅该段留白）。 */
    private void collectNameTexts(Connection connection, String sql, String qualified,
                                  String label, String table, List<NameText> sink) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, qualified);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    sink.add(new NameText(rows.getString(1), rows.getString(2)));
                }
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] pg ddl {} section failed table={} reason={}",
                    label, table, exception.getMessage());
        }
    }

    /**
     * MySQL 系 DDL：SHOW CREATE TABLE `schema`.`table` 第二列即完整建表语句
     * （列/索引/自增/外键/分区/引擎/注释全含——Navicat DDL 页同数据源）。
     * 任何失败（权限不足/驱动不支持/连接中断）仅 WARN 留白，不影响字段/索引返回。
     */
    private DdlFetch readMysqlDdl(
            InfrastructureVerificationTarget target, Connection connection) {
        String sql = "SHOW CREATE TABLE `" + target.getParentPath()
                + "`.`" + target.getResourceName() + "`";
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            if (rows == null || !rows.next()) {
                return DdlFetch.empty();
            }
            String ddl = rows.getString(2);
            if (ddl == null) {
                return DdlFetch.empty();
            }
            if (ddl.length() > MAX_DDL_CHARS) {
                return new DdlFetch(ddl.substring(0, MAX_DDL_CHARS), null, true);
            }
            return new DdlFetch(ddl, null, false);
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] mysql ddl fetch failed table={} reason={}",
                    target.getResourceName(), exception.getMessage());
            return DdlFetch.empty();
        }
    }

    /**
     * Reads the operator-authored table comment as best effort.
     *
     * <p>Comments are an enrichment, not the contract of this endpoint. A read-only account
     * that cannot see {@code pg_description} must still get the field and index structure,
     * so any failure degrades to a missing comment instead of failing the whole lookup.</p>
     */
    private String readTableComment(
            InfrastructureVerificationTarget target,
            Connection connection,
            boolean postgres) {
        String sql = postgres ? POSTGRES_TABLE_COMMENT_SQL : MYSQL_TABLE_COMMENT_SQL;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindTable(statement, target);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                return InfrastructureCommentText.sanitize(
                        rows.getString(1), InfrastructureCommentText.MAX_COMMENT_LENGTH);
            }
        } catch (SQLException exception) {
            return null;
        }
    }

    private static void bindTable(
            PreparedStatement statement,
            InfrastructureVerificationTarget target) throws SQLException {
        statement.setString(1, parent(target));
        statement.setString(2, target.getResourceName());
    }

    /**
     * Oracle / SQL Server 表枚举（2026-11-29）：两方言只有表清单，不做列/索引指纹
     * （结构签名留空 → 结构 staleness 由 TTL 兜底，与 PG 无创建时间列时的处理一致）。
     */
    private void addOwnerTables(
            InfrastructureSource source,
            Instant capturedAt,
            InfrastructureProductType product,
            Connection connection,
            List<ScannedInfrastructureResource> resources,
            Consumer<InfrastructureScanProgress> progressObserver) throws SQLException {
        Map<String, TableIdentity> tables = new LinkedHashMap<>();
        report(progressObserver, "READ_TABLES", "RUNNING", 0, 0);
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     isOracle(product) ? ORACLE_TABLES_SQL : SQLSERVER_TABLES_SQL)) {
            while (rows.next()) {
                String schema = rows.getString(1);
                String table = rows.getString(2);
                requireTableIdentity(schema, table);
                tables.putIfAbsent(tableKey(schema, table), new TableIdentity(schema, table));
            }
        }
        int tableCount = tables.size();
        report(progressObserver, "READ_TABLES", "COMPLETED", tableCount, tableCount);
        log.info("[DEEP-SCAN] {} tables enumerated sourceKey={} tables={}",
                product, source.getSourceKey(), tableCount);
        if (tables.isEmpty()) {
            return;
        }
        addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                Collections.<String, DatabaseTableStructureFingerprint>emptyMap(),
                Collections.<String, String>emptyMap(), false, progressObserver);
    }

    private void addPostgresTables(
            InfrastructureSource source,
            Instant capturedAt,
            Connection connection,
            List<ScannedInfrastructureResource> resources,
            Consumer<InfrastructureScanProgress> progressObserver) throws SQLException {
        Map<String, TableIdentity> tables = new LinkedHashMap<>();
        report(progressObserver, "READ_TABLES", "RUNNING", 0, 0);
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(POSTGRES_TABLES_SQL)) {
            while (rows.next()) {
                String schema = rows.getString(1);
                String table = rows.getString(2);
                requireTableIdentity(schema, table);
                if (!postgresSystem(schema)) {
                    tables.putIfAbsent(tableKey(schema, table),
                            new TableIdentity(schema, table));
                }
            }
        }
        int tableCount = tables.size();
        report(progressObserver, "READ_TABLES", "COMPLETED", tableCount, tableCount);
        if (tables.isEmpty()) {
            return;
        }
        // 基础表集合快照：meta 增强会补收录视图/物化视图，指纹仍只认基础表。
        Set<String> baseTableKeys = new LinkedHashSet<>(tables.keySet());
        // meta 提前兼作结构签名探针：PG 无创建时间列，签名只含对象清单与 relkind，
        // 结构级 staleness 由 TTL 兜底（见 CachedStructureScan）。
        StructureProbe probe = readPostgresTableMeta(source, connection, tables);
        String structureSig = probe == null ? null : probe.signatureSha;
        CachedStructureScan cached = structureSig == null
                || Boolean.TRUE.equals(forceRescan.get())
                ? null : cachedStructureScan(source);
        // 2026-12-01：超大源截断必须先于「结构未变跳过」判断。否则缓存命中路径会把
        // 全部 12k/17k 表都物化成资源对象，绕过限额再次 OOM（生产实测）。
        if (tables.size() > structureEnumerationMaxTables) {
            Map<String, String> retained = cached == null
                    ? Collections.<String, String>emptyMap()
                    : cached.fingerprintShaByKey;
            log.info("[DEEP-SCAN] oversize source capped for memory safety "
                            + "sourceKey={} tables={} limit={} retainedFingerprints={}",
                    source.getSourceKey(), tables.size(), structureEnumerationMaxTables,
                    retained.size());
            report(progressObserver, "READ_STRUCTURE", "SKIPPED_OVERSIZE",
                    structureEnumerationMaxTables, tables.size());
            List<TableIdentity> capped = oversizeSlice(source, tables);
            addProjectedTables(source, capturedAt, resources, capped,
                    Collections.emptyMap(), retained, false, progressObserver);
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (cached != null && withinSkipTtl(source, cached)
                && cached.signatureSha.equals(structureSig)) {
            log.info("[DEEP-SCAN] structure unchanged, skip column/index enumeration "
                            + "sourceKey={} tables={} ageSeconds={} ttlSeconds={}",
                    source.getSourceKey(), tables.size(),
                    Duration.between(cached.fullScanAt, clock.instant()).getSeconds(),
                    structureSkipTtlSeconds);
            report(progressObserver, "READ_STRUCTURE", "SKIPPED", tables.size(), tables.size());
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    Collections.emptyMap(), cached.fingerprintShaByKey, false, progressObserver);
            return;
        }
        if (cached != null) {
            // 有缓存但未命中=DDL 信号真变了（或 TTL 到期），低频且值得留痕。
            log.info("[DEEP-SCAN] structure signature changed, full rescan sourceKey={} "
                            + "tables={} prevSig={}.. newSig={}..",
                    source.getSourceKey(), tables.size(),
                    cached.signatureSha.substring(0, 8), structureSig.substring(0, 8));
        } else if (structureSig != null) {
            // 诊断：有签名但无缓存条目（首轮正常；逐轮复现则说明 key 漂移）。
            log.info("[DEEP-SCAN] structure signature cache miss (no entry) sourceKey={} tables={} "
                            + "key={}.. sig={}..",
                    source.getSourceKey(), tables.size(),
                    structureCacheKey(source).substring(0, Math.min(8,
                            structureCacheKey(source).length())), structureSig.substring(0, 8));
        }

        Map<String, DatabaseTableStructureFingerprint> fingerprints =
                new LinkedHashMap<>();
        Set<String> withColumns = new LinkedHashSet<>();
        Set<String> incomplete = new LinkedHashSet<>();
        for (String key : baseTableKeys) {
            fingerprints.put(key, DatabaseTableStructureFingerprint.create());
        }
        try {
            report(progressObserver, "READ_COLUMNS", "RUNNING", 0, tableCount);
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(POSTGRES_COLUMNS_SQL)) {
                while (rows.next()) {
                    String key = tableKey(rows.getString(1), rows.getString(2));
                    DatabaseTableStructureFingerprint fingerprint = fingerprints.get(key);
                    if (fingerprint == null) {
                        continue;
                    }
                    String generation = rows.getString(10);
                    String identity = rows.getString(11);
                    boolean identityColumn = identity != null && !identity.trim().isEmpty();
                    if (!fingerprintColumn(fingerprint,
                            requiredPositiveInt(rows.getString(3)),
                            required(rows.getString(4)),
                            required(rows.getString(5)),
                            optionalLong(rows.getString(6)),
                            optionalInt(rows.getString(7)),
                            optionalInt(rows.getString(8)),
                            "YES".equalsIgnoreCase(rows.getString(9)),
                            identityColumn || (generation != null
                                    && !"NEVER".equalsIgnoreCase(generation)),
                            identityColumn)) {
                        incomplete.add(key);
                        continue;
                    }
                    withColumns.add(key);
                }
            }
            report(progressObserver, "READ_COLUMNS", "COMPLETED", tableCount, tableCount);
            report(progressObserver, "READ_INDEXES", "RUNNING", 0, tableCount);
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(POSTGRES_INDEXES_SQL)) {
                while (rows.next()) {
                    String key = tableKey(rows.getString(1), rows.getString(2));
                    DatabaseTableStructureFingerprint fingerprint = fingerprints.get(key);
                    if (fingerprint == null) {
                        continue;
                    }
                    String columnIdentity = rows.getString(7);
                    if (columnIdentity == null || columnIdentity.trim().isEmpty()) {
                        incomplete.add(key);
                        continue;
                    }
                    if (!fingerprintIndexColumn(fingerprint,
                            required(rows.getString(3)),
                            Boolean.parseBoolean(rows.getString(4)),
                            Boolean.parseBoolean(rows.getString(5)),
                            requiredPositiveInt(rows.getString(6)),
                            columnIdentity,
                            null)) {
                        incomplete.add(key);
                    }
                }
            }
            report(progressObserver, "READ_INDEXES", "COMPLETED", tableCount, tableCount);
            Map<String, String> fingerprintShaByKey =
                    completeFingerprintSha(fingerprints, withColumns, incomplete);
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    fingerprints, fingerprintShaByKey, true, progressObserver);
            storeStructureScan(source, structureSig, fingerprintShaByKey,
                    probe == null ? null : probe.rowSigByKey);
        } catch (SQLException exception) {
            if (cached == null) {
                throw exception;
            }
            // 2026-09-23 巨源枚举降级（PG 同型）：全量列/索引枚举被网络掐断时降级
            // 复用缓存指纹完成投影，不落新签名——下一轮仍自动重试全量枚举自愈。
            log.warn("[DEEP-SCAN] full enumeration failed, degrade to cached fingerprints "
                            + "sourceKey={} sqlState={} msg={} tables={}",
                    source.getSourceKey(), exception.getSQLState(),
                    exception.getMessage(), tables.size());
            report(progressObserver, "READ_STRUCTURE", "DEGRADED", tables.size(), tables.size());
            Map<String, String> fingerprintShaByKey =
                    new LinkedHashMap<>(cached.fingerprintShaByKey);
            fingerprintShaByKey.keySet().retainAll(tables.keySet());
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    Collections.emptyMap(), fingerprintShaByKey, false, progressObserver);
        }
    }

    private void addMysqlTables(
            InfrastructureSource source,
            Instant capturedAt,
            Instant budgetStarted,
            Connection connection,
            List<ScannedInfrastructureResource> resources,
            Consumer<InfrastructureScanProgress> progressObserver) throws SQLException {
        Map<String, TableIdentity> tables = new LinkedHashMap<>();
        report(progressObserver, "READ_TABLES", "RUNNING", 0, 0);
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(MYSQL_TABLES_SQL)) {
            while (rows.next()) {
                String schema = rows.getString(1);
                String table = rows.getString(2);
                requireTableIdentity(schema, table);
                if (!isSystemSchema(schema)) {
                    tables.putIfAbsent(tableKey(schema, table),
                            new TableIdentity(schema, table));
                }
            }
        }
        int tableCount = tables.size();
        report(progressObserver, "READ_TABLES", "COMPLETED", tableCount, tableCount);
        if (tables.isEmpty()) {
            return;
        }
        // 基础表集合快照：meta 增强会补收录视图，指纹仍只认基础表（与列/索引枚举语义一致）。
        Set<String> baseTableKeys = new LinkedHashSet<>(tables.keySet());
        // meta 提前兼作结构签名探针：DDL 信号未变即跳过 columns/indexes 重枚举（GC 治理）。
        StructureProbe probe = readMysqlTableMeta(source, connection, tables);
        String structureSig = probe == null ? null : probe.signatureSha;
        CachedStructureScan cached = structureSig == null
                || Boolean.TRUE.equals(forceRescan.get())
                ? null : cachedStructureScan(source);
        // 2026-12-01：超大源截断必须先于「结构未变跳过」判断，缓存命中也不能绕过限额。
        if (tables.size() > structureEnumerationMaxTables) {
            Map<String, String> retained = cached == null
                    ? Collections.<String, String>emptyMap()
                    : cached.fingerprintShaByKey;
            log.info("[DEEP-SCAN] oversize source capped for memory safety "
                            + "sourceKey={} tables={} limit={} retainedFingerprints={}",
                    source.getSourceKey(), tables.size(), structureEnumerationMaxTables,
                    retained.size());
            report(progressObserver, "READ_STRUCTURE", "SKIPPED_OVERSIZE",
                    structureEnumerationMaxTables, tables.size());
            List<TableIdentity> capped = oversizeSlice(source, tables);
            addProjectedTables(source, capturedAt, resources, capped,
                    Collections.emptyMap(), retained, false, progressObserver);
            // PARTIAL 语义：已收录的旧表行不会被 missing→失活，只刷新本片表。
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (cached != null && withinSkipTtl(source, cached)
                && cached.signatureSha.equals(structureSig)) {
            log.info("[DEEP-SCAN] structure unchanged, skip column/index enumeration "
                            + "sourceKey={} tables={} ageSeconds={} ttlSeconds={}",
                    source.getSourceKey(), tables.size(),
                    Duration.between(cached.fullScanAt, clock.instant()).getSeconds(),
                    structureSkipTtlSeconds);
            report(progressObserver, "READ_STRUCTURE", "SKIPPED", tables.size(), tables.size());
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    Collections.emptyMap(), cached.fingerprintShaByKey, false, progressObserver);
            return;
        }
        // 表级增量（2026-09-15）：签名变化但只有少数表的行级信号变化时，
        // 仅对变化表逐表取列/索引，其余复用缓存指纹——巨源持续 DDL 不再整源重枚举
        //（产线实证：某源日增 27 表，每轮全量枚举 3.7 万表持续打满单核）。
        Set<String> dirtyTables = cached == null || cached.getRowSigByKey().isEmpty()
                ? Collections.emptySet()
                : dirtyRowKeys(cached.getRowSigByKey(), probe.rowSigByKey);
        boolean incremental = cached != null && !cached.getRowSigByKey().isEmpty()
                && withinSkipTtl(source, cached)
                && dirtyTables.size() <= INCREMENTAL_DIRTY_TABLES;
        if (incremental) {
            log.info("[DEEP-SCAN] incremental rescan sourceKey={} tables={} dirty={} "
                            + "ageSeconds={}",
                    source.getSourceKey(), dirtyTables.size(),
                    Duration.between(cached.getFullScanAt(), clock.instant()).getSeconds());
            Map<String, DatabaseTableStructureFingerprint> fingerprints =
                    new LinkedHashMap<>();
            for (String key : dirtyTables) {
                fingerprints.put(key, DatabaseTableStructureFingerprint.create());
            }
            Set<String> withColumns = new LinkedHashSet<>();
            Set<String> incomplete = new LinkedHashSet<>();
            report(progressObserver, "READ_COLUMNS", "RUNNING", 0, dirtyTables.size());
            requireScanBudget(source, budgetStarted);
            fetchMysqlColumnsForTables(connection, dirtyTables, tables,
                    fingerprints, withColumns);
            report(progressObserver, "READ_COLUMNS", "COMPLETED",
                    dirtyTables.size(), dirtyTables.size());
            report(progressObserver, "READ_INDEXES", "RUNNING", 0, dirtyTables.size());
            requireScanBudget(source, budgetStarted);
            fetchMysqlIndexesForTables(connection, dirtyTables, tables,
                    fingerprints, incomplete);
            report(progressObserver, "READ_INDEXES", "COMPLETED",
                    dirtyTables.size(), dirtyTables.size());
            Map<String, String> fingerprintShaByKey =
                    new LinkedHashMap<>(cached.getFingerprintShaByKey());
            fingerprintShaByKey.putAll(
                    completeFingerprintSha(fingerprints, withColumns, incomplete));
            // 剪掉已删表的陈旧 sha（影子条目不参与投影，但会滞留缓存）
            fingerprintShaByKey.keySet().retainAll(tables.keySet());
            addProjectedTables(source, capturedAt, resources,
                    new ArrayList<>(tables.values()), fingerprints,
                    fingerprintShaByKey, true, progressObserver);
            storeStructureScan(source, structureSig, fingerprintShaByKey,
                    probe.rowSigByKey);
            return;
        }
        if (cached != null) {
            // 有缓存但未命中=DDL 信号真变了（或 TTL 到期），低频且值得留痕。
            log.info("[DEEP-SCAN] structure signature changed, full rescan sourceKey={} "
                            + "tables={} prevSig={}.. newSig={}..",
                    source.getSourceKey(), tables.size(),
                    cached.signatureSha.substring(0, 8), structureSig.substring(0, 8));
        } else if (structureSig != null) {
            // 诊断：有签名但无缓存条目（首轮正常；逐轮复现则说明 key 漂移）。
            log.info("[DEEP-SCAN] structure signature cache miss (no entry) sourceKey={} tables={} "
                            + "key={}.. sig={}..",
                    source.getSourceKey(), tables.size(),
                    structureCacheKey(source).substring(0, Math.min(8,
                            structureCacheKey(source).length())), structureSig.substring(0, 8));
        }

        Map<String, DatabaseTableStructureFingerprint> fingerprints =
                new LinkedHashMap<>();
        Set<String> withColumns = new LinkedHashSet<>();
        Set<String> incomplete = new LinkedHashSet<>();
        for (String key : baseTableKeys) {
            fingerprints.put(key, DatabaseTableStructureFingerprint.create());
        }
        try {
            report(progressObserver, "READ_COLUMNS", "RUNNING", 0, tableCount);
            requireScanBudget(source, budgetStarted);
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(resolveMysqlColumnsSql(connection))) {
                while (rows.next()) {
                    String key = tableKey(rows.getString(1), rows.getString(2));
                    DatabaseTableStructureFingerprint fingerprint = fingerprints.get(key);
                    if (fingerprint == null) {
                        continue;
                    }
                    if (!fingerprintColumn(fingerprint,
                            requiredPositiveInt(rows.getString(3)),
                            required(rows.getString(4)),
                            required(rows.getString(5)),
                            optionalLong(rows.getString(6)),
                            optionalInt(rows.getString(7)),
                            optionalInt(rows.getString(8)),
                            "YES".equalsIgnoreCase(rows.getString(9)),
                            generated(rows.getString(10), rows.getString(11)),
                            containsIgnoreCase(rows.getString(10), "auto_increment"))) {
                        incomplete.add(key);
                        continue;
                    }
                    withColumns.add(key);
                }
            }
            report(progressObserver, "READ_COLUMNS", "COMPLETED", tableCount, tableCount);
            report(progressObserver, "READ_INDEXES", "RUNNING", 0, tableCount);
            requireScanBudget(source, budgetStarted);
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(MYSQL_INDEXES_SQL)) {
                while (rows.next()) {
                    String key = tableKey(rows.getString(1), rows.getString(2));
                    DatabaseTableStructureFingerprint fingerprint = fingerprints.get(key);
                    if (fingerprint == null) {
                        continue;
                    }
                    String columnIdentity = rows.getString(6);
                    if (columnIdentity == null || columnIdentity.trim().isEmpty()) {
                        incomplete.add(key);
                        continue;
                    }
                    String indexName = required(rows.getString(3));
                    if (!fingerprintIndexColumn(fingerprint,
                            indexName,
                            "PRIMARY".equalsIgnoreCase(indexName),
                            "0".equals(rows.getString(4)),
                            requiredPositiveInt(rows.getString(5)),
                            columnIdentity,
                            optionalInt(rows.getString(7)))) {
                        incomplete.add(key);
                    }
                }
            }
            report(progressObserver, "READ_INDEXES", "COMPLETED", tableCount, tableCount);
            Map<String, String> fingerprintShaByKey =
                    completeFingerprintSha(fingerprints, withColumns, incomplete);
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    fingerprints, fingerprintShaByKey, true, progressObserver);
            storeStructureScan(source, structureSig, fingerprintShaByKey,
                    probe == null ? null : probe.rowSigByKey);
        } catch (SQLException exception) {
            if (cached == null) {
                throw exception;
            }
            // 2026-09-23 巨源枚举降级：3.7 万表实例的全量列/索引枚举被网络掐断
            // （08S01 Communications link failure，产线 2021f4bf 源连日 PARTIAL 实证）
            // 时整源颗粒无收、目录停摆。降级复用上一轮缓存指纹完成投影（结构数据
            // 旧一轮但表行照常落库，逻辑名重分类得以发生），且不落新签名——下一轮
            // 仍判签名变化自动重试全量枚举，链路自愈。
            log.warn("[DEEP-SCAN] full enumeration failed, degrade to cached fingerprints "
                            + "sourceKey={} sqlState={} msg={} tables={}",
                    source.getSourceKey(), exception.getSQLState(),
                    exception.getMessage(), tables.size());
            report(progressObserver, "READ_STRUCTURE", "DEGRADED", tables.size(), tables.size());
            Map<String, String> fingerprintShaByKey =
                    new LinkedHashMap<>(cached.getFingerprintShaByKey());
            fingerprintShaByKey.keySet().retainAll(tables.keySet());
            addProjectedTables(source, capturedAt, resources, new ArrayList<>(tables.values()),
                    Collections.emptyMap(), fingerprintShaByKey, false, progressObserver);
        }
    }

    /**
     * 超大源分片：按 sourceKey 维护游标，每轮取上限内的一段并在末尾续接；
     * 表数小于上限时整表返回（正常源不进入此路径）。
     */
    private List<TableIdentity> oversizeSlice(
            InfrastructureSource source, Map<String, TableIdentity> tables) {
        List<TableIdentity> all = new ArrayList<>(tables.values());
        int size = all.size();
        if (size <= structureEnumerationMaxTables) {
            return all;
        }
        String cursorKey = String.valueOf(source.getSourceKey());
        int start = Math.floorMod(
                oversizeCursors.getOrDefault(cursorKey, 0), size);
        int count = Math.min(structureEnumerationMaxTables, size);
        List<TableIdentity> slice = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            slice.add(all.get((start + index) % size));
        }
        oversizeCursors.put(cursorKey, (start + count) % size);
        if (oversizeCursors.size() > 512) {
            oversizeCursors.clear();
        }
        return slice;
    }

    private void addProjectedTables(
            InfrastructureSource source,
            Instant capturedAt,
            List<ScannedInfrastructureResource> resources,
            List<TableIdentity> tables,
            Map<String, DatabaseTableStructureFingerprint> fingerprints,
            Map<String, String> fingerprintShaByKey,
            boolean collectStructureSnapshots,
            Consumer<InfrastructureScanProgress> progressObserver) {
        int tableCount = tables.size();
        report(progressObserver, "BUILD_FINGERPRINTS", "RUNNING", 0, tableCount);
        Map<String, List<TableIdentity>> candidates = new LinkedHashMap<>();
        int processed = 0;
        for (TableIdentity table : tables) {
            LogicalTableNameClassifier.Match match =
                    tableNameClassifier.classify(table.tableName);
            table.match = match;
            if (match.isCandidate()) {
                String candidateKey = table.schemaName + '\u0000'
                        + match.getPattern().name() + '\u0000'
                        + match.getLogicalName();
                candidates.computeIfAbsent(candidateKey, ignored -> new ArrayList<>())
                        .add(table);
            }
        }
        for (TableIdentity table : tables) {
            LogicalTableNameClassifier.Match match = table.match;
            String candidateKey = table.schemaName + '\u0000'
                    + match.getPattern().name() + '\u0000'
                    + match.getLogicalName();
            boolean confirmed = match.isCandidate()
                    && candidates.get(candidateKey).size() >= 2;
            String key = tableKey(table.schemaName, table.tableName);
            String fingerprint = fingerprintShaByKey.get(key);
            ScannedInfrastructureResource added = ScannedInfrastructureResource.builder()
                    .resourceType(InfrastructureResourceType.TABLE)
                    .resourceName(table.tableName)
                    .parentPath(table.schemaName)
                    .logicalResourceName(confirmed
                            ? match.getLogicalName() : table.tableName)
                    .structureFingerprint(fingerprint)
                    .shardPattern(confirmed
                            ? match.getPattern() : InfrastructureShardPattern.PHYSICAL_ONLY)
                    .safeAttributes(tableAttributes(source.getProductType(), table))
                    .build();
            identityValidator.validateResource(added);
            resources.add(added);
            // 结构快照：仅当指纹存在（字段/索引已采集）时把明细落库，resource_key 与目录一致；
            // 签名命中路径（collectStructureSnapshots=false）结构未变，不重复落快照。
            DatabaseTableStructureFingerprint fingerprintObj = collectStructureSnapshots
                    && fingerprint != null ? fingerprints.get(key) : null;
            if (fingerprintObj != null && structureSnapshotSink != null) {
                structureSnapshotSink.collect(
                        source,
                        keyFactory.resourceKey(source, added),
                        fingerprintObj,
                        capturedAt);
            }
            processed++;
            if (processed % 250 == 0 && processed < tableCount) {
                report(progressObserver, "BUILD_FINGERPRINTS", "RUNNING",
                        processed, tableCount);
            }
        }
        report(progressObserver, "BUILD_FINGERPRINTS", "COMPLETED",
                tableCount, tableCount);
    }

    /**
     * MySQL 元信息增强（提前执行，兼作结构签名探针）：追加一条 information_schema 只读查询
     * （statement 序列上位于 tables 之后、columns/indexes 之前），预估行数/引擎/创建时间/
     * 更新时间/表注释回填已收录表，视图（BASE TABLE 过滤之外）补收录。任何失败整体降级为
     * 基础收录并返回 null（无签名→本轮必走全量枚举且不写缓存）。
     *
     * @return 结构探针（全局签名 + 每表行级信号）：DDL 信号列（schema/table/类型/引擎/
     *         创建时间/注释/排序规则）按目录序拼接；刻意排除 table_rows/size_bytes/
     *         auto_increment 易变估算，也排除 update_time——MySQL 8.0 起它随 DML 更新
     *         （非 DDL 信号），进签名会让活跃库永不命中；结构级 staleness 由 TTL 兜底。
     */
    private StructureProbe readMysqlTableMeta(
            InfrastructureSource source,
            Connection connection,
            Map<String, TableIdentity> tables) {
        Map<String, TableMeta> found = new LinkedHashMap<>();
        StringBuilder structureSignal = new StringBuilder();
        Map<String, String> rowSigByKey = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement()) {
            if (statement == null) {
                return null;
            }
            try (ResultSet rows = statement.executeQuery(MYSQL_TABLES_META_SQL)) {
                if (rows == null) {
                    return null;
                }
                while (rows.next()) {
                    String schema = rows.getString(1);
                    String table = rows.getString(2);
                    if (schema == null || schema.trim().isEmpty()
                            || table == null || table.trim().isEmpty()
                            || isSystemSchema(schema)) {
                        continue;
                    }
                    TableMeta meta = new TableMeta();
                    meta.relationKind = "VIEW".equalsIgnoreCase(rows.getString(3))
                            ? "VIEW" : "TABLE";
                    meta.engine = emptyToNull(rows.getString(4));
                    meta.estimatedRows = nonNegative(rows.getString(5));
                    meta.createdAt = cleanDateTime(rows.getString(6));
                    meta.tableComment = emptyToNull(rows.getString(7));
                    meta.autoIncrement = nonNegative(rows.getString(8));
                    meta.collation = emptyToNull(rows.getString(9));
                    meta.sizeBytes = nonNegative(rows.getString(10));
                    found.put(tableKey(schema, table), meta);
                    String key = tableKey(schema, table);
                    String rowSig = key
                            + '\u0000' + meta.relationKind
                            + '\u0000' + meta.engine
                            + '\u0000' + meta.createdAt
                            + '\u0000' + meta.tableComment
                            + '\u0000' + meta.collation;
                    rowSigByKey.put(key, rowSig);
                    structureSignal.append(rowSig).append('\n');
                }
            }
        } catch (Exception exception) {
            // 增强整体可弃：目录差异/权限收窄/驱动能力都不得影响基础收录。
            log.warn("[DEEP-SCAN] mysql table meta enrichment degraded sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return null;
        }
        applyTableMeta(tables, found);
        return new StructureProbe(sha256Hex(structureSignal.toString()), rowSigByKey);
    }

    /**
     * PG 元信息增强（提前执行，兼作结构签名探针）：pg_class 一条只读查询拿 relkind/reltuples；
     * 物化视图/视图不在基础 TABLES_SQL（information_schema 的 BASE TABLE 过滤）里，在此补收录。
     * 任何失败整体降级为基础收录并返回 null（无签名→本轮必走全量枚举且不写缓存）。
     *
     * @return 结构签名 sha256：对象清单（schema/table/relkind）按目录序拼接；reltuples 是
     *         优化器估算（ANALYZE 才变），刻意排除；结构级变更探测由 TTL 兜底。
     */
    private StructureProbe readPostgresTableMeta(
            InfrastructureSource source,
            Connection connection,
            Map<String, TableIdentity> tables) {
        Map<String, TableMeta> found = new LinkedHashMap<>();
        StringBuilder structureSignal = new StringBuilder();
        Map<String, String> rowSigByKey = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement()) {
            if (statement == null) {
                return null;
            }
            try (ResultSet rows = statement.executeQuery(POSTGRES_TABLES_META_SQL)) {
                if (rows == null) {
                    return null;
                }
                while (rows.next()) {
                    String schema = rows.getString(1);
                    String table = rows.getString(2);
                    if (schema == null || schema.trim().isEmpty()
                            || table == null || table.trim().isEmpty()
                            || postgresSystem(schema)) {
                        continue;
                    }
                    TableMeta meta = new TableMeta();
                    meta.relationKind = postgresRelationKind(rows.getString(3));
                    meta.estimatedRows = nonNegative(rows.getString(4));
                    String key = tableKey(schema, table);
                    found.put(key, meta);
                    String rowSig = key + '\u0000' + meta.relationKind;
                    rowSigByKey.put(key, rowSig);
                    structureSignal.append(rowSig).append('\n');
                }
            }
        } catch (Exception exception) {
            log.warn("[DEEP-SCAN] postgres table meta enrichment degraded sourceKey={} type={} msg={}",
                    source.getSourceKey(), exception.getClass().getSimpleName(),
                    exception.getMessage());
            return null;
        }
        applyTableMeta(tables, found);
        return new StructureProbe(sha256Hex(structureSignal.toString()), rowSigByKey);
    }

    /**
     * 表级增量（2026-09-15）：逐脏表取列定义（单表版 SQL 与 bulk 同列序）。
     * 只填 dirty 表的指纹；解析口径与 bulk 循环逐字段一致。
     */
    private void fetchMysqlColumnsForTables(
            Connection connection,
            Set<String> dirtyKeys,
            Map<String, TableIdentity> tables,
            Map<String, DatabaseTableStructureFingerprint> fingerprints,
            Set<String> withColumns) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                resolveMysqlTableScanColumnsSql(connection))) {
            for (String key : dirtyKeys) {
                TableIdentity identity = tables.get(key);
                if (identity == null) {
                    continue;
                }
                statement.setString(1, identity.schemaName);
                statement.setString(2, identity.tableName);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String rowKey = tableKey(rows.getString(1), rows.getString(2));
                        DatabaseTableStructureFingerprint fingerprint =
                                fingerprints.get(rowKey);
                        if (fingerprint == null) {
                            continue;
                        }
                        if (!fingerprintColumn(fingerprint,
                                requiredPositiveInt(rows.getString(3)),
                                required(rows.getString(4)),
                                required(rows.getString(5)),
                                optionalLong(rows.getString(6)),
                                optionalInt(rows.getString(7)),
                                optionalInt(rows.getString(8)),
                                "YES".equalsIgnoreCase(rows.getString(9)),
                                generated(rows.getString(10), rows.getString(11)),
                                containsIgnoreCase(rows.getString(10), "auto_increment"))) {
                            // 该路径无 incomplete 参数：不加入 withColumns 即被
                            // completeFingerprintSha 排除（跳过指纹优化），枚举继续。
                            continue;
                        }
                        withColumns.add(rowKey);
                    }
                }
            }
        }
    }

    /** 表级增量：逐脏表取索引定义（单表版 SQL 与 bulk 同列序）。 */
    private void fetchMysqlIndexesForTables(
            Connection connection,
            Set<String> dirtyKeys,
            Map<String, TableIdentity> tables,
            Map<String, DatabaseTableStructureFingerprint> fingerprints,
            Set<String> incomplete) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                MYSQL_TABLE_SCAN_INDEXES_SQL)) {
            for (String key : dirtyKeys) {
                TableIdentity identity = tables.get(key);
                if (identity == null) {
                    continue;
                }
                statement.setString(1, identity.schemaName);
                statement.setString(2, identity.tableName);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String rowKey = tableKey(rows.getString(1), rows.getString(2));
                        DatabaseTableStructureFingerprint fingerprint =
                                fingerprints.get(rowKey);
                        if (fingerprint == null) {
                            continue;
                        }
                        String columnIdentity = rows.getString(6);
                        if (columnIdentity == null || columnIdentity.trim().isEmpty()) {
                            incomplete.add(rowKey);
                            continue;
                        }
                        String indexName = required(rows.getString(3));
                        if (!fingerprintIndexColumn(fingerprint,
                                indexName,
                                "PRIMARY".equalsIgnoreCase(indexName),
                                "0".equals(rows.getString(4)),
                                requiredPositiveInt(rows.getString(5)),
                                columnIdentity,
                                optionalInt(rows.getString(7)))) {
                            incomplete.add(rowKey);
                        }
                    }
                }
            }
        }
    }

    private static void applyTableMeta(
            Map<String, TableIdentity> tables,
            Map<String, TableMeta> found) {
        for (Map.Entry<String, TableMeta> entry : found.entrySet()) {
            TableIdentity identity = tables.get(entry.getKey());
            if (identity == null) {
                String key = entry.getKey();
                int separator = key.indexOf('\u0000');
                identity = new TableIdentity(
                        key.substring(0, separator), key.substring(separator + 1));
                tables.put(key, identity);
            }
            identity.meta = entry.getValue();
        }
    }

    /** 源级结构签名缓存条目：仅最近一次全量扫描的成果，命中即免 columns/indexes 重枚举。 */
    private static final class CachedStructureScan {
        final String signatureSha;
        /** 完整采集（有列且索引无缺）的表 key → 结构指纹 sha256。 */
        final Map<String, String> fingerprintShaByKey;
        /** 每表行级信号（表级增量 diff 用；重启恢复/PG 场景可为空=退化为整源全量）。 */
        final Map<String, String> rowSigByKey;
        final Instant fullScanAt;

        CachedStructureScan(String signatureSha,
                            Map<String, String> fingerprintShaByKey,
                            Map<String, String> rowSigByKey,
                            Instant fullScanAt) {
            this.signatureSha = signatureSha;
            this.fingerprintShaByKey = Collections.unmodifiableMap(
                    new LinkedHashMap<>(fingerprintShaByKey));
            this.rowSigByKey = rowSigByKey == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(rowSigByKey));
            this.fullScanAt = fullScanAt;
        }

        String getSignatureSha() {
            return signatureSha;
        }

        Map<String, String> getFingerprintShaByKey() {
            return fingerprintShaByKey;
        }

        Map<String, String> getRowSigByKey() {
            return rowSigByKey;
        }

        Instant getFullScanAt() {
            return fullScanAt;
        }
    }

    /** 结构探针结果：全局签名 + 每表行级信号（表级增量 diff 的两侧输入）。 */
    private static final class StructureProbe {
        final String signatureSha;
        final Map<String, String> rowSigByKey;

        StructureProbe(String signatureSha, Map<String, String> rowSigByKey) {
            this.signatureSha = signatureSha;
            this.rowSigByKey = rowSigByKey == null
                    ? Collections.emptyMap() : rowSigByKey;
        }
    }

    /**
     * 表级增量：diff 上一轮行级信号，返回行级信号变化（新增/变更）的表 key。
     * 上一轮消失的表不在此列——它们已不在当前 tables 集中，投影自然缺席，
     * 由 reconcile 标记 inactive。
     */
    private static Set<String> dirtyRowKeys(Map<String, String> previousRowSigs,
                                            Map<String, String> currentRowSigs) {
        Set<String> dirty = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : currentRowSigs.entrySet()) {
            if (!entry.getValue().equals(previousRowSigs.get(entry.getKey()))) {
                dirty.add(entry.getKey());
            }
        }
        return dirty;
    }

    private static final int INCREMENTAL_DIRTY_TABLES = 500;

    private static String structureCacheKey(InfrastructureSource source) {
        return source.getSourceKey() + '\u0000' + source.getProductType().name();
    }

    /**
     * 取缓存：内存未命中时尝试从持久化仓恢复（重启/发版后首轮即跳过全量枚举）。
     * 恢复条目回填内存，后续轮次与普通命中同路径。
     */
    private CachedStructureScan cachedStructureScan(InfrastructureSource source) {
        CachedStructureScan cached = structureScanCache.get(structureCacheKey(source));
        if (cached != null || structureSignatureStore == null
                || structureSkipTtlSeconds <= 0) {
            return cached;
        }
        try {
            StructureSignatureStore.StoredStructureSignature stored =
                    structureSignatureStore.load(source.getSourceKey());
            if (stored == null || stored.getSignatureSha() == null
                    || stored.getFingerprintShaByKey().isEmpty()) {
                return null;
            }
            cached = new CachedStructureScan(stored.getSignatureSha(),
                    stored.getFingerprintShaByKey(), Collections.emptyMap(),
                    stored.getFullScanAt());
            structureScanCache.put(structureCacheKey(source), cached);
            log.info("[DEEP-SCAN] structure signature restored from scan_state "
                            + "sourceKey={} tables={} ageSeconds={}",
                    source.getSourceKey(), stored.getFingerprintShaByKey().size(),
                    Duration.between(stored.getFullScanAt(), clock.instant()).getSeconds());
            return cached;
        } catch (RuntimeException exception) {
            log.warn("[DEEP-SCAN] structure signature restore failed (non-fatal) "
                            + "sourceKey={} msg={}",
                    source.getSourceKey(), exception.getMessage());
            return null;
        }
    }

    private boolean withinSkipTtl(InfrastructureSource source, CachedStructureScan cached) {
        if (structureSkipTtlSeconds <= 0) {
            return false;
        }
        long ageSeconds = Duration.between(cached.fullScanAt, clock.instant()).getSeconds();
        // 按源散列抖动：把「同批缓存→同批到期→同一轮并发全量」的 30 分钟全量扫描波
        // 打散成错峰（2026-09-14 产线实证：相位对齐的 TTL 到期波让老年代 60s 内被灌 44%）。
        long jitter = Math.floorMod(
                31L * source.getSourceKey().hashCode()
                        + source.getProductType().name().hashCode(),
                Math.max(1, structureSkipTtlSeconds));
        return ageSeconds <= structureSkipTtlSeconds + jitter;
    }

    private void storeStructureScan(InfrastructureSource source,
                                    String structureSig,
                                    Map<String, String> fingerprintShaByKey,
                                    Map<String, String> rowSigByKey) {
        if (structureSig == null || structureSkipTtlSeconds <= 0) {
            // 诊断留痕：区分「签名缺失」与「TTL 关闭」两条不存储路径。
            log.info("[DEEP-SCAN] structure cache store skipped sourceKey={} sigNull={} ttlSeconds={}",
                    source.getSourceKey(), structureSig == null, structureSkipTtlSeconds);
            return;
        }
        if (structureScanCache.size() >= STRUCTURE_SCAN_CACHE_MAX_ENTRIES) {
            // 粗粒度自愈：源数突变整体清空，最坏退回一轮全量扫描。
            structureScanCache.clear();
        }
        CachedStructureScan cached = new CachedStructureScan(
                structureSig, fingerprintShaByKey, rowSigByKey, clock.instant());
        structureScanCache.put(structureCacheKey(source), cached);
        if (structureSignatureStore != null) {
            structureSignatureStore.save(source.getSourceKey(), structureSig,
                    cached.getFingerprintShaByKey(), cached.getFullScanAt());
        }
        // 2026-11-29：这里打的是「结构完整（有列+索引）的表数」，不是表总数。
        // 只读账号无列权限时它会为 0 而表其实是全的（数据目录 2866 项）——旧措辞 tables=0
        // 会被误读成「又丢表了」，故显式标注 completeTables。
        log.info("[DEEP-SCAN] structure signature cached sourceKey={} completeTables={} sig={}.. ttlSeconds={}",
                source.getSourceKey(), fingerprintShaByKey.size(),
                structureSig.substring(0, 8), structureSkipTtlSeconds);
    }

    /**
     * 全量枚举后提炼「完整表 key → 指纹 sha256」：仅收有列且索引无缺的表
     * （与旧内联判定 withColumns && !incomplete 语义一致），命中路径据此免重算 sha。
     */
    private static Map<String, String> completeFingerprintSha(
            Map<String, DatabaseTableStructureFingerprint> fingerprints,
            Set<String> withColumns,
            Set<String> incomplete) {
        Map<String, String> shaByKey = new LinkedHashMap<>();
        for (Map.Entry<String, DatabaseTableStructureFingerprint> entry
                : fingerprints.entrySet()) {
            if (withColumns.contains(entry.getKey())
                    && !incomplete.contains(entry.getKey())) {
                shaByKey.put(entry.getKey(), entry.getValue().sha256());
            }
        }
        return shaByKey;
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            // JVM 必带 SHA-256；不可达路径。
            throw new IllegalStateException(exception);
        }
    }

    private static String postgresRelationKind(String relkind) {
        if ("v".equals(relkind)) {
            return "VIEW";
        }
        if ("m".equals(relkind)) {
            return "MATERIALIZED_VIEW";
        }
        if ("p".equals(relkind)) {
            return "PARTITIONED_TABLE";
        }
        return "TABLE";
    }

    private static String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private static String nonNegative(String value) {
        // 目录预估值可能是 null/-1（从未 ANALYZE）——不可得就不谎报。
        Long parsed = optionalLong(value);
        return parsed == null || parsed < 0L ? null : parsed.toString();
    }

    private static String cleanDateTime(String value) {
        String text = emptyToNull(value);
        // JDBC 对 DATETIME/TIMESTAMP 的 getString 可能带 ".0" 小数秒尾巴，落库前清洗。
        if (text != null && text.endsWith(".0")) {
            return text.substring(0, text.length() - 2);
        }
        return text;
    }

    /**
     * 2026-09-01 元信息回填：按 schema 计数 TABLE 资源，回填对应 DATABASE 的 tableCount。
     * 统计与回填同一轮 resources（无额外查询）；替换对象重建后跳过 identity 重验（同名同键）。
     */
    private void backfillDatabaseTableCounts(List<ScannedInfrastructureResource> resources,
                                              InfrastructureProductType product) {
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (ScannedInfrastructureResource resource : resources) {
            if (resource.getResourceType() != InfrastructureResourceType.TABLE) {
                continue;
            }
            String schema = resource.getParentPath() == null ? "" : resource.getParentPath();
            counts.merge(schema, 1, Integer::sum);
        }
        if (counts.isEmpty()) {
            return;
        }
        for (int index = 0; index < resources.size(); index++) {
            ScannedInfrastructureResource database = resources.get(index);
            if (database.getResourceType() != InfrastructureResourceType.DATABASE) {
                continue;
            }
            Integer count = counts.get(database.getResourceName());
            if (count == null) {
                continue;
            }
            try {
                java.util.Map<String, String> attributes = attributeValidator.validate(product,
                        InfrastructureResourceType.DATABASE,
                        java.util.Collections.singletonMap("tableCount", String.valueOf(count)));
                resources.set(index, ScannedInfrastructureResource.builder()
                        .resourceType(database.getResourceType())
                        .resourceName(database.getResourceName())
                        .parentPath(database.getParentPath())
                        .safeAttributes(attributes)
                        .build());
            } catch (RuntimeException ignored) {
                // 单库属性校验失败不打断整轮收录
            }
        }
    }

    private Map<String, String> tableAttributes(
            InfrastructureProductType product,
            TableIdentity table) {
        Map<String, Object> raw = new LinkedHashMap<>();
        TableMeta meta = table.meta;
        raw.put("relationKind", meta != null && meta.relationKind != null
                ? meta.relationKind : "TABLE");
        if (meta != null) {
            if (meta.estimatedRows != null) {
                raw.put("estimatedRows", meta.estimatedRows);
            }
            if (meta.engine != null) {
                raw.put("engine", meta.engine);
            }
            if (meta.tableComment != null) {
                raw.put("tableComment", truncate(meta.tableComment, 500));
            }
            if (meta.createdAt != null) {
                raw.put("createdAt", meta.createdAt);
            }
            // 2026-09-01 元信息补采：自增值/排序规则/数据大小（MySQL 系统目录只读）
            if (meta.autoIncrement != null) {
                raw.put("autoIncrement", meta.autoIncrement);
            }
            if (meta.collation != null) {
                raw.put("collation", meta.collation);
            }
            if (meta.sizeBytes != null) {
                raw.put("sizeBytes", meta.sizeBytes);
            }
        }
        try {
            return attributeValidator.validate(product, InfrastructureResourceType.TABLE, raw);
        } catch (RuntimeException exception) {
            // 单表属性（如表注释含 URL/凭据形文本）校验失败不得打断整轮收录：
            // 先剥 comment 重试，仍失败则裸收录。
            log.warn("[DEEP-SCAN] table attributes rejected, retrying without comment table={}.{}",
                    table.schemaName, table.tableName);
            raw.remove("tableComment");
            try {
                return attributeValidator.validate(product, InfrastructureResourceType.TABLE, raw);
            } catch (RuntimeException second) {
                log.warn("[DEEP-SCAN] table attributes rejected entirely table={}.{}",
                        table.schemaName, table.tableName);
                return Collections.emptyMap();
            }
        }
    }

    private static String truncate(String value, int maximum) {
        return value.length() <= maximum ? value : value.substring(0, maximum);
    }

    private static void report(
            Consumer<InfrastructureScanProgress> progressObserver,
            String stage,
            String status,
            int processedResources,
            int totalResources) {
        progressObserver.accept(new InfrastructureScanProgress(
                stage, status, processedResources, totalResources));
    }

    private static void requireTableIdentity(String schema, String table) {
        if (schema == null || schema.trim().isEmpty()
                || table == null || table.trim().isEmpty()) {
            throw verificationFailure();
        }
    }

    private static String tableKey(String schema, String table) {
        requireTableIdentity(schema, table);
        return schema + '\u0000' + table;
    }

    /**
     * 2026-11-29 2.0.372：结构指纹的列签名遇非法标识符（空/超长/控制字符）**不得中断整库扫描**。
     * 生产实证：PG 表达式索引经 {@code pg_get_indexdef(...,pretty=true)} 返回带换行的表达式，
     * {@link DatabaseTableStructureFingerprint} 的 requireToken 抛 IllegalArgumentException，
     * 被 scanInsideResolver 兜底成整源 FAILED（重启后 176 次）——一个怪索引拖死整个库的目录刷新。
     * 处理：返回 false 由调用方把该表记入 incomplete（跳过指纹优化，枚举继续），并留 WARN。
     */
    static boolean fingerprintColumn(DatabaseTableStructureFingerprint fingerprint,
                                     int position, String name, String normalizedType,
                                     Long length, Integer precision, Integer scale,
                                     boolean nullable, boolean generated, boolean autoIncrement) {
        try {
            fingerprint.column(position, name, normalizedType, length, precision, scale,
                    nullable, generated, autoIncrement);
            return true;
        } catch (IllegalArgumentException invalidMetadata) {
            log.warn("[DEEP-SCAN] unusable column signature name={} length={} reason={}",
                    name, name == null ? -1 : name.length(), invalidMetadata.getMessage());
            return false;
        }
    }

    /** 索引签名的同款护栏（见 {@link #fingerprintColumn}）。 */
    static boolean fingerprintIndexColumn(DatabaseTableStructureFingerprint fingerprint,
                                          String indexName, boolean primary, boolean unique,
                                          int position, String columnIdentity,
                                          Integer prefixLength) {
        try {
            fingerprint.indexColumn(indexName, primary, unique, position, columnIdentity,
                    prefixLength);
            return true;
        } catch (IllegalArgumentException invalidMetadata) {
            log.warn("[DEEP-SCAN] unusable index signature index={} identityLength={} reason={}",
                    indexName, columnIdentity == null ? -1 : columnIdentity.length(),
                    invalidMetadata.getMessage());
            return false;
        }
    }

    private static String required(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw verificationFailure();
        }
        return value;
    }

    private static int requiredPositiveInt(String value) {
        Integer parsed = optionalInt(value);
        if (parsed == null || parsed <= 0) {
            throw verificationFailure();
        }
        return parsed;
    }

    private static Integer optionalInt(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException exception) {
            throw verificationFailure();
        }
    }

    private static Long optionalLong(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException exception) {
            throw verificationFailure();
        }
    }

    /**
     * Detect whether the MySQL server backing this connection exposes the
     * {@code generation_expression} column in {@code information_schema.columns}.
     * The column was introduced in MySQL 5.7; older servers (or proxies like
     * PolarDB running in MySQL 5.6 compat mode) will reject any query that
     * references it.
     * <p>
     * The result is cached per-Connection using a client-side IdentityHashMap
     * to avoid repeated metadata round-trips within a single scan cycle.
     */
    private static boolean supportsGenerationExpression(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                MYSQL_GENERATION_EXPRESSION_PROBE_SQL);
             ResultSet rows = statement.executeQuery()) {
            return rows.next() && rows.getInt(1) > 0;
        }
    }

    /**
     * Return the appropriate column-metadata SQL for this MySQL connection.
     * Falls back to the legacy variant (CAST NULL AS generation_expression)
     * when the server is older than 5.7.
     */
    private static String resolveMysqlColumnsSql(Connection connection) throws SQLException {
        return supportsGenerationExpression(connection)
                ? MYSQL_COLUMNS_SQL : MYSQL_COLUMNS_SQL_LEGACY;
    }

    /** 表级增量（2026-09-15）：单表版列 SQL，与 bulk 同列序，generation 探针同款分档。 */
    private static String resolveMysqlTableScanColumnsSql(Connection connection) throws SQLException {
        return supportsGenerationExpression(connection)
                ? MYSQL_TABLE_SCAN_COLUMNS_SQL : MYSQL_TABLE_SCAN_COLUMNS_SQL_LEGACY;
    }

    /**
     * Return the appropriate single-table column-metadata SQL for this MySQL
     * connection.
     */
    private static String resolveMysqlTableColumnsSql(Connection connection) throws SQLException {
        return supportsGenerationExpression(connection)
                ? MYSQL_TABLE_COLUMNS_SQL : MYSQL_TABLE_COLUMNS_SQL_LEGACY;
    }

    private static boolean generated(String extra, String expression) {
        return containsIgnoreCase(extra, "generated")
                || (expression != null && !expression.trim().isEmpty());
    }

    private static boolean generatedPostgres(String generation, String identity) {
        return hasText(identity)
                || hasText(generation) && !"NEVER".equalsIgnoreCase(generation);
    }

    private static boolean containsIgnoreCase(String value, String expected) {
        return value != null
                && value.toLowerCase(Locale.ROOT).contains(expected);
    }

    private static final class TableIdentity {
        private final String schemaName;
        private final String tableName;
        private LogicalTableNameClassifier.Match match;
        private TableMeta meta;

        private TableIdentity(String schemaName, String tableName) {
            this.schemaName = schemaName;
            this.tableName = tableName;
        }
    }

    /** 单表目录元信息（增强属性）：全部字段可空，空=该产物不可得，调用方不填对应属性。 */
    private static final class TableMeta {
        private String relationKind;
        private String estimatedRows;
        private String engine;
        private String tableComment;
        private String createdAt;
        private String autoIncrement;
        private String collation;
        private String sizeBytes;
    }

    private static final class TableColumnMetadata {
        private final int position;
        private final String name;
        private final String type;
        private final Long length;
        private final Integer precision;
        private final Integer scale;
        private final boolean nullable;
        private final boolean generated;
        private final boolean autoIncrement;
        private final String comment;
        private final String defaultValue;
        private Integer primaryKeyPosition;

        private TableColumnMetadata(
                int position,
                String name,
                String type,
                Long length,
                Integer precision,
                Integer scale,
                boolean nullable,
                boolean generated,
                boolean autoIncrement,
                String comment,
                String defaultValue) {
            this.position = position;
            this.name = name;
            this.type = type;
            this.length = length;
            this.precision = precision;
            this.scale = scale;
            this.nullable = nullable;
            this.generated = generated;
            this.autoIncrement = autoIncrement;
            this.comment = comment;
            this.defaultValue = defaultValue;
        }

        private InfrastructureTableColumnVO toVO() {
            return new InfrastructureTableColumnVO(
                    name, type, length, precision, scale, nullable,
                    defaultValue, primaryKeyPosition, generated,
                    autoIncrement, comment);
        }
    }

    private static final class TableIndexMetadata {
        private final String name;
        private final boolean primary;
        private final boolean unique;
        private final List<String> columns = new ArrayList<>();
        private final List<Integer> prefixLengths = new ArrayList<>();

        private TableIndexMetadata(
                String name, boolean primary, boolean unique) {
            this.name = name;
            this.primary = primary;
            this.unique = unique;
        }

        private void add(
                int position, String column, Integer prefixLength) {
            if (position != columns.size() + 1) {
                throw verificationFailure();
            }
            columns.add(column);
            prefixLengths.add(prefixLength);
        }

        private InfrastructureTableIndexVO toVO() {
            return new InfrastructureTableIndexVO(
                    name, primary, unique, columns, prefixLengths);
        }
    }

    private void add(List<ScannedInfrastructureResource> resources,
                     InfrastructureResourceType type, String name, String parent) {
        if (name == null || name.trim().isEmpty()
                || (type == InfrastructureResourceType.TABLE
                && (parent == null || parent.trim().isEmpty()))) {
            throw verificationFailure();
        }
        if ((type == InfrastructureResourceType.SCHEMA || type == InfrastructureResourceType.DATABASE)
                && (isSystemSchema(name))) {
            return;
        }
        ScannedInfrastructureResource added = ScannedInfrastructureResource.builder()
                .resourceType(type).resourceName(name).parentPath(parent)
                .safeAttributes(Collections.emptyMap()).build();
        identityValidator.validateResource(added);
        for (ScannedInfrastructureResource existing : resources) {
            if (existing.getResourceType() == type
                    && existing.getResourceName().equals(name)
                    && equal(existing.getParentPath(), parent)) {
                return;
            }
        }
        resources.add(added);
    }

    private Set<InfrastructureResourceType> validateRequested(
            InfrastructureSource source, Set<InfrastructureResourceType> requested) {
        if (source == null || source.getProductType() == null || requested == null || requested.isEmpty()
                || requested.contains(null) || !PRODUCTS.contains(source.getProductType())) {
            throw invalidRequest();
        }
        validateSourceIdentity(source, false);
        Set<InfrastructureResourceType> allowed = RESOURCE_TYPES.get(source.getProductType());
        Set<InfrastructureResourceType> result = EnumSet.noneOf(InfrastructureResourceType.class);
        for (InfrastructureResourceType type : requested) {
            if (type == null || !allowed.contains(type)) {
                throw invalidRequest();
            }
            result.add(type);
        }
        if (!result.contains(InfrastructureResourceType.INSTANCE)) {
            result.add(InfrastructureResourceType.INSTANCE);
        }
        return result;
    }

    private void validateTarget(InfrastructureSource source,
                                InfrastructureVerificationTarget target,
                                InfrastructureVerifyScope scope) {
        if (source == null || target == null || scope == null || target.getProductType() == null
                || target.getResourceType() == null || !PRODUCTS.contains(target.getProductType())
                || !PRODUCTS.contains(source.getProductType())
                || target.getProductType() != source.getProductType()
                || !RESOURCE_TYPES.get(source.getProductType()).contains(target.getResourceType())) {
            throw invalidRequest();
        }
        validateSourceIdentity(source, true);
        if (target.getResourceName() == null || target.getResourceName().trim().isEmpty()
                || target.getResourceType() == InfrastructureResourceType.TABLE
                && (target.getParentPath() == null || target.getParentPath().trim().isEmpty())
                || target.getResourceType() != InfrastructureResourceType.TABLE
                && target.getParentPath() != null && !target.getParentPath().trim().isEmpty()) {
            throw invalidRequest();
        }
        identityValidator.validateResource(ScannedInfrastructureResource.builder()
                .resourceType(target.getResourceType())
                .resourceName(target.getResourceName())
                .parentPath(normalizedParent(target.getParentPath()))
                .safeAttributes(Collections.emptyMap()).build());
    }

    private boolean supportedSource(InfrastructureSource source) {
        if (source.getProviderType() == InfrastructureProviderType.ALIYUN) {
            return source.getProductType() == InfrastructureProductType.RDS
                    || source.getProductType() == InfrastructureProductType.POLARDB;
        }
        return source.getProviderType() == InfrastructureProviderType.NACOS
                && source.getProductType() != InfrastructureProductType.RDS
                && source.getProductType() != InfrastructureProductType.POLARDB;
    }

    private ScannedInfrastructureResource instance(InfrastructureSource source) {
        identityValidator.validateSource(source);
        ScannedInfrastructureResource resource = ScannedInfrastructureResource.builder()
                .resourceType(InfrastructureResourceType.INSTANCE)
                .resourceName(source.getInstanceId())
                .parentPath(null)
                .safeAttributes(attributeValidator.validate(source.getProductType(),
                        InfrastructureResourceType.INSTANCE, source.getSafeAttributes()))
                .build();
        identityValidator.validateResource(resource);
        return resource;
    }

    private Connection openConnection(InfrastructureSource source,
                                     ResolvedInfrastructureConnection resolved) throws SQLException {
        Map<String, String> fields = resolved.getSafeFields();
        String endpoint = fields.get("url");
        String username = fields.get("username");
        String passwordKey = "password";
        // 部分 Nacos 配置使用 host/rwUser 字段命名而非 url/username，做兼容回退
        if (endpoint == null || endpoint.trim().isEmpty()) {
            endpoint = fields.get("host");
        }
        if (username == null || username.trim().isEmpty()) {
            username = fields.get("rwUser");
        }
        if ("READ_ONLY_PREFIX".equals(fields.get("credentialMode"))) {
            // 20260921 校准（prd mysql_inter_conn 9 条实锤）：混合形态文件 ro_user +
            // ro_passwd 齐全但无 ro_host——解析器读写分支对这种形态落的是 host 键，
            // 只读账号连的仍是同一实例（「无 ro_host 仍用 host 端点」）。此前 roHost
            // 缺失直接抛凭据缺失 → 探针从未连上却被译成「可连接但权限受限」，
            // 这批连接的证明永不可刷新。注意显式取 host 键而非沿用上面的 url 回退
            // 结果——url 可能是完整 JDBC URL，jdbcUrl() 会二次拼 scheme。
            endpoint = fields.get("roHost");
            if (endpoint == null || endpoint.trim().isEmpty()) {
                endpoint = fields.get("host");
            }
            username = fields.get("roUser");
            passwordKey = "ro_passwd";
            if (endpoint == null || endpoint.trim().isEmpty()
                    || username == null || username.trim().isEmpty()) {
                throw requiredCredential();
            }
            endpoint = jdbcUrl(source.getProductType(), endpoint,
                    databaseOf(source.getProductType(), fields));
        } else if (endpoint != null && !endpoint.trim().isEmpty()
                && !endpoint.startsWith("jdbc:")) {
            // host 字段是裸 host:port（非完整 JDBC URL），需要补全 JDBC scheme
            endpoint = jdbcUrl(source.getProductType(), endpoint,
                    databaseOf(source.getProductType(), fields));
        }
        if (endpoint == null || endpoint.trim().isEmpty()
                || username == null || username.trim().isEmpty()
                || resolved.getState() != SecretState.AVAILABLE) {
            throw requiredCredential();
        }
        String password;
        try {
            password = resolved.reveal(passwordKey);
        } catch (BizException exception) {
            throw requiredCredential();
        }
        if (password.trim().isEmpty()) {
            throw requiredCredential();
        }
        InfrastructureCancelContext.checkCancelled();
        Connection raw = connectionFactory.open(endpoint, username, password);
        return wrapCancellableConnection(raw, 30);
    }

    private static boolean isOracleUnknownColumn(SQLException exception) {
        if (exception == null) {
            return false;
        }
        if (exception.getErrorCode() == 904) {
            return true;
        }
        String msg = exception.getMessage();
        if (msg == null) {
            return false;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("ora-00904")
                || lower.contains("invalid identifier")
                || lower.contains("unknown column");
    }

    /**
     * 为底层 JDBC {@link Connection} 套一层轻量级动态代理：
     * 每次创建 {@link Statement}/{@link PreparedStatement} 时按 {@link InfrastructureCancelContext}
     * 剩余截止时间设置 {@code queryTimeout}，并在 {@code execute*} 期间自动注册
     * {@link InfrastructureCancelContext#registerStatement(Statement)}，确保取消请求真正下发
     * {@code Statement.cancel()} 终止数据库侧查询。
     */
    private static final class CancellableConnectionHandler implements java.lang.reflect.InvocationHandler {
        final Connection delegate;
        final int preferredTimeoutSeconds;

        CancellableConnectionHandler(Connection delegate, int preferredTimeoutSeconds) {
            this.delegate = delegate;
            this.preferredTimeoutSeconds = preferredTimeoutSeconds;
        }

        @Override
        public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Throwable {
            String name = method.getName();
            boolean createsStatement = "createStatement".equals(name)
                    || "prepareStatement".equals(name)
                    || "prepareCall".equals(name);
            if (createsStatement) {
                InfrastructureCancelContext.checkCancelled();
            }
            Object result;
            try {
                result = method.invoke(delegate, args);
            } catch (java.lang.reflect.InvocationTargetException invocation) {
                throw invocation.getTargetException();
            }
            if (createsStatement && result instanceof Statement) {
                Statement rawStmt = (Statement) result;
                InfrastructureCancelContext.applyQueryTimeout(rawStmt, preferredTimeoutSeconds);
                return wrapCancellableStatement(rawStmt, method.getReturnType());
            }
            return result;
        }
    }

    static Connection wrapCancellableConnection(final Connection delegate, final int preferredTimeoutSeconds) {
        if (delegate == null) {
            return null;
        }
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                new CancellableConnectionHandler(delegate, preferredTimeoutSeconds));
    }

    private static Connection unwrapConnection(Connection connection) {
        if (connection != null && java.lang.reflect.Proxy.isProxyClass(connection.getClass())) {
            java.lang.reflect.InvocationHandler handler =
                    java.lang.reflect.Proxy.getInvocationHandler(connection);
            if (handler instanceof CancellableConnectionHandler) {
                return ((CancellableConnectionHandler) handler).delegate;
            }
        }
        return connection;
    }

    private static Statement wrapCancellableStatement(
            final Statement delegate, Class<?> declaredType) {
        Class<?> iface = PreparedStatement.class.isAssignableFrom(declaredType)
                || delegate instanceof PreparedStatement
                ? PreparedStatement.class : Statement.class;
        return (Statement) java.lang.reflect.Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.startsWith("execute")) {
                        InfrastructureCancelContext.checkCancelled();
                        try (InfrastructureCancelContext.Scope ignored =
                                InfrastructureCancelContext.registerStatement(delegate)) {
                            InfrastructureCancelContext.checkCancelled();
                            return method.invoke(delegate, args);
                        } catch (java.lang.reflect.InvocationTargetException invocation) {
                            throw invocation.getTargetException();
                        }
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (java.lang.reflect.InvocationTargetException invocation) {
                        throw invocation.getTargetException();
                    }
                });
    }

    private String jdbcUrl(InfrastructureProductType product, String endpoint, String database) {
        // 2026-11-29：Oracle 用 thin 驱动的 @//host:port/serviceName 形态；
        // SQL Server 用标准 host:port;databaseName= 形态。
        if (isOracle(product)) {
            return oracleJdbcUrl(endpoint, database);
        }
        if (isSqlServer(product)) {
            return sqlServerJdbcUrl(endpoint, database);
        }
        String scheme = isPostgres(product) ? "jdbc:postgresql://" : "jdbc:mysql://";
        String url = scheme + endpoint;
        if (isPostgres(product)) {
            // PostgreSQL 的 catalog 是库级隔离：连哪个库就只能看哪个库的表。
            // 配置的 database（业务库）优先；缺省才连 postgres 维护库——因为 PG 驱动在
            // 路径为空时会以 username 当库名，只读账号没有同名库会直接报
            // "database ops_readonly does not exist"，postgres 维护库保证存在。
            int slash = url.indexOf("//");
            String prefix = slash >= 0 ? url.substring(0, slash + 2) : "";
            String rest = slash >= 0 ? url.substring(slash + 2) : url;
            int pathStart = rest.indexOf('/');
            if (pathStart < 0 || rest.substring(pathStart + 1).trim().isEmpty()) {
                String db = database == null || database.trim().isEmpty()
                        ? "postgres" : database.trim();
                if (!db.matches("[A-Za-z0-9._-]+")) {
                    throw invalidRequest();
                }
                url = prefix + (pathStart >= 0 ? rest.substring(0, pathStart + 1) : rest + "/")
                        + db;
            }
        }
        return url;
    }

    private SourceLocator rebuildLocator(InfrastructureSource source) {
        SourceLocator original = source.getConnectionLocator();
        return new SourceLocator(original.getConnectionId(), original.getConnectionSourceKey(),
                source.getRegionId(), source.getInstanceId(), source.getInstanceName(),
                source.getNamespaceId(), source.getNamespaceName(), source.getGroup(), source.getDataId(),
                original.getConfigFormat(), original.getCategory(), source.getProductType().name());
    }

    private ReadOnlyCredentialVerifier verifier(InfrastructureProductType product) {
        ReadOnlyCredentialVerifier verifier = verifiers.get(product);
        if (verifier == null) {
            throw verificationFailure();
        }
        return verifier;
    }

    private void prepareReadOnlySession(
            InfrastructureSource source, Connection connection) {
        // 政策修订（2026-08-21 产品 owner 确认）：扫描/元数据访问不再要求账号可证明
        // 只读——测试环境任意账号可用；生产环境带写权限的连接允许用于元数据扫描
        // （资源定位/生成）。无写保证是结构性的（本类对源库只发元数据 SELECT），
        // setReadOnly 为纵深防御：尽力设置，失败仅告警不中断（旧 MySQL 不支持
        // SET SESSION TRANSACTION READ ONLY 时曾中断扫描并被误译凭据失败）。
        String environment = source.getEnvironment();
        if (!"prod".equals(environment) && !"dev".equals(environment)
                && !"qa".equals(environment) && !"uat".equals(environment)) {
            throw invalidRequest();
        }
        try {
            connection.setReadOnly(true);
        } catch (SQLException | RuntimeException bestEffortFailure) {
            log.warn("[DEEP-SCAN] setReadOnly best-effort failed, continue with "
                            + "metadata-only queries sourceKey={} msg={}",
                    source.getSourceKey(), String.valueOf(bestEffortFailure.getMessage()));
        }
    }

    private boolean resourceMatches(InfrastructureVerificationTarget target,
                                    InfrastructureSource source,
                                    ScannedInfrastructureResource resource) {
        if (target.getResourceType() != resource.getResourceType()
                || !target.getResourceName().equals(resource.getResourceName())
                || !equal(normalizedParent(target.getParentPath()),
                normalizedParent(resource.getParentPath()))) {
            return false;
        }
        return target.getResourceKey() == null || target.getResourceKey().trim().isEmpty()
                || target.getResourceKey().equals(keyFactory.resourceKey(source, resource));
    }

    private InfrastructureCatalogErrorCode scheduledPolicyError(
            InfrastructureSource source, Set<InfrastructureResourceType> requested) {
        if (policy == null) {
            return null;
        }
        try {
            policy.requireScheduledScan(source, requested);
            return null;
        } catch (InfrastructureCatalogException exception) {
            return exception.getErrorCode();
        }
    }

    private InfrastructureVerificationResult result(
            InfrastructureSource source,
            InfrastructureVerificationTarget target,
            InfrastructureVerificationStatus status,
            InfrastructureCatalogErrorCode error,
            ScannedInfrastructureResource resource,
            Instant started) {
        return InfrastructureVerificationResult.builder()
                .status(status).sourceKey(source.getSourceKey()).resourceKey(target.getResourceKey())
                .resource(resource).errorCode(error).attemptedAt(started)
                .durationMillis(elapsed(started)).build();
    }

    private InfrastructureScanBatch success(List<ScannedInfrastructureResource> resources, Instant started) {
        return InfrastructureScanBatch.success(resources, started, elapsed(started));
    }

    private long elapsed(Instant started) {
        return Math.max(0L, clock.millis() - started.toEpochMilli());
    }

    private static String parent(InfrastructureVerificationTarget target) {
        return target.getParentPath() == null ? "" : target.getParentPath();
    }

    private static boolean isPostgres(InfrastructureProductType product) {
        return product == InfrastructureProductType.POSTGRESQL
                || product == InfrastructureProductType.POLARDB_POSTGRESQL;
    }

    /**
     * 库/服务名取值口径（2026-11-29）：Oracle 连接解析器把 service_name/sid 落在
     * {@code serviceName} 字段（见 DatabaseConnectionParser），而其余产品落 {@code database}。
     * 扫描器此前只读 database → Oracle 永远用默认 ORCL，真实 PDB 连不上。
     */
    static String databaseOf(InfrastructureProductType product, Map<String, String> fields) {
        if (fields == null) {
            return null;
        }
        if (isOracle(product)) {
            String service = fields.get("serviceName");
            return service != null && !service.trim().isEmpty()
                    ? service : fields.get("database");
        }
        return fields.get("database");
    }

    private static boolean isOracle(InfrastructureProductType product) {
        return product == InfrastructureProductType.ORACLE;
    }

    private static boolean isSqlServer(InfrastructureProductType product) {
        return product == InfrastructureProductType.SQLSERVER;
    }

    /**
     * Oracle thin URL：{@code jdbc:oracle:thin:@//host:port/service}。
     * 配置的 database 若形如 {@code SID} 且注明 sid 用法无法区分——统一按 Service Name
     * 处理（PolarDB-O / RDS-Oracle 均暴露 service），缺省用 {@code ORCL}。
     */
    private static String oracleJdbcUrl(String endpoint, String database) {
        String service = database == null || database.trim().isEmpty()
                ? "ORCL" : database.trim();
        if (!service.matches("[A-Za-z0-9._$-]+")) {
            throw invalidRequest();
        }
        String hostPort = endpoint.contains("://")
                ? endpoint.substring(endpoint.indexOf("://") + 3) : endpoint;
        hostPort = hostPort.replaceFirst("^/+", "");
        return "jdbc:oracle:thin:@//" + hostPort + "/" + service;
    }

    /** SQL Server URL：{@code jdbc:sqlserver://host:port;databaseName=db;encrypt=false}。 */
    private static String sqlServerJdbcUrl(String endpoint, String database) {
        String hostPort = endpoint.contains("://")
                ? endpoint.substring(endpoint.indexOf("://") + 3) : endpoint;
        hostPort = hostPort.replaceFirst("^/+", "");
        String db = database == null ? "" : database.trim();
        if (!db.isEmpty() && !db.matches("[A-Za-z0-9._$-]+")) {
            throw invalidRequest();
        }
        return "jdbc:sqlserver://" + hostPort
                + (db.isEmpty() ? "" : ";databaseName=" + db)
                + ";encrypt=false;trustServerCertificate=true";
    }

    /**
     * 生产脏例(2026-11-30):腾讯 DTS 同步在库内建的内部影子 schema
     * {@code __dst__tencentdb__sync_*}(生产实测 2420+ 个关系,表名是同步服务的哈希、
     * 业务不可读也不是业务表)。它们经 pg_class 中立枚举进了资源中心,把「表」刷成
     * 32 位十六进制名。内部同步 schema 与 pg_toast 同类:系统噪声,不入业务目录。
     */
    private static final String[] INTERNAL_SYNC_SCHEMA_PREFIXES = {"__dst__tencentdb"};

    static boolean postgresSystem(String value) {
        if (value == null) {
            return false;
        }
        if (POSTGRES_SYSTEM_SCHEMAS.contains(value) || value.startsWith("pg_toast")) {
            return true;
        }
        for (String prefix : INTERNAL_SYNC_SCHEMA_PREFIXES) {
            if (value.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSystemSchema(String value) {
        return MYSQL_SYSTEM_SCHEMAS.contains(value) || postgresSystem(value);
    }

    private static boolean equal(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private static String normalizedParent(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private static boolean validLocator(InfrastructureSource source) {
        SourceLocator locator = source.getConnectionLocator();
        return locator != null
                && hasText(locator.getConnectionId())
                && hasText(locator.getConnectionSourceKey())
                && hasText(locator.getConfigFormat())
                && hasText(locator.getCategory())
                && equal(locator.getRegionId(), source.getRegionId())
                && equal(locator.getInstanceId(), source.getInstanceId())
                && equal(locator.getInstanceName(), source.getInstanceName())
                && equal(locator.getNamespaceId(), source.getNamespaceId())
                && equal(locator.getNamespace(), source.getNamespaceName())
                && equal(locator.getGroup(), source.getGroup())
                && equal(locator.getDataId(), source.getDataId())
                && source.getProductType().name().equals(locator.getProductType());
    }

    private void validateSourceIdentity(InfrastructureSource source, boolean requireNacosLocator) {
        identityValidator.validateSource(source);
        attributeValidator.validate(source.getProductType(),
                InfrastructureResourceType.INSTANCE, source.getSafeAttributes());
        if (source.getSourceKey() == null
                || !source.getSourceKey().equals(keyFactory.sourceKey(source))
                || requireNacosLocator && source.getProviderType() == InfrastructureProviderType.NACOS
                && !validLocator(source)) {
            throw invalidRequest();
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    static Properties driverProperties(
            String endpoint,
            String username,
            String password,
            int connectTimeoutSeconds,
            int operationTimeoutSeconds) {
        int connectSeconds = timeoutSeconds(connectTimeoutSeconds);
        // 读超时放宽到 600s:40,206 表的 information_schema.statistics 单查询实测 >5s,
        // 沿用验证的 5s 会让大库每轮断连降级(生产 POLARDB 实测 sqlState=08S01)。
        int operationSeconds = boundedReadTimeout(operationTimeoutSeconds);
        Properties properties = new Properties();
        properties.setProperty("user", username);
        properties.setProperty("password", password);
        if (endpoint.startsWith("jdbc:postgresql:")) {
            properties.setProperty("connectTimeout", String.valueOf(connectSeconds));
            properties.setProperty("socketTimeout", String.valueOf(operationSeconds));
            return properties;
        }
        if (endpoint.startsWith("jdbc:mysql:")) {
            properties.setProperty("connectTimeout", String.valueOf(connectSeconds * 1000));
            properties.setProperty("socketTimeout", String.valueOf(operationSeconds * 1000));
            // T12：扫描大结果集（columns/indexes 单实例数万行）服务端游标分批进堆，
            // 替代驱动默认的全量拉取——512MB 堆宿主的关键内存预算。
            properties.setProperty("useCursorFetch", "true");
            properties.setProperty("defaultFetchSize", "1000");
            return properties;
        }
        // 2026-11-29：Oracle thin 与 SQL Server 的超时口径不同——
        // Oracle 走 oracle.net.CONNECT_TIMEOUT / oracle.jdbc.ReadTimeout（毫秒）；
        // SQL Server 走 loginTimeout（秒）与 socketTimeout（毫秒）。此前未支持会在此抛
        // Unsupported database JDBC endpoint，扫描永远连不上（驱动层假红）。
        if (endpoint.startsWith("jdbc:oracle:thin:")) {
            properties.setProperty("oracle.net.CONNECT_TIMEOUT",
                    String.valueOf(connectSeconds * 1000));
            properties.setProperty("oracle.jdbc.ReadTimeout",
                    String.valueOf(operationSeconds * 1000));
            return properties;
        }
        if (endpoint.startsWith("jdbc:sqlserver:")) {
            properties.setProperty("loginTimeout", String.valueOf(connectSeconds));
            properties.setProperty("socketTimeout", String.valueOf(operationSeconds * 1000));
            return properties;
        }
        properties.clear();
        throw new IllegalArgumentException("Unsupported database JDBC endpoint");
    }

    private static int timeoutSeconds(int value) {
        if (value < 1 || value > 30) {
            throw new IllegalArgumentException(
                    "Infrastructure verification timeout must be between 1 and 30 seconds");
        }
        return value;
    }

    private static Map<InfrastructureProductType, Set<InfrastructureResourceType>> resourceTypes() {
        Map<InfrastructureProductType, Set<InfrastructureResourceType>> map =
                new EnumMap<>(InfrastructureProductType.class);
        map.put(InfrastructureProductType.MYSQL, set(InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.DATABASE, InfrastructureResourceType.TABLE));
        map.put(InfrastructureProductType.POLARDB_MYSQL, map.get(InfrastructureProductType.MYSQL));
        map.put(InfrastructureProductType.POSTGRESQL, set(InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.DATABASE, InfrastructureResourceType.SCHEMA,
                InfrastructureResourceType.TABLE));
        map.put(InfrastructureProductType.POLARDB_POSTGRESQL, map.get(InfrastructureProductType.POSTGRESQL));
        map.put(InfrastructureProductType.RDS, set(InfrastructureResourceType.INSTANCE,
                InfrastructureResourceType.DATABASE, InfrastructureResourceType.SCHEMA,
                InfrastructureResourceType.TABLE));
        map.put(InfrastructureProductType.POLARDB, map.get(InfrastructureProductType.RDS));
        // 2026-11-29：Oracle 的 catalog=Service/SID（DATABASE），owner=SCHEMA，table=TABLE；
        // SQL Server 的 catalog=库（DATABASE），schema=SCHEMA，table=TABLE。两者同形态。
        map.put(InfrastructureProductType.ORACLE, map.get(InfrastructureProductType.RDS));
        map.put(InfrastructureProductType.SQLSERVER, map.get(InfrastructureProductType.RDS));
        return Collections.unmodifiableMap(map);
    }

    private static Set<InfrastructureResourceType> set(InfrastructureResourceType... values) {
        return Collections.unmodifiableSet(EnumSet.copyOf(Arrays.asList(values)));
    }

    private static Map<InfrastructureProductType, ReadOnlyCredentialVerifier> verifierMap(
            Collection<ReadOnlyCredentialVerifier> values) {
        if (values == null) {
            throw new IllegalArgumentException("Read-only credential verifiers are required");
        }
        Map<InfrastructureProductType, ReadOnlyCredentialVerifier> result =
                new EnumMap<>(InfrastructureProductType.class);
        for (ReadOnlyCredentialVerifier value : values) {
            if (value == null) {
                throw new IllegalArgumentException("Read-only credential verifier is required");
            }
            for (InfrastructureProductType product : PRODUCTS) {
                if (value.supports(product)) {
                    if (result.put(product, value) != null) {
                        throw new IllegalArgumentException("Duplicate read-only credential verifier");
                    }
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static <T> T require(T value) {
        if (value == null) {
            throw new IllegalArgumentException("Database scanner dependency is required");
        }
        return value;
    }

    private static InfrastructureCatalogException invalidRequest() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private static InfrastructureCatalogException requiredCredential() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.READONLY_CREDENTIAL_REQUIRED);
    }

    private static InfrastructureCatalogException verificationFailure() {
        return new InfrastructureCatalogException(InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED);
    }

    /**
     * 连接建立阶段 SQLException 的错误码分档（缺陷 H，产线实锤）：
     * sqlState 08xxx 是 SQL 标准的连接异常类（DNS 不可达 / 网络中断 / 连接超时），
     * 译 SOURCE_UNREACHABLE——网络或坐标问题不能谎报为「只读凭据验证失败」，
     * 否则运维会被引导换口令而非查网络。认证拒绝（28000）与无 sqlState 的异常
     * 保守留在 READONLY_VERIFICATION_FAILED（凭据域语义不变）。
     */
    /**
     * SQLException → 目录错误码分档（2026-11-29 细化）。
     *
     * <p>SQLState 08* 默认仍是「网络不可达」（连接拒绝/未知主机/连接超时/无法判明）。
     * 只有**能确证**是「TCP 已连上、读握手包超时」（{@code SocketTimeoutException}
     * 且 message 不含 "connect"）才改判「可达但连不上」。
     *
     * <p>生产实证：mysql_inter_conn(qa) 为 {@code SocketTimeoutException: Read timed out}
     * （宿主 /dev/tcp 3306 端口通）；同配置 uat 为 {@code connect timed out}（TCP 不通）。
     * 此前两者同译 SOURCE_UNREACHABLE，把 qa 错标成不可达。保守判据确保
     * 「没说清楚原因的 08*」仍按不可达处理，不制造新的误判。
     */
    static InfrastructureCatalogErrorCode connectionFailureCode(SQLException exception) {
        String sqlState = exception.getSQLState();
        if (sqlState != null && sqlState.startsWith("08")) {
            return readTimeoutAfterConnect(exception)
                    ? InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED
                    : InfrastructureCatalogErrorCode.SOURCE_UNREACHABLE;
        }
        return InfrastructureCatalogErrorCode.READONLY_VERIFICATION_FAILED;
    }

    /** 原因链里是否有「已连接后的读超时」：SocketTimeoutException 且非 connect 阶段。 */
    private static boolean readTimeoutAfterConnect(Throwable failure) {
        Throwable current = failure;
        int depth = 0;
        while (current != null && depth++ < 10) {
            if (current instanceof java.net.SocketTimeoutException) {
                String message = current.getMessage();
                if (message != null
                        && !message.toLowerCase(java.util.Locale.ROOT).contains("connect")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    @FunctionalInterface
    interface ConnectionFactory {
        Connection open(String endpoint, String username, String password) throws SQLException;
    }

    private static final class DriverManagerConnectionFactory implements ConnectionFactory {
        private final int connectTimeoutSeconds;
        private final int operationTimeoutSeconds;

        private DriverManagerConnectionFactory(
                int connectTimeoutSeconds, int operationTimeoutSeconds) {
            // 2026-11-29：连接超时仍严格 ≤30s；**读超时**放宽到 ≤600s——
            // 之前两处都走 timeoutSeconds()，传入扫描用的 120 会抛
            // "verification timeout must be between 1 and 30"，宿主启动直接失败
            // （全量 20 条 Spring 上下文测试实测红）。
            this.connectTimeoutSeconds = timeoutSeconds(connectTimeoutSeconds);
            this.operationTimeoutSeconds = boundedReadTimeout(operationTimeoutSeconds);
        }

        @Override
        public Connection open(String endpoint, String username, String password) throws SQLException {
            Properties properties = driverProperties(
                    endpoint, username, password,
                    connectTimeoutSeconds, operationTimeoutSeconds);
            try {
                return DriverManager.getConnection(endpoint, properties);
            } finally {
                properties.clear();
            }
        }
    }

    /**
     * 读超时口径（2026-11-29）：连接/验证沿用严格上限 30s，扫描则需要更长——
     * 生产 POLARDB 40,206 表的 information_schema.statistics 单查询 > 5s，
     * 沿用验证的 5s 会让大库每轮 sqlState=08S01 断连、降级成缓存指纹。
     * 这里只放宽**读**超时（≤600s），连接阶段仍由 timeoutSeconds 卡 30s。
     */
    private static int boundedReadTimeout(int value) {
        if (value < 1) {
            return 5;
        }
        return Math.min(value, 600);
    }
}

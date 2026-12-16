package io.github.dengmeiluan.infra.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
@JsonInclude(JsonInclude.Include.NON_NULL)
public class InfrastructureTableMetadataVO {
    String physicalResourceName;
    String environment;
    InfrastructureProviderType providerType;
    String instanceId;
    String instanceName;
    String parentPath;
    Instant inspectedAt;
    String tableComment;
    List<InfrastructureTableColumnVO> columns;
    List<InfrastructureTableIndexVO> indexes;
    /** 1.0.5：完整 DDL（MySQL SHOW CREATE / PG catalog 拼装）；拉取失败为 null（留白不断链）。 */
    String ddl;
    /** 1.0.5：PG 附加定义段（触发器/规则/RLS）；无则为 null。 */
    List<NameText> ddlSections;
    /** 1.0.5：DDL 超 512KB 被截断时置 true（前端标注「已截断」）。 */
    boolean ddlTruncated;
    /**
     * 2026-11-23 v3.3：数据量**估算**（用户实问「这个表预估数据量多少」）。
     *
     * <p>来源是统计目录而非 COUNT(*)：
     * MySQL/MariaDB = {@code information_schema.tables.TABLE_ROWS}（InnoDB 为采样估算），
     * PostgreSQL = {@code pg_class.reltuples}（Vacuum/Analyze 后的统计估算）。
     * 因此该值**不是精确行数**，null = 统计不可得（权限不足/视图/未 ANALYZE），
     * 不是 0。调用方必须按「约」呈现，不能当账实数量用于对账。
     *
     * <p>纪律：只发一条统计目录 SELECT，绝不对业务表发 COUNT(*)（大表会打爆生产）。
     */
    Long estimatedRows;
    /** estimatedRows 的口径说明（如 {@code information_schema.TABLE_ROWS}）；null 时无估算。 */
    String estimatedRowsSource;
    /** PG 系：上次 ANALYZE/VACUUM 时间；null=从未统计或非 PG（MySQL 无此语义）。 */
    Instant statisticsUpdatedAt;
    /** 表数据区字节数（MySQL DATA_LENGTH / PG pg_relation_size / Oracle BLOCKS*8K / MSSQL used_page_count*8K）；不可得时 null。 */
    Long dataBytes;
    /** 表索引区字节数（MySQL INDEX_LENGTH / PG pg_indexes_size / MSSQL non-clustered pages*8K）；不可得时 null。 */
    Long indexBytes;
    /** 表总存储字节数（MySQL DATA+INDEX / PG pg_total_relation_size / Oracle/MSSQL 估算）；不可得时 null。 */
    Long totalBytes;

    /** 旧构造器（无 DDL 字段）委托——历史调用方零改动。 */
    public InfrastructureTableMetadataVO(
            String physicalResourceName,
            String environment,
            InfrastructureProviderType providerType,
            String instanceId,
            String instanceName,
            String parentPath,
            Instant inspectedAt,
            String tableComment,
            List<InfrastructureTableColumnVO> columns,
            List<InfrastructureTableIndexVO> indexes) {
        this(physicalResourceName, environment, providerType, instanceId, instanceName,
                parentPath, inspectedAt, tableComment, columns, indexes, null, null, false);
    }

    public InfrastructureTableMetadataVO(
            String physicalResourceName,
            String environment,
            InfrastructureProviderType providerType,
            String instanceId,
            String instanceName,
            String parentPath,
            Instant inspectedAt,
            String tableComment,
            List<InfrastructureTableColumnVO> columns,
            List<InfrastructureTableIndexVO> indexes,
            String ddl,
            List<NameText> ddlSections,
            boolean ddlTruncated) {
        this(physicalResourceName, environment, providerType, instanceId, instanceName,
                parentPath, inspectedAt, tableComment, columns, indexes, ddl, ddlSections, ddlTruncated,
                null, null, null);
    }

    /** v3.3：行数估算三件构造器，委托全量构造器（存储体量默认 null）。 */
    public InfrastructureTableMetadataVO(
            String physicalResourceName,
            String environment,
            InfrastructureProviderType providerType,
            String instanceId,
            String instanceName,
            String parentPath,
            Instant inspectedAt,
            String tableComment,
            List<InfrastructureTableColumnVO> columns,
            List<InfrastructureTableIndexVO> indexes,
            String ddl,
            List<NameText> ddlSections,
            boolean ddlTruncated,
            Long estimatedRows,
            String estimatedRowsSource,
            Instant statisticsUpdatedAt) {
        this(physicalResourceName, environment, providerType, instanceId, instanceName,
                parentPath, inspectedAt, tableComment, columns, indexes, ddl, ddlSections, ddlTruncated,
                estimatedRows, estimatedRowsSource, statisticsUpdatedAt, null, null, null);
    }

    /** 全量构造器（含行数估算 + 存储体量字节数）。 */
    public InfrastructureTableMetadataVO(
            String physicalResourceName,
            String environment,
            InfrastructureProviderType providerType,
            String instanceId,
            String instanceName,
            String parentPath,
            Instant inspectedAt,
            String tableComment,
            List<InfrastructureTableColumnVO> columns,
            List<InfrastructureTableIndexVO> indexes,
            String ddl,
            List<NameText> ddlSections,
            boolean ddlTruncated,
            Long estimatedRows,
            String estimatedRowsSource,
            Instant statisticsUpdatedAt,
            Long dataBytes,
            Long indexBytes,
            Long totalBytes) {
        this.physicalResourceName = physicalResourceName;
        this.environment = environment;
        this.providerType = providerType;
        this.instanceId = instanceId;
        this.instanceName = instanceName;
        this.parentPath = parentPath;
        this.inspectedAt = inspectedAt;
        this.tableComment = tableComment;
        this.columns = immutableCopy(columns);
        this.indexes = immutableCopy(indexes);
        this.ddl = ddl;
        this.ddlSections = ddlSections == null ? null : immutableCopy(ddlSections);
        this.ddlTruncated = ddlTruncated;
        this.estimatedRows = estimatedRows;
        this.estimatedRowsSource = estimatedRowsSource;
        this.statisticsUpdatedAt = statisticsUpdatedAt;
        this.dataBytes = dataBytes;
        this.indexBytes = indexBytes;
        this.totalBytes = totalBytes;
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

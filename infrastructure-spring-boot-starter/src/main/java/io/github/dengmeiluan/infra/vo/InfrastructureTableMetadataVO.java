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
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

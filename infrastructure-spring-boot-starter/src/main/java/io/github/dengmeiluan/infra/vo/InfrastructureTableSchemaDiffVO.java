package io.github.dengmeiluan.infra.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 跨环境 / 跨变体表结构 Diff 视图对象（严格只读）。
 */
@Value
@JsonInclude(JsonInclude.Include.NON_NULL)
public class InfrastructureTableSchemaDiffVO {

    InfrastructureTableMetadataVO leftMeta;
    InfrastructureTableMetadataVO rightMeta;
    ColumnDiff columnDiff;
    IndexDiff indexDiff;
    Long rowCountDiff;
    Long storageBytesDiff;
    boolean identical;
    List<String> ddlDiffLines;

    public InfrastructureTableSchemaDiffVO(
            InfrastructureTableMetadataVO leftMeta,
            InfrastructureTableMetadataVO rightMeta,
            ColumnDiff columnDiff,
            IndexDiff indexDiff,
            Long rowCountDiff,
            Long storageBytesDiff,
            boolean identical,
            List<String> ddlDiffLines) {
        this.leftMeta = leftMeta;
        this.rightMeta = rightMeta;
        this.columnDiff = columnDiff;
        this.indexDiff = indexDiff;
        this.rowCountDiff = rowCountDiff;
        this.storageBytesDiff = storageBytesDiff;
        this.identical = identical;
        this.ddlDiffLines = immutableCopy(ddlDiffLines);
    }

    @Value
    public static class ColumnDiff {
        List<InfrastructureTableColumnVO> added;
        List<InfrastructureTableColumnVO> removed;
        List<ColumnChange> changed;

        public ColumnDiff(
                List<InfrastructureTableColumnVO> added,
                List<InfrastructureTableColumnVO> removed,
                List<ColumnChange> changed) {
            this.added = immutableCopy(added);
            this.removed = immutableCopy(removed);
            this.changed = immutableCopy(changed);
        }
    }

    @Value
    public static class ColumnChange {
        String name;
        InfrastructureTableColumnVO left;
        InfrastructureTableColumnVO right;
        List<String> changedFields;

        public ColumnChange(
                String name,
                InfrastructureTableColumnVO left,
                InfrastructureTableColumnVO right,
                List<String> changedFields) {
            this.name = name;
            this.left = left;
            this.right = right;
            this.changedFields = immutableCopy(changedFields);
        }
    }

    @Value
    public static class IndexDiff {
        List<InfrastructureTableIndexVO> added;
        List<InfrastructureTableIndexVO> removed;
        List<IndexChange> changed;

        public IndexDiff(
                List<InfrastructureTableIndexVO> added,
                List<InfrastructureTableIndexVO> removed,
                List<IndexChange> changed) {
            this.added = immutableCopy(added);
            this.removed = immutableCopy(removed);
            this.changed = immutableCopy(changed);
        }
    }

    @Value
    public static class IndexChange {
        String name;
        InfrastructureTableIndexVO left;
        InfrastructureTableIndexVO right;
        List<String> changedFields;

        public IndexChange(
                String name,
                InfrastructureTableIndexVO left,
                InfrastructureTableIndexVO right,
                List<String> changedFields) {
            this.name = name;
            this.left = left;
            this.right = right;
            this.changedFields = immutableCopy(changedFields);
        }
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<T>(
                values == null ? Collections.<T>emptyList() : values));
    }
}

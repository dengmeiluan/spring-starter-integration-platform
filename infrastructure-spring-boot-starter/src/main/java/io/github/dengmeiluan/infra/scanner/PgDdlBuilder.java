package io.github.dengmeiluan.infra.scanner;

import io.github.dengmeiluan.infra.vo.NameText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * PG DDL 拼装器（pg_dump 级等价，纯函数无 JDBC——输入为 scanner 侧查好的 catalog 行集）。
 *
 * <p>段落序对齐 pg_dump 习惯：CREATE TABLE（列+表级约束+PARTITION BY+INHERITS+WITH+
 * TABLESPACE）→ CREATE INDEX 段 → COMMENT ON 段；触发器/规则/RLS 走 ddlSections 附加段。</p>
 *
 * <p>锁：PgDdlBuilderTest（serial 折叠/identity/默认值/约束排序/分区/转义/段级降级）。</p>
 */
public final class PgDdlBuilder {

    private PgDdlBuilder() {
    }

    /** 列行（type 已是 format_type 完整形态；identity 为 attidentity 原值 ''/'a'/'d'）。 */
    public static final class ColumnRow {
        public final String name;
        public final String type;
        public final boolean notNull;
        public final String defaultExpr;
        public final String identity;
        public final boolean serialOwned;
        public final String comment;

        public ColumnRow(String name, String type, boolean notNull, String defaultExpr,
                         String identity, boolean serialOwned, String comment) {
            this.name = name;
            this.type = type;
            this.notNull = notNull;
            this.defaultExpr = defaultExpr;
            this.identity = identity == null ? "" : identity;
            this.serialOwned = serialOwned;
            this.comment = comment;
        }
    }

    /** 约束行（definition 为 pg_get_constraintdef 完整文本；contype 用于排序）。 */
    public static final class ConstraintRow {
        public final String name;
        public final String contype;
        public final String definition;

        public ConstraintRow(String name, String contype, String definition) {
            this.name = name;
            this.contype = contype;
            this.definition = definition;
        }
    }

    /** 表级属性（分区键/继承/reloptions/表空间/RLS/表注释；全可空）。 */
    public static final class TableInfo {
        public final String partitionBy;
        public final String parents;
        public final List<String> reloptions;
        public final String tablespace;
        public final boolean rowSecurity;
        public final String comment;
        public final Integer partitionChildCount;

        public TableInfo(String partitionBy, String parents, List<String> reloptions,
                         String tablespace, boolean rowSecurity, String comment,
                         Integer partitionChildCount) {
            this.partitionBy = partitionBy;
            this.parents = parents;
            this.reloptions = reloptions;
            this.tablespace = tablespace;
            this.rowSecurity = rowSecurity;
            this.comment = comment;
            this.partitionChildCount = partitionChildCount;
        }
    }

    /** 拼装产物：DDL 主体 + 附加段（触发器/规则等）。 */
    public static final class BuiltDdl {
        private final String text;
        private final List<NameText> sections;

        BuiltDdl(String text, List<NameText> sections) {
            this.text = text;
            this.sections = Collections.unmodifiableList(sections);
        }

        public String getText() {
            return text;
        }

        public List<NameText> getSections() {
            return sections;
        }
    }

    public static BuiltDdl build(String schema, String table,
                                 List<ColumnRow> columns,
                                 List<ConstraintRow> constraints,
                                 List<String> indexDefs,
                                 TableInfo info,
                                 List<NameText> triggerDefs,
                                 List<NameText> ruleDefs) {
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("columns are required for a table ddl");
        }
        StringBuilder body = new StringBuilder();
        body.append("CREATE TABLE ").append(quoteIdent(schema)).append('.')
                .append(quoteIdent(table)).append(" (\n");
        List<String> lines = new ArrayList<>();
        for (ColumnRow column : columns) {
            lines.add("    " + columnLine(column));
        }
        if (constraints != null) {
            List<ConstraintRow> ordered = new ArrayList<>(constraints);
            ordered.sort((left, right) -> {
                int rank = constraintRank(left.contype) - constraintRank(right.contype);
                return rank != 0 ? rank : left.name.compareTo(right.name);
            });
            for (ConstraintRow constraint : ordered) {
                lines.add("    CONSTRAINT " + quoteIdent(constraint.name)
                        + " " + constraint.definition);
            }
        }
        body.append(String.join(",\n", lines)).append('\n').append(')');
        if (info != null) {
            if (info.partitionBy != null && !info.partitionBy.isEmpty()) {
                body.append("\nPARTITION BY ").append(info.partitionBy);
            }
            if (info.parents != null && !info.parents.isEmpty()) {
                body.append("\nINHERITS (").append(info.parents).append(')');
            }
            if (info.reloptions != null && !info.reloptions.isEmpty()) {
                body.append("\nWITH (").append(String.join(", ", info.reloptions)).append(')');
            }
            if (info.tablespace != null && !info.tablespace.isEmpty()
                    && !"pg_default".equals(info.tablespace)) {
                body.append("\nTABLESPACE ").append(quoteIdent(info.tablespace));
            }
        }
        body.append(';');

        StringBuilder text = new StringBuilder(body);
        if (indexDefs != null) {
            for (String indexDef : indexDefs) {
                text.append("\n\n").append(indexDef.endsWith(";")
                        ? indexDef.substring(0, indexDef.length() - 1) : indexDef).append(';');
            }
        }
        if (info != null && info.comment != null && !info.comment.isEmpty()) {
            text.append("\n\nCOMMENT ON TABLE ").append(quoteIdent(schema)).append('.')
                    .append(quoteIdent(table)).append(" IS ")
                    .append(quoteLiteral(info.comment)).append(';');
        }
        for (ColumnRow column : columns) {
            if (column.comment != null && !column.comment.isEmpty()) {
                text.append("\nCOMMENT ON COLUMN ").append(quoteIdent(schema)).append('.')
                        .append(quoteIdent(table)).append('.').append(quoteIdent(column.name))
                        .append(" IS ").append(quoteLiteral(column.comment)).append(';');
            }
        }

        List<NameText> sections = new ArrayList<>();
        if (triggerDefs != null) {
            sections.addAll(triggerDefs);
        }
        if (ruleDefs != null) {
            sections.addAll(ruleDefs);
        }
        if (info != null && info.rowSecurity) {
            sections.add(new NameText("行级安全", "ROW LEVEL SECURITY 已启用"));
        }
        if (info != null && info.partitionChildCount != null && info.partitionChildCount > 0) {
            sections.add(new NameText("分区子表",
                    "该表为分区父表，共 " + info.partitionChildCount + " 个子分区"));
        }
        return new BuiltDdl(text.toString(), sections);
    }

    /** 列行渲染：serial 折叠 > identity > 显式 DEFAULT；NOT NULL 收尾。 */
    private static String columnLine(ColumnRow column) {
        StringBuilder line = new StringBuilder(quoteIdent(column.name)).append(' ');
        boolean serial = column.serialOwned && column.defaultExpr != null
                && column.defaultExpr.startsWith("nextval(");
        if (serial) {
            line.append(serialTypeOf(column.type));
        } else {
            line.append(column.type);
            if ("a".equals(column.identity)) {
                line.append(" GENERATED ALWAYS AS IDENTITY");
            } else if ("d".equals(column.identity)) {
                line.append(" GENERATED BY DEFAULT AS IDENTITY");
            } else if (column.defaultExpr != null && !column.defaultExpr.isEmpty()) {
                line.append(" DEFAULT ").append(column.defaultExpr);
            }
        }
        if (column.notNull) {
            line.append(" NOT NULL");
        }
        return line.toString();
    }

    private static String serialTypeOf(String type) {
        if ("bigint".equals(type)) {
            return "bigserial";
        }
        if ("smallint".equals(type)) {
            return "smallserial";
        }
        return "serial";
    }

    private static int constraintRank(String contype) {
        if ("p".equals(contype)) {
            return 0;
        }
        if ("u".equals(contype)) {
            return 1;
        }
        if ("f".equals(contype)) {
            return 2;
        }
        return 3;
    }

    static String quoteIdent(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    static String quoteLiteral(String literal) {
        return "'" + literal.replace("'", "''") + "'";
    }
}

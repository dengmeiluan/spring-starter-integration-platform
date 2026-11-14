package io.github.dengmeiluan.infra.scanner;

import java.util.Collections;
import java.util.List;

/**
 * 只读视图，用于把扫描时已构造的列/索引签名暴露给结构快照序列化层，
 * 而不泄露指纹载体的可变内部结构。视图不可变。
 */
public final class DatabaseStructureMetadataView {

    private final List<ColumnView> columns;
    private final List<IndexView> indexes;

    DatabaseStructureMetadataView(List<ColumnView> columns, List<IndexView> indexes) {
        this.columns = Collections.unmodifiableList(columns);
        this.indexes = Collections.unmodifiableList(indexes);
    }

    public int columnCount() {
        return columns.size();
    }

    public List<ColumnView> columns() {
        return columns;
    }

    public List<IndexView> indexes() {
        return indexes;
    }

    public static final class ColumnView {
        private final int position;
        private final String name;
        private final String type;
        private final Long length;
        private final Integer precision;
        private final Integer scale;
        private final boolean nullable;
        private final boolean generated;
        private final boolean autoIncrement;

        ColumnView(int position, String name, String type, Long length,
                   Integer precision, Integer scale, boolean nullable,
                   boolean generated, boolean autoIncrement) {
            this.position = position;
            this.name = name;
            this.type = type;
            this.length = length;
            this.precision = precision;
            this.scale = scale;
            this.nullable = nullable;
            this.generated = generated;
            this.autoIncrement = autoIncrement;
        }

        public int position() {
            return position;
        }

        public String name() {
            return name;
        }

        public String type() {
            return type;
        }

        public Long length() {
            return length;
        }

        public Integer precision() {
            return precision;
        }

        public Integer scale() {
            return scale;
        }

        public boolean nullable() {
            return nullable;
        }

        public boolean generated() {
            return generated;
        }

        public boolean autoIncrement() {
            return autoIncrement;
        }
    }

    public static final class IndexView {
        private final String name;
        private final boolean primary;
        private final boolean unique;
        private final List<IndexColumnView> columns;

        IndexView(String name, boolean primary, boolean unique, List<IndexColumnView> columns) {
            this.name = name;
            this.primary = primary;
            this.unique = unique;
            this.columns = Collections.unmodifiableList(columns);
        }

        public String name() {
            return name;
        }

        public boolean primary() {
            return primary;
        }

        public boolean unique() {
            return unique;
        }

        public List<IndexColumnView> columns() {
            return columns;
        }
    }

    public static final class IndexColumnView {
        private final int position;
        private final String identity;
        private final Integer prefixLength;

        IndexColumnView(int position, String identity, Integer prefixLength) {
            this.position = position;
            this.identity = identity;
            this.prefixLength = prefixLength;
        }

        public int position() {
            return position;
        }

        public String identity() {
            return identity;
        }

        public Integer prefixLength() {
            return prefixLength;
        }
    }
}

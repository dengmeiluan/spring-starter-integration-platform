package io.github.dengmeiluan.infra.scanner;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds a stable digest from ordered database structure metadata. */
public final class DatabaseTableStructureFingerprint {

    private static final int MAX_TOKEN_LENGTH = 2_048;

    private final List<ColumnSignature> columns = new ArrayList<>();
    private final Map<String, IndexSignature> indexes = new LinkedHashMap<>();

    private DatabaseTableStructureFingerprint() {
    }

    public static DatabaseTableStructureFingerprint create() {
        return new DatabaseTableStructureFingerprint();
    }

    public DatabaseTableStructureFingerprint column(
            int position,
            String name,
            String normalizedType,
            Long length,
            Integer precision,
            Integer scale,
            boolean nullable,
            boolean generated,
            boolean autoIncrement) {
        if (position <= 0) {
            throw new IllegalArgumentException("Invalid column position");
        }
        columns.add(new ColumnSignature(
                position,
                requireToken(name),
                normalizeType(normalizedType),
                length,
                precision,
                scale,
                nullable,
                generated,
                autoIncrement));
        return this;
    }

    public DatabaseTableStructureFingerprint indexColumn(
            String indexName,
            boolean primary,
            boolean unique,
            int position,
            String columnIdentity,
            Integer prefixLength) {
        if (position <= 0) {
            throw new IllegalArgumentException("Invalid index position");
        }
        String safeIndexName = requireToken(indexName);
        IndexSignature index = indexes.get(safeIndexName);
        if (index == null) {
            index = new IndexSignature(primary, unique);
            indexes.put(safeIndexName, index);
        } else if (index.primary != primary || index.unique != unique) {
            throw new IllegalArgumentException("Inconsistent index metadata");
        }
        index.columns.add(new IndexColumnSignature(
                position, requireToken(columnIdentity), prefixLength));
        return this;
    }

    public String sha256() {
        StringBuilder canonical = new StringBuilder();
        List<ColumnSignature> orderedColumns = new ArrayList<>(columns);
        orderedColumns.sort(Comparator.comparingInt(value -> value.position));
        appendToken(canonical, "columns");
        appendToken(canonical, Integer.toString(orderedColumns.size()));
        int previousColumnPosition = 0;
        for (ColumnSignature column : orderedColumns) {
            if (column.position == previousColumnPosition) {
                throw new IllegalStateException("Duplicate column position");
            }
            previousColumnPosition = column.position;
            column.appendTo(canonical);
        }

        List<String> orderedIndexes = new ArrayList<>();
        for (IndexSignature index : indexes.values()) {
            orderedIndexes.add(index.canonical());
        }
        Collections.sort(orderedIndexes);
        appendToken(canonical, "indexes");
        appendToken(canonical, Integer.toString(orderedIndexes.size()));
        for (String index : orderedIndexes) {
            appendToken(canonical, index);
        }
        return digest(canonical.toString());
    }

    /**
     * 只读视图，暴露列/索引明细供结构快照序列化，不泄露可变内部结构。
     * 列按 position 升序，索引名按规范串排序，均为不可变快照。
     */
    public DatabaseStructureMetadataView asView() {
        List<DatabaseStructureMetadataView.ColumnView> columnViews = new ArrayList<>();
        List<ColumnSignature> orderedColumns = new ArrayList<>(columns);
        orderedColumns.sort(Comparator.comparingInt(value -> value.position));
        for (ColumnSignature column : orderedColumns) {
            columnViews.add(new DatabaseStructureMetadataView.ColumnView(
                    column.position, column.name, column.type, column.length,
                    column.precision, column.scale, column.nullable,
                    column.generated, column.autoIncrement));
        }

        List<DatabaseStructureMetadataView.IndexView> indexViews = new ArrayList<>();
        List<Map.Entry<String, IndexSignature>> orderedIndexes = new ArrayList<>(indexes.entrySet());
        orderedIndexes.sort(Comparator.comparing(entry -> entry.getValue().canonical()));
        for (Map.Entry<String, IndexSignature> entry : orderedIndexes) {
            IndexSignature index = entry.getValue();
            List<DatabaseStructureMetadataView.IndexColumnView> indexColumns = new ArrayList<>();
            List<IndexColumnSignature> orderedIndexColumns = new ArrayList<>(index.columns);
            orderedIndexColumns.sort(Comparator.comparingInt(value -> value.position));
            for (IndexColumnSignature column : orderedIndexColumns) {
                indexColumns.add(new DatabaseStructureMetadataView.IndexColumnView(
                        column.position, column.identity, column.prefixLength));
            }
            indexViews.add(new DatabaseStructureMetadataView.IndexView(
                    entry.getKey(), index.primary, index.unique, indexColumns));
        }
        return new DatabaseStructureMetadataView(columnViews, indexViews);
    }

    @Override
    public String toString() {
        return "DatabaseTableStructureFingerprint(columns=" + columns.size()
                + ", indexes=" + indexes.size()
                + ", sha256=" + sha256().substring(0, 12) + ")";
    }

    private static String normalizeType(String value) {
        return requireToken(value).trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private static String requireToken(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_TOKEN_LENGTH) {
            throw new IllegalArgumentException("Invalid structure metadata");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Invalid structure metadata");
            }
        }
        return value;
    }

    private static void appendToken(StringBuilder output, Object value) {
        if (value == null) {
            output.append("-1:");
            return;
        }
        String text = String.valueOf(value);
        output.append(text.length()).append(':').append(text);
    }

    private static String digest(String canonical) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(bytes.length * 2);
            for (byte current : bytes) {
                output.append(String.format(Locale.ROOT, "%02x", current & 0xff));
            }
            return output.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static final class ColumnSignature {
        private final int position;
        private final String name;
        private final String type;
        private final Long length;
        private final Integer precision;
        private final Integer scale;
        private final boolean nullable;
        private final boolean generated;
        private final boolean autoIncrement;

        private ColumnSignature(
                int position,
                String name,
                String type,
                Long length,
                Integer precision,
                Integer scale,
                boolean nullable,
                boolean generated,
                boolean autoIncrement) {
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

        private void appendTo(StringBuilder output) {
            appendToken(output, position);
            appendToken(output, name);
            appendToken(output, type);
            appendToken(output, length);
            appendToken(output, precision);
            appendToken(output, scale);
            appendToken(output, nullable);
            appendToken(output, generated);
            appendToken(output, autoIncrement);
        }
    }

    private static final class IndexSignature {
        private final boolean primary;
        private final boolean unique;
        private final List<IndexColumnSignature> columns = new ArrayList<>();

        private IndexSignature(boolean primary, boolean unique) {
            this.primary = primary;
            this.unique = unique;
        }

        private String canonical() {
            StringBuilder output = new StringBuilder();
            appendToken(output, primary);
            appendToken(output, unique);
            List<IndexColumnSignature> ordered = new ArrayList<>(columns);
            ordered.sort(Comparator.comparingInt(value -> value.position));
            int previousPosition = 0;
            for (IndexColumnSignature column : ordered) {
                if (column.position == previousPosition) {
                    throw new IllegalStateException("Duplicate index position");
                }
                previousPosition = column.position;
                column.appendTo(output);
            }
            return output.toString();
        }
    }

    private static final class IndexColumnSignature {
        private final int position;
        private final String identity;
        private final Integer prefixLength;

        private IndexColumnSignature(
                int position, String identity, Integer prefixLength) {
            this.position = position;
            this.identity = identity;
            this.prefixLength = prefixLength;
        }

        private void appendTo(StringBuilder output) {
            appendToken(output, position);
            appendToken(output, identity);
            appendToken(output, prefixLength);
        }
    }
}

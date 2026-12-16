package io.github.dengmeiluan.infra.scanner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 把扫描器已构造的结构明细（列/索引签名）序列化为版本化结构快照的
 * columns_json / indexes_json。显式构造 JSON 节点，不依赖视图的 getter 探测。
 */
public final class StructureSnapshotJsonCodec {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final ObjectMapper objectMapper;

    public StructureSnapshotJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 序列化列明细，约定：数组[{position,name,type,length,precision,scale,nullable,generated,autoIncrement}]，position 升序。 */
    public String serializeColumns(DatabaseStructureMetadataView view) {
        try {
            ArrayNode columns = NODES.arrayNode();
            for (DatabaseStructureMetadataView.ColumnView column : view.columns()) {
                ObjectNode node = NODES.objectNode();
                node.put("position", column.position());
                node.put("name", column.name());
                node.put("type", column.type());
                node.put("length", column.length());
                node.put("precision", column.precision());
                node.put("scale", column.scale());
                node.put("nullable", column.nullable());
                node.put("generated", column.generated());
                node.put("autoIncrement", column.autoIncrement());
                columns.add(node);
            }
            return objectMapper.writeValueAsString(columns);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new IllegalStateException("Failed to serialize structure columns", exception);
        }
    }

    /** 序列化索引明细，约定：数组[{name,primary,unique,columns:[{position,identity,prefixLength}]}]，按索引名排序。 */
    public String serializeIndexes(DatabaseStructureMetadataView view) {
        try {
            ArrayNode indexes = NODES.arrayNode();
            for (DatabaseStructureMetadataView.IndexView index : view.indexes()) {
                ObjectNode node = NODES.objectNode();
                node.put("name", index.name());
                node.put("primary", index.primary());
                node.put("unique", index.unique());
                ArrayNode indexColumns = NODES.arrayNode();
                for (DatabaseStructureMetadataView.IndexColumnView column : index.columns()) {
                    ObjectNode columnNode = NODES.objectNode();
                    columnNode.put("position", column.position());
                    columnNode.put("identity", column.identity());
                    columnNode.put("prefixLength", column.prefixLength());
                    indexColumns.add(columnNode);
                }
                node.set("columns", indexColumns);
                indexes.add(node);
            }
            return objectMapper.writeValueAsString(indexes);
        } catch (JsonProcessingException | RuntimeException exception) {
            throw new IllegalStateException("Failed to serialize structure indexes", exception);
        }
    }
}

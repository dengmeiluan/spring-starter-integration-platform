package io.github.dengmeiluan.infra.scanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructureSnapshotJsonCodecTest {

    private StructureSnapshotJsonCodec codec;

    @BeforeEach
    void setUp() {
        codec = new StructureSnapshotJsonCodec(new ObjectMapper());
    }

    @Test
    void serializesColumnsInPositionOrderWithAllFields() {
        DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .asView();

        String json = codec.serializeColumns(view);
        assertTrue(json.startsWith("["));
        assertTrue(json.contains("\"name\":\"id\""));
        assertTrue(json.contains("\"type\":\"bigint\""));
        assertTrue(json.contains("\"precision\":19"));
        assertTrue(json.contains("\"scale\":0"));
        assertTrue(json.contains("\"nullable\":false"));
        assertTrue(json.contains("\"autoIncrement\":true"));
        assertTrue(json.contains("\"amount\""));
        assertTrue(json.contains("\"nullable\":true"));
        // position 升序：id(position1) 在 amount(position2) 前
        assertTrue(json.indexOf("\"id\"") < json.indexOf("\"amount\""));
    }

    @Test
    void serializesIndexesWithColumnsAndPrefixLength() {
        DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create()
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .indexColumn("idx_amount", false, false, 1, "amount", 16)
                .asView();

        String json = codec.serializeIndexes(view);
        assertTrue(json.contains("\"name\":\"PRIMARY\""));
        assertTrue(json.contains("\"primary\":true"));
        assertTrue(json.contains("\"unique\":true"));
        assertTrue(json.contains("\"name\":\"idx_amount\""));
        assertTrue(json.contains("\"primary\":false"));
        assertTrue(json.contains("\"prefixLength\":16"));
        assertTrue(json.contains("\"identity\":\"id\""));
        assertTrue(json.contains("\"identity\":\"amount\""));
    }

    @Test
    void emptyViewSerializesToEmptyJsonArrays() {
        DatabaseStructureMetadataView view = DatabaseTableStructureFingerprint.create().asView();
        assertEquals("[]", codec.serializeColumns(view));
        assertEquals("[]", codec.serializeIndexes(view));
    }
}

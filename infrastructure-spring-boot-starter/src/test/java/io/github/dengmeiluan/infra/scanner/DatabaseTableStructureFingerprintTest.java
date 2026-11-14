package io.github.dengmeiluan.infra.scanner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseTableStructureFingerprintTest {

    @Test
    void signatureDependsOnlyOnOrderedStructuralMetadata() {
        String first = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        String second = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "BIGINT", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();

        assertEquals(first, second);
    }

    @Test
    void changesForColumnOrderNullabilityAndOrderedIndexes() {
        String baseline = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        String reordered = DatabaseTableStructureFingerprint.create()
                .column(1, "amount", "decimal", null, 18, 4, true, false, false)
                .column(2, "id", "bigint", null, 19, 0, false, false, true)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        String nullable = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, true, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "id", null)
                .sha256();
        String anotherIndex = DatabaseTableStructureFingerprint.create()
                .column(1, "id", "bigint", null, 19, 0, false, false, true)
                .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                .indexColumn("PRIMARY", true, true, 1, "amount", null)
                .sha256();

        assertNotEquals(baseline, reordered);
        assertNotEquals(baseline, nullable);
        assertNotEquals(baseline, anotherIndex);
    }

    @Test
    void fingerprintIsLowercaseSha256AndToStringNeverLeaksMetadata() {
        DatabaseTableStructureFingerprint structure =
                DatabaseTableStructureFingerprint.create()
                        .column(1, "secret_name", "varchar", 32L,
                                null, null, false, false, false);

        assertTrue(structure.sha256().matches("[0-9a-f]{64}"));
        assertTrue(structure.toString().matches(
                "DatabaseTableStructureFingerprint[(]columns=1, indexes=0, sha256=[0-9a-f]{12}[)]"));
        assertFalse(structure.toString().contains("secret_name"));
    }

    @Test
    void exposesColumnAndIndexSignaturesAsReadableViewsWithoutMutating() {
        DatabaseTableStructureFingerprint structure =
                DatabaseTableStructureFingerprint.create()
                        .column(1, "id", "bigint", null, 19, 0, false, false, true)
                        .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                        .indexColumn("PRIMARY", true, true, 1, "id", null)
                        .indexColumn("idx_amount", false, false, 1, "amount", 16);

        DatabaseStructureMetadataView view = structure.asView();
        // 列按 position 排序暴露，最后一位升序列在末尾
        assertEquals(2, view.columnCount());
        assertEquals(2, view.columns().size());
        assertEquals("id", view.columns().get(0).name());
        assertEquals("bigint", view.columns().get(0).type());
        assertEquals(19, view.columns().get(0).precision());
        assertFalse(view.columns().get(0).nullable());
        assertTrue(view.columns().get(0).autoIncrement());
        assertEquals("amount", view.columns().get(1).name());
        assertEquals("decimal", view.columns().get(1).type());
        assertEquals(18, view.columns().get(1).precision());
        assertEquals(4, view.columns().get(1).scale());
        assertTrue(view.columns().get(1).nullable());

        assertEquals(2, view.indexes().size());
        DatabaseStructureMetadataView.IndexView primary = view.indexes().get(0);
        assertEquals("PRIMARY", primary.name());
        assertTrue(primary.primary());
        assertTrue(primary.unique());
        assertEquals(1, primary.columns().get(0).position());
        assertEquals("id", primary.columns().get(0).identity());
        assertTrue(primary.columns().get(0).prefixLength() == null);
        DatabaseStructureMetadataView.IndexView amountIndex = view.indexes().get(1);
        assertEquals("idx_amount", amountIndex.name());
        assertEquals(16, amountIndex.columns().get(0).prefixLength());

        // 视图不可变：调用方修改返回集合不应影响或崩溃
        org.junit.jupiter.api.Assertions.assertThrows(
                UnsupportedOperationException.class,
                () -> view.columns().add(null));
    }
}

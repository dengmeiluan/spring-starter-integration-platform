package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DDL 字段不可变性 + 旧构造器委托兼容（1.0.5 详情 DDL 波次）。 */
class InfrastructureTableMetadataVOTest {

    @Test
    void legacyConstructorDelegatesWithEmptyDdl() {
        InfrastructureTableMetadataVO legacy = new InfrastructureTableMetadataVO(
                "t", "qa", InfrastructureProviderType.NACOS, "i1", "n1", "db",
                Instant.now(), "c", Collections.emptyList(), Collections.emptyList());
        assertNull(legacy.getDdl());
        assertNull(legacy.getDdlSections());
        assertFalse(legacy.isDdlTruncated());
    }

    @Test
    void ddlConstructorCarriesImmutableSectionsAndTruncationFlag() {
        InfrastructureTableMetadataVO full = new InfrastructureTableMetadataVO(
                "t", "qa", InfrastructureProviderType.NACOS, "i1", "n1", "db",
                Instant.now(), "c", Collections.emptyList(), Collections.emptyList(),
                "CREATE TABLE t (id bigint);",
                Collections.singletonList(new NameText("trg_a", "CREATE TRIGGER trg_a ...")),
                true);
        assertEquals("CREATE TABLE t (id bigint);", full.getDdl());
        assertEquals(1, full.getDdlSections().size());
        assertEquals("trg_a", full.getDdlSections().get(0).getName());
        assertThrows(UnsupportedOperationException.class,
                () -> full.getDdlSections().add(new NameText("x", "y")));
        assertTrue(full.isDdlTruncated());
    }

    @Test
    void nullDdlSectionsNormalizeToNullForJsonOmission() {
        InfrastructureTableMetadataVO vo = new InfrastructureTableMetadataVO(
                "t", "qa", InfrastructureProviderType.NACOS, "i1", "n1", "db",
                Instant.now(), "c", Collections.emptyList(), Collections.emptyList(),
                "CREATE TABLE t (id bigint);", null, false);
        assertNull(vo.getDdlSections());
        assertFalse(vo.isDdlTruncated());
    }
}

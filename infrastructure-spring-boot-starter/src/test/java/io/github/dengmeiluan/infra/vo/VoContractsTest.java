package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import java.time.Instant;
import java.util.Collections;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **vo 域契约测试合集**（2026-11-16 合并）。
 *
 * 由 2 个单类合并：
 *   - InfrastructureConfigCenterVoTest
 *   - InfrastructureTableMetadataVOTest
 *
 * 合并方式：@Test 方法原样搬入（方法名已验证唯一）+ import 求并集。断言未改。
 */
class VoContractsTest {

    @Test
        void namespaceVoCarriesScopeSoCallersKnowIfTheySeeEverything() {
            InfrastructureConfigNamespaceVO vo = InfrastructureConfigNamespaceVO.builder()
                    .namespaceId("n1").namespaceName("qa").environment("qa")
                    .configCount(12).scope("REGISTERED").build();
            assertEquals("REGISTERED", vo.getScope());
            assertEquals(12, vo.getConfigCount());
        }
    @Test
        void unknownSizeStaysNullInsteadOfBecomingZero() {
            InfrastructureConfigEntryVO entry = InfrastructureConfigEntryVO.builder()
                    .dataId("a.properties").group("DEFAULT_GROUP").format("PROPERTIES")
                    .publicGroup(true).sizeBytes(null).build();
            assertNull(entry.getSizeBytes(), "未知大小必须是 null，0 字节是另一个含义");
        }
    @Test
        void contentVoStatesTruncationExplicitly() {
            InfrastructureConfigContentVO content = InfrastructureConfigContentVO.builder()
                    .namespaceId("n1").group("DEFAULT_GROUP").dataId("a.yml")
                    .format("YAML").content("x").sizeBytes(1L).truncated(true).publicGroup(false).build();
            assertTrue(content.isTruncated());
        }
    @Test
        void errorCodesAreStableIdentifiers() {
            assertEquals("NAMESPACE_NOT_VISIBLE", InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE.getCode());
            assertEquals("DATA_PLANE_TIMEOUT", InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT.getCode());
            assertEquals("CONFIG_NOT_FOUND", InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND.getCode());
        }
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

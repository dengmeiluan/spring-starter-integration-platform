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

    // ── 2026-11-21 波7 K4：catalog-stats 扩维两维 + 矩阵/审计两 VO（前端契约逐字）──

    @Test
    void catalogStatsExtendedDimensionsCarryContractFieldNames() {
        // environmentCounts：{value,count}——count=含该环境的逻辑组数
        InfrastructureCatalogStatsVO.EnvironmentCount env =
                new InfrastructureCatalogStatsVO.EnvironmentCount();
        env.setValue("uat");
        env.setCount(7L);
        assertEquals("uat", env.getValue());
        assertEquals(7L, env.getCount());
        // memberHistogram：{label,groupCount,memberSum}——桶序是渲染契约
        InfrastructureCatalogStatsVO.MemberBucket bucket =
                new InfrastructureCatalogStatsVO.MemberBucket();
        bucket.setLabel("257+");
        bucket.setGroupCount(2L);
        bucket.setMemberSum(600L);
        assertEquals("257+", bucket.getLabel());
        assertEquals(2L, bucket.getGroupCount());
        assertEquals(600L, bucket.getMemberSum());
        // 两维缺省 null（旧后端缺席=前端 undefined；聚合失败=null，语义分开）
        InfrastructureCatalogStatsVO vo = new InfrastructureCatalogStatsVO();
        assertNull(vo.getEnvironmentCounts());
        assertNull(vo.getMemberHistogram());
    }

    @Test
    void instanceTypeMatrixVoCarriesSparseCellsAndDerivedCounts() {
        InfrastructureInstanceTypeMatrixVO.Cell cell =
                new InfrastructureInstanceTypeMatrixVO.Cell();
        cell.setInstanceId("rm-xxx");
        cell.setInstanceName("订单库主实例");
        cell.setResourceType("DATABASE");
        cell.setCount(12L);
        InfrastructureInstanceTypeMatrixVO vo = new InfrastructureInstanceTypeMatrixVO();
        vo.setCells(Collections.singletonList(cell));
        vo.setInstanceCount(1);
        vo.setTypeCount(1);
        vo.setGeneratedAtEpochMs(1732166400000L);
        assertEquals("rm-xxx", vo.getCells().get(0).getInstanceId());
        assertEquals("订单库主实例", vo.getCells().get(0).getInstanceName());
        assertEquals("DATABASE", vo.getCells().get(0).getResourceType());
        assertEquals(12L, vo.getCells().get(0).getCount());
        assertEquals(1, vo.getInstanceCount());
        assertEquals(1, vo.getTypeCount());
        assertEquals(1732166400000L, vo.getGeneratedAtEpochMs());
    }

    @Test
    void adoptionAuditVoKeepsNullabilityHonest() {
        // displayName 可 null（逻辑组表无行不冒充）；lastSeenAtEpochMs null=从未见过；
        // scanStatus null=从未扫描；truncated=true 时前端必须标注「已截断」
        InfrastructureAdoptionAuditVO.AdoptedGroup group =
                new InfrastructureAdoptionAuditVO.AdoptedGroup();
        group.setLogicalKey("cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc");
        group.setDisplayName(null);
        group.setSources(Collections.emptyList());
        assertNull(group.getDisplayName());
        InfrastructureAdoptionAuditVO.SourceContrib contrib =
                new InfrastructureAdoptionAuditVO.SourceContrib();
        contrib.setLastSeenAtEpochMs(null);
        assertNull(contrib.getLastSeenAtEpochMs());
        InfrastructureAdoptionAuditVO.OrphanSuspect suspect =
                new InfrastructureAdoptionAuditVO.OrphanSuspect();
        suspect.setScanStatus(null);
        suspect.setActiveResources(3L);
        assertNull(suspect.getScanStatus());
        assertEquals(3L, suspect.getActiveResources());
        InfrastructureAdoptionAuditVO vo = new InfrastructureAdoptionAuditVO();
        vo.setTruncated(true);
        assertTrue(vo.isTruncated());
    }

    // ── 2026-11-21 波10 P1-2：relatedConnections 与其余五 List 字段同走 immutableCopy ──

    @Test
    void relatedConnectionsCopiedImmutablyWithNullSemanticsPreserved() {
        // null 保真：反查不可得（mapper 未装配/降级）≠ 查过没有（空集）——
        // 一律走 immutableCopy 的 null 归一会把「不可得」伪装成「查过没有」
        InfrastructureResourceDetailVO nullVo = new InfrastructureResourceDetailVO(
                null, null, null, null, null, null, null);
        assertNull(nullVo.getRelatedConnections(),
                "null 必须原样保真，不得归一成空列表");

        // 可变入参拷贝：构造后外部改源列表不影响 VO；出参不可变（同其余五 List 字段）
        java.util.List<InfrastructureRelatedConnectionVO> source =
                new java.util.ArrayList<InfrastructureRelatedConnectionVO>();
        source.add(new InfrastructureRelatedConnectionVO("conn-1", "订单库", "NACOS"));
        InfrastructureResourceDetailVO vo = new InfrastructureResourceDetailVO(
                null, null, null, null, null, null, source);
        source.add(new InfrastructureRelatedConnectionVO("conn-2", "缓存", "SELF_HOSTED"));
        assertEquals(1, vo.getRelatedConnections().size(),
                "VO 必须持有入参的防御性拷贝，外部后增不得透进来");
        assertThrows(UnsupportedOperationException.class, () ->
                vo.getRelatedConnections().add(
                        new InfrastructureRelatedConnectionVO("conn-3", "x", "ALIYUN")));
    }

    // ── 2026-11-22 波14 W-J4：sources 扫描实况三字段 / 组 VO firstSeenAt 的构造契约 ──

    @Test
    void sourceDescriptorCarriesScanTimingOnlyThroughTheFullConstructor() {
        // 二十参全参构造（服务侧 sourceDescriptor 接线点）：三字段原样透出
        InfrastructureSourceDescriptorVO filled = new InfrastructureSourceDescriptorVO(
                "src-a", "label", 10, 1L,
                Collections.singletonList("resourceName"), "contains",
                Collections.<InfrastructureSourceDescriptorVO.Rule>emptyList(),
                "source: src-a", "SUCCESS", "2026-11-12T09:20",
                false, true, null, null,
                null, null, null,
                "2026-11-12T09:30", 1500L, 7);
        assertEquals("2026-11-12T09:30", filled.getLastAttemptAt());
        assertEquals(Long.valueOf(1500L), filled.getDurationMillis());
        assertEquals(Integer.valueOf(7), filled.getResourceCount());

        // 十七参形态（波9 W-J2 全参）继续可用：三字段 null=未填充，不造默认
        InfrastructureSourceDescriptorVO legacy = new InfrastructureSourceDescriptorVO(
                "src-a", "label", 10, 1L,
                Collections.singletonList("resourceName"), "contains",
                Collections.<InfrastructureSourceDescriptorVO.Rule>emptyList(),
                "source: src-a", "SUCCESS", "2026-11-12T09:20",
                false, true, null, null,
                null, null, null);
        assertNull(legacy.getLastAttemptAt());
        assertNull(legacy.getDurationMillis());
        assertNull(legacy.getResourceCount());
    }

    @Test
    void groupVoFirstSeenAtSurvivesOwnerCopyAndStaysNullOnLegacyConstructor() {
        Instant firstSeen = Instant.parse("2026-09-01T00:00:00Z");
        Instant lastSeen = Instant.parse("2026-10-02T00:00:00Z");
        io.github.dengmeiluan.infra.catalog.InfrastructureProductType product =
                io.github.dengmeiluan.infra.catalog.InfrastructureProductType.MYSQL;
        io.github.dengmeiluan.infra.catalog.InfrastructureResourceType type =
                io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.DATABASE;
        io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus status =
                io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus.NOT_APPLICABLE;
        io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern pattern =
                io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern.PHYSICAL_ONLY;
        InfrastructureResourceGroupVO vo = new InfrastructureResourceGroupVO(
                "k1", "orders-db", "orders-db", product, type,
                Collections.singletonList("uat"), 1, 1, 0, status,
                Collections.singletonList(pattern),
                0, Collections.emptyList(), "ACTIVE", lastSeen, firstSeen, null);
        assertEquals(firstSeen, vo.getFirstSeenAt());
        assertEquals(lastSeen, vo.getLastSeenAt());

        // search 列装配的 owner 回填走复制构造：firstSeenAt 不得在复制中丢失
        InfrastructureResourceGroupVO copied = vo.withOwnerName("张三");
        assertEquals(firstSeen, copied.getFirstSeenAt(),
                "withOwnerName 复制必须带上 firstSeenAt");
        assertEquals("张三", copied.getOwnerName());

        // 旧 16 参形态（无 firstSeenAt 位）继续可用：缺席=null，不造默认
        InfrastructureResourceGroupVO legacy = new InfrastructureResourceGroupVO(
                "k1", "orders-db", "orders-db", product, type,
                Collections.singletonList("uat"), 1, 1, 0, status,
                Collections.singletonList(pattern),
                0, Collections.emptyList(), "ACTIVE", lastSeen, null);
        assertNull(legacy.getFirstSeenAt());
    }
}

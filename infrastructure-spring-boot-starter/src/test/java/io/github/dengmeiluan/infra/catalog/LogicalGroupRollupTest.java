package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceCatalog;
import io.github.dengmeiluan.infra.entity.InfrastructureResourceLogicalGroup;
import org.junit.Test;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * 汇总行派生规则锁（W1 核心）：与 rebuildAllBySql 的 CASE 结构状态及
 * min/max 聚合语义逐字对齐——任何一侧漂移此测试必须红。
 * 语义锚点（InfrastructureResourceLogicalGroupMapper.xml）：
 *   代表值取组内 min；first_seen_at 取 min、last_seen_at 取 max；
 *   结构状态：无 TABLE → NOT_APPLICABLE；有 TABLE 且任一 fingerprint null → UNFINGERPRINTED；
 *   distinct fingerprint &gt; 1 → STRUCTURE_DRIFT；否则 CONSISTENT。
 */
public class LogicalGroupRollupTest {

    private static final InfrastructureCatalogOrigin ORIGIN = InfrastructureCatalogOrigin.REAL;
    private static final String IDENTITY = "identity-1";

    @Test
    public void consistentWhenTablesShareFingerprint() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(
                        member("orders", "qa", "fp-a", InfrastructureResourceType.TABLE),
                        member("orders", "uat", "fp-a", InfrastructureResourceType.TABLE)));
        assertEquals(InfrastructureStructureStatus.CONSISTENT, group.getStructureStatus());
        assertEquals(Integer.valueOf(2), group.getMemberCount());
    }

    @Test
    public void unfingerprintedWhenAnyTableFingerprintMissing() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(
                        member("orders", "qa", "fp-a", InfrastructureResourceType.TABLE),
                        member("orders", "uat", null, InfrastructureResourceType.TABLE)));
        assertEquals(InfrastructureStructureStatus.UNFINGERPRINTED, group.getStructureStatus());
    }

    @Test
    public void driftWhenTableFingerprintsDiffer() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(
                        member("orders", "qa", "fp-a", InfrastructureResourceType.TABLE),
                        member("orders", "uat", "fp-b", InfrastructureResourceType.TABLE)));
        assertEquals(InfrastructureStructureStatus.STRUCTURE_DRIFT, group.getStructureStatus());
    }

    @Test
    public void notApplicableWhenNoTableMember() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Collections.singletonList(
                        member("topic-a", "qa", null, InfrastructureResourceType.TOPIC)));
        assertEquals(InfrastructureStructureStatus.NOT_APPLICABLE, group.getStructureStatus());
    }

    @Test
    public void environmentsOrderedByFixedSequenceAndDistinct() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(
                        member("orders", "uat", null, InfrastructureResourceType.TOPIC),
                        member("orders", "prod", null, InfrastructureResourceType.TOPIC),
                        member("orders", "qa", null, InfrastructureResourceType.TOPIC),
                        member("orders", "uat", null, InfrastructureResourceType.TOPIC)));
        assertEquals("qa,uat,prod", group.getEnvironments());
    }

    @Test
    public void unknownEnvironmentSortsAfterKnownOnesAlphabetically() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(
                        member("orders", "staging", null, InfrastructureResourceType.TOPIC),
                        member("orders", "qa", null, InfrastructureResourceType.TOPIC),
                        member("orders", "beta", null, InfrastructureResourceType.TOPIC)));
        assertEquals("qa,beta,staging", group.getEnvironments());
    }

    @Test
    public void countsAndRepresentativeValuesFollowMinMaxAggregation() {
        List<InfrastructureResourceCatalog> members = Arrays.asList(
                memberAt("orders_10", "qa", "inst-1", "db_b", "2026-01-02", "2026-08-01", null),
                memberAt("orders_1", "uat", "inst-2", "db_a", "2026-01-01", "2026-08-02",
                        InfrastructureShardPattern.NUMERIC_SLOT),
                memberAt("orders_2", "prod", "inst-1", "db_a", "2026-01-03", "2026-08-03",
                        InfrastructureShardPattern.NUMERIC_SLOT));
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, members);
        assertEquals("orders_1", group.getResourceName());
        assertEquals(Integer.valueOf(3), group.getMemberCount());
        assertEquals(Integer.valueOf(2), group.getInstanceCount());
        assertEquals(Integer.valueOf(2), group.getDatabaseCount());
        assertEquals(Integer.valueOf(2), group.getPhysicalShardCount());
        assertEquals(InfrastructureShardPattern.NUMERIC_SLOT, group.getShardPattern());
        assertEquals("db_a", group.getParentPathSample());
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0), group.getFirstSeenAt());
        assertEquals(LocalDateTime.of(2026, 8, 3, 0, 0), group.getLastSeenAt());
    }

    @Test
    public void sourceCountCountsDistinctSourceKeysRatherThanMembers() {
        InfrastructureResourceCatalog first = member(
                "orders_1", "qa", "fp", InfrastructureResourceType.TABLE);
        first.setSourceKey("source-a");
        InfrastructureResourceCatalog second = member(
                "orders_2", "qa", "fp", InfrastructureResourceType.TABLE);
        second.setSourceKey("source-a");
        InfrastructureResourceCatalog third = member(
                "orders_3", "uat", "fp", InfrastructureResourceType.TABLE);
        third.setSourceKey("source-b");

        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Arrays.asList(first, second, third));

        assertEquals(Integer.valueOf(2), group.getSourceCount());
    }

    @Test
    public void logicalNameStaysNullWhenAllMembersLackIt() {
        InfrastructureResourceLogicalGroup group = InfrastructureLogicalGroupMaintenanceService.rollup(
                ORIGIN, IDENTITY, Collections.singletonList(
                        member("orders", "qa", null, InfrastructureResourceType.TABLE)));
        assertNull(group.getLogicalResourceName());
        assertEquals("orders", group.getResourceName());
    }

    private static InfrastructureResourceCatalog member(
            String name, String environment, String fingerprint, InfrastructureResourceType type) {
        InfrastructureResourceCatalog row = new InfrastructureResourceCatalog();
        row.setCatalogOrigin(InfrastructureCatalogOrigin.REAL);
        row.setResourceKey("rk-" + name + "-" + environment);
        row.setResourceName(name);
        row.setEnvironment(environment);
        row.setProductType(InfrastructureProductType.MYSQL);
        row.setResourceType(type);
        row.setProviderType(InfrastructureProviderType.NACOS);
        row.setStructureFingerprint(fingerprint);
        row.setActive(true);
        return row;
    }

    private static InfrastructureResourceCatalog memberAt(
            String name, String environment, String instanceId, String parentPath,
            String firstSeen, String lastSeen, InfrastructureShardPattern shardPattern) {
        InfrastructureResourceCatalog row = member(
                name, environment, "fp", InfrastructureResourceType.TABLE);
        row.setInstanceId(instanceId);
        row.setParentPath(parentPath);
        row.setShardPattern(shardPattern);
        row.setFirstSeenAt(LocalDateTime.parse(firstSeen + "T00:00:00"));
        row.setLastSeenAt(LocalDateTime.parse(lastSeen + "T00:00:00"));
        return row;
    }
}

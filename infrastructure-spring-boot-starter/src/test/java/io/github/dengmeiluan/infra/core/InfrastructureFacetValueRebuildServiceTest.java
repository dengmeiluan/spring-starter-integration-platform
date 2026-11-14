package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * facet 值域重算落库的契约。用手写 stub mapper 而非 Mockito——只需要捕获入参，
 * stub 更直白且能对写入行做逐字断言。
 */
class InfrastructureFacetValueRebuildServiceTest {

    private static final class StubMapper implements InfrastructureFacetValueMapper {
        String deletedVersion;
        List<InfrastructureFacetValue> inserted = new ArrayList<>();

        @Override
        public int deleteBySnapshotVersion(String snapshotVersion) {
            this.deletedVersion = snapshotVersion;
            return 0;
        }

        @Override
        public int batchInsert(List<InfrastructureFacetValue> rows) {
            this.inserted.addAll(rows);
            return rows.size();
        }

        @Override
        public List<InfrastructureFacetValue> searchByLabelPrefix(
                String snapshotVersion, String keyword, int limit) {
            throw new UnsupportedOperationException();
        }
    }

    private InfrastructureConnectionSnapshotRecord record(
            String environment, String healthState, String namespace, String recordJson) {
        InfrastructureConnectionSnapshotRecord row = new InfrastructureConnectionSnapshotRecord();
        row.setEnvironment(environment);
        row.setHealthState(healthState);
        row.setNamespaceName(namespace);
        row.setRecordJson(recordJson);
        return row;
    }

    private InfrastructureFacetValueRebuildService service(StubMapper mapper) {
        return new InfrastructureFacetValueRebuildService(
                mapper, new InfrastructureConnectionSnapshotCodec(new ObjectMapper()));
    }

    private Map<String, Long> bucketOf(List<InfrastructureFacetValue> rows, String dimension) {
        Map<String, Long> bucket = new HashMap<>();
        for (InfrastructureFacetValue row : rows) {
            if (dimension.equals(row.getDimension())) {
                bucket.put(row.getValue(), row.getCount());
            }
        }
        return bucket;
    }

    @Test
    void rebuildClearsTheSnapshotThenWritesCountedValuesWithChineseLabels() {
        StubMapper mapper = new StubMapper();
        int written = service(mapper).rebuild("v-1", Arrays.asList(
                record("prod", "HEALTHY", "ns-a", null),
                record("prod", "DEGRADED", "ns-a", null),
                record("dev", "HEALTHY", "ns-b", null)));

        assertEquals("v-1", mapper.deletedVersion);
        assertEquals(written, mapper.inserted.size());

        Map<String, Long> environments = bucketOf(mapper.inserted, "environment");
        assertEquals(Long.valueOf(2L), environments.get("prod"));
        assertEquals(Long.valueOf(1L), environments.get("dev"));

        for (InfrastructureFacetValue row : mapper.inserted) {
            assertEquals("v-1", row.getSnapshotVersion());
            assertNotNull(row.getLabel(), "label 不得为 null，否则 suggest 出现空白候选项");
            if ("environment".equals(row.getDimension()) && "prod".equals(row.getValue())) {
                assertEquals("生产", row.getLabel());
            }
            if ("healthState".equals(row.getDimension()) && "DEGRADED".equals(row.getValue())) {
                assertEquals("有损", row.getLabel());
            }
            if ("namespace".equals(row.getDimension())) {
                assertEquals(row.getValue(), row.getLabel(), "自由值 label 回落原值");
            }
        }
    }

    @Test
    void nonProjectedDimensionsAreLiftedFromRecordJson() {
        // architectureType / accessMode / credentialStatus 不在 snapshot_record 的
        // 独立列上，只能从 record_json 提升；漏了这三维就等于命令面板搜不到它们。
        StubMapper mapper = new StubMapper();
        String json = "{\"architectureType\":\"DATABASE\",\"accessMode\":\"READ_ONLY\","
                + "\"permissionProofStatus\":\"VERIFIED\"}";
        service(mapper).rebuild("v-2", Arrays.asList(
                record("prod", "HEALTHY", "ns-a", json),
                record("prod", "HEALTHY", "ns-a", json)));

        assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "architectureType").get("DATABASE"));
        assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "accessMode").get("READ_ONLY"));
        assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "credentialStatus").get("VERIFIED"));

        for (InfrastructureFacetValue row : mapper.inserted) {
            if ("architectureType".equals(row.getDimension())) {
                assertEquals("数据库", row.getLabel());
            }
            if ("accessMode".equals(row.getDimension())) {
                assertEquals("只读", row.getLabel());
            }
        }
    }

    @Test
    void unparseableRecordJsonDegradesInsteadOfFailingThePublish() {
        // facet 重算挂在快照发布的同一事务里：一条坏 record_json 若抛异常，
        // 整次快照发布回滚——那是把「搜索候选项缺一项」升级成「控制台没有数据」。
        StubMapper mapper = new StubMapper();
        int written = service(mapper).rebuild("v-3", Arrays.asList(
                record("prod", "HEALTHY", "ns-a", "{ not json"),
                record("prod", "HEALTHY", "ns-a", "")));

        assertTrue(written > 0, "投影列维度不应受坏 record_json 影响");
        assertEquals(Long.valueOf(2L), bucketOf(mapper.inserted, "environment").get("prod"));
        assertTrue(bucketOf(mapper.inserted, "architectureType").isEmpty());
    }

    @Test
    void emptySnapshotClearsTheTableAndWritesNothing() {
        StubMapper mapper = new StubMapper();
        assertEquals(0, service(mapper).rebuild("v-4", new ArrayList<InfrastructureConnectionSnapshotRecord>()));
        assertEquals("v-4", mapper.deletedVersion);
        assertTrue(mapper.inserted.isEmpty());
    }

    @Test
    void nullRecordsAreToleratedAsEmpty() {
        StubMapper mapper = new StubMapper();
        assertEquals(0, service(mapper).rebuild("v-5", null));
        assertEquals("v-5", mapper.deletedVersion);
    }

    @Test
    void everyWrittenDimensionIsOnTheWhitelist() {
        StubMapper mapper = new StubMapper();
        String json = "{\"architectureType\":\"CACHE\",\"accessMode\":\"READ_WRITE\","
                + "\"permissionProofStatus\":\"VERIFIED\"}";
        InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a", json);
        row.setProviderType("ALIYUN");
        row.setProductType("MySQL");
        row.setCategory("DB");
        row.setParseStatus("PARSED");
        row.setConnectivityStatus("REACHABLE");
        row.setConfigGroup("DEFAULT_GROUP");
        row.setRegionId("cn-shanghai");
        row.setInstanceName("mse-prod-01");
        service(mapper).rebuild("v-6", Arrays.asList(row));

        Set<String> written = new HashSet<>();
        for (InfrastructureFacetValue value : mapper.inserted) {
            written.add(value.getDimension());
        }
        assertTrue(InfrastructureFacetValueRebuilder.DIMENSIONS.containsAll(written),
                "写入了白名单外的维度：" + written);
        // 14 维全给了值，就该 14 维全落库——少一维就是「筛得了搜不到」的不对称。
        assertEquals(new HashSet<String>(InfrastructureFacetValueRebuilder.DIMENSIONS), written);
    }

    @Test
    void everyWrittenRowCarriesTheNormalizedLowercaseColumns() {
        // 写入侧漏填这两列 = suggest 一条也搜不到（SQL 只比这两列），且不会报任何错。
        // 这是本次「消除宿主 collation 依赖」改造里最静默的一种失效，故逐行断言。
        StubMapper mapper = new StubMapper();
        InfrastructureConnectionSnapshotRecord row = record("PROD", "HEALTHY", "NS-Alpha", null);
        row.setInstanceName("MySQL-Node-3");
        service(mapper).rebuild("v-lower", Arrays.asList(row));

        assertFalse(mapper.inserted.isEmpty(), "没有任何行落库，本断言失去意义");
        for (InfrastructureFacetValue value : mapper.inserted) {
            assertEquals(value.getLabel().toLowerCase(Locale.ROOT), value.getLabelLower(),
                    "label_lower 与 label 不同源：" + value.getDimension() + "/" + value.getValue());
            assertEquals(value.getValue().toLowerCase(Locale.ROOT), value.getValueLower(),
                    "value_lower 与 value 不同源：" + value.getDimension() + "/" + value.getValue());
        }
        // 原值必须原样保留——规范化列是<b>额外</b>的检索用列，不是替换。
        // 把 value 本身小写化会让候选项显示成「mysql-node-3」，而用户在列表里
        // 看到的是「MySQL-Node-3」，那是另一种「看到的搜不到/搜到的对不上」。
        assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "instance").get("MySQL-Node-3"));
        assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "namespace").get("NS-Alpha"));
    }

    @Test
    void regionAndInstanceComeFromTheColumnsTheFilterActuallyCompares() {
        // regions 筛 regionId、instances 筛 instanceName（见
        // DefaultInfrastructureConnectionResolver:403-404）。这里若误取 instanceId，
        // 用户搜到的实例名就筛不出任何东西。
        StubMapper mapper = new StubMapper();
        InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a", null);
        row.setRegionId("cn-shanghai");
        row.setInstanceId("i-should-not-be-indexed");
        row.setInstanceName("mse-prod-01");
        service(mapper).rebuild("v-7", Arrays.asList(row));

        assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "region").get("cn-shanghai"));
        assertEquals(Long.valueOf(1L), bucketOf(mapper.inserted, "instance").get("mse-prod-01"));
        assertEquals(null, bucketOf(mapper.inserted, "instance").get("i-should-not-be-indexed"));
    }

    @Test
    void parseStatusAndCredentialStatusCarryChineseLabels() {
        // 这两维此前无标签表，label 回落原值——用户敲「配置需处理」搜不到任何东西。
        StubMapper mapper = new StubMapper();
        InfrastructureConnectionSnapshotRecord row = record("prod", "HEALTHY", "ns-a",
                "{\"permissionProofStatus\":\"PROVEN_OBSERVE_ONLY\"}");
        row.setParseStatus("ERROR");
        service(mapper).rebuild("v-8", Arrays.asList(row));

        for (InfrastructureFacetValue value : mapper.inserted) {
            if ("parseStatus".equals(value.getDimension())) {
                assertEquals("配置需处理", value.getLabel());
            }
            if ("credentialStatus".equals(value.getDimension())) {
                assertEquals("已验证只读", value.getLabel());
            }
        }
    }

    /**
     * 守住 share ≤ 1 的不变量：{@code InfrastructureSuggestVO.share} 是
     * {@code facet.count / snapshot.record_count}，只有当 tally 对每条 record
     * 的每个维度<b>最多计一次</b>时才不会溢出。这个不变量此前无任何测试守卫，
     * 而 record_count 与 facet 重算是 publish 事务内的两处独立写入——
     * 哪天 tally 改成「按值计数」（比如一条 record 的多值字段拆开计），
     * 占比横条会静默画出超过 100% 的条，且没人会立刻发现。
     *
     * <p>断言的是 tally 的语义本身而非某个具体数字：<b>同一维度下所有值的计数之和
     * 不得超过 record 总数</b>。它比「count ≤ N」更强——后者对「一条 record 在同一
     * 维度下计进两个不同值」是盲的，而那恰恰是溢出的真实成因。
     */
    @Test
    void perDimensionCountsNeverExceedRecordCountSoShareStaysWithinOne() {
        StubMapper mapper = new StubMapper();
        // 刻意让各维度取值分散：同一批 record 在 environment 上有 3 个不同值、
        // 在 namespace 上有 4 个不同值，若 tally 重复计数，和会超过 4。
        String json = "{\"architectureType\":\"DATABASE\",\"accessMode\":\"READ_ONLY\","
                + "\"permissionProofStatus\":\"VERIFIED\"}";
        List<InfrastructureConnectionSnapshotRecord> records = Arrays.asList(
                record("prod", "HEALTHY", "ns-a", json),
                record("dev", "DEGRADED", "ns-b", json),
                record("prod", "HEALTHY", "ns-c", json),
                record("staging", "HEALTHY", "ns-d", json));
        long recordCount = records.size();
        service(mapper).rebuild("v-share", records);

        Map<String, Long> sumPerDimension = new HashMap<>();
        for (InfrastructureFacetValue row : mapper.inserted) {
            Long prior = sumPerDimension.get(row.getDimension());
            sumPerDimension.put(row.getDimension(),
                    (prior == null ? 0L : prior) + row.getCount());
            // 单行的占比也必须落在 [0, 1]——这是 UI 横条真正读的那个数。
            double share = row.share(recordCount);
            assertTrue(share >= 0.0 && share <= 1.0,
                    "share 溢出区间 [0,1]：" + row.getDimension() + "=" + row.getValue()
                            + " count=" + row.getCount() + " total=" + recordCount
                            + " share=" + share);
        }
        assertTrue(!sumPerDimension.isEmpty(), "重算未落任何行，本守卫会变成空断言");
        for (Map.Entry<String, Long> entry : sumPerDimension.entrySet()) {
            assertTrue(entry.getValue() <= recordCount,
                    "维度 " + entry.getKey() + " 的计数之和 " + entry.getValue()
                            + " 超过 record 总数 " + recordCount
                            + "——tally 对同一 record 的同一维度重复计数了，share 会 > 1");
        }
    }

    /** total 为 0 / count 为 null 的退化输入不得抛除零异常，也不得画出横条。 */
    @Test
    void shareDegradesToZeroWhenSnapshotHasNoRecordCount() {
        InfrastructureFacetValue row = new InfrastructureFacetValue();
        row.setCount(7L);
        assertEquals(0.0, row.share(0L), 0.0, "record_count 为 0 时 share 应为 0");
        assertEquals(0.0, row.share(-1L), 0.0, "record_count 为负时 share 应为 0");
        row.setCount(null);
        assertEquals(0.0, row.share(10L), 0.0, "count 为 null 时 share 应为 0");
    }
}

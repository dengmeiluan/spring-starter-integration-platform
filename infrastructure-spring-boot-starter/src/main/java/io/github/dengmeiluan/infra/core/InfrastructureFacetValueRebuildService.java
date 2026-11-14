package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.mapper.InfrastructureFacetValueMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * facet 值域重算：整表重建而非增量维护。
 *
 * <p>选整表重建的理由：单快照的 facet 行数在百行量级（14 维度 × 各自基数），
 * 重建成本远低于维护增量正确性的复杂度；且快照轮转本身是低频重动作。
 *
 * <p>最高基数的一维是 instance（实例名，与连接数近似同阶，实测千条连接量级下
 * 仍是千行量级的 DELETE+INSERT）——若日后基数继续上涨到影响发布耗时，
 * 该退回按维度增量而不是砍维度：砍维度会重新引入「筛得了搜不到」的不对称。
 *
 * <p>不加 {@code @Transactional}：本方法只在
 * {@code InfrastructureConnectionSnapshotStoreImpl} 的 publish
 * {@code transactionTemplate.execute} 回调内被调用，事务边界由调用侧持有。
 * 自带 {@code @Transactional} 反而会在这里引入一层无意义的传播语义
 * （且该类由内部构造、不经代理时注解静默失效——更坏的失效模式）。
 */
@Service
public class InfrastructureFacetValueRebuildService {

    /** snapshot_record 上有独立投影列的 11 个维度：维度名 → 列取值器。 */
    private static final Map<String, RecordField> PROJECTED = new LinkedHashMap<String, RecordField>();

    /**
     * record_json 上的 3 个维度：维度名 → payload 键名。
     * 这三维不在 snapshot_record 的独立列上（与 V5 连接检索投影同款提升口径：
     * credentialStatus 取 payload 的 permissionProofStatus）。
     */
    private static final Map<String, String> LIFTED = new LinkedHashMap<String, String>();

    static {
        PROJECTED.put("environment", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getEnvironment(); }
        });
        PROJECTED.put("providerType", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getProviderType(); }
        });
        PROJECTED.put("productType", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getProductType(); }
        });
        PROJECTED.put("category", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getCategory(); }
        });
        PROJECTED.put("parseStatus", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getParseStatus(); }
        });
        PROJECTED.put("connectivityStatus", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getConnectivityStatus(); }
        });
        PROJECTED.put("healthState", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getHealthState(); }
        });
        // region 取 regionId、instance 取 instanceName——与筛选侧口径一致
        // （DefaultInfrastructureConnectionResolver:403-404：regions 比 regionId，
        // instances 比 instanceName）。取错字段会让筛得到的值搜不到、搜到的值筛不出。
        PROJECTED.put("region", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getRegionId(); }
        });
        PROJECTED.put("instance", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getInstanceName(); }
        });
        PROJECTED.put("namespace", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getNamespaceName(); }
        });
        PROJECTED.put("group", new RecordField() {
            public String of(InfrastructureConnectionSnapshotRecord r) { return r.getConfigGroup(); }
        });

        LIFTED.put("architectureType", "architectureType");
        LIFTED.put("accessMode", "accessMode");
        LIFTED.put("credentialStatus", "permissionProofStatus");
    }

    /** Java 8 无法用方法引用直接充当命名的取值器映射值，用单方法接口显式声明。 */
    private interface RecordField {
        String of(InfrastructureConnectionSnapshotRecord record);
    }

    private final InfrastructureFacetValueMapper mapper;
    private final InfrastructureConnectionSnapshotCodec codec;

    public InfrastructureFacetValueRebuildService(InfrastructureFacetValueMapper mapper,
                                                  InfrastructureConnectionSnapshotCodec codec) {
        this.mapper = mapper;
        this.codec = codec;
    }

    /**
     * 重算指定快照的 facet 值域，返回写入行数。
     *
     * <p>先清后写：DIMENSIONS 是 14 维的全集，但只有实际出现过值的维度会落行——
     * 某维度全空即值域为空（suggest 搜不到该维度的值），不影响筛选可用性。
     */
    public int rebuild(String snapshotVersion,
                       List<InfrastructureConnectionSnapshotRecord> records) {
        mapper.deleteBySnapshotVersion(snapshotVersion);

        List<InfrastructureConnectionSnapshotRecord> rows = records == null
                ? Collections.<InfrastructureConnectionSnapshotRecord>emptyList() : records;

        Map<String, Map<String, Long>> counts = new LinkedHashMap<String, Map<String, Long>>();
        for (InfrastructureConnectionSnapshotRecord record : rows) {
            if (record == null) {
                continue;
            }
            for (Map.Entry<String, RecordField> entry : PROJECTED.entrySet()) {
                tally(counts, entry.getKey(), entry.getValue().of(record));
            }
            Map<String, Object> payload = decodeQuietly(record.getRecordJson());
            if (payload == null) {
                continue;
            }
            for (Map.Entry<String, String> entry : LIFTED.entrySet()) {
                Object raw = payload.get(entry.getValue());
                tally(counts, entry.getKey(), raw == null ? null : String.valueOf(raw));
            }
        }

        List<InfrastructureFacetValue> facets = new ArrayList<InfrastructureFacetValue>();
        // 按 DIMENSIONS 的顺序落库，让同一快照的写入顺序稳定可比对。
        for (String dimension : InfrastructureFacetValueRebuilder.DIMENSIONS) {
            Map<String, Long> bucket = counts.get(dimension);
            if (bucket == null) {
                continue;
            }
            for (Map.Entry<String, Long> hit : bucket.entrySet()) {
                InfrastructureFacetValue facet = new InfrastructureFacetValue();
                facet.setSnapshotVersion(snapshotVersion);
                facet.setDimension(dimension);
                facet.setValue(hit.getKey());
                facet.setLabel(InfrastructureFacetValueRebuilder.labelOf(dimension, hit.getKey()));
                // 检索用的小写规范化列（V10/V7）。写入侧落库、查询侧只比这两列，
                // 使「敲 PROD 能否命中 prod」不再取决于宿主库的 collation。
                // 刻意复用 InfrastructureSuggestService.toSearchForm 而不是就地写
                // toLowerCase：两侧各写一份是口径分裂的温床，而这一列存在的全部意义
                // 就是让两侧口径可证明地一致。
                facet.setLabelLower(InfrastructureSuggestService.toSearchForm(facet.getLabel()));
                facet.setValueLower(InfrastructureSuggestService.toSearchForm(facet.getValue()));
                facet.setCount(hit.getValue());
                facets.add(facet);
            }
        }

        if (facets.isEmpty()) {
            return 0;
        }
        return mapper.batchInsert(facets);
    }

    private void tally(Map<String, Map<String, Long>> counts, String dimension, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        Map<String, Long> bucket = counts.get(dimension);
        if (bucket == null) {
            bucket = new LinkedHashMap<String, Long>();
            counts.put(dimension, bucket);
        }
        Long current = bucket.get(value);
        bucket.put(value, current == null ? 1L : current + 1L);
    }

    /**
     * record_json 解析失败即跳过该记录的 3 个提升维度，不向上抛。
     *
     * <p>理由：facet 重算挂在快照发布的同一事务里。一条坏 record_json 若抛异常，
     * 整次快照发布回滚——那是把「搜索候选项缺一项」升级成「控制台没有数据」，
     * 失效放大方向错了。投影列维度不受影响，照常计数。
     */
    private Map<String, Object> decodeQuietly(String recordJson) {
        if (recordJson == null || recordJson.trim().isEmpty()) {
            return null;
        }
        try {
            return codec.decodeRecordAsMap(recordJson);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}

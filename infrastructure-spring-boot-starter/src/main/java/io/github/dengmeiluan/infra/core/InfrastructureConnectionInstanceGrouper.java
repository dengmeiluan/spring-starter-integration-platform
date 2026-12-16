package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionInstanceQuery;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionInstanceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 连接列表 → 实例视图（去重分组）的纯函数（2026-11-25）。
 *
 * <h3>为什么分组放在内存里而不是 SQL GROUP BY</h3>
 * 快照全量在本进程的 L1 缓存里（同一份 {@link InfrastructureConnectionListVO} 已供
 * 列表视图使用），分组只需要一次线性扫描；投影表没有 instance_id 列，为这一视图加
 * 迁移列会扩大发布面。连接基数以百计，内存分组的成本远小于新增一列索引的长期维护面。
 *
 * <h3>去重键与「未归属」</h3>
 * 有 instanceId 的行：{@code productType + '\u0000' + instanceId}——同产品同实例才合并，
 * 不同产品同名 instanceId 不得混为一谈。
 * 没有 instanceId 的行：**每行独立成组**并标 unassigned。把不能证明同源的行合并，
 * 就是在「这个实例下有哪些配置」上编造答案。
 */
public final class InfrastructureConnectionInstanceGrouper {

    private InfrastructureConnectionInstanceGrouper() {
    }

    public static InfrastructureConnectionInstanceListVO group(
            InfrastructureConnectionListVO full,
            InfrastructureConnectionInstanceQuery query) {
        List<InfrastructureConnectionVO> all = full == null || full.getRecords() == null
                ? Collections.<InfrastructureConnectionVO>emptyList()
                : full.getRecords();
        String keyword = normalizeKeyword(query == null ? null : query.getKeyword());
        Set<String> productFilter = clean(query == null ? null : query.getProductTypes());
        Set<String> environmentFilter = clean(query == null ? null : query.getEnvironments());

        Map<String, GroupBuilder> groups = new LinkedHashMap<String, GroupBuilder>();
        long matchedConnections = 0;
        for (InfrastructureConnectionVO row : all) {
            if (row == null) {
                continue;
            }
            if (!matchesFilter(row, productFilter, environmentFilter)) {
                continue;
            }
            GroupBuilder builder = groups.get(keyOf(row));
            if (builder == null) {
                builder = new GroupBuilder(row);
                groups.put(keyOf(row), builder);
            }
            builder.add(row);
            matchedConnections++;
        }

        List<InfrastructureConnectionInstanceVO> instances =
                new ArrayList<InfrastructureConnectionInstanceVO>(groups.size());
        for (GroupBuilder builder : groups.values()) {
            if (keyword != null && !builder.matchesKeyword(keyword)) {
                continue;
            }
            instances.add(builder.build());
        }
        instances.sort(ORDER);

        int pageSize = clamp(query == null ? 20 : query.getPageSize(), 1, 200);
        int pageNum = clamp(query == null ? 1 : query.getPageNum(), 1, Integer.MAX_VALUE);
        int from = Math.min((pageNum - 1) * pageSize, instances.size());
        int to = Math.min(from + pageSize, instances.size());
        List<InfrastructureConnectionInstanceVO> page =
                new ArrayList<InfrastructureConnectionInstanceVO>(instances.subList(from, to));

        return new InfrastructureConnectionInstanceListVO(
                page,
                instances.size(),
                matchedConnections,
                full == null ? null : full.getSnapshotVersion(),
                full != null && full.isFromCache(),
                full == null ? null : full.getCacheExpiresAt(),
                full == null || full.getWarnings() == null
                        ? Collections.<String>emptyList() : full.getWarnings(),
                full == null || full.getSourceStatuses() == null
                        ? Collections.<io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO>emptyList()
                        : full.getSourceStatuses());
    }

    private static final Comparator<InfrastructureConnectionInstanceVO> ORDER =
            Comparator.comparingInt((InfrastructureConnectionInstanceVO g) -> g.isUnassigned() ? 1 : 0)
                    .thenComparing(g -> nvl(g.getProductType()))
                    .thenComparing(g -> nvl(g.getInstanceName()))
                    .thenComparing(g -> nvl(g.getInstanceKey()));

    private static String keyOf(InfrastructureConnectionVO row) {
        String instanceId = trim(row.getInstanceId());
        if (instanceId == null) {
            return "\u0000row\u0000" + nvl(row.getConnectionId());
        }
        return nvl(row.getProductType()) + '\u0000' + instanceId;
    }

    private static boolean matchesFilter(InfrastructureConnectionVO row,
                                         Set<String> productFilter,
                                         Set<String> environmentFilter) {
        if (!productFilter.isEmpty() && !productFilter.contains(nvl(row.getProductType()))) {
            return false;
        }
        return environmentFilter.isEmpty()
                || environmentFilter.contains(nvl(row.getEnvironment()));
    }

    private static Set<String> clean(List<String> values) {
        Set<String> out = new LinkedHashSet<String>();
        if (values != null) {
            for (String value : values) {
                String trimmed = trim(value);
                if (trimmed != null) {
                    out.add(trimmed);
                }
            }
        }
        return out;
    }

    private static String normalizeKeyword(String keyword) {
        String trimmed = trim(keyword);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static final class GroupBuilder {
        private final String key;
        private final String instanceId;
        private final String productType;
        private final boolean unassigned;
        private final List<InfrastructureConnectionVO> records = new ArrayList<InfrastructureConnectionVO>();
        private final Set<String> environments = new TreeSet<String>();
        private String instanceName;
        private String endpointSummary;
        private int healthyCount;

        GroupBuilder(InfrastructureConnectionVO first) {
            this.instanceId = trim(first.getInstanceId());
            this.productType = trim(first.getProductType());
            this.unassigned = instanceId == null;
            this.key = keyOf(first);
        }

        void add(InfrastructureConnectionVO row) {
            records.add(row);
            String env = trim(row.getEnvironment());
            if (env != null) {
                environments.add(env);
            }
            if (instanceName == null) {
                instanceName = trim(row.getInstanceName());
            }
            if (endpointSummary == null) {
                endpointSummary = trim(row.getEndpointSummary());
            }
            if ("HEALTHY".equals(row.getHealthState())) {
                healthyCount++;
            }
        }

        boolean matchesKeyword(String keyword) {
            if (contains(instanceId, keyword) || contains(instanceName, keyword)
                    || contains(productType, keyword) || contains(endpointSummary, keyword)) {
                return true;
            }
            for (InfrastructureConnectionVO row : records) {
                if (contains(row.getDisplayName(), keyword)
                        || contains(row.getDataId(), keyword)
                        || contains(row.getNamespace(), keyword)
                        || contains(row.getGroup(), keyword)
                        || contains(row.getEndpointSummary(), keyword)
                        || contains(row.getConnectionId(), keyword)) {
                    return true;
                }
            }
            return false;
        }

        InfrastructureConnectionInstanceVO build() {
            String name;
            if (unassigned) {
                // 即便来源给了 instanceName，没有 instanceId 就不是可去重的实例——
                // 名字必须带「未标注实例」后缀，否则用户会以为是实例视图漏了 id。
                String base = instanceName;
                if (base == null && !records.isEmpty()) {
                    base = trim(records.get(0).getDisplayName());
                }
                name = (base == null ? "未命名连接" : base) + "（未标注实例）";
            } else {
                name = instanceName != null ? instanceName : (instanceId != null ? instanceId : key);
            }
            return InfrastructureConnectionInstanceVO.builder()
                    .instanceKey(key)
                    .instanceId(instanceId)
                    .productType(productType)
                    .instanceName(name)
                    .endpointSummary(endpointSummary)
                    .environments(new ArrayList<String>(environments))
                    .connectionCount(records.size())
                    .healthyCount(healthyCount)
                    .unassigned(unassigned)
                    .records(records)
                    .build();
        }

        private static boolean contains(String haystack, String needle) {
            return haystack != null && haystack.toLowerCase(Locale.ROOT).contains(needle);
        }
    }
}

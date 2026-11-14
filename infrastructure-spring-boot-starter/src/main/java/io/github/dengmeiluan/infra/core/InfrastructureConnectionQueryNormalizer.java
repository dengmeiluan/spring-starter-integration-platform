package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class InfrastructureConnectionQueryNormalizer {

    /** 服务端分页默认与上限（新契约 2.0.0）：与 InfrastructureConnectionQuery 字段默认同源。 */
    static final int DEFAULT_PAGE_NUM = 1;
    static final int DEFAULT_PAGE_SIZE = 20;
    /** 2.0.18：100 → 1000——控制台产品化档位 100/200/500/1000（默认仍 20，前端显式传参）。 */
    static final int MAX_PAGE_SIZE = 1000;
    /**
     * 页码上界：对齐资源侧 {@code InfrastructureResourceLocatorServiceImpl.MAX_PAGE_NUMBER}
     * 先例——超界即拒绝（无 clamp），防 (pageNum-1)*pageSize 的 int 溢出变负
     * （负 OFFSET 在 PG 直接 500）。10_000 * 1000 = 1e7 &lt; Integer.MAX_VALUE，算术安全。
     */
    static final int MAX_PAGE_NUM = 10_000;
    static final String DEFAULT_SORT_BY = "name";
    static final String DEFAULT_SORT_ORDER = "asc";

    private InfrastructureConnectionQueryNormalizer() {
    }

    static InfrastructureConnectionQuery normalize(InfrastructureConnectionQuery query) {
        InfrastructureConnectionQuery normalized = new InfrastructureConnectionQuery();
        if (query == null) {
            return normalized;
        }
        normalized.setRegions(normalize(query.getRegions()));
        normalized.setInstances(normalize(query.getInstances()));
        normalized.setNamespaces(normalize(query.getNamespaces()));
        normalized.setGroups(normalize(query.getGroups()));
        normalized.setCategories(normalize(query.getCategories()));
        normalized.setProductTypes(normalize(query.getProductTypes()));
        normalized.setEnvironments(normalize(query.getEnvironments()));
        normalized.setProviderTypes(normalize(query.getProviderTypes()));
        normalized.setArchitectureTypes(normalize(query.getArchitectureTypes()));
        normalized.setAccessModes(normalize(query.getAccessModes()));
        normalized.setParseStatuses(normalize(query.getParseStatuses()));
        normalized.setConnectivityStatuses(normalize(query.getConnectivityStatuses()));
        normalized.setCredentialStatuses(normalize(query.getCredentialStatuses()));
        normalized.setHealthStates(normalizeHealthStates(query.getHealthStates()));
        normalized.setExportFormats(normalize(query.getExportFormats()));
        normalized.setKeyword(normalize(query.getKeyword()));
        normalized.setPageNum(pageNum(query.getPageNum()));
        normalized.setPageSize(pageSize(query.getPageSize()));
        normalized.setSortBy(sortBy(query.getSortBy()));
        normalized.setSortOrder(sortOrder(query.getSortOrder()));
        return normalized;
    }

    /**
     * pageNum &lt; 1 收敛默认 1（负数/零页码无意义，不抛——与旧内存契约宽松语义一致）；
     * &gt; {@link #MAX_PAGE_NUM} 拒绝（BizException）——对齐资源侧 normalizeQuery
     * 超界即 INVALID_REQUEST 的先例语义（超界请求是客户端错误，钳制会静默返回误导性页）。
     */
    static int pageNum(int value) {
        if (value > MAX_PAGE_NUM) {
            throw new BizException("分页页码超出上限");
        }
        return value < DEFAULT_PAGE_NUM ? DEFAULT_PAGE_NUM : value;
    }

    /** pageSize &lt; 1 回默认 20，&gt; 1000 截断 1000（单页投影行数硬上限，2.0.18 随控制台档位放宽）。 */
    static int pageSize(int value) {
        if (value < 1) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(MAX_PAGE_SIZE, value);
    }

    /** 排序键仅白名单 name/verifiedAt/latency 直通，其余（含注入串/null）回退 name。 */
    static String sortBy(String value) {
        String trimmed = value == null ? "" : value.trim();
        return "name".equals(trimmed) || "verifiedAt".equals(trimmed) || "latency".equals(trimmed)
                ? trimmed : DEFAULT_SORT_BY;
    }

    /** 排序方向仅 desc 有别，其余一律收敛 asc。 */
    static String sortOrder(String value) {
        return "desc".equals(value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT))
                ? "desc" : DEFAULT_SORT_ORDER;
    }

    /**
     * 健康状态白名单。用 HashSet 而非 Collections.unmodifiableSet 包装的 Arrays.asList，
     * 是为了 contains(null) 不抛 NPE（null 元素走降级跳过而非异常，见 normalizeHealthStates）。
     */
    private static final Set<String> HEALTH_STATES;

    static {
        Set<String> states = new HashSet<>(
                Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"));
        HEALTH_STATES = Collections.unmodifiableSet(states);
    }

    /**
     * 健康状态归一 + 白名单校验。与其他维度有两点刻意的不同：
     * 1. 归一到**大写**（其余维度归一小写）——落库列 health_state 存的是大写四态，
     *    见 V8 迁移的 CHECK 约束，小写下推会一条都匹配不上。
     * 2. 未知值**抛错而非静默丢弃**——未知维度值静默丢弃会导致「筛了但没生效」，
     *    用户看到全量列表却以为已过滤，属于最难排查的一类错觉。
     * null / 空白元素仍按既有宽松语义跳过。
     */
    private static List<String> normalizeHealthStates(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : raw) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            if (!HEALTH_STATES.contains(upper)) {
                throw new IllegalArgumentException("不支持的健康状态筛选值：" + value);
            }
            normalized.add(upper);
        }
        return new ArrayList<>(normalized);
    }

    private static List<String> normalize(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String value : values) {
            String item = normalize(value);
            if (!item.isEmpty()) {
                normalized.add(item);
            }
        }
        return new ArrayList<>(normalized);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}

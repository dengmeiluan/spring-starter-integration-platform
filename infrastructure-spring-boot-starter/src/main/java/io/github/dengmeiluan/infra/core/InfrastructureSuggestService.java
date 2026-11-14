package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * facet 值域 suggest 的纯函数层。
 *
 * <p>设计前提：用户敲的是「生产」而不是「env:prod」——维度名对使用者不可见，
 * 只是熟练者的加速器。因此 dimensionLabel 必须是中文，且匹配走 label 优先。
 *
 * <p>排序与限流为什么在 Java 侧而不在 SQL 侧：mapper 的 searchByLabelPrefix
 * 只按 {@code count DESC, label ASC} 排序并在 DB 侧 LIMIT。两条体验规则在 SQL 里
 * 表达代价过高（精确优先要 CASE WHEN、分维限流要窗口函数——后者 MySQL 5.7 没有，
 * 而本 starter 的宿主 MySQL 版本下限并未统一），故 DB 侧只负责「按大桶优先取一个
 * 候选池」，池子的重排与限流在这里做。代价是要多取（见 {@link #fetchSize(int)}）。
 */
public final class InfrastructureSuggestService {

    private static final int DEFAULT_LIMIT = 8;
    private static final int MAX_LIMIT = 20;

    /**
     * 单维度候选上限。取 3 的依据：默认 8 个位次下，3 条上限保证至少能露出
     * 3 个不同维度——「结构化候选」的价值在于让用户看见「这个词还可能是别的维度的值」，
     * 一个维度吃掉全部位次就退化成了普通补全。
     */
    public static final int MAX_PER_DIMENSION = 3;

    /** 候选池的过取倍数与硬上限：过取是 Java 侧重排能生效的前提。 */
    private static final int OVERFETCH_FACTOR = 5;
    public static final int MAX_FETCH_SIZE = 100;

    private static final Map<String, String> DIMENSION_LABELS;

    static {
        Map<String, String> labels = new HashMap<String, String>();
        labels.put("environment", "环境");
        labels.put("providerType", "提供商");
        labels.put("productType", "产品");
        labels.put("category", "分类");
        labels.put("architectureType", "架构");
        labels.put("accessMode", "访问模式");
        labels.put("parseStatus", "解析状态");
        labels.put("connectivityStatus", "连通状态");
        labels.put("credentialStatus", "凭据状态");
        labels.put("healthState", "健康");
        // region / instance 是 Task 6b 补进物化表的两维，简报的标签表漏了它们。
        // 漏掉会让候选项显示成「instance = xxx」，正是本任务要消除的「逼人记 key」。
        labels.put("region", "地域");
        labels.put("instance", "实例");
        labels.put("namespace", "命名空间");
        labels.put("group", "Group");
        DIMENSION_LABELS = Collections.unmodifiableMap(labels);
    }

    private InfrastructureSuggestService() {
    }

    /** 维度中文名；未登记的维度回落原值（不抛，宁可显示英文也不能让 suggest 挂）。 */
    public static String dimensionLabel(String dimension) {
        String label = DIMENSION_LABELS.get(dimension);
        return label == null ? dimension : label;
    }

    public static List<InfrastructureSuggestVO> toSuggestions(List<InfrastructureFacetValue> facets, long total) {
        if (facets == null) {
            return Collections.emptyList();
        }
        List<InfrastructureSuggestVO> suggestions = new ArrayList<InfrastructureSuggestVO>(facets.size());
        for (InfrastructureFacetValue facet : facets) {
            InfrastructureSuggestVO vo = new InfrastructureSuggestVO();
            vo.setDimension(facet.getDimension());
            vo.setDimensionLabel(dimensionLabel(facet.getDimension()));
            vo.setValue(facet.getValue());
            vo.setLabel(facet.getLabel());
            vo.setCount(facet.getCount() == null ? 0L : facet.getCount());
            vo.setShare(facet.share(total));
            suggestions.add(vo);
        }
        return suggestions;
    }

    /**
     * 候选池重排 + 限流。
     *
     * <p>排序：精确命中（label 或 value 与关键词全等，忽略大小写）优先于前缀命中；
     * 同档内按 count 降序、label 升序。<b>没有「中段匹配」这一档</b>——mapper 的
     * SQL 是 {@code LIKE keyword%}，池子里全是前缀命中，无中段候选可排。
     *
     * <p>限流：先按全局排序逐维取满 {@link #MAX_PER_DIMENSION}，再用剩余候选
     * 把 limit 填满。两趟而非一趟的理由：一趟限流会让「只命中一个维度」的查询
     * 只返回 3 条，用户要 8 条却拿 3 条，看起来像结果丢了。
     */
    public static List<InfrastructureFacetValue> rankAndTrim(List<InfrastructureFacetValue> facets,
                                                            String keyword,
                                                            int limit) {
        if (facets == null || facets.isEmpty()) {
            return Collections.emptyList();
        }
        final String needle = toSearchForm(normalizeKeyword(keyword));

        List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>(facets);
        Collections.sort(pool, new Comparator<InfrastructureFacetValue>() {
            @Override
            public int compare(InfrastructureFacetValue left, InfrastructureFacetValue right) {
                int byExact = Boolean.compare(isExact(right, needle), isExact(left, needle));
                if (byExact != 0) {
                    return byExact;
                }
                int byCount = Long.compare(countOf(right), countOf(left));
                if (byCount != 0) {
                    return byCount;
                }
                return safe(left.getLabel()).compareTo(safe(right.getLabel()));
            }
        });

        int cap = clampLimit(limit);
        List<InfrastructureFacetValue> picked = new ArrayList<InfrastructureFacetValue>(cap);
        Map<String, Integer> perDimension = new HashMap<String, Integer>();
        Set<Integer> takenIndexes = new HashSet<Integer>();

        for (int i = 0; i < pool.size() && picked.size() < cap; i++) {
            InfrastructureFacetValue row = pool.get(i);
            String dimension = safe(row.getDimension());
            Integer used = perDimension.get(dimension);
            int count = used == null ? 0 : used.intValue();
            if (count >= MAX_PER_DIMENSION) {
                continue;
            }
            perDimension.put(dimension, count + 1);
            picked.add(row);
            takenIndexes.add(i);
        }
        // 第二趟：位次还没填满说明候选维度不够多，用被限流挡下的候选补齐。
        for (int i = 0; i < pool.size() && picked.size() < cap; i++) {
            if (!takenIndexes.contains(i)) {
                picked.add(pool.get(i));
            }
        }
        return picked;
    }

    /** DB 侧取多少行：过取以便 Java 侧重排有可排的东西，同时受 MAX_FETCH_SIZE 约束。 */
    public static int fetchSize(int limit) {
        return Math.min(clampLimit(limit) * OVERFETCH_FACTOR, MAX_FETCH_SIZE);
    }

    /** 空白输入返回空串——空态由命令面板的「最近使用 + 常用命令」承担，不触发查询。 */
    public static String normalizeKeyword(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /**
     * LIKE 转义符。<b>为什么是 {@code !} 而不是习惯的反斜杠</b>：MySQL 的字符串字面量里
     * 反斜杠自身就是转义符，SQL 侧要写成 {@code ESCAPE '\\\\'} 才等价于 PG 的
     * {@code ESCAPE '\\'}，同一份静态 SQL 无法双方言共用。{@code !} 在两个方言的字面量里
     * 都无特殊含义，双方言逐字相同。
     */
    public static final char LIKE_ESCAPE = '!';

    /**
     * 把关键词转义成 LIKE 模式的字面量部分。
     *
     * <p>动机：mapper 的 {@code LIKE CONCAT(#{keyword}, '%')} 走参数绑定，<b>不存在 SQL
     * 注入</b>，但用户敲的 {@code %} / {@code _} 会被当通配符——敲一个百分号就把整个值域
     * 捞回来（只读 + 有 100 行硬上限，危害低，但「敲个符号出来一堆莫名其妙的东西」用户
     * 能直接感知）。这里把 {@code %}、{@code _} 和转义符自身前置 {@link #LIKE_ESCAPE}，
     * 配合 SQL 侧的 {@code ESCAPE '!'} 子句让它们回归字面量。
     *
     * <p>只喂给 mapper：Java 侧的精确命中判定（{@link #rankAndTrim}）必须继续拿未转义的
     * 原词，否则用户敲 {@code 100%} 时转义后的 {@code 100!%} 永远不等于 label，精确档失效。
     */
    public static String escapeLikePattern(String keyword) {
        String normalized = normalizeKeyword(keyword);
        StringBuilder escaped = new StringBuilder(normalized.length() + 4);
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            if (ch == '%' || ch == '_' || ch == LIKE_ESCAPE) {
                escaped.append(LIKE_ESCAPE);
            }
            escaped.append(ch);
        }
        return escaped.toString();
    }

    /**
     * 检索用的规范化形式：小写。写入侧（{@code InfrastructureFacetValueRebuildService}
     * 落 label_lower / value_lower）与查询侧（{@link #likePattern}）<b>必须共用这一个函数</b>
     * ——两侧各写一份 toLowerCase 是同款口径分裂的温床。
     *
     * <p>{@code Locale.ROOT} 而非默认 locale：土耳其语 locale 下 {@code "I".toLowerCase()}
     * 得到的是点下 i（U+0131），落库与查询若跑在不同 locale 的 JVM 上就会互相搜不到。
     * 宿主的 JVM locale 不该影响检索行为，理由与「宿主的 DB collation 不该影响检索行为」
     * 完全同源——这一列存在的全部意义就是消除这类环境依赖。
     *
     * <p>null 入参返回空串，不抛：本函数在快照重算路径上对每个维度值都会调用一次。
     */
    public static String toSearchForm(String raw) {
        return raw == null ? "" : raw.toLowerCase(Locale.ROOT);
    }

    /**
     * 喂给 mapper 的 LIKE 模式：先小写规范化，再转义通配符。
     *
     * <p><b>为什么是「先小写、再转义」而不是反过来</b>：今天两种顺序的输出<b>逐字相同</b>
     * ——转义只做一件事，即在 {@code %} / {@code _} / {@code !} 前插入 {@code !}，
     * 而这三个字符都无大小写形态，且小写映射也绝不会从别的字符产出它们。
     * 既然结果相同，就按语义正确的那一序：小写化是「归一到列的口径」（列里存的是
     * {@link #toSearchForm} 的产物，模式的字面量部分必须是同一口径），转义是「SQL 语法层
     * 的处理」。域内归一先于语法转义。反序则是对一个已经掺入 SQL 元字符的串做文本归一
     * ——今天无害，但若日后转义符换成有大小写形态的字符（如 {@code 'E'}），反序会把
     * 转义符自身小写掉，与 SQL 里的 {@code ESCAPE 'E'} 失配并静默漏命中。
     * 有 {@code likePatternIsLowercaseThenEscapedAndBothOrdersAgreeToday} 锁死这一点。
     */
    public static String likePattern(String keyword) {
        return escapeLikePattern(toSearchForm(normalizeKeyword(keyword)));
    }

    /** 收敛 limit 保护 80ms 预算：非正数回落默认 8，超过 20 收敛到 20。 */
    public static int clampLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private static boolean isExact(InfrastructureFacetValue row, String needle) {
        if (needle.isEmpty()) {
            return false;
        }
        return needle.equals(toSearchForm(safe(row.getLabel())))
                || needle.equals(toSearchForm(safe(row.getValue())));
    }

    private static long countOf(InfrastructureFacetValue row) {
        return row.getCount() == null ? 0L : row.getCount().longValue();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

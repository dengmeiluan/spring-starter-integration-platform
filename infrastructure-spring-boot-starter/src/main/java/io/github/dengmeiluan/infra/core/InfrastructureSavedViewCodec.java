package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * 常用视图的筛选条件稳定编解码（Task 10）。
 *
 * <p><b>稳定性是硬要求</b>，两个原因：
 * <ol>
 *   <li>同一组条件必须编码出<b>逐字节相同</b>的 JSON，否则「存为常用视图」两次会得到两条记录；</li>
 *   <li>URL 分享出去必须每次一致，否则同事拿到的链接与你看到的不是同一个东西。</li>
 * </ol>
 * 手段：维度按名排序（{@link TreeMap}）、维度内的值排序去重（{@link TreeSet}）、空维度整个省略。
 *
 * <h3>刻意不编码的三样东西</h3>
 * <ul>
 *   <li><b>分页</b>——页码不是筛选条件，把它带进「视图」会让人分享出一个停在第 7 页的链接。</li>
 *   <li><b>排序</b>——同理，它不收窄结果集只改变顺序。更要紧的是<b>向后兼容</b>：
 *       filter_json 一旦把排序编进去，所有存量行的编码都会变，
 *       旧行与新编码永远比不相等，「同一个视图两条记录」当场复现。
 *       真要记住排序，应另加一列而不是动 filter_json 的字节。</li>
 *   <li><b>大小写归一</b>——归一是 {@code InfrastructureConnectionQueryNormalizer} 的职责，
 *       且它对 {@code healthStates} 归一到<b>大写</b>（落库列 {@code health_state} 存大写四态，
 *       见 V8 的 CHECK），对其余维度归一到小写。编解码器再插一手小写化，
 *       会把 {@code BLOCKED} 存成 {@code blocked}，下推时一条都匹配不上——
 *       「只看异常」的视图打开就是空的。这里只做 trim / 去空 / 去重 / 排序，不碰大小写。</li>
 * </ul>
 *
 * <h3>与 {@code InfrastructureBatchSelectionResolver.canonicalFilter} 的关系</h3>
 * 那个私有方法也做「排序后的筛选指纹」，但契约不同：它<b>保留空维度</b>（指纹要求形状固定），
 * 而这里<b>省略空维度</b>（存储与 URL 要求最短）。两者刻意不合并。
 * 顺带记一笔：{@code canonicalFilter} 至今<b>没有</b> {@code credentialStatuses} 与
 * {@code healthStates} 两维（它们是 2.0.0 / Task 5 后加的），属既有缺口，不在本任务范围内。
 *
 * <h3>维度覆盖是被机械守卫锁住的</h3>
 * {@link #dimensionNames()} 与 {@link InfrastructureConnectionQuery} 上的
 * {@code List} 字段集合必须完全相等，由
 * {@code InfrastructureSavedViewCodecTest#everyFilterableDimensionOnTheQueryIsCoveredByTheCodec}
 * 反射比对。漏一维 = 存下来的视图比用户看到的列表宽，静默且极难归因。
 * 简报的参考实现漏掉了 {@code exportFormats}，正是被这条守卫抓出来的
 * （它是真筛选：{@code InfrastructureConnectionServiceImpl:1209}
 * 用 {@code matchesAny} 拿它收窄结果集）。
 *
 * <p><b>Java 8</b>：本模块 {@code <java.version>1.8</java.version>}。简报参考实现用的
 * {@code Map.ofEntries} / {@code Map.entry}（Java 9）、{@code instanceof} 模式匹配（Java 16）、
 * {@code URLEncoder.encode(String, Charset)}（Java 10）在此均不可用，已逐一改写。</p>
 */
public final class InfrastructureSavedViewCodec {

    /** 连接页的视图域。今天<b>只有</b>这一个域有编解码器，见 {@link #supportedScopes()}。 */
    public static final String SCOPE_CONNECTIONS = "connections";

    private static final String KEYWORD = "keyword";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 页面域白名单。V13 的 {@code chk_infra_saved_view_scope} 必须与本集合<b>逐字一致</b>
     * （由 {@code SavedViewMigrationTest} 机械比对）。
     *
     * <p>只有一个值不是遗漏：{@link #toUrlFragment} 写死了 {@code #/connections?}，
     * 资源页的视图<b>没有</b>编解码器。放宽 CHECK 却没有对应的编解码器，
     * 结果是能存进去、读不回来的行——用户存了个视图，打开时什么也没有。
     * 将来支持资源页视图时，加编解码器与放宽 CHECK 应当在同一次变更里完成。</p>
     */
    private static final Set<String> SUPPORTED_SCOPES;

    /**
     * 可筛维度 → 读写访问器。<b>声明序刻意与 {@link InfrastructureConnectionQuery}
     * 的字段序一致</b>（便于人工核对），而不是字典序——编码时才排进 {@link TreeMap}。
     *
     * <p>读写放在同一个条目里是为了让「编得出就一定解得回」在结构上成立：
     * 分成两份清单时，往编码侧加了维度、忘了解码侧，用户的视图会静默少一刀筛选。</p>
     */
    private static final Map<String, Dimension> DIMENSIONS;

    static {
        Set<String> scopes = new HashSet<String>(Arrays.asList(SCOPE_CONNECTIONS));
        SUPPORTED_SCOPES = Collections.unmodifiableSet(scopes);

        Map<String, Dimension> dimensions = new LinkedHashMap<String, Dimension>();
        dimensions.put("regions", new Dimension(
                InfrastructureConnectionQuery::getRegions,
                InfrastructureConnectionQuery::setRegions));
        dimensions.put("instances", new Dimension(
                InfrastructureConnectionQuery::getInstances,
                InfrastructureConnectionQuery::setInstances));
        dimensions.put("namespaces", new Dimension(
                InfrastructureConnectionQuery::getNamespaces,
                InfrastructureConnectionQuery::setNamespaces));
        dimensions.put("groups", new Dimension(
                InfrastructureConnectionQuery::getGroups,
                InfrastructureConnectionQuery::setGroups));
        dimensions.put("categories", new Dimension(
                InfrastructureConnectionQuery::getCategories,
                InfrastructureConnectionQuery::setCategories));
        dimensions.put("productTypes", new Dimension(
                InfrastructureConnectionQuery::getProductTypes,
                InfrastructureConnectionQuery::setProductTypes));
        dimensions.put("environments", new Dimension(
                InfrastructureConnectionQuery::getEnvironments,
                InfrastructureConnectionQuery::setEnvironments));
        dimensions.put("providerTypes", new Dimension(
                InfrastructureConnectionQuery::getProviderTypes,
                InfrastructureConnectionQuery::setProviderTypes));
        dimensions.put("architectureTypes", new Dimension(
                InfrastructureConnectionQuery::getArchitectureTypes,
                InfrastructureConnectionQuery::setArchitectureTypes));
        dimensions.put("accessModes", new Dimension(
                InfrastructureConnectionQuery::getAccessModes,
                InfrastructureConnectionQuery::setAccessModes));
        dimensions.put("parseStatuses", new Dimension(
                InfrastructureConnectionQuery::getParseStatuses,
                InfrastructureConnectionQuery::setParseStatuses));
        dimensions.put("connectivityStatuses", new Dimension(
                InfrastructureConnectionQuery::getConnectivityStatuses,
                InfrastructureConnectionQuery::setConnectivityStatuses));
        dimensions.put("credentialStatuses", new Dimension(
                InfrastructureConnectionQuery::getCredentialStatuses,
                InfrastructureConnectionQuery::setCredentialStatuses));
        dimensions.put("healthStates", new Dimension(
                InfrastructureConnectionQuery::getHealthStates,
                InfrastructureConnectionQuery::setHealthStates));
        // exportFormats 是真筛选（ServiceImpl:1209 的 matchesAny 拿它收窄结果集），
        // 与 facet 物化把它排除在外的理由无关——那说的是「要不要当搜索候选」。
        dimensions.put("exportFormats", new Dimension(
                InfrastructureConnectionQuery::getExportFormats,
                InfrastructureConnectionQuery::setExportFormats));
        DIMENSIONS = Collections.unmodifiableMap(dimensions);
    }

    private InfrastructureSavedViewCodec() {
    }

    /** 编解码器覆盖的可筛维度名（只读视图，供机械守卫遍历）。 */
    public static Set<String> dimensionNames() {
        return Collections.unmodifiableSet(DIMENSIONS.keySet());
    }

    /** 有编解码器的页面域（只读视图；V13 的 CHECK 取值域必须与此逐字一致）。 */
    public static Set<String> supportedScopes() {
        return SUPPORTED_SCOPES;
    }

    /**
     * 把筛选条件编成稳定 JSON。键升序、值升序去重、空维度省略、分页与排序不编。
     *
     * @param query 筛选条件；{@code null} 视同「无条件」，编出 {@code {}}
     */
    public static String encode(InfrastructureConnectionQuery query) {
        TreeMap<String, Object> stable = new TreeMap<String, Object>(canonicalDimensions(query));
        String keyword = canonicalKeyword(query);
        if (keyword != null) {
            stable.put(KEYWORD, keyword);
        }
        try {
            return MAPPER.writeValueAsString(stable);
        } catch (Exception e) {
            throw new IllegalStateException("筛选条件序列化失败", e);
        }
    }

    /**
     * 把稳定 JSON 解回筛选条件。
     *
     * <p>空 / 空白输入降级成「无条件」；<b>结构损坏则抛错而不是静默返回无条件</b>——
     * 静默降级会让用户打开一个坏掉的视图却看到全量列表，误以为筛选已生效
     * （口径同 {@code InfrastructureConnectionQueryNormalizer} 对未知维度值抛错的理由）。</p>
     */
    public static InfrastructureConnectionQuery decode(String filterJson) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        if (filterJson == null || filterJson.trim().isEmpty()) {
            return query;
        }
        Map<?, ?> raw;
        try {
            raw = MAPPER.readValue(filterJson, Map.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("筛选条件反序列化失败", e);
        }
        Object keyword = raw.get(KEYWORD);
        if (keyword instanceof String) {
            query.setKeyword((String) keyword);
        }
        for (Map.Entry<String, Dimension> entry : DIMENSIONS.entrySet()) {
            Object value = raw.get(entry.getKey());
            if (value instanceof List) {
                entry.getValue().setter.accept(query, asStrings((List<?>) value));
            }
        }
        return query;
    }

    /**
     * 可分享的 URL 片段。与 {@link #encode} 同源：同一份
     * {@link #canonicalDimensions} + 同一份 {@link #canonicalKeyword}，
     * 因此两者的维度集合、值序、省略规则完全一致，{@code keyword} 也落在同一个升序位置上。
     *
     * <p>多值维度重复键（{@code environments=prod&environments=uat}）。
     * 值一律百分号编码：裸中文在多数 IM 里会被截断在第一个非 ASCII 字符处。</p>
     */
    public static String toUrlFragment(InfrastructureConnectionQuery query) {
        TreeMap<String, List<String>> stable = new TreeMap<String, List<String>>(
                canonicalDimensions(query));
        String keyword = canonicalKeyword(query);
        if (keyword != null) {
            stable.put(KEYWORD, Collections.singletonList(keyword));
        }
        StringBuilder fragment = new StringBuilder("#/connections?");
        boolean first = true;
        for (Map.Entry<String, List<String>> entry : stable.entrySet()) {
            for (String value : entry.getValue()) {
                if (!first) {
                    fragment.append('&');
                }
                fragment.append(entry.getKey()).append('=').append(urlEncode(value));
                first = false;
            }
        }
        return fragment.toString();
    }

    // ------------------------------------------------------------------ 内部

    /** 维度名 → 排序去重后的非空值；空维度不入表。{@code null} query 视同无条件。 */
    private static Map<String, List<String>> canonicalDimensions(
            InfrastructureConnectionQuery query) {
        Map<String, List<String>> canonical = new TreeMap<String, List<String>>();
        if (query == null) {
            return canonical;
        }
        for (Map.Entry<String, Dimension> entry : DIMENSIONS.entrySet()) {
            // TreeSet 一次做完三件事：去空白项、去重、升序。
            // 去重是稳定性的一部分——["prod","prod"] 与 ["prod"] 筛出的结果集完全相同
            // （matches 是 anyMatch），它们必须编出同一份字节。
            TreeSet<String> values = new TreeSet<String>();
            List<String> raw = entry.getValue().getter.apply(query);
            if (raw != null) {
                for (String value : raw) {
                    if (value != null && !value.trim().isEmpty()) {
                        values.add(value.trim());
                    }
                }
            }
            if (!values.isEmpty()) {
                canonical.put(entry.getKey(), new ArrayList<String>(values));
            }
        }
        return canonical;
    }

    /** trim 后的关键词；无关键词返回 {@code null}（调用方据此省略该键）。 */
    private static String canonicalKeyword(InfrastructureConnectionQuery query) {
        if (query == null || query.getKeyword() == null) {
            return null;
        }
        String trimmed = query.getKeyword().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static List<String> asStrings(List<?> values) {
        List<String> typed = new ArrayList<String>();
        for (Object value : values) {
            if (value != null) {
                typed.add(String.valueOf(value));
            }
        }
        return typed;
    }

    /**
     * Java 8 没有 {@code URLEncoder.encode(String, Charset)}（Java 10 才有），
     * 只能用会抛受检异常的字符串重载。UTF-8 是 JVM 必须支持的字符集，
     * 这个分支实际不可达。
     */
    private static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 不可用", e);
        }
    }

    /** 一个可筛维度的读写访问器对。Java 8 无 record，用 final 字段的小类。 */
    private static final class Dimension {
        private final Function<InfrastructureConnectionQuery, List<String>> getter;
        private final BiConsumer<InfrastructureConnectionQuery, List<String>> setter;

        private Dimension(Function<InfrastructureConnectionQuery, List<String>> getter,
                          BiConsumer<InfrastructureConnectionQuery, List<String>> setter) {
            this.getter = getter;
            this.setter = setter;
        }
    }
}

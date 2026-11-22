package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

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

    /** 连接页的视图域。 */
    public static final String SCOPE_CONNECTIONS = "connections";

    /**
     * 资源定位页的视图域（资源页 SavedView 扩域）。域内的可筛面是
     * {@link InfrastructureResourceQuery} 的过滤字段——与本域的编解码器
     * {@link #encodeResource} / {@link #decodeResource} / {@link #resourceUrlFragment}
     * 在同一次变更里落地（「加编解码器与放宽 CHECK 应当在同一次变更里完成」——
     * V13 头部注释写下的前提，兑现处是 V20）。
     */
    public static final String SCOPE_RESOURCE_LOCATOR = "resource-locator";

    private static final String KEYWORD = "keyword";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 页面域白名单。V13 建 CHECK、V20 把它放宽成两值后，取值域必须与本集合
     * <b>逐字一致</b>（由 {@code SavedViewMigrationTest} 机械比对全部迁移的并集）。
     *
     * <p>白名单里的每个域都必须有编解码器：放宽 CHECK 却没有对应的编解码器，
     * 结果是能存进去、读不回来的行——用户存了个视图，打开时什么也没有。
     * 这正是「加编解码器与放宽 CHECK 在同一次变更里完成」的原因。</p>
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
        Set<String> scopes = new HashSet<String>(Arrays.asList(
                SCOPE_CONNECTIONS, SCOPE_RESOURCE_LOCATOR));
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

    // ------------------------------------------------------------------ 资源定位页域

    /**
     * 资源页域的<b>数组维度</b> → 读写访问器 + 上限 + 值域。声明序与
     * {@link InfrastructureResourceQuery} 的字段序一致（口径同 {@link #DIMENSIONS}）。
     *
     * <p>与连接域的 {@link Dimension} 不同，这里多出<b>上限与值域</b>两样：
     * 资源域是第一天就带严格校验的新域（decode 未知键拒/超限拒/非法值拒），
     * 而不是像连接域那样只做规范化、信任调用方。上限逐字取自
     * {@code InfrastructureResourceQuery} 上的 {@code @Size}——手工同步的漂移由
     * {@code InfrastructureSavedViewCodecTest#everyResourceDimensionRespectsTheDtoSizeContract}
     * 反射比对兜住。</p>
     */
    private static final Map<String, ResourceDimension> RESOURCE_DIMENSIONS;

    /** 资源页域全部合法键（数组维度 + 标量），decode 未知键拒的依据。 */
    private static final Set<String> RESOURCE_KNOWN_KEYS;

    /** 匹配模式值域 = {@link InfrastructureMatchMode} 枚举名。 */
    private static final Set<String> RESOURCE_MATCH_MODES;

    /**
     * 排序键值域 = 服务端 {@code resourceOrderByOf} 的白名单（instanceCount /
     * lastSeenAt / memberCount / displayName）。前端 URL 往返目前只认前两个
     * （RL_SORT_KEYS），但保存面以服务端白名单为准——codec 存的是「用户排过序」
     * 这个事实，不是「URL 能不能表达」这个限制。
     */
    private static final Set<String> RESOURCE_SORT_KEYS;

    /** 排序方向值域（canonical 小写；服务端 equalsIgnoreCase，编码归一到小写）。 */
    private static final Set<String> RESOURCE_SORT_ORDERS;

    /** sourceIds 的形状约束：与前端 parseLocatorQuery 的白名单同款（防注入面收窄）。 */
    private static final Predicate<String> RESOURCE_SOURCE_ID_SHAPE =
            value -> value.matches("[A-Za-z0-9._-]{1,64}");

    /**
     * 资源页 URL 参数名映射（fragment 侧）。与前端 {@code resourceLocatorView.ts}
     * 的 {@code parseLocatorQuery} / {@code serializeLocatorQuery} 键约定<b>逐字一致</b>：
     * 前端反解视图靠的就是这套既有解析器，后端另发明一套键名等于让两台解析器漂移。
     * 数组值<b>逗号连接</b>（不是连接域的重复键）——前端 {@code parseListParam}
     * 只做 {@code params.get(...).split(',')}，重复键会被 {@code get} 静默丢到只剩第一个。
     */
    private static final Map<String, String> RESOURCE_FRAGMENT_PARAM_NAMES;

    static {
        Map<String, ResourceDimension> dimensions = new LinkedHashMap<String, ResourceDimension>();
        dimensions.put("environments", new ResourceDimension(
                InfrastructureResourceQuery::getEnvironments,
                InfrastructureResourceQuery::setEnvironments,
                25, null));
        dimensions.put("productTypes", enumDimension(
                InfrastructureResourceQuery::getProductTypes,
                InfrastructureResourceQuery::setProductTypes,
                25, InfrastructureProductType.class));
        dimensions.put("resourceTypes", enumDimension(
                InfrastructureResourceQuery::getResourceTypes,
                InfrastructureResourceQuery::setResourceTypes,
                25, InfrastructureResourceType.class));
        dimensions.put("structureStatuses", enumDimension(
                InfrastructureResourceQuery::getStructureStatuses,
                InfrastructureResourceQuery::setStructureStatuses,
                4, InfrastructureStructureStatus.class));
        // locationHealth 落库/出参都是大写四态（health_state CHECK 同源），
        // 这里只认大写 canonical、不做大小写归一——口径与连接域 healthStates 相同：
        // 归一是 normalizer 的职责，codec 再插一手小写化会让「只看异常」的视图静默变空。
        dimensions.put("locationHealth", new ResourceDimension(
                InfrastructureResourceQuery::getLocationHealth,
                InfrastructureResourceQuery::setLocationHealth,
                4, nameValidatorOf(InfrastructureConnectionHealthState.class)));
        dimensions.put("sourceIds", new ResourceDimension(
                InfrastructureResourceQuery::getSourceIds,
                InfrastructureResourceQuery::setSourceIds,
                25, RESOURCE_SOURCE_ID_SHAPE));
        RESOURCE_DIMENSIONS = Collections.unmodifiableMap(dimensions);

        Set<String> known = new LinkedHashSet<String>(dimensions.keySet());
        known.add(KEYWORD);
        known.add("matchMode");
        known.add("parentPath");
        known.add("sortBy");
        known.add("sortOrder");
        RESOURCE_KNOWN_KEYS = Collections.unmodifiableSet(known);

        RESOURCE_MATCH_MODES = namesOf(InfrastructureMatchMode.class);

        Set<String> sortKeys = new LinkedHashSet<String>(Arrays.asList(
                "instanceCount", "lastSeenAt", "memberCount", "displayName"));
        RESOURCE_SORT_KEYS = Collections.unmodifiableSet(sortKeys);

        Set<String> sortOrders = new LinkedHashSet<String>(Arrays.asList("asc", "desc"));
        RESOURCE_SORT_ORDERS = Collections.unmodifiableSet(sortOrders);

        Map<String, String> fragmentParams = new LinkedHashMap<String, String>();
        fragmentParams.put("environments", "env");
        fragmentParams.put("productTypes", "product");
        fragmentParams.put("resourceTypes", "type");
        fragmentParams.put("structureStatuses", "structure");
        fragmentParams.put("locationHealth", "health");
        fragmentParams.put("sourceIds", "source");
        fragmentParams.put(KEYWORD, "q");
        fragmentParams.put("matchMode", "mode");
        fragmentParams.put("parentPath", "parent");
        fragmentParams.put("sortBy", "sort");
        fragmentParams.put("sortOrder", "dir");
        RESOURCE_FRAGMENT_PARAM_NAMES = Collections.unmodifiableMap(fragmentParams);
    }

    private InfrastructureSavedViewCodec() {
    }

    /** 编解码器覆盖的可筛维度名（只读视图，供机械守卫遍历）。 */
    public static Set<String> dimensionNames() {
        return Collections.unmodifiableSet(DIMENSIONS.keySet());
    }

    /** 资源页域编解码器覆盖的<b>数组</b>维度名（只读视图，供机械守卫遍历）。 */
    public static Set<String> resourceDimensionNames() {
        return Collections.unmodifiableSet(RESOURCE_DIMENSIONS.keySet());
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

    // ------------------------------------------------------------------ 资源定位页域

    /**
     * 资源页筛选条件 → 稳定 JSON。纪律与连接域同源：键升序、数组值升序去重、
     * 空维度省略、<b>分页与游标不编</b>（{@code pageNum} / {@code pageSize} /
     * {@code cursor} 都不是筛选条件）。
     *
     * <p><b>与连接域的一处刻意差异：排序要编。</b>连接域的 filter_json 是既有资产，
     * 把排序编进去会让所有存量行的字节变掉（「同一视图两条记录」当场复现），
     * 所以那里排序不编；资源域从零开始、没有存量行，且资源页的排序是<b>跨页服务端
     * 排序</b>（列头点一下整表换序，不收窄结果集但改变「这一屏是什么」）——
     * 排障组合（如「结构漂移 × 按最后活跃倒序」）离开排序就少一半信息。
     * 两个域的取舍差异，两边类注释各自有交代，不是疏忽。</p>
     *
     * <p>归一规则（都为了稳定性——同义输入必须编出逐字节相同）：
     * {@code matchMode=CONTAINS} 是 canonical 默认，省略；{@code sortBy}
     * 缺省时 {@code sortOrder} 一并省略（方向离开键无意义）；存在时
     * {@code sortOrder} 归一为小写 {@code asc}/{@code desc}。</p>
     *
     * @param query 筛选条件；{@code null} 视同「无条件」，编出 {@code {}}
     * @throws IllegalArgumentException 维度条数超上限（防绕过 {@code @Valid} 的
     *         服务层直调把脏数据写进库，读回时再拒就是死行）
     */
    public static String encodeResource(InfrastructureResourceQuery query) {
        TreeMap<String, Object> stable = new TreeMap<String, Object>(
                canonicalResourceDimensions(query));
        if (query != null) {
            String keyword = canonicalResourceScalar(query.getKeyword());
            if (keyword != null) {
                stable.put(KEYWORD, keyword);
            }
            String matchMode = canonicalMatchMode(query.getMatchMode());
            if (matchMode != null) {
                stable.put("matchMode", matchMode);
            }
            String parentPath = canonicalResourceScalar(query.getParentPath());
            if (parentPath != null) {
                stable.put("parentPath", parentPath);
            }
            String sortBy = canonicalResourceScalar(query.getSortBy());
            if (sortBy != null) {
                stable.put("sortBy", sortBy);
                stable.put("sortOrder",
                        "desc".equalsIgnoreCase(query.getSortOrder()) ? "desc" : "asc");
            }
        }
        try {
            return MAPPER.writeValueAsString(stable);
        } catch (Exception e) {
            throw new IllegalStateException("资源页筛选条件序列化失败", e);
        }
    }

    /**
     * 资源页稳定 JSON → 筛选条件。<b>第一天就是严格校验</b>（与连接域的
     * 「只做规范化、信任 encode 产物」不同）：未知键拒、数组超上限拒、
     * 枚举/白名单外的值拒、标量超长拒、孤儿 {@code sortOrder}（没有
     * {@code sortBy} 却有方向）拒。结构损坏抛 {@link IllegalArgumentException}
     * 而不是静默返回无条件——口径同 {@link #decode} 的理由。
     *
     * <p>为什么资源域敢比连接域严：它没有存量行，第一天落库的字节全部出自
     * {@link #encodeResource}，严格校验不会误伤任何历史数据；而任何通不过校验的
     * 行都只能是手改库的产物，让它在单行 urlFragment 上显式变 null（服务层收敛）
     * 比让它带着脏值回到列表端点好。</p>
     */
    public static InfrastructureResourceQuery decodeResource(String filterJson) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        if (filterJson == null || filterJson.trim().isEmpty()) {
            return query;
        }
        Map<?, ?> raw;
        try {
            raw = MAPPER.readValue(filterJson, Map.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("资源页筛选条件反序列化失败", e);
        }
        for (Object keyObject : raw.keySet()) {
            String key = String.valueOf(keyObject);
            if (!RESOURCE_KNOWN_KEYS.contains(key)) {
                throw new IllegalArgumentException("资源页筛选条件含未知键：" + key);
            }
        }
        for (Map.Entry<String, ResourceDimension> entry : RESOURCE_DIMENSIONS.entrySet()) {
            Object value = raw.get(entry.getKey());
            if (value == null) {
                continue;
            }
            if (!(value instanceof List)) {
                throw new IllegalArgumentException(
                        "资源页筛选维度不是数组：" + entry.getKey());
            }
            List<String> values = asStrings((List<?>) value);
            ResourceDimension dimension = entry.getValue();
            if (values.size() > dimension.maxSize) {
                throw new IllegalArgumentException("资源页筛选维度超上限："
                        + entry.getKey() + " > " + dimension.maxSize);
            }
            for (String item : values) {
                String trimmed = item == null ? "" : item.trim();
                if (!trimmed.isEmpty() && !dimension.isValidValue(trimmed)) {
                    throw new IllegalArgumentException("资源页筛选维度含非法值："
                            + entry.getKey() + "=" + trimmed);
                }
            }
            dimension.setter.accept(query, trimmedNonEmpty(values));
        }
        // 自由文本标量：长度上限逐字取自 DTO 的 @Size（keyword 128 / parentPath 256）；
        // matchMode/sortBy/sortOrder 是白名单标量，白名单本身已含长度约束，走枚举分支
        decodeResourceScalar(query, raw, KEYWORD, 128);
        decodeResourceEnumScalar(query, raw, "matchMode", RESOURCE_MATCH_MODES);
        decodeResourceScalar(query, raw, "parentPath", 256);
        decodeResourceEnumScalar(query, raw, "sortBy", RESOURCE_SORT_KEYS);
        decodeResourceEnumScalar(query, raw, "sortOrder", RESOURCE_SORT_ORDERS);
        if (raw.containsKey("sortOrder") && !raw.containsKey("sortBy")) {
            throw new IllegalArgumentException(
                    "资源页筛选条件含孤儿 sortOrder：方向离开排序键无意义");
        }
        return query;
    }

    /**
     * 资源页视图的可分享 URL 片段：{@code #/resource-locator?...}。
     * 与 {@link #encodeResource} 同源（同一份 canonical 中间产物），
     * 参数名与前端 {@code parseLocatorQuery} 的键约定逐字一致（见
     * {@link #RESOURCE_FRAGMENT_PARAM_NAMES} 的注释），前端应用视图就是
     * 把片段 {@code ?} 后面交给既有解析器——不需要第二台反解器。
     */
    public static String resourceUrlFragment(InfrastructureResourceQuery query) {
        // TreeMap 保键序稳定：同一组条件永远生成逐字节相同的可分享链接。
        TreeMap<String, String> params = new TreeMap<String, String>();
        for (Map.Entry<String, List<String>> entry
                : canonicalResourceDimensions(query).entrySet()) {
            params.put(RESOURCE_FRAGMENT_PARAM_NAMES.get(entry.getKey()),
                    joinComma(entry.getValue()));
        }
        if (query != null) {
            String keyword = canonicalResourceScalar(query.getKeyword());
            if (keyword != null) {
                params.put("q", keyword);
            }
            String matchMode = canonicalMatchMode(query.getMatchMode());
            if (matchMode != null) {
                params.put("mode", matchMode);
            }
            String parentPath = canonicalResourceScalar(query.getParentPath());
            if (parentPath != null) {
                params.put("parent", parentPath);
            }
            String sortBy = canonicalResourceScalar(query.getSortBy());
            if (sortBy != null) {
                // 有 sort 才有 dir，与前端 serializeLocatorQuery 的省略规则一致
                params.put("sort", sortBy);
                params.put("dir",
                        "desc".equalsIgnoreCase(query.getSortOrder()) ? "desc" : "asc");
            }
        }
        StringBuilder fragment = new StringBuilder("#/resource-locator?");
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) {
                fragment.append('&');
            }
            fragment.append(entry.getKey()).append('=').append(urlEncode(entry.getValue()));
            first = false;
        }
        return fragment.toString();
    }

    private static void decodeResourceScalar(InfrastructureResourceQuery query,
                                             Map<?, ?> raw, String key,
                                             int maxLength) {
        Object value = raw.get(key);
        if (value == null) {
            return;
        }
        if (!(value instanceof String)) {
            throw new IllegalArgumentException("资源页筛选标量不是字符串：" + key);
        }
        String trimmed = ((String) value).trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(
                    "资源页筛选标量超长：" + key + " > " + maxLength);
        }
        if (KEYWORD.equals(key)) {
            query.setKeyword(trimmed);
        } else if ("parentPath".equals(key)) {
            query.setParentPath(trimmed);
        }
    }

    private static void decodeResourceEnumScalar(InfrastructureResourceQuery query,
                                                 Map<?, ?> raw, String key,
                                                 Set<String> allowedValues) {
        Object value = raw.get(key);
        if (value == null) {
            return;
        }
        if (!(value instanceof String)) {
            throw new IllegalArgumentException("资源页筛选标量不是字符串：" + key);
        }
        String trimmed = ((String) value).trim();
        if (trimmed.isEmpty() || !allowedValues.contains(trimmed)) {
            throw new IllegalArgumentException("资源页筛选标量不在值域内：" + key + "=" + trimmed);
        }
        if ("matchMode".equals(key)) {
            query.setMatchMode(InfrastructureMatchMode.valueOf(trimmed));
        } else if ("sortBy".equals(key)) {
            query.setSortBy(trimmed);
        } else if ("sortOrder".equals(key)) {
            query.setSortOrder(trimmed);
        }
    }

    /** 维度名 → 排序去重后的非空值 + 上限校验；空维度不入表。{@code null} 视同无条件。 */
    private static Map<String, List<String>> canonicalResourceDimensions(
            InfrastructureResourceQuery query) {
        Map<String, List<String>> canonical = new TreeMap<String, List<String>>();
        if (query == null) {
            return canonical;
        }
        for (Map.Entry<String, ResourceDimension> entry : RESOURCE_DIMENSIONS.entrySet()) {
            TreeSet<String> values = new TreeSet<String>();
            List<String> raw = entry.getValue().getter.apply(query);
            if (raw != null) {
                for (String value : raw) {
                    if (value != null && !value.trim().isEmpty()) {
                        values.add(value.trim());
                    }
                }
            }
            if (values.size() > entry.getValue().maxSize) {
                throw new IllegalArgumentException("资源页筛选维度超上限："
                        + entry.getKey() + " > " + entry.getValue().maxSize);
            }
            if (!values.isEmpty()) {
                canonical.put(entry.getKey(), new ArrayList<String>(values));
            }
        }
        return canonical;
    }

    /** 标量 trim；空白返回 {@code null}（调用方据此省略该键）。 */
    private static String canonicalResourceScalar(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** CONTAINS 是 canonical 默认，编码时省略；null 同样省略。 */
    private static String canonicalMatchMode(InfrastructureMatchMode matchMode) {
        if (matchMode == null || matchMode == InfrastructureMatchMode.CONTAINS) {
            return null;
        }
        return matchMode.name();
    }

    private static List<String> trimmedNonEmpty(List<String> values) {
        TreeSet<String> trimmed = new TreeSet<String>();
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                trimmed.add(value.trim());
            }
        }
        return new ArrayList<String>(trimmed);
    }

    /** 前端 parseListParam 的对偶：逗号连接。值域（枚举名/环境名/来源 id）不含逗号。 */
    private static String joinComma(List<String> values) {
        StringBuilder joined = new StringBuilder();
        for (String value : values) {
            if (joined.length() > 0) {
                joined.append(',');
            }
            joined.append(value);
        }
        return joined.toString();
    }

    /** 枚举维度工厂：读侧 name() 化、写侧 valueOf、值域=枚举常量名。 */
    private static <T extends Enum<T>> ResourceDimension enumDimension(
            Function<InfrastructureResourceQuery, List<T>> getter,
            BiConsumer<InfrastructureResourceQuery, List<T>> setter,
            int maxSize, Class<T> type) {
        return new ResourceDimension(
                query -> namesOf(getter.apply(query)),
                (query, values) -> setter.accept(query, enumsOf(type, values)),
                maxSize, nameValidatorOf(type));
    }

    /** 枚举常量名集合 → 值域校验器。 */
    private static <T extends Enum<T>> Predicate<String> nameValidatorOf(Class<T> type) {
        final Set<String> names = namesOf(type);
        return value -> names.contains(value);
    }

    private static <T extends Enum<T>> List<String> namesOf(List<T> values) {
        List<String> names = new ArrayList<String>();
        if (values != null) {
            for (T value : values) {
                if (value != null) {
                    names.add(value.name());
                }
            }
        }
        return names;
    }

    private static <T extends Enum<T>> Set<String> namesOf(Class<T> type) {
        Set<String> names = new LinkedHashSet<String>();
        for (T constant : type.getEnumConstants()) {
            names.add(constant.name());
        }
        return names;
    }

    private static <T extends Enum<T>> List<T> enumsOf(Class<T> type, List<String> values) {
        List<T> enums = new ArrayList<T>();
        for (String value : values) {
            enums.add(T.valueOf(type, value));
        }
        return enums;
    }

    /** 资源页域一个可筛维度的读写访问器对 + 上限 + 值域（null=自由值域）。 */
    private static final class ResourceDimension {
        private final Function<InfrastructureResourceQuery, List<String>> getter;
        private final BiConsumer<InfrastructureResourceQuery, List<String>> setter;
        private final int maxSize;
        private final Predicate<String> valueValidator;

        private ResourceDimension(Function<InfrastructureResourceQuery, List<String>> getter,
                                  BiConsumer<InfrastructureResourceQuery, List<String>> setter,
                                  int maxSize, Predicate<String> valueValidator) {
            this.getter = getter;
            this.setter = setter;
            this.maxSize = maxSize;
            this.valueValidator = valueValidator;
        }

        private boolean isValidValue(String value) {
            return valueValidator == null || valueValidator.test(value);
        }
    }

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

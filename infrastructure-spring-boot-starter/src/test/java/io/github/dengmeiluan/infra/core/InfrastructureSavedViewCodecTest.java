package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 常用视图的筛选条件编解码契约（Task 10）。
 *
 * <p><b>稳定序列化是这里的全部理由</b>：同一组筛选条件必须编码出<b>逐字节相同</b>的
 * JSON，否则「存为常用视图」两次会得到两条记录，分享出去的 URL 每次也不一样。
 * 稳定性靠三件事：维度按名排序、维度内的值排序去重、空维度整个省略。</p>
 *
 * <p><b>Java 8</b>：本模块 {@code <java.version>1.8</java.version>}，简报参考实现里的
 * {@code List.of} / {@code instanceof} 模式匹配 / {@code URLEncoder.encode(s, Charset)}
 * 均为 Java 9+ 语法，已按全局约束改写。</p>
 */
class InfrastructureSavedViewCodecTest {

    private InfrastructureConnectionQuery query() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setEnvironments(Arrays.asList("prod"));
        query.setProductTypes(Arrays.asList("MYSQL"));
        query.setKeyword("行情");
        return query;
    }

    // ------------------------------------------------------------ 简报锁定的契约

    @Test
    void encodingIsStableAcrossCallsSoTheSameViewIsNeverStoredTwice() {
        assertEquals(
                InfrastructureSavedViewCodec.encode(query()),
                InfrastructureSavedViewCodec.encode(query()));
    }

    @Test
    void encodingIsInsensitiveToFilterInsertionOrder() {
        InfrastructureConnectionQuery a = new InfrastructureConnectionQuery();
        a.setEnvironments(Arrays.asList("prod", "uat"));
        InfrastructureConnectionQuery b = new InfrastructureConnectionQuery();
        b.setEnvironments(Arrays.asList("uat", "prod"));

        assertEquals(InfrastructureSavedViewCodec.encode(a), InfrastructureSavedViewCodec.encode(b));
    }

    @Test
    void emptyFiltersAreOmittedRatherThanEncodedAsEmptyArrays() {
        String encoded = InfrastructureSavedViewCodec.encode(query());

        assertTrue(encoded.contains("environments"));
        assertTrue(!encoded.contains("accessModes"), "空维度不应出现在编码里：" + encoded);
    }

    @Test
    void roundTripPreservesEveryFilter() {
        InfrastructureConnectionQuery decoded =
                InfrastructureSavedViewCodec.decode(InfrastructureSavedViewCodec.encode(query()));

        assertEquals(Arrays.asList("prod"), decoded.getEnvironments());
        assertEquals(Arrays.asList("MYSQL"), decoded.getProductTypes());
        assertEquals("行情", decoded.getKeyword());
    }

    @Test
    void urlFragmentIsShareableAndDecodesBack() {
        String fragment = InfrastructureSavedViewCodec.toUrlFragment(query());

        assertTrue(fragment.startsWith("#/connections?"), fragment);
        assertTrue(fragment.contains("environments=prod"), fragment);
        assertTrue(fragment.contains("keyword="), fragment);
    }

    @Test
    void paginationIsNotPartOfASavedViewBecauseItIsNotAFilter() {
        InfrastructureConnectionQuery query = query();
        query.setPageNum(7);
        query.setPageSize(100);

        assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageNum"));
        assertTrue(!InfrastructureSavedViewCodec.encode(query).contains("pageSize"));
    }

    // ------------------------------------------------- 简报断言够不着的地方（补齐）

    /**
     * <b>键序断言必须显式，不能靠「调两次 encode 相等」推出来。</b>
     *
     * <p>{@code encodingIsStableAcrossCallsSoTheSameViewIsNeverStoredTwice} 在同一个
     * JVM 里连调两次 {@code encode}：即使把 {@code TreeMap} 换成 {@code HashMap}，
     * 同一组键的哈希顺序在一次运行内也是固定的，那条断言<b>照样绿</b>——它抓不到键序回归。
     * 真正有牙的是这一条：把编码出的键序列与它自己的升序副本比对。</p>
     *
     * <p>维度的<b>声明序</b>（regions, instances, namespaces...）刻意不是字典序，
     * 所以「按声明序输出」与「按字典序输出」是两个可区分的结果。</p>
     */
    @Test
    void encodedKeysAreInAscendingOrderNotDeclarationOrder() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setRegions(Arrays.asList("cn-shanghai"));
        query.setInstances(Arrays.asList("mysql-node-3"));
        query.setNamespaces(Arrays.asList("public"));
        query.setEnvironments(Arrays.asList("prod"));
        query.setKeyword("行情");

        List<String> keys = keysInOrder(InfrastructureSavedViewCodec.encode(query));
        List<String> ascending = new ArrayList<String>(new TreeSet<String>(keys));

        assertEquals(5, keys.size(), "应编出 4 个维度 + keyword");
        assertEquals(ascending, keys,
                "编码的键序不是升序——同一组条件在不同 JVM/不同 Map 实现下会编出不同字节，"
                        + "「同一个视图存两次得到两条记录」的失效模式回来了：" + keys);
    }

    /**
     * <b>漏一个维度 = 存下来的视图与用户看到的列表不是同一个东西。</b>
     *
     * <p>这条守卫反射遍历 {@link InfrastructureConnectionQuery} 上所有 {@code List} 字段
     * （它们全部是可筛维度），要求编解码器逐个覆盖。硬编码一份清单的话，
     * 将来往 DTO 加一个筛选维度、忘了同步编解码器，这里照样绿，
     * 而用户会拿到一个「少筛一刀」的视图——静默且极难归因。</p>
     *
     * <p>简报的参考实现漏掉了 {@code exportFormats}，正是被这条抓出来的。</p>
     */
    @Test
    void everyFilterableDimensionOnTheQueryIsCoveredByTheCodec() {
        List<String> onQuery = new ArrayList<String>();
        for (Field field : InfrastructureConnectionQuery.class.getDeclaredFields()) {
            // 跳过覆盖率工具注入的合成静态字段（如 $jacocoData）
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (List.class.isAssignableFrom(field.getType())) {
                onQuery.add(field.getName());
            }
        }

        assertEquals(new TreeSet<String>(onQuery),
                new TreeSet<String>(InfrastructureSavedViewCodec.dimensionNames()),
                "可筛维度与编解码器覆盖的维度不一致——差集里的维度存不进视图也读不回来");
    }

    /**
     * {@code exportFormats} 是<b>真筛选</b>：{@code InfrastructureConnectionServiceImpl:1209}
     * 用 {@code matchesAny(query.getExportFormats(), record.getAllowedExportFormats())} 收窄结果集。
     *
     * <p>它被排除在 facet 物化之外（{@code InfrastructureFacetValueRebuilder} 类注释：
     * 「把 ZIP 放进 suggest 候选是噪音」），但那条理由<b>不能搬到这里</b>——
     * 那说的是「要不要拿它当搜索候选」，这里说的是「用户已经筛了，要不要把它存下来」。
     * 漏了它，用户存下「只看能导出 ZIP 的连接」，再打开时看到的是全量。</p>
     */
    @Test
    void exportFormatsSurvivesTheRoundTripBecauseItNarrowsResultsToo() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setExportFormats(Arrays.asList("ZIP"));

        String encoded = InfrastructureSavedViewCodec.encode(query);
        assertTrue(encoded.contains("exportFormats"), "exportFormats 未被编码：" + encoded);
        assertEquals(Arrays.asList("ZIP"),
                InfrastructureSavedViewCodec.decode(encoded).getExportFormats());
    }

    /**
     * 重复值与去重后的值筛出来的结果集完全相同（{@code matches} 是 {@code anyMatch}），
     * 因此它们必须编出同一份字节，否则同一个视图仍会被存成两条。
     */
    @Test
    void duplicateValuesEncodeIdenticallyToTheDeduplicatedFilter() {
        InfrastructureConnectionQuery duplicated = new InfrastructureConnectionQuery();
        duplicated.setEnvironments(Arrays.asList("prod", "prod", " prod "));
        InfrastructureConnectionQuery once = new InfrastructureConnectionQuery();
        once.setEnvironments(Arrays.asList("prod"));

        assertEquals(InfrastructureSavedViewCodec.encode(once),
                InfrastructureSavedViewCodec.encode(duplicated));
    }

    /** null / 空白值不是筛选条件，编码里不该留下它们的位置。 */
    @Test
    void blankAndNullValuesAreDroppedRatherThanEncoded() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setEnvironments(Arrays.asList("prod", null, "   "));
        query.setKeyword("   ");

        String encoded = InfrastructureSavedViewCodec.encode(query);
        assertEquals("{\"environments\":[\"prod\"]}", encoded);
    }

    /**
     * <b>编解码器不做大小写归一，这是刻意的。</b>
     *
     * <p>{@code InfrastructureConnectionQueryNormalizer:124} 把 {@code healthStates} 归一到
     * <b>大写</b>（落库列 {@code health_state} 存的是大写四态，见 V8 的 CHECK），
     * 其余维度归一到小写。归一是 Normalizer 的职责，编解码器再插一手小写化，
     * 会把 {@code BLOCKED} 存成 {@code blocked}，下推时一条都匹配不上——
     * 「只看异常」的视图打开就是空的。</p>
     */
    @Test
    void healthStateCaseIsPreservedBecauseTheColumnStoresUppercase() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setHealthStates(Arrays.asList("BLOCKED", "DEGRADED"));

        InfrastructureConnectionQuery decoded =
                InfrastructureSavedViewCodec.decode(InfrastructureSavedViewCodec.encode(query));

        assertEquals(Arrays.asList("BLOCKED", "DEGRADED"), decoded.getHealthStates(),
                "健康状态被改了大小写——下推 health_state 会一条都匹配不上");
    }

    /**
     * 分享链接要能贴进 IM 与浏览器地址栏，中文关键词必须百分号编码。
     * 裸中文在多数 IM 里会被截断在第一个非 ASCII 字符处。
     */
    @Test
    void chineseKeywordIsPercentEncodedInTheFragment() {
        String fragment = InfrastructureSavedViewCodec.toUrlFragment(query());

        assertTrue(fragment.contains("keyword=%E8%A1%8C%E6%83%85"),
                "中文关键词未做百分号编码：" + fragment);
        assertTrue(!fragment.contains("行情"), "分享片段里残留了未编码的中文：" + fragment);
    }

    /**
     * 排序<b>刻意</b>不进 filter_json，与分页同理：它不收窄结果集，只改变顺序。
     *
     * <p>这条断言真正守的是<b>向后兼容</b>：filter_json 一旦把排序也编进去，
     * 所有存量行的编码都会变——旧行解出来 sortBy 恒为默认值，重新编码却带上了排序键，
     * 「同一个视图两条记录」当场复现。将来若确实要记住排序，
     * 应该另加一列而不是动 filter_json 的字节。</p>
     */
    @Test
    void sortIsNotPartOfTheFilterJsonEitherSoStoredBytesStaySafeToCompare() {
        InfrastructureConnectionQuery query = query();
        query.setSortBy("verifiedAt");
        query.setSortOrder("desc");

        String encoded = InfrastructureSavedViewCodec.encode(query);
        assertTrue(!encoded.contains("sortBy"), encoded);
        assertTrue(!encoded.contains("sortOrder"), encoded);
        assertEquals(InfrastructureSavedViewCodec.encode(query()), encoded,
                "改排序不该改变 filter_json 的字节");
    }

    /** 坏数据不该把「打开常用视图」变成 500；空/空白直接给一个空条件。 */
    @Test
    void decodingEmptyOrBlankJsonYieldsAnUnfilteredQuery() {
        assertTrue(InfrastructureSavedViewCodec.decode(null).getEnvironments().isEmpty());
        assertTrue(InfrastructureSavedViewCodec.decode("   ").getEnvironments().isEmpty());
    }

    /**
     * <b>实体进 HTTP 响应体的序列化实测</b>（本模块有手写值对象用无 {@code get} 前缀访问器，
     * Jackson 会把它们静默序列化成 {@code {}}）。{@code InfrastructureSavedView} 用
     * Lombok {@code @Data} 的标准 getter，这条断言把它锁住。
     *
     * <p>刻意不设两个时间字段：裸 {@code ObjectMapper} 未注册 JSR-310 模块，
     * 断言时间字段的形状等于断言宿主的 Jackson 配置，与本条要守的东西无关。</p>
     */
    @Test
    void savedViewEntitySerializesWithStandardGettersInsteadOfAnEmptyObject() throws Exception {
        InfrastructureSavedView view = new InfrastructureSavedView();
        view.setId(1L);
        view.setUserId("77");
        view.setScope(InfrastructureSavedViewCodec.SCOPE_CONNECTIONS);
        view.setName("生产异常");
        view.setFilterJson(InfrastructureSavedViewCodec.encode(query()));

        String json = new ObjectMapper().writeValueAsString(view);

        assertTrue(!"{}".equals(json), "实体被序列化成空对象——访问器不是标准 getter");
        for (String key : new String[] {"\"id\"", "\"userId\"", "\"scope\"", "\"name\"",
                "\"filterJson\""}) {
            assertTrue(json.contains(key), "响应体缺字段 " + key + "：" + json);
        }
    }

    // ------------------------------------------------------------------ 工具

    /** 按出现顺序取出 JSON 顶层对象的键——只用于键序断言，输入是本类自己编出来的。 */
    private List<String> keysInOrder(String json) {
        List<String> keys = new ArrayList<String>();
        int depth = 0;
        boolean inString = false;
        StringBuilder current = new StringBuilder();
        boolean expectingKey = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '"') {
                    inString = false;
                    if (expectingKey && depth == 1) {
                        keys.add(current.toString());
                    }
                    current.setLength(0);
                } else {
                    current.append(c);
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                expectingKey = depth == 1 && isKeyPosition(json, i);
            } else if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
            }
        }
        return keys;
    }

    /** 顶层对象里，前一个非空白字符是 '{' 或 ',' 的字符串即键。 */
    private boolean isKeyPosition(String json, int quoteIndex) {
        for (int i = quoteIndex - 1; i >= 0; i--) {
            char c = json.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            return c == '{' || c == ',';
        }
        return false;
    }
}

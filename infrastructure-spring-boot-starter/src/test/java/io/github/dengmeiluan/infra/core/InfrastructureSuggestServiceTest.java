package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.entity.InfrastructureFacetValue;
import io.github.dengmeiluan.infra.vo.InfrastructureSuggestVO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureSuggestServiceTest {

    private InfrastructureFacetValue facet(String dimension, String value, String label, long count) {
        InfrastructureFacetValue row = new InfrastructureFacetValue();
        row.setDimension(dimension);
        row.setValue(value);
        row.setLabel(label);
        row.setCount(count);
        return row;
    }

    @Test
    void suggestionsCarryChineseDimensionLabels() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

        assertEquals("环境", suggestions.get(0).getDimensionLabel());
        assertEquals("生产", suggestions.get(0).getLabel());
        assertEquals(42L, suggestions.get(0).getCount());
    }

    @Test
    void shareIsComputedAgainstTotalForBarRendering() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

        assertTrue(suggestions.get(0).getShare() > 0.16 && suggestions.get(0).getShare() < 0.18);
    }

    @Test
    void zeroTotalDoesNotThrow() {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                Arrays.asList(facet("environment", "prod", "生产", 0L)), 0L);

        assertEquals(0.0, suggestions.get(0).getShare());
    }

    @Test
    void blankKeywordYieldsEmptyRatherThanFullScan() {
        // 空输入时命令面板走的是「最近使用 + 常用命令」空态，不该触发 suggest 全表返回。
        assertTrue(InfrastructureSuggestService.normalizeKeyword("   ").isEmpty());
        assertEquals("生产", InfrastructureSuggestService.normalizeKeyword("  生产 "));
    }

    @Test
    void limitIsClampedToProtectThe80msBudget() {
        assertEquals(8, InfrastructureSuggestService.clampLimit(0));
        assertEquals(8, InfrastructureSuggestService.clampLimit(-1));
        assertEquals(20, InfrastructureSuggestService.clampLimit(999));
        assertEquals(5, InfrastructureSuggestService.clampLimit(5));
    }

    /**
     * 机械守卫：物化表落的 14 个维度必须全部有中文名。
     * 漏一个维度，用户看到的候选项会是「instance = xxx」这种半英文——
     * 而「敲值不敲 key」的前提正是维度名对使用者不可见。
     */
    @Test
    void everyMaterializedDimensionHasAChineseLabel() {
        List<String> missing = new ArrayList<String>();
        for (String dimension : InfrastructureFacetValueRebuilder.DIMENSIONS) {
            String label = InfrastructureSuggestService.dimensionLabel(dimension);
            if (label == null || label.equals(dimension)) {
                missing.add(dimension);
            }
        }
        assertEquals("[]", missing.toString());
    }

    @Test
    void exactMatchOutranksAHigherCountPrefixMatch() {
        // 用户敲完整的「生产」，不该被计数更大的「生产灰度」压到后面——
        // 敲完了整个词还排第二，是最容易被感知为「搜索不准」的失效。
        List<InfrastructureFacetValue> pool = Arrays.asList(
                facet("environment", "prod-canary", "生产灰度", 900L),
                facet("environment", "prod", "生产", 12L));

        List<InfrastructureFacetValue> ranked =
                InfrastructureSuggestService.rankAndTrim(pool, "生产", 8);

        assertEquals("prod", ranked.get(0).getValue());
        assertEquals("prod-canary", ranked.get(1).getValue());
    }

    @Test
    void higherCountWinsAmongEquallyExactOrEquallyPrefixedCandidates() {
        List<InfrastructureFacetValue> pool = Arrays.asList(
                facet("environment", "prod-a", "生产A", 3L),
                facet("environment", "prod-b", "生产B", 77L));

        List<InfrastructureFacetValue> ranked =
                InfrastructureSuggestService.rankAndTrim(pool, "生产", 8);

        assertEquals("prod-b", ranked.get(0).getValue());
    }

    @Test
    void oneHighCardinalityDimensionCannotCrowdOutTheOthers() {
        // instance 维可能有几百个值。若不限流，敲一个常见前缀会得到 8 条实例名，
        // 用户永远看不到「这也是个环境值 / 产品值」——结构化候选的价值归零。
        List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
        for (int i = 0; i < 10; i++) {
            pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
        }
        pool.add(facet("productType", "MYSQL", "MySQL", 5L));
        pool.add(facet("category", "mysql-cluster", "MySQL 集群", 4L));
        pool.add(facet("namespace", "mysql-ns", "mysql-ns", 3L));
        pool.add(facet("group", "mysql-group", "mysql-group", 2L));
        pool.add(facet("region", "mysql-region", "mysql-region", 1L));

        List<InfrastructureFacetValue> ranked =
                InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

        int instanceCount = 0;
        for (InfrastructureFacetValue row : ranked) {
            if ("instance".equals(row.getDimension())) {
                instanceCount++;
            }
        }
        assertEquals(InfrastructureSuggestService.MAX_PER_DIMENSION, instanceCount,
                "instance 维应被限流在 MAX_PER_DIMENSION 条");
        assertTrue(containsDimension(ranked, "productType"), "productType 候选被挤掉了");
        assertTrue(containsDimension(ranked, "category"), "category 候选被挤掉了");
    }

    @Test
    void overflowOfACappedDimensionLandsAfterEveryOtherDimensionHasBeenSeen() {
        // 限流是「让别的维度先露出」，不是「丢弃候选」。位次填不满时溢出候选照样上，
        // 但必须排在所有其他维度之后——否则限流形同虚设。
        List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
        for (int i = 0; i < 10; i++) {
            pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
        }
        pool.add(facet("productType", "MYSQL", "MySQL", 5L));
        pool.add(facet("category", "mysql-cluster", "MySQL 集群", 4L));

        List<InfrastructureFacetValue> ranked =
                InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

        assertEquals(8, ranked.size());
        List<String> dimensions = new ArrayList<String>();
        for (InfrastructureFacetValue row : ranked) {
            dimensions.add(row.getDimension());
        }
        // productType 的 label「MySQL」与关键词全等 → 精确档，压过计数 1000 的实例；
        // 随后 instance 取满 3 条上限，category（前缀档、计数 4）接上，
        // 被限流挡下的实例最后补满位次。
        assertEquals(Arrays.asList(
                "productType", "instance", "instance", "instance", "category",
                "instance", "instance", "instance"), dimensions);
    }

    @Test
    void limitStillFillsUpWhenOnlyOneDimensionMatches() {
        // 限流不能变成「只返回 3 条」：单一维度命中时余下的位次要用同维度的剩余值填满，
        // 否则用户明明要 8 条却只拿到 3 条，看起来像结果丢了。
        List<InfrastructureFacetValue> pool = new ArrayList<InfrastructureFacetValue>();
        for (int i = 0; i < 10; i++) {
            pool.add(facet("instance", "mysql-node-" + i, "mysql-node-" + i, 1000L - i));
        }

        List<InfrastructureFacetValue> ranked =
                InfrastructureSuggestService.rankAndTrim(pool, "mysql", 8);

        assertEquals(8, ranked.size());
    }

    @Test
    void rankAndTrimTolerantOfNullInput() {
        assertTrue(InfrastructureSuggestService.rankAndTrim(null, "x", 8).isEmpty());
        assertTrue(InfrastructureSuggestService.rankAndTrim(
                Arrays.asList(facet("environment", "prod", "生产", 1L)), null, 8).size() == 1);
    }

    @Test
    void fetchSizeOverfetchesSoJavaSideRerankingHasSomethingToRerank() {
        // DB 侧只按 count 排序并 LIMIT，Java 侧才做精确优先与分维限流——
        // 因此必须多取一些候选，否则限流只能在已被截断的池子里做，等于没做。
        assertTrue(InfrastructureSuggestService.fetchSize(8) > 8);
        assertTrue(InfrastructureSuggestService.fetchSize(999)
                <= InfrastructureSuggestService.MAX_FETCH_SIZE);
    }

    /**
     * 序列化守卫：本 VO 直接进 HTTP 响应体。本模块此前为 Java 8 手写的值对象用的是
     * 无 get 前缀访问器，那种写法会被 Jackson 静默序列化成 {}——不报错，前端拿空壳。
     * 这里实际序列化一次并断言六个字段逐个在场。
     */
    @Test
    void suggestVoSerializesToRealFieldsRatherThanAnEmptyObject() throws Exception {
        List<InfrastructureSuggestVO> suggestions = InfrastructureSuggestService.toSuggestions(
                Arrays.asList(facet("environment", "prod", "生产", 42L)), 248L);

        String json = new ObjectMapper().writeValueAsString(suggestions.get(0));

        assertFalse("{}".equals(json), "VO 被序列化成空对象：" + json);
        assertTrue(json.contains("\"dimension\":\"environment\""), json);
        assertTrue(json.contains("\"dimensionLabel\":\"环境\""), json);
        assertTrue(json.contains("\"value\":\"prod\""), json);
        assertTrue(json.contains("\"label\":\"生产\""), json);
        assertTrue(json.contains("\"count\":42"), json);
        assertTrue(json.contains("\"share\":"), json);
    }

    /**
     * LIKE 通配符转义：不是 SQL 注入（参数绑定正常），是「敲个百分号出来一堆
     * 莫名其妙的东西」——% 与 _ 未转义时会被当通配符，把整个值域捞回来。
     */
    @Test
    void likeWildcardsInUserInputAreEscapedToLiterals() {
        assertEquals("100!%", InfrastructureSuggestService.escapeLikePattern("100%"));
        assertEquals("pro!_d", InfrastructureSuggestService.escapeLikePattern("pro_d"));
        // 转义符自身必须先被转义，否则用户敲 !% 会退化成「! + 通配符」。
        assertEquals("!!!%", InfrastructureSuggestService.escapeLikePattern("!%"));
        assertEquals("!!", InfrastructureSuggestService.escapeLikePattern("!"));
        // 普通词零改动：绝大多数输入不该被这层加工影响。
        assertEquals("prod", InfrastructureSuggestService.escapeLikePattern("prod"));
        assertEquals("生产", InfrastructureSuggestService.escapeLikePattern("生产"));
        // 与 normalizeKeyword 同源：首尾空白先去掉，null 退化成空串而不是 NPE。
        assertEquals("prod", InfrastructureSuggestService.escapeLikePattern("  prod  "));
        assertEquals("", InfrastructureSuggestService.escapeLikePattern(null));
    }

    /**
     * 喂给 mapper 的模式必须是「先小写、再转义」的产物。
     *
     * <p>为什么值得一个测试：SQL 比对的是 label_lower / value_lower 两个小写规范化列
     * （这样 LIKE 的大小写语义不再取决于宿主库 collation），若模式没小写化，
     * 所有含大写字母的关键词会<b>静默零命中</b>——不报错、不降级，就是空态。
     */
    @Test
    void likePatternIsLowercasedBeforeItReachesTheNormalizedColumns() {
        assertEquals("prod", InfrastructureSuggestService.likePattern("PROD"));
        assertEquals("mysql-node-3", InfrastructureSuggestService.likePattern("MySQL-Node-3"));
        // 与 normalizeKeyword 同源：首尾空白先去掉，null 退化成空串而不是 NPE。
        assertEquals("prod", InfrastructureSuggestService.likePattern("  PrOd  "));
        assertEquals("", InfrastructureSuggestService.likePattern(null));
        // 中文无大小写形态，不该被这层加工碰到。
        assertEquals("生产", InfrastructureSuggestService.likePattern("生产"));
        // 转义仍然生效（小写化不能把转义挤掉）。
        assertEquals("100!%", InfrastructureSuggestService.likePattern("100%"));
        assertEquals("!!", InfrastructureSuggestService.likePattern("!"));

        // 写入侧落库用的是同一个 toSearchForm——两侧共用一个函数，口径不可能分岔。
        assertEquals("mysql-node-3", InfrastructureSuggestService.toSearchForm("MySQL-Node-3"));
        assertEquals("", InfrastructureSuggestService.toSearchForm(null));
    }

    /**
     * 顺序不变量：今天「先小写再转义」与「先转义再小写」输出逐字相同——
     * 转义只插入 {@code !}，而 {@code !} / {@code %} / {@code _} 都无大小写形态，
     * 小写映射也绝不从别的字符产出它们。
     *
     * <p>这个测试锁的不是「两种写法都行」，而是<b>今天为什么可以不纠结</b>：
     * 一旦有人把转义符换成有大小写形态的字符（如 {@code 'E'}），本断言立刻红，
     * 提醒他此时顺序就有对错了（先转义再小写会把转义符自身小写掉，与 SQL 里的
     * {@code ESCAPE 'E'} 失配并静默漏命中），而生产代码选的是安全的那一序。
     */
    @Test
    void lowercaseAndEscapeCommuteToday() {
        for (String raw : new String[] {
                "PROD", "MySQL-Node-3", "100%", "PRO_D", "!%", "生产", "Prod%_!", ""}) {
            String lowerThenEscape = InfrastructureSuggestService.likePattern(raw);
            String escapeThenLower = InfrastructureSuggestService.toSearchForm(
                    InfrastructureSuggestService.escapeLikePattern(raw));
            assertEquals(escapeThenLower, lowerThenEscape,
                    "小写与转义不再可交换，顺序此时有了对错，请复核 likePattern 的顺序理由："
                            + raw);
        }
    }

    private boolean containsDimension(List<InfrastructureFacetValue> rows, String dimension) {
        for (InfrastructureFacetValue row : rows) {
            if (dimension.equals(row.getDimension())) {
                return true;
            }
        }
        return false;
    }
}

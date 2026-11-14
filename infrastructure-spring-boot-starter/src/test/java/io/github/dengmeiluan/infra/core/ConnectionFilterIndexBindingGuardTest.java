package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 🔴 <b>索引与谓词的机械绑定：每一个下推维度，要么有一个与它<b>逐字同形</b>的索引表达式，
 * 要么被显式声明为「今天没有可用索引」。没有第三种状态。</b>
 *
 * <p><b>它防的不是假想问题，而是仓库里现存的一处不对称</b>：
 * {@code V15__connection_search_doc_health.sql} 的文件头把规则写得很清楚——
 * 「{@code lower(health_state)} 是函数表达式，<b>用不上建在裸列 health_state 上的索引</b>，
 * 照抄 V8 的形状会得到一个永远不会被这条查询选中的索引」，因此它建了函数索引
 * {@code idx_conn_doc_health (catalog_origin, snapshot_version, lower(health_state))}。
 * 这条推理对<b>全部九个</b>下推维度成立，因为
 * {@link InfrastructureConnectionServiceImpl#connectionWhere} 对每一维产出的都是
 * {@code lower(col) in (...)}。但 V5 建的 {@code idx_conn_doc_filter} 是<b>裸列</b>索引
 * （{@code catalog_origin, environment, provider_type, product_type, parse_status,
 * connectivity_status, credential_status, display_name, id}），
 * 于是「有一个筛选索引」只是名字上的——它的列一个都对不上今天真正发出去的谓词。</p>
 *
 * <p><b>本类不主张立刻补八个函数索引</b>：V15 自己写着本表单 origin 数百行量级，
 * 那个体量下 PG 本来就不会选索引，而每次快照发布是整表 DELETE+INSERT，
 * 多八个索引是实打实的写入代价。本类要做的是把这个状态从「碰巧如此」变成
 * 「明确声明」：谁再加一维筛选、或谁哪天真的补了函数索引，都必须回到这张名单上做一次选择。</p>
 *
 * <p><b>为什么必须机械绑定而不是写进注释</b>：V5 的索引本来是对的——它建的时候
 * where 片段还不是 lower() 包裹的、排序键还是裸的 {@code display_name} 列。
 * 是后来两次改动（片段统一走 {@code lower(col)}、排序改走
 * {@code detail_json->>'displayName'}）让它整体失配，而<b>那两次改动没有任何测试会红</b>。
 * 注释不会跟着代码走，断言会。</p>
 *
 * <p><b>本类验不到什么，必须说清</b>：它验的是「索引表达式与谓词表达式逐字同形」这个
 * <b>必要条件</b>，不是「PG 真的会选这个索引」。后者取决于行数、统计信息与代价模型，
 * 只能靠真库 {@code EXPLAIN ANALYZE} 回答（见
 * {@code docs/superpowers/specs/2026-08-28-plan1-perf-verifiable-boundary.md} §3.5 的待冒烟清单，
 * 那里同时纠正了简报里「验 infra_connection_snapshot_record」这个验错表的判据）。
 * 表达式不同形是<b>确定</b>选不中；同形只是<b>可能</b>选中。</p>
 *
 * <p>Java 8：无 {@code var} / {@code List.of} / {@code Files.readString} / 文本块。</p>
 */
class ConnectionFilterIndexBindingGuardTest {

    /** 迁移目录（相对模块根，与 {@code V5MigrationSqlTest} 的读法一致）。 */
    private static final String MIGRATION_DIR = "src/main/resources/infra-schema-pg";

    /** 列表/计数读的投影表——{@code list}/{@code refresh} 的唯一读路径。 */
    private static final String PROJECTION_TABLE = "infra_connection_search_doc";

    /**
     * 🔴 <b>今天没有可用索引的下推维度。</b>
     *
     * <p>这九维里只有 {@code healthStates} 有 V15 建的函数索引；其余八维的谓词是
     * {@code lower(col) in (...)}，而库里关于这八列的索引全是裸列
     * （{@code idx_conn_doc_filter} 的 B-Tree 与 {@code idx_conn_search_bm25} 的
     * BM25 列清单），PG 无法用它们服务函数表达式谓词。</p>
     *
     * <p><b>接受它的理由</b>（不是疏漏，是取舍）：本表单 origin 数百行量级（V15 文件头），
     * 该体量下 PG 不会选索引；且投影表每次发布整表 DELETE+INSERT，八个额外索引
     * 是每次发布都要付的写入代价。<b>行数上一个量级后这个取舍就该重估</b>——
     * 重估的触发点是真库 EXPLAIN，不是这条名单。</p>
     *
     * <p>用 {@code HashSet} 而非 {@code Collections.unmodifiableSet(new HashSet<>(...))}
     * 之外的写法不重要，但<b>不能</b>用 {@code Set.of}：Java 8。</p>
     */
    private static final Set<String> DECLARED_WITHOUT_MATCHING_INDEX;

    static {
        Set<String> declared = new HashSet<String>(Arrays.asList(
                "environments", "productTypes", "categories", "providerTypes",
                "parseStatuses", "connectivityStatuses", "credentialStatuses",
                "architectureTypes"));
        DECLARED_WITHOUT_MATCHING_INDEX = Collections.unmodifiableSet(declared);
    }

    // ------------------------------------------------------------------ 判据自守

    /**
     * <b>判据自己的前提</b>：扫描真的读到了投影表上的索引定义。
     *
     * <p>路径写错 / 工作目录变了都会让扫描静默返回空集，而空集会让下面每一条断言
     * 变成「什么都没验」的绿灯——{@code ConnectionFilterPushdownGuardTest} 里
     * 「反射没找到任何筛选维度」那条守卫是同一个道理。</p>
     */
    @Test
    void theMigrationScanReallyFindsTheProjectionIndexes() {
        List<String> indexes = projectionIndexStatements();
        assertFalse(indexes.isEmpty(),
                "在 " + MIGRATION_DIR + " 里一条建在 " + PROJECTION_TABLE
                        + " 上的索引都没扫到——判据本身失效了，下面的断言全是空转");
        assertTrue(namedIndex(indexes, "idx_conn_doc_filter") != null,
                "扫不到 V5 的 idx_conn_doc_filter：" + indexes);
        assertTrue(namedIndex(indexes, "idx_conn_doc_health") != null,
                "扫不到 V15 的 idx_conn_doc_health：" + indexes);
        assertTrue(namedIndex(indexes, "idx_conn_search_bm25") != null,
                "扫不到 V5 的 BM25 索引：" + indexes);
    }

    // -------------------------------------------------- 覆盖 + 互斥 + 言行一致

    /**
     * 🔴 <b>每个下推维度都必须被分类，且只能被分类一次。</b>
     *
     * <ul>
     *   <li>漏一维（新加了筛选维度却没登记）→ 并集不等，红；</li>
     *   <li>某维真的补上了函数索引却还留在名单里 → 交集非空，红，逼你把它挪出去。</li>
     * </ul>
     *
     * <p>「有没有索引」不是抄名单抄来的，是拿
     * {@link InfrastructureConnectionServiceImpl#connectionWhere} <b>真的产出的谓词</b>
     * 去迁移文件里找同形表达式——生产侧改了片段形状，这里立刻跟着变。</p>
     */
    @Test
    void everyPushedDownDimensionIsEitherBackedByAMatchingExpressionIndexOrDeclaredUnbacked() {
        List<String> indexes = projectionIndexStatements();
        assertFalse(indexes.isEmpty(), "扫不到索引定义——判据失效");

        Set<String> declared = new TreeSet<String>(
                InfrastructureConnectionServiceImpl.pushedDownFilterDimensions());
        assertFalse(declared.isEmpty(), "生产侧一个下推维度都没有——判据失效");

        Set<String> backed = new TreeSet<String>();
        for (String dimension : declared) {
            String expression = predicateExpressionOf(dimension);
            if (anyIndexContains(indexes, expression)) {
                backed.add(dimension);
            }
        }

        for (String dimension : DECLARED_WITHOUT_MATCHING_INDEX) {
            assertFalse(backed.contains(dimension),
                    "维度「" + dimension + "」现在已经有了与谓词逐字同形的索引表达式 "
                            + predicateExpressionOf(dimension)
                            + "，请把它从 DECLARED_WITHOUT_MATCHING_INDEX 里删掉"
                            + "——名单继续声明「没有索引」就是在撒谎");
        }

        Set<String> classified = new TreeSet<String>(backed);
        classified.addAll(DECLARED_WITHOUT_MATCHING_INDEX);
        assertEquals(declared, classified,
                "下推维度没被分类干净。未分类的维度会重演 V5 的老路："
                        + "谓词形状变了、索引留在原地，而没有任何测试会红。"
                        + "新增一维请先想清楚要不要给它建函数索引，"
                        + "不建就登记进 DECLARED_WITHOUT_MATCHING_INDEX 并写明理由");
    }

    /**
     * 🔴 <b>V5 的「筛选索引」里一个函数表达式都没有，而服务端只发函数表达式谓词。</b>
     *
     * <p>这条是上面那份名单的<b>证据</b>，不是复述：它两头都取真值——
     * 谓词取自 {@code connectionWhere} 的实际产物，索引取自迁移文件原文。
     * 哪天有人把片段改回裸列 {@code col in (...)}（那样 V5 索引就又可用了），
     * 第一条断言立刻红并告诉他名单要重排。</p>
     */
    @Test
    void theV5FilterIndexHoldsOnlyBareColumnsWhileTheServiceEmitsOnlyLowerWrappedPredicates() {
        List<String> indexes = projectionIndexStatements();
        String filterIndex = namedIndex(indexes, "idx_conn_doc_filter");
        assertTrue(filterIndex != null, "扫不到 idx_conn_doc_filter——判据失效");

        for (String dimension : DECLARED_WITHOUT_MATCHING_INDEX) {
            String expression = predicateExpressionOf(dimension);
            assertTrue(expression.startsWith("lower(") && expression.endsWith(")"),
                    "维度「" + dimension + "」的谓词不再是 lower() 包裹的（实际: " + expression
                            + "）。裸列谓词是能用 idx_conn_doc_filter 的，"
                            + "请重新核对它该不该继续留在 DECLARED_WITHOUT_MATCHING_INDEX 里");
            assertFalse(filterIndex.contains(expression),
                    "idx_conn_doc_filter 里出现了 " + expression
                            + "——索引形状变了，请把该维度移出 DECLARED_WITHOUT_MATCHING_INDEX: "
                            + filterIndex);
        }

        assertFalse(filterIndex.contains("lower("),
                "idx_conn_doc_filter 里出现了函数表达式，本断言的前提（它全是裸列）不再成立: "
                        + filterIndex);
        assertTrue(filterIndex.contains(" environment,"),
                "idx_conn_doc_filter 不再包含 environment 裸列，索引形状已变，请重新核对: "
                        + filterIndex);
    }

    /**
     * 🔴 <b>健康维度是唯一一个索引表达式与谓词逐字同形的维度</b>——V15 刻意为之，
     * 「只看异常」是这批改造里唯一有索引支撑的筛选。
     *
     * <p>两个方向都锁住：改坏 {@code appendInFilter}（谓词不再是
     * {@code lower(health_state)}）红；把 V15 的函数索引改回裸列 {@code health_state}
     * 也红——后者正是 V15 文件头警告过的「照抄 V8 会得到一个永远选不中的索引」。</p>
     */
    @Test
    void onlyTheHealthDimensionHasAnIndexWhoseExpressionMatchesItsPredicateVerbatim() {
        String healthExpression = predicateExpressionOf("healthStates");
        assertEquals("lower(health_state)", healthExpression,
                "「只看异常」发出去的谓词表达式变了，V15 的函数索引随之失配");

        List<String> indexes = projectionIndexStatements();
        String healthIndex = namedIndex(indexes, "idx_conn_doc_health");
        assertTrue(healthIndex != null, "扫不到 idx_conn_doc_health——判据失效");
        assertTrue(healthIndex.contains(healthExpression),
                "idx_conn_doc_health 的表达式与生成的谓词不再逐字同形，那个索引选不中了: "
                        + healthIndex);
        assertTrue(healthIndex.contains("catalog_origin, snapshot_version"),
                "健康索引丢了 catalog_origin+snapshot_version 前缀——"
                        + "与 selectPage/count 恒带的两个等值谓词对不上: " + healthIndex);
    }

    /**
     * <b>默认排序键与 V5 索引尾部的 {@code display_name} 已经对不上了。</b>
     *
     * <p>2.0.50 把 name 排序从裸列 {@code display_name} 改成
     * {@code detail_json->>'displayName'}（理由是投影列 display_name 存的是
     * connectionId），于是 V5 索引尾部那个为排序准备的列也一并失效。
     * 这不是要改回去——是要让「它今天没用」这件事有人守着：
     * 哪天排序键改回裸列，本条会红并提醒那个索引重新变得相关。</p>
     */
    @Test
    void theDefaultSortNoLongerMatchesTheTailColumnOfTheV5FilterIndex() {
        String defaultOrderBy = InfrastructureConnectionServiceImpl.orderByOf(null, null);

        assertTrue(defaultOrderBy.startsWith("detail_json->>"),
                "默认排序键变了，请重新核对它与投影表索引的对应关系: " + defaultOrderBy);
        assertFalse(defaultOrderBy.contains("display_name"),
                "默认排序回到了裸列 display_name——idx_conn_doc_filter 尾部那一列又相关了，"
                        + "请重新核对索引形状: " + defaultOrderBy);

        String filterIndex = namedIndex(projectionIndexStatements(), "idx_conn_doc_filter");
        assertTrue(filterIndex != null && filterIndex.contains("display_name"),
                "idx_conn_doc_filter 不再包含 display_name，本断言描述的失配已不存在，请更新它");
    }

    // ------------------------------------------------------------------- 工具

    /** 只填一维的 query（其余留空表），与 {@code ConnectionFilterPushdownGuardTest} 同款。 */
    private static InfrastructureConnectionQuery onlyDimension(String dimension) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        List<String> single = Collections.singletonList(
                "healthStates".equals(dimension) ? "BLOCKED" : "probe-value");
        if ("environments".equals(dimension)) {
            query.setEnvironments(single);
        } else if ("productTypes".equals(dimension)) {
            query.setProductTypes(single);
        } else if ("categories".equals(dimension)) {
            query.setCategories(single);
        } else if ("providerTypes".equals(dimension)) {
            query.setProviderTypes(single);
        } else if ("parseStatuses".equals(dimension)) {
            query.setParseStatuses(single);
        } else if ("connectivityStatuses".equals(dimension)) {
            query.setConnectivityStatuses(single);
        } else if ("credentialStatuses".equals(dimension)) {
            query.setCredentialStatuses(single);
        } else if ("architectureTypes".equals(dimension)) {
            query.setArchitectureTypes(single);
        } else if ("healthStates".equals(dimension)) {
            query.setHealthStates(single);
        } else {
            throw new AssertionError("本类不认识的下推维度「" + dimension
                    + "」——请在 onlyDimension 里补上它，并决定它有没有索引支撑");
        }
        return query;
    }

    /**
     * 该维度<b>真正发给数据库</b>的可索引表达式，例如 {@code lower(environment)}。
     * 取自 {@code connectionWhere} 的实际产物，不是手抄。
     */
    private static String predicateExpressionOf(String dimension) {
        String where = InfrastructureConnectionServiceImpl.connectionWhere(
                onlyDimension(dimension));
        int in = where.indexOf(" in (");
        assertTrue(in > 0, "维度「" + dimension + "」没产出 in 谓词，无法判定索引形状: " + where);
        String expression = where.substring(0, in).trim();
        assertTrue(expression.startsWith("and "),
                "维度「" + dimension + "」的片段缺 and 前缀: " + where);
        return expression.substring("and ".length()).trim().toLowerCase(Locale.ROOT);
    }

    private static boolean anyIndexContains(List<String> indexes, String expression) {
        for (String index : indexes) {
            if (index.contains(expression)) {
                return true;
            }
        }
        return false;
    }

    private static String namedIndex(List<String> indexes, String indexName) {
        for (String index : indexes) {
            if (index.contains(indexName)) {
                return index;
            }
        }
        return null;
    }

    /**
     * {@code infra-schema-pg} 全目录里、建在投影表上的索引语句原文（去注释、压空白、小写）。
     *
     * <p>遍历整个目录而不是写死 V5/V15 两个文件名：新迁移加的索引必须自动进入判据，
     * 否则「后来那个人补了索引」这件事本类看不见。</p>
     */
    private static List<String> projectionIndexStatements() {
        List<String> found = new ArrayList<String>();
        File[] files = new File(MIGRATION_DIR).listFiles();
        if (files == null) {
            return found;
        }
        Arrays.sort(files);
        for (File file : files) {
            if (!file.getName().endsWith(".sql")) {
                continue;
            }
            for (String statement : normalize(read(file)).split(";")) {
                String trimmed = statement.trim();
                if (!trimmed.startsWith("create index")
                        && !trimmed.startsWith("create unique index")) {
                    continue;
                }
                if (trimmed.contains(" on " + PROJECTION_TABLE + " ")
                        || trimmed.contains(" on " + PROJECTION_TABLE + "(")) {
                    found.add(trimmed);
                }
            }
        }
        return found;
    }

    /** 去掉整行注释、压平空白、转小写——索引定义横跨多行，不压平就匹配不到。 */
    private static String normalize(String sql) {
        StringBuilder body = new StringBuilder();
        for (String line : sql.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--")) {
                continue;
            }
            body.append(trimmed).append(' ');
        }
        return body.toString().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String read(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

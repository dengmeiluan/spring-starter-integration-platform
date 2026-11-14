package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 🔴 <b>兜底守卫：每一个筛选维度，要么真的下推进 SQL，要么被明确警告为「未按该维度过滤」。
 * 没有第三种状态。</b>
 *
 * <p><b>它防的是一次真实事故</b>（不是假想的）：{@code healthStates} 被
 * {@link InfrastructureConnectionQueryNormalizer} 归一了、进了保存视图的编解码器、
 * 进了 facet 值域的中文标签表——看上去处处都接上了，但
 * <ol>
 *   <li>{@code connectionWhere} 的九维里<b>没有它</b> → 「只看异常」一条都没过滤；</li>
 *   <li>{@code unsupportedFilterDimensionsWarning} 的六维里<b>也没有它</b> → 一句警告都没有。</li>
 * </ol>
 * 结果是用户勾了「只看异常」，拿回<b>未过滤的全量列表</b>，界面上没有任何异常迹象。
 * 而那套 warning 机制存在的全部理由，就是「静默忽略的筛选会伪装成已生效」——
 * 这正是它漏掉的那一维。</p>
 *
 * <p><b>为什么必须是机械守卫而不是逐维用例</b>：上面两处遗漏各自都不会让任何测试变红
 * （每一维单独测都绿：归一测归一、facet 测标签、where 测它自己列的那几维）。
 * 逐维用例只会覆盖「已经想到的维度」，而这次的失效恰恰是「想不到还有这一维」。
 * 本类以 {@link InfrastructureConnectionQuery} 的字段声明为<b>唯一事实来源</b>反射遍历，
 * 新增一个筛选维度而不做分类，立刻变红。</p>
 *
 * <p>三条约束合起来才封闭：
 * <ul>
 *   <li><b>覆盖</b>：下推集 ∪ 警告集 = DTO 上全部筛选维度（少一维就是本次事故重演）；</li>
 *   <li><b>互斥</b>：两集不相交（同时「已过滤」又「未过滤」是自相矛盾的声明）；</li>
 *   <li><b>言行一致</b>：声明下推的维度必须真的产出 SQL 片段且<b>不</b>被警告；
 *       声明不支持的维度必须真的<b>不</b>产 SQL 片段且被警告点名。</li>
 * </ul>
 * 第三条是牙齿所在——前两条只对得上名单，第三条对得上行为。</p>
 */
class ConnectionFilterPushdownGuardTest {

    /**
     * DTO 上的筛选维度 = 全部 {@code List<String>} 字段名。
     *
     * <p>用反射而不是手抄一份名单：手抄的名单会与 DTO 一起漂移，而「漂移了没人发现」
     * 正是本类要防的失效模式。{@code keyword}/分页/排序不是多选维度（非 List），
     * 自然被这个判据排除。</p>
     */
    private static Set<String> declaredFilterDimensions() {
        Set<String> dimensions = new LinkedHashSet<>();
        for (Field field : InfrastructureConnectionQuery.class.getDeclaredFields()) {
            if (field.isSynthetic() || !List.class.equals(field.getType())) {
                continue;
            }
            Type generic = field.getGenericType();
            if (!(generic instanceof ParameterizedType)) {
                continue;
            }
            Type[] args = ((ParameterizedType) generic).getActualTypeArguments();
            if (args.length == 1 && String.class.equals(args[0])) {
                dimensions.add(field.getName());
            }
        }
        return dimensions;
    }

    private static Set<String> pushedDown() {
        return new LinkedHashSet<>(
                InfrastructureConnectionServiceImpl.pushedDownFilterDimensions());
    }

    private static Set<String> warned() {
        return new LinkedHashSet<>(
                InfrastructureConnectionServiceImpl.UNSUPPORTED_FILTER_DIMENSIONS);
    }

    /** 只把一个维度填上值的 query（其余留 Normalizer 默认的空表）。 */
    private static InfrastructureConnectionQuery onlyDimension(String dimension) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        List<String> single = Collections.singletonList(sampleValueFor(dimension));
        switch (dimension) {
            case "regions": query.setRegions(single); break;
            case "instances": query.setInstances(single); break;
            case "namespaces": query.setNamespaces(single); break;
            case "groups": query.setGroups(single); break;
            case "categories": query.setCategories(single); break;
            case "productTypes": query.setProductTypes(single); break;
            case "environments": query.setEnvironments(single); break;
            case "providerTypes": query.setProviderTypes(single); break;
            case "architectureTypes": query.setArchitectureTypes(single); break;
            case "accessModes": query.setAccessModes(single); break;
            case "parseStatuses": query.setParseStatuses(single); break;
            case "connectivityStatuses": query.setConnectivityStatuses(single); break;
            case "credentialStatuses": query.setCredentialStatuses(single); break;
            case "healthStates": query.setHealthStates(single); break;
            case "exportFormats": query.setExportFormats(single); break;
            default:
                throw new AssertionError("本类不认识的筛选维度「" + dimension
                        + "」——DTO 加了新维度，请在 onlyDimension 里补上它，"
                        + "并在生产侧把它分类为「可下推」或「不支持下推」");
        }
        return query;
    }

    /** 健康维度落库存大写四态，其余维度对取值不敏感（走 lower(col) 比对）。 */
    private static String sampleValueFor(String dimension) {
        return "healthStates".equals(dimension) ? "BLOCKED" : "probe-value";
    }

    /**
     * <b>覆盖 + 互斥</b>：每个筛选维度都必须被分类，且只能被分类一次。
     * 少一维就是「筛了但没生效、且没警告」重演；重复一维就是自相矛盾的声明。
     */
    @Test
    void everyFilterDimensionIsEitherPushedDownOrExplicitlyAnnouncedAsUnsupported() {
        Set<String> declared = declaredFilterDimensions();
        assertFalse(declared.isEmpty(), "反射没找到任何筛选维度——判据本身失效了");

        Set<String> classified = new LinkedHashSet<>(pushedDown());
        for (String dimension : warned()) {
            assertTrue(classified.add(dimension),
                    "维度「" + dimension + "」同时声明为「已下推」和「不支持下推」——"
                            + "这两句话不可能同时为真");
        }

        assertEquals(new TreeSet<>(declared), new TreeSet<>(classified),
                "筛选维度没被分类干净。未分类的维度会走上 healthStates 的老路："
                        + "归一了、能传进来、但既不进 where 也不进警告——"
                        + "用户拿回未过滤的全量列表，且界面上没有任何异常迹象");
    }

    /** 每个维度都必须能被生产侧解析出取值，否则 where/警告的遍历会漏掉它。 */
    @Test
    void everyFilterDimensionIsResolvableByTheProductionAccessor() {
        InfrastructureConnectionQuery empty = new InfrastructureConnectionQuery();
        for (String dimension : declaredFilterDimensions()) {
            assertNotNull(
                    InfrastructureConnectionServiceImpl.filterDimensionValues(empty, dimension),
                    "维度「" + dimension + "」没在 filterDimensionValues 里登记——"
                            + "遍历时会漏掉它");
        }
    }

    /**
     * 🔴 <b>言行一致（下推侧）</b>：声明「已下推」的维度，必须真的产出 SQL 片段，
     * 且<b>不</b>被警告为「未按该维度过滤」。
     *
     * <p>这条抓的是「名单上写了但 SQL 里没有」——正是 healthStates 此前的状态
     * （只不过它连名单都没上）。</p>
     */
    @Test
    void aDimensionDeclaredPushedDownReallyProducesSqlAndIsNotAnnouncedAsUnsupported() {
        for (String dimension : pushedDown()) {
            InfrastructureConnectionQuery query = onlyDimension(dimension);
            String where = InfrastructureConnectionServiceImpl.connectionWhere(query);
            assertTrue(where.contains(" in ("),
                    "维度「" + dimension + "」声明为可下推，但 connectionWhere 一个片段都没产出"
                            + "——筛选会被静默忽略，实际产物: [" + where + "]");
            assertTrue(where.startsWith("and "),
                    "维度「" + dimension + "」的片段缺 and 前缀，拼进 mapper 会直接语法错: "
                            + where);
            assertNull(InfrastructureConnectionServiceImpl
                            .unsupportedFilterDimensionsWarning(query),
                    "维度「" + dimension + "」真的过滤了，却还在警告用户「未按该维度过滤」");
        }
    }

    /**
     * 🔴 <b>言行一致（警告侧）</b>：声明「不支持下推」的维度，必须真的<b>不</b>产 SQL 片段
     * （否则它其实已经下推了，那句警告是撒谎），且必须被警告<b>点名</b>
     * （笼统一句「部分维度不支持」用户不知道是哪一维，也就无从判断结果能不能信）。
     */
    @Test
    void aDimensionDeclaredUnsupportedProducesNoSqlAndIsNamedInTheWarning() {
        for (String dimension : warned()) {
            InfrastructureConnectionQuery query = onlyDimension(dimension);
            assertEquals("", InfrastructureConnectionServiceImpl.connectionWhere(query),
                    "维度「" + dimension + "」被声明为不支持下推，却产出了 SQL 片段——"
                            + "那句「结果未按该维度过滤」的警告是错的");
            String warning = InfrastructureConnectionServiceImpl
                    .unsupportedFilterDimensionsWarning(query);
            assertNotNull(warning,
                    "维度「" + dimension + "」既不过滤也不警告——静默忽略会伪装成已按条件过滤");
            assertTrue(warning.contains(dimension),
                    "警告没点名维度「" + dimension + "」，用户无从判断哪一维没生效: " + warning);
        }
    }

    /** 一个维度都没传时不许无端追加警告（那会让每次普通列表请求都挂一条噪音）。 */
    @Test
    void noWarningWhenNoUnsupportedDimensionWasRequested() {
        assertNull(InfrastructureConnectionServiceImpl.unsupportedFilterDimensionsWarning(
                new InfrastructureConnectionQuery()));
    }

    /** 多个不支持的维度同时传入时逐一点名（笼统一句用户无从判断哪一维没生效）。 */
    @Test
    void allRequestedUnsupportedDimensionsAreNamedTogether() {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setRegions(Collections.singletonList("cn-test"));
        query.setExportFormats(Collections.singletonList("JDBC_URL"));

        String warning = InfrastructureConnectionServiceImpl
                .unsupportedFilterDimensionsWarning(query);

        assertTrue(warning.contains("regions"), "警告漏了 regions: " + warning);
        assertTrue(warning.contains("exportFormats"), "警告漏了 exportFormats: " + warning);
    }
}

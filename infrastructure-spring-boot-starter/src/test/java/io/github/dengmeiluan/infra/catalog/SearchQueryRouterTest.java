package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class SearchQueryRouterTest {

    @Test
    void plainKeywordRoutesToBm25Or() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond"), null, null);
        assertEquals("and search_text ||| 'bond'", r.whereSql);
        assertEquals("pdb.score(id) desc", r.orderBySql);
    }

    @Test
    void multiWordRoutesToBm25And() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond user"), null, null);
        assertEquals("and search_text &&& 'bond user'", r.whereSql);
    }

    @Test
    void wildcardTranslatesToEscapedRegex() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("qa_*bond"), null, null);
        assertEquals("and search_text @@@ pdb.regex('^qa_.*bond$')", r.whereSql);
        SearchQueryRouter.Routed r2 = SearchQueryRouter.route(
                SearchQueryRouter.keyword("a.b*c"), null, null);
        assertEquals("and search_text @@@ pdb.regex('^a\\.b.*c$')", r2.whereSql);
    }

    @Test
    void fuzzyPrefixRoutesToPdbFuzzy() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("~bond"), null, null);
        assertEquals("and search_text ||| 'bond'::pdb.fuzzy(1)", r.whereSql);
    }

    @Test
    void exactModeRoutesToBtreeEquality() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("sys_user"), SearchQueryRouter.Mode.EXACT, null);
        assertEquals("and name_exact = 'sys_user'", r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void prefixModeRoutesToBtreeRange() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("qa_"), SearchQueryRouter.Mode.PREFIX, null);
        assertEquals("and name_exact >= 'qa_' and name_exact < 'qa_'||chr(0xffff)", r.whereSql);
    }

    @Test
    void containsModeRoutesToBm25() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("user"), SearchQueryRouter.Mode.CONTAINS, null);
        assertEquals("and search_text ||| 'user'", r.whereSql);
    }

    @Test
    void structuredFiltersAppendAsParameterizedSegments() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                Arrays.asList("MYSQL"), Arrays.asList("TABLE"),
                Arrays.asList("qa"), null, null);
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
        assertEquals("and product_type in ('MYSQL') and resource_type in ('TABLE')"
                + " and ('qa' = any(environments))", r.whereSql);
    }

    @Test
    void multipleEnvironmentsCombineWithOr() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                null, null, Arrays.asList("qa", "uat"), null, null);
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
        assertEquals("and ('qa' = any(environments) or 'uat' = any(environments))", r.whereSql);
    }

    @Test
    void logicalIdentityWhitelistAppendsInClause() {
        // logical_identity = sha256 hex（CHAR(64)，coalesce(logical_family_key, resource_key)）
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                null, null, null, null,
                Arrays.asList(
                        "5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1d0e9f8a7b6c5d4e",
                        "0e9f8a7b6c5d4e5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1"));
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
        assertEquals("and logical_identity in ("
                + "'5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1d0e9f8a7b6c5d4e',"
                + "'0e9f8a7b6c5d4e5d1c9a01f0e2b37c8a64d9b0c1e2f3a49b8c7d6e5f4a3b2c1')",
                r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void structureStatusFilterAppendsInClause() {
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                null, null, null, Collections.singletonList("ACTIVE"), null);
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, f);
        assertEquals("and structure_status in ('ACTIVE')", r.whereSql);
    }

    @Test
    void singleQuoteIsRejectedToCloseInjectionSurface() {
        assertThrows(IllegalArgumentException.class,
                () -> SearchQueryRouter.route(SearchQueryRouter.keyword("a'b"), null, null));
    }

    @Test
    void noKeywordNoFiltersYieldsEmptyWhere() {
        SearchQueryRouter.Routed r = SearchQueryRouter.route(null, null, null);
        assertEquals("", r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void exactKeywordContainingFuzzyKeepsBtreeOrder() {
        // 回归（已删除 indexOf("fuzzy") 第 4 探测）：PREFIX 纯 B-tree 片段含子串 "fuzzy"
        // 时不得被误判为 bm25 而切 pdb.score 排序（规格 D3 确定性模式必走 B-tree 排序）。
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("fuzzy_test"), SearchQueryRouter.Mode.PREFIX, null);
        assertEquals("and name_exact >= 'fuzzy_test' and name_exact < 'fuzzy_test'||chr(0xffff)",
                r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void loneTildeIsIgnored() {
        // "~" 去掉前缀后为空容错词，禁止产出 ''::pdb.fuzzy(1) 空词片段——直接跳过关键词片段。
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("~"), null, null);
        assertEquals("", r.whereSql);
        assertEquals("display_name asc, id asc", r.orderBySql);
    }

    @Test
    void keywordCombinesWithFiltersInOrder() {
        // 关键词片段在前、结构化过滤在后，双 "and" 衔接顺序锁定。
        SearchQueryRouter.Filters f = new SearchQueryRouter.Filters(
                Arrays.asList("MYSQL"), null, null, null, null);
        SearchQueryRouter.Routed r = SearchQueryRouter.route(
                SearchQueryRouter.keyword("bond"), null, f);
        assertEquals("and search_text ||| 'bond' and product_type in ('MYSQL')", r.whereSql);
    }
}

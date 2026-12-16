package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 需 INFRA_PG_SEARCH_TEST_URL/USERNAME/PASSWORD（PolarDB 兼容库，已跑 V1-V5 迁移）。
 * 验证 pdb.* 真实语法。
 *
 * <p>命名 *IT.java：surefire 默认 include（Test 前后缀命名类）不含本类，普通
 * {@code mvn test} 天然不执行；显式 {@code -Dtest=ResourceSearchPgIT} 运行，
 * 未设环境变量时三道 {@code @EnabledIfEnvironmentVariable}（URL/USERNAME/PASSWORD）
 * 守卫整类 SKIP（不阻塞常规构建——缺一凭据即连不上，三个都要有才值得跑，
 * 真库冒烟由接入方配好凭据后触发）。</p>
 */
@Tag("pg-search")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_USERNAME", matches = ".+")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_PASSWORD", matches = ".+")
class ResourceSearchPgIT {

    private static Connection open() throws Exception {
        return DriverManager.getConnection(
                System.getenv("INFRA_PG_SEARCH_TEST_URL"),
                System.getenv("INFRA_PG_SEARCH_TEST_USERNAME"),
                System.getenv("INFRA_PG_SEARCH_TEST_PASSWORD"));
    }

    @Test
    void bm25OrMatchAndScoreSyntaxWork() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            ResultSet rs = st.executeQuery(
                    "SELECT count(1) FROM infra_resource_search_doc WHERE search_text ||| 'bond'");
            assertTrue(rs.next());
            assertTrue(rs.getLong(1) >= 0);
        }
    }

    @Test
    void phrasePrefixAndRegexSyntaxWork() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            assertTrue(st.executeQuery("SELECT count(1) FROM infra_resource_search_doc "
                    + "WHERE search_text @@@ pdb.phrase_prefix(ARRAY['qa'])").next());
            assertTrue(st.executeQuery("SELECT count(1) FROM infra_resource_search_doc "
                    + "WHERE search_text @@@ pdb.regex('^qa_.*$')").next());
        }
    }

    @Test
    void explainUsesBm25IndexNotSeqScan() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            ResultSet rs = st.executeQuery("EXPLAIN SELECT id FROM infra_resource_search_doc "
                    + "WHERE search_text ||| 'bond' ORDER BY pdb.score(id) DESC LIMIT 20");
            StringBuilder plan = new StringBuilder();
            while (rs.next()) {
                plan.append(rs.getString(1));
            }
            assertTrue(plan.toString().toLowerCase().contains("bm25"),
                    "BM25 索引未命中:\n" + plan);
        }
    }

    /**
     * Task 5 预留真库验证点：EXACT/PREFIX 确定性模式的 B-tree 范围上界
     * {@code 'kw' || chr(0xffff)}（SearchQueryRouter.keywordWhere PREFIX 分支逐字同款）
     * 在真库可执行不报语法错——Router 单测只锁片段文本，未锁 PG 语义。
     */
    @Test
    void prefixUpperBoundPredicateWithChrFFFFExecutes() throws Exception {
        try (Connection conn = open(); Statement st = conn.createStatement()) {
            ResultSet rs = st.executeQuery("SELECT count(1) FROM infra_resource_search_doc "
                    + "WHERE name_exact >= 'qa' AND name_exact < 'qa' || chr(0xffff)");
            assertTrue(rs.next());
            assertTrue(rs.getLong(1) >= 0);
        }
    }
}

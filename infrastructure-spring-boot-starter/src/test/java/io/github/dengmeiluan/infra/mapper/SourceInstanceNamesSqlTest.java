package io.github.dengmeiluan.infra.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「来源 → 真实实例名」SQL 的真实 MyBatis 执行门禁（2026-11-28）。
 *
 * <p>为什么要有：控制台「接入链路」页此前拿 {@code sourceLabel} 第三段（注册别名
 * {@code tencent-qa}）去匹配连接的 {@code instanceName}（{@code qa2-config-nacos}），
 * 两边永不相等——生产 171 条可达连接全被显示「未匹配来源」，而它们的资源其实都在。
 * 修复靠新增 {@code selectInstanceNamesBySourceKeys}（用已入库资源的 instance_name 反推）。
 * 本门禁用**仓库里的 mapper XML 原文**建 MappedStatement 在 H2 上真跑：
 * 列别名 / 参数名 / where 条件任何一处写错都会在这里炸，而不是等生产页面再发现。</p>
 */
class SourceInstanceNamesSqlTest {

    private static final String XML = "mapper/infrastructure/InfrastructureResourceCatalogMapper.xml";

    @Test
    void selectInstanceNamesGroupsBySourceKeyAndSkipsBlanks() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:src_instance_names;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS infra_resource_catalog ("
                    + "catalog_origin VARCHAR(32), source_key VARCHAR(64), instance_name VARCHAR(256), "
                    + "active BOOLEAN)");
            st.execute("DELETE FROM infra_resource_catalog");
            // src-a 出现在 qa2-config-nacos；src-b 在 uat2-config-nacos + 一条空名 + 一条 inactive
            st.execute("INSERT INTO infra_resource_catalog VALUES ('REAL', 'src-a', 'qa2-config-nacos', TRUE)");
            st.execute("INSERT INTO infra_resource_catalog VALUES ('REAL', 'src-a', 'qa2-config-nacos', TRUE)");
            st.execute("INSERT INTO infra_resource_catalog VALUES ('REAL', 'src-b', 'uat2-config-nacos', TRUE)");
            st.execute("INSERT INTO infra_resource_catalog VALUES ('REAL', 'src-b', '', TRUE)");
            st.execute("INSERT INTO infra_resource_catalog VALUES ('REAL', 'src-b', 'stale-inst', FALSE)");
        }

        Configuration configuration = new Configuration(
                new Environment("h2", new JdbcTransactionFactory(), ds));
        try (InputStream input = Resources.getResourceAsStream(XML)) {
            new XMLMapperBuilder(input, configuration, XML, configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(true)) {
            InfrastructureResourceCatalogMapper mapper =
                    session.getMapper(InfrastructureResourceCatalogMapper.class);
            List<Map<String, Object>> rows = mapper.selectInstanceNamesBySourceKeys(
                    io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin.REAL,
                    Arrays.asList("src-a", "src-b"));
            // 去重：src-a 两条同名只出一条；空名被过滤；inactive 行不参与
            assertEquals(2, rows.size(), "应只返回 2 个 (来源, 实例名) 组合");
            java.util.Set<String> pairs = new java.util.HashSet<>();
            for (Map<String, Object> row : rows) {
                pairs.add(String.valueOf(row.get("sourceKey")) + "/" + String.valueOf(row.get("instanceName")));
            }
            assertTrue(pairs.contains("src-a/qa2-config-nacos"),
                    "列别名必须是 sourceKey/instanceName（服务层按这两个键取值）");
            assertTrue(pairs.contains("src-b/uat2-config-nacos"));
            assertTrue(!pairs.contains("src-b/stale-inst"), "inactive 行不得参与（否则已下线资源会把实例名带回来）");
            assertTrue(!pairs.contains("src-b/"), "空名必须被过滤");
        }
    }
}

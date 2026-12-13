package io.github.dengmeiluan.infra.mapper;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionConfigCoordinateProjection;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceLocationProjection;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-22 波14 连接→资源/配置反查的 mapper 契约测试（H2 实跑，PostgreSQL 模式）。
 *
 * <p>与 {@code RelatedConnectionsSqlContractTest}（静态 XML 锚点，因 {@code ->>}
 * PG 方言无法 H2 实跑）不同：本对查询全部走强类型列（无 JSON 提升），可在 H2 上
 * 真跑数据——语义守卫（join 判据 / PUBLISHED 锁代际 / active 过滤 / origin 隔离 /
 * displayName COALESCE / 排序稳定）由数据断言承担，XML 结构锚点由静态断言补充。
 * DDL 是手写最小列集（方言中立，McpJdbcKeyStoreTest 判例），不照搬生产 MySQL
 * 方言 DDL——这里测的是查询语义，不是建表脚本。</p>
 */
class ConnectionRelationSqlContractTest {

    private static final String MAPPER_RESOURCE =
            "mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml";

    private SqlSessionFactory sessionFactory;
    private SqlSession session;
    private InfrastructureConnectionSnapshotMapper mapper;
    private org.h2.jdbcx.JdbcConnectionPool dataSource;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = org.h2.jdbcx.JdbcConnectionPool.create(
                "jdbc:h2:mem:conn_relation_" + System.nanoTime()
                        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        executeDdl();
        sessionFactory = buildSessionFactory();
        session = sessionFactory.openSession(true);
        mapper = session.getMapper(InfrastructureConnectionSnapshotMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        if (dataSource != null) {
            dataSource.dispose();
        }
    }

    private void executeDdl() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE infra_connection_snapshot ("
                    + " id BIGINT PRIMARY KEY,"
                    + " snapshot_version VARCHAR(64),"
                    + " status VARCHAR(16),"
                    + " published_at TIMESTAMP)");
            statement.execute("CREATE TABLE infra_connection_snapshot_record ("
                    + " id BIGINT PRIMARY KEY,"
                    + " snapshot_id BIGINT,"
                    + " connection_id VARCHAR(128),"
                    + " connection_source_key VARCHAR(64),"
                    + " namespace_id VARCHAR(128),"
                    + " namespace_name VARCHAR(256),"
                    + " config_group VARCHAR(128),"
                    + " data_id VARCHAR(256),"
                    + " config_format VARCHAR(32),"
                    + " environment VARCHAR(32))");
            statement.execute("CREATE TABLE infra_resource_catalog ("
                    + " id BIGINT PRIMARY KEY,"
                    + " catalog_origin VARCHAR(16),"
                    + " resource_key VARCHAR(64),"
                    + " source_key VARCHAR(64),"
                    + " resource_name VARCHAR(512),"
                    + " logical_resource_name VARCHAR(512),"
                    + " logical_identity VARCHAR(64),"
                    + " product_type VARCHAR(64),"
                    + " environment VARCHAR(32),"
                    + " active BOOLEAN)");
            statement.execute("CREATE TABLE infra_resource_logical_group ("
                    + " id BIGINT PRIMARY KEY,"
                    + " catalog_origin VARCHAR(16),"
                    + " logical_identity VARCHAR(64),"
                    + " resource_name VARCHAR(512),"
                    + " logical_resource_name VARCHAR(512))");
        }
    }

    private SqlSessionFactory buildSessionFactory() throws IOException {
        Configuration configuration = new Configuration();
        try (InputStream input = Resources.getResourceAsStream(MAPPER_RESOURCE)) {
            new XMLMapperBuilder(input, configuration, MAPPER_RESOURCE,
                    configuration.getSqlFragments()).parse();
        }
        configuration.setEnvironment(new Environment(
                "h2-contract", new JdbcTransactionFactory(), dataSource));
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    private void insert(String sql) {
        // Connection 必须随 Statement 一起 try-with-resources：JdbcConnectionPool
        // 默认 max=10，漏关的连接会把池耗尽成 Login timeout。
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException ex) {
            throw new IllegalStateException("fixture insert failed: " + sql, ex);
        }
    }

    // ── 端点1：selectResourceLocationsByConnectionId ──

    @Test
    void resourceLocationsJoinSharedSourceKeyInsidePublishedGenerationOnly() {
        // 快照：100=PUBLISHED（当前代），200=SUPERSEDED（旧代，同名连接的旧源坐标必须不可见）
        insert("INSERT INTO infra_connection_snapshot VALUES (100, 'v1', 'PUBLISHED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot VALUES (200, 'v0', 'SUPERSEDED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot_record VALUES (1, 100, 'conn-1', 'sk-A',"
                + " 'ns-1', 'NS', 'DEFAULT_GROUP', 'db_conn.properties', 'properties', 'prod')");
        // 旧代里 conn-1 曾挂在 sk-STALE——锁 PUBLISHED 是「当前源坐标」的语义前提
        insert("INSERT INTO infra_connection_snapshot_record VALUES (2, 200, 'conn-1', 'sk-STALE',"
                + " null, null, null, 'old.properties', null, null)");
        // 目录：sk-A 两环境活跃行 + 失活行 + 别源(origin E2E)行 + sk-STALE 行
        insert("INSERT INTO infra_resource_catalog VALUES (10, 'REAL', 'rk-1', 'sk-A',"
                + " 'orders_dev', 'orders', 'li-1', 'MYSQL', 'dev', TRUE)");
        insert("INSERT INTO infra_resource_catalog VALUES (11, 'REAL', 'rk-1', 'sk-A',"
                + " 'orders_prod', 'orders', 'li-1', 'MYSQL', 'prod', TRUE)");
        insert("INSERT INTO infra_resource_catalog VALUES (12, 'REAL', 'rk-1', 'sk-A',"
                + " 'orders_gray', 'orders', 'li-1', 'MYSQL', 'gray', FALSE)");
        insert("INSERT INTO infra_resource_catalog VALUES (13, 'E2E', 'rk-1', 'sk-A',"
                + " 'orders_e2e', 'orders', 'li-1', 'MYSQL', 'dev', TRUE)");
        insert("INSERT INTO infra_resource_catalog VALUES (14, 'REAL', 'rk-9', 'sk-STALE',"
                + " 'legacy', null, null, 'MYSQL', 'dev', TRUE)");
        // 逻辑组：li-1 有组行 → displayName=COALESCE(logical_resource_name, resource_name)
        insert("INSERT INTO infra_resource_logical_group VALUES (50, 'REAL', 'li-1',"
                + " 'orders_dev', '订单库')");
        insert("INSERT INTO infra_resource_catalog VALUES (15, 'REAL', 'rk-2', 'sk-A',"
                + " 'cache_prod', null, null, 'REDIS', 'prod', TRUE)");

        List<InfrastructureConnectionResourceLocationProjection> rows =
                mapper.selectResourceLocationsByConnectionId("REAL", "conn-1");
        assertEquals(3, rows.size(),
                "命中=同源 sk-A 的活跃 REAL 行：dev+prod(rk-1)+prod(rk-2)；"
                        + "失活/E2E/旧代 sk-STALE 全部不可见");
        // ORDER BY resource_key, environment
        assertEquals("rk-1", rows.get(0).getResourceKey());
        assertEquals("dev", rows.get(0).getEnvironment());
        assertEquals("prod", rows.get(1).getEnvironment());
        assertEquals("订单库", rows.get(0).getDisplayName());
        assertEquals("orders", rows.get(0).getLogicalResourceName());
        assertEquals("MYSQL", rows.get(0).getProductType());
        assertEquals("rk-2", rows.get(2).getResourceKey());
        assertEquals(null, rows.get(2).getDisplayName(),
                "无逻辑组行的资源 displayName=null（不造默认，诚实降级）");
    }

    @Test
    void resourceLocationsReturnsEmptyWhenNoSharedSourceKeyRows() {
        insert("INSERT INTO infra_connection_snapshot VALUES (100, 'v1', 'PUBLISHED', CURRENT_TIMESTAMP)");
        // connection_source_key 为 null（坐标异常 locator）join 不命中——读侧安全降级空集
        insert("INSERT INTO infra_connection_snapshot_record VALUES (1, 100, 'conn-x', null,"
                + " null, null, null, 'x.properties', null, null)");
        insert("INSERT INTO infra_resource_catalog VALUES (10, 'REAL', 'rk-1', 'sk-A',"
                + " 'orders', null, null, 'MYSQL', 'dev', TRUE)");
        List<InfrastructureConnectionResourceLocationProjection> rows =
                mapper.selectResourceLocationsByConnectionId("REAL", "conn-x");
        assertNotNull(rows);
        assertTrue(rows.isEmpty(), "空集=同源坐标下确实没有（不是 null=不可得）");
    }

    @Test
    void resourceLocationsPushDownLimit201AndExactDistinctCount() {
        insert("INSERT INTO infra_connection_snapshot VALUES (100, 'v1', 'PUBLISHED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot_record VALUES (1, 100, 'conn-big', 'sk-BIG',"
                + " 'ns-1', 'NS', 'DEFAULT_GROUP', 'big_conn.properties', 'properties', 'prod')");
        for (int i = 1; i <= 230; i++) {
            String rk = String.format("rk-%04d", i);
            insert("INSERT INTO infra_resource_catalog VALUES (" + (1000 + i) + ", 'REAL', '" + rk
                    + "', 'sk-BIG', 'tbl_" + i + "', null, null, 'MYSQL', 'prod', TRUE)");
        }
        List<InfrastructureConnectionResourceLocationProjection> defaultCapped =
                mapper.selectResourceLocationsByConnectionId("REAL", "conn-big");
        assertEquals(201, defaultCapped.size(),
                "默认 SQL 必须直接下推 LIMIT 201，绝不把 4 万行物化进 JVM");

        List<InfrastructureConnectionResourceLocationProjection> customLimited =
                mapper.selectResourceLocationsByConnectionIdLimited("REAL", "conn-big", 15);
        assertEquals(15, customLimited.size(), "有界查询必须严格服从 LIMIT #{limit}");

        long totalDistinct = mapper.countDistinctResourcesByConnectionId("REAL", "conn-big");
        assertEquals(230L, totalDistinct, "COUNT(DISTINCT resource_key) 必须返回精确总数");
    }

    // ── 端点2：selectConfigCoordinatesByConnectionId ──

    @Test
    void configCoordinatesComeOnlyFromPublishedGenerationRows() {
        insert("INSERT INTO infra_connection_snapshot VALUES (100, 'v1', 'PUBLISHED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot VALUES (200, 'v0', 'SUPERSEDED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot_record VALUES (1, 100, 'conn-1', 'sk-A',"
                + " 'ns-1', '生产命名空间', 'DEFAULT_GROUP', 'db_conn.properties', 'properties', 'prod')");
        // 旧代同连接的旧坐标不得泄出
        insert("INSERT INTO infra_connection_snapshot_record VALUES (2, 200, 'conn-1', 'sk-A',"
                + " 'ns-old', '旧命名空间', 'OLD_GROUP', 'old.properties', null, 'dev')");
        // 别的连接不涉及
        insert("INSERT INTO infra_connection_snapshot_record VALUES (3, 100, 'conn-2', 'sk-B',"
                + " 'ns-1', null, 'DEFAULT_GROUP', 'redis_conn.properties', null, 'prod')");

        List<InfrastructureConnectionConfigCoordinateProjection> rows =
                mapper.selectConfigCoordinatesByConnectionId("conn-1");
        assertEquals(1, rows.size());
        assertEquals("ns-1", rows.get(0).getNamespaceId());
        assertEquals("生产命名空间", rows.get(0).getNamespaceName());
        assertEquals("DEFAULT_GROUP", rows.get(0).getConfigGroup());
        assertEquals("db_conn.properties", rows.get(0).getDataId());
        assertEquals("properties", rows.get(0).getConfigFormat());
        assertEquals("prod", rows.get(0).getEnvironment());
    }

    @Test
    void configCoordinatesReturnEmptyForUnknownConnection() {
        insert("INSERT INTO infra_connection_snapshot VALUES (100, 'v1', 'PUBLISHED', CURRENT_TIMESTAMP)");
        insert("INSERT INTO infra_connection_snapshot_record VALUES (1, 100, 'conn-1', 'sk-A',"
                + " 'ns-1', null, 'DEFAULT_GROUP', 'db_conn.properties', null, 'prod')");
        List<InfrastructureConnectionConfigCoordinateProjection> rows =
                mapper.selectConfigCoordinatesByConnectionId("nobody");
        assertNotNull(rows);
        assertTrue(rows.isEmpty());
    }

    // ── 静态锚点（XML 漂移在常规构建可见，RelatedConnectionsSqlContractTest 同款） ──

    @Test
    void mapperXmlKeepsContractAnchorsForBothReverseLookups() throws IOException {
        String xml;
        try (InputStream input = Resources.getResourceAsStream(MAPPER_RESOURCE)) {
            byte[] bytes = new byte[input.available()];
            int read = input.read(bytes);
            assertTrue(read > 0);
            xml = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        // 端点1：join 键必须是 connection_source_key（=目录 source_key，V14 同域键）
        assertTrue(xml.contains("c.source_key = r.connection_source_key"),
                "同源坐标 join 判据（relatedConnections 镜像）");
        assertTrue(xml.contains("c.active = true"), "只取活跃目录行");
        assertTrue(xml.contains("c.catalog_origin = #{catalogOrigin}"), "origin 隔离下推");
        assertTrue(xml.contains("COALESCE(g.logical_resource_name, g.resource_name) AS display_name"),
                "displayName 从逻辑组表 COALESCE（无组行=null）");
        // 两查询共享的 PUBLISHED 锁代际锚点
        int publishedAnchors = xml.split("s\\.status = 'PUBLISHED'", -1).length - 1;
        assertTrue(publishedAnchors >= 5,
                "PUBLISHED 锁代际条件必须存在于全部既读+新增查询（" + publishedAnchors + " 处）");
        // 参数绑定走预编译占位（不拼串）
        assertTrue(!xml.contains("${"));
        Map<String, String> statements = new HashMap<String, String>();
        statements.put("selectResourceLocationsByConnectionId", "#{connectionId}");
        statements.put("selectConfigCoordinatesByConnectionId", "#{connectionId}");
        for (Map.Entry<String, String> anchor : statements.entrySet()) {
            assertTrue(xml.contains("id=\"" + anchor.getKey() + "\""), anchor.getKey());
        }
    }
}

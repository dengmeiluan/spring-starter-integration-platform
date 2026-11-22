package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-22 波10 R188（兵蚁「relatedConnections SQL 无 PgIT 测试缺口」清尾）——语义级半件：
 * <b>资源→连接反查 SQL 在真 PG 上跑数据</b>。静态契约（XML 锚点）见
 * {@link RelatedConnectionsSqlContractTest}；本类补 H2 覆盖不到的语义
 * （{@code ->>} 是 PG 方言，R168 双库盲区判例）。
 *
 * <p>复用 {@link ResourceSearchPgIT} 的库与凭据（{@code INFRA_PG_SEARCH_TEST_URL/USERNAME/PASSWORD}，
 * PolarDB 兼容库，V1 起即含两快照表）——不另立一套环境变量，同一真库一次配齐。
 * 命名 *IT.java：surefire 默认不含本类，普通 {@code mvn test} 天然不执行；
 * 显式 {@code -Dtest=RelatedConnectionsPgIT} 运行，未设环境变量时三道守卫整类 SKIP。
 *
 * <p>数据隔离：事务内 INSERT 带 {@code pgit-} 前缀的专属行，finally ROLLBACK——
 * 不留数据、不碰既有行；唯一键（snapshot_version / (snapshot_id, connection_id)）
 * 用时间戳后缀避开并行残留。
 */
@Tag("pg-search")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_USERNAME", matches = ".+")
@EnabledIfEnvironmentVariable(named = "INFRA_PG_SEARCH_TEST_PASSWORD", matches = ".+")
class RelatedConnectionsPgIT {

    private static Connection open() throws Exception {
        return DriverManager.getConnection(
                System.getenv("INFRA_PG_SEARCH_TEST_URL"),
                System.getenv("INFRA_PG_SEARCH_TEST_USERNAME"),
                System.getenv("INFRA_PG_SEARCH_TEST_PASSWORD"));
    }

    /**
     * 从生产 mapper XML 提取目标 select 的可执行 SQL（与静态契约测试同源——XML 改了
     * 这里跑的就是新 SQL，不会出现「测试内嵌一份旧 SQL、XML 漂移测不出」的双真相）。
     * foreach 展开为单占位 {@code (?)}：单 key 与多 key 的 IN 语义同构，批量形态由
     * 静态契约的 foreach 锚点钉住。
     */
    private static String mapperSql() throws Exception {
        InputStream in = RelatedConnectionsPgIT.class.getResourceAsStream(
                "/mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml");
        StringBuilder xml = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                xml.append(line).append('\n');
            }
        }
        int start = xml.indexOf("select id=\"selectPublishedConnectionsBySourceKeys\"");
        assertTrue(start >= 0, "mapper 里必须有该 select");
        int from = xml.indexOf(">", start) + 1;
        int end = xml.indexOf("</select>", from);
        String body = xml.substring(from, end);
        body = body.replaceAll("(?s)<foreach.*?</foreach>", "(?)");
        return body.replaceAll("\\s+", " ").trim();
    }

    /** INSERT 一行快照主表，返回生成的 id。 */
    private static long insertSnapshot(Statement st, String versionSuffix, String status)
            throws Exception {
        String version = "pgit-related-" + System.currentTimeMillis() + "-" + versionSuffix;
        st.executeUpdate("INSERT INTO infra_connection_snapshot "
                + "(snapshot_version, status, record_count, warnings_json, options_json, "
                + "last_attempt_at, last_success_at, published_at, superseded_at) VALUES ('"
                + version + "', '" + status + "', 1, '{}'::jsonb, '{}'::jsonb, "
                + "now(), now(), now(), now())");
        ResultSet rs = st.executeQuery(
                "SELECT id FROM infra_connection_snapshot WHERE snapshot_version = '"
                        + version + "'");
        assertTrue(rs.next());
        return rs.getLong(1);
    }

    private static void insertRecord(Statement st, long snapshotId, String connectionId,
                                     String sourceKey, String instanceName, String dataId,
                                     String recordJson) throws Exception {
        st.executeUpdate("INSERT INTO infra_connection_snapshot_record "
                + "(snapshot_id, connection_id, connection_source_key, product_type, category, "
                + "parse_status, instance_name, data_id, provider_type, record_json) VALUES ("
                + snapshotId + ", '" + connectionId + "', '" + sourceKey + "', 'MYSQL', 'DB', "
                + "'OK', " + (instanceName == null ? "NULL" : "'" + instanceName + "'") + ", "
                + (dataId == null ? "NULL" : "'" + dataId + "'") + ", 'mysql', "
                + "'" + recordJson + "'::jsonb)");
    }

    /** 执行反查 SQL（单 sourceKey），返回 connection_id → connection_name 的有序投影。 */
    private static Map<String, String> queryBySourceKey(Connection conn, String sql,
                                                        String sourceKey) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sourceKey);
            ResultSet rs = ps.executeQuery();
            Map<String, String> rows = new LinkedHashMap<String, String>();
            while (rs.next()) {
                rows.put(rs.getString("connection_id"), rs.getString("connection_name"));
            }
            return rows;
        }
    }

    /** 锁代际语义：只读 PUBLISHED 代的行；SUPERSEDED 代里同名连接的旧源坐标不可见。 */
    @Test
    void publishedGenerationOnly_supersededSourceCoordinatesInvisible() throws Exception {
        String sql = mapperSql();
        try (Connection conn = open()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                long superseded = insertSnapshot(st, "sup", "SUPERSEDED");
                long published = insertSnapshot(st, "pub", "PUBLISHED");
                // 同一连接 conn-dup 跨两代：旧代源坐标 pgit-wrong-src、新代 pgit-right-src
                insertRecord(st, superseded, "conn-dup", "pgit-wrong-src",
                        "old-name", null, "{\"displayName\": \"旧代名\"}");
                insertRecord(st, published, "conn-dup", "pgit-right-src",
                        "new-name", null, "{\"displayName\": \"新代名\"}");

                Map<String, String> current = queryBySourceKey(conn, sql, "pgit-right-src");
                assertEquals(1, current.size(), "PUBLISHED 代命中一行");
                assertEquals("新代名", current.get("conn-dup"),
                        "name 从 record_json.displayName 提升（PG 方言 ->>，H2 测不到）");

                assertTrue(queryBySourceKey(conn, sql, "pgit-wrong-src").isEmpty(),
                        "SUPERSEDED 代的源坐标反查不到——不锁 PUBLISHED 会读到旧坐标"
                                + "（这正是 join 的存在理由）");
            } finally {
                conn.rollback();
            }
        }
    }

    /** name 提升与回退：displayName 缺席/坏形状时回退强类型列（instance_name → data_id）。 */
    @Test
    void displayNameLiftAndStrongColumnFallback() throws Exception {
        String sql = mapperSql();
        try (Connection conn = open()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                long published = insertSnapshot(st, "fb", "PUBLISHED");
                insertRecord(st, published, "conn-no-display", "pgit-fb-1",
                        "strong-name", "data-x", "{\"other\": 1}");
                insertRecord(st, published, "conn-empty", "pgit-fb-2",
                        null, "data-y", "{}");

                assertEquals("strong-name",
                        queryBySourceKey(conn, sql, "pgit-fb-1").get("conn-no-display"),
                        "record_json 无 displayName 键 → 回退 instance_name");
                assertEquals("data-y",
                        queryBySourceKey(conn, sql, "pgit-fb-2").get("conn-empty"),
                        "instance_name 也空 → 回退 data_id——name 尽量不空");
            } finally {
                conn.rollback();
            }
        }
    }

    /** 一个 source 对应多条连接（V14 判例）：全部返回、按 connection_id 稳定排序。 */
    @Test
    void multipleConnectionsForOneSourceAllReturnedInStableOrder() throws Exception {
        String sql = mapperSql();
        try (Connection conn = open()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                long published = insertSnapshot(st, "multi", "PUBLISHED");
                insertRecord(st, published, "conn-b", "pgit-multi",
                        "名-b", null, "{\"displayName\": \"名-b\"}");
                insertRecord(st, published, "conn-a", "pgit-multi",
                        "名-a", null, "{\"displayName\": \"名-a\"}");
                insertRecord(st, published, "conn-c", "pgit-multi",
                        "名-c", null, "{\"displayName\": \"名-c\"}");

                List<String> ids = new ArrayList<String>(
                        queryBySourceKey(conn, sql, "pgit-multi").keySet());
                assertEquals(3, ids.size(), "一个 source 的多条连接全部返回");
                assertEquals("conn-a, conn-b, conn-c", ids.stream()
                        .collect(Collectors.joining(", ")), "按 connection_id 升序稳定输出");
                assertFalse(ids.isEmpty());
            } finally {
                conn.rollback();
            }
        }
    }
}

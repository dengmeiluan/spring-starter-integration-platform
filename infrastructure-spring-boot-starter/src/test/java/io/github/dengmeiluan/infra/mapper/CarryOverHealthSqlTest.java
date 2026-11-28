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
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code updateRecordHealth} 的真实 MyBatis 执行门禁（2026-11-28）。
 *
 * <p>与「手写一份等价 SQL 再跑」不同：这里用**仓库里的 mapper XML 原文**构建
 * MappedStatement，再通过 mapper 接口调用——测的是产品自身，参数名写错、列名拼错
 * 都会在这里炸出来。</p>
 *
 * <p>为何只测这一条：carryOver 用的是 `UPDATE ... FROM`，H2 1.4 不支持该语法；
 * 它已在生产 PG 上长期运行，语法风险低。新增的 {@code updateRecordHealth} 是
 * 本次修复的落点，必须真跑一次。</p>
 */
class CarryOverHealthSqlTest {

    private static final String XML = "mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml";

    @Test
    void updateRecordHealthExecutesThroughRealMapperXml() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:carryover_health;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS infra_connection_snapshot_record ("
                    + "snapshot_id BIGINT, connection_id VARCHAR(128), "
                    + "health_state VARCHAR(16), health_reason_code VARCHAR(64), "
                    + "health_reason_text VARCHAR(512), health_next_action VARCHAR(32), "
                    + "PRIMARY KEY (snapshot_id, connection_id))");
            st.execute("DELETE FROM infra_connection_snapshot_record");
            st.execute("INSERT INTO infra_connection_snapshot_record VALUES "
                    + "(2, 'conn-1', 'UNKNOWN', 'VERIFICATION_NOT_APPLICABLE', '不适用', 'RUN_VERIFY')");
            st.execute("INSERT INTO infra_connection_snapshot_record VALUES "
                    + "(2, 'conn-2', 'HEALTHY', NULL, NULL, 'NONE')");
            st.execute("INSERT INTO infra_connection_snapshot_record VALUES "
                    + "(1, 'conn-1', 'HEALTHY', NULL, NULL, 'NONE')");
        }

        Configuration configuration = new Configuration(
                new Environment("h2", new JdbcTransactionFactory(), ds));
        try (InputStream input = Resources.getResourceAsStream(XML)) {
            new XMLMapperBuilder(input, configuration, XML, configuration.getSqlFragments())
                    .parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(true)) {
            InfrastructureConnectionSnapshotMapper mapper =
                    session.getMapper(InfrastructureConnectionSnapshotMapper.class);
            int updated = mapper.updateRecordHealth(2L, "conn-1",
                    "DEGRADED", "AUTH_PERMISSION_LIMITED", "目标可连接但查询权限受限", "RETRY_VERIFY");
            assertEquals(1, updated, "应恰好命中一行");
        }

        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT health_state, health_reason_code FROM infra_connection_snapshot_record "
                             + "WHERE snapshot_id = 2 AND connection_id = 'conn-1'")) {
            rs.next();
            assertEquals("DEGRADED", rs.getString(1));
            assertEquals("AUTH_PERMISSION_LIMITED", rs.getString(2),
                    "重算后不得再出现「连通=权限受限、健康=不适用验证」");
        }
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM infra_connection_snapshot_record "
                     + "WHERE health_state IN ('UNKNOWN','HEALTHY')")) {
            rs.next();
            assertEquals(2, rs.getInt(1), "只应更新指定那一行");
        }
    }
}

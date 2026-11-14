package io.github.dengmeiluan.infra.schema;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V8（PG）/ V5（MySQL）连接健康派生列迁移的契约测试。
 * 直接读取 classpath 上的迁移脚本文本做断言——迁移无法在单测里真连库执行，
 * 文本契约是这一层唯一可自动化的守卫。
 */
class ConnectionHealthMigrationTest {

    /** Java 8 无 InputStream#readAllBytes，手工缓冲读取。 */
    private String read(String path) throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "缺少迁移文件：" + path);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int len;
            while ((len = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, len);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void postgresMigrationAddsAllFourHealthColumns() throws IOException {
        String sql = read("infra-schema-pg/V8__connection_health.sql").toLowerCase(Locale.ROOT);

        for (String column : new String[] {"health_state", "health_reason_code", "health_reason_text", "health_next_action"}) {
            assertTrue(sql.contains(column), "PG 迁移缺列：" + column);
        }
        assertTrue(sql.contains("add column if not exists"), "PG 迁移必须幂等");
        assertTrue(sql.contains("idx_infra_connection_record_health"), "PG 迁移缺健康筛选索引");
    }

    @Test
    void mysqlMigrationAddsAllFourHealthColumnsIdempotently() throws IOException {
        String sql = read("infra-schema/V5__connection_health.sql").toLowerCase(Locale.ROOT);

        for (String column : new String[] {"health_state", "health_reason_code", "health_reason_text", "health_next_action"}) {
            assertTrue(sql.contains(column), "MySQL 迁移缺列：" + column);
        }
        assertTrue(sql.contains("information_schema.columns"),
                "MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，必须走 information_schema 判存");
    }

    @Test
    void postgresHealthStateCheckCoversExactlyTheFourStates() throws IOException {
        String sql = read("infra-schema-pg/V8__connection_health.sql");

        assertTrue(sql.contains("chk_infra_connection_record_health_state"), "缺 health_state 取值域约束");
        for (String state : new String[] {"HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"}) {
            assertTrue(sql.contains("'" + state + "'"), "取值域约束缺：" + state);
        }
    }

    /**
     * 守卫 InfrastructureSchemaScriptRunner 的切分契约：语句按「行尾分号」切分。
     * 存储过程 / DO 块内部含分号，必须压成单行，否则会被切成半截语句执行失败。
     * 这是 V4 已踩过的坑（见其文件头注释），此处对新迁移做机械守卫。
     */
    @Test
    void proceduralBlocksStayOnSingleLineForLineTerminatedSplitter() throws IOException {
        assertSingleLineProcedures("infra-schema/V5__connection_health.sql");
        assertSingleLineProcedures("infra-schema-pg/V8__connection_health.sql");
        // V15：把同四列补到检索投影表（Task 8 改读投影时漏掉了它们）。同款 DO 块，同款约束。
        assertSingleLineProcedures("infra-schema-pg/V15__connection_search_doc_health.sql");
    }

    /**
     * V15 把健康四列补到<b>投影表</b>上。V8 只加在 {@code infra_connection_snapshot_record}
     * 上、对 {@code infra_connection_search_doc} 零引用，而 list/refresh 自 Task 8 起
     * 只读投影表——健康五字段因此在列表接口上恒为 null。本断言锁住「V8 管记录表、
     * V15 管投影表」这个分工，防止有人把两者合并或改错表名。
     *
     * <p>列名与列宽必须与 V8 逐字一致：投影是记录表的镜子，两侧列宽不一致会让
     * 长文案在投影侧被静默截断。</p>
     */
    @Test
    void postgresProjectionMigrationMirrorsTheRecordTableHealthColumns() throws IOException {
        String v8 = read("infra-schema-pg/V8__connection_health.sql")
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String v15 = read("infra-schema-pg/V15__connection_search_doc_health.sql")
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");

        assertTrue(v15.contains("alter table infra_connection_search_doc"),
                "V15 改的必须是投影表——记录表 V8 已经加过了");
        assertTrue(!v8.contains("infra_connection_search_doc"),
                "V8 现在碰投影表了？那两条迁移的分工被改动过，请重新审视本断言");

        for (String declaration : new String[] {
                "health_state varchar(16) null",
                "health_reason_code varchar(64) null",
                "health_reason_text varchar(512) null",
                "health_next_action varchar(32) null"}) {
            assertTrue(v8.contains(declaration),
                    "V8 里找不到该列声明，两侧列宽口径已分岔：" + declaration);
            assertTrue(v15.contains(declaration),
                    "V15 的列声明与 V8 不逐字一致（列宽不一致会让长文案在投影侧静默截断）："
                            + declaration);
        }
    }

    private void assertSingleLineProcedures(String path) throws IOException {
        String sql = read(path);
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            String upper = trimmed.toUpperCase(Locale.ROOT);
            if (upper.startsWith("CREATE PROCEDURE") || upper.startsWith("DO ")) {
                assertTrue(trimmed.endsWith(";"),
                        path + " 的过程/DO 块必须压成单行并以分号收尾（行尾分号切分器要求）：" + trimmed);
            }
            assertTrue(!upper.startsWith("DELIMITER"),
                    path + " 不得使用 DELIMITER —— 它是 mysql 客户端指令，JDBC 不识别");
        }
    }
}

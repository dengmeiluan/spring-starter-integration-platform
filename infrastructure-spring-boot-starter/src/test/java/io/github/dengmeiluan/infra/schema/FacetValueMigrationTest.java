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
 * V9（PG）/ V6（MySQL）facet 值域物化表迁移的契约测试。
 * 断言方式与 {@code ConnectionHealthMigrationTest} 同构：迁移无法在单测里真连库执行，
 * 文本契约是这一层唯一可自动化的守卫。这里同时承担
 * {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言，
 * 把两个新增迁移纳入「行尾分号切分器」守卫的覆盖。
 */
class FacetValueMigrationTest {

    private static final String PG = "infra-schema-pg/V9__facet_value.sql";
    private static final String MYSQL = "infra-schema/V6__facet_value.sql";
    /** 大小写规范化列迁移（label_lower / value_lower + 索引）。 */
    private static final String PG_LOWER = "infra-schema-pg/V10__facet_value_normalized_lower.sql";
    private static final String MYSQL_LOWER = "infra-schema/V7__facet_value_normalized_lower.sql";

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
    void postgresMigrationCreatesFacetTableIdempotently() throws IOException {
        String sql = read(PG).toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("create table if not exists infra_facet_value"), "PG 迁移必须幂等建表");
        assertTrue(sql.contains("uk_infra_facet_value"), "PG 迁移缺同快照唯一键");
        assertTrue(sql.contains("idx_infra_facet_value_label"), "PG 迁移缺 label 前缀检索索引");
        assertTrue(sql.contains("idx_infra_facet_value_value"), "PG 迁移缺原值前缀检索索引");
        assertTrue(sql.contains("create index if not exists"), "PG 索引必须幂等");
    }

    @Test
    void mysqlMigrationCreatesFacetTableIdempotently() throws IOException {
        String sql = read(MYSQL).toLowerCase(Locale.ROOT);

        assertTrue(sql.contains("create table if not exists infra_facet_value"), "MySQL 迁移必须幂等建表");
        assertTrue(sql.contains("uk_infra_facet_value"), "MySQL 迁移缺同快照唯一键");
        assertTrue(sql.contains("idx_infra_facet_value_label"), "MySQL 迁移缺 label 检索索引");
        assertTrue(sql.contains("idx_infra_facet_value_value"), "MySQL 迁移缺原值检索索引");
    }

    /**
     * 双方言列口径必须逐字一致——列名漂移会让 Mapper 的静态 SQL 在另一方言上运行时炸。
     * 用「列名 + 类型」形态断言，避免 value/count 这类词被 VALUES/COUNT( 误命中。
     */
    @Test
    void bothDialectsDeclareTheSameColumnsWithTheSameTypes() throws IOException {
        String pg = normalize(read(PG));
        String mysql = normalize(read(MYSQL));
        for (String declaration : new String[] {
                "snapshot_version varchar(80) not null",
                "dimension varchar(32) not null",
                "value varchar(256) not null",
                "label varchar(256) not null",
                "count bigint not null"}) {
            assertTrue(pg.contains(declaration), "PG 缺列声明：" + declaration);
            assertTrue(mysql.contains(declaration), "MySQL 缺列声明：" + declaration);
        }
        assertTrue(pg.contains("update_time timestamp(3) not null"), "PG 缺 update_time");
        assertTrue(mysql.contains("update_time timestamp(3) not null"), "MySQL 缺 update_time");
    }

    /** 文件头必须有中文说明块，说明动机与双方言差异（对齐 V7 惯例）。 */
    @Test
    void bothDialectsCarryChineseHeaderBlock() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            String sql = read(path);
            assertTrue(sql.startsWith("-- ==="), path + " 缺 -- === 包裹的文件头说明块");
            assertTrue(sql.contains("敲值不敲 key"), path + " 文件头缺动机说明");
        }
    }

    /**
     * 守卫 InfrastructureSchemaScriptRunner 的切分契约：语句按「行尾分号」切分。
     * 存储过程 / DO 块内部含分号，必须压成单行，否则会被切成半截语句执行失败。
     * 与 ConnectionHealthMigrationTest 同款断言，覆盖本任务新增的两个迁移。
     */
    @Test
    void proceduralBlocksStayOnSingleLineForLineTerminatedSplitter() throws IOException {
        assertSingleLineProcedures(PG);
        assertSingleLineProcedures(MYSQL);
        // V10/V7 纳入同款守卫：V7 的列判存用了 V4 惯例的存储过程，必须单行收尾。
        assertSingleLineProcedures(PG_LOWER);
        assertSingleLineProcedures(MYSQL_LOWER);
    }

    /**
     * 大小写规范化列（V10/V7）：两列 + 两索引 + 一次性回填，双方言逐字对齐。
     *
     * <p>这两列存在的理由是行为确定性——LIKE 的大小写敏感性取决于宿主库 collation
     * （MySQL 默认 utf8mb4_0900_ai_ci 不敏感、PG 默认敏感），比原列等于让「敲 PROD
     * 能否命中 prod」随部署环境漂移。任何一侧缺列、缺索引或缺回填都会让这个不变量破掉，
     * 故四项都断言。
     */
    @Test
    void bothDialectsAddNormalizedLowerColumnsWithIndexes() throws IOException {
        String pg = normalize(read(PG_LOWER));
        String mysql = normalize(read(MYSQL_LOWER));

        for (String declaration : new String[] {
                "label_lower varchar(256) null",
                "value_lower varchar(256) null"}) {
            assertTrue(pg.contains(declaration), "PG V10 缺列声明：" + declaration);
            assertTrue(mysql.contains(declaration), "MySQL V7 缺列声明：" + declaration);
        }
        for (String index : new String[] {
                "idx_infra_facet_value_label_lower",
                "idx_infra_facet_value_value_lower"}) {
            assertTrue(pg.contains(index), "PG V10 缺索引：" + index);
            assertTrue(mysql.contains(index), "MySQL V7 缺索引：" + index);
        }

        // 幂等：PG 靠 IF NOT EXISTS，MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，
        // 只能靠 information_schema 判存（V4/V5 惯例）。
        assertTrue(pg.contains("add column if not exists"), "PG V10 加列必须幂等");
        assertTrue(pg.contains("create index if not exists"), "PG V10 索引必须幂等");
        assertTrue(mysql.contains("information_schema.columns"), "MySQL V7 加列必须判存后再 ALTER");
        assertTrue(mysql.contains("information_schema.statistics"), "MySQL V7 索引必须判存后再 ALTER");

        // 一次性回填：迁移落地与「下一次快照发布」之间的窗口内，存量行两列全为 NULL，
        // suggest 会一条也搜不到——那是把「大写搜不到」放大成「什么都搜不到」。
        // 回填必须带 IS NULL 判存，否则重复执行会无意义地重写全表。
        for (String path : new String[] {PG_LOWER, MYSQL_LOWER}) {
            String sql = normalize(read(path));
            assertTrue(sql.contains("update infra_facet_value set label_lower = lower(label),"
                            + " value_lower = lower(value) where label_lower is null"
                            + " or value_lower is null"),
                    path + " 缺一次性回填（或回填没带 IS NULL 判存）——"
                            + "缺了会让存量快照在下一次发布前 suggest 全空");
        }
    }

    /** 新迁移同样要有 -- === 文件头说明块，并交代「为什么不靠 collation」。 */
    @Test
    void normalizedLowerMigrationsCarryChineseHeaderBlock() throws IOException {
        for (String path : new String[] {PG_LOWER, MYSQL_LOWER}) {
            String sql = read(path);
            assertTrue(sql.startsWith("-- ==="), path + " 缺 -- === 包裹的文件头说明块");
            assertTrue(sql.contains("collation"),
                    path + " 文件头必须写明动机是消除对宿主 collation 的依赖，"
                            + "否则后人会以为这两列是可以用 LOWER() 替代的冗余");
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
            if (upper.startsWith("CREATE PROCEDURE") || upper.startsWith("DO ") || upper.startsWith("DO$")) {
                assertTrue(trimmed.endsWith(";"),
                        path + " 的过程/DO 块必须压成单行并以分号收尾（行尾分号切分器要求）：" + trimmed);
            }
            assertTrue(!upper.startsWith("DELIMITER"),
                    path + " 不得使用 DELIMITER —— 它是 mysql 客户端指令，JDBC 不识别");
        }
    }

    /** 折叠空白并转小写，让「列名 + 类型」断言不受缩进与换行影响。 */
    private String normalize(String sql) {
        return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}

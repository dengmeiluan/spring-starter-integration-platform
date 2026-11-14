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
 * V11（PG）/ V8（MySQL）统一搜索文档迁移的契约测试（Task 8）。
 * 断言方式与 {@code FacetValueMigrationTest} / {@code ConnectionHealthMigrationTest} 同构：
 * 迁移无法在单测里真连库执行，文本契约是这一层唯一可自动化的守卫。
 * 同时承担 {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言，
 * 把两个新增迁移纳入「行尾分号切分器」守卫的覆盖。
 */
class UnifiedSearchDocMigrationTest {

    private static final String PG = "infra-schema-pg/V11__unified_search_doc.sql";
    private static final String MYSQL = "infra-schema/V8__unified_search_doc.sql";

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
    void bothDialectsCreateTheUnifiedTableIdempotently() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            String sql = normalize(read(path));
            assertTrue(sql.contains("create table if not exists infra_unified_search_doc"),
                    path + " 必须幂等建表");
            assertTrue(sql.contains("uk_infra_unified_search_doc"),
                    path + " 缺 (object_type, object_key) 唯一键——upsert 维护的前提");
        }
    }

    /**
     * 双方言列口径必须逐字一致——列名/长度漂移会让共用的静态 Mapper SQL 在另一方言上
     * 运行时炸（或静默截断）。用「列名 + 类型」形态断言。
     */
    @Test
    void bothDialectsDeclareTheSameColumnsWithTheSameTypes() throws IOException {
        String pg = normalize(read(PG));
        String mysql = normalize(read(MYSQL));
        for (String declaration : new String[] {
                "object_type varchar(24) not null",
                "object_key varchar(256) not null",
                "title varchar(512) not null",
                "subtitle varchar(512) null",
                "search_text text not null",
                "environment varchar(32) null",
                "product_type varchar(64) null",
                "health_state varchar(16) null",
                "update_time timestamp(3) not null"}) {
            assertTrue(pg.contains(declaration), "PG V11 缺列声明：" + declaration);
            assertTrue(mysql.contains(declaration), "MySQL V8 缺列声明：" + declaration);
        }
    }

    /**
     * 三类对象的取值域必须由 DB 约束兜住。这张表的每一行都要被前端按 object_type
     * 决定跳转目标；多出一个未登记的类型，渲染层会得到一条点不开的死条目。
     */
    @Test
    void bothDialectsConstrainObjectTypeToTheThreeKnownKinds() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            String sql = normalize(read(path));
            assertTrue(sql.contains("chk_infra_unified_search_doc_type"),
                    path + " 缺 object_type 取值域 CHECK 约束");
            assertTrue(sql.contains("'connection'") && sql.contains("'resource'")
                            && sql.contains("'platform_link'"),
                    path + " CHECK 未覆盖三类对象");
        }
    }

    /**
     * 全文检索索引：PG 走 pg_search 的 bm25 + pdb.jieba（与 V5 两张 search_doc 同款），
     * MySQL 走 FULLTEXT + ngram。两侧都必须有中文可分词的检索索引——
     * 缺了它「一次输入搜三类对象」这件事就没有底座。
     */
    @Test
    void bothDialectsIndexSearchTextWithAChineseCapableAnalyzer() throws IOException {
        String pg = normalize(read(PG));
        assertTrue(pg.contains("using bm25"), "PG V11 必须用 bm25 索引（与 V5 的两张检索投影同款）");
        assertTrue(pg.contains("pdb.jieba"),
                "PG V11 的 search_text 必须走 jieba 分词——不分词则中文只能整串命中");
        assertTrue(pg.contains("key_field = 'id'"), "PG bm25 索引必须声明 key_field（PolarDB 硬约束）");

        String mysql = normalize(read(MYSQL));
        assertTrue(mysql.contains("fulltext key ft_infra_unified_search_text"),
                "MySQL V8 缺 search_text 全文索引");
        assertTrue(mysql.contains("with parser ngram"),
                "MySQL V8 全文索引必须用 ngram 分词器——默认分词器切不开中文");
    }

    /** 「待处理」分组要能直接筛异常连接，两侧都要有 health_state 索引。 */
    @Test
    void bothDialectsIndexHealthStateForThePendingGroup() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            assertTrue(normalize(read(path)).contains("idx_infra_unified_search_health"),
                    path + " 缺 health_state 索引");
        }
    }

    /**
     * 文件头必须有中文说明块，并逐条写明双方言差异。
     * 本表与 facet 表不同：它由 upsert 维护、会真的 UPDATE 单行，
     * 所以 update_time 自动刷新的方言差异在这里**是可观测的**，必须写出来而非静默降级。
     *
     * <p>断言只看**文件头注释块**（第一条 CREATE 之前），不看整文件——整文件里
     * {@code update_time} / {@code ngram} / {@code bm25} 都作为 DDL 正文出现，
     * 拿整文件断言等于永远为真，是一条没有牙的绿灯。</p>
     */
    @Test
    void bothDialectsCarryChineseHeaderBlockStatingTheDivergences() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            String sql = read(path);
            assertTrue(sql.startsWith("-- ==="), path + " 缺 -- === 包裹的文件头说明块");
            String header = headerBlock(sql);
            assertTrue(header.contains("双方言差异"), path + " 文件头必须列出双方言差异");
            assertTrue(header.contains("update_time"),
                    path + " 文件头必须交代 update_time 自动刷新的方言差异——"
                            + "本表会 UPDATE 单行，该差异可观测，不得静默降级");
            assertTrue(header.contains("bm25") && header.contains("ngram"),
                    path + " 文件头必须交代全文索引机制在两侧不同");
        }
    }

    /**
     * 截取文件开头连续的注释行——第一条非注释非空行起即 DDL 正文，不算「说明」。
     * 不能按「第一个 CREATE 之前」切：文件头注释里就写着「幂等：CREATE TABLE IF NOT EXISTS」，
     * 那样会把说明块自己截掉一半。
     */
    private String headerBlock(String sql) {
        StringBuilder header = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("--")) {
                break;
            }
            header.append(line).append('\n');
        }
        return header.toString();
    }

    /**
     * 守卫 InfrastructureSchemaScriptRunner 的切分契约：语句按「行尾分号」切分。
     * 存储过程 / DO 块内部含分号，必须压成单行，否则会被切成半截语句执行失败。
     */
    @Test
    void proceduralBlocksStayOnSingleLineForLineTerminatedSplitter() throws IOException {
        for (String path : new String[] {PG, MYSQL}) {
            String sql = read(path);
            for (String line : sql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                String upper = trimmed.toUpperCase(Locale.ROOT);
                if (upper.startsWith("CREATE PROCEDURE") || upper.startsWith("DO ")
                        || upper.startsWith("DO$")) {
                    assertTrue(trimmed.endsWith(";"),
                            path + " 的过程/DO 块必须压成单行并以分号收尾（行尾分号切分器要求）：" + trimmed);
                }
                assertTrue(!upper.startsWith("DELIMITER"),
                        path + " 不得使用 DELIMITER —— 它是 mysql 客户端指令，JDBC 不识别");
            }
        }
    }

    /** 折叠空白并转小写，让「列名 + 类型」断言不受缩进与换行影响。 */
    private String normalize(String sql) {
        return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}

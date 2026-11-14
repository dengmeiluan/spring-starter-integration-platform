package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * V5 检索投影迁移结构锁（Task 1 / 规格 D2）：纯 JVM 断言 SQL 脚本结构，不触库。
 * 硬约束（阿里云 PolarDB pg_search）：
 *   key 列必须 UNIQUE 且为 BM25 索引第一列，每表仅一个 BM25 索引；
 *   幂等（CREATE TABLE/INDEX IF NOT EXISTS + 初始化 NOT EXISTS 守卫）；
 *   重建运维脚本只 DROP INDEX、绝不 DROP TABLE。
 */
public class V5MigrationSqlTest {

    private static final String V5_SQL = "src/main/resources/infra-schema-pg/V5__search_doc_projection.sql";
    private static final String REBUILD_SQL = "src/main/resources/infra-rebuild/infra_search_rebuild.sql";

    @Test
    public void v5CreatesBothProjectionTablesIdempotently() throws IOException {
        String sql = read(V5_SQL);
        assertTrue("资源检索投影表必须幂等创建", sql.contains("CREATE TABLE IF NOT EXISTS infra_resource_search_doc"));
        assertTrue("连接检索投影表必须幂等创建", sql.contains("CREATE TABLE IF NOT EXISTS infra_connection_search_doc"));
        assertEquals("每表恰好一个 BM25 索引且 id 为第一列", 2, countOccurrences(sql, "USING bm25 (id,"));
        assertEquals("两个 BM25 索引均以 id 为 key_field", 2, countOccurrences(sql, "WITH (key_field = 'id')"));
    }

    @Test
    public void v5UsesPolarDbTokenizers() throws IOException {
        String sql = read(V5_SQL);
        assertTrue("search_text 必须用 pdb.source_code 分词", sql.contains("::pdb.source_code"));
        assertTrue("name_exact 必须用 pdb.literal 精确匹配", sql.contains("::pdb.literal"));
        assertTrue("alias_text 必须用 pdb.jieba 中文分词", sql.contains("::pdb.jieba"));
    }

    @Test
    public void v5BackfillsFromFactTables() throws IOException {
        String sql = read(V5_SQL);
        assertTrue("资源投影必须从逻辑组聚合表回填", sql.contains("INSERT INTO infra_resource_search_doc")
                && sql.contains("FROM infra_resource_logical_group"));
        assertTrue("连接投影必须从连接快照事实表回填", sql.contains("INSERT INTO infra_connection_search_doc"));
    }

    @Test
    public void rebuildScriptDropsAndRecreatesBm25Only() throws IOException {
        String sql = read(REBUILD_SQL);
        assertTrue(sql.contains("DROP INDEX IF EXISTS idx_res_search_bm25"));
        assertTrue(sql.contains("DROP INDEX IF EXISTS idx_conn_search_bm25"));
        assertTrue("重建必须重建 BM25 索引（id 第一列）", sql.contains("USING bm25 (id,"));
        assertFalse("重建脚本绝不删表", sql.contains("DROP TABLE"));
    }

    /**
     * C1：record_json 回填键必须与快照 codec 的序列化契约逐字一致。
     * Jackson 默认以公有字段名为 JSON 键；若字段带 @JsonProperty 则以注解值为准。
     */
    @Test
    public void backfillKeysMatchSnapshotCodec() throws Exception {
        String sql = read(V5_SQL);
        Class<?> payload = Class.forName(
                "io.github.dengmeiluan.infra.core.InfrastructureConnectionSnapshotCodec$RecordPayload");
        Map<String, String> jsonKeyByFieldName = new LinkedHashMap<>();
        for (Field field : payload.getFields()) {
            JsonProperty annotation = field.getAnnotation(JsonProperty.class);
            jsonKeyByFieldName.put(field.getName(), annotation == null
                    ? field.getName() : annotation.value());
        }
        String proofKey = jsonKeyByFieldName.get("permissionProofStatus");
        String architectureKey = jsonKeyByFieldName.get("architectureType");
        assertNotNull("RecordPayload 必须存在公有字段 permissionProofStatus，实际字段键集："
                + jsonKeyByFieldName, proofKey);
        assertNotNull("RecordPayload 必须存在公有字段 architectureType，实际字段键集："
                + jsonKeyByFieldName, architectureKey);
        assertTrue("credential_status 回填必须用 codec 序列化键 ->> '" + proofKey + "'",
                sql.contains("->> '" + proofKey + "'"));
        assertTrue("architecture 回填必须用 codec 序列化键 ->> '" + architectureKey + "'",
                sql.contains("->> '" + architectureKey + "'"));
        assertFalse("V5 不得使用旧回填键 ->> 'credentialStatus'",
                sql.contains("->> 'credentialStatus'"));
        assertFalse("V5 不得使用旧回填键 ->> 'architecture'",
                sql.contains("->> 'architecture'"));
    }

    /**
     * I1 + M1：连接投影 origin 锁定 'DEFAULT' 字面量（跨 Task 4 约定写入注释）；
     * 多 PUBLISHED 快照防御用 DISTINCT ON 取每连接最新一条事实。
     */
    @Test
    public void connectionBackfillLocksOriginLiteralAndLatestSnapshot() throws IOException {
        String sql = read(V5_SQL);
        // 语句体内无分号，用 [^;]*; 切到语句终结分号（兼容 ORDER BY 结尾，不依赖 ");"）
        Matcher insert = Pattern.compile(
                "INSERT INTO\\s+infra_connection_search_doc[^;]*;").matcher(sql);
        assertTrue("连接投影必须包含回填 INSERT", insert.find());
        String statement = insert.group();
        assertTrue("连接回填 origin 必须锁定 'DEFAULT' 字面量", statement.contains("'DEFAULT'"));
        assertTrue("回填 SELECT 必须显式投影 'DEFAULT' 字面量",
                Pattern.compile("SELECT DISTINCT ON \\(r\\.connection_id\\) 'DEFAULT'")
                        .matcher(statement).find());
        assertTrue("多 PUBLISHED 防御：回填必须 DISTINCT ON (r.connection_id)",
                statement.contains("DISTINCT ON (r.connection_id)"));
        assertTrue("多 PUBLISHED 防御：排序对齐 mapper selectPublishedSnapshot 先例",
                statement.contains("ORDER BY r.connection_id, s.published_at DESC, s.id DESC"));
        assertTrue("origin 字面量的跨任务约定必须写入 V5 注释",
                sql.contains("Task 4 Maintainer 必须使用同一字面量"));
    }

    /**
     * I2：BM25 索引列、回填 INSERT 列清单都必须 ⊆ 对应投影表的列集合（防拼写漂移）；
     * 两段回填 INSERT 均必须携带 NOT EXISTS 幂等守卫。
     */
    @Test
    public void bm25IndexColumnsExistInTableColumns() throws IOException {
        String sql = read(V5_SQL);
        Map<String, Set<String>> tableColumns = new LinkedHashMap<>();
        Matcher table = Pattern.compile(
                "CREATE TABLE IF NOT EXISTS\\s+(\\w+)\\s*\\((.*?)\\);", Pattern.DOTALL).matcher(sql);
        while (table.find()) {
            tableColumns.put(table.group(1), columnNames(table.group(2)));
        }
        assertEquals("V5 必须恰好定义两张投影表", 2, tableColumns.size());

        Matcher index = Pattern.compile(
                "CREATE INDEX IF NOT EXISTS\\s+(\\w+)\\s+ON\\s+(\\w+)\\s+USING bm25 \\((.*?)\\)\\s*WITH",
                Pattern.DOTALL).matcher(sql);
        int bm25Count = 0;
        while (index.find()) {
            bm25Count++;
            Set<String> columns = tableColumns.get(index.group(2));
            assertTrue("BM25 索引必须落在 V5 定义的投影表上：" + index.group(2), columns != null);
            for (String indexColumn : bm25IndexColumns(index.group(3))) {
                assertTrue("BM25 索引列 " + indexColumn + " 必须存在于表 " + index.group(2) + " 的列集合",
                        columns.contains(indexColumn));
            }
        }
        assertEquals("必须恰好两个 BM25 索引参与校验", 2, bm25Count);

        Matcher backfill = Pattern.compile(
                "INSERT INTO\\s+(\\w+)\\s*(\\([^;]*?\\))\\s*SELECT([^;]*);", Pattern.DOTALL).matcher(sql);
        int insertCount = 0;
        while (backfill.find()) {
            insertCount++;
            Set<String> columns = tableColumns.get(backfill.group(1));
            assertTrue("回填目标必须是 V5 定义的投影表：" + backfill.group(1), columns != null);
            for (String insertColumn : bareNames(backfill.group(2))) {
                assertTrue("回填列 " + insertColumn + " 必须存在于表 " + backfill.group(1) + " 的列集合",
                        columns.contains(insertColumn));
            }
            assertTrue("回填语句必须带 NOT EXISTS 幂等守卫",
                    backfill.group(3).contains("NOT EXISTS"));
        }
        assertEquals("必须恰好两段回填 INSERT", 2, insertCount);
    }

    /** 提取 CREATE TABLE 块内的裸列名（排除 PRIMARY/CONSTRAINT/UNIQUE 等表级行）。 */
    private static Set<String> columnNames(String tableBody) {
        Set<String> tableLevelHeads = new HashSet<>(Arrays.asList(
                "PRIMARY", "CONSTRAINT", "UNIQUE", "CHECK", "FOREIGN", "KEY"));
        Set<String> names = new LinkedHashSet<>();
        Matcher head = Pattern.compile("^\\s*([a-zA-Z_][a-zA-Z0-9_]*)").matcher("");
        for (String line : tableBody.split("\\r?\\n")) {
            Matcher lineHead = head.reset(line);
            if (lineHead.find() && !tableLevelHeads.contains(
                    lineHead.group(1).toUpperCase(Locale.ROOT))) {
                names.add(lineHead.group(1));
            }
        }
        return names;
    }

    /** 解析 BM25 索引列：裸列名（id）与转换列（(search_text::pdb.source_code) -> search_text）。 */
    private static Set<String> bm25IndexColumns(String bm25Body) {
        Set<String> names = new LinkedHashSet<>();
        Pattern castColumn = Pattern.compile("^\\(?([a-zA-Z_][a-zA-Z0-9_]*)::");
        Pattern bareColumn = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");
        for (String item : bm25Body.split(",")) {
            String token = item.trim();
            if (token.isEmpty()) {
                continue;
            }
            Matcher cast = castColumn.matcher(token);
            if (cast.find()) {
                names.add(cast.group(1));
            } else if (bareColumn.matcher(token).matches()) {
                names.add(token);
            } else {
                throw new IllegalStateException("无法解析 BM25 索引列项: " + token);
            }
        }
        return names;
    }

    /** 解析 INSERT 列清单 "(a, b, c)"（可跨行）为裸列名集合。 */
    private static Set<String> bareNames(String columnList) {
        Set<String> names = new LinkedHashSet<>();
        for (String item : columnList.replaceAll("[()\\s]", "").split(",")) {
            if (!item.isEmpty()) {
                names.add(item);
            }
        }
        return names;
    }

    private static String read(String relativePath) throws IOException {
        Path path = Paths.get(relativePath);
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int index = 0;
        while ((index = haystack.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}

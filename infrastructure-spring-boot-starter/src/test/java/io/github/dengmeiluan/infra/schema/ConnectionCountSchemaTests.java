package io.github.dengmeiluan.infra.schema;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionResourceCount;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ConnectionCountSchemaTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see ConnectionResourceCountMigrationTest
 * @see ConnectionHealthMigrationTest
 */
@Suite
@SelectClasses({ConnectionCountSchemaTests.ConnectionResourceCountMigrationTest.class, ConnectionCountSchemaTests.ConnectionHealthMigrationTest.class})
public final class ConnectionCountSchemaTests {
    private ConnectionCountSchemaTests() {
    }

    // ──── ConnectionResourceCountMigrationTest ────

    /**
     * V14（PG）「连接→资源关联计数物化」迁移的文本契约（Task 11）。
     *
     * <p><b>只有 PG 一侧</b>：{@code InfrastructureProperties:93-96} 写明默认
     * {@code locations = classpath:infra-schema-pg}，旧的 {@code infra-schema}（MySQL 方言）
     * 「废弃保留，仅供存量 MySQL 库的历史追溯，<b>不再被默认装配执行</b>」。
     * 简报 Files 段列的 {@code infra-schema/V11__connection_resource_count.sql}
     * <b>刻意不创建</b>，并由 {@link #deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable()}
     * 把这条裁定钉在仓库里。</p>
     *
     * <p>断言方式与 {@code SavedViewMigrationTest} / {@code FacetValueMigrationTest} 同构，
     * 并承担 {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言。</p>
     */
    static class ConnectionResourceCountMigrationTest {

        private static final String PG = "infra-schema-pg/V14__connection_resource_count.sql";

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
        void createsTheCountTableIdempotently() throws IOException {
            String sql = body(read(PG));
            assertTrue(sql.contains("create table if not exists infra_connection_resource_count"),
                    "必须幂等建表");
            assertTrue(sql.contains(" resource_count "), "缺 resource_count 列——本表存在的全部理由");
        }

        /**
         * <b>主键必须带 catalog_origin。</b>
         *
         * <p>{@code infra_resource_catalog} 按 {@code catalog_origin}（REAL / E2E）分区——
         * 唯一键是 {@code (catalog_origin, resource_key)}、索引是 {@code (catalog_origin, source_key)}。
         * 计数表若只按 {@code connection_source_key} 建主键（简报原文如此），
         * E2E 夹具扫出来的资源会和 REAL 的资源<b>合并计数</b>：
         * 用户在生产控制台看到的「归属资源 38 项」里混着测试夹具，
         * 且两个 origin 的重算会互相覆盖对方的值。</p>
         */
        @Test
        void primaryKeyIsScopedByCatalogOriginSoRealAndE2eCountsCannotMerge() throws IOException {
            String sql = body(read(PG));
            assertTrue(sql.contains("primary key (catalog_origin, connection_source_key)"),
                    "主键必须是 (catalog_origin, connection_source_key)——"
                            + "只按 source_key 建主键会让 E2E 夹具与 REAL 资源合并计数、互相覆盖");
        }

        /**
         * 存量回填必须真的从事实表聚合，且必须幂等。
         *
         * <p>没有回填时，迁移落地到「下一次资源扫描」之间整张表是空的，
         * 抽屉一律显示「0 项」——那不是「还没算出来」，是<b>错的数字</b>，
         * 比不显示更坏（Task 7c 记过同款窗口）。</p>
         */
        @Test
        void backfillsFromCatalogIdempotently() throws IOException {
            String sql = body(read(PG));
            assertTrue(sql.contains("insert into infra_connection_resource_count"), "缺回填语句");
            assertTrue(sql.contains("from infra_resource_catalog"), "必须从 catalog 事实表回填存量");
            assertTrue(sql.contains("group by catalog_origin, source_key"),
                    "回填必须按 (catalog_origin, source_key) 聚合——漏掉 origin 会跨 origin 合并");
            assertTrue(sql.contains("on conflict"), "回填必须幂等（迁移可能被重复执行）");
            assertTrue(sql.contains("where active = true") || sql.contains("and active = true"),
                    "只数 active 资源——已下线的资源不该出现在「归属资源 N 项」里");
        }

        /**
         * 实体字段与列声明<b>机械比对</b>，不硬编码列清单。
         * 加了字段忘了加列，第一次写入才炸；加了列没加字段，那列永远是默认值。
         *
         * <p>{@code mapUnderscoreToCamelCase} 在本模块<b>未开启</b>
         * （{@code InfrastructureMyBatisConfig}），mapper 必须显式 resultMap；
         * 但字段名与列名的 camel/snake 对应关系本身仍成立。</p>
         */
        @Test
        void everyEntityFieldHasAColumnDeclaredInTheMigration() throws IOException {
            String sql = body(read(PG));
            for (Field field : InfrastructureConnectionResourceCount.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String column = snakeCase(field.getName());
                assertTrue(sql.contains(" " + column + " "),
                        "实体字段 " + field.getName() + " 在 V14 里没有对应列 " + column);
            }
        }

        /**
         * <b>不该有额外索引。</b>主键 {@code (catalog_origin, connection_source_key)}
         * 已覆盖两条读形状：重算侧按 origin+key upsert，读侧按 origin + key 集合 IN 查。
         * 再建索引是同一前缀的重复索引，零读收益、每写多维护一棵树。
         */
        @Test
        void indexSetIsExactlyThePrimaryKeyBecauseItCoversBothReadShapes() throws IOException {
            assertTrue(!body(read(PG)).contains("create index"),
                    "新增了独立索引。主键 (catalog_origin, connection_source_key) 已覆盖"
                            + "「按 origin+key upsert」与「按 origin + key 集合 IN 查」两条读形状；"
                            + "新读形状请先说明。");
        }

        /** 文件头必须有 -- === 包裹的中文说明块，并写明本任务定下的口径。 */
        @Test
        void carriesChineseHeaderBlockStatingTheDecisions() throws IOException {
            String sql = read(PG);
            assertTrue(sql.startsWith("-- ==="), "缺 -- === 包裹的文件头说明块");
            String header = headerBlock(sql);
            assertTrue(header.contains("PG"), "文件头必须说明本迁移只写 PG 一侧");
            assertTrue(header.contains("catalog_origin"), "文件头必须交代为什么主键带 catalog_origin");
            assertTrue(header.contains("update_time"),
                    "文件头必须写明 PG 无 ON UPDATE 自动刷新、写侧须显式赋值 update_time");
            assertTrue(header.contains("行级"),
                    "文件头必须写明本表是「全量计数」、不含资源侧行级授权裁剪——"
                            + "读侧据此决定给谁看");
        }

        /**
         * 只写 PG 一侧的裁定必须在仓库里可验证，而不是只写在报告里。
         * 简报 Files 段点名要建 {@code infra-schema/V11__connection_resource_count.sql}，
         * 这条断言就是拒绝它的凭据。
         */
        @Test
        void deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable() {
            for (int version = 9; version <= 14; version++) {
                assertMigrationAbsent("infra-schema/V" + version + "__connection_resource_count.sql");
            }
        }

        private void assertMigrationAbsent(String path) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
                assertTrue(in == null, "废弃的 MySQL 方言目录不应新增迁移（裁定：Task 9 起只写 PG 一侧）："
                        + path);
            } catch (IOException ignored) {
                // 关闭失败不影响断言语义
            }
        }

        /**
         * 守卫 InfrastructureSchemaScriptRunner 的切分契约：语句按「行尾分号」切分。
         * 存储过程 / DO 块内部含分号，必须压成单行，否则会被切成半截语句、应用启动即失败。
         */
        @Test
        void proceduralBlocksStayOnSingleLineForLineTerminatedSplitter() throws IOException {
            String sql = read(PG);
            for (String line : sql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                String upper = trimmed.toUpperCase(Locale.ROOT);
                if (upper.startsWith("CREATE PROCEDURE") || upper.startsWith("DO ")
                        || upper.startsWith("DO$")) {
                    assertTrue(trimmed.endsWith(";"),
                            PG + " 的过程/DO 块必须压成单行并以分号收尾（行尾分号切分器要求）：" + trimmed);
                }
                assertTrue(!upper.startsWith("DELIMITER"),
                        PG + " 不得使用 DELIMITER —— 它是 mysql 客户端指令，JDBC 不识别");
            }
        }

        /**
         * 截取文件开头连续的注释行——第一条非注释非空行起即 DDL 正文。
         * 不能按「第一个 CREATE 之前」切：文件头注释里就写着「幂等：CREATE TABLE IF NOT EXISTS」，
         * 那样会把说明块自己截掉一半（Task 8 踩过一次）。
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

        /** connectionSourceKey -> connection_source_key。 */
        private String snakeCase(String fieldName) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < fieldName.length(); i++) {
                char c = fieldName.charAt(i);
                if (Character.isUpperCase(c)) {
                    out.append('_').append(Character.toLowerCase(c));
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        /** 折叠空白并转小写，让「列名 + 类型」断言不受缩进与换行影响。 */
        private String normalize(String sql) {
            return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }

        /**
         * <b>只保留 DDL 正文，注释一律剔除</b>——所有「有没有这个列 / 有没有这个索引」的断言
         * 都必须走这里。
         *
         * <p>Task 8 记过一次同类教训：对整个文件断言 {@code contains("update_time")}，
         * 而列声明本身就含这个词，断言永远为真。本文件头把 {@code catalog_origin}、
         * {@code resource_count}、{@code update_time} 都写进了说明块，
         * 拿全文做断言的话正向断言会在注释上命中（列删了也照样绿），
         * 反向断言（如「不许建索引」）则会被注释里的解释直接判红。</p>
         */
        private String body(String sql) {
            StringBuilder ddl = new StringBuilder(" ");
            for (String line : sql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                ddl.append(line).append('\n');
            }
            return normalize(ddl.toString()) + " ";
        }
    }


    // ──── ConnectionHealthMigrationTest ────

    /**
     * V8（PG）/ V5（MySQL）连接健康派生列迁移的契约测试。
     * 直接读取 classpath 上的迁移脚本文本做断言——迁移无法在单测里真连库执行，
     * 文本契约是这一层唯一可自动化的守卫。
     */
    static class ConnectionHealthMigrationTest {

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

}

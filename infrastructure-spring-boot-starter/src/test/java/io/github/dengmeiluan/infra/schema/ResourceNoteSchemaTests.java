package io.github.dengmeiluan.infra.schema;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.entity.InfrastructureResourceNote;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceNoteMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ResourceNoteSchemaTests 域套件容器（V21 infra_resource_note）：成员为两个静态
 * 嵌套类，容器经 @SelectClasses 显式选中、surefire 独立发现（SavedViewSchemaTests
 * 同款形态）。
 * <ul>
 *   <li>{@link ResourceNoteSqlExecutionTest}：V21 在 H2 MODE=PostgreSQL 下的真执行
 *       （幂等重启语义）+ mapper 正本 SQL 的真 MyBatis 执行；</li>
 *   <li>{@link ResourceNoteMigrationTest}：迁移文本契约（DDL-only、只有 PG 一侧、
 *       列形态）。</li>
 * </ul>
 */
@Suite
@SelectClasses({ResourceNoteSchemaTests.ResourceNoteSqlExecutionTest.class,
        ResourceNoteSchemaTests.ResourceNoteMigrationTest.class})
public final class ResourceNoteSchemaTests {
    private ResourceNoteSchemaTests() {
    }

    // ──── ResourceNoteSqlExecutionTest ────

    /**
     * V21「资源标注」迁移的<b>真执行</b>测试（SavedViewSqlExecutionTest 同款设施与
     * 拆分策略）：
     *
     * <p><b>幂等在重启语义下验证</b>：InfrastructureSchemaScriptRunner 每次启动重跑
     * 全部 V*.sql 且任一语句失败即抛启动异常，所以「连续应用两次、第二次零失败」是
     * 第二次启动能不能起来的全部答案。</p>
     *
     * <h3>🔴 H2 盲区（与 SavedView 同墙）</h3>
     * <p>H2 只认 {@code ON CONFLICT DO NOTHING}，带列清单的 {@code DO UPDATE} 报
     * {@code Syntax error ... expected "DO"}。因此 {@code upsert} 正本 SQL 无法在
     * H2 执行，拆成两个半程：主键冲突（裸 INSERT 真撞 PK）+ 冲突分支语义
     * （独立 UPDATE 验证覆盖 + updated_at 前进）。正本文本由
     * {@code xmlKeepsTheShapeThisTestExercises} 防漂移；真库冒烟记账。</p>
     */
    static class ResourceNoteSqlExecutionTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V21__resource_note.sql";

        /** mapper 正本 XML：mapper 段用例跑的是它，不是手抄的等价 SQL。 */
        private static final String MAPPER_XML =
                "mapper/infrastructure/InfrastructureResourceNoteMapper.xml";

        /** V21 全文在 H2 MODE=PostgreSQL 下逐字原样跑通（与 V13 同为纯 DDL+COMMENT）。 */
        private static final String[] EXPECTED_SKIPS = {};

        private static final String INSERT =
                "INSERT INTO infra_resource_note (resource_key, owner_name, note, updated_by)"
                        + " VALUES (?, ?, ?, ?)";

        private static final String GET_BY_KEY =
                "SELECT resource_key, owner_name, note, updated_by, updated_at"
                        + " FROM infra_resource_note WHERE resource_key = ?";

        /**
         * upsert 冲突半程的 H2 可执行替身（SavedView#CONFLICT_UPDATE_HALF 同款裁定）：
         * EXCLUDED 由绑定参数扮演，updated_at 显式写 CURRENT_TIMESTAMP(3) 与正本逐字相同。
         */
        private static final String CONFLICT_UPDATE_HALF =
                "UPDATE infra_resource_note SET owner_name = ?, note = ?, updated_by = ?,"
                        + " updated_at = CURRENT_TIMESTAMP(3) WHERE resource_key = ?";

        @Test
        void migrationActuallyRunsOnH2PostgresModeAndSurvivesRestart() throws Exception {
            try (Connection conn = h2("resource_note_pg")) {
                List<String> firstPass = applyScript(conn, read(PG_SCRIPT));
                for (String skip : firstPass) {
                    assertTrue(isExpectedSkip(skip),
                            "出现了预期外的、H2 无法执行的 V21 语句，请人工确认：" + skip);
                }
                assertTrue(tableExists(conn), PG_SCRIPT
                        + " 未能在 H2 MODE=PostgreSQL 下建出 infra_resource_note");

                // 重启语义：第二次全量重跑必须零失败（IF NOT EXISTS 幂等）
                List<String> secondPass = applyScript(conn, read(PG_SCRIPT));
                assertTrue(secondPass.isEmpty(),
                        "V21 第二次执行出现失败语句（runner 语义=第二次启动直接失败）："
                                + secondPass);

                // 幂等不漂移终态：写入-读回往返仍工作
                insert(conn, key("a"), "张三", "交易核心 topic", "op-1");
                try (PreparedStatement ps = conn.prepareStatement(GET_BY_KEY)) {
                    ps.setString(1, key("a"));
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next(), "刚写入的标注读不回来");
                        assertEquals("张三", rs.getString("owner_name"));
                        assertEquals("交易核心 topic", rs.getString("note"));
                    }
                }
            }
        }

        /** 主键粒度：一资源一行——同 resource_key 的裸 INSERT 必须被 PK 拒绝。 */
        @Test
        void primaryKeyRejectsSecondRowForSameResource() throws Exception {
            try (Connection conn = h2("resource_note_pk")) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, key("a"), "张三", null, "op-1");
                SQLException rejection = null;
                try {
                    insert(conn, key("a"), "李四", "重复行", "op-2");
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection, "主键没拦住同一资源的第二条标注行");
            }
        }

        /**
         * upsert 冲突半程：覆盖语义 =「当前提交的就是这份标注」——owner/note/updated_by
         * 全部落新值，updated_at 真前进（PG 无列级自动刷新，V21 文件头写明）。
         * 墙上时钟不进断言路径（先拨回固定过去时刻再比对）。
         */
        @Test
        void conflictBranchOverwritesRowAndAdvancesUpdatedAt() throws Exception {
            try (Connection conn = h2("resource_note_conflict_half")) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, key("a"), "张三", "旧备注", "op-1");
                Timestamp longAgo = Timestamp.valueOf("2020-01-01 00:00:00.000");
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE infra_resource_note SET updated_at = ? WHERE resource_key = ?")) {
                    ps.setTimestamp(1, longAgo);
                    ps.setString(2, key("a"));
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(CONFLICT_UPDATE_HALF)) {
                    ps.setString(1, "李四");
                    ps.setString(2, "新备注");
                    ps.setString(3, "op-2");
                    ps.setString(4, key("a"));
                    assertEquals(1, ps.executeUpdate(), "冲突半程没有覆盖到那一行");
                }
                try (PreparedStatement ps = conn.prepareStatement(GET_BY_KEY)) {
                    ps.setString(1, key("a"));
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals("李四", rs.getString("owner_name"), "冲突分支没落本次提交的 owner");
                        assertEquals("新备注", rs.getString("note"), "冲突分支没落本次提交的 note");
                        assertEquals("op-2", rs.getString("updated_by"));
                        assertTrue(rs.getTimestamp("updated_at").after(longAgo),
                                "冲突分支没有推进 updated_at——PG 无 ON UPDATE 自动刷新，"
                                        + "upsert 不显式写就永远停在创建时刻");
                    }
                }
            }
        }

        /**
         * mapper 正本（getByKey / getByKeys）经真 MyBatis + V21 表真执行：resultMap
         * 列映射真的生效（刻意不开 mapUnderscoreToCamelCase，与生产一致——开着它，
         * 「resultMap 漏列」这个失效模式就在测试里消失）。未标注键 getByKey=null、
         * getByKeys 只回命中行。
         */
        @Test
        void mapperReadsRoundTripThroughRealMyBatis() throws Exception {
            JdbcDataSource ds = h2DataSource("resource_note_mapper_read");
            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, key("a"), "张三", "备注A", "op-1");
                insert(conn, key("b"), null, "备注B", "op-2");
            }
            try (SqlSession session = mybatis(ds).openSession(true)) {
                InfrastructureResourceNoteMapper mapper =
                        session.getMapper(InfrastructureResourceNoteMapper.class);
                InfrastructureResourceNote hit = mapper.getByKey(key("a"));
                assertNotNull(hit, "getByKey 对已标注资源返回 null");
                assertEquals("张三", hit.getOwnerName(), "snake_case 列没映射上（resultMap 漏列）");
                assertEquals("备注A", hit.getNote());
                assertEquals("op-1", hit.getUpdatedBy());
                assertNull(mapper.getByKey(key("missing")),
                        "getByKey 对未标注资源必须返回 null，不是空对象");

                List<InfrastructureResourceNote> rows = mapper.getByKeys(
                        Arrays.asList(key("a"), key("b"), key("missing")));
                assertEquals(2, rows.size(), "getByKeys 应只回命中行（missing 不在结果里）");
                for (InfrastructureResourceNote row : rows) {
                    assertTrue(key("a").equals(row.getResourceKey())
                            || key("b").equals(row.getResourceKey()));
                    assertNotNull(row.getResourceKey(), "resource_key 列没映射上");
                }
            }
        }

        /** upsert 正本在 H2 仍不可执行（ON CONFLICT DO UPDATE）——canary 同 SavedView 判例。 */
        @Test
        void theRealUpsertStillCannotRunOnH2SoTheSplitAboveIsStillNecessary() throws Exception {
            JdbcDataSource ds = h2DataSource("resource_note_upsert_canary");
            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));
                boolean executed = false;
                try (SqlSession session = mybatis(ds).openSession(true)) {
                    session.getMapper(InfrastructureResourceNoteMapper.class)
                            .upsert(row(key("a"), "张三", "备注", "op-1"));
                    executed = true;
                } catch (RuntimeException expected) {
                    String msg = String.valueOf(expected.getMessage());
                    assertTrue(msg.contains("ON CONFLICT") || msg.contains("expected \"DO\""),
                            "upsert 挂了，但不是因为 H2 不认 ON CONFLICT DO UPDATE：" + msg);
                }
                assertFalse(executed,
                        "H2 现在能执行 ON CONFLICT ... DO UPDATE SET 了——请把拆分改回正本并删本用例");
            }
        }

        /**
         * 反向防漂移：XML 正本仍是本类手抄的形状（FacetValueSqlExecutionTest 同款断言）。
         * upsert 正本 H2 跑不了，文本是它唯一的自动化守卫。
         */
        @Test
        void xmlKeepsTheShapeThisTestExercises() throws IOException {
            String xml = read(MAPPER_XML).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (String fragment : new String[] {
                    "on conflict (resource_key) do update set",
                    "owner_name = excluded.owner_name",
                    "note = excluded.note",
                    "updated_by = excluded.updated_by",
                    "updated_at = current_timestamp(3)",
                    "where resource_key = #{resourcekey}",
                    "where resource_key in"}) {
                assertTrue(xml.contains(fragment),
                        "XML 与本类跑的形状已漂移，缺片段：" + fragment);
            }
        }

        // ------------------------------------------------------------------ 工具

        private SqlSessionFactory mybatis(JdbcDataSource ds) throws IOException {
            org.apache.ibatis.session.Configuration cfg =
                    new org.apache.ibatis.session.Configuration(
                            new Environment("h2", new JdbcTransactionFactory(), ds));
            assertTrue(!cfg.isMapUnderscoreToCamelCase(),
                    "本设施刻意保持驼峰映射关闭（与 infrastructureSqlSessionFactory 一致）");
            try (InputStream in = Resources.getResourceAsStream(MAPPER_XML)) {
                new XMLMapperBuilder(in, cfg, MAPPER_XML, cfg.getSqlFragments()).parse();
            }
            return new SqlSessionFactoryBuilder().build(cfg);
        }

        private JdbcDataSource h2DataSource(String db) {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime()
                    + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
            ds.setUser("sa");
            return ds;
        }

        private Connection h2(String db) throws SQLException {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime() + ";MODE=PostgreSQL");
            ds.setUser("sa");
            return ds.getConnection();
        }

        private InfrastructureResourceNote row(String resourceKey, String ownerName,
                                                String note, String updatedBy) {
            InfrastructureResourceNote row = new InfrastructureResourceNote();
            row.setResourceKey(resourceKey);
            row.setOwnerName(ownerName);
            row.setNote(note);
            row.setUpdatedBy(updatedBy);
            return row;
        }

        /** sha256 hex 64 形态的测试键（长度与列宽一致即可，不要求密码学正确）。 */
        private static String key(String seed) {
            StringBuilder sb = new StringBuilder(64);
            for (int i = 0; i < 64; i++) {
                sb.append((char) ('a' + ((seed.charAt(0) + i) % 26)));
            }
            return sb.toString();
        }

        private void insert(Connection conn, String resourceKey, String ownerName,
                            String note, String updatedBy) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(INSERT)) {
                ps.setString(1, resourceKey);
                ps.setString(2, ownerName);
                ps.setString(3, note);
                ps.setString(4, updatedBy);
                assertEquals(1, ps.executeUpdate(), "写入未影响一行");
            }
        }

        private boolean tableExists(Connection conn) {
            try (Statement st = conn.createStatement()) {
                st.execute("select count(1) from infra_resource_note");
                return true;
            } catch (SQLException ex) {
                return false;
            }
        }

        private boolean isExpectedSkip(String skipped) {
            for (String allowed : EXPECTED_SKIPS) {
                if (skipped.contains(allowed)) {
                    return true;
                }
            }
            return false;
        }

        private List<String> applyScript(Connection conn, String script) throws SQLException {
            List<String> skipped = new ArrayList<String>();
            for (String statement : splitOnLineTerminatedSemicolon(script)) {
                try (Statement st = conn.createStatement()) {
                    st.execute(statement);
                } catch (SQLException ex) {
                    if (statement.toLowerCase(Locale.ROOT).startsWith("create table")) {
                        throw ex;
                    }
                    skipped.add(oneLine(statement) + "  -> " + firstLine(ex.getMessage()));
                }
            }
            return skipped;
        }

        private List<String> splitOnLineTerminatedSemicolon(String sql) {
            List<String> statements = new ArrayList<String>();
            StringBuilder current = new StringBuilder();
            for (String line : sql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                boolean ends = trimmed.endsWith(";");
                current.append(line);
                if (ends) {
                    current.setLength(current.length() - (line.length() - line.lastIndexOf(';')));
                    String statement = current.toString().trim();
                    if (!statement.isEmpty()) {
                        statements.add(statement);
                    }
                    current.setLength(0);
                } else {
                    current.append('\n');
                }
            }
            return statements;
        }

        private String oneLine(String statement) {
            String flat = statement.replaceAll("\\s+", " ").trim();
            return flat.length() <= 120 ? flat : flat.substring(0, 120) + "...";
        }

        private String firstLine(String message) {
            if (message == null) {
                return "(no message)";
            }
            int newline = message.indexOf('\n');
            return newline < 0 ? message : message.substring(0, newline);
        }

        private String read(String path) throws IOException {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
                assertNotNull(in, "缺少资源：" + path);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int len;
                while ((len = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, len);
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    // ──── ResourceNoteMigrationTest ────

    /**
     * V21 迁移的文本契约：DDL-only 纯 CREATE（V19 判例红线）、只有 PG 一侧
     * （V13 裁定：MySQL 方言目录废弃保留，不再被默认装配执行）、列形态与实体对齐。
     */
    static class ResourceNoteMigrationTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V21__resource_note.sql";
        private static final String MYSQL_DIR = "infra-schema/";

        @Test
        void pgScriptIsDdlOnlyPureCreateIdempotent() throws IOException {
            String sql = read(PG_SCRIPT);
            String stripped = stripComments(sql).toLowerCase(Locale.ROOT);
            assertTrue(stripped.contains("create table if not exists infra_resource_note"),
                    "V21 必须以 CREATE TABLE IF NOT EXISTS 建表（V19 红线：幂等纯 CREATE）");
            assertFalse(stripped.contains("insert into"),
                    "V19 红线：迁移禁数据回填（INSERT）");
            assertFalse(stripped.contains("update "),
                    "V19 红线：迁移禁数据回填（UPDATE）");
            assertFalse(stripped.contains("alter table"),
                    "V19 红线：迁移禁大表 ALTER 锁");
            assertFalse(stripped.contains("references"),
                    "V21 裁定：不建外键（迁移字典序不保证 catalog 先建；存在性由服务层把关）");
        }

        @Test
        void pgScriptColumnsMatchEntityContract() throws IOException {
            String sql = read(PG_SCRIPT).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (String fragment : new String[] {
                    "resource_key varchar(64) not null",
                    "primary key (resource_key)",
                    "owner_name varchar(128) null",
                    "note varchar(1024) null",
                    "updated_by varchar(128) null",
                    "updated_at timestamp(3) null"}) {
                assertTrue(sql.contains(fragment),
                        "V21 列形态缺片段（实体/校验/列宽三方契约漂移）：" + fragment);
            }
        }

        /**
         * V13 裁定的机械守卫：废弃的 MySQL 目录不得出现本表迁移——给不再被装配执行的
         * 目录新增迁移 = 为一张不存在的表维护第二套 DDL（SavedViewMigrationTest 同款，
         * getResourceAsStream 判存形态）。
         */
        @Test
        void deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable() {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(
                    MYSQL_DIR + "V21__resource_note.sql")) {
                assertTrue(in == null,
                        "废弃的 MySQL 方言目录不应新增迁移（V13 裁定：只写 PG 一侧）");
            } catch (IOException ignored) {
                // 关闭失败不影响断言语义
            }
        }

        private String stripComments(String sql) {
            StringBuilder sb = new StringBuilder();
            for (String line : sql.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                sb.append(line).append('\n');
            }
            return sb.toString();
        }

        private String read(String path) throws IOException {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
                assertNotNull(in, "缺少资源：" + path);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096];
                int len;
                while ((len = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, len);
                }
                return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }
}

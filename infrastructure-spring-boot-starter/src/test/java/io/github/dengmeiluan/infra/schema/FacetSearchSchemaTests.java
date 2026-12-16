package io.github.dengmeiluan.infra.schema;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSearchDocMapper;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionScopeSummaryVO;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.MappedStatement;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * FacetSearchSchemaTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see FacetValueSqlExecutionTest
 * @see FacetValueMigrationTest
 * @see InfrastructureConnectionScopeSummaryPushdownTest
 * @see ConnectionSearchDocHealthLinkGuardTest
 * @see UnifiedSearchDocMigrationTest
 */
@Suite
@SelectClasses({FacetSearchSchemaTests.FacetValueSqlExecutionTest.class, FacetSearchSchemaTests.FacetValueMigrationTest.class, FacetSearchSchemaTests.InfrastructureConnectionScopeSummaryPushdownTest.class, FacetSearchSchemaTests.ConnectionSearchDocHealthLinkGuardTest.class, FacetSearchSchemaTests.UnifiedSearchDocMigrationTest.class})
public final class FacetSearchSchemaTests {
    private FacetSearchSchemaTests() {
    }

    // ──── FacetValueSqlExecutionTest ────

    /**
     * facet 值域链路的<b>真执行</b>测试：把 V9（PG）/ V6（MySQL）迁移与
     * InfrastructureFacetValueMapper.xml 的等价 SQL 真的丢给一个数据库跑一遍。
     *
     * <p><b>为什么要有这个类</b>：Task 6/6b/7 三位实施者都判断 {@code value} / {@code count}
     * 可以不加引号作列名（{@code COUNT} 是聚合函数名、{@code VALUE(S)} 在部分方言是保留字），
     * 但三人都只是读文档推断——这条链路的 SQL 从未被任何数据库执行过，14 个 suggest 测试
     * 全在纯函数层。本类补上「至少被某个 SQL 引擎解析并执行过」这一层。
     *
     * <p><b>局限（务必读完再依赖本类的绿灯）</b>：
     * <ol>
     *   <li>这里跑的是 <b>H2 {@code 1.4.196}</b>，不是真实 PostgreSQL / PolarDB，也不是真实
     *       MySQL 8.0。H2 的 {@code MODE=PostgreSQL} / {@code MODE=MySQL} 只是<b>部分</b>
     *       兼容层：关键字表、保留字判定、字符串转义规则都与真库有差异。因此
     *       <b>本类绿灯只提高信心，不构成「在 PG/MySQL 上一定能跑」的保证</b>。真正的保证
     *       只能来自对真库的一次冒烟（建表 + 插一行 + 查一行）。</li>
     *   <li>迁移脚本里有一条 PG 专有语法 H2 该模式下不认（实测清单见
     *       {@link #EXPECTED_ONLY_SKIP} 常量注释），该语句被记录并跳过，不影响本类的核心断言
     *       ——核心断言只关心 {@code value} / {@code count} 这两个列名能否<b>不加引号</b>
     *       参与 DDL / INSERT / SELECT / ORDER BY。两个 {@code CREATE TABLE} 本身是逐字
     *       原样执行、未做任何改写的。</li>
     *   <li>断言用的 DML 是 XML 里 SQL 的<b>手抄等价物</b>（见
     *       {@link #SELECT_EQUIVALENT}）。为防抄件与正本漂移，
     *       {@link #xmlKeepsTheShapeThisTestExercises()} 反向校验 XML 仍是这个形状。</li>
     *   <li><b>本类无法复现它所修的那个分歧本身。</b>促成 label_lower / value_lower 两列的
     *       问题是「MySQL 默认 utf8mb4_0900_ai_ci 大小写不敏感、PG 默认敏感」，而 H2 的
     *       {@code MODE=MySQL} <b>不</b>模拟 MySQL 的 _ci 排序规则——H2 的 LIKE 在两个模式下
     *       都是大小写敏感的（实测：把 WHERE 改回比原列后，两个模式的大写原值断言同时变红，
     *       而不是只有 PG 模式红）。因此本类能证明的是「加了规范化列之后，两个模式的行为
     *       逐字一致且不依赖任何 collation」，<b>不能</b>证明「MySQL 宿主上原本是不敏感的」
     *       ——后者是文档结论，未在此实测。这不削弱本次改造的理由：改造的目的正是让行为
     *       不再取决于哪一侧「碰巧」是什么 collation。</li>
     * </ol>
     */
    static class FacetValueSqlExecutionTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V9__facet_value.sql";
        private static final String MYSQL_SCRIPT = "infra-schema/V6__facet_value.sql";
        /** 大小写规范化列的迁移（V10/V7），与建表脚本按版本号顺序连续执行。 */
        private static final String PG_LOWER_SCRIPT = "infra-schema-pg/V10__facet_value_normalized_lower.sql";
        private static final String MYSQL_LOWER_SCRIPT = "infra-schema/V7__facet_value_normalized_lower.sql";
        private static final String MAPPER_XML = "mapper/infrastructure/InfrastructureFacetValueMapper.xml";

        /**
         * H2 1.4.196 在对应兼容模式下<b>实测</b>不支持、被本类跳过的语法片段。
         * <p>清单来源为本类的真实运行结果（每条语句先原样执行，失败才记账），不是读文档推断。
         * 实测只有一项：
         * <ul>
         *   <li>{@code varchar_pattern_ops}（PG 侧两条 CREATE INDEX）—— PG 专有操作符类，
         *       H2 无操作符类概念，报 {@code Syntax error}。它只影响索引能否被前缀 LIKE 用上
         *       （纯性能），不影响列名可用性，故跳过不影响本类核心断言。</li>
         * </ul>
         * <p>第二项（{@code PROCEDURE}）是 MySQL 侧 V7 的存储过程判存块：H2 不支持
         * MySQL 的存储过程语法，报语法错误被跳过。<b>这是本类在 MySQL 侧的一个真实盲区</b>
         * ——V7 的「information_schema 判存 + ALTER」那段代码在此从未被任何引擎执行过，
         * 它的正确性目前只由 {@code FacetValueMigrationTest} 的文本守卫（单行收尾、不使用
         * DELIMITER、列声明与 PG 侧逐字一致）覆盖。为了让本类 MySQL 分支的 DML 断言仍能
         * 跑下去，跳过后会补一段 {@link #MYSQL_LOWER_FALLBACK_DDL} 声明的裸 ALTER；
         * 该 DDL 的列声明会被 {@link #fallbackDdlMatchesTheRealMigration} 反向校验必须
         * 与 V7 正本一致，防止「测试里加的列」与「迁移里加的列」悄悄分岔。
         * PG 侧无此盲区：V10 用的是 {@code ADD COLUMN IF NOT EXISTS}，逐字原样执行。
         *
         * <p>反直觉但实测成立、因此<b>无需</b>剥离的：PG 的
         * {@code GENERATED ALWAYS AS IDENTITY}、{@code COMMENT ON TABLE/COLUMN}，
         * 以及 MySQL 的 {@code ENGINE = InnoDB} / 列级 {@code COMMENT '...'} /
         * {@code ON UPDATE CURRENT_TIMESTAMP(3)} —— H2 1.4.196 在对应模式下全部接受，
         * 两个 {@code CREATE TABLE} 都是<b>逐字原样</b>执行的，没有任何改写。
         */
        private static final String[] EXPECTED_SKIPS = {
                "varchar_pattern_ops",
                // V7 的整个过程块：DROP PROCEDURE / CREATE PROCEDURE / CALL / DROP PROCEDURE。
                // CALL 的失败是 CREATE 失败的连带后果（函数不存在），不是独立的第二个问题。
                "PROCEDURE", "CALL infra_v7_facet_value_lower",
                // 连带后果之三：过程没跑成 → 两列不存在 → V7 末尾的一次性回填 UPDATE 也无从执行。
                // 该 UPDATE 的真执行覆盖来自 PG 分支（V10 里逐字相同的同一条语句原样跑过）
                // 与 backfillMakesPreMigrationRowsSearchableAgain（真的插存量行再回填再搜）；
                // 两份文本一致由 FacetValueMigrationTest 的双方言断言守卫。
                "UPDATE infra_facet_value SET label_lower"};

        /**
         * InfrastructureFacetValueMapper.xml {@code searchByLabelPrefix} 的等价 SQL。
         * 三处未加引号的高风险标识符全在里面：SELECT 列表里的 {@code value} / {@code count}、
         * WHERE 里的 {@code value}、ORDER BY 里的 {@code count}。
         */
        private static final String SELECT_EQUIVALENT =
                "SELECT id, snapshot_version, dimension, value, label, label_lower, value_lower, count, update_time"
                        + " FROM infra_facet_value"
                        + " WHERE snapshot_version = ?"
                        + "   AND (label_lower LIKE CONCAT(?, '%') ESCAPE '!'"
                        + "        OR value_lower LIKE CONCAT(?, '%') ESCAPE '!')"
                        + " ORDER BY count DESC, label ASC"
                        + " LIMIT ?";

        private static final String INSERT_EQUIVALENT =
                "INSERT INTO infra_facet_value"
                        + " (snapshot_version, dimension, value, label, label_lower, value_lower, count)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)";

        /**
         * MySQL 侧 V7 的存储过程在 H2 上跑不了（见 {@link #EXPECTED_SKIPS}），
         * 用这两条裸 ALTER 补上等价的列，让 MySQL 分支的 DML 断言得以继续。
         * 列名与类型必须与 V7 正本逐字一致，由 {@link #fallbackDdlMatchesTheRealMigration} 守卫。
         */
        private static final String[] MYSQL_LOWER_FALLBACK_DDL = {
                "ALTER TABLE infra_facet_value ADD COLUMN label_lower VARCHAR(256) NULL",
                "ALTER TABLE infra_facet_value ADD COLUMN value_lower VARCHAR(256) NULL"};

        @Test
        void pgMigrationAndMapperSqlActuallyRunOnH2PostgresMode() throws Exception {
            exerciseFullPath("facet_pg", "MODE=PostgreSQL", PG_SCRIPT, PG_LOWER_SCRIPT);
        }

        @Test
        void mysqlMigrationAndMapperSqlActuallyRunOnH2MysqlMode() throws Exception {
            exerciseFullPath("facet_mysql", "MODE=MySQL", MYSQL_SCRIPT, MYSQL_LOWER_SCRIPT);
        }

        /**
         * 建表 → 批量 INSERT → suggest SELECT 全链路真执行，并断言
         * {@code value} / {@code count} 不加引号可读可写、可进 WHERE、可进 ORDER BY。
         */
        private void exerciseFullPath(String db, String mode, String script, String lowerScript) throws Exception {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime() + ";" + mode + ";NON_KEYWORDS=VALUE");
            ds.setUser("sa");

            try (Connection conn = ds.getConnection()) {
                List<String> skipped = applyScript(conn, read(script));
                skipped.addAll(applyScript(conn, read(lowerScript)));

                // 建表语句本身必须真的跑通（剥离方言专有片段后），否则后续断言无从谈起。
                // 被跳过的只允许是 PG 的 varchar_pattern_ops 索引（纯性能、不涉列名可用性）。
                // 多出任何一条都说明 H2 在这条链路上的覆盖发生了变化，必须重新审视本类的结论。
                for (String skip : skipped) {
                    assertTrue(isExpectedSkip(skip),
                            "出现了预期外的、H2 " + mode + " 无法执行的语句，本类的「已实测」结论"
                                    + "不再覆盖它，请人工确认：" + skip);
                }
                assertTrue(tableExists(conn), script + " 未能在 H2 " + mode
                        + " 下建出 infra_facet_value；被跳过的语句：" + skipped);

                // MySQL 侧的过程被跳过 → 两个规范化列没建出来，补等价裸 ALTER（理由见 EXPECTED_SKIPS）。
                if (!columnExists(conn, "LABEL_LOWER")) {
                    for (String ddl : MYSQL_LOWER_FALLBACK_DDL) {
                        try (Statement st = conn.createStatement()) {
                            st.execute(ddl);
                        }
                    }
                }
                assertTrue(columnExists(conn, "LABEL_LOWER") && columnExists(conn, "VALUE_LOWER"),
                        "规范化列未建出（H2 " + mode + "）；被跳过的语句：" + skipped);

                try (PreparedStatement ps = conn.prepareStatement(INSERT_EQUIVALENT)) {
                    insert(ps, "v1", "environment", "prod", "生产", 42L);
                    insert(ps, "v1", "environment", "dev", "开发", 7L);
                    // count 更大但 label 前缀不匹配、value 前缀匹配 —— 覆盖 OR 的右支。
                    insert(ps, "v1", "namespace", "prod-ns", "prod-ns", 99L);
                    insert(ps, "v0", "environment", "prod", "生产", 1000L); // 别的快照，不该被捞出
                    // 通配符转义的证人行：只有把 % 当字面量才可能命中它。
                    insert(ps, "v1", "group", "100%-covered", "100%-覆盖", 5L);
                    // 大小写的证人行：源侧原值本来就有大写（实例名/命名空间常见），
                    // 落库时 value 保留原样、value_lower 归一 —— 用户敲哪种大小写都该命中。
                    insert(ps, "v1", "instance", "MySQL-Node-3", "MySQL-Node-3", 11L);
                }

                assertEquals("[prod-ns=99, prod=42]", search(conn, "prod"),
                        "suggest SELECT 结果或 ORDER BY count DESC 排序不符预期（H2 " + mode + "）");

                // ---- 本任务的核心验收：大小写不敏感行为在两个模式下一致 ----
                // 注意哪一条真正有牙（实测得出，不是推断）：把 WHERE 改回比 label / value 原列后，
                // 下面的 "PROD" 断言仍然通过——因为 likePattern 已把输入小写化，拿 'prod' 去比
                // 原列照样命中小写落库的 'prod'。真正的证人是再往下那条大写原值行
                // （MySQL-Node-3）与 backfillMakesPreMigrationRowsSearchableAgain：改回原列
                // 后这两处在两个模式下全部变红。两个方向都要断言，缺了「原值带大写」这一向，
                // 本测试就是一份看着饱满、实际抓不到回归的绿灯。
                assertEquals("[prod-ns=99, prod=42]", search(conn, "PROD"),
                        "敲大写 PROD 未命中小写值 prod（H2 " + mode + "）——"
                                + "大小写语义又回到了宿主 collation 手里");
                assertEquals(search(conn, "prod"), search(conn, "PROD"),
                        "同一关键词的大小写变体给出了不同结果（H2 " + mode + "）");
                assertEquals(search(conn, "prod"), search(conn, "PrOd"),
                        "混合大小写与全小写结果不一致（H2 " + mode + "）");
                // 反向：源值本来是大写，用户敲小写也要命中。
                assertEquals("[MySQL-Node-3=11]", search(conn, "mysql-node"),
                        "敲小写未命中大写原值 MySQL-Node-3（H2 " + mode + "）");
                assertEquals(search(conn, "mysql-node"), search(conn, "MYSQL-NODE"),
                        "大写原值行在两种输入大小写下结果不一致（H2 " + mode + "）");
                // 中文 label 无大小写形态，不能被小写化改坏。
                assertEquals("[prod=42]", search(conn, "生产"),
                        "中文 label 路径被规范化列改坏（H2 " + mode + "）");

                // 风险 2 的实测：ESCAPE '!' 子句在该方言下能被解析，且转义后的 % 是字面量。
                // 未转义时 "%" 是「匹配一切」，会把上面几行全捞回来。
                assertEquals("[]", search(conn, "%"),
                        "转义后的 % 仍被当通配符（H2 " + mode + "）——ESCAPE 子句没生效");
                assertEquals("[100%-covered=5]", search(conn, "100%"),
                        "含字面 % 的关键词应精确命中证人行（H2 " + mode + "）");
                // _ 是单字符通配符：未转义时 "pro_" 能命中 prod；转义后不能。
                assertEquals("[]", search(conn, "pro_"),
                        "转义后的 _ 仍被当单字符通配符（H2 " + mode + "）");
                // 转义符自身也必须能作为字面量被搜索，否则用户敲 ! 会得到非法模式或漏命中。
                assertEquals("[]", search(conn, "!"),
                        "转义符自身未被转义，模式非法或语义漂移（H2 " + mode + "）");
            }
        }

        /**
         * 跑一次 suggest 主查询，返回 {@code value=count} 列表；顺带断言列名可按名取值。
         *
         * <p>入参是<b>用户原样敲进来的词</b>：小写归一 + 通配符转义一律走生产实现
         * {@code InfrastructureSuggestService.likePattern}，测试里绝不另抄一份口径
         * ——抄一份就等于两条链路各自「正确」、合起来失配，而这正是本任务要消除的失效模式。
         */
        private String search(Connection conn, String rawKeyword) throws SQLException {
            String pattern = io.github.dengmeiluan.infra.core.InfrastructureSuggestService.likePattern(rawKeyword);
            try (PreparedStatement ps = conn.prepareStatement(SELECT_EQUIVALENT)) {
                ps.setString(1, "v1");
                ps.setString(2, pattern);
                ps.setString(3, pattern);
                ps.setInt(4, 100);
                List<String> hits = new ArrayList<String>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        // 关键断言：按未加引号的列名 value / count 取值必须成功且非 null。
                        String value = rs.getString("value");
                        long count = rs.getLong("count");
                        assertNotNull(rs.getString("snapshot_version"), "snapshot_version 落空");
                        assertNotNull(rs.getTimestamp("update_time"), "update_time 默认值未生效");
                        hits.add(value + "=" + count);
                    }
                }
                return hits.toString();
            }
        }

        /**
         * 按写入侧（InfrastructureFacetValueRebuildService）的口径插一行：
         * 两个规范化列同样走生产实现 {@code toSearchForm}，不在测试里另写 toLowerCase。
         */
        private void insert(PreparedStatement ps, String version, String dimension,
                            String value, String label, long count) throws SQLException {
            ps.setString(1, version);
            ps.setString(2, dimension);
            ps.setString(3, value);
            ps.setString(4, label);
            ps.setString(5, io.github.dengmeiluan.infra.core.InfrastructureSuggestService.toSearchForm(label));
            ps.setString(6, io.github.dengmeiluan.infra.core.InfrastructureSuggestService.toSearchForm(value));
            ps.setLong(7, count);
            assertEquals(1, ps.executeUpdate(), "INSERT 未写入一行（列名 value/count 可能被方言拒绝）");
        }

        /**
         * 按 InfrastructureSchemaScriptRunner 的口径（行尾分号切分、{@code --} 行注释丢弃）
         * 执行脚本：每条语句先原样执行，失败才记账跳过（建表失败为硬失败）。
         *
         * @return 被跳过的语句摘要，供断言失败时定位
         */
        private List<String> applyScript(Connection conn, String script) throws SQLException {
            List<String> skipped = new ArrayList<String>();
            for (String statement : splitOnLineTerminatedSemicolon(script)) {
                try (Statement st = conn.createStatement()) {
                    st.execute(statement);
                } catch (SQLException ex) {
                    // 先原样跑、失败才记账 —— H2 不支持哪些语法是「跑出来的」，不是推断的。
                    // 建表失败则是硬失败：核心断言以建表成功为前提。
                    if (statement.toLowerCase(Locale.ROOT).startsWith("create table")) {
                        throw ex;
                    }
                    skipped.add(oneLine(statement) + "  -> " + firstLine(ex.getMessage()));
                }
            }
            return skipped;
        }

        private String firstLine(String message) {
            if (message == null) {
                return "(no message)";
            }
            int nl = message.indexOf('\n');
            return nl < 0 ? message : message.substring(0, nl);
        }

        private List<String> splitOnLineTerminatedSemicolon(String script) {
            List<String> statements = new ArrayList<String>();
            StringBuilder current = new StringBuilder();
            for (String line : script.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                current.append(trimmed).append('\n');
                if (trimmed.endsWith(";")) {
                    String statement = current.toString().trim();
                    statements.add(statement.substring(0, statement.length() - 1).trim());
                    current.setLength(0);
                }
            }
            return statements;
        }

        private String oneLine(String statement) {
            return statement.replaceAll("\\s+", " ");
        }

        /** 被跳过的语句是否落在实测清单内（见 {@link #EXPECTED_SKIPS}）。 */
        private boolean isExpectedSkip(String skipped) {
            for (String allowed : EXPECTED_SKIPS) {
                if (skipped.contains(allowed)) {
                    return true;
                }
            }
            return false;
        }

        private boolean columnExists(Connection conn, String upperColumnName) throws SQLException {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS"
                                 + " WHERE UPPER(TABLE_NAME) = 'INFRA_FACET_VALUE'"
                                 + "   AND UPPER(COLUMN_NAME) = '" + upperColumnName + "'")) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }

        /**
         * V10 的一次性回填必须真的让「迁移前就存在的行」重新可被搜到。
         *
         * <p>这是本迁移里唯一一处派单裁定说「不需要」而实施者仍加了的东西，值得一个专门的
         * 测试说明它防的是什么：本表确实每次快照发布整表 DELETE+INSERT，所以长期不需要回填。
         * 但「迁移落地」与「下一次快照发布」之间有一个窗口——快照轮转是低频重动作，这个窗口
         * 可能很长。窗口内存量行的两列全是 NULL，而 suggest 只比这两列，于是命令面板<b>一条
         * 候选也给不出</b>。那是把本任务要修的「敲大写搜不到」放大成「什么都搜不到」，
         * 失效放大方向错了。回填把这个窗口消掉。
         *
         * <p>做法上刻意模拟真实升级路径：先用 V9 的<b>旧列清单</b>插一行（模拟迁移前写入的
         * 存量数据），再执行 V10，最后用生产的 suggest 查询去搜——搜得到才算回填有效。
         */
        @Test
        void backfillMakesPreMigrationRowsSearchableAgain() throws Exception {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:facet_backfill_" + System.nanoTime() + ";MODE=PostgreSQL;NON_KEYWORDS=VALUE");
            ds.setUser("sa");

            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));

                // 迁移前的存量行：只有 V9 的 5 列，两个规范化列此刻还不存在。
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO infra_facet_value (snapshot_version, dimension, value, label, count)"
                                + " VALUES ('v1', 'environment', 'PROD', '生产', 42)")) {
                    assertEquals(1, ps.executeUpdate(), "存量行未写入");
                }

                applyScript(conn, read(PG_LOWER_SCRIPT));

                assertEquals("[PROD=42]", search(conn, "prod"),
                        "V10 的一次性回填未生效：迁移落地后、下一次快照发布前，"
                                + "存量行搜不到——suggest 在这个窗口里会是全空态");
                assertEquals(search(conn, "prod"), search(conn, "PROD"),
                        "回填后的存量行仍对输入大小写敏感");
                assertEquals("[PROD=42]", search(conn, "生产"),
                        "回填未覆盖 label_lower（中文 label 路径搜不到存量行）");
            }
        }

        /**
         * MySQL 侧兜底 DDL 防漂移：它替代的是 V7 存储过程里的 ALTER，
         * 列名与类型必须能在 V7 正本里逐字找到，否则本类的 MySQL 分支就是在测一张
         * 迁移根本不会建出来的表。
         */
        @Test
        void fallbackDdlMatchesTheRealMigration() throws IOException {
            String v7 = read(MYSQL_LOWER_SCRIPT).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (String declaration : new String[] {
                    "add column label_lower varchar(256) null",
                    "add column value_lower varchar(256) null"}) {
                assertTrue(v7.contains(declaration),
                        "V7 正本里找不到兜底 DDL 对应的列声明，兜底已与迁移分岔：" + declaration);
            }
        }

        private boolean tableExists(Connection conn) throws SQLException {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES"
                                 + " WHERE UPPER(TABLE_NAME) = 'INFRA_FACET_VALUE'")) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }

        /**
         * 抄件防漂移：XML 正本必须仍是本类真执行过的那个形状。
         * 一旦有人改了 XML 里的列清单 / WHERE / ORDER BY，这里先红，提醒同步更新
         * {@link #SELECT_EQUIVALENT}，而不是让「已实测」的信心悄悄过期。
         */
        @Test
        void xmlKeepsTheShapeThisTestExercises() throws IOException {
            String xml = read(MAPPER_XML).replaceAll("\\s+", " ");
            assertTrue(xml.contains(
                            "id, snapshot_version, dimension, value, label, label_lower, value_lower, count, update_time"),
                    "XML 的 BaseColumns 已变形，请同步 SELECT_EQUIVALENT");
            assertTrue(xml.contains("INSERT INTO infra_facet_value"
                            + " (snapshot_version, dimension, value, label, label_lower, value_lower, count)"),
                    "XML 的 batchInsert 列清单已变形，请同步 INSERT_EQUIVALENT");
            // 列序一一对应（Task 4 的教训）：列清单第 5/6 位是两个规范化列，
            // 值清单同位次必须是 labelLower / valueLower，错位会静默把 label 写进 value_lower。
            assertTrue(xml.contains("(#{item.snapshotVersion}, #{item.dimension}, #{item.value},"
                            + " #{item.label}, #{item.labelLower}, #{item.valueLower}, #{item.count})"),
                    "XML 的 batchInsert 值清单与列清单位次失配");
            assertTrue(xml.contains("ORDER BY count DESC, label ASC"),
                    "XML 的 ORDER BY 已变形，请同步 SELECT_EQUIVALENT");
            assertTrue(xml.contains("label_lower LIKE CONCAT(#{keyword}, '%') ESCAPE '!'")
                            && xml.contains("value_lower LIKE CONCAT(#{keyword}, '%') ESCAPE '!'"),
                    "XML 的两路 LIKE 必须比规范化列（label_lower / value_lower）且都带 ESCAPE '!'"
                            + " —— 比原列则大小写语义交还给宿主 collation（同一份代码在 MySQL 与 PG"
                            + " 上表现不同）；少一路 ESCAPE，用户敲 % 就能从那一路把整个值域捞回来");
        }

        /** Java 8 无 InputStream#readAllBytes / Files.readString，手工缓冲读取。 */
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


    // ──── FacetValueMigrationTest ────

    /**
     * V9（PG）/ V6（MySQL）facet 值域物化表迁移的契约测试。
     * 断言方式与 {@code ConnectionHealthMigrationTest} 同构：迁移无法在单测里真连库执行，
     * 文本契约是这一层唯一可自动化的守卫。这里同时承担
     * {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言，
     * 把两个新增迁移纳入「行尾分号切分器」守卫的覆盖。
     */
    static class FacetValueMigrationTest {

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


    // ──── InfrastructureConnectionScopeSummaryPushdownTest ────

    /**
     * Plan2-C0：scopeSummary 聚合下推的<b>端到端一致性</b>——
     * {@code selectScopeSummary}（V16 投影列上的条件聚合 SQL，经真实 MyBatis mapper 执行）
     * 与「同库同 where 逐行取回后按镜像谓词复算」的五个数必须完全一致。
     *
     * <p>这是「各层单测全绿证明不了链路通」这条教训的
     * 直接应用：聚合谓词从 Java 循环搬到 SQL 后，各任务单测全绿证明不了链路通——
     * 这里用真 SQL 执行钉住它。<b>变异检查</b>：删掉 XML 里任一谓词子句，本类必红。</p>
     *
     * <p>夹具覆盖每条谓词的边界：生产/非生产与大小写、PROVEN_OBSERVE_ONLY 只在生产侧起作用、
     * stale 一票否决、access_mode 三种可写读查形态、connectivity 阻断集、CSV 边界安全匹配、
     * 合取结论列（has_copyable/has_revealable）任一开放、以及<b>全 NULL 旧投影行</b>
     * （NULL 按 false/非生产计——与逐行 VO 的 null 语义同形）。</p>
     *
     * <p>H2 执行注意：upsertBatch 里有 {@code ::jsonb} 强转（PG 方言），H2 吃不下——
     * 本类种子走原生 JDBC INSERT，被测的两条读语句（selectPage / selectScopeSummary）
     * 无方言强转，真实经 mapper XML 执行。</p>
     *
     * <p>Java 8：无 {@code var} / {@code List.of} / 文本块。</p>
     */
    static class InfrastructureConnectionScopeSummaryPushdownTest {

        private static final String ORIGIN = "DEFAULT";
        private static final String SNAPSHOT = "snapshot-pushdown-v1";

        private static JdbcDataSource dataSource;
        private static SqlSessionFactory factory;

        /** 夹具行：列值 → 期望贡献（DU=可直接复用 / NV=待验证 / MD=仅元数据 / PR=生产）。 */
        private static final String[][] ROWS = {
                // connection_id, environment, parse, connectivity, access, proof, csv, copy, reveal, stale
                // 1) 非生产·读写·可达·可复制 → DU；未验证? 否（REACHABLE）→ 不计 NV。等下：NV 要求 NOT_VERIFIED——本行 connectivity=REACHABLE 不计
                {"r1", "qa", "SUCCESS", "REACHABLE", "READ_WRITE", null,
                        "COPY_CONNECTION,VERIFY_CONNECTION", "true", "false", "false"},
                // 2) 生产·大写 PRD·PROVEN_OBSERVE_ONLY·只读·可显示 → DU（生产+证明+通道）；production
                {"r2", "PRD", "SUCCESS", "REACHABLE", "READ_ONLY", "PROVEN_OBSERVE_ONLY",
                        "REVEAL_SECRET", "false", "true", "false"},
                // 3) 生产·不可达（阻断集）→ 非 DU；production
                {"r3", "prod", "SUCCESS", "UNREACHABLE", "READ_WRITE", null,
                        "", "false", "false", "false"},
                // 4) 旧快照一票否决：即便全部条件齐也不 DU；NOT_VERIFIED+VERIFY_CONNECTION 但 stale → 非 NV
                {"r4", "uat", "SUCCESS", "NOT_VERIFIED", "READ_WRITE", null,
                        "VERIFY_CONNECTION", "false", "false", "true"},
                // 5) 仅元数据
                {"r5", "uat", "SUCCESS", "REACHABLE", "METADATA_ONLY", null,
                        "COPY_CONNECTION", "true", "false", "false"},
                // 6) 全 NULL 旧投影行：stale NULL 按 false、access NULL 不可写读查、csv NULL 不含动作、
                //    environment NULL 按非生产——五项计数全不贡献（NULL 语义与逐行 VO 同形）
                {"r6", null, "SUCCESS", "NOT_VERIFIED", null, null, null, null, null, null},
                // 7) 生产·证明可用但连通阻断 → 非 DU；production
                {"r7", "production", "SUCCESS", "AUTH_FAILED", "QUERY_ONLY", "PROVEN_OBSERVE_ONLY",
                        "COPY_CONNECTION", "true", "false", "false"},
                // 8) 合格待验证行：NOT_VERIFIED + SUCCESS + 非旧快照 + CSV 含 VERIFY_CONNECTION → NV
                {"r8", "uat", "SUCCESS", "NOT_VERIFIED", "READ_WRITE", null,
                        "COPY_CONNECTION,VERIFY_CONNECTION", "true", "false", "false"},
        };

        @BeforeAll
        static void setUp() throws Exception {
            dataSource = new JdbcDataSource();
            // DATABASE_TO_UPPER=false：让 MyBatis 构造器映射按小写列别名取值（PG 惯例）。
            // 注：H2 1.4 所有模式都拒绝 `offset ?/limit ?` 里的绑定参数（生产 PgJDBC 没问题），
            // 所以复算侧行集走原生 JDBC 读（selectScopeSummary 无 limit 子句，正常走 mapper）。
            dataSource.setURL("jdbc:h2:mem:conn_scope_pushdown;DATABASE_TO_UPPER=false"
                    + ";DB_CLOSE_DELAY=-1");
            dataSource.setUser("sa");
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("create table infra_connection_search_doc ("
                        + "id bigint generated by default as identity primary key,"
                        + " catalog_origin varchar(32) not null,"
                        + " connection_id varchar(128) not null,"
                        + " snapshot_version varchar(64) not null,"
                        + " search_text varchar(4096), name_exact varchar(256), display_name varchar(256),"
                        + " environment varchar(64), provider_type varchar(64), product_type varchar(64),"
                        + " category varchar(64), parse_status varchar(32), connectivity_status varchar(32),"
                        + " credential_status varchar(64), architecture varchar(32),"
                        + " last_verified_at timestamp, latency_ms bigint,"
                        + " detail_json clob, health_state varchar(16), health_reason_code varchar(64),"
                        + " health_reason_text varchar(512), health_next_action varchar(32),"
                        + " stale boolean, access_mode varchar(16), permission_proof_status varchar(32),"
                        + " allowed_actions_csv varchar(512), has_copyable boolean, has_revealable boolean,"
                        + " update_time timestamp,"
                        + " constraint uk_conn_doc unique (catalog_origin, connection_id))");
                for (String[] row : ROWS) {
                    try (PreparedStatement insert = connection.prepareStatement(
                            "insert into infra_connection_search_doc (catalog_origin, connection_id,"
                                    + " snapshot_version, environment, parse_status, connectivity_status,"
                                    + " access_mode, permission_proof_status, allowed_actions_csv,"
                                    + " has_copyable, has_revealable, stale) "
                                    + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                        insert.setString(1, ORIGIN);
                        insert.setString(2, row[0]);
                        insert.setString(3, SNAPSHOT);
                        insert.setString(4, row[1]);
                        insert.setString(5, row[2]);
                        insert.setString(6, row[3]);
                        insert.setString(7, row[4]);
                        insert.setString(8, row[5]);
                        insert.setString(9, row[6]);
                        insert.setString(10, row[7]);
                        insert.setString(11, row[8]);
                        insert.setString(12, row[9]);
                        insert.executeUpdate();
                    }
                }
            }
            Configuration configuration = new Configuration();
            // 裸 Configuration 的默认 Environment 无 DataSource——openSession 即 NPE，须显式挂上
            configuration.setEnvironment(new Environment(
                    "pushdown", new JdbcTransactionFactory(), dataSource));
            try (InputStream stream = InfrastructureConnectionScopeSummaryPushdownTest.class
                    .getClassLoader()
                    .getResourceAsStream("mapper/infrastructure/InfrastructureConnectionSearchDocMapper.xml")) {
                assertNotNull(stream, "mapper XML 缺失——判据空转");
                new XMLMapperBuilder(stream, configuration,
                        "mapper/infrastructure/InfrastructureConnectionSearchDocMapper.xml",
                        configuration.getSqlFragments()).parse();
            }
            // XML 的 namespace 在 parse() 末尾已绑定 mapper 接口，无需再 addMapper（重复绑定即抛错）
            factory = new SqlSessionFactoryBuilder().build(configuration);
        }

        @AfterAll
        static void tearDown() {
            // DB_CLOSE_DELAY=-1 的具名库跨 runner 复用；显式 shutdown 防泄漏
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("shutdown");
            } catch (Exception ignored) {
                // 关闭失败不影响断言语义
            }
        }

        @Test
        void pushdownAggregationMatchesRowByRowRecomputeOnTheSameWhere() {
            try (SqlSession session = factory.openSession()) {
                InfrastructureConnectionSearchDocMapper mapper =
                        session.getMapper(InfrastructureConnectionSearchDocMapper.class);
                assertSummaryEqualsRecompute(mapper, "");
                // ${whereSql} 透传口径：同一 where 片段两条路径必须同集合
                assertSummaryEqualsRecompute(mapper, " and lower(environment) in ('prd')");
            }
        }

        private static void assertSummaryEqualsRecompute(
                InfrastructureConnectionSearchDocMapper mapper, String whereSql) {
            InfrastructureConnectionScopeSummaryVO pushed =
                    mapper.selectScopeSummary(ORIGIN, SNAPSHOT, whereSql);
            assertNotNull(pushed, "聚合下推返回 null——判据空转");
            List<InfrastructureConnectionSearchDoc> rows = readRows(whereSql);

            long directlyUsable = 0;
            long notVerified = 0;
            long metadataOnly = 0;
            long production = 0;
            for (InfrastructureConnectionSearchDoc doc : rows) {
                boolean stale = Boolean.TRUE.equals(doc.getStale());
                boolean parseSuccess = "SUCCESS".equals(doc.getParseStatus());
                String accessMode = doc.getAccessMode();
                boolean writableAccess = "READ_WRITE".equals(accessMode)
                        || "READ_ONLY".equals(accessMode) || "QUERY_ONLY".equals(accessMode);
                String connectivity = doc.getConnectivityStatus();
                boolean blockedConnectivity = connectivity != null
                        && BLOCKED_DIRECT_USE.contains(connectivity);
                String environment = doc.getEnvironment() == null
                        ? "" : doc.getEnvironment().trim().toLowerCase(Locale.ROOT);
                boolean productionEnvironment = environment.equals("prd")
                        || environment.equals("prod") || environment.equals("production");
                boolean proofUsable = !productionEnvironment
                        || "PROVEN_OBSERVE_ONLY".equals(doc.getPermissionProofStatus());
                List<String> actions = csvActions(doc.getAllowedActionsCsv());
                if (!stale && parseSuccess && writableAccess && !blockedConnectivity
                        && proofUsable
                        && (Boolean.TRUE.equals(doc.getHasCopyable())
                            || Boolean.TRUE.equals(doc.getHasRevealable()))) {
                    directlyUsable++;
                }
                if ("NOT_VERIFIED".equals(connectivity) && !stale && parseSuccess
                        && actions.contains("VERIFY_CONNECTION")) {
                    notVerified++;
                }
                if ("METADATA_ONLY".equals(accessMode)) {
                    metadataOnly++;
                }
                if (productionEnvironment) {
                    production++;
                }
            }

            assertEquals(rows.size(), pushed.getTotal(), "total 口径分裂: " + whereSql);
            assertEquals(directlyUsable, pushed.getDirectlyUsable(), "directlyUsable 分裂: " + whereSql);
            assertEquals(notVerified, pushed.getNotVerified(), "notVerified 分裂: " + whereSql);
            assertEquals(metadataOnly, pushed.getMetadataOnly(), "metadataOnly 分裂: " + whereSql);
            assertEquals(production, pushed.getProduction(), "production 分裂: " + whereSql);
        }

        /** 夹具行数是手工盘点的：行集变了这里必须跟着重盘，否则下面的字面期望就是空对空。 */
        @Test
        void fixtureCoversPredicateBoundariesWithHandCountedExpectations() {
            try (SqlSession session = factory.openSession()) {
                InfrastructureConnectionSearchDocMapper mapper =
                        session.getMapper(InfrastructureConnectionSearchDocMapper.class);
                InfrastructureConnectionScopeSummaryVO summary =
                        mapper.selectScopeSummary(ORIGIN, SNAPSHOT, "");
                assertEquals(ROWS.length, summary.getTotal());
                // r1（qa 可复制）+ r2（生产·PROVEN_OBSERVE_ONLY·可显示）
                // r1 + r2 + r8（NOT_VERIFIED 不在阻断集，可直接复用口径照常计入）
                assertEquals(3L, summary.getDirectlyUsable(), "可直接复用口径分裂");
                // 仅 r8：NOT_VERIFIED+SUCCESS+VERIFY_CONNECTION+非旧快照；
                // r4 同款条件但 stale 一票否决，r6 被 NULL csv 否决
                assertEquals(1L, summary.getNotVerified(), "待验证口径分裂");
                // r5
                assertEquals(1L, summary.getMetadataOnly(), "仅元数据口径分裂");
                // r2/r3/r7（PRD 大写归一 + prod + production）
                assertEquals(3L, summary.getProduction(), "生产计数分裂");
            }
        }

        /**
         * 复算侧的行集：原生 JDBC 读（selectPage 的 offset/limit 带绑定参数是 H2 1.4 死穴，
         * 生产 PgJDBC 无此限制；聚合语句本身不带 limit，走 mapper 真执行）。
         */
        private static List<InfrastructureConnectionSearchDoc> readRows(String whereSql) {
            List<InfrastructureConnectionSearchDoc> rows = new java.util.ArrayList<InfrastructureConnectionSearchDoc>();
            String sql = "select connection_id, environment, parse_status, connectivity_status,"
                    + " access_mode, permission_proof_status, allowed_actions_csv,"
                    + " has_copyable, has_revealable, stale"
                    + " from infra_connection_search_doc"
                    + " where catalog_origin = ? and snapshot_version = ?" + whereSql
                    + " order by id";
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, ORIGIN);
                statement.setString(2, SNAPSHOT);
                try (java.sql.ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        InfrastructureConnectionSearchDoc doc = new InfrastructureConnectionSearchDoc();
                        doc.setConnectionId(rs.getString("connection_id"));
                        doc.setEnvironment(rs.getString("environment"));
                        doc.setParseStatus(rs.getString("parse_status"));
                        doc.setConnectivityStatus(rs.getString("connectivity_status"));
                        doc.setAccessMode(rs.getString("access_mode"));
                        doc.setPermissionProofStatus(rs.getString("permission_proof_status"));
                        doc.setAllowedActionsCsv(rs.getString("allowed_actions_csv"));
                        doc.setHasCopyable((Boolean) rs.getObject("has_copyable"));
                        doc.setHasRevealable((Boolean) rs.getObject("has_revealable"));
                        doc.setStale((Boolean) rs.getObject("stale"));
                        rows.add(doc);
                    }
                }
            } catch (java.sql.SQLException exception) {
                throw new IllegalStateException("复算侧行集读取失败: " + whereSql, exception);
            }
            return rows;
        }

        /** 与 ServiceImpl 历史 BLOCKED_DIRECT_USE_STATUSES 同款闭集（测试镜像）。 */
        private static final Set<String> BLOCKED_DIRECT_USE = new HashSet<String>(Arrays.asList(
                "AUTH_FAILED", "PERMISSION_LIMITED", "UNREACHABLE", "POLICY_BLOCKED", "UNSUPPORTED"));

        private static List<String> csvActions(String csv) {
            List<String> out = new java.util.ArrayList<String>();
            if (csv == null || csv.isEmpty()) {
                return out;
            }
            for (String item : csv.split(",")) {
                if (!item.trim().isEmpty()) {
                    out.add(item.trim());
                }
            }
            return out;
        }
    }


    // ──── ConnectionSearchDocHealthLinkGuardTest ────

    /**
     * 🔴 <b>兜底守卫：投影表的健康列必须在「迁移 / 实体 / resultMap / 读列清单 / 写列清单 /
     * 写值清单 / 冲突分支」<u>七处</u>同时到位。少一处就是一条静默断链。</b>
     *
     * <p><b>它防的是一次真实事故</b>：V8 给 {@code infra_connection_snapshot_record} 加了四个
     * 健康列，Task 8 随后把 list/refresh 改成读投影表 {@code infra_connection_search_doc}
     * ——却没把健康列带过去。后果是列表接口上健康五字段<b>恒为 null</b>，而
     * <b>每个任务单独测都是绿的</b>：迁移测迁移、派生测派生、VO 测 VO，没有任何一层
     * 负责证明「这条链是通的」。</p>
     *
     * <p><b>七处里每一处漏掉的后果都是静默的</b>，没有一处会抛异常：
     * <ol>
     *   <li>迁移少列 → 上线时 SQL 报「列不存在」（这是唯一会响的一处，但要等到真库）；</li>
     *   <li>实体少字段 → MyBatis 映射不上，值凭空消失；</li>
     *   <li>{@code resultMap} 少一行 → 该列<b>静默落 null</b>
     *       （{@code mapUnderscoreToCamelCase} 刻意没开，snake_case 不会自动映射）；</li>
     *   <li>读列清单（{@code BaseColumns}）少列 → 查询压根没取回来；</li>
     *   <li>写列清单少列 → 永远写不进去，读回来自然是 null；</li>
     *   <li>写值清单少列 / 错位 → 列数不匹配报错，或<b>把别的值写进健康列</b>；</li>
     *   <li>{@code ON CONFLICT ... DO UPDATE SET} 少列 → 首次插入有值，
     *       之后每次快照重写<b>都保留旧值</b>（本表是 upsert，不是纯 INSERT）。</li>
     * </ol></p>
     *
     * <p><b>唯一事实来源是实体上的 {@code health*} 字段</b>（反射取），不是手抄的列名单：
     * 手抄的名单会与代码一起漂移。将来加第五个健康字段，本类立刻在其余六处逐一点名报缺。</p>
     */
    static class ConnectionSearchDocHealthLinkGuardTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V15__connection_search_doc_health.sql";
        private static final String MAPPER_XML =
                "mapper/infrastructure/InfrastructureConnectionSearchDocMapper.xml";

        /**
         * 实体上的健康字段（驼峰）。以字段名前缀 {@code health} 为判据——加字段就自动纳入覆盖，
         * 不需要有人记得回来改这份名单。
         */
        private static List<String> healthProperties() {
            List<String> properties = new ArrayList<>();
            for (Field field : InfrastructureConnectionSearchDoc.class.getDeclaredFields()) {
                if (!field.isSynthetic() && field.getName().startsWith("health")) {
                    properties.add(field.getName());
                }
            }
            return properties;
        }

        /** healthReasonCode → health_reason_code。 */
        private static String columnOf(String property) {
            StringBuilder column = new StringBuilder();
            for (char c : property.toCharArray()) {
                if (Character.isUpperCase(c)) {
                    column.append('_').append(Character.toLowerCase(c));
                } else {
                    column.append(c);
                }
            }
            return column.toString();
        }

        @Test
        void theEntityDeclaresTheFourHealthFieldsThisGuardIsBuiltOn() {
            // 判据自检：反射判据失效（比如字段被改名成 conclusion*）时，
            // 下面所有断言都会因为「一个字段都没找到」而空跑成假绿。
            assertEquals(4, healthProperties().size(),
                    "投影实体上的 health* 字段数变了。若是有意新增/删除，请确认下面六处"
                            + "（迁移/resultMap/读列/写列/写值/冲突分支）都已同步，再更新本断言: "
                            + healthProperties());
        }

        /**
         * 每一列都必须真的出现在一条 {@code ADD COLUMN IF NOT EXISTS} 语句里。
         *
         * <p><b>不能只断言「文件里出现过这个列名」</b>：同一列名还会出现在
         * {@code COMMENT ON COLUMN} 语句里（那是一条真语句，剥注释剥不掉它）。
         * 变异检查实测过：删掉 {@code health_reason_text} 的 ALTER、只留它的 COMMENT，
         * 松版断言依然是绿的——而那份迁移上线就是「列不存在」。</p>
         */
        @Test
        void migrationAddsEveryHealthColumnIdempotently() throws IOException {
            List<String> statements = statementList(PG_SCRIPT);
            for (String property : healthProperties()) {
                String column = columnOf(property);
                boolean added = false;
                for (String statement : statements) {
                    if (statement.contains("alter table infra_connection_search_doc")
                            && statement.contains("add column if not exists")
                            && statement.contains(column)) {
                        added = true;
                    }
                }
                assertTrue(added,
                        "V15 没有一条「ALTER TABLE infra_connection_search_doc ADD COLUMN IF NOT"
                                + " EXISTS " + column + "」——上线即「列不存在」"
                                + "（只在 COMMENT ON COLUMN 里提到它不算加列，"
                                + "V8 已经给记录表加过同名列了，别把两张表搞混）");
            }
        }

        /**
         * 「只看异常」的支撑索引必须建在 {@code lower(health_state)} 上。
         *
         * <p>这里刻意<b>不</b>照抄 V8 在记录表上的部分索引形状：投影侧的筛选片段由
         * {@code connectionWhere} 生成，形状是 {@code lower(health_state) in ('degraded',...)}，
         * 而 {@code lower(col)} 是函数表达式——建在裸列 {@code health_state} 上的索引
         * <b>这条查询永远选不中</b>。照抄 V8 会得到一个纯装饰的索引。</p>
         *
         * <p><b>断言只看 CREATE INDEX 那一条语句</b>，不是整个文件：本文件的头注释里
         * 逐字写着 {@code lower(health_state)}（在解释为什么不照抄 V8），对整个文件
         * 断言 {@code contains} 会<b>永远为真</b>——变异检查实测过这一版，把索引改回裸列
         * 它依然是绿的。账本记过同款无效断言（Task 8 对整文件断言 {@code contains("update_time")}）。</p>
         */
        @Test
        void theAnomalyFilterIndexMatchesTheShapeOfTheGeneratedPredicate() throws IOException {
            String createIndex = null;
            for (String statement : statementList(PG_SCRIPT)) {
                if (statement.contains("create index") && statement.contains("idx_conn_doc_health")) {
                    createIndex = statement;
                }
            }
            assertNotNull(createIndex, "缺「只看异常」的支撑索引 idx_conn_doc_health");
            assertTrue(createIndex.contains("lower(health_state)"),
                    "索引没建在 lower(health_state) 上——生成的谓词是 lower(col) in (..)，"
                            + "建在裸列上这条查询选不中，索引纯属装饰: " + createIndex);
        }

        /** 取值域约束与 V8 在记录表上的逐字一致（四态，允许 NULL）。 */
        @Test
        void healthStateCheckCoversExactlyTheFourStates() throws IOException {
            String sql = statementsPreservingCase(PG_SCRIPT);
            assertTrue(sql.contains("chk_infra_conn_search_doc_health_state"),
                    "缺 health_state 取值域约束");
            for (String state : new String[] {"HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"}) {
                assertTrue(sql.contains("'" + state + "'"), "取值域约束缺: " + state);
            }
        }

        /**
         * 🔴 resultMap / 读列清单 / 写列清单 / 写值清单 / 冲突分支——五处一起查。
         *
         * <p>断言分开写而不是合成一条：五处的失效表现完全不同（见类注释），
         * 合成一条断言失败时看不出是哪一处漏了。</p>
         */
        @Test
        void everyHealthColumnIsWiredThroughTheMapperXmlEndToEnd() throws IOException {
            String xml = read(MAPPER_XML);
            String flat = xml.replaceAll("\\s+", " ");
            String baseColumns = between(flat, "<sql id=\"BaseColumns\">", "</sql>");
            String insert = between(flat, "<insert id=\"upsertBatch\">", "</insert>");
            String conflictBranch = insert.substring(insert.indexOf("ON CONFLICT"));

            for (String property : healthProperties()) {
                String column = columnOf(property);

                assertTrue(flat.contains(
                                "<result column=\"" + column + "\" property=\"" + property + "\"/>"),
                        "resultMap 缺 " + column + " → " + property + " 的映射。"
                                + "mapUnderscoreToCamelCase 刻意没开，漏一行就是该列**静默落 null**"
                                + "（不报错，前端只是永远拿不到值）");

                assertTrue(baseColumns.contains(column),
                        "读列清单 BaseColumns 缺 " + column + "——查询压根没把它取回来: " + baseColumns);

                assertTrue(insert.contains(column),
                        "写列清单缺 " + column + "——永远写不进去，读回来自然是 null");

                assertTrue(insert.contains("#{d." + property + "}"),
                        "写值清单缺 #{d." + property + "}——列数不匹配会直接报错，"
                                + "位次错了则会把别的值静默写进健康列");

                assertTrue(conflictBranch.contains(column + " = EXCLUDED." + column),
                        "ON CONFLICT 分支缺 " + column + " = EXCLUDED." + column
                                + "。本表是 upsert 不是纯 INSERT：漏了它，首次插入有值，"
                                + "之后每次快照重写都**保留旧值**——健康结论会永久冻结在第一次发布时刻");
            }
        }

        /**
         * 写列清单与写值清单必须<b>位次一一对应</b>（Task 4 的教训：错位会静默把 A 写进 B 列）。
         * 四个健康列在两份清单里的相对顺序必须相同。
         */
        @Test
        void insertColumnOrderMatchesInsertValueOrder() throws IOException {
            String insert = between(read(MAPPER_XML).replaceAll("\\s+", " "),
                    "<insert id=\"upsertBatch\">", "</insert>");
            String columnList = insert.substring(0, insert.indexOf("VALUES"));
            String valueList = insert.substring(insert.indexOf("VALUES"), insert.indexOf("ON CONFLICT"));

            List<String> byColumn = new ArrayList<>();
            List<String> byValue = new ArrayList<>();
            for (String property : healthProperties()) {
                byColumn.add(indexKey(columnList, columnOf(property), property));
                byValue.add(indexKey(valueList, "#{d." + property + "}", property));
            }
            assertEquals(sortedByPosition(columnList, byColumn), sortedByPosition(valueList, byValue),
                    "健康列在写列清单与写值清单里的位次不一致——会静默把一个值写进另一列");
        }

        /**
         * 健康结论<b>不得</b>进 record_json / detail_json。它是随验证前进的派生值，
         * 落进 payload 就冻结成上次发布时刻的旧结论——比 null 更坏（错的值看不出是错的）。
         * 这也是投影表必须真的加四列、而不能靠 detail_json 顶过去的原因。
         */
        @Test
        void detailJsonIsNotUsedAsABackdoorForHealth() throws IOException {
            String flat = read(MAPPER_XML).replaceAll("\\s+", " ");
            assertFalse(flat.contains("detail_json ->> 'health"),
                    "有人用 detail_json ->> 'health*' 顶替真列——payload 里的健康值是冻结的旧结论");
            assertFalse(flat.contains("detail_json->>'health"),
                    "有人用 detail_json->>'health*' 顶替真列——payload 里的健康值是冻结的旧结论");
        }

        /**
         * 🔴 <b>条件写回块（{@code <if test="healthState != null">}）交给真 MyBatis 渲染。</b>
         *
         * <p>上面那些断言读的是 XML 文本，证不了动态标签的<b>行为</b>；而一个写坏的
         * {@code <if>} 只会在运行期炸（MyBatis 在装载期解析、在执行期渲染）。这里让真
         * MyBatis 装载本 XML 并对两种入参各渲染一次 SQL，直接断言两条产物：
         * <ol>
         *   <li>健康值算得出来 → SET 里带四列，且逗号位置不把 {@code update_time} 吞掉；</li>
         *   <li>算不出来（healthState 为 null）→ SET 里<b>一列健康列都没有</b>——
         *       写一批 null 会把上次快照轮转算出的结论抹掉，比略旧更坏。</li>
         * </ol>
         * 顺带证明整份 XML 能被 MyBatis 完整装载（含新加的四列与 {@code <if>}）。</p>
         */
        @Test
        void theConditionalHealthWriteBackRendersBothBranchesCorrectly() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(MAPPER_XML)) {
                assertNotNull(input, "缺少资源：" + MAPPER_XML);
                new XMLMapperBuilder(input, configuration, MAPPER_XML,
                        configuration.getSqlFragments()).parse();
            }
            String statementId = "io.github.dengmeiluan.infra.mapper"
                    + ".InfrastructureConnectionSearchDocMapper.updateVerificationColumns";
            assertTrue(configuration.hasStatement(statementId),
                    "MyBatis 没能装载 updateVerificationColumns");
            MappedStatement statement = configuration.getMappedStatement(statementId);

            String withHealth = statement.getBoundSql(params("DEGRADED")).getSql()
                    .replaceAll("\\s+", " ");
            for (String property : healthProperties()) {
                assertTrue(withHealth.contains(columnOf(property) + " = ?"),
                        "健康算得出来时 SET 里却没有 " + columnOf(property) + ": " + withHealth);
            }
            assertTrue(withHealth.contains(", update_time = CURRENT_TIMESTAMP"),
                    "条件块的逗号位置把 update_time 吞掉了: " + withHealth);

            String withoutHealth = statement.getBoundSql(params(null)).getSql()
                    .replaceAll("\\s+", " ");
            for (String property : healthProperties()) {
                assertFalse(withoutHealth.contains(columnOf(property)),
                        "健康算不出来时仍在写 " + columnOf(property)
                                + "——写一批 null 会抹掉上次轮转算出的结论: " + withoutHealth);
            }
            assertTrue(withoutHealth.contains("connectivity_status = ?")
                            && withoutHealth.contains("update_time = CURRENT_TIMESTAMP"),
                    "健康那块跳过时把验证列本身也带没了: " + withoutHealth);
        }

        private static Map<String, Object> params(String healthState) {
            Map<String, Object> params = new HashMap<>();
            params.put("origin", "DEFAULT");
            params.put("connectionId", "conn-1");
            params.put("snapshotVersion", "snapshot-v1");
            params.put("connectivityStatus", "UNREACHABLE");
            params.put("latencyMs", 88L);
            params.put("lastVerifiedAt", null);
            params.put("healthState", healthState);
            params.put("healthReasonCode", "TARGET_UNREACHABLE");
            params.put("healthReasonText", "目标连接不可达，请检查网络与安全组");
            params.put("healthNextAction", "RETRY_VERIFY");
            return params;
        }

        private static String indexKey(String haystack, String needle, String property) {
            assertTrue(haystack.contains(needle),
                    "清单里找不到 " + property + " 对应的 " + needle);
            return needle;
        }

        private static List<String> sortedByPosition(String haystack, List<String> needles) {
            List<String> sorted = new ArrayList<>(needles);
            sorted.sort((a, b) -> Integer.compare(haystack.indexOf(a), haystack.indexOf(b)));
            List<String> normalized = new ArrayList<>();
            for (String needle : sorted) {
                // 归一成属性名，让两份清单（列名 vs #{d.属性}）可比
                normalized.add(needle.replace("#{d.", "").replace("}", "").replace("_", "")
                        .toLowerCase(Locale.ROOT));
            }
            return normalized;
        }

        private static String between(String text, String start, String end) {
            int from = text.indexOf(start);
            assertTrue(from >= 0, "XML 里找不到片段: " + start);
            int to = text.indexOf(end, from);
            assertTrue(to > from, "XML 里找不到片段收尾: " + end);
            return text.substring(from + start.length(), to);
        }

        /** Java 8 无 InputStream#readAllBytes / Files.readString，手工缓冲读取。 */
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

        /**
         * 按 {@code InfrastructureSchemaScriptRunner} 的口径丢掉 {@code --} 行注释，
         * 只留真正会被执行的语句（行尾分号切分）。
         *
         * <p><b>为什么必须剥注释</b>：本迁移的文件头逐字解释了「索引为什么建在
         * {@code lower(health_state)} 上」「四个列名各是什么」，对整个文件断言
         * {@code contains} 会因为注释里就有这些字符串而<b>永远为真</b>——变异检查实测过：
         * 把索引改回裸列，未剥注释的那一版断言依然是绿的。</p>
         */
        private List<String> statementList(String path) throws IOException {
            List<String> statements = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            for (String line : read(path).split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                current.append(trimmed).append(' ');
                if (trimmed.endsWith(";")) {
                    statements.add(current.toString().trim().toLowerCase(Locale.ROOT));
                    current.setLength(0);
                }
            }
            assertTrue(!statements.isEmpty(), "剥掉注释后一条语句都没有：" + path);
            return statements;
        }

        /** 取值域字面量（大写四态）需保留原大小写，故单独一份不小写化的拼接。 */
        private String statementsPreservingCase(String path) throws IOException {
            StringBuilder kept = new StringBuilder();
            StringBuilder current = new StringBuilder();
            for (String line : read(path).split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                current.append(trimmed).append(' ');
                if (trimmed.endsWith(";")) {
                    kept.append(current.toString().trim()).append('\n');
                    current.setLength(0);
                }
            }
            return kept.toString();
        }
    }


    // ──── UnifiedSearchDocMigrationTest ────

    /**
     * V11（PG）/ V8（MySQL）统一搜索文档迁移的契约测试（Task 8）。
     * 断言方式与 {@code FacetValueMigrationTest} / {@code ConnectionHealthMigrationTest} 同构：
     * 迁移无法在单测里真连库执行，文本契约是这一层唯一可自动化的守卫。
     * 同时承担 {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言，
     * 把两个新增迁移纳入「行尾分号切分器」守卫的覆盖。
     */
    static class UnifiedSearchDocMigrationTest {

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

}

package io.github.dengmeiluan.infra.schema;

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
class FacetValueSqlExecutionTest {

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
        ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime() + ";" + mode);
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
        ds.setURL("jdbc:h2:mem:facet_backfill_" + System.nanoTime() + ";MODE=PostgreSQL");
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

package io.github.dengmeiluan.infra.schema;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.core.InfrastructureSavedViewCodec;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * SavedViewSchemaTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see SavedViewSqlExecutionTest
 * @see SavedViewMigrationTest
 */
@Suite
@SelectClasses({SavedViewSchemaTests.SavedViewSqlExecutionTest.class, SavedViewSchemaTests.SavedViewMigrationTest.class})
public final class SavedViewSchemaTests {
    private SavedViewSchemaTests() {
    }

    // ──── SavedViewSqlExecutionTest ────

    /**
     * 「常用视图」迁移的<b>真执行</b>测试（Task 10）：把 V13 真的丢给一个数据库跑一遍。
     *
     * <p><b>为什么必须有这一层</b>：本任务的三个口径只存在于 SQL 里，纯函数层一个都验不到——
     * <ol>
     *   <li>「同一用户同一页面域内视图不重名」＝ 唯一键；</li>
     *   <li>「视图是私有的」＝ WHERE user_id；</li>
     *   <li>「存不进读不回来的页面域」＝ scope 的 CHECK。</li>
     * </ol>
     * 账本「待真库冒烟清单」里已经积了三条「从未被任何引擎执行过」的迁移；
     * V13 是纯 DDL、不含 bm25/jieba，H2 能跑，没有理由再往那张清单上加一条。</p>
     *
     * <p><b>实测结果：V13 全文在 H2 {@code MODE=PostgreSQL} 下逐字原样跑通，零条被跳过</b>
     * （{@link #EXPECTED_SKIPS} 是空数组，且循环真的会在多出任何一条时变红）。
     * 含 {@code GENERATED ALWAYS AS IDENTITY}、{@code CURRENT_TIMESTAMP(3)} 默认值、
     * {@code COMMENT ON TABLE/COLUMN}、命名 UNIQUE / CHECK 约束。</p>
     *
     * <h3>后半段：mapper 正本 SQL 的真执行（Task 10 接通）</h3>
     * <p>前半段跑的是<b>手写</b>的等价 SQL，只能证明「表这么建是能用的」。
     * 接通读写链之后，「A 读不到 / 删不掉 B 的视图」这条产品口径的证人必须落在
     * <b>正本 SQL</b> 上，故后半段用真 MyBatis 装载
     * {@code InfrastructureSavedViewMapper.xml} 并通过 mapper 接口执行：
     * {@link #oneUserCannotReadAnotherUsersViewsThroughTheProductionMapperSql()} 与
     * {@link #oneUserCannotDeleteAnotherUsersViewEvenHoldingItsPrimaryKey()}。
     * 顺带证明只有真 MyBatis 才证得了的两件事：resultMap 列映射真的生效
     * （刻意不开 {@code mapUnderscoreToCamelCase}，与生产一致），XML 能被完整装载。</p>
     *
     * <h3>🔴 一处真实盲区：{@code upsert} 的 {@code ON CONFLICT ... DO UPDATE SET} 在 H2 上无法执行</h3>
     * <p><b>实测</b>（不是读文档）：H2 只认 {@code ON CONFLICT DO NOTHING}，带列清单的
     * {@code DO UPDATE} 报 {@code Syntax error ... expected "DO" [42001-200]}。
     * 因此 <b>{@code upsert} 的正本 SQL 从未被任何引擎执行过</b>——与
     * {@code UserRecentSqlExecutionTest} 记的是同一堵墙，同一处待真库冒烟。</p>
     *
     * <p>应对不是放弃覆盖，而是把 upsert 拆成两个 H2 可执行的半程：
     * <ul>
     *   <li>「冲突会不会发生」→ {@link #uniqueKeyRejectsDuplicateNamesWithinOneUserAndScope()}
     *       用裸 INSERT 真撞唯一键；</li>
     *   <li>「冲突分支干了什么」→ {@link #CONFLICT_UPDATE_HALF} 作为独立 UPDATE 执行，
     *       实测 {@code filter_json} 落新值、{@code update_time} 真前进、
     *       {@code create_time} 不动。</li>
     * </ul>
     * <b>未覆盖的残余风险</b>：两个半程之间的原子性、以及并发下 {@code ON CONFLICT}
     * 的行锁行为。那只能靠真库冒烟，如实记账。
     * {@link #theRealUpsertStillCannotRunOnH2SoTheSplitBelowIsStillNecessary()} 会在 H2
     * 某天支持它时变红，提醒把拆分改回正本。</p>
     *
     * <p><b>通用局限</b>（口径同 {@code UserRecentSqlExecutionTest}）：H2 的
     * {@code MODE=PostgreSQL} 只是<b>部分</b>兼容层，关键字表、保留字判定、约束报错口径
     * 都与真库有差异。本类绿灯只提高信心，<b>不构成保证</b>；
     * 真正的保证只能来自对真库的一次冒烟。</p>
     */
    static class SavedViewSqlExecutionTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V13__saved_view.sql";

        /** V20 把 scope 的 CHECK 放宽到两个域——「表在库里的终态」= V13 + V20。 */
        private static final String PG_V20 =
                "infra-schema-pg/V20__saved_view_resource_locator_scope.sql";

        /** mapper 正本 XML：下半段的三个用例跑的是它，不是手抄的等价 SQL。 */
        private static final String MAPPER_XML =
                "mapper/infrastructure/InfrastructureSavedViewMapper.xml";

        /**
         * H2 在 {@code MODE=PostgreSQL} 下<b>实测</b>不支持、被本类跳过的 V13 语句片段。
         * <b>实测为空</b>：V13 全文逐字原样跑通。一旦这里需要加东西，说明该语句在本仓库
         * 从未被任何引擎执行过，必须在报告与文件头里如实记为盲区。
         */
        private static final String[] EXPECTED_SKIPS = {};

        private static final String INSERT =
                "INSERT INTO infra_saved_view (user_id, scope, name, filter_json)"
                        + " VALUES (?, ?, ?, ?)";

        /** 唯一的读形状：本人 + 本页面域，按名有序。 */
        private static final String LIST =
                "SELECT id, user_id, scope, name, filter_json, create_time, update_time"
                        + " FROM infra_saved_view"
                        + " WHERE user_id = ? AND scope = ?"
                        + " ORDER BY name";

        /**
         * {@code upsert} 冲突半程的 H2 可执行替身。
         * 正本写 {@code filter_json = EXCLUDED.filter_json}，{@code EXCLUDED} 只在
         * {@code ON CONFLICT} 内部存在，故这里由绑定参数扮演它——这是本类与正本
         * 唯一一处刻意的形态差异，其余（{@code update_time = CURRENT_TIMESTAMP(3)}、
         * 以及 {@code create_time} 不出现）逐字相同，由
         * {@link #xmlKeepsTheShapeThisTestExercises()} 防漂移。
         */
        private static final String CONFLICT_UPDATE_HALF =
                "UPDATE infra_saved_view SET filter_json = ?, update_time = CURRENT_TIMESTAMP(3)"
                        + " WHERE user_id = ? AND scope = ? AND name = ?";

        /** 把两个时间列拨到一个固定的过去时刻，让「谁动了谁没动」不依赖墙上时钟。 */
        private static final String BACKDATE =
                "UPDATE infra_saved_view SET create_time = ?, update_time = ?"
                        + " WHERE user_id = ? AND scope = ? AND name = ?";

        @Test
        void migrationActuallyRunsOnH2PostgresMode() throws Exception {
            try (Connection conn = h2("saved_view_pg")) {
                List<String> skipped = applyScript(conn, read(PG_SCRIPT));
                for (String skip : skipped) {
                    assertTrue(isExpectedSkip(skip),
                            "出现了预期外的、H2 无法执行的 V13 语句，本类的「已实测」结论不再覆盖它，"
                                    + "请人工确认：" + skip);
                }
                assertTrue(tableExists(conn), PG_SCRIPT
                        + " 未能在 H2 MODE=PostgreSQL 下建出 infra_saved_view；被跳过的：" + skipped);

                // 默认值必须真的生效：两个时间列都不由写侧提供
                insert(conn, "77", "connections", "生产异常", filterJson());
                try (PreparedStatement ps = conn.prepareStatement(LIST)) {
                    ps.setString(1, "77");
                    ps.setString(2, "connections");
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next(), "刚写入的视图读不回来");
                        assertTrue(rs.getLong("id") > 0L, "GENERATED ALWAYS AS IDENTITY 未生成主键");
                        assertNotNull(rs.getTimestamp("create_time"), "create_time 默认值未生效");
                        assertNotNull(rs.getTimestamp("update_time"), "update_time 默认值未生效");
                        assertEquals(filterJson(), rs.getString("filter_json"),
                                "filter_json 落库后与编码不逐字相同——TEXT 列被截断或转义了");
                    }
                }
            }
        }

        /**
         * <b>视图是私有的</b>：读路径必须靠 {@code WHERE user_id} 隔离。
         * 这条断言是「A 读不到 B 的视图」在 SQL 侧唯一的证人——没有 shared 列，
         * 也就没有任何一条合法路径能读到别人的视图。
         */
        @Test
        void viewsArePrivateSoAnotherUserSeesNothing() throws Exception {
            try (Connection conn = h2("saved_view_private")) {
                applyScript(conn, read(PG_SCRIPT));

                insert(conn, "77", "connections", "生产异常", filterJson());
                insert(conn, "88", "connections", "测试环境", "{\"environments\":[\"uat\"]}");

                assertEquals("[生产异常]", list(conn, "77", "connections"));
                assertEquals("[测试环境]", list(conn, "88", "connections"),
                        "WHERE user_id 失效会让所有人共用一份常用视图");
                assertEquals("[]", list(conn, "99", "connections"),
                        "查一个没有视图的用户必须返回空，而不是别人的视图");
            }
        }

        /**
         * 唯一键的粒度：同一用户同一页面域内不许重名；换个用户或换个页面域就不再冲突。
         * 少了它，用户列表里会出现两个一模一样的名字，点开是不同的条件。
         */
        @Test
        void uniqueKeyRejectsDuplicateNamesWithinOneUserAndScope() throws Exception {
            try (Connection conn = h2("saved_view_uk")) {
                applyScript(conn, read(PG_SCRIPT));

                insert(conn, "77", "connections", "生产异常", filterJson());

                SQLException rejection = null;
                try {
                    // 条件不同也不行——重名本身就是问题
                    insert(conn, "77", "connections", "生产异常", "{\"environments\":[\"uat\"]}");
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection, "唯一键没拦住重名视图");
                assertTrue(String.valueOf(rejection.getMessage()).toUpperCase(Locale.ROOT)
                                .contains("UK_INFRA_SAVED_VIEW"),
                        "拒绝原因不是那个具名唯一约束，而是别的什么：" + rejection.getMessage());

                // 另一个用户可以用同一个名字——唯一键必须含 user_id
                insert(conn, "88", "connections", "生产异常", filterJson());
                assertEquals("[生产异常]", list(conn, "88", "connections"));

                // 同一用户存同一组条件、换个名字是合法的：
                // filter_json 上刻意没有唯一约束（TEXT 索引有行大小上限，且改名过渡期是正当用法）
                insert(conn, "77", "connections", "生产异常（旧）", filterJson());
                assertEquals("[生产异常, 生产异常（旧）]", list(conn, "77", "connections"));
            }
        }

        /**
         * DB 必须兜住 scope 取值域：多一个没有编解码器的页面域，就是一条能写进去、
         * 读回来却解不开的行——用户存了个视图，打开时什么也没有。
         * 终态 = V13 建表 + V20 放宽 CHECK 到两个域，两个脚本一起应用。
         */
        @Test
        void checkConstraintRejectsScopesThatHaveNoCodec() throws Exception {
            try (Connection conn = h2("saved_view_check")) {
                applyScript(conn, read(PG_SCRIPT));
                applyScript(conn, read(PG_V20));

                SQLException rejection = null;
                try {
                    insert(conn, "77", "resources", "资源视图", filterJson());
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection,
                        "CHECK 没拦住 resources —— 该页面域没有编解码器，存进去就读不回来");
                assertTrue(String.valueOf(rejection.getMessage()).toUpperCase(Locale.ROOT)
                                .contains("CHK_INFRA_SAVED_VIEW_SCOPE"),
                        "拒绝原因不是那个具名 CHECK 约束：" + rejection.getMessage());

                // 有编解码器的页面域必须被放行，否则 CHECK 写窄了
                for (String scope : InfrastructureSavedViewCodec.supportedScopes()) {
                    insert(conn, "77", scope, "视图-" + scope, filterJson());
                }
                assertEquals(InfrastructureSavedViewCodec.supportedScopes().size(),
                        rowCount(conn, "77"), "CHECK 比编解码器窄，合法的页面域被挡在门外");
            }
        }

        /**
         * 🔴 V20 的幂等在<b>重启语义</b>下验证：runner 每次启动重跑全部 V*.sql
         * 且任一语句失败即抛启动异常（InfrastructureSchemaScriptRunner:34-38），
         * 所以「V13+V20 连续应用两次、第二次零失败」不是锦上添花——是第二次启动
         * 能不能起来的全部答案。裸 ADD CONSTRAINT 第二次会撞「约束已存在」直接炸。
         */
        @Test
        void v20SurvivesTheRestartingRunnerWithoutAnyFailedStatement() throws Exception {
            try (Connection conn = h2("saved_view_v20_idempotent")) {
                applyScript(conn, read(PG_SCRIPT));
                List<String> firstPass = applyScript(conn, read(PG_V20));
                List<String> secondPass = applyScript(conn, read(PG_V20));

                assertTrue(firstPass.isEmpty() && secondPass.isEmpty(),
                        "V20 两次执行出现了失败语句（runner 语义下=启动失败）：首次="
                                + firstPass + " 重启=" + secondPass);
                // 终态不因重复执行漂移：两域放行、无编解码器的域仍拒
                for (String scope : InfrastructureSavedViewCodec.supportedScopes()) {
                    insert(conn, "77", scope, "重启后视图-" + scope, filterJson());
                }
                SQLException rejection = null;
                try {
                    insert(conn, "77", "resources", "重启后资源视图", filterJson());
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection, "重复执行后 CHECK 取值域漂了——resources 被放行");
            }
        }

        // ================================================================ 真 mapper
        // 上面四个用例跑的是**手写**的等价 SQL，只能证明「表这么建是能用的」。
        // 下面三个用例跑的是 InfrastructureSavedViewMapper.xml 里的**正本 SQL**，
        // 经真 MyBatis 装载、真数据库执行——「A 读不到 / 删不掉 B 的视图」这条
        // 产品口径的证人在这里，不在文本守卫里。
        // 文本守卫（InfrastructureSavedViewMapperContractTest）抓「WHERE 条件被删掉」，
        // 这三条抓「条件写了但写错」——两层缺一不可。

        /** A 的 user_id。用两个明显不同的串，断言失败时一眼看得出串错了哪边。 */
        private static final String ALICE = "77";
        private static final String BOB = "88";

        /**
         * 🔴 <b>A 读不到 B 的视图</b>——跑的是 mapper 正本 SQL，不是手抄的等价物。
         *
         * <p>顺带证明两件只有真 MyBatis 才能证明的事：
         * {@code resultMap} 的列映射真的生效（未开 {@code mapUnderscoreToCamelCase}，
         * 漏列会静默落 null），以及 XML 能被 MyBatis 完整装载。</p>
         */
        @Test
        void oneUserCannotReadAnotherUsersViewsThroughTheProductionMapperSql() throws Exception {
            JdbcDataSource ds = h2DataSource("saved_view_mapper_read");
            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, ALICE, "connections", "生产异常", filterJson());
                insert(conn, BOB, "connections", "B 的私有视图", "{\"environments\":[\"uat\"]}");

                try (SqlSession session = mybatis(ds).openSession(true)) {
                    InfrastructureSavedViewMapper mapper =
                            session.getMapper(InfrastructureSavedViewMapper.class);

                    List<InfrastructureSavedView> mine =
                            mapper.listByUserAndScope(ALICE, "connections");
                    assertEquals(1, mine.size(), "A 读到的行数不对——WHERE user_id 没起作用");
                    for (InfrastructureSavedView row : mine) {
                        assertEquals(ALICE, row.getUserId(),
                                "A 的列表里混进了别人的视图：" + row.getName());
                    }
                    assertEquals("生产异常", mine.get(0).getName());

                    // resultMap 真的把 snake_case 列搬进了驼峰属性
                    assertEquals(filterJson(), mine.get(0).getFilterJson(),
                            "filter_json 读回来与写入不逐字相同——resultMap 漏列会静默落 null");
                    assertNotNull(mine.get(0).getId(), "id 未映射");
                    assertNotNull(mine.get(0).getCreateTime(), "create_time 未映射");
                    assertNotNull(mine.get(0).getUpdateTime(), "update_time 未映射");

                    // B 那边同理，且看不到 A 的
                    List<InfrastructureSavedView> bobs =
                            mapper.listByUserAndScope(BOB, "connections");
                    assertEquals(1, bobs.size());
                    assertEquals("B 的私有视图", bobs.get(0).getName());

                    // 一个一条视图都没有的用户必须拿到空列表，而不是别人的
                    assertTrue(mapper.listByUserAndScope("99", "connections").isEmpty(),
                            "没有视图的用户读到了东西——那只能是别人的");
                }
            }
        }

        /**
         * 🔴 <b>A 删不掉 B 的视图</b>，哪怕 A 手里就拿着 B 那行的主键。
         *
         * <p>这不是理论威胁：{@code id} 是 {@code GENERATED ALWAYS AS IDENTITY}，
         * 从 1 开始连续自增，猜它不需要任何技巧——把自己的 id 减一就行。</p>
         */
        @Test
        void oneUserCannotDeleteAnotherUsersViewEvenHoldingItsPrimaryKey() throws Exception {
            JdbcDataSource ds = h2DataSource("saved_view_mapper_delete");
            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, ALICE, "connections", "生产异常", filterJson());
                insert(conn, BOB, "connections", "B 的私有视图", "{\"environments\":[\"uat\"]}");

                try (SqlSession session = mybatis(ds).openSession(true)) {
                    InfrastructureSavedViewMapper mapper =
                            session.getMapper(InfrastructureSavedViewMapper.class);

                    Long bobsViewId = mapper.listByUserAndScope(BOB, "connections").get(0).getId();

                    assertEquals(0, mapper.deleteByIdAndUser(bobsViewId, ALICE),
                            "A 拿着 B 的主键删掉了行——DELETE 只按主键匹配，"
                                    + "而 id 是连续自增的，猜它不需要任何技巧");
                    assertEquals(1, mapper.listByUserAndScope(BOB, "connections").size(),
                            "B 的视图被别人删掉了");

                    // 反向：B 自己删得掉，否则上面的 0 只是「这条 SQL 根本删不动任何东西」
                    assertEquals(1, mapper.deleteByIdAndUser(bobsViewId, BOB),
                            "本人也删不掉自己的视图——那上面那个 0 什么也没证明");
                    assertTrue(mapper.listByUserAndScope(BOB, "connections").isEmpty());

                    // A 的视图全程没被波及
                    assertEquals(1, mapper.listByUserAndScope(ALICE, "connections").size());
                }
            }
        }

        /**
         * 🔴 <b>盲区守门员</b>：{@code upsert} 的正本 SQL 在 H2 上<b>跑不了</b>。
         *
         * <p><b>实测</b>（不是读文档）：H2 {@code MODE=PostgreSQL} 只认
         * {@code ON CONFLICT DO NOTHING}，带列清单的 {@code DO UPDATE} 报
         * {@code Syntax error ... expected "DO" [42001-200]}——与
         * {@code UserRecentSqlExecutionTest} 记录的是同一堵墙。</p>
         *
         * <p>本用例断言它<b>仍然</b>跑不了：H2 某天支持了它，这条会变红，
         * 提醒把下面的拆分改回直接跑正本，并删掉类注释里那处盲区说明。</p>
         */
        @Test
        void theRealUpsertStillCannotRunOnH2SoTheSplitBelowIsStillNecessary() throws Exception {
            JdbcDataSource ds = h2DataSource("saved_view_upsert_canary");
            try (Connection conn = ds.getConnection()) {
                applyScript(conn, read(PG_SCRIPT));
                boolean executed = false;
                try (SqlSession session = mybatis(ds).openSession(true)) {
                    session.getMapper(InfrastructureSavedViewMapper.class)
                            .upsert(row(ALICE, "connections", "生产异常", filterJson()));
                    executed = true;
                } catch (RuntimeException expected) {
                    String msg = String.valueOf(expected.getMessage());
                    assertTrue(msg.contains("ON CONFLICT") || msg.contains("expected \"DO\""),
                            "upsert 挂了，但不是因为 H2 不认 ON CONFLICT DO UPDATE，而是别的什么：" + msg);
                }
                assertFalse(executed,
                        "H2 现在能执行 ON CONFLICT ... DO UPDATE SET 了 —— 这是好消息："
                                + "请把下面的拆分改回直接跑 upsert 正本，"
                                + "并删掉类注释与本用例里那处盲区说明");
            }
        }

        /**
         * upsert 的<b>冲突半程</b>：把 {@code DO UPDATE SET} 那几行当作独立 UPDATE 跑一遍。
         *
         * <p>覆盖三条只存在于那个 SET 子句里的口径：
         * <ol>
         *   <li>{@code filter_json} 落<b>本次提交</b>的值（正本写 {@code EXCLUDED.filter_json}，
         *       这里由绑定参数扮演它）——写成读表上现值的话，「改完筛选点保存」会变成空操作；</li>
         *   <li>{@code update_time} 真的前进（PG 无列级 {@code ON UPDATE CURRENT_TIMESTAMP}）；</li>
         *   <li>{@code create_time} <b>不动</b>——覆盖条件不等于重新创建。</li>
         * </ol>
         *
         * <p>两个时间列先被拨到一个固定的过去时刻再比对，<b>墙上时钟不进断言路径</b>：
         * 直接比「更新前后的时间戳」会在同一毫秒内完成时随机变红（Task 9 踩过，
         * 那次的对策是把排序抽成纯函数，这次的对策是拨表）。</p>
         *
         * <p><b>冲突会不会发生</b>这半程由
         * {@link #uniqueKeyRejectsDuplicateNamesWithinOneUserAndScope()} 覆盖（真撞唯一键）。
         * <b>未覆盖的残余</b>：两个半程之间的原子性、以及并发下 {@code ON CONFLICT}
         * 的行锁行为——那只能靠真库冒烟，如实记账。</p>
         */
        @Test
        void theConflictBranchOverwritesTheFilterAndAdvancesUpdateTimeButKeepsCreateTime()
                throws Exception {
            try (Connection conn = h2("saved_view_conflict_half")) {
                applyScript(conn, read(PG_SCRIPT));
                insert(conn, ALICE, "connections", "生产异常", filterJson());

                Timestamp longAgo = Timestamp.valueOf("2020-01-01 00:00:00.000");
                backdate(conn, longAgo, ALICE, "connections", "生产异常");

                String resaved = "{\"environments\":[\"uat\"]}";
                try (PreparedStatement ps = conn.prepareStatement(CONFLICT_UPDATE_HALF)) {
                    ps.setString(1, resaved);
                    ps.setString(2, ALICE);
                    ps.setString(3, "connections");
                    ps.setString(4, "生产异常");
                    assertEquals(1, ps.executeUpdate(), "冲突半程没有更新到那一行");
                }

                try (PreparedStatement ps = conn.prepareStatement(LIST)) {
                    ps.setString(1, ALICE);
                    ps.setString(2, "connections");
                    try (ResultSet rs = ps.executeQuery()) {
                        assertTrue(rs.next());
                        assertEquals(resaved, rs.getString("filter_json"),
                                "冲突分支没落本次提交的条件——"
                                        + "用户改完筛选点保存，打开还是旧条件");
                        assertEquals(longAgo, rs.getTimestamp("create_time"),
                                "冲突分支动了 create_time——覆盖条件不等于重新创建，"
                                        + "改掉创建时刻会让「这个视图存在多久了」永远为零");
                        assertTrue(rs.getTimestamp("update_time").after(longAgo),
                                "冲突分支没有推进 update_time——PG 无 ON UPDATE "
                                        + "CURRENT_TIMESTAMP 列级语法，不显式写就永远停在创建时刻");
                        assertFalse(rs.next(), "同名保存追加了新行");
                    }
                }
            }
        }

        /**
         * 反向防漂移：XML 正本仍是本类手抄的那个形状。
         * 抄件与正本漂移时，本类会继续绿灯而生产 SQL 已经变了——
         * 这是 {@code FacetValueSqlExecutionTest} 立下的同款断言。
         *
         * <p>对 {@code upsert} 尤其要紧：它的正本在 H2 上跑不了，
         * 文本是这条 SQL <b>唯一</b>的自动化守卫。</p>
         */
        @Test
        void xmlKeepsTheShapeThisTestExercises() throws IOException {
            String xml = read(MAPPER_XML).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (String fragment : new String[] {
                    "on conflict (user_id, scope, name) do update set",
                    "filter_json = excluded.filter_json",
                    "update_time = current_timestamp(3)",
                    "where user_id = #{userid} and scope = #{scope}",
                    "order by name",
                    "where id = #{id} and user_id = #{userid}"}) {
                assertTrue(xml.contains(fragment),
                        "XML 与本类跑的形状已漂移，缺片段：" + fragment);
            }
        }

        // ------------------------------------------------------------------ 工具

        /**
         * 真 MyBatis：装载 mapper 正本 XML，并<b>刻意保持
         * {@code mapUnderscoreToCamelCase} 为默认的 false</b>——与
         * {@code infrastructureSqlSessionFactory} 一致。开着它会让「resultMap 漏列」
         * 这个失效模式在测试里消失，而生产上照样发生。
         *
         * <p>{@code XMLMapperBuilder.parse()} 会顺带按 namespace 注册 mapper 接口，
         * 不要再 {@code addMapper}（会抛「already registered」）。</p>
         */
        private SqlSessionFactory mybatis(JdbcDataSource ds) throws IOException {
            org.apache.ibatis.session.Configuration cfg =
                    new org.apache.ibatis.session.Configuration(
                            new Environment("h2", new JdbcTransactionFactory(), ds));
            assertTrue(!cfg.isMapUnderscoreToCamelCase(),
                    "本类必须与生产一样不开 mapUnderscoreToCamelCase，否则漏列的失效模式测不出来");
            try (InputStream in = Resources.getResourceAsStream(MAPPER_XML)) {
                assertNotNull(in, "缺少资源：" + MAPPER_XML);
                new XMLMapperBuilder(in, cfg, MAPPER_XML, cfg.getSqlFragments()).parse();
            }
            return new SqlSessionFactoryBuilder().build(cfg);
        }

        /**
         * 与 {@link #h2} 同款，但保留库（{@code DB_CLOSE_DELAY=-1}）：MyBatis 会另开连接，
         * 而 {@code jdbc:h2:mem:} 默认在最后一个连接关闭时把库整个丢掉。
         */
        private JdbcDataSource h2DataSource(String db) {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime()
                    + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
            ds.setUser("sa");
            return ds;
        }

        private InfrastructureSavedView row(String userId, String scope, String name,
                                            String filterJson) {
            InfrastructureSavedView view = new InfrastructureSavedView();
            view.setUserId(userId);
            view.setScope(scope);
            view.setName(name);
            view.setFilterJson(filterJson);
            return view;
        }

        private void backdate(Connection conn, Timestamp at, String userId, String scope, String name)
                throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(BACKDATE)) {
                ps.setTimestamp(1, at);
                ps.setTimestamp(2, at);
                ps.setString(3, userId);
                ps.setString(4, scope);
                ps.setString(5, name);
                assertEquals(1, ps.executeUpdate(), "拨表没有影响到那一行");
            }
        }

        /** 用真的编解码器产出 filter_json——手抄一份 JSON 会让本类与生产编码悄悄漂移。 */
        private String filterJson() {
            InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
            query.setEnvironments(Arrays.asList("prod"));
            query.setHealthStates(Arrays.asList("BLOCKED", "DEGRADED"));
            query.setKeyword("行情");
            return InfrastructureSavedViewCodec.encode(query);
        }

        private Connection h2(String db) throws SQLException {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime() + ";MODE=PostgreSQL");
            ds.setUser("sa");
            return ds.getConnection();
        }

        private void insert(Connection conn, String userId, String scope, String name, String filterJson)
                throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(INSERT)) {
                ps.setString(1, userId);
                ps.setString(2, scope);
                ps.setString(3, name);
                ps.setString(4, filterJson);
                assertEquals(1, ps.executeUpdate(), "写入未影响一行");
            }
        }

        /** 跑一次读路径，返回视图名列表。 */
        private String list(Connection conn, String userId, String scope) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(LIST)) {
                ps.setString(1, userId);
                ps.setString(2, scope);
                List<String> names = new ArrayList<String>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        names.add(rs.getString("name"));
                    }
                }
                return names.toString();
            }
        }

        private int rowCount(Connection conn, String userId) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(
                    "select count(1) from infra_saved_view where user_id = ?")) {
                ps.setString(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        }

        private boolean tableExists(Connection conn) {
            try (Statement st = conn.createStatement()) {
                st.execute("select count(1) from infra_saved_view");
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

        /**
         * 按 InfrastructureSchemaScriptRunner 的口径（行尾分号切分、{@code --} 行注释丢弃）
         * 执行脚本：每条语句先原样执行，失败才记账跳过；建表失败为硬失败。
         */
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

        /** InfrastructureSchemaScriptRunner.splitStatements 的等价实现（行尾分号切分）。 */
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

        /** Java 8 无 InputStream#readAllBytes，手工缓冲读取。 */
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


    // ──── SavedViewMigrationTest ────

    /**
     * V13（PG）「常用视图」迁移的文本契约（Task 10）。
     *
     * <p><b>只有 PG 一侧</b>：{@code InfrastructureProperties:93-96} 写明默认
     * {@code locations = classpath:infra-schema-pg}，旧的 {@code infra-schema}（MySQL 方言）
     * 「废弃保留，仅供存量 MySQL 库的历史追溯，<b>不再被默认装配执行</b>」。
     * 给一个不再被执行的目录新增迁移，等于为一张不存在的表维护第二套 DDL。</p>
     *
     * <p>断言方式与 {@code UserRecentMigrationTest} / {@code FacetValueMigrationTest} 同构，
     * 并承担 {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的等价断言，
     * 把新增迁移纳入「行尾分号切分器」守卫的覆盖。
     * 真执行覆盖另见 {@code SavedViewSqlExecutionTest}。</p>
     */
    static class SavedViewMigrationTest {

        private static final String PG = "infra-schema-pg/V13__saved_view.sql";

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
        void createsTheTableIdempotently() throws IOException {
            assertTrue(body(read(PG)).contains("create table if not exists infra_saved_view"),
                    "必须幂等建表");
        }

        /**
         * 唯一键是「同一个用户不能在同一个页面域下存两个同名视图」的全部依托。
         * 少了它，重名视图会并存，用户在列表里看到两个一模一样的名字，点开是不同的条件。
         */
        @Test
        void uniqueKeyOnUserScopeAndNameIsWhatPreventsDuplicateViewNames() throws IOException {
            String sql = body(read(PG));
            assertTrue(sql.contains("unique (user_id, scope, name)"),
                    "缺 (user_id, scope, name) 唯一键——同名视图会并存");
            assertTrue(sql.contains("uk_infra_saved_view"), "唯一约束需具名，便于 ON CONFLICT 定位");
        }

        /**
         * 实体字段与列声明的对应关系<b>机械比对</b>，不硬编码列清单：
         * 往实体加字段却忘了加列，运行时才在第一次写入时炸；
         * 反过来加了列没加字段，那列永远是默认值。
         *
         * <p>顺带说明为什么这里能靠命名推导：{@code mapUnderscoreToCamelCase}
         * 在本模块<b>未开启</b>（{@code InfrastructureMyBatisConfig}），所以将来写 mapper
         * 必须显式 {@code resultMap}——但实体字段名与列名的 camel/snake 对应关系本身仍成立。</p>
         */
        @Test
        void everyEntityFieldHasAColumnDeclaredInTheMigration() throws IOException {
            String sql = body(read(PG));
            for (Field field : InfrastructureSavedView.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String column = snakeCase(field.getName());
                assertTrue(sql.contains(" " + column + " "),
                        "实体字段 " + field.getName() + " 在 V13 里没有对应列 " + column);
            }
        }

        /**
         * scope 的取值域必须由 DB 兜住，且必须与编解码器支持的域<b>逐字一致</b>。
         * 比对对象是 V13 + V20 的<b>并集</b>：V13 建初版 CHECK，V20 把它放宽到两个域，
         * 「表在库里的终态」由两份迁移共同决定（存量库上 V13 的 IF NOT EXISTS 整段
         * 跳过，改历史迁移对终态无效——CHECK 的修正只能走新版本号）。
         *
         * <p>两处分叉的后果是不对称的：CHECK 比编解码器<b>宽</b>，就会存进能写不能读的行
         * ——用户存了个视图，打开时什么也没有；CHECK 比编解码器<b>窄</b>，
         * 则是写入时的 CHECK 违例。前者静默，后者吵闹，都不该发生。</p>
         */
        @Test
        void checkConstraintValueDomainMatchesTheCodecScopesVerbatim() throws IOException {
            String sql = body(read(PG)) + " " + body(read(
                    "infra-schema-pg/V20__saved_view_resource_locator_scope.sql"));
            assertTrue(sql.contains("chk_infra_saved_view_scope"), "缺 scope 取值域 CHECK 约束");

            Set<String> inSql = new HashSet<String>();
            for (String candidate : InfrastructureSavedViewCodec.supportedScopes()) {
                if (sql.contains("'" + candidate.toLowerCase(Locale.ROOT) + "'")) {
                    inSql.add(candidate);
                }
            }
            assertEquals(new TreeSet<String>(InfrastructureSavedViewCodec.supportedScopes()),
                    new TreeSet<String>(inSql),
                    "CHECK 取值域与编解码器支持的页面域不一致");
        }

        /**
         * V20 的幂等形态是文本契约（正本 SQL 在 H2 上可执行，见 SqlExecutionTest 的
         * 重启语义用例；这里钉「先 DROP IF EXISTS 再同名 ADD」这对结构不被拆散）——
         * 拆散任一半，要么第二次启动撞「约束已存在」炸掉，要么约束永远建不回来。
         */
        @Test
        void v20DropsBeforeItAddsSoTheRestartingRunnerNeverChokes() throws IOException {
            String sql = body(read(
                    "infra-schema-pg/V20__saved_view_resource_locator_scope.sql"));
            assertTrue(sql.contains("drop constraint if exists chk_infra_saved_view_scope"),
                    "V20 缺 DROP CONSTRAINT IF EXISTS——裸 ADD 在第二次启动撞「约束已存在」");
            assertTrue(sql.contains("add constraint chk_infra_saved_view_scope"),
                    "V20 缺同名 ADD CONSTRAINT——约束被删了没建回来");
        }

        /**
         * <b>没有 shared 列是裁定，不是遗漏。</b>后人看到这条断言会先撞上理由，
         * 而不是把它当疏漏「补」回来（同 Task 6b 对 exportFormats 的做法）。
         *
         * <p>理由：{@code filter_json} 里装的是环境、实例名、命名空间这些坐标值本身，
         * 把 B 的视图给 A 看等于泄露这些对象的存在性，而本模块没有对<b>一袋筛选值</b>
         * 做行级授权的判据。要加共享，先补判据。</p>
         */
        @Test
        void hasNoSharedColumnBecauseViewVisibilityIsNotDecidableToday() throws IOException {
            String sql = body(read(PG));
            assertTrue(!sql.contains(" shared "),
                    "出现了 shared 列。共享视图会把 filter_json 里的坐标值（环境/实例名/命名空间）"
                            + "暴露给对这些对象无查看权的用户；本模块没有对一袋筛选值做行级授权的判据。"
                            + "要做共享，先补判据，再加列。");
        }

        /**
         * <b>唯一键之外不该有别的索引。</b>
         *
         * <p>唯一读形状是「WHERE user_id = ? AND scope = ?」，正是唯一键
         * {@code (user_id, scope, name)} 的最左前缀；连「ORDER BY name」也由该索引
         * 直接给出有序结果。再建一个 {@code (user_id, scope)} 索引（简报原文如此）
         * 是同一前缀的重复索引：零读收益，每次写多维护一棵树。</p>
         *
         * <p>这条一旦变红，说明有人加了索引——那需要先说清新的读形状是什么。</p>
         */
        @Test
        void indexSetIsExactlyTheUniqueKeyBecauseItAlreadyCoversTheReadShape() throws IOException {
            String sql = body(read(PG));
            assertTrue(!sql.contains("create index"),
                    "新增了独立索引。唯一键 (user_id, scope, name) 已覆盖唯一的读形状"
                            + "（user_id + scope 是它的最左前缀，ORDER BY name 也由它直接有序），"
                            + "重复索引零读收益、每写多维护一棵树。新读形状请先说明。");
        }

        /** 文件头必须有 -- === 包裹的中文说明块，并写明本任务定下的口径。 */
        @Test
        void carriesChineseHeaderBlockStatingTheOwnershipDecision() throws IOException {
            String sql = read(PG);
            assertTrue(sql.startsWith("-- ==="), "缺 -- === 包裹的文件头说明块");
            String header = headerBlock(sql);
            assertTrue(header.contains("PG"), "文件头必须说明本迁移只写 PG 一侧");
            assertTrue(header.contains("shared"), "文件头必须交代为什么没有 shared 列");
            assertTrue(header.contains("user_id"), "文件头必须交代视图归属口径");
            assertTrue(header.contains("update_time"),
                    "文件头必须写明 PG 无自动刷新、写侧须显式赋值 update_time");
        }

        /**
         * 只写 PG 一侧的裁定必须在仓库里可验证，而不是只写在报告里：
         * MySQL 目录不得出现同名表的迁移。
         */
        @Test
        void deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable() {
            for (int version = 8; version <= 20; version++) {
                assertMigrationAbsent("infra-schema/V" + version + "__saved_view.sql");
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
         * 截取文件开头连续的注释行——第一条非注释非空行起即 DDL 正文，不算「说明」。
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

        /** userId -> user_id。 */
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
         * <p>Task 8 记过一次同类教训（对整个文件断言 {@code contains("update_time")}，
         * 而列声明本身就含这个词，断言永远为真）。本文件头把 {@code user_id}、
         * {@code filter_json}、{@code update_time}、{@code shared} 全都写进了说明块，
         * 拿全文做断言的话：正向断言会在注释上命中（列删了也照样绿），
         * 反向断言（如「不许有 shared 列」）则会被注释里的解释直接判红。
         * 两个方向都失去意义。</p>
         *
         * <p>前后各补一个空格，让 {@code " id "} 这样的词边界断言在首尾列上同样成立。</p>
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

}

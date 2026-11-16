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
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import java.util.HashSet;
import java.util.Set;

/**
 * UserRecentSchemaTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see UserRecentSqlExecutionTest
 * @see UserRecentMigrationTest
 */
@Suite
@SelectClasses({UserRecentSchemaTests.UserRecentSqlExecutionTest.class, UserRecentSchemaTests.UserRecentMigrationTest.class})
public final class UserRecentSchemaTests {
    private UserRecentSchemaTests() {
    }

    // ──── UserRecentSqlExecutionTest ────

    /**
     * 「最近使用」链路的<b>真执行</b>测试（Task 9）：把 V12 迁移与
     * InfrastructureUserRecentMapper.xml 的等价 SQL 真的丢给一个数据库跑一遍。
     *
     * <p><b>为什么必须有这一层</b>：本任务的四个核心产品口径全都<b>只存在于 SQL 里</b>，
     * 纯函数层一个都验不到——
     * <ol>
     *   <li>「同一对象重复访问更新时间戳与计数、不追加新行」＝ 唯一键 + 冲突分支的 SET 子句；</li>
     *   <li>「用户维度隔离」＝ WHERE user_id；</li>
     *   <li>「多久算最近」＝ WHERE last_used_at &gt;= ?；</li>
     *   <li>「保留多少条」＝ 裁尾 DELETE 的子查询。</li>
     * </ol>
     * 只写文本守卫的话，一个语法正确但语义写错的 upsert（例如把 {@code use_count}
     * 写成 {@code EXCLUDED.use_count}，每次覆盖回 1）能一路绿灯到生产。
     *
     * <p><b>实测结果：V12 全文在 H2 {@code MODE=PostgreSQL} 下逐字原样跑通，零条被跳过</b>
     * （{@link #EXPECTED_SKIPS} 是空数组，且循环真的会在多出任何一条时变红）。
     * 含 {@code GENERATED ALWAYS AS IDENTITY}、{@code CURRENT_TIMESTAMP(3)} 默认值、
     * {@code COMMENT ON TABLE/COLUMN}、命名 UNIQUE / CHECK 约束、{@code (a, b DESC)} 复合索引。</p>
     *
     * <h3>🔴 一处真实盲区：{@code ON CONFLICT (...) DO UPDATE SET} 在 H2 上无法执行</h3>
     * <p>实测（不是读文档）：H2 只认 {@code ON CONFLICT DO NOTHING}，带列清单的
     * {@code DO UPDATE} 报 {@code Syntax error ... expected "DO" [42001-200]}。
     * 因此 <b>{@code touch} 的正本 SQL 从未被任何引擎执行过</b>——与账本「待真库冒烟清单」
     * 里 {@code InfrastructureUnifiedSearchDocMapper} 那几条 upsert 同一处盲区。</p>
     *
     * <p>本类的应对不是放弃覆盖，而是<b>把 upsert 拆成两个 H2 可执行的半程</b>，
     * 且两个半程都从生产 SQL 的同一份字符串常量拼出来，不另抄一份：
     * <ul>
     *   <li>「冲突会不会发生」→ {@link #uniqueKeyIsWhatMakesTheConflictBranchFireAtAll()}
     *       用裸 INSERT 撞唯一键，实测被拒；</li>
     *   <li>「冲突分支干了什么」→ {@link #CONFLICT_SET_CLAUSE} 作为独立 UPDATE 执行，
     *       实测 {@code use_count} 递增而非覆盖回 1、{@code last_used_at} 真被刷新。</li>
     * </ul>
     * <b>未覆盖的残余风险</b>：两个半程之间的原子性、以及并发下 {@code ON CONFLICT}
     * 的行锁行为。那只能靠真库冒烟，如实记账。
     * {@link #h2StillCannotRunTheRealUpsertSoTheSplitIsStillNecessary()} 会在 H2
     * 某天支持它时变红，提醒把拆分改回正本。</p>
     *
     * <p><b>通用局限</b>（口径同 FacetValueSqlExecutionTest）：H2 的 {@code MODE=PostgreSQL}
     * 只是**部分**兼容层，关键字表、保留字判定、约束报错口径都与真库有差异。
     * 本类绿灯只提高信心，<b>不构成保证</b>；真正的保证只能来自对真库的一次冒烟。</p>
     */
    static class UserRecentSqlExecutionTest {

        private static final String PG_SCRIPT = "infra-schema-pg/V12__user_recent.sql";
        private static final String MAPPER_XML = "mapper/infrastructure/InfrastructureUserRecentMapper.xml";

        /**
         * H2 在 {@code MODE=PostgreSQL} 下<b>实测</b>不支持、被本类跳过的 V12 语句片段。
         * <b>实测为空</b>：V12 全文逐字原样跑通。一旦这里需要加东西，说明该语句在本仓库
         * 从未被任何引擎执行过，必须在报告与文件头里如实记为盲区。
         */
        private static final String[] EXPECTED_SKIPS = {};

        /**
         * 冲突分支的 SET 子句——<b>整个 upsert 里唯一会静默写错语义的地方</b>，
         * 两个用法（正本文本 / 可执行的 UPDATE 半程）共用这一份，防止抄件漂移：
         * <ul>
         *   <li>写成 {@code EXCLUDED.use_count} → 每次覆盖回 1，平局判据永久失效；</li>
         *   <li>漏掉 {@code last_used_at} → 时间戳停在插入时刻，用过的东西不会浮到最前面。</li>
         * </ul>
         */
        private static final String CONFLICT_SET_CLAUSE =
                "last_used_at = CURRENT_TIMESTAMP(3),"
                        + " use_count = infra_user_recent.use_count + 1";

        /**
         * {@code touch} 的生产正本形状。**H2 执行不了**（见类注释盲区一节），
         * 只用于 {@link #h2StillCannotRunTheRealUpsertSoTheSplitIsStillNecessary()} 与文档。
         */
        private static final String TOUCH_EQUIVALENT =
                "INSERT INTO infra_user_recent (user_id, object_type, object_key, last_used_at, use_count)"
                        + " VALUES (?, ?, ?, CURRENT_TIMESTAMP(3), 1)"
                        + " ON CONFLICT (user_id, object_type, object_key) DO UPDATE SET "
                        + CONFLICT_SET_CLAUSE;

        /** upsert 的插入半程（正本 VALUES 部分逐字相同，去掉 ON CONFLICT 尾巴）。 */
        private static final String TOUCH_INSERT_HALF =
                "INSERT INTO infra_user_recent (user_id, object_type, object_key, last_used_at, use_count)"
                        + " VALUES (?, ?, ?, CURRENT_TIMESTAMP(3), 1)";

        /** upsert 的冲突半程：SET 子句逐字复用 {@link #CONFLICT_SET_CLAUSE}。 */
        private static final String TOUCH_UPDATE_HALF =
                "UPDATE infra_user_recent SET " + CONFLICT_SET_CLAUSE
                        + " WHERE user_id = ? AND object_type = ? AND object_key = ?";

        /** {@code listRecent} 等价物：用户隔离 + 时间窗 + object_type 白名单 + 上限。 */
        private static final String LIST_EQUIVALENT =
                "SELECT id, user_id, object_type, object_key, last_used_at, use_count"
                        + " FROM infra_user_recent"
                        + " WHERE user_id = ?"
                        + "   AND last_used_at >= ?"
                        + "   AND object_type IN (?, ?)"
                        + " ORDER BY last_used_at DESC, use_count DESC"
                        + " LIMIT ?";

        /** {@code prune} 等价物：按用户裁尾，只留最新的 keep 行。 */
        private static final String PRUNE_EQUIVALENT =
                "DELETE FROM infra_user_recent"
                        + " WHERE user_id = ?"
                        + "   AND id NOT IN (SELECT id FROM infra_user_recent"
                        + "                   WHERE user_id = ?"
                        + "                   ORDER BY last_used_at DESC, use_count DESC"
                        + "                   LIMIT ?)";

        /** 把某一行的 last_used_at 拨回过去，用来造「窗口外的旧行」与「时间戳是否真被刷新」的证人。 */
        private static final String BACKDATE =
                "UPDATE infra_user_recent SET last_used_at = ?"
                        + " WHERE user_id = ? AND object_type = ? AND object_key = ?";

        @Test
        void migrationAndMapperSqlActuallyRunOnH2PostgresMode() throws Exception {
            try (Connection conn = h2("user_recent_pg")) {
                List<String> skipped = applyScript(conn, read(PG_SCRIPT));
                for (String skip : skipped) {
                    assertTrue(isExpectedSkip(skip),
                            "出现了预期外的、H2 无法执行的 V12 语句，本类的「已实测」结论不再覆盖它，"
                                    + "请人工确认：" + skip);
                }
                assertTrue(tableExists(conn), PG_SCRIPT
                        + " 未能在 H2 MODE=PostgreSQL 下建出 infra_user_recent；被跳过的：" + skipped);

                // ---- 口径 1：同一对象重复访问 → 更新时间戳与计数，不追加新行 ----
                touch(conn, "77", "CONNECTION", "conn-1");
                assertEquals(1, rowCount(conn, "77"), "第一次访问应插入一行");

                // 把它拨回一小时前，这样「时间戳是否真被刷新」才有可观测的证人
                // （毫秒精度下连续两条语句的 CURRENT_TIMESTAMP 可能逐字相同，比大小抓不到回归）。
                Timestamp anHourAgo = new Timestamp(System.currentTimeMillis() - 3600_000L);
                backdate(conn, anHourAgo, "77", "CONNECTION", "conn-1");

                touch(conn, "77", "CONNECTION", "conn-1");
                assertEquals(1, rowCount(conn, "77"),
                        "重复访问同一对象追加了新行——唯一键或冲突分支失效，"
                                + "「最近使用」会被同一个对象刷满");
                assertEquals(2L, useCount(conn, "77", "conn-1"),
                        "重复访问未累加 use_count —— SET 子句把计数覆盖回去了"
                                + "（EXCLUDED.use_count 而不是表上现值）");
                assertTrue(lastUsedAt(conn, "77", "conn-1").after(anHourAgo),
                        "重复访问未刷新 last_used_at —— 用过的东西不会浮到最近使用的最前面");

                // 不同对象各占一行
                touch(conn, "77", "CONNECTION", "conn-2");
                touch(conn, "77", "PLATFORM_LINK", "42");
                assertEquals(3, rowCount(conn, "77"));

                // 同一 object_key 在不同 object_type 下是两个对象，唯一键必须含 object_type
                touch(conn, "77", "RESOURCE", "conn-2");
                assertEquals(4, rowCount(conn, "77"),
                        "唯一键必须含 object_type，否则连接与资源的同名键会互相覆盖");

                // 把三行拨到一个**明确的时间阶梯**上再断言顺序。
                // 不能靠插入顺序：CURRENT_TIMESTAMP(3) 是毫秒精度，连续几条 touch 常落在
                // 同一毫秒里，此时 use_count 也全是 1 —— 那是一个真正的平局，DB 返回什么
                // 顺序都对。第一版就是这么写的，实测拿到的顺序与插入序不同（这本身是个
                // 值得记下的事实：同一毫秒内取用的两个对象，相对顺序不确定）。
                long now = System.currentTimeMillis();
                backdate(conn, new Timestamp(now - 3 * 3600_000L), "77", "CONNECTION", "conn-1");
                backdate(conn, new Timestamp(now - 2 * 3600_000L), "77", "CONNECTION", "conn-2");
                backdate(conn, new Timestamp(now - 1 * 3600_000L), "77", "PLATFORM_LINK", "42");

                // ---- 口径 2：用户维度隔离 ----
                touch(conn, "88", "CONNECTION", "conn-1");
                assertEquals(1, rowCount(conn, "88"), "另一个用户的历史必须是独立的行");
                assertEquals(1L, useCount(conn, "88", "conn-1"),
                        "另一个用户访问同一对象不应累加到第一个用户的计数上");

                Timestamp epoch = new Timestamp(0L);
                assertEquals("[]", list(conn, "99", epoch, "CONNECTION", "PLATFORM_LINK", 8),
                        "查一个没有历史的用户必须返回空，而不是别人的历史");
                assertEquals("[CONNECTION/conn-1]", list(conn, "88", epoch,
                                "CONNECTION", "PLATFORM_LINK", 8),
                        "WHERE user_id 失效会让所有人共用一份「最近使用」");

                // ---- 口径 3：object_type 白名单下推（RESOURCE 因行级授权缺口不放行）----
                assertEquals("[PLATFORM_LINK/42, CONNECTION/conn-2, CONNECTION/conn-1]",
                        list(conn, "77", epoch, "CONNECTION", "PLATFORM_LINK", 8),
                        "白名单外的 RESOURCE 行漏了出来，或时间倒序失效");
                assertEquals("[CONNECTION/conn-2, CONNECTION/conn-1]",
                        list(conn, "77", epoch, "CONNECTION", "CONNECTION", 8),
                        "只给连接权限时不该读回平台链接");

                // ---- 口径 4：时间窗 ----
                Timestamp thirtyOneDaysAgo =
                        new Timestamp(System.currentTimeMillis() - 31L * 86400_000L);
                backdate(conn, thirtyOneDaysAgo, "77", "CONNECTION", "conn-1");
                Timestamp thirtyDayCutoff =
                        new Timestamp(System.currentTimeMillis() - 30L * 86400_000L);
                assertEquals("[PLATFORM_LINK/42, CONNECTION/conn-2]",
                        list(conn, "77", thirtyDayCutoff, "CONNECTION", "PLATFORM_LINK", 8),
                        "31 天前用过的对象仍出现在「最近使用」里——时间窗没有下推");

                // limit 真的截断
                assertEquals("[PLATFORM_LINK/42]",
                        list(conn, "77", epoch, "CONNECTION", "PLATFORM_LINK", 1),
                        "LIMIT 未生效");

                // ---- 口径 5：裁尾 ----
                for (int index = 0; index < 10; index++) {
                    touch(conn, "55", "CONNECTION", "bulk-" + index);
                }
                assertEquals(10, rowCount(conn, "55"));
                assertEquals(7, prune(conn, "55", 3), "裁尾应删掉 10-3=7 行");
                assertEquals(3, rowCount(conn, "55"), "裁尾后应只剩 keep 行");
                assertEquals(4, rowCount(conn, "77"), "裁尾必须限定在本用户内，不得动别人的历史");
            }
        }

        /**
         * {@code ORDER BY ... use_count DESC} 这一档在 SQL 侧也必须有牙：
         * 把两行拨到**逐字相同**的时间戳上，取用次数多的那个必须在前。
         * 主用例里的时间阶梯让所有行时间互不相同，那条路径压根走不到这一档。
         */
        @Test
        void useCountBreaksTheTieWhenTimestampsAreIdentical() throws Exception {
            try (Connection conn = h2("user_recent_tie")) {
                applyScript(conn, read(PG_SCRIPT));

                touch(conn, "66", "CONNECTION", "tie-a");
                touch(conn, "66", "CONNECTION", "tie-b");
                touch(conn, "66", "CONNECTION", "tie-b");
                assertEquals(1L, useCount(conn, "66", "tie-a"));
                assertEquals(2L, useCount(conn, "66", "tie-b"));

                Timestamp sameInstant = new Timestamp(System.currentTimeMillis() - 60_000L);
                backdate(conn, sameInstant, "66", "CONNECTION", "tie-a");
                backdate(conn, sameInstant, "66", "CONNECTION", "tie-b");

                assertEquals("[CONNECTION/tie-b, CONNECTION/tie-a]",
                        list(conn, "66", new Timestamp(0L), "CONNECTION", "CONNECTION", 8),
                        "时间戳相同时未按 use_count 降序 —— 平局判据在 SQL 侧失效");
            }
        }

        /**
         * upsert 的前提：唯一键必须真的拒绝重复的裸 INSERT。
         * 若唯一键没建出来，{@code ON CONFLICT} 永远不会触发，upsert 静默退化成 INSERT，
         * 一个用户反复复制同一条连接串就会把自己的「最近使用」刷成同一个对象的八行。
         */
        @Test
        void uniqueKeyIsWhatMakesTheConflictBranchFireAtAll() throws Exception {
            try (Connection conn = h2("user_recent_uk")) {
                applyScript(conn, read(PG_SCRIPT));

                insertOnly(conn, "77", "CONNECTION", "conn-1");
                SQLException rejection = null;
                try {
                    insertOnly(conn, "77", "CONNECTION", "conn-1");
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection, "唯一键没拦住重复行——ON CONFLICT 分支将永远不触发");
                assertTrue(String.valueOf(rejection.getMessage()).toUpperCase(Locale.ROOT)
                                .contains("UK_INFRA_USER_RECENT"),
                        "拒绝原因不是那个具名唯一约束，而是别的什么：" + rejection.getMessage());

                // 换一个 object_type 就不再冲突 —— 唯一键的粒度正确
                insertOnly(conn, "77", "RESOURCE", "conn-1");
                assertEquals(2, rowCount(conn, "77"));
            }
        }

        /**
         * DB 侧必须兜住 object_type 取值域：多一个未登记的类型在渲染层就是点不开的死条目。
         *
         * <p>用<b>裸 INSERT</b> 而不是 upsert 正本来验：正本在 H2 上是语法错误，
         * 拿它来验 CHECK 会得到一条「因为语法错所以通过」的假绿灯（本类第一版就是这样，
         * 被拆分 upsert 时发现）。这里额外断言拒绝原因确实是那个具名 CHECK。</p>
         */
        @Test
        void checkConstraintRejectsUnregisteredObjectTypes() throws Exception {
            try (Connection conn = h2("user_recent_check")) {
                applyScript(conn, read(PG_SCRIPT));

                SQLException rejection = null;
                try {
                    insertOnly(conn, "77", "SOMETHING_ELSE", "x");
                } catch (SQLException ex) {
                    rejection = ex;
                }
                assertNotNull(rejection, "CHECK 约束没拦住未登记的 object_type");
                assertTrue(String.valueOf(rejection.getMessage()).toUpperCase(Locale.ROOT)
                                .contains("CHK_INFRA_USER_RECENT_TYPE"),
                        "拒绝原因不是那个具名 CHECK 约束：" + rejection.getMessage());

                // 三个登记过的类型都必须被放行，否则 CHECK 写窄了
                for (String type : new String[] {"CONNECTION", "RESOURCE", "PLATFORM_LINK"}) {
                    insertOnly(conn, "77", type, "k");
                }
                assertEquals(3, rowCount(conn, "77"));
            }
        }

        /**
         * 盲区看门狗：只要 H2 仍执行不了 {@code ON CONFLICT (...) DO UPDATE SET}，
         * 本类就必须继续用「插入半程 + 冲突半程」的拆分来覆盖 upsert 语义。
         *
         * <p><b>这条断言故意是「不支持」方向的</b>：它一变红就是好消息——说明 H2 已经
         * 支持了，那时应当把 {@link #touch} 改回直接执行 {@link #TOUCH_EQUIVALENT} 正本，
         * 并把类注释里那处盲区删掉。没有这条断言，盲区会在依赖升级后无声地留着。</p>
         */
        @Test
        void h2StillCannotRunTheRealUpsertSoTheSplitIsStillNecessary() throws Exception {
            try (Connection conn = h2("user_recent_upsert_probe")) {
                applyScript(conn, read(PG_SCRIPT));
                boolean executed;
                try (PreparedStatement ps = conn.prepareStatement(TOUCH_EQUIVALENT)) {
                    ps.setString(1, "77");
                    ps.setString(2, "CONNECTION");
                    ps.setString(3, "conn-1");
                    ps.executeUpdate();
                    executed = true;
                } catch (SQLException ex) {
                    executed = false;
                }
                assertFalse(executed,
                        "H2 现在能执行 ON CONFLICT ... DO UPDATE SET 了 —— 这是好消息："
                                + "请把 touch() 改回直接跑 TOUCH_EQUIVALENT 正本，"
                                + "并删掉类注释里那处盲区说明");
            }
        }

        /**
         * 反向校验：XML 正本仍是本类手抄等价物的那个形状。
         * 抄件与正本漂移时，本类会继续绿灯而生产 SQL 已经变了——
         * 这是 FacetValueSqlExecutionTest 立下的同款防漂移断言。
         *
         * <p>对 {@code touch} 尤其重要：它的正本在 H2 上跑不了，文本是这一条 SQL
         * <b>唯一</b>的自动化守卫。</p>
         */
        @Test
        void xmlKeepsTheShapeThisTestExercises() throws IOException {
            String xml = read(MAPPER_XML).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            for (String fragment : new String[] {
                    "on conflict (user_id, object_type, object_key) do update set",
                    "use_count = infra_user_recent.use_count + 1",
                    "last_used_at = current_timestamp(3)",
                    "where user_id = #{userid}",
                    // XML 里 >= 必须写成实体 &gt;= —— 裸 > 会让 mapper 文件解析失败
                    "and last_used_at &gt;= #{since}",
                    "order by last_used_at desc, use_count desc",
                    "id not in (select id from infra_user_recent"}) {
                assertTrue(xml.contains(fragment),
                        "XML 与本类手抄的等价 SQL 已漂移，缺片段：" + fragment);
            }
            // 冲突分支的 SET 子句必须与本类执行的那一份逐字一致（去掉换行与大小写差异后）
            assertTrue(xml.contains(CONFLICT_SET_CLAUSE.toLowerCase(Locale.ROOT)),
                    "XML 的冲突分支 SET 子句与本类实际执行的那一份不再逐字一致，"
                            + "拆分覆盖失去意义：" + CONFLICT_SET_CLAUSE);
        }

        // ------------------------------------------------------------------ 工具

        private Connection h2(String db) throws SQLException {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + db + "_" + System.nanoTime() + ";MODE=PostgreSQL");
            ds.setUser("sa");
            return ds.getConnection();
        }

        /**
         * upsert 的 H2 可执行替身：先跑插入半程，撞唯一键则跑冲突半程。
         * 两个半程的文本都从生产正本的同一份常量拼出（{@link #CONFLICT_SET_CLAUSE}），
         * 未覆盖的只有两者之间的原子性——见类注释盲区一节。
         */
        private void touch(Connection conn, String userId, String type, String key) throws SQLException {
            try {
                insertOnly(conn, userId, type, key);
                return;
            } catch (SQLException ex) {
                if (!String.valueOf(ex.getMessage()).toUpperCase(Locale.ROOT)
                        .contains("UK_INFRA_USER_RECENT")) {
                    throw ex;
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(TOUCH_UPDATE_HALF)) {
                ps.setString(1, userId);
                ps.setString(2, type);
                ps.setString(3, key);
                assertEquals(1, ps.executeUpdate(), "冲突分支未影响一行");
            }
        }

        private void insertOnly(Connection conn, String userId, String type, String key)
                throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(TOUCH_INSERT_HALF)) {
                ps.setString(1, userId);
                ps.setString(2, type);
                ps.setString(3, key);
                assertEquals(1, ps.executeUpdate(), "插入半程未写入一行");
            }
        }

        private void backdate(Connection conn, Timestamp when, String userId, String type, String key)
                throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(BACKDATE)) {
                ps.setTimestamp(1, when);
                ps.setString(2, userId);
                ps.setString(3, type);
                ps.setString(4, key);
                assertEquals(1, ps.executeUpdate(), "拨回时间戳未影响一行");
            }
        }

        /** 跑一次读路径，返回 {@code objectType/objectKey} 列表。 */
        private String list(Connection conn, String userId, Timestamp since,
                            String typeA, String typeB, int limit) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(LIST_EQUIVALENT)) {
                ps.setString(1, userId);
                ps.setTimestamp(2, since);
                ps.setString(3, typeA);
                ps.setString(4, typeB);
                ps.setInt(5, limit);
                List<String> hits = new ArrayList<String>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        // 顺带断言列名可按名取值且非空——resultMap 的列名口径与此一致
                        assertNotNull(rs.getString("user_id"), "user_id 落空");
                        assertNotNull(rs.getTimestamp("last_used_at"), "last_used_at 落空");
                        assertTrue(rs.getLong("use_count") >= 1L, "use_count 默认值未生效");
                        hits.add(rs.getString("object_type") + "/" + rs.getString("object_key"));
                    }
                }
                return hits.toString();
            }
        }

        private int prune(Connection conn, String userId, int keep) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(PRUNE_EQUIVALENT)) {
                ps.setString(1, userId);
                ps.setString(2, userId);
                ps.setInt(3, keep);
                return ps.executeUpdate();
            }
        }

        private int rowCount(Connection conn, String userId) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(
                    "select count(1) from infra_user_recent where user_id = ?")) {
                ps.setString(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        }

        private long useCount(Connection conn, String userId, String key) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(
                    "select use_count from infra_user_recent"
                            + " where user_id = ? and object_type = 'CONNECTION' and object_key = ?")) {
                ps.setString(1, userId);
                ps.setString(2, key);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }

        private Timestamp lastUsedAt(Connection conn, String userId, String key) throws SQLException {
            try (PreparedStatement ps = conn.prepareStatement(
                    "select last_used_at from infra_user_recent"
                            + " where user_id = ? and object_type = 'CONNECTION' and object_key = ?")) {
                ps.setString(1, userId);
                ps.setString(2, key);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getTimestamp(1);
                }
            }
        }

        private boolean tableExists(Connection conn) {
            try (Statement st = conn.createStatement()) {
                st.execute("select count(1) from infra_user_recent");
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


    // ──── UserRecentMigrationTest ────

    /**
     * V12（PG）「最近使用」迁移的文本契约（Task 9）。
     *
     * <p><b>只有 PG 一侧</b>：{@code InfrastructureProperties:93-96} 写明默认
     * {@code locations = classpath:infra-schema-pg}，旧的 {@code infra-schema}（MySQL 方言）
     * 「废弃保留，仅供存量 MySQL 库的历史追溯，**不再被默认装配执行**」。
     * 给一个不再被执行的目录新增迁移，等于为一张不存在的表维护第二套 DDL。
     * 因此本类不像 {@code UnifiedSearchDocMigrationTest} 那样做双方言对比断言。</p>
     *
     * <p>断言方式与 {@code FacetValueMigrationTest} / {@code UnifiedSearchDocMigrationTest}
     * 同构，并承担 {@code proceduralBlocksStayOnSingleLineForLineTerminatedSplitter} 的
     * 等价断言，把新增迁移纳入「行尾分号切分器」守卫的覆盖。
     * 真执行覆盖另见 {@code UserRecentSqlExecutionTest}。</p>
     */
    static class UserRecentMigrationTest {

        private static final String PG = "infra-schema-pg/V12__user_recent.sql";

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
            String sql = normalize(read(PG));
            assertTrue(sql.contains("create table if not exists infra_user_recent"), "必须幂等建表");
            assertTrue(sql.contains("create index if not exists"), "索引也必须幂等");
        }

        /**
         * 唯一键是「同一对象重复访问要更新而不是追加」的全部前提。
         * 少了它，upsert 退化成 INSERT，一个用户反复复制同一条连接串就会把自己的
         * 「最近使用」刷成同一个对象的八行。
         */
        @Test
        void uniqueKeyOnUserPlusObjectIsWhatMakesRepeatUseUpdateInsteadOfAppend() throws IOException {
            String sql = normalize(read(PG));
            assertTrue(sql.contains("unique (user_id, object_type, object_key)"),
                    "缺 (user_id, object_type, object_key) 唯一键——重复访问会堆行而不是累加");
            assertTrue(sql.contains("uk_infra_user_recent"), "唯一约束需具名，便于 ON CONFLICT 定位");
        }

        @Test
        void declaresTheColumnsTheEntityAndMapperExpect() throws IOException {
            String sql = normalize(read(PG));
            for (String declaration : new String[] {
                    "user_id varchar(128) not null",
                    "object_type varchar(24) not null",
                    "object_key varchar(256) not null",
                    "last_used_at timestamp(3) not null",
                    "use_count bigint not null"}) {
                assertTrue(sql.contains(declaration), "PG V12 缺列声明：" + declaration);
            }
        }

        /**
         * object_type 的取值域必须由 DB 兜住，且必须与 Java 侧白名单**逐字一致**。
         * 两处分叉会变成运行时才暴露的 CHECK 违例（Java 放行、DB 拒收），
         * 而写入路径是降级的——那条违例会被吞掉，表现为「历史莫名其妙不记了」。
         */
        @Test
        void checkConstraintValueDomainMatchesTheJavaWhitelistVerbatim() throws IOException {
            String sql = normalize(read(PG));
            assertTrue(sql.contains("chk_infra_user_recent_type"), "缺 object_type 取值域 CHECK 约束");

            Set<String> inSql = new HashSet<String>();
            for (String candidate : InfrastructureUserRecentService.recordableObjectTypes()) {
                if (sql.contains("'" + candidate.toLowerCase(Locale.ROOT) + "'")) {
                    inSql.add(candidate);
                }
            }
            assertEquals(InfrastructureUserRecentService.recordableObjectTypes(), inSql,
                    "CHECK 取值域与 Java 白名单不一致");
        }

        /**
         * 读路径固定是「按用户 + 时间倒序取前 N」，索引必须正好覆盖这个形状。
         * 只建 user_id 单列索引会让每次打开命令面板都对该用户的全部历史行排序。
         */
        @Test
        void indexMatchesTheOnlyReadShapeUserPlusRecencyDesc() throws IOException {
            String sql = normalize(read(PG));
            assertTrue(sql.contains("(user_id, last_used_at desc)"),
                    "缺 (user_id, last_used_at DESC) 复合索引——读路径只有这一个形状");
        }

        /** 文件头必须有 -- === 包裹的中文说明块，并写明本任务定下的三个产品口径。 */
        @Test
        void carriesChineseHeaderBlockStatingTheProductDecisions() throws IOException {
            String sql = read(PG);
            assertTrue(sql.startsWith("-- ==="), "缺 -- === 包裹的文件头说明块");
            String header = headerBlock(sql);
            assertTrue(header.contains("最近"), "文件头必须说明「最近」的时间窗口");
            assertTrue(header.contains("30"), "文件头必须写出时间窗口天数");
            assertTrue(header.contains("50"), "文件头必须写出每用户保留条数上限");
            assertTrue(header.contains("PG"), "文件头必须说明本迁移只写 PG 一侧");
        }

        /**
         * 只写 PG 一侧的裁定必须在仓库里可验证，而不是只写在报告里：
         * MySQL 目录不得出现同名表的迁移。
         */
        @Test
        void deprecatedMysqlDirectoryGetsNoNewMigrationForThisTable() {
            for (int version = 8; version <= 12; version++) {
                assertMigrationAbsent("infra-schema/V" + version + "__user_recent.sql");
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

        /** 折叠空白并转小写，让「列名 + 类型」断言不受缩进与换行影响。 */
        private String normalize(String sql) {
            return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }
    }

}

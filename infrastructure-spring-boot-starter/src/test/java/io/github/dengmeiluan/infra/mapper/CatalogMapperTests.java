package io.github.dengmeiluan.infra.mapper;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CatalogMapperTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureSavedViewMapperContractTest
 * @see InfrastructureUnifiedSearchDocMapperContractTest
 * @see InfrastructureCatalogOriginMigrationContractTest
 * @see InfrastructureResourceStructureSnapshotMapperContractTest
 */
@Suite
@SelectClasses({CatalogMapperTests.InfrastructureSavedViewMapperContractTest.class, CatalogMapperTests.InfrastructureUnifiedSearchDocMapperContractTest.class, CatalogMapperTests.InfrastructureCatalogOriginMigrationContractTest.class, CatalogMapperTests.InfrastructureResourceStructureSnapshotMapperContractTest.class})
public final class CatalogMapperTests {
    private CatalogMapperTests() {
    }

    // ──── InfrastructureSavedViewMapperContractTest ────

    /**
     * 「常用视图」mapper 契约（Task 10 接通）：守住四条<b>会静默失效</b>的边界。
     * 前三条与既有 *MapperContractTest 同源，第四条是本表独有、也是本任务的核心：
     *
     * <ol>
     *   <li>XML 落错目录 → {@code InfrastructureMyBatisConfig} 只扫
     *       {@code classpath*:mapper/infrastructure/*.xml}，落别处<b>静默不装载</b>，
     *       运行时才抛 Invalid bound statement；</li>
     *   <li>resultMap 漏列 → 未开 {@code mapUnderscoreToCamelCase}，漏掉的 snake_case 列
     *       <b>静默落 null</b>（Task 3 C1 教训）；</li>
     *   <li>写路径漏推 {@code update_time} → V13 文件头写明 PG 无
     *       {@code ON UPDATE CURRENT_TIMESTAMP} 列级语法，而本表<b>会真的 UPDATE 单行</b>；</li>
     *   <li><b>读/删路径漏掉 {@code user_id}</b> → 视图是私有的，而私有性今天
     *       <b>只由 WHERE 子句实现</b>（V13 刻意没有 shared 列，表上没有别的机关）。
     *       漏掉 = 所有人共用一份视图 / 猜个自增 id 就能删掉别人的。</li>
     * </ol>
     *
     * <p>本类是<b>文本层</b>守卫。语义层（「WHERE 真的挡住了另一个用户」）由
     * {@code SavedViewSqlExecutionTest} 用真 MyBatis + 真数据库跑出来，两层缺一不可：
     * 文本守卫抓「条件被删掉」，真执行抓「条件写了但写错」。</p>
     */
    static class InfrastructureSavedViewMapperContractTest {

        private static final String NAMESPACE =
                "io.github.dengmeiluan.infra.mapper.InfrastructureSavedViewMapper";

        /** 与 InfrastructureMyBatisConfig 的扫描通配符 classpath*:mapper/infrastructure/*.xml 对应。 */
        private static final String XML_RESOURCE =
                "mapper/infrastructure/InfrastructureSavedViewMapper.xml";

        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
                "infrastructure", "InfrastructureSavedViewMapper.xml");

        private static final Path PG_MIGRATION = Paths.get("src", "main", "resources",
                "infra-schema-pg", "V13__saved_view.sql");

        private static final String[] STATEMENT_IDS = {
                "upsert", "listByUserAndScope", "deleteByIdAndUser"};

        /**
         * 每一条<b>碰到已有行</b>的语句都必须自己带 {@code user_id} 条件。
         * {@code upsert} 不在此列，它的用户隔离来自唯一键
         * {@code (user_id, scope, name)}——冲突只可能发生在同一个 user_id 上。
         */
        private static final String[] USER_SCOPED_STATEMENT_IDS = {
                "listByUserAndScope", "deleteByIdAndUser"};

        /**
         * 落位守卫：XML 必须在 MyBatis 实际扫描的那个目录里，且能被 classloader 读到。
         * 落错目录不会有任何编译期或装配期信号——直到运行时 Invalid bound statement。
         */
        @Test
        void xmlLivesInTheDirectoryMyBatisActuallyScans() throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE),
                    "XML 必须落在 src/main/resources/mapper/infrastructure/——"
                            + "InfrastructureMyBatisConfig 只扫这一个目录，落别处静默不装载");
            try (InputStream in = Resources.getResourceAsStream(XML_RESOURCE)) {
                assertTrue(in != null, "XML 必须能按 " + XML_RESOURCE + " 被 classloader 读到");
            }
        }

        /**
         * MyBatis 全量解析并注册每个 statement。这是唯一能抓出 XML 语法错误、
         * 属性拼错、statement id 与接口方法名不一致的自动化守卫。
         */
        @Test
        void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
            Configuration configuration = parse();
            for (String id : STATEMENT_IDS) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + id), id);
            }
        }

        /**
         * statement id 必须与接口方法<b>双向</b>覆盖：接口有而 XML 无 → 运行时
         * Invalid bound statement；XML 有而接口无 → 死 SQL 没人调用。
         * 用反射遍历接口，不硬编码方法名——加方法忘了写 XML 会在这里变红。
         */
        @Test
        void everyInterfaceMethodHasAStatementAndViceVersa() throws IOException {
            Configuration configuration = parse();

            List<String> interfaceMethods = new ArrayList<String>();
            for (java.lang.reflect.Method m
                    : InfrastructureSavedViewMapper.class.getDeclaredMethods()) {
                interfaceMethods.add(m.getName());
            }
            for (String method : interfaceMethods) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + method),
                        "接口方法 " + method + " 在 XML 里没有对应 statement——运行时会抛 "
                                + "Invalid bound statement");
            }
            for (String id : STATEMENT_IDS) {
                assertTrue(interfaceMethods.contains(id),
                        "XML statement " + id + " 在接口上没有对应方法——死 SQL");
            }
        }

        /**
         * resultMap 必须覆盖 V13 建表的<b>每一列</b>。列清单从迁移文件里解析出来而不是
         * 硬编码：往 V13 加一列却忘了加 resultMap 条目，这条会变红——否则那一列
         * 读回来永远是 null，且不报任何错（未开 mapUnderscoreToCamelCase）。
         */
        @Test
        void resultMapCoversEveryColumnDeclaredByTheMigration() throws IOException {
            List<String> columns = migrationColumns();
            assertEquals(7, columns.size(),
                    "从 V13 解析出的列数异常（" + columns + "），解析器可能失效了");

            String xml = readLowercase(XML_FILE);
            for (String column : columns) {
                assertTrue(xml.contains("column=\"" + column + "\""),
                        "resultMap 漏列 " + column + " —— 未开 mapUnderscoreToCamelCase，"
                                + "漏掉的列读回来会静默变 null");
            }
        }

        /**
         * 🔴 本任务的核心断言：读与删<b>各自的语句体内</b>都必须出现
         * {@code user_id = #{userid}}。
         *
         * <p>断言按 statement 逐条切开做，<b>不对整个文件</b>断言——对整文件
         * {@code contains("user_id")} 是一条永远为真的绿灯（resultMap 的列映射里就有
         * 这个词），那正是 Task 8 被变异检查抓出来的「看着饱满、实际没牙」的形态。</p>
         *
         * <p>为什么必须在 SQL 里而不是 Java 里：Java 侧过滤意味着别人的行
         * <b>已经被查出来了</b>，只是没渲染——一次日志、一次调试断点、一个改错的
         * 渲染分支就把它露出去。</p>
         */
        @Test
        void everyRowTouchingStatementPushesUserIdIntoTheWhereClause() throws IOException {
            String xml = readLowercase(XML_FILE);
            for (String id : USER_SCOPED_STATEMENT_IDS) {
                String body = statementBody(xml, id);
                assertTrue(body.contains("user_id = #{userid}"),
                        id + " 没有把 user_id 下推进 WHERE —— 视图是私有的，"
                                + "而私有性今天只由这个条件实现（V13 没有 shared 列）");
            }
        }

        /**
         * 删除<b>不能只按主键</b>。上一条断言的补集：光有 {@code user_id} 还不够，
         * 得确认它真的和 {@code id} 一起构成删除条件（{@code AND} 而不是被写进
         * 某个不起作用的位置）。
         */
        @Test
        void deleteMatchesOnIdAndOwnerTogetherRatherThanPrimaryKeyAlone() throws IOException {
            String body = statementBody(readLowercase(XML_FILE), "deleteByIdAndUser");
            assertTrue(body.replaceAll("\\s+", " ").contains("id = #{id} and user_id = #{userid}"),
                    "删除条件必须是 id 与 user_id 的合取 —— id 是自增的，"
                            + "只按主键删意味着猜到一个数字就能删掉别人的视图");
        }

        /**
         * 读路径还要带 {@code scope}：今天 CHECK 只允许 connections，
         * 但放宽 CHECK 的那天这个条件必须已经在——否则连接页会列出资源页的视图。
         */
        @Test
        void listAlsoScopesByPageDomain() throws IOException {
            String body = statementBody(readLowercase(XML_FILE), "listByUserAndScope");
            assertTrue(body.contains("scope = #{scope}"),
                    "读路径漏掉 scope —— 放宽 CHECK 的那天连接页会列出资源页的视图");
        }

        /**
         * 写路径必须显式推进 {@code update_time}，且 {@code create_time}
         * 在冲突分支里<b>不得</b>被改写。
         */
        @Test
        void upsertAdvancesUpdateTimeButKeepsTheOriginalCreateTime() throws IOException {
            String body = statementBody(readLowercase(XML_FILE), "upsert");
            String conflictBranch = body.substring(body.indexOf("on conflict"));
            assertTrue(conflictBranch.contains("update_time = current_timestamp"),
                    "upsert 未显式推进 update_time —— PG 无 ON UPDATE CURRENT_TIMESTAMP "
                            + "列级语法，而本表会真的 UPDATE 单行，不写就永远停在创建时刻");
            assertFalse(conflictBranch.contains("create_time ="),
                    "冲突分支改写了 create_time —— 覆盖条件不等于重新创建，"
                            + "改掉创建时刻会让「这个视图存在多久了」永远为零");
        }

        /**
         * 冲突分支必须落<b>本次提交的</b> filter_json。
         *
         * <p>这一条专门防一种「照着隔壁注释改坏」：{@code InfrastructureUserRecentMapper}
         * 的 touch 刻意<b>不</b>用 {@code EXCLUDED.use_count}（那边要表上现值 + 1），
         * 顺手把这里也改成读表上现值的话，「重新保存条件」就变成了空操作——
         * 用户改完筛选点保存，打开还是旧条件。</p>
         */
        @Test
        void upsertOverwritesTheFilterWithTheNewlySubmittedOne() throws IOException {
            String conflictBranch = statementBody(readLowercase(XML_FILE), "upsert");
            conflictBranch = conflictBranch.substring(conflictBranch.indexOf("on conflict"));
            assertTrue(conflictBranch.contains("filter_json = excluded.filter_json"),
                    "冲突分支没有落本次提交的 filter_json —— 「重新保存条件」会变成空操作");
        }

        /** 注入防线：全部参数走 {@code #{}} 绑定，禁止 {@code ${} } 拼接。 */
        @Test
        void everyParameterIsBoundWithoutStringInterpolation() throws IOException {
            assertFalse(readLowercase(XML_FILE).contains("${"),
                    "视图名与筛选条件都是用户裸输入，不得有 ${ 拼接");
        }

        /** 守卫上面 statementBody 切分器本身——切分器失效会让所有基于它的断言变成空断言。 */
        @Test
        void statementBodySplitterActuallyIsolatesOneStatement() throws IOException {
            String xml = readLowercase(XML_FILE);
            String deleteBody = statementBody(xml, "deleteByIdAndUser");
            assertFalse(deleteBody.contains("on conflict"),
                    "切分器把别的 statement 的正文也切进来了——基于它的断言全部失去意义");
            assertEquals(-1, deleteBody.indexOf("order by name"), "切分器越界");
        }

        // ------------------------------------------------------------------ 工具

        private static Configuration parse() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(XML_RESOURCE)) {
                new XMLMapperBuilder(input, configuration, XML_RESOURCE,
                        configuration.getSqlFragments()).parse();
            }
            return configuration;
        }

        /** 解析 V13 CREATE TABLE 的列名（跳过表级约束行）。 */
        private static List<String> migrationColumns() throws IOException {
            String ddl = new String(Files.readAllBytes(PG_MIGRATION), StandardCharsets.UTF_8);
            int start = ddl.toLowerCase(Locale.ROOT).indexOf("create table");
            int end = ddl.indexOf(");", start);
            String body = ddl.substring(start, end);
            List<String> columns = new ArrayList<String>();
            for (String line : body.split("\n")) {
                String trimmed = line.trim();
                Matcher m = Pattern.compile("^([a-z_]+)\\s+(bigint|varchar|text|timestamp)")
                        .matcher(trimmed.toLowerCase(Locale.ROOT));
                if (m.find()) {
                    columns.add(m.group(1));
                }
            }
            return columns;
        }

        /** 截出单条 statement 的正文（{@code <insert id="x"} … 到对应结束标签）。 */
        private static String statementBody(String lowercaseXml, String id) {
            String needle = "id=\"" + id.toLowerCase(Locale.ROOT) + "\"";
            int at = lowercaseXml.indexOf(needle);
            assertTrue(at >= 0, "XML 里找不到 statement " + id);
            int open = lowercaseXml.lastIndexOf('<', at);
            String tag = lowercaseXml.substring(open + 1, lowercaseXml.indexOf(' ', open));
            int close = lowercaseXml.indexOf("</" + tag + ">", at);
            assertTrue(close > at, id + " 的 " + tag + " 标签没有闭合");
            return lowercaseXml.substring(at, close);
        }

        private static String readLowercase(Path path) throws IOException {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
        }
    }


    // ──── InfrastructureUnifiedSearchDocMapperContractTest ────

    /**
     * 统一搜索文档 mapper 契约（Task 9）：把 V11 建的表接上维护链与查询链之后，
     * 这一层负责守住三条**会静默失效**的边界——它们的共同点是都不会在编译期报错，
     * 也不会在测试里自然暴露，只会在运行时以「数据莫名其妙是空的」形态出现：
     *
     * <ol>
     *   <li>XML 落错目录 → InfrastructureMyBatisConfig 只扫
     *       {@code classpath*:mapper/infrastructure/*.xml}，落别处**静默不装载**，
     *       运行时才抛 Invalid bound statement；</li>
     *   <li>resultMap 漏列 → 未开 mapUnderscoreToCamelCase，漏掉的 snake_case 列
     *       **静默落 null**（Task 3 C1 教训）；</li>
     *   <li>写路径漏推 update_time → V11 文件头写明 PG 无 ON UPDATE CURRENT_TIMESTAMP
     *       列级语法，而本表**会真的 UPDATE 单行**，漏推则与 MySQL 侧行为分叉。</li>
     * </ol>
     *
     * <p>形态对齐既有 *MapperContractTest 先例（InfrastructurePlatformLinkMapperContractTest）。</p>
     */
    static class InfrastructureUnifiedSearchDocMapperContractTest {

        private static final String NAMESPACE =
                "io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper";

        /** 与 InfrastructureMyBatisConfig 的扫描通配符 classpath*:mapper/infrastructure/*.xml 对应。 */
        private static final String XML_RESOURCE =
                "mapper/infrastructure/InfrastructureUnifiedSearchDocMapper.xml";

        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
                "infrastructure", "InfrastructureUnifiedSearchDocMapper.xml");

        private static final Path PG_MIGRATION = Paths.get("src", "main", "resources",
                "infra-schema-pg", "V11__unified_search_doc.sql");

        private static final String[] STATEMENT_IDS = {
                "upsertBatch", "deleteByObjectType", "countByObjectType",
                "rebuildResourceDocs", "rebuildPlatformLinkDocs",
                "setMaintenanceStatementTimeout", "search", "searchExact", "searchPrefix", "searchScoped"};

        /** 三条写路径——每一条都必须自己推进 update_time。 */
        private static final String[] WRITE_STATEMENT_IDS = {
                "upsertBatch", "rebuildResourceDocs", "rebuildPlatformLinkDocs"};

        /**
         * 落位守卫：XML 必须在 MyBatis 实际扫描的那个目录里，且能被 classloader 读到。
         * 落错目录不会有任何编译期或装配期信号——直到运行时 Invalid bound statement。
         */
        @Test
        void xmlLivesInTheDirectoryMyBatisActuallyScans() throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE),
                    "XML 必须落在 src/main/resources/mapper/infrastructure/——"
                            + "InfrastructureMyBatisConfig 只扫这一个目录，落别处静默不装载");
            try (InputStream in = Resources.getResourceAsStream(XML_RESOURCE)) {
                assertTrue(in != null, "XML 必须能按 " + XML_RESOURCE + " 被 classloader 读到");
            }
        }

        /**
         * MyBatis 全量解析并注册每个 statement。这是唯一能抓出 XML 语法错误、
         * 属性拼错、statement id 与接口方法名不一致的自动化守卫。
         */
        @Test
        void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(XML_RESOURCE)) {
                new XMLMapperBuilder(input, configuration, XML_RESOURCE,
                        configuration.getSqlFragments()).parse();
            }
            for (String id : STATEMENT_IDS) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + id), id);
            }
        }

        /**
         * statement id 必须与接口方法**双向**覆盖：接口有而 XML 无 → 运行时
         * Invalid bound statement；XML 有而接口无 → 死 SQL 没人调用。
         * 用反射遍历接口，不硬编码方法名——加方法忘了写 XML 会在这里变红。
         */
        @Test
        void everyInterfaceMethodHasAStatementAndViceVersa() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(XML_RESOURCE)) {
                new XMLMapperBuilder(input, configuration, XML_RESOURCE,
                        configuration.getSqlFragments()).parse();
            }

            List<String> interfaceMethods = new ArrayList<String>();
            for (java.lang.reflect.Method m
                    : InfrastructureUnifiedSearchDocMapper.class.getDeclaredMethods()) {
                interfaceMethods.add(m.getName());
            }
            for (String method : interfaceMethods) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + method),
                        "接口方法 " + method + " 在 XML 里没有对应 statement——运行时会抛 "
                                + "Invalid bound statement");
            }
            for (String id : STATEMENT_IDS) {
                assertTrue(interfaceMethods.contains(id),
                        "XML statement " + id + " 在接口上没有对应方法——死 SQL");
            }
        }

        /**
         * resultMap 必须覆盖 V11 建表的**每一列**。列清单从迁移文件里解析出来而不是
         * 硬编码：往 V11 加一列却忘了加 resultMap 条目，这条会变红——否则那一列
         * 读回来永远是 null，且不报任何错（未开 mapUnderscoreToCamelCase）。
         */
        @Test
        void resultMapCoversEveryColumnDeclaredByTheMigration() throws IOException {
            List<String> columns = migrationColumns();
            assertTrue(columns.size() >= 9,
                    "从 V11 解析出的列数异常（" + columns.size() + "），解析器可能失效了");

            String xml = readLowercase(XML_FILE);
            for (String column : columns) {
                assertTrue(xml.contains("column=\"" + column + "\""),
                        "resultMap 漏列 " + column + " —— 未开 mapUnderscoreToCamelCase，"
                                + "漏掉的列读回来会静默变 null");
            }
        }

        /**
         * 三条写路径**各自**都要显式推进 update_time。
         *
         * <p>断言按 statement 逐条切开做，不对整个文件断言 —— 对整文件
         * {@code contains("update_time")} 是一条永远为真的绿灯（列名本身就含这个词），
         * 那正是 Task 8 被变异检查抓出来的「看着饱满、实际没牙」的形态。
         * 这里要求的是每条写语句内部都出现
         * {@code update_time = current_timestamp}。</p>
         */
        @Test
        void everyWritePathAdvancesUpdateTimeExplicitly() throws IOException {
            String xml = readLowercase(XML_FILE);
            for (String id : WRITE_STATEMENT_IDS) {
                String body = statementBody(xml, id);
                assertTrue(body.contains("update_time = current_timestamp"),
                        id + " 未显式推进 update_time —— PG 无 ON UPDATE CURRENT_TIMESTAMP "
                                + "列级语法，本表会 UPDATE 单行，漏推会与 MySQL 侧行为分叉");
            }
        }

        /**
         * 三条写路径都必须是「按 (object_type, object_key) 整行重写」的 upsert，
         * 否则重复维护会撞唯一键直接抛异常。
         */
        @Test
        void everyWritePathIsAnUpsertOnTheUniqueKey() throws IOException {
            String xml = readLowercase(XML_FILE);
            for (String id : WRITE_STATEMENT_IDS) {
                assertTrue(statementBody(xml, id).contains("on conflict (object_type, object_key)"),
                        id + " 不是按唯一键的 upsert —— 重复维护会撞 uk 抛异常");
            }
        }

        /** 检索由独立的 exact/prefix B-tree stages 加 BM25 第三档组成。 */
        @Test
        void searchUsesBm25AsTheThirdRankTierAndExactPrefixHaveDedicatedQueries() throws IOException {
            String body = statementBody(readLowercase(XML_FILE), "search");
            assertTrue(body.contains("@@@") && body.contains("pdb.phrase_prefix"),
                    "search 的召回谓词必须走 bm25 —— 否则 83 万行 RESOURCE 分区顺序扫描");
            assertTrue(body.contains("pdb.score(id)"),
                    "BM25 第三档必须按相关性排序");
            String exact = statementBody(readLowercase(XML_FILE), "searchExact");
            assertTrue(exact.contains("lower(object_key) = lower(#{keyword})"));
            assertTrue(exact.contains("lower(title) = lower(#{keyword})"));
            String prefix = statementBody(readLowercase(XML_FILE), "searchPrefix");
            assertTrue(prefix.contains("lower(object_key) like #{keywordprefix} escape '!'"));
            assertTrue(prefix.contains("lower(title) like #{keywordprefix} escape '!'"));
            String xml = readLowercase(XML_FILE);
            for (String id : new String[] {"search", "searchExact", "searchPrefix", "searchScoped"}) {
                String query = statementBody(xml, id);
                assertTrue(query.contains("<include refid=\"searchauthorizationfilter\"/>"),
                        id + " 必须复用 RESOURCE/SOURCE fail-closed 授权条件");
            }
            for (String id : new String[] {"searchExact", "searchPrefix", "searchScoped"}) {
                String query = statementBody(xml, id);
                assertTrue(query.contains("<include refid=\"searchoptionalscopes\"/>"),
                        id + " 必须下推环境与命名空间作用域");
            }
            assertTrue(xml.contains("lower(environment) in"));
            assertTrue(xml.contains("object_type != 'config' or namespace_id in"));
            assertTrue(xml.contains("source_keys is not null"));
            assertTrue(xml.contains("source_keys &amp;&amp; array"));
            assertTrue(xml.contains("object_key in"));
        }

        /**
         * 注入防线：全部参数走 #{} 绑定，禁止 ${ 拼接。
         * 本 mapper 与资源检索投影不同——它没有 SearchQueryRouter 那种白名单产物，
         * 关键词是用户裸输入，一旦开了 ${ 就是直通的注入面。
         */
        @Test
        void everyParameterIsBoundWithoutStringInterpolation() throws IOException {
            assertFalse(readLowercase(XML_FILE).contains("${"),
                    "本 mapper 的关键词是用户裸输入，不得有 ${ 拼接");
        }

        /** 平台链接投影绝不能把密文列拼进检索正文。 */
        @Test
        void platformLinkProjectionNeverIndexesTheSecretCipher() throws IOException {
            String body = statementBody(readLowercase(XML_FILE), "rebuildPlatformLinkDocs");
            assertFalse(body.contains("secret_cipher"),
                    "平台链接检索正文不得包含 secret_cipher");
            assertTrue(body.contains("l.deleted = false"),
                    "软删的链接必须同步从命令面板消失");
        }

        /** 解析 V11 CREATE TABLE 的列名（跳过表级约束行）。 */
        private static List<String> migrationColumns() throws IOException {
            String ddl = new String(Files.readAllBytes(PG_MIGRATION), StandardCharsets.UTF_8);
            int start = ddl.toLowerCase(Locale.ROOT).indexOf("create table");
            int end = ddl.indexOf(");", start);
            String body = ddl.substring(start, end);
            List<String> columns = new ArrayList<String>();
            for (String line : body.split("\n")) {
                String trimmed = line.trim();
                Matcher m = Pattern.compile("^([a-z_]+)\\s+(bigint|varchar|text|timestamp)")
                        .matcher(trimmed.toLowerCase(Locale.ROOT));
                if (m.find()) {
                    columns.add(m.group(1));
                }
            }
            return columns;
        }

        /** 截出单条 statement 的正文（{@code <insert id="x"} … 到对应结束标签）。 */
        private static String statementBody(String lowercaseXml, String id) {
            String needle = "id=\"" + id.toLowerCase(Locale.ROOT) + "\"";
            int at = lowercaseXml.indexOf(needle);
            assertTrue(at >= 0, "XML 里找不到 statement " + id);
            int open = lowercaseXml.lastIndexOf('<', at);
            String tag = lowercaseXml.substring(open + 1, lowercaseXml.indexOf(' ', open));
            int close = lowercaseXml.indexOf("</" + tag + ">", at);
            assertTrue(close > at, id + " 的 " + tag + " 标签没有闭合");
            return lowercaseXml.substring(at, close);
        }

        private static String readLowercase(Path path) throws IOException {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
        }

        /** 守卫上面 statementBody 切分器本身——切分器失效会让所有基于它的断言变成空断言。 */
        @Test
        void statementBodySplitterActuallyIsolatesOneStatement() throws IOException {
            String xml = readLowercase(XML_FILE);
            String deleteBody = statementBody(xml, "deleteByObjectType");
            assertFalse(deleteBody.contains("on conflict"),
                    "切分器把别的 statement 的正文也切进来了——基于它的断言全部失去意义");
            assertEquals(-1, deleteBody.indexOf("pdb.phrase_prefix"),
                    "切分器越界");
        }
    }


    // ──── InfrastructureCatalogOriginMigrationContractTest ────

    static class InfrastructureCatalogOriginMigrationContractTest {

        // starter 化改造（R4b/R3）：断言对象从 quotehub ALTER 增量迁移改为 starter
        // 全量建表脚本 V2__infrastructure_core_tables.sql；分区列/唯一键/索引锚点语义保持，
        // 列级断言按表 section 提取（增量 add/modify column 锚点已吸收进建表列定义）。
        private static final Path MIGRATION = Paths.get(
                "src", "main", "resources", "infra-schema", "V2__infrastructure_core_tables.sql");
        private static final Pattern EMBEDDED_KEY = Pattern.compile(
                "(?i)(?:infra-)?[0-9a-f]{64}");

        @Test
        void v2SchemaIsOriginPartitionedAndContainsNoSensitiveBackfillKeys()
                throws Exception {
            assertTrue(Files.isRegularFile(MIGRATION), MIGRATION.toString());
            String sql = new String(Files.readAllBytes(MIGRATION), StandardCharsets.UTF_8);
            String normalized = sql.toLowerCase(Locale.ROOT);

            // catalog_origin 分区列：catalog / scan_state 两表均携带（scan_state 侧
            // ascii_bin 修饰与原 ALTER 阶段三终态一致）。
            assertTrue(tableSection(normalized, "infra_resource_catalog").contains(
                    "catalog_origin varchar(16) not null"));
            assertTrue(tableSection(normalized, "infra_resource_scan_state").contains(
                    "catalog_origin varchar(16) character set ascii "
                            + "collate ascii_bin not null"));
            assertTrue(normalized.contains(
                    "unique key uk_infra_resource_catalog_origin_resource "
                            + "(catalog_origin, resource_key)"));
            assertTrue(normalized.contains(
                    "unique key uk_infra_resource_scan_state_origin_source "
                            + "(catalog_origin, source_key)"));
            assertTrue(normalized.contains(
                    "key idx_infra_resource_catalog_origin_source "
                            + "(catalog_origin, source_key)"));
            assertTrue(normalized.contains(
                    "key idx_infra_resource_catalog_origin_group"));
            assertTrue(normalized.contains(
                    "key idx_infra_resource_catalog_origin_environment"));

            for (String forbidden : new String[]{
                    "delete from", "truncate", "drop table", "access_key", "access-key",
                    "password", "secret", "token", "authorization"}) {
                assertFalse(normalized.contains(forbidden), forbidden);
            }
            assertFalse(EMBEDDED_KEY.matcher(sql).find());
        }

        /** 从全量建表脚本提取单表 section：本表 create 起点至下一 create table（或文件尾）。 */
        private static String tableSection(String ddl, String table) {
            String anchor = "create table if not exists " + table;
            int start = ddl.indexOf(anchor);
            assertTrue(start >= 0, anchor);
            int next = ddl.indexOf("create table if not exists", start + anchor.length());
            return next < 0 ? ddl.substring(start) : ddl.substring(start, next);
        }
    }


    // ──── InfrastructureResourceStructureSnapshotMapperContractTest ────

    static class InfrastructureResourceStructureSnapshotMapperContractTest {

        private static final String NAMESPACE =
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper";

        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper", "infrastructure",
                "InfrastructureResourceStructureSnapshotMapper.xml");

        @Test
        void mapperExposesStructureSnapshotOperations() throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE));
            String xml = readLowercase(XML_FILE);

            assertStatement(xml, "upsertBatch");
            assertStatement(xml, "selectByResourceKey");
            assertStatement(xml, "selectObsoleteStructureIds");
            assertStatement(xml, "deleteStructureByIds");
            assertFalse(xml.contains("${"));
        }

        @Test
        void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(
                    "mapper/infrastructure/InfrastructureResourceStructureSnapshotMapper.xml")) {
                new XMLMapperBuilder(input, configuration,
                        "mapper/infrastructure/InfrastructureResourceStructureSnapshotMapper.xml",
                        configuration.getSqlFragments()).parse();
            }

            for (String id : new String[]{
                    "upsertBatch", "selectByResourceKey",
                    "selectObsoleteStructureIds", "deleteStructureByIds"
            }) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + id), id);
            }
        }

        private static String readLowercase(Path path) throws IOException {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
        }

        private static void assertStatement(String xml, String statementId) {
            assertTrue(xml.contains("id=\"" + statementId.toLowerCase(Locale.ROOT) + "\""),
                    statementId);
        }
    }

}

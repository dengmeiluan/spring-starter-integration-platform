package io.github.dengmeiluan.infra.mapper;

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
class InfrastructureSavedViewMapperContractTest {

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

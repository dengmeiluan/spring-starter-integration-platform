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
class InfrastructureUnifiedSearchDocMapperContractTest {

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
            "setMaintenanceStatementTimeout", "search"};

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

    /**
     * 检索侧：召回谓词必须走 bm25（{@code @@@}），且 title 精确档必须参与排序。
     * 前者没了就是全表顺序扫描（RESOURCE 分区 83 万行量级）；
     * 后者没了「敲全名」会排在一堆部分匹配之后。
     */
    @Test
    void searchRecallsThroughBm25AndRanksExactTitleFirst() throws IOException {
        String body = statementBody(readLowercase(XML_FILE), "search");
        assertTrue(body.contains("@@@") && body.contains("pdb.phrase_prefix"),
                "search 的召回谓词必须走 bm25 —— 否则 83 万行 RESOURCE 分区顺序扫描");
        assertTrue(body.contains("case when title = #{keyword}"),
                "search 必须让 title 精确档参与排序 —— 这是 title::pdb.literal 那一列的用途");
        assertTrue(body.contains("pdb.score(id)"),
                "search 必须按 bm25 相关性排序");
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

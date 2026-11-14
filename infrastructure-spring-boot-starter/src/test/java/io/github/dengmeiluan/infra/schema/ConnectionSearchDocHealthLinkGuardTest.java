package io.github.dengmeiluan.infra.schema;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSearchDoc;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
class ConnectionSearchDocHealthLinkGuardTest {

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

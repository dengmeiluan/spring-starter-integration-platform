package io.github.dengmeiluan.infra.schema;

import io.github.dengmeiluan.infra.core.InfrastructureSavedViewCodec;
import io.github.dengmeiluan.infra.entity.InfrastructureSavedView;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
class SavedViewMigrationTest {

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
     *
     * <p>两处分叉的后果是不对称的：CHECK 比编解码器<b>宽</b>，就会存进能写不能读的行
     * ——用户存了个视图，打开时什么也没有；CHECK 比编解码器<b>窄</b>，
     * 则是写入时的 CHECK 违例。前者静默，后者吵闹，都不该发生。</p>
     */
    @Test
    void checkConstraintValueDomainMatchesTheCodecScopesVerbatim() throws IOException {
        String sql = body(read(PG));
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
        for (int version = 8; version <= 13; version++) {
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

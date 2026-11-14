package io.github.dengmeiluan.infra.schema;

import io.github.dengmeiluan.infra.core.InfrastructureUserRecentService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
class UserRecentMigrationTest {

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

package io.github.dengmeiluan.infra.scanner;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * POSTGRES_INDEXES_SQL 文本契约：锚定 SQL 字面量的关键片段，防「诊断过的 PG 兼容性
 * 缺陷在后续编辑中回退」。与 mapper 侧 ContractTest 同形态（读源码锚定完整片段）。
 */
class InfrastructureDatabaseResourceScannerSqlContractTest {

    /**
     * 源码锚点路径 —— **从本测试自身的包名推导**，不再写死目录字面量。
     *
     * <p>2026-11-13 包名开源化（com.innodealing → io.github.dengmeiluan）时，写死的路径字面量
     * 让这条断言直接变红；而它要守的是 SQL 片段，不是目录名。现在包再搬家，这条测试自动跟随。
     */
    private static final Path SCANNER = scannerSourcePath();

    private static Path scannerSourcePath() {
        // 生产类与被测类同包，所以包目录直接可取；只拼文件名。
        String pkg = InfrastructureDatabaseResourceScannerSqlContractTest.class.getPackage().getName();
        Path path = Paths.get("src", "main", "java");
        for (String segment : pkg.split("\\.")) {
            path = path.resolve(segment);
        }
        return path.resolve("InfrastructureDatabaseResourceScanner.java");
    }

    @Test
    void postgresIndexDefCastsOrdinalityToInteger() throws Exception {
        assertTrue(Files.isRegularFile(SCANNER), SCANNER.toString());
        String source = new String(Files.readAllBytes(SCANNER), StandardCharsets.UTF_8);

        // 缺陷 B（42883）实锤：unnest(...) WITH ORDINALITY 产出的 ordinality 是 bigint，
        // pg_get_indexdef(oid, integer, boolean) 第二参要求 integer，PG 不做 int8→int4
        // 隐式降级——函数调用处必须显式 ::integer 强转（pg_onshore 两实例必现失败实证）。
        assertTrue(source.contains(
                "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality::integer, true)"),
                "ordinality 必须 ::integer 强转后传入 pg_get_indexdef");
        // 双锁：未强转的旧形态不得回归。
        assertFalse(source.contains(
                "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality, true)"),
                "旧形态（bigint 直传）会在 PG 抛 42883");
    }

    @Test
    void postgresViewColumnsSqlAnchorsViewScopeAndComment() throws Exception {
        assertTrue(Files.isRegularFile(SCANNER), SCANNER.toString());
        String source = new String(Files.readAllBytes(SCANNER), StandardCharsets.UTF_8);

        // Day 4:视图/物化视图列结构必须限定 v/m(普通表走主表路径),并携带列注释与 dropped 列过滤。
        assertTrue(source.contains("AND c.relkind IN ('v', 'm')"),
                "视图列 SQL 必须限定 relkind IN ('v', 'm')");
        assertTrue(source.contains("col_description(c.oid, a.attnum) AS column_comment"),
                "视图列 SQL 必须带列注释(col_description)");
        assertTrue(source.contains("AND NOT a.attisdropped"),
                "视图列 SQL 必须过滤已删除列(attisdropped)");
    }
}

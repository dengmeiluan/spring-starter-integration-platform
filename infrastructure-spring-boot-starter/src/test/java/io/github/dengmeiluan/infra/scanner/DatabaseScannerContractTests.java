package io.github.dengmeiluan.infra.scanner;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * DatabaseScannerContractTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureDatabaseResourceScannerSqlContractTest
 * @see DatabaseTableStructureFingerprintTest
 */
@Suite
@SelectClasses({DatabaseScannerContractTests.InfrastructureDatabaseResourceScannerSqlContractTest.class, DatabaseScannerContractTests.DatabaseTableStructureFingerprintTest.class})
public final class DatabaseScannerContractTests {
    private DatabaseScannerContractTests() {
    }

    // ──── InfrastructureDatabaseResourceScannerSqlContractTest ────

    /**
     * POSTGRES_INDEXES_SQL 文本契约：锚定 SQL 字面量的关键片段，防「诊断过的 PG 兼容性
     * 缺陷在后续编辑中回退」。与 mapper 侧 ContractTest 同形态（读源码锚定完整片段）。
     */
    static class InfrastructureDatabaseResourceScannerSqlContractTest {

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
            // 2026-11-29 2.0.372：pretty 参数改 false——true 会让表达式索引返回带换行的
            // 文本，指纹 requireToken 抛 IllegalArgumentException 致整源 FAILED（产线实测）。
            assertTrue(source.contains(
                    "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality::integer, false)"),
                    "ordinality 必须 ::integer 强转；pretty 必须 false（换行会中断结构指纹）");
            assertFalse(source.contains(
                    "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality::integer, true)"),
                    "pretty=true 的旧形态不得回归");
            // 双锁：未强转的旧形态不得回归。
            assertFalse(source.contains(
                    "pg_get_indexdef(index_meta.indexrelid, index_column.ordinality, true)"),
                    "旧形态（bigint 直传）会在 PG 抛 42883");
        }

        @Test
        void postgresSchemaAndTableEnumerationUsesPrivilegeNeutralCatalogs() throws Exception {
            assertTrue(Files.isRegularFile(SCANNER), SCANNER.toString());
            String source = new String(Files.readAllBytes(SCANNER), StandardCharsets.UTF_8);

            // 2026-11-28 生产实证（polarpg_dataapi_conn qa，host 10.68.12.27）：
            // 同一只读账号 information_schema.tables 回 0，而 pg_class 有 2850 个关系
            // （表在 __dst__tencentdb__sync_* schema，账号无 USAGE/SELECT）。
            // information_schema 按权限过滤 → 扫描器把「有 2850 张表」误判成「空库(3 项)」。
            // 目录枚举必须走对所有角色都可见的 pg_class/pg_namespace。
            assertTrue(source.contains("\"SELECT nspname FROM pg_namespace \""),
                    "PG schema 枚举必须走 pg_namespace（information_schema.schemata 按权限过滤）");
            assertTrue(source.contains("\"SELECT n.nspname, c.relname FROM pg_class c \""),
                    "PG 表枚举必须走 pg_class + pg_namespace（information_schema.tables 按权限过滤）");
            assertTrue(source.contains("\"JOIN pg_namespace n ON n.oid = c.relnamespace \""),
                    "pg_class 必须 JOIN pg_namespace 取 schema 名");
            assertFalse(source.contains(
                            "\"SELECT table_schema, table_name FROM information_schema.tables \"\n"
                                    + "                    + \"WHERE table_type = 'BASE TABLE '\"\n"
                                    + "                    + \"AND table_schema NOT IN ('information_schema','pg_catalog')\""),
                    "PG 表枚举不得回退到 information_schema.tables（会再次静默丢表）");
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


    // ──── DatabaseTableStructureFingerprintTest ────

    static class DatabaseTableStructureFingerprintTest {

        @Test
        void signatureDependsOnlyOnOrderedStructuralMetadata() {
            String first = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "bigint", null, 19, 0, false, false, true)
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .sha256();
            String second = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "BIGINT", null, 19, 0, false, false, true)
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .sha256();

            assertEquals(first, second);
        }

        @Test
        void changesForColumnOrderNullabilityAndOrderedIndexes() {
            String baseline = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "bigint", null, 19, 0, false, false, true)
                    .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .sha256();
            String reordered = DatabaseTableStructureFingerprint.create()
                    .column(1, "amount", "decimal", null, 18, 4, true, false, false)
                    .column(2, "id", "bigint", null, 19, 0, false, false, true)
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .sha256();
            String nullable = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "bigint", null, 19, 0, true, false, true)
                    .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                    .indexColumn("PRIMARY", true, true, 1, "id", null)
                    .sha256();
            String anotherIndex = DatabaseTableStructureFingerprint.create()
                    .column(1, "id", "bigint", null, 19, 0, false, false, true)
                    .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                    .indexColumn("PRIMARY", true, true, 1, "amount", null)
                    .sha256();

            assertNotEquals(baseline, reordered);
            assertNotEquals(baseline, nullable);
            assertNotEquals(baseline, anotherIndex);
        }

        @Test
        void fingerprintIsLowercaseSha256AndToStringNeverLeaksMetadata() {
            DatabaseTableStructureFingerprint structure =
                    DatabaseTableStructureFingerprint.create()
                            .column(1, "secret_name", "varchar", 32L,
                                    null, null, false, false, false);

            assertTrue(structure.sha256().matches("[0-9a-f]{64}"));
            assertTrue(structure.toString().matches(
                    "DatabaseTableStructureFingerprint[(]columns=1, indexes=0, sha256=[0-9a-f]{12}[)]"));
            assertFalse(structure.toString().contains("secret_name"));
        }

        @Test
        void exposesColumnAndIndexSignaturesAsReadableViewsWithoutMutating() {
            DatabaseTableStructureFingerprint structure =
                    DatabaseTableStructureFingerprint.create()
                            .column(1, "id", "bigint", null, 19, 0, false, false, true)
                            .column(2, "amount", "decimal", null, 18, 4, true, false, false)
                            .indexColumn("PRIMARY", true, true, 1, "id", null)
                            .indexColumn("idx_amount", false, false, 1, "amount", 16);

            DatabaseStructureMetadataView view = structure.asView();
            // 列按 position 排序暴露，最后一位升序列在末尾
            assertEquals(2, view.columnCount());
            assertEquals(2, view.columns().size());
            assertEquals("id", view.columns().get(0).name());
            assertEquals("bigint", view.columns().get(0).type());
            assertEquals(19, view.columns().get(0).precision());
            assertFalse(view.columns().get(0).nullable());
            assertTrue(view.columns().get(0).autoIncrement());
            assertEquals("amount", view.columns().get(1).name());
            assertEquals("decimal", view.columns().get(1).type());
            assertEquals(18, view.columns().get(1).precision());
            assertEquals(4, view.columns().get(1).scale());
            assertTrue(view.columns().get(1).nullable());

            assertEquals(2, view.indexes().size());
            DatabaseStructureMetadataView.IndexView primary = view.indexes().get(0);
            assertEquals("PRIMARY", primary.name());
            assertTrue(primary.primary());
            assertTrue(primary.unique());
            assertEquals(1, primary.columns().get(0).position());
            assertEquals("id", primary.columns().get(0).identity());
            assertTrue(primary.columns().get(0).prefixLength() == null);
            DatabaseStructureMetadataView.IndexView amountIndex = view.indexes().get(1);
            assertEquals("idx_amount", amountIndex.name());
            assertEquals(16, amountIndex.columns().get(0).prefixLength());

            // 视图不可变：调用方修改返回集合不应影响或崩溃
            org.junit.jupiter.api.Assertions.assertThrows(
                    UnsupportedOperationException.class,
                    () -> view.columns().add(null));
        }
    }

}

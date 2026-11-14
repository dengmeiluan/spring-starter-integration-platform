package io.github.dengmeiluan.infra.mapper;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureCatalogOriginMigrationContractTest {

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

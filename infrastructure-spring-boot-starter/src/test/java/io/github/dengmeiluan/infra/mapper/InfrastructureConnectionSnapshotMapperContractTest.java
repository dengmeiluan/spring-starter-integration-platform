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
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionSnapshotMapperContractTest {

    private static final String NAMESPACE =
            "io.github.dengmeiluan.infra.mapper.InfrastructureConnectionSnapshotMapper";

    // starter 化改造（R4b/R3）：断言对象从 quotehub scripts/sql 迁移文件改为
    // starter 全量建表脚本 V2__infrastructure_core_tables.sql（8 表 IF NOT EXISTS 幂等）。
    private static final Path SQL_FILE = Paths.get("src", "main", "resources",
            "infra-schema", "V2__infrastructure_core_tables.sql");
    private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
            "infrastructure", "InfrastructureConnectionSnapshotMapper.xml");

    @Test
    void durableSnapshotSchemaStoresOnlyMaskedFactsAndSafeCoordinates() throws IOException {
        assertTrue(Files.isRegularFile(SQL_FILE));
        String ddl = readLowercase(SQL_FILE);

        assertTrue(ddl.contains(
                "create table if not exists infra_connection_snapshot"));
        assertTrue(ddl.contains(
                "create table if not exists infra_connection_snapshot_record"));
        assertTrue(ddl.contains(
                "create table if not exists infra_connection_source_state"));
        assertTrue(ddl.contains(
                "unique key uk_infra_connection_snapshot_version (snapshot_version)"));
        assertTrue(ddl.contains(
                "unique key uk_infra_connection_snapshot_record (snapshot_id, connection_id)"));
        assertTrue(ddl.contains(
                "unique key uk_infra_connection_source_state (connection_source_key)"));
        assertTrue(ddl.contains("record_json json not null"));
        assertFalse(ddl.contains("password"));
        assertFalse(ddl.contains("secret_value"));
        assertFalse(ddl.contains("raw_content"));
        assertFalse(ddl.contains("config_content"));
    }

    @Test
    void mapperExposesAtomicPublicationRestoreAndSafeStateOperations() throws IOException {
        assertTrue(Files.isRegularFile(XML_FILE));
        String xml = readLowercase(XML_FILE);

        assertStatement(xml, "insertBuildingSnapshot");
        assertStatement(xml, "insertSnapshotRecords");
        assertStatement(xml, "selectPublishedSnapshotForUpdate");
        assertStatement(xml, "markPublishedSnapshotSuperseded");
        assertStatement(xml, "markSnapshotPublished");
        assertStatement(xml, "selectPublishedSnapshot");
        assertStatement(xml, "selectRecordsBySnapshotId");
        assertStatement(xml, "selectPublishedRecordByConnectionId");
        assertStatement(xml, "updatePublishedRecordVerification");
        assertStatement(xml, "upsertSourceState");
        assertStatement(xml, "selectAllSourceStates");
        assertStatement(xml, "deleteBuildingSnapshot");
        assertStatement(xml, "selectExpiredSnapshotIds");
        assertStatement(xml, "deleteRecordsBySnapshotIds");
        assertTrue(xml.contains("where s.published_at is not null"));
        assertFalse(xml.contains("${"));
        assertFalse(xml.contains("password"));
        assertFalse(xml.contains("secret_value"));
        assertFalse(xml.contains("raw_content"));
    }

    @Test
    void carryOverVerificationSqlJoinsPreviousAndStagedRows() throws Exception {
        // 大小写敏感：SQL 片段必须与 XML 实际写法逐字一致。
        // PG 方言（UPDATE ... SET ... FROM 来源 WHERE 联接）：目标列 SET 不带表别名
        // （PG 语法），来源行/联接条件均限定 old_row/new_row 别名。
        String xml = new String(Files.readAllBytes(XML_FILE), StandardCharsets.UTF_8);
        assertTrue(xml.contains("carryOverVerification"));
        assertTrue(xml.contains("old_row.last_verified_at IS NOT NULL"));
        assertTrue(xml.contains(
                "connectivity_status = old_row.connectivity_status"));
        assertTrue(xml.contains(
                "verification_reusable_until = old_row.verification_reusable_until"));
        assertTrue(xml.contains("old_row.snapshot_id = #{previousSnapshotId}"));
        assertTrue(xml.contains("old_row.connection_id = new_row.connection_id"));
        assertTrue(xml.contains("new_row.snapshot_id = #{newSnapshotId}"));
        assertTrue(xml.contains(
                "FROM infra_connection_snapshot_record old_row"));
    }

    @Test
    void updateStatementsNeverUseMysqlUpdateJoinDialect() throws IOException {
        // 底座强制 PG（InfrastructureDataSourceConfig）：UPDATE ... INNER JOIN /
        // UPDATE ... JOIN 为 MySQL 方言，真 PG 上语法报错；PG 联接更新 = UPDATE ... FROM。
        // 语义守卫覆盖全部 <update> 语句（select 内的 INNER JOIN 是标准 SQL，不受限）。
        String xml = new String(Files.readAllBytes(XML_FILE), StandardCharsets.UTF_8);
        java.util.regex.Matcher updates = java.util.regex.Pattern
                .compile("<update[^>]*>(.*?)</update>", java.util.regex.Pattern.DOTALL)
                .matcher(xml);
        int updateCount = 0;
        while (updates.find()) {
            updateCount++;
            assertFalse(updates.group(1).contains("JOIN"),
                    "UPDATE 语句不得使用 JOIN（PG 方言 = UPDATE ... FROM）");
        }
        assertEquals(4, updateCount, "快照 mapper 应含 4 条 update 语句");
    }

    @Test
    void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
        Configuration configuration = new Configuration();
        try (InputStream input = Resources.getResourceAsStream(
                "mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml")) {
            new XMLMapperBuilder(input, configuration,
                    "mapper/infrastructure/InfrastructureConnectionSnapshotMapper.xml",
                    configuration.getSqlFragments()).parse();
        }

        for (String id : new String[]{
                "insertBuildingSnapshot", "insertSnapshotRecords",
                "selectPublishedSnapshotForUpdate", "markPublishedSnapshotSuperseded",
                "markSnapshotPublished", "selectPublishedSnapshot",
                "selectRecordsBySnapshotId", "selectPublishedRecordByConnectionId",
                "updatePublishedRecordVerification", "upsertSourceState",
                "selectAllSourceStates", "deleteBuildingSnapshot",
                "selectExpiredSnapshotIds", "deleteRecordsBySnapshotIds",
                "carryOverVerification"
        }) {
            assertTrue(configuration.hasStatement(NAMESPACE + "." + id), id);
        }
    }

    @Test
    void v2MigrationCreatesAllEightInfrastructureTablesIdempotently() throws IOException {
        // R3.4 契约断言：V2 全量脚本必须恰好含 8 个 infra_ 建表语句，
        // 全部 CREATE TABLE IF NOT EXISTS（存量宿主幂等跳过 + 新宿主全量建）。
        String ddl = readLowercase(SQL_FILE);
        for (String table : new String[]{
                "infra_connection_snapshot",
                "infra_connection_snapshot_record",
                "infra_connection_source_state",
                "infra_connection_permission_proof",
                "infra_connection_verification_audit",
                "infra_resource_catalog",
                "infra_resource_scan_state",
                "infra_resource_structure_snapshot"}) {
            String anchor = "create table if not exists " + table;
            assertTrue(ddl.contains(anchor), anchor);
        }
        // 计数锚用通用前缀「create table if not exists infra_」：逐表锚存在前缀重叠
        // （infra_connection_snapshot 是 infra_connection_snapshot_record 的子串），
        // 逐表计数会虚增为 9。
        assertEquals(8, occurrences(ddl, "create table if not exists infra_"),
                "V2 必须恰好含 8 个 infra_ 建表语句");
    }

    private static int occurrences(String value, String token) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(token, offset)) >= 0) {
            count++;
            offset += token.length();
        }
        return count;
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

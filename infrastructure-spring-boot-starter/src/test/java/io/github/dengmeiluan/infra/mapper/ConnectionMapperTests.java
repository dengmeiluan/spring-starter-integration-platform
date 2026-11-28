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
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ConnectionMapperTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see InfrastructureConnectionSnapshotMapperContractTest
 * @see InfrastructurePlatformLinkMapperContractTest
 * @see InfrastructureConnectionPermissionProofMapperContractTest
 * @see InfrastructureConnectionVerificationAuditMapperContractTest
 */
@Suite
@SelectClasses({ConnectionMapperTests.InfrastructureConnectionSnapshotMapperContractTest.class, ConnectionMapperTests.InfrastructurePlatformLinkMapperContractTest.class, ConnectionMapperTests.InfrastructureConnectionPermissionProofMapperContractTest.class, ConnectionMapperTests.InfrastructureConnectionVerificationAuditMapperContractTest.class})
public final class ConnectionMapperTests {
    private ConnectionMapperTests() {
    }

    // ──── InfrastructureConnectionSnapshotMapperContractTest ────

    static class InfrastructureConnectionSnapshotMapperContractTest {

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
        void carryOverVerificationDoesNotCopyDerivedHealthAndRecomputeExists() throws Exception {
            // 2026-11-28：健康是派生值（inputs 含 connectivityStatus），而 carryOver 恰好
            // 改写 connectivityStatus。复制旧 health = 把「旧输入算出的结果」当成新输入的结果；
            // 旧行本身可能是错的（历史轮转造成 30 行矛盾），复制会把错误一路传下去。
            // 正确做法：carryOver 只搬验证列，健康由发布流程按最终列值重算
            // （InfrastructureConnectionSnapshotStoreImpl#recomputeHealthFromFinalColumns）。
            String xml = new String(Files.readAllBytes(XML_FILE), StandardCharsets.UTF_8);
            int start = xml.indexOf("<update id=\"carryOverVerification\">");
            assertTrue(start >= 0, "找不到 carryOverVerification 语句");
            String block = xml.substring(start, xml.indexOf("</update>", start));
            for (String col : new String[]{"health_state", "health_reason_code",
                    "health_reason_text", "health_next_action"}) {
                assertFalse(block.contains(col),
                        "carryOverVerification 不得复制派生列 " + col + "——必须重算");
            }
            assertTrue(block.contains("connectivity_status = old_row.connectivity_status"));
            assertTrue(block.contains("reason_code = old_row.reason_code"),
                    "验证列的继承不能被削弱");
            // 重算落点必须存在，否则矛盾行只会在轮转里继续累积
            assertTrue(xml.contains("<update id=\"updateRecordHealth\">"),
                    "必须存在 updateRecordHealth（发布事务内按最终列值重算健康）");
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
            assertEquals(5, updateCount, "快照 mapper 应含 5 条 update 语句（新增 updateRecordHealth）");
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


    // ──── InfrastructurePlatformLinkMapperContractTest ────

    /**
     * 平台链接 mapper 契约：V3 迁移 DDL 锚点（表/关键列/索引）、XML 五个
     * statement id、注入防线（无 ${ 拼接）、MyBatis 全量解析注册。
     * 形态对齐既有 *MapperContractTest 先例（如
     * InfrastructureConnectionPermissionProofMapperContractTest）。
     * 注意：本表设计内含 secret_cipher 列（AES-GCM Base64 密文，永不直出），
     * 故不沿用 proof 表「forbidden secret 列」断言——密文列存在本身是契约。
     */
    static class InfrastructurePlatformLinkMapperContractTest {

        private static final String NAMESPACE =
                "io.github.dengmeiluan.infra.mapper.InfrastructurePlatformLinkMapper";

        private static final Path SQL_FILE = Paths.get("src", "main", "resources",
                "infra-schema", "V3__platform_link.sql");
        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
                "infrastructure", "InfrastructurePlatformLinkMapper.xml");

        @Test
        void schemaAnchorsTableKeyColumnsAndGroupEnvIndex() throws IOException {
            assertTrue(Files.isRegularFile(SQL_FILE));
            String ddl = readLowercase(SQL_FILE);

            assertTrue(ddl.contains("create table if not exists infra_platform_link"));
            for (String column : new String[]{
                    "id", "platform_group", "link_name", "environment", "url", "account",
                    "secret_cipher", "remark", "sort_no", "created_by", "updated_by",
                    "created_at", "updated_at", "deleted"}) {
                assertTrue(ddl.contains(column), column);
            }
            assertTrue(ddl.contains(
                    "key idx_infra_platform_link_group_env (platform_group, environment, deleted)"));
            // 幂等迁移惯例：禁止破坏性 DDL（与 V2 契约测试同一防线）
            assertFalse(ddl.contains("drop "));
            assertFalse(ddl.contains("truncate"));
        }

        @Test
        void mapperExposesFiveStatementsWithoutInjectionSurface() throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE));
            String xml = readLowercase(XML_FILE);

            assertStatement(xml, "selectAllActive");
            assertStatement(xml, "selectActiveById");
            assertStatement(xml, "insert");
            assertStatement(xml, "updateActive");
            assertStatement(xml, "logicalDelete");
            // 注入防线：全部参数化（#{}），禁止 ${ 字符串拼接
            assertFalse(xml.contains("${"));
        }

        /**
         * insert 的软删列必须是布尔字面量。PG 方言下 deleted 列是 BOOLEAN
         * （V1 基线），insert 曾硬编码整数字面量 0——PolarDB 上新建平台链接必炸
         * （PSQLException: column "deleted" is of type boolean but expression is of
         * type integer），且 HTTP 仍 200、错误藏在响应体 data 里，前端只见「请求失败」。
         * 同文件 updateActive/logicalDelete 都写 true/false，insert 是漏网之鱼。
         */
        @Test
        void insertUsesBooleanLiteralForSoftDeleteColumn() throws IOException {
            String xml = readLowercase(XML_FILE);
            assertTrue(xml.contains("#{link.createdat}, #{link.updatedat}, false)"),
                    "insert 的 deleted 必须是布尔字面量 false（PG BOOLEAN 列不接受 integer）");
            for (String line : xml.split("\n")) {
                if (!line.contains("deleted")) {
                    continue;
                }
                assertFalse(line.matches("(?s).*},\\s*0\\).*"), "deleted 禁止整数字面量：" + line.trim());
            }
        }

        @Test
        void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(
                    "mapper/infrastructure/InfrastructurePlatformLinkMapper.xml")) {
                new XMLMapperBuilder(input, configuration,
                        "mapper/infrastructure/InfrastructurePlatformLinkMapper.xml",
                        configuration.getSqlFragments()).parse();
            }

            for (String id : new String[]{
                    "selectAllActive", "selectActiveById", "insert",
                    "updateActive", "logicalDelete"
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


    // ──── InfrastructureConnectionPermissionProofMapperContractTest ────

    static class InfrastructureConnectionPermissionProofMapperContractTest {

        private static final String NAMESPACE =
                "io.github.dengmeiluan.infra.mapper.InfrastructureConnectionPermissionProofMapper";

        // starter 化改造（R4b/R3）：断言对象改为 starter 全量建表脚本
        // V2__infrastructure_core_tables.sql，按表 section 提取后断言（其他表的
        // record_json/locator 列不落入本表 section，forbidden 语义保持）。
        private static final Path SQL_FILE = Paths.get("src", "main", "resources",
                "infra-schema", "V2__infrastructure_core_tables.sql");
        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
                "infrastructure", "InfrastructureConnectionPermissionProofMapper.xml");

        @Test
        void proofSchemaStoresOnlyStatusCodesWithDomainUniquenessAndExpiryIndex() throws IOException {
            assertTrue(Files.isRegularFile(SQL_FILE));
            String ddl = tableSection(readLowercase(SQL_FILE),
                    "infra_connection_permission_proof");

            assertTrue(ddl.contains(
                    "create table if not exists infra_connection_permission_proof"));
            assertTrue(ddl.contains(
                    "unique key uk_proof_connection_domain (connection_id, credential_domain)"));
            assertTrue(ddl.contains("key idx_proof_expires (expires_at)"));
            for (String column : new String[]{
                    "id", "connection_id", "credential_domain", "product_type",
                    "proof_status", "evidence_codes", "reason_code", "proof_source",
                    "proved_at", "expires_at", "create_time", "update_time"}) {
                assertTrue(ddl.contains(column), column);
            }
            assertFalse(ddl.contains("drop "));
            assertFalse(ddl.contains("truncate"));
            assertFalse(ddl.contains("password"));
            assertFalse(ddl.contains("secret"));
            assertFalse(ddl.contains("token"));
            assertFalse(ddl.contains("record_json"));
            assertFalse(ddl.contains("locator"));
        }

        @Test
        void mapperExposesUpsertLookupAndExpiryCleanupWithoutSecretColumns() throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE));
            String xml = readLowercase(XML_FILE);

            assertStatement(xml, "upsertProof");
            assertStatement(xml, "selectByConnectionAndDomain");
            assertStatement(xml, "selectByConnectionIds");
            assertStatement(xml, "deleteExpiredBefore");
            int duplicateKeyStart = xml.indexOf("on conflict");
            assertTrue(duplicateKeyStart >= 0, "1.0.17 PG 方言 upsert（on conflict ... do update set）");
            String updateClause = xml.substring(duplicateKeyStart,
                    xml.indexOf("</insert>", duplicateKeyStart));
            assertFalse(updateClause.contains("create_time"));
            assertFalse(xml.contains("${"));
            assertFalse(xml.contains("password"));
            assertFalse(xml.contains("secret"));
            assertFalse(xml.contains("token"));
            assertFalse(xml.contains("record_json"));
            assertFalse(xml.contains("locator"));
        }

        @Test
        void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
            Configuration configuration = new Configuration();
            try (InputStream input = Resources.getResourceAsStream(
                    "mapper/infrastructure/InfrastructureConnectionPermissionProofMapper.xml")) {
                new XMLMapperBuilder(input, configuration,
                        "mapper/infrastructure/InfrastructureConnectionPermissionProofMapper.xml",
                        configuration.getSqlFragments()).parse();
            }

            for (String id : new String[]{
                    "upsertProof", "selectByConnectionAndDomain",
                    "selectByConnectionIds", "deleteExpiredBefore"
            }) {
                assertTrue(configuration.hasStatement(NAMESPACE + "." + id), id);
            }
        }

        /** 从全量建表脚本提取单表 section：本表 create 起点至下一 create table（或文件尾）。 */
        private static String tableSection(String ddl, String table) {
            String anchor = "create table if not exists " + table;
            int start = ddl.indexOf(anchor);
            assertTrue(start >= 0, anchor);
            int next = ddl.indexOf("create table if not exists", start + anchor.length());
            return next < 0 ? ddl.substring(start) : ddl.substring(start, next);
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


    // ──── InfrastructureConnectionVerificationAuditMapperContractTest ────

    static class InfrastructureConnectionVerificationAuditMapperContractTest {

        // starter 化改造（R4b/R3）：断言对象改为 starter 全量建表脚本
        // V2__infrastructure_core_tables.sql，按表 section 提取后断言。
        private static final Path SQL_FILE = Paths.get("src", "main", "resources",
                "infra-schema", "V2__infrastructure_core_tables.sql");
        private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper",
                "infrastructure", "InfrastructureConnectionVerificationAuditMapper.xml");

        @Test
        void verificationAuditSchemaContainsOnlySafeIdentityAndOutcomeColumns() throws IOException {
            assertTrue(Files.isRegularFile(SQL_FILE));
            String sql = tableSection(readLowercase(SQL_FILE),
                    "infra_connection_verification_audit");

            assertTrue(sql.contains("create table if not exists infra_connection_verification_audit"));
            assertTrue(sql.contains("source_key char(64) not null"));
            assertTrue(sql.contains("target_fingerprint char(64) not null"));
            assertTrue(sql.contains("connectivity_status varchar(32) not null"));
            assertTrue(sql.contains("reuse_expires_at datetime(3) not null"));
            assertTrue(sql.contains("key idx_infra_verification_lookup"));
            assertTrue(sql.contains("key idx_infra_verification_trend"));
            assertTrue(sql.contains("key idx_infra_verification_cleanup"));
            assertNoSensitiveColumns(sql);
        }

        @Test
        void verificationAuditMapperUsesBoundParametersAndNeverProjectsSensitiveFields()
                throws IOException {
            assertTrue(Files.isRegularFile(XML_FILE));
            String xml = readLowercase(XML_FILE);

            assertTrue(xml.contains("namespace=\"io.github.dengmeiluan.infra.mapper.infrastructureconnectionverificationauditmapper\""));
            assertTrue(xml.contains("id=\"selectlatestreusable\""));
            assertTrue(xml.contains("id=\"selecthistory\""));
            assertTrue(xml.contains("id=\"selecttrend\""));
            assertTrue(xml.contains("#{sourcekey}"));
            assertTrue(xml.contains("#{targetfingerprint}"));
            assertTrue(xml.contains("order by verified_at desc, id desc"));
            assertNoSensitiveColumns(xml);
        }

        /** 从全量建表脚本提取单表 section：本表 create 起点至下一 create table（或文件尾）。 */
        private String tableSection(String ddl, String table) {
            String anchor = "create table if not exists " + table;
            int start = ddl.indexOf(anchor);
            assertTrue(start >= 0, anchor);
            int next = ddl.indexOf("create table if not exists", start + anchor.length());
            return next < 0 ? ddl.substring(start) : ddl.substring(start, next);
        }

        private String readLowercase(Path path) throws IOException {
            return new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
        }

        private void assertNoSensitiveColumns(String text) {
            for (String forbidden : new String[]{
                    "password", "passwd", "token", "username", "endpoint", "connection_string",
                    "connectionstring", "secret_value", "config_content", "raw_content"
            }) {
                assertFalse(text.matches("(?s).*\\b" + forbidden + "\\b.*"),
                        "sensitive field must not be persisted: " + forbidden);
            }
        }
    }

}

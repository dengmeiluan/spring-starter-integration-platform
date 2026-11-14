package io.github.dengmeiluan.infra.mapper;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionVerificationAuditMapperContractTest {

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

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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureConnectionPermissionProofMapperContractTest {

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

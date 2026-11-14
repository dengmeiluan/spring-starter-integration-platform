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

/**
 * 平台链接 mapper 契约：V3 迁移 DDL 锚点（表/关键列/索引）、XML 五个
 * statement id、注入防线（无 ${ 拼接）、MyBatis 全量解析注册。
 * 形态对齐既有 *MapperContractTest 先例（如
 * InfrastructureConnectionPermissionProofMapperContractTest）。
 * 注意：本表设计内含 secret_cipher 列（AES-GCM Base64 密文，永不直出），
 * 故不沿用 proof 表「forbidden secret 列」断言——密文列存在本身是契约。
 */
class InfrastructurePlatformLinkMapperContractTest {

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

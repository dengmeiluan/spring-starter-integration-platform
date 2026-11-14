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

class InfrastructureResourceStructureSnapshotMapperContractTest {

    private static final String NAMESPACE =
            "io.github.dengmeiluan.infra.mapper.InfrastructureResourceStructureSnapshotMapper";

    private static final Path XML_FILE = Paths.get("src", "main", "resources", "mapper", "infrastructure",
            "InfrastructureResourceStructureSnapshotMapper.xml");

    @Test
    void mapperExposesStructureSnapshotOperations() throws IOException {
        assertTrue(Files.isRegularFile(XML_FILE));
        String xml = readLowercase(XML_FILE);

        assertStatement(xml, "upsertBatch");
        assertStatement(xml, "selectByResourceKey");
        assertStatement(xml, "selectObsoleteStructureIds");
        assertStatement(xml, "deleteStructureByIds");
        assertFalse(xml.contains("${"));
    }

    @Test
    void mapperXmlParsesAndRegistersEveryStatement() throws IOException {
        Configuration configuration = new Configuration();
        try (InputStream input = Resources.getResourceAsStream(
                "mapper/infrastructure/InfrastructureResourceStructureSnapshotMapper.xml")) {
            new XMLMapperBuilder(input, configuration,
                    "mapper/infrastructure/InfrastructureResourceStructureSnapshotMapper.xml",
                    configuration.getSqlFragments()).parse();
        }

        for (String id : new String[]{
                "upsertBatch", "selectByResourceKey",
                "selectObsoleteStructureIds", "deleteStructureByIds"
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

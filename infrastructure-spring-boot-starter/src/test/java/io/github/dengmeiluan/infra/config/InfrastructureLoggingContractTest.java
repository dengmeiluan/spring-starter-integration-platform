package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureLoggingContractTest {

    @Test
    void infrastructureCatalogMappersDoNotEmitSqlParametersAtDebugLevel()
            throws IOException {
        String applicationYaml;
        try (java.io.InputStream input = new ClassPathResource(
                "application.yml").getInputStream()) {
            applicationYaml = StreamUtils.copyToString(
                    input, StandardCharsets.UTF_8);
        }

        assertTrue(applicationYaml.contains(
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper: info"));
        assertTrue(applicationYaml.contains(
                "io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper: info"));
    }
}

package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InfrastructureAdditionalTemplateRendererTest {

    @Test
    void springBoot24UsesConfigImportWithoutLeakingIntoThe2312BootstrapFamily() {
        SpringBoot24ConfigImportTemplateRenderer renderer =
                new SpringBoot24ConfigImportTemplateRenderer();

        Map<String, byte[]> files;
        try (InfrastructureTemplateContext context = context()) {
            files = renderer.render(context);
        }

        assertEquals(new InfrastructureTemplateKey(
                        "NACOS", "SPRING_BOOT", "2.4+",
                        "PROPERTIES", "ENV_REFERENCE"),
                renderer.key());
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                        "application-dev.properties",
                        "connection-manifest.json")),
                files.keySet());
        String application = text(files, "application-dev.properties");
        assertTrue(application.contains("spring.config.import=optional:nacos:"));
        assertFalse(application.contains("spring.cloud.bootstrap.enabled"));
        assertFalse(files.containsKey("bootstrap.properties"));
    }

    @Test
    void nativeDeveloperSnippetsUseEnvironmentReferencesForSupportedClients() {
        List<DeveloperClientTemplateRenderer> renderers = Arrays.asList(
                DeveloperClientTemplateRenderer.jdbcProperties(),
                DeveloperClientTemplateRenderer.jdbcYaml(),
                DeveloperClientTemplateRenderer.pythonSqlAlchemy(),
                DeveloperClientTemplateRenderer.pythonRedis(),
                DeveloperClientTemplateRenderer.pythonElasticsearch(),
                DeveloperClientTemplateRenderer.pythonKafka(),
                DeveloperClientTemplateRenderer.nodeEnv(),
                DeveloperClientTemplateRenderer.nodeJson(),
                DeveloperClientTemplateRenderer.redisUri(),
                DeveloperClientTemplateRenderer.kafkaClientProperties(),
                DeveloperClientTemplateRenderer.rocketMqClientProperties());

        for (DeveloperClientTemplateRenderer renderer : renderers) {
            Map<String, byte[]> files;
            try (InfrastructureTemplateContext context = context()) {
                files = renderer.render(context);
            }
            assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                    renderer.compatibility(), renderer.key().toString());
            assertFalse(renderer.requiresCredential(), renderer.key().toString());
            assertEquals(1, files.size(), renderer.key().toString());
            String content = text(files, files.keySet().iterator().next());
            assertTrue(content.contains("${"), renderer.key().toString());
            assertFalse(content.contains("synthetic-nacos-password"),
                    renderer.key().toString());
            assertFalse(content.contains("synthetic-access-key"),
                    renderer.key().toString());
        }
    }

    @Test
    void desktopToolOutputsStayAssistedCopyUntilVersionedImportIsValidated() {
        List<DeveloperClientTemplateRenderer> renderers = Arrays.asList(
                DeveloperClientTemplateRenderer.dataGripAssistedCopy(),
                DeveloperClientTemplateRenderer.dBeaverAssistedCopy(),
                DeveloperClientTemplateRenderer.redisDesktopAssistedCopy(),
                DeveloperClientTemplateRenderer.elasticsearchDesktopAssistedCopy(),
                DeveloperClientTemplateRenderer.navicatAssistedCopy());

        for (DeveloperClientTemplateRenderer renderer : renderers) {
            assertEquals(InfrastructureTemplateCompatibility.ASSISTED_COPY,
                    renderer.compatibility(), renderer.key().toString());
            try (InfrastructureTemplateContext context = context()) {
                String content = text(renderer.render(context),
                        "assisted-copy.txt");
                assertTrue(content.contains("辅助复制"), renderer.key().toString());
                assertFalse(content.contains("一键导入"), renderer.key().toString());
                assertFalse(content.contains("synthetic-nacos-password"),
                        renderer.key().toString());
            }
        }
    }

    @Test
    void nacosCoordinatesManifestContainsOnlySafeSourceCoordinates() {
        NacosCoordinatesTemplateRenderer renderer =
                new NacosCoordinatesTemplateRenderer();

        String content;
        try (InfrastructureTemplateContext context = context()) {
            content = text(renderer.render(context), "nacos-coordinates.json");
        }

        assertTrue(content.contains("nacos.example.test:8848"));
        assertTrue(content.contains("synthetic-namespace-id"));
        assertTrue(content.contains("synthetic-group"));
        assertTrue(content.contains("synthetic.properties"));
        assertFalse(content.contains("synthetic-nacos-password"));
        assertFalse(content.contains("synthetic-access-key"));
    }

    private static InfrastructureTemplateContext context() {
        return SpringBoot2312PropertiesTemplateRendererTest.context();
    }

    private static String text(Map<String, byte[]> files, String name) {
        return new String(files.get(name), StandardCharsets.UTF_8);
    }
}

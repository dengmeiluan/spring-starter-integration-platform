package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.model.SecretState;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SpringBoot2312PropertiesTemplateRendererTest {

    private static final InfrastructureTemplateKey KEY = new InfrastructureTemplateKey(
            "NACOS", "SPRING_BOOT", "2.3.12.RELEASE", "PROPERTIES", "ENV_REFERENCE");

    @Test
    void rendersExactHoxtonCompatiblePropertiesWithoutConfigImportOrLiteralCredentials()
            throws Exception {
        SpringBoot2312PropertiesTemplateRenderer renderer =
                new SpringBoot2312PropertiesTemplateRenderer();

        Map<String, byte[]> files;
        try (InfrastructureTemplateContext context = context()) {
            files = renderer.render(context);
        }

        assertEquals(KEY, renderer.key());
        assertEquals(InfrastructureTemplateCompatibility.NATIVE_TEMPLATE,
                renderer.compatibility());
        assertFalse(renderer.requiresCredential());
        assertEquals(new LinkedHashSet<>(Arrays.asList(
                        "bootstrap.properties",
                        "application-dev.properties",
                        "connection-manifest.json")),
                files.keySet());

        String expectedBootstrap = String.join("\n",
                "spring.application.name=synthetic-app",
                "spring.profiles.active=dev",
                "spring.cloud.bootstrap.enabled=true",
                "spring.cloud.nacos.config.server-addr=nacos.example.test:8848",
                "spring.cloud.nacos.config.namespace=synthetic-namespace-id",
                "spring.cloud.nacos.config.group=synthetic-group",
                "spring.cloud.nacos.config.file-extension=properties",
                "spring.cloud.nacos.config.extension-configs[0].data-id=synthetic.properties",
                "spring.cloud.nacos.config.extension-configs[0].group=synthetic-group",
                "spring.cloud.nacos.config.extension-configs[0].refresh=true",
                "spring.cloud.nacos.config.username=${NACOS_USERNAME:}",
                "spring.cloud.nacos.config.password=${NACOS_PASSWORD:}");
        String bootstrap = text(files, "bootstrap.properties");
        assertEquals(expectedBootstrap, bootstrap);
        assertFalse(bootstrap.contains("spring.config.import"));
        assertFalse(bootstrap.contains("synthetic-nacos-password"));
        assertFalse(bootstrap.contains("synthetic-user:nacos"));

        JsonNode manifest = new ObjectMapper().readTree(text(files,
                "connection-manifest.json"));
        assertEquals("synthetic-connection", manifest.path("connectionId").asText());
        assertEquals("dev", manifest.path("environment").asText());
        assertEquals("ALIYUN_MSE", manifest.path("provider").asText());
        assertEquals("nacos.example.test:8848",
                manifest.path("nacosServerAddress").asText());
        assertEquals("synthetic-namespace-id", manifest.path("namespaceId").asText());
        assertEquals("PROPERTIES", manifest.path("targetFormat").asText());
        assertEquals("ENV_REFERENCE", manifest.path("credentialMode").asText());
        assertEquals("NATIVE_TEMPLATE", manifest.path("compatibility").asText());

        String allFiles = files.values().stream()
                .map(value -> new String(value, StandardCharsets.UTF_8))
                .reduce("", String::concat);
        assertFalse(allFiles.contains("synthetic-nacos-password"));
        assertFalse(allFiles.contains("synthetic-access-key"));
        assertFalse(allFiles.contains("@nacos.example.test"));
    }

    @Test
    void rejectsCredentialBearingNacosAddressEvenWithoutAScheme() {
        InfrastructureTemplateContext context = InfrastructureTemplateContext.builder()
                .connection(connection(
                        "synthetic-user:synthetic-password@nacos.example.test:8848"))
                .applicationName("synthetic-app")
                .profile("dev")
                .requestedDataIds(Collections.singletonList("synthetic.properties"))
                .refreshFlags(Collections.singletonMap("synthetic.properties", true))
                .build();

        try (InfrastructureTemplateContext ignored = context) {
            assertThrows(io.github.dengmeiluan.infra.common.BizException.class,
                    () -> new SpringBoot2312PropertiesTemplateRenderer().render(context));
        }
    }

    @Test
    void clearsCallbackScopedResolvedFieldsOnClose() {
        InfrastructureTemplateContext context = context();
        assertEquals("synthetic-nacos-password",
                context.getResolvedField("password"));

        context.close();

        assertNull(context.getResolvedField("password"));
        assertEquals(Collections.emptyMap(), context.getResolvedFields());
    }

    static InfrastructureTemplateContext context() {
        Map<String, String> resolvedFields = new LinkedHashMap<>();
        resolvedFields.put("username", "synthetic-user");
        resolvedFields.put("password", "synthetic-nacos-password");
        resolvedFields.put("accessKey", "synthetic-access-key");
        return InfrastructureTemplateContext.builder()
                .connection(connection())
                .resolvedFields(resolvedFields)
                .applicationName("synthetic-app")
                .profile("dev")
                .requestedDataIds(Collections.singletonList("synthetic.properties"))
                .refreshFlags(Collections.singletonMap("synthetic.properties", true))
                .build();
    }

    static InfrastructureConnectionVO connection() {
        return connection("nacos.example.test:8848");
    }

    private static InfrastructureConnectionVO connection(String nacosServerAddress) {
        return InfrastructureConnectionVO.builder()
                .connectionId("synthetic-connection")
                .environment("dev")
                .providerType("ALIYUN_MSE")
                .productType("NACOS")
                .nacosServerAddress(nacosServerAddress)
                .namespaceId("synthetic-namespace-id")
                .namespaceName("synthetic-namespace")
                .group("synthetic-group")
                .dataId("synthetic.properties")
                .configFormat("properties")
                .secretState(SecretState.AVAILABLE)
                .reasonCode("APPROVED_TEST_READ_WRITE")
                .allowedExportFormats(Collections.singletonList(
                        "SPRING_BOOT_2_3_PROPERTIES"))
                .allowedActions(Arrays.asList(
                        "GENERATE_TEMPLATE", "EXPORT_CREDENTIALS"))
                .build();
    }

    private static String text(Map<String, byte[]> files, String name) {
        return new String(files.get(name), StandardCharsets.UTF_8);
    }
}

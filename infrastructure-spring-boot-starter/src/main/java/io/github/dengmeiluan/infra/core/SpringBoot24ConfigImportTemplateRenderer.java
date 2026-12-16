package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.parser.JavaPropertiesEncoder;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SpringBoot24ConfigImportTemplateRenderer
        implements InfrastructureConnectionTemplateRenderer {

    private static final InfrastructureTemplateKey TEMPLATE_KEY =
            new InfrastructureTemplateKey(
                    "NACOS", "SPRING_BOOT", "2.4+",
                    "PROPERTIES", "ENV_REFERENCE");

    @Override
    public InfrastructureTemplateKey key() {
        return TEMPLATE_KEY;
    }

    @Override
    public InfrastructureTemplateCompatibility compatibility() {
        return InfrastructureTemplateCompatibility.NATIVE_TEMPLATE;
    }

    @Override
    public boolean requiresCredential() {
        return false;
    }

    @Override
    public Map<String, byte[]> render(InfrastructureTemplateContext context) {
        InfrastructureConnectionVO connection = context.getConnection();
        List<String> dataIds = SpringBoot2312PropertiesTemplateRenderer
                .requestedDataIds(context);
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("spring.application.name", context.getApplicationName());
        properties.put("spring.profiles.active", context.getProfile());
        properties.put("spring.cloud.nacos.config.server-addr",
                SpringBoot2312PropertiesTemplateRenderer.safeEndpoint(
                        connection.getNacosServerAddress()));
        properties.put("spring.cloud.nacos.config.namespace",
                connection.getNamespaceId() == null ? "" : connection.getNamespaceId());
        properties.put("spring.cloud.nacos.config.username", "${NACOS_USERNAME:}");
        properties.put("spring.cloud.nacos.config.password", "${NACOS_PASSWORD:}");
        if (!dataIds.isEmpty()) {
            String dataId = dataIds.get(0);
            properties.put("spring.config.import", "optional:nacos:" + dataId
                    + "?group=" + value(connection.getGroup())
                    + "&refreshEnabled=" + context.isRefreshEnabled(dataId));
        }

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("application-" + context.getProfile() + ".properties",
                JavaPropertiesEncoder.renderTemplate(properties)
                        .getBytes(StandardCharsets.UTF_8));
        files.put("connection-manifest.json",
                SpringBoot2312PropertiesTemplateRenderer.manifest(
                        context, key(), compatibility()));
        return Collections.unmodifiableMap(files);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}

package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.parser.JavaPropertiesEncoder;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SpringBoot2312PropertiesTemplateRenderer
        implements InfrastructureConnectionTemplateRenderer {

    static final InfrastructureTemplateKey TEMPLATE_KEY = new InfrastructureTemplateKey(
            "NACOS", "SPRING_BOOT", "2.3.12.RELEASE",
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
        List<String> dataIds = requestedDataIds(context);
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("spring.application.name", context.getApplicationName());
        properties.put("spring.profiles.active", context.getProfile());
        properties.put("spring.cloud.bootstrap.enabled", "true");
        properties.put("spring.cloud.nacos.config.server-addr",
                safeEndpoint(connection.getNacosServerAddress()));
        properties.put("spring.cloud.nacos.config.namespace",
                safeValue(connection.getNamespaceId()));
        properties.put("spring.cloud.nacos.config.group",
                safeValue(connection.getGroup()));
        properties.put("spring.cloud.nacos.config.file-extension",
                fileExtension(connection));
        for (int index = 0; index < dataIds.size(); index++) {
            String prefix = "spring.cloud.nacos.config.extension-configs[" + index + "]";
            String dataId = dataIds.get(index);
            properties.put(prefix + ".data-id", dataId);
            properties.put(prefix + ".group", safeValue(connection.getGroup()));
            properties.put(prefix + ".refresh",
                    Boolean.toString(context.isRefreshEnabled(dataId)));
        }
        properties.put("spring.cloud.nacos.config.username", "${NACOS_USERNAME:}");
        properties.put("spring.cloud.nacos.config.password", "${NACOS_PASSWORD:}");

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("bootstrap.properties", bytes(
                JavaPropertiesEncoder.renderTemplate(properties)));
        files.put("application-" + context.getProfile() + ".properties",
                bytes("# Profile-specific target connection settings."));
        files.put("connection-manifest.json", manifest(context, key(), compatibility()));
        return Collections.unmodifiableMap(files);
    }

    static byte[] manifest(InfrastructureTemplateContext context,
                           InfrastructureTemplateKey key,
                           InfrastructureTemplateCompatibility compatibility) {
        InfrastructureConnectionVO connection = context.getConnection();
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("connectionId", connection.getConnectionId());
        manifest.put("environment", connection.getEnvironment());
        manifest.put("provider", connection.getProviderType());
        manifest.put("nacosServerAddress", safeEndpoint(
                connection.getNacosServerAddress()));
        manifest.put("namespaceId", connection.getNamespaceId());
        manifest.put("namespaceName", connection.getNamespaceName());
        manifest.put("group", connection.getGroup());
        manifest.put("dataIds", requestedDataIds(context));
        manifest.put("targetFormat", key.getOutputFormat());
        manifest.put("credentialMode", key.getCredentialMode());
        manifest.put("compatibility", compatibility.name());
        List<String> reasonCodes = new ArrayList<>();
        if (connection.getReasonCode() != null
                && !connection.getReasonCode().trim().isEmpty()) {
            reasonCodes.add(connection.getReasonCode());
        }
        manifest.put("reasonCodes", reasonCodes);
        try {
            return new ObjectMapper().writeValueAsBytes(manifest);
        } catch (JsonProcessingException exception) {
            throw new BizException("生成安全连接清单失败");
        }
    }

    static List<String> requestedDataIds(InfrastructureTemplateContext context) {
        if (!context.getRequestedDataIds().isEmpty()) {
            return context.getRequestedDataIds();
        }
        String dataId = context.getConnection().getDataId();
        return dataId == null || dataId.trim().isEmpty()
                ? Collections.emptyList()
                : Collections.singletonList(dataId);
    }

    static String safeEndpoint(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        String endpoint = value.trim();
        if (endpoint.contains("@")) {
            throw new BizException("连接地址不能包含凭据");
        }
        return endpoint;
    }

    private static String safeValue(String value) {
        return value == null ? "" : value;
    }

    private static String fileExtension(InfrastructureConnectionVO connection) {
        String value = connection.getConfigFormat();
        return value == null || value.trim().isEmpty()
                ? "properties" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}

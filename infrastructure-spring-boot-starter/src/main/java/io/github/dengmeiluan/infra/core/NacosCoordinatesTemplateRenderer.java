package io.github.dengmeiluan.infra.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NacosCoordinatesTemplateRenderer
        implements InfrastructureConnectionTemplateRenderer {

    private static final InfrastructureTemplateKey TEMPLATE_KEY =
            new InfrastructureTemplateKey(
                    "NACOS", "NATIVE", "ANY", "JSON", "SAFE_METADATA");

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
    public String targetTool() {
        return "NACOS";
    }

    @Override
    public Map<String, byte[]> render(InfrastructureTemplateContext context) {
        InfrastructureConnectionVO connection = context.getConnection();
        Map<String, Object> coordinates = new LinkedHashMap<>();
        coordinates.put("nacosServerAddress",
                SpringBoot2312PropertiesTemplateRenderer.safeEndpoint(
                        connection.getNacosServerAddress()));
        coordinates.put("namespaceId", connection.getNamespaceId());
        coordinates.put("namespaceName", connection.getNamespaceName());
        coordinates.put("group", connection.getGroup());
        coordinates.put("dataIds",
                SpringBoot2312PropertiesTemplateRenderer.requestedDataIds(context));
        try {
            return Collections.singletonMap("nacos-coordinates.json",
                    new ObjectMapper().writeValueAsBytes(coordinates));
        } catch (JsonProcessingException exception) {
            throw new BizException("生成 Nacos 安全坐标失败");
        }
    }
}

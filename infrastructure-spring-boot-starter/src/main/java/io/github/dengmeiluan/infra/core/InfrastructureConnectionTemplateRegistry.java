package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.registry.InfrastructureProductCapabilityRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class InfrastructureConnectionTemplateRegistry {

    private static final Set<String> ALLOWED_RISK_LEVELS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    InfrastructureConnectionTemplateRenderer.RISK_SAFE_METADATA,
                    InfrastructureConnectionTemplateRenderer.RISK_SHORT_LIVED_SECRET,
                    InfrastructureConnectionTemplateRenderer.RISK_HIGH_RISK_ADMIN)));

    private final Map<InfrastructureTemplateKey, InfrastructureConnectionTemplateRenderer>
            renderers;

    public InfrastructureConnectionTemplateRegistry(
            Collection<? extends InfrastructureConnectionTemplateRenderer> renderers,
            InfrastructureProductCapabilityRegistry productRegistry) {
        Map<InfrastructureTemplateKey, InfrastructureConnectionTemplateRenderer> entries =
                new LinkedHashMap<>();
        for (InfrastructureConnectionTemplateRenderer renderer : renderers) {
            validateMetadata(renderer, productRegistry);
            InfrastructureConnectionTemplateRenderer previous =
                    entries.put(renderer.key(), renderer);
            if (previous != null) {
                throw new IllegalArgumentException("Duplicate infrastructure template key: "
                        + renderer.key());
            }
        }
        this.renderers = Collections.unmodifiableMap(entries);
    }

    public Collection<InfrastructureConnectionTemplateRenderer> renderers() {
        return renderers.values();
    }

    public InfrastructureConnectionTemplateRenderer require(InfrastructureTemplateKey key) {
        InfrastructureConnectionTemplateRenderer renderer = renderers.get(key);
        if (renderer == null) {
            throw new BizException("不支持所选模板版本或格式");
        }
        return renderer;
    }

    public List<String> supportedFormats(InfrastructureConnectionVO connection) {
        List<String> supported = new ArrayList<>();
        List<String> actions = connection.getAllowedActions();
        boolean mayExportCredentials = actions != null
                && actions.contains("EXPORT_CREDENTIALS");
        for (String format : connection.getAllowedExportFormats()) {
            if (!"CREDENTIALS".equals(format) || mayExportCredentials) {
                supported.add(format);
            }
        }
        return Collections.unmodifiableList(supported);
    }

    public boolean supports(
            InfrastructureConnectionVO connection,
            InfrastructureTemplateKey key) {
        require(key);
        String targetProduct = key.getProductType();
        if ("GENERIC".equals(targetProduct)) {
            return true;
        }
        if ("NACOS".equals(targetProduct)) {
            return hasText(connection.getNacosServerAddress())
                    && hasText(connection.getNamespaceId())
                    || connection.getAllowedExportFormats().contains(
                            "SPRING_BOOT_2_3_PROPERTIES")
                    || connection.getAllowedExportFormats().contains(
                            "NACOS_COORDINATES");
        }
        if ("DATABASE".equals(targetProduct)) {
            return "DATABASE".equals(connection.getArchitectureType());
        }
        return targetProduct.equals(connection.getProductType());
    }

    private void validateMetadata(
            InfrastructureConnectionTemplateRenderer renderer,
            InfrastructureProductCapabilityRegistry productRegistry) {
        Set<String> products = renderer.applicableProducts();
        if (products == null || products.isEmpty()) {
            throw new IllegalArgumentException(
                    "Template declares no applicable products: " + renderer.key());
        }
        for (String product : products) {
            if (!productRegistry.contains(product)
                    || InfrastructureProductCapabilityRegistry.UNKNOWN_PRODUCT_KEY
                            .equals(product)) {
                throw new IllegalArgumentException(
                        "Template declares unregistered applicable product "
                                + product + ": " + renderer.key());
            }
        }
        if (!hasText(renderer.targetTool())) {
            throw new IllegalArgumentException(
                    "Template declares no target tool: " + renderer.key());
        }
        if (!ALLOWED_RISK_LEVELS.contains(renderer.riskLevel())) {
            throw new IllegalArgumentException(
                    "Template declares unknown risk level "
                            + renderer.riskLevel() + ": " + renderer.key());
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

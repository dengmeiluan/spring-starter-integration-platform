package io.github.dengmeiluan.infra.core;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

public interface InfrastructureConnectionTemplateRenderer {

    String RISK_SAFE_METADATA = "SAFE_METADATA";
    String RISK_SHORT_LIVED_SECRET = "SHORT_LIVED_SECRET";
    String RISK_HIGH_RISK_ADMIN = "HIGH_RISK_ADMIN";

    InfrastructureTemplateKey key();

    InfrastructureTemplateCompatibility compatibility();

    boolean requiresCredential();

    Map<String, byte[]> render(InfrastructureTemplateContext context);

    /**
     * Canonical product keys this template can be exported for. Values must
     * exist in {@code InfrastructureProductCapabilityRegistry}; templates keyed
     * on synthetic families such as DATABASE/GENERIC must override this.
     */
    default Set<String> applicableProducts() {
        return Collections.singleton(key().getProductType());
    }

    /**
     * Tool the rendered artifact targets, e.g. SPRING_BOOT, DATAGRIP, NACOS.
     */
    default String targetTool() {
        return key().getStack();
    }

    /**
     * Whether the rendered artifact embeds a short-lived secret value instead
     * of environment placeholders.
     */
    default boolean containsShortLivedSecret() {
        return false;
    }

    /**
     * Registry-owned risk level: SAFE_METADATA, SHORT_LIVED_SECRET or
     * HIGH_RISK_ADMIN.
     */
    default String riskLevel() {
        return containsShortLivedSecret() ? RISK_SHORT_LIVED_SECRET : RISK_SAFE_METADATA;
    }
}

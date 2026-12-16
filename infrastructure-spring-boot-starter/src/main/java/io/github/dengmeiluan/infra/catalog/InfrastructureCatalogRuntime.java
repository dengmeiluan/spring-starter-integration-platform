package io.github.dengmeiluan.infra.catalog;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

@Component
public class InfrastructureCatalogRuntime {

    private final InfrastructureCatalogOrigin origin;

    public InfrastructureCatalogRuntime(Environment environment) {
        if (environment == null) {
            throw new IllegalArgumentException("Infrastructure catalog environment is required");
        }
        this.origin = Arrays.asList(environment.getActiveProfiles()).contains("e2e")
                ? InfrastructureCatalogOrigin.E2E
                : InfrastructureCatalogOrigin.REAL;
    }

    public InfrastructureCatalogOrigin origin() {
        return origin;
    }

    public void requireRealProviderAction() {
        if (origin != InfrastructureCatalogOrigin.REAL) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
    }
}

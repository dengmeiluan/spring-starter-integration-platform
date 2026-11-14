package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InfrastructureCatalogRuntimeTest {

    @Test
    void normalRuntimeIsAlwaysReal() {
        InfrastructureCatalogRuntime runtime =
                new InfrastructureCatalogRuntime(new MockEnvironment());

        assertEquals(InfrastructureCatalogOrigin.REAL, runtime.origin());
    }

    @Test
    void e2eProfileIsAlwaysE2eAndRejectsRealProviderActions() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("e2e");
        InfrastructureCatalogRuntime runtime =
                new InfrastructureCatalogRuntime(environment);

        assertEquals(InfrastructureCatalogOrigin.E2E, runtime.origin());
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                runtime::requireRealProviderAction);
        assertEquals(InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                exception.getErrorCode());
    }
}

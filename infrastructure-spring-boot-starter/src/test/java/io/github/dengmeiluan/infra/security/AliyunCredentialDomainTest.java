package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AliyunCredentialDomainTest {

    @Test
    void mapsOnlyCanonicalBusinessEnvironmentsToFixedDomains() {
        assertEquals(AliyunCredentialDomain.TEST,
                AliyunCredentialDomain.forEnvironment("dev"));
        assertEquals(AliyunCredentialDomain.TEST,
                AliyunCredentialDomain.forEnvironment("qa"));
        assertEquals(AliyunCredentialDomain.TEST,
                AliyunCredentialDomain.forEnvironment("uat"));
        assertEquals(AliyunCredentialDomain.PROD,
                AliyunCredentialDomain.forEnvironment("prod"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "DEV", "production", "prod "})
    void rejectsEveryNonCanonicalEnvironment(String environment) {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> AliyunCredentialDomain.forEnvironment(environment));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                exception.getErrorCode());
    }

    @Test
    void rejectsNullEnvironment() {
        InfrastructureCatalogException exception = assertThrows(
                InfrastructureCatalogException.class,
                () -> AliyunCredentialDomain.forEnvironment(null));

        assertEquals(InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID,
                exception.getErrorCode());
    }
}

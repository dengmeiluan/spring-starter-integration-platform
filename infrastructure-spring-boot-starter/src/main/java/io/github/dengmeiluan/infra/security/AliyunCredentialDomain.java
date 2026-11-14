package io.github.dengmeiluan.infra.security;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;

public enum AliyunCredentialDomain {
    TEST,
    PROD;

    public static AliyunCredentialDomain forEnvironment(String environment) {
        if ("dev".equals(environment) || "qa".equals(environment)
                || "uat".equals(environment)) {
            return TEST;
        }
        if ("prod".equals(environment)) {
            return PROD;
        }
        throw new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_REGISTRATION_INVALID);
    }
}

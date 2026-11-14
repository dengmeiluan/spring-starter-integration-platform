package io.github.dengmeiluan.infra.catalog;

public enum InfrastructureCatalogErrorCode {
    CATALOG_NOT_READY("The infrastructure resource catalog is not ready"),
    SOURCE_DISABLED("The infrastructure source is disabled"),
    SOURCE_PARTIAL("The infrastructure source returned a partial result"),
    SOURCE_TIMEOUT("The infrastructure source timed out"),
    SOURCE_BUSY("The infrastructure source is busy"),
    SOURCE_UNREACHABLE("The infrastructure source is unreachable"),
    SOURCE_DISCOVERY_FAILED("Infrastructure source discovery failed"),
    SOURCE_REGISTRATION_INVALID("The infrastructure source registration is invalid"),
    READONLY_CREDENTIAL_REQUIRED("Validated read-only credentials are required"),
    READONLY_VERIFICATION_FAILED("Read-only credential verification failed"),
    RESOURCE_NOT_FOUND("The infrastructure resource was not found"),
    CONSOLE_LINK_UNAVAILABLE("The infrastructure console link is unavailable"),
    SCOPE_FORBIDDEN("The requested infrastructure scope is forbidden"),
    RATE_LIMITED("The infrastructure request was rate limited"),
    UNSUPPORTED_RESOURCE_TYPE("The infrastructure resource type is unsupported"),
    INVALID_REQUEST("The infrastructure request is invalid"),
    PLATFORM_LINK_SECRET_NOT_CONFIGURED("The platform link secret key is not configured"),
    PLATFORM_LINK_NOT_FOUND("The platform link was not found"),
    PLATFORM_LINK_NO_SECRET("The platform link has no secret"),
    PLATFORM_LINK_INVALID_URL("The platform link url is invalid"),
    INTERNAL_ERROR("The infrastructure request failed");

    private final String safeMessage;

    InfrastructureCatalogErrorCode(String safeMessage) {
        this.safeMessage = safeMessage;
    }

    public String getSafeMessage() {
        return safeMessage;
    }
}

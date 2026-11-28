package io.github.dengmeiluan.infra.catalog;

public enum InfrastructureCatalogErrorCode {
    CATALOG_NOT_READY("The infrastructure resource catalog is not ready"),
    SOURCE_DISABLED("The infrastructure source is disabled"),
    SOURCE_PARTIAL("The infrastructure source returned a partial result"),
    SOURCE_TIMEOUT("The infrastructure source timed out"),
    SOURCE_BUSY("The infrastructure source is busy"),
    SOURCE_UNREACHABLE("The infrastructure source is unreachable"),
    SOURCE_DISCOVERY_FAILED("Infrastructure source discovery failed"),
    /*
     * 2026-11-28：云盘点「登记了、调用也成功，但一个实例都没枚举到」此前记 SUCCESS + 空列表，
     * 与「凭据/网络不通」在 /sources 上无法区分。真实场景：region 写错（如把 cn-shanghai
     * 的资源登记成 cn-guangzhou）——账号有资源，只是不在这个区。实测见
     * docs/audits/CLOUD-CREDENTIAL-PROOF-20261128.md。空集不一定错，所以给 PARTIAL
     * 而不是 FAILED：来源目录仍可用，但要人能看见「这里枚举为空」并去核对区域/账号。
     */
    SOURCE_DISCOVERY_EMPTY("Infrastructure source discovery returned no instances"),
    SOURCE_REGISTRATION_INVALID("The infrastructure source registration is invalid"),
    READONLY_CREDENTIAL_REQUIRED("Validated read-only credentials are required"),
    READONLY_VERIFICATION_FAILED("Read-only credential verification failed"),
    RESOURCE_NOT_FOUND("The infrastructure resource was not found"),
    CONSOLE_LINK_UNAVAILABLE("The infrastructure console link is unavailable"),
    SCOPE_FORBIDDEN("The requested infrastructure scope is forbidden"),
    RATE_LIMITED("The infrastructure request was rate limited"),
    UNSUPPORTED_RESOURCE_TYPE("The infrastructure resource type is unsupported"),
    INVALID_REQUEST("The infrastructure request is invalid"),
    /*
     * 2026-11-19：数据层异常此前**既不落日志也不给结构化响应**——直接把
     * `### Error querying database ... previous segment is only N blocks` 这种
     * 物理存储错误原样回给前端，日志里 0 命中（资源检索 BM25 索引损坏就是这样被漏掉的）。
     */
    DATA_STORE_UNAVAILABLE("The infrastructure data store is unavailable"),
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

package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import lombok.Value;

@Value
public class InfrastructureResourceRefreshVO {
    String status;
    int sourceCount;
    int successCount;
    int failedCount;
    InfrastructureCatalogErrorCode errorCode;
}

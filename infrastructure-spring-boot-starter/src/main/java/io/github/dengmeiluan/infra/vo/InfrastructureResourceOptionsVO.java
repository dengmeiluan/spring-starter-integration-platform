package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import lombok.Value;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Value
public class InfrastructureResourceOptionsVO {
    List<String> environments;
    List<InfrastructureProductType> productTypes;
    List<InfrastructureResourceType> resourceTypes;
    List<InfrastructureResourceRefreshSourceVO> refreshSources;
    boolean productionAvailable;
    Instant catalogUpdatedAt;
    InfrastructureCatalogOrigin catalogOrigin;
    /** null = 覆盖度不可考（无可见来源/聚合查询失败）——前端不编造进度。 */
    InfrastructureResourceScanCoverageVO scanCoverage;

    public InfrastructureResourceOptionsVO(
            List<String> environments,
            List<InfrastructureProductType> productTypes,
            List<InfrastructureResourceType> resourceTypes,
            List<InfrastructureResourceRefreshSourceVO> refreshSources,
            boolean productionAvailable,
            Instant catalogUpdatedAt,
            InfrastructureCatalogOrigin catalogOrigin,
            InfrastructureResourceScanCoverageVO scanCoverage) {
        this.environments = immutableCopy(environments);
        this.productTypes = immutableCopy(productTypes);
        this.resourceTypes = immutableCopy(resourceTypes);
        this.refreshSources = immutableCopy(refreshSources);
        this.productionAvailable = productionAvailable;
        this.catalogUpdatedAt = catalogUpdatedAt;
        this.catalogOrigin = catalogOrigin;
        this.scanCoverage = scanCoverage;
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

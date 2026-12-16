package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_resource_logical_group 行：逻辑资源组汇总（一组一行）。
 * 归组与派生状态在 reconcile 入库时由 InfrastructureLogicalGroupMaintenanceService 算好；
 * 检索侧（InfrastructureLogicalGroupSnapshotStore）全量加载进内存投影，替代每次搜索的全表扫+GROUP BY。
 */
@Data
public class InfrastructureResourceLogicalGroup {
    private Long id;
    private InfrastructureCatalogOrigin catalogOrigin;
    private String logicalIdentity;
    private String resourceName;
    private String logicalResourceName;
    private InfrastructureProductType productType;
    private InfrastructureResourceType resourceType;
    private InfrastructureProviderType providerType;
    /** 组内环境集合（dev/qa/uat/prod 固定序去重 CSV）。 */
    private String environments;
    private Integer memberCount;
    /** Distinct active source keys, carried to the search projection during incremental refresh. */
    private Integer sourceCount;
    private Integer instanceCount;
    private Integer databaseCount;
    private InfrastructureStructureStatus structureStatus;
    private InfrastructureShardPattern shardPattern;
    private Integer physicalShardCount;
    private String parentPathSample;
    private LocalDateTime firstSeenAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

package io.github.dengmeiluan.infra.entity;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureShardPattern;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * infra_resource_search_doc 行：资源检索投影（V5，一行=一个逻辑资源组）。
 * 由 InfraSearchDocMaintainer 从事实表（infra_resource_logical_group）整行重写维护
 * （同事务 upsert + 启动对账重灌）；拼接口径与 V5 存量初始化逐字一致（规格 D2）。
 * 派生投影无行级增量，故不设 create_time、仅保留 update_time——V5 有意偏离事实表惯例。
 */
@Data
public class InfrastructureResourceSearchDoc {
    private Long id;
    private InfrastructureCatalogOrigin catalogOrigin;
    /** 与 infra_resource_logical_group.logical_identity 同源（uk 第二列，BM25 key 列前置约束）。 */
    private String logicalIdentity;
    /** resource_name + logical_resource_name + parent_path_sample 空格拼接（口径锁：V5 concat_ws）。 */
    private String searchText;
    private String nameExact;
    private String aliasText;
    private InfrastructureProductType productType;
    private InfrastructureResourceType resourceType;
    /** 组内环境集合（V5 TEXT[]，写入由 PG 驱动原生 createArrayOf 处理）。 */
    private String[] environments;
    private InfrastructureStructureStatus structureStatus;
    private String parentPath;
    private Boolean active;
    private String displayName;
    private Integer memberCount;
    private Integer sourceCount = Integer.valueOf(1);
    private Integer instanceCount;
    private Integer physicalShardCount;
    private InfrastructureShardPattern shardPattern;
    private LocalDateTime lastSeenAt;
    private LocalDateTime updateTime;
}

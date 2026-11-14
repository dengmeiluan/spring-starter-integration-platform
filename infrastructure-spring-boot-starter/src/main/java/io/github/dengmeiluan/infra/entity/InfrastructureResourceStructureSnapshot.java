package io.github.dengmeiluan.infra.entity;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 版本化结构快照事实（RES-05）：只存 DDL/字段/索引/物化视图等元数据定义，不混入业务数据行。
 * 一条 resource_key 可有多版本（schema_version），供归并审计回溯历史结构。
 */
@Data
public class InfrastructureResourceStructureSnapshot {
    private Long id;
    private String catalogOrigin;
    private String resourceKey;
    private String environment;
    private String structureFingerprint;
    private Integer schemaVersion;
    private String ddl;
    private String columnsJson;
    private String indexesJson;
    private String tableComment;
    private String materializedViewText;
    private LocalDateTime capturedAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

package io.github.dengmeiluan.infra.entity;

import lombok.Data;

/**
 * 2026-11-22 波14 P0-1 连接→资源反查的位置投影行（连接域 mapper join 目录表）。
 * 一行 = 该连接同源 source_key 命中的一条活跃目录位置；同 resourceKey 多环境多行，
 * 由服务层按 resourceKey 聚合成精简行（位置计数 + 环境摘要）。
 * 显式 resultMap 映射（Task 3 C1 判例：未开 mapUnderscoreToCamelCase，
 * resultType + snake_case 列会静默落 null）。
 */
@Data
public class InfrastructureConnectionResourceLocationProjection {
    private String resourceKey;
    private String resourceName;
    private String logicalResourceName;
    /** 逻辑组代表名（COALESCE(g.logical_resource_name, g.resource_name)，无组行=null）。 */
    private String displayName;
    private String productType;
    private String environment;
}

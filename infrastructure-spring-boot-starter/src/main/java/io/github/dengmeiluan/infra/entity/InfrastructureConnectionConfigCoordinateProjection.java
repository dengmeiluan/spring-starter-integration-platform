package io.github.dengmeiluan.infra.entity;

import lombok.Data;

/**
 * 2026-11-22 波14 P0-2 连接→配置坐标反查投影行：PUBLISHED 快照记录行上的
 * 来源配置坐标强类型列（namespace/group/dataId 即「这条连接的定义文件」）。
 * 显式 resultMap 映射（Task 3 C1 判例）。
 */
@Data
public class InfrastructureConnectionConfigCoordinateProjection {
    private String namespaceId;
    private String namespaceName;
    private String configGroup;
    private String dataId;
    private String configFormat;
    private String environment;
}

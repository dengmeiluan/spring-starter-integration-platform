package io.github.dengmeiluan.infra.vo;

import java.util.List;

/**
 * 2026-11-21 波7 K4：实例×资源类型交叉计数（热力矩阵，前端契约逐字对齐）。
 *
 * <p>cells 是稀疏三元组（该实例该类型有活跃目录行才有一格），count=该实例该类型的
 * **活跃物理目录行数**（事实表 infra_resource_catalog 口径，非逻辑组口径）；
 * 前端 pivot 成行/列矩阵。instanceCount/typeCount 是 cells 里出现的去重实例数/
 * 去重类型数（与 cells 同源，不含无格子的实例/类型）。
 *
 * <p>聚合走 catalog 表 GROUP BY instance_id, resource_type（active + origin +
 * authzSourceKeys IN 下推），与 statsAggregate 同索引形态；instance_id 基数由
 * 源注册表规模（数百行量级）封顶，格数 = 实例数×类型数，天然有界——不加 LIMIT。
 */
public class InfrastructureInstanceTypeMatrixVO {

    /** 单格：instanceId 相同的行 instanceName 取字典序最大值（同实例同名是常态）。 */
    public static class Cell {
        private String instanceId;
        private String instanceName;
        private String resourceType;
        private long count;
        public String getInstanceId() { return instanceId; }
        public void setInstanceId(String instanceId) { this.instanceId = instanceId; }
        public String getInstanceName() { return instanceName; }
        public void setInstanceName(String instanceName) { this.instanceName = instanceName; }
        public String getResourceType() { return resourceType; }
        public void setResourceType(String resourceType) { this.resourceType = resourceType; }
        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    private List<Cell> cells;
    private int instanceCount;
    private int typeCount;
    private long generatedAtEpochMs;

    public List<Cell> getCells() { return cells; }
    public void setCells(List<Cell> cells) { this.cells = cells; }
    public int getInstanceCount() { return instanceCount; }
    public void setInstanceCount(int instanceCount) { this.instanceCount = instanceCount; }
    public int getTypeCount() { return typeCount; }
    public void setTypeCount(int typeCount) { this.typeCount = typeCount; }
    public long getGeneratedAtEpochMs() { return generatedAtEpochMs; }
    public void setGeneratedAtEpochMs(long generatedAtEpochMs) { this.generatedAtEpochMs = generatedAtEpochMs; }
}

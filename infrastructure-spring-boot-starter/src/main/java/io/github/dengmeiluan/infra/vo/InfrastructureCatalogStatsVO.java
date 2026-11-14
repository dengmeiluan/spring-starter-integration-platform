package io.github.dengmeiluan.infra.vo;

import java.util.List;

public class InfrastructureCatalogStatsVO {
    public static class TypeCount {
        private String resourceType;
        private long logicalCount;
        public String getResourceType() { return resourceType; }
        public void setResourceType(String resourceType) { this.resourceType = resourceType; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    }

    /** 结构状态全量计数（派生字段，非表列）：漂移/一致/未指纹/不适用。 */
    public static class StructureCount {
        private String structureStatus;
        private long logicalCount;
        public String getStructureStatus() { return structureStatus; }
        public void setStructureStatus(String structureStatus) { this.structureStatus = structureStatus; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    }

    /** 产品类型全量计数，驱动连接中心式产品族 chips（当前页统计会严重低估全量分布）。 */
    public static class ProductCount {
        private String productType;
        private long logicalCount;
        public String getProductType() { return productType; }
        public void setProductType(String productType) { this.productType = productType; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    }

    /** 产品×结构状态交叉计数（第四十九轮健康热力格）：回答「哪个产品漂移最多」。 */
    public static class ProductStructureCount {
        private String productType;
        private String structureStatus;
        private long logicalCount;
        public String getProductType() { return productType; }
        public void setProductType(String productType) { this.productType = productType; }
        public String getStructureStatus() { return structureStatus; }
        public void setStructureStatus(String structureStatus) { this.structureStatus = structureStatus; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    }

    private long logicalCount;
    private long physicalCount;
    private List<TypeCount> typeCounts;
    private List<StructureCount> structureCounts;
    private List<ProductCount> productTypeCounts;
    private List<ProductStructureCount> productStructureCounts;

    public long getLogicalCount() { return logicalCount; }
    public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    public long getPhysicalCount() { return physicalCount; }
    public void setPhysicalCount(long physicalCount) { this.physicalCount = physicalCount; }
    public List<TypeCount> getTypeCounts() { return typeCounts; }
    public void setTypeCounts(List<TypeCount> typeCounts) { this.typeCounts = typeCounts; }
    public List<StructureCount> getStructureCounts() { return structureCounts; }
    public void setStructureCounts(List<StructureCount> structureCounts) { this.structureCounts = structureCounts; }
    public List<ProductCount> getProductTypeCounts() { return productTypeCounts; }
    public void setProductTypeCounts(List<ProductCount> productTypeCounts) { this.productTypeCounts = productTypeCounts; }
    public List<ProductStructureCount> getProductStructureCounts() { return productStructureCounts; }
    public void setProductStructureCounts(List<ProductStructureCount> productStructureCounts) { this.productStructureCounts = productStructureCounts; }
}

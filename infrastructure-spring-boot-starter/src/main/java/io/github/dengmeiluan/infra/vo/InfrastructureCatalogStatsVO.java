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

    /**
     * 2026-11-21 波7 K4（环境维扩维）：环境全量计数（count=含该环境的**逻辑组数**）。
     * 聚合走逻辑组表（约 5 万行）的 string_to_array(environments,',') 而非投影表
     * unnest——环境维曾在 /options 撞 statement timeout（9 万行投影表全表 unnest）。
     * null=该维聚合失败（超时/异常诚实降级，沿 HISTORY/LISTENER 判例），非 null
     * 才是「拿到过数据」；空列表=有权范围内确实没有数据。
     */
    public static class EnvironmentCount {
        private String value;
        private long count;
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    /**
     * 2026-11-21 波7 K4（成员规模直方图）：逻辑资源成员规模分桶，桶序固定
     * 1 / 2-4 / 5-16 / 17-64 / 65-256 / 257+（groupCount=该桶逻辑组数，
     * memberSum=该桶物理成员数合计）。null=聚合失败诚实降级（同 EnvironmentCount）。
     */
    public static class MemberBucket {
        private String label;
        private long groupCount;
        private long memberSum;
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public long getGroupCount() { return groupCount; }
        public void setGroupCount(long groupCount) { this.groupCount = groupCount; }
        public long getMemberSum() { return memberSum; }
        public void setMemberSum(long memberSum) { this.memberSum = memberSum; }
    }

    private long logicalCount;
    private long physicalCount;
    private List<TypeCount> typeCounts;
    private List<StructureCount> structureCounts;
    private List<ProductCount> productTypeCounts;
    private List<ProductStructureCount> productStructureCounts;
    private List<EnvironmentCount> environmentCounts;
    private List<MemberBucket> memberHistogram;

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
    public List<EnvironmentCount> getEnvironmentCounts() { return environmentCounts; }
    public void setEnvironmentCounts(List<EnvironmentCount> environmentCounts) { this.environmentCounts = environmentCounts; }
    public List<MemberBucket> getMemberHistogram() { return memberHistogram; }
    public void setMemberHistogram(List<MemberBucket> memberHistogram) { this.memberHistogram = memberHistogram; }
}

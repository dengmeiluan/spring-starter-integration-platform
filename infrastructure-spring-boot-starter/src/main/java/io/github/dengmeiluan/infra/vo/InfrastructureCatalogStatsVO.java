package io.github.dengmeiluan.infra.vo;

import java.util.List;

public class InfrastructureCatalogStatsVO {
    public static class TypeCount {
        private String resourceType;
        private long logicalCount;
        /**
         * 2026-11-21 波8 B3（typeCounts 物理数）：该资源类型的物理成员总数
         * （sum(member_count)）——statsAggregate 的 (resource_type) 分组集本来
         * 就带 memberSum，此前只取了 logicalCount 丢掉了物理数。grouping sets
         * 补集口径：不新增查询，同一行补读一列。
         */
        private long physicalCount;
        public String getResourceType() { return resourceType; }
        public void setResourceType(String resourceType) { this.resourceType = resourceType; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
        public long getPhysicalCount() { return physicalCount; }
        public void setPhysicalCount(long physicalCount) { this.physicalCount = physicalCount; }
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

    /**
     * 2026-11-21 波8 B3（providerCounts 扩维）：来源 provider 维全量计数（count=该
     * provider 的逻辑组数，逻辑组表 GROUP BY provider_type）。null=该维聚合失败
     * 诚实降级（同 environmentCounts 判例）；空列表=有权范围内确实没有。
     */
    public static class ProviderCount {
        private String providerType;
        private long count;
        public String getProviderType() { return providerType; }
        public void setProviderType(String providerType) { this.providerType = providerType; }
        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    /**
     * 2026-11-21 波8 B3（扫描计数一致性对账）：per-source 对账读数——扫描计数
     * （scan_state.resource_count）/ 目录活跃计数（catalog 按 source_key 活跃行数）
     * / 宽限期保留数（active=true 且 consecutive_missing_count&gt;0）/ 差值（scannedCount - catalogActiveCount）。
     * 服务层基于 scanStatus 与 graceRetainedCount 归因 reconcileStatus 四态：
     * MATCHED（delta==0）/ PARTIAL_CAPPED（PARTIAL 限流部分扫描保留存量）/
     * GRACE_RETAINED（SUCCESS 且差值完全由宽限期观察行解释）/ DRIFT（其余真实未解释差异）。
     * sourceLabel 为人类可读来源名（productType · environment · registrationAlias，无注册行时兜底）。
     * providerType/environment 取源注册表 min()（无注册行=null）。
     */
    public static class SourceReconcile {
        public static final String STATUS_MATCHED = "MATCHED";
        public static final String STATUS_PARTIAL_CAPPED = "PARTIAL_CAPPED";
        public static final String STATUS_GRACE_RETAINED = "GRACE_RETAINED";
        public static final String STATUS_DRIFT = "DRIFT";

        private String sourceKey;
        private String sourceLabel;
        private String providerType;
        private String environment;
        private String scanStatus;
        private String errorCode;
        private long scannedCount;
        private long catalogActiveCount;
        private long graceRetainedCount;
        private long delta;
        private String reconcileStatus;

        public String getSourceKey() { return sourceKey; }
        public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
        public String getSourceLabel() { return sourceLabel; }
        public void setSourceLabel(String sourceLabel) { this.sourceLabel = sourceLabel; }
        public String getProviderType() { return providerType; }
        public void setProviderType(String providerType) { this.providerType = providerType; }
        public String getEnvironment() { return environment; }
        public void setEnvironment(String environment) { this.environment = environment; }
        public String getScanStatus() { return scanStatus; }
        public void setScanStatus(String scanStatus) { this.scanStatus = scanStatus; }
        public String getErrorCode() { return errorCode; }
        public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
        public long getScannedCount() { return scannedCount; }
        public void setScannedCount(long scannedCount) { this.scannedCount = scannedCount; }
        public long getCatalogActiveCount() { return catalogActiveCount; }
        public void setCatalogActiveCount(long catalogActiveCount) { this.catalogActiveCount = catalogActiveCount; }
        public long getGraceRetainedCount() { return graceRetainedCount; }
        public void setGraceRetainedCount(long graceRetainedCount) { this.graceRetainedCount = graceRetainedCount; }
        public long getDelta() { return delta; }
        public void setDelta(long delta) { this.delta = delta; }
        public String getReconcileStatus() { return reconcileStatus; }
        public void setReconcileStatus(String reconcileStatus) { this.reconcileStatus = reconcileStatus; }
    }

    private long logicalCount;
    private long physicalCount;
    private List<TypeCount> typeCounts;
    private List<StructureCount> structureCounts;
    private List<ProductCount> productTypeCounts;
    private List<ProductStructureCount> productStructureCounts;
    private List<EnvironmentCount> environmentCounts;
    private List<MemberBucket> memberHistogram;
    private List<ProviderCount> providerCounts;
    private List<SourceReconcile> sourceReconcile;
    /** 2026-11-21 波8 B3：多源组全量计数（HAVING count(distinct source_key)>1 的组数，只计数不取明细）。null=聚合失败降级。 */
    private Long adoptedGroupTotal;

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
    public List<ProviderCount> getProviderCounts() { return providerCounts; }
    public void setProviderCounts(List<ProviderCount> providerCounts) { this.providerCounts = providerCounts; }
    public List<SourceReconcile> getSourceReconcile() { return sourceReconcile; }
    public void setSourceReconcile(List<SourceReconcile> sourceReconcile) { this.sourceReconcile = sourceReconcile; }
    public Long getAdoptedGroupTotal() { return adoptedGroupTotal; }
    public void setAdoptedGroupTotal(Long adoptedGroupTotal) { this.adoptedGroupTotal = adoptedGroupTotal; }
}

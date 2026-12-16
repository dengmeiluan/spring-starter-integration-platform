package io.github.dengmeiluan.infra.vo;

/**
 * stats 聚合行（2.0.0 性能终局）：GROUPING SETS 单查询的扁平行形状——
 * (resource_type)/(structure_status)/(product_type)/() 四种分组各出一批行，
 * 服务侧按「非空维度列」拆回 InfrastructureCatalogStatsVO 的五个字段。
 * 列值非空契约：投影表三列均 NOT NULL，null 列即「非本分组维度」的占位。
 */
public class InfrastructureCatalogStatsAggregateVO {
    private String resourceType;
    private String structureStatus;
    private String productType;
    private Long logicalCount;
    private Long memberSum;

    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public String getStructureStatus() { return structureStatus; }
    public void setStructureStatus(String structureStatus) { this.structureStatus = structureStatus; }
    public String getProductType() { return productType; }
    public void setProductType(String productType) { this.productType = productType; }
    public Long getLogicalCount() { return logicalCount; }
    public void setLogicalCount(Long logicalCount) { this.logicalCount = logicalCount; }
    public Long getMemberSum() { return memberSum; }
    public void setMemberSum(Long memberSum) { this.memberSum = memberSum; }
}

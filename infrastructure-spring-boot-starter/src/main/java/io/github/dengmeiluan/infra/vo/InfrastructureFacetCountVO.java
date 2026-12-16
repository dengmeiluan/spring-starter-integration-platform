package io.github.dengmeiluan.infra.vo;

/**
 * options facets 通用行（Task 7）：投影表 GROUP BY 一次产出的「维度值 + 计数」。
 * 列别名 facetValue/facetCount 由 mapper 显式给出（infrastructureSqlSessionFactory
 * 未开 mapUnderscoreToCamelCase，别名自动映射为大小写不敏感匹配的既有先例形态）。
 */
public class InfrastructureFacetCountVO {
    private String facetValue;
    private long facetCount;

    public String getFacetValue() { return facetValue; }
    public void setFacetValue(String facetValue) { this.facetValue = facetValue; }
    public long getFacetCount() { return facetCount; }
    public void setFacetCount(long facetCount) { this.facetCount = facetCount; }
}

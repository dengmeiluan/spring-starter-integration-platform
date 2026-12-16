package io.github.dengmeiluan.infra.vo;

/**
 * 2026-11-21 波7 K4：跨源组清单行（adoption-audit 第一步查询的 mapper 行）。
 * 列别名 camelCase 由 mapper 显式给出（infrastructureSqlSessionFactory 未开
 * mapUnderscoreToCamelCase，沿 statsAggregate 的别名自动映射先例）。
 */
public class InfrastructureAdoptionGroupRow {
    private String logicalIdentity;
    private long sourceCount;
    private String displayName;

    public String getLogicalIdentity() { return logicalIdentity; }
    public void setLogicalIdentity(String logicalIdentity) { this.logicalIdentity = logicalIdentity; }
    public long getSourceCount() { return sourceCount; }
    public void setSourceCount(long sourceCount) { this.sourceCount = sourceCount; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
}

package io.github.dengmeiluan.infra.vo;

/**
 * 2026-11-21 波8 B3（扫描计数一致性对账）：per-source 对账行的 mapper 行形态。
 * scannedCount=scan_state.resource_count（最近一轮扫描上报的资源数）；
 * catalogActiveCount=该 source_key 名下目录活跃行数（子查询计数）；
 * delta 由服务层计算（scannedCount - catalogActiveCount，非零即不一致）。
 * providerType/environment 取源注册表 min()（LEFT JOIN 无行时 null——如实下发）。
 */
public class InfrastructureScanCountReconcileRow {
    private String sourceKey;
    private String providerType;
    private String environment;
    private long scannedCount;
    private long catalogActiveCount;

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
    public String getProviderType() { return providerType; }
    public void setProviderType(String providerType) { this.providerType = providerType; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public long getScannedCount() { return scannedCount; }
    public void setScannedCount(long scannedCount) { this.scannedCount = scannedCount; }
    public long getCatalogActiveCount() { return catalogActiveCount; }
    public void setCatalogActiveCount(long catalogActiveCount) { this.catalogActiveCount = catalogActiveCount; }
}

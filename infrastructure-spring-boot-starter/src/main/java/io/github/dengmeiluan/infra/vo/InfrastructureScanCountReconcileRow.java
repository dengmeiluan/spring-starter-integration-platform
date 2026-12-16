package io.github.dengmeiluan.infra.vo;

/**
 * 2026-11-21 波8 B3（扫描计数一致性对账）：per-source 对账行的 mapper 行形态。
 * scannedCount=scan_state.resource_count（最近一轮扫描上报的资源数）；
 * catalogActiveCount=该 source_key 名下目录活跃行数（子查询计数）；
 * graceRetainedCount=该 source_key 名下目录活跃且 consecutive_missing_count &gt; 0 的宽限期观察行数；
 * scanStatus/errorCode=最近一轮扫描态与错误码（区分 PARTIAL 限流截断保留与真实漂移）；
 * delta 与 reconcileStatus 由服务层计算。
 * providerType/environment/productType/registrationAlias 取源注册表 min()（LEFT JOIN 无行时 null——如实下发）。
 */
public class InfrastructureScanCountReconcileRow {
    private String sourceKey;
    private String providerType;
    private String environment;
    private String productType;
    private String registrationAlias;
    private String scanStatus;
    private String errorCode;
    private long scannedCount;
    private long catalogActiveCount;
    private long graceRetainedCount;

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
    public String getProviderType() { return providerType; }
    public void setProviderType(String providerType) { this.providerType = providerType; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public String getProductType() { return productType; }
    public void setProductType(String productType) { this.productType = productType; }
    public String getRegistrationAlias() { return registrationAlias; }
    public void setRegistrationAlias(String registrationAlias) { this.registrationAlias = registrationAlias; }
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
}

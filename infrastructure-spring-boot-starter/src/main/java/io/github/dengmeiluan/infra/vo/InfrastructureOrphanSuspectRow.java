package io.github.dengmeiluan.infra.vo;

import java.time.LocalDateTime;

/**
 * 2026-11-21 波7 K4：孤儿嫌疑行（adoption-audit 扫描态侧查询的 mapper 行）。
 * providerType 来自源注册表 LEFT JOIN（注册表没有该源行时 null——如实下发）；
 * activeResources 是该 source_key 名下活跃目录行数（判据要求 &gt;0 才入围）。
 */
public class InfrastructureOrphanSuspectRow {
    private String sourceKey;
    private String providerType;
    private String scanStatus;
    private LocalDateTime lastAttemptAt;
    private long activeResources;

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
    public String getProviderType() { return providerType; }
    public void setProviderType(String providerType) { this.providerType = providerType; }
    public String getScanStatus() { return scanStatus; }
    public void setScanStatus(String scanStatus) { this.scanStatus = scanStatus; }
    public LocalDateTime getLastAttemptAt() { return lastAttemptAt; }
    public void setLastAttemptAt(LocalDateTime lastAttemptAt) { this.lastAttemptAt = lastAttemptAt; }
    public long getActiveResources() { return activeResources; }
    public void setActiveResources(long activeResources) { this.activeResources = activeResources; }
}

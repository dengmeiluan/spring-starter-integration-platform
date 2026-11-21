package io.github.dengmeiluan.infra.vo;

import java.time.LocalDateTime;

/**
 * 2026-11-21 波7 K4：跨源组内单来源明细行（adoption-audit 第二步查询的 mapper 行）。
 * lastSeenAt 为目录事实表 max(last_seen_at)，服务层换算 epochMs。
 */
public class InfrastructureAdoptionSourceRow {
    private String logicalIdentity;
    private String sourceKey;
    private String providerType;
    private String environment;
    private long memberCount;
    private LocalDateTime lastSeenAt;

    public String getLogicalIdentity() { return logicalIdentity; }
    public void setLogicalIdentity(String logicalIdentity) { this.logicalIdentity = logicalIdentity; }
    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
    public String getProviderType() { return providerType; }
    public void setProviderType(String providerType) { this.providerType = providerType; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public long getMemberCount() { return memberCount; }
    public void setMemberCount(long memberCount) { this.memberCount = memberCount; }
    public LocalDateTime getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(LocalDateTime lastSeenAt) { this.lastSeenAt = lastSeenAt; }
}

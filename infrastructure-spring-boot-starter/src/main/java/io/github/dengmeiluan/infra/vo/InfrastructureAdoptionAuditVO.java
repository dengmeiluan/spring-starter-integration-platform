package io.github.dengmeiluan.infra.vo;

import java.util.List;

/**
 * 2026-11-21 波7 K4：跨源收养审计（前端契约逐字对齐）。
 *
 * <p>两类审计对象：
 * <ul>
 *   <li><b>跨源组</b>（adoptedGroups）：同一 logical_identity 被多于一个 source_key
 *       声明——「多个接入源在收养同一逻辑资源」的事实清单。按 sourceCount 降序、
 *       上限 200 组（超限 truncated=true，前端必须标注「已截断」不得装全量）。</li>
 *   <li><b>孤儿嫌疑</b>（orphanSuspects）：源扫描侧已异常（FAILED/连续失败/超窗）
 *       但该源名下仍有活跃目录行——「源失联了，资源还挂着」的嫌疑清单。判据写死在
 *       mapper SQL 注释（status='FAILED' 或 consecutive_failures≥3 或
 *       last_attempt_at 为 null/落后 24h），且 activeResources&gt;0 才入围——
 *       源正常下线（资源已清）不算孤儿。</li>
 * </ul>
 * displayName 可 null：逻辑组表没有该 identity 行（维护链滞后）时如实给 null，
 * 不拿资源键冒充展示名。lastSeenAtEpochMs/lastScanAtEpochMs 为 null 表示从未见过。
 */
public class InfrastructureAdoptionAuditVO {

    /** 跨源组：sources 已按 sourceKey 升序（稳定展示）。 */
    public static class AdoptedGroup {
        private String logicalKey;
        private String displayName;
        private List<SourceContrib> sources;
        public String getLogicalKey() { return logicalKey; }
        public void setLogicalKey(String logicalKey) { this.logicalKey = logicalKey; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public List<SourceContrib> getSources() { return sources; }
        public void setSources(List<SourceContrib> sources) { this.sources = sources; }
    }

    /** 组内单来源明细：memberCount=该源名下该组的活跃物理目录行数。 */
    public static class SourceContrib {
        private String sourceKey;
        private String providerType;
        private String environment;
        private long memberCount;
        private Long lastSeenAtEpochMs;
        public String getSourceKey() { return sourceKey; }
        public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
        public String getProviderType() { return providerType; }
        public void setProviderType(String providerType) { this.providerType = providerType; }
        public String getEnvironment() { return environment; }
        public void setEnvironment(String environment) { this.environment = environment; }
        public long getMemberCount() { return memberCount; }
        public void setMemberCount(long memberCount) { this.memberCount = memberCount; }
        public Long getLastSeenAtEpochMs() { return lastSeenAtEpochMs; }
        public void setLastSeenAtEpochMs(Long lastSeenAtEpochMs) { this.lastSeenAtEpochMs = lastSeenAtEpochMs; }
    }

    /** 孤儿嫌疑单行：scanStatus null=从未扫描（占位行）；activeResources 恒&gt;0（判据内置）。 */
    public static class OrphanSuspect {
        private String sourceKey;
        private String providerType;
        private String scanStatus;
        private long activeResources;
        private Long lastScanAtEpochMs;
        public String getSourceKey() { return sourceKey; }
        public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
        public String getProviderType() { return providerType; }
        public void setProviderType(String providerType) { this.providerType = providerType; }
        public String getScanStatus() { return scanStatus; }
        public void setScanStatus(String scanStatus) { this.scanStatus = scanStatus; }
        public long getActiveResources() { return activeResources; }
        public void setActiveResources(long activeResources) { this.activeResources = activeResources; }
        public Long getLastScanAtEpochMs() { return lastScanAtEpochMs; }
        public void setLastScanAtEpochMs(Long lastScanAtEpochMs) { this.lastScanAtEpochMs = lastScanAtEpochMs; }
    }

    private List<AdoptedGroup> adoptedGroups;
    private List<OrphanSuspect> orphanSuspects;
    private boolean truncated;
    private long generatedAtEpochMs;

    public List<AdoptedGroup> getAdoptedGroups() { return adoptedGroups; }
    public void setAdoptedGroups(List<AdoptedGroup> adoptedGroups) { this.adoptedGroups = adoptedGroups; }
    public List<OrphanSuspect> getOrphanSuspects() { return orphanSuspects; }
    public void setOrphanSuspects(List<OrphanSuspect> orphanSuspects) { this.orphanSuspects = orphanSuspects; }
    public boolean isTruncated() { return truncated; }
    public void setTruncated(boolean truncated) { this.truncated = truncated; }
    public long getGeneratedAtEpochMs() { return generatedAtEpochMs; }
    public void setGeneratedAtEpochMs(long generatedAtEpochMs) { this.generatedAtEpochMs = generatedAtEpochMs; }
}

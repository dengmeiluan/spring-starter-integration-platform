package io.github.dengmeiluan.infra.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一安全审计汇总 KPI 视图（UI / MCP / WS / SYSTEM 全通道 + 操作主体维度聚合）。
 */
public class InfraSecurityAuditSummary {

    private long total;
    private long uiCount;
    private long mcpCount;
    private long wsCount;
    private long systemCount;
    private long humanCount;
    private long aiCount;
    private long machineCount;
    private long distinctHumanCount;
    private long deniedCount;
    private long failedCount;
    private long highRiskCount;
    private long prodGuardCount;
    private Map<String, Long> byDomain = new LinkedHashMap<String, Long>();
    private Map<String, Long> byChannel = new LinkedHashMap<String, Long>();
    private List<ActorStat> topActors = new ArrayList<ActorStat>();
    /** 内部去重集合（不序列化），用于在读侧补全历史 MCP 密钥归属人后精确增量重算 distinctHumanCount。 */
    private transient Set<String> distinctHumanNames;

    public Map<String, Object> toMap(boolean hmacEnabled, boolean durable, String source, int retentionDays) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("total", Long.valueOf(total));
        map.put("uiCount", Long.valueOf(uiCount));
        map.put("mcpCount", Long.valueOf(mcpCount));
        map.put("wsCount", Long.valueOf(wsCount));
        map.put("systemCount", Long.valueOf(systemCount));
        map.put("humanCount", Long.valueOf(humanCount));
        map.put("aiCount", Long.valueOf(aiCount));
        map.put("machineCount", Long.valueOf(machineCount));
        map.put("distinctHumanCount", Long.valueOf(distinctHumanCount));
        map.put("deniedCount", Long.valueOf(deniedCount));
        map.put("failedCount", Long.valueOf(failedCount));
        map.put("highRiskCount", Long.valueOf(highRiskCount));
        map.put("prodGuardCount", Long.valueOf(prodGuardCount));
        map.put("hmacEnabled", Boolean.valueOf(hmacEnabled));
        map.put("durable", Boolean.valueOf(durable));
        map.put("source", source);
        map.put("retentionDays", Integer.valueOf(retentionDays));
        map.put("byDomain", new LinkedHashMap<String, Long>(byDomain));
        map.put("byChannel", new LinkedHashMap<String, Long>(byChannel));
        List<Map<String, Object>> actorRows = new ArrayList<Map<String, Object>>(topActors.size());
        for (ActorStat stat : topActors) {
            if (stat != null) {
                actorRows.add(stat.toMap());
            }
        }
        map.put("topActors", actorRows);
        return map;
    }

    /** 活跃主体（人类 / AI 密钥 / 系统机器）聚合行。 */
    public static class ActorStat {
        private String actorName;
        private String actorType;
        private String actorOwner;
        private long totalCount;
        private long deniedCount;
        private long highRiskCount;
        private long lastOccurredAt;
        /** 内部辅助字段（不序列化）：用于读侧补全历史 MCP 记录的 actorOwner。 */
        private transient String sampleKeyId;

        public ActorStat() {
        }

        public ActorStat(String actorName, String actorType, String actorOwner,
                         long totalCount, long deniedCount, long highRiskCount, long lastOccurredAt) {
            this.actorName = actorName;
            this.actorType = actorType;
            this.actorOwner = actorOwner;
            this.totalCount = totalCount;
            this.deniedCount = deniedCount;
            this.highRiskCount = highRiskCount;
            this.lastOccurredAt = lastOccurredAt;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("actorName", actorName);
            row.put("actorType", actorType);
            row.put("actorOwner", actorOwner);
            row.put("totalCount", Long.valueOf(totalCount));
            row.put("deniedCount", Long.valueOf(deniedCount));
            row.put("highRiskCount", Long.valueOf(highRiskCount));
            row.put("lastOccurredAt", Long.valueOf(lastOccurredAt));
            return row;
        }

        public String getActorName() {
            return actorName;
        }

        public void setActorName(String actorName) {
            this.actorName = actorName;
        }

        public String getActorType() {
            return actorType;
        }

        public void setActorType(String actorType) {
            this.actorType = actorType;
        }

        public String getActorOwner() {
            return actorOwner;
        }

        public void setActorOwner(String actorOwner) {
            this.actorOwner = actorOwner;
        }

        public long getTotalCount() {
            return totalCount;
        }

        public void setTotalCount(long totalCount) {
            this.totalCount = totalCount;
        }

        public long getDeniedCount() {
            return deniedCount;
        }

        public void setDeniedCount(long deniedCount) {
            this.deniedCount = deniedCount;
        }

        public long getHighRiskCount() {
            return highRiskCount;
        }

        public void setHighRiskCount(long highRiskCount) {
            this.highRiskCount = highRiskCount;
        }

        public long getLastOccurredAt() {
            return lastOccurredAt;
        }

        public void setLastOccurredAt(long lastOccurredAt) {
            this.lastOccurredAt = lastOccurredAt;
        }

        String getSampleKeyId() {
            return sampleKeyId;
        }

        void setSampleKeyId(String sampleKeyId) {
            this.sampleKeyId = sampleKeyId;
        }
    }

    static boolean isCountableHumanName(String raw) {
        if (raw == null) {
            return false;
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return false;
        }
        String lower = t.toLowerCase(Locale.ROOT);
        return !"anonymous".equals(lower) && !"system".equals(lower) && !"internal-sync".equals(lower);
    }

    void setDistinctHumanNames(Set<String> names) {
        if (names == null) {
            this.distinctHumanNames = null;
        } else {
            this.distinctHumanNames = new LinkedHashSet<String>(names);
            this.distinctHumanCount = this.distinctHumanNames.size();
        }
    }

    void registerEnrichedHumanName(String owner) {
        if (!isCountableHumanName(owner) || distinctHumanNames == null) {
            return;
        }
        if (distinctHumanNames.add(owner.trim())) {
            this.distinctHumanCount = distinctHumanNames.size();
        }
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public long getUiCount() {
        return uiCount;
    }

    public void setUiCount(long uiCount) {
        this.uiCount = uiCount;
    }

    public long getMcpCount() {
        return mcpCount;
    }

    public void setMcpCount(long mcpCount) {
        this.mcpCount = mcpCount;
    }

    public long getWsCount() {
        return wsCount;
    }

    public void setWsCount(long wsCount) {
        this.wsCount = wsCount;
    }

    public long getSystemCount() {
        return systemCount;
    }

    public void setSystemCount(long systemCount) {
        this.systemCount = systemCount;
    }

    public long getHumanCount() {
        return humanCount;
    }

    public void setHumanCount(long humanCount) {
        this.humanCount = humanCount;
    }

    public long getAiCount() {
        return aiCount;
    }

    public void setAiCount(long aiCount) {
        this.aiCount = aiCount;
    }

    public long getMachineCount() {
        return machineCount;
    }

    public void setMachineCount(long machineCount) {
        this.machineCount = machineCount;
    }

    public long getDistinctHumanCount() {
        return distinctHumanCount;
    }

    public void setDistinctHumanCount(long distinctHumanCount) {
        this.distinctHumanCount = distinctHumanCount;
    }

    public long getDeniedCount() {
        return deniedCount;
    }

    public void setDeniedCount(long deniedCount) {
        this.deniedCount = deniedCount;
    }

    public long getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(long failedCount) {
        this.failedCount = failedCount;
    }

    public long getHighRiskCount() {
        return highRiskCount;
    }

    public void setHighRiskCount(long highRiskCount) {
        this.highRiskCount = highRiskCount;
    }

    public long getProdGuardCount() {
        return prodGuardCount;
    }

    public void setProdGuardCount(long prodGuardCount) {
        this.prodGuardCount = prodGuardCount;
    }

    public Map<String, Long> getByDomain() {
        return byDomain;
    }

    public void setByDomain(Map<String, Long> byDomain) {
        this.byDomain = byDomain == null ? new LinkedHashMap<String, Long>() : new LinkedHashMap<String, Long>(byDomain);
    }

    public Map<String, Long> getByChannel() {
        return byChannel;
    }

    public void setByChannel(Map<String, Long> byChannel) {
        this.byChannel = byChannel == null ? new LinkedHashMap<String, Long>() : new LinkedHashMap<String, Long>(byChannel);
    }

    public List<ActorStat> getTopActors() {
        return topActors == null ? Collections.<ActorStat>emptyList() : topActors;
    }

    public void setTopActors(List<ActorStat> topActors) {
        this.topActors = topActors == null ? new ArrayList<ActorStat>() : new ArrayList<ActorStat>(topActors);
    }
}

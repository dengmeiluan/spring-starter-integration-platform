package io.github.dengmeiluan.infra.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 统一安全审计查询筛选条件（分页受边界约束：{@code pageSize ∈ [1, 200]}）。
 *
 * <p>{@link #riskLevel} 支持单值（{@code LOW}/{@code MEDIUM}/{@code HIGH}/{@code CRITICAL}）或
 * 组合值（{@code HIGH_CRITICAL} / 逗号分隔如 {@code HIGH,CRITICAL}），供控制台「高危/严重」一档直筛。</p>
 */
public class InfraSecurityAuditFilter {

    public static final int DEFAULT_PAGE_NUM = 1;
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    private String channel;
    private String actorType;
    private String domain;
    private String outcome;
    private String riskLevel;
    private String environment;
    private String actor;
    private String exactActorName;
    private String keyword;
    private boolean guardOnly;
    private String guardTriggered;
    private boolean xffSpoofOnly;
    private Long from;
    private Long to;
    private int pageNum = DEFAULT_PAGE_NUM;
    private int pageSize = DEFAULT_PAGE_SIZE;

    public int normalizedPageNum() {
        return Math.max(1, pageNum);
    }

    public int normalizedPageSize() {
        if (pageSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(MAX_PAGE_SIZE, pageSize);
    }

    public int offset() {
        long raw = (long) (normalizedPageNum() - 1) * (long) normalizedPageSize();
        return raw > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) raw;
    }

    public String normalizedChannel() {
        return upperOrNull(channel);
    }

    public String normalizedActorType() {
        String raw = upperOrNull(actorType);
        if (raw == null) {
            return null;
        }
        if ("AI".equals(raw)) {
            return InfraSecurityAuditRecord.ACTOR_AI_AGENT;
        }
        if ("SYSTEM".equals(raw) || "BOT".equals(raw)) {
            return InfraSecurityAuditRecord.ACTOR_MACHINE;
        }
        return raw;
    }

    public String normalizedDomain() {
        return upperOrNull(domain);
    }

    public String normalizedOutcome() {
        return upperOrNull(outcome);
    }

    public List<String> normalizedRiskLevels() {
        String raw = upperOrNull(riskLevel);
        if (raw == null) {
            return Collections.emptyList();
        }
        if ("HIGH_CRITICAL".equals(raw) || "HIGH_OR_CRITICAL".equals(raw)) {
            List<String> pair = new ArrayList<String>(2);
            pair.add(InfraSecurityAuditRecord.RISK_HIGH);
            pair.add(InfraSecurityAuditRecord.RISK_CRITICAL);
            return pair;
        }
        if (raw.indexOf(',') < 0) {
            return Collections.singletonList(raw);
        }
        List<String> levels = new ArrayList<String>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !levels.contains(trimmed)) {
                levels.add(trimmed);
            }
        }
        return levels;
    }

    public String normalizedEnvironment() {
        if (environment == null) {
            return null;
        }
        String trimmed = environment.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty() || "all".equals(trimmed)) {
            return null;
        }
        if ("prd".equals(trimmed) || "production".equals(trimmed)) {
            return "prod";
        }
        return trimmed;
    }

    public String normalizedActor() {
        return trimOrNull(actor);
    }

    public String normalizedExactActorName() {
        return trimOrNull(exactActorName);
    }

    public String normalizedKeyword() {
        return trimOrNull(keyword);
    }

    public List<String> normalizedGuardTriggers() {
        String raw = upperOrNull(guardTriggered);
        if (raw == null) {
            return Collections.emptyList();
        }
        String[] parts = raw.split(",");
        List<String> triggers = new ArrayList<String>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !"ALL".equals(trimmed) && !triggers.contains(trimmed)) {
                triggers.add(trimmed);
            }
        }
        return triggers.isEmpty() ? Collections.<String>emptyList() : Collections.unmodifiableList(triggers);
    }

    private static String upperOrNull(String value) {
        String trimmed = trimOrNull(value);
        if (trimmed == null || "ALL".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String actorType) {
        this.actorType = actorType;
    }

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getEnvironment() {
        return environment;
    }

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    public String getActor() {
        return actor;
    }

    public void setActor(String actor) {
        this.actor = actor;
    }

    public String getExactActorName() {
        return exactActorName;
    }

    public void setExactActorName(String exactActorName) {
        this.exactActorName = exactActorName;
    }

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public boolean isGuardOnly() {
        return guardOnly;
    }

    public void setGuardOnly(boolean guardOnly) {
        this.guardOnly = guardOnly;
    }

    public String getGuardTriggered() {
        return guardTriggered;
    }

    public void setGuardTriggered(String guardTriggered) {
        this.guardTriggered = guardTriggered;
    }

    public boolean isXffSpoofOnly() {
        return xffSpoofOnly;
    }

    public void setXffSpoofOnly(boolean xffSpoofOnly) {
        this.xffSpoofOnly = xffSpoofOnly;
    }

    public Long getFrom() {
        return from;
    }

    public void setFrom(Long from) {
        this.from = from;
    }

    public Long getTo() {
        return to;
    }

    public void setTo(Long to) {
        this.to = to;
    }

    public int getPageNum() {
        return pageNum;
    }

    public void setPageNum(int pageNum) {
        this.pageNum = pageNum;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }
}

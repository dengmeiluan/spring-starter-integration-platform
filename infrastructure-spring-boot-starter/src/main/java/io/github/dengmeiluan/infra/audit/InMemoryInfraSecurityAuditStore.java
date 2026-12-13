package io.github.dengmeiluan.infra.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一安全审计进程内环形存储（默认容量 {@value #CAPACITY} 条，超出丢最旧，线程安全）。
 *
 * <p>用于在无宿主主 {@code DataSource} 或建表权限受限时提供零启动故障兜底；
 * 完整支持筛选、真分页计数、KPI 汇总与按保留期清理。</p>
 */
public class InMemoryInfraSecurityAuditStore implements InfraSecurityAuditStore {

    public static final int CAPACITY = 4000;

    private final int capacity;
    private final LinkedList<InfraSecurityAuditRecord> records = new LinkedList<InfraSecurityAuditRecord>();

    public InMemoryInfraSecurityAuditStore() {
        this(CAPACITY);
    }

    public InMemoryInfraSecurityAuditStore(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    @Override
    public synchronized void append(InfraSecurityAuditRecord record) {
        if (record == null) {
            return;
        }
        records.addLast(record);
        while (records.size() > capacity) {
            records.removeFirst();
        }
    }

    @Override
    public synchronized List<InfraSecurityAuditRecord> query(InfraSecurityAuditFilter filter) {
        InfraSecurityAuditFilter effective = filter == null ? new InfraSecurityAuditFilter() : filter;
        int skip = effective.offset();
        int limit = effective.normalizedPageSize();
        List<InfraSecurityAuditRecord> page = new ArrayList<InfraSecurityAuditRecord>(Math.min(limit, records.size()));
        int matched = 0;
        Iterator<InfraSecurityAuditRecord> it = records.descendingIterator();
        while (it.hasNext()) {
            InfraSecurityAuditRecord record = it.next();
            if (!matches(record, effective)) {
                continue;
            }
            if (matched >= skip) {
                page.add(record);
                if (page.size() >= limit) {
                    break;
                }
            }
            matched++;
        }
        return Collections.unmodifiableList(page);
    }

    @Override
    public synchronized long count(InfraSecurityAuditFilter filter) {
        InfraSecurityAuditFilter effective = filter == null ? new InfraSecurityAuditFilter() : filter;
        long total = 0L;
        for (InfraSecurityAuditRecord record : records) {
            if (matches(record, effective)) {
                total++;
            }
        }
        return total;
    }

    @Override
    public synchronized InfraSecurityAuditSummary summary(Long from, Long to) {
        InfraSecurityAuditSummary summary = new InfraSecurityAuditSummary();
        Map<String, Long> byDomain = new LinkedHashMap<String, Long>();
        Map<String, Long> byChannel = new LinkedHashMap<String, Long>();
        Set<String> distinctHumans = new LinkedHashSet<String>();
        Map<String, InfraSecurityAuditSummary.ActorStat> actorAgg =
                new LinkedHashMap<String, InfraSecurityAuditSummary.ActorStat>();
        for (InfraSecurityAuditRecord record : records) {
            if (from != null && record.getOccurredAt() < from.longValue()) {
                continue;
            }
            if (to != null && record.getOccurredAt() > to.longValue()) {
                continue;
            }
            summary.setTotal(summary.getTotal() + 1L);
            String channel = effectiveChannel(record);
            if (InfraSecurityAuditRecord.CHANNEL_UI.equals(channel)) {
                summary.setUiCount(summary.getUiCount() + 1L);
            } else if (InfraSecurityAuditRecord.CHANNEL_MCP.equals(channel)) {
                summary.setMcpCount(summary.getMcpCount() + 1L);
            } else if (InfraSecurityAuditRecord.CHANNEL_WS.equals(channel)) {
                summary.setWsCount(summary.getWsCount() + 1L);
            } else {
                summary.setSystemCount(summary.getSystemCount() + 1L);
            }
            String actorType = effectiveActorType(record);
            if (InfraSecurityAuditRecord.ACTOR_HUMAN.equals(actorType)) {
                summary.setHumanCount(summary.getHumanCount() + 1L);
                if (InfraSecurityAuditSummary.isCountableHumanName(record.getActorName())) {
                    distinctHumans.add(record.getActorName().trim());
                }
            } else if (InfraSecurityAuditRecord.ACTOR_AI_AGENT.equals(actorType)) {
                summary.setAiCount(summary.getAiCount() + 1L);
            } else {
                summary.setMachineCount(summary.getMachineCount() + 1L);
            }
            if (InfraSecurityAuditSummary.isCountableHumanName(record.getActorOwner())) {
                distinctHumans.add(record.getActorOwner().trim());
            }

            String outcome = record.getOutcome();
            boolean denied = InfraSecurityAuditRecord.OUTCOME_DENIED.equals(outcome);
            if (denied) {
                summary.setDeniedCount(summary.getDeniedCount() + 1L);
            } else if (InfraSecurityAuditRecord.OUTCOME_FAILED.equals(outcome)) {
                summary.setFailedCount(summary.getFailedCount() + 1L);
            }
            String risk = record.getRiskLevel();
            boolean highRisk = InfraSecurityAuditRecord.RISK_HIGH.equals(risk)
                    || InfraSecurityAuditRecord.RISK_CRITICAL.equals(risk);
            if (highRisk) {
                summary.setHighRiskCount(summary.getHighRiskCount() + 1L);
            }
            if (isProdGuard(record.getGuardTriggered())) {
                summary.setProdGuardCount(summary.getProdGuardCount() + 1L);
            }
            String domainKey = record.getDomain() == null || record.getDomain().isEmpty()
                    ? InfraSecurityAuditRecord.DOMAIN_SECURITY : record.getDomain();
            increment(byDomain, domainKey);
            String channelKey = channel == null || channel.isEmpty()
                    ? InfraSecurityAuditRecord.CHANNEL_SYSTEM : channel;
            increment(byChannel, channelKey);

            String statActorName = record.getActorName() == null || record.getActorName().trim().isEmpty()
                    ? "unknown" : record.getActorName().trim();
            String statActorType = actorType == null || actorType.trim().isEmpty()
                    ? InfraSecurityAuditRecord.ACTOR_MACHINE : actorType.trim();
            String aggKey = statActorType + "\u0000" + statActorName;
            InfraSecurityAuditSummary.ActorStat stat = actorAgg.get(aggKey);
            if (stat == null) {
                stat = new InfraSecurityAuditSummary.ActorStat(
                        statActorName, statActorType, null, 0L, 0L, 0L, 0L);
                actorAgg.put(aggKey, stat);
            }
            stat.setTotalCount(stat.getTotalCount() + 1L);
            if (denied) {
                stat.setDeniedCount(stat.getDeniedCount() + 1L);
            }
            if (highRisk) {
                stat.setHighRiskCount(stat.getHighRiskCount() + 1L);
            }
            if (record.getOccurredAt() > stat.getLastOccurredAt()) {
                stat.setLastOccurredAt(record.getOccurredAt());
            }
            if (record.getActorOwner() != null && !record.getActorOwner().trim().isEmpty()) {
                stat.setActorOwner(record.getActorOwner().trim());
            }
            if (stat.getSampleKeyId() == null && record.getKeyId() != null && !record.getKeyId().trim().isEmpty()) {
                stat.setSampleKeyId(record.getKeyId().trim());
            }
        }
        summary.setDistinctHumanNames(distinctHumans);
        summary.setByDomain(byDomain);
        summary.setByChannel(byChannel);

        List<InfraSecurityAuditSummary.ActorStat> sortedActors =
                new ArrayList<InfraSecurityAuditSummary.ActorStat>(actorAgg.values());
        Collections.sort(sortedActors, new Comparator<InfraSecurityAuditSummary.ActorStat>() {
            @Override
            public int compare(InfraSecurityAuditSummary.ActorStat a, InfraSecurityAuditSummary.ActorStat b) {
                int c = Long.compare(b.getTotalCount(), a.getTotalCount());
                if (c != 0) {
                    return c;
                }
                return Long.compare(b.getLastOccurredAt(), a.getLastOccurredAt());
            }
        });
        if (sortedActors.size() > 15) {
            sortedActors = new ArrayList<InfraSecurityAuditSummary.ActorStat>(sortedActors.subList(0, 15));
        }
        summary.setTopActors(sortedActors);
        return summary;
    }

    @Override
    public synchronized int prune(int retentionDays) {
        long floor = System.currentTimeMillis() - Math.max(1, retentionDays) * 86_400_000L;
        int removed = 0;
        Iterator<InfraSecurityAuditRecord> it = records.iterator();
        while (it.hasNext()) {
            if (it.next().getOccurredAt() < floor) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public synchronized int size() {
        return records.size();
    }

    static boolean isProdGuard(String guard) {
        return "PROD_WRITE_BAN".equals(guard)
                || "EXPORT_GUARD".equals(guard)
                || "IP_NOT_ALLOWED".equals(guard)
                || InfraSecurityAuditService.GUARD_WRITABLE_SECRET_UI_FORBIDDEN.equals(guard)
                || InfraSecurityAuditService.GUARD_PROD_PLATFORM_LINK_SECRET_FORBIDDEN.equals(guard)
                || InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN.equals(guard)
                || InfraSecurityAuditService.GUARD_MCP_IP_DENIED.equals(guard)
                || InfraSecurityAuditService.GUARD_INTERNAL_SYNC_IP_DENIED.equals(guard)
                || InfraSecurityAuditService.GUARD_DBX_EXPORT_IP_DENIED.equals(guard);
    }

    private static void increment(Map<String, Long> map, String key) {
        Long prev = map.get(key);
        map.put(key, Long.valueOf(prev == null ? 1L : prev.longValue() + 1L));
    }

    private static boolean matches(InfraSecurityAuditRecord record, InfraSecurityAuditFilter filter) {
        if (filter.getFrom() != null && record.getOccurredAt() < filter.getFrom().longValue()) {
            return false;
        }
        if (filter.getTo() != null && record.getOccurredAt() > filter.getTo().longValue()) {
            return false;
        }
        String channel = filter.normalizedChannel();
        if (channel != null && !channel.equalsIgnoreCase(effectiveChannel(record))) {
            return false;
        }
        String actorType = filter.normalizedActorType();
        if (actorType != null && !actorType.equalsIgnoreCase(effectiveActorType(record))) {
            return false;
        }
        String domain = filter.normalizedDomain();
        if (domain != null && !domain.equalsIgnoreCase(record.getDomain())) {
            return false;
        }
        String outcome = filter.normalizedOutcome();
        if (outcome != null && !outcome.equalsIgnoreCase(record.getOutcome())) {
            return false;
        }
        List<String> riskLevels = filter.normalizedRiskLevels();
        if (!riskLevels.isEmpty()) {
            String recRisk = record.getRiskLevel() == null ? "" : record.getRiskLevel().toUpperCase(Locale.ROOT);
            if (!riskLevels.contains(recRisk)) {
                return false;
            }
        }
        String environment = filter.normalizedEnvironment();
        if (environment != null && !environment.equalsIgnoreCase(record.getEnvironment())) {
            return false;
        }
        if (filter.isGuardOnly() && (record.getGuardTriggered() == null || record.getGuardTriggered().trim().isEmpty())) {
            return false;
        }
        List<String> guardTriggers = filter.normalizedGuardTriggers();
        if (!guardTriggers.isEmpty()) {
            String recGuard = record.getGuardTriggered() == null
                    ? "" : record.getGuardTriggered().trim().toUpperCase(Locale.ROOT);
            if (!guardTriggers.contains(recGuard)) {
                return false;
            }
        }
        if (filter.isXffSpoofOnly() && !record.isXffSpoofSuspected()) {
            return false;
        }
        String exactActor = filter.normalizedExactActorName();
        if (exactActor != null) {
            if (!exactActor.equals(record.getActorName())
                    && !exactActor.equals(record.getActorOwner())) {
                return false;
            }
        }
        String actor = filter.normalizedActor();
        if (actor != null) {
            String needle = actor.toLowerCase(Locale.ROOT);
            if (!containsIgnoreCase(record.getActorName(), needle)
                    && !containsIgnoreCase(record.getActorId(), needle)
                    && !containsIgnoreCase(record.getActorOwner(), needle)
                    && !containsIgnoreCase(record.getKeyId(), needle)) {
                return false;
            }
        }
        String keyword = filter.normalizedKeyword();
        if (keyword != null) {
            String needle = keyword.toLowerCase(Locale.ROOT);
            if (!matchesKeyword(record, needle)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesKeyword(InfraSecurityAuditRecord record, String needle) {
        return containsIgnoreCase(record.getAction(), needle)
                || containsIgnoreCase(record.getResource(), needle)
                || containsIgnoreCase(record.getPath(), needle)
                || containsIgnoreCase(record.getModule(), needle)
                || containsIgnoreCase(record.getActorName(), needle)
                || containsIgnoreCase(record.getActorOwner(), needle)
                || containsIgnoreCase(record.getActorId(), needle)
                || containsIgnoreCase(record.getKeyId(), needle)
                || containsIgnoreCase(record.getRequestId(), needle)
                || containsIgnoreCase(record.getClientIp(), needle)
                || containsIgnoreCase(record.getRemoteIp(), needle)
                || containsIgnoreCase(record.getGuardTriggered(), needle)
                || containsIgnoreCase(record.getErrorCode(), needle)
                || containsIgnoreCase(record.getErrorSummary(), needle)
                || containsIgnoreCase(record.getArgsDigest(), needle);
    }

    static boolean isLegacySystemRow(InfraSecurityAuditRecord record) {
        if (record == null || !InfraSecurityAuditRecord.ACTOR_HUMAN.equals(record.getActorType())) {
            return false;
        }
        String actorId = record.getActorId();
        if (actorId != null && !actorId.trim().isEmpty()) {
            return false;
        }
        String actorName = record.getActorName();
        if (actorName == null) {
            return false;
        }
        String trimmed = actorName.trim();
        return "system".equalsIgnoreCase(trimmed) || "internal-sync".equalsIgnoreCase(trimmed);
    }

    static String effectiveChannel(InfraSecurityAuditRecord record) {
        String raw = record == null ? null : record.getChannel();
        if (InfraSecurityAuditRecord.CHANNEL_UI.equals(raw) && isLegacySystemRow(record)) {
            return InfraSecurityAuditRecord.CHANNEL_SYSTEM;
        }
        return raw;
    }

    static String effectiveActorType(InfraSecurityAuditRecord record) {
        if (isLegacySystemRow(record)) {
            return InfraSecurityAuditRecord.ACTOR_MACHINE;
        }
        return record == null ? null : record.getActorType();
    }

    private static boolean containsIgnoreCase(String field, String lowerNeedle) {
        return field != null && field.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }
}

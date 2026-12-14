package io.github.dengmeiluan.infra.mcp.key;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 默认实现：进程内 {@code ConcurrentHashMap}。
 *
 * <p>**默认档不是「临时方案」**：它对应「单实例宿主 / 演示环境 / 还没有可写库」这一大类
 * 部署形态，此时把 key 存进库反而多一个故障面（连接池、迁移、方言）。多实例需要跨实例
 * 一致的宿主，应显式换成 {@link JdbcMcpKeyStore} 或自定义 Bean——这正是 SPI 存在的理由。
 *
 * <h3>一个刻意的语义选择：返回**同一实例**</h3>
 * 配额窗口（60s / 日 / 月）是「按 key 记账」，记账在 {@code synchronized(record)} 内原地推进。
 * 内存档若返回深拷贝，两次请求拿到两个对象，窗口计数就各记各的——上限形同虚设。
 * 所以这里共享实例。代价是：内存档下 {@link #update}/{@link #recordCall} 只做索引维护
 * （记录已就地变更），**不能让宿主以为「不调 recordCall 就不落账」**；而 JDBC 档必须落行。
 * 两种档的对外契约（service 每次都调 recordCall）保持一致，差异只在实现内部。
 *
 * <p>进程重启 = 全部 key 丢失。这是内存档的固有语义，也是启动期 WARN 的由来
 * （见 {@code InfrastructureMcpAutoConfiguration} 的选档日志）。
 */
public class InMemoryMcpKeyStore implements McpKeyStore {

    private final Map<String, McpKeyRecord> byId = new LinkedHashMap<String, McpKeyRecord>();
    private final Map<String, String> idByHash = new LinkedHashMap<String, String>();
    private final Map<String, byte[]> rateBucketStates = new LinkedHashMap<String, byte[]>();

    @Override
    public synchronized List<McpKeyRecord> list() {
        return new ArrayList<McpKeyRecord>(byId.values());
    }

    @Override
    public synchronized McpKeyRecord findById(String id) {
        return id == null ? null : byId.get(id);
    }

    @Override
    public synchronized McpKeyRecord findByHash(String keyHash) {
        if (keyHash == null) {
            return null;
        }
        String id = idByHash.get(keyHash);
        return id == null ? null : byId.get(id);
    }

    @Override
    public synchronized McpKeyRecord create(McpKeyRecord record) {
        byId.put(record.getId(), record);
        if (record.getKeyHash() != null) {
            idByHash.put(record.getKeyHash(), record.getId());
        }
        return record;
    }

    @Override
    public synchronized McpKeyRecord update(McpKeyRecord record) {
        McpKeyRecord existing = byId.get(record.getId());
        if (existing == null) {
            return null;
        }
        // 轮换会换掉 keyHash。**不能靠「新旧哈希是否相等」来摘索引**：内存档下 service 拿到的
        // 就是这里存的同一实例，进入本方法时字段早已被就地改过，比较永远相等——旧哈希留在
        // 索引里，旧明文轮换后照样能认证（实测：单元测试三条一起红）。故按「值指向本 id」清除，
        // 这样无论调用方是原地改还是换了新对象，旧哈希都不会残留。
        java.util.Iterator<String> hashes = idByHash.keySet().iterator();
        while (hashes.hasNext()) {
            String hash = hashes.next();
            if (record.getId().equals(idByHash.get(hash))) {
                hashes.remove();
            }
        }
        byId.put(record.getId(), record);
        if (record.getKeyHash() != null) {
            idByHash.put(record.getKeyHash(), record.getId());
        }
        return record;
    }

    @Override
    public synchronized McpKeyRecord updateWithRateLimitConfiguration(McpKeyRecord record, long nowMs) {
        McpKeyRecord updated = update(record);
        if (updated != null && updated.getRequestsPerMinute() > 0) {
            byte[] state = rateBucketStates.get(updated.getId());
            byte[] refreshed = McpKeyRateBucket.refreshConfiguration(
                    state, updated.getRequestsPerMinute(), nowMs);
            if (refreshed != state && refreshed != null) {
                rateBucketStates.put(updated.getId(), refreshed);
            }
        }
        return updated;
    }

    @Override
    public synchronized McpKeyRecord revoke(String id, long revokedAt) {
        McpKeyRecord existing = byId.get(id);
        if (existing == null) {
            return null;
        }
        existing.setEnabled(false);
        existing.setRevokedAt(revokedAt);
        return existing;
    }

    @Override
    public synchronized void recordCall(McpKeyRecord record) {
        // 内存档共享实例，计数已就地生效；此处仅确保记录仍在索引里（防御：被并发 update 换过对象）
        if (record != null && byId.containsKey(record.getId())) {
            byId.put(record.getId(), record);
            if (record.getKeyHash() != null) {
                idByHash.put(record.getKeyHash(), record.getId());
            }
        }
    }

    @Override
    public synchronized QuotaReservationResult reserveQuotaAtomic(String keyId, long nowMs,
                                                                  String dayKey, String monthKey) {
        McpKeyRecord record = keyId == null ? null : byId.get(keyId);
        if (record == null || !record.isUsable(nowMs)) {
            return QuotaReservationResult.unusable();
        }
        if (nowMs - record.getWindowStart() >= 60_000L || record.getWindowStart() == 0L) {
            record.setWindowStart(nowMs);
            record.setWindowCount(0L);
        }
        int rpm = record.getRequestsPerMinute();
        if (rpm > 0 && record.getWindowCount() >= rpm) {
            long elapsed = Math.max(0L, nowMs - record.getWindowStart());
            int retryAfter = (int) Math.max(1L, (60_000L - elapsed + 999L) / 1000L);
            return QuotaReservationResult.rateLimited(retryAfter, rpm);
        }
        if (!dayKey.equals(record.getDayKey())) {
            record.setDayKey(dayKey);
            record.setDayCount(0L);
        }
        if (record.getDailyQuota() > 0 && record.getDayCount() >= record.getDailyQuota()) {
            return QuotaReservationResult.dailyQuotaExceeded(record.getDailyQuota());
        }
        if (!monthKey.equals(record.getMonthKey())) {
            record.setMonthKey(monthKey);
            record.setMonthCount(0L);
        }
        if (record.getMonthlyQuota() > 0 && record.getMonthCount() >= record.getMonthlyQuota()) {
            return QuotaReservationResult.monthlyQuotaExceeded(record.getMonthlyQuota());
        }
        record.setWindowCount(record.getWindowCount() + 1L);
        record.setDayCount(record.getDayCount() + 1L);
        record.setMonthCount(record.getMonthCount() + 1L);
        record.setRequestCount(record.getRequestCount() + 1L);
        record.getDailyCounts().put(dayKey, Long.valueOf(record.getDayCount()));
        return QuotaReservationResult.allowed(
                record.getWindowStart(), record.getWindowCount(),
                record.getDayKey(), record.getDayCount(),
                record.getMonthKey(), record.getMonthCount(),
                record.getRequestCount());
    }

    @Override
    public synchronized QuotaReservationResult reserveQuotaAtomicSmooth(String keyId, long nowMs,
                                                                         String dayKey, String monthKey) {
        McpKeyRecord record = keyId == null ? null : byId.get(keyId);
        if (record == null || !record.isUsable(nowMs)) {
            return QuotaReservationResult.unusable();
        }

        McpKeyRateBucket.Decision rateDecision = null;
        if (record.getRequestsPerMinute() > 0) {
            rateDecision = McpKeyRateBucket.tryConsume(
                    rateBucketStates.get(keyId), record.getRequestsPerMinute(), nowMs,
                    record.getWindowStart(), record.getWindowCount());
            if (!rateDecision.isAllowed()) {
                if (rateDecision.getState() != null) {
                    rateBucketStates.put(keyId, rateDecision.getState());
                }
                return QuotaReservationResult.rateLimited(
                        rateDecision.getRetryAfterSeconds(), record.getRequestsPerMinute());
            }
        }

        long windowStart = record.getWindowStart();
        long windowCount = record.getWindowCount();
        if (nowMs - windowStart >= 60_000L || windowStart == 0L) {
            windowStart = nowMs;
            windowCount = 0L;
        }
        long dayCount = dayKey.equals(record.getDayKey()) ? record.getDayCount() : 0L;
        if (record.getDailyQuota() > 0 && dayCount >= record.getDailyQuota()) {
            return QuotaReservationResult.dailyQuotaExceeded(record.getDailyQuota());
        }
        long monthCount = monthKey.equals(record.getMonthKey()) ? record.getMonthCount() : 0L;
        if (record.getMonthlyQuota() > 0 && monthCount >= record.getMonthlyQuota()) {
            return QuotaReservationResult.monthlyQuotaExceeded(record.getMonthlyQuota());
        }

        if (rateDecision != null) {
            rateBucketStates.put(keyId, rateDecision.getState());
        }

        long monthCountAfterReservation = monthCount + 1L;
        long dayCountAfterReservation = dayCount + 1L;
        windowCount++;
        record.setWindowStart(windowStart);
        record.setWindowCount(windowCount);
        record.setDayKey(dayKey);
        record.setDayCount(dayCountAfterReservation);
        record.setMonthKey(monthKey);
        record.setMonthCount(monthCountAfterReservation);
        record.setRequestCount(record.getRequestCount() + 1L);
        record.getDailyCounts().put(dayKey, Long.valueOf(dayCountAfterReservation));
        return QuotaReservationResult.allowed(windowStart, windowCount, dayKey, dayCountAfterReservation,
                monthKey, monthCountAfterReservation, record.getRequestCount());
    }
}

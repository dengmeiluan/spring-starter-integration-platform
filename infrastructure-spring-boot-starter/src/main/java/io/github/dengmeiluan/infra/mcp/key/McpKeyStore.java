package io.github.dengmeiluan.infra.mcp.key;

import java.util.List;
import java.util.Map;

/**
 * MCP 密钥持久化 SPI（宿主可整体替换为 Bean）。
 *
 * <p>PG 架构升级版提供原子配额预占（{@link #reserveQuotaAtomicSmooth}）与批量写合并统计
 * （{@link #batchRecordStats}），在 PG 底座上直接走单条 HOT {@code UPDATE ... RETURNING}
 * 与多行批量写，消除并发穿透与写放大。</p>
 */
public interface McpKeyStore {

    /** 全量记录（含已撤销的——面板要能看见撤销痕迹）。 */
    List<McpKeyRecord> list();

    /** 按主键取；未命中返回 null。 */
    McpKeyRecord findById(String id);

    /** 按 {@code SHA-256(明文)} 取；未命中返回 null（认证主链）。 */
    McpKeyRecord findByHash(String keyHash);

    /** 新建（id 已由 service 生成）。返回落盘后的记录。 */
    McpKeyRecord create(McpKeyRecord record);

    /** 原地更新（保留 id 与哈希，语义见 PUT 契约）。返回更新后的记录。 */
    McpKeyRecord update(McpKeyRecord record);

    /** Update key policy and its persistent Bucket4j configuration as one store operation. */
    default McpKeyRecord updateWithRateLimitConfiguration(McpKeyRecord record, long nowMs) {
        return update(record);
    }

    /** 撤销：置 enabled=false + revokedAt。返回撤销后的记录；未命中返回 null。 */
    McpKeyRecord revoke(String id, long revokedAt);

    /** 落一次调用的计量。 */
    void recordCall(McpKeyRecord record);

    /**
     * 兼容预占接口，使用 60s 固定窗口 → UTC 日 → UTC 月 + 活跃态校验。
     * 新的认证调用使用 {@link #reserveQuotaAtomicSmooth}。
     * 默认实现供纯自定义/Mock SPI 兜底；{@link JdbcMcpKeyStore} 与 {@link InMemoryMcpKeyStore}
     * 均提供真并发安全的原子覆盖。
     */
    default QuotaReservationResult reserveQuotaAtomic(String keyId, long nowMs, String dayKey, String monthKey) {
        McpKeyRecord record = findById(keyId);
        if (record == null || !record.isUsable(nowMs)) {
            return QuotaReservationResult.unusable();
        }
        synchronized (record) {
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
        }
        update(record);
        return QuotaReservationResult.allowed(
                record.getWindowStart(), record.getWindowCount(),
                record.getDayKey(), record.getDayCount(),
                record.getMonthKey(), record.getMonthCount(),
                record.getRequestCount());
    }

    /**
     * Smooth-refill variant used by {@link McpKeyService}. Existing custom stores retain their
     * atomic fixed-window implementation until they provide their own shared Bucket4j state.
     */
    default QuotaReservationResult reserveQuotaAtomicSmooth(
            String keyId, long nowMs, String dayKey, String monthKey) {
        return reserveQuotaAtomic(keyId, nowMs, dayKey, monthKey);
    }

    /**
     * 批量落盘写合并后的 Key 运行统计（lastUsedAt / lastTool / errorIncrement）。
     */
    default void batchRecordStats(Map<String, KeyStatDelta> deltas) {
        if (deltas == null || deltas.isEmpty()) {
            return;
        }
        for (Map.Entry<String, KeyStatDelta> entry : deltas.entrySet()) {
            McpKeyRecord record = findById(entry.getKey());
            if (record == null) {
                continue;
            }
            KeyStatDelta delta = entry.getValue();
            synchronized (record) {
                if (delta.getLastUsedAt() > record.getLastUsedAt()) {
                    record.setLastUsedAt(delta.getLastUsedAt());
                }
                if (delta.getLastTool() != null) {
                    record.setLastTool(delta.getLastTool());
                }
                if (delta.getErrorIncrement() > 0L) {
                    record.setErrorCount(record.getErrorCount() + delta.getErrorIncrement());
                }
            }
            recordCall(record);
        }
    }

    /** 是否应启用写合并异步统计刷盘（JDBC 存储默认开启，内存存储直写）。 */
    default boolean prefersStatCoalescing() {
        return false;
    }

    /** 单把 Key 写合并增量统计。 */
    final class KeyStatDelta {
        private long lastUsedAt;
        private String lastTool;
        private long errorIncrement;

        public KeyStatDelta(long lastUsedAt, String lastTool, long errorIncrement) {
            this.lastUsedAt = lastUsedAt;
            this.lastTool = lastTool;
            this.errorIncrement = errorIncrement;
        }

        public long getLastUsedAt() {
            return lastUsedAt;
        }

        public String getLastTool() {
            return lastTool;
        }

        public long getErrorIncrement() {
            return errorIncrement;
        }

        public KeyStatDelta merge(long usedAt, String tool, boolean success) {
            if (usedAt >= this.lastUsedAt) {
                this.lastUsedAt = usedAt;
                if (tool != null) {
                    this.lastTool = tool;
                }
            }
            if (!success) {
                this.errorIncrement += 1L;
            }
            return this;
        }
    }

    /** 原子配额预占结果。 */
    final class QuotaReservationResult {
        public enum Outcome {
            ALLOWED,
            RATE_LIMITED,
            DAILY_QUOTA_EXCEEDED,
            MONTHLY_QUOTA_EXCEEDED,
            UNUSABLE
        }

        private final Outcome outcome;
        private final long windowStart;
        private final long windowCount;
        private final String dayKey;
        private final long dayCount;
        private final String monthKey;
        private final long monthCount;
        private final long requestCount;
        private final int retryAfterSeconds;
        private final long limitValue;

        private QuotaReservationResult(Outcome outcome, long windowStart, long windowCount,
                                       String dayKey, long dayCount, String monthKey, long monthCount,
                                       long requestCount, int retryAfterSeconds, long limitValue) {
            this.outcome = outcome;
            this.windowStart = windowStart;
            this.windowCount = windowCount;
            this.dayKey = dayKey;
            this.dayCount = dayCount;
            this.monthKey = monthKey;
            this.monthCount = monthCount;
            this.requestCount = requestCount;
            this.retryAfterSeconds = retryAfterSeconds;
            this.limitValue = limitValue;
        }

        public static QuotaReservationResult allowed(long windowStart, long windowCount,
                                                     String dayKey, long dayCount,
                                                     String monthKey, long monthCount,
                                                     long requestCount) {
            return new QuotaReservationResult(Outcome.ALLOWED, windowStart, windowCount,
                    dayKey, dayCount, monthKey, monthCount, requestCount, 0, 0L);
        }

        public static QuotaReservationResult rateLimited(int retryAfterSeconds, int rpm) {
            return new QuotaReservationResult(Outcome.RATE_LIMITED, 0L, 0L, null, 0L, null, 0L, 0L,
                    Math.max(1, retryAfterSeconds), rpm);
        }

        public static QuotaReservationResult dailyQuotaExceeded(long dailyQuota) {
            return new QuotaReservationResult(Outcome.DAILY_QUOTA_EXCEEDED, 0L, 0L, null, 0L, null, 0L, 0L,
                    0, dailyQuota);
        }

        public static QuotaReservationResult monthlyQuotaExceeded(long monthlyQuota) {
            return new QuotaReservationResult(Outcome.MONTHLY_QUOTA_EXCEEDED, 0L, 0L, null, 0L, null, 0L, 0L,
                    0, monthlyQuota);
        }

        public static QuotaReservationResult unusable() {
            return new QuotaReservationResult(Outcome.UNUSABLE, 0L, 0L, null, 0L, null, 0L, 0L, 0, 0L);
        }

        public Outcome getOutcome() {
            return outcome;
        }

        public long getWindowStart() {
            return windowStart;
        }

        public long getWindowCount() {
            return windowCount;
        }

        public String getDayKey() {
            return dayKey;
        }

        public long getDayCount() {
            return dayCount;
        }

        public String getMonthKey() {
            return monthKey;
        }

        public long getMonthCount() {
            return monthCount;
        }

        public long getRequestCount() {
            return requestCount;
        }

        public int getRetryAfterSeconds() {
            return retryAfterSeconds;
        }

        public long getLimitValue() {
            return limitValue;
        }
    }
}

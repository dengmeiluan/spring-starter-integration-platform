package io.github.dengmeiluan.infra.mcp.audit;

import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 调用审计存储 SPI。
 *
 * <p>PG 架构升级版新增批量异步写入（{@link #appendBatch}）与基于覆盖索引的用量趋势/工具分布
 * 聚合（{@link #summarizeKeyUsage}），彻底替代原先在 {@code infra_mcp_key} 行内重写大 JSON 账本的模式。</p>
 */
public interface McpCallAuditStore {

    /** 追加一条。允许抛 RuntimeException（调用方会吞掉并 WARN）。 */
    void append(McpCallAudit record);

    /** 批量追加。PG 实现使用单事务 {@code SET LOCAL synchronous_commit = off} + {@code batchUpdate}。 */
    default void appendBatch(List<McpCallAudit> batch) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        for (McpCallAudit item : batch) {
            append(item);
        }
    }

    /** 是否建议开启异步批量写入（PG 持久化档默认开启，内存与 H2 测试档默认直写）。 */
    default boolean prefersAsyncBatch() {
        return false;
    }

    /** 按时间倒序取最近 {@code limit} 条。 */
    List<McpCallAudit> list(String keyId, int limit);

    /** 分页取：按时间倒序跳过前 offset 条，再取 limit 条。 */
    default List<McpCallAudit> list(String keyId, int limit, int offset) {
        int skip = Math.max(0, offset);
        if (skip == 0) {
            return list(keyId, limit);
        }
        List<McpCallAudit> window = list(keyId, limit + skip);
        if (window.size() <= skip) {
            return Collections.emptyList();
        }
        return window.subList(skip, window.size());
    }

    /** 删除早于 {@code retentionDays} 天的记录，返回删除条数。 */
    int prune(int retentionDays);

    /**
     * 汇总某把 Key（或 {@code keyId == null} 全局）近 {@code days} 天的用量趋势、工具分布与最近调用尾巴。
     * PG 实现直接命中覆盖索引 {@code (key_id, at_ms DESC) INCLUDE (tool, action, ok, ms)} 零回表。
     */
    default KeyUsageSummary summarizeKeyUsage(String keyId, int days, int recentLimit, long nowMs) {
        int safeDays = Math.max(1, Math.min(31, days));
        int safeRecent = Math.max(0, Math.min(100, recentLimit));
        long floorMs = nowMs - safeDays * 86_400_000L;
        List<McpCallAudit> rows = list(keyId, 2000);
        Map<String, Long> dailyCounts = new LinkedHashMap<String, Long>();
        Map<String, Long> toolCounts = new LinkedHashMap<String, Long>();
        List<Map<String, Object>> recentCalls = new ArrayList<Map<String, Object>>();
        long total = 0L;
        long failed = 0L;
        for (McpCallAudit row : rows) {
            if (row == null) {
                continue;
            }
            if (row.getAt() >= floorMs) {
                total++;
                if (!row.isOk()) {
                    failed++;
                }
                String dayKey = McpKeyRecord.utcDayKey(row.getAt());
                Long prevDay = dailyCounts.get(dayKey);
                dailyCounts.put(dayKey, Long.valueOf(prevDay == null ? 1L : prevDay.longValue() + 1L));
                String toolName = row.getTool() == null || row.getTool().isEmpty()
                        ? row.getMethod() : row.getTool();
                if (toolName != null && !toolName.isEmpty()) {
                    Long prevTool = toolCounts.get(toolName);
                    toolCounts.put(toolName, Long.valueOf(prevTool == null ? 1L : prevTool.longValue() + 1L));
                }
            }
            if (recentCalls.size() < safeRecent) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("at", Long.valueOf(row.getAt()));
                item.put("tool", row.getTool() == null || row.getTool().isEmpty() ? row.getMethod() : row.getTool());
                if (row.getAction() != null) {
                    item.put("action", row.getAction());
                }
                item.put("ok", Boolean.valueOf(row.isOk()));
                item.put("ms", Long.valueOf(row.getMs()));
                recentCalls.add(item);
            }
        }
        return new KeyUsageSummary(total, failed, dailyCounts, toolCounts, recentCalls);
    }

    /** 单 Key 或全局近 N 天用量汇总视图。 */
    final class KeyUsageSummary {
        private final long totalCalls;
        private final long failedCalls;
        private final Map<String, Long> dailyCounts;
        private final Map<String, Long> toolCounts;
        private final List<Map<String, Object>> recentCalls;

        public KeyUsageSummary(long totalCalls, long failedCalls,
                               Map<String, Long> dailyCounts,
                               Map<String, Long> toolCounts,
                               List<Map<String, Object>> recentCalls) {
            this.totalCalls = totalCalls;
            this.failedCalls = failedCalls;
            this.dailyCounts = dailyCounts == null
                    ? new LinkedHashMap<String, Long>() : new LinkedHashMap<String, Long>(dailyCounts);
            this.toolCounts = toolCounts == null
                    ? new LinkedHashMap<String, Long>() : new LinkedHashMap<String, Long>(toolCounts);
            this.recentCalls = recentCalls == null
                    ? new ArrayList<Map<String, Object>>() : new ArrayList<Map<String, Object>>(recentCalls);
        }

        public static KeyUsageSummary empty() {
            return new KeyUsageSummary(0L, 0L, null, null, null);
        }

        public long getTotalCalls() {
            return totalCalls;
        }

        public long getFailedCalls() {
            return failedCalls;
        }

        public Map<String, Long> getDailyCounts() {
            return dailyCounts;
        }

        public Map<String, Long> getToolCounts() {
            return toolCounts;
        }

        public List<Map<String, Object>> getRecentCalls() {
            return recentCalls;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("totalCalls", Long.valueOf(totalCalls));
            map.put("failedCalls", Long.valueOf(failedCalls));
            map.put("dailyCounts", dailyCounts);
            map.put("toolCounts", toolCounts);
            map.put("recentCalls", recentCalls);
            return map;
        }
    }
}

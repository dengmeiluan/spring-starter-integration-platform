package io.github.dengmeiluan.infra.mcp.audit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用留档的展示层筛选（关键字 / 时间窗 / 状态）。
 *
 * <p><b>为什么放在服务端却仍然叫「展示层筛选」</b>：存储 SPI 刻意不支持按时间/状态/来源查询
 * （见 {@link McpCallAuditStore} 类注释——把查询语法下推给宿主实现只会制造 N 套方言）。
 * 所以这里做的是「已经取回来的一页，按与面板一致的规则再筛一次」，只为导出服务：
 * 运维要的常常是「今天失败的那几条」，而不是「整段账自己回 Excel 筛」。
 *
 * <p><b>与前端的一致性靠参数契约</b>：窗口取值 {@code all|1h|24h|7d}、状态 {@code all|ok|fail}
 * 与面板下拉框逐字一致；关键字匹配的字段集也与面板一致（工具/方法/IP/远端 IP/requestId/key 名）。
 * 前端把当前筛选原样传过来，两边就不会各筛一套。
 *
 * <p>纯函数、依赖 {@code now} 由调用方注入，便于逐字断言。
 */
public final class McpCallFilter {

    /** 时间窗：与面板下拉框逐字一致。 */
    public static final String WINDOW_ALL = "all";
    public static final String WINDOW_1H = "1h";
    public static final String WINDOW_24H = "24h";
    public static final String WINDOW_7D = "7d";

    /** 状态：与面板下拉框逐字一致。 */
    public static final String STATUS_ALL = "all";
    public static final String STATUS_OK = "ok";
    public static final String STATUS_FAIL = "fail";

    private McpCallFilter() {
    }

    /** 是否「什么都没筛」：用于在响应头里说清导出的是全量还是筛选结果。 */
    public static boolean isNoop(String keyword, String window, String status) {
        return isNoop(keyword, window, status, null);
    }

    /** 含耗时下限的无操作判定（minMs 为空或 ≤0 视为不筛）。 */
    public static boolean isNoop(String keyword, String window, String status, Integer minMs) {
        return (keyword == null || keyword.trim().isEmpty())
                && (window == null || WINDOW_ALL.equals(window))
                && (status == null || STATUS_ALL.equals(status))
                && (minMs == null || minMs.intValue() <= 0);
    }

    /**
     * 按面板同款规则筛选。
     *
     * @param rows   已取回的留档行（{@code McpKeyService#calls} 的 calls 数组）
     * @param nowMillis 判定时间窗的基准时刻（注入而非 {@code System.currentTimeMillis()}，便于测试）
     */
    public static List<Map<String, Object>> apply(List<?> rows,
                                                  String keyword,
                                                  String window,
                                                  String status,
                                                  long nowMillis) {
        return apply(rows, keyword, window, status, null, nowMillis);
    }

    /**
     * 含耗时下限（{@code minMs}）的筛选。
     *
     * <p>为什么要有「只看慢调用」：面板的问句常常是「哪条慢得离谱」，
     * 而按耗时排序只能把慢的排到最前面——阈值筛选才能把「正常的那 480 条」去掉。
     * 阈值放在服务端，是为了让它与别的筛选项共用同一条链路（导出也跟着生效）。
     */
    public static List<Map<String, Object>> apply(List<?> rows,
                                                  String keyword,
                                                  String window,
                                                  String status,
                                                  Integer minMs,
                                                  long nowMillis) {
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        int floor = minMs == null ? 0 : Math.max(0, minMs.intValue());
        String needle = keyword == null ? "" : keyword.trim().toLowerCase();
        long span = windowMillis(window);
        List<Map<String, Object>> kept = new ArrayList<Map<String, Object>>();
        for (Object raw : rows) {
            if (!(raw instanceof Map)) {
                continue;
            }
            Map<?, ?> row = (Map<?, ?>) raw;
            if (span >= 0) {
                long at = number(row.get("at"));
                if (nowMillis - at > span) {
                    continue;
                }
            }
            boolean ok = Boolean.TRUE.equals(row.get("ok"));
            if (STATUS_OK.equals(status) && !ok) {
                continue;
            }
            if (STATUS_FAIL.equals(status) && ok) {
                continue;
            }
            if (floor > 0 && number(row.get("ms")) < floor) {
                continue;
            }
            if (!needle.isEmpty() && !matchesKeyword(row, needle)) {
                continue;
            }
            kept.add(asStringKeyed(row));
        }
        return kept;
    }

    /** 时间窗毫秒数；{@code all}（或未知值）返回 -1 表示不按时间筛。 */
    private static long windowMillis(String window) {
        if (window == null || WINDOW_ALL.equals(window)) {
            return -1L;
        }
        if (WINDOW_1H.equals(window)) {
            return 3_600_000L;
        }
        if (WINDOW_24H.equals(window)) {
            return 86_400_000L;
        }
        if (WINDOW_7D.equals(window)) {
            return 604_800_000L;
        }
        // 未知取值按「不筛」处理而不是筛空：导出的默认预期是「给我看全部」，
        // 因为一个拼错的时间窗把导出清空，用户只会以为「这段时间没有调用」。
        return -1L;
    }

    /** 与面板一致的匹配字段集。 */
    private static boolean matchesKeyword(Map<?, ?> row, String needle) {
        String[] fields = {"tool", "method", "ip", "remoteIp", "requestId", "keyName"};
        for (String field : fields) {
            Object value = row.get(field);
            if (value != null && String.valueOf(value).toLowerCase().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> asStringKeyed(Map<?, ?> row) {
        Map<String, Object> copy = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : row.entrySet()) {
            copy.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return copy;
    }

    private static long number(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }
}

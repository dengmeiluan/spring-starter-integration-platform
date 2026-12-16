package io.github.dengmeiluan.infra.mcp.audit;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出筛选与面板同款规则。
 *
 * <p>为什么这些断言值得写：导出与面板**各自实现了一遍筛选**（一个在 TS、一个在 Java），
 * 两边只要有一处不一致，运维就会遇到「面板显示 3 条、导出 47 条」——而这种不一致
 * 不会报错，只会让人开始不信任这两个数字。
 */
class McpCallFilterTest {

    private static final long NOW = 1_700_000_000_000L;

    private static Map<String, Object> call(long at, boolean ok, String tool, String requestId, String ua) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("at", Long.valueOf(at));
        row.put("ok", Boolean.valueOf(ok));
        row.put("tool", tool);
        row.put("method", "tools/call");
        row.put("requestId", requestId);
        row.put("keyName", "ops-bot");
        row.put("ip", "10.20.31.90");
        row.put("ua", ua);
        return row;
    }

    private static List<Object> sample() {
        return new ArrayList<Object>(Arrays.asList(
                call(NOW - 10 * 60_000L, true, "infra_resources", "req-a", "cursor"),
                call(NOW - 2 * 3_600_000L, false, "infra_connections", "req-b", "httpx"),
                call(NOW - 2 * 86_400_000L, true, "infra_platform_links", "req-c", "cursor")));
    }

    @Test
    void noFilterKeepsEverything() {
        assertEquals(3, McpCallFilter.apply(sample(), null, null, null, NOW).size());
        assertTrue(McpCallFilter.isNoop(null, null, null));
        assertTrue(McpCallFilter.isNoop("  ", "all", "all"));
        assertFalse(McpCallFilter.isNoop("res", "all", "all"));
    }

    @Test
    void windowFiltersByAge() {
        assertEquals(1, McpCallFilter.apply(sample(), null, "1h", null, NOW).size());
        assertEquals(2, McpCallFilter.apply(sample(), null, "24h", null, NOW).size());
        assertEquals(3, McpCallFilter.apply(sample(), null, "7d", null, NOW).size());
    }

    @Test
    void statusFiltersBySuccess() {
        List<Map<String, Object>> failed = McpCallFilter.apply(sample(), null, null, "fail", NOW);
        assertEquals(1, failed.size());
        assertEquals("req-b", failed.get(0).get("requestId"));
        assertEquals(2, McpCallFilter.apply(sample(), null, null, "ok", NOW).size());
    }

    @Test
    void keywordMatchesSameFieldSetAsThePanel() {
        // 面板匹配：工具 / 方法 / IP / remoteIp / requestId / key 名
        assertEquals(1, McpCallFilter.apply(sample(), "infra_connections", null, null, NOW).size());
        assertEquals(3, McpCallFilter.apply(sample(), "TOOLS/CALL", null, null, NOW).size());
        assertEquals(3, McpCallFilter.apply(sample(), "10.20.31.90", null, null, NOW).size());
        assertEquals(1, McpCallFilter.apply(sample(), "req-c", null, null, NOW).size());
        assertEquals(3, McpCallFilter.apply(sample(), "ops-bot", null, null, NOW).size());
        // UA 不在匹配字段集里——面板也不匹配它，两边必须一致
        assertEquals(0, McpCallFilter.apply(sample(), "cursor", null, null, NOW).size());
    }

    @Test
    void unknownWindowValueDoesNotEmptyTheExport() {
        // 拼错的时间窗按「不筛」处理：把导出清空会让人以为「这段时间没有调用」
        assertEquals(3, McpCallFilter.apply(sample(), null, "42h", null, NOW).size());
    }

    @Test
    void minMsComposesWithOtherFilters() {
        // 「哪条慢得离谱」是面板上的常见问句；按耗时排序只把慢的排到前面，
        // 阈值筛选才能把正常的那 480 条去掉。慢 + 失败两个条件必须同时生效。
        List<Object> rows = new ArrayList<Object>(Arrays.asList(
                call(NOW, true, "infra_resources", "fast-ok", "x"),
                call(NOW, false, "infra_resources", "slow-fail", "x"),
                call(NOW, true, "infra_resources", "slow-ok", "x")));
        ((Map<String, Object>) rows.get(0)).put("ms", Long.valueOf(5L));
        ((Map<String, Object>) rows.get(1)).put("ms", Long.valueOf(1200L));
        ((Map<String, Object>) rows.get(2)).put("ms", Long.valueOf(1500L));

        List<Map<String, Object>> kept = McpCallFilter.apply(rows, null, null, "fail", Integer.valueOf(1000), NOW);
        assertEquals(1, kept.size());
        assertEquals("slow-fail", kept.get(0).get("requestId"));
        assertEquals(2, McpCallFilter.apply(rows, null, null, null, Integer.valueOf(1000), NOW).size());
        assertEquals(0, McpCallFilter.apply(rows, null, null, null, Integer.valueOf(99999), NOW).size());
    }

    @Test
    void minMsZeroOrNullMeansNoFilter() {
        assertTrue(McpCallFilter.isNoop(null, null, null, null));
        assertTrue(McpCallFilter.isNoop("  ", "all", "all", Integer.valueOf(0)), "阈值 0 等于不筛");
        assertFalse(McpCallFilter.isNoop(null, null, null, Integer.valueOf(500)));
        assertEquals(3, McpCallFilter.apply(sample(), null, null, null, Integer.valueOf(0), NOW).size());
    }

    @Test
    void filtersCompose() {
        assertEquals(1, McpCallFilter.apply(sample(), "infra", "24h", "fail", NOW).size());
        assertEquals(0, McpCallFilter.apply(sample(), "infra_resources", null, "fail", NOW).size());
    }

    @Test
    void emptyAndMalformedInputsAreSafe() {
        assertEquals(0, McpCallFilter.apply(null, "x", null, null, NOW).size());
        List<Object> mixed = new ArrayList<Object>();
        mixed.add("not-a-map");
        mixed.add(call(NOW, true, "infra_resources", "req-a", "cursor"));
        assertEquals(1, McpCallFilter.apply(mixed, null, null, null, NOW).size(), "非法行被跳过，不影响其它行");
    }
}

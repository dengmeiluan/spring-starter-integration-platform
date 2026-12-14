package io.github.dengmeiluan.infra.mcp.audit;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CSV 渲染的转义与口径。
 *
 * <p>为什么值得单独一组测试：CSV 的错法是**静默**的——一个没转义的逗号会让后面所有列右移一格，
 * 导出的账看起来「有数据」，但对不上列。错位的账比没有账更危险。
 */
class McpCallCsvTest {

    private static Map<String, Object> call(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return row;
    }

    private static Map<String, Object> view(Map<String, Object>... rows) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("calls", new ArrayList<Map<String, Object>>(Arrays.asList(rows)));
        return view;
    }

    @Test
    void rendersBomAndStableHeaderOrder() {
        String csv = McpCallCsv.render(view());
        assertTrue(csv.startsWith("\uFEFF"), "必须带 UTF-8 BOM（Excel 打开中文不乱码）");
        String header = csv.substring(1).split("\r\n")[0];
        assertEquals("at,requestId,keyName,keyId,method,tool,ok,ms,transport,ip,remoteIp,ua,http,origin", header,
                "列顺序是对外口径，改动会打断导出方的解析脚本");
    }

    @Test
    void quotesFieldsContainingCommaQuoteOrNewline() {
        Map<String, Object> row = call(
                "requestId", "req-1",
                "ua", "Mozilla/5.0 (Windows NT 10.0), okhttp",
                "origin", "http://a\"b",
                "tool", "line1\nline2");
        String csv = McpCallCsv.render(view(row));
        assertTrue(csv.contains("\"Mozilla/5.0 (Windows NT 10.0), okhttp\""), "含逗号必须整体加引号");
        assertTrue(csv.contains("\"http://a\"\"b\""), "内部引号必须翻倍");
        assertTrue(csv.contains("\"line1\nline2\""), "含换行的字段必须加引号，否则一条记录会被拆成两行");
    }

    @Test
    void rendersTimestampsAsIsoUtc() {
        String csv = McpCallCsv.render(view(call("at", Long.valueOf(1_700_000_000_000L))));
        assertTrue(csv.contains("2023-11-14T22:13:20Z"), "时间用 ISO-8601 UTC，不猜读者时区");
    }

    @Test
    void missingFieldsBecomeEmptyCellsNotLiteralNull() {
        String csv = McpCallCsv.render(view(call("requestId", "req-1")));
        assertTrue(!csv.contains("null"), "缺字段必须是空单元格，不能写字符串 null");
        assertEquals(2, csv.split("\r\n").length, "只有表头 + 一行");
    }

    @Test
    void rowCountMatchesRenderedRows() {
        assertEquals(2, McpCallCsv.rowCount(view(call("requestId", "a"), call("requestId", "b"))));
        assertEquals(0, McpCallCsv.rowCount(null));
    }

    @Test
    void summaryCsvIsSingleHeaderAndDistinguishesGroups() {
        // 汇总不塞进明细开头：CSV 没有注释行，前言会被解析器当成数据，列全部错位且不报错。
        // 这里两段用 group 列区分，表头仍是单行。
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("byKey", Arrays.asList(call("keyName", "ops-bot", "count", Integer.valueOf(3),
                "failed", Integer.valueOf(1), "avgMs", Long.valueOf(120L), "maxMs", Long.valueOf(900L))));
        view.put("byTool", Arrays.asList(call("tool", "infra_connections", "count", Integer.valueOf(2),
                "failed", Integer.valueOf(0), "avgMs", Long.valueOf(40L), "maxMs", Long.valueOf(60L))));

        String csv = McpCallCsv.renderSummary(view);
        assertTrue(csv.startsWith("\uFEFF"));
        String[] lines = csv.substring(1).split("\r\n");
        assertEquals("group,name,count,failed,avgMs,maxMs", lines[0], "汇总表头必须单行、机器可读");
        assertEquals(3, lines.length, "表头 + 两段各一行");
        assertTrue(lines[1].startsWith("byKey,ops-bot,"), "按 key 段：group 列区分");
        assertTrue(lines[2].startsWith("byTool,infra_connections,"), "按工具段：同样单行");
        assertEquals(2, McpCallCsv.summaryRowCount(view));
    }

    @Test
    void summaryCsvToleratesMissingGroups() {
        assertEquals("\uFEFFgroup,name,count,failed,avgMs,maxMs\r\n".replace("\r\n", "\r\n"),
                McpCallCsv.renderSummary(null).replace("\n", "\n"), "没有数据时只有表头");
        assertEquals(0, McpCallCsv.summaryRowCount(null));
    }

    @Test
    void summaryCsvIncludesHourGroupWithReadableTimestamps() {
        // 小时段的 name 是 epoch 毫秒：直接印出来在读的人眼里是噪声，
        // 转成 ISO-8601 UTC 整点后「既能读，也能被脚本解析」——归档文件必须自解释。
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("byHour", Arrays.asList(call(
                "hour", Long.valueOf(1_700_000_000_000L),
                "count", Integer.valueOf(4),
                "failed", Integer.valueOf(0),
                "avgMs", Long.valueOf(25L),
                "maxMs", Long.valueOf(60L))));

        String csv = McpCallCsv.renderSummary(view);
        String[] lines = csv.substring(1).split("\r\n");
        assertEquals("group,name,count,failed,avgMs,maxMs", lines[0], "三段共用同一个单行表头");
        assertEquals("byHour,2023-11-14T22:13:20Z,4,0,25,60", lines[1], "小时段用 ISO-8601 UTC");
        assertEquals(1, McpCallCsv.summaryRowCount(view), "行数必须把小时段算进去");
    }

    @Test
    void summaryCsvPutsThreeGroupsInAFixedOrder() {
        // 顺序固定：byKey → byTool → byHour。改动等于改变对外口径，读取方的脚本会断。
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("byKey", Arrays.asList(call("keyName", "k1", "count", Integer.valueOf(1),
                "failed", Integer.valueOf(0), "avgMs", Long.valueOf(1L), "maxMs", Long.valueOf(1L))));
        view.put("byTool", Arrays.asList(call("tool", "t1", "count", Integer.valueOf(1),
                "failed", Integer.valueOf(0), "avgMs", Long.valueOf(1L), "maxMs", Long.valueOf(1L))));
        view.put("byHour", Arrays.asList(call("hour", Long.valueOf(1_700_000_000_000L), "count", Integer.valueOf(1),
                "failed", Integer.valueOf(0), "avgMs", Long.valueOf(1L), "maxMs", Long.valueOf(1L))));

        String[] lines = McpCallCsv.renderSummary(view).substring(1).split("\r\n");
        assertTrue(lines[1].startsWith("byKey,"));
        assertTrue(lines[2].startsWith("byTool,"));
        assertTrue(lines[3].startsWith("byHour,"));
        assertEquals(3, McpCallCsv.summaryRowCount(view));
    }

    @Test
    void toleratesNonMapRowsWithoutBlowingUp() {
        // 存储实现若返回了非 Map（宿主自定义实现），导出不该 500——顶多少一行。
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        List<Object> rows = new ArrayList<Object>();
        rows.add("not-a-map");
        view.put("calls", rows);
        String csv = McpCallCsv.render(view);
        assertEquals(1, csv.substring(1).split("\r\n").length, "非法行被跳过，只剩表头");
    }

    @Test
    void neutralizesExcelFormulaCells() {
        Map<String, Object> row = call("requestId", "=CMD|' /C calc'!A1",
                "keyName", "+1+1", "keyId", "-2+3", "method", "@SUM(1,2)",
                "tool", "\tTEXT", "ok", "\rFORMULA");
        String csv = McpCallCsv.render(view(row));
        assertTrue(csv.contains("'=CMD|"));
        assertTrue(csv.contains("'+1+1"));
        assertTrue(csv.contains("'-2+3"));
        assertTrue(csv.contains("'@SUM"));
        assertTrue(csv.contains("'\tTEXT"));
        assertTrue(csv.contains("'\rFORMULA"));
    }
}

package io.github.dengmeiluan.infra.mcp.audit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把调用留档渲染成 CSV（运维导出用）。
 *
 * <p><b>为什么后端渲染，而不是前端拼</b>：面板一次只加载窗口内的留档（后端 limit 默认 500、
 * 上限 2000），前端拼 CSV 只能导出「已加载的那部分」——而导出的常见用途正是「把完整的
 * 一段时间的账交给别人」。后端渲染可以复用同一套权限与夹取规则，导出的范围与面板口径一致，
 * 并且**在响应头里如实标注实际条数**（{@code X-MCP-Export-Rows}）。
 *
 * <h3>三个刻意的选择</h3>
 * <ol>
 *   <li><b>带 UTF-8 BOM</b>：不带 BOM 的 UTF-8 CSV 在 Excel 里中文会变乱码，
 *       而「导出的人用 Excel 打开」是压倒性常见路径。</li>
 *   <li><b>时间用 ISO-8601 UTC</b>：跨时区交给阅读方换算，不在服务端猜读者时区。</li>
 *   <li><b>字段一律按需加引号</b>：UA 里带逗号、origin 里带引号都会瞬间把列错开——
 *       CSV 注入这个坑比看起来常见。</li>
 * </ol>
 *
 * <p>纯函数、无 Spring 依赖，便于逐字断言。
 */
public final class McpCallCsv {

    /** 列顺序固定：改动等于改变对外口径，导出方的解析脚本会断。 */
    private static final String[] COLUMNS = {
        "at", "requestId", "keyName", "keyId", "method", "tool", "ok", "ms",
        "transport", "ip", "remoteIp", "ua", "http", "origin",
    };

    private McpCallCsv() {
    }

    /** 渲染成 CSV 文本（含 BOM）。{@code view} 是 {@code McpKeyService#calls} 的返回体。 */
    public static String render(Map<String, Object> view) {
        StringBuilder out = new StringBuilder();
        out.append('\uFEFF');
        out.append(String.join(",", COLUMNS)).append("\r\n");
        Object rows = view == null ? null : view.get("calls");
        if (!(rows instanceof List)) {
            return out.toString();
        }
        for (Object row : (List<?>) rows) {
            if (!(row instanceof Map)) {
                continue;
            }
            Map<?, ?> call = (Map<?, ?>) row;
            for (int i = 0; i < COLUMNS.length; i += 1) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(escape(value(call.get(COLUMNS[i]), COLUMNS[i])));
            }
            out.append("\r\n");
        }
        return out.toString();
    }

    /** 行数（不含表头）：响应头 X-MCP-Export-Rows 用。 */
    public static int rowCount(Map<String, Object> view) {
        Object rows = view == null ? null : view.get("calls");
        return rows instanceof List ? ((List<?>) rows).size() : 0;
    }

    /**
     * 渲染**汇总** CSV（按 key 与按工具两段，各自带 group 列）。
     *
     * <p><b>为什么不把汇总塞进明细 CSV 的开头</b>：CSV 没有「注释行」这个概念，
     * 前言会变成一行数据，让 Excel/pandas 的列全部错位——解析器不会报错，只会算错。
     * 所以汇总单独一个文件，两段用 {@code group} 列区分（{@code byKey} / {@code byTool}），
     * 表头与明细一样是单行、机器可读。
     */
    public static String renderSummary(Map<String, Object> view) {
        StringBuilder out = new StringBuilder();
        out.append('\uFEFF');
        out.append("group,name,count,failed,avgMs,maxMs\r\n");
        appendGroup(out, "byKey", view == null ? null : view.get("byKey"), "keyName", "keyId");
        appendGroup(out, "byTool", view == null ? null : view.get("byTool"), "tool", "tool");
        // 小时段的 name 是 epoch 毫秒，直接印出来没人能读——先转成 ISO-8601 UTC 整点
        appendGroup(out, "byHour", hoursOf(view), "hourText", "hourText");
        return out.toString();
    }

    /** 汇总 CSV 的数据行数（不含表头）：响应头用。 */
    public static int summaryRowCount(Map<String, Object> view) {
        int total = 0;
        Object byKey = view == null ? null : view.get("byKey");
        Object byTool = view == null ? null : view.get("byTool");
        Object byHour = view == null ? null : view.get("byHour");
        if (byKey instanceof List) {
            total += ((List<?>) byKey).size();
        }
        if (byTool instanceof List) {
            total += ((List<?>) byTool).size();
        }
        if (byHour instanceof List) {
            total += ((List<?>) byHour).size();
        }
        return total;
    }

    /**
     * 把 {@code byHour} 的 epoch 毫秒转成 ISO-8601 UTC 整点字符串。
     *
     * <p>为什么在导出层转：CSV 是给人看也给脚本读的，`1700000000000` 这种数字
     * 在读的人眼里是噪声；而 `2023-11-14T22:00Z` 既能读也能被脚本解析。
     * 面板里显示的是 `HH:mm`（本地化阅读），导出用完整 ISO —— 归档文件必须自解释。
     */
    private static List<Map<String, Object>> hoursOf(Map<String, Object> view) {
        Object rows = view == null ? null : view.get("byHour");
        if (!(rows instanceof List)) {
            return null;
        }
        List<Map<String, Object>> out = new java.util.ArrayList<Map<String, Object>>();
        for (Object row : (List<?>) rows) {
            if (!(row instanceof Map)) {
                continue;
            }
            Map<?, ?> entry = (Map<?, ?>) row;
            Object hour = entry.get("hour");
            Map<String, Object> copy = new LinkedHashMap<String, Object>();
            if (hour instanceof Number) {
                copy.put("hourText", java.time.Instant.ofEpochMilli(((Number) hour).longValue()).toString());
            } else if (hour != null) {
                copy.put("hourText", String.valueOf(hour));
            }
            copy.put("count", entry.get("count"));
            copy.put("failed", entry.get("failed"));
            copy.put("avgMs", entry.get("avgMs"));
            copy.put("maxMs", entry.get("maxMs"));
            out.add(copy);
        }
        return out;
    }

    private static void appendGroup(StringBuilder out, String group, Object rows, String nameField, String fallbackField) {
        if (!(rows instanceof List)) {
            return;
        }
        for (Object row : (List<?>) rows) {
            if (!(row instanceof Map)) {
                continue;
            }
            Map<?, ?> entry = (Map<?, ?>) row;
            Object name = entry.get(nameField);
            if (name == null) {
                name = entry.get(fallbackField);
            }
            out.append(group).append(',')
                    .append(escape(name == null ? "" : String.valueOf(name))).append(',')
                    .append(escape(String.valueOf(entry.get("count")))).append(',')
                    .append(escape(String.valueOf(entry.get("failed")))).append(',')
                    .append(escape(String.valueOf(entry.get("avgMs")))).append(',')
                    .append(escape(String.valueOf(entry.get("maxMs"))))
                    .append("\r\n");
        }
    }

    private static String value(Object raw, String column) {
        if (raw == null) {
            return "";
        }
        if ("at".equals(column) && raw instanceof Number) {
            // 时间列单独走 ISO-8601 UTC：机器可读，且不猜读者时区
            return java.time.Instant.ofEpochMilli(((Number) raw).longValue()).toString();
        }
        return String.valueOf(raw);
    }

    /**
     * CSV 字段转义：含逗号 / 引号 / 换行时整体加引号，内部引号翻倍。
     *
     * <p>不加这一步，UA 里的逗号会把后面的列整体右移一格——导出的账就错位了，
     * 而错位的账比没有账更危险。
     */
    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        boolean needsQuote = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        if (!needsQuote) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}

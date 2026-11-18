package io.github.dengmeiluan.infra.mcp.audit;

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

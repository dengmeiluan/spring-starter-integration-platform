package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 同步响应防撑爆护栏（默认硬顶 128 KB）。
 *
 * <p>当工具返回体超过 {@code maxBytes} 时，优先按明细数组键（{@code records/items/matches/connections/
 * configs/locations/rows/groups/calls}）二分裁剪尾部并写入机器可读的 {@code meta.truncated=true}、
 * {@code meta.returned}、{@code meta.total} 与 {@code meta.nextHint}，绝不把 LLM 上下文窗口打爆。</p>
 */
public final class McpPayloadGuard {

    public static final int DEFAULT_MAX_SYNC_BYTES = 131_072; // 128 KB

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> TRUNCATABLE_LIST_KEYS = Arrays.asList(
            "records", "items", "matches", "connections", "configs", "locations",
            "rows", "groups", "calls", "tables", "columns", "topics", "consumers");
    private static final List<String> TRUNCATABLE_TEXT_KEYS = Arrays.asList(
            "content", "ddl", "ddlDiff", "mapping", "raw", "configText");

    private McpPayloadGuard() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> guard(Map<String, Object> envelope, int maxBytes) {
        if (envelope == null) {
            return new LinkedHashMap<String, Object>();
        }
        int limit = Math.max(4_096, maxBytes);
        if (encodedBytes(envelope) <= limit) {
            return envelope;
        }

        Map<String, Object> copy = deepCopyMap(envelope);
        Object dataObj = copy.get("data");
        if (!(dataObj instanceof Map)) {
            return copy;
        }
        Map<String, Object> data = (Map<String, Object>) dataObj;
        Map<String, Object> meta = ensureMeta(copy);

        // 1) 优先截断超大列表字段（保留 summary/total 等聚合元信息）
        for (String listKey : TRUNCATABLE_LIST_KEYS) {
            Object candidate = data.get(listKey);
            if (!(candidate instanceof List)) {
                continue;
            }
            List<?> original = (List<?>) candidate;
            if (original.isEmpty()) {
                continue;
            }
            int total = resolveTotal(data, original.size());
            int lo = 0;
            int hi = original.size();
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                data.put(listKey, new ArrayList<Object>(original.subList(0, mid)));
                meta.put("truncated", Boolean.TRUE);
                meta.put("returned", Integer.valueOf(mid));
                meta.put("total", Integer.valueOf(total));
                meta.put("nextHint", "响应超过 " + (limit / 1024)
                        + " KB 上限已自动截断；请缩小 keyword/environments 或传 compact=true / pageSize=20");
                if (encodedBytes(copy) <= limit) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            data.put(listKey, new ArrayList<Object>(original.subList(0, lo)));
            meta.put("truncated", Boolean.TRUE);
            meta.put("returned", Integer.valueOf(lo));
            meta.put("total", Integer.valueOf(total));
            meta.put("nextHint", "响应超过 " + (limit / 1024)
                    + " KB 上限已自动截断；请缩小 keyword/environments 或传 compact=true / pageSize=20");
            if (encodedBytes(copy) <= limit) {
                return copy;
            }
        }

        // 2) 其次截断超大文本字段（如 512 KB DDL / 10 MB 配置全文）
        for (String textKey : TRUNCATABLE_TEXT_KEYS) {
            Object candidate = data.get(textKey);
            if (!(candidate instanceof String)) {
                continue;
            }
            String text = (String) candidate;
            int maxChars = Math.max(2_048, (limit / 2) - 1024);
            if (text.length() > maxChars) {
                data.put(textKey, text.substring(0, maxChars) + "\n…(truncated by 128KB payload guard)");
                meta.put("truncated", Boolean.TRUE);
                meta.put("nextHint", "超大文本字段已按 " + (limit / 1024)
                        + " KB 护栏截断；如需精简请传 includeDdl=false 或缩小范围");
                if (encodedBytes(copy) <= limit) {
                    return copy;
                }
            }
        }

        // 3) 兜底：若仍超限则仅保留摘要与截断提示
        if (encodedBytes(copy) > limit) {
            Map<String, Object> slimData = new LinkedHashMap<String, Object>();
            if (data.containsKey("summary")) {
                slimData.put("summary", data.get("summary"));
            }
            slimData.put("omittedKeys", new ArrayList<String>(data.keySet()));
            copy.put("data", slimData);
            meta.put("truncated", Boolean.TRUE);
            meta.put("nextHint", "返回体超过 " + (limit / 1024) + " KB 上限，已压缩为摘要；请缩小筛选条件重试");
        }
        return copy;
    }

    private static int resolveTotal(Map<String, Object> data, int listSize) {
        Object totalObj = data.get("total");
        if (totalObj instanceof Number) {
            return Math.max(listSize, ((Number) totalObj).intValue());
        }
        return listSize;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ensureMeta(Map<String, Object> envelope) {
        Object m = envelope.get("meta");
        if (m instanceof Map) {
            return (Map<String, Object>) m;
        }
        Map<String, Object> created = new LinkedHashMap<String, Object>();
        envelope.put("meta", created);
        return created;
    }

    private static int encodedBytes(Object obj) {
        try {
            return MAPPER.writeValueAsBytes(obj).length;
        } catch (Exception ex) {
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyMap(Map<String, Object> src) {
        try {
            return MAPPER.convertValue(src, LinkedHashMap.class);
        } catch (Exception ex) {
            return new LinkedHashMap<String, Object>(src);
        }
    }
}

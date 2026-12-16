package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MCP 同步响应防撑爆护栏（默认硬顶 128 KB）。 */
public final class McpPayloadGuard {

    public static final int DEFAULT_MAX_SYNC_BYTES = 131_072;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    private static final List<String> TRUNCATABLE_LIST_KEYS = Arrays.asList(
            "records", "items", "matches", "connections", "configs", "locations",
            "rows", "groups", "calls", "tables", "columns", "topics", "consumers",
            "entries", "sources", "findings", "candidates", "configurations", "resources",
            "scans", "edges", "topStale", "drifts", "impactedServices", "topIssues", "hypotheses", "nextCalls");
    private static final List<String> TRUNCATABLE_TEXT_KEYS = Arrays.asList(
            "content", "ddl", "ddlDiff", "mapping", "raw", "configText");
    private static final String LIST_HINT_SUFFIX = " KB 上限已自动截断；请缩小 keyword/environments"
            + " 或传 compact=true / pageSize=20";
    private static final String TEXT_HINT_SUFFIX = " KB 护栏截断；如需精简请传 includeDdl=false"
            + " 或缩小范围";
    private static final String TEXT_MARKER = "\n…(truncated by 128KB payload guard)";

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

        Map<String, Object> copy = new LinkedHashMap<String, Object>(envelope);
        Object dataValue = envelope.get("data");
        if (!(dataValue instanceof Map)) {
            return compactFallback(copy, Collections.emptyMap(), limit);
        }
        Map<String, Object> data = copyStringKeyedMap((Map<?, ?>) dataValue);
        copy.put("data", data);
        Map<String, Object> meta = envelope.get("meta") instanceof Map
                ? copyStringKeyedMap((Map<?, ?>) envelope.get("meta"))
                : new LinkedHashMap<String, Object>();
        copy.put("meta", meta);

        // 深拷贝和精确 JSON 编码只发生在超限响应上，裁剪阶段只估算字段预算。
        for (String listKey : TRUNCATABLE_LIST_KEYS) {
            Object candidate = data.get(listKey);
            if (!(candidate instanceof List) || ((List<?>) candidate).isEmpty()) {
                continue;
            }
            List<?> original = (List<?>) candidate;
            int total = resolveTotal(data, original.size());
            Map<String, Object> previousMeta = new LinkedHashMap<String, Object>(meta);
            meta.put("truncated", Boolean.TRUE);
            meta.put("total", Integer.valueOf(total));
            meta.put("returned", Integer.valueOf(original.size()));
            meta.put("nextHint", "响应超过 " + (limit / 1024) + LIST_HINT_SUFFIX);
            Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
            Object actionName = envelope.get("action");
            if (actionName instanceof String && !((String) actionName).trim().isEmpty()) {
                nextArgs.put("action", actionName);
            }
            nextArgs.put("compact", Boolean.TRUE);
            nextArgs.put("pageSize", Integer.valueOf(20));
            Map<String, Object> nextCall = new LinkedHashMap<String, Object>();
            nextCall.put("arguments", nextArgs);
            nextCall.put("reason", "响应触发 128KB 预算护栏，请传 compact=true / pageSize=20 或缩小 keyword/environments 后重试");
            meta.put("nextCall", nextCall);
            data.put(listKey, new ArrayList<Object>());
            long available = Math.max(0L, limit - estimateJsonBytes(copy));
            List<Object> retained = new ArrayList<Object>();
            long retainedBytes = 0L;
            for (Object item : original) {
                long itemBytes = estimateJsonBytes(item) + (retained.isEmpty() ? 0L : 1L);
                if (itemBytes > available - retainedBytes) {
                    break;
                }
                retained.add(item);
                retainedBytes += itemBytes;
            }
            data.put(listKey, retained);
            if (retained.size() < original.size()) {
                meta.put("returned", Integer.valueOf(retained.size()));
            } else {
                data.put(listKey, candidate);
                meta.clear();
                meta.putAll(previousMeta);
            }
        }

        for (String textKey : TRUNCATABLE_TEXT_KEYS) {
            Object candidate = data.get(textKey);
            if (!(candidate instanceof String)) {
                continue;
            }
            String text = (String) candidate;
            Map<String, Object> previousMeta = new LinkedHashMap<String, Object>(meta);
            meta.put("truncated", Boolean.TRUE);
            meta.put("nextHint", "超大文本字段已按 " + (limit / 1024) + TEXT_HINT_SUFFIX);
            data.put(textKey, "");
            long fixedBytes = estimateJsonBytes(copy);
            long replacementBudget = Math.max(0L, limit - fixedBytes + estimateJsonBytes(""));
            String suffix = TEXT_MARKER;
            long suffixBytes = estimateJsonBytes(suffix) - estimateJsonBytes("");
            int prefixLength = prefixLengthWithinJsonBudget(text,
                    Math.max(0L, replacementBudget - suffixBytes));
            data.put(textKey, text.substring(0, prefixLength) + suffix);
            if (prefixLength < text.length()) {
                continue;
            } else {
                data.put(textKey, text);
                meta.clear();
                meta.putAll(previousMeta);
            }
        }

        if (encodedBytes(copy) > limit && data.get("dependencies") instanceof Map) {
            Map<String, Object> deps = copyStringKeyedMap((Map<?, ?>) data.get("dependencies"));
            data.put("dependencies", deps);
            for (String nestedKey : Arrays.asList("configurations", "connections", "resources", "scans", "services")) {
                if (encodedBytes(copy) <= limit) {
                    break;
                }
                Object nested = deps.get(nestedKey);
                if (!(nested instanceof List) || ((List<?>) nested).isEmpty()) {
                    continue;
                }
                List<?> original = (List<?>) nested;
                meta.put("truncated", Boolean.TRUE);
                meta.put("nextHint", "诊断明细超过 " + (limit / 1024) + " KB 上限已按需裁剪，请传 depth=summary 或缩小 environment");
                deps.put(nestedKey, new ArrayList<Object>());
                long available = Math.max(0L, limit - estimateJsonBytes(copy));
                List<Object> retained = new ArrayList<Object>();
                long retainedBytes = 0L;
                for (Object item : original) {
                    long itemBytes = estimateJsonBytes(item) + (retained.isEmpty() ? 0L : 1L);
                    if (itemBytes > available - retainedBytes) {
                        break;
                    }
                    retained.add(item);
                    retainedBytes += itemBytes;
                }
                deps.put(nestedKey, retained);
            }
        }

        if (encodedBytes(copy) <= limit) {
            return copy;
        }
        return compactFallback(copy, data, limit);
    }

    private static int resolveTotal(Map<String, Object> data, int listSize) {
        Object totalValue = data.get("total");
        if (totalValue instanceof Number) {
            return Math.max(listSize, ((Number) totalValue).intValue());
        }
        return listSize;
    }

    private static Map<String, Object> copyStringKeyedMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() != null) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    private static Map<String, Object> compactFallback(Map<String, Object> envelope,
                                                       Map<String, Object> data, int limit) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        copyScalar(envelope, result, "action");
        copyScalar(envelope, result, "ok");
        copyScalar(envelope, result, "async");

        Map<String, Object> summaryData = new LinkedHashMap<String, Object>();
        Object summary = data.get("summary");
        if (summary instanceof Map) {
            Map<?, ?> summaryMap = (Map<?, ?>) summary;
            int count = 0;
            for (Map.Entry<?, ?> entry : summaryMap.entrySet()) {
                if (entry.getKey() != null && isScalar(entry.getValue()) && count < 6) {
                    summaryData.put(safeText(String.valueOf(entry.getKey()), 24),
                            safeScalar(entry.getValue(), 48));
                    count++;
                }
            }
        } else if (isScalar(summary)) {
            summaryData.put("summary", safeScalar(summary, 512));
        }

        List<String> omittedKeys = new ArrayList<String>();
        for (String key : data.keySet()) {
            if (omittedKeys.size() == 8) {
                break;
            }
            omittedKeys.add(safeText(key, 24));
        }
        summaryData.put("omittedKeys", omittedKeys);
        result.put("data", summaryData);

        Map<String, Object> meta = new LinkedHashMap<String, Object>();
        meta.put("truncated", Boolean.TRUE);
        meta.put("nextHint", "响应超过 " + (limit / 1024)
                + " KB 上限，已压缩为摘要；请缩小筛选条件重试");
        result.put("meta", meta);
        return result;
    }

    private static void copyScalar(Map<String, Object> source, Map<String, Object> target, String key) {
        Object value = source.get(key);
        if (isScalar(value)) {
            target.put(key, safeScalar(value, 128));
        }
    }

    private static boolean isScalar(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private static Object safeScalar(Object value, int maxChars) {
        if (value instanceof String) {
            return safeText((String) value, maxChars);
        }
        if (value instanceof Number && String.valueOf(value).length() > maxChars) {
            return safeText(String.valueOf(value), maxChars);
        }
        return value;
    }

    private static String safeText(String value, int maxChars) {
        StringBuilder safe = new StringBuilder(Math.min(value.length(), maxChars));
        for (int i = 0; i < value.length() && safe.length() < maxChars; i++) {
            char current = value.charAt(i);
            if (current < 0x20 || current == 0x7F) {
                safe.append(' ');
            } else {
                safe.append(current);
            }
        }
        return safe.toString();
    }

    private static int prefixLengthWithinJsonBudget(String value, long byteBudget) {
        long used = 0L;
        int end = 0;
        while (end < value.length()) {
            char current = value.charAt(end);
            int charBytes;
            int chars = 1;
            if (current == '"' || current == '\\' || current == '\b' || current == '\t'
                    || current == '\n' || current == '\f' || current == '\r') {
                charBytes = 2;
            } else if (current < 0x20) {
                charBytes = 6;
            } else if (Character.isHighSurrogate(current) && end + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(end + 1))) {
                charBytes = 4;
                chars = 2;
            } else if (Character.isSurrogate(current)) {
                charBytes = 1;
            } else if (current <= 0x7F) {
                charBytes = 1;
            } else if (current <= 0x7FF) {
                charBytes = 2;
            } else {
                charBytes = 3;
            }
            if (used + charBytes > byteBudget) {
                break;
            }
            used += charBytes;
            end += chars;
        }
        return end;
    }

    private static int encodedBytes(Object value) {
        try {
            return MAPPER.writeValueAsBytes(value).length;
        } catch (Exception ex) {
            return Integer.MAX_VALUE;
        }
    }

    private static long estimateJsonBytes(Object value) {
        if (value == null) {
            return 4L;
        }
        if (value instanceof String) {
            String text = (String) value;
            long bytes = 2L;
            for (int i = 0; i < text.length(); i++) {
                char current = text.charAt(i);
                if (current == '"' || current == '\\' || current == '\b' || current == '\t'
                        || current == '\n' || current == '\f' || current == '\r') {
                    bytes += 2L;
                } else if (current < 0x20) {
                    bytes += 6L;
                } else if (Character.isHighSurrogate(current) && i + 1 < text.length()
                        && Character.isLowSurrogate(text.charAt(i + 1))) {
                    bytes += 4L;
                    i++;
                } else if (Character.isSurrogate(current)) {
                    bytes += 1L;
                } else if (current <= 0x7F) {
                    bytes++;
                } else if (current <= 0x7FF) {
                    bytes += 2L;
                } else {
                    bytes += 3L;
                }
            }
            return bytes;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value).length();
        }
        if (value instanceof Map) {
            long bytes = 2L;
            boolean first = true;
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                bytes += first ? 0L : 1L;
                bytes += estimateJsonBytes(String.valueOf(entry.getKey())) + 1L
                        + estimateJsonBytes(entry.getValue());
                first = false;
            }
            return bytes;
        }
        if (value instanceof Iterable) {
            long bytes = 2L;
            boolean first = true;
            for (Object item : (Iterable<?>) value) {
                bytes += first ? 0L : 1L;
                bytes += estimateJsonBytes(item);
                first = false;
            }
            return bytes;
        }
        if (value.getClass().isArray()) {
            long bytes = 2L;
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                bytes += (i == 0 ? 0L : 1L) + estimateJsonBytes(Array.get(value, i));
            }
            return bytes;
        }
        return estimateJsonBytes(String.valueOf(value)) + 64L;
    }
}

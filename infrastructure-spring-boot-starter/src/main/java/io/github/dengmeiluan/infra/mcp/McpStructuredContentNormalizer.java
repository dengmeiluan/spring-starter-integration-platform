package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP v2 {@code structuredContent} 规范化器（根治 {@code MCP_INVALID_RESULT}）。
 *
 * <p>核心职责：
 * <ol>
 *   <li>把任意工具原始结果对象转为纯 JSON 兼容 Map/List 并<b>递归剥离所有值为 null 的可选键</b>，
 *       彻底消灭「JSON Schema 声明 integer/string 却序列化出 null」的协议违约；</li>
 *   <li>统一包裹为严格 Draft 2020-12 信封 {@code { action, ok: true, async?, data, meta? }}。</li>
 * </ol>
 */
public final class McpStructuredContentNormalizer {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private McpStructuredContentNormalizer() {
    }

    /** 组装标准成功信封并递归剥离全部 null 键。 */
    public static Map<String, Object> wrapSuccess(String action, Object rawData, Map<String, Object> rawMeta) {
        return wrapSuccess(action, rawData, rawMeta, false);
    }

    /** 组装标准成功信封（含异步任务受理标记 {@code async=true}）。 */
    public static Map<String, Object> wrapSuccess(String action, Object rawData,
                                                  Map<String, Object> rawMeta, boolean asyncAccepted) {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("action", action == null ? "" : action);
        envelope.put("ok", Boolean.TRUE);
        if (asyncAccepted) {
            envelope.put("async", Boolean.TRUE);
        }
        Map<String, Object> normalizedData = toNormalizedObject(rawData);
        envelope.put("data", normalizedData);
        if (rawMeta != null && !rawMeta.isEmpty()) {
            Map<String, Object> cleanMeta = stripNullsMap(rawMeta);
            if (!cleanMeta.isEmpty()) {
                envelope.put("meta", cleanMeta);
            }
        }
        return envelope;
    }

    /** 组装可恢复业务错误结构（供 MCP {@code isError: true} 文本通道返回给 AI 自愈纠偏）。 */
    public static Map<String, Object> buildRecoverableError(String action,
                                                            String errorCode,
                                                            String message,
                                                            String hint,
                                                            List<String> validValues,
                                                            List<?> candidates,
                                                            Map<String, Object> nextCall) {
        Map<String, Object> err = new LinkedHashMap<String, Object>();
        err.put("action", action == null ? "" : action);
        err.put("ok", Boolean.FALSE);
        err.put("errorCode", errorCode == null ? "INVALID_ARGUMENT" : errorCode);
        err.put("message", message == null ? "Request failed" : message);
        err.put("hint", hint == null ? "检查参数与当前 Key 的授权范围后重试" : hint);
        if (validValues != null && !validValues.isEmpty()) {
            err.put("validValues", validValues);
        }
        if (candidates != null && !candidates.isEmpty()) {
            err.put("candidates", stripNullsValue(candidates));
        }
        if (nextCall != null && !nextCall.isEmpty()) {
            err.put("nextCall", stripNullsMap(nextCall));
        }
        return err;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> toNormalizedObject(Object rawData) {
        if (rawData == null) {
            return new LinkedHashMap<String, Object>();
        }
        Object converted = rawData;
        if (!(rawData instanceof Map)) {
            if (rawData instanceof List) {
                Map<String, Object> wrapped = new LinkedHashMap<String, Object>();
                wrapped.put("items", rawData);
                wrapped.put("count", Integer.valueOf(((List<?>) rawData).size()));
                converted = wrapped;
            } else if (rawData instanceof String || rawData instanceof Number || rawData instanceof Boolean) {
                Map<String, Object> wrapped = new LinkedHashMap<String, Object>();
                wrapped.put("value", rawData);
                converted = wrapped;
            } else {
                try {
                    converted = MAPPER.convertValue(rawData, Map.class);
                } catch (IllegalArgumentException ex) {
                    Map<String, Object> wrapped = new LinkedHashMap<String, Object>();
                    wrapped.put("value", String.valueOf(rawData));
                    converted = wrapped;
                }
            }
        }
        return stripNullsMap((Map<?, ?>) converted);
    }

    public static Map<String, Object> stripNullsMap(Map<?, ?> source) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (source == null) {
            return out;
        }
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            Object cleaned = stripNullsValue(entry.getValue());
            if (cleaned != null) {
                out.put(String.valueOf(entry.getKey()), cleaned);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Object stripNullsValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map) {
            return stripNullsMap((Map<?, ?>) value);
        }
        if (value instanceof List) {
            List<?> src = (List<?>) value;
            List<Object> out = new ArrayList<Object>(src.size());
            for (Object item : src) {
                if (item != null) {
                    out.add(stripNullsValue(item));
                }
            }
            return out;
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        try {
            Object converted = MAPPER.convertValue(value, Object.class);
            if (converted instanceof Map) {
                return stripNullsMap((Map<?, ?>) converted);
            }
            if (converted instanceof List) {
                return stripNullsValue(converted);
            }
            return converted;
        } catch (IllegalArgumentException ex) {
            return String.valueOf(value);
        }
    }
}

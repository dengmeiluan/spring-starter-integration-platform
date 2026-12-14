package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.spi.InfrastructureCache;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP「异步续传」任务表（可观测进度 + 幂等续传 + 跨实例列表/取消 + ownerKeyId 严格隔离）。
 *
 * <h3>生命周期</h3>
 * <pre>RUNNING（可经 reportProgress 上报 phase/progressPct/processed/total/partialResult/resumeCursor）
 *      → SUCCEEDED（存结果，跨实例 JSON 落 Redis，超 512 KB 保留结构化 preview + totalBytes + hint）
 *      → FAILED   （存错误码/可行动文案/reasonCode/retryAfterMs）
 *      → CANCELLED（客户端本地或跨实例取消、或 3 分钟硬断）</pre>
 *
 * <h3>安全隔离（P0）</h3>
 * 每个任务绑定创建方 {@code ownerKeyId}（store key 取 {@code keyId}，yml bootstrap key 取
 * {@code config:<name>}）。{@code tasks/get}、{@code tasks/cancel} 与 {@code tasks/list}
 * 均严格校验 {@code ownerKeyId}，不匹配一律按不存在处理（零存在性侧信道，且不得删除他人任务）。
 */
public final class McpTaskStore {

    /** 结果保留时长：取走前最多留 10 分钟（够客户端轮询与网络重试幂等读取）。 */
    static final long RESULT_TTL_MS = 10 * 60 * 1000L;
    /** 进程内任务表上限：防内存无限增长。 */
    static final int MAX_TASKS = 256;
    /** 跨实例 Redis 序列化的单任务结果体积硬上限：512 KB。 */
    static final int MAX_SERIALIZED_RESULT_BYTES = 512 * 1024;
    /** 跨实例每属主任务 ID 索引上限（防 Redis 索引键无限增长）。 */
    static final int MAX_OWNER_INDEX_SIZE = 64;
    /** 单任务 partialResult 体积上限：32 KB。 */
    static final int MAX_PARTIAL_RESULT_BYTES = 32 * 1024;
    /** 大结果截断时结构化 preview 的字符串/集合界限。 */
    private static final int MAX_PREVIEW_SAMPLE_ITEMS = 5;
    private static final int MAX_PREVIEW_MAP_KEYS = 20;
    private static final int MAX_PREVIEW_STRING_CHARS = 512;
    private static final int MAX_PREVIEW_FALLBACK_CHARS = 4096;

    /** 任务状态（wire 名与 MCP 习惯一致）。 */
    enum Status { RUNNING, SUCCEEDED, FAILED, CANCELLED }

    /**
     * 线程级活跃任务进度接收器：支持「2s 软预算内缓冲、超 2s 升级后直写 Task + Redis」
     * 以及跨实例取消标志实时探知。
     */
    interface ProgressSink {
        void onProgress(String phase, long processed, long total, String resumeCursor, Object partialResult);

        boolean isCancelRequested();
    }

    private static final ThreadLocal<ProgressSink> ACTIVE_SINK = new ThreadLocal<ProgressSink>();

    /** 绑定当前线程的进度接收器，返回先前绑定（调用方须在 finally 中 restoreActive）。 */
    static ProgressSink enterActive(ProgressSink sink) {
        ProgressSink previous = ACTIVE_SINK.get();
        if (sink == null) {
            ACTIVE_SINK.remove();
        } else {
            ACTIVE_SINK.set(sink);
        }
        return previous;
    }

    /** 恢复当前线程的进度接收器。 */
    static void restoreActive(ProgressSink previous) {
        if (previous == null) {
            ACTIVE_SINK.remove();
        } else {
            ACTIVE_SINK.set(previous);
        }
    }

    /** 便捷绑定单个持久化 Task 到当前线程（单测或已升级后台任务使用）。 */
    static ProgressSink bindTask(final McpTaskStore store, final Task task) {
        return enterActive(new ProgressSink() {
            @Override
            public void onProgress(String phase, long processed, long total,
                                   String resumeCursor, Object partialResult) {
                if (store != null && task != null) {
                    store.updateProgress(task, phase, processed, total, resumeCursor, partialResult);
                }
            }

            @Override
            public boolean isCancelRequested() {
                if (task == null) {
                    return false;
                }
                if (task.cancelRequested || task.status == Status.CANCELLED) {
                    return true;
                }
                return store != null && store.isCancelFlagged(task.taskId);
            }
        });
    }

    /**
     * 供长耗时工具动作上报实时进度、断点游标与有界部分结果。
     *
     * <p>若检测到本地或跨实例取消标志，立即同步取消当前 {@link InfrastructureCancelContext}
     * 并抛出 {@link CancellationException}，让远端工作线程立刻停止。</p>
     */
    public static void reportProgress(String phase, long processed, long total,
                               String resumeCursor, Object partialResult) {
        ProgressSink sink = ACTIVE_SINK.get();
        if (sink != null) {
            if (sink.isCancelRequested()) {
                InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.current();
                if (token != null) {
                    token.cancel("mcp-remote-tasks-cancel");
                }
                throw new CancellationException("mcp task cancel requested");
            }
            sink.onProgress(phase, processed, total, resumeCursor, partialResult);
            if (sink.isCancelRequested()) {
                InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.current();
                if (token != null) {
                    token.cancel("mcp-remote-tasks-cancel");
                }
                throw new CancellationException("mcp task cancel requested");
            }
        }
        InfrastructureCancelContext.checkCancelled();
    }

    /** 检查当前执行线程是否已被本地或跨实例取消。 */
    static boolean isCurrentTaskCancelled() {
        if (InfrastructureCancelContext.isCancelled()) {
            return true;
        }
        ProgressSink sink = ACTIVE_SINK.get();
        return sink != null && sink.isCancelRequested();
    }

    /** 单个任务快照。 */
    static final class Task {
        final String taskId;
        final String ownerKeyId;
        final String label;
        final Instant createdAt;
        volatile Status status = Status.RUNNING;
        volatile Instant finishedAt;
        volatile Instant updatedAt;
        /** 实时进度与断点续传元数据。 */
        volatile String phase;
        volatile int progressPct;
        volatile long processed;
        volatile long total;
        volatile Object partialResult;
        volatile String resumeCursor;
        volatile boolean cancelRequested;
        /** 成功结果（原样返回给客户端；超 512 KB 时保留结构化 preview + totalBytes + hint）。 */
        volatile Object result;
        volatile boolean resultTruncated;
        /** 失败/取消的可行动文案（不外泄 JDBC 报文）。 */
        volatile String errorMessage;
        volatile int errorCode;
        volatile String reasonCode;
        volatile long retryAfterMs;

        private Task(String taskId, String ownerKeyId, String label, Instant createdAt) {
            this.taskId = taskId;
            this.ownerKeyId = ownerKeyId;
            this.label = label;
            this.createdAt = createdAt == null ? Instant.now() : createdAt;
            this.updatedAt = this.createdAt;
        }

        String getOwnerKeyId() {
            return ownerKeyId;
        }

        long elapsedMs() {
            Instant end = finishedAt != null ? finishedAt : Instant.now();
            return Math.max(0L, end.toEpochMilli() - createdAt.toEpochMilli());
        }

        Map<String, Object> snapshot() {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("taskId", taskId);
            row.put("label", label);
            row.put("status", status.name());
            row.put("createdAt", createdAt.toString());
            row.put("updatedAt", (updatedAt == null ? createdAt : updatedAt).toString());
            row.put("finishedAt", finishedAt == null ? null : finishedAt.toString());
            row.put("elapsedMs", Long.valueOf(elapsedMs()));
            row.put("phase", phase);
            row.put("progressPct", Integer.valueOf(progressPct));
            row.put("processed", Long.valueOf(processed));
            row.put("total", Long.valueOf(total));
            row.put("cancelRequested", Boolean.valueOf(cancelRequested));
            if (resumeCursor != null) {
                row.put("resumeCursor", resumeCursor);
            }
            if (partialResult != null) {
                row.put("partialResult", partialResult);
            }
            row.put("resultAvailable", Boolean.valueOf(status == Status.SUCCEEDED));
            if (resultTruncated) {
                row.put("resultTruncated", Boolean.TRUE);
            }
            if (errorMessage != null) {
                row.put("error", errorMessage);
                row.put("errorCode", Integer.valueOf(errorCode));
            }
            if (reasonCode != null) {
                row.put("reasonCode", reasonCode);
                row.put("retryAfterMs", Long.valueOf(retryAfterMs));
            }
            return row;
        }
    }

    /** 共享 KV（可空）。非空时任务快照、每属主索引及取消标志同步写入共享缓存，跨实例一致。 */
    private final InfrastructureCache shared;
    private final ObjectMapper objectMapper;
    private final Map<String, Task> tasks = new ConcurrentHashMap<String, Task>();
    private final Object ownerIndexLock = new Object();

    McpTaskStore() {
        this(null, null);
    }

    McpTaskStore(InfrastructureCache shared) {
        this(shared, null);
    }

    McpTaskStore(InfrastructureCache shared, ObjectMapper objectMapper) {
        this.shared = shared;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    boolean hasSharedCache() {
        return shared != null;
    }

    private static String sharedKey(String taskId) {
        return "mcp:task:" + taskId;
    }

    private static String ownerIndexKey(String ownerKeyId) {
        return "mcp:task:owner:" + ownerKeyId;
    }

    private static String cancelKey(String taskId) {
        return "mcp:task:cancel:" + taskId;
    }

    /** 序列化为 JSON（含 ownerKeyId、实时进度、断点游标及 ≤ 512 KB 的真实 result）。 */
    String encode(Task task) {
        Map<String, Object> envelope = new LinkedHashMap<String, Object>();
        envelope.put("taskId", task.taskId);
        envelope.put("ownerKeyId", task.ownerKeyId);
        envelope.put("label", task.label == null ? "" : task.label);
        envelope.put("status", task.status.name());
        envelope.put("createdAt", task.createdAt.toString());
        envelope.put("updatedAt", (task.updatedAt == null ? task.createdAt : task.updatedAt).toString());
        envelope.put("finishedAt", task.finishedAt == null ? null : task.finishedAt.toString());
        envelope.put("phase", task.phase);
        envelope.put("progressPct", Integer.valueOf(task.progressPct));
        envelope.put("processed", Long.valueOf(task.processed));
        envelope.put("total", Long.valueOf(task.total));
        envelope.put("resumeCursor", task.resumeCursor);
        envelope.put("cancelRequested", Boolean.valueOf(task.cancelRequested));
        if (task.partialResult != null) {
            envelope.put("partialResult", boundPartialResult(task.partialResult));
        }
        envelope.put("errorCode", Integer.valueOf(task.errorCode));
        envelope.put("errorMessage", task.errorMessage);
        envelope.put("reasonCode", task.reasonCode);
        envelope.put("retryAfterMs", Long.valueOf(task.retryAfterMs));
        boolean truncated = task.resultTruncated;
        if (task.status == Status.SUCCEEDED && task.result != null) {
            Object boundedResult = boundResultForSerialization(task.result);
            if (boundedResult instanceof BoundedTruncationNotice) {
                BoundedTruncationNotice notice = (BoundedTruncationNotice) boundedResult;
                truncated = true;
                envelope.put("result", notice.payload);
            } else {
                envelope.put("result", boundedResult);
            }
        }
        envelope.put("resultTruncated", Boolean.valueOf(truncated));
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (Exception ex) {
            // 极端情况下结果包含不可序列化对象：落结构化恢复提示而非静默丢失结果
            Map<String, Object> fallback = new LinkedHashMap<String, Object>();
            fallback.put("taskId", task.taskId);
            fallback.put("ownerKeyId", task.ownerKeyId);
            fallback.put("label", task.label == null ? "" : task.label);
            fallback.put("status", task.status.name());
            fallback.put("createdAt", task.createdAt.toString());
            fallback.put("updatedAt", (task.updatedAt == null ? task.createdAt : task.updatedAt).toString());
            fallback.put("finishedAt", task.finishedAt == null ? null : task.finishedAt.toString());
            fallback.put("phase", task.phase);
            fallback.put("progressPct", Integer.valueOf(task.progressPct));
            fallback.put("processed", Long.valueOf(task.processed));
            fallback.put("total", Long.valueOf(task.total));
            fallback.put("resumeCursor", task.resumeCursor);
            fallback.put("cancelRequested", Boolean.valueOf(task.cancelRequested));
            fallback.put("errorCode", Integer.valueOf(task.errorCode));
            fallback.put("errorMessage", task.errorMessage);
            fallback.put("reasonCode", task.reasonCode);
            fallback.put("retryAfterMs", Long.valueOf(task.retryAfterMs));
            fallback.put("resultTruncated", Boolean.TRUE);
            if (task.status == Status.SUCCEEDED) {
                Map<String, Object> notice = new LinkedHashMap<String, Object>();
                notice.put("truncated", Boolean.TRUE);
                notice.put("reasonCode", "RESULT_SERIALIZATION_FAILED");
                notice.put("totalBytes", Integer.valueOf(-1));
                notice.put("preview", safeStringPreview(task.result, 1024));
                notice.put("hint", "请缩小查询范围（减少 pageSize/limit 或增加过滤条件）后重试");
                notice.put("message", "异步任务结果序列化失败，跨实例无法还原，请缩小查询范围后重试");
                fallback.put("result", notice);
            }
            try {
                return objectMapper.writeValueAsString(fallback);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static final class BoundedTruncationNotice {
        final Map<String, Object> payload;

        BoundedTruncationNotice(Map<String, Object> payload) {
            this.payload = payload;
        }
    }

    private Object boundResultForSerialization(Object value) {
        try {
            byte[] serialized = objectMapper.writeValueAsBytes(value);
            if (serialized.length <= MAX_SERIALIZED_RESULT_BYTES) {
                return value;
            }
            Object preview = buildStructuredPreview(value, serialized);
            String hint = "异步任务结果体积（" + serialized.length
                    + " 字节）超过 512 KB 跨实例上限，已保留结构化 preview 摘要；"
                    + "请缩小查询范围（减少 pageSize/limit 或增加过滤条件）后重新查询完整数据";
            Map<String, Object> notice = new LinkedHashMap<String, Object>();
            notice.put("truncated", Boolean.TRUE);
            notice.put("reasonCode", "RESULT_TOO_LARGE");
            notice.put("totalBytes", Integer.valueOf(serialized.length));
            notice.put("actualBytes", Integer.valueOf(serialized.length));
            notice.put("maxBytes", Integer.valueOf(MAX_SERIALIZED_RESULT_BYTES));
            notice.put("preview", preview);
            notice.put("hint", hint);
            notice.put("message", hint);
            return new BoundedTruncationNotice(notice);
        } catch (Exception ex) {
            String hint = "异步任务结果序列化失败（" + ex.getClass().getSimpleName()
                    + "），跨实例无法还原；请缩小查询范围后重试";
            Map<String, Object> notice = new LinkedHashMap<String, Object>();
            notice.put("truncated", Boolean.TRUE);
            notice.put("reasonCode", "RESULT_SERIALIZATION_FAILED");
            notice.put("totalBytes", Integer.valueOf(-1));
            notice.put("preview", safeStringPreview(value, 1024));
            notice.put("hint", hint);
            notice.put("message", hint);
            return new BoundedTruncationNotice(notice);
        }
    }

    /** 为超限大结果构造有界且可读的结构化 preview（≤ ~16 KB），避免黑盒丢失现场。 */
    private Object buildStructuredPreview(Object value, byte[] serializedBytes) {
        if (value instanceof Map) {
            Map<String, Object> preview = new LinkedHashMap<String, Object>();
            Map<?, ?> raw = (Map<?, ?>) value;
            int keys = 0;
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (keys >= MAX_PREVIEW_MAP_KEYS) {
                    preview.put("_omittedKeys", Integer.valueOf(raw.size() - keys));
                    break;
                }
                String k = String.valueOf(entry.getKey());
                preview.put(k, summarizePreviewValue(entry.getValue(), 0));
                keys++;
            }
            return preview;
        }
        if (value instanceof List) {
            List<?> rawList = (List<?>) value;
            Map<String, Object> summary = new LinkedHashMap<String, Object>();
            summary.put("itemCount", Integer.valueOf(rawList.size()));
            List<Object> sample = new ArrayList<Object>();
            int limit = Math.min(rawList.size(), MAX_PREVIEW_SAMPLE_ITEMS);
            for (int i = 0; i < limit; i++) {
                sample.add(summarizePreviewValue(rawList.get(i), 1));
            }
            summary.put("sample", sample);
            return summary;
        }
        String text = new String(serializedBytes, 0,
                Math.min(serializedBytes.length, MAX_PREVIEW_FALLBACK_CHARS), StandardCharsets.UTF_8);
        return text + "…(truncated)";
    }

    private Object summarizePreviewValue(Object val, int depth) {
        if (val == null || val instanceof Number || val instanceof Boolean) {
            return val;
        }
        if (val instanceof String) {
            String s = (String) val;
            return s.length() <= MAX_PREVIEW_STRING_CHARS
                    ? s : s.substring(0, MAX_PREVIEW_STRING_CHARS) + "…(truncated,len=" + s.length() + ")";
        }
        if (depth >= 2) {
            return safeStringPreview(val, 256);
        }
        if (val instanceof List) {
            List<?> list = (List<?>) val;
            Map<String, Object> listSummary = new LinkedHashMap<String, Object>();
            listSummary.put("count", Integer.valueOf(list.size()));
            List<Object> sample = new ArrayList<Object>();
            int limit = Math.min(list.size(), MAX_PREVIEW_SAMPLE_ITEMS);
            for (int i = 0; i < limit; i++) {
                sample.add(summarizePreviewValue(list.get(i), depth + 1));
            }
            listSummary.put("sample", sample);
            return listSummary;
        }
        if (val instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) val;
            Map<String, Object> nested = new LinkedHashMap<String, Object>();
            int count = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (count >= 10) {
                    nested.put("_omittedKeys", Integer.valueOf(map.size() - count));
                    break;
                }
                nested.put(String.valueOf(entry.getKey()), summarizePreviewValue(entry.getValue(), depth + 1));
                count++;
            }
            return nested;
        }
        return safeStringPreview(val, MAX_PREVIEW_STRING_CHARS);
    }

    private Object boundPartialResult(Object partial) {
        if (partial == null) {
            return null;
        }
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(partial);
            if (bytes.length <= MAX_PARTIAL_RESULT_BYTES) {
                return partial;
            }
            Map<String, Object> bounded = new LinkedHashMap<String, Object>();
            bounded.put("truncated", Boolean.TRUE);
            bounded.put("totalBytes", Integer.valueOf(bytes.length));
            bounded.put("preview", buildStructuredPreview(partial, bytes));
            return bounded;
        } catch (Exception ex) {
            return safeStringPreview(partial, 1024);
        }
    }

    private static String safeStringPreview(Object val, int maxChars) {
        if (val == null) {
            return null;
        }
        String text;
        try {
            text = String.valueOf(val);
        } catch (RuntimeException ex) {
            return val.getClass().getSimpleName();
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "…(truncated)";
    }

    /** 从 JSON（及历史竖线格式兜底）复活完整任务快照与结果。 */
    Task decode(String taskId, String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        String trimmed = encoded.trim();
        if (trimmed.startsWith("{")) {
            return decodeJson(taskId, trimmed);
        }
        return decodeLegacyPipe(taskId, encoded);
    }

    private Task decodeJson(String taskId, String json) {
        try {
            Map<String, Object> envelope = objectMapper.readValue(
                    json, new TypeReference<Map<String, Object>>() { });
            if (envelope == null) {
                return null;
            }
            String statusText = asText(envelope.get("status"));
            if (statusText == null) {
                return null;
            }
            Status parsedStatus;
            try {
                parsedStatus = Status.valueOf(statusText);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
            String owner = asText(envelope.get("ownerKeyId"));
            String label = asText(envelope.get("label"));
            Instant created = parseInstant(asText(envelope.get("createdAt")));
            Task task = new Task(taskId, owner, label == null ? "" : label, created);
            task.status = parsedStatus;
            Instant updated = parseInstant(asText(envelope.get("updatedAt")));
            task.updatedAt = updated != null ? updated : task.createdAt;
            task.finishedAt = parseInstant(asText(envelope.get("finishedAt")));
            task.phase = asText(envelope.get("phase"));
            task.progressPct = clampPct(asInt(envelope.get("progressPct"), 0));
            task.processed = asLong(envelope.get("processed"), 0L);
            task.total = asLong(envelope.get("total"), 0L);
            task.resumeCursor = asText(envelope.get("resumeCursor"));
            task.cancelRequested = Boolean.TRUE.equals(envelope.get("cancelRequested"));
            task.partialResult = envelope.get("partialResult");
            task.errorCode = asInt(envelope.get("errorCode"), 0);
            task.errorMessage = asText(envelope.get("errorMessage"));
            task.reasonCode = asText(envelope.get("reasonCode"));
            task.retryAfterMs = asLong(envelope.get("retryAfterMs"), 0L);
            task.resultTruncated = Boolean.TRUE.equals(envelope.get("resultTruncated"));
            task.result = envelope.get("result");
            return task;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Task decodeLegacyPipe(String taskId, String encoded) {
        String[] parts = encoded.split(java.util.regex.Pattern.quote("|"), -1);
        if (parts.length < 6) {
            return null;
        }
        Instant created = parseInstant(parts[2]);
        Task task = new Task(taskId, null, parts[1], created);
        try {
            task.status = Status.valueOf(parts[0]);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        task.finishedAt = parseInstant(parts[3]);
        try {
            task.errorCode = Integer.parseInt(parts[4]);
        } catch (NumberFormatException ignored) {
            task.errorCode = 0;
        }
        task.errorMessage = parts[5].isEmpty() ? null : parts[5];
        return task;
    }

    private static int clampPct(int pct) {
        return Math.max(0, Math.min(100, pct));
    }

    private static int computeProgressPct(long processed, long total, int fallback) {
        if (total <= 0L) {
            return clampPct(fallback);
        }
        long clampedProcessed = Math.max(0L, Math.min(processed, total));
        return clampPct((int) ((clampedProcessed * 100L) / total));
    }

    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int asInt(Object value, int defaultVal) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String && !((String) value).isEmpty()) {
            try {
                return Integer.parseInt((String) value);
            } catch (NumberFormatException ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }

    private static long asLong(Object value, long defaultVal) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value instanceof String && !((String) value).isEmpty()) {
            try {
                return Long.parseLong((String) value);
            } catch (NumberFormatException ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }

    private static Instant parseInstant(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 创建无 owner 兼容任务（仅限单测/内部兼容）。 */
    Task create(String label) {
        return create(label, null);
    }

    /** 创建绑定调用方 {@code ownerKeyId} 的异步任务（仅超过 2s 软预算时懒创建）。 */
    Task create(String label, String ownerKeyId) {
        evictIfNeeded();
        String id = "task-" + UUID.randomUUID().toString().replace("-", "");
        Task task = new Task(id, ownerKeyId, label == null ? "" : label, Instant.now());
        tasks.put(id, task);
        publish(task);
        addToOwnerIndex(ownerKeyId, id);
        return task;
    }

    /** 严格属主校验：ownerKeyId 非空且与任务绑定 ownerKeyId 完全一致。 */
    static boolean isOwnedBy(Task task, String ownerKeyId) {
        return task != null
                && ownerKeyId != null && !ownerKeyId.isEmpty()
                && task.ownerKeyId != null && task.ownerKeyId.equals(ownerKeyId);
    }

    /** 更新运行中任务的进度、断点游标与有界部分结果，并同步共享缓存。 */
    void updateProgress(Task task, String phase, long processed, long total,
                        String resumeCursor, Object partialResult) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        if (phase != null) {
            task.phase = phase;
        }
        task.processed = Math.max(0L, processed);
        task.total = Math.max(0L, total);
        task.progressPct = computeProgressPct(task.processed, task.total, task.progressPct);
        if (resumeCursor != null) {
            task.resumeCursor = resumeCursor;
        }
        if (partialResult != null) {
            task.partialResult = boundPartialResult(partialResult);
        }
        task.updatedAt = Instant.now();
        publish(task);
    }

    /** 检查跨实例 Redis 取消标志；返回取消原因（非空即表示已请求取消）。 */
    String readCancelFlag(String taskId) {
        if (shared == null || taskId == null || taskId.isEmpty()) {
            return null;
        }
        try {
            String reason = shared.get(cancelKey(taskId));
            return (reason == null || reason.isEmpty()) ? null : reason;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 该任务是否已被本地或跨实例标记取消。 */
    boolean isCancelFlagged(String taskId) {
        if (taskId == null || taskId.isEmpty()) {
            return false;
        }
        Task local = tasks.get(taskId);
        if (local != null && (local.cancelRequested || local.status == Status.CANCELLED)) {
            return true;
        }
        return readCancelFlag(taskId) != null;
    }

    /** 内部查询（不校验 owner；仅限带 owner 包装方法或同包单测使用）。 */
    Task get(String taskId) {
        if (taskId == null) {
            return null;
        }
        Task task = tasks.get(taskId);
        if (task == null && shared != null) {
            task = decode(taskId, shared.get(sharedKey(taskId)));
        } else if (task != null && task.status == Status.RUNNING && shared != null) {
            // 若远端实例触发了跨实例取消，本地查询立即收敛到 CANCELLED 态
            String remoteCancel = readCancelFlag(taskId);
            if (remoteCancel != null) {
                task.cancelRequested = true;
                cancel(task, remoteCancel);
            }
        }
        if (task == null) {
            return null;
        }
        if (isExpired(task)) {
            tasks.remove(taskId, task);
            return null;
        }
        return task;
    }

    /** 带属主隔离的幂等只读查询：非本人任务返回 null（零存在性侧信道）；终态保留至 TTL 或显式 consume。 */
    Task getForOwner(String taskId, String ownerKeyId) {
        Task task = get(taskId);
        return isOwnedBy(task, ownerKeyId) ? task : null;
    }

    /**
     * 带属主隔离的显式消费取走（仅 {@code params.consume=true} 时调用）：必须先过属主校验再删除，
     * 绝不允许他人删除本人的结果。非终态（RUNNING）不删除。
     */
    Task takeForOwner(String taskId, String ownerKeyId) {
        Task task = get(taskId);
        if (!isOwnedBy(task, ownerKeyId)) {
            return null;
        }
        if (task.status == Status.SUCCEEDED || task.status == Status.FAILED
                || task.status == Status.CANCELLED) {
            tasks.remove(taskId, task);
            removeFromOwnerIndex(ownerKeyId, taskId);
            if (shared != null) {
                try {
                    shared.getAndDelete(sharedKey(taskId));
                    shared.getAndDelete(cancelKey(taskId));
                } catch (RuntimeException ignored) {
                    // ignore cache blip
                }
            }
        }
        return task;
    }

    /**
     * 带属主隔离的取消：非本人任务返回 null；本人的 RUNNING 任务标为 CANCELLED、
     * 写共享缓存取消标志（让远端执行实例立即停机）并同步任务快照。
     */
    Task cancelForOwner(String taskId, String ownerKeyId, String reason) {
        Task task = get(taskId);
        if (!isOwnedBy(task, ownerKeyId)) {
            return null;
        }
        if (task.status == Status.RUNNING) {
            task.cancelRequested = true;
            writeCancelFlag(taskId, reason);
            cancel(task, reason);
        }
        return task;
    }

    /** 列出当前属主的所有未过期任务（跨实例合并 Redis 属主索引，最新在前）。 */
    List<Map<String, Object>> listByOwner(String ownerKeyId) {
        if (ownerKeyId == null || ownerKeyId.isEmpty()) {
            return Collections.emptyList();
        }
        Map<String, Task> merged = new LinkedHashMap<String, Task>();
        for (Task task : tasks.values()) {
            if (isExpired(task)) {
                tasks.remove(task.taskId, task);
                continue;
            }
            if (isOwnedBy(task, ownerKeyId)) {
                if (task.status == Status.RUNNING && shared != null) {
                    String remoteCancel = readCancelFlag(task.taskId);
                    if (remoteCancel != null) {
                        task.cancelRequested = true;
                        cancel(task, remoteCancel);
                    }
                }
                merged.put(task.taskId, task);
            }
        }
        if (shared != null) {
            List<String> indexedIds = readOwnerIndex(ownerKeyId);
            boolean pruned = false;
            List<String> aliveIds = new ArrayList<String>(indexedIds.size());
            for (String taskId : indexedIds) {
                if (taskId == null || taskId.isEmpty()) {
                    pruned = true;
                    continue;
                }
                if (merged.containsKey(taskId)) {
                    aliveIds.add(taskId);
                    continue;
                }
                Task remote = decode(taskId, shared.get(sharedKey(taskId)));
                if (remote == null || isExpired(remote)) {
                    pruned = true;
                    continue;
                }
                if (isOwnedBy(remote, ownerKeyId)) {
                    if (remote.status == Status.RUNNING) {
                        String remoteCancel = readCancelFlag(taskId);
                        if (remoteCancel != null) {
                            remote.cancelRequested = true;
                            remote.status = Status.CANCELLED;
                            remote.errorCode = -32800;
                            remote.errorMessage = remoteCancel;
                            remote.finishedAt = Instant.now();
                            remote.updatedAt = remote.finishedAt;
                        }
                    }
                    merged.put(taskId, remote);
                    aliveIds.add(taskId);
                }
            }
            if (pruned) {
                writeOwnerIndex(ownerKeyId, aliveIds);
            }
        }
        List<Task> owned = new ArrayList<Task>(merged.values());
        Collections.sort(owned, new Comparator<Task>() {
            @Override
            public int compare(Task a, Task b) {
                return b.createdAt.compareTo(a.createdAt);
            }
        });
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(owned.size());
        for (Task task : owned) {
            rows.add(task.snapshot());
        }
        return rows;
    }

    /** 兼容旧包内调用（不建议直接用于外部入口）。 */
    Task take(String taskId) {
        Task task = get(taskId);
        if (task == null) {
            return null;
        }
        if (task.status == Status.SUCCEEDED) {
            tasks.remove(taskId, task);
            removeFromOwnerIndex(task.ownerKeyId, taskId);
            if (shared != null) {
                try {
                    shared.getAndDelete(sharedKey(taskId));
                } catch (RuntimeException ignored) {
                    // ignore
                }
            }
        }
        return task;
    }

    void succeed(Task task, Object value) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        Object bounded = value == null ? null : boundResultForSerialization(value);
        if (bounded instanceof BoundedTruncationNotice) {
            task.result = ((BoundedTruncationNotice) bounded).payload;
            task.resultTruncated = true;
        } else {
            task.result = value;
        }
        task.progressPct = 100;
        if (task.total > 0L && task.processed < task.total) {
            task.processed = task.total;
        }
        Instant now = Instant.now();
        task.finishedAt = now;
        task.updatedAt = now;
        task.status = Status.SUCCEEDED;
        publish(task);
    }

    void fail(Task task, int code, String message) {
        fail(task, code, message, null, 0L);
    }

    void fail(Task task, int code, String message, String reasonCode, long retryAfterMs) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        task.errorCode = code;
        task.errorMessage = message;
        task.reasonCode = reasonCode;
        task.retryAfterMs = retryAfterMs;
        Instant now = Instant.now();
        task.finishedAt = now;
        task.updatedAt = now;
        task.status = Status.FAILED;
        publish(task);
    }

    void cancel(Task task, String message) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        task.cancelRequested = true;
        task.errorCode = -32800;
        task.errorMessage = message;
        Instant now = Instant.now();
        task.finishedAt = now;
        task.updatedAt = now;
        task.status = Status.CANCELLED;
        publish(task);
    }

    int size() {
        return tasks.size();
    }

    private static boolean isExpired(Task task) {
        Instant finished = task.finishedAt;
        return finished != null && finished.toEpochMilli() + RESULT_TTL_MS < System.currentTimeMillis();
    }

    private void writeCancelFlag(String taskId, String reason) {
        if (shared == null || taskId == null || taskId.isEmpty()) {
            return;
        }
        try {
            String text = (reason == null || reason.trim().isEmpty()) ? "客户端已取消" : reason.trim();
            shared.set(cancelKey(taskId), text, RESULT_TTL_MS / 1000L);
        } catch (RuntimeException ignored) {
            // 共享存储抖动不阻断本地取消
        }
    }

    private void addToOwnerIndex(String ownerKeyId, String taskId) {
        if (shared == null || ownerKeyId == null || ownerKeyId.isEmpty() || taskId == null) {
            return;
        }
        synchronized (ownerIndexLock) {
            List<String> existing = readOwnerIndex(ownerKeyId);
            Set<String> ordered = new LinkedHashSet<String>();
            ordered.add(taskId);
            for (String id : existing) {
                if (ordered.size() >= MAX_OWNER_INDEX_SIZE) {
                    break;
                }
                if (id != null && !id.isEmpty()) {
                    ordered.add(id);
                }
            }
            writeOwnerIndex(ownerKeyId, new ArrayList<String>(ordered));
        }
    }

    private void removeFromOwnerIndex(String ownerKeyId, String taskId) {
        if (shared == null || ownerKeyId == null || ownerKeyId.isEmpty() || taskId == null) {
            return;
        }
        synchronized (ownerIndexLock) {
            List<String> existing = readOwnerIndex(ownerKeyId);
            if (existing.isEmpty() || !existing.contains(taskId)) {
                return;
            }
            List<String> remaining = new ArrayList<String>(existing.size());
            for (String id : existing) {
                if (id != null && !id.equals(taskId)) {
                    remaining.add(id);
                }
            }
            writeOwnerIndex(ownerKeyId, remaining);
        }
    }

    private List<String> readOwnerIndex(String ownerKeyId) {
        if (shared == null || ownerKeyId == null || ownerKeyId.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            String raw = shared.get(ownerIndexKey(ownerKeyId));
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyList();
            }
            List<String> ids = objectMapper.readValue(raw, new TypeReference<List<String>>() { });
            return ids == null ? Collections.<String>emptyList() : ids;
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private void writeOwnerIndex(String ownerKeyId, List<String> ids) {
        if (shared == null || ownerKeyId == null || ownerKeyId.isEmpty()) {
            return;
        }
        try {
            List<String> bounded = ids.size() > MAX_OWNER_INDEX_SIZE
                    ? ids.subList(0, MAX_OWNER_INDEX_SIZE) : ids;
            String json = objectMapper.writeValueAsString(bounded);
            shared.set(ownerIndexKey(ownerKeyId), json, RESULT_TTL_MS / 1000L);
        } catch (Exception ignored) {
            // 共享存储抖动不影响主流程
        }
    }

    /** 把任务快照及结果同步到共享 KV（可空）。失败不影响主流程——退化为进程内语义。 */
    private void publish(Task task) {
        if (shared == null || task == null) {
            return;
        }
        try {
            String encoded = encode(task);
            if (encoded != null) {
                shared.set(sharedKey(task.taskId), encoded, RESULT_TTL_MS / 1000L);
            }
        } catch (RuntimeException ignored) {
            // 共享存储抖动不应让 MCP 调用失败：本地仍可完成，跨实例续传退化为 NOT_FOUND
        }
    }

    /** 容量保护：超过上限时只淘汰最老的已终态任务。 */
    private void evictIfNeeded() {
        if (tasks.size() < MAX_TASKS) {
            return;
        }
        Task oldestFinished = null;
        for (Task task : tasks.values()) {
            if (task.status == Status.RUNNING) {
                continue;
            }
            if (oldestFinished == null
                    || (task.finishedAt != null && oldestFinished.finishedAt != null
                            && task.finishedAt.isBefore(oldestFinished.finishedAt))) {
                oldestFinished = task;
            }
        }
        if (oldestFinished != null) {
            tasks.remove(oldestFinished.taskId, oldestFinished);
        }
    }
}

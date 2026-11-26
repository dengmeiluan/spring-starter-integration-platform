package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.spi.InfrastructureCache;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP「异步续传」任务表（2026-11-23 v3.4）。
 *
 * <h3>为什么需要它</h3>
 * 软预算（2s）超时后，我们把请求转成了后台执行并回了 {@code ASYNC_ACCEPTED + taskId}。
 * 但如果没有**查询入口**，那个 taskId 就是死胡同——客户端拿不回结果，等于白跑。
 * 本表就是那个入口的数据层：任务完成后把结果暂存，供 {@code tasks/get} 取走。
 *
 * <h3>生命周期（每个任务都必须走完，否则泄漏）</h3>
 * <pre>RUNNING → SUCCEEDED（存结果，等取走）
 *         → FAILED   （存错误码/可行动文案）
 *         → CANCELLED（客户端取消或 3 分钟硬断）</pre>
 *
 * <h3>共享存储（2026-11-23 v3.5）</h3>
 * <ul>
 *   <li><b>有 {@code InfrastructureCache}</b>：任务快照写入共享 KV（TTL = {@link #RESULT_TTL_MS}），
 *       多实例部署下「任务在 A、查询打到 B」也能取回——这是本版补上的能力；</li>
 *   <li><b>无 cache</b>（单实例/未装配）：退回进程内 Map，行为与 v3.4 一致；</li>
 *   <li>为什么需要 {@code InfrastructureCache#get}（非破坏读）：轮询要反复读同一任务，
 *       {@code getAndDelete} 会让第二次轮询直接 NOT_FOUND（任务「凭空消失」）。</li>
 * </ul>
 *
 * <h3>保留与上限</h3>
 * <ul>
 *   <li>结果保留 {@link #RESULT_TTL_MS}（10 分钟）后回收（共享态由 KV TTL 承担）；</li>
 *   <li>进程内态总条目上限 {@link #MAX_TASKS}，超出先淘汰最老的**已终态**任务（绝不淘汰 RUNNING）。</li>
 * </ul>
 */
final class McpTaskStore {

    /** 结果保留时长：取走前最多留这么久（10 分钟，够客户端轮询）。 */
    static final long RESULT_TTL_MS = 10 * 60 * 1000L;
    /** 任务表上限：防内存无限增长（超过 2s 的请求本就少见）。 */
    static final int MAX_TASKS = 256;

    /** 任务状态（wire 名与 MCP 习惯一致，便于客户端直接显示）。 */
    enum Status { RUNNING, SUCCEEDED, FAILED, CANCELLED }

    /** 单个任务快照。 */
    static final class Task {
        final String taskId;
        final String label;
        final Instant createdAt;
        volatile Status status = Status.RUNNING;
        volatile Instant finishedAt;
        /** 成功结果（原样返回给客户端；与 tools/call 的 structuredContent 同形状）。 */
        volatile Object result;
        /** 失败/取消的可行动文案（不外泄 JDBC 报文）。 */
        volatile String errorMessage;
        volatile int errorCode;
        /**
         * 稳定域码（如 {@code DATA_STORE_UNAVAILABLE}）+ 建议重试间隔。
         * 2026-11-26：轮询方要能按枚举分支（重试 / 改参数 / 停手），
         * 只给自然语言会让 AI 客户端把「存储打嗝」当失败无限重投。
         */
        volatile String reasonCode;
        volatile long retryAfterMs;

        private Task(String taskId, String label) {
            this.taskId = taskId;
            this.label = label;
            this.createdAt = Instant.now();
        }

        Map<String, Object> snapshot() {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("taskId", taskId);
            row.put("label", label);
            row.put("status", status.name());
            row.put("createdAt", createdAt.toString());
            row.put("finishedAt", finishedAt == null ? null : finishedAt.toString());
            row.put("resultAvailable", status == Status.SUCCEEDED);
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

    /** 共享 KV（可空）。非空时任务快照以 {@code mcp:task:<id>} 为键写入，跨实例可读。 */
    private final InfrastructureCache shared;
    private final Map<String, Task> tasks = new ConcurrentHashMap<String, Task>();

    McpTaskStore() {
        this(null);
    }

    McpTaskStore(InfrastructureCache shared) {
        this.shared = shared;
    }

    private static String sharedKey(String taskId) {
        return "mcp:task:" + taskId;
    }

    /** 任务快照的 KV 文本形态：status|label|createdAt|finishedAt|errorCode|errorMessage。 */
    private static String encode(Task task) {
        StringBuilder sb = new StringBuilder();
        sb.append(task.status.name()).append('|')
          .append(nullSafe(task.label)).append('|')
          .append(task.createdAt.toString()).append('|')
          .append(task.finishedAt == null ? "" : task.finishedAt.toString()).append('|')
          .append(task.errorCode).append('|')
          .append(nullSafe(task.errorMessage == null ? "" : task.errorMessage));
        return sb.toString();
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value.replace('|', '/');
    }

    /** 从 KV 文本复活一个只读任务壳（结果本体不跨实例传输——见类注释的取舍）。 */
    private static Task decode(String taskId, String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        // ⚠ split 收正则：竖线是 alternation 元字符，直接传 "|" 会**每字符切一段**
        // （实测 len=60，p0=[R]）——必须 Pattern.quote 才是字面分割。
        String[] parts = encoded.split(java.util.regex.Pattern.quote("|"), -1);
        if (parts.length < 6) {
            return null;
        }
        Task task = new Task(taskId, parts[1]);
        try {
            task.status = Status.valueOf(parts[0]);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        if (!parts[3].isEmpty()) {
            try {
                task.finishedAt = Instant.parse(parts[3]);
            } catch (RuntimeException ignored) {
                task.finishedAt = null;
            }
        }
        try {
            task.errorCode = Integer.parseInt(parts[4]);
        } catch (NumberFormatException ignored) {
            task.errorCode = 0;
        }
        task.errorMessage = parts[5].isEmpty() ? null : parts[5];
        return task;
    }

    /** 创建任务（状态 RUNNING）。 */
    Task create(String label) {
        evictIfNeeded();
        String id = "task-" + UUID.randomUUID().toString().replace("-", "");
        Task task = new Task(id, label == null ? "" : label);
        tasks.put(id, task);
        publish(task);
        return task;
    }

    /** 查询：null = 不存在或已过期（调用方必须如实回 NOT_FOUND，不能伪装成 RUNNING）。 */
    Task get(String taskId) {
        if (taskId == null) {
            return null;
        }
        Task task = tasks.get(taskId);
        if (task == null && shared != null) {
            // 跨实例：任务可能由另一实例创建（内存表里没有），从共享 KV 复活只读壳。
            // 用非破坏读（get 而非 getAndDelete）：轮询必须能反复读同一个任务。
            task = decode(taskId, shared.get(sharedKey(taskId)));
        }
        if (task == null) {
            return null;
        }
        // 已终态且超过保留期 → 回收并如实报不存在
        Instant finished = task.finishedAt;
        if (finished != null && finished.toEpochMilli() + RESULT_TTL_MS < System.currentTimeMillis()) {
            tasks.remove(taskId, task);
            return null;
        }
        return task;
    }

    /** 取走结果（取走即删——续传语义，避免同一结果被反复取）。 */
    Task take(String taskId) {
        Task task = get(taskId);
        if (task == null) {
            return null;
        }
        if (task.status == Status.SUCCEEDED) {
            tasks.remove(taskId, task);
            if (shared != null) {
                // 取走即删：共享侧同样回收，避免同一结果被重复取
                shared.getAndDelete(sharedKey(taskId));
            }
        }
        return task;
    }

    void succeed(Task task, Object value) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        task.result = value;
        task.finishedAt = Instant.now();
        task.status = Status.SUCCEEDED;
        publish(task);
    }

    void fail(Task task, int code, String message) {
        fail(task, code, message, null, 0L);
    }

    /**
     * 失败终态（带稳定域码）。2026-11-26：生产 AI 客户端轮询 tasks/get 时，
     * 只拿到一句英文 JDBC 报文，无法判断「稍后重试」还是「改参数」——
     * 域码 + retryAfterMs 让轮询方按枚举分支，且文案里不再出现 SQL。
     */
    void fail(Task task, int code, String message, String reasonCode, long retryAfterMs) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        task.errorCode = code;
        task.errorMessage = message;
        task.reasonCode = reasonCode;
        task.retryAfterMs = retryAfterMs;
        task.finishedAt = Instant.now();
        task.status = Status.FAILED;
        publish(task);
    }

    void cancel(Task task, String message) {
        if (task == null || task.status != Status.RUNNING) {
            return;
        }
        task.errorCode = -32800;
        task.errorMessage = message;
        task.finishedAt = Instant.now();
        task.status = Status.CANCELLED;
        publish(task);
    }

    int size() {
        return tasks.size();
    }

    /** 把任务快照同步到共享 KV（可空）。失败不影响主流程——退化为进程内语义。 */
    private void publish(Task task) {
        if (shared == null || task == null) {
            return;
        }
        try {
            shared.set(sharedKey(task.taskId), encode(task), RESULT_TTL_MS / 1000L);
        } catch (RuntimeException ignored) {
            // 共享存储抖动不应让 MCP 调用失败：本地仍可完成，跨实例续传退化为 NOT_FOUND
        }
    }

    /**
     * 容量保护：超过上限时**只**淘汰最老的已终态任务。
     * 若全部都在 RUNNING（病态情况），宁可不淘汰也不杀活跃任务——活跃任务有 3 分钟硬断兜底。
     */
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
                    || task.finishedAt.isBefore(oldestFinished.finishedAt)) {
                oldestFinished = task;
            }
        }
        if (oldestFinished != null) {
            tasks.remove(oldestFinished.taskId, oldestFinished);
        }
    }
}
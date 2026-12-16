package io.github.dengmeiluan.infra.mcp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MCP 在飞请求注册表（2026-11-23 v3.3）。
 *
 * <h3>为什么必须有</h3>
 * MCP 协议规定客户端可以发 {@code notifications/cancelled}（params.requestId + reason）
 * 取消一个已发出但未完成的请求。此前服务端**没有注册表**，取消通知只能被当成
 * 「一条无响应体的通知」而丢弃——数据面工作照跑，生产中间件上的昂贵查询（大表统计、
 * Topic 全量分区扫描）无人叫停。这正是「避免对生产中间件产生影响」要求要堵的口子。
 *
 * <h3>语义</h3>
 * <ul>
 *   <li>key = 客户端视角的 requestId 字符串（JSON-RPC id 的文本形式）；</li>
 *   <li>value = 该请求的工作 Future + 一个 cancelled 旗标（供工作线程协作式自检）；</li>
 *   <li>{@link #cancel(String)} = 置旗标 + {@code Future.cancel(true)}（中断阻塞 IO）。</li>
 * </ul>
 *
 * <h3>边界</h3>
 * 注册表是**本进程内**的：MCP 是 streamable-HTTP，取消通知与原始请求必须落到同一实例
 * （同源、通常同一连接复用）。跨实例取消需要共享总线，属未实现范围——见
 * {@code docs/VERIFICATION-GAPS.md}。
 */
final class McpInFlightRegistry {

    /** 单个在飞请求。 */
    static final class Entry {
        private final String requestId;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Future<?> future;
        /** 取消时的旁路钩子（把异步任务表同步标成 CANCELLED，而不是只断线程）。 */
        private volatile Runnable cancelHook;

        private Entry(String requestId) {
            this.requestId = requestId;
        }

        String requestId() {
            return requestId;
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void attach(Future<?> future) {
            this.future = future;
            // 竞态：注册与取消同时发生时，取消可能先到（future 还是 null）——补一次。
            if (cancelled.get() && future != null) {
                future.cancel(true);
            }
        }

        void onCancel(Runnable hook) {
            this.cancelHook = hook;
            // 取消可能早于钩子挂上：补触发一次，否则任务状态永远停在 RUNNING。
            if (cancelled.get() && hook != null) {
                hook.run();
            }
        }

        void markCancelled() {
            boolean first = cancelled.compareAndSet(false, true);
            Future<?> current = future;
            if (current != null) {
                current.cancel(true);
            }
            if (first && cancelHook != null) {
                cancelHook.run();
            }
        }
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<String, Entry>();

    /** 按调用方 Key 隔离生成复合键：{@code ownerKeyId:jsonRpcId}，杜绝跨租户取消抢占。 */
    static String compositeKey(String ownerKeyId, String requestId) {
        if (requestId == null || requestId.isEmpty()) {
            return "";
        }
        String owner = (ownerKeyId == null || ownerKeyId.isEmpty()) ? "__anon" : ownerKeyId;
        return owner + ":" + requestId;
    }

    /** 登记一个按属主隔离的在飞请求。 */
    Entry register(String ownerKeyId, String requestId) {
        return register(compositeKey(ownerKeyId, requestId));
    }

    /** 登记一个即将执行的请求；同一键重复登记时后者覆盖前者（客户端重发）。 */
    Entry register(String requestId) {
        if (requestId == null || requestId.isEmpty()) {
            return new Entry("");
        }
        Entry entry = new Entry(requestId);
        entries.put(requestId, entry);
        return entry;
    }

    /** 请求完成（成功/失败/超时）后必须调用，避免注册表无限增长。 */
    void release(Entry entry) {
        if (entry != null && entry.requestId() != null && !entry.requestId().isEmpty()) {
            entries.remove(entry.requestId(), entry);
        }
    }

    /** 按调用方属主隔离取消在飞请求。 */
    boolean cancel(String ownerKeyId, String requestId) {
        return cancel(compositeKey(ownerKeyId, requestId));
    }

    /**
     * 客户端取消。
     *
     * @return {@code true} 表示确实命中了一个在飞请求（有工作被中断）；
     *         {@code false} 表示该 id 已结束或从未在本实例登记——必须如实区分
     *         「取消了」与「没找到」，不能一律回成功。
     */
    boolean cancel(String requestId) {
        if (requestId == null || requestId.isEmpty()) {
            return false;
        }
        Entry entry = entries.remove(requestId);
        if (entry == null) {
            return false;
        }
        entry.markCancelled();
        return true;
    }

    /** 运维观测（读数用）：当前在飞请求数。 */
    int inFlightCount() {
        return entries.size();
    }
}
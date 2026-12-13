package io.github.dengmeiluan.infra.core;

import java.net.HttpURLConnection;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 轻量级跨层取消与截止时间上下文（3 分钟硬上限）。
 *
 * <p>职责：
 * <ul>
 *   <li>通过 {@link ThreadLocal} 在调用链中透传 {@link CancelToken}，并可选按
 *       {@code requestId}/{@code taskId} 登记到全局并发注册表，支持外部异步取消；</li>
 *   <li>支持注册可逆资源取消钩子（{@link #register(Runnable)}、
 *       {@link #registerStatement(Statement)}、{@link #registerHttpConnection(HttpURLConnection)}），
 *       在取消发生时立即触发 {@code Statement.cancel()} / {@code HttpURLConnection.disconnect()}
 *       并中断绑定工作线程，彻底杜绝后端 JDBC / HTTP 挂死；</li>
 *   <li>强制 {@link #DEFAULT_MAX_DURATION_MS}（180,000 ms = 3 分钟）硬截止上限，
 *       所有超时参数（JDBC {@code setQueryTimeout}、HTTP connect/read timeout）均按剩余预算收紧。</li>
 * </ul>
 */
public final class InfrastructureCancelContext {

    /** 默认及最大允许硬上限：3 分钟（180,000 ms）。 */
    public static final long DEFAULT_MAX_DURATION_MS = 180_000L;

    /** 不抛受检异常的轻量 AutoCloseable，便于 try-with-resources。 */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    private static final Scope NOOP_SCOPE = new Scope() {
        @Override
        public void close() {
            // no-op
        }
    };

    private static final ThreadLocal<CancelToken> CURRENT = new ThreadLocal<CancelToken>();
    private static final ConcurrentHashMap<String, CancelToken> REGISTRY =
            new ConcurrentHashMap<String, CancelToken>();

    private InfrastructureCancelContext() {
    }

    /** 创建默认 3 分钟硬上限的独立取消令牌（不注册到全局表）。 */
    public static CancelToken create() {
        return create(null, DEFAULT_MAX_DURATION_MS);
    }

    /** 创建取消令牌；超时时间自动钳制在 (0, 180_000ms] 内。 */
    public static CancelToken create(String requestId, long timeoutMillis) {
        long clamped = clampTimeout(timeoutMillis);
        long now = System.currentTimeMillis();
        String normalizedId = trimToNull(requestId);
        return new CancelToken(normalizedId, now, now + clamped);
    }

    /**
     * 创建并进入新的取消作用域；若 {@code requestId} 非空则登记到全局注册表并在退出作用域时自动反注册。
     */
    public static Scope enterNew(String requestId, long timeoutMillis) {
        final CancelToken token = create(requestId, timeoutMillis);
        final String id = token.requestId();
        if (id != null) {
            CancelToken previous = REGISTRY.put(id, token);
            if (previous != null && previous != token) {
                previous.cancel("superseded by new request " + id);
            }
        }
        final Scope inner = enter(token);
        return new Scope() {
            private final AtomicBoolean closed = new AtomicBoolean(false);

            @Override
            public void close() {
                if (!closed.compareAndSet(false, true)) {
                    return;
                }
                try {
                    inner.close();
                } finally {
                    if (id != null) {
                        REGISTRY.remove(id, token);
                    }
                }
            }
        };
    }

    /** 将给定令牌绑定到当前线程，退出时恢复先前令牌并解除线程绑定。 */
    public static Scope enter(final CancelToken token) {
        if (token == null) {
            return NOOP_SCOPE;
        }
        final CancelToken previous = CURRENT.get();
        final Thread thread = Thread.currentThread();
        CURRENT.set(token);
        token.bindThread(thread);
        return new Scope() {
            private final AtomicBoolean closed = new AtomicBoolean(false);

            @Override
            public void close() {
                if (!closed.compareAndSet(false, true)) {
                    return;
                }
                token.unbindThread(thread);
                if (previous == null) {
                    CURRENT.remove();
                } else {
                    CURRENT.set(previous);
                }
            }
        };
    }

    /** 将令牌显式登记到全局注册表（用于调用方先建 token、后台线程再 enter 的场景）。 */
    public static void registerToken(CancelToken token) {
        if (token != null && token.requestId() != null) {
            REGISTRY.put(token.requestId(), token);
        }
    }

    /** 从全局注册表反注册（仅当当前映射仍指向同一令牌实例时移除）。 */
    public static void unregisterToken(CancelToken token) {
        if (token != null && token.requestId() != null) {
            REGISTRY.remove(token.requestId(), token);
        }
    }

    /** 为已有取消令牌登记额外索引键（如异步 taskId / HTTP requestId），取消任一键即取消同一令牌。 */
    public static void registerAlias(String aliasId, CancelToken token) {
        String id = trimToNull(aliasId);
        if (id != null && token != null) {
            REGISTRY.put(id, token);
        }
    }

    /** 解除额外索引键（仅当当前映射仍指向同一令牌实例时移除）。 */
    public static void unregisterAlias(String aliasId, CancelToken token) {
        String id = trimToNull(aliasId);
        if (id != null && token != null) {
            REGISTRY.remove(id, token);
        }
    }

    /** 返回当前线程绑定的取消令牌；未进入上下文时返回 null。 */
    public static CancelToken current() {
        return CURRENT.get();
    }

    /** 按 requestId/taskId 查找正在运行的取消令牌。 */
    public static CancelToken find(String requestId) {
        String id = trimToNull(requestId);
        return id == null ? null : REGISTRY.get(id);
    }

    /** 按 requestId/taskId 异步触发取消（幂等）。 */
    public static boolean cancelByRequestId(String requestId, String reason) {
        CancelToken token = find(requestId);
        return token != null && token.cancel(reason);
    }

    /** 当前上下文是否已取消（含超过硬截止时间）。 */
    public static boolean isCancelled() {
        CancelToken token = CURRENT.get();
        return token != null && token.isCancelled();
    }

    /** 若当前上下文已取消或超期则立即抛出 {@link CancellationException}。 */
    public static void checkCancelled() {
        CancelToken token = CURRENT.get();
        if (token != null) {
            token.checkCancelled();
        }
    }

    /** 当前上下文截止时间戳（毫秒）；无上下文时按当前时间 + 3 分钟兜底。 */
    public static long deadlineMillis() {
        CancelToken token = CURRENT.get();
        return token != null ? token.deadlineMillis() : (System.currentTimeMillis() + DEFAULT_MAX_DURATION_MS);
    }

    /** 当前上下文剩余毫秒数；无上下文时返回 {@link #DEFAULT_MAX_DURATION_MS}。 */
    public static long remainingMillis() {
        CancelToken token = CURRENT.get();
        return token != null ? token.remainingMillis() : DEFAULT_MAX_DURATION_MS;
    }

    /** 在当前上下文注册通用取消回调；无上下文时返回空句柄。 */
    public static Scope register(Runnable cancelHook) {
        CancelToken token = CURRENT.get();
        return token == null ? NOOP_SCOPE : token.register(cancelHook);
    }

    /** 在当前上下文注册 JDBC Statement，取消时立即执行 {@code stmt.cancel()}。 */
    public static Scope registerStatement(Statement stmt) {
        CancelToken token = CURRENT.get();
        return token == null ? NOOP_SCOPE : token.registerStatement(stmt);
    }

    /** 在当前上下文注册 HttpURLConnection，取消时立即执行 {@code conn.disconnect()}。 */
    public static Scope registerHttpConnection(HttpURLConnection conn) {
        CancelToken token = CURRENT.get();
        return token == null ? NOOP_SCOPE : token.registerHttpConnection(conn);
    }

    /**
     * 按当前上下文剩余预算设置 JDBC {@code queryTimeout}（秒），若已取消先抛 {@link CancellationException}。
     */
    public static int applyQueryTimeout(Statement stmt, int preferredSeconds) {
        CancelToken token = CURRENT.get();
        if (token != null) {
            return token.applyQueryTimeout(stmt, preferredSeconds);
        }
        int effective = preferredSeconds > 0
                ? Math.min(preferredSeconds, (int) (DEFAULT_MAX_DURATION_MS / 1000L))
                : (int) (DEFAULT_MAX_DURATION_MS / 1000L);
        if (stmt != null && effective > 0) {
            try {
                stmt.setQueryTimeout(effective);
            } catch (Throwable ignored) {
                // 部分驱动或测试 stub 不支持 setQueryTimeout
            }
        }
        return effective;
    }

    /** 按当前上下文剩余预算收紧毫秒超时（至少 1ms）；已取消时先抛 {@link CancellationException}。 */
    public static int boundTimeoutMillis(int preferredMillis) {
        CancelToken token = CURRENT.get();
        if (token != null) {
            return token.boundTimeoutMillis(preferredMillis);
        }
        if (preferredMillis <= 0) {
            return (int) DEFAULT_MAX_DURATION_MS;
        }
        return (int) Math.min(preferredMillis, DEFAULT_MAX_DURATION_MS);
    }

    /** 跨线程池透传当前取消上下文（Runnable）。 */
    public static Runnable wrap(final Runnable task) {
        if (task == null) {
            return null;
        }
        final CancelToken parent = CURRENT.get();
        if (parent == null) {
            return task;
        }
        return new Runnable() {
            @Override
            public void run() {
                try (Scope ignored = enter(parent)) {
                    task.run();
                }
            }
        };
    }

    /** 跨线程池透传当前取消上下文（Callable）。 */
    public static <T> Callable<T> wrapCallable(final Callable<T> task) {
        if (task == null) {
            return null;
        }
        final CancelToken parent = CURRENT.get();
        if (parent == null) {
            return task;
        }
        return new Callable<T>() {
            @Override
            public T call() throws Exception {
                try (Scope ignored = enter(parent)) {
                    return task.call();
                }
            }
        };
    }

    /** 跨线程池透传当前取消上下文（Supplier）。 */
    public static <T> Supplier<T> wrapSupplier(final Supplier<T> task) {
        if (task == null) {
            return null;
        }
        final CancelToken parent = CURRENT.get();
        if (parent == null) {
            return task;
        }
        return new Supplier<T>() {
            @Override
            public T get() {
                try (Scope ignored = enter(parent)) {
                    return task.get();
                }
            }
        };
    }

    private static long clampTimeout(long timeoutMillis) {
        if (timeoutMillis <= 0L) {
            return DEFAULT_MAX_DURATION_MS;
        }
        return Math.min(timeoutMillis, DEFAULT_MAX_DURATION_MS);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void runQuietly(Runnable hook) {
        if (hook == null) {
            return;
        }
        try {
            hook.run();
        } catch (Throwable ignored) {
            // 取消清理回调绝不互相阻塞
        }
    }

    /** 单个请求/任务的取消与截止时间令牌（线程安全、幂等）。 */
    public static final class CancelToken {
        private final String requestId;
        private final long createdAtMillis;
        private final long deadlineMillis;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile String cancelReason;
        private final AtomicLong hookSeq = new AtomicLong(0L);
        private final ConcurrentHashMap<Long, Runnable> hooks =
                new ConcurrentHashMap<Long, Runnable>();
        private final Set<Thread> boundThreads = ConcurrentHashMap.newKeySet();

        CancelToken(String requestId, long createdAtMillis, long deadlineMillis) {
            this.requestId = requestId;
            this.createdAtMillis = createdAtMillis;
            this.deadlineMillis = deadlineMillis;
        }

        public String requestId() {
            return requestId;
        }

        public long createdAtMillis() {
            return createdAtMillis;
        }

        public long deadlineMillis() {
            return deadlineMillis;
        }

        public long remainingMillis() {
            return Math.max(0L, deadlineMillis - System.currentTimeMillis());
        }

        public boolean isDeadlineExceeded() {
            return System.currentTimeMillis() >= deadlineMillis;
        }

        public String cancelReason() {
            return cancelReason;
        }

        public boolean isCancelled() {
            if (cancelled.get()) {
                return true;
            }
            if (isDeadlineExceeded()) {
                cancel("deadline exceeded (" + (deadlineMillis - createdAtMillis) + "ms)");
                return true;
            }
            return false;
        }

        public void checkCancelled() {
            if (isCancelled()) {
                String reason = cancelReason;
                throw new CancellationException(reason == null ? "cancelled" : reason);
            }
        }

        /**
         * 幂等触发取消：按注册顺序之外安全执行所有未注销回调，并中断除调用线程外的已绑定工作线程。
         *
         * @return true 表示本次调用首次触发取消；false 表示此前已取消
         */
        public boolean cancel(String reason) {
            if (!cancelled.compareAndSet(false, true)) {
                return false;
            }
            this.cancelReason = trimToNull(reason) == null ? "cancelled" : reason.trim();
            drainAndRunHooks();
            Thread self = Thread.currentThread();
            for (Thread worker : boundThreads) {
                if (worker != null && worker != self) {
                    try {
                        worker.interrupt();
                    } catch (Throwable ignored) {
                        // ignore security/state errors
                    }
                }
            }
            return true;
        }

        /**
         * 注册取消回调；若令牌已处于取消态则立即安全执行回调并返回空句柄。
         */
        public Scope register(final Runnable cancelHook) {
            if (cancelHook == null) {
                return NOOP_SCOPE;
            }
            if (isCancelled()) {
                runQuietly(cancelHook);
                return NOOP_SCOPE;
            }
            final Long id = Long.valueOf(hookSeq.incrementAndGet());
            hooks.put(id, cancelHook);
            if (cancelled.get()) {
                Runnable removed = hooks.remove(id);
                if (removed != null) {
                    runQuietly(removed);
                }
                return NOOP_SCOPE;
            }
            return new Scope() {
                @Override
                public void close() {
                    hooks.remove(id);
                }
            };
        }

        /** 注册 JDBC Statement；取消时直接触发 {@code stmt.cancel()}（不先调可能阻塞的 isClosed）。 */
        public Scope registerStatement(final Statement stmt) {
            if (stmt == null) {
                return NOOP_SCOPE;
            }
            return register(new Runnable() {
                @Override
                public void run() {
                    try {
                        stmt.cancel();
                    } catch (Throwable ignored) {
                        // 驱动已关闭或不支持 cancel 时忽略
                    }
                }
            });
        }

        /** 注册 HttpURLConnection；取消时直接触发 {@code conn.disconnect()} 断开底层 socket。 */
        public Scope registerHttpConnection(final HttpURLConnection conn) {
            if (conn == null) {
                return NOOP_SCOPE;
            }
            return register(new Runnable() {
                @Override
                public void run() {
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {
                        // 连接已关闭时忽略
                    }
                }
            });
        }

        /** 按剩余截止时间与偏好超时（秒）取较小值设置 JDBC Statement queryTimeout。 */
        public int applyQueryTimeout(Statement stmt, int preferredSeconds) {
            checkCancelled();
            long remMs = remainingMillis();
            if (remMs <= 0L) {
                cancel("deadline exceeded");
                checkCancelled();
            }
            int remainingSeconds = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, (remMs + 999L) / 1000L));
            int effective = preferredSeconds > 0
                    ? Math.min(preferredSeconds, remainingSeconds)
                    : remainingSeconds;
            if (stmt != null) {
                try {
                    stmt.setQueryTimeout(effective);
                } catch (Throwable ignored) {
                    // 部分驱动或测试 stub 不支持 setQueryTimeout
                }
            }
            return effective;
        }

        /** 按剩余截止时间收紧毫秒级超时预算。 */
        public int boundTimeoutMillis(int preferredMillis) {
            checkCancelled();
            long remMs = remainingMillis();
            if (remMs <= 0L) {
                cancel("deadline exceeded");
                checkCancelled();
            }
            int remaining = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, remMs));
            return preferredMillis > 0 ? Math.min(preferredMillis, remaining) : remaining;
        }

        void bindThread(Thread thread) {
            if (thread != null) {
                boundThreads.add(thread);
            }
        }

        void unbindThread(Thread thread) {
            if (thread != null) {
                boundThreads.remove(thread);
            }
        }

        private void drainAndRunHooks() {
            for (Map.Entry<Long, Runnable> entry : hooks.entrySet()) {
                Runnable hook = hooks.remove(entry.getKey());
                if (hook != null) {
                    runQuietly(hook);
                }
            }
        }
    }
}

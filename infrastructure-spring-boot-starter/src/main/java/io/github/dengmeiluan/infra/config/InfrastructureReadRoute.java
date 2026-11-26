package io.github.dengmeiluan.infra.config;

import java.util.function.Supplier;

/**
 * 交互读 / 后台维护的连接池分流闸（2.0.185）。
 *
 * <p>共享 qa RDS 卡顿期实测（2026-11-26 09:18–09:32）：单池 8 连接被扫描写、检索预热、
 * 自愈探针里 5s 超时的语句占满，交互检索在 Hikari 队列里排队后必然撞 2s 软预算——
 * 而同一时刻直连同一条 SQL 只需 8ms。HTTP 请求线程经过滤器标 INTERACTIVE，走独立
 * 小池（连接超时 1.5s 快速失败）；调度/扫描线程默认走维护池，互不挤占。</p>
 */
public final class InfrastructureReadRoute {

    private static final ThreadLocal<Boolean> INTERACTIVE = new ThreadLocal<Boolean>();

    private InfrastructureReadRoute() {
    }

    public static void enter() {
        INTERACTIVE.set(Boolean.TRUE);
    }

    public static void exit() {
        INTERACTIVE.remove();
    }

    public static boolean interactive() {
        return Boolean.TRUE.equals(INTERACTIVE.get());
    }

    /**
     * 把「提交时」的交互标记带到执行线程：请求线程提交的异步查询必须在池线程里
     * 仍然选中交互池，否则会被打回维护池排队。
     */
    public static Runnable wrap(final Runnable task) {
        final boolean interactive = interactive();
        return new Runnable() {
            @Override
            public void run() {
                boolean inherited = interactive();
                if (interactive) {
                    enter();
                }
                try {
                    task.run();
                } finally {
                    if (interactive && !inherited) {
                        exit();
                    }
                }
            }
        };
    }

    public static <T> Supplier<T> wrap(final Supplier<T> task) {
        final boolean interactive = interactive();
        return new Supplier<T>() {
            @Override
            public T get() {
                boolean inherited = interactive();
                if (interactive) {
                    enter();
                }
                try {
                    return task.get();
                } finally {
                    if (interactive && !inherited) {
                        exit();
                    }
                }
            }
        };
    }
}

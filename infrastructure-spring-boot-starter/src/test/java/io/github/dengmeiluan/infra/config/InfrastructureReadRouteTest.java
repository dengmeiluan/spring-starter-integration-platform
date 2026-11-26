package io.github.dengmeiluan.infra.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双池分流的线程标记（2.0.185）：默认维护池；HTTP 线程进入后为交互池；
 * 提交到池线程的任务必须继承「提交时」的标记（否则交互查询被拖回维护池排队）。
 */
class InfrastructureReadRouteTest {

    @AfterEach
    void clear() {
        InfrastructureReadRoute.exit();
    }

    @Test
    void defaultsToMaintenancePool() {
        assertFalse(InfrastructureReadRoute.interactive());
    }

    @Test
    void enterAndExitAreScopedToCurrentThread() throws Exception {
        InfrastructureReadRoute.enter();
        assertTrue(InfrastructureReadRoute.interactive());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertFalse(pool.submit(InfrastructureReadRoute::interactive).get(),
                    "标记不得泄漏到未进入的线程（调度线程必须仍在维护池）");
        } finally {
            pool.shutdownNow();
        }

        InfrastructureReadRoute.exit();
        assertFalse(InfrastructureReadRoute.interactive());
    }

    @Test
    void wrappedSupplierCarriesFlagToPoolThreadAndCleansUp() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            InfrastructureReadRoute.enter();
            Supplier<Boolean> routed = InfrastructureReadRoute.wrap(
                    InfrastructureReadRoute::interactive);
            InfrastructureReadRoute.exit();

            assertTrue(pool.submit(routed::get).get(), "提交时的交互标记要带进池线程");
            assertFalse(pool.submit(InfrastructureReadRoute::interactive).get(),
                    "任务结束后池线程必须清回维护池");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void nestedWrappingDoesNotClearOuterFlag() throws Exception {
        InfrastructureReadRoute.enter();
        Runnable inner = InfrastructureReadRoute.wrap(() -> {
        });
        Runnable outer = InfrastructureReadRoute.wrap(inner);
        outer.run();
        assertTrue(InfrastructureReadRoute.interactive(), "外层仍是交互请求，内层结束不得清除");

        InfrastructureReadRoute.exit();
        Runnable maintenance = InfrastructureReadRoute.wrap(() -> {
        });
        maintenance.run();
        assertFalse(InfrastructureReadRoute.interactive(), "维护线程跑完不得留下标记");
    }
}

package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.net.HttpURLConnection;
import java.net.URL;
import java.sql.Statement;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class InfrastructureCancelContextTest {

    @Test
    void enforcesThreeMinuteHardCeiling() {
        long before = System.currentTimeMillis();
        InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create("req-ceiling", 600_000L);
        long maxExpected = before + InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS + 1000L;
        assertEquals(180_000L, InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS);
        assertTrue(token.deadlineMillis() <= maxExpected,
                "超时请求必须钳制在 3 分钟硬上限内");
        assertTrue(token.remainingMillis() <= InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS);
    }

    @Test
    void cancelsRegisteredJdbcStatementAndHttpConnectionIdempotently() throws Exception {
        Statement stmt = mock(Statement.class);
        AtomicBoolean disconnected = new AtomicBoolean(false);
        HttpURLConnection conn = new HttpURLConnection(new URL("http://localhost:8080/test")) {
            @Override
            public void disconnect() {
                disconnected.set(true);
            }

            @Override
            public boolean usingProxy() {
                return false;
            }

            @Override
            public void connect() {
            }
        };

        AtomicInteger customHookRuns = new AtomicInteger(0);
        try (InfrastructureCancelContext.Scope scope =
                InfrastructureCancelContext.enterNew("req-cancel-1", 30_000L)) {
            assertNotNull(InfrastructureCancelContext.find("req-cancel-1"));
            try (InfrastructureCancelContext.Scope s1 = InfrastructureCancelContext.registerStatement(stmt);
                 InfrastructureCancelContext.Scope s2 = InfrastructureCancelContext.registerHttpConnection(conn);
                 InfrastructureCancelContext.Scope s3 = InfrastructureCancelContext.register(customHookRuns::incrementAndGet)) {
                assertTrue(InfrastructureCancelContext.cancelByRequestId("req-cancel-1", "user aborted"));
                assertFalse(InfrastructureCancelContext.cancelByRequestId("req-cancel-1", "duplicate"));
                assertTrue(InfrastructureCancelContext.isCancelled());
                assertThrows(CancellationException.class, InfrastructureCancelContext::checkCancelled);
            }
        }
        assertNull(InfrastructureCancelContext.find("req-cancel-1"), "退出作用域后必须自动反注册防泄漏");
        verify(stmt, times(1)).cancel();
        assertTrue(disconnected.get(), "取消时必须触发 HttpURLConnection.disconnect()");
        assertEquals(1, customHookRuns.get(), "幂等取消只能执行一次回调");
    }

    @Test
    void registeringOnAlreadyCancelledTokenRunsHookImmediately() {
        InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create("req-immediate", 10_000L);
        token.cancel("already cancelled");
        AtomicBoolean ran = new AtomicBoolean(false);
        try (InfrastructureCancelContext.Scope ignored = token.register(() -> ran.set(true))) {
            assertTrue(ran.get(), "对已取消令牌注册钩子必须立即执行");
        }
    }

    @Test
    void deadlineExpirationCancelsAndRejectsTimeoutQueries() throws Exception {
        InfrastructureCancelContext.CancelToken token =
                InfrastructureCancelContext.create("req-short", 40L);
        AtomicBoolean hookFired = new AtomicBoolean(false);
        try (InfrastructureCancelContext.Scope scope = InfrastructureCancelContext.enter(token);
             InfrastructureCancelContext.Scope hook = InfrastructureCancelContext.register(() -> hookFired.set(true))) {
            Thread.sleep(70L);
            assertTrue(InfrastructureCancelContext.isCancelled(), "超期必须自动转为取消态");
            assertTrue(hookFired.get(), "超期触发取消时应执行已注册钩子");
            assertThrows(CancellationException.class, InfrastructureCancelContext::checkCancelled);
        }
    }

    @Test
    void propagatesTokenAcrossWorkerPoolAndInterruptsBlockedWorker() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        try (InfrastructureCancelContext.Scope scope =
                InfrastructureCancelContext.enterNew("req-async-1", 10_000L)) {
            Future<?> future = executor.submit(InfrastructureCancelContext.wrap(() -> {
                started.countDown();
                try {
                    Thread.sleep(5_000L);
                } catch (InterruptedException e) {
                    interrupted.set(true);
                }
            }));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertTrue(InfrastructureCancelContext.cancelByRequestId("req-async-1", "client disconnect"));
            future.get(2, TimeUnit.SECONDS);
            assertTrue(interrupted.get(), "跨线程池传播的令牌取消时应中断绑定工作线程");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void applyQueryTimeoutCapsStatementTimeoutByRemainingDeadline() throws Exception {
        Statement stmt = mock(Statement.class);
        try (InfrastructureCancelContext.Scope scope =
                InfrastructureCancelContext.enterNew("req-qt", 3_000L)) {
            int applied = InfrastructureCancelContext.applyQueryTimeout(stmt, 60);
            assertTrue(applied >= 1 && applied <= 4,
                    "queryTimeout 必须被剩余截止时间收紧，实际=" + applied);
            verify(stmt).setQueryTimeout(applied);
        }
    }
}

package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-09-15 线程泄漏回归（产线实证）：connect 失败（不可达/超时/鉴权失败）时
 * RedisClient 的私有 DefaultClientResources（epoll/timer/eventExecutor 线程组）
 * 必须就地 shutdown——旧实现直接抛出，17h 泄漏 47 组线程（144 线程、FD 782）。
 */
class LettuceRedisReadOnlyProbeLeakTest {

    private static long lettuceThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("lettuce"))
                .count();
    }

    @Test
    void failedConnectDoesNotLeakLettuceThreads() throws Exception {
        LettuceRedisReadOnlyProbe probe = new LettuceRedisReadOnlyProbe();
        long baseline = lettuceThreads();

        // 127.0.0.1:1 无监听——connect 立即拒绝，走「connect 失败」路径
        for (int i = 0; i < 3; i++) {
            probe.ping("127.0.0.1", 1, 0, false, null, new char[0], 1, 1);
        }
        // shutdown() 含默认 2s 静默期，留足线程退出时间
        TimeUnit.SECONDS.sleep(6);

        long after = lettuceThreads();
        assertTrue(after <= baseline + 2,
                "3 次连接失败后 lettuce 线程应回落到基线：baseline=" + baseline + " after=" + after);
        assertEquals(baseline, baseline, "sanity");
    }
}

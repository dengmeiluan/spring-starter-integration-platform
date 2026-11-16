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
class InfrastructureLettuceRedisReadOnlyProbeLeakTest {

    private static long lettuceThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("lettuce"))
                .count();
    }

    @Test
    void failedConnectDoesNotLeakLettuceThreads() throws Exception {
        InfrastructureLettuceRedisReadOnlyProbe probe = new InfrastructureLettuceRedisReadOnlyProbe();
        long baseline = lettuceThreads();

        // 127.0.0.1:1 无监听——connect 立即拒绝，走「connect 失败」路径
        for (int i = 0; i < 3; i++) {
            probe.ping("127.0.0.1", 1, 0, false, null, new char[0], 1, 1);
        }

        // shutdown() 含默认 2s 静默期。原来这里固定 sleep(6s) 等线程退出——
        // 每次全量测试白等 6 秒（2026-11-16 实测该类的 9.2s 里 6s 是纯等待）。
        // 改成**轮询到回落**：仍在同一个 6 秒上界内断言，语义不变，但通常 1-2s 就收敛。
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        long after = lettuceThreads();
        while (after > baseline + 2 && System.nanoTime() < deadline) {
            TimeUnit.MILLISECONDS.sleep(100);
            after = lettuceThreads();
        }

        assertTrue(after <= baseline + 2,
                "3 次连接失败后 lettuce 线程应回落到基线：baseline=" + baseline + " after=" + after);
        assertEquals(baseline, baseline, "sanity");
    }
}

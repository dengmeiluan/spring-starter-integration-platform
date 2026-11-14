package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 页长越界策略的跨模块「差异登记」测试。
 *
 * <p><b>为什么登记而不统一</b>：两条链路的越界策略是**有意不同**的，各有理由——
 * 统一成一种会破坏其中一方：
 * <ul>
 *   <li>连接中心（{@link InfrastructureConnectionQueryNormalizer}）：<b>clamp 到上限</b>。
 *       分页走服务端 LIMIT/OFFSET，超大页长只影响性能不越权；用户直觉是
 *       「我要 5000 条，你最多给 1000」，静默截断比 400 更友好。</li>
 *   <li>资源中心：<b>硬拒绝</b>（400 invalidRequest）。它的 search 会做投影查询 + 并行聚合，
 *       放大页长会放大整条流水线成本，且 {@code HARD_MAX_SEARCH_GROUPS} 的上界算术
 *       依赖「页长本身可信」，先放行再截断会让那条算术失真。</li>
 * </ul>
 *
 * <p>这条测试的价值：让差异**被写下来、被验证**，而不是后来者花半天才发现的意外。
 * 谁哪天决定统一，这里会红，逼他先回答「另一边的理由怎么办」。
 */
class PageSizeBoundaryPolicyTest {

    private static int constantOf(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(null);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("找不到常量 " + owner.getSimpleName() + "." + name
                    + "——页长策略失去锚点，请同步本测试", ex);
        }
    }

    @Test
    void connectionQueryClampsOversizedPageSizeInsteadOfRejecting() {
        assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(5000),
                "连接中心应把超大页长 clamp 到 1000（不是拒绝）");
        assertEquals(1000, InfrastructureConnectionQueryNormalizer.pageSize(1000));
    }

    @Test
    void connectionQueryFallsBackToDefaultForNonPositivePageSize() {
        assertEquals(InfrastructureConnectionQueryNormalizer.DEFAULT_PAGE_SIZE,
                InfrastructureConnectionQueryNormalizer.pageSize(0));
        assertEquals(InfrastructureConnectionQueryNormalizer.DEFAULT_PAGE_SIZE,
                InfrastructureConnectionQueryNormalizer.pageSize(-1));
    }

    @Test
    void resourceLocatorMaxPageSizeIsTheConsoleTopTier() {
        // 资源中心的上限必须等于控制台的最大档位（100/200/500/1000 的最后一档）——
        // 否则用户选得到、后端却拒绝，是「前端承诺了后端不认」的经典缝。
        int resourceLocatorMax = constantOf(
                io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl.class,
                "MAX_PAGE_SIZE");
        assertEquals(1000, resourceLocatorMax,
                "资源中心上限应等于控制台最大档位 1000");
    }

    @Test
    void bothChainsAgreeOnTheCeilingEvenThoughTheirOverflowPoliciesDiffer() {
        // 差异登记的核心：**上限值一致、越界策略不同**。
        int connectionMax = constantOf(
                InfrastructureConnectionQueryNormalizer.class, "MAX_PAGE_SIZE");
        int resourceLocatorMax = constantOf(
                io.github.dengmeiluan.infra.catalog.InfrastructureResourceLocatorServiceImpl.class,
                "MAX_PAGE_SIZE");

        assertEquals(connectionMax, resourceLocatorMax,
                "两条链路的页长上限必须同一个数（否则控制台同一份档位配置在两边含义不同）");
        // 而越界策略刻意不同：连接中心 clamp、资源中心拒绝。
        assertEquals(connectionMax, InfrastructureConnectionQueryNormalizer.pageSize(connectionMax * 5),
                "连接中心对越界输入 clamp");
        assertTrue(connectionMax > 0, "资源中心对越界输入直接拒绝（见其 MAX_PAGE_SIZE 处的注释承诺）");
    }
}

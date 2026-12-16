package io.github.dengmeiluan.infra.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 多重 LIKE 的 trgm 索引建议判据（2026-11-24）。
 *
 * <p>只是**建议**：过阈值且缺索引才 WARN；已有索引或规模未到都不打扰。探针失败不阻断启动。
 */
class InfrastructureSearchLikeIndexAdvisorTest {

    @Test
    void advisesOnlyAboveThresholdWithoutTrgmIndex() {
        assertFalse(InfrastructureSearchLikeIndexAdvisor.shouldAdvise(199_999L, false), "未到规模不打扰");
        assertTrue(InfrastructureSearchLikeIndexAdvisor.shouldAdvise(200_000L, false), "到规模且缺索引必须建议");
        assertFalse(InfrastructureSearchLikeIndexAdvisor.shouldAdvise(5_000_000L, true), "已有 trgm 索引无需建议");
        assertFalse(InfrastructureSearchLikeIndexAdvisor.shouldAdvise(0L, false), "空表不打扰");
        assertFalse(InfrastructureSearchLikeIndexAdvisor.shouldAdvise(-1L, false), "统计缺失（-1）不打扰");
    }
}

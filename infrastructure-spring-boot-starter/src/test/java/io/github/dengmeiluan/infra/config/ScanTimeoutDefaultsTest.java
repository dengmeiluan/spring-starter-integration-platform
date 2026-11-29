package io.github.dengmeiluan.infra.config;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanBatch;
import io.github.dengmeiluan.infra.catalog.InfrastructureScanStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-29 2.0.370：扫描墙钟与失败耗时语义门禁。
 *
 * <p>产线证据：qa 多个 MYSQL/POLARDB 来源反复 {@code SOURCE_TIMEOUT} 且
 * {@code durationMillis=0}。两层根因——（1）单来源墙钟默认 30s，而产线成功扫描
 * 实测 p99 已到 21.7s（ROCKETMQ）/17.7s（MYSQL），并发+大库直接翻墙；
 * （2）已执行超时的失败批沿用 {@code failed(code, at)} 的 0ms，而 0ms 是本仓
 * 「从未执行」哨兵，运维会把真超时误读成没跑（违反「未执行 ≠ 超时」判例）。</p>
 */
class ScanTimeoutDefaultsTest {

    @Test
    void scanWallClockMustAccommodateObservedLargeScans() {
        InfrastructureModuleProperties properties = new InfrastructureModuleProperties();
        int wall = properties.getResourceCatalog().getScanTimeoutSeconds();
        assertTrue(wall >= 120,
                "单来源墙钟默认必须容纳产线实测 21.7s 扫描 + 大库/并发余量，实际=" + wall);
        assertTrue(wall <= 600, "墙钟上限 600s，防单来源永久占住扫描线程，实际=" + wall);
    }

    @Test
    void executedTimeoutFailureCarriesMeasuredDuration() {
        Instant attemptedAt = Instant.parse("2026-11-29T09:00:00Z");
        InfrastructureScanBatch timedOut = InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_TIMEOUT, attemptedAt, 30_000L);
        assertEquals(InfrastructureScanStatus.FAILED, timedOut.getStatus());
        assertEquals(30_000L, timedOut.getDurationMillis(),
                "已执行的超时批必须记真实耗时；0ms 只留给从未执行的 SOURCE_BUSY");

        InfrastructureScanBatch neverRan = InfrastructureScanBatch.failed(
                InfrastructureCatalogErrorCode.SOURCE_BUSY, attemptedAt);
        assertEquals(0L, neverRan.getDurationMillis(),
                "从未执行的失败保持 0ms 哨兵值（未执行 ≠ 超时）");
    }
}

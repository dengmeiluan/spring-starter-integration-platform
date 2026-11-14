package io.github.dengmeiluan.infra.catalog;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link InfrastructureScanCoverage} 合约测试——输入边界验证与值对象不变式。
 */
class InfrastructureScanCoverageTest {

    @Test
    void computesUnscheduledAsRegistryMinusScanned() {
        // 已登记 10 个来源,其中 SUCCESS 3 / PARTIAL 2 / FAILED 1,则 6 个已调度,4 个未调度
        InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(10, Arrays.asList(
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 3),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 2),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 1)
        ));

        assertEquals(10, coverage.getRegisteredSourceCount());
        assertEquals(3, coverage.getSuccessCount());
        assertEquals(2, coverage.getPartialCount());
        assertEquals(1, coverage.getFailedCount());
        assertEquals(4, coverage.getUnscheduledCount());
    }

    @Test
    void neverReportsNegativeUnscheduledWhenScanStateOutrunsRegistry() {
        // scan_state 有 10 行,但已登记来源只有 7 个(可能刚退役了 3 个)——未调度数不得为负
        InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(7, Arrays.asList(
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 6),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 3),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 1)
        ));

        assertEquals(0, coverage.getUnscheduledCount(), "扫描状态行数超出已登记来源时,未调度数应为 0 而非负数");
    }

    @Test
    void emptyRegistryProducesZeroAcrossAllMetrics() {
        // 无已登记来源时,所有维度为 0
        InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(0, Collections.emptyList());
        assertEquals(0, coverage.getRegisteredSourceCount());
        assertEquals(0, coverage.getSuccessCount());
        assertEquals(0, coverage.getPartialCount());
        assertEquals(0, coverage.getFailedCount());
        assertEquals(0, coverage.getUnscheduledCount());
    }

    @Test
    void countsAllThreeStatusesSeparately() {
        // 验证三种已知状态各自计数互不混淆
        InfrastructureScanCoverage coverage = InfrastructureScanCoverage.of(20, Arrays.asList(
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.SUCCESS, 8),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.PARTIAL, 5),
            new InfrastructureScanCoverage.StatusCount(InfrastructureScanStatus.FAILED, 3)
        ));

        assertEquals(20, coverage.getRegisteredSourceCount());
        assertEquals(8, coverage.getSuccessCount());
        assertEquals(5, coverage.getPartialCount());
        assertEquals(3, coverage.getFailedCount());
        assertEquals(4, coverage.getUnscheduledCount(), "20 已登记 - 16 已扫描 = 4 未调度");
    }
}

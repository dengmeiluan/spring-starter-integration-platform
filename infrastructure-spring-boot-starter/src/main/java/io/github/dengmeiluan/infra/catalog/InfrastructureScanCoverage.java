package io.github.dengmeiluan.infra.catalog;

import lombok.Value;

import java.util.List;

/**
 * 资源扫描覆盖率汇总——前端 Hero 区「收录状态」卡片的数据源。
 * <p>
 * 四档状态计数 + 未调度数,由 mapper 聚合 scan_state 行后,再与已登记来源数比对得出。
 * 设计约束:已登记来源总数来自授权筛选后的 allowed 清单——值对象不能从 mapper 直接 count,
 * 否则会算上调用方无权限看到的来源(授权泄漏)。
 *
 * @see InfrastructureResourceScanStateMapper#aggregateStatusCounts()
 */
@Value
public class InfrastructureScanCoverage {

    /**
     * 已登记来源总数(授权筛选后)——分母。
     */
    int registeredSourceCount;

    /**
     * SUCCESS 状态来源数。
     */
    int successCount;

    /**
     * PARTIAL 状态来源数。
     */
    int partialCount;

    /**
     * FAILED 状态来源数。
     */
    int failedCount;

    /**
     * 未调度来源数 = 已登记总数 - (success + partial + failed + 其他已有 scan_state 行的状态)。
     * <p>
     * 部署时序窗口:后端可能识别新状态但前端未识别——该状态的行数仍计入「已调度」(有 scan_state 记录),
     * 不计入未调度,确保新旧版本混部期间看板不炸。
     * <p>
     * 边界:scan_state 行数超出已登记来源时(来源刚退役但 scan_state 未清理),未调度数为 0 而非负数。
     */
    int unscheduledCount;

    /**
     * 从 mapper 聚合结果构造覆盖率汇总。
     *
     * @param registeredSourceCount 已登记来源总数(授权筛选后,调用方自行计算)
     * @param statusCounts          scan_state 按状态聚合的计数(mapper 返回)
     * @return 覆盖率汇总,未调度数已计算
     */
    public static InfrastructureScanCoverage of(
        int registeredSourceCount,
        List<StatusCount> statusCounts
    ) {
        int success = 0;
        int partial = 0;
        int failed = 0;
        int totalScanned = 0;

        for (StatusCount count : statusCounts) {
            totalScanned += count.getCount();
            InfrastructureScanStatus status = count.getStatus();
            if (status == InfrastructureScanStatus.SUCCESS) {
                success = count.getCount();
            } else if (status == InfrastructureScanStatus.PARTIAL) {
                partial = count.getCount();
            } else if (status == InfrastructureScanStatus.FAILED) {
                failed = count.getCount();
            }
            // 未识别状态仍计入 totalScanned,不炸看板——部署时序窗口容忍新状态
        }

        int unscheduled = Math.max(0, registeredSourceCount - totalScanned);

        return new InfrastructureScanCoverage(
            registeredSourceCount,
            success,
            partial,
            failed,
            unscheduled
        );
    }

    /**
     * mapper 聚合结果的行结构——一个状态对应一个计数。
     */
    @Value
    public static class StatusCount {
        InfrastructureScanStatus status;
        int count;
    }
}

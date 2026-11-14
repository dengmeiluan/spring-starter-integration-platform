package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 来源粒度扫描覆盖度（授权筛选后的可见来源集）——资源中心空态「首轮扫描实况」
 * 与凭据失败清单的数据源。
 * <p>
 * 授权纪律：分母是调用方可见来源（服务层按 allowed 清单计算），不做全表 count；
 * 聚合查询为空/无可见来源时下发 null，前端按「覆盖度不可考」回退既有文案，不编造进度。
 */
@Value
public class InfrastructureResourceScanCoverageVO {
    int registeredSourceCount;
    int successCount;
    int partialCount;
    int failedCount;
    int unscheduledCount;
    /** 非 SUCCESS 且带错误信息的来源（连续失败降序，封顶 20）——前端区分瞬时/持续。 */
    List<FailureSource> failureSources;

    public InfrastructureResourceScanCoverageVO(
            int registeredSourceCount,
            int successCount,
            int partialCount,
            int failedCount,
            int unscheduledCount,
            List<FailureSource> failureSources) {
        this.registeredSourceCount = registeredSourceCount;
        this.successCount = successCount;
        this.partialCount = partialCount;
        this.failedCount = failedCount;
        this.unscheduledCount = unscheduledCount;
        this.failureSources = immutableCopy(failureSources);
    }

    /** 失败来源行——凭据失败清单投影的最小字段集。 */
    @Value
    public static class FailureSource {
        String locatorConnectionId;
        /** InfrastructureScanStatus 枚举名（SUCCESS 不进本清单）。 */
        String status;
        String errorCode;
        String errorSummary;
        Integer consecutiveFailures;
    }

    private static <T> List<T> immutableCopy(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(
                values == null ? Collections.emptyList() : values));
    }
}

package io.github.dengmeiluan.infra.catalog;

import java.time.LocalDateTime;

/**
 * 扫描失败来源指数退避（T14/D4）：连续失败 n 次后，下次可调度时间为
 * now + min(300 × 2^(n-1), maxBackoffSeconds)——5min→10→20→40→60min 封顶；
 * 成功（SUCCESS，或 PARTIAL 且有实质产出——2026-09-18 起仅 INSTANCE 行不算，
 * 见 InfrastructureResourceCatalogServiceImpl#applyBackoff）即复位。纯函数，DB 无关，可单测。
 */
public final class ScanBackoffPolicy {

    /** 基准间隔：与调度周期 scan-fixed-delay-millis（默认 5min）对齐。 */
    static final long BASE_SECONDS = 300L;

    private ScanBackoffPolicy() {
    }

    public static final class Decision {
        private final int consecutiveFailures;
        private final LocalDateTime nextAttemptAfter;

        Decision(int consecutiveFailures, LocalDateTime nextAttemptAfter) {
            this.consecutiveFailures = consecutiveFailures;
            this.nextAttemptAfter = nextAttemptAfter;
        }

        public int getConsecutiveFailures() {
            return consecutiveFailures;
        }

        public LocalDateTime getNextAttemptAfter() {
            return nextAttemptAfter;
        }
    }

    public static Decision next(int currentFailures, boolean success,
                                LocalDateTime now, int maxBackoffSeconds) {
        if (now == null || maxBackoffSeconds < BASE_SECONDS) {
            throw new IllegalArgumentException("now required and maxBackoffSeconds must be >= 300");
        }
        if (success) {
            return new Decision(0, null);
        }
        int failures = Math.max(0, currentFailures) + 1;
        // 移位上限保护：2^20 已远超任何封顶值，避免长连败移位溢出
        long delaySeconds = Math.min(BASE_SECONDS << Math.min(failures - 1, 20), maxBackoffSeconds);
        return new Decision(failures, now.plusSeconds(delaySeconds));
    }
}

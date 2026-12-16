package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.time.Instant;

@Value
public class InfrastructureConnectionSourceStatusVO {
    String sourceKey;
    String sourceDisplayName;
    boolean configured;
    boolean available;
    boolean stale;
    Instant lastAttemptAt;
    Instant lastSuccessfulAt;
    int recordCount;
    String reasonCode;
    /**
     * Plan2-B1：连接健康域文案唯一来源=InfrastructureHealthNarrative，随行下发；
     * 流程域码（如 SOURCE_REFRESH_FAILED，讲「刷新任务怎么了」）不在 narrative 内，
     * 本字段为 null，由前端流程文案表兜底。
     */
    String reasonText;
    /** T16：本次刷新耗时（毫秒；可空——历史快照回放行可能没有）。 */
    Long durationMillis;
}

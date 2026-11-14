package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.entity.InfrastructureConnectionSnapshotRecord;

/**
 * 把健康结论投影到快照记录行上。
 *
 * 拆成独立类而非写进 SnapshotStoreImpl，是为了让「派生逻辑」可以脱离数据库单测——
 * SnapshotStoreImpl 依赖 Mapper 与事务，而这段逻辑本身是纯的。
 */
public final class InfrastructureConnectionSnapshotHealthProjector {

    private InfrastructureConnectionSnapshotHealthProjector() {
    }

    /**
     * @param row         已 set 完 parseStatus / connectivityStatus / environment / reasonCode 的记录行
     * @param secretState 凭据状态（来自解析结果，不落 record 独立列）
     * @param proofStatus 权限证明状态（来自连接能力，默认 UNPROVEN）
     */
    public static void project(InfrastructureConnectionSnapshotRecord row,
                               String secretState,
                               String proofStatus) {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                row.getParseStatus(),
                row.getConnectivityStatus(),
                secretState,
                proofStatus,
                row.getEnvironment(),
                row.getReasonCode());
        InfrastructureHealthNarration narration = InfrastructureHealthNarrative.narrate(verdict);

        row.setHealthState(verdict.state().name());
        row.setHealthReasonCode(verdict.reasonCode());
        row.setHealthReasonText(narration.reasonText());
        row.setHealthNextAction(verdict.nextActionCode());
    }
}

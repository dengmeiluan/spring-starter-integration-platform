package io.github.dengmeiluan.infra.vo;

import lombok.Value;

import java.util.List;

/**
 * 陈旧来源刷新回执（2026-11-25，2.0.159）。
 *
 * <p>回答「哪些旧了、这次刷了哪些、结果如何」。{@code dryRun=true} 时只给计划不扫：
 * 选源与真实执行走同一套判定，dryRun 只是跳过执行这一步。</p>
 *
 * <p>语义纪律：{@code neverScanned=true}（无状态行）与「刚扫过」是两件事；
 * {@code skippedBackoff} 只计「本该候选但处于退避期」的来源，不混入「本来就新」。</p>
 */
@Value
public class InfrastructureStaleRefreshVO {

    int windowSeconds;
    List<String> environments;
    boolean dryRun;
    /** 陈旧候选总数（执行前，未截断）。 */
    int candidates;
    /** 本次选中执行的来源数（≤ maxSources）。 */
    int selected;
    boolean truncated;
    int refreshed;
    int partial;
    int failed;
    /** 未过期被跳过的来源数。 */
    int skippedFresh;
    /** 退避期未到被跳过的来源数。 */
    int skippedBackoff;
    List<Row> rows;

    @Value
    public static class Row {
        String sourceKey;
        String environment;
        String productType;
        /** 元数据年龄（秒）；null=从未扫描。 */
        Long ageSeconds;
        boolean neverScanned;
        /** SUCCESS / PARTIAL / FAILED / PLANNED（dryRun）/ SKIPPED。 */
        String outcome;
    }
}

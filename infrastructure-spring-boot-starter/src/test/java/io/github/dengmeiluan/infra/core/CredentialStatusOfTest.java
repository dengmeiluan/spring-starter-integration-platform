package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 凭据状态分档门禁（2026-11-28）。
 *
 * <p>线上实测：329 条连接里 30 条的 {@code credentialStatus} 是 null
 * （ROCKETMQ 15 条居多，healthReasonCode 全是 VERIFICATION_NOT_APPLICABLE），
 * 用户在「凭据状态」任何一档都筛不到它们——等于这些连接在按凭据排查时消失。
 *
 * <p>根因：{@code credentialStatusOf} 的 {@code proofStatus} 为 null 时**原样返回 null**，
 * 而 {@link InfrastructureConnectionCapabilities} 对同一个值的归一口径是 null→UNPROVEN。
 * 两处默认值不一致，这个类之前没有任何测试。
 */
class CredentialStatusOfTest {

    @Test
    void nullProofDegradesToUnprovenInsteadOfNull() {
        assertEquals("UNPROVEN",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf(null, null),
                "null 证明状态必须归一到 UNPROVEN——返回 null 会让该行在凭据筛选里消失");
    }

    @Test
    void blankProofAlsoDegradesToUnproven() {
        assertEquals("UNPROVEN",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf("  ", null));
    }

    @Test
    void nullProofWithUnreachableReasonStillClassifies() {
        // 线上 30 条的主要形态：proof 缺失 + 健康原因不可用 → 应落到「验证未通过」档
        assertEquals("UNPROVEN_UNREACHABLE",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf(
                        null, "TARGET_UNREACHABLE"));
        assertEquals("UNPROVEN_UNREACHABLE",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf(
                        null, "AUTH_PERMISSION_LIMITED"));
    }

    @Test
    void nullProofInProductionPrecheckBucket() {
        assertEquals("UNPROVEN_PRECHECK",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf(
                        null, "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED"));
    }

    @Test
    void provenValuesPassThroughUnchanged() {
        assertEquals("PROVEN",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf("PROVEN", "AUTH_FAILED"),
                "已证明的状态不被健康原因改写");
        assertEquals("NOT_APPLICABLE",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf("NOT_APPLICABLE", null));
    }

    @Test
    void explicitUnprovenStillClassifiesByReason() {
        assertEquals("UNPROVEN_UNREACHABLE",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf("UNPROVEN", "AUTH_FAILED"));
        assertEquals("UNPROVEN",
                InfrastructureConnectionSnapshotStoreImpl.credentialStatusOf("UNPROVEN", "SOMETHING_ELSE"));
    }
}

package io.github.dengmeiluan.infra.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 健康派生（纯函数，无依赖、无副作用）。
 *
 * 背景：此前后端只存 parseStatus / connectivityStatus / secretState 三个原始状态，
 * 从不给出「这条能不能用」的结论，前端只能把三个状态各摊一列让用户脑内合成
 * （248 行里 245 行显示绿点，零信息量），并在 connectionsView.ts 中散落 9 处
 * 复制粘贴的判定。本类是那段逻辑的唯一归宿。
 *
 * 判定顺序即契约：首条命中即返回，顺序由 InfrastructureConnectionHealthTest 锁死。
 * 排序原则是「离取用最近的阻塞优先」——解析失败比生产审批更根本，
 * 因为解析不出来时连审批都没有意义。
 */
public final class InfrastructureConnectionHealth {

    // 刻意用 HashSet 而非不可变集合：入参可能为 null，而 ImmutableCollections 的
    // contains(null) 会抛 NPE，第 6 条判定又排在第 9 条的 null 短路之前。
    private static final Set<String> PRODUCTION_ENVIRONMENTS = setOf("prd", "prod", "production");
    private static final Set<String> UNREACHABLE_STATUSES = setOf("UNREACHABLE", "AUTH_FAILED");
    private static final Set<String> PENDING_STATUSES = setOf("NOT_VERIFIED", "VERIFYING");
    private static final String NONE = "NONE";

    private static Set<String> setOf(String... values) {
        return Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(values)));
    }

    private InfrastructureConnectionHealth() {
    }

    public static InfrastructureHealthVerdict evaluate(String parseStatus,
                                                       String connectivityStatus,
                                                       String secretState,
                                                       String permissionProofStatus,
                                                       String environment,
                                                       String existingReasonCode) {
        String parse = upper(parseStatus);
        String connectivity = upper(connectivityStatus);
        String secret = upper(secretState);
        String proof = upper(permissionProofStatus);

        if ("ERROR".equals(parse)) {
            String reason = existingReasonCode == null || existingReasonCode.trim().isEmpty()
                    ? "REQUIRED_FIELDS_MISSING"
                    : existingReasonCode;
            return verdict(InfrastructureConnectionHealthState.BLOCKED, reason, "VIEW_SOURCE_CONFIG");
        }
        if ("UNKNOWN".equals(parse)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "UNSUPPORTED_LAYOUT", "VIEW_SOURCE_CONFIG");
        }
        if ("MISSING".equals(secret)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED, "CREDENTIAL_FIELD_MISSING", "COMPLETE_CREDENTIAL");
        }
        // 二百九十七批：NONE=免密合法形态，不需要凭据——不拦，继续走连通性判定
        if ("NONE".equals(secret)) {
            // 免密连接无凭据可验证：有连通性结论按连通性走，否则视为健康（能被
            // 解析出来的免密连接本身就是可用配置）
            if (connectivity == null || PENDING_STATUSES.contains(connectivity)) {
                return verdict(InfrastructureConnectionHealthState.HEALTHY, null, NONE);
            }
        }
        if ("POLICY_BLOCKED".equals(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED, "VERIFICATION_POLICY_BLOCKED", NONE);
        }
        if (isProduction(environment) && "UNPROVEN".equals(proof)) {
            return verdict(InfrastructureConnectionHealthState.BLOCKED,
                    "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "READONLY_PRECHECK");
        }
        if (UNREACHABLE_STATUSES.contains(connectivity)) {
            String reason = "AUTH_FAILED".equals(connectivity) ? "AUTH_FAILED" : "TARGET_UNREACHABLE";
            return verdict(InfrastructureConnectionHealthState.DEGRADED, reason, "RETRY_VERIFY");
        }
        if ("PERMISSION_LIMITED".equals(connectivity)) {
            // 只读凭据形态不完整（探针未执行）与真实权限受限的叙事分化（301 批）。
            String reason = "READONLY_CREDENTIAL_INCOMPLETE".equals(existingReasonCode)
                    ? existingReasonCode : "AUTH_PERMISSION_LIMITED";
            return verdict(InfrastructureConnectionHealthState.DEGRADED, reason, "RETRY_VERIFY");
        }
        if ("UNSUPPORTED".equals(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_PRODUCT_UNSUPPORTED", NONE);
        }
        if (connectivity == null || PENDING_STATUSES.contains(connectivity)) {
            return verdict(InfrastructureConnectionHealthState.UNKNOWN, "VERIFICATION_NOT_APPLICABLE", "RUN_VERIFY");
        }
        return verdict(InfrastructureConnectionHealthState.HEALTHY, null, NONE);
    }

    private static InfrastructureHealthVerdict verdict(InfrastructureConnectionHealthState state,
                                                       String reasonCode,
                                                       String nextActionCode) {
        return new InfrastructureHealthVerdict(state, reasonCode, nextActionCode);
    }

    /**
     * 该环境是否属生产域 —— **委托给 {@link EnvironmentDomains} 的白名单判定**。
     *
     * <h3>2026-11-14 修正：原来只比固定枚举，漏判 staging / prod1</h3>
     * 旧实现是 {@code PRODUCTION_ENVIRONMENTS.contains(lower(environment))}，只认
     * {@code prd/prod/production}。而 {@code InfrastructureExportPolicy} 早在 2026-09-04
     * 就改成了 fail-closed 白名单（{@code EnvironmentDomains.isProductionDomain}）。
     * 两处口径不一致的直接后果：
     *
     * <p>本类里唯一用它的地方是「**生产域 + 未验证 → BLOCKED + 要求只读预检**」这条闸门。
     * 漏判意味着 {@code staging} / {@code prod1} / 任意未知名字的**未验证生产连接会跳过这条闸门**，
     * 被当作可继续操作——与「生产凭据只读预检」的整条策略相悖。
     *
     * <p>现在统一到同一处判据（白名单 fail-closed：只有 dev/qa/uat 是测试，其余含 null 一律生产），
     * 由 {@code ProductionClassificationConsistencyTest} 钉住三处一致。
     */
    private static boolean isProduction(String environment) {
        return EnvironmentDomains.isProductionDomain(environment);
    }

    private static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }
}

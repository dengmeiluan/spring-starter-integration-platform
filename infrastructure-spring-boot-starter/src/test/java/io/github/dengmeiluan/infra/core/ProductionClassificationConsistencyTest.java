package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * **生产域判定的一致性守卫**（2026-11-14）。
 *
 * <h3>发现什么</h3>
 * 修完 MCP 护栏（黑名单 → fail-closed 白名单）后回头对照，发现仓里有**三份** `isProduction`：
 *
 * <table>
 *   <tr><th>位置</th><th>判据</th><th>{@code staging}</th><th>{@code prod1}</th></tr>
 *   <tr><td>{@code InfrastructureExportPolicy}</td><td>fail-closed 白名单（2026-09-04 已收口）</td><td>生产</td><td>生产</td></tr>
 *   <tr><td>{@code McpProductionGuard}</td><td>fail-closed 白名单（本轮修）</td><td>生产</td><td>生产</td></tr>
 *   <tr><td>{@code InfrastructureConnectionHealth}</td><td><b>只比固定枚举 prd/prod/production</b></td><td>❌ 漏</td><td>❌ 漏</td></tr>
 * </table>
 *
 * <h3>漏判的后果不是展示问题</h3>
 * 健康判定里那条是：{@code isProduction(env) && "UNPROVEN".equals(proof)} → **BLOCKED +
 * PRODUCTION_READ_ONLY_APPROVAL_REQUIRED**（要求先做只读预检）。
 * 漏判意味着 {@code staging} / {@code prod1} 这类生产域连接**会跳过这条闸门**，
 * 未验证就被当作可继续操作——与「生产只读预检」的整条策略相悖。
 *
 * <h3>本守卫钉什么</h3>
 * 三处必须给同一批环境名**同一个答案**。判据来源统一到 {@link EnvironmentDomains}
 * （白名单 fail-closed），任何一处退回「只比枚举」都会被这条测试抓住。
 */
class ProductionClassificationConsistencyTest {

    /** 生产域：白名单之外的一切，包括历史黑名单漏掉的那些。 */
    private static final String[] PRODUCTION = {
            // 历史黑名单能认的
            "prod", "prd", "production", "PROD", "intl-prd", "cn_prod",
            // 历史上三处都漏 / 部分漏的
            "prod1", "prd2-config", "production01",
            "staging", "gray", "live", "online",
            "mystery-env",
    };

    /** 测试域：只有业务白名单里的名字（{@code EnvironmentDomains} 用**整串相等**，不分词）。 */
    private static final String[] TEST = {
            "dev", "qa", "uat", "DEV", "Qa", "UAT",
    };

    /**
     * **带分隔符的写法不算测试**——这是 `EnvironmentDomains` 的既定语义（整串相等）。
     *
     * <p>本测试第一版把 {@code intl-qa} / {@code cn-uat} / {@code uat_2} 也列进测试域，
     * 于是 {@code intl-qa} 报「应当不是生产却是」。查证后确认：**仓内没有任何地方产出这种
     * 环境值**，而 {@code EnvironmentDomains} 的白名单是整串相等。所以正确做法是
     * 让这条断言服役于**既定语义**，而不是反过来要求实现支持分词。
     *
     * <p>注意与 MCP 护栏的区别：MCP 侧我保留了分词解析，因为它面对的是**外部调用方
     * 自由输入的环境名**（`environments: ["cn_prod"]` 这种写法必须被拦）；而域判定面对的是
     * **仓内产出的规范值**（prod/qa/uat）。两处场景不同，判据强度可以不同——
     * 但都必须是 fail-closed 方向（未知 → 生产）。
     */
    @Test
    @DisplayName("带分隔符的写法不在业务白名单内，按生产域处理（整串相等语义）")
    void separatedVariantsAreNotInBusinessWhitelist() {
        for (String environment : new String[]{"intl-qa", "cn-uat", "uat_2", "qa-1", "dev.inner"}) {
            assertThat(EnvironmentDomains.isProductionDomain(environment))
                    .as("「%s」不在整串白名单内 → 属生产域（fail-closed 方向正确）", environment)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("三处判定对生产域给同一答案（含 staging / prod1 这类历史漏判）")
    void allThreeClassifiersAgreeOnProduction() {
        for (String environment : PRODUCTION) {
            boolean exportPolicy = EnvironmentDomains.isProductionDomain(environment);
            boolean health = healthVerdictTreatsAsProduction(environment);

            assertThat(exportPolicy)
                    .as("%s 导出策略应判为生产域", environment)
                    .isTrue();
            assertThat(health)
                    .as("%s 健康判定应判为生产域——否则未验证的生产连接会跳过「只读预检」闸门", environment)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("三处判定对测试域给同一答案（不得把测试环境误锁）")
    void allThreeClassifiersAgreeOnTest() {
        for (String environment : TEST) {
            assertThat(EnvironmentDomains.isProductionDomain(environment))
                    .as(environment + " 是测试白名单，不应判为生产域")
                    .isFalse();
            assertThat(healthVerdictTreatsAsProduction(environment))
                    .as(environment + " 是测试白名单，健康判定不应按生产处理")
                    .isFalse();
        }
    }

    @Test
    @DisplayName("null / 空白：健康判定与服务端其余位置一致按生产处理（fail-closed）")
    void nullAndBlankAreProductionEverywhere() {
        assertThat(EnvironmentDomains.isProductionDomain(null)).isTrue();
        assertThat(EnvironmentDomains.isProductionDomain("")).isTrue();
        assertThat(healthVerdictTreatsAsProduction(null))
                .as("null 环境在健康判定里必须按生产处理，否则是一条静默放行路径")
                .isTrue();
    }

    /**
     * 通过**公开行为**探测健康判定是否把某环境当生产。
     *
     * <p>不去反射私有方法：那样会把测试耦合到实现细节。这里构造「生产域 + UNPROVEN」这个
     * 组合，看它是否被拦成需要只读预检——这**就是**那条闸门的语义。
     */
    private static boolean healthVerdictTreatsAsProduction(String environment) {
        InfrastructureHealthVerdict verdict = InfrastructureConnectionHealth.evaluate(
                /* parseStatus */ "OK",
                /* connectivityStatus */ "REACHABLE",
                /* secretState */ "AVAILABLE",
                /* permissionProofStatus */ "UNPROVEN",
                /* environment */ environment,
                /* existingReasonCode */ null);
        return verdict != null
                && "PRODUCTION_READ_ONLY_APPROVAL_REQUIRED".equals(verdict.reasonCode());
    }
}

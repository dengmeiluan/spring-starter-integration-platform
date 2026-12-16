package io.github.dengmeiluan.infra.core;

import java.util.Locale;

/**
 * 环境域判定的单一事实源（2026-09-04 安全收口，权限放大可疑点 1）。
 *
 * <p>历史上三处口径分裂：连接交付闸门只认 PRD/PROD/PRODUCTION 为生产（其余一律
 * TEST 跳闸门）、能力分类器与导出策略白名单 DEV/QA/UAT 为测试——中间环境
 * （PRE/STAGING/GRAY 等）在交付/导出侧被当测试放行，API 直调可绕生产闸门。
 * 收口后全站统一：<b>白名单 DEV/QA/UAT 为测试，其余一律按生产 fail-closed</b>
 * （大小写不敏感，两侧 trim）。产线穷举实证当前环境标签只有 prod/qa/uat，
 * 本收口对存量零行为变化，纯粹堵住未来中间环境的绕行面。
 */
public final class EnvironmentDomains {

    /** 凭据域落库值（proof 表按此分域），生产域固定 "PROD"、测试域固定 "TEST"。 */
    public static final String DOMAIN_PROD = "PROD";
    public static final String DOMAIN_TEST = "TEST";

    private EnvironmentDomains() {
    }

    /** 白名单判定：DEV/QA/UAT（大小写不敏感）为测试环境，其余（含 null/空）一律生产。 */
    public static boolean isTestEnvironment(String environment) {
        String value = environment == null ? ""
                : environment.trim().toUpperCase(Locale.ROOT);
        return "DEV".equals(value) || "QA".equals(value) || "UAT".equals(value);
    }

    /** 测试域之外一律生产域（fail-closed：未知/缺失环境按生产对待）。 */
    public static boolean isProductionDomain(String environment) {
        return !isTestEnvironment(environment);
    }

    /** 凭据域归一：测试 → DOMAIN_TEST，其余 → DOMAIN_PROD。 */
    public static String credentialDomainOf(String environment) {
        return isTestEnvironment(environment) ? DOMAIN_TEST : DOMAIN_PROD;
    }
}

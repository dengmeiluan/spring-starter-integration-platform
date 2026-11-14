package io.github.dengmeiluan.infra.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 环境域单一事实源（2026-09-04 安全收口，权限放大可疑点 1）：
 * 白名单 DEV/QA/UAT 之外一律生产 fail-closed——中间环境（STAGING/PRE/GRAY 等）
 * 不再被当测试跳过生产交付/导出闸门。
 */
class EnvironmentDomainsTest {

    @Test
    void whitelistOnlyEnvironmentsAreTest() {
        assertTrue(EnvironmentDomains.isTestEnvironment("dev"));
        assertTrue(EnvironmentDomains.isTestEnvironment("QA"));
        assertTrue(EnvironmentDomains.isTestEnvironment(" uat "));
        assertTrue(EnvironmentDomains.isTestEnvironment("Dev"));
    }

    @Test
    void everythingElseFailsClosedAsProduction() {
        // 历史三字面量生产拼写
        assertTrue(EnvironmentDomains.isProductionDomain("PRD"));
        assertTrue(EnvironmentDomains.isProductionDomain("PROD"));
        assertTrue(EnvironmentDomains.isProductionDomain("PRODUCTION"));
        // 中间环境（曾经的绕行面）
        assertTrue(EnvironmentDomains.isProductionDomain("STAGING"));
        assertTrue(EnvironmentDomains.isProductionDomain("pre"));
        assertTrue(EnvironmentDomains.isProductionDomain("GRAY"));
        // null/空/未知一律生产
        assertTrue(EnvironmentDomains.isProductionDomain(null));
        assertTrue(EnvironmentDomains.isProductionDomain(""));
        assertTrue(EnvironmentDomains.isProductionDomain("  "));
        assertTrue(EnvironmentDomains.isProductionDomain("UNKNOWN"));
        assertFalse(EnvironmentDomains.isProductionDomain("qa"));
    }

    @Test
    void credentialDomainNormalizesToFallbackSafeValues() {
        assertEquals(EnvironmentDomains.DOMAIN_TEST,
                EnvironmentDomains.credentialDomainOf("qa"));
        assertEquals(EnvironmentDomains.DOMAIN_TEST,
                EnvironmentDomains.credentialDomainOf("UAT"));
        assertEquals(EnvironmentDomains.DOMAIN_PROD,
                EnvironmentDomains.credentialDomainOf("prod"));
        // 收口核心断言：中间环境不再落 TEST 域
        assertEquals(EnvironmentDomains.DOMAIN_PROD,
                EnvironmentDomains.credentialDomainOf("STAGING"));
        assertEquals(EnvironmentDomains.DOMAIN_PROD,
                EnvironmentDomains.credentialDomainOf(null));
    }
}

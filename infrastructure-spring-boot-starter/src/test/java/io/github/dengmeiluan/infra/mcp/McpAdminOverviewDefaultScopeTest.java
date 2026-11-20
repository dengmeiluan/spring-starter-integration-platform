package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 2026-11-20 G5：面板总览（GET /api/infrastructure/mcp/overview）透出全局默认口径。
 *
 * <p>签发面板要能**展示**「新 key 的缺省档是什么」——否则宿主配了
 * {@code default-credential-scope=endpoint} 之后，签发人不传口径签出来的 key 是什么档
 * 只能靠读文档猜。透出的是<b>解析后的生效 wire 名</b>（未配置/配错 → full），
 * 不是原始配置串：面板要回答「实际会签出什么」，不是「yml 里写了什么」。
 */
class McpAdminOverviewDefaultScopeTest {

    private static McpProperties properties(String defaultScope) {
        McpProperties properties = new McpProperties();
        properties.setEnabled(true);
        if (defaultScope != null) {
            properties.setDefaultCredentialScope(defaultScope);
        }
        return properties;
    }

    @Test
    void overviewExposesConfiguredDefaultScopeAsEffectiveWireName() {
        Map<String, Object> overview = McpAdminOverview.of(properties("endpoint"),
                new McpToolRegistry(), "/mcp", null);
        assertEquals("endpoint", overview.get("defaultCredentialScope"),
                "配了默认档 → 透出生效 wire 名（签发面板据此展示缺省）");
    }

    @Test
    void overviewDefaultsToFullWhenUnsetOrMisconfigured() {
        assertEquals("full", McpAdminOverview.of(properties(null), new McpToolRegistry())
                        .get("defaultCredentialScope"),
                "未配置 → full（存量宿主零变化，但字段恒在——前端不用猜缺键）");
        assertEquals("full", McpAdminOverview.of(properties("  "), new McpToolRegistry())
                        .get("defaultCredentialScope"),
                "空白视为未配置");
        assertEquals("full", McpAdminOverview.of(properties("read-everything"), new McpToolRegistry())
                        .get("defaultCredentialScope"),
                "配错值 → 解析回落 full（与签发链 defaultCredentialScope 同判：生效口径永远可答）");
    }

    @Test
    void overviewAnswersFullWhenPropertiesAbsent() {
        assertEquals("full", McpAdminOverview.of(null, null).get("defaultCredentialScope"),
                "properties 为 null（未启用）也回答 full 而不是 null——概览端点必须恒可渲染");
    }
}

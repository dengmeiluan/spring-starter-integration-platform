package io.github.dengmeiluan.infra.mcp;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 运营面板的口径锁。
 *
 * <p>面板把「生产写永不出 MCP」这条不变量变成可验收的事实，所以它自己不能撒谎：
 * ① 永不回显 token；② 写动作按白名单判定（`session`/`diff` 不能被误标成写）；
 * ③ 生产写一律标 BLOCKED_BY_POLICY，而不是「建议不要」。
 */
class McpAdminOverviewTest {

    private static McpProperties properties(boolean enabled, McpProperties.Key... keys) {
        McpProperties properties = new McpProperties();
        properties.setEnabled(enabled);
        properties.setKeys(new ArrayList<McpProperties.Key>(Arrays.asList(keys)));
        return properties;
    }

    private static McpProperties.Key key(String name, String token, boolean allowWrite,
                                         String... permissions) {
        McpProperties.Key key = new McpProperties.Key();
        key.setName(name);
        key.setToken(token);
        key.setAllowWrite(allowWrite);
        key.setPermissions(new ArrayList<String>(Arrays.asList(permissions)));
        return key;
    }

    @Test
    void tokenNeverAppearsAnywhereInTheOverview() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true, key("cursor", "super-secret-token", false, "infra:connection:view")),
                new McpToolRegistry());

        String rendered = String.valueOf(overview);
        assertFalse(rendered.contains("super-secret-token"),
                "面板回显了 token——它是个 HTTP 端点，这会复制一份认证面到浏览器历史里");
        assertTrue(rendered.contains("tokenConfigured=true"),
                "仍然要告诉运维「这个 key 配了 token」，只是不给值");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) overview.get("keys");
        assertEquals(1, keys.size());
        assertEquals(true, keys.get(0).get("tokenConfigured"));
        assertFalse(keys.get(0).containsKey("token"));
    }

    @Test
    void emptyTokenIsReportedAsNotConfigured() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true, key("broken", "", false, "infra:connection:view")),
                new McpToolRegistry());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) overview.get("keys");
        assertEquals(false, keys.get(0).get("tokenConfigured"),
                "空 token 的 key 永远认证不了，面板要说出来");
    }

    @Test
    void productionWriteStanceIsAlwaysBlockedNotAdvised() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true, key("writer", "t", true, "infra:connection:refresh")),
                new McpToolRegistry());
        assertEquals("BLOCKED_BY_POLICY", overview.get("productionWrite"),
                "生产写必须是「不可能」而不是「不建议」——措辞软一级，运维就会去试");
    }

    @Test
    void writeActionsAreWhitelistedNotInferred() {
        // 只读动作不能被当成写：误标会让面板显示一个根本不存在的写入口
        for (String read : Arrays.asList("list", "search", "session", "list-namespaces",
                "list-configs", "get-config", "diff")) {
            assertFalse(McpAdminOverview.isWriteAction(read), read + " 是只读动作，不得标成写");
        }
        for (String write : Arrays.asList("refresh", "refresh-single", "create", "update", "delete")) {
            assertTrue(McpAdminOverview.isWriteAction(write), write + " 必须标成写");
        }
    }

    @Test
    void everyWriteActionInTheToolSurfaceCarriesTheBlockedPolicy() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true, key("w", "t", true, "infra:resource-locator:config")),
                new McpToolRegistry());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tools = (List<Map<String, Object>>) overview.get("tools");
        assertFalse(tools.isEmpty(), "工具面为空——面板会在任何部署里都显示 0 个工具");

        int writeCount = 0;
        for (Map<String, Object> tool : tools) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> actions = (List<Map<String, Object>>) tool.get("actionPolicy");
            for (Map<String, Object> action : actions) {
                if (Boolean.TRUE.equals(action.get("write"))) {
                    writeCount += 1;
                    assertEquals("BLOCKED_BY_POLICY", action.get("productionWrite"),
                            tool.get("name") + "." + action.get("action") + " 的写策略口径不对");
                } else {
                    assertEquals("NOT_APPLICABLE", action.get("productionWrite"),
                            "只读动作不该被贴生产写标签");
                }
            }
        }
        assertTrue(writeCount > 0, "工具面里没有任何写动作——面板的写策略列会全空，失去意义");
    }

    @Test
    void readOnlyToolsAreMarkedAndDoNotClaimWrites() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true), new McpToolRegistry());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tools = (List<Map<String, Object>>) overview.get("tools");
        Map<String, Object> session = tools.stream()
                .filter(tool -> "infra_session".equals(tool.get("name")))
                .findFirst().orElse(null);
        assertNotNull(session, "工具面里必须有 infra_session");
        assertEquals(true, session.get("readOnly"));
    }

    @Test
    void summaryCountsKeysWriteKeysAndTools() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true,
                        key("reader", "t1", false, "infra:connection:view"),
                        key("writer", "t2", true, "infra:connection:refresh",
                                "infra:resource-locator:config")),
                new McpToolRegistry());
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) overview.get("summary");
        assertEquals(2, summary.get("keys"));
        assertEquals(1, summary.get("writeKeys"));
        assertEquals(new McpToolRegistry().listDefinitions().size(), summary.get("tools"));

        @SuppressWarnings("unchecked")
        Set<String> permissions = (Set<String>) summary.get("permissions");
        assertEquals(3, permissions.size(), "权限并集应为 3 个（去重后）");
    }

    @Test
    void disabledMcpStillRendersHonestly() {
        Map<String, Object> overview = McpAdminOverview.of(properties(false), new McpToolRegistry());
        assertEquals(false, overview.get("enabled"), "关着就说关着——这是运维最需要看到的一条");
        assertEquals("/mcp", overview.get("endpoint"));
        assertNotNull(overview.get("protocolVersion"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) overview.get("keys");
        assertTrue(keys.isEmpty());
    }

    @Test
    void nullPropertiesDoesNotExplode() {
        Map<String, Object> overview = McpAdminOverview.of(null, null);
        assertEquals(false, overview.get("enabled"));
        assertNull(overview.get("serverName"));
        assertEquals(Collections.emptyList(), overview.get("tools"));
    }

    @Test
    void effectiveAllowWriteTracksTheConfiguredValueToday() {
        Map<String, Object> overview = McpAdminOverview.of(
                properties(true,
                        key("reader", "t1", false, "infra:connection:view"),
                        key("writer", "t2", true, "infra:connection:refresh")),
                new McpToolRegistry());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) overview.get("keys");
        assertEquals(false, keys.get(0).get("effectiveAllowWrite"));
        assertEquals(true, keys.get(1).get("effectiveAllowWrite"));
        // 两条口径并列存在：面板要能区分「配置说要写」与「服务端真放行」
        assertEquals(true, keys.get(1).get("allowWrite"));
    }
}

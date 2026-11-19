package io.github.dengmeiluan.infra.mcp;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

/**
 * McpToolingTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see McpToolInvokerTest
 * @see McpAdminOverviewTest
 * @see McpConfigCenterToolTest
 * @see McpP0HardeningTest
 * @see McpOutputSchemaTest
 */
@Suite
@SelectClasses({McpToolingTests.McpToolInvokerTest.class, McpToolingTests.McpAdminOverviewTest.class,
        McpToolingTests.McpConfigCenterToolTest.class, McpToolingTests.McpP0HardeningTest.class,
        McpToolingTests.McpOutputSchemaTest.class})
public final class McpToolingTests {
    private McpToolingTests() {
    }

    // ──── McpToolInvokerTest ────

    /** 三中心工具派发：权限 fail-closed、参数映射、资源 access scope 派生、secret 不可达。 */
    static class McpToolInvokerTest {

        private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
        private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);

        private static McpPrincipal principal(String... permissions) {
            return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new HashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        @Test
        void connectionsListRejectsWithoutConnectionView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_connections", "list", args()));
        }

        @Test
        void connectionsListMapsKeywordAndPaging() {
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("keyword", "order", "pageNum", "2", "pageSize", "5"));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertEquals("order", captor.getValue().getKeyword());
            assertEquals(2, captor.getValue().getPageNum());
            assertEquals(5, captor.getValue().getPageSize());
        }

        @Test
        void resourcesSearchBuildsScopeFromKeyPermissions() {
            when(resources.search(any(), any())).thenReturn(null);
            invoker.invoke(principal("infra:resource-locator:view", "infra:resource-locator:config"),
                    "infra_resources", "search", args("keyword", "orders"));
            ArgumentCaptor<InfrastructureAccessScope> scope =
                    ArgumentCaptor.forClass(InfrastructureAccessScope.class);
            verify(resources).search(any(), scope.capture());
            assertTrue(scope.getValue().isViewAllowed(), "viewAllowed 应为真（已前置校验）");
            assertTrue(scope.getValue().isConfigAllowed(), "configAllowed 应随 key 权限派生");
        }

        @Test
        void resourcesSearchRejectsUnknownEnumValue() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                            args("productTypes", Arrays.asList("__NOT_A_PRODUCT__"))));
        }

        @Test
        void resourceRefreshSingleRejectsWithoutAllowWrite() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:config"), "infra_resources", "refresh-single",
                            args("confirm", Boolean.TRUE, "resourceKey", "k")));
        }

        @Test
        void resourceRefreshSingleRequiresResourceKey() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_resources", "refresh-single",
                            args("confirm", Boolean.TRUE)));
        }

        @Test
        void resourceRefreshSingleInvokesServiceWhenAuthorized() {
            when(resources.detail(any(), any())).thenReturn(detail("qa"));
            when(resources.refreshSingleResource(any(), any())).thenReturn("QUEUED");
            invoker.invoke(writer("infra:resource-locator:config"), "infra_resources", "refresh-single",
                    args("confirm", Boolean.TRUE, "resourceKey", "k1"));
            verify(resources).refreshSingleResource(org.mockito.ArgumentMatchers.eq("k1"), any());
        }

        @Test
        void secretsAreNotReachableViaPlatformLinksTool() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:config"),
                            "infra_platform_links", "reveal", args()));
        }

        private static McpPrincipal writer(String... permissions) {
            return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), true);
        }

        @Test
        void connectionRefreshRejectsWithoutAllowWrite() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view", "infra:connection:refresh"),
                            "infra_connections", "refresh", args("confirm", Boolean.TRUE)));
        }

        @Test
        void connectionRefreshRejectsWithoutConfirm() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:connection:view", "infra:connection:refresh"),
                            "infra_connections", "refresh", args()));
        }

        @Test
        void connectionRefreshInvokesServiceWhenFullyAuthorized() {
            when(connections.refresh(any())).thenReturn(null);
            // 生产写禁令要求显式列出非生产环境：留空 = 全环境含生产 = 拒绝
            invoker.invoke(writer("infra:connection:view", "infra:connection:refresh"),
                    "infra_connections", "refresh",
                    args("confirm", Boolean.TRUE, "keyword", "order",
                            "environments", Arrays.asList("qa", "uat")));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).refresh(captor.capture());
            assertEquals("order", captor.getValue().getKeyword());
        }

        @Test
        void platformLinkCreateRejectsWithoutAllowWrite() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:config"),
                            "infra_platform_links", "create", args("confirm", Boolean.TRUE)));
        }

        @Test
        void platformLinkCreateRejectsWithoutConfirm() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"),
                            "infra_platform_links", "create", args()));
        }

        @Test
        void platformLinkCreateMapsFieldsWhenAuthorized() {
            when(platform.create(any())).thenReturn(null);
            invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links", "create",
                    args("confirm", Boolean.TRUE, "platformGroup", "g", "linkName", "n",
                            "environment", "test", "url", "https://x", "sortNo", "3"));
            ArgumentCaptor<InfrastructurePlatformLinkSaveRequest> captor =
                    ArgumentCaptor.forClass(InfrastructurePlatformLinkSaveRequest.class);
            verify(platform).create(captor.capture());
            assertEquals("n", captor.getValue().getLinkName());
            assertEquals("https://x", captor.getValue().getUrl());
            assertEquals(Integer.valueOf(3), captor.getValue().getSortNo());
        }

        @Test
        void platformLinkDeleteRequiresId() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"),
                            "infra_platform_links", "delete", args("confirm", Boolean.TRUE)));
        }

        @Test
        void platformLinkDeleteInvokesService() {
            // 生产写禁令会先回查既有行：给一条 qa 链接
            when(platform.list()).thenReturn(Arrays.asList(link(7L, "qa")));
            invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links", "delete",
                    args("confirm", Boolean.TRUE, "id", "7"));
            verify(platform).delete(7L);
        }

        // ══ 生产写禁令（硬不变量：读全部放行，写永不出生产）══════════════════════

        @Test
        void productionConnectionRefreshIsAlwaysRejected() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:connection:view", "infra:connection:refresh"),
                            "infra_connections", "refresh",
                            args("confirm", Boolean.TRUE, "environments", Arrays.asList("prod"))));
            assertTrue(ex.getMessage().contains("生产"), ex.getMessage());
            verify(connections, never()).refresh(any());
        }

        @Test
        void connectionRefreshWithoutEnvironmentsIsRejectedBecauseItMeansEveryEnvironment() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:connection:view", "infra:connection:refresh"),
                            "infra_connections", "refresh", args("confirm", Boolean.TRUE)));
            assertTrue(ex.getMessage().contains("非生产"),
                    "空 environments 必须给出改写指引：" + ex.getMessage());
            verify(connections, never()).refresh(any());
        }

        @Test
        void productionAliasesAreAllRecognizedAsProduction() {
            for (String environment : Arrays.asList("prod", "PROD", "prd", "production",
                    "intl-prd", "cn-prod", "pre_prod")) {
                assertTrue(McpProductionGuard.isProduction(environment),
                        environment + " 必须被判定为生产");
            }
            // 2026-11-14：判定改成 fail-closed 白名单（与 EnvironmentDomains 一致）后：
            // ① "product" 属于生产域（不在测试白名单里）；
            // ② "qa2" 这类**无分隔符数字后缀**切词后是单数量词元 qa2，不含 qa，
            //    因此按「未知名字」拦下——这是 fail-closed 的必然代价，已在
            //    McpProductionEnvironmentClassificationTest 里显式记录。
            //    若真有 qa2 环境，应显式加进 TEST_TOKENS。
            for (String environment : Arrays.asList("qa", "uat", "dev", "intl-qa", "cn-uat",
                    "uat_2", "test", "testing", "sit")) {
                assertFalse(McpProductionGuard.isProduction(environment),
                        environment + " 是测试白名单里的名字，不得被判为生产（否则测试环境被锁死）");
            }
            assertTrue(McpProductionGuard.isProduction("product"),
                    "product 不在测试白名单 → 按 fail-closed 判为生产");
        }

        @Test
        void resourceRefreshInProductionIsRejectedEvenWhenCallerClaimsNothing() {
            when(resources.detail(any(), any())).thenReturn(detail("prod"));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_resources",
                            "refresh-single", args("confirm", Boolean.TRUE, "resourceKey", "k1")));
            assertTrue(ex.getMessage().contains("生产"), ex.getMessage());
            verify(resources, never()).refreshSingleResource(any(), any());
        }

        @Test
        void resourceRefreshWithNoKnownLocationIsRejectedFailClosed() {
            when(resources.detail(any(), any())).thenReturn(detail());
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_resources",
                            "refresh-single", args("confirm", Boolean.TRUE, "resourceKey", "k1")));
            verify(resources, never()).refreshSingleResource(any(), any());
        }

        @Test
        void platformLinkCreateIntoProductionIsRejected() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links",
                            "create", args("confirm", Boolean.TRUE, "platformGroup", "g",
                                    "linkName", "n", "environment", "prod", "url", "https://x")));
            assertTrue(ex.getMessage().contains("生产"), ex.getMessage());
            verify(platform, never()).create(any());
        }

        @Test
        void platformLinkUpdateOfProductionRowIsRejectedEvenWhenMovingItToQa() {
            when(platform.list()).thenReturn(Arrays.asList(link(9L, "prod")));
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links",
                            "update", args("confirm", Boolean.TRUE, "id", "9",
                                    "platformGroup", "g", "linkName", "n",
                                    "environment", "qa", "url", "https://x")));
            verify(platform, never()).update(any(), any());
        }

        @Test
        void platformLinkDeleteOfProductionRowIsRejected() {
            when(platform.list()).thenReturn(Arrays.asList(link(11L, "prd")));
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links",
                            "delete", args("confirm", Boolean.TRUE, "id", "11")));
            verify(platform, never()).delete(any());
        }

        @Test
        void platformLinkUpdateOfQaRowIntoProductionIsRejected() {
            when(platform.list()).thenReturn(Arrays.asList(link(13L, "qa")));
            assertThrows(McpException.class, () ->
                    invoker.invoke(writer("infra:resource-locator:config"), "infra_platform_links",
                            "update", args("confirm", Boolean.TRUE, "id", "13",
                                    "platformGroup", "g", "linkName", "n",
                                    "environment", "prod", "url", "https://x")));
            verify(platform, never()).update(any(), any());
        }

        @Test
        void platformLinkReadIsStillAllowedForProductionRows() {
            // 读全部放行：生产读不经禁令（只读切片本来就是 MCP 的主用途）
            when(platform.list()).thenReturn(Arrays.asList(link(17L, "prod")));
            invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                    "list", args());
            verify(platform).list();
        }

        private static InfrastructurePlatformLinkVO link(Long id, String environment) {
            return new InfrastructurePlatformLinkVO(id, "g", "n", environment, "https://x",
                    "acc", false, "", 0, "tester", java.time.Instant.EPOCH);
        }

        private static InfrastructureResourceDetailVO detail(String... environments) {
            java.util.List<InfrastructureResourceLocationVO> locations = new java.util.ArrayList<>();
            for (String environment : environments) {
                locations.add(new InfrastructureResourceLocationVO(
                        "k1", environment, null, null, null, null, null, null, null,
                        null, null, null, null, java.util.Collections.emptyMap(), null));
            }
            return new InfrastructureResourceDetailVO(null, locations,
                    java.util.Collections.<io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO>emptyList());
        }
    }


    // ──── McpAdminOverviewTest ────

    /**
     * MCP 运营面板的口径锁。
     *
     * <p>面板把「生产写永不出 MCP」这条不变量变成可验收的事实，所以它自己不能撒谎：
     * ① 永不回显 token；② 写动作按白名单判定（`session`/`diff` 不能被误标成写）；
     * ③ 生产写一律标 BLOCKED_BY_POLICY，而不是「建议不要」。
     */
    static class McpAdminOverviewTest {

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
                    "list-groups", "list-configs", "get-config", "diff")) {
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
        void permissionMatrixTellsExactlyWhichStringIsMissing() {
            // 2026-11-18：一位超级管理员看不到「签发密钥」，页面上没有任何线索说明
            // 他缺的是 infra:mcp:key:issue 这个串（宿主库里根本没这一行权限点）。
            // 矩阵就是把「缺哪个串」变成可读事实。
            Map<String, Object> overview = McpAdminOverview.of(
                    properties(true, key("reader", "t1", false, "infra:connection:view")),
                    new McpToolRegistry(),
                    "/mcp",
                    java.util.Arrays.asList("infra:mcp:overview"));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> matrix = (List<Map<String, Object>>) overview.get("permissionMatrix");
            assertNotNull(matrix, "传了权限集合就必须输出矩阵");
            assertEquals(4, matrix.size(), "矩阵四项：总览/签发/撤销/管理他人");

            Map<String, Object> issue = matrix.stream()
                    .filter(row -> "issue".equals(row.get("key"))).findFirst().orElse(null);
            assertNotNull(issue);
            assertEquals("infra:mcp:key:issue", issue.get("permission"));
            assertEquals(Boolean.FALSE, issue.get("granted"), "只有 overview 时必须显示缺 key:issue");

            Map<String, Object> view = matrix.stream()
                    .filter(row -> "overview".equals(row.get("key"))).findFirst().orElse(null);
            assertEquals(Boolean.TRUE, view.get("granted"));
        }

        @Test
        void permissionMatrixIsAbsentWhenCallerPermissionsUnknown() {
            // 不知道调用者权限时**不输出**矩阵：宁可不说，也不冤枉谁缺权限。
            Map<String, Object> overview = McpAdminOverview.of(properties(true), new McpToolRegistry(), "/mcp");
            assertNull(overview.get("permissionMatrix"));
        }

        @Test
        void permissionMatrixOnlyListsPermissionsTheBackendActuallyChecks() {
            // 曾经前端 gate 过 infra:mcp:key:audit，后端从来没定义它——
            // 「前端要求一个无法被授予的权限」是纯误导，矩阵里不许出现这种串。
            Map<String, Object> overview = McpAdminOverview.of(
                    properties(true), new McpToolRegistry(), "/mcp", java.util.Collections.<String>emptyList());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> matrix = (List<Map<String, Object>>) overview.get("permissionMatrix");
            for (Map<String, Object> row : matrix) {
                String permission = String.valueOf(row.get("permission"));
                assertTrue(permission.startsWith("infra:mcp:"), "权限串前缀必须是 infra:mcp:");
                assertFalse("infra:mcp:key:audit".equals(permission), "phantom 权限不许进矩阵");
            }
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
        void overviewExposesResourcesTemplatesAndPrompts() {
            Map<String, Object> overview = McpAdminOverview.of(properties(true), new McpToolRegistry());

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> resources = (List<Map<String, Object>>) overview.get("resources");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> templates = (List<Map<String, Object>>) overview.get("resourceTemplates");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> prompts = (List<Map<String, Object>>) overview.get("prompts");

            assertNotNull(resources, "overview 缺 resources——面板只能显示「—」，与 P3 已交付的资源面不符");
            assertNotNull(templates, "overview 缺 resourceTemplates");
            assertNotNull(prompts, "overview 缺 prompts");
            assertEquals(McpResourceRegistry.list().size(), resources.size());
            assertEquals(McpResourceRegistry.templates().size(), templates.size());
            assertEquals(McpPromptRegistry.list().size(), prompts.size());

            // 计数与列表同源：另起一个数字就会和列表漂移
            @SuppressWarnings("unchecked")
            Map<String, Object> summary = (Map<String, Object>) overview.get("summary");
            assertEquals(resources.size(), summary.get("resources"));
            assertEquals(templates.size(), summary.get("resourceTemplates"));
            assertEquals(prompts.size(), summary.get("prompts"));
        }

        @Test
        void resourcesAndPromptsDoNotLeakSecrets() {
            Map<String, Object> overview = McpAdminOverview.of(properties(true), new McpToolRegistry());
            String rendered = String.valueOf(overview).toLowerCase();
            for (String forbidden : Arrays.asList("password", "secret", "token=", "keyhash")) {
                assertFalse(rendered.contains(forbidden),
                        "overview 的资源/提示词面泄漏了敏感字段：" + forbidden);
            }
        }

        @Test
        void configuredEndpointPathIsReportedVerbatim() {
            McpProperties properties = properties(true);
            properties.setPath("/infra-mcp");
            Map<String, Object> overview = McpAdminOverview.of(properties, new McpToolRegistry());
            assertEquals("/infra-mcp", overview.get("endpoint"),
                    "quotehub 等多 MCP 宿主必须复制实际路径，不能把另一个 starter 的 /mcp 写回去");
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


    // ──── McpConfigCenterToolTest ────

    static class McpConfigCenterToolTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);

        @Test
        void registryExposesThreeReadOnlyActions() {
            McpToolDefinition definition = new McpToolRegistry().find("infra_config_center");
            assertNotNull(definition, "infra_config_center 必须已注册");
            assertTrue(definition.isReadOnly(), "配置中心不得有写动作");
        // 2026-11-19：新增 list-groups（跨命名空间分组索引，只读）——外部调用方最常问
        // 「有哪些分组 / 某关键字下有哪些分组」，list-configs 需要先知道 namespaceId 且只回 Data ID，不能替代。
            assertEquals(new LinkedHashSet<String>(
                            java.util.Arrays.asList("list-namespaces", "list-groups", "list-configs", "get-config", "diff")),
                    new LinkedHashSet<String>(definition.getActions()));
        }

        @Test
        void registryNeverCarriesConfigContentInItsSchemaDescriptions() {
            McpToolDefinition definition = new McpToolRegistry().find("infra_config_center");
            String rendered = String.valueOf(definition.getInputSchema());
            assertTrue(rendered.contains("namespaceId"));
            assertTrue(rendered.contains("dataId"));
        }

        @Test
        void invokingWithoutConfigViewPermissionIsDenied() {
            McpToolInvoker invoker = invoker();
            McpException ex = assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith(), "infra_config_center", "list-namespaces",
                            new LinkedHashMap<String, Object>()));
            assertNotNull(ex);
        }

        @Test
        void listNamespacesIsAllowedWithConfigViewPermissionAndCarriesScope() {
            when(service.listNamespaces()).thenReturn(Collections.singletonList(
                    InfrastructureConfigNamespaceVO.builder().namespaceId("n1").namespaceName("qa")
                            .environment("qa").configCount(3).scope("ALL").build()));
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-namespaces", new LinkedHashMap<String, Object>());

            assertTrue(String.valueOf(result).contains("ALL"));
        }

        @Test
        void disabledConfigCenterSaysSoInsteadOfPretendingTheActionDoesNotExist() {
            McpToolInvoker invoker = new McpToolInvoker(
                    mock(InfrastructurePlatformLinkService.class),
                    mock(InfrastructureConnectionService.class),
                    mock(InfrastructureResourceLocatorService.class));
            McpException ex = assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "get-config", new LinkedHashMap<String, Object>()));
            // 报错必须指向「未启用」而不是「action 不支持」，否则排查方向跑偏
            assertTrue(String.valueOf(ex.getMessage()).contains("未启用"),
                    "实际=" + ex.getMessage());
        }

        @Test
        void getConfigWithoutServiceFailsClosedInsteadOfLeaking() {
            McpToolInvoker invoker = new McpToolInvoker(
                    mock(InfrastructurePlatformLinkService.class),
                    mock(InfrastructureConnectionService.class),
                    mock(InfrastructureResourceLocatorService.class));
            assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "get-config", new LinkedHashMap<String, Object>()));
        }

        @Test
        void getConfigRequiresDataId() {
            McpToolInvoker invoker = invoker();
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("namespaceId", "n1");
            assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "get-config", args));
        }

        private McpToolInvoker invoker() {
            return new McpToolInvoker(
                    mock(InfrastructurePlatformLinkService.class),
                    mock(InfrastructureConnectionService.class),
                    mock(InfrastructureResourceLocatorService.class),
                    service);
        }

        private static McpPrincipal principalWith(String... permissions) {
            Set<String> set = new LinkedHashSet<String>();
            Collections.addAll(set, permissions);
            return new McpPrincipal("tester", set, false);
        }
    }


    // ──── McpP0HardeningTest ────

    /**
     * 2026-11-19 P0 强化的行为锁：① 参数严格化（整数/枚举/参数名拼错必须报错，
     * 而不是静默回落默认值——静默对模型是陷阱，它会把 200 当成「参数生效了」）；
     * ② infra_session 回显三档配额余量（让模型撞 429 前能预判）；
     * ③ infra_unified_search：门禁两权之一 + object_type 按 key 权限裁剪。
     */
    static class McpP0HardeningTest {

        private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
        private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        private final InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
        private final io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper unifiedSearch =
                mock(io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper.class);
        private final io.github.dengmeiluan.infra.mcp.key.McpKeyService keyService =
                mock(io.github.dengmeiluan.infra.mcp.key.McpKeyService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                platform, connections, resources, configCenter, unifiedSearch, keyService);

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        private static McpPrincipal principal(String... permissions) {
            return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
        }

        /** store key 形态的 principal（配额回显只对它生效）。 */
        private static McpPrincipal storePrincipal(String keyId, String... permissions) {
            return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false,
                    McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), keyId);
        }

        // ── ① 参数严格化 ──────────────────────────────────────────────

        @Test
        void nonIntegerPageSizeIsRejectedWithParamNameAndRawValue() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("pageSize", "abc")));
            // 报错必须同时带参数名与原值：模型据此一轮自我纠正，不用猜是哪个参数坏了
            assertTrue(ex.getMessage().contains("pageSize"), "实际=" + ex.getMessage());
            assertTrue(ex.getMessage().contains("abc"), "实际=" + ex.getMessage());
            verify(connections, never()).list(any());
        }

        @Test
        void wellFormedPagingAndSortStillPassStrictValidation() {
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("keyword", "order", "pageNum", "2", "pageSize", "5",
                            "sortBy", "latency", "sortOrder", "desc"));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertEquals(5, captor.getValue().getPageSize());
            assertEquals("latency", captor.getValue().getSortBy());
            assertEquals("desc", captor.getValue().getSortOrder());
        }

        @Test
        void unknownSortByIsRejectedInsteadOfSilentlyFallingBackToName() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("sortBy", "latencyMs")));
            // 服务端 normalizer 会把非法键静默回退 name——MCP 层必须拦下并给出合法值清单
            assertTrue(ex.getMessage().contains("latencyMs"), "实际=" + ex.getMessage());
            assertTrue(ex.getMessage().contains("name"), "报错要列出合法值，实际=" + ex.getMessage());
            verify(connections, never()).list(any());
        }

        @Test
        void unknownSortOrderIsRejected() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("sortOrder", "descending")));
            verify(connections, never()).list(any());
        }

        // ── 2026-11-19 R34：infra_connections.list 的 healthState 过滤 ──
        // 为什么值得单独一组：AI 排障「只看 DEGRADED 的连接」此前在 MCP 面做不到
        // （REST 侧早有 healthStates 过滤，白名单/映射/schema 均未暴露）。

        @Test
        void legalHealthStateIsPassedThroughAsSingletonHealthStates() {
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("healthState", "DEGRADED"));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            // MCP 暴露单值，DTO 字段是复数 healthStates：透传为单元素列表，语义与 REST 同源
            assertEquals(Collections.singletonList("DEGRADED"), captor.getValue().getHealthStates());
        }

        @Test
        void unknownHealthStateIsRejectedAsInvalidParamsWithTheLegalValueSet() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("healthState", "degraded")));
            // 与 sortBy 同款：非法值（含小写变体——刻意不归一，让模型写对）报
            // -32602 且消息带合法值全集，一轮自我纠正
            assertEquals(-32602, ex.getCode());
            for (String legal : Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN")) {
                assertTrue(ex.getMessage().contains(legal), "报错要列出合法值 " + legal
                        + "，实际=" + ex.getMessage());
            }
            verify(connections, never()).list(any());
        }

        @Test
        void completionOffersHealthStateEnumCandidatesFromTheSameWhitelist() {
            // 候选与校验白名单同源：模型照候选填参，下一轮不会被 -32602 拒掉
            assertEquals(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"),
                    McpToolInvoker.completionEnumValues("infra_connections", "list", "healthState"));
            assertTrue(McpToolInvoker.completionArgumentNames("infra_connections", "list")
                    .contains("healthState"), "参数名候选应含 healthState（同源 KNOWN_ARGUMENTS）");
        }

        @Test
        void mistypedArgumentNameIsRejectedWithTheLegalParameterList() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("keyword", "order", "page_Size", "5")));
            // 拼错的参数名被静默忽略时，模型以为分页生效了、实际拿到默认第一页
            assertTrue(ex.getMessage().contains("page_Size"), "实际=" + ex.getMessage());
            assertTrue(ex.getMessage().contains("pageSize"), "报错要列出合法参数名，实际=" + ex.getMessage());
            verify(connections, never()).list(any());
        }

        @Test
        void readOnlyListActionRejectsConfirmAsUnknownArgument() {
            // confirm 是写动作的语义：出现在只读 list 里说明调用端拼错了动作，报错比忽略更能暴露
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("confirm", Boolean.TRUE)));
            verify(platform, never()).list();
        }

        @Test
        void resourceEnumValidationBehaviorIsUnchanged() {
            // 2026-11-19 严格化不得回归：matchMode/productTypes 的既有枚举校验仍在
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                            args("matchMode", "__NOT_A_MODE__")));
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                            args("productTypes", Arrays.asList("__NOT_A_PRODUCT__"))));
        }

        // ── ② session 配额回显 ────────────────────────────────────────

        @Test
        void sessionEchoesThreeTierQuotaUsageAndRemaining() {
            long now = System.currentTimeMillis();
            io.github.dengmeiluan.infra.mcp.key.McpKeyRecord record =
                    new io.github.dengmeiluan.infra.mcp.key.McpKeyRecord();
            record.setRequestsPerMinute(60);
            record.setWindowStart(now);
            record.setWindowCount(10L);
            record.setDailyQuota(5000L);
            record.setDayKey(io.github.dengmeiluan.infra.mcp.key.McpKeyRecord.utcDayKey(now));
            record.setDayCount(100L);
            record.setMonthlyQuota(100000L);
            record.setMonthKey(io.github.dengmeiluan.infra.mcp.key.McpKeyRecord.utcMonthKey(now));
            record.setMonthCount(2000L);
            when(keyService.findById("k1")).thenReturn(record);

            Object result = invoker.invoke(storePrincipal("k1", "infra:connection:view"),
                    "infra_session", "session", args());

            @SuppressWarnings("unchecked")
            Map<String, Object> quota = (Map<String, Object>) ((Map<String, Object>) result).get("quota");
            assertEquals(Boolean.TRUE, quota.get("enforced"));
            @SuppressWarnings("unchecked")
            Map<String, Object> minute = (Map<String, Object>) quota.get("minute");
            assertEquals(10L, minute.get("used"));
            assertEquals(50L, minute.get("remaining"));
            @SuppressWarnings("unchecked")
            Map<String, Object> day = (Map<String, Object>) quota.get("day");
            assertEquals(100L, day.get("used"));
            assertEquals(4900L, day.get("remaining"));
            @SuppressWarnings("unchecked")
            Map<String, Object> month = (Map<String, Object>) quota.get("month");
            assertEquals(2000L, month.get("used"));
            assertEquals(98000L, month.get("remaining"));
        }

        @Test
        void sessionMarksConfigKeyQuotaAsNotEnforced() {
            // yml bootstrap key 不受配额：如实标注而不是编一个 0——「不用省着用」本身是决策输入
            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_session", "session", args());
            @SuppressWarnings("unchecked")
            Map<String, Object> quota = (Map<String, Object>) ((Map<String, Object>) result).get("quota");
            assertEquals(Boolean.FALSE, quota.get("enforced"));
            assertNull(quota.get("day"), "不受配额的 key 不该带用量数字，否则像是在计数");
        }

        // ── ③ infra_unified_search ────────────────────────────────────

        @Test
        void unifiedSearchReturnsGroupedResultsTrimmedToKeyPermissions() {
            io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc doc =
                    new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
            doc.setObjectType("CONNECTION");
            doc.setObjectKey("c1");
            doc.setTitle("行情主库");
            doc.setSubtitle("MySQL 8.0");
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(Arrays.asList(doc));

            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "行情", "limit", "5"));

            assertTrue(result instanceof List, "返回形状应与 REST 一致（分组数组）");
            @SuppressWarnings("unchecked")
            List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> groups =
                    (List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO>) result;
            assertEquals(1, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals("连接", groups.get(0).getLabel());
            assertEquals("c1", groups.get(0).getItems().get(0).getObjectKey());
            // object_type 白名单按 key 权限下推：只有 connection:view 时不得出现 PLATFORM_LINK
            @SuppressWarnings("rawtypes")
            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt());
            assertEquals(Collections.singletonList("CONNECTION"), types.getValue());
        }

        @Test
        void unifiedSearchRejectsCallerWithoutEitherViewPermission() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:config:view"),
                            "infra_unified_search", "search", args("q", "行情")));
            assertNotNull(ex);
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        void unifiedSearchWithoutMapperSaysNotAssembledInsteadOfReturningEmpty() {
            // 不能把「投影面未装配」伪装成「没有命中」——空结果会被模型当成事实
            McpToolInvoker bare = new McpToolInvoker(platform, connections, resources);
            McpException ex = assertThrows(McpException.class, () ->
                    bare.invoke(principal("infra:connection:view"),
                            "infra_unified_search", "search", args("q", "行情")));
            assertTrue(String.valueOf(ex.getMessage()).contains("未装配"), "实际=" + ex.getMessage());
        }

        @Test
        void unifiedSearchBlankKeywordShortCircuitsBeforeTouchingSql() {
            // 2026-11-19 P1（上批遗留补齐）：空白关键词按命令面板语义降级为空结果而非报错，
            // 且绝不触 SQL——空白 q 若走到 mapper，既白费一次查询，分词路径也可能在
            // 空串上产生无法归因的报错；「降级为空」与「报错」对外是两种完全不同的语义
            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "   "));
            assertTrue(result instanceof List && ((List<?>) result).isEmpty(),
                    "空白 q 必须返回空分组（与命令面板一致），实际=" + result);
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt());
        }
    }

    // ──── McpOutputSchemaTest（2026-11-19 R21）────

    /**
     * outputSchema 契约：schema 声明的返回形状必须与 invoker 真实返回一致。
     *
     * <p>对账方向：把真实返回对象用 Jackson 序列化（客户端拿到的 content[0].text
     * 反序列化后就是这层 JSON），字段名与 schema properties 逐字段比对。schema 允许
     * 多声明可空/条件字段（如 quota 的 minute/day/month），但 invoker 返回的每个字段
     * 都必须被 schema 声明——没声明的字段客户端按 schema 解析时会静默丢弃。
     */
    static class McpOutputSchemaTest {

        private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
                new com.fasterxml.jackson.databind.ObjectMapper();
        private final McpToolRegistry registry = new McpToolRegistry();

        @Test
        void everyRegisteredToolDeclaresNonEmptyOutputSchema() {
            List<McpToolDefinition> definitions = registry.listDefinitions();
            assertTrue(definitions.size() >= 5, "判据空转：注册工具数异常少（" + definitions.size() + "）");
            for (McpToolDefinition definition : definitions) {
                Map<String, Object> schema = definition.getOutputSchema();
                assertNotNull(schema, definition.getName() + " 缺 outputSchema（R21：工具面全员声明）");
                assertTrue(schema.containsKey("type") || schema.containsKey("oneOf"),
                        definition.getName() + " 的 outputSchema 必须是 type 或 oneOf 形状");
                assertNotNull(definition.toDescriptor().get("outputSchema"),
                        definition.getName() + " 的 tools/list 描述符必须带 outputSchema（MCP 规范字段）");
                assertFalse(schema.isEmpty());
            }
        }

        @Test
        void sessionOutputSchemaMatchesInvokerReturnFieldByField() throws Exception {
            // keyService=null → quota 走 enforced=false 分支：返回 7 个顶层字段
            McpToolInvoker invoker = new McpToolInvoker(null, null, null);
            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:connection:view")), false),
                    "infra_session", "session", new LinkedHashMap<String, Object>());

            Set<String> returned = serializedFieldNames(data);
            Map<String, Object> properties = schemaProperties(registry.find("infra_session"));
            assertEquals(properties.keySet(), returned,
                    "infra_session：schema 声明与 invoker 返回必须逐字段一致（返回=" + returned + "）");

            // quota 子对象：方向是「返回 ⊆ 声明」——minute/day/month 是 enforced=true 才有的条件字段
            @SuppressWarnings("unchecked")
            Map<String, Object> quota = (Map<String, Object>) MAPPER.convertValue(data, Map.class).get("quota");
            @SuppressWarnings("unchecked")
            Map<String, Object> quotaSchema = (Map<String, Object>) properties.get("quota");
            @SuppressWarnings("unchecked")
            Map<String, Object> quotaProperties = (Map<String, Object>) quotaSchema.get("properties");
            for (String field : quota.keySet()) {
                assertTrue(quotaProperties.containsKey(field),
                        "infra_session.quota 返回了未声明的字段 " + field);
            }
        }

        @Test
        void configCenterNamespaceSchemaMatchesVoFieldByField() throws Exception {
            // 真实 VO（@Builder）→ invoker 返回 → Jackson 序列化后就是客户端看到的 JSON
            InfrastructureConfigCenterService configCenter = mock(InfrastructureConfigCenterService.class);
            when(configCenter.listNamespaces()).thenReturn(Collections.singletonList(
                    InfrastructureConfigNamespaceVO.builder()
                            .namespaceId("ns-1").namespaceName("订单域").environment("qa")
                            .configCount(3).scope("ALL").build()));
            McpToolInvoker invoker = new McpToolInvoker(null, null, null, configCenter);
            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:config:view")), false),
                    "infra_config_center", "list-namespaces", new LinkedHashMap<String, Object>());

            com.fasterxml.jackson.databind.JsonNode first =
                    MAPPER.readTree(MAPPER.writeValueAsString(data)).get(0);
            Set<String> returned = new LinkedHashSet<String>();
            java.util.Iterator<String> fields = first.fieldNames();
            while (fields.hasNext()) {
                returned.add(fields.next());
            }
            // list-namespaces 是 config_center oneOf 的第一支：array → items → properties
            Map<String, Object> listBranch = oneOfVariant(registry.find("infra_config_center"), 0);
            @SuppressWarnings("unchecked")
            Map<String, Object> items = (Map<String, Object>) listBranch.get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> itemProperties = (Map<String, Object>) items.get("properties");
            assertEquals(itemProperties.keySet(), returned,
                    "infra_config_center.list-namespaces：schema 行字段与真实 VO 序列化字段必须一致");
            // 类型抽查：宁可少断言，不可断言错——configCount 是 int、其余是 String
            assertEquals("integer", typeOf(itemProperties, "configCount"));
            assertEquals("string", typeOf(itemProperties, "scope"));
            assertEquals("string", typeOf(itemProperties, "namespaceId"));
        }

        @Test
        void unifiedSearchSchemaMatchesVoFieldsByReflection() throws Exception {
            // 静态对账第三工具：分组条目 VO 的字段全集（反射）必须与 schema items.properties 同集
            // ——invoker 的 unifiedSearchGroups 只搬 VO 声明的 7 个字段（注释里写明两处同步义务）
            @SuppressWarnings("unchecked")
            Map<String, Object> schema = (Map<String, Object>) registry
                    .find("infra_unified_search").getOutputSchema().get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> groupProperties = (Map<String, Object>) schema.get("properties");
            // 分组的 items 是 arrayOfObjects 形状（type:array + items:objectSchema），再下钻一层
            @SuppressWarnings("unchecked")
            Map<String, Object> groupItems = (Map<String, Object>) groupProperties.get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> entrySchema = (Map<String, Object>) groupItems.get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> itemProperties = (Map<String, Object>) entrySchema.get("properties");

            Set<String> voFields = new LinkedHashSet<String>();
            for (java.lang.reflect.Field field : io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO.class
                    .getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    voFields.add(field.getName());
                }
            }
            assertEquals(voFields, itemProperties.keySet(),
                    "infra_unified_search：schema 条目字段必须与 VO 字段同集（VO 加字段两处同步）");
        }

        // ── R21 小工具 ──

        private Set<String> serializedFieldNames(Object data) throws Exception {
            Set<String> names = new LinkedHashSet<String>();
            java.util.Iterator<String> fields = MAPPER.readTree(
                    MAPPER.writeValueAsString(data)).fieldNames();
            while (fields.hasNext()) {
                names.add(fields.next());
            }
            return names;
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> schemaProperties(McpToolDefinition definition) {
            return (Map<String, Object>) definition.getOutputSchema().get("properties");
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> oneOfVariant(McpToolDefinition definition, int index) {
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    definition.getOutputSchema().get("oneOf");
            return variants.get(index);
        }

        private static String typeOf(Map<String, Object> properties, String field) {
            @SuppressWarnings("unchecked")
            Map<String, Object> property = (Map<String, Object>) properties.get(field);
            return String.valueOf(property.get("type"));
        }
    }


    /**
     * R49 终审 P2-3（2026-11-19）：healthState 取值域同源对账——MCP 侧
     * HEALTH_STATE_VALUES 与 REST 侧 QueryNormalizer.HEALTH_STATES 两处 private
     * 字面量,此前仅注释声明同集,任何一侧单改都静默漂移。两侧类均不为此公开化
     * (API 面最小),测试用反射读两个 private 常量断言集合相等,钉死同源。
     */
    @org.junit.jupiter.api.Test
    void healthStateValuesStayInSyncWithQueryNormalizer() throws Exception {
        java.lang.reflect.Field mcpSide = McpToolInvoker.class
                .getDeclaredField("HEALTH_STATE_VALUES");
        mcpSide.setAccessible(true);
        java.lang.reflect.Field restSide = Class
                .forName("io.github.dengmeiluan.infra.core.InfrastructureConnectionQueryNormalizer")
                .getDeclaredField("HEALTH_STATES");
        restSide.setAccessible(true);
        org.junit.jupiter.api.Assertions.assertEquals(
                new java.util.TreeSet<>((java.util.Set<String>) restSide.get(null)),
                new java.util.TreeSet<>((java.util.Set<String>) mcpSide.get(null)),
                "MCP healthState 白名单与 REST QueryNormalizer 必须同集——单侧改动请两侧同步");
    }

}

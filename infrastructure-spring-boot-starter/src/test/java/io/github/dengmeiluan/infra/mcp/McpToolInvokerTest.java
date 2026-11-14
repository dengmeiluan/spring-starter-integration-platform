package io.github.dengmeiluan.infra.mcp;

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

/** 三中心工具派发：权限 fail-closed、参数映射、资源 access scope 派生、secret 不可达。 */
class McpToolInvokerTest {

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

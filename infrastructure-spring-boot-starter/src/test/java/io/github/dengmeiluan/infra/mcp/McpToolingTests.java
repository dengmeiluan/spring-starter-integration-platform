package io.github.dengmeiluan.infra.mcp;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceLocationVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureVerificationHistoryResultVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVerificationHistoryVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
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
 * @see McpCursorPaginationTest
 * @see McpConfigBatchGetTest
 * @see McpConfigDiffGroupTest
 * @see McpConfigSearchContentTest
 * @see McpConfigListenersTest
 * @see McpConfigPublishTest
 */
@Suite
@SelectClasses({McpToolingTests.McpToolInvokerTest.class, McpToolingTests.McpAdminOverviewTest.class,
        McpToolingTests.McpConfigCenterToolTest.class, McpToolingTests.McpP0HardeningTest.class,
        McpToolingTests.McpOutputSchemaTest.class, McpToolingTests.McpCursorPaginationTest.class,
        McpToolingTests.McpConfigBatchGetTest.class, McpToolingTests.McpConfigDiffGroupTest.class,
        McpToolingTests.McpConfigSearchContentTest.class, McpToolingTests.McpConfigListenersTest.class,
        McpToolingTests.McpConfigPublishTest.class})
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

        /**
         * 一键环境标识（2026-11-24）的下推证据：key 圈了 qa 后，list/refresh/get/dbx-config
         * 四条连接面查询都必须把环境写进 query（服务端 WHERE 过滤）——只在 record 上存字段
         * 而不下推，等于「勾了不生效」。同时调用方显式环境与作用域求交（只收不放）。
         */
        @Test
        void connectionsQueriesCarryKeyEnvironmentScope() {
            io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy policy =
                    new io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy(
                            io.github.dengmeiluan.infra.mcp.key.McpCredentialScope.FULL,
                            null, null,
                            new java.util.LinkedHashSet<String>(Arrays.asList("qa")),
                            null, 0L);
            McpPrincipal scoped = new McpPrincipal("key",
                    new HashSet<String>(Arrays.asList("infra:connection:view")), false,
                    McpPrincipal.SOURCE_CONFIG, Collections.<String>emptyList(), "k1", policy);

            when(connections.list(any())).thenReturn(null);
            invoker.invoke(scoped, "infra_connections", "list", args());
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertEquals(Collections.singletonList("qa"), captor.getValue().getEnvironments());

            // 调用方显式 prod：与作用域 qa 求交为空 → 2026-11-25 起报 -32602（硬边界）。
            // 旧断言「如实下推空集」与实现相反：服务端把空列表当「不过滤」，生产实测
            // 圈了 qa/uat 的 key 传 prod 拿回了 329 行（含生产）。拒绝必须发生在取数前。
            McpException scope = assertThrows(McpException.class, () ->
                    invoker.invoke(scoped, "infra_connections", "list",
                            args("environments", Arrays.asList("prod"))));
            assertEquals(-32602, scope.getCode());
            assertTrue(String.valueOf(scope.getMessage()).contains("允许=[qa]"),
                    "必须回允许集，实际=" + scope.getMessage());
            verify(connections, org.mockito.Mockito.times(1)).list(any());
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
        void connectionsDbxConfigExportsOnlyTestRowsByDefault() {
            Map<String, String> prodFields = new java.util.LinkedHashMap<String, String>();
            prodFields.put("host", "10.20.30.40");
            prodFields.put("port", "3306");
            prodFields.put("database", "order_db");
            prodFields.put("username", "order_app");
            Map<String, String> testFields = new java.util.LinkedHashMap<String, String>(prodFields);
            InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                    .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                    .environment("prod").detailFields(prodFields).build();
            InfrastructureConnectionVO test = InfrastructureConnectionVO.builder()
                    .connectionId("c-test").displayName("订单库").productType("POLARDB_MYSQL")
                    .environment("qa").detailFields(testFields).build();
            // ListVO 是 @Value final 类，Mockito 不能 mock——用真实构造器（total 缺省=records.size）。
            InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                    Arrays.asList(prod, test), null, null, null, false);
            when(connections.list(any())).thenReturn(page);

            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_connections", "dbx-config", args());
            assertTrue(result instanceof java.util.Map, "2026-11-24 起返回带 scope/omittedProduction 的载荷");
            java.util.Map<?, ?> payload = (java.util.Map<?, ?>) result;
            assertEquals("dbx-config", payload.get("format"));
            assertEquals("non-production", payload.get("scope"));
            assertEquals(1, payload.get("omittedProduction"), "生产行默认不导出且如实计数");
            assertTrue(String.valueOf(payload.get("note")).contains("测试域"));
            java.util.List<?> connections = (java.util.List<?>) payload.get("connections");
            assertEquals(1, connections.size(), "只剩 TEST 行（prod 被省略，不合并进来）");
            io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter.DbxConnection kept =
                    (io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter.DbxConnection)
                            connections.get(0);
            assertTrue(kept.getName().contains("[QA]"), kept.getName());
            assertTrue(kept.getReadOnly() == null || !kept.getReadOnly(),
                    "测试域行不得被打上只读（null=未标，false=显式可写）");
            assertEquals("", kept.getPassword(), "文件永不含密码");
        }

        @Test
        void connectionsDbxConfigTicketUnlocksProductionRows() {
            Map<String, String> fields = new java.util.LinkedHashMap<String, String>();
            fields.put("host", "10.20.30.40");
            fields.put("port", "3306");
            fields.put("database", "order_db");
            InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                    .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                    .environment("prod").detailFields(fields).build();
            InfrastructureConnectionVO test = InfrastructureConnectionVO.builder()
                    .connectionId("c-test").displayName("订单库").productType("POLARDB_MYSQL")
                    .environment("qa").detailFields(fields).build();
            when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                    Arrays.asList(prod, test), null, null, null, false));

            io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService authorization =
                    org.mockito.Mockito.mock(
                            io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService.class);
            when(authorization.consumeMachineTicket("ticket-1")).thenReturn(true);
            io.github.dengmeiluan.infra.export.ProductionExportProperties props =
                    new io.github.dengmeiluan.infra.export.ProductionExportProperties();
            props.setEnabled(true);
            props.setAllowedCidrs(Collections.singletonList("10.20.0.0/16"));
            io.github.dengmeiluan.infra.export.ProductionExportGuard guard =
                    new io.github.dengmeiluan.infra.export.ProductionExportGuard(
                            props, new io.github.dengmeiluan.infra.spi.InMemoryInfrastructureCache(),
                            new com.fasterxml.jackson.databind.ObjectMapper());
            invoker.setProductionExportGateway(authorization, props);
            invoker.setProductionExportGuard(guard);

            McpCallContext ctx = new McpCallContext();
            ctx.setRemoteIp("10.20.1.2");
            McpCallContext prev = McpCallContext.enter(ctx);
            Object result;
            try {
                result = invoker.invoke(
                        principal("infra:connection:view",
                                io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION),
                        "infra_connections", "dbx-config", args("exportToken", "ticket-1"));
            } finally {
                McpCallContext.restore(prev);
            }
            java.util.Map<?, ?> payload = (java.util.Map<?, ?>) result;
            assertEquals("all", payload.get("scope"));
            assertEquals(0, payload.get("omittedProduction"));
            java.util.List<?> connections = (java.util.List<?>) payload.get("connections");
            assertEquals(1, connections.size(), "同一物理端点跨环境必须合并");
            io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter.DbxConnection merged =
                    (io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter.DbxConnection)
                            connections.get(0);
            assertEquals(Boolean.TRUE, merged.getReadOnly());
            assertEquals(Boolean.TRUE, merged.getIsProduction());
            assertTrue(merged.getName().contains("[PROD/QA]"), merged.getName());
        }

        @Test
        void connectionsDbxConfigProductionWithoutPermissionStaysTestOnly() {
            InfrastructureConnectionVO prod = InfrastructureConnectionVO.builder()
                    .connectionId("c-prod").displayName("订单库").productType("MYSQL")
                    .environment("prod").detailFields(new java.util.LinkedHashMap<String, String>())
                    .build();
            when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                    Collections.singletonList(prod), null, null, null, false));
            io.github.dengmeiluan.infra.export.ProductionExportProperties properties =
                    new io.github.dengmeiluan.infra.export.ProductionExportProperties();
            properties.setAllowMcpProductionExport(true);
            invoker.setProductionExportGateway(
                    org.mockito.Mockito.mock(
                            io.github.dengmeiluan.infra.export.ConnectionExportAuthorizationService.class),
                    properties);
            // 只有 view，没有 export-production：宿主开关不足以放行
            java.util.Map<?, ?> payload = (java.util.Map<?, ?>) invoker.invoke(
                    principal("infra:connection:view"), "infra_connections", "dbx-config", args());
            assertEquals("non-production", payload.get("scope"));
            assertEquals(1, payload.get("omittedProduction"));
        }

        @Test
        void connectionsDbxConfigRequiresConnectionView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_connections", "dbx-config", args()));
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

        // ── 2026-11-21 波9 W-J3：search 补 locationHealth（位置健康过滤） ──
        // 收参形态与连接侧 healthState 同款（string/array 双形态 + 大写归一），
        // 但语义是「资源组任一位置的连接健康态」（REST 同名字段同名同义）。

        @Test
        void resourcesSearchMapsLocationHealthFilterWithUppercaseNormalization() {
            when(resources.search(any(), any())).thenReturn(null);
            invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                    args("locationHealth", Arrays.asList("degraded", "BLOCKED", "degraded")));
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery> captor =
                    ArgumentCaptor.forClass(io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery.class);
            verify(resources).search(captor.capture(), any());
            assertEquals(Arrays.asList("DEGRADED", "BLOCKED"),
                    captor.getValue().getLocationHealth(),
                    "大写归一 + 去重保序（与连接侧 healthState 同口径）");
        }

        @Test
        void resourcesSearchRejectsUnknownLocationHealthState() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                            args("locationHealth", "UNHEALTHY")));
            assertEquals(-32602, ex.getCode(), "四态封闭枚举：未知值报参数问题（R34 判例）");
            assertTrue(ex.getMessage().contains("HEALTHY"), "报文带合法值全集（实际=" + ex.getMessage() + "）");
            verify(resources, never()).search(any(), any());
        }

        /**
         * 2026-11-24 真实宿主实测：service 对「查无此键」是抛 RESOURCE_NOT_FOUND 域异常，
         * get 分支此前直通调用 → 落到 handler 兜底成 -32603 BIZ_ERROR，与工具描述
         * （不存在按 -32602 报）和面板族五个动作的翻译口径不一致。
         */
        @Test
        void resourceGetMapsNotFoundToInvalidParams() {
            when(resources.detail(org.mockito.ArgumentMatchers.eq("missing-key"), any()))
                    .thenThrow(new io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException(
                            io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "get",
                            args("resourceKey", "missing-key")));
            assertEquals(-32602, ex.getCode(),
                    "查无此键必须按参数问题报（不是 BIZ_ERROR -32603）");
            assertTrue(ex.getMessage().contains("missing-key"), ex.getMessage());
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

        // ── 2026-11-20：infra_connections.verification-history（只读校验留档） ──
        // 与 REST GET /{connectionId}/verification-history 同源：权限同 list 的 CONNECTION_VIEW、
        // service 直通不翻译；「留档面不可用」（status≠AVAILABLE）与「没校验过」是两个事实。

        @Test
        void verificationHistoryRejectsWithoutConnectionView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_connections", "verification-history", args("connectionId", "c-1")));
            verify(connections, never()).verificationHistory(any());
        }

        @Test
        void verificationHistoryRequiresConnectionId() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "verification-history", args()));
            assertEquals(-32602, ex.getCode(), "connectionId 必填（REST 路径参数的同名参数化）");
            verify(connections, never()).verificationHistory(any());
        }

        @Test
        void verificationHistoryRejectsUnknownArgument() {
            // 白名单只收 connectionId：keyword/分页是 list 的参数，混进来说明调用端拼错了动作
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "verification-history",
                            args("connectionId", "c-1", "keyword", "order")));
            assertEquals(-32602, ex.getCode());
            assertTrue(ex.getMessage().contains("keyword"), "实际=" + ex.getMessage());
            verify(connections, never()).verificationHistory(any());
        }

        @Test
        void verificationHistoryInvokesServiceAndReturnsResult() {
            InfrastructureConnectionVerificationHistoryVO row =
                    InfrastructureConnectionVerificationHistoryVO.builder()
                            .connectivityStatus("OK")
                            .verifiedAt(java.time.Instant.parse("2026-11-20T08:00:00Z"))
                            .latencyMs(42L).sourceLabel("scheduler").build();
            InfrastructureVerificationHistoryResultVO vo =
                    InfrastructureVerificationHistoryResultVO.available(Collections.singletonList(row));
            when(connections.verificationHistory("c-1")).thenReturn(vo);
            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_connections", "verification-history", args("connectionId", "c-1"));
            assertEquals(vo, result, "service 直通（零形状翻译）");
            verify(connections).verificationHistory("c-1");
        }

        // ── 2026-11-20：infra_resources.sources（只读来源声明） ──

        private static InfrastructureSourceDescriptorVO source(String sourceId, String label) {
            return new InfrastructureSourceDescriptorVO(sourceId, label, 10, 5L,
                    Collections.singletonList("resourceName"), "PREFIX",
                    Collections.singletonList(new InfrastructureSourceDescriptorVO.Rule(
                            "environment", "eq", "qa")),
                    "sources: []", "SUCCESS", "2026-11-20T00:00:00Z");
        }

        @Test
        void sourcesRejectsWithoutResourceView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_resources", "sources",
                            args()));
            verify(resources, never()).sources(any());
        }

        @Test
        void sourcesRejectsUnknownArgument() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources",
                            "sources", args("sourceId", "s-1", "keyword", "order")));
            assertEquals(-32602, ex.getCode(), "白名单只收 sourceId");
            assertTrue(ex.getMessage().contains("keyword"), "实际=" + ex.getMessage());
            verify(resources, never()).sources(any());
        }

        @Test
        void sourcesInvokesServiceAndFiltersBySourceId() {
            when(resources.sources(any())).thenReturn(Arrays.asList(
                    source("s-1", "主数据源"), source("s-2", "备份源")));
            // 无过滤：全量透传；scope 派生与 search 同款（viewAllowed 恒真、config 随 key 权限）。
            // 2026-11-21 判例随迁：返回是 {items,count} 信封（结构化返回一律对象）
            List<?> all = (List<?>) ((Map<?, ?>) invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "sources", args())).get("items");
            assertEquals(2, all.size());
            ArgumentCaptor<InfrastructureAccessScope> scope =
                    ArgumentCaptor.forClass(InfrastructureAccessScope.class);
            verify(resources).sources(scope.capture());
            assertTrue(scope.getValue().isViewAllowed(), "viewAllowed 已前置校验，恒真");

            // sourceId 精确过滤（MCP 侧内存过滤）；无命中 items 为空而非报错
            List<?> filtered = (List<?>) ((Map<?, ?>) invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "sources", args("sourceId", "s-2"))).get("items");
            assertEquals(1, filtered.size());
            assertEquals("s-2", ((InfrastructureSourceDescriptorVO) filtered.get(0)).getSourceId());
            List<?> none = (List<?>) ((Map<?, ?>) invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "sources", args("sourceId", "no-such-source"))).get("items");
            assertTrue(none.isEmpty(), "「没有这个来源」是正常结果不是错误");
        }

        @Test
        void refreshPolicyAnswersWhyDataIsNotAutoRefreshed() {
            // MCP 与 REST 同一组件：AI 也要能回答「为什么 QUEUE/连接没更新」
            io.github.dengmeiluan.infra.config.InfrastructureModuleProperties props =
                    new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties();
            props.getResourceCatalog().setStaleRefreshEnabled(false);
            org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory();
            factory.registerSingleton("props", props);
            invoker.setRefreshPolicyView(
                    new io.github.dengmeiluan.infra.catalog.InfrastructureRefreshPolicyView(
                            factory.getBeanProvider(
                                    io.github.dengmeiluan.infra.config
                                            .InfrastructureModuleProperties.class)));

            @SuppressWarnings("unchecked")
            Map<String, Object> policy = (Map<String, Object>) invoker.invoke(
                    principal("infra:resource-locator:view"), "infra_resources",
                    "refresh-policy", args());

            assertEquals(Boolean.TRUE, policy.get("known"), "工具已装配时必须回真实值");
            assertEquals(Boolean.FALSE, policy.get("staleRefreshEnabled"));
            assertTrue(String.valueOf(policy.get("hint")).contains("自动重扫已关闭"));
        }

        @Test
        void refreshPolicyRequiresResourceView() {
            assertThrows(McpException.class, () -> invoker.invoke(
                    principal("infra:connection:view"), "infra_resources", "refresh-policy", args()));
        }

        @Test
        void refreshPolicyReportsUnknownWhenViewNotAssembled() {
            // 软注入缺席（MCP 独立开门形态）：known=false，不臆测
            @SuppressWarnings("unchecked")
            Map<String, Object> policy = (Map<String, Object>) invoker.invoke(
                    principal("infra:resource-locator:view"), "infra_resources",
                    "refresh-policy", args());
            assertEquals(Boolean.FALSE, policy.get("known"));
        }

        // ── 2026-11-21 判例：结构化返回一律对象（tools/call 必须能带 structuredContent） ──
        // zcode 官方 SDK 严格校验「Tool 声明了 outputSchema 则响应必须带 structuredContent」，
        // 裸 String/裸 List 分支挂不出对象本体——回执类包 {message}，清单类包 {items,count}。
        @Test
        void resourceRefreshSingleReturnsMessageEnvelopeNotBareString() {
            when(resources.detail(any(), any())).thenReturn(detail("qa"));
            when(resources.refreshSingleResource(any(), any())).thenReturn("QUEUED");
            Object result = invoker.invoke(writer("infra:resource-locator:config"),
                    "infra_resources", "refresh-single",
                    args("confirm", Boolean.TRUE, "resourceKey", "k1"));
            assertTrue(result instanceof Map, "回执必须是 {message} 信封，实际=" + result);
            assertEquals(Collections.singleton("message"), ((Map<?, ?>) result).keySet());
            assertEquals("QUEUED", ((Map<?, ?>) result).get("message"));
            // schema 对账：oneOf 第二支（refresh-single）必须与返回字段精确一致
            assertEquals(Collections.singleton("message"),
                    oneOfVariantProperties("infra_resources", 1).keySet(),
                    "infra_resources.refresh-single：schema 分支必须声明且只声明 message");
        }

        @Test
        void sourcesReturnsItemsCountEnvelope() {
            when(resources.sources(any())).thenReturn(Arrays.asList(
                    source("s-1", "主数据源"), source("s-2", "备份源")));
            Object result = invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "sources", args());
            assertTrue(result instanceof Map, "来源清单必须是 {items,count} 信封，实际=" + result);
            assertEquals(2, ((List<?>) ((Map<?, ?>) result).get("items")).size());
            assertEquals(2, ((Number) ((Map<?, ?>) result).get("count")).intValue(),
                    "count=items 内条目数");
            assertEquals("s-1", ((InfrastructureSourceDescriptorVO)
                    ((List<?>) ((Map<?, ?>) result).get("items")).get(0)).getSourceId());
            assertEquals(new LinkedHashSet<String>(Arrays.asList("items", "count")),
                    oneOfVariantProperties("infra_resources", 2).keySet(),
                    "infra_resources.sources：schema 分支必须声明 items+count 信封");
        }

        // ── 2026-11-21 波9 W-J2：只读探针族（REST /resource-locator 三端点 + redis-key/probe）──
        // 与 REST 同一条 service 链直通；权限对齐 REST @PreAuthorize（verify/live-search
        // 双权 view+config、console-link 仅 view、redis-key-probe 仅 connection:view）；
        // 只读不吃 allow-write、不收 confirm（白名单层拦）。

        @Test
        void resourceVerifyRejectsWithoutConfigPermission() {
            // REST @PreAuthorize 是 view and config 双权——只有 view 的 key 在 MCP 面同判例拒绝
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "verify",
                            args("resourceKey", "k1", "scope", "RESOURCE_ONLY")));
            assertEquals(-32003, ex.getCode(), "缺 config 双权按权限问题报");
            verify(resources, never()).verify(any(), any());
        }

        @Test
        void resourceVerifyRequiresScope() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view", "infra:resource-locator:config"),
                            "infra_resources", "verify", args("resourceKey", "k1")));
            assertEquals(-32602, ex.getCode(), "scope 必填（REST DTO @NotNull 的同名参数化）");
            verify(resources, never()).verify(any(), any());
        }

        @Test
        void resourceVerifyRejectsUnknownArgument() {
            // 只读动作不收 confirm：混进来说明调用端拼错了动作（fail-closed 判例）
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view", "infra:resource-locator:config"),
                            "infra_resources", "verify",
                            args("resourceKey", "k1", "scope", "RESOURCE_ONLY", "confirm", Boolean.TRUE)));
            assertEquals(-32602, ex.getCode(), "白名单只收 resourceKey+scope");
            assertTrue(ex.getMessage().contains("confirm"), "实际=" + ex.getMessage());
            verify(resources, never()).verify(any(), any());
        }

        @Test
        void resourceVerifyInvokesServiceWhenAuthorized() {
            io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO vo =
                    new io.github.dengmeiluan.infra.vo.InfrastructureResourceVerifyVO(
                            "k1", "SUCCESS", 2, 0, 0, null,
                            java.time.Instant.parse("2026-11-21T08:00:00Z"));
            when(resources.verify(any(), any())).thenReturn(vo);
            Object result = invoker.invoke(
                    principal("infra:resource-locator:view", "infra:resource-locator:config"),
                    "infra_resources", "verify",
                    args("resourceKey", "k1", "scope", "ALL_LOCATIONS"));
            assertEquals(vo, result, "service 直通（零形状翻译）");
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest> request =
                    ArgumentCaptor.forClass(
                            io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest.class);
            ArgumentCaptor<InfrastructureAccessScope> scope =
                    ArgumentCaptor.forClass(InfrastructureAccessScope.class);
            verify(resources).verify(request.capture(), scope.capture());
            assertEquals("k1", request.getValue().getResourceKey());
            assertEquals(io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope.ALL_LOCATIONS,
                    request.getValue().getScope());
            assertTrue(scope.getValue().isViewAllowed(), "viewAllowed 已前置校验，恒真");
            assertTrue(scope.getValue().isConfigAllowed(), "configAllowed 随 key 权限派生（verify 双权）");
        }

        @Test
        void liveSearchRejectsProdEnvironment() {
            // 非 prod 限定是 REST 侧语义（DTO @Pattern dev|qa|uat），MCP 面同样保：
            // prod 是结构性非法值，参数层 -32602 拒下，service 层 SCOPE_FORBIDDEN 兜底
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view", "infra:resource-locator:config"),
                            "infra_resources", "live-search",
                            args("keyword", "orders", "environment", "prod",
                                    "productType", "MYSQL", "resourceType", "TABLE")));
            assertEquals(-32602, ex.getCode(), "prod 不在合法枚举内（报错带合法值全集）");
            assertTrue(ex.getMessage().contains("prod"), "实际=" + ex.getMessage());
            verify(resources, never()).liveSearch(any(), any());
        }

        @Test
        void liveSearchRejectsWithoutConfigPermission() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "live-search",
                            args("keyword", "orders", "environment", "qa",
                                    "productType", "MYSQL", "resourceType", "TABLE")));
            assertEquals(-32003, ex.getCode());
            verify(resources, never()).liveSearch(any(), any());
        }

        @Test
        void liveSearchRejectsUnknownArgument() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view", "infra:resource-locator:config"),
                            "infra_resources", "live-search",
                            args("keyword", "orders", "environment", "qa",
                                    "productType", "MYSQL", "resourceType", "TABLE",
                                    "pageNum", "1")));
            assertEquals(-32602, ex.getCode(), "白名单只收 keyword/environment/productType/resourceType");
            assertTrue(ex.getMessage().contains("pageNum"), "实际=" + ex.getMessage());
            verify(resources, never()).liveSearch(any(), any());
        }

        @Test
        void liveSearchInvokesServiceWithAllParams() {
            io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO vo =
                    new io.github.dengmeiluan.infra.vo.InfrastructureResourceLiveSearchVO(
                            "SUCCESS", 1, Collections.emptyList(), null);
            when(resources.liveSearch(any(), any())).thenReturn(vo);
            Object result = invoker.invoke(
                    principal("infra:resource-locator:view", "infra:resource-locator:config"),
                    "infra_resources", "live-search",
                    args("keyword", "orders", "environment", "qa",
                            "productType", "MYSQL", "resourceType", "TABLE"));
            assertEquals(vo, result, "service 直通（零形状翻译）");
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest> request =
                    ArgumentCaptor.forClass(
                            io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest.class);
            verify(resources).liveSearch(request.capture(), any());
            assertEquals("orders", request.getValue().getKeyword());
            assertEquals("qa", request.getValue().getEnvironment());
            assertEquals(InfrastructureProductType.MYSQL, request.getValue().getProductType());
            assertEquals(InfrastructureResourceType.TABLE, request.getValue().getResourceType());
        }

        @Test
        void consoleLinkRequiresPageType() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "console-link", args("resourceKey", "k1")));
            assertEquals(-32602, ex.getCode(), "pageType 必填（REST DTO @NotNull 的同名参数化）");
            verify(resources, never()).consoleLink(any(), any());
        }

        @Test
        void consoleLinkRejectsUnknownPageTypeValue() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "console-link",
                            args("resourceKey", "k1", "pageType", "NOT_A_PAGE")));
            assertEquals(-32602, ex.getCode(), "pageType 是封闭枚举（INSTANCE/TOPIC/CONSUMER_GROUP/INDEX/ALIAS/DATA_STREAM）");
            verify(resources, never()).consoleLink(any(), any());
        }

        @Test
        void consoleLinkInvokesServiceWithViewOnlyPermission() {
            // REST @PreAuthorize 仅 view——console-link 是零风险只读，不需要 config 双权
            io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO vo =
                    new io.github.dengmeiluan.infra.vo.InfrastructureConsoleLinkVO(
                            "https://console.example.com/instance/i-1");
            when(resources.consoleLink(any(), any())).thenReturn(vo);
            Object result = invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "console-link",
                    args("resourceKey", "k1", "pageType", "INSTANCE"));
            assertEquals(vo, result, "service 直通（零形状翻译）");
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest> request =
                    ArgumentCaptor.forClass(
                            io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest.class);
            verify(resources).consoleLink(request.capture(), any());
            assertEquals("k1", request.getValue().getResourceKey());
            assertEquals(io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType.INSTANCE,
                    request.getValue().getPageType());
        }

        /** 装配了 Redis 探活 service 的 invoker（软注入 setter，与自动配置的后置处理同一路径）。 */
        private McpToolInvoker probeInvoker(io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService probe) {
            McpToolInvoker wired = new McpToolInvoker(platform, connections, resources);
            wired.setRedisKeyProbeService(probe);
            return wired;
        }

        @Test
        void redisKeyProbeRejectsWithoutConnectionView() {
            io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService probe =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService.class);
            McpException ex = assertThrows(McpException.class, () ->
                    probeInvoker(probe).invoke(principal("infra:resource-locator:view"),
                            "infra_connections", "redis-key-probe",
                            args("connectionId", "c-1", "key", "session:k")));
            assertEquals(-32003, ex.getCode(), "权限同 list 的 CONNECTION_VIEW");
            verify(probe, never()).probe(any(), any());
        }

        @Test
        void redisKeyProbeRequiresKey() {
            io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService probe =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService.class);
            McpException ex = assertThrows(McpException.class, () ->
                    probeInvoker(probe).invoke(principal("infra:connection:view"),
                            "infra_connections", "redis-key-probe", args("connectionId", "c-1")));
            assertEquals(-32602, ex.getCode(), "key 必填（REST body @NotBlank 的同名参数化）");
            verify(probe, never()).probe(any(), any());
        }

        @Test
        void redisKeyProbeRejectsUnknownArgument() {
            io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService probe =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService.class);
            McpException ex = assertThrows(McpException.class, () ->
                    probeInvoker(probe).invoke(principal("infra:connection:view"),
                            "infra_connections", "redis-key-probe",
                            args("connectionId", "c-1", "key", "session:k", "pageSize", Integer.valueOf(10))));
            assertEquals(-32602, ex.getCode(), "白名单只收 connectionId+key+environment+keyword");
            assertTrue(ex.getMessage().contains("pageSize"), "实际=" + ex.getMessage());
            verify(probe, never()).probe(any(), any());
        }

        @Test
        void redisKeyProbeInvokesServiceAndReturnsVo() {
            io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService probe =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService.class);
            when(probe.probe("c-1", "session:k")).thenReturn(
                    new io.github.dengmeiluan.infra.core.RedisKeyProbeResult(
                            "c-1", "session:k",
                            io.github.dengmeiluan.infra.core.RedisKeyProbeOutcome.FOUND,
                            "string", Long.valueOf(60L), "ok"));
            Object result = probeInvoker(probe).invoke(principal("infra:connection:view"),
                    "infra_connections", "redis-key-probe",
                    args("connectionId", "c-1", "key", "session:k"));
            assertTrue(result instanceof io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO,
                    "返回 controller 同款 toVO 形状，实际=" + result);
            io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO vo =
                    (io.github.dengmeiluan.infra.vo.RedisKeyProbeResultVO) result;
            assertEquals("FOUND", vo.getOutcome());
            assertEquals("string", vo.getType());
            assertEquals(Long.valueOf(60L), vo.getTtlSeconds());
            verify(probe).probe("c-1", "session:k");
        }

        @Test
        void redisKeyProbeWithoutCoreReportsUnavailable() {
            // 软注入缺位（核心未装配）≠「工具没实现」：如实报未装配，排查方向不跑偏
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "redis-key-probe",
                            args("connectionId", "c-1", "key", "session:k")));
            assertEquals(-32003, ex.getCode(), "按「未装配的可用性」报，不是 actionUnsupported");
            assertTrue(ex.getMessage().contains("未装配"), "实际=" + ex.getMessage());
        }

        /** 便捷下钻：某工具 outputSchema 的 oneOf 第 index 支的 properties。 */
        @SuppressWarnings("unchecked")
        private static Map<String, Object> oneOfVariantProperties(String tool, int index) {
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find(tool).getOutputSchema().get("oneOf");
            return (Map<String, Object>) variants.get(index).get("properties");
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

        // ── 2026-11-20：三中心单查（get，只读）──
        // 必填缺失 / 权限不足 → fail-closed；参数指向的对象不存在 → -32602
        //（与 infra_mcp_admin.keys-get 的「id 不存在是参数问题」同一判例，不是 -32002：
        // 单查的 id 来自调用方，拼错它就是 INVALID_PARAMS）；
        // connections.get 的行必须过 McpCredentialScope.applyTo 同款裁剪——
        // 单查若绕过口径，它就是 list 之外的后门（本批最重要断言）。

        @Test
        void connectionsGetRequiresConnectionId() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "get", args()));
            assertEquals(-32602, ex.getCode(), "connectionId 必填");
            verify(connections, never()).list(any());
        }

        @Test
        void connectionsGetRejectsWithoutConnectionView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_connections", "get", args("connectionId", "c-1")));
            verify(connections, never()).list(any());
        }

        @Test
        void connectionsGetRejectsUnknownArgument() {
            // 白名单只收 connectionId：list 的过滤/分页参数混进来说明调用端拼错了动作
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "get",
                            args("connectionId", "c-1", "keyword", "order")));
            assertEquals(-32602, ex.getCode());
            assertTrue(ex.getMessage().contains("keyword"), "实际=" + ex.getMessage());
            verify(connections, never()).list(any());
        }

        /** 带全套凭据坐标的连接行（裁剪断言的输入）。 */
        private static InfrastructureConnectionVO credentialConnection() {
            Map<String, String> detail = new HashMap<String, String>();
            detail.put("endpoint", "mysql-qa.internal:3306");
            detail.put("username", "app_rw");
            return InfrastructureConnectionVO.builder()
                    .connectionId("c-1")
                    .displayName("orders-db")
                    .environment("qa")
                    .productType("MYSQL")
                    .endpointSummary("mysql-qa.internal:3306")
                    .principalSummary("app_rw")
                    .detailFields(detail)
                    .allowedRevealFields(Arrays.asList("password"))
                    .allowedCopyFormats(Arrays.asList("jdbc-url"))
                    .healthState("HEALTHY")
                    .build();
        }

        private void mockConnectionLookup(InfrastructureConnectionVO row) {
            InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                    row == null ? Collections.<InfrastructureConnectionVO>emptyList()
                            : Collections.singletonList(row),
                    null, Collections.<String>emptyList(), null, false,
                    null, null, null, Collections.emptyList(),
                    row == null ? 0L : 1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
            when(connections.list(any())).thenReturn(page);
        }

        @Test
        void connectionsGetTrimsCredentialFieldsUnderEndpointAccountScope() {
            mockConnectionLookup(credentialConnection());
            McpPrincipal scoped = new McpPrincipal("scoped-key",
                    new HashSet<String>(Arrays.asList("infra:connection:view")), false,
                    McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-1",
                    McpCredentialScope.ENDPOINT_ACCOUNT);
            Object result = invoker.invoke(scoped, "infra_connections", "get",
                    args("connectionId", "c-1"));
            Map<?, ?> envelope = (Map<?, ?>) result;
            assertEquals("endpoint-account", envelope.get("credentialScope"),
                    "单查同样回显口径（null 的含义靠它解释）");
            InfrastructureConnectionVO row = (InfrastructureConnectionVO) envelope.get("connection");
            assertEquals("mysql-qa.internal:3306", row.getEndpointSummary(),
                    "endpoint-account 档保留连接串摘要");
            assertEquals("app_rw", row.getPrincipalSummary(), "endpoint-account 档保留账号摘要");
            assertEquals(2, row.getDetailFields().size(),
                    "endpoint-account 档按档允许族保留明细（波11 档内明细语义）——单查不得绕过 credentialScope 的实质=档外/密码字段不可见");
            assertEquals("mysql-qa.internal:3306", row.getDetailFields().get("endpoint"),
                    "坐标族明细可见（连接串）");
            assertEquals("app_rw", row.getDetailFields().get("username"),
                    "账号族明细可见");
            assertTrue(row.getAllowedRevealFields().isEmpty(), "揭示位清空（受限 key 不得揭示）");
            assertTrue(row.getAllowedCopyFormats().isEmpty(), "复制位清空");
            assertEquals("orders-db", row.getDisplayName(), "目录元信息任何档都不动");
            assertEquals("c-1", row.getConnectionId());
        }

        @Test
        void connectionsGetReturnsFullRowUnderFullScope() {
            mockConnectionLookup(credentialConnection());
            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_connections", "get", args("connectionId", "c-1"));
            Map<?, ?> envelope = (Map<?, ?>) result;
            assertEquals("full", envelope.get("credentialScope"));
            InfrastructureConnectionVO row = (InfrastructureConnectionVO) envelope.get("connection");
            assertEquals(2, row.getDetailFields().size(), "full 档细节 Map 原样");
            assertEquals(1, row.getAllowedRevealFields().size());
        }

        @Test
        void connectionsGetUnknownIdIsInvalidParams() {
            mockConnectionLookup(null);
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_connections", "get", args("connectionId", "nope")));
            assertEquals(-32602, ex.getCode(), "查无此连接按参数问题报（与 keys-get 同判例）");
            assertTrue(ex.getMessage().contains("nope"), "报文带回原 id（实际=" + ex.getMessage() + "）");
        }

        // ── 2026-11-22 波11 R192：scopeOverride 的 tool/action 调用上下文接线（端到端）──
        // full 档 key + override{match:{tool:"infra_connections", action?}, fieldAllowlist:[username]}：
        // 带上下文的 applyTo 只在等值调用命中——get 收窄时 list/refresh 走基线，这正是
        // 「invoker 传上下文」之前不可能发生的行为（旧出口传 null，带键条目永不命中）。

        /** full 档 + 单条 tool/action 上下文 override（action=null = 仅 tool 键）。 */
        private static McpPrincipal toolActionScopedKey(String action) {
            Map<String, Object> match = new LinkedHashMap<String, Object>();
            match.put("tool", "infra_connections");
            if (action != null) {
                match.put("action", action);
            }
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("match", match);
            entry.put("fieldAllowlist", Arrays.asList("username"));
            return new McpPrincipal("ta-key",
                    new HashSet<String>(Arrays.asList(
                            "infra:connection:view", "infra:connection:refresh")), true,
                    McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "key-ta",
                    new McpCredentialPolicy(McpCredentialScope.FULL, null, null,
                            Collections.singletonList(entry), 0L));
        }

        @Test
        void toolActionScopeOverrideNarrowsOnlyTheMatchingGetCall() {
            mockConnectionLookup(credentialConnection());
            McpPrincipal scoped = toolActionScopedKey("get");

            Object get = invoker.invoke(scoped, "infra_connections", "get",
                    args("connectionId", "c-1"));
            InfrastructureConnectionVO getRow =
                    (InfrastructureConnectionVO) ((Map<?, ?>) get).get("connection");
            assertEquals(Collections.singleton("username"), getRow.getDetailFields().keySet(),
                    "get 命中 override：有效口径 = 基线(不限) ∩ [username]，endpoint 族被收掉");
            assertNull(getRow.getEndpointSummary(),
                    "endpoint 族 ∩ 有效口径为空 → 摘要归零（摘要与字段同口径）");
            assertEquals("app_rw", getRow.getPrincipalSummary(),
                    "username 属账号族 → 账号摘要保留");

            Object list = invoker.invoke(scoped, "infra_connections", "list", args());
            List<?> rows = (List<?>) ((Map<?, ?>) list).get("records");
            InfrastructureConnectionVO listRow = (InfrastructureConnectionVO) rows.get(0);
            assertEquals(2, listRow.getDetailFields().size(),
                    "list 不命中 override（action=get 才收）→ 走基线口径（full 无限制）");
            assertEquals("mysql-qa.internal:3306", listRow.getEndpointSummary(),
                    "基线无收窄 → 摘要原样（同一把 key 两个动作两个口径，这正是接线要的语义）");
        }

        @Test
        void toolActionScopeOverrideContextReachesTheRefreshEnvelopeChannel() {
            InfrastructureConnectionListVO refreshed = new InfrastructureConnectionListVO(
                    Collections.singletonList(credentialConnection()), null,
                    Collections.<String>emptyList(), null, false, null, null, null,
                    Collections.emptyList(), 1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
            when(connections.refresh(any())).thenReturn(refreshed);

            Object result = invoker.invoke(toolActionScopedKey("refresh"),
                    "infra_connections", "refresh",
                    args("confirm", Boolean.TRUE, "environments", Arrays.asList("qa")));

            InfrastructureConnectionListVO trimmed = (InfrastructureConnectionListVO) result;
            InfrastructureConnectionVO row = trimmed.getRecords().get(0);
            assertEquals(Collections.singleton("username"), row.getDetailFields().keySet(),
                    "refresh 复用通道（信封逐行裁剪）必须把 tool/action 上下文传到最终 applyTo");
            assertNull(row.getEndpointSummary(), "命中 override → endpoint 摘要按族归零");
        }

        @Test
        void toolOnlyScopeOverrideNarrowsEveryActionOfThatTool() {
            // match 只带 tool 键（无 action）：该工具所有动作的连接行出参都收窄
            mockConnectionLookup(credentialConnection());
            McpPrincipal scoped = toolActionScopedKey(null);

            Object get = invoker.invoke(scoped, "infra_connections", "get",
                    args("connectionId", "c-1"));
            assertEquals(Collections.singleton("username"),
                    ((InfrastructureConnectionVO) ((Map<?, ?>) get).get("connection"))
                            .getDetailFields().keySet(),
                    "get 命中（tool 等值、action 维度不参与）");

            Object list = invoker.invoke(scoped, "infra_connections", "list", args());
            List<?> rows = (List<?>) ((Map<?, ?>) list).get("records");
            assertEquals(Collections.singleton("username"),
                    ((InfrastructureConnectionVO) rows.get(0)).getDetailFields().keySet(),
                    "list 同样命中（tool 键圈的是整个工具的出参口径）");
        }

        @Test
        void resourcesGetRequiresResourceKey() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "get", args()));
            assertEquals(-32602, ex.getCode(), "resourceKey 必填");
            verify(resources, never()).detail(any(), any());
        }

        @Test
        void resourcesGetRejectsWithoutResourceView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_resources", "get", args("resourceKey", "k1")));
            verify(resources, never()).detail(any(), any());
        }

        /** 带分组行的详情（get 的正向返回形态）。 */
        private static InfrastructureResourceDetailVO detailWithGroup() {
            return new InfrastructureResourceDetailVO(
                    new InfrastructureResourceGroupVO("k1", "orders-db",
                            InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE,
                            Collections.singletonList("qa"), 2, "ACTIVE", null),
                    Collections.<InfrastructureResourceLocationVO>emptyList(),
                    Collections.<io.github.dengmeiluan.infra.vo.InfrastructureResourceScanStateVO>emptyList());
        }

        @Test
        void resourcesGetReturnsDetailFromService() {
            when(resources.detail(org.mockito.ArgumentMatchers.eq("k1"), any()))
                    .thenReturn(detailWithGroup());
            Object result = invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_resources", "get", args("resourceKey", "k1"));
            InfrastructureResourceDetailVO vo = (InfrastructureResourceDetailVO) result;
            assertEquals("k1", vo.getResource().getResourceKey());
            assertEquals("orders-db", vo.getResource().getResourceName());
        }

        @Test
        void resourcesGetUnknownKeyIsInvalidParams() {
            when(resources.detail(any(), any())).thenReturn(null);
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "get", args("resourceKey", "nope")));
            assertEquals(-32602, ex.getCode());
            assertTrue(ex.getMessage().contains("nope"));
        }

        @Test
        void resourcesGetDetailWithoutResourceIsInvalidParams() {
            // detail 回来了但 resource 为 null（资源面同款判定）：与查不到同报，不猜
            when(resources.detail(any(), any())).thenReturn(detail("qa"));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_resources", "get", args("resourceKey", "k1")));
            assertEquals(-32602, ex.getCode());
        }

        @Test
        void platformLinkGetRequiresId() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_platform_links", "get", args()));
            assertEquals(-32602, ex.getCode(), "id 必填");
            verify(platform, never()).list();
        }

        @Test
        void platformLinkGetRejectsWithoutResourceView() {
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"),
                            "infra_platform_links", "get", args("id", "17")));
            verify(platform, never()).list();
        }

        @Test
        void platformLinkGetReturnsRowWithHasSecretOnly() {
            when(platform.list()).thenReturn(Arrays.asList(link(17L, "prod"), link(18L, "qa")));
            Object result = invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_platform_links", "get", args("id", "18"));
            InfrastructurePlatformLinkVO row = (InfrastructurePlatformLinkVO) result;
            assertEquals(Long.valueOf(18L), row.getId(), "按 id 精确取到目标行");
            assertFalse(row.isHasSecret(), "凭据只有 hasSecret 位（明文结构性不存在）");
        }

        @Test
        void platformLinkGetUnknownIdIsInvalidParams() {
            when(platform.list()).thenReturn(Arrays.asList(link(17L, "prod")));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"),
                            "infra_platform_links", "get", args("id", "99")));
            assertEquals(-32602, ex.getCode());
            assertTrue(ex.getMessage().contains("99"), "报文带回原 id（实际=" + ex.getMessage() + "）");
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
            //（2026-11-20 起新增的三个只读 action 一并钉住；同日 keys-list/keys-get
            // 随密钥台账接入一并钉在只读侧）
            for (String read : Arrays.asList("list", "search", "session", "list-namespaces",
                    "list-groups", "list-configs", "get-config", "get-configs", "diff",
                    "verification-history", "sources", "call-stats", "keys-list", "keys-get")) {
                assertFalse(McpAdminOverview.isWriteAction(read), read + " 是只读动作，不得标成写");
            }
            for (String write : Arrays.asList("refresh", "refresh-single", "create", "update",
                    "delete", "keys-rotate", "keys-revoke")) {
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
            // 2026-11-20 起判定范围收窄到资源/提示词面本身：tools[].inputSchema 透传后，
            // platform_links 的 schema 会合法地出现「password 参数名」（只是入参声明，
            // 不是凭据值）；敏感**值**的泄漏由 tokenNeverAppearsAnywhereInTheOverview 钉住。
            String rendered = (String.valueOf(overview.get("resources"))
                    + String.valueOf(overview.get("resourceTemplates"))
                    + String.valueOf(overview.get("prompts"))).toLowerCase();
            for (String forbidden : Arrays.asList("password", "secret", "token=", "keyhash")) {
                assertFalse(rendered.contains(forbidden),
                        "overview 的资源/提示词面泄漏了敏感字段：" + forbidden);
            }
        }

        /**
         * 2026-11-20：tools[].inputSchema 透传（面板工具册消费，前端另批交付）。
         * schema 必须与 tools/list 协议描述符同一份定义（registry 的 definition 对象），
         * 不是复制出来的第二套——两套必然漂移。
         */
        @Test
        void overviewToolsCarryInputSchemaIdenticalToTheRegistryDefinition() {
            McpToolRegistry registry = new McpToolRegistry();
            Map<String, Object> overview = McpAdminOverview.of(properties(true), registry);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> tools = (List<Map<String, Object>>) overview.get("tools");
            assertFalse(tools.isEmpty());
            for (Map<String, Object> tool : tools) {
                Map<?, ?> inputSchema = (Map<?, ?>) tool.get("inputSchema");
                assertNotNull(inputSchema, tool.get("name") + " 的面板行缺 inputSchema");
                Map<?, ?> properties = (Map<?, ?>) inputSchema.get("properties");
                assertNotNull(properties, tool.get("name") + " 的 inputSchema 缺 properties");
                assertTrue(properties.containsKey("action"),
                        tool.get("name") + " 的 inputSchema 缺 action 路由参数");
                // 同一份定义对象（不是第二套副本）：与同一 registry 实例的定义逐引用相等
                assertSame(registry.find(String.valueOf(tool.get("name"))).getInputSchema(),
                        inputSchema, tool.get("name") + " 的 inputSchema 必须来自 registry 同一份定义");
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
            // 2026-11-21 随迁（配置写路径）：publish-config 落地后工具不再是纯只读——
            // readOnly 如实标 false（协议 annotations 同源，判例 infra_mcp_admin），
            // 写动作唯一、且只走 allow-write + infra:config:write + confirm 四道门。
            assertFalse(definition.isReadOnly(),
                    "publish-config 是写动作，readOnly 必须如实 false（annotations 不许说谎）");
        // 2026-11-19：新增 list-groups（跨命名空间分组索引，只读）——外部调用方最常问
        // 「有哪些分组 / 某关键字下有哪些分组」，list-configs 需要先知道 namespaceId 且只回 Data ID，不能替代。
        // 2026-11-19 刀2：新增 get-configs（批量取原文，只读，逐项隔离失败）。
        // 2026-11-20：新增 diff-group（组级配对三态清单）/ search-content（内容搜索，只读）。
        // 2026-11-20：新增 list-history / get-history（Nacos v1 history，只读，不可用时
        // 结构化返回 available:false 而非报错）。
        // 2026-11-20：新增 list-listeners（监听者查询，只读——「改了配置哪些实例还没收到」；
        // 不可用时间样结构化 available:false 而非报错）。
        // 2026-11-21：新增 publish-config（唯一写动作——乐观锁 md5 + 生产拒由服务层承担）。
        // 2026-11-21 波10：新增 delete-config（第二个写动作——删除链，门禁同款 + expectedMd5 必传）。
        // 2026-11-22 波14：新增 rollback-config（第三个写动作——回滚链，守卫链镜像
        // REST /rollback）+ publish-audit / referencing-resources（两个只读——发布审计
        // 流水查询 / 配置→资源位置反查）。
            assertEquals(new LinkedHashSet<String>(
                            java.util.Arrays.asList("list-namespaces", "list-groups", "list-configs",
                                    "get-config", "get-configs", "diff", "diff-group", "search-content",
                                    "list-history", "get-history", "list-listeners", "publish-config",
                                    "delete-config", "rollback-config", "publish-audit",
                                    "referencing-resources", "namespace-drift")),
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

        // ── 2026-11-21 判例：List 返回包 {items,count} 信封（结构化返回一律对象） ──

        @Test
        void listNamespacesReturnsItemsCountEnvelope() {
            when(service.listNamespaces()).thenReturn(Arrays.asList(
                    InfrastructureConfigNamespaceVO.builder().namespaceId("n1").namespaceName("qa")
                            .environment("qa").configCount(3).scope("ALL").build(),
                    InfrastructureConfigNamespaceVO.builder().namespaceId("n2").namespaceName("uat")
                            .environment("uat").configCount(1).scope("REGISTERED").build()));
            Object result = invoker().invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-namespaces", new LinkedHashMap<String, Object>());
            assertTrue(result instanceof Map, "命名空间清单必须是 {items,count} 信封，实际=" + result);
            assertEquals(2, ((List<?>) ((Map<?, ?>) result).get("items")).size());
            assertEquals(2, ((Number) ((Map<?, ?>) result).get("count")).intValue());
            assertEquals(new LinkedHashSet<String>(Arrays.asList("items", "count")),
                    McpToolInvokerTest.oneOfVariantProperties("infra_config_center", 0).keySet(),
                    "infra_config_center.list-namespaces：schema 分支必须声明 items+count 信封");
        }

        @Test
        void listGroupsReturnsItemsCountEnvelope() {
            when(service.listGroups("ord")).thenReturn(Collections.singletonList(
                    io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO.builder()
                            .namespaceId("n1").group("ord").configCount(7).staleAfterMillis(0L)
                            .build()));
            Object result = invoker().invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-groups",
                    new LinkedHashMap<String, Object>(Collections.singletonMap("keyword", "ord")));
            assertTrue(result instanceof Map, "分组索引必须是 {items,count} 信封，实际=" + result);
            assertEquals(1, ((List<?>) ((Map<?, ?>) result).get("items")).size());
            assertEquals(1, ((Number) ((Map<?, ?>) result).get("count")).intValue());
            assertEquals(new LinkedHashSet<String>(Arrays.asList("items", "count")),
                    McpToolInvokerTest.oneOfVariantProperties("infra_config_center", 1).keySet(),
                    "infra_config_center.list-groups：schema 分支必须声明 items+count 信封");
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

        // ── 2026-11-20：配置历史两动作（不可用→结构化 available:false，而非报错）──

        @Test
        @SuppressWarnings("unchecked")
        void listHistoryReturnsStructuredUnavailableInsteadOfErroring() {
            when(service.listHistory("n1", "DEFAULT_GROUP", "a.properties", 1, 10))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-history", historyArgs(null));

            // agent 可读性：拿到的是一个可转述的事实（该数据面不支持历史查询），
            // 不是一次 JSON-RPC 失败——空列表/报错都会被误读成「没有历史」
            Map<String, Object> map = (Map<String, Object>) result;
            assertEquals(Boolean.FALSE, map.get("available"));
            assertEquals("HISTORY_NOT_AVAILABLE", map.get("code"));
            assertEquals(2, map.size(), "不可用形态只有 available+code 两个字段");
        }

        @Test
        void listHistoryHappyPathCarriesRecordsAndTotals() {
            when(service.listHistory("n1", "DEFAULT_GROUP", "a.properties", 2, 10))
                    .thenReturn(InfrastructureConfigHistoryVO.builder()
                            .namespaceId("n1").group("DEFAULT_GROUP").dataId("a.properties")
                            .available(true).pageNum(2).pageSize(10)
                            .totalCount(12L).totalPages(2)
                            .records(Collections.singletonList(
                                    new InfrastructureConfigHistoryVO.HistoryItemVO(
                                            4021L, "2026-11-19 10:15:30", "a1b2c3")))
                            .build());
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-history", historyArgs(2));

            assertTrue(String.valueOf(result).contains("available=true"));
            assertTrue(String.valueOf(result).contains("4021"));
            assertTrue(String.valueOf(result).contains("totalPages=2"));
        }

        // 2026-11-20：操作人三件（srcUser/srcIp/opType）经 MCP 面透传——审计定位
        // 「这次改动谁做的、从哪台机器」不必再翻 Nacos 控制台；null 诚实保留。
        @Test
        void listHistoryCarriesOperatorFieldsThrough() {
            when(service.listHistory("n1", "DEFAULT_GROUP", "a.properties", 1, 10))
                    .thenReturn(InfrastructureConfigHistoryVO.builder()
                            .namespaceId("n1").group("DEFAULT_GROUP").dataId("a.properties")
                            .available(true).pageNum(1).pageSize(10)
                            .totalCount(1L).totalPages(1)
                            .records(Arrays.asList(
                                    new InfrastructureConfigHistoryVO.HistoryItemVO(
                                            4021L, "2026-11-19 10:15:30", "a1b2c3",
                                            "deploy-bot", "10.0.0.9", "U"),
                                    new InfrastructureConfigHistoryVO.HistoryItemVO(
                                            4018L, "2026-11-18 09:00:00", "d4e5f6")))
                            .build());
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "list-history", historyArgs(null));

            String rendered = String.valueOf(result);
            assertTrue(rendered.contains("deploy-bot"), "操作人要能进出参");
            assertTrue(rendered.contains("10.0.0.9"), "操作来源 IP 要能进出参");
            assertTrue(rendered.contains("opType=U"), "操作类型短码原样透传");
            assertTrue(rendered.contains("srcUser=null"), "数据面没回填就是 null——不是匿名");
        }

        @Test
        void getHistoryContentUnavailableAlsoDegradesStructurally() {
            when(service.getHistoryContent("n1", "DEFAULT_GROUP", "a.properties", 4021L))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE));
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "get-history",
                    historyArgs(null, "nid", Integer.valueOf(4021)));

            assertTrue(String.valueOf(result).contains("available=false"));
            assertTrue(String.valueOf(result).contains("HISTORY_NOT_AVAILABLE"));
        }

        @Test
        void getHistoryContentHappyPathCarriesMaskedContent() {
            when(service.getHistoryContent("n1", "DEFAULT_GROUP", "a.properties", 4021L))
                    .thenReturn(InfrastructureConfigHistoryContentVO.builder()
                            .namespaceId("n1").group("DEFAULT_GROUP").dataId("a.properties")
                            .nid(4021L).content("password=******").masked(true).build());
            McpToolInvoker invoker = invoker();

            Object result = invoker.invoke(principalWith("infra:config:view"),
                    "infra_config_center", "get-history",
                    historyArgs(null, "nid", Integer.valueOf(4021)));

            assertTrue(String.valueOf(result).contains("masked=true"));
        }

        @Test
        void historyOtherErrorCodesStillSurfaceAsErrors() {
            // 只有「能力不可用」降级成结构化返回；命名空间不可见等照常报错——
            // 否则调用方把 404 语义也当成「不支持历史查询」，排查方向跑偏。
            // 2026-11-21 波10 R182：出口从原样上抛域异常改为翻译成 -32603 带稳定码
            // （域异常 message 曾含数据面原文，落 handler 会以 INTERNAL_ERROR 拼出透给调用方）
            when(service.listHistory("n1", "DEFAULT_GROUP", "a.properties", 1, 10))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE));
            McpToolInvoker invoker = invoker();

            McpException ex = assertThrows(
                    McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "list-history", historyArgs(null)));
            assertEquals(-32603, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("NAMESPACE_NOT_VISIBLE"),
                    "报错要带稳定码以便分辨语义，实际=" + ex.getMessage());
        }

        @Test
        void historyGetRequiresNidFromListHistory() {
            McpToolInvoker invoker = invoker();
            McpException ex = assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "get-history", historyArgs(null)));
            assertTrue(String.valueOf(ex.getMessage()).contains("nid"), "实际=" + ex.getMessage());
        }

        @Test
        void historyRejectsUnknownArgumentsFailClosed() {
            McpToolInvoker invoker = invoker();
            Map<String, Object> args = historyArgs(null);
            args.put("confirm", Boolean.TRUE);
            assertThrows(McpException.class,
                    () -> invoker.invoke(principalWith("infra:config:view"),
                            "infra_config_center", "list-history", args));
        }

        private static Map<String, Object> historyArgs(Integer pageNum, Object... extras) {
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("namespaceId", "n1");
            args.put("group", "DEFAULT_GROUP");
            args.put("dataId", "a.properties");
            if (pageNum != null) {
                args.put("pageNum", pageNum);
                args.put("pageSize", Integer.valueOf(10));
            }
            for (int i = 0; i + 1 < extras.length; i += 2) {
                args.put(String.valueOf(extras[i]), extras[i + 1]);
            }
            return args;
        }

        // ── 2026-11-21 R149：diff 的 ignoreWhitespace / ignoreComments args 透传 ──
        // 参数名逐字（REST 同名同义）；str("true") 与 bool 两种形态都收，缺省 false；
        // 非布尔字符串按 integer() 判例报 -32602——静默回落会让模型以为开关生效了。

        @Test
        void diffPassesIgnoreSwitchesThroughWithStrAndBoolTolerance() {
            when(service.diffConfig("qa", null, "a.properties", "uat", null, null, true, true))
                    .thenReturn(InfrastructureConfigDiffVO.builder()
                            .paired(true).pairingRule("EXACT")
                            .leftNamespaceId("qa").leftDataId("a.properties")
                            .rightNamespaceId("uat").rightDataId("a.properties")
                            .identical(true).lines(Collections.emptyList())
                            .build());
            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("leftNamespaceId", "qa");
            args.put("leftDataId", "a.properties");
            args.put("rightNamespaceId", "uat");
            args.put("ignoreWhitespace", "true");
            args.put("ignoreComments", Boolean.TRUE);

            invoker().invoke(principalWith("infra:config:view"),
                    "infra_config_center", "diff", args);

            verify(service).diffConfig("qa", null, "a.properties", "uat", null, null, true, true);
        }

        @Test
        void diffDefaultsIgnoreSwitchesToFalseAndRejectsNonBooleanValues() {
            when(service.diffConfig("qa", null, "a.properties", "uat", null, null, false, false))
                    .thenReturn(InfrastructureConfigDiffVO.builder()
                            .paired(true).pairingRule("EXACT")
                            .leftNamespaceId("qa").leftDataId("a.properties")
                            .rightNamespaceId("uat").rightDataId("a.properties")
                            .lines(Collections.emptyList())
                            .build());
            Map<String, Object> noSwitchArgs = new LinkedHashMap<String, Object>();
            noSwitchArgs.put("leftNamespaceId", "qa");
            noSwitchArgs.put("leftDataId", "a.properties");
            noSwitchArgs.put("rightNamespaceId", "uat");

            invoker().invoke(principalWith("infra:config:view"),
                    "infra_config_center", "diff", noSwitchArgs);

            verify(service).diffConfig("qa", null, "a.properties", "uat", null, null, false, false);

            Map<String, Object> badArgs = new LinkedHashMap<String, Object>(noSwitchArgs);
            badArgs.put("ignoreWhitespace", "yes");
            McpException ex = assertThrows(McpException.class,
                    () -> invoker().invoke(principalWith("infra:config:view"),
                            "infra_config_center", "diff", badArgs));
            assertTrue(String.valueOf(ex.getMessage()).contains("ignoreWhitespace"),
                    "报错要带参数名，实际=" + ex.getMessage());
        }

        @Test
        void getConfigRequiresDataId() {            McpToolInvoker invoker = invoker();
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
                            args("healthState", "BROKEN")));
            // 与 sortBy 同款：非法值报 -32602 且消息带合法值全集，一轮自我纠正。
            // （大小写变体已按 REST 同源口径归一：healthy 合法、BROKEN 才是非法值——
            // 见下方多值化测试组，四态是封闭枚举，归一后取值域仍封闭。）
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

        // ── 2026-11-19（三刀之一）：healthState 多值化（string|array 双形态）──
        // REST 侧 healthStates 本就是多选（「只看异常」= [DEGRADED, BLOCKED]），MCP
        // 此前只包单值。归一口径与 REST QueryNormalizer#normalizeHealthStates 同款：
        // 大写归一（四态封闭枚举，归一后仍封闭——与 sortBy 开放字段名域刻意不同）、
        // 空白项跳过、去重保序、非法值 -32602 带全集与**原值**。老客户端单值照用。

        @Test
        void legacySingleValueHealthStateIsNormalizedToUppercase() {
            // 单值形态兼容（老客户端不改代码）+ 大写归一（与 REST 同源口径）
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("healthState", "healthy"));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertEquals(Collections.singletonList("HEALTHY"), captor.getValue().getHealthStates());
        }

        @Test
        void arrayHealthStateNormalizesSkipsBlanksAndDedupes() {
            // 「只看异常」双值 + 大小写混写 + 重复 + 空串/null 项：归一、跳空、去重保序后
            // 下推 service 的是干净的 [DEGRADED, BLOCKED]——不给 SQL 添无意义的多余 IN 项
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("healthState", Arrays.asList("degraded", "BLOCKED", "", null, "Degraded")));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertEquals(Arrays.asList("DEGRADED", "BLOCKED"), captor.getValue().getHealthStates());
        }

        @Test
        void arrayOfBlankHealthStatesMeansNoFilter() {
            // 全空数组＝不过滤（与 REST 宽松语义同款）：空项是序列化边角不是攻击面
            when(connections.list(any())).thenReturn(null);
            invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                    args("healthState", Arrays.asList("  ", "")));
            ArgumentCaptor<InfrastructureConnectionQuery> captor =
                    ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
            verify(connections).list(captor.capture());
            assertTrue(captor.getValue().getHealthStates().isEmpty(),
                    "全空白项应等于没传（空列表不过滤），实际=" + captor.getValue().getHealthStates());
        }

        @Test
        void unknownHealthStateInsideArrayIsRejectedWithOriginalValue() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("healthState", Arrays.asList("DEGRADED", "BROKEN"))));
            // 报错必须带原值 BROKEN（模型对得上是哪一项坏了）+ 合法值全集（怎么改）
            assertEquals(-32602, ex.getCode());
            assertTrue(ex.getMessage().contains("BROKEN"), "实际=" + ex.getMessage());
            for (String legal : Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN")) {
                assertTrue(ex.getMessage().contains(legal), "报错要列出合法值 " + legal
                        + "，实际=" + ex.getMessage());
            }
            verify(connections, never()).list(any());
        }

        @Test
        void nonStringNonArrayHealthStateIsRejectedAsFormatError() {
            // 数字/对象既不是 string 也不是 array：按格式错误拒下，静默忽略会让模型
            // 以为过滤生效了
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_connections", "list",
                            args("healthState", Integer.valueOf(42))));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("healthState"), "实际=" + ex.getMessage());
            verify(connections, never()).list(any());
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

        // ── 2026-11-19（三刀之二）：infra_resources.search 补 sortBy/sortOrder ──
        // REST 侧早有排序（服务端 resourceOrderByOf 白名单下推 SQL），服务端对未知键
        // 静默回退 BM25 序——对模型是陷阱（以为排了），MCP 层 -32602 拦下带全集。
        // sortBy 白名单三份分家：连接 / 平台链接 / 资源不是同一份集合。

        @Test
        void resourcesSearchSortParamsPassThroughToQuery() {
            when(resources.search(any(), any())).thenReturn(null);
            invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                    args("keyword", "orders", "sortBy", "lastSeenAt", "sortOrder", "desc"));
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery> captor =
                    ArgumentCaptor.forClass(io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery.class);
            verify(resources).search(captor.capture(), any());
            assertEquals("lastSeenAt", captor.getValue().getSortBy());
            assertEquals("desc", captor.getValue().getSortOrder());
        }

        @Test
        void resourcesSearchUnknownSortByIsRejectedWithTheLegalValueSet() {
            // "name" 是连接工具的合法排序键、不是资源的——跨工具带过来的习惯必须拦下
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources",
                            "search", args("sortBy", "name")));
            assertEquals(-32602, ex.getCode());
            for (String legal : Arrays.asList("instanceCount", "lastSeenAt", "displayName")) {
                assertTrue(ex.getMessage().contains(legal),
                        "报错要列出合法值 " + legal + "，实际=" + ex.getMessage());
            }
            verify(resources, never()).search(any(), any());
        }

        @Test
        void resourcesSearchUnknownSortOrderIsRejected() {
            // 服务端 sortOrder 大小写不敏感收敛——MCP 层沿用连接/链接的严格 asc/desc
            // 白名单（跨工具同参数同口径），"descending" 拒下
            assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_resources",
                            "search", args("sortOrder", "descending")));
            verify(resources, never()).search(any(), any());
        }

        @Test
        void resourcesSearchDefaultOrderUntouchedWhenSortAbsent() {
            // 不传排序 → query.sortBy 保持 null → 服务端走既有 BM25 打分序，默认序不变
            when(resources.search(any(), any())).thenReturn(null);
            invoker.invoke(principal("infra:resource-locator:view"), "infra_resources", "search",
                    args("keyword", "orders"));
            ArgumentCaptor<io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery> captor =
                    ArgumentCaptor.forClass(io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery.class);
            verify(resources).search(captor.capture(), any());
            assertNull(captor.getValue().getSortBy(), "未传 sortBy 时不得替调用方选排序键");
            assertNull(captor.getValue().getSortOrder());
        }

        @Test
        void completionOffersResourceSortCandidatesFromItsOwnWhitelist() {
            // sortBy 候选三分家：把连接的 name/latency 建议给资源，模型照填下一轮必撞
            // -32602——候选必须与该工具的校验白名单同源
            assertEquals(Arrays.asList("instanceCount", "lastSeenAt", "displayName"),
                    McpToolInvoker.completionEnumValues("infra_resources", "search", "sortBy"));
            assertFalse(McpToolInvoker.completionEnumValues("infra_resources", "search", "sortBy")
                    .contains("name"), "连接的排序键不得串入资源的候选");
            assertTrue(McpToolInvoker.completionArgumentNames("infra_resources", "search")
                    .containsAll(Arrays.asList("sortBy", "sortOrder")),
                    "参数名候选与 KNOWN_ARGUMENTS 同源：新参数都要可补全");
        }

        // ── 2026-11-19 P1：infra_platform_links.list 过滤/分页/排序 ──────────
        // 此前该动作零参数全量倾倒，是工具矩阵里唯一没有过滤/分页/排序的只读动作。
        // REST 侧 list 同样全量（小表、前端本地过滤），故过滤分页落在 invoker 层内存做，
        // total 是全量计数真值（totalReliable 恒 true）——取舍见
        // McpToolInvoker#platformLinkPage 的注释。

        /** 三条样本：故意让 linkName/platformGroup/url/environment 各有可区分的命中面。 */
        private static List<InfrastructurePlatformLinkVO> sampleLinks() {
            return Arrays.asList(
                    link(1L, "数据平台", "Hermes 控制台", "qa", "https://hermes.qa.example.com", 2),
                    link(2L, "DataGroup", "Grafana", "prod", "https://grafana.example.com", 1),
                    link(3L, "数据平台", "任务中心", "qa2", "https://task.qa2.example.com", 3));
        }

        private static InfrastructurePlatformLinkVO link(long id, String platformGroup, String linkName,
                                                         String environment, String url, int sortNo) {
            return new InfrastructurePlatformLinkVO(id, platformGroup, linkName, environment, url,
                    "acc", false, "", sortNo, "tester", java.time.Instant.EPOCH);
        }

        @SuppressWarnings("unchecked")
        private PageResult<InfrastructurePlatformLinkVO> listLinks(Object... keyValues) {
            when(platform.list()).thenReturn(sampleLinks());
            return (PageResult<InfrastructurePlatformLinkVO>) invoker.invoke(
                    principal("infra:resource-locator:view"), "infra_platform_links", "list",
                    args(keyValues));
        }

        @Test
        void platformLinkListReturnsPageShapeWithTotalAndReliableTotal() {
            PageResult<InfrastructurePlatformLinkVO> page = listLinks();
            assertEquals(3, page.getTotal(), "total 应为过滤命中总数（分页前口径）");
            assertEquals(3, page.getRecords().size());
            assertTrue(page.isTotalReliable(), "内存全量过滤的 total 是真值，不是估算");
        }

        @Test
        void keywordMatchesNameGroupAndUrlCaseInsensitively() {
            // 三路各自命中：linkName（大写关键词命中小写内容）、platformGroup、url
            assertEquals(Long.valueOf(1L), listLinks("keyword", "HERMES").getRecords().get(0).getId());
            assertEquals(Long.valueOf(2L), listLinks("keyword", "datagroup").getRecords().get(0).getId());
            assertEquals(Long.valueOf(3L), listLinks("keyword", "QA2.EXAMPLE").getRecords().get(0).getId());
        }

        @Test
        void emptyFilterResultKeepsPageShapeWithZeroTotal() {
            // 空集不是 null 也不是报错：模型要能拿到 total=0 的完整分页形状
            PageResult<InfrastructurePlatformLinkVO> page = listLinks("keyword", "不存在的关键词");
            assertEquals(0, page.getTotal());
            assertTrue(page.getRecords().isEmpty());
        }

        @Test
        void environmentAndPlatformGroupFilterExactlyCaseSensitive() {
            // environment=qa 精确命中 1 条：qa2 是不同的值，不得被子串/前缀误吞
            assertEquals(1, listLinks("environment", "qa").getTotal());
            assertEquals(2, listLinks("platformGroup", "数据平台").getTotal());
            // 精确匹配大小写敏感：QA 不命中 qa（环境名是开放字符串域、无可归一的封闭枚举——
            // 与 healthState 四态白名单归一不同，那边归一后取值域仍封闭）
            assertEquals(0, listLinks("environment", "QA").getTotal());
        }

        @Test
        void pagingSlicesAfterFilteringAndReportsFilteredTotal() {
            // 5 条 qa 链接 + pageSize=2 翻第 2 页：total 是**过滤后**的 5，不是全量行数
            List<InfrastructurePlatformLinkVO> rows = new ArrayList<InfrastructurePlatformLinkVO>();
            for (long id = 1; id <= 5; id++) {
                rows.add(link(id, "g", "n" + id, "qa", "https://x" + id, (int) id));
            }
            rows.add(link(6L, "g", "prod-row", "prod", "https://x6", 6));
            when(platform.list()).thenReturn(rows);
            @SuppressWarnings("unchecked")
            PageResult<InfrastructurePlatformLinkVO> page = (PageResult<InfrastructurePlatformLinkVO>)
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("environment", "qa", "pageNum", "2", "pageSize", "2"));
            assertEquals(5, page.getTotal());
            assertEquals(2, page.getRecords().size());
            assertEquals(Long.valueOf(3L), page.getRecords().get(0).getId());
            assertEquals(Long.valueOf(4L), page.getRecords().get(1).getId());
        }

        @Test
        void defaultsApplyFirstPageOfTwenty() {
            // 不带任何参数：默认第 1 页、每页 20——不再是全量倾倒
            List<InfrastructurePlatformLinkVO> rows = new ArrayList<InfrastructurePlatformLinkVO>();
            for (long id = 1; id <= 25; id++) {
                rows.add(link(id, "g", "n" + id, "qa", "https://x" + id, (int) id));
            }
            when(platform.list()).thenReturn(rows);
            @SuppressWarnings("unchecked")
            PageResult<InfrastructurePlatformLinkVO> page = (PageResult<InfrastructurePlatformLinkVO>)
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args());
            assertEquals(25, page.getTotal());
            assertEquals(20, page.getRecords().size());
        }

        @Test
        void pageSizeClampsToUpperBoundAndPageNumClampsToOne() {
            // 范围收敛而非报错：pageSize=1000 收敛 200（上限），pageNum=0 收敛 1——
            // 格式错误（非整数）才 fail-fast，调优值越界给宽容边界
            List<InfrastructurePlatformLinkVO> rows = new ArrayList<InfrastructurePlatformLinkVO>();
            for (long id = 1; id <= 250; id++) {
                rows.add(link(id, "g", "n" + id, "qa", "https://x" + id, (int) id));
            }
            when(platform.list()).thenReturn(rows);
            @SuppressWarnings("unchecked")
            PageResult<InfrastructurePlatformLinkVO> oversized = (PageResult<InfrastructurePlatformLinkVO>)
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("pageSize", "1000"));
            assertEquals(200, oversized.getRecords().size(), "pageSize 必须收敛到上限 200");
            assertEquals(250, oversized.getTotal());
            @SuppressWarnings("unchecked")
            PageResult<InfrastructurePlatformLinkVO> zeroPage = (PageResult<InfrastructurePlatformLinkVO>)
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("pageNum", "0", "pageSize", "10"));
            assertEquals(10, zeroPage.getRecords().size(), "pageNum=0 必须按第 1 页处理");
            assertEquals(Long.valueOf(1L), zeroPage.getRecords().get(0).getId());
        }

        @Test
        void pageNumBeyondRangeReturnsEmptyPageNotError() {
            // 越界页返回空 records + 不变的 total：模型据此知道「翻完了」而不是「出错了」
            PageResult<InfrastructurePlatformLinkVO> page = listLinks("pageNum", "99");
            assertEquals(3, page.getTotal());
            assertTrue(page.getRecords().isEmpty());
        }

        @Test
        void unknownSortByIsRejectedWithTheLegalValueSet() {
            // "name" 是连接工具的合法排序键、不是平台链接的——跨工具带过来的习惯必须拦下
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("sortBy", "name")));
            assertEquals(-32602, ex.getCode());
            for (String legal : Arrays.asList("linkName", "platformGroup", "environment", "sortNo")) {
                assertTrue(ex.getMessage().contains(legal),
                        "报错要列出合法值 " + legal + "，实际=" + ex.getMessage());
            }
            verify(platform, never()).list();
        }

        @Test
        void sortOrderWorksInBothDirections() {
            // 样本 sortNo 依次是 2,1,3：asc 应得 2→1→3（id 序），desc 应得 3→1→2
            List<Long> ascIds = new ArrayList<Long>();
            for (InfrastructurePlatformLinkVO row : listLinks("sortBy", "sortNo").getRecords()) {
                ascIds.add(row.getId());
            }
            assertEquals(Arrays.asList(2L, 1L, 3L), ascIds);
            List<Long> descIds = new ArrayList<Long>();
            for (InfrastructurePlatformLinkVO row : listLinks("sortBy", "sortNo", "sortOrder", "desc")
                    .getRecords()) {
                descIds.add(row.getId());
            }
            assertEquals(Arrays.asList(3L, 1L, 2L), descIds);
        }

        @Test
        void mistypedPlatformLinkFilterArgumentIsRejected() {
            // fail-fast 纪律随新参数扩展：keywords（拼错）不得被静默忽略
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:resource-locator:view"), "infra_platform_links",
                            "list", args("keywords", "x")));
            assertTrue(ex.getMessage().contains("keywords"), "实际=" + ex.getMessage());
            assertTrue(ex.getMessage().contains("keyword"), "报错要列出合法参数名，实际=" + ex.getMessage());
            verify(platform, never()).list();
        }

        @Test
        void completionOffersPlatformLinkCandidatesFromItsOwnWhitelist() {
            // sortBy 候选按工具分家：把连接的 name/verifiedAt/latency 建议给平台链接，
            // 模型照填下一轮必撞 -32602——候选必须与该工具的校验白名单同源
            assertEquals(Arrays.asList("linkName", "platformGroup", "environment", "sortNo"),
                    McpToolInvoker.completionEnumValues("infra_platform_links", "list", "sortBy"));
            assertFalse(McpToolInvoker.completionEnumValues("infra_connections", "list", "sortBy")
                    .contains("linkName"), "连接的 sortBy 候选不得串入链接的排序键");
            // 参数名候选与 KNOWN_ARGUMENTS 同源：新参数全部可补全
            assertTrue(McpToolInvoker.completionArgumentNames("infra_platform_links", "list")
                    .containsAll(Arrays.asList("keyword", "environment", "platformGroup",
                            "pageNum", "pageSize", "sortBy", "sortOrder")));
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
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Arrays.asList(doc));

            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "行情", "limit", "5"));

            // 2026-11-20 判例随迁：MCP 面返回是 {groups,count} 对象信封（REST 面仍是分组数组）
            assertTrue(result instanceof Map, "返回必须是 {groups,count} 对象信封（2026-11-20 协议合规）");
            @SuppressWarnings("unchecked")
            List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> groups =
                    (List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO>)
                    ((Map<String, Object>) result).get("groups");
            assertEquals(1, groups.size());
            assertEquals("CONNECTION", groups.get(0).getObjectType());
            assertEquals("连接", groups.get(0).getLabel());
            assertEquals("c1", groups.get(0).getItems().get(0).getObjectKey());
            // object_type 白名单按 key 权限下推：只有 connection:view 时不得出现 PLATFORM_LINK
            @SuppressWarnings("rawtypes")
            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
            assertEquals(Collections.singletonList("CONNECTION"), types.getValue());
        }

        @Test
        void unifiedSearchRejectsCallerWithoutAnyOfTheThreeViewPermissions() {
            // 2026-11-21 随迁（波7 K9）：门禁补第三权 infra:config:view 后，
            // config:view-only 调用者合法进门（CONFIG 走活桥）——判据改为**三权全无**才拒。
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:refresh"),
                            "infra_unified_search", "search", args("q", "行情")));
            assertEquals(-32003, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("infra:config:view"),
                    "报错要列出三权全集（含新补的 config:view），实际=" + ex.getMessage());
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
        }

        @Test
        void unifiedSearchAdmitsConfigOnlyCallerWithConfigTypesPushedDown() {
            // config-only：进门放行（此前被拒），objectTypes 下推只含 CONFIG——
            // doc 表没有 CONFIG 分区（投影零命中），空分组是正确结果而非越权
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            Object result = invoker.invoke(principal("infra:config:view"),
                    "infra_unified_search", "search", args("q", "quote"));
            assertTrue(result instanceof Map, "config-only 也要拿到 {groups,count} 信封，实际=" + result);
            @SuppressWarnings("rawtypes")
            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
            assertEquals(Collections.singletonList("CONFIG"), types.getValue(),
                    "object_type 白名单按 key 权限下推：config-only 只出 CONFIG");
        }

        @Test
        @SuppressWarnings("unchecked")
        void unifiedSearchConfigBridgeFeedsTheConfigGroupIntoTheEnvelope() {
            // CONFIG 活桥（2026-11-21）：QueryService#searchConfigObjects 的命中组进同一信封——
            // 调用形态与 K9 测试钉住的 public 入口一致（显式传 key 权限串，不吃宿主会话）
            io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService bridge =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService.class);
            invoker.setUnifiedSearchQueryService(bridge);
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO hit =
                    new io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO();
            hit.setObjectType("CONFIG");
            hit.setObjectKey("ns-qa|DEFAULT_GROUP|quote.yaml");
            hit.setTitle("quote.yaml");
            hit.setSubtitle("ns-qa/DEFAULT_GROUP");
            when(bridge.searchConfigObjects(org.mockito.ArgumentMatchers.eq("quote"), any(),
                    org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(Collections.singletonList(hit));

            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    principal("infra:config:view"),
                    "infra_unified_search", "search", args("q", "quote", "limit", "8"));

            List<?> groups = (List<?>) envelope.get("groups");
            assertEquals(1, groups.size(), "零 doc 命中 + 1 条活桥命中 → 只有 CONFIG 分组");
            io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO group =
                    (io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO) groups.get(0);
            assertEquals("CONFIG", group.getObjectType());
            assertEquals("配置", group.getLabel(), "展示名与命令面板同一份 objectTypeLabel");
            assertEquals("ns-qa|DEFAULT_GROUP|quote.yaml", group.getItems().get(0).getObjectKey());
            assertEquals(1, ((Number) envelope.get("count")).intValue(), "count 计入活桥命中");
            // 白名单不含 CONFIG（connection-only）时活桥不被触——权限下推同一条判定
            verify(bridge, times(1)).searchConfigObjects(any(), any(),
                    org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        void unifiedSearchConfigBridgeIsNotTouchedWithoutConfigPermission() {
            io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService bridge =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService.class);
            invoker.setUnifiedSearchQueryService(bridge);
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "quote"));
            verify(bridge, never()).searchConfigObjects(any(), any(),
                    org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        @SuppressWarnings("unchecked")
        void unifiedSearchConfigBridgeAbsentsSilentlyWhenNotAssembled() {
            // 活桥未装配（核心开门但 QueryService 缺席的防御路径）：CONFIG 组静默空，
            // doc 侧结果照常——与 K9 的「桥缺席=合法部署形态」同一语义
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    principal("infra:config:view"),
                    "infra_unified_search", "search", args("q", "quote"));
            assertTrue(((List<?>) envelope.get("groups")).isEmpty(), "无桥无命中 → 空分组而非报错");
            assertEquals(0, ((Number) envelope.get("count")).intValue());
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
            assertTrue(result instanceof Map && ((List<?>) ((Map<?, ?>) result).get("groups")).isEmpty()
                    && ((Number) ((Map<?, ?>) result).get("count")).intValue() == 0,
                    "空白 q 必须返回 {groups:[],count:0}（与命令面板一致），实际=" + result);
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
        }

        // ── 2026-11-19（三刀之三）：infra_unified_search.search 补 offset ──
        // 此前只有 limit≤20 翻不了页。语义=先按既有全序（title 精确置顶 → score →
        // title asc）取满 offset+limit 取数窗口，再窗口内切片——mapper 的 LIMIT 收
        // 窗口值（SQL 无 OFFSET，切片在 Java 侧）。窗口上限 200，越界 -32602 而非
        // 静默收敛（收敛 offset 等于把模型翻到的页换成另一页，比报错更误导）。

        /** 可识别的样本 doc：objectKey=k1..kN，title 精确置顶等排序语义由 SQL 保证，mock 只还序。 */
        private static io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc doc(String key) {
            io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc doc =
                    new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
            doc.setObjectType("CONNECTION");
            doc.setObjectKey(key);
            doc.setTitle("行情-" + key);
            doc.setSubtitle("MySQL");
            return doc;
        }

        @Test
        void unifiedSearchOffsetSlicesInsideTheFetchedWindow() {
            // 5 条命中、limit=2、offset=2：应取回第 3、4 条；mapper 的 LIMIT 收
            // 窗口 4（=offset+limit），不是裸 limit——窗口取不满时切片起点就错了
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Arrays.asList(doc("k1"), doc("k2"), doc("k3"), doc("k4"), doc("k5")));
            @SuppressWarnings("unchecked")
            List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> groups =
                    (List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO>)
                    ((Map<String, Object>) invoker.invoke(principal("infra:connection:view"),
                            "infra_unified_search",
                            "search", args("q", "行情", "limit", "2", "offset", "2"))).get("groups");
            assertEquals(1, groups.size());
            List<String> keys = new ArrayList<String>();
            for (io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO item
                    : groups.get(0).getItems()) {
                keys.add(item.getObjectKey());
            }
            assertEquals(Arrays.asList("k3", "k4"), keys);
            verify(unifiedSearch).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.eq(4), any());
        }

        @Test
        void unifiedSearchOffsetBeyondHitsReturnsEmptyGroupsNotError() {
            // 3 条命中、offset=10：翻过了头是「翻完了」（空分组数组），不是「出错了」
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Arrays.asList(doc("k1"), doc("k2"), doc("k3")));
            Object result = invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "行情", "offset", "10"));
            assertTrue(result instanceof Map && ((List<?>) ((Map<?, ?>) result).get("groups")).isEmpty(),
                    "越界 offset 应返回 {groups:[],count:0} 而非报错，实际=" + result);
        }

        @Test
        void unifiedSearchLimitAndOffsetComposeAcrossPages() {
            // 翻页连续性：limit=3 的第 0 页 [k1..k3] 与第 1 页(offset=3) [k4..k5]
            // 拼起来正好是全序命中——切片错了必然拼不齐
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Arrays.asList(doc("k1"), doc("k2"), doc("k3"), doc("k4"), doc("k5")));
            @SuppressWarnings("unchecked")
            List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> firstPage =
                    (List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO>)
                    ((Map<String, Object>) invoker.invoke(principal("infra:connection:view"),
                            "infra_unified_search",
                            "search", args("q", "行情", "limit", "3"))).get("groups");
            @SuppressWarnings("unchecked")
            List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO> secondPage =
                    (List<io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO>)
                    ((Map<String, Object>) invoker.invoke(principal("infra:connection:view"),
                            "infra_unified_search",
                            "search", args("q", "行情", "limit", "3", "offset", "3"))).get("groups");
            assertEquals(3, firstPage.get(0).getItems().size());
            // 第二页只回 2 条且 < limit：模型据此知道翻完了（这正是不加 nextOffset 字段
            // 的判据——窗口语义下「本页条数 < limit」是精确的翻完信号）
            assertEquals(2, secondPage.get(0).getItems().size());
            assertEquals("k4", secondPage.get(0).getItems().get(0).getObjectKey());
            assertEquals("k5", secondPage.get(0).getItems().get(1).getObjectKey());
        }

        @Test
        void unifiedSearchNegativeOrNonIntegerOffsetIsRejected() {
            // 格式错误 fail-fast：负 offset / 非整数 offset 都 -32602，绝不触 SQL
            McpException negative = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_unified_search",
                            "search", args("q", "行情", "offset", "-1")));
            assertEquals(-32602, negative.getCode());
            McpException nonInteger = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_unified_search",
                            "search", args("q", "行情", "offset", "abc")));
            assertEquals(-32602, nonInteger.getCode());
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
        }

        @Test
        void unifiedSearchWindowCapRejectsDeepPaging() {
            // offset=195 + limit=20 → 窗口 215 超上限 200：拒绝并报出上限（对齐连接侧
            // 「超界页码拒绝」判例——收敛 offset 会静默把模型翻到的页换成另一页）
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(principal("infra:connection:view"), "infra_unified_search",
                            "search", args("q", "行情", "limit", "20", "offset", "195")));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("200"),
                    "报错要带窗口上限，实际=" + ex.getMessage());
            verify(unifiedSearch, never()).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
        }

        // ── 2026-11-22 RESOURCE/SOURCE 行级授权接线（补波8 R166 B4 在 MCP 面的独立接线）──
        // 判据链三件套的 mock 形态与 REST 面 UnifiedSearchResourceGateTests 同款；行为契约：
        // 有资源权 + 判据可得 → RESOURCE/SOURCE 留在下推白名单、授权 source_key 集
        // （形状过滤后）传给 mapper 且喂给 SOURCE 活桥（同一份判据）；判据不可得
        // （链缺席/解析失败/授权集空）→ 两组从下推白名单移除、判据传 null——
        // mapper 对 null 的语义是整段丢弃，fail-closed 不放大；无资源权 → 类型门
        // （searchableObjectTypes）先挡，判据链根本不触。

        /** 64 位 hex 的合法 source_key 形状（sha256 输出），与 REST 面测试同款样本。 */
        private static String hex64(char c) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 64; i++) {
                sb.append(c);
            }
            return sb.toString();
        }

        /** REAL origin 的判据运行时替身（与 REST 面 runtimeOfRealOrigin 同款）。 */
        private static io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime realOriginRuntime() {
            org.springframework.core.env.Environment environment =
                    mock(org.springframework.core.env.Environment.class);
            when(environment.getActiveProfiles()).thenReturn(new String[0]);
            return new io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime(environment);
        }

        /** 判据链的 policy 替身：allowedCatalogScope 恒还单个 NACOS/qa 授权位置。 */
        private static io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy policyOfLocations() {
            io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy policy =
                    mock(io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy.class);
            when(policy.allowedCatalogScope(
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope.class),
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction.class),
                    org.mockito.ArgumentMatchers.anySet()))
                    .thenReturn(Collections.singletonList(
                            io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation.builder()
                                    .providerType(io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.NACOS)
                                    .environment("qa")
                                    .build()));
            return policy;
        }

        /** 判据链的 catalog mapper 替身：还「两个合法 + 一个脏 + 一个 null」的原始集。 */
        private static io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper mapperOfKeys(
                String... rawKeys) {
            io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper catalogMapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper.class);
            when(catalogMapper.selectAuthorizedSourceKeys(any(), any()))
                    .thenReturn(Arrays.asList(rawKeys));
            return catalogMapper;
        }

        @Test
        @SuppressWarnings("rawtypes")
        void unifiedSearchPushesAuthorizedSourceKeysForResourceAndSourceGroups() {
            // 有资源权 + 判据链完整：RESOURCE/SOURCE 留在下推白名单（GROUP_ORDER 序），
            // 授权集按 sha256 hex 形状过滤后传给 mapper——授权外的行由 SQL 谓词丢弃
            String keyA = hex64('a');
            String keyB = hex64('b');
            invoker.setResourceAuthzDeps(policyOfLocations(),
                    mapperOfKeys(keyA, "NOT-A-SHA256", null, keyB), realOriginRuntime());
            io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc resource =
                    new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
            resource.setObjectType("RESOURCE");
            resource.setObjectKey("identity-1");
            resource.setTitle("订单库");
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.singletonList(resource));

            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    principal("infra:resource-locator:view"),
                    "infra_unified_search", "search", args("q", "orders"));

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            ArgumentCaptor<List> authz = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), authz.capture());
            assertEquals(Arrays.asList("RESOURCE", "PLATFORM_LINK", "SOURCE"), types.getValue(),
                    "判据在场时资源域三组保留下推（类型门 + 行级判据双层都在）");
            assertEquals(Arrays.asList(keyA, keyB), authz.getValue(),
                    "授权集按形状过滤后原序下推（脏 key/null 剔除，判据链的防御形态）");
            List<?> groups = (List<?>) envelope.get("groups");
            assertEquals("RESOURCE", ((io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO)
                    groups.get(0)).getObjectType(), "授权 doc 行照常进信封（行级过滤在 SQL）");
        }

        @Test
        @SuppressWarnings("rawtypes")
        void unifiedSearchDropsResourceAndSourceWhenAuthzChainNotAssembled() {
            // 判据链缺席（三件套未软注入）：fail-closed——RESOURCE/SOURCE 从下推白名单
            // 移除（PLATFORM_LINK 留下：连接域语义不该被资源域判据链连坐），判据传 null
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService bridge =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService.class);
            invoker.setUnifiedSearchQueryService(bridge);

            invoker.invoke(principal("infra:resource-locator:view"),
                    "infra_unified_search", "search", args("q", "orders"));

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            ArgumentCaptor<List> authz = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), authz.capture());
            assertEquals(Collections.singletonList("PLATFORM_LINK"), types.getValue(),
                    "判据链缺席时 RESOURCE/SOURCE 移除、PLATFORM_LINK 照常（fail-closed 单组降级）");
            assertEquals(null, authz.getValue(), "判据缺席时传 null——mapper 侧两类行整段丢弃，不许当全开放行");
            verify(bridge, never()).searchSourceObjects(any(), any(),
                    org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        @SuppressWarnings("rawtypes")
        void unifiedSearchDegradesResourceGroupsOnlyWhenAuthzResolutionFails() {
            // 判据解析失败（目录禁用抛出/链路异常）：只降级 RESOURCE/SOURCE 两组，
            // 搜索整体不炸、CONNECTION 照常——REST 面 authzResolutionFailure 同判
            io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy broken =
                    mock(io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy.class);
            when(broken.allowedCatalogScope(
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope.class),
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction.class),
                    org.mockito.ArgumentMatchers.anySet()))
                    .thenThrow(new RuntimeException("catalog disabled"));
            invoker.setResourceAuthzDeps(broken,
                    mapperOfKeys(hex64('a')), realOriginRuntime());
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());

            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    principal("infra:connection:view", "infra:resource-locator:view"),
                    "infra_unified_search", "search", args("q", "orders"));

            assertTrue(envelope.containsKey("groups"), "判据链故障不炸整次搜索（诚实降级）");
            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
            assertEquals(Arrays.asList("CONNECTION", "PLATFORM_LINK"), types.getValue(),
                    "解析失败只废 RESOURCE/SOURCE，连接组不得被资源域判据连坐");
        }

        @Test
        @SuppressWarnings("rawtypes")
        void unifiedSearchNeverTouchesAuthzChainWithoutLocatorPermission() {
            // 无资源权：类型门（searchableObjectTypes）先挡——RESOURCE/SOURCE 不在
            // 下推白名单，判据链整段不触（policy 的 allowedCatalogScope 一次都不调）
            io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy policy = policyOfLocations();
            invoker.setResourceAuthzDeps(policy,
                    mapperOfKeys(hex64('a')), realOriginRuntime());
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());

            invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "orders"));

            ArgumentCaptor<List> types = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), types.capture(),
                    org.mockito.ArgumentMatchers.anyInt(), any());
            assertEquals(Collections.singletonList("CONNECTION"), types.getValue(),
                    "无资源定位权时 RESOURCE/SOURCE 不出现在下推白名单（分组仍丢弃）");
            verify(policy, never()).allowedCatalogScope(
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope.class),
                    any(io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction.class),
                    org.mockito.ArgumentMatchers.anySet());
        }

        @Test
        @SuppressWarnings({"unchecked", "rawtypes"})
        void unifiedSearchSourceBridgeFeedsHitsWithTheSameAuthzKeys() {
            // SOURCE 活桥：吃与 doc 侧同一份授权集（判据链解析一次、两路共用），
            // 桥的命中组进同一信封；桥缺席/判据缺席时不触（前两用例已钉 never()）
            String keyA = hex64('a');
            String keyB = hex64('b');
            invoker.setResourceAuthzDeps(policyOfLocations(),
                    mapperOfKeys(keyA, keyB), realOriginRuntime());
            io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService bridge =
                    mock(io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService.class);
            invoker.setUnifiedSearchQueryService(bridge);
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.<io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc>emptyList());
            io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO hit =
                    new io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO();
            hit.setObjectType("SOURCE");
            hit.setObjectKey(keyA);
            hit.setTitle("MYSQL · qa · quote-conn");
            when(bridge.searchSourceObjects(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(Collections.singletonList(hit));

            Map<String, Object> envelope = (Map<String, Object>) invoker.invoke(
                    principal("infra:resource-locator:view"),
                    "infra_unified_search", "search", args("q", "quote"));

            ArgumentCaptor<List> authz = ArgumentCaptor.forClass(List.class);
            verify(unifiedSearch).search(any(), any(), any(),
                    org.mockito.ArgumentMatchers.anyInt(), authz.capture());
            verify(bridge).searchSourceObjects(org.mockito.ArgumentMatchers.eq("quote"),
                    org.mockito.ArgumentMatchers.eq(Arrays.asList(keyA, keyB)),
                    org.mockito.ArgumentMatchers.anyInt());
            assertEquals(Arrays.asList(keyA, keyB), authz.getValue(),
                    "doc 侧与活桥侧收到同一份判据（一次解析、两路共用，不自造第二套）");
            List<?> groups = (List<?>) envelope.get("groups");
            assertEquals(1, groups.size(), "零 doc 命中 + 1 条活桥命中 → 只有 SOURCE 分组");
            io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO group =
                    (io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO) groups.get(0);
            assertEquals("SOURCE", group.getObjectType());
            assertEquals("来源", group.getLabel());
            assertEquals(1, ((Number) envelope.get("count")).intValue(), "count 计入活桥命中");
        }

        // ── 2026-11-20 协议合规：infra_unified_search 返回体包 {groups,count} 信封 ──
        // zcode 官方 SDK 严格校验（2026-11-20 真机 E2E 断连判例，同 outputSchema 判例）：
        // 工具返回必须能落在 type:"object" 的 outputSchema 下，裸 List 声明不了、也过不了
        // 校验。该工具 2026-11-19 才面世、消费方可控，直接改返回体（REST 命令面板
        // /api/infrastructure/search 不走这条链，不受影响）。

        @Test
        void unifiedSearchReturnsObjectEnvelopeWithGroupsAndCount() {
            // 两类命中 → 两个分组；count 是「条目总数」不是「分组数」——单分组多条时最易错
            io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc link =
                    new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
            link.setObjectType("PLATFORM_LINK");
            link.setObjectKey("p1");
            link.setTitle("行情面板");
            when(unifiedSearch.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Arrays.asList(doc("c1"), link, doc("c2")));
            Object result = invoker.invoke(
                    principal("infra:connection:view", "infra:resource-locator:view"),
                    "infra_unified_search", "search", args("q", "行情"));
            assertTrue(result instanceof Map,
                    "返回必须是对象信封（2026-11-20 判例：裸数组落不进 type:object 的 outputSchema）");
            @SuppressWarnings("unchecked")
            Map<String, Object> envelope = (Map<String, Object>) result;
            assertEquals(new LinkedHashSet<String>(Arrays.asList("groups", "count")),
                    envelope.keySet(), "信封顶层字段必须恰为 groups+count");
            assertEquals(2, ((List<?>) envelope.get("groups")).size(), "两类命中 → 两个分组");
            assertEquals(3, ((Number) envelope.get("count")).intValue(),
                    "count=groups 内条目总数（c1+p1+c2=3），不是分组数 2");
        }

        @Test
        void unifiedSearchEmptyStateIsGroupsEmptyAndCountZero() {
            // 空态（空白 q 短路）与越界 offset 同形：{groups:[],count:0}——不是裸空数组
            Object blank = invoker.invoke(principal("infra:connection:view"),
                    "infra_unified_search", "search", args("q", "   "));
            assertTrue(blank instanceof Map, "空态也必须是对象信封，实际=" + blank);
            @SuppressWarnings("unchecked")
            Map<String, Object> envelope = (Map<String, Object>) blank;
            assertTrue(((List<?>) envelope.get("groups")).isEmpty(), "空白 q 空分组");
            assertEquals(0, ((Number) envelope.get("count")).intValue(), "空态 count=0");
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

        /**
         * 2026-11-20 判例（zcode 真机 E2E 断连）：官方 MCP SDK 的 zod 严格校验
         * tools/list 响应里每个工具的 outputSchema，顶层必须是 {@code type:"object"}
         * （MCP 规范 2025-03-26+ 的硬约束）——顶层只有 oneOf+description（四个多 action
         * 工具曾如此）或 {@code type:"array"}（infra_unified_search 曾如此）都会被按
         * {@code expected "object"} 拒收，客户端直接断连。oneOf 各分支与顶层 type 合法共存。
         */
        @Test
        void everyOutputSchemaTopLevelTypeIsObject() {
            for (McpToolDefinition definition : registry.listDefinitions()) {
                assertEquals("object", String.valueOf(definition.getOutputSchema().get("type")),
                        definition.getName() + " 的 outputSchema 顶层 type 必须是 \"object\""
                                + "（2026-11-20 zcode 实测：非 object 被 zod 判非法断连）");
            }
        }

        /**
         * 2026-11-21 判例（zcode 断连，structuredContent 判例的 schema 侧不变式）：
         * oneOf 的每个变体也必须是 object 形——变体是 string/array 意味着该 action 的
         * 返回根不是对象，tools/call 挂 structuredContent 时无法对上 outputSchema。
         * 此前 refresh-single（string 回执）与 sources/list-namespaces/list-groups
         * （裸数组）四个分支违规，已信封化。
         */
        @Test
        @SuppressWarnings("unchecked")
        void everyOutputSchemaOneOfVariantIsObjectTyped() {
            for (McpToolDefinition definition : registry.listDefinitions()) {
                Object variants = definition.getOutputSchema().get("oneOf");
                if (!(variants instanceof List)) {
                    continue;
                }
                for (Object variant : (List<Object>) variants) {
                    assertEquals("object", String.valueOf(((Map<String, Object>) variant).get("type")),
                            definition.getName() + " 的 oneOf 变体必须是 object 形"
                                    + "（2026-11-21 判例：非对象分支挂不出 structuredContent）");
                }
            }
        }

        @Test
        void sessionOutputSchemaMatchesInvokerReturnFieldByField() throws Exception {
            // keyService=null → quota 走 enforced=false 分支：返回 11 个顶层字段（oneOf 第 0 支）
            McpToolInvoker invoker = new McpToolInvoker(null, null, null);
            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:connection:view")), false),
                    "infra_session", "session", new LinkedHashMap<String, Object>());

            Set<String> returned = serializedFieldNames(data);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>)
                    oneOfVariant(registry.find("infra_session"), 0).get("properties");
            assertEquals(properties.keySet(), returned,
                    "infra_session.session：schema 声明与 invoker 返回必须逐字段一致（返回=" + returned + "）");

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

            // security-audit（oneOf 第 1 支）：需 infra:mcp:overview 权限，返回字段与 schema 逐一对齐
            io.github.dengmeiluan.infra.audit.InfraSecurityAuditService auditService =
                    new io.github.dengmeiluan.infra.audit.InfraSecurityAuditService(
                            new io.github.dengmeiluan.infra.audit.InMemoryInfraSecurityAuditStore(),
                            null, null, null);
            invoker.setSecurityAuditService(auditService);
            Object auditData = invoker.invoke(
                    new McpPrincipal("audit-key",
                            new HashSet<String>(Arrays.asList("infra:mcp:overview")), false),
                    "infra_session", "security-audit", new LinkedHashMap<String, Object>());
            Set<String> auditReturned = serializedFieldNames(auditData);
            @SuppressWarnings("unchecked")
            Map<String, Object> auditProperties = (Map<String, Object>)
                    oneOfVariant(registry.find("infra_session"), 1).get("properties");
            assertEquals(auditProperties.keySet(), auditReturned,
                    "infra_session.security-audit：schema 声明与 invoker 返回必须逐字段一致（返回=" + auditReturned + "）");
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

            com.fasterxml.jackson.databind.JsonNode root =
                    MAPPER.readTree(MAPPER.writeValueAsString(data));
            // 2026-11-21 判例随迁：list-namespaces 返回 {items,count} 信封——先对账信封顶层，
            // 再下钻 items[0] 行字段（信封 properties 在 oneOf 第一支上，不在 outputSchema 顶层）
            @SuppressWarnings("unchecked")
            Map<String, Object> envelopeProperties =
                    (Map<String, Object>) oneOfVariant(registry.find("infra_config_center"), 0)
                            .get("properties");
            assertEquals(new LinkedHashSet<String>(Arrays.asList("items", "count")),
                    envelopeProperties.keySet(),
                    "infra_config_center.list-namespaces：信封字段必须与 schema 声明一致");
            com.fasterxml.jackson.databind.JsonNode first = root.get("items").get(0);
            Set<String> returned = new LinkedHashSet<String>();
            java.util.Iterator<String> fields = first.fieldNames();
            while (fields.hasNext()) {
                returned.add(fields.next());
            }
            // list-namespaces 是 config_center oneOf 的第一支（信封）：properties → items → items → properties
            Map<String, Object> listBranch = oneOfVariant(registry.find("infra_config_center"), 0);
            @SuppressWarnings("unchecked")
            Map<String, Object> items = (Map<String, Object>)
                    ((Map<String, Object>) ((Map<String, Object>) listBranch.get("properties"))
                            .get("items")).get("items");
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
        void platformLinkListSchemaMatchesPageResultFieldByField() throws Exception {
            // 2026-11-19 P1：list 返回从全量数组改为 PageResult——oneOf 的 list 支
            // 必须与 PageResult 序列化后的字段逐一对上，否则客户端按 schema 解析会丢字段
            InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
            when(platform.list()).thenReturn(Collections.singletonList(
                    new InfrastructurePlatformLinkVO(1L, "数据平台", "Hermes", "qa",
                            "https://x", "acc", false, "", 0, "tester", java.time.Instant.EPOCH)));
            McpToolInvoker invoker = new McpToolInvoker(platform, null, null);
            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:resource-locator:view")), false),
                    "infra_platform_links", "list", new LinkedHashMap<String, Object>());

            Set<String> returned = serializedFieldNames(mapperWithJavaTime(), data);
            Map<String, Object> listBranch = oneOfVariant(registry.find("infra_platform_links"), 0);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) listBranch.get("properties");
            assertEquals(properties.keySet(), returned,
                    "infra_platform_links.list：schema 分页形状与 PageResult 序列化字段必须一致（返回="
                            + returned + "）");
        }

        @Test
        void unifiedSearchSchemaMatchesVoFieldsByReflection() throws Exception {
            // 静态对账第三工具：分组条目 VO 的字段全集（反射）必须与 schema items.properties 同集
            // ——invoker 的 unifiedSearchGroups 只搬 VO 声明的 7 个字段（注释里写明两处同步义务）。
            // 2026-11-20 判例随迁：outputSchema 顶层改为 {groups,count} 对象信封，下钻路径加一层 properties.groups
            @SuppressWarnings("unchecked")
            Map<String, Object> schema = (Map<String, Object>) ((Map<String, Object>) registry
                    .find("infra_unified_search").getOutputSchema().get("properties")).get("groups");
            // groups 是 arrayOfObjects 形状（type:array + items:objectSchema）：items 即分组行 schema
            @SuppressWarnings("unchecked")
            Map<String, Object> groupProperties = (Map<String, Object>)
                    ((Map<String, Object>) schema.get("items")).get("properties");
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

        /**
         * 2026-11-20 协议合规（zcode 断连判例）：infra_unified_search 返回体包
         * {groups,count} 信封后，信封顶层字段必须与 outputSchema 逐字段对账——
         * schema 漏声明 count 或返回多出字段，客户端按 schema 解析都会静默丢信息。
         */
        @Test
        void unifiedSearchEnvelopeSchemaMatchesReturnFieldByField() throws Exception {
            io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper mapper =
                    mock(io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper.class);
            io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc doc =
                    new io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc();
            doc.setObjectType("CONNECTION");
            doc.setObjectKey("c1");
            doc.setTitle("orders-db");
            when(mapper.search(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                    .thenReturn(Collections.singletonList(doc));
            McpToolInvoker invoker = new McpToolInvoker(null, null, null, null, mapper, null);

            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:connection:view")), false),
                    "infra_unified_search", "search", Collections.<String, Object>singletonMap("q", "orders"));

            Set<String> returned = serializedFieldNames(data);
            assertEquals(schemaProperties(registry.find("infra_unified_search")).keySet(), returned,
                    "infra_unified_search：信封字段必须与 schema 声明逐字段一致（返回=" + returned + "）");
        }

        // ── 2026-11-20：verification-history / sources 的字段对账 + inputSchema 四同步 ──

        @Test
        void verificationHistorySchemaMatchesVoFieldByField() throws Exception {
            // 真实 VO → invoker 返回 → Jackson 序列化（JavaTimeModule：verifiedAt 是 Instant）
            // ——客户端拿到的 JSON 字段必须被 oneOf 第二支逐字段声明
            InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
            when(connections.verificationHistory("c-1")).thenReturn(
                    InfrastructureVerificationHistoryResultVO.available(Collections.singletonList(
                            InfrastructureConnectionVerificationHistoryVO.builder()
                                    .connectivityStatus("OK").reasonCode(null)
                                    .verifiedAt(java.time.Instant.parse("2026-11-20T08:00:00Z"))
                                    .latencyMs(42L).sourceLabel("scheduler").build())));
            McpToolInvoker invoker = new McpToolInvoker(null, connections, null);
            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:connection:view")), false),
                    "infra_connections", "verification-history",
                    Collections.<String, Object>singletonMap("connectionId", "c-1"));

            com.fasterxml.jackson.databind.JsonNode root =
                    MAPPER.readTree(mapperWithJavaTime().writeValueAsString(data));
            Set<String> returned = new LinkedHashSet<String>();
            java.util.Iterator<String> fields = root.fieldNames();
            while (fields.hasNext()) {
                returned.add(fields.next());
            }
            Map<String, Object> historyBranch = oneOfVariant(registry.find("infra_connections"), 1);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) historyBranch.get("properties");
            assertEquals(properties.keySet(), returned,
                    "infra_connections.verification-history：schema 与 VO 序列化字段必须一致（返回="
                            + returned + "）");

            com.fasterxml.jackson.databind.JsonNode firstRow = root.get("records").get(0);
            Set<String> rowFields = new LinkedHashSet<String>();
            java.util.Iterator<String> rowNames = firstRow.fieldNames();
            while (rowNames.hasNext()) {
                rowFields.add(rowNames.next());
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> items = (Map<String, Object>) properties.get("records");
            @SuppressWarnings("unchecked")
            Map<String, Object> itemsProperties = (Map<String, Object>) ((Map<String, Object>)
                    items.get("items")).get("properties");
            assertEquals(itemsProperties.keySet(), rowFields,
                    "verification-history 行字段与 VO 序列化字段必须一致（返回=" + rowFields + "）");
            assertEquals("integer", typeOf(itemsProperties, "latencyMs"));
            assertEquals("string", typeOf(itemsProperties, "verifiedAt"));
        }

        @Test
        void sourcesSchemaMatchesVoFieldsByReflection() {
            // 反射对账：来源声明行的 schema 字段全集必须与 InfrastructureSourceDescriptorVO
            // 字段同集（VO 加字段两处同步）；rules 子结构对 Rule 的 field/op/value 同理。
            // 2026-11-21 判例随迁：sources 分支是 {items,count} 信封，行 schema 下钻路径
            // properties → items（数组属性）→ items（行 schema）→ properties
            Map<String, Object> sourcesBranch = oneOfVariant(registry.find("infra_resources"), 2);
            @SuppressWarnings("unchecked")
            Map<String, Object> items = (Map<String, Object>)
                    ((Map<String, Object>) ((Map<String, Object>) sourcesBranch.get("properties"))
                            .get("items")).get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> itemProperties = (Map<String, Object>) items.get("properties");

            Set<String> voFields = new LinkedHashSet<String>();
            for (java.lang.reflect.Field field : InfrastructureSourceDescriptorVO.class
                    .getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    voFields.add(field.getName());
                }
            }
            assertEquals(voFields, itemProperties.keySet(),
                    "infra_resources.sources：schema 行字段必须与 VO 字段同集（VO 加字段两处同步）");

            @SuppressWarnings("unchecked")
            Map<String, Object> rulesSchema = (Map<String, Object>) itemProperties.get("rules");
            @SuppressWarnings("unchecked")
            Map<String, Object> ruleItems = (Map<String, Object>) rulesSchema.get("items");
            @SuppressWarnings("unchecked")
            Map<String, Object> ruleProperties = (Map<String, Object>) ruleItems.get("properties");
            Set<String> ruleFields = new LinkedHashSet<String>();
            for (java.lang.reflect.Field field : InfrastructureSourceDescriptorVO.Rule.class
                    .getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    ruleFields.add(field.getName());
                }
            }
            assertEquals(ruleFields, ruleProperties.keySet(), "rules 行字段与 Rule VO 字段同集");
        }

        /**
         * 2026-11-21 波9（P2）：来源行扫描退避三件（errorCode/nextAttemptAt/consecutiveFailures）
         * 的出参通道。全参构造带值；旧构造路径三字段为 null——服务侧填充点
         * （InfrastructureResourceLocatorServiceImpl#sourceDescriptor，已持有 scan_state 实体）
         * 接线前，null=未填充，不是「没有故障」；上面的反射对账已钉住 schema 行字段同步。
         */
        @Test
        void sourceDescriptorScanStateFieldsCarryThroughNewConstructor() {
            InfrastructureSourceDescriptorVO filled = new InfrastructureSourceDescriptorVO(
                    "s-1", "主数据源", 10, 5L,
                    Collections.singletonList("resourceName"), "PREFIX",
                    Collections.singletonList(new InfrastructureSourceDescriptorVO.Rule(
                            "environment", "eq", "qa")),
                    "sources: []", "FAILED", "2026-11-20T00:00:00Z",
                    false, true, null, null,
                    "SOURCE_TIMEOUT", "2026-11-21T09:00:00Z", Integer.valueOf(3));
            assertEquals("SOURCE_TIMEOUT", filled.getErrorCode(), "为什么 FAILED");
            assertEquals("2026-11-21T09:00:00Z", filled.getNextAttemptAt(), "什么时候重试");
            assertEquals(Integer.valueOf(3), filled.getConsecutiveFailures(), "区分瞬时/持续");

            InfrastructureSourceDescriptorVO legacy = new InfrastructureSourceDescriptorVO(
                    "s-1", "主数据源", 10, 5L, null, "PREFIX", null, null, "SUCCESS", null);
            assertNull(legacy.getErrorCode(), "旧构造路径：填充点接线前为 null");
            assertNull(legacy.getNextAttemptAt());
            assertNull(legacy.getConsecutiveFailures());
        }

        /**
         * inputSchema 四同步的全量回归（2026-11-20 契约补齐的行为锁）：每个 tool.action 的
         * KNOWN_ARGUMENTS 白名单参数必须都在该工具 inputSchema 的 properties 里声明过。
         * 补齐前 platform_links 的 id/password/confirm、connections 的 confirm 等只在白名单
         * 里、schema 未声明——调用方按 schema 填参根本看不到这些字段。
         */
        @Test
        void inputSchemaDeclaresEveryParameterTheInvokerAccepts() {
            for (McpToolDefinition definition : registry.listDefinitions()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> inputSchema = definition.getInputSchema();
                @SuppressWarnings("unchecked")
                Map<String, Object> properties = (Map<String, Object>) inputSchema.get("properties");
                for (String action : definition.getActions()) {
                    List<String> known = McpToolInvoker.completionArgumentNames(
                            definition.getName(), action);
                    for (String parameter : known) {
                        assertTrue(properties.containsKey(parameter),
                                definition.getName() + "." + action + " 的白名单参数 "
                                        + parameter + " 未在 inputSchema 声明（四同步）");
                    }
                }
            }
        }

        /**
         * 新 action 必须同时落在注册表的 action 集（tools/call 的派发门
         * McpJsonRpcHandler 读 definition.getActions()，缺登记＝运行时 actionUnsupported）。
         * 2026-11-20 起 three-get（infra_connections/infra_resources/infra_platform_links
         * 的单查）随迁入列；2026-11-21 起资源详情面板族五支（table-metadata/topic-config/
         * consumer-group-detail/index-mapping/detail-panels）随迁入列；
         * 2026-11-21 波9 起只读探针族四支（infra_resources 的 verify/live-search/console-link
         * + infra_connections 的 redis-key-probe）随迁入列；
         * 2026-11-24 起 DTX 导出 infra_connections.dbx-config 随迁入列；
         * 2026-11-25 起连接中心实例聚合 infra_connections.instances（只读）随迁入列——
         * 页面「连接 / 实例聚合」与 Agent 同一能力的入口，缺登记 agent 只会收到 -32602。
         * 同日 connection→资源/配置反查 infra_connections.related（只读）入列——
         * 「这条连接生成了哪些资源」是逐连接核对的口径来源。
         * 同日单连接只读校验 infra_connections.verify（只读，生产 fail-closed）入列——
         * Agent 要拿「可达性」真值，只能走它（目录健康不是可达）。
         */
        @Test
        void newReadOnlyActionsAreRegisteredOnTheirTools() {
            assertEquals(new LinkedHashSet<String>(Arrays.asList(
                            "list", "instances", "get", "related", "verify", "census", "refresh",
                            "verification-history", "redis-key-probe", "cloud-api", "dbx-config",
                            "connection-impact")),
                    registry.find("infra_connections").getActions());
            assertEquals(new LinkedHashSet<String>(Arrays.asList(
                            "search", "get", "hosting", "refresh-single", "refresh-stale", "sources",
                            "refresh-policy",
                            "table-metadata", "table-inspect", "topic-health",
                            "consumer-group-inspect", "table-schema-diff", "database-inspect", "index-inspect",
                            "topic-config", "consumer-group-detail",
                            "index-mapping", "detail-panels", "cloud-detail",
                            "verify", "live-search", "console-link")),
                    registry.find("infra_resources").getActions());
            assertEquals(new LinkedHashSet<String>(Arrays.asList(
                            "list", "get", "create", "update", "delete")),
                    registry.find("infra_platform_links").getActions());
        }

        // ── 2026-11-20：three-get 的 outputSchema 对账 ──

        @Test
        void connectionsGetSchemaMatchesReturnFieldByField() throws Exception {
            // get 返回 {connection: 裁剪行, credentialScope: 口径回显}——oneOf 第三支必须
            // 与序列化后的顶层字段一致（行内字段与 list 的 records 行同集，不再逐字段铺开）
            InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
            InfrastructureConnectionListVO page = new InfrastructureConnectionListVO(
                    Collections.singletonList(InfrastructureConnectionVO.builder()
                            .connectionId("c-1").displayName("orders-db")
                            .endpointSummary("mysql-qa.internal:3306")
                            .principalSummary("app_rw").healthState("HEALTHY").build()),
                    null, Collections.<String>emptyList(), null, false,
                    null, null, null, Collections.emptyList(),
                    1L, InfrastructureConnectionListVO.ConnectionFacets.empty());
            when(connections.list(any())).thenReturn(page);
            McpToolInvoker invoker = new McpToolInvoker(null, connections, null);

            Object data = invoker.invoke(
                    new McpPrincipal("schema-key",
                            new HashSet<String>(Arrays.asList("infra:connection:view")), false),
                    "infra_connections", "get", Collections.<String, Object>singletonMap("connectionId", "c-1"));

            Set<String> returned = serializedFieldNames(mapperWithJavaTime(), data);
            Map<String, Object> getBranch = oneOfVariant(registry.find("infra_connections"), 2);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) getBranch.get("properties");
            assertEquals(new LinkedHashSet<String>(Arrays.asList("connection", "credentialScope")),
                    returned, "get 顶层字段必须恰为 connection + credentialScope（返回=" + returned + "）");
            assertEquals(properties.keySet(), returned,
                    "infra_connections.get：schema 与返回字段必须一致（四同步）");
        }

        @Test
        void resourcesGetSchemaMatchesVoFieldsByReflection() {
            // 反射对账：detail VO 六字段与 oneOf 第四支 properties 同集
            //（VO 加字段两处同步——detail 下钻面只承诺顶层形状，行内宁粗勿假）
            Map<String, Object> getBranch = oneOfVariant(registry.find("infra_resources"), 3);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) getBranch.get("properties");

            Set<String> voFields = new LinkedHashSet<String>();
            for (java.lang.reflect.Field field : InfrastructureResourceDetailVO.class
                    .getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    voFields.add(field.getName());
                }
            }
            assertEquals(voFields, properties.keySet(),
                    "infra_resources.get：schema 顶层字段必须与 detail VO 字段同集（VO 加字段两处同步）");
        }

        @Test
        void platformLinkGetSchemaMatchesRowFields() throws Exception {
            // get 返回 VO 本体（行字段同 list 的 records 行）：oneOf 第四支的 properties
            // 必须与 platformLinkRowProperties 的 11 键同集——直接序列化真实 VO 对账
            InfrastructurePlatformLinkVO row = new InfrastructurePlatformLinkVO(18L, "数据平台",
                    "Hermes", "qa", "https://x", "acc", true, "", 1, "tester",
                    java.time.Instant.EPOCH);
            Set<String> returned = serializedFieldNames(mapperWithJavaTime(), row);
            Map<String, Object> getBranch = oneOfVariant(registry.find("infra_platform_links"), 3);
            @SuppressWarnings("unchecked")
            Map<String, Object> properties = (Map<String, Object>) getBranch.get("properties");
            assertEquals(properties.keySet(), returned,
                    "infra_platform_links.get：schema 行字段与 VO 序列化字段必须一致（返回=" + returned + "）");
            assertTrue(properties.containsKey("hasSecret"),
                    "get 分支必须声明 hasSecret（凭据面唯一可见位）");
        }

        // ── R21 小工具 ──

        /**
         * 平台链接 VO 带 {@code Instant} 字段：宿主 Boot 的 ObjectMapper 自动注册
         * JavaTimeModule，而本类的裸 MAPPER 序列化 Instant 直接抛异常——对账要的
         * 序列化形态与宿主一致，故 copy 一份并注册模块（jsr310 经 starter-web 传递在
         * classpath 上，findAndRegisterModules 按 ServiceLoader 可发现）。
         */
        private static com.fasterxml.jackson.databind.ObjectMapper mapperWithJavaTime() {
            return MAPPER.copy().findAndRegisterModules();
        }

        private Set<String> serializedFieldNames(Object data) throws Exception {
            return serializedFieldNames(MAPPER, data);
        }

        private Set<String> serializedFieldNames(com.fasterxml.jackson.databind.ObjectMapper mapper,
                                                 Object data) throws Exception {
            Set<String> names = new LinkedHashSet<String>();
            java.util.Iterator<String> fields = mapper.readTree(
                    mapper.writeValueAsString(data)).fieldNames();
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

    // ──── McpCursorPaginationTest（2026-11-19 刀1：游标续页） ────

    /**
     * nextCursor 游标分页的行为锁：翻页连续无重无漏、排序键切片、漂移抗性、
     * 互斥/坏游标/跨工具/改窗口的 -32602 拒绝。取舍与已知边界见 McpListCursor 类注释。
     */
    static class McpCursorPaginationTest {

        private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
        private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
        private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);

        private static McpPrincipal viewer() {
            return new McpPrincipal("cursor-key", new HashSet<String>(Arrays.asList(
                    "infra:connection:view", "infra:resource-locator:view")), false);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        private static InfrastructureConnectionVO connection(String id, String displayName) {
            return InfrastructureConnectionVO.builder()
                    .connectionId(id).displayName(displayName).build();
        }

        private static InfrastructureResourceGroupVO group(String key, int instanceCount) {
            return new InfrastructureResourceGroupVO(key, key,
                    InfrastructureProductType.MYSQL, InfrastructureResourceType.DATABASE,
                    Collections.singletonList("qa"), instanceCount, "ACTIVE", null);
        }

        /** 按页码/页大小切片的目录桩：total 用全量计数（服务端 count 是分页前口径）。 */
        private void mockConnectionPages(final List<InfrastructureConnectionVO> data) {
            when(connections.list(any())).thenAnswer(invocation -> {
                InfrastructureConnectionQuery query =
                        (InfrastructureConnectionQuery) invocation.getArgument(0);
                int from = Math.min((query.getPageNum() - 1) * query.getPageSize(), data.size());
                int to = Math.min(from + query.getPageSize(), data.size());
                return new InfrastructureConnectionListVO(
                        new ArrayList<InfrastructureConnectionVO>(data.subList(from, to)),
                        null, Collections.<String>emptyList(), null, false,
                        null, null, null, Collections.emptyList(),
                        data.size(), InfrastructureConnectionListVO.ConnectionFacets.empty());
            });
        }

        @SuppressWarnings("unchecked")
        private static List<InfrastructureConnectionVO> connectionRecords(Object result) {
            return (List<InfrastructureConnectionVO>) ((Map<String, Object>) result).get("records");
        }

        @SuppressWarnings("unchecked")
        private static String nextCursor(Object result) {
            return (String) ((Map<String, Object>) result).get("nextCursor");
        }

        @Test
        void connectionsCursorWalkIsContinuousWithoutDuplicatesOrMisses() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            for (int i = 0; i < 5; i++) {
                data.add(connection("c" + i, "app-" + i));
            }
            mockConnectionPages(data);

            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("sortBy", "name", "pageSize", 2));
            List<String> seen = new ArrayList<String>();
            for (InfrastructureConnectionVO row : connectionRecords(first)) {
                seen.add(row.getConnectionId());
            }
            String cursor = nextCursor(first);
            assertNotNull(cursor, "满页必须发游标");
            // 续页只传 cursor+pageSize（sortBy 由游标继承——续页不必重抄排序上下文）
            int guard = 0;
            while (cursor != null && guard++ < 10) {
                Object page = invoker.invoke(viewer(), "infra_connections", "list",
                        args("cursor", cursor, "pageSize", 2));
                for (InfrastructureConnectionVO row : connectionRecords(page)) {
                    seen.add(row.getConnectionId());
                }
                cursor = nextCursor(page);
            }
            assertEquals(Arrays.asList("c0", "c1", "c2", "c3", "c4"), seen,
                    "五行目录按页走完：无重、无漏、顺序不乱");
            assertNull(cursor, "最后一页后 nextCursor 必须为 null");
        }

        @Test
        void connectionsKeysetCursorSurvivesDriftInsertedBeforeCursor() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            for (int i = 0; i < 5; i++) {
                data.add(connection("c" + i, "app-" + i));
            }
            mockConnectionPages(data);
            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("sortBy", "name", "pageSize", 2));
            // 漂移：游标生成后、续页前，头部插入一行（偏移窗口整体后移一格）
            data.add(0, connection("c-new", "app--new"));

            Object second = invoker.invoke(viewer(), "infra_connections", "list",
                    args("cursor", nextCursor(first), "pageSize", 2));
            List<String> names = new ArrayList<String>();
            for (InfrastructureConnectionVO row : connectionRecords(second)) {
                names.add(row.getDisplayName());
            }
            // 偏移翻页在这里会重发 app-1（原首页末行被挤进第二页）；键分页按
            // (displayName, connectionId) > 游标切片，已服务行一律滤掉
            assertEquals(Arrays.asList("app-2", "app-3"), names,
                    "键分页抗漂移：既不重发上页末行，也不跳过新页行");
        }

        @Test
        void resourcesKeysetCursorSlicesOnNumericSortKey() {
            final List<InfrastructureResourceGroupVO> data = new ArrayList<InfrastructureResourceGroupVO>();
            int[] counts = {10, 20, 30, 40};
            for (int i = 0; i < counts.length; i++) {
                data.add(group("r" + i, counts[i]));
            }
            when(resources.search(any(), any())).thenAnswer(invocation -> {
                InfrastructureResourceQuery query =
                        (InfrastructureResourceQuery) invocation.getArgument(0);
                int from = Math.min((query.getPageNum() - 1) * query.getPageSize(), data.size());
                int to = Math.min(from + query.getPageSize(), data.size());
                return new PageResult<InfrastructureResourceGroupVO>(
                        data.size(), new ArrayList<InfrastructureResourceGroupVO>(data.subList(from, to)));
            });

            Object first = invoker.invoke(viewer(), "infra_resources", "search",
                    args("sortBy", "instanceCount", "pageSize", 2));
            assertEquals(Arrays.asList(Integer.valueOf(10), Integer.valueOf(20)), instanceCounts(first));
            assertNotNull(nextCursor(first));
            Object second = invoker.invoke(viewer(), "infra_resources", "search",
                    args("cursor", nextCursor(first), "pageSize", 2));
            assertEquals(Arrays.asList(Integer.valueOf(30), Integer.valueOf(40)), instanceCounts(second),
                    "数值排序键游标按值切片：20 之后的 30/40 精确落位");
            assertNull(nextCursor(second), "翻完即 null 终止");
        }

        @SuppressWarnings("unchecked")
        private static List<Integer> instanceCounts(Object result) {
            List<Integer> counts = new ArrayList<Integer>();
            for (InfrastructureResourceGroupVO row
                    : (List<InfrastructureResourceGroupVO>) ((Map<String, Object>) result).get("records")) {
                counts.add(Integer.valueOf(row.getInstanceCount()));
            }
            return counts;
        }

        @Test
        void defaultOrderCursorDropsBoundaryDuplicateOnly() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            for (int i = 0; i < 4; i++) {
                data.add(connection("c" + i, "app-" + i));
            }
            mockConnectionPages(data);
            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("pageSize", 2));
            assertNotNull(nextCursor(first), "默认序（page 模式）也发游标");
            // 漂移一行：偏移窗口后移，上页末行 c1 会出现在第二页头部
            data.add(0, connection("c-new", "app--new"));

            Object second = invoker.invoke(viewer(), "infra_connections", "list",
                    args("cursor", nextCursor(first), "pageSize", 2));
            List<String> ids = new ArrayList<String>();
            for (InfrastructureConnectionVO row : connectionRecords(second)) {
                ids.add(row.getConnectionId());
            }
            // 尽力防重：与上页末行同稳定键的头部行被掐掉（c1 不重发）；这是首版的
            // 诚实边界——多行漂移的漏/重窗口仍在，推荐带 sortBy 用游标
            assertEquals(Collections.singletonList("c2"), ids, "默认序游标掐头防重：边界行不重发");
        }

        @Test
        void cursorTogetherWithPageNumIsRejected() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            data.add(connection("c0", "app-0"));
            data.add(connection("c1", "app-1"));
            mockConnectionPages(data);
            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("sortBy", "name", "pageSize", 2));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_connections", "list",
                            args("cursor", nextCursor(first), "pageNum", 2, "pageSize", 2)));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("互斥"),
                    "报错要指明互斥语义，实际=" + ex.getMessage());
        }

        @Test
        void malformedCursorIsRejectedAsInvalidParams() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_connections", "list",
                            args("cursor", "!!not-base64!!", "pageSize", 2)));
            assertEquals(-32602, ex.getCode());
        }

        @Test
        void cursorFromAnotherToolIsRejected() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            data.add(connection("c0", "app-0"));
            data.add(connection("c1", "app-1"));
            mockConnectionPages(data);
            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("sortBy", "name", "pageSize", 2));
            // 连接的游标拿到资源工具上：键/排序语义完全对不上，必须拒而不是碰运气
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_resources", "search",
                            args("cursor", nextCursor(first), "pageSize", 2)));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("不匹配"),
                    "报错要指明游标与工具不匹配，实际=" + ex.getMessage());
        }

        @Test
        void continuationWithDifferentPageSizeOrSortIsRejected() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            for (int i = 0; i < 4; i++) {
                data.add(connection("c" + i, "app-" + i));
            }
            mockConnectionPages(data);
            Object first = invoker.invoke(viewer(), "infra_connections", "list",
                    args("sortBy", "name", "pageSize", 2));
            String cursor = nextCursor(first);

            McpException sizeChange = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_connections", "list",
                            args("cursor", cursor, "pageSize", 3)));
            assertEquals(-32602, sizeChange.getCode());
            assertTrue(String.valueOf(sizeChange.getMessage()).contains("pageSize"));

            McpException sortChange = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_connections", "list",
                            args("cursor", cursor, "sortBy", "latency", "pageSize", 2)));
            assertEquals(-32602, sortChange.getCode());
            assertTrue(String.valueOf(sortChange.getMessage()).contains("sortBy"));
        }

        @Test
        void connectionsListEnvelopeKeepsAllVoFieldsPlusNextCursor() {
            List<InfrastructureConnectionVO> data = new ArrayList<InfrastructureConnectionVO>();
            data.add(connection("c0", "app-0"));
            mockConnectionPages(data);
            Object result = invoker.invoke(viewer(), "infra_connections", "list",
                    args("pageSize", 20));
            // 信封是手搬字段（见 connectionEnvelope），漂移防线：VO 声明字段 + nextCursor
            // + credentialScope（2026-11-20 口径回显）必须与返回信封字段同集——
            // 少搬=丢数据，多搬=越契约
            Set<String> voFields = new LinkedHashSet<String>();
            for (java.lang.reflect.Field field : InfrastructureConnectionListVO.class.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    voFields.add(field.getName());
                }
            }
            Set<String> returned = ((Map<String, Object>) result).keySet();
            Set<String> expected = new LinkedHashSet<String>(voFields);
            expected.add("nextCursor");
            expected.add("credentialScope");
            assertEquals(expected, returned, "信封字段=VO 全字段+nextCursor+credentialScope");
        }
    }

    // ──── McpConfigBatchGetTest（2026-11-19 刀2：get-configs 批量取原文） ────

    /**
     * get-configs 的行为锁：全命中形状、逐项失败隔离（绝不整批连坐）、上限/空数组/
     * 形态拒绝、守卫逐项走 getConfig 同链路、outputSchema 对账。
     */
    static class McpConfigBatchGetTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        private static McpPrincipal viewer() {
            return new McpPrincipal("batch-key",
                    new HashSet<String>(Arrays.asList("infra:config:view")), false);
        }

        private static InfrastructureConfigContentVO content(String dataId) {
            return InfrastructureConfigContentVO.builder()
                    .namespaceId("ns-1").group("DEFAULT_GROUP").dataId(dataId)
                    .format("yaml").content("k: " + dataId).sizeBytes(32L)
                    .truncated(false).publicGroup(true).masked(false).build();
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> resultMap(Object result) {
            return (Map<String, Object>) result;
        }

        @SuppressWarnings("unchecked")
        private static List<Map<String, Object>> records(Object result) {
            return (List<Map<String, Object>>) resultMap(result).get("records");
        }

        @Test
        void allHitsReturnFullRecordsWithZeroErrors() {
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation ->
                    content((String) invocation.getArgument(2)));

            Object result = invoker.invoke(viewer(), "infra_config_center", "get-configs",
                    args("namespaceId", "ns-1", "group", "DEFAULT_GROUP",
                            "dataIds", Arrays.asList("a.yaml", "b.yaml", "c.yaml")));

            List<Map<String, Object>> rows = records(result);
            assertEquals(3, rows.size());
            assertEquals(Integer.valueOf(0), resultMap(result).get("errors"));
            List<String> expectedIds = Arrays.asList("a.yaml", "b.yaml", "c.yaml");
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> row = rows.get(i);
                assertEquals(expectedIds.get(i), row.get("dataId"),
                        "记录顺序与 dataIds 对齐（调用方按序对账）");
                assertEquals("k: " + expectedIds.get(i), row.get("content"));
                assertEquals("yaml", row.get("format"));
                assertEquals(Long.valueOf(32L), row.get("sizeBytes"));
                assertEquals(Boolean.FALSE, row.get("truncated"));
                assertEquals(Boolean.FALSE, row.get("masked"));
                assertFalse(row.containsKey("error"), "成功行不带 error 字段");
            }
            // 守卫零旁路：每项都走 getConfig 同链路（可见命名空间/group 白名单/脱敏在链内）
            verify(service, times(3)).getConfig(
                    org.mockito.ArgumentMatchers.eq("ns-1"),
                    org.mockito.ArgumentMatchers.eq("DEFAULT_GROUP"),
                    any());
            verify(service).getConfig(org.mockito.ArgumentMatchers.eq("ns-1"),
                    org.mockito.ArgumentMatchers.eq("DEFAULT_GROUP"),
                    org.mockito.ArgumentMatchers.eq("a.yaml"));
        }

        @Test
        void perItemFailureIsolatedAndNeverFailsTheBatch() {
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation -> {
                String dataId = (String) invocation.getArgument(2);
                if ("missing.yaml".equals(dataId)) {
                    throw new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
                }
                return content(dataId);
            });

            Object result = invoker.invoke(viewer(), "infra_config_center", "get-configs",
                    args("namespaceId", "ns-1",
                            "dataIds", Arrays.asList("a.yaml", "missing.yaml", "c.yaml")));

            List<Map<String, Object>> rows = records(result);
            assertEquals(3, rows.size(), "失败项也占位（按 dataId 对账），不整批连坐");
            assertEquals(Integer.valueOf(1), resultMap(result).get("errors"));
            assertEquals("CONFIG_NOT_FOUND", rows.get(1).get("error"));
            assertFalse(rows.get(1).containsKey("content"), "失败行不带原文");
            assertEquals("k: a.yaml", rows.get(0).get("content"), "其余项照常返回");
            assertEquals("k: c.yaml", rows.get(2).get("content"));
            // 隔离=不短路：三条都真正走到数据面
            verify(service, times(3)).getConfig(any(), any(), any());
        }

        @Test
        void groupWhitelistRejectionLandsPerItemNotOnTheCall() {
            // 分组白名单拒在服务侧刻意与 CONFIG_NOT_FOUND 同码（列表与原文同口径），
            // 批量面逐项落 error——调用本身成功返回，调用方按 records 对账
            when(service.getConfig(any(), any(), any())).thenThrow(
                    new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND));

            Object result = invoker.invoke(viewer(), "infra_config_center", "get-configs",
                    args("namespaceId", "ns-1", "group", "secret-group",
                            "dataIds", Arrays.asList("a.yaml", "b.yaml")));

            List<Map<String, Object>> rows = records(result);
            assertEquals(2, rows.size());
            assertEquals(Integer.valueOf(2), resultMap(result).get("errors"));
            assertEquals("CONFIG_NOT_FOUND", rows.get(0).get("error"));
            assertEquals("CONFIG_NOT_FOUND", rows.get(1).get("error"));
        }

        @Test
        void moreThanTenDataIdsIsRejectedWithTheLimit() {
            List<String> dataIds = new ArrayList<String>();
            for (int i = 0; i < 11; i++) {
                dataIds.add("f" + i + ".yaml");
            }
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "get-configs",
                            args("namespaceId", "ns-1", "dataIds", dataIds)));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("10"),
                    "报错要带上限值（调用方一轮自我纠正），实际=" + ex.getMessage());
            verify(service, never()).getConfig(any(), any(), any());
        }

        @Test
        void emptyOrWrongShapeOrMissingNamespaceIsRejected() {
            McpException empty = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "get-configs",
                            args("namespaceId", "ns-1", "dataIds", Collections.emptyList())));
            assertEquals(-32602, empty.getCode());
            assertTrue(String.valueOf(empty.getMessage()).contains("至少 1 条"));

            McpException notArray = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "get-configs",
                            args("namespaceId", "ns-1", "dataIds", "a.yaml")));
            assertEquals(-32602, notArray.getCode());

            McpException noNamespace = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "get-configs",
                            args("dataIds", Collections.singletonList("a.yaml"))));
            assertEquals(-32602, noNamespace.getCode());
            verify(service, never()).getConfig(any(), any(), any());
        }

        @Test
        @SuppressWarnings("unchecked")
        void outputSchemaMatchesBatchReturnShape() throws Exception {
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation ->
                    content((String) invocation.getArgument(2)));
            Object result = invoker.invoke(viewer(), "infra_config_center", "get-configs",
                    args("namespaceId", "ns-1", "dataIds", Collections.singletonList("a.yaml")));

            // oneOf 里找 get-configs 那支（按 description 定位，不按下标——下标随动作增删漂移）
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
            Map<String, Object> batch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("get-configs")) {
                    batch = variant;
                }
            }
            assertNotNull(batch, "outputSchema 必须声明 get-configs 分支");
            Map<String, Object> batchProperties = (Map<String, Object>) batch.get("properties");
            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode json = mapper.readTree(mapper.writeValueAsString(result));
            Set<String> topFields = new LinkedHashSet<String>();
            java.util.Iterator<String> top = json.fieldNames();
            while (top.hasNext()) {
                topFields.add(top.next());
            }
            assertEquals(batchProperties.keySet(), topFields, "顶层字段与 schema 声明同集");
            Set<String> rowFields = new LinkedHashSet<String>();
            java.util.Iterator<String> row = json.get("records").get(0).fieldNames();
            while (row.hasNext()) {
                rowFields.add(row.next());
            }
            Map<String, Object> rowSchema = (Map<String, Object>) ((Map<String, Object>)
                    batchProperties.get("records")).get("items");
            rowSchema = (Map<String, Object>) rowSchema.get("properties");
            Set<String> declaredRowFields = new LinkedHashSet<String>(rowSchema.keySet());
            assertTrue(declaredRowFields.containsAll(rowFields),
                    "成功行字段 ⊆ 声明（error 是失败行才有的条件字段），实际=" + rowFields
                            + " 声明=" + declaredRowFields);
            Set<String> withError = new LinkedHashSet<String>(rowFields);
            withError.add("error");
            assertEquals(declaredRowFields, withError,
                    "声明 = 成功行字段 + 条件字段 error（宁粗勿假：多一个少一个都是漂移）");
        }
    }

    // ──── McpConfigDiffGroupTest（2026-11-20：diff-group 组级跨环境对比） ────

    /**
     * diff-group 的行为锁：严格同名配对三态、各组前 30 截断+真值计数、目录分页×200
     * 全量拉、四参数必填 -32602、权限 fail-closed、outputSchema 对账。
     * 语义对齐前端 GroupDiffDrawer（两侧清单 → dataId 配对 → both/leftOnly/rightOnly），
     * 差异只有一处且已写进工具描述：组级只认严格同名，去环境前后缀的自动配对
     * 留给逐份 diff（不重造服务层的配对规则）。
     */
    static class McpConfigDiffGroupTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        private static McpPrincipal viewer() {
            return new McpPrincipal("diff-group-key",
                    new HashSet<String>(Arrays.asList("infra:config:view")), false);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        /** 目录 mock：返回单页（条数 < 200 即翻页循环自然停止）。 */
        private void givenCatalog(String namespaceId, String group, String... dataIds) {
            List<InfrastructureConfigEntryVO> records = new ArrayList<InfrastructureConfigEntryVO>();
            for (String dataId : dataIds) {
                records.add(InfrastructureConfigEntryVO.builder()
                        .dataId(dataId).group(group).format("properties").build());
            }
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq(namespaceId),
                    org.mockito.ArgumentMatchers.eq(group), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(new PageResult<InfrastructureConfigEntryVO>(records.size(), records));
        }

        /** 目录 mock（多页形态）：按 pageNum 切片，模拟 201/35 条这类需要翻页的目录。 */
        private void givenPagedCatalog(String namespaceId, String group, List<String> dataIds) {
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq(namespaceId),
                    org.mockito.ArgumentMatchers.eq(group), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(invocation -> {
                        int pageNum = invocation.getArgument(3);
                        int from = (pageNum - 1) * 200;
                        if (from >= dataIds.size()) {
                            return new PageResult<InfrastructureConfigEntryVO>(dataIds.size(),
                                    Collections.<InfrastructureConfigEntryVO>emptyList());
                        }
                        int to = Math.min(from + 200, dataIds.size());
                        List<InfrastructureConfigEntryVO> records = new ArrayList<InfrastructureConfigEntryVO>();
                        for (String dataId : dataIds.subList(from, to)) {
                            records.add(InfrastructureConfigEntryVO.builder()
                                    .dataId(dataId).group(group).format("properties").build());
                        }
                        return new PageResult<InfrastructureConfigEntryVO>(dataIds.size(), records);
                    });
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> resultMap(Object result) {
            return (Map<String, Object>) result;
        }

        @SuppressWarnings("unchecked")
        private static List<Map<String, Object>> bucket(Object result, String name) {
            return (List<Map<String, Object>>) resultMap(result).get(name);
        }

        private static List<String> ids(List<Map<String, Object>> rows) {
            List<String> ids = new ArrayList<String>();
            for (Map<String, Object> row : rows) {
                ids.add(String.valueOf(row.get("dataId")));
            }
            return ids;
        }

        @Test
        void pairsBothSidesByExactDataIdIntoThreeBuckets() {
            givenCatalog("ns-l", "g", "a.yaml", "b.yaml", "c.yaml", "d.yaml");
            givenCatalog("ns-r", "g", "b.yaml", "c.yaml", "x.yaml");

            Object result = invoker.invoke(viewer(), "infra_config_center", "diff-group",
                    args("leftNamespaceId", "ns-l", "leftGroup", "g",
                            "rightNamespaceId", "ns-r", "rightGroup", "g"));

            assertEquals(Arrays.asList("b.yaml", "c.yaml"), ids(bucket(result, "both")));
            assertEquals(Arrays.asList("a.yaml", "d.yaml"), ids(bucket(result, "leftOnly")));
            assertEquals(Collections.singletonList("x.yaml"), ids(bucket(result, "rightOnly")));
            assertEquals(Integer.valueOf(2), resultMap(result).get("bothCount"));
            assertEquals(Integer.valueOf(2), resultMap(result).get("leftOnlyCount"));
            assertEquals(Integer.valueOf(1), resultMap(result).get("rightOnlyCount"));
            assertEquals(Boolean.FALSE, resultMap(result).get("truncated"),
                    "未超限不截断，也不该有 hint");
            assertFalse(resultMap(result).containsKey("hint"));
        }

        @Test
        void capsEachBucketAtThirtyAndKeepsTrueCounts() {
            List<String> dataIds = new ArrayList<String>();
            for (int i = 0; i < 35; i++) {
                dataIds.add(String.format("f%02d.yaml", i));
            }
            givenPagedCatalog("ns-l", "g", dataIds);
            givenPagedCatalog("ns-r", "g", dataIds);

            Object result = invoker.invoke(viewer(), "infra_config_center", "diff-group",
                    args("leftNamespaceId", "ns-l", "leftGroup", "g",
                            "rightNamespaceId", "ns-r", "rightGroup", "g"));

            assertEquals(Integer.valueOf(35), resultMap(result).get("bothCount"),
                    "计数是真值，不随清单 30 条截断变小");
            assertEquals(30, bucket(result, "both").size());
            assertEquals("f00.yaml", ids(bucket(result, "both")).get(0), "字典序截断可复现");
            assertEquals("f29.yaml", ids(bucket(result, "both")).get(29));
            assertEquals(0, bucket(result, "leftOnly").size());
            assertEquals(0, bucket(result, "rightOnly").size());
            assertEquals(Boolean.TRUE, resultMap(result).get("truncated"));
            assertTrue(String.valueOf(resultMap(result).get("hint")).contains("get-configs"),
                    "截断 hint 要指路逐份对比，实际=" + resultMap(result).get("hint"));
        }

        @Test
        void pullsCatalogAcrossPagesInsteadOfStoppingAtFirstPage() {
            // 201 条 = 第 1 页 200 满页 + 第 2 页 1 条：只取第一页会把第 201 条静默吞掉
            List<String> dataIds = new ArrayList<String>();
            for (int i = 0; i < 201; i++) {
                dataIds.add(String.format("f%03d.yaml", i));
            }
            givenPagedCatalog("ns-l", "g", dataIds);
            givenCatalog("ns-r", "g", "f000.yaml");

            Object result = invoker.invoke(viewer(), "infra_config_center", "diff-group",
                    args("leftNamespaceId", "ns-l", "leftGroup", "g",
                            "rightNamespaceId", "ns-r", "rightGroup", "g"));

            verify(service).listConfigs(org.mockito.ArgumentMatchers.eq("ns-l"),
                    org.mockito.ArgumentMatchers.eq("g"), any(),
                    org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq(200));
            verify(service).listConfigs(org.mockito.ArgumentMatchers.eq("ns-l"),
                    org.mockito.ArgumentMatchers.eq("g"), any(),
                    org.mockito.ArgumentMatchers.eq(2), org.mockito.ArgumentMatchers.eq(200));
            assertEquals(Integer.valueOf(1), resultMap(result).get("bothCount"));
            assertEquals(Integer.valueOf(200), resultMap(result).get("leftOnlyCount"),
                    "leftOnly 计数必须建立在翻页拉全的目录上");
        }

        @Test
        void allFourCoordinateParamsAreRequired() {
            McpException noGroup = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "diff-group",
                            args("leftNamespaceId", "ns-l",
                                    "rightNamespaceId", "ns-r", "rightGroup", "g")));
            assertEquals(-32602, noGroup.getCode());
            assertTrue(String.valueOf(noGroup.getMessage()).contains("leftGroup"));

            McpException noRightNs = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "diff-group",
                            args("leftNamespaceId", "ns-l", "leftGroup", "g", "rightGroup", "g")));
            assertEquals(-32602, noRightNs.getCode());
            verify(service, never()).listConfigs(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        void requiresConfigViewPermission() {
            McpPrincipal noPermission = new McpPrincipal("no-view-key",
                    new HashSet<String>(Arrays.asList("infra:connection:view")), false);
            assertThrows(McpException.class, () ->
                    invoker.invoke(noPermission, "infra_config_center", "diff-group",
                            args("leftNamespaceId", "ns-l", "leftGroup", "g",
                                    "rightNamespaceId", "ns-r", "rightGroup", "g")));
            verify(service, never()).listConfigs(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        @SuppressWarnings("unchecked")
        void outputSchemaMatchesDiffGroupReturnShape() throws Exception {
            givenCatalog("ns-l", "g", "a.yaml", "b.yaml");
            givenCatalog("ns-r", "g", "b.yaml", "x.yaml");
            Object result = invoker.invoke(viewer(), "infra_config_center", "diff-group",
                    args("leftNamespaceId", "ns-l", "leftGroup", "g",
                            "rightNamespaceId", "ns-r", "rightGroup", "g"));

            // 按 description 定位 oneOf 支（不按下标——下标随动作增删漂移）
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
            Map<String, Object> branch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("diff-group")) {
                    branch = variant;
                }
            }
            assertNotNull(branch, "outputSchema 必须声明 diff-group 分支");
            Map<String, Object> properties = (Map<String, Object>) branch.get("properties");
            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode json =
                    mapper.readTree(mapper.writeValueAsString(result));
            Set<String> topFields = new LinkedHashSet<String>();
            java.util.Iterator<String> top = json.fieldNames();
            while (top.hasNext()) {
                topFields.add(top.next());
            }
            // hint 是截断时才有的条件字段（本次未截断）：顶层字段 = 声明 - hint
            Set<String> declaredWithoutHint = new LinkedHashSet<String>(properties.keySet());
            declaredWithoutHint.remove("hint");
            assertEquals(declaredWithoutHint, topFields,
                    "顶层字段与 schema 声明一致（hint 为条件字段），返回=" + topFields);
            Set<String> rowFields = new LinkedHashSet<String>();
            java.util.Iterator<String> row = json.get("both").get(0).fieldNames();
            while (row.hasNext()) {
                rowFields.add(row.next());
            }
            Map<String, Object> rowSchema = (Map<String, Object>) ((Map<String, Object>)
                    ((Map<String, Object>) properties.get("both")).get("items")).get("properties");
            assertEquals(rowSchema.keySet(), rowFields, "both 行字段与声明一致");
        }
    }

    // ──── McpConfigSearchContentTest（2026-11-20：search-content 内容搜索） ────

    /**
     * search-content 的行为锁：命中只回坐标+片段（行号/前后 40 字符）、密钥行只回坐标
     * 不透片段（不区分大小写）、扫描上限 500 份如实截断、pageSize 上限 50 超限 -32602、
     * 单份失败不连坐、白名单拦未知参数、outputSchema 对账。
     */
    static class McpConfigSearchContentTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        private static McpPrincipal viewer() {
            return new McpPrincipal("search-key",
                    new HashSet<String>(Arrays.asList("infra:config:view")), false);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        private void givenSingleConfig(String namespaceId, String dataId, String group,
                                       String content, boolean masked) {
            List<InfrastructureConfigEntryVO> records = Collections.singletonList(
                    InfrastructureConfigEntryVO.builder()
                            .dataId(dataId).group(group).format("properties").build());
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq(namespaceId),
                    org.mockito.ArgumentMatchers.eq(group), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(new PageResult<InfrastructureConfigEntryVO>(1, records));
            when(service.getConfig(namespaceId, group, dataId)).thenReturn(
                    InfrastructureConfigContentVO.builder()
                            .namespaceId(namespaceId).group(group).dataId(dataId)
                            .format("properties").content(content).sizeBytes(64L)
                            .truncated(false).publicGroup(true).masked(masked).build());
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> resultMap(Object result) {
            return (Map<String, Object>) result;
        }

        @SuppressWarnings("unchecked")
        private static List<Map<String, Object>> records(Object result) {
            return (List<Map<String, Object>>) resultMap(result).get("records");
        }

        @Test
        void hitReturnsCoordinatesLineNumberAndBoundedSnippet() {
            givenSingleConfig("ns-1", "app.yaml", "g1",
                    "server.port=8080\n"
                            + "spring.datasource.url=jdbc:mysql://old-host:3306/orders\n"
                            + "app.name=orders-service", false);

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "old-host", "namespaceId", "ns-1", "group", "g1"));

            Map<String, Object> hit = records(result).get(0);
            assertEquals("ns-1", hit.get("namespaceId"));
            assertEquals("g1", hit.get("group"));
            assertEquals("app.yaml", hit.get("dataId"));
            assertEquals(Integer.valueOf(2), hit.get("line"), "命中行号从 1 起");
            assertEquals(Boolean.FALSE, hit.get("redacted"));
            assertEquals(Boolean.FALSE, hit.get("masked"));
            String snippet = String.valueOf(hit.get("snippet"));
            assertTrue(snippet.contains("old-host"), "片段必须含命中点");
            assertTrue(snippet.length() <= "old-host".length() + 80,
                    "片段=命中点前后各 40 字符，实际=" + snippet);
            assertFalse(snippet.contains("\n"), "片段是行内的，不带跨行内容");
            assertEquals(Integer.valueOf(1), resultMap(result).get("total"));
            assertEquals(Boolean.FALSE, resultMap(result).get("truncated"));
            assertEquals(Integer.valueOf(0), resultMap(result).get("errors"));
            assertFalse(resultMap(result).containsKey("hint"));
        }

        @Test
        void matchingIsCaseInsensitiveSoRenamedValuesAreNotMissed() {
            givenSingleConfig("ns-1", "app.yaml", "g1", "endpoint=http://OLD-Host:8080/api", false);

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "old-host", "namespaceId", "ns-1", "group", "g1"));

            assertEquals(1, records(result).size(), "大小写不敏感：漏报比误报危险（改域名场景漏一份=事故）");
        }

        @Test
        void secretLinesReportCoordinatesOnlyWithoutSnippet() {
            givenSingleConfig("ns-1", "secret.yaml", "g1",
                    "db.password=S3cret-Value-99\napp.name=orders", false);

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "S3cret-Value-99", "namespaceId", "ns-1", "group", "g1"));

            Map<String, Object> hit = records(result).get(0);
            assertEquals(Boolean.TRUE, hit.get("redacted"), "password 行命中只报坐标");
            assertFalse(hit.containsKey("snippet"), "密钥行绝不回片段（会流进模型上下文/审计）");
            assertEquals(Integer.valueOf(1), hit.get("line"), "行号仍要给——定位靠它");

            // 大小写变体同样脱敏；冒号分隔（yaml）也按 key 判定
            givenSingleConfig("ns-1", "secret2.yaml", "g1",
                    "auth:\n  apiToken: abc-findme-here\n", false);
            Object second = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "findme", "namespaceId", "ns-1", "group", "g1"));
            Map<String, Object> tokenHit = records(second).get(0);
            assertEquals(Boolean.TRUE, tokenHit.get("redacted"), "token 命中行同样脱敏（不区分大小写）");
            assertFalse(tokenHit.containsKey("snippet"));
        }

        @Test
        void noHitReturnsEmptyRecordsWithoutError() {
            givenSingleConfig("ns-1", "app.yaml", "g1", "app.name=orders", false);

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "kafka-brokers", "namespaceId", "ns-1", "group", "g1"));

            assertTrue(records(result).isEmpty());
            assertEquals(Integer.valueOf(0), resultMap(result).get("total"));
            assertEquals(Boolean.FALSE, resultMap(result).get("truncated"));
        }

        @Test
        void capsScanAtFiveHundredAndSaysSoInHint() {
            // 501 条候选（200+200+101 三页）：只扫前 500 份，如实 truncated+收窄提示。
            // group 缺省走 isNull() 形态——分组不收窄时目录行的 group 就是各自带的 null。
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq("ns-1"),
                    org.mockito.ArgumentMatchers.isNull(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(invocation -> {
                        int pageNum = invocation.getArgument(3);
                        int from = (pageNum - 1) * 200;
                        int total = 501;
                        if (from >= total) {
                            return new PageResult<InfrastructureConfigEntryVO>(total,
                                    Collections.<InfrastructureConfigEntryVO>emptyList());
                        }
                        int to = Math.min(from + 200, total);
                        List<InfrastructureConfigEntryVO> page = new ArrayList<InfrastructureConfigEntryVO>();
                        for (int i = from; i < to; i++) {
                            page.add(InfrastructureConfigEntryVO.builder()
                                    .dataId("f" + i + ".yaml").group(null).format("properties").build());
                        }
                        return new PageResult<InfrastructureConfigEntryVO>(total, page);
                    });
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation -> (
                    InfrastructureConfigContentVO.builder()
                            .content("app.name=nothing-to-see").build()));

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "old-host", "namespaceId", "ns-1"));

            verify(service, times(500)).getConfig(any(), any(), any());
            assertEquals(Boolean.TRUE, resultMap(result).get("truncated"));
            assertTrue(String.valueOf(resultMap(result).get("hint")).contains("收窄"),
                    "扫描达上限要引导收窄范围，实际=" + resultMap(result).get("hint"));
            assertTrue(String.valueOf(resultMap(result).get("hint")).contains("500"));
        }

        @Test
        void pageSizeOutsideOneToFiftyIsRejectedNotSilentlyClamped() {
            McpException tooBig = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "search-content",
                            args("keyword", "x", "namespaceId", "ns-1", "pageSize", 51)));
            assertEquals(-32602, tooBig.getCode());
            assertTrue(String.valueOf(tooBig.getMessage()).contains("50"));

            McpException zero = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "search-content",
                            args("keyword", "x", "namespaceId", "ns-1", "pageSize", 0)));
            assertEquals(-32602, zero.getCode());

            McpException noKeyword = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "search-content",
                            args("namespaceId", "ns-1")));
            assertEquals(-32602, noKeyword.getCode());
            verify(service, never()).getConfig(any(), any(), any());
        }

        @Test
        void unknownArgumentsAreRejectedByWhitelist() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "search-content",
                            args("keyword", "x", "dataId", "app.yaml")));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("search-content"),
                    "报错要指明是哪个动作不认识该参数");
        }

        @Test
        void singleConfigReadFailureIsCountedNotFatal() {
            List<InfrastructureConfigEntryVO> entries = new ArrayList<InfrastructureConfigEntryVO>();
            for (String dataId : Arrays.asList("a.yaml", "broken.yaml", "c.yaml")) {
                entries.add(InfrastructureConfigEntryVO.builder()
                        .dataId(dataId).group("g1").format("properties").build());
            }
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq("ns-1"),
                    org.mockito.ArgumentMatchers.eq("g1"), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(new PageResult<InfrastructureConfigEntryVO>(3, entries));
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation -> {
                String dataId = (String) invocation.getArgument(2);
                if ("broken.yaml".equals(dataId)) {
                    throw new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
                }
                return InfrastructureConfigContentVO.builder()
                        .content("app.name=orders url=old-host").masked(false).build();
            });

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "old-host", "namespaceId", "ns-1", "group", "g1"));

            assertEquals(Integer.valueOf(1), resultMap(result).get("errors"));
            assertEquals(Integer.valueOf(2), resultMap(result).get("total"), "失败份不连坐其余命中");
            assertEquals(Boolean.FALSE, resultMap(result).get("truncated"));
        }

        @Test
        void scansAllVisibleNamespacesWhenNamespaceIdOmitted() {
            when(service.listNamespaces()).thenReturn(Arrays.asList(
                    InfrastructureConfigNamespaceVO.builder().namespaceId("ns-a").build(),
                    InfrastructureConfigNamespaceVO.builder().namespaceId("ns-b").build()));
            when(service.listConfigs(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(new PageResult<InfrastructureConfigEntryVO>(0,
                            Collections.<InfrastructureConfigEntryVO>emptyList()));

            invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "old-host", "group", "g1"));

            verify(service).listConfigs(org.mockito.ArgumentMatchers.eq("ns-a"),
                    org.mockito.ArgumentMatchers.eq("g1"), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
            verify(service).listConfigs(org.mockito.ArgumentMatchers.eq("ns-b"),
                    org.mockito.ArgumentMatchers.eq("g1"), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        @SuppressWarnings("unchecked")
        void outputSchemaMatchesSearchReturnShape() throws Exception {
            List<InfrastructureConfigEntryVO> entries = new ArrayList<InfrastructureConfigEntryVO>();
            entries.add(InfrastructureConfigEntryVO.builder()
                    .dataId("plain.yaml").group("g1").format("properties").build());
            entries.add(InfrastructureConfigEntryVO.builder()
                    .dataId("secret.yaml").group("g1").format("properties").build());
            when(service.listConfigs(org.mockito.ArgumentMatchers.eq("ns-1"),
                    org.mockito.ArgumentMatchers.eq("g1"), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenReturn(new PageResult<InfrastructureConfigEntryVO>(2, entries));
            when(service.getConfig(any(), any(), any())).thenAnswer(invocation -> {
                String dataId = (String) invocation.getArgument(2);
                if ("secret.yaml".equals(dataId)) {
                    return InfrastructureConfigContentVO.builder()
                            .content("db.password=findme-value").masked(true).build();
                }
                return InfrastructureConfigContentVO.builder()
                        .content("app.name=findme-plain").masked(false).build();
            });

            Object result = invoker.invoke(viewer(), "infra_config_center", "search-content",
                    args("keyword", "findme", "namespaceId", "ns-1", "group", "g1"));

            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
            Map<String, Object> branch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("search-content")) {
                    branch = variant;
                }
            }
            assertNotNull(branch, "outputSchema 必须声明 search-content 分支");
            Map<String, Object> properties = (Map<String, Object>) branch.get("properties");

            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode json =
                    mapper.readTree(mapper.writeValueAsString(result));
            Set<String> topFields = new LinkedHashSet<String>();
            java.util.Iterator<String> top = json.fieldNames();
            while (top.hasNext()) {
                topFields.add(top.next());
            }
            Set<String> declaredWithoutHint = new LinkedHashSet<String>(properties.keySet());
            declaredWithoutHint.remove("hint");
            assertEquals(declaredWithoutHint, topFields,
                    "顶层字段 = 声明 - hint（hint 是截断时的条件字段），返回=" + topFields);

            // 普通命中行：字段与声明逐一对上
            Set<String> plainRowFields = new LinkedHashSet<String>();
            java.util.Iterator<String> plain = json.get("records").get(0).fieldNames();
            while (plain.hasNext()) {
                plainRowFields.add(plain.next());
            }
            Map<String, Object> rowSchema = (Map<String, Object>) ((Map<String, Object>)
                    ((Map<String, Object>) properties.get("records")).get("items")).get("properties");
            assertEquals(rowSchema.keySet(), plainRowFields, "普通命中行字段与声明一致");

            // 脱敏命中行：少一个 snippet（条件字段缺席，其余必须在声明里）
            Map<String, Object> secretHit = records(result).get(1);
            assertEquals(Boolean.TRUE, secretHit.get("redacted"));
            assertFalse(secretHit.containsKey("snippet"));
            Set<String> secretRowFields = new LinkedHashSet<String>(plainRowFields);
            secretRowFields.remove("snippet");
            assertTrue(rowSchema.keySet().containsAll(secretRowFields),
                    "脱敏行字段 ⊆ 声明（snippet 是 redacted=false 才有的条件字段）");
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

    // ──── McpConfigListenersTest（2026-11-20：list-listeners 监听者查询） ────

    /**
     * list-listeners 的行为锁：不可用→结构化 available:false（照 list-history 判例，
     * 不是报错也不是空列表——空列表会被读成「没有实例在监听」，把推送故障误判成正常）；
     * 成功透传服务 VO；坐标三件必填；白名单拦未知参数；权限 fail-closed；outputSchema 对账。
     */
    static class McpConfigListenersTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        private static McpPrincipal viewer() {
            return new McpPrincipal("listener-key",
                    new HashSet<String>(java.util.Arrays.asList("infra:config:view")), false);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        @Test
        @SuppressWarnings("unchecked")
        void unavailableDegradesStructurallyInsteadOfErroring() {
            when(service.listConfigListeners("n1", "DEFAULT_GROUP", "a.properties"))
                    .thenThrow(new InfrastructureConfigCenterException(
                            InfrastructureConfigCenterErrorCode.LISTENER_NOT_AVAILABLE));

            Object result = invoker.invoke(viewer(), "infra_config_center", "list-listeners",
                    args("namespaceId", "n1", "group", "DEFAULT_GROUP", "dataId", "a.properties"));

            // agent 可读性：拿到的是一个可转述的事实（该数据面不支持监听者查询），
            // 不是一次 JSON-RPC 失败——空列表/报错都会被误读成「没有实例在监听」
            Map<String, Object> map = (Map<String, Object>) result;
            assertEquals(Boolean.FALSE, map.get("available"));
            assertEquals("LISTENER_NOT_AVAILABLE", map.get("code"));
            assertEquals(2, map.size(), "不可用形态只有 available+code 两个字段");
        }

        @Test
        void happyPathPassesServiceVoThrough() {
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigListenersVO vo =
                    new io.github.dengmeiluan.infra.configcenter.InfrastructureConfigListenersVO(
                            "n1", "DEFAULT_GROUP", "a.properties", true,
                            java.util.Collections.singletonList(
                                    new io.github.dengmeiluan.infra.model.NacosConfigListenerItem(
                                            "10.0.0.1", "orders", "Nacos-Java-Client:v2.1.0",
                                            "a1b2c3", "RUNNING")));
            when(service.listConfigListeners("n1", "DEFAULT_GROUP", "a.properties"))
                    .thenReturn(vo);

            Object result = invoker.invoke(viewer(), "infra_config_center", "list-listeners",
                    args("namespaceId", "n1", "group", "DEFAULT_GROUP", "dataId", "a.properties"));

            assertTrue(String.valueOf(result).contains("available=true"));
            assertTrue(String.valueOf(result).contains("10.0.0.1"));
            assertTrue(String.valueOf(result).contains("RUNNING"));
        }

        @Test
        void coordinatesAreRequired() {
            McpException missing = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "list-listeners",
                            args("namespaceId", "n1", "group", "DEFAULT_GROUP")));
            assertEquals(-32602, missing.getCode());
        }

        @Test
        void unknownArgumentsAreRejectedByWhitelist() {
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer(), "infra_config_center", "list-listeners",
                            args("namespaceId", "n1", "group", "DEFAULT_GROUP",
                                    "dataId", "a.properties", "ip", "10.0.0.1")));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("list-listeners"),
                    "报错要指明是哪个动作不认识该参数");
        }

        @Test
        void withoutConfigViewPermissionIsDenied() {
            McpPrincipal stranger = new McpPrincipal("stranger-key",
                    new HashSet<String>(), false);
            assertThrows(McpException.class, () ->
                    invoker.invoke(stranger, "infra_config_center", "list-listeners",
                            args("namespaceId", "n1", "group", "DEFAULT_GROUP",
                                    "dataId", "a.properties")));
        }

        @Test
        @SuppressWarnings("unchecked")
        void outputSchemaDeclaresListenersBranch() {
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
            Map<String, Object> branch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("list-listeners")) {
                    branch = variant;
                }
            }
            assertNotNull(branch, "outputSchema 必须声明 list-listeners 分支");
            Map<String, Object> properties = (Map<String, Object>) branch.get("properties");
            assertTrue(properties.containsKey("available"), "不可用形态字段必须声明");
            assertTrue(properties.containsKey("listeners"), "监听者行必须声明");
        }
    }

    // ──── McpConfigPublishTest（2026-11-21 配置写路径：publish-config） ────

    /**
     * publish-config 的行为锁（2026-11-21 波7 K8）：四道门禁（allow-write / 双权 /
     * per-key ns / confirm）逐道 fail-closed、成功链回执形状（R143：Map）、
     * PUBLISH_CONFLICT→-32603 如实带码、生产拒→-32003（服务层承担）、
     * get-config/get-configs 的 md5 取码通道（与 REST ETag 同算法同值）、
     * argsDigest 坐标照记 content 永不落档。
     */
    static class McpConfigPublishTest {

        private final InfrastructureConfigCenterService service =
                mock(InfrastructureConfigCenterService.class);
        private final McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        /** 合法写者：allow-write + 双权（view AND write，与 REST /config-center/publish 同构）。 */
        private static McpPrincipal writer() {
            return new McpPrincipal("publish-key",
                    new HashSet<String>(Arrays.asList(
                            "infra:config:view", "infra:config:write")), true);
        }

        private static Map<String, Object> args(Object... keyValues) {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (int i = 0; i + 1 < keyValues.length; i += 2) {
                map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
            return map;
        }

        /** publish-config 的标准入参（坐标三件 + 全文 + 乐观锁码 + 确认）。 */
        private static Map<String, Object> publishArgs() {
            return args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml",
                    "content", "k: v\npasswd=plain-secret\n", "baseMd5", "0123abcd",
                    "confirm", Boolean.TRUE);
        }

        @Test
        void withoutAllowWriteKeyIsRejectedBeforeTouchingTheService() {
            McpPrincipal readOnlyKey = new McpPrincipal("ro-key",
                    new HashSet<String>(Arrays.asList(
                            "infra:config:view", "infra:config:write")), false);
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(readOnlyKey, "infra_config_center", "publish-config",
                            publishArgs()));
            assertEquals(-32003, ex.getCode());
            verify(service, never()).publish(any());
        }

        @Test
        void withoutConfigWritePermissionIsRejectedEvenWithAllowWrite() {
            // view-only（allow-write=true 但权限串只有 view）：写的人必须先能看，
            // 只有 view 的人绝不能改——REST 双权语义在 MCP 面同款
            McpPrincipal viewer = new McpPrincipal("view-key",
                    new HashSet<String>(Collections.singletonList("infra:config:view")), true);
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(viewer, "infra_config_center", "publish-config", publishArgs()));
            assertEquals(-32003, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("infra:config:write"),
                    "报错要点名缺的权限串，实际=" + ex.getMessage());
            verify(service, never()).publish(any());
        }

        @Test
        void missingConfirmIsRejectedAsInvalidParams() {
            Map<String, Object> noConfirm = publishArgs();
            noConfirm.remove("confirm");
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer(), "infra_config_center", "publish-config", noConfirm));
            assertEquals(-32602, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("confirm"),
                    "报错要说明缺 confirm，实际=" + ex.getMessage());
            verify(service, never()).publish(any());
        }

        @Test
        void missingCoordinatesOrBodyIsRejectedAsInvalidParams() {
            for (String missing : Arrays.asList("namespaceId", "dataId", "content", "baseMd5")) {
                Map<String, Object> incomplete = publishArgs();
                incomplete.remove(missing);
                McpException ex = assertThrows(McpException.class, () ->
                        invoker.invoke(writer(), "infra_config_center", "publish-config", incomplete));
                assertEquals(-32602, ex.getCode(), missing + " 缺失应 -32602");
            }
            verify(service, never()).publish(any());
        }

        @Test
        @SuppressWarnings("unchecked")
        void happyPathPassesRequestThroughAndReturnsReceiptMap() {
            when(service.publish(any())).thenReturn(new InfrastructureConfigPublishResult(
                    "ns-qa", "DEFAULT_GROUP", "app.yaml", "9a8b7c", 1732200000000L));

            Object result = invoker.invoke(writer(), "infra_config_center", "publish-config",
                    publishArgs());

            // R143：全分支 Map——structuredContent 挂得上 outputSchema 的 object 形
            assertTrue(result instanceof Map, "回执必须是 Map（R143），实际=" + result);
            Map<String, Object> receipt = (Map<String, Object>) result;
            assertEquals(new LinkedHashSet<String>(Arrays.asList(
                    "namespaceId", "group", "dataId", "md5", "publishedAtEpochMs")),
                    receipt.keySet(), "回执字段必须恰为坐标三件 + 新 md5 + 时刻");
            assertEquals("9a8b7c", receipt.get("md5"));
            assertEquals(1732200000000L, ((Number) receipt.get("publishedAtEpochMs")).longValue());
            assertFalse(receipt.containsKey("content"), "content 绝不回显");

            ArgumentCaptor<InfrastructureConfigPublishRequest> captor =
                    ArgumentCaptor.forClass(InfrastructureConfigPublishRequest.class);
            verify(service).publish(captor.capture());
            InfrastructureConfigPublishRequest request = captor.getValue();
            assertEquals("ns-qa", request.getNamespaceId());
            assertEquals("DEFAULT_GROUP", request.getGroup());
            assertEquals("app.yaml", request.getDataId());
            assertEquals("k: v\npasswd=plain-secret\n", request.getContent(),
                    "发布的就是全文（服务链只收到原文，脱敏不在 MCP 层预施加）");
            assertEquals("0123abcd", request.getBaseMd5());
        }

        @Test
        void publishConflictMapsToInternalCarryingTheStableCode() {
            when(service.publish(any())).thenThrow(new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer(), "infra_config_center", "publish-config", publishArgs()));
            // -32603 家族如实映射（JSON-RPC 无 409 家族）：带稳定码名 + 自愈指引
            assertEquals(-32603, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("PUBLISH_CONFLICT"),
                    "报错要带稳定码 PUBLISH_CONFLICT，实际=" + ex.getMessage());
            assertTrue(String.valueOf(ex.getMessage()).contains("md5"),
                    "报错要给出「重取 md5 再试」的指引，实际=" + ex.getMessage());
        }

        @Test
        void productionForbiddenMapsToForbiddenBecauseServiceOwnsTheBan() {
            // 生产拒由服务层承担（MCP 层不重复 McpProductionGuard——REST/MCP 同一条链）
            when(service.publish(any())).thenThrow(new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer(), "infra_config_center", "publish-config", publishArgs()));
            assertEquals(-32003, ex.getCode(), "生产拒是策略拒绝（REST 403 语义）→ -32003");
            assertTrue(String.valueOf(ex.getMessage()).contains("PRODUCTION_PUBLISH_FORBIDDEN"),
                    "实际=" + ex.getMessage());
        }

        @Test
        void publicWriteForbiddenMapsToForbiddenWithNoSwitchHint() {
            // 2026-11-21 用户红线：public 命名空间无条件禁写（无开关可放行）——
            // 错误码照 PRODUCTION_PUBLISH_FORBIDDEN 范式透传 -32003 forbidden，
            // 文案必须说清「无任何开关可放行」，不能像生产那样提示去找开关。
            when(service.publish(any())).thenThrow(new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN));
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(writer(), "infra_config_center", "publish-config", publishArgs()));
            assertEquals(-32003, ex.getCode(), "public 禁写是策略拒绝（REST 403 语义）→ -32003");
            assertTrue(String.valueOf(ex.getMessage()).contains("PUBLIC_WRITE_FORBIDDEN"),
                    "实际=" + ex.getMessage());
            assertTrue(String.valueOf(ex.getMessage()).contains("严禁写入"),
                    "报错要说清 public 红线语义，实际=" + ex.getMessage());
        }

        @Test
        void namespaceScopeRejectsNamespacesOutsideTheKeyPolicy() {
            // per-key ns 作用域：policy 圈了 [ns-qa]，对 ns-prod 的发布在分派前被拒
            McpPrincipal scoped = new McpPrincipal("scoped-key",
                    new HashSet<String>(Arrays.asList(
                            "infra:config:view", "infra:config:write")), true,
                    McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "kid-pub",
                    new McpCredentialPolicy(McpCredentialScope.FULL, null,
                            new LinkedHashSet<String>(Collections.singletonList("ns-qa"))));
            Map<String, Object> outOfScope = publishArgs();
            outOfScope.put("namespaceId", "ns-prod");
            McpException ex = assertThrows(McpException.class, () ->
                    invoker.invoke(scoped, "infra_config_center", "publish-config", outOfScope));
            assertEquals(-32003, ex.getCode());
            assertTrue(String.valueOf(ex.getMessage()).contains("ns-prod"),
                    "报错要点名被拒的命名空间，实际=" + ex.getMessage());
            verify(service, never()).publish(any());
        }

        @Test
        void argsDigestKeepsCoordinatesButNeverTheContentBody() {
            // 审计纪律（与 REST /publish 的「坐标走摘要、content 绝不进审计串」同一条线）：
            // handler 层 argsDigest 自动留档——键保留（带了全文是排障事实）、值整码。
            String digest = McpCallAuditRecorder.argsDigest(publishArgs(),
                    new com.fasterxml.jackson.databind.ObjectMapper());
            assertTrue(digest.contains("ns-qa"), "坐标要照记，实际=" + digest);
            assertTrue(digest.contains("app.yaml"), "坐标要照记，实际=" + digest);
            assertFalse(digest.contains("plain-secret"), "content 明文绝不落档，实际=" + digest);
            assertTrue(digest.contains("content"), "键保留（如实记「带了全文」），实际=" + digest);
            assertTrue(digest.contains("***"), "值整码，实际=" + digest);
        }

        @Test
        void getConfigReceiptCarriesMd5EqualToTheRestEtagAlgorithm() {
            // 取码通道等值断言：md5 = MD5(出参 content) hex 小写——与 REST GET /config
            // 的 ETag 头同算法同值（REST 对响应体内容计算，MCP 对同一份出参计算）。
            String body = "host=mysql.qa.internal\npasswd=plain-secret\n";
            when(service.getConfig("ns-qa", "DEFAULT_GROUP", "app.yaml")).thenReturn(
                    InfrastructureConfigContentVO.builder()
                            .namespaceId("ns-qa").group("DEFAULT_GROUP").dataId("app.yaml")
                            .format("PROPERTIES").content(body).sizeBytes(body.length())
                            .truncated(false).publicGroup(true).masked(false).build());

            Object result = invoker.invoke(
                    new McpPrincipal("reader-key",
                            new HashSet<String>(Collections.singletonList("infra:config:view")),
                            false),
                    "infra_config_center", "get-config",
                    args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml"));

            InfrastructureConfigContentVO vo = (InfrastructureConfigContentVO) result;
            assertEquals("1f42b508a4001cfa9212162c5adfb399", vo.getMd5(),
                    "md5 必须是 UTF-8 字节 MD5 hex 小写（与 REST ETag 同算法同值）");
        }

        @Test
        @SuppressWarnings("unchecked")
        void batchRowsCarryPerItemMd5() {
            when(service.getConfig(any(), any(), any())).thenReturn(
                    InfrastructureConfigContentVO.builder()
                            .namespaceId("ns-qa").group("DEFAULT_GROUP").dataId("a.yaml")
                            .format("yaml").content("k: a").sizeBytes(4L)
                            .truncated(false).publicGroup(true).masked(false).build());

            Object result = invoker.invoke(
                    new McpPrincipal("batch-reader",
                            new HashSet<String>(Collections.singletonList("infra:config:view")),
                            false),
                    "infra_config_center", "get-configs",
                    args("namespaceId", "ns-qa", "dataIds", Collections.singletonList("a.yaml")));

            Map<String, Object> row = ((List<Map<String, Object>>) ((Map<String, Object>) result)
                    .get("records")).get(0);
            // MD5("k: a") 的 hex 小写——逐项独立取码，与 get-config 同一条通道
            assertEquals("b2a568439292c49b8e9da5bbf9ee5f79", String.valueOf(row.get("md5")),
                    "批量行 md5 与 get-config 同算法同值");
        }

        @Test
        @SuppressWarnings("unchecked")
        void outputSchemaDeclaresPublishBranchWithExactlyTheReceiptFields() {
            List<Map<String, Object>> variants = (List<Map<String, Object>>)
                    new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
            Map<String, Object> branch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("publish-config")) {
                    branch = variant;
                }
            }
            assertNotNull(branch, "outputSchema 必须声明 publish-config 分支");
            assertEquals("object", String.valueOf(branch.get("type")),
                    "oneOf 变体必须是 object 形（2026-11-21 判例）");
            Map<String, Object> properties = (Map<String, Object>) branch.get("properties");
            assertEquals(new LinkedHashSet<String>(Arrays.asList(
                    "namespaceId", "group", "dataId", "md5", "publishedAtEpochMs")),
                    properties.keySet(), "回执五键与 schema 声明同集");
        }

        @Test
        void publishConfigIsRegisteredAsAWriteActionForTheConsoleOverview() {
            // 面板如实：写动作清单漏标会让「能改生产配置的入口」被显示成只读
            assertTrue(McpAdminOverview.isWriteAction("publish-config"),
                    "publish-config 必须标成写动作（McpAdminOverview 白名单）");
        }
    }

}

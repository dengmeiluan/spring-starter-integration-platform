package io.github.dengmeiluan.infra.mcp;

import org.junit.platform.suite.api.SelectClasses;
import org.junit.platform.suite.api.Suite;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import io.github.dengmeiluan.infra.common.Result;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import io.github.dengmeiluan.infra.config.InfrastructureMcpAutoConfiguration;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;

/**
 * McpEndpointTests 域套件容器：成员为原有测试类，原样收录为静态嵌套类。
 * 容器经 @SelectClasses 显式选中嵌套成员，由 platform suite 引擎逐类执行；
 * 每个嵌套类由 surefire 按 *Test.class 模式独立发现、独立生命周期——
 * jupiter 与 vintage 各按自身注解执行，互不干扰。
 * @see McpJsonRpcHandlerTest
 * @see McpControllerTest
 * @see McpAdminControllerTest
 * @see InfrastructureMcpAutoConfigurationTest
 */
@Suite
@SelectClasses({McpEndpointTests.McpJsonRpcHandlerTest.class, McpEndpointTests.McpControllerTest.class, McpEndpointTests.McpAdminControllerTest.class, McpEndpointTests.InfrastructureMcpAutoConfigurationTest.class})
public final class McpEndpointTests {
    private McpEndpointTests() {
    }

    // ──── McpJsonRpcHandlerTest ────

    /**
     * MCP JSON-RPC 协议层契约：认证 fail-closed、工具面、派发包装、错误码。
     * 不依赖 Spring 容器——handler 是纯类，dispatcher 以 lambda 替身注入。
     */
    static class McpJsonRpcHandlerTest {

        private static final String AUTH = "Bearer s3cret";

        private final ObjectMapper mapper = new ObjectMapper();

        private McpJsonRpcHandler handler(Object cannedData) {
            McpProperties properties = new McpProperties();
            McpProperties.Key key = new McpProperties.Key();
            key.setName("tester");
            key.setToken("s3cret");
            key.setPermissions(Collections.singletonList("infra:resource-locator:view"));
            properties.setKeys(Collections.singletonList(key));
            McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
            McpToolDispatcher dispatcher = new McpToolDispatcher() {
                @Override
                public Object invoke(McpPrincipal principal, String tool, String action,
                                     Map<String, Object> arguments) {
                    return cannedData;
                }
            };
            return new McpJsonRpcHandler(new McpToolRegistry(), access, dispatcher, mapper);
        }

        @Test
        void initializeNegotiatesProtocolAndAdvertisesToolsCapability() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}",
                    null);
            assertEquals("2.0", response.get("jsonrpc"));
            Map<?, ?> result = (Map<?, ?>) response.get("result");
            assertEquals("2025-06-18", result.get("protocolVersion"));
            assertNotNull(((Map<?, ?>) result.get("capabilities")).get("tools"));
            assertEquals("infrastructure-console", ((Map<?, ?>) result.get("serverInfo")).get("name"));
        }

        @Test
        void toolsListRequiresBearerKey() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null);
            assertNull(response.get("result"));
            assertEquals(-32001, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void toolsListReturnsRegisteredGroupsWhenAuthorized() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}", AUTH);
            List<?> tools = (List<?>) ((Map<?, ?>) response.get("result")).get("tools");
            assertTrue(tools.size() >= 2);
            boolean found = tools.stream()
                    .anyMatch(tool -> "infra_platform_links".equals(((Map<?, ?>) tool).get("name")));
            assertTrue(found, "infra_platform_links 未在工具面中");
        }

        @Test
        void toolsCallDispatchesAndWrapsContentText() {
            List<Map<String, Object>> canned =
                    Collections.singletonList(Collections.<String, Object>singletonMap("linkName", "hermes"));
            Map<String, Object> response = (Map<String, Object>) handler(canned).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":"
                            + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"list\"}}}",
                    AUTH);
            Map<?, ?> result = (Map<?, ?>) response.get("result");
            assertFalse((Boolean) result.get("isError"));
            List<?> content = (List<?>) result.get("content");
            String text = (String) ((Map<?, ?>) content.get(0)).get("text");
            assertTrue(text.contains("hermes"));
        }

        @Test
        void toolsCallRejectsUnsupportedAction() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":"
                            + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"frobnicate\"}}}",
                    AUTH);
            Map<?, ?> result = (Map<?, ?>) response.get("result");
            assertEquals(Boolean.TRUE, result.get("isError"));
            assertTrue(String.valueOf(result.get("content")).contains("ACTION_UNSUPPORTED"));
        }

        @Test
        void toolsCallRejectsUnknownTool() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":"
                            + "{\"name\":\"infra_nope\",\"arguments\":{\"action\":\"x\"}}}",
                    AUTH);
            Map<?, ?> result = (Map<?, ?>) response.get("result");
            assertEquals(Boolean.TRUE, result.get("isError"));
            assertTrue(String.valueOf(result.get("content")).contains("TOOL_NOT_FOUND"));
        }

        @Test
        void invalidJsonYieldsParseError() {
            Map<String, Object> response = (Map<String, Object>) handler(null).handle("{not json", AUTH);
            assertEquals(-32700, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void notificationReturnsNoResponse() {
            assertNull(handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", AUTH));
        }

        // ──── 2026-11-19 P1：completion/complete 工具参数补全 ────

        /**
         * 夹具：真实 McpToolInvoker 作派发器（namespaceId 动态候选只有它能供），
         * key 权限可指定——补全候选的权限门必须与真实调用同门（fail-closed）。
         */
        private McpJsonRpcHandler handlerWithInvoker(String permission,
                io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService configCenter) {
            McpProperties properties = new McpProperties();
            McpProperties.Key key = new McpProperties.Key();
            key.setName("tester");
            key.setToken("s3cret");
            key.setPermissions(Collections.singletonList(permission));
            properties.setKeys(Collections.singletonList(key));
            McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
            McpToolInvoker invoker = new McpToolInvoker(
                    mock(InfrastructurePlatformLinkService.class),
                    mock(InfrastructureConnectionService.class),
                    mock(InfrastructureResourceLocatorService.class),
                    configCenter);
            return new McpJsonRpcHandler(new McpToolRegistry(), access, invoker, mapper);
        }

        @SuppressWarnings("unchecked")
        private List<String> completionValues(Map<String, Object> response) {
            Map<String, Object> result = (Map<String, Object>) response.get("result");
            assertNotNull(result, "补全是尽力而为语义，任何输入都不该报错：" + response);
            assertNull(response.get("error"));
            Map<String, Object> completion = (Map<String, Object>) result.get("completion");
            return (List<String>) completion.get("values");
        }

        @Test
        void completionOffersToolArgumentNamesAlignedWithInvokerWhitelist() {
            // 参数名候选必须与 invoker 校验白名单同源：建议一个会被 -32602 拒掉的参数
            // 比不补全更糟——模型照建议填参，下一轮就撞报错
            List<String> values = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"type\":\"ref/prompt\",\"name\":\"tool/infra_connections.list\"}}}",
                    AUTH));
            for (String expected : java.util.Arrays.asList(
                    "keyword", "pageNum", "pageSize", "sortBy", "sortOrder",
                    "environments", "productTypes")) {
                assertTrue(values.contains(expected), "缺参数名候选 " + expected + "，实际=" + values);
            }
            assertFalse(values.contains("action"), "action 是路由参数（ref 里已含），不该进参数名候选");
            assertFalse(values.contains("confirm"),
                    "list 是只读动作、白名单不收 confirm——候选同源的证据");
        }

        @Test
        void completionOffersEnumValuesForEnumeratedArguments() {
            List<String> sortBy = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_connections.list\"},"
                            + "\"argument\":{\"name\":\"sortBy\",\"value\":\"\"}}}",
                    AUTH));
            assertEquals(java.util.Arrays.asList("name", "verifiedAt", "latency"), sortBy,
                    "sortBy 候选 = 校验白名单同集，且按声明序（LinkedHashSet 迭代序）");

            // 不带 tool/ 前缀的具名工具形态也要认；枚举候选来自 invoker 校验用的同一个 enum 类
            List<String> resourceTypes = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"infra_resources.search\"},"
                            + "\"argument\":{\"name\":\"resourceTypes\",\"value\":\"\"}}}",
                    AUTH));
            List<String> expected = new ArrayList<String>();
            for (io.github.dengmeiluan.infra.catalog.InfrastructureResourceType type
                    : io.github.dengmeiluan.infra.catalog.InfrastructureResourceType.values()) {
                expected.add(type.name());
            }
            assertEquals(expected, resourceTypes);
        }

        @Test
        void completionForEmptyOrUnknownRefReturnsEmptyCandidatesNotError() {
            // 空 ref / 未知工具 / 未知动作：空候选数组而非报错（尽力而为语义）
            List<String> noRef = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":14,\"method\":\"completion/complete\","
                            + "\"params\":{\"argument\":{\"name\":\"sortBy\"}}}", AUTH));
            assertTrue(noRef.isEmpty());
            List<String> unknownTool = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":15,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_nope.list\"}}}", AUTH));
            assertTrue(unknownTool.isEmpty());
            List<String> unknownAction = completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":16,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_connections.frobnicate\"}}}", AUTH));
            assertTrue(unknownAction.isEmpty());
        }

        @Test
        void completionNamespaceIdEchoesConfigCenterNamespacesAndCapsAtTwenty() {
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService configCenter =
                    mock(io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService.class);
            List<io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO> namespaces =
                    new ArrayList<io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO>();
            for (int i = 0; i < 25; i++) {
                namespaces.add(io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO
                        .builder().namespaceId("ns-" + i).namespaceName("n" + i)
                        .environment("qa").configCount(0).scope("ALL").build());
            }
            org.mockito.Mockito.when(configCenter.listNamespaces()).thenReturn(namespaces);

            Map<String, Object> response = (Map<String, Object>) handlerWithInvoker("infra:config:view", configCenter).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":17,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_configs.list-configs\"},"
                            + "\"argument\":{\"name\":\"namespaceId\",\"value\":\"\"}}}",
                    AUTH);
            List<String> values = completionValues(response);
            assertEquals(20, values.size(), "候选上限 20 条");
            assertTrue(values.contains("ns-0"));
            @SuppressWarnings("unchecked")
            Map<String, Object> completion = (Map<String, Object>)
                    ((Map<String, Object>) response.get("result")).get("completion");
            assertEquals(Integer.valueOf(25), completion.get("total"), "total 报全量数而不是截断后条数");
            assertEquals(Boolean.TRUE, completion.get("hasMore"), "被截断必须如实置 hasMore");
        }

        @Test
        void completionNamespaceIdIsEmptyWhenUnavailableOrUnpermitted() {
            // ① 派发器不是 McpToolInvoker（测试替身/宿主自定义派发）：如实为空
            assertTrue(completionValues((Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":18,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_configs.list-configs\"},"
                            + "\"argument\":{\"name\":\"namespaceId\",\"value\":\"\"}}}", AUTH))
                    .isEmpty());
            // ② invoker 未装配 configCenterService：如实为空（不能假装列出命名空间）
            assertTrue(completionValues((Map<String, Object>) handlerWithInvoker("infra:config:view", null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":19,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_config_center.diff\"},"
                            + "\"argument\":{\"name\":\"leftNamespaceId\",\"value\":\"\"}}}", AUTH))
                    .isEmpty());
            // ③ key 没有 infra:config:view：fail-closed 为空（与 list-namespaces 同门）
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService configCenter =
                    mock(io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService.class);
            org.mockito.Mockito.when(configCenter.listNamespaces()).thenReturn(java.util.Collections.singletonList(
                    io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO.builder()
                            .namespaceId("qa-ns").namespaceName("qa").environment("qa")
                            .configCount(1).scope("ALL").build()));
            assertTrue(completionValues((Map<String, Object>) handlerWithInvoker("infra:connection:view", configCenter).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":20,\"method\":\"completion/complete\",\"params\":"
                            + "{\"ref\":{\"name\":\"tool/infra_config_center.get-config\"},"
                            + "\"argument\":{\"name\":\"namespaceId\",\"value\":\"\"}}}", AUTH))
                    .isEmpty());
        }

        // ──── 2026-11-19 P1：提示词面 +2（排障向） ────

        @Test
        void promptsListCarriesTheTwoTroubleshootingPrompts() {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":21,\"method\":\"prompts/list\"}", AUTH);
            Map<String, Object> result = (Map<String, Object>) response.get("result");
            List<?> prompts = (List<?>) result.get("prompts");
            assertEquals(10, prompts.size(),
                    "v2 提示词共 10 条（含置顶 infra_app_dependencies）");
            List<String> names = new ArrayList<String>();
            for (Object prompt : prompts) {
                names.add(String.valueOf(((Map<?, ?>) prompt).get("name")));
            }
            assertTrue(names.contains(McpPromptRegistry.TROUBLESHOOT_CONNECTION));
            assertTrue(names.contains(McpPromptRegistry.LOCATE_RESOURCE));

            // get 渲染：参数填入 + 保留「生产写硬禁」措辞（措辞丢失是风格回归）
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":22,\"method\":\"prompts/get\",\"params\":{\"name\":\""
                            + McpPromptRegistry.TROUBLESHOOT_CONNECTION + "\",\"arguments\":"
                            + "{\"connection\":\"行情主库\"}}}", AUTH);
            Map<String, Object> rendered = (Map<String, Object>) raw.get("result");
            String text = String.valueOf(rendered.get("messages"));
            assertTrue(text.contains("行情主库"));
            assertTrue(text.contains("硬禁"), "排障提示词必须保留生产写硬禁措辞：" + text);
        }
    }


    // ──── McpControllerTest ────

    /** /mcp HTTP 表面契约：POST 绑定 JSON-RPC、协议头、鉴权错误走 JSON-RPC error、GET 发现。 */
    static class McpControllerTest {

        private MockMvc mockMvc() {
            McpProperties properties = new McpProperties();
            McpProperties.Key key = new McpProperties.Key();
            key.setName("tester");
            key.setToken("s3cret");
            key.setPermissions(Collections.singletonList("infra:resource-locator:view"));
            properties.setKeys(Collections.singletonList(key));
            McpAccessService access = new McpAccessService(properties, new NoOpInfrastructureAuditLogger());
            McpToolDispatcher dispatcher = new McpToolDispatcher() {
                @Override
                public Object invoke(McpPrincipal principal, String tool, String action,
                                     java.util.Map<String, Object> arguments) {
                    return Collections.singletonList(Collections.<String, Object>singletonMap("linkName", "hermes"));
                }
            };
            McpJsonRpcHandler handler = new McpJsonRpcHandler(
                    new McpToolRegistry(), access, dispatcher, new ObjectMapper());
            return MockMvcBuilders.standaloneSetup(new McpController(handler, "/mcp")).build();
        }

        @Test
        void postInitializeOverHttp() throws Exception {
            mockMvc().perform(post("/mcp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                                    + "\"params\":{\"protocolVersion\":\"2024-11-05\"}}"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("MCP-Protocol-Version", "2024-11-05"))
                    .andExpect(jsonPath("$.result.serverInfo.name").value("infrastructure-console"));
        }

        @Test
        void toolsListWithoutKeyReturnsJsonRpcUnauthorized() throws Exception {
            mockMvc().perform(post("/mcp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.error.code").value(-32001));
        }

        @Test
        void toolsListWithKeyListsTools() throws Exception {
            mockMvc().perform(post("/mcp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", "Bearer s3cret")
                            .content("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.tools[0].name").exists());
        }

        @Test
        void discoveryEndpointReportsTransport() throws Exception {
            mockMvc().perform(get("/mcp"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.transport").value("streamable-http"));
        }
    }


    // ──── McpAdminControllerTest ────

    /**
     * MCP 运营面板端点的接线与安全口径。
     *
     * <p>最重的一条不是功能，是**装配形态**：本类必须**不是**构造型 bean。
     * 构造型注解会被 {@code @ComponentScan} 无条件收录，绕过 {@code @ConditionalOnProperty}，
     * 于是 {@code mcp.enabled=false} 的宿主里它照样被创建、却拿不到 {@code McpProperties} → 启动失败。
     * 这个坑 {@code McpController} 踩过一次（19 个既有测试上下文红），这里用反射把它钉死。
     */
    static class McpAdminControllerTest {

        private static McpProperties properties() {
            McpProperties properties = new McpProperties();
            properties.setEnabled(true);
            McpProperties.Key reader = new McpProperties.Key();
            reader.setName("reader");
            reader.setToken("tk-reader");
            reader.setPermissions(new ArrayList<String>(Arrays.asList("infra:connection:view")));
            properties.setKeys(new ArrayList<McpProperties.Key>(Arrays.asList(reader)));
            return properties;
        }

        @Test
        void controllerIsNotAComponentScannableStereotype() {
            // Spring 6.2 的 RequestMappingHandlerMapping 只识别 Controller stereotype。
            // 自动配置的组件扫描排除该类，仍由 infrastructure.mcp.enabled 门控注册。
            assertNull(McpAdminController.class.getAnnotation(Component.class),
                    "Controller 由自动配置门控注册，不能直接声明 @Component");
            assertNotNull(McpAdminController.class.getAnnotation(Controller.class));
            assertNull(McpAdminController.class.getAnnotation(Service.class));
            // 但仍必须能被 Spring MVC 识别成 handler：类级 @RequestMapping
            assertNotNull(McpAdminController.class.getAnnotation(RequestMapping.class),
                    "缺类级 @RequestMapping 就不会被 AbstractHandlerMethodMapping 收进 handler 表");
        }

        @Test
        void overviewEndpointIsReadOnlyAndGuardedByItsOwnPermission() throws NoSuchMethodException {
            Method overview = McpAdminController.class.getMethod("overview");
            GetMapping mapping = overview.getAnnotation(GetMapping.class);
            assertNotNull(mapping, "overview 必须挂在 GET 上");
            assertEquals(1, mapping.value().length);
            assertEquals("/overview", mapping.value()[0]);

            PreAuthorize guard = overview.getAnnotation(PreAuthorize.class);
            assertNotNull(guard, "面板必须走宿主会话权限门禁");
            assertTrue(guard.value().contains("infra:mcp:overview"),
                    "权限串必须是独立的 infra:mcp:overview：看配置面 ≠ 能用 MCP 写");
        }

        @Test
        void overviewNeverLeaksTokensAndIsNoStore() {
            McpAdminController controller = new McpAdminController(properties(), new McpToolRegistry());
            ResponseEntity<Result<Map<String, Object>>> response = controller.overview();

            assertEquals(200, response.getStatusCodeValue());
            assertEquals("no-store", response.getHeaders().getCacheControl(),
                    "配置视图必须 no-store：它不该留在任何中间缓存里");

            Result<Map<String, Object>> body = response.getBody();
            assertNotNull(body);
            String rendered = String.valueOf(body.getData());
            assertFalse(rendered.contains("tk-reader"), "返回体里出现了 token 值");
            assertTrue(rendered.contains("tokenConfigured=true"));
            assertEquals("BLOCKED_BY_POLICY", body.getData().get("productionWrite"));
        }

        @Test
        void disabledMcpStillAnswersInsteadOfThrowing() {
            // 面板在关闭态也必须能回答「它关着」——这是运维最需要看到的一条
            McpProperties disabled = new McpProperties();
            disabled.setEnabled(false);
            McpAdminController controller = new McpAdminController(disabled, new McpToolRegistry());
            Result<Map<String, Object>> body = controller.overview().getBody();
            assertNotNull(body);
            assertEquals(false, body.getData().get("enabled"));
        }
    }


    // ──── InfrastructureMcpAutoConfigurationTest ────

    /**
     * 自动配置接线契约：infrastructure.mcp.enabled 默认关闭时 MCP 端点不装配（fail-closed）；
     * 开启后 McpController/Handler/Registry 单例就位。补足「组件各自单测」未覆盖的装配面。
     */
    static class InfrastructureMcpAutoConfigurationTest {

        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(InfrastructureMcpAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(InfrastructureAuditLogger.class, NoOpInfrastructureAuditLogger::new)
                .withBean(InfrastructurePlatformLinkService.class,
                        () -> mock(InfrastructurePlatformLinkService.class))
                .withBean(InfrastructureConnectionService.class,
                        () -> mock(InfrastructureConnectionService.class))
                .withBean(InfrastructureResourceLocatorService.class,
                        () -> mock(InfrastructureResourceLocatorService.class));

        @Test
        void mcpBeansAbsentWhenDisabled() {
            runner.run(context -> {
                assertThat(context).doesNotHaveBean(McpController.class);
                assertThat(context).doesNotHaveBean(McpJsonRpcHandler.class);
            });
        }

        @Test
        void mcpBeansPresentWhenEnabled() {
            runner.withPropertyValues("infrastructure.mcp.enabled=true").run(context -> {
                assertThat(context).hasSingleBean(McpController.class);
                assertThat(context).hasSingleBean(McpJsonRpcHandler.class);
                assertThat(context).hasSingleBean(McpToolRegistry.class);
                assertThat(context).hasSingleBean(McpAccessService.class);
            });
        }

        /**
         * MCP 独立开门回归（2026-11-16 真实宿主 boot 实证）：mcp.enabled=true 而
         * infrastructure.enabled=false 是合法形态（E2E 即此形态）。此时核心组件
         * （含平台链接服务）不装配——MCP 仍须能启动，平台链接工具调用须优雅拒绝
         * （明确报「未装配」），绝不能在启动期因注入失败炸掉宿主。
         */
        @Test
        void mcpBootsWithoutCoreAndPlatformLinkToolRefusesGracefully() {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(InfrastructureMcpAutoConfiguration.class))
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withBean(InfrastructureAuditLogger.class, NoOpInfrastructureAuditLogger::new)
                    .withBean(InfrastructureConnectionService.class,
                            () -> mock(InfrastructureConnectionService.class))
                    .withBean(InfrastructureResourceLocatorService.class,
                            () -> mock(InfrastructureResourceLocatorService.class))
                    .withPropertyValues(
                            "infrastructure.enabled=false",
                            "infrastructure.mcp.enabled=true")
                    .run(context -> {
                        assertThat(context).hasSingleBean(McpController.class);
                        assertThat(context).hasSingleBean(McpToolRegistry.class);
                        McpToolDispatcher dispatcher = context.getBean(McpToolDispatcher.class);
                        McpException ex = catchThrowableOfType(
                                () -> dispatcher.invoke(null, "infra_platform_links", "list", null),
                                McpException.class);
                        assertThat(ex).hasMessageContaining("平台链接模块未装配");
                    });
        }
    }

}

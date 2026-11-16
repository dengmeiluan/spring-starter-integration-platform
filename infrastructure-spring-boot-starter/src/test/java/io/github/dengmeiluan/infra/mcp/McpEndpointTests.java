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
            Map<String, Object> response = handler(null).handle(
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
            Map<String, Object> response = handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null);
            assertNull(response.get("result"));
            assertEquals(-32001, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void toolsListReturnsRegisteredGroupsWhenAuthorized() {
            Map<String, Object> response = handler(null).handle(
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
            Map<String, Object> response = handler(canned).handle(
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
            Map<String, Object> response = handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":"
                            + "{\"name\":\"infra_platform_links\",\"arguments\":{\"action\":\"frobnicate\"}}}",
                    AUTH);
            assertEquals(-32602, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void toolsCallRejectsUnknownTool() {
            Map<String, Object> response = handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":"
                            + "{\"name\":\"infra_nope\",\"arguments\":{\"action\":\"x\"}}}",
                    AUTH);
            assertEquals(-32601, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void invalidJsonYieldsParseError() {
            Map<String, Object> response = handler(null).handle("{not json", AUTH);
            assertEquals(-32700, ((Map<?, ?>) response.get("error")).get("code"));
        }

        @Test
        void notificationReturnsNoResponse() {
            assertNull(handler(null).handle(
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", AUTH));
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
            // 构造型 = 会被组件扫描无条件收录 → 绕过 @ConditionalOnProperty
            assertNull(McpAdminController.class.getAnnotation(Component.class),
                    "McpAdminController 不能是 @Component，否则 mcp.enabled=false 的宿主启动即失败");
            assertNull(McpAdminController.class.getAnnotation(Controller.class));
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

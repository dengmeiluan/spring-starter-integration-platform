package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.common.Result;
import org.junit.jupiter.api.Test;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 运营面板端点的接线与安全口径。
 *
 * <p>最重的一条不是功能，是**装配形态**：本类必须**不是**构造型 bean。
 * 构造型注解会被 {@code @ComponentScan} 无条件收录，绕过 {@code @ConditionalOnProperty}，
 * 于是 {@code mcp.enabled=false} 的宿主里它照样被创建、却拿不到 {@code McpProperties} → 启动失败。
 * 这个坑 {@code McpController} 踩过一次（19 个既有测试上下文红），这里用反射把它钉死。
 */
class McpAdminControllerTest {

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

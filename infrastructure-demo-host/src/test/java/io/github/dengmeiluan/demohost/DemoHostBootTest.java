package io.github.dengmeiluan.demohost;

import io.github.dengmeiluan.infra.mcp.McpController;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 零接线启动冒烟 + MCP 真实 HTTP 端到端：
 * demo-host 只提供 main + application.yml + H2 + 一个 InfrastructureCache SPI，
 * starter 经 AutoConfiguration.imports 自动装配出控制台 + MCP 端点；用示例 key 走真实 socket 调 /mcp。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DemoHostBootTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TestRestTemplate rest;

    @Test
    void contextLoadsWithConsoleModeAndMcpEnabled() {
        assertNotNull(context);
        assertEquals(1, context.getBeanNamesForType(InfrastructureSecurityContext.class).length,
                "console 模式应装配且仅装配一个 InfrastructureSecurityContext");
        assertEquals(1, context.getBeanNamesForType(McpController.class).length,
                "infrastructure.mcp.enabled=true 时 McpController 应就位");
    }

    @Test
    void mcpInitializeAndToolsListOverRealHttp() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer demo-token");

        ResponseEntity<String> init = rest.postForEntity("/mcp",
                new HttpEntity<String>(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                                + "\"params\":{\"protocolVersion\":\"2024-11-05\"}}", headers),
                String.class);
        assertEquals(200, init.getStatusCode().value());
        assertTrue(init.getBody() != null && init.getBody().contains("infrastructure-console"),
                "initialize 应返回 serverInfo.name=infrastructure-console");

        ResponseEntity<String> tools = rest.postForEntity("/mcp",
                new HttpEntity<String>(
                        "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", headers),
                String.class);
        assertEquals(200, tools.getStatusCode().value());
        assertTrue(tools.getBody() != null && tools.getBody().contains("infra_connections"),
                "tools/list 应含 infra_connections（三中心工具面）");
        assertTrue(tools.getBody().contains("infra_platform_links")
                        && tools.getBody().contains("infra_resources"),
                "tools/list 应含 infra_resources / infra_platform_links");

        ResponseEntity<String> unauthorized = rest.postForEntity("/mcp",
                new HttpEntity<String>(
                        "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}",
                        new HttpHeaders() {{ setContentType(MediaType.APPLICATION_JSON); }}),
                String.class);
        assertTrue(unauthorized.getBody() != null && unauthorized.getBody().contains("-32001"),
                "无 key 的 tools/list 应返回 UNAUTHORIZED(-32001)");
    }
}

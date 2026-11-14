package io.github.dengmeiluan.infra.mcp;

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

/**
 * MCP JSON-RPC 协议层契约：认证 fail-closed、工具面、派发包装、错误码。
 * 不依赖 Spring 容器——handler 是纯类，dispatcher 以 lambda 替身注入。
 */
class McpJsonRpcHandlerTest {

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

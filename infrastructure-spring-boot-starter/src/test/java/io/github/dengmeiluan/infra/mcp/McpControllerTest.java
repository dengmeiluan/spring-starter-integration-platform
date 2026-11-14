package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /mcp HTTP 表面契约：POST 绑定 JSON-RPC、协议头、鉴权错误走 JSON-RPC error、GET 发现。 */
class McpControllerTest {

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

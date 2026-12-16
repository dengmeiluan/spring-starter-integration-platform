package io.github.dengmeiluan.infra.mcp.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpToolInvoker;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpConnectionHandlerNormalizationTest {

    private final McpToolInvoker invoker = mock(McpToolInvoker.class);
    private final McpConnectionHandler handler = new McpConnectionHandler(invoker);
    private final McpPrincipal principal = new McpPrincipal("test",
            Collections.singleton("infra:connection:view"), false);

    @Test
    void listPreservesAllHealthStatesAndCategoryFilters() {
        when(invoker.invokeDomainAction(eq("infra_connections"), eq("list"), eq(principal), anyMap()))
                .thenReturn(Collections.emptyMap());

        handler.handleRead(principal, "list", args(
                "healthStates", Arrays.asList("healthy", "degraded"),
                "categories", Collections.singletonList("CACHE"),
                "compact", Boolean.FALSE));

        ArgumentCaptor<Map<String, Object>> arguments = ArgumentCaptor.forClass(Map.class);
        verify(invoker).invokeDomainAction(eq("infra_connections"), eq("list"), eq(principal), arguments.capture());
        assertEquals(Arrays.asList("HEALTHY", "DEGRADED"), arguments.getValue().get("healthState"));
        assertEquals(Collections.singletonList("CACHE"), arguments.getValue().get("categories"));
        assertFalse(arguments.getValue().containsKey("compact"));
    }

    @Test
    void cloudApiKeepsDatabaseArgumentAndListCompactIsProjected() {
        when(invoker.invokeDomainAction(eq("infra_connections"), eq("cloud-api"), eq(principal), anyMap()))
                .thenReturn(Collections.emptyMap());
        handler.handleRead(principal, "cloud-api", args("db", 3));
        ArgumentCaptor<Map<String, Object>> arguments = ArgumentCaptor.forClass(Map.class);
        verify(invoker).invokeDomainAction(eq("infra_connections"), eq("cloud-api"), eq(principal), arguments.capture());
        assertEquals(3, arguments.getValue().get("db"));

        Map<String, Object> row = args("connectionId", "c1", "displayName", "redis",
                "endpointSummary", "private-endpoint", "healthState", "DEGRADED");
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("records", Collections.singletonList(row));
        when(invoker.getObjectMapper()).thenReturn(new ObjectMapper());
        when(invoker.invokeDomainAction(eq("infra_connections"), eq("list"), eq(principal), anyMap()))
                .thenReturn(payload);

        @SuppressWarnings("unchecked")
        Map<String, Object> compact = (Map<String, Object>) handler.handleRead(principal, "list", args("compact", Boolean.TRUE));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) compact.get("records");
        assertNotNull(records);
        assertEquals("c1", records.get(0).get("connectionId"));
        assertEquals("DEGRADED", records.get(0).get("healthState"));
        assertFalse(records.get(0).containsKey("endpointSummary"));
        assertTrue(payload.containsKey("records"));
    }

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }
        return result;
    }
}

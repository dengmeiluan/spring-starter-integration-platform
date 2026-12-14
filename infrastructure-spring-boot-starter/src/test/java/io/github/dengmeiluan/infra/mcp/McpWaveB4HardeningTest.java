package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpWaveB4HardeningTest {

    @Test
    @SuppressWarnings("unchecked")
    void parsedBatchItemsAreNotSerializedAgain() {
        AtomicInteger serializedNodes = new AtomicInteger();
        ObjectMapper mapper = new ObjectMapper() {
            @Override
            public String writeValueAsString(Object value) throws JsonProcessingException {
                if (value instanceof JsonNode) {
                    serializedNodes.incrementAndGet();
                }
                return super.writeValueAsString(value);
            }
        };
        McpAccessService access = new McpAccessService(
                new McpProperties(), new NoOpInfrastructureAuditLogger());
        McpJsonRpcHandler handler = new McpJsonRpcHandler(
                new McpToolRegistry(), access, null, mapper);

        Object response = handler.handle("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}]", null);

        assertTrue(response instanceof List);
        assertEquals(2, ((List<Map<String, Object>>) response).size());
        assertEquals(0, serializedNodes.get(), "Batch request nodes must be dispatched directly");
    }

    @Test
    @SuppressWarnings("unchecked")
    void structuredNormalizerSupportsJavaTimeAndRemovesNestedNulls() {
        record TimedData(Instant createdAt, String optional) { }

        Map<String, Object> normalized = McpStructuredContentNormalizer.wrapSuccess(
                "inspect", new TimedData(Instant.parse("2026-12-14T00:00:00Z"), null), null);
        Map<String, Object> data = (Map<String, Object>) normalized.get("data");

        assertNotNull(data.get("createdAt"));
        assertFalse(data.containsKey("optional"));
        assertFalse(String.valueOf(normalized).contains("=null"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadGuardBoundsLargeListsWithOneFinalTrimmedEncoding() throws Exception {
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>();
        for (int index = 0; index < 100; index++) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("id", Integer.valueOf(index));
            row.put("value", "resource-" + index + "-" + "x".repeat(100));
            records.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("records", records);
        data.put("total", Integer.valueOf(records.size()));
        Map<String, Object> envelope = McpStructuredContentNormalizer.wrapSuccess("search", data, null);

        Map<String, Object> guarded = McpPayloadGuard.guard(envelope, 4_096);
        Map<String, Object> guardedData = (Map<String, Object>) guarded.get("data");
        Map<String, Object> meta = (Map<String, Object>) guarded.get("meta");

        assertTrue(new ObjectMapper().writeValueAsBytes(guarded).length <= 4_096);
        assertEquals(Boolean.TRUE, meta.get("truncated"));
        assertTrue(((Number) meta.get("returned")).intValue() < records.size());
        assertEquals(Integer.valueOf(records.size()), meta.get("total"));
        assertTrue(guardedData.get("records") instanceof List);
    }

    @Test
    @SuppressWarnings("unchecked")
    void serverCardRecommendationsUseRegisteredConfigToolName() {
        List<Map<String, Object>> recommendations = McpServerCard.recommendedTools(new McpToolRegistry());

        assertFalse(recommendations.stream()
                .anyMatch(row -> "infra_config_center".equals(row.get("name"))));
        assertTrue(recommendations.stream()
                .anyMatch(row -> "infra_configs".equals(row.get("name"))));
        assertFalse(String.valueOf(McpResourceRegistry.templates()).contains("infra_config_center"));
    }
}

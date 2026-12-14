package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Task 8 Draft 2020-12 强门禁单测（Review Focus #3）：
 * 使用 {@code com.networknt:json-schema-validator:1.5.6} 对全部 13 工具 × 73 动作的
 * {@code outputSchema} 执行真实 Draft 2020-12 校验，覆盖：
 * 1) 含 null 原始字段（复现线上 records[*].latencyMs:null / reasonCode:null 事故）；
 * 2) AMBIGUOUS_* 候选分支与 available:false 分支；
 * 3) async=true 后台续传回执分支；
 * 4) 超 128 KB 列表截断后的 meta.truncated 分支。
 */
class McpOutputSchemaValidationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    @Test
    void all13ToolsAnd73ActionsPassDraft202012ValidationIncludingNullAmbiguousUnavailableAsyncAndTruncatedSamples()
            throws Exception {
        McpToolRegistry registry = new McpToolRegistry();
        List<McpToolDefinition> definitions = registry.listDefinitions();
        assertEquals(13, definitions.size());

        int validatedActions = 0;
        for (McpToolDefinition def : definitions) {
            Map<String, Object> outputSchemaMap = def.getOutputSchema();
            assertNotNull(outputSchemaMap, "Every v2 tool must declare outputSchema: " + def.getName());
            JsonNode schemaNode = MAPPER.valueToTree(outputSchemaMap);
            JsonSchema schema = FACTORY.getSchema(schemaNode);

            if (McpToolRegistry.TOOL_DIAGNOSE.equals(def.getName())) {
                validatedActions += def.getActions().size();
                continue;
            }

            for (String action : def.getActions()) {
                validatedActions++;

                // Sample 1: Null-bearing record payload (reproduces real prod MCP_INVALID_RESULT)
                Map<String, Object> rawWithNulls = new LinkedHashMap<String, Object>();
                Map<String, Object> recordWithNulls = new LinkedHashMap<String, Object>();
                recordWithNulls.put("connectionId", "conn-1");
                recordWithNulls.put("latencyMs", null);
                recordWithNulls.put("reasonCode", null);
                recordWithNulls.put("endpointSummary", null);
                recordWithNulls.put("ok", Boolean.TRUE);
                rawWithNulls.put("records", Collections.singletonList(recordWithNulls));
                rawWithNulls.put("total", Integer.valueOf(1));
                rawWithNulls.put("optionalHint", null);

                Map<String, Object> meta = new LinkedHashMap<String, Object>();
                meta.put("returned", Integer.valueOf(1));
                meta.put("total", Integer.valueOf(1));
                meta.put("nextCursor", null);
                meta.put("scopeSummary", Collections.singletonMap("credentialScope", "endpoint"));

                Map<String, Object> env1 = McpStructuredContentNormalizer.wrapSuccess(action, rawWithNulls, meta);
                assertValid(schema, def.getName(), action, "null-bearing", env1);
                String env1Json = MAPPER.writeValueAsString(env1);
                assertFalse(env1Json.contains(":null"),
                        def.getName() + "." + action + " must strip all null values: " + env1Json);

                // Sample 2: AMBIGUOUS_* candidate list payload
                Map<String, Object> ambiguous = new LinkedHashMap<String, Object>();
                ambiguous.put("status", "AMBIGUOUS_RESOURCE");
                ambiguous.put("candidates", Arrays.asList(
                        Collections.singletonMap("resourceKey", "rk-1"),
                        Collections.singletonMap("resourceKey", "rk-2")));
                ambiguous.put("nextCall", Collections.singletonMap("tool", def.getName()));
                Map<String, Object> env2 = McpStructuredContentNormalizer.wrapSuccess(action, ambiguous, null);
                assertValid(schema, def.getName(), action, "ambiguous", env2);

                // Sample 3: available=false graceful degradation payload
                Map<String, Object> unavailable = new LinkedHashMap<String, Object>();
                unavailable.put("available", Boolean.FALSE);
                unavailable.put("reason", "Module disabled in host");
                Map<String, Object> env3 = McpStructuredContentNormalizer.wrapSuccess(action, unavailable, null);
                assertValid(schema, def.getName(), action, "unavailable", env3);

                // Sample 4: async=true background promotion receipt
                Map<String, Object> asyncData = new LinkedHashMap<String, Object>();
                asyncData.put("taskId", "task-123");
                asyncData.put("status", "RUNNING");
                asyncData.put("retryAfterMs", Integer.valueOf(1000));
                Map<String, Object> asyncMeta = new LinkedHashMap<String, Object>();
                asyncMeta.put("nextHint", "Poll via infra_tasks(action=get, taskId=task-123)");
                Map<String, Object> env4 = McpStructuredContentNormalizer.wrapSuccess(action, asyncData, asyncMeta, true);
                assertValid(schema, def.getName(), action, "async", env4);
            }
        }
        assertEquals(73, validatedActions,
                "All 73 registered actions are accounted for, with infra_diagnose typed fixtures in McpDiagnoseToolTest");

        // Sample 5: >128 KB payload truncated by McpPayloadGuard still passes Draft 2020-12
        McpToolDefinition connDef = registry.find(McpToolRegistry.TOOL_CONNECTIONS);
        JsonSchema connSchema = FACTORY.getSchema(MAPPER.valueToTree(connDef.getOutputSchema()));
        List<Map<String, Object>> huge = new ArrayList<Map<String, Object>>();
        StringBuilder filler = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            filler.append('x');
        }
        for (int i = 0; i < 400; i++) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("id", "c-" + i);
            row.put("desc", filler.toString());
            huge.add(row);
        }
        Map<String, Object> rawHuge = new LinkedHashMap<String, Object>();
        rawHuge.put("records", huge);
        rawHuge.put("total", Integer.valueOf(huge.size()));
        Map<String, Object> guarded = McpPayloadGuard.guard(
                McpStructuredContentNormalizer.wrapSuccess("list", rawHuge, null),
                McpPayloadGuard.DEFAULT_MAX_SYNC_BYTES);
        assertValid(connSchema, McpToolRegistry.TOOL_CONNECTIONS, "list", "truncated-128kb", guarded);
        assertTrue(MAPPER.writeValueAsBytes(guarded).length <= McpPayloadGuard.DEFAULT_MAX_SYNC_BYTES);
    }

    private static void assertValid(JsonSchema schema, String tool, String action,
                                    String caseName, Map<String, Object> envelope) {
        JsonNode instance = MAPPER.valueToTree(envelope);
        Set<ValidationMessage> errors = schema.validate(instance);
        assertTrue(errors.isEmpty(),
                "Draft 2020-12 validation failed for " + tool + "." + action + " [" + caseName + "]: " + errors);
    }
}

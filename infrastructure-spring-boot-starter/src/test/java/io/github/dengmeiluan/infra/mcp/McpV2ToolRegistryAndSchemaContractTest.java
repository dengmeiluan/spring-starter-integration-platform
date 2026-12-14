package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpV2ToolRegistryAndSchemaContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonSchemaFactory SCHEMA_FACTORY =
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    @Test
    void registryExposes13SplitReadWriteToolsWithin32KbAndCleanMetadata() throws Exception {
        McpToolRegistry registry = new McpToolRegistry();
        List<McpToolDefinition> all = registry.all();
        assertEquals(13, all.size(), "MCP v2 must register exactly 13 clean read/write split tools");

        List<String> expectedReadOnly = Arrays.asList(
                "infra_session", "infra_search", "infra_diagnose", "infra_connections", "infra_resources",
                "infra_configs", "infra_topology", "infra_platform_links", "infra_admin_read");
        for (String name : expectedReadOnly) {
            McpToolDefinition def = registry.find(name);
            assertNotNull(def, "Missing read-only tool: " + name);
            assertTrue(def.isReadOnly(), name + " must be readOnly");
            @SuppressWarnings("unchecked")
            Map<String, Object> ann = (Map<String, Object>) def.toDescriptor().get("annotations");
            assertEquals(Boolean.TRUE, ann.get("readOnlyHint"), name);
            assertEquals(Boolean.FALSE, ann.get("destructiveHint"), name);
            assertEquals(Boolean.TRUE, ann.get("idempotentHint"), name);
            assertEquals(Boolean.FALSE, ann.get("openWorldHint"), name);
        }

        List<String> expectedWrite = Arrays.asList(
                "infra_config_write", "infra_ops_write", "infra_admin_write");
        for (String name : expectedWrite) {
            McpToolDefinition def = registry.find(name);
            assertNotNull(def, "Missing write tool: " + name);
            assertFalse(def.isReadOnly(), name + " must be write");
            assertTrue(def.isWriteOnly(), name + " must be writeOnly so read-only keys never see it");
        }

        assertNotNull(registry.find("infra_tasks"), "infra_tasks tool must exist");
        assertTrue(registry.find("infra_topology").getActions().contains("app-dependencies"));
        assertTrue(registry.find("infra_resources").getActions().contains("database-schema-diff"));

        // Verify total ADMIN tools/list size <= 32 KB and zero internal changelog noise
        List<Map<String, Object>> descriptors = new ArrayList<Map<String, Object>>();
        int totalActions = 0;
        for (McpToolDefinition def : all) {
            descriptors.add(def.toDescriptor());
            totalActions += def.getActions().size();
        }
        // 2(session)+1(search)+3(diagnose)+10(connections)+21(resources)+14(configs)+2(topology)+2(platform_links)+3(tasks)+3(config_write)+6(ops_write)+4(admin_read)+2(admin_write) = 73
        assertEquals(73, totalActions, "Must cover all 65 existing capabilities + 5 AI/task actions + 3 diagnosis targets");

        String json = MAPPER.writeValueAsString(Collections.singletonMap("tools", descriptors));
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(bytes <= 32_768, "ADMIN tools/list must be <= 32 KB, actual=" + bytes);
        assertFalse(json.contains("2026-"), "tools/list must not leak internal changelog dates");
        assertFalse(json.contains("波9"), "tools/list must not leak internal wave jargon");
        assertFalse(json.contains("波10"), "tools/list must not leak internal wave jargon");

        // Validate every tool's outputSchema compiles and passes Draft 2020-12 against normalized null-bearing payload
        for (McpToolDefinition def : all) {
            assertEquals(McpSchemaContracts.DRAFT_2020_12, def.getInputSchema().get("$schema"),
                    def.getName() + " inputSchema must identify Draft 2020-12");
            assertEquals(McpSchemaContracts.DRAFT_2020_12, def.getOutputSchema().get("$schema"),
                    def.getName() + " outputSchema must identify Draft 2020-12");
            JsonNode schemaNode = MAPPER.valueToTree(def.getOutputSchema());
            JsonSchema schema = SCHEMA_FACTORY.getSchema(schemaNode);

            if (McpToolRegistry.TOOL_DIAGNOSE.equals(def.getName())) {
                assertEquals(Boolean.FALSE, def.getInputSchema().get("additionalProperties"));
                assertEquals(Boolean.FALSE, def.getOutputSchema().get("additionalProperties"));
                continue;
            }

            Map<String, Object> rawData = new LinkedHashMap<String, Object>();
            rawData.put("sample", "ok");
            rawData.put("latencyMs", null);
            rawData.put("reasonCode", null);
            Map<String, Object> meta = new LinkedHashMap<String, Object>();
            meta.put("truncated", Boolean.FALSE);
            meta.put("returned", Integer.valueOf(1));
            meta.put("nextCursor", null);

            String firstAction = def.getActions().iterator().next();
            Map<String, Object> normalized = McpStructuredContentNormalizer.wrapSuccess(firstAction, rawData, meta);
            JsonNode payloadNode = MAPPER.valueToTree(normalized);
            Set<ValidationMessage> errors = schema.validate(payloadNode);
            assertTrue(errors.isEmpty(),
                    "Draft 2020-12 outputSchema validation failed for " + def.getName() + ": " + errors);
        }
    }

    @Test
    void argumentValidatorToleratesSingleStringCommaSeparatedCaseInsensitiveEnumAndAliases() {
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("environments", "qa");
        assertEquals(Collections.singletonList("qa"), McpArgumentValidator.strings(args, "environments"));

        args.put("environments", "qa, uat");
        assertEquals(Arrays.asList("qa", "uat"), McpArgumentValidator.strings(args, "environments"));

        args.put("productType", "mysql");
        assertEquals("MYSQL", McpArgumentValidator.enumValue(args, "productType",
                Arrays.asList("MYSQL", "POSTGRESQL", "REDIS")));

        args.put("productType", "ORACLE_BAD");
        McpArgumentValidator.InvalidArgumentException ex = assertThrows(
                McpArgumentValidator.InvalidArgumentException.class,
                () -> McpArgumentValidator.enumValue(args, "productType",
                        Arrays.asList("MYSQL", "POSTGRESQL", "REDIS")));
        assertEquals(Arrays.asList("MYSQL", "POSTGRESQL", "REDIS"), ex.getValidValues());

        Map<String, Object> qArgs = Collections.<String, Object>singletonMap("q", "orders");
        assertEquals("orders", McpArgumentValidator.keyword(qArgs));

        assertEquals(20, McpArgumentValidator.pageSize(Collections.<String, Object>emptyMap()));
        assertEquals(100, McpArgumentValidator.pageSize(Collections.<String, Object>singletonMap("pageSize", 500)));
    }

    @Test
    void payloadGuardCapsOversizedListPayloadsAt128KbWithStructuredTruncationMeta() throws Exception {
        List<Map<String, Object>> bigRecords = new ArrayList<Map<String, Object>>();
        StringBuilder filler = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            filler.append('x');
        }
        String blob = filler.toString();
        for (int i = 0; i < 400; i++) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("id", "conn-" + i);
            row.put("payload", blob);
            bigRecords.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("records", bigRecords);
        data.put("total", Integer.valueOf(400));

        Map<String, Object> envelope = McpStructuredContentNormalizer.wrapSuccess("list", data, null);
        Map<String, Object> guarded = McpPayloadGuard.guard(envelope, McpPayloadGuard.DEFAULT_MAX_SYNC_BYTES);
        int sizeBytes = MAPPER.writeValueAsBytes(guarded).length;
        assertTrue(sizeBytes <= McpPayloadGuard.DEFAULT_MAX_SYNC_BYTES,
                "Guarded payload must be <= 128 KB, actual=" + sizeBytes);
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) guarded.get("meta");
        assertNotNull(meta);
        assertEquals(Boolean.TRUE, meta.get("truncated"));
        assertTrue(((Number) meta.get("returned")).intValue() < 400);
        assertEquals(400, ((Number) meta.get("total")).intValue());
        assertNotNull(meta.get("nextHint"));
    }

    @Test
    void diagnoseSchemasAreStrictDraft202012AndKeepCustomHostEnvironmentsValid() throws Exception {
        McpToolDefinition diagnose = new McpToolRegistry().find(McpToolRegistry.TOOL_DIAGNOSE);
        JsonSchema inputSchema = SCHEMA_FACTORY.getSchema(MAPPER.valueToTree(diagnose.getInputSchema()));

        assertTrue(inputSchema.validate(MAPPER.readTree(
                "{\"action\":\"service\",\"serviceId\":\"order-api\","
                        + "\"environment\":\"pre-release\",\"depth\":\"deep\"}")).isEmpty());
        assertFalse(inputSchema.validate(MAPPER.readTree(
                "{\"action\":\"service\",\"environment\":\"qa\"}")).isEmpty(),
                "service action must require serviceId");
        assertFalse(inputSchema.validate(MAPPER.readTree(
                "{\"action\":\"resource\",\"resourceKey\":\"rk-1\",\"unexpected\":true}")).isEmpty(),
                "diagnosis input must reject unknown fields");
        assertFalse(inputSchema.validate(MAPPER.readTree(
                "{\"action\":\"connection\",\"connectionId\":\"c-1\",\"depth\":\"detailed\"}")).isEmpty(),
                "depth must use the supported values");

        JsonNode output = MAPPER.valueToTree(diagnose.getOutputSchema());
        JsonSchema outputSchema = SCHEMA_FACTORY.getSchema(output);
        assertEquals(McpSchemaContracts.DRAFT_2020_12, output.get("$schema").asText());
        assertFalse(outputSchema.validate(MAPPER.readTree(
                "{\"action\":\"service\",\"ok\":true,\"data\":{},\"extra\":true}")).isEmpty(),
                "diagnosis envelope must reject unknown fields");
    }

    @Test
    void promptRegistryNeverEmitsIllegalChinesePlaceholderIntoProductTypesFilter() {
        Map<String, Object> prompt = McpPromptRegistry.get(
                McpPromptRegistry.WHERE_AVAILABLE, Collections.<String, Object>emptyMap());
        assertNotNull(prompt);
        String text = String.valueOf(prompt);
        assertFalse(text.contains("productTypes=[（不限产品类型）]"),
                "Prompt must not instruct AI to pass illegal Chinese placeholder into productTypes");
        assertFalse(text.contains("infra_config_center"),
                "Prompts must reference MCP v2 tool name infra_configs");
    }
}

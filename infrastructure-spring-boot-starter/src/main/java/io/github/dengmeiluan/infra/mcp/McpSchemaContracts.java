package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.module.jackson.JacksonModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationOption;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared Draft 2020-12 generation and runtime validation for the MCP tool contracts. */
public final class McpSchemaContracts {

    public static final String DRAFT_2020_12 = "https://json-schema.org/draft/2020-12/schema";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);
    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(
            SpecVersion.VersionFlag.V202012);
    private static final SchemaGenerator GENERATOR = new SchemaGenerator(new SchemaGeneratorConfigBuilder(
            MAPPER, SchemaVersion.DRAFT_2020_12, OptionPreset.PLAIN_JSON)
            .with(new JacksonModule())
            .with(new JakartaValidationModule(
                    JakartaValidationOption.NOT_NULLABLE_FIELD_IS_REQUIRED,
                    JakartaValidationOption.NOT_NULLABLE_METHOD_IS_REQUIRED))
            .with(Option.SCHEMA_VERSION_INDICATOR,
                    Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT,
                    Option.INLINE_ALL_SCHEMAS)
            .build());

    private McpSchemaContracts() {
    }

    public static Map<String, Object> diagnoseInputSchema(Class<?> requestType) {
        Map<String, Object> schema = objectMap(GENERATOR.generateSchema(requestType));
        schema.put("$schema", DRAFT_2020_12);
        schema.put("additionalProperties", Boolean.FALSE);
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        properties.put("depth", enumSchema("summary", "standard", "deep"));
        properties.put("environment", stringSchema());
        return schema;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> diagnoseOutputSchema(Class<?> dataType) {
        Map<String, Object> dataSchema = objectMap(GENERATOR.generateSchema(dataType));
        dataSchema.remove("$schema");
        Object dataPropsObj = dataSchema.get("properties");
        if (dataPropsObj instanceof Map) {
            Map<String, Object> dataProps = (Map<String, Object>) dataPropsObj;
            Object nextCallObj = dataProps.get("nextCall");
            if (nextCallObj instanceof Map) {
                Object nextCallPropsObj = ((Map<String, Object>) nextCallObj).get("properties");
                if (nextCallPropsObj instanceof Map) {
                    Object argsObj = ((Map<String, Object>) nextCallPropsObj).get("arguments");
                    if (argsObj instanceof Map) {
                        ((Map<String, Object>) argsObj).put("additionalProperties", Boolean.TRUE);
                    }
                }
            }
            for (String openListField : Arrays.asList("candidates", "hypotheses", "nextCalls")) {
                Object listSchemaObj = dataProps.get(openListField);
                if (listSchemaObj instanceof Map) {
                    Object itemsObj = ((Map<String, Object>) listSchemaObj).get("items");
                    if (itemsObj instanceof Map) {
                        ((Map<String, Object>) itemsObj).put("additionalProperties", Boolean.TRUE);
                    }
                }
            }
        }

        Map<String, Object> openDataSchema = new LinkedHashMap<String, Object>();
        openDataSchema.put("type", "object");
        openDataSchema.put("additionalProperties", Boolean.TRUE);

        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("action", stringSchema());
        properties.put("ok", booleanSchema());
        properties.put("async", booleanSchema());
        properties.put("data", openDataSchema);
        properties.put("meta", metadataSchema());

        // Strict Draft 2020-12 without oneOf: async=true task receipts carry {taskId,status,...},
        // while synchronous diagnose responses must satisfy the full typed dataSchema.
        Map<String, Object> asyncCondition = new LinkedHashMap<String, Object>();
        asyncCondition.put("properties", java.util.Collections.<String, Object>singletonMap(
                "async", java.util.Collections.<String, Object>singletonMap("const", Boolean.TRUE)));
        asyncCondition.put("required", java.util.Collections.singletonList("async"));

        Map<String, Object> asyncThen = new LinkedHashMap<String, Object>();
        asyncThen.put("properties", java.util.Collections.<String, Object>singletonMap("data", openDataSchema));

        Map<String, Object> syncElse = new LinkedHashMap<String, Object>();
        syncElse.put("properties", java.util.Collections.<String, Object>singletonMap("data", dataSchema));

        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("$schema", DRAFT_2020_12);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", Arrays.asList("action", "ok", "data"));
        schema.put("additionalProperties", Boolean.FALSE);
        Map<String, Object> successSchema = new LinkedHashMap<String, Object>();
        successSchema.put("if", asyncCondition);
        successSchema.put("then", asyncThen);
        successSchema.put("else", syncElse);

        Map<String, Object> errorCondition = new LinkedHashMap<String, Object>();
        errorCondition.put("properties", java.util.Collections.<String, Object>singletonMap(
                "ok", java.util.Collections.<String, Object>singletonMap("const", Boolean.FALSE)));
        errorCondition.put("required", java.util.Collections.singletonList("ok"));
        Map<String, Object> errorThen = new LinkedHashMap<String, Object>();
        errorThen.put("properties", java.util.Collections.<String, Object>singletonMap("data", openDataSchema));

        schema.put("if", errorCondition);
        schema.put("then", errorThen);
        schema.put("else", successSchema);
        return schema;
    }

    public static JsonSchema compile(Map<String, Object> schema) {
        return FACTORY.getSchema(jsonNode(schema));
    }

    public static JsonNode jsonNode(Object value) {
        return MAPPER.valueToTree(value);
    }

    private static Map<String, Object> objectMap(JsonNode node) {
        return MAPPER.convertValue(node, MAPPER.getTypeFactory().constructMapType(
                LinkedHashMap.class, String.class, Object.class));
    }

    private static Map<String, Object> enumSchema(String... values) {
        Map<String, Object> schema = stringSchema();
        schema.put("enum", Arrays.asList(values));
        return schema;
    }

    private static Map<String, Object> stringSchema() {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "string");
        return schema;
    }

    private static Map<String, Object> booleanSchema() {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "boolean");
        return schema;
    }

    private static Map<String, Object> metadataSchema() {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("additionalProperties", Boolean.TRUE);
        return schema;
    }
}

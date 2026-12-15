package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.action.McpDiagnoseRequest;
import io.github.dengmeiluan.infra.mcp.action.McpDiagnoseResponse;
import com.networknt.schema.JsonSchema;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * AI-Native MCP v3.5 工具注册表：13 个严格读写分离工具（共 76 动作）。
 *
 * <p>核心设计原则：
 * <ul>
 *   <li>读写彻底拆离：8 个只读工具全部标 {@code readOnlyHint=true, destructiveHint=false, idempotentHint=true}；</li>
 *   <li>权限自裁：只读 Key 的 {@code tools/list} 完全不暴露 3 个写工具，非 ADMIN 完全不暴露 2 个管理工具；</li>
 *   <li>工具列表上限 32 KB，零内部日期/波次日志；</li>
 *   <li>严格 Draft 2020-12 {@code outputSchema}：统一信封 + 递归剥离 null，彻底消灭 {@code MCP_INVALID_RESULT}。</li>
 * </ul>
 */
public class McpToolRegistry {

    public static final String TOOL_SESSION = "infra_session";
    public static final String TOOL_SEARCH = "infra_search";
    public static final String TOOL_DIAGNOSE = "infra_diagnose";
    public static final String TOOL_CONNECTIONS = "infra_connections";
    public static final String TOOL_RESOURCES = "infra_resources";
    public static final String TOOL_CONFIGS = "infra_configs";
    public static final String TOOL_TOPOLOGY = "infra_topology";
    public static final String TOOL_PLATFORM_LINKS = "infra_platform_links";
    public static final String TOOL_TASKS = "infra_tasks";
    public static final String TOOL_CONFIG_WRITE = "infra_config_write";
    public static final String TOOL_OPS_WRITE = "infra_ops_write";
    public static final String TOOL_ADMIN_READ = "infra_admin_read";
    public static final String TOOL_ADMIN_WRITE = "infra_admin_write";

    private static final List<String> PRODUCT_TYPES = Arrays.asList(
            "MYSQL", "POSTGRESQL", "ORACLE", "SQLSERVER", "CLICKHOUSE",
            "REDIS", "MONGODB", "ELASTICSEARCH", "KAFKA", "ROCKETMQ", "RABBITMQ", "MILVUS", "NACOS");
    private static final List<String> ENVIRONMENTS = Arrays.asList("dev", "qa", "uat", "prod");
    private static final List<String> HEALTH_STATES = Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN");
    private static final List<String> RESOURCE_TYPES = Arrays.asList(
            "DATABASE", "TABLE", "TOPIC", "CONSUMER_GROUP", "QUEUE", "INDEX", "ALIAS", "DATA_STREAM", "COLLECTION");
    private static final List<String> CATEGORIES = Arrays.asList("DATABASE", "CACHE", "MQ", "SEARCH", "VECTOR", "OTHER");

    private final Map<String, McpToolDefinition> tools = new LinkedHashMap<String, McpToolDefinition>();
    private final Map<String, JsonSchema> outputSchemas = new LinkedHashMap<String, JsonSchema>();

    public McpToolRegistry() {
        registerReadOnly(TOOL_SESSION,
                "Inspect current MCP key identity, granted permissions, scope boundaries, or query unified security audit.",
                Arrays.asList("session", "security-audit"),
                sessionProperties(),
                envelopeOutputSchema("Session identity or security audit records"));

        registerReadOnly(TOOL_SEARCH,
                "Unified PG BM25 search across connections, resources, configs, platform links, sources, and MCP keys.",
                Collections.singletonList("search"),
                searchProperties(),
                envelopeOutputSchema("Grouped unified search hits"));

        Map<String, Object> diagnoseProperties = diagnoseInputProperties();
        registerReadOnlyWithSchema(TOOL_DIAGNOSE,
                "One-call, permission-filtered, read-only diagnosis hub: service/resource/connection (with natural-name resolution), triage, env-diff, and blast-radius.",
                Arrays.asList("service", "resource", "connection", "triage", "env-diff", "blast-radius"),
                diagnoseProperties,
                McpSchemaContracts.diagnoseOutputSchema(McpDiagnoseResponse.Data.class));

        registerReadOnly(TOOL_CONNECTIONS,
                "Read-only connection directory: list/instances/get/related/verify/census/verification-history/redis-key-probe/cloud-api/dbx-config.",
                Arrays.asList("list", "instances", "get", "related", "verify", "census",
                        "verification-history", "redis-key-probe", "cloud-api", "dbx-config"),
                connectionsProperties(),
                envelopeOutputSchema("Masked connection records, census, or probe results"));

        registerReadOnly(TOOL_RESOURCES,
                "Read-only resource catalog & diagnostics: search/get/hosting/sources/refresh-policy/table-metadata/table-inspect/database-inspect/database-schema-diff/table-schema-diff/topic-health/topic-config/consumer-group-inspect/consumer-group-detail/index-inspect/index-mapping/detail-panels/cloud-detail/verify/live-search/console-link.",
                Arrays.asList("search", "get", "hosting", "sources", "refresh-policy",
                        "table-metadata", "table-inspect", "database-inspect", "database-schema-diff",
                        "table-schema-diff", "topic-health", "topic-config", "consumer-group-inspect",
                        "consumer-group-detail", "index-inspect", "index-mapping", "detail-panels",
                        "cloud-detail", "verify", "live-search", "console-link"),
                resourcesProperties(),
                envelopeOutputSchema("Resource search results, metadata, or live diagnostic reports"));

        registerReadOnly(TOOL_CONFIGS,
                "Read-only Nacos config center & PG BM25 snapshot search: list-namespaces/list-groups/list-configs/get-config/get-configs/diff/diff-group/search-content/namespace-drift/list-history/get-history/list-listeners/publish-audit/referencing-resources. Supports environment auto-resolution.",
                Arrays.asList("list-namespaces", "list-groups", "list-configs", "get-config",
                        "get-configs", "diff", "diff-group", "search-content", "namespace-drift",
                        "list-history", "get-history", "list-listeners", "publish-audit", "referencing-resources"),
                configsProperties(),
                envelopeOutputSchema("Config metadata, masked content, diff, drift, or content search hits"));

        registerReadOnly(TOOL_TOPOLOGY,
                "1-call PG dependency graph: app-dependencies (app -> configs -> connections -> resources) and connection-impact (connection -> configs/apps/resources).",
                Arrays.asList("app-dependencies", "connection-impact"),
                topologyProperties(),
                envelopeOutputSchema("App dependency topology or reverse connection impact"));

        registerReadOnly(TOOL_PLATFORM_LINKS,
                "Read-only internal platform links directory (list/get; secrets never returned).",
                Arrays.asList("list", "get"),
                platformLinksReadProperties(),
                envelopeOutputSchema("Platform link records without plaintext secrets"));

        registerTaskTool(TOOL_TASKS,
                "Poll, list, or cancel asynchronous long-running MCP tasks returned with async=true.",
                Arrays.asList("get", "list", "cancel"),
                tasksProperties(),
                envelopeOutputSchema("Async task state, progress, or final result"));

        registerWriteOnly(TOOL_CONFIG_WRITE,
                "Write Nacos configs (publish-config/delete-config/rollback-config). Requires allowWrite, infra:config:write, CAS MD5, confirm=true. Prod & public namespaces strictly forbidden.",
                Arrays.asList("publish-config", "delete-config", "rollback-config"),
                configWriteProperties(),
                envelopeOutputSchema("Config mutation receipt"),
                false);

        registerWriteOnly(TOOL_OPS_WRITE,
                "Non-prod operational writes: connection-refresh, resource-refresh-single, resource-refresh-stale, platform-link-create/update/delete. Requires allowWrite and confirm=true. Prod strictly forbidden.",
                Arrays.asList("connection-refresh", "resource-refresh-single", "resource-refresh-stale",
                        "platform-link-create", "platform-link-update", "platform-link-delete"),
                opsWriteProperties(),
                envelopeOutputSchema("Operational write receipt"),
                false);

        registerAdminReadOnly(TOOL_ADMIN_READ,
                "ADMIN read-only MCP governance: calls, call-stats, keys-list, keys-get.",
                Arrays.asList("calls", "call-stats", "keys-list", "keys-get"),
                adminReadProperties(),
                envelopeOutputSchema("MCP call audit rows, stats, or redacted key ledger"));

        registerWriteOnly(TOOL_ADMIN_WRITE,
                "ADMIN key lifecycle mutations: keys-rotate, keys-revoke. Requires ADMIN + allowWrite + confirm=true.",
                Arrays.asList("keys-rotate", "keys-revoke"),
                adminWriteProperties(),
                envelopeOutputSchema("Key rotation or revocation receipt"),
                true);

        for (McpToolDefinition definition : tools.values()) {
            outputSchemas.put(definition.getName(), McpSchemaContracts.compile(definition.getOutputSchema()));
            McpSchemaContracts.compile(definition.getInputSchema());
        }
    }

    private void registerReadOnly(String name, String description, List<String> actions,
                                  Map<String, Object> extraProps, Map<String, Object> outputSchema) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                true, false, true, false, inputSchema(actions, extraProps), outputSchema, false));
    }

    private void registerReadOnlyWithSchema(String name, String description, List<String> actions,
                                            Map<String, Object> inputSchema, Map<String, Object> outputSchema) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                true, false, true, false, inputSchema, outputSchema, false));
    }

    private void registerTaskTool(String name, String description, List<String> actions,
                                  Map<String, Object> extraProps, Map<String, Object> outputSchema) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                false, false, true, false, inputSchema(actions, extraProps), outputSchema, false));
    }

    private void registerAdminReadOnly(String name, String description, List<String> actions,
                                       Map<String, Object> extraProps, Map<String, Object> outputSchema) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                true, false, true, false, inputSchema(actions, extraProps), outputSchema, true));
    }

    private void registerWriteOnly(String name, String description, List<String> actions,
                                   Map<String, Object> extraProps, Map<String, Object> outputSchema,
                                   boolean adminOnly) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                false, true, false, false, inputSchema(actions, extraProps), outputSchema, adminOnly));
    }

    /** 按调用主体权限、allowWrite 总闸、ADMIN 角色与工具白名单精确裁剪可见工具。 */
    public List<Map<String, Object>> descriptorsVisibleTo(McpPrincipal principal) {
        List<Map<String, Object>> visible = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition def : tools.values()) {
            if (!visibleTo(def, principal)) {
                continue;
            }
            if (principal != null && !principal.getAllowedTools().isEmpty()
                    && !principal.allowsTool(def.getName())) {
                continue;
            }
            visible.add(def.toDescriptor());
        }
        return visible;
    }

    public static boolean visibleTo(McpToolDefinition def, McpPrincipal principal) {
        if (TOOL_DIAGNOSE.equals(def.getName())
                && (principal == null
                || (!principal.hasPermission("infra:connection:view")
                && !principal.hasPermission("infra:config:view")
                && !principal.hasPermission("infra:resource-locator:view")))) {
            return false;
        }
        if (def.isAdminOnly()) {
            if (principal == null || McpKeyRole.of(principal.getPermissions()) != McpKeyRole.ADMIN) {
                return false;
            }
        }
        if (def.isWriteOnly()) {
            if (principal == null || !principal.isAllowWrite()) {
                return false;
            }
            if (TOOL_CONFIG_WRITE.equals(def.getName())
                    && !principal.hasPermission("infra:config:write")) {
                return false;
            }
        }
        if (principal != null && !principal.getPermissions().isEmpty()) {
            String n = def.getName();
            if (TOOL_CONNECTIONS.equals(n) && !principal.hasPermission("infra:connection:view")) {
                return false;
            }
            if (TOOL_RESOURCES.equals(n) && !principal.hasPermission("infra:resource-locator:view")) {
                return false;
            }
            if (TOOL_CONFIGS.equals(n) && !principal.hasPermission("infra:config:view")) {
                return false;
            }
            if (TOOL_TOPOLOGY.equals(n)
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:config:view")) {
                return false;
            }
            if (TOOL_PLATFORM_LINKS.equals(n)
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:resource-locator:view")) {
                return false;
            }
            if (TOOL_SEARCH.equals(n)
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:config:view")
                    && !principal.hasPermission("infra:resource-locator:view")) {
                return false;
            }
        }
        return true;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> descriptors = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition def : tools.values()) {
            descriptors.add(def.toDescriptor());
        }
        return descriptors;
    }

    public List<McpToolDefinition> all() {
        return listDefinitions();
    }

    public List<McpToolDefinition> listDefinitions() {
        return Collections.unmodifiableList(new ArrayList<McpToolDefinition>(tools.values()));
    }

    public McpToolDefinition find(String name) {
        return tools.get(name);
    }

    /** Checks a normalized tools/call response against the registered Draft 2020-12 contract. */
    public void validateOutput(String name, Object structuredEnvelope) {
        JsonSchema schema = outputSchemas.get(name);
        if (schema == null) {
            throw McpException.internal("registered output schema is unavailable");
        }
        java.util.Set<com.networknt.schema.ValidationMessage> errors =
                schema.validate(McpSchemaContracts.jsonNode(structuredEnvelope));
        if (!errors.isEmpty()) {
            throw McpException.internal("tool output does not match its registered schema");
        }
    }

    // ───────────────────────── Compact Input Schemas ─────────────────────────

    private static Map<String, Object> inputSchema(List<String> actions, Map<String, Object> extraProps) {
        Map<String, Object> props = new LinkedHashMap<String, Object>();
        props.put("action", enumProp("Action name", actions));
        if (extraProps != null) {
            props.putAll(extraProps);
        }
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("$schema", McpSchemaContracts.DRAFT_2020_12);
        schema.put("properties", props);
        schema.put("required", Collections.singletonList("action"));
        schema.put("additionalProperties", Boolean.FALSE);
        return schema;
    }

    private static Map<String, Object> diagnoseInputProperties() {
        Map<String, Object> generated = McpSchemaContracts.diagnoseInputSchema(McpDiagnoseRequest.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) generated.get("properties");
        properties.put("action", enumProp("Diagnosis target", Arrays.asList(
                "service", "resource", "connection", "triage", "env-diff", "blast-radius")));
        generated.put("required", Collections.singletonList("action"));
        List<Map<String, Object>> requirements = new ArrayList<Map<String, Object>>();
        requirements.add(actionRequirementAnyOf("service", "serviceId", "target", "name"));
        requirements.add(actionRequirementAnyOf("resource", "resourceKey", "target", "name"));
        requirements.add(actionRequirementAnyOf("connection", "connectionId", "target", "host"));
        requirements.add(actionRequirementAnyOf("triage", "query", "clue", "target"));
        requirements.add(actionRequirementAnyOf("env-diff", "target", "serviceId", "resourceKey", "connectionId"));
        requirements.add(actionRequirementAnyOf("blast-radius", "target", "connectionId", "resourceKey", "serviceId"));
        generated.put("allOf", requirements);
        return generated;
    }

    private static Map<String, Object> actionRequirementAnyOf(String action, String... arguments) {
        Map<String, Object> condition = new LinkedHashMap<String, Object>();
        condition.put("properties", Collections.<String, Object>singletonMap(
                "action", Collections.<String, Object>singletonMap("const", action)));
        condition.put("required", Collections.singletonList("action"));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        if (arguments.length == 1) {
            result.put("required", Collections.singletonList(arguments[0]));
        } else {
            List<Map<String, Object>> anyOf = new ArrayList<Map<String, Object>>(arguments.length);
            for (String argument : arguments) {
                anyOf.add(Collections.<String, Object>singletonMap("required", Collections.singletonList(argument)));
            }
            result.put("anyOf", anyOf);
        }
        Map<String, Object> branch = new LinkedHashMap<String, Object>();
        branch.put("if", condition);
        branch.put("then", result);
        return branch;
    }

    private static Map<String, Object> sessionProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("channel", enumProp("Channel", Arrays.asList("UI", "MCP", "WS", "SYSTEM")));
        p.put("domain", typeOnly("string"));
        p.put("outcome", enumProp("Outcome", Arrays.asList("SUCCESS", "DENIED", "FAILED")));
        p.put("riskLevel", enumProp("Risk", Arrays.asList("LOW", "MEDIUM", "HIGH", "CRITICAL")));
        p.put("environment", enumProp("Env", ENVIRONMENTS));
        p.put("actor", typeOnly("string"));
        p.put("guardOnly", typeOnly("boolean"));
        p.put("keyword", typeOnly("string"));
        p.put("query", typeOnly("string"));
        p.put("limit", typeOnly("integer"));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> searchProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", typeOnly("string"));
        p.put("query", strProp("Search query (aliases: keyword, q)"));
        p.put("environments", enumArrayProp("Envs", ENVIRONMENTS));
        p.put("namespaces", strArrayProp("Namespaces"));
        p.put("types", enumArrayProp("Types",
                Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK", "CONFIG", "MCP_KEY")));
        p.put("limit", intProp("1..20"));
        p.put("offset", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> connectionsProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("connectionId", typeOnly("string"));
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", typeOnly("string"));
        p.put("query", strProp("Search query (aliases: keyword, q)"));
        p.put("environments", enumArrayProp("Envs", ENVIRONMENTS));
        p.put("productTypes", enumArrayProp("Products", PRODUCT_TYPES));
        p.put("categories", enumArrayProp("Categories", CATEGORIES));
        p.put("healthStates", enumArrayProp("Health", HEALTH_STATES));
        p.put("healthState", typeOnly("string"));
        p.put("compact", boolProp("Compact projection (def false; set true to keep key troubleshooting fields)"));
        p.put("fields", strArrayProp("Field projection whitelist"));
        p.put("cursor", typeOnly("string"));
        p.put("sortBy", typeOnly("string"));
        p.put("sortOrder", enumProp("Order", Arrays.asList("asc", "desc")));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        p.put("limit", typeOnly("integer"));
        p.put("offset", typeOnly("integer"));
        p.put("maxConnections", intProp("Full census max (def 500)"));
        p.put("detail", enumProp("Census detail", Arrays.asList("summary", "full")));
        p.put("onlyStale", typeOnly("boolean"));
        p.put("freshnessWindowSeconds", typeOnly("integer"));
        p.put("key", strProp("Redis key"));
        p.put("db", typeOnly("integer"));
        p.put("provider", enumProp("Cloud provider", Arrays.asList("ALIYUN", "TENCENT")));
        p.put("environment", enumProp("Env", ENVIRONMENTS));
        p.put("regionId", typeOnly("string"));
        p.put("region", typeOnly("string"));
        p.put("instanceId", typeOnly("string"));
        p.put("operation", strProp("Cloud op (queues/topics/groups)"));
        p.put("product", strProp("Cloud product"));
        p.put("virtualHost", typeOnly("string"));
        p.put("topic", typeOnly("string"));
        p.put("groupId", typeOnly("string"));
        p.put("workspace", typeOnly("string"));
        p.put("namespace", typeOnly("string"));
        p.put("deploymentId", typeOnly("string"));
        p.put("jobId", typeOnly("string"));
        p.put("exportToken", strProp("Prod export token"));
        p.put("encryptForKeyId", typeOnly("string"));
        return p;
    }

    private static Map<String, Object> resourcesProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("resourceKey", typeOnly("string"));
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", typeOnly("string"));
        p.put("query", strProp("Search query (aliases: keyword, q)"));
        p.put("matchMode", typeOnly("string"));
        p.put("parentPath", typeOnly("string"));
        p.put("tableName", typeOnly("string"));
        p.put("databaseName", typeOnly("string"));
        p.put("topicName", typeOnly("string"));
        p.put("topic", typeOnly("string"));
        p.put("groupId", typeOnly("string"));
        p.put("indexName", typeOnly("string"));
        p.put("collectionName", typeOnly("string"));
        p.put("environments", enumArrayProp("Envs", ENVIRONMENTS));
        p.put("environment", enumProp("Env", ENVIRONMENTS));
        p.put("leftEnvironment", enumProp("Left env", ENVIRONMENTS));
        p.put("rightEnvironment", enumProp("Right env", ENVIRONMENTS));
        p.put("leftVariantId", typeOnly("string"));
        p.put("rightVariantId", typeOnly("string"));
        p.put("productTypes", enumArrayProp("Products", PRODUCT_TYPES));
        p.put("productType", enumProp("Product", PRODUCT_TYPES));
        p.put("resourceTypes", enumArrayProp("Types", RESOURCE_TYPES));
        p.put("resourceType", enumProp("Type", RESOURCE_TYPES));
        p.put("structureStatuses", strArrayProp("Structure statuses"));
        p.put("locationHealth", enumArrayProp("Health", HEALTH_STATES));
        p.put("database", typeOnly("string"));
        p.put("sourceId", typeOnly("string"));
        p.put("structureVariantId", typeOnly("string"));
        p.put("scope", enumProp("Verify scope", Arrays.asList("RESOURCE_ONLY", "ALL_LOCATIONS")));
        p.put("pageType", enumProp("Page type",
                Arrays.asList("INSTANCE", "TOPIC", "CONSUMER_GROUP", "INDEX", "ALIAS", "DATA_STREAM")));
        p.put("provider", enumProp("Cloud provider", Arrays.asList("ALIYUN", "TENCENT")));
        p.put("cloudOperation", typeOnly("string"));
        p.put("operation", strProp("Cloud op (queues/consumers for QUEUE, topics/groups)"));
        p.put("product", strProp("Cloud product (AMQP/TRABBIT/KAFKA/ROCKETMQ)"));
        p.put("includeDdl", boolProp("Include DDL (def false)"));
        p.put("includeClients", boolProp("Include client IPs (def true)"));
        p.put("compact", boolProp("Compact projection (def false; set true to keep key troubleshooting fields)"));
        p.put("fields", strArrayProp("Field projection whitelist"));
        p.put("refresh", typeOnly("boolean"));
        p.put("cursor", typeOnly("string"));
        p.put("sortBy", typeOnly("string"));
        p.put("sortOrder", enumProp("Order", Arrays.asList("asc", "desc")));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> configsProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("namespaceId", strProp("Namespace ID (optional with environment)"));
        p.put("environment", enumProp("Auto-resolve namespace", ENVIRONMENTS));
        p.put("group", typeOnly("string"));
        p.put("dataId", typeOnly("string"));
        p.put("dataIds", strArrayProp("Batch Data IDs (1..10)"));
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", typeOnly("string"));
        p.put("query", strProp("Search query (aliases: keyword, q)"));
        p.put("nid", typeOnly("integer"));
        p.put("leftNamespaceId", typeOnly("string"));
        p.put("rightNamespaceId", typeOnly("string"));
        p.put("leftEnvironment", enumProp("Left env", ENVIRONMENTS));
        p.put("rightEnvironment", enumProp("Right env", ENVIRONMENTS));
        p.put("leftGroup", typeOnly("string"));
        p.put("rightGroup", typeOnly("string"));
        p.put("leftDataId", typeOnly("string"));
        p.put("rightDataId", typeOnly("string"));
        p.put("ignoreWhitespace", typeOnly("boolean"));
        p.put("ignoreComments", typeOnly("boolean"));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        p.put("limit", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> topologyProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("appName", strProp("App name (app-dependencies)"));
        p.put("connectionId", strProp("Connection ID (connection-impact)"));
        p.put("environments", enumArrayProp("Envs", ENVIRONMENTS));
        p.put("includeConfigRefs", typeOnly("boolean"));
        p.put("limit", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> platformLinksReadProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("id", typeOnly("integer"));
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", typeOnly("string"));
        p.put("query", strProp("Search query (aliases: keyword, q)"));
        p.put("environment", enumProp("Env", ENVIRONMENTS));
        p.put("platformGroup", typeOnly("string"));
        p.put("sortBy", enumProp("Sort", Arrays.asList("linkName", "platformGroup", "environment", "sortNo")));
        p.put("sortOrder", enumProp("Order", Arrays.asList("asc", "desc")));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> tasksProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("taskId", typeOnly("string"));
        p.put("consume", typeOnly("boolean"));
        p.put("limit", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> configWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("namespaceId", typeOnly("string"));
        p.put("environment", enumProp("Non-prod env", Arrays.asList("dev", "qa", "uat")));
        p.put("group", typeOnly("string"));
        p.put("dataId", typeOnly("string"));
        p.put("content", typeOnly("string"));
        p.put("baseMd5", strProp("CAS MD5 (publish)"));
        p.put("expectedMd5", strProp("CAS MD5 (delete/rollback)"));
        p.put("betaIps", strProp("Beta IPv4s (publish-config)"));
        p.put("nid", typeOnly("integer"));
        p.put("confirm", boolProp("Must be true"));
        return p;
    }

    private static Map<String, Object> opsWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("environments", enumArrayProp("Non-prod envs", Arrays.asList("dev", "qa", "uat")));
        p.put("keyword", typeOnly("string"));
        p.put("query", typeOnly("string"));
        p.put("productTypes", enumArrayProp("Products", PRODUCT_TYPES));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        p.put("sortBy", typeOnly("string"));
        p.put("sortOrder", enumProp("Order", Arrays.asList("asc", "desc")));
        p.put("resourceKey", typeOnly("string"));
        p.put("olderThanSeconds", typeOnly("integer"));
        p.put("maxSources", typeOnly("integer"));
        p.put("sourceIds", strArrayProp("Source IDs"));
        p.put("dryRun", typeOnly("boolean"));
        p.put("id", typeOnly("integer"));
        p.put("linkName", typeOnly("string"));
        p.put("platformGroup", typeOnly("string"));
        p.put("environment", enumProp("Non-prod env", Arrays.asList("dev", "qa", "uat")));
        p.put("url", typeOnly("string"));
        p.put("account", typeOnly("string"));
        p.put("password", typeOnly("string"));
        p.put("remark", typeOnly("string"));
        p.put("sortNo", typeOnly("integer"));
        p.put("confirm", boolProp("Must be true"));
        return p;
    }

    private static Map<String, Object> adminReadProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyId", typeOnly("string"));
        p.put("window", enumProp("Window", Arrays.asList("all", "1h", "24h", "7d")));
        p.put("status", enumProp("Status", Arrays.asList("all", "ok", "fail")));
        p.put("minMs", typeOnly("integer"));
        p.put("keyword", typeOnly("string"));
        p.put("query", typeOnly("string"));
        p.put("limit", typeOnly("integer"));
        p.put("offset", typeOnly("integer"));
        p.put("pageNum", typeOnly("integer"));
        p.put("pageSize", typeOnly("integer"));
        return p;
    }

    private static Map<String, Object> adminWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyId", typeOnly("string"));
        p.put("confirm", boolProp("Must be true"));
        return p;
    }

    // ───────────────────────── Draft 2020-12 Strict Output Schema ─────────────────────────

    /**
     * 严格 Draft 2020-12 统一成功信封 Schema（零 oneOf 歧义、零可空类型冲突、极小体积）。
     */
    private static Map<String, Object> envelopeOutputSchema(String dataDescription) {
        Map<String, Object> metaProps = new LinkedHashMap<String, Object>();
        metaProps.put("truncated", typeOnly("boolean"));
        metaProps.put("returned", typeOnly("integer"));
        metaProps.put("total", typeOnly("integer"));
        metaProps.put("nextCursor", typeOnly("string"));
        metaProps.put("nextHint", typeOnly("string"));
        metaProps.put("scopeSummary", openObject());

        Map<String, Object> metaSchema = new LinkedHashMap<String, Object>();
        metaSchema.put("type", "object");
        metaSchema.put("properties", metaProps);
        metaSchema.put("additionalProperties", Boolean.TRUE);

        Map<String, Object> dataSchema = openObject();
        if (dataDescription != null && !dataDescription.isEmpty()) {
            dataSchema.put("description", dataDescription);
        }

        Map<String, Object> props = new LinkedHashMap<String, Object>();
        props.put("action", typeOnly("string"));
        props.put("ok", typeOnly("boolean"));
        props.put("async", typeOnly("boolean"));
        props.put("data", dataSchema);
        props.put("meta", metaSchema);

        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("$schema", McpSchemaContracts.DRAFT_2020_12);
        schema.put("properties", props);
        schema.put("required", Arrays.asList("action", "ok", "data"));
        schema.put("additionalProperties", Boolean.FALSE);
        return schema;
    }

    private static Map<String, Object> typeOnly(String type) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", type);
        return m;
    }

    private static Map<String, Object> openObject() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "object");
        m.put("additionalProperties", Boolean.TRUE);
        return m;
    }

    private static Map<String, Object> strProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "string");
        m.put("description", desc);
        return m;
    }

    private static Map<String, Object> intProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "integer");
        m.put("description", desc);
        return m;
    }

    private static Map<String, Object> boolProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "boolean");
        m.put("description", desc);
        return m;
    }

    private static Map<String, Object> enumProp(String desc, List<String> values) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "string");
        m.put("enum", values);
        m.put("description", desc);
        return m;
    }

    private static Map<String, Object> strArrayProp(String desc) {
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "string");
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "array");
        m.put("items", items);
        m.put("description", desc);
        return m;
    }

    private static Map<String, Object> enumArrayProp(String desc, List<String> values) {
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "string");
        items.put("enum", values);
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("type", "array");
        m.put("items", items);
        m.put("description", desc);
        return m;
    }
}

package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * AI-Native MCP v2 工具注册表：12 个严格读写分离工具（共 68 动作）。
 *
 * <p>核心设计原则：
 * <ul>
 *   <li>读写彻底拆离：8 个只读工具全部标 {@code readOnlyHint=true, destructiveHint=false, idempotentHint=true}；</li>
 *   <li>权限自裁：只读 Key 的 {@code tools/list} 完全不暴露 3 个写工具，非 ADMIN 完全不暴露 2 个管理工具；</li>
 *   <li>极低 Token 税：全量 12 工具描述符 ≤25 KB（较 v1 120 KB 降幅 ≥80%），零内部日期/波次日志；</li>
 *   <li>严格 Draft 2020-12 {@code outputSchema}：统一信封 + 递归剥离 null，彻底消灭 {@code MCP_INVALID_RESULT}。</li>
 * </ul>
 */
public class McpToolRegistry {

    public static final String TOOL_SESSION = "infra_session";
    public static final String TOOL_SEARCH = "infra_search";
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
    }

    private void registerReadOnly(String name, String description, List<String> actions,
                                  Map<String, Object> extraProps, Map<String, Object> outputSchema) {
        tools.put(name, new McpToolDefinition(name, description, new LinkedHashSet<String>(actions),
                true, false, true, false, inputSchema(actions, extraProps), outputSchema, false));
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

    // ───────────────────────── Compact Input Schemas ─────────────────────────

    private static Map<String, Object> inputSchema(List<String> actions, Map<String, Object> extraProps) {
        Map<String, Object> props = new LinkedHashMap<String, Object>();
        props.put("action", enumProp("Action name", actions));
        if (extraProps != null) {
            props.putAll(extraProps);
        }
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", Collections.singletonList("action"));
        schema.put("additionalProperties", Boolean.FALSE);
        return schema;
    }

    private static Map<String, Object> sessionProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("channel", enumProp("Audit channel", Arrays.asList("UI", "MCP", "WS", "SYSTEM")));
        p.put("outcome", enumProp("Audit outcome", Arrays.asList("SUCCESS", "DENIED", "FAILED")));
        p.put("keyword", strProp("Audit search keyword"));
        p.put("pageNum", intProp("Page number (>=1)"));
        p.put("pageSize", intProp("Page size (default 20, max 100)"));
        return p;
    }

    private static Map<String, Object> searchProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyword", strProp("Keyword (alias: q)"));
        p.put("q", strProp("Alias of keyword"));
        p.put("environments", enumArrayProp("Envs", ENVIRONMENTS));
        p.put("namespaces", strArrayProp("Namespaces"));
        p.put("types", enumArrayProp("Doc types",
                Arrays.asList("CONNECTION", "RESOURCE", "PLATFORM_LINK", "CONFIG", "MCP_KEY")));
        p.put("limit", intProp("1..20, def 10"));
        p.put("offset", intProp(">=0"));
        return p;
    }

    private static Map<String, Object> connectionsProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("connectionId", strProp("Connection ID"));
        p.put("keyword", strProp("Search keyword (alias: q)"));
        p.put("q", strProp("Alias of keyword"));
        p.put("environments", enumArrayProp("Environments", ENVIRONMENTS));
        p.put("productTypes", enumArrayProp("Product types", PRODUCT_TYPES));
        p.put("categories", enumArrayProp("Categories", CATEGORIES));
        p.put("healthStates", enumArrayProp("Health states", HEALTH_STATES));
        p.put("compact", boolProp("Compact projection (default true)"));
        p.put("fields", strArrayProp("Optional field projection whitelist"));
        p.put("pageNum", intProp("Page number (default 1)"));
        p.put("pageSize", intProp("Page size (default 20, max 100)"));
        p.put("maxConnections", intProp("Census max rows (default 500, max 2000)"));
        p.put("freshnessWindowSeconds", intProp("Census freshness window seconds"));
        p.put("key", strProp("Redis key name (redis-key-probe)"));
        p.put("db", intProp("Redis DB index (redis-key-probe)"));
        p.put("provider", enumProp("Cloud provider (cloud-api)", Arrays.asList("ALIYUN", "TENCENT")));
        p.put("environment", enumProp("Target environment", ENVIRONMENTS));
        p.put("regionId", strProp("Cloud region ID (cloud-api)"));
        p.put("instanceId", strProp("Cloud instance ID (cloud-api)"));
        p.put("operation", strProp("Cloud API read operation name"));
        p.put("exportToken", strProp("One-time production export token (dbx-config)"));
        p.put("encryptForKeyId", strProp("Authorized RSA key ID (dbx-config)"));
        return p;
    }

    private static Map<String, Object> resourcesProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("resourceKey", strProp("Resource key"));
        p.put("keyword", strProp("Search keyword (alias: q)"));
        p.put("q", strProp("Alias of keyword"));
        p.put("tableName", strProp("Table name (table-inspect / table-schema-diff)"));
        p.put("databaseName", strProp("Database name (database-inspect / database-schema-diff)"));
        p.put("topicName", strProp("Topic name (topic-health)"));
        p.put("groupId", strProp("Consumer group ID (consumer-group-inspect)"));
        p.put("indexName", strProp("ES index or Milvus collection name (index-inspect)"));
        p.put("collectionName", strProp("Alias of indexName for Milvus"));
        p.put("environments", enumArrayProp("Environments filter", ENVIRONMENTS));
        p.put("environment", enumProp("Single target environment", ENVIRONMENTS));
        p.put("leftEnvironment", enumProp("Left diff environment", ENVIRONMENTS));
        p.put("rightEnvironment", enumProp("Right diff environment", ENVIRONMENTS));
        p.put("leftVariantId", strProp("Left structure variant ID"));
        p.put("rightVariantId", strProp("Right structure variant ID"));
        p.put("productTypes", enumArrayProp("Product types", PRODUCT_TYPES));
        p.put("resourceTypes", enumArrayProp("Resource types", RESOURCE_TYPES));
        p.put("locationHealth", enumArrayProp("Location health filter", HEALTH_STATES));
        p.put("database", strProp("Database filter"));
        p.put("sourceId", strProp("Source ID filter (sources)"));
        p.put("structureVariantId", strProp("Structure variant ID"));
        p.put("scope", enumProp("Verify scope", Arrays.asList("RESOURCE_ONLY", "ALL_LOCATIONS")));
        p.put("pageType", enumProp("Console link page type",
                Arrays.asList("INSTANCE", "TOPIC", "CONSUMER_GROUP", "INDEX", "ALIAS", "DATA_STREAM")));
        p.put("cloudOperation", strProp("Cloud detail operation"));
        p.put("includeDdl", boolProp("Include full DDL in table metadata (default false)"));
        p.put("includeClients", boolProp("Include active consumer client IPs in topic-health (default true)"));
        p.put("compact", boolProp("Compact projection (default true)"));
        p.put("refresh", boolProp("Bypass detail cache"));
        p.put("cursor", strProp("Opaque pagination cursor"));
        p.put("sortBy", strProp("Sort field"));
        p.put("pageNum", intProp("Page number (default 1)"));
        p.put("pageSize", intProp("Page size (default 20, max 100)"));
        return p;
    }

    private static Map<String, Object> configsProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("namespaceId", strProp("Namespace ID (optional when environment given)"));
        p.put("environment", enumProp("Auto-resolve namespaceId by environment", ENVIRONMENTS));
        p.put("group", strProp("Config group"));
        p.put("dataId", strProp("Config Data ID"));
        p.put("dataIds", strArrayProp("Batch Data IDs (1..10 for get-configs)"));
        p.put("keyword", strProp("Substring filter or content search keyword (alias: q)"));
        p.put("q", strProp("Alias of keyword"));
        p.put("nid", intProp("History revision ID (get-history)"));
        p.put("leftNamespaceId", strProp("Left diff namespace ID"));
        p.put("rightNamespaceId", strProp("Right diff namespace ID"));
        p.put("leftEnvironment", enumProp("Left diff environment (auto-resolves namespace)", ENVIRONMENTS));
        p.put("rightEnvironment", enumProp("Right diff environment (auto-resolves namespace)", ENVIRONMENTS));
        p.put("leftGroup", strProp("Left group"));
        p.put("rightGroup", strProp("Right group"));
        p.put("leftDataId", strProp("Left Data ID"));
        p.put("rightDataId", strProp("Right Data ID (optional auto-pair)"));
        p.put("ignoreWhitespace", boolProp("Ignore leading/trailing whitespace in diff"));
        p.put("ignoreComments", boolProp("Ignore comment lines in diff"));
        p.put("pageNum", intProp("Page number (default 1)"));
        p.put("pageSize", intProp("Page size (default 20, max 100)"));
        p.put("limit", intProp("Max rows (1..200)"));
        return p;
    }

    private static Map<String, Object> topologyProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("appName", strProp("Application name (app-dependencies)"));
        p.put("connectionId", strProp("Connection ID (connection-impact)"));
        p.put("environments", enumArrayProp("Filter environments", ENVIRONMENTS));
        p.put("includeConfigRefs", boolProp("Include config references (default true)"));
        p.put("limit", intProp("Max related rows (default 20, max 100)"));
        return p;
    }

    private static Map<String, Object> platformLinksReadProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("id", intProp("Platform link ID (get)"));
        p.put("keyword", strProp("Search keyword (alias: q)"));
        p.put("q", strProp("Alias of keyword"));
        p.put("environment", enumProp("Environment filter", ENVIRONMENTS));
        p.put("platformGroup", strProp("Platform group filter"));
        p.put("sortBy", enumProp("Sort field", Arrays.asList("linkName", "platformGroup", "environment", "sortNo")));
        p.put("sortOrder", enumProp("Sort order", Arrays.asList("asc", "desc")));
        p.put("pageNum", intProp("Page number (default 1)"));
        p.put("pageSize", intProp("Page size (default 20, max 100)"));
        return p;
    }

    private static Map<String, Object> tasksProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("taskId", strProp("Async task ID (get / cancel)"));
        p.put("limit", intProp("Max tasks to list (default 20)"));
        return p;
    }

    private static Map<String, Object> configWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("namespaceId", strProp("Target non-prod namespace ID"));
        p.put("environment", enumProp("Target non-prod environment", Arrays.asList("dev", "qa", "uat")));
        p.put("group", strProp("Config group"));
        p.put("dataId", strProp("Config Data ID"));
        p.put("content", strProp("Full config content (publish-config)"));
        p.put("baseMd5", strProp("CAS optimistic lock MD5 (publish-config)"));
        p.put("expectedMd5", strProp("CAS optimistic lock MD5 (delete-config / rollback-config)"));
        p.put("betaIps", strProp("Optional comma-separated beta IPv4s (publish-config)"));
        p.put("nid", intProp("History revision ID (rollback-config)"));
        p.put("confirm", boolProp("Explicit write confirmation (must be true)"));
        return p;
    }

    private static Map<String, Object> opsWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("environments", enumArrayProp("Target non-prod environments", Arrays.asList("dev", "qa", "uat")));
        p.put("resourceKey", strProp("Resource key (resource-refresh-single)"));
        p.put("olderThanSeconds", intProp("Stale threshold seconds (resource-refresh-stale)"));
        p.put("maxSources", intProp("Max sources to refresh (1..20)"));
        p.put("dryRun", boolProp("Preview stale refresh plan without executing"));
        p.put("id", intProp("Platform link ID (update / delete)"));
        p.put("linkName", strProp("Platform link name"));
        p.put("platformGroup", strProp("Platform group"));
        p.put("environment", enumProp("Non-prod environment", Arrays.asList("dev", "qa", "uat")));
        p.put("url", strProp("Platform URL"));
        p.put("account", strProp("Optional account"));
        p.put("password", strProp("Optional secret (write-only)"));
        p.put("remark", strProp("Optional remark"));
        p.put("sortNo", intProp("Optional sort order"));
        p.put("confirm", boolProp("Explicit write confirmation (must be true)"));
        return p;
    }

    private static Map<String, Object> adminReadProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyId", strProp("MCP key ID"));
        p.put("window", enumProp("Time window", Arrays.asList("all", "1h", "24h", "7d")));
        p.put("status", enumProp("Call status", Arrays.asList("all", "ok", "fail")));
        p.put("minMs", intProp("Minimum latency ms"));
        p.put("keyword", strProp("Filter keyword"));
        p.put("limit", intProp("Max rows (default 20, max 200)"));
        p.put("offset", intProp("Offset (>=0)"));
        p.put("pageNum", intProp("Page number (keys-list)"));
        p.put("pageSize", intProp("Page size (keys-list)"));
        return p;
    }

    private static Map<String, Object> adminWriteProperties() {
        Map<String, Object> p = new LinkedHashMap<String, Object>();
        p.put("keyId", strProp("Target MCP key ID"));
        p.put("confirm", boolProp("Explicit write confirmation (must be true)"));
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

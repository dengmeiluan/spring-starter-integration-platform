package io.github.dengmeiluan.infra.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 一个 MCP v2 工具定义（严格读写分离 + 完整 MCP annotations）。 */
public final class McpToolDefinition {

    private final String name;
    private final String description;
    private final Set<String> actions;
    private final boolean readOnly;
    private final boolean writeOnly;
    private final boolean idempotent;
    private final boolean openWorld;
    private final Map<String, Object> inputSchema;
    private final Map<String, Object> outputSchema;
    private final boolean adminOnly;

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, Map<String, Object> inputSchema,
                             Map<String, Object> outputSchema) {
        this(name, description, actions, readOnly, !readOnly, readOnly, false, inputSchema, outputSchema, false);
    }

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, Map<String, Object> inputSchema,
                             Map<String, Object> outputSchema, boolean adminOnly) {
        this(name, description, actions, readOnly, !readOnly, readOnly, false, inputSchema, outputSchema, adminOnly);
    }

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, boolean writeOnly, boolean idempotent, boolean openWorld,
                             Map<String, Object> inputSchema, Map<String, Object> outputSchema,
                             boolean adminOnly) {
        this.name = name;
        this.description = description;
        this.actions = actions;
        this.readOnly = readOnly;
        this.writeOnly = writeOnly;
        this.idempotent = idempotent;
        this.openWorld = openWorld;
        this.inputSchema = inputSchema;
        this.outputSchema = outputSchema;
        this.adminOnly = adminOnly;
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public Set<String> getActions() { return actions; }
    public boolean isReadOnly() { return readOnly; }
    public boolean isWriteOnly() { return writeOnly; }
    public boolean isIdempotent() { return idempotent; }
    public boolean isOpenWorld() { return openWorld; }
    public boolean isAdminOnly() { return adminOnly; }
    public Map<String, Object> getInputSchema() { return inputSchema; }
    public Map<String, Object> getOutputSchema() { return outputSchema; }

    /** tools/list 描述符（MCP 2025-06-18 标准形状）。 */
    public Map<String, Object> toDescriptor() {
        Map<String, Object> descriptor = new LinkedHashMap<String, Object>();
        descriptor.put("name", name);
        descriptor.put("description", description);
        descriptor.put("inputSchema", inputSchema);
        descriptor.put("outputSchema", outputSchema);
        Map<String, Object> annotations = new LinkedHashMap<String, Object>();
        annotations.put("readOnlyHint", Boolean.valueOf(readOnly));
        annotations.put("destructiveHint", Boolean.valueOf(writeOnly));
        annotations.put("idempotentHint", Boolean.valueOf(idempotent));
        annotations.put("openWorldHint", Boolean.valueOf(openWorld));
        descriptor.put("annotations", annotations);
        return descriptor;
    }
}

package io.github.dengmeiluan.infra.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 一个 MCP 工具定义（action 型分组工具）。 */
public final class McpToolDefinition {

    private final String name;
    private final String description;
    private final Set<String> actions;
    private final boolean readOnly;
    private final Map<String, Object> inputSchema;

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, Map<String, Object> inputSchema) {
        this.name = name;
        this.description = description;
        this.actions = actions;
        this.readOnly = readOnly;
        this.inputSchema = inputSchema;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Set<String> getActions() {
        return actions;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public Map<String, Object> getInputSchema() {
        return inputSchema;
    }

    /** tools/list 描述符（MCP 形状：name/description/inputSchema/annotations）。 */
    public Map<String, Object> toDescriptor() {
        Map<String, Object> descriptor = new LinkedHashMap<String, Object>();
        descriptor.put("name", name);
        descriptor.put("description", description);
        descriptor.put("inputSchema", inputSchema);
        Map<String, Object> annotations = new LinkedHashMap<String, Object>();
        annotations.put("readOnlyHint", readOnly);
        annotations.put("destructiveHint", !readOnly);
        descriptor.put("annotations", annotations);
        return descriptor;
    }
}

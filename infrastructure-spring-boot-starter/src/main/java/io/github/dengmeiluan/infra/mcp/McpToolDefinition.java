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
    /**
     * 2026-11-19 R21：返回结构声明（JSON Schema，tools/list 描述符的规范字段）。
     *
     * <p>描述对象是 {@code tools/call} 结果里 {@code content[0].text} 反序列化后的
     * **data 形状**——本服务把工具返回统一包在 MCP content 信封里，schema 针对
     * data 本身（调用方拿到信封后真正要解析的那层）。
     */
    private final Map<String, Object> outputSchema;
    /**
     * 2026-11-19 刀3：是否仅 ADMIN 角色 key 可见（当前只有 infra_mcp_admin）。
     *
     * <p>为什么是一个定义位而不是散在 handler/serverCard 里的名字清单：可见性是
     * 工具自身的属性（谁签发它就决定了它的敏感级别），列表层（tools/list、服务卡）
     * 与执行层（invoker）都读这一个位——两处各写一份名字清单必然漂移，漂移的方向
     * 就是「列表看不到但调得动」或反过来。
     */
    private final boolean adminOnly;

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, Map<String, Object> inputSchema,
                             Map<String, Object> outputSchema) {
        this(name, description, actions, readOnly, inputSchema, outputSchema, false);
    }

    public McpToolDefinition(String name, String description, Set<String> actions,
                             boolean readOnly, Map<String, Object> inputSchema,
                             Map<String, Object> outputSchema, boolean adminOnly) {
        this.name = name;
        this.description = description;
        this.actions = actions;
        this.readOnly = readOnly;
        this.inputSchema = inputSchema;
        this.outputSchema = outputSchema;
        this.adminOnly = adminOnly;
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

    /** 仅 ADMIN 角色 key 可见/可调（见字段注释：列表层与执行层读同一个位）。 */
    public boolean isAdminOnly() {
        return adminOnly;
    }

    public Map<String, Object> getInputSchema() {
        return inputSchema;
    }

    public Map<String, Object> getOutputSchema() {
        return outputSchema;
    }

    /** tools/list 描述符（MCP 形状：name/description/inputSchema/outputSchema/annotations）。 */
    public Map<String, Object> toDescriptor() {
        Map<String, Object> descriptor = new LinkedHashMap<String, Object>();
        descriptor.put("name", name);
        descriptor.put("description", description);
        descriptor.put("inputSchema", inputSchema);
        descriptor.put("outputSchema", outputSchema);
        Map<String, Object> annotations = new LinkedHashMap<String, Object>();
        annotations.put("readOnlyHint", readOnly);
        annotations.put("destructiveHint", !readOnly);
        descriptor.put("annotations", annotations);
        return descriptor;
    }
}

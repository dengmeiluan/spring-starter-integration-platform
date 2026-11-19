package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * MCP 工具面（action 型分组）。只登记**已实现**的 action——声明了却没实现的工具会让
 * 工具契约 parity 失真，是外部接入方踩坑的源头。
 *
 * <p>只读切片覆盖三中心 + 会话：infra_connections(list)、infra_resources(search)、
 * infra_platform_links(list)、infra_session(session)。连接/资源的写动作（refresh/verify）
 * 在后续切片按 allow-write + 权限 + elicitation 放行。
 */
public class McpToolRegistry {

    private final Map<String, McpToolDefinition> tools = new LinkedHashMap<String, McpToolDefinition>();

    public McpToolRegistry() {
        register("infra_connections",
                "连接中心：连接目录分页检索/筛选（list，只读）+ 触发全量刷新（refresh，写：需 allow-write + "
                        + "infra:connection:refresh + confirm=true 显式确认）。"
                        + "refresh 必须显式给出 environments 且不得含生产——留空等于全环境（含生产），一律拒绝。"
                        + "生产只读观测不受影响：list 可筛 prod。",
                Arrays.asList("list", "refresh"), false, connectionProperties());
        register("infra_resources",
                "资源中心：资源目录（库/表/Topic/索引等）BM25 检索/筛选（search，只读）+ 刷新单个资源"
                        + "（refresh-single，写：需 allow-write + infra:resource-locator:config + confirm=true + resourceKey）。"
                        + "refresh-single 按资源**实际所在位置**判定：任一位置在生产即拒绝，查不到位置也拒绝。",
                Arrays.asList("search", "refresh-single"), false, resourceProperties());
        register("infra_platform_links",
                "平台链接：公司内部平台的跳转地址与凭据目录。list 只读；create/update/delete 为写操作"
                        + "（需 allow-write + infra:resource-locator:config + confirm=true）。秘钥明文不返回。"
                        + "写操作在生产上被硬禁：目标环境或既有行落在生产即拒绝（把生产行改到 qa 也算写生产）。",
                Arrays.asList("list", "create", "update", "delete"), false, Collections.<String, Object>emptyMap());
        register("infra_session",
                "当前 MCP 调用主体的身份与权限回显（只读），用于外部接入自检。",
                Arrays.asList("session"), true, Collections.<String, Object>emptyMap());
        register("infra_config_center",
                "服务配置中心：按命名空间/分组浏览 Nacos 配置文件并读取原文。"
                        + "list-namespaces 返回可见命名空间（带 scope=REGISTERED|ALL，"
                        + "让调用方知道看到的是全集还是子集）；list-configs 列出某命名空间下的 Data ID；"
                        + "get-config 读取单份原文（超长会截断并标记 truncated）；"
                        + "diff 跨环境对比两份配置（rightDataId 可空＝按同名/去环境前后缀自动配对；"
                        + "返回 paired=false 表示没配上对——绝不可当成「两边一样」）。全部只读。",
                Arrays.asList("list-namespaces", "list-groups", "list-configs", "get-config", "diff"), true,
                configCenterProperties());
        /*
         * 2026-11-19 P0：REST /api/infrastructure/search（命令面板）的 MCP 暴露。
         * 为什么值得单独一个工具：跨中心定位对象时，外部 agent 只能
         * infra_connections + infra_platform_links 各查一次再自己对齐关键词口径；
         * 统一搜索一张投影表一次出全（title 精确档 + search_text 分词档双路召回）。
         * 检索范围如实声明：RESOURCE 分区暂不在此工具返回（行级授权缺口，
         * 见 InfrastructureUnifiedSearchService#searchableObjectTypes 的说明），
         * 需要检索资源目录请用 infra_resources.search。
         */
        register("infra_unified_search",
                "统一搜索：一次输入同时检索连接目录与平台链接并按 objectType 分组返回"
                        + "（search，只读；title 精确匹配置顶，search_text 分词模糊召回）。"
                        + "门禁是 infra:connection:view 或 infra:resource-locator:view 任一，"
                        + "结果再按本 key 的权限裁剪分组：只有连接权看不到 PLATFORM_LINK 分组，反之亦然"
                        + "——空结果可能是「无命中」也可能是「无对应域查看权」，先 infra_session 自检。"
                        + "检索范围刻意不含资源（RESOURCE 分区有行级授权缺口）：找库/表/Topic 请用 "
                        + "infra_resources.search。q 空白/超长返回空分组而非报错（与命令面板一致）；"
                        + "limit 收敛到 [1,20]。",
                Arrays.asList("search"), true, unifiedSearchProperties());
    }

    /** 统一搜索的参数集（与 REST 端点 q/limit 同名同义）。 */
    private static Map<String, Object> unifiedSearchProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("q", property("string", "检索关键词（必填；空白/超长返回空分组而非报错）"));
        properties.put("limit", property("integer", "条目总数上限，默认 8，上限 20"));
        return properties;
    }

    /** 服务配置中心各 action 的参数集。 */
    private static Map<String, Object> configCenterProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("namespaceId", property("string", "命名空间 ID（list-configs / get-config 必填）"));
        properties.put("group", property("string", "分组名，可空表示不限"));
        properties.put("dataId", property("string", "Data ID（get-config 必填）"));
        properties.put("keyword", property("string", "子串过滤：list-configs 过滤 Data ID，list-groups 过滤分组名"));
        properties.put("pageNum", property("integer", "页码，默认 1"));
        properties.put("pageSize", property("integer", "每页条数，默认 50，上限 200"));
        properties.put("leftNamespaceId", property("string", "对比左侧命名空间 ID（diff 必填）"));
        properties.put("leftGroup", property("string", "对比左侧分组，可空"));
        properties.put("leftDataId", property("string", "对比左侧 Data ID（diff 必填）"));
        properties.put("rightNamespaceId", property("string", "对比右侧命名空间 ID（diff 必填）"));
        properties.put("rightGroup", property("string", "对比右侧分组，可空"));
        properties.put("rightDataId", property("string", "对比右侧 Data ID；为空则自动配对"));
        return properties;
    }

    private void register(String name, String description, List<String> actions,
                          boolean readOnly, Map<String, Object> extraProperties) {
        tools.put(name, new McpToolDefinition(name, description,
                new LinkedHashSet<String>(actions), readOnly, schema(actions, extraProperties)));
    }

    static Map<String, Object> schema(List<String> actions, Map<String, Object> extraProperties) {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        Map<String, Object> actionProp = new LinkedHashMap<String, Object>();
        actionProp.put("type", "string");
        actionProp.put("enum", actions);
        actionProp.put("description", "动作");
        properties.put("action", actionProp);
        properties.putAll(extraProperties);
        Map<String, Object> inputSchema = new LinkedHashMap<String, Object>();
        inputSchema.put("type", "object");
        inputSchema.put("properties", properties);
        inputSchema.put("required", Collections.singletonList("action"));
        inputSchema.put("additionalProperties", true);
        return inputSchema;
    }

    private static Map<String, Object> connectionProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string", "连接名/实例坐标/Data ID 关键词"));
        properties.put("pageNum", property("integer", "页码，从 1 开始"));
        properties.put("pageSize", property("integer", "每页条数（默认 20）"));
        properties.put("sortBy", property("string", "排序字段（name/verifiedAt/latency）"));
        properties.put("sortOrder", property("string", "asc|desc"));
        properties.put("environments", arrayOfStrings("环境过滤"));
        properties.put("productTypes", arrayOfStrings("产品类型过滤"));
        return properties;
    }

    private static Map<String, Object> resourceProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string", "资源名/表名/关键字（BM25）"));
        properties.put("matchMode", property("string", "匹配模式（枚举名）"));
        properties.put("parentPath", property("string", "父级路径精确过滤（库包含表）"));
        properties.put("environments", arrayOfStrings("环境过滤"));
        properties.put("productTypes", arrayOfStrings("产品类型枚举名数组"));
        properties.put("resourceTypes", arrayOfStrings("资源类型枚举名数组"));
        properties.put("structureStatuses", arrayOfStrings("结构状态枚举名数组"));
        properties.put("pageNum", property("integer", "页码，从 1 开始"));
        properties.put("pageSize", property("integer", "每页条数（默认 20）"));
        return properties;
    }

    private static Map<String, Object> property(String type, String description) {
        Map<String, Object> property = new LinkedHashMap<String, Object>();
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    private static Map<String, Object> arrayOfStrings(String description) {
        Map<String, Object> property = property("array", description);
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "string");
        property.put("items", items);
        return property;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> descriptors = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition definition : tools.values()) {
            descriptors.add(definition.toDescriptor());
        }
        return descriptors;
    }

    /**
     * 工具定义本身（不是协议描述符）。给运营面板用：面板要的是「有哪些动作、哪些是写」，
     * 而协议描述符是给外部 MCP 客户端看的（含 inputSchema，面板不需要）。
     * 返回不可变列表，防止调用方顺手改工具面。
     */
    public List<McpToolDefinition> listDefinitions() {
        return Collections.unmodifiableList(new ArrayList<McpToolDefinition>(tools.values()));
    }

    public McpToolDefinition find(String name) {
        return tools.get(name);
    }
}

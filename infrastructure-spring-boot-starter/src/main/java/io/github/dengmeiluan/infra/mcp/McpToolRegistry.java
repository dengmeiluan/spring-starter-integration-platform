package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;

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
                        + "生产只读观测不受影响：list 可筛 prod。"
                        + "2026-11-19 起 list 支持游标续页：响应带 nextCursor（null=翻完），"
                        + "原值回传 cursor 参数取下一页（与 pageNum 互斥）——带 sortBy 时是真键分页"
                        + "（抗数据漂移，推荐），默认序下只是尽力防重。",
                Arrays.asList("list", "refresh"), false, connectionProperties(), connectionOutputSchema());
        register("infra_resources",
                "资源中心：资源目录（库/表/Topic/索引等）BM25 检索/筛选（search，只读）+ 刷新单个资源"
                        + "（refresh-single，写：需 allow-write + infra:resource-locator:config + confirm=true + resourceKey）。"
                        + "refresh-single 按资源**实际所在位置**判定：任一位置在生产即拒绝，查不到位置也拒绝。"
                        + "2026-11-19 起 search 支持游标续页：响应带 nextCursor（null=翻完），"
                        + "原值回传 cursor 参数取下一页（与 pageNum 互斥）——带 sortBy 时是真键分页"
                        + "（抗数据漂移，推荐），默认序（BM25 打分序）下只是尽力防重。",
                Arrays.asList("search", "refresh-single"), false, resourceProperties(), resourceOutputSchema());
        register("infra_platform_links",
                "平台链接：公司内部平台的跳转地址与凭据目录。list 只读（支持 keyword/environment/platformGroup"
                        + " 过滤 + 分页 + 排序，返回 records/total/totalReliable 分页形态）；"
                        + "create/update/delete 为写操作（需 allow-write + infra:resource-locator:config + confirm=true）。"
                        + "秘钥明文不返回。写操作在生产上被硬禁：目标环境或既有行落在生产即拒绝"
                        + "（把生产行改到 qa 也算写生产）。",
                Arrays.asList("list", "create", "update", "delete"), false,
                platformLinkProperties(), platformLinkOutputSchema());
        register("infra_session",
                "当前 MCP 调用主体的身份与权限回显（只读），用于外部接入自检。",
                Arrays.asList("session"), true, Collections.<String, Object>emptyMap(), sessionOutputSchema());
        register("infra_config_center",
                "服务配置中心：按命名空间/分组浏览 Nacos 配置文件并读取原文。"
                        + "list-namespaces 返回可见命名空间（带 scope=REGISTERED|ALL，"
                        + "让调用方知道看到的是全集还是子集）；list-configs 列出某命名空间下的 Data ID；"
                        + "get-config 读取单份原文（超长会截断并标记 truncated）；"
                        + "get-configs 批量取原文（排障对比 5-10 份配置：dataIds 1~10 条，"
                        + "逐项隔离失败——某条 404/分组白名单拒只落该项 error 短码、绝不整批连坐，"
                        + "errors 字段计失败数；守卫逐项走 get-config 同链路，配额按一次调用计）；"
                        + "diff 跨环境对比两份配置（rightDataId 可空＝按同名/去环境前后缀自动配对；"
                        + "返回 paired=false 表示没配上对——绝不可当成「两边一样」）。全部只读。",
                Arrays.asList("list-namespaces", "list-groups", "list-configs", "get-config",
                        "get-configs", "diff"), true,
                configCenterProperties(), configCenterOutputSchema());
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
                        + "limit 收敛到 [1,20]；offset 翻页（默认 0，offset+limit≤200）。",
                Arrays.asList("search"), true, unifiedSearchProperties(), unifiedSearchOutputSchema());
        /*
         * 2026-11-19 刀3：面向 ADMIN key 的审计查询工具（与 REST /keys/calls 同源语义）。
         * 为什么值得 MCP 化：外部 agent 排障「某把 key 最近都在调什么/为什么 429」时，
         * 只有 ADMIN 持有者能自查——REST 面板要登录态，MCP key 天然就是这条链的身份。
         * 权限门是双保险：tools/list 列表层按 ADMIN 角色收窄（非 ADMIN 看不到这个工具，
         * 不会「看到一个调不动的工具然后每次撞 403」——与白名单收窄同一条判例）；
         * 执行层 invoker 再判一次（防白名单显式加了工具名、或列表层被绕过的路径）。
         */
        register("infra_mcp_admin",
                "MCP 运营审计（仅 ADMIN 角色 key 可见可调）：calls 查询调用留档"
                        + "（method/tool/IP/UA/HTTP/requestId/时刻/耗时/ok），与 REST 面板"
                        + " /api/infrastructure/mcp/keys/calls 同源同语义（同一份 McpCallFilter 筛选、"
                        + "同一份越权判定，不复制第二套口径）。纯只读。window/status 取值与面板下拉框"
                        + "逐字一致；limit 默认 20、上限 200（比面板的 2000 收紧：模型一页消费不了更多，"
                        + "超限直接报错而不是静默收敛——审计导出是典型滥用面）；offset 翻页（跳过最近 N 条）。",
                Arrays.asList("calls"), true, mcpAdminProperties(), mcpAdminOutputSchema(), true);
    }

    /** 审计查询工具的参数集（与 REST /keys/calls 的查询参数同名同义）。 */
    private static Map<String, Object> mcpAdminProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyId", property("string", "按 key 记录 id 过滤（可空 = 全部 key）"));
        properties.put("window", property("string",
                "时间窗：all|1h|24h|7d（与面板下拉框逐字一致，默认 all）"));
        properties.put("status", property("string", "状态过滤：ok|fail|all（默认 all）"));
        properties.put("minMs", property("integer", "耗时下限毫秒（只看慢调用；≤0 或缺省 = 不过滤）"));
        properties.put("keyword", property("string",
                "关键字子串匹配：tool/method/ip/remoteIp/requestId/keyName 六路（与面板一致）"));
        properties.put("limit", property("integer", "本页条数，默认 20，上限 200"));
        properties.put("offset", property("integer", "跳过最近 N 条（翻页），默认 0，≥0"));
        return properties;
    }

    /**
     * 审计查询的返回形状（records + total + 翻页/来源诚实位）。
     *
     * <p>records 行字段与 REST 的 calls 行同源（McpCallAudit#toMap）——方法/工具/IP/UA/
     * HTTP/requestId/时刻(at)/耗时(ms)/ok，外加 keyId/keyName/billable。不复制面板的
     * byKey/byTool/byHour 聚合：模型要聚合可以自己对 records 算，工具面复制三份聚合
     * 就要在 outputSchema 里再声明三份、漂移成本翻倍（REST 面板才是聚合的消费方）。
     */
    private static Map<String, Object> mcpAdminOutputSchema() {
        Map<String, Object> rowProperties = new LinkedHashMap<String, Object>();
        rowProperties.put("method", property("string", "JSON-RPC 方法名（tools/call / initialize …）"));
        rowProperties.put("tool", property("string", "工具名（非工具调用回填 method）"));
        rowProperties.put("at", integerProperty("发生时刻 epoch 毫秒（UTC）"));
        rowProperties.put("ok", booleanProperty("调用是否成功"));
        rowProperties.put("ms", integerProperty("耗时毫秒"));
        rowProperties.put("billable", booleanProperty("是否计入配额（tools/call 与 resources/read）"));
        rowProperties.put("requestId", property("string", "请求 id（与响应头 X-Request-Id 同源）"));
        rowProperties.put("ip", property("string", "客户端 IP（X-Forwarded-For 首跳）"));
        rowProperties.put("remoteIp", property("string", "直连对端地址"));
        rowProperties.put("ua", property("string", "User-Agent"));
        rowProperties.put("http", property("string", "HTTP 方法与路径（如 POST /mcp）"));
        rowProperties.put("origin", property("string", "Origin 头（可空）"));
        rowProperties.put("transport", property("string", "传输形态（streamable-http）"));
        rowProperties.put("keyId", property("string", "store key 主键（无 key 归属的调用为 null）"));
        rowProperties.put("keyName", property("string", "key 名称（可空）"));
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("records", arrayOfObjects(rowProperties, "一条调用留档",
                "action=calls：当前页留档行（按时间倒序）"));
        properties.put("total", integerProperty("本页条数（窗口口径；筛选后条数变少不代表账本到头，看 truncated）"));
        properties.put("truncated", booleanProperty("取满 limit 即 true——「可能还有更多」"));
        properties.put("limit", integerProperty("生效的本页条数"));
        properties.put("offset", integerProperty("生效的跳过条数"));
        properties.put("source", property("string", "审计存储来源（persistent / memory）"));
        properties.put("durable", booleanProperty("审计是否跨重启（memory 档为 false）"));
        return objectSchema(properties, "action=calls：调用留档分页查询结果");
    }

    /** 统一搜索的参数集（与 REST 端点 q/limit 同名同义；offset 是 MCP 侧翻页扩展）。 */
    private static Map<String, Object> unifiedSearchProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("q", property("string", "检索关键词（必填；空白/超长返回空分组而非报错）"));
        properties.put("limit", property("integer", "条目总数上限，默认 8，上限 20"));
        // 2026-11-19：offset 翻页——语义为先按既有全序取满 offset+limit 窗口再切片；
        // 窗口上限 200，本页条目数 < limit 即翻完。
        properties.put("offset", property("integer",
                "跳过前 N 条（翻页），默认 0，≥0；offset+limit ≤ 200；越过命中数返回空分组"));
        return properties;
    }

    /**
     * 平台链接 list 的参数集（2026-11-19 P1）。schema 是全动作并集的扁平表
     * （additionalProperties:true），create/update 的同名字段（environment/platformGroup
     * 是赋值语义）不再重复登记——这里的描述按 list 的过滤语义写，KNOWN_ARGUMENTS
     * 按动作收窄才是真正的校验面。
     */
    private static Map<String, Object> platformLinkProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("keyword", property("string",
                "关键词子串过滤：linkName/platformGroup/url 三路、大小写不敏感（仅 list；空=不过滤）"));
        properties.put("environment", property("string",
                "环境精确过滤，大小写敏感（仅 list；空=不过滤）"));
        properties.put("platformGroup", property("string",
                "平台分组精确过滤，大小写敏感（仅 list；空=不过滤）"));
        properties.put("pageNum", property("integer", "页码，从 1 开始（仅 list）"));
        properties.put("pageSize", property("integer", "每页条数，默认 20，上限 200（仅 list）"));
        properties.put("sortBy", property("string",
                "排序字段：linkName/platformGroup/environment/sortNo（仅 list；非法值报错带合法值全集）"));
        properties.put("sortOrder", property("string", "排序方向：asc|desc（仅 list）"));
        return properties;
    }

    /** 服务配置中心各 action 的参数集。 */
    private static Map<String, Object> configCenterProperties() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("namespaceId", property("string", "命名空间 ID（list-configs / get-config 必填）"));
        properties.put("group", property("string", "分组名，可空表示不限"));
        properties.put("dataId", property("string", "Data ID（get-config 必填）"));
        // 2026-11-19 刀2：批量取原文（get-configs 必填，1~10 条，逐项隔离失败）。
        properties.put("dataIds", arrayOfStrings("Data ID 数组（get-configs 必填，1~10 条；逐项隔离失败，某条读不到只落该项 error）"));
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
                          boolean readOnly, Map<String, Object> extraProperties,
                          Map<String, Object> outputSchema) {
        register(name, description, actions, readOnly, extraProperties, outputSchema, false);
    }

    private void register(String name, String description, List<String> actions,
                          boolean readOnly, Map<String, Object> extraProperties,
                          Map<String, Object> outputSchema, boolean adminOnly) {
        tools.put(name, new McpToolDefinition(name, description,
                new LinkedHashSet<String>(actions), readOnly, schema(actions, extraProperties),
                outputSchema, adminOnly));
    }

    /**
     * 按调用主体收窄后的工具描述符：**工具白名单 + ADMIN 角色**两个维度在同一处判定，
     * {@code tools/list}（{@code McpJsonRpcHandler#visibleTools}）与服务卡
     * （{@code McpServerCard#tools}）共用本方法——两处各写一份过滤清单必然漂移。
     *
     * <p>ADMIN 角色推导用 {@link McpKeyRole#of}（权限串 → 角色，本仓唯一角色来源），
     * store key 与 yml bootstrap key 同一判定：签发时给了 {@code infra:mcp:key:manage-all}
     * 的 key 才看得到/调得动 infra_mcp_admin。principal 为 null（匿名发现）时
     * adminOnly 工具一律不可见。
     */
    public List<Map<String, Object>> descriptorsVisibleTo(McpPrincipal principal) {
        List<Map<String, Object>> visible = new ArrayList<Map<String, Object>>();
        for (McpToolDefinition definition : tools.values()) {
            if (!visibleTo(definition, principal)) {
                continue;
            }
            if (principal != null && !principal.getAllowedTools().isEmpty()
                    && !principal.allowsTool(definition.getName())) {
                continue;
            }
            visible.add(definition.toDescriptor());
        }
        return visible;
    }

    /** adminOnly 工具只对 ADMIN 角色 key 可见（判定依据见 {@link #descriptorsVisibleTo}）。 */
    static boolean visibleTo(McpToolDefinition definition, McpPrincipal principal) {
        if (!definition.isAdminOnly()) {
            return true;
        }
        return principal != null
                && McpKeyRole.of(principal.getPermissions()) == McpKeyRole.ADMIN;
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
        // 2026-11-19 R34：AI 排障「只看 DEGRADED 的连接」需要按健康结论过滤（仅 list）。
        properties.put("healthState", property("string", "健康状态过滤（HEALTHY/DEGRADED/BLOCKED/UNKNOWN，仅 list）"));
        properties.put("environments", arrayOfStrings("环境过滤"));
        properties.put("productTypes", arrayOfStrings("产品类型过滤"));
        // 2026-11-19 刀1：游标续页（仅 list，与 pageNum 互斥）。
        properties.put("cursor", property("string",
                "续页游标＝上一响应 nextCursor 的原值（与 pageNum 互斥；带 sortBy 用游标是真键分页，默认序只是尽力防重）"));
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
        // 2026-11-19：与 REST 侧排序能力同源（服务端 resourceOrderByOf 白名单）。
        // 与连接/平台链接的 sortBy 是不同集合，跨工具带值会被 -32602 拒下。
        properties.put("sortBy", property("string",
                "排序字段：instanceCount/lastSeenAt/displayName（仅 search；显式排序覆盖 BM25 打分序；"
                        + "非法值报错带合法值全集）"));
        properties.put("sortOrder", property("string", "排序方向：asc|desc（仅 search；缺省 asc）"));
        // 2026-11-19 刀1：游标续页（仅 search，与 pageNum 互斥）。
        properties.put("cursor", property("string",
                "续页游标＝上一响应 nextCursor 的原值（与 pageNum 互斥；带 sortBy 用游标是真键分页，默认序只是尽力防重）"));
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

    // ═══ 2026-11-19 R21：outputSchema（返回结构声明，MCP 规范的 tools/list 字段） ═══
    //
    // 原则「宁粗勿假」：字段名/类型按 McpToolInvoker 各分支的**真实返回**写实声明
    // （连接/资源/平台链接/配置中心/统一搜索/会话的 VO 字段），深层结构只到
    // 「调用方能据此解析返回」的粒度——records 里连接行有几十个字段，逐字段铺开
    // 只会让 schema 比 description 还长，且每次 VO 加字段都要同步（漂移成本高）；
    // 顶层形状（分页/分组/回执）才是调用方解析时真正需要的契约。
    // 多 action 工具返回不同形状时用 oneOf 逐动作列，不用一个含糊的 object 吞掉。
    // 契约测试（McpToolingTests.McpOutputSchemaTest）用「序列化真实返回对象 →
    // 字段名对账」钉住 schema 与实现的漂移。

    private static Map<String, Object> objectSchema(Map<String, Object> properties, String description) {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("description", description);
        return schema;
    }

    /** oneOf 变体：每个变体自带 description 指明是哪个动作的形状。 */
    private static Map<String, Object> oneOfSchema(List<Map<String, Object>> variants, String description) {
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("oneOf", variants);
        schema.put("description", description);
        return schema;
    }

    private static Map<String, Object> integerProperty(String description) {
        return property("integer", description);
    }

    private static Map<String, Object> booleanProperty(String description) {
        return property("boolean", description);
    }

    /** items 为结构化对象的数组（list 类动作的返回形状）。 */
    private static Map<String, Object> arrayOfObjects(Map<String, Object> itemProperties,
                                                      String itemDescription, String description) {
        Map<String, Object> property = property("array", description);
        property.put("items", objectSchema(itemProperties, itemDescription));
        return property;
    }

    /** items 粗粒度（type:object，不逐字段）的数组——行内字段多且演进快，只承诺「对象数组」。 */
    private static Map<String, Object> arrayOfOpaqueObjects(String itemDescription, String description) {
        Map<String, Object> property = property("array", description);
        Map<String, Object> items = new LinkedHashMap<String, Object>();
        items.put("type", "object");
        items.put("description", itemDescription);
        property.put("items", items);
        return property;
    }

    /** 连接目录（list/refresh 同型：InfrastructureConnectionListVO 的顶层字段）。 */
    private static Map<String, Object> connectionOutputSchema() {
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("records", arrayOfOpaqueObjects("连接行（字段见连接目录 VO：name/productType/"
                + "environment/坐标/健康与校验状态等）", "当前页连接列表"));
        properties.put("total", integerProperty("筛选命中总数（服务端 count，分页前口径）"));
        properties.put("fromCache", booleanProperty("本次结果是否来自缓存快照"));
        properties.put("warnings", arrayOfStrings("装配警告（无则空数组）"));
        properties.put("options", property("object", "筛选项/枚举提示（可空）"));
        properties.put("facets", property("object", "投影五维 facets：environments/products/parseStatuses/"
                + "credentialStatuses/architectures 各为 值→计数 的对象"));
        properties.put("scopeSummary", property("object", "筛选范围 KPI 聚合（超阈值或异常路径为 null）"));
        properties.put("sourceStatuses", arrayOfOpaqueObjects("数据源状态行", "各数据源最近采集状态（可空数组）"));
        properties.put("cacheExpiresAt", property("string", "缓存过期时刻 ISO-8601（可空）"));
        properties.put("snapshotVersion", property("string", "快照版本（可空）"));
        properties.put("lastAttemptAt", property("string", "最近一次刷新尝试 ISO-8601（可空）"));
        properties.put("lastSuccessfulRefreshAt", property("string", "最近一次成功刷新 ISO-8601（可空）"));
        // 2026-11-19 刀1：游标续页（仅 list；refresh 是重写动作，刷完从头翻才有意义，不带此字段）。
        properties.put("nextCursor", property("string",
                "下一页游标（仅 list）：原值回传 cursor 参数续页；null=没有更多；不翻页可忽略"));
        return objectSchema(properties, "action=list / refresh：连接目录分页结果（refresh 后为刷新到的"
                + "新目录，同一形状；nextCursor 仅 list 出现）");
    }

    /** 资源目录（search 为 PageResult 分组分页；refresh-single 为受理回执字符串）。 */
    private static Map<String, Object> resourceOutputSchema() {
        Map<String, Object> pageProperties = new LinkedHashMap<String, Object>();
        pageProperties.put("total", integerProperty("筛选命中资源分组总数"));
        pageProperties.put("totalReliable", booleanProperty("total 是否精确计数"));
        pageProperties.put("records", arrayOfOpaqueObjects("资源分组行（resourceKey/resourceName/"
                + "logicalResourceName/productType/resourceType/environments/instanceCount/"
                + "structureStatus 等）", "当前页资源分组"));
        // 2026-11-19 刀1：游标续页（与连接侧同语义）。
        pageProperties.put("nextCursor", property("string",
                "下一页游标：原值回传 cursor 参数续页；null=没有更多；不翻页可忽略"));
        Map<String, Object> page = objectSchema(pageProperties, "action=search：BM25 检索分页结果");
        Map<String, Object> receipt = property("string", "action=refresh-single：刷新受理回执"
                + "（如 QUEUED，实际结果异步落资源目录）");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(page);
        variants.add(receipt);
        return oneOfSchema(variants, "按 action 二选一");
    }

    /** 平台链接行（InfrastructurePlatformLinkVO；secret 结构性不存在，只有 hasSecret 位）。 */
    private static Map<String, Object> platformLinkRowProperties() {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("id", integerProperty("记录 id"));
        row.put("platformGroup", property("string", "平台分组"));
        row.put("linkName", property("string", "链接名"));
        row.put("environment", property("string", "环境"));
        row.put("url", property("string", "跳转地址"));
        row.put("account", property("string", "账号（可空）"));
        row.put("hasSecret", booleanProperty("是否已配置凭据（凭据本身结构性不返回）"));
        row.put("remark", property("string", "备注（可空）"));
        row.put("sortNo", integerProperty("排序号（可空）"));
        row.put("updatedBy", property("string", "最近更新人（可空）"));
        row.put("updatedAt", property("string", "最近更新时刻 ISO-8601（可空）"));
        return row;
    }

    private static Map<String, Object> platformLinkOutputSchema() {
        Map<String, Object> row = platformLinkRowProperties();
        // 2026-11-19 P1：list 从全量数组改为分页对象（与 infra_connections.list 的
        // records/total、infra_resources.search 的分页形态同构）——total 让模型知道
        // 有没有下一页，不必靠「本页不满」猜。totalReliable 恒 true：invoker 层
        // 内存全量过滤，计数是真值（见 McpToolInvoker#platformLinkPage 的取舍注释）。
        Map<String, Object> pageProperties = new LinkedHashMap<String, Object>();
        pageProperties.put("total", integerProperty("过滤命中总数（分页前口径）"));
        pageProperties.put("totalReliable", booleanProperty("total 是否精确计数（本工具恒 true）"));
        pageProperties.put("records", arrayOfObjects(row, "平台链接行",
                "action=list：当前页平台链接（过滤/排序/分页后）"));
        Map<String, Object> list = objectSchema(pageProperties,
                "action=list：平台链接过滤分页结果（keyword/environment/platformGroup 过滤 + sortBy/sortOrder 排序）");
        Map<String, Object> written = objectSchema(row, "action=create / update：写后的记录回显");
        Map<String, Object> deletedProperties = new LinkedHashMap<String, Object>();
        deletedProperties.put("deleted", integerProperty("被删除的记录 id"));
        Map<String, Object> deleted = objectSchema(deletedProperties, "action=delete：删除回执");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(list);
        variants.add(written);
        variants.add(deleted);
        return oneOfSchema(variants, "按 action 三选一");
    }

    /** 会话自检（infra_session.session 的 Map，含三档配额块）。 */
    private static Map<String, Object> sessionOutputSchema() {
        Map<String, Object> usageProperties = new LinkedHashMap<String, Object>();
        usageProperties.put("limit", integerProperty("限额"));
        usageProperties.put("used", integerProperty("已用"));
        usageProperties.put("remaining", integerProperty("剩余（不足 0 按 0 计）"));
        Map<String, Object> usage = objectSchema(usageProperties, "一档配额的用量");
        Map<String, Object> quotaProperties = new LinkedHashMap<String, Object>();
        quotaProperties.put("enforced", booleanProperty("该 key 是否受配额约束"));
        quotaProperties.put("note", property("string", "不受约束的原因（enforced=true 时无此字段）"));
        quotaProperties.put("minute", usage);
        quotaProperties.put("day", usage);
        quotaProperties.put("month", usage);
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        properties.put("name", property("string", "key 名称"));
        properties.put("permissions", arrayOfStrings("key 权限串"));
        properties.put("allowWrite", booleanProperty("是否允许写动作"));
        properties.put("source", property("string", "key 来源：store（面板签发）/ config（宿主 yml）"));
        properties.put("allowedTools", arrayOfStrings("工具白名单（空数组=不限）"));
        properties.put("keyId", property("string", "store key 的记录 id（config key 为 null）"));
        properties.put("quota", objectSchema(quotaProperties,
                "三档配额余量（minute/day/month 仅 enforced=true 时出现）"));
        return objectSchema(properties, "action=session：当前 key 的身份/权限/配额回显");
    }

    /** 服务配置中心（五个只读 action 各一支）。 */
    private static Map<String, Object> configCenterOutputSchema() {
        // list-namespaces
        Map<String, Object> namespaceRow = new LinkedHashMap<String, Object>();
        namespaceRow.put("namespaceId", property("string", "命名空间 ID"));
        namespaceRow.put("namespaceName", property("string", "命名空间名"));
        namespaceRow.put("environment", property("string", "所属环境"));
        namespaceRow.put("configCount", integerProperty("可见配置条数（不可得为 -1，不是 0）"));
        namespaceRow.put("scope", property("string", "REGISTERED=登记子集 / ALL=自动发现全集"));
        Map<String, Object> namespaces = arrayOfObjects(namespaceRow, "命名空间行",
                "action=list-namespaces：可见命名空间列表");
        // list-groups
        Map<String, Object> groupRow = new LinkedHashMap<String, Object>();
        groupRow.put("namespaceId", property("string", "所属命名空间 ID"));
        groupRow.put("group", property("string", "分组名"));
        groupRow.put("configCount", integerProperty("该分组配置条数"));
        groupRow.put("staleAfterMillis", integerProperty("距索引过期毫秒数（60s TTL 缓存）"));
        Map<String, Object> groups = arrayOfObjects(groupRow, "分组行",
                "action=list-groups：跨命名空间分组索引（按 keyword 过滤）");
        // list-configs（PageResult）
        Map<String, Object> entryRow = new LinkedHashMap<String, Object>();
        entryRow.put("dataId", property("string", "Data ID"));
        entryRow.put("group", property("string", "分组"));
        entryRow.put("format", property("string", "格式（如 yaml/properties）"));
        entryRow.put("publicGroup", booleanProperty("是否公共分组"));
        entryRow.put("sizeBytes", integerProperty("配置字节数（可空）"));
        Map<String, Object> configPageProperties = new LinkedHashMap<String, Object>();
        configPageProperties.put("total", integerProperty("命中 Data ID 总数"));
        configPageProperties.put("totalReliable", booleanProperty("total 是否精确计数"));
        configPageProperties.put("records", arrayOfObjects(entryRow, "配置条目行",
                "当前页 Data ID 列表"));
        Map<String, Object> configs = objectSchema(configPageProperties,
                "action=list-configs：某命名空间下的 Data ID 分页");
        // get-config
        Map<String, Object> contentProperties = new LinkedHashMap<String, Object>();
        contentProperties.put("namespaceId", property("string", "命名空间 ID"));
        contentProperties.put("group", property("string", "分组"));
        contentProperties.put("dataId", property("string", "Data ID"));
        contentProperties.put("format", property("string", "格式"));
        contentProperties.put("content", property("string", "配置原文（超阈值截断）"));
        contentProperties.put("sizeBytes", integerProperty("原文字节数"));
        contentProperties.put("truncated", booleanProperty("原文是否被截断"));
        contentProperties.put("publicGroup", booleanProperty("是否公共分组"));
        contentProperties.put("masked", booleanProperty("是否被脱敏"));
        Map<String, Object> content = objectSchema(contentProperties,
                "action=get-config：单份配置原文");
        // get-configs（2026-11-19 刀2：批量取原文，逐项隔离失败）
        Map<String, Object> batchRow = new LinkedHashMap<String, Object>();
        batchRow.put("dataId", property("string", "Data ID（与请求 dataIds 顺序对齐）"));
        batchRow.put("content", property("string", "配置原文（该项失败时无此字段）"));
        batchRow.put("format", property("string", "格式（该项失败时无此字段）"));
        batchRow.put("sizeBytes", integerProperty("原文字节数（该项失败时无此字段）"));
        batchRow.put("truncated", booleanProperty("原文是否被截断（该项失败时无此字段）"));
        batchRow.put("masked", booleanProperty("是否被脱敏（该项失败时无此字段）"));
        batchRow.put("error", property("string", "失败短码：NAMESPACE_NOT_VISIBLE / DATA_PLANE_TIMEOUT / "
                + "CONFIG_NOT_FOUND（含分组白名单拒）/ INTERNAL（成功时无此字段）"));
        Map<String, Object> batchProperties = new LinkedHashMap<String, Object>();
        batchProperties.put("records", arrayOfObjects(batchRow, "批量取回行",
                "action=get-configs：逐项结果（成功行与失败行混排，绝不整批连坐）"));
        batchProperties.put("errors", integerProperty("失败条数（records 里带 error 的行数）"));
        Map<String, Object> batch = objectSchema(batchProperties,
                "action=get-configs：批量配置原文（排障对比 5-10 份；逐项隔离失败）");
        // diff
        Map<String, Object> diffLine = new LinkedHashMap<String, Object>();
        diffLine.put("kind", property("string", "行类型：ADDED/REMOVED/CHANGED"));
        diffLine.put("leftNumber", integerProperty("左侧行号"));
        diffLine.put("rightNumber", integerProperty("右侧行号"));
        diffLine.put("left", property("string", "左侧行内容（可空）"));
        diffLine.put("right", property("string", "右侧行内容（可空）"));
        Map<String, Object> diffProperties = new LinkedHashMap<String, Object>();
        diffProperties.put("paired", booleanProperty("两侧是否配对成功——false 绝不可当成「两边一样」"));
        diffProperties.put("pairingRule", property("string", "配对规则说明（可空）"));
        diffProperties.put("leftNamespaceId", property("string", "左侧命名空间 ID"));
        diffProperties.put("leftEnvironment", property("string", "左侧环境"));
        diffProperties.put("leftGroup", property("string", "左侧分组"));
        diffProperties.put("leftDataId", property("string", "左侧 Data ID"));
        diffProperties.put("rightNamespaceId", property("string", "右侧命名空间 ID"));
        diffProperties.put("rightEnvironment", property("string", "右侧环境"));
        diffProperties.put("rightGroup", property("string", "右侧分组"));
        diffProperties.put("rightDataId", property("string", "右侧 Data ID"));
        diffProperties.put("addedLines", integerProperty("新增行数"));
        diffProperties.put("removedLines", integerProperty("删除行数"));
        diffProperties.put("changedLines", integerProperty("变更行数"));
        diffProperties.put("identical", booleanProperty("两侧是否完全一致"));
        diffProperties.put("truncated", booleanProperty("行数超阈值是否截断"));
        diffProperties.put("lines", arrayOfObjects(diffLine, "差异行", "差异明细行列表"));
        Map<String, Object> diff = objectSchema(diffProperties,
                "action=diff：跨环境配置对比");
        List<Map<String, Object>> variants = new ArrayList<Map<String, Object>>();
        variants.add(namespaces);
        variants.add(groups);
        variants.add(configs);
        variants.add(content);
        variants.add(batch);
        variants.add(diff);
        return oneOfSchema(variants, "按 action 六选一（全部只读）");
    }

    /** 统一搜索（分组数组；空关键词/无权限域时为空数组而非报错）。 */
    private static Map<String, Object> unifiedSearchOutputSchema() {
        Map<String, Object> itemProperties = new LinkedHashMap<String, Object>();
        itemProperties.put("objectType", property("string", "对象类型（如 CONNECTION / PLATFORM_LINK）"));
        itemProperties.put("objectKey", property("string", "对象键"));
        itemProperties.put("title", property("string", "标题"));
        itemProperties.put("subtitle", property("string", "副标题"));
        itemProperties.put("environment", property("string", "环境"));
        itemProperties.put("productType", property("string", "产品类型"));
        itemProperties.put("healthState", property("string", "健康状态"));
        Map<String, Object> groupProperties = new LinkedHashMap<String, Object>();
        groupProperties.put("objectType", property("string", "分组类型"));
        groupProperties.put("label", property("string", "分组展示名"));
        groupProperties.put("items", arrayOfObjects(itemProperties, "命中条目", "该分组的命中条目"));
        return arrayOfObjects(groupProperties, "objectType 分组",
                "action=search：按 objectType 分组的命中结果（无关键词或无可检索域时为空数组）");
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

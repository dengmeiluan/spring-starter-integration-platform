package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 资源面（P3）：**只读、只覆盖本 starter 的三个中心**。
 *
 * <p>出处：{@code .recon/mcp-alignment.md} §C.1（{@code resources/*}）与
 * {@code docs/MCP.md} §4.1「读全部放行」。三中心 = 连接目录 / 资源目录 / 平台链接；
 * 服务配置中心以**模板**形态入资源面（{@link #CONFIG_TEMPLATE}，2026-11-19 刀2）：
 * 它是「配置文件原文」，与「目录条目」是两种东西——所以不进 {@code resources/list}
 * 的具体资源列表（客户端会把一份 Nacos 原文当成一个可寻址的资源节点），
 * 而是按「命名空间 + Data ID」的坐标经 {@code resources/read} 精确取原文，
 * 读语义与工具面 {@code infra_config_center.get-config} 完全同源（同一服务、同一套
 * 可见命名空间 / group 白名单 / 原文脱敏守卫，见 {@link McpResourceReader}）。
 *
 * <h3>URI 前缀 {@code infra://} 的理由</h3>
 * 资源 URI 必须是全局唯一的命名空间。用 {@code http(s)} 会暗示「可被外部抓取」，
 * 用相对路径又不合法。{@code infra://} 明确表示「本 starter 自己的虚拟命名空间」，
 * 且与参考实现的 {@code ui://} 区分开（我们不提供 MCP Apps 的 HTML 资源）。
 *
 * <h3>模板与具体资源分开列</h3>
 * MCP 的 {@code resources/list} 只能给「具体、可读」的 URI；带变量的必须走
 * {@code resources/templates/list}（RFC 6570）。混在一起会让客户端把
 * {@code infra://connections/{connectionId}} 当成真的能读的地址。
 */
public final class McpResourceRegistry {

    /** 连接目录（分页列表）。 */
    public static final String CONNECTIONS = "infra://connections";
    /** 资源目录（分页列表）。 */
    public static final String RESOURCES = "infra://resources";
    /** 平台链接（全量列表）。 */
    public static final String PLATFORM_LINKS = "infra://platform-links";

    /** 单连接模板。 */
    public static final String CONNECTION_TEMPLATE = "infra://connections/{connectionId}";
    /** 单资源模板。 */
    public static final String RESOURCE_TEMPLATE = "infra://resources/{resourceKey}";
    /**
     * 单份配置原文模板（2026-11-19 刀2）。RFC 6570 形式：
     * {@code {namespaceId}} / {@code {dataId}} 必填，{@code {?group}} 是可选查询参数
     * （缺省走服务的 DEFAULT_GROUP），读语义与工具面 {@code infra_config_center.get-config}
     * 完全同源，没有任何旁路。
     */
    public static final String CONFIG_TEMPLATE =
            "infra://configs/{namespaceId}/{dataId}{?group}";
    /** 配置原文路径前缀（模板实例化后的形态：{@code infra://configs/<ns>/<dataId>}）。 */
    static final String CONFIGS_PREFIX = "infra://configs/";

    /** 资源读取所需的权限串（与工具面同一套，不放宽）。 */
    static final String CONNECTION_VIEW = "infra:connection:view";
    static final String RESOURCE_VIEW = "infra:resource-locator:view";
    /** 配置原文读取的门禁：与工具面 infra_config_center.get-config 同一权限串。 */
    static final String CONFIG_VIEW = "infra:config:view";

    private static final List<String> CONCRETE = Collections.unmodifiableList(
            Arrays.asList(CONNECTIONS, RESOURCES, PLATFORM_LINKS));

    private McpResourceRegistry() {
    }

    /**
     * {@code resources/list} 的条目。
     *
     * <p>{@code requiredPermission} 不是 MCP 规范字段，而是本仓的诚实补充：
     * 资源面按权限收窄（连接要 {@code infra:connection:view}），客户端看到列表却调不动
     * 是噪声。放在描述里让模型自己避开，比让它撞一次 -32003 更好。
     *
     * <p>2026-11-20 G1 对齐：工具面（McpToolRegistry）已声明凭据口径纪律，资源面描述
     * 同步补句——受限凭据口径的 key 读到的凭据字段按生产纪律脱敏/null，口径详见
     * {@code infra_session} 的 credentialScope 回显。
     */
    public static List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(resource(CONNECTIONS, "infra-connections",
                "连接目录：本 starter 发现到的全部基础设施连接（分页）。只读；秘钥永不出现在资源里。"
                        + "受限凭据口径（credentialScope 非 full）的 key：凭据相关字段为 null"
                        + "是「本 key 无权看」不是「没有」，可用字段按生产纪律脱敏。",
                CONNECTION_VIEW));
        rows.add(resource(RESOURCES, "infra-resource-catalog",
                "资源目录：库/表/Topic/索引等资源分组（BM25 检索分页）。只读。",
                RESOURCE_VIEW));
        rows.add(resource(PLATFORM_LINKS, "infra-platform-links",
                "平台链接：公司内部平台的跳转地址与账号（结构性防泄漏，不含任何秘钥字段）。只读。"
                        + "受限凭据口径（credentialScope 为 meta/endpoint 档）的 key：account 为 null"
                        + "是「本 key 无权看」不是「没有」（url 是入口坐标不是凭据，四档保留）；"
                        + "endpoint-account/full 档保留 account（endpoint-account 正是"
                        + "「最多到账号」的口径天花板）。",
                RESOURCE_VIEW));
        return rows;
    }

    /** {@code resources/templates/list} 的条目（RFC 6570 变量）。 */
    public static List<Map<String, Object>> templates() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(template(CONNECTION_TEMPLATE, "infra-connection",
                "单条连接详情（按 connectionId 精确取）。"
                        + "受限凭据口径（credentialScope 非 full）的 key：endpoint/principal 等"
                        + "凭据坐标字段为 null 是「本 key 无权看」不是「没有」，"
                        + "内容字段按生产纪律脱敏。",
                CONNECTION_VIEW, "connectionId",
                "连接 ID，形如 infra-<digest>；可从 infra://connections 的条目里取"));
        rows.add(template(RESOURCE_TEMPLATE, "infra-resource",
                "单个资源分组的详情（含所在位置与结构变体）。",
                RESOURCE_VIEW, "resourceKey",
                "资源键（resourceKey）；可从 infra://resources 的条目里取"));
        // 2026-11-19 刀2：配置原文入模板面。为什么 mimeType 是 text/plain 而不是
        // application/json：这里声明的是「资源内容的真实类型」——配置原文是文本，
        // 具体格式（yaml/properties/json）随 dataId 扩展名走，读取时 contents[].mimeType
        // 会按 format 精确回报（见 McpResourceReader#configMimeType）。
        List<Map<String, Object>> configArguments = new ArrayList<Map<String, Object>>();
        configArguments.add(argument("namespaceId",
                "命名空间 ID；可从工具 infra_config_center.list-namespaces 取（须对本 key 可见）", true));
        configArguments.add(argument("dataId", "配置的 Data ID；可从 infra_config_center.list-configs 取", true));
        configArguments.add(argument("group",
                "可选分组（RFC 6570 {?group} 查询参数形态）；缺省 DEFAULT_GROUP。"
                        + "分组白名单内的分组才读得到——与工具面同一条守卫", false));
        rows.add(template(CONFIG_TEMPLATE, "infra-config-content",
                "单份配置原文（按命名空间 + Data ID 精确取，可带 {?group} 可选参数）。"
                        + "与 MCP 工具 infra_config_center.get-config 同读语义、同 group 白名单"
                        + "与原文脱敏纪律（生产命名空间默认打码，contents 里 masked=true 如实标注）；"
                        + "受限凭据口径（credentialScope 非 full）的 key：内容无论命名空间"
                        + "一律按生产纪律脱敏（masked 如实标注）。"
                        + "不可见的命名空间一律按「资源不存在」拒绝，不泄露存在性。",
                CONFIG_VIEW, "text/plain", configArguments));
        return rows;
    }

    /** 是否是「具体可读」的 URI 前缀（模板不算）。 */
    public static boolean isConcrete(String uri) {
        if (uri == null) {
            return false;
        }
        return CONNECTIONS.equals(uri) || RESOURCES.equals(uri) || PLATFORM_LINKS.equals(uri)
                || uri.startsWith(CONNECTIONS + "/") || uri.startsWith(RESOURCES + "/");
    }

    /** 读取该 URI 需要的权限串；未知 URI 返回 null（由调用方报「资源不存在」）。 */
    public static String requiredPermission(String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.equals(CONNECTIONS) || uri.startsWith(CONNECTIONS + "/")) {
            return CONNECTION_VIEW;
        }
        if (uri.equals(RESOURCES) || uri.startsWith(RESOURCES + "/")) {
            return RESOURCE_VIEW;
        }
        if (uri.equals(PLATFORM_LINKS)) {
            return RESOURCE_VIEW;
        }
        if (uri.startsWith(CONFIGS_PREFIX)) {
            return CONFIG_VIEW;
        }
        return null;
    }

    /**
     * 从 {@code infra://configs/<namespaceId>/<dataId>} 取坐标；不是该形态返回 null。
     *
     * <p>与 {@link #connectionId(String)} 同款的前缀切除 + 字符串切分（不用 java.net.URI，
     * 理由见那边）。命名空间与 Data ID 在 Nacos 里都不含 {@code /}，按**第一个**斜杠
     * 一分为二：dataId 自身可含点号（app.yaml）但不能含斜杠，多斜杠的形态
     * （infra://configs/a/b/c）把 b/c 整体当 dataId——与 Nacos 的 Data ID 语法一致，
     * 由服务端守卫最终裁决（读不到就是资源不存在），资源面不发明第二套校验。
     */
    public static String[] configRef(String uri) {
        String suffix = suffix(uri, CONFIGS_PREFIX);
        if (suffix == null) {
            return null;
        }
        int slash = suffix.indexOf('/');
        if (slash <= 0 || slash == suffix.length() - 1) {
            // 缺 dataId / 缺 namespaceId / 空段：模板未实例化完整，不算这个资源
            return null;
        }
        return new String[] { suffix.substring(0, slash), suffix.substring(slash + 1) };
    }

    /**
     * 从 {@code infra://connections/{id}} 取 id，其余返回 null。
     *
     * <p>不用 {@code java.net.URI} 解析：{@code {resourceKey}} 里可能出现 {@code #} / {@code ?}
     * 这类对 URI 有特殊含义的字符（资源键是摘要值，但宿主可自定义），
     * 字符串前缀切除比规范化更不容易把合法值判成非法。
     */
    public static String connectionId(String uri) {
        return suffix(uri, CONNECTIONS + "/");
    }

    public static String resourceKey(String uri) {
        return suffix(uri, RESOURCES + "/");
    }

    private static String suffix(String uri, String prefix) {
        if (uri == null || !uri.startsWith(prefix)) {
            return null;
        }
        String value = uri.substring(prefix.length());
        return value.isEmpty() ? null : value;
    }

    private static Map<String, Object> resource(String uri, String name, String description,
                                                String permission) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("uri", uri);
        row.put("name", name);
        row.put("description", description);
        row.put("mimeType", "application/json");
        row.put("requiredPermission", permission);
        return row;
    }

    /** 单参数模板条目（既有两模板用：唯一参数必填）。 */
    private static Map<String, Object> template(String uriTemplate, String name, String description,
                                                String permission, String argument, String argumentDescription) {
        return template(uriTemplate, name, description, permission, "application/json",
                Collections.singletonList(argument(argument, argumentDescription, true)));
    }

    /** 多参数模板条目（刀2 的配置原文模板用：必填/可选按 argument 行自带、mimeType 自报）。 */
    private static Map<String, Object> template(String uriTemplate, String name, String description,
                                                String permission, String mimeType,
                                                List<Map<String, Object>> arguments) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("uriTemplate", uriTemplate);
        row.put("name", name);
        row.put("description", description);
        row.put("mimeType", mimeType);
        row.put("requiredPermission", permission);
        row.put("arguments", arguments);
        return row;
    }

    private static Map<String, Object> argument(String name, String description, boolean required) {
        Map<String, Object> arg = new LinkedHashMap<String, Object>();
        arg.put("name", name);
        arg.put("description", description);
        arg.put("required", Boolean.valueOf(required));
        return arg;
    }
}

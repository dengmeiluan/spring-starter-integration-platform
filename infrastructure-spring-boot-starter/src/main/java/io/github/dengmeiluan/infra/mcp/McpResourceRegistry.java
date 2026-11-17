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
 * 服务配置中心不在资源面里——它是「配置文件原文」，与「目录条目」是两种东西，
 * 混进资源列表会让客户端把一份 Nacos 原文当成一个可寻址的资源节点。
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

    /** 资源读取所需的权限串（与工具面同一套，不放宽）。 */
    static final String CONNECTION_VIEW = "infra:connection:view";
    static final String RESOURCE_VIEW = "infra:resource-locator:view";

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
     */
    public static List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(resource(CONNECTIONS, "infra-connections",
                "连接目录：本 starter 发现到的全部基础设施连接（分页）。只读；秘钥永不出现在资源里。",
                CONNECTION_VIEW));
        rows.add(resource(RESOURCES, "infra-resource-catalog",
                "资源目录：库/表/Topic/索引等资源分组（BM25 检索分页）。只读。",
                RESOURCE_VIEW));
        rows.add(resource(PLATFORM_LINKS, "infra-platform-links",
                "平台链接：公司内部平台的跳转地址与账号（结构性防泄漏，不含任何秘钥字段）。只读。",
                RESOURCE_VIEW));
        return rows;
    }

    /** {@code resources/templates/list} 的条目（RFC 6570 变量）。 */
    public static List<Map<String, Object>> templates() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(template(CONNECTION_TEMPLATE, "infra-connection",
                "单条连接详情（按 connectionId 精确取）。",
                CONNECTION_VIEW, "connectionId",
                "连接 ID，形如 infra-<digest>；可从 infra://connections 的条目里取"));
        rows.add(template(RESOURCE_TEMPLATE, "infra-resource",
                "单个资源分组的详情（含所在位置与结构变体）。",
                RESOURCE_VIEW, "resourceKey",
                "资源键（resourceKey）；可从 infra://resources 的条目里取"));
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
        return null;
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

    private static Map<String, Object> template(String uriTemplate, String name, String description,
                                                String permission, String argument, String argumentDescription) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("uriTemplate", uriTemplate);
        row.put("name", name);
        row.put("description", description);
        row.put("mimeType", "application/json");
        row.put("requiredPermission", permission);
        Map<String, Object> arg = new LinkedHashMap<String, Object>();
        arg.put("name", argument);
        arg.put("description", argumentDescription);
        arg.put("required", Boolean.TRUE);
        row.put("arguments", Collections.singletonList(arg));
        return row;
    }
}

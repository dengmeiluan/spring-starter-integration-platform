package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务卡（P3）：{@code GET /mcp} 与 {@code server/discover} 共用同一份构造逻辑。
 *
 * <p>出处：{@code .recon/mcp-alignment.md} §C.1（服务卡字段清单）与
 * {@code docs/MCP.md} §8.4 P3 验收口径。
 *
 * <h3>为什么 GET 与 server/discover 必须同形</h3>
 * 2026 代客户端会**跳过 initialize** 直接调 {@code server/discover}。如果两份文档形状不同，
 * 就会出现「老客户端看到的工具面与新客户端不一样」这种只在特定客户端复现的鬼故事。
 * 同形意味着只有一处构造逻辑、一处测试。
 *
 * <h3>三个刻意的字段选择</h3>
 * <ul>
 *   <li><b>{@code protocolVersion} 报实现基线而不是最新版</b>（见 {@link McpProtocol}）：
 *       客户端据此决定「能不能用某个新特性」，报最新会诱导它调用我们没实现的方法。</li>
 *   <li><b>{@code instructions} 写死「生产写永不通过」</b>：模型会把它读进上下文，
 *       于是它在决定调什么之前就知道边界——这比撞一次 403 再解释便宜得多。</li>
 *   <li><b>{@code cacheScope: private}</b>：同一 URL 对不同 key 看到的面不同
 *       （工具白名单会收窄），公共缓存会把 A 的面发给 B。</li>
 * </ul>
 *
 * <h3>compact 面只影响 discovery</h3>
 * {@code ?surface=compact} / {@code X-MCP-Surface: compact} 时只保留工具面，
 * 资源/模板/提示词列表置空：GUI 客户端把这三样铺满侧栏时，人连工具名都看不见了。
 * 它**不改变任何权限**——已签发 key 能调什么还是那些，compact 只是少显示两块目录。
 */
public final class McpServerCard {

    private McpServerCard() {
    }

    /**
     * 构造服务卡。
     *
     * @param properties   配置（可为 null → 用默认服务名/版本）
     * @param registry     工具面
     * @param principal    已认证 principal（可为 null = 匿名发现）；非空且带工具白名单时收窄工具面
     * @param compact      精简面：清空资源/模板/提示词列表
     * @param endpointPath 实际端点路径（宿主可能改成 /infra-mcp）
     */
    public static Map<String, Object> build(McpProperties properties, McpToolRegistry registry,
                                            McpPrincipal principal, boolean compact,
                                            String endpointPath) {
        Map<String, Object> card = new LinkedHashMap<String, Object>();
        card.put("mcp", Boolean.TRUE);
        card.put("transport", McpProtocol.TRANSPORT);
        card.put("endpoint", endpointPath == null ? "/mcp" : endpointPath);
        card.put("protocolVersion", McpProtocol.BASELINE);
        card.put("supportedVersions", McpProtocol.SUPPORTED_VERSIONS);
        card.put("serverInfo", serverInfo(properties));
        card.put("capabilities", capabilities());
        card.put("instructions", McpProtocol.INSTRUCTIONS);
        // 生产写禁令在服务卡上实名出现：模型读一次就知道边界在哪
        card.put("productionWrite", "BLOCKED_BY_POLICY");
        card.put("tools", tools(registry, principal));
        card.put("resources", compact ? new ArrayList<Map<String, Object>>() : McpResourceRegistry.list());
        card.put("resourceTemplates",
                compact ? new ArrayList<Map<String, Object>>() : McpResourceRegistry.templates());
        card.put("prompts", compact ? new ArrayList<Map<String, Object>>() : McpPromptRegistry.list());
        card.put("recommendedTools", recommendedTools(registry));
        card.put("ttlMs", Long.valueOf(McpProtocol.TTL_MS));
        card.put("cacheScope", McpProtocol.CACHE_SCOPE);
        card.put("surface", compact ? "compact" : "full");
        return card;
    }

    /**
     * 能力矩阵：只列**真的实现了**的能力。
     *
     * <p>{@code tools.listChanged=false}：工具面跟着 starter 版本走，运行时不会变；
     * {@code resources.subscribe=false}：本服务不推送资源变更订阅（没有长连接）。
     * {@code completion}：{@code completion/complete} 已实现（提示词参数补全），故如实声明。
     */
    public static Map<String, Object> capabilities() {
        Map<String, Object> capabilities = new LinkedHashMap<String, Object>();
        Map<String, Object> tools = new LinkedHashMap<String, Object>();
        tools.put("listChanged", Boolean.FALSE);
        capabilities.put("tools", tools);
        Map<String, Object> resources = new LinkedHashMap<String, Object>();
        resources.put("subscribe", Boolean.FALSE);
        resources.put("listChanged", Boolean.FALSE);
        capabilities.put("resources", resources);
        Map<String, Object> prompts = new LinkedHashMap<String, Object>();
        prompts.put("listChanged", Boolean.FALSE);
        capabilities.put("prompts", prompts);
        capabilities.put("completion", new LinkedHashMap<String, Object>());
        // 2026-11-19 R20：logging/setLevel 已实现（级别存储 + 四级枚举校验），如实声明。
        // 形状是空对象：与 completion 同款——没有可开关的子能力就不编字段。
        capabilities.put("logging", new LinkedHashMap<String, Object>());
        // 2026-11-23 v3.3：**取消能力必须显式声明**——客户端按服务卡判断「这个服务能不能
        // 取消在飞请求」。此前实现了 notifications/cancelled 却没声明，客户端会认为不可取消，
        // 于是永远不会发取消通知，机制等于不存在。同时声明 3 分钟硬上限，让客户端知道
        // 「无需自己设超时，服务端会掐断」，避免双重重试打爆生产中间件。
        Map<String, Object> cancellation = new LinkedHashMap<String, Object>();
        cancellation.put("notification", "notifications/cancelled");
        cancellation.put("hardCeilingMs", McpProtocol.HARD_CEILING_MS);
        // 续传查询方法名也声明出来：客户端不必猜「拿到 taskId 之后该调什么」。
        cancellation.put("resumeMethod", "tasks/get");
        cancellation.put("resultTtlMs", McpTaskStore.RESULT_TTL_MS);
        capabilities.put("cancellation", cancellation);
        return capabilities;
    }

    /** 服务身份（name/version 来自配置，宿主可改成自己的产品名）。 */
    public static Map<String, Object> serverInfo(McpProperties properties) {
        Map<String, Object> serverInfo = new LinkedHashMap<String, Object>();
        serverInfo.put("name", properties == null || properties.getServerName() == null
                ? "infrastructure-console" : properties.getServerName());
        serverInfo.put("version", effectiveVersion(properties));
        return serverInfo;
    }

    /**
     * 报**真实实现版本**，而不是手写常量。
     *
     * <p>此前兜底写死 {@code 2.0.5}、属性默认值也是 {@code 2.0.5}：升到 2.0.138 后
     * 服务卡仍广播 2.0.5（2026-11-25 生产 GET /infra-mcp 实测）。外部 Agent 靠这个字段
     * 判断「对方有什么能力」，版本撒谎比不报更糟——它会让模型按旧能力清单去规划。
     *
     * <p>优先级：宿主显式配置 &gt; jar 清单的 Implementation-Version（开发期无清单时为
     * {@code dev}）。宿主配置始终最高，因为多 starter 共存时它可能想报自己的产品版本。
     */
    static String effectiveVersion(McpProperties properties) {
        if (properties != null && properties.getServerVersion() != null
                && !properties.getServerVersion().trim().isEmpty()) {
            return properties.getServerVersion().trim();
        }
        Package pkg = McpServerCard.class.getPackage();
        String impl = pkg == null ? null : pkg.getImplementationVersion();
        return impl == null || impl.trim().isEmpty() ? "dev" : impl.trim();
    }

    /**
     * 工具面：「签发的范围 = 执行的边界」在 discovery 层也成立。
     *
     * <p>白名单为空的 key（yml bootstrap key 与「签发时未收窄」的 store key）看到全部工具，
     * 与 {@code tools/list} 同一口径；有白名单时在这里就收窄，客户端不会看到一个调不动的工具。
     * 2026-11-19 刀3起与 tools/list 共用 {@link McpToolRegistry#descriptorsVisibleTo}：
     * adminOnly 工具（infra_mcp_admin）对匿名发现与非 ADMIN 角色 key 同样不可见——
     * GET 卡与 POST tools/list 若收窄口径不一致，就会出现「两种客户端看到两种工具面」
     * 的鬼故事（本类注释开头的那条纪律）。
     */
    public static List<Map<String, Object>> tools(McpToolRegistry registry, McpPrincipal principal) {
        if (registry == null) {
            return new ArrayList<Map<String, Object>>();
        }
        return registry.descriptorsVisibleTo(principal);
    }

    /**
     * 推荐工具：先只读三件套（会话自检 → 连接目录 → 资源目录/配置中心）。
     *
     * <p>为什么不是「所有工具都推荐」：AI 客户端通常只展示前几条，
     * 而它第一次调用最需要的恰恰是「确认我用的是哪把 key」与「目录里有什么」，
     * 不是刷新/写入这类重动作。
     */
    static List<Map<String, Object>> recommendedTools(McpToolRegistry registry) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (registry == null) {
            return rows;
        }
        rows.add(recommend("infra_session", Arrays.asList("session"),
                "先确认本次调用用的是哪把 key、有哪些权限、是否可写"));
        rows.add(recommend("infra_connections", Arrays.asList("list"),
                "按关键词/环境定位服务，拿到连接目录"));
        rows.add(recommend("infra_resources", Arrays.asList("search"),
                "按 BM25 检索资源目录（库/表/Topic/索引）"));
        rows.add(recommend("infra_config_center", Arrays.asList("diff"),
                "按 Data ID 对比两套环境的配置差异"));
        // 只推荐注册表里真实存在的工具：推荐一个不存在的名字，客户端会立刻撞 -32601
        List<Map<String, Object>> filtered = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            McpToolDefinition definition = registry.find(String.valueOf(row.get("name")));
            if (definition != null) {
                filtered.add(row);
            }
        }
        return filtered;
    }

    private static Map<String, Object> recommend(String name, List<String> actions, String why) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("name", name);
        row.put("actions", actions);
        row.put("why", why);
        return row;
    }
}

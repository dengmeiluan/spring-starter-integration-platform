package io.github.dengmeiluan.infra.mcp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;

/**
 * MCP 运营面板（只读）：把「MCP 现在暴露了什么、生产写到底能不能出去」变成可验收的事实。
 *
 * <p><b>为什么需要它</b>：MCP 的全部约束此前只写在文档与代码里——运维想知道
 * 「哪个 key 能写」「连接刷新在生产会不会被拦」，只能读文档或自己发请求试。
 * 而「生产写永不出 MCP」是本项目最硬的一条不变量（`McpProductionGuard`），
 * 一条只能靠人相信的不变量，等于没有。
 *
 * <h3>三条刻意的设计约束</h3>
 * <ol>
 *   <li><b>永远不含 token</b>：只给 {@code tokenConfigured} 布尔位。面板本身是一个 HTTP 端点，
 *       把 key 回显出去就等于把认证面复制一份到浏览器的历史记录里。</li>
 *   <li><b>写门禁按「生效值」算，不按「配置值」算</b>：{@code effectiveAllowWrite} =
 *       {@code allowWrite && 服务端允许写}。若将来引入全局写开关，面板显示的仍然是**当下真能写**的答案。</li>
 *   <li><b>生产写一律标记为 BLOCKED_BY_POLICY</b>：不是「建议不要」，是「不可能成功」。
 *       让它在工具面上显式出现，比藏在文档第 4 节有效得多。</li>
 * </ol>
 *
 * <p>纯函数、无 Spring 依赖——因此可以在任何上下文里构造，也便于单元测试逐字断言。
 */
public final class McpAdminOverview {

    /** 生产写禁令的对外口径：不是配置项，是硬编码策略。 */
    static final String PRODUCTION_WRITE_STANCE = "BLOCKED_BY_POLICY";

    private McpAdminOverview() {
    }

    /**
     * 组装面板数据。
     *
     * @param properties 当前 MCP 配置（可为 null = 未启用）
     * @param registry   工具面
     */
    /**
     * 兼容旧的纯函数调用：没有 properties path 时使用协议默认值。
     * 管理端点会调用带 path 的重载，避免 quotehub 这类多 MCP 宿主把实际路径藏掉。
     */
    public static Map<String, Object> of(McpProperties properties, McpToolRegistry registry) {
        return of(properties, registry, properties == null ? "/mcp" : properties.getPath());
    }

    /** 组装面板数据，并如实回报宿主实际配置的 MCP 路径。 */
    public static Map<String, Object> of(McpProperties properties,
                                         McpToolRegistry registry,
                                         String endpointPath) {
        return of(properties, registry, endpointPath, null);
    }

    /**
     * 组装面板数据，并带上「调用者到底有哪些 MCP 权限」的能力矩阵。
     *
     * <p><b>为什么需要矩阵</b>：权限不足时前端只是**默默隐藏按钮**，用户看到的是
     * 「我没有权限」，看不出根因可能是「宿主库里根本没有这一行权限点」——
     * 2026-11-18 就有一位超级管理员因此找不到「签发密钥」：页面上没有任何线索说明
     * 他缺的是 {@code infra:mcp:key:issue} 这个串，而不是「你不是管理员」。
     *
     * <p>矩阵只回答「这个权限串你现在有没有」，不替宿主判断该不该给——
     * 授权仍然属于宿主的角色模型（sys_menu / 角色绑定那套）。
     *
     * @param grantedPermissions 调用者的权限串集合；传 {@code null} 表示**不知道**，
     *                           此时不输出矩阵（宁可不说，也不冤枉谁缺权限）
     */
    public static Map<String, Object> of(McpProperties properties,
                                         McpToolRegistry registry,
                                         String endpointPath,
                                         java.util.Collection<String> grantedPermissions) {
        Map<String, Object> overview = new LinkedHashMap<String, Object>();
        boolean enabled = properties != null && properties.isEnabled();
        overview.put("enabled", enabled);
        overview.put("transport", "streamable-http");
        overview.put("endpoint", endpointPath == null || endpointPath.trim().isEmpty()
                ? "/mcp" : endpointPath.trim());
        overview.put("protocolVersion", McpJsonRpcHandler.PROTOCOL_VERSION);
        overview.put("serverName", properties == null ? null : properties.getServerName());
        // 与 GET /mcp 的服务卡同源（2026-11-25）：面板显示的版本必须是真的实现版本，
        // 否则会与卡片各报一套（此前两处都写死 2.0.5）。
        overview.put("serverVersion", McpServerCard.effectiveVersion(properties));
        // 2026-11-20 G5：透出**解析后的生效**默认口径（wire 名，恒非 null）——签发面板
        // 要能展示「新 key 的缺省档」，回答的是「实际会签出什么」而不是「yml 写了什么」，
        // 所以未配置/配错都解析为 full（与签发链 McpKeyService#defaultCredentialScope 同判）。
        overview.put("defaultCredentialScope", McpCredentialScope.ofStored(
                properties == null ? null : properties.getDefaultCredentialScope()).wireName());
        overview.put("productionWrite", PRODUCTION_WRITE_STANCE);
        overview.put("ipAllowlist", McpIpAllowlistGuard.postureOf(properties));
        overview.put("keys", keys(properties));
        overview.put("tools", tools(registry, properties));
        // P3 的资源面/提示词面必须进管理端 overview：面板的「资源/提示词」读数与工具目录
        // 都读这里。不暴露只有一个后果——页面永远显示「—」，于是已经交付的能力
        // 在运维眼里不存在（这条曾经真发生过：页面还写着「P3 补齐后自动有值」）。
        overview.put("resources", McpResourceRegistry.list());
        overview.put("resourceTemplates", McpResourceRegistry.templates());
        overview.put("prompts", McpPromptRegistry.list());
        overview.put("summary", summary(properties, registry));
        if (grantedPermissions != null) {
            overview.put("permissionMatrix", permissionMatrix(grantedPermissions));
        }
        return overview;
    }

    /**
     * 能力 → 权限串 → 是否已授。
     *
     * <p>只列**后端真的在校验**的权限串（{@link McpKeyPermissions} 里的常量）。
     * 曾经前端还 gate 了一个 {@code infra:mcp:key:audit}，后端从来没定义过它——
     * 那种「前端要求一个无法被授予的权限」是纯粹的误导，矩阵里不收录。
     */
    private static List<Map<String, Object>> permissionMatrix(java.util.Collection<String> granted) {
        Set<String> grantedSet = new LinkedHashSet<String>(granted);
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        rows.add(matrixRow("overview", "查看 MCP 配置面", McpKeyPermissions.OVERVIEW, grantedSet));
        rows.add(matrixRow("issue", "签发 / 轮换密钥", McpKeyPermissions.KEY_ISSUE, grantedSet));
        rows.add(matrixRow("revoke", "撤销密钥", McpKeyPermissions.KEY_REVOKE, grantedSet));
        rows.add(matrixRow("manageAll", "查看/管理他人密钥", McpKeyPermissions.KEY_MANAGE_ALL, grantedSet));
        return rows;
    }

    private static Map<String, Object> matrixRow(String key, String label, String permission, Set<String> granted) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("key", key);
        row.put("label", label);
        row.put("permission", permission);
        row.put("granted", Boolean.valueOf(granted.contains(permission)));
        return row;
    }


    /** key 清单：只有名字、权限串与「能不能真的写」，**没有 token**。 */
    private static List<Map<String, Object>> keys(McpProperties properties) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (properties == null || properties.getKeys() == null) {
            return rows;
        }
        for (McpProperties.Key key : properties.getKeys()) {
            if (key == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("name", key.getName());
            // 只给布尔位：面板是 HTTP 端点，回显 key 等于把认证面复制进浏览器历史
            row.put("tokenConfigured", key.getToken() != null && !key.getToken().isEmpty());
            row.put("permissions", new ArrayList<String>(key.getPermissions()));
            row.put("allowWrite", key.isAllowWrite());
            // 生效值 == 配置值（当前没有全局写开关）；将来加开关时改这里，面板自动跟随
            row.put("effectiveAllowWrite", key.isAllowWrite());
            rows.add(row);
        }
        return rows;
    }

    /**
     * 工具面：每个工具的动作 + 每个写动作的生效策略。
     * 2026-11-20 起透传 inputSchema（与 tools/list 协议描述符同一份定义对象，不复制第二套）
     * ——面板工具册直接展示参数面，前端消费另批交付，这里只保证 JSON 里有 tools[].inputSchema。
     */
    private static List<Map<String, Object>> tools(McpToolRegistry registry, McpProperties properties) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        if (registry == null) {
            return rows;
        }
        for (McpToolDefinition definition : registry.listDefinitions()) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("name", definition.getName());
            row.put("readOnly", definition.isReadOnly());
            row.put("inputSchema", definition.getInputSchema());
            row.put("actions", new ArrayList<String>(definition.getActions()));
            List<Map<String, Object>> actions = new ArrayList<Map<String, Object>>();
            for (String action : definition.getActions()) {
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("action", action);
                item.put("write", isWriteAction(action));
                item.put("productionWrite", isWriteAction(action)
                        ? PRODUCTION_WRITE_STANCE : "NOT_APPLICABLE");
                actions.add(item);
            }
            row.put("actionPolicy", actions);
            rows.add(row);
        }
        return rows;
    }

    /** 读数带三格：key 数 / 其中可写 / 工具数（与页面读数带一一对应），另带资源/模板/提示词计数。 */
    private static Map<String, Object> summary(McpProperties properties, McpToolRegistry registry) {
        int keyCount = 0;
        int writeKeys = 0;
        Set<String> permissionUnion = new LinkedHashSet<String>();
        if (properties != null && properties.getKeys() != null) {
            for (McpProperties.Key key : properties.getKeys()) {
                if (key == null) {
                    continue;
                }
                keyCount += 1;
                if (key.isAllowWrite()) {
                    writeKeys += 1;
                }
                permissionUnion.addAll(key.getPermissions());
            }
        }
        int toolCount = registry == null ? 0 : registry.listDefinitions().size();
        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("keys", keyCount);
        summary.put("writeKeys", writeKeys);
        summary.put("tools", toolCount);
        // 资源/模板/提示词计数与列表同源（同一 static 注册表），不另设可漂移的数字
        summary.put("resources", McpResourceRegistry.list().size());
        summary.put("resourceTemplates", McpResourceRegistry.templates().size());
        summary.put("prompts", McpPromptRegistry.list().size());
        summary.put("permissions", Collections.unmodifiableSet(permissionUnion));
        return summary;
    }

    /**
     * 写动作判定。
     *
     * <p>白名单而不是「非 list 即写」：把 `session` / `diff` 这类只读动作误判成写，
     * 面板就会对运维说谎（显示一个根本不存在的写入口）。
     * 2026-11-20 加 keys-rotate / keys-revoke（infra_mcp_admin 的密钥写动作，
     * 需 confirm=true）：漏标会让面板把「能撤销凭据的入口」显示成只读。
     * 2026-11-21 加 publish-config（infra_config_center 的配置发布写动作，
     * 需 allow-write + infra:config:write + confirm=true）：漏标同理——
     * 「能改生产配置的入口」被显示成只读比多标严重。
     * 2026-11-21 波10 加 delete-config（同工具的配置删除写动作，门禁同款 +
     * expectedMd5 必传）：漏标比 publish-config 更严重——删除不可逆，
     * 「能删生产配置的入口」被显示成只读是最危险的一种说谎。
     * 2026-11-22 波14 加 rollback-config（同工具的配置回滚写动作，门禁同款 +
     * nid/expectedMd5 必传——回滚是覆盖写）：漏标会让「能把历史版本滚回生产」的
     * 入口被显示成只读（W-J1b 收口，判例同上）。
     */
    static boolean isWriteAction(String action) {
        return "refresh".equals(action)
                || "refresh-single".equals(action)
                // 2.0.159：refresh-stale 会重扫测试域中间件——即便 dryRun 只读，
                // 归类按「能触发数据面动作的入口」从严（漏标比宽标危险）。
                || "refresh-stale".equals(action)
                || "create".equals(action)
                || "update".equals(action)
                || "delete".equals(action)
                || "keys-rotate".equals(action)
                || "keys-revoke".equals(action)
                || "publish-config".equals(action)
                || "delete-config".equals(action)
                || "rollback-config".equals(action);
    }
}

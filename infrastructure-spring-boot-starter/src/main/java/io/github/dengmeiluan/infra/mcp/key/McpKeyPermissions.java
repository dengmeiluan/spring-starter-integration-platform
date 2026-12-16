package io.github.dengmeiluan.infra.mcp.key;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * MCP 密钥面用到的权限串与写权限判定。
 *
 * <p><b>为什么单列一个常量类</b>：{@code @PreAuthorize} 的值必须是编译期常量，
 * 散落的字符串字面量一旦有一处拼错，控制器会**永远 403 而不报错**——本仓历史上
 * 漏授 {@code infra:mcp:overview} 就表现成「工具面只剩一行红字」，没人知道是拼写问题。
 * 常量集中 + README 清单登记，是唯一能让宿主照着授权的形态。
 *
 * <h3>三个新权限串的分工</h3>
 * <ul>
 *   <li>{@link #KEY_ISSUE}：签发 / 轮换 / 原地改配额。它是「造出一把新凭据」的能力。</li>
 *   <li>{@link #KEY_REVOKE}：撤销。**刻意与签发分开**：能发不能撤，等于凭据只增不减，
 *       事故时无人能止血；能撤不能发，是「审计员」这种只减不增的角色。</li>
 *   <li>{@link #KEY_MANAGE_ALL}：跨人可见 / 代签。宿主不提供角色模型时，这是 ADMIN 的
 *       唯一可靠投影（见 {@link McpKeyRole#of} 的推导规则）。</li>
 * </ul>
 * 读密钥台账复用既有的 {@link #OVERVIEW}：看配置面 ≠ 能签发，口径与
 * {@code McpAdminController.OVERVIEW_PERMISSION} 保持一致（同一个字符串，一个常量）。
 */
public final class McpKeyPermissions {

    /** 只读查看 MCP 配置面（工具面 / key 台账 / 调用预览）。 */
    public static final String OVERVIEW = "infra:mcp:overview";

    /** 签发 / 轮换 / 改配额。 */
    public static final String KEY_ISSUE = "infra:mcp:key:issue";

    /** 撤销。 */
    public static final String KEY_REVOKE = "infra:mcp:key:revoke";

    /** 跨用户可见与代签（宿主侧的 ADMIN 投影）。 */
    public static final String KEY_MANAGE_ALL = "infra:mcp:key:manage-all";

    /**
     * 「写」权限串集合——key 的 {@code allowWrite} 由它派生。
     *
     * <p>为什么是这几个而不是「非 view 即写」：MCP 的写门禁原本就有三道
     * （allow-write + 权限串 + confirm），{@code allowWrite} 只回答「这把 key 到底被授予了
     * 哪一种写能力」。用白名单可以让 {@code infra:config:view} 这类只读串**不会**
     * 因为名字里没写 view 而被误判，也不会因为将来新增只读串而被误升级成写。
     *
     * <p>2026-11-27 修缺陷：配置中心写权限 {@code infra:config:write}（2026-11-21 波起的
     * publish/delete/rollback 三个动作）原先**漏收**——store key 即便显式授予它，
     * {@code allowWrite()} 仍派生 false，{@code requireWrite} 先于权限检查执行，
     * 三个配置写动作对签发 key 永远不可达（生产实测：config:write 已授 + confirm，
     * 仍回 {@code -32003 allow-write=false}）。补入后不会放宽任何动作：每个写动作
     * 仍各自 {@code requirePermission}，且生产写禁令/命名空间作用域/confirm 不变。
     */
    private static final Set<String> WRITE_PERMISSIONS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "infra:connection:config",
                    "infra:connection:refresh",
                    "infra:resource-locator:config",
                    "infra:resource-locator:refresh",
                    "infra:config:write")));

    private McpKeyPermissions() {
    }

    public static boolean isWritePermission(String permission) {
        return permission != null && WRITE_PERMISSIONS.contains(permission);
    }

    /** 签发时校验：只接受 infra:* 命名空间，避免把宿主自有权限串误当 MCP 权限授出去。 */
    public static boolean isInfraPermission(String permission) {
        return permission != null && permission.startsWith("infra:");
    }

    public static Set<String> writePermissions() {
        return WRITE_PERMISSIONS;
    }
}

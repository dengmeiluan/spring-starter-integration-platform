package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * MCP API-key 认证后的调用主体。permissions 为 infra:* 权限串子集。
 *
 * <p>P1 新增 {@code source}：认证结果要么来自 <b>store</b>（面板签发），要么来自
 * <b>config</b>（宿主 yml 的 bootstrap key）。标注来源不是为了好看——
 * 两者在配额、撤销、审计上的语义完全不同（yml key 不受配额、不落 store、不可撤销），
 * 面板与 {@code infra_session} 若把两者混成一个数字，运维会以为「面板里看不到的 key 不存在」。
 */
public final class McpPrincipal {

    /** 面板签发（经 McpKeyStore）。 */
    public static final String SOURCE_KEY_STORE = "store";

    /** 宿主 yml 声明的 bootstrap key。 */
    public static final String SOURCE_CONFIG = "config";

    private final String name;
    private final Set<String> permissions;
    private final boolean allowWrite;
    private final String source;
    /**
     * 工具白名单；空 = 不限制（yml key 与「签发时未收窄」的 store key）。条目两种形态
     * （2026-11-22，解析单点见 {@link #parseAllowedToolEntry}）：「infra_connections」
     * = 该工具全部 action；「infra_connections:get」= 仅该 action（工具级仍可见，
     * 动作级由 {@link #allowsAction} 派发门收窄）。
     */
    private final List<String> allowedTools;
    /** store key 的主键；yml key 为 null。 */
    private final String keyId;
    /**
     * 凭据口径（2026-11-20）：MCP 连接面按它裁剪凭据坐标字段，四档见
     * {@link McpCredentialScope}。yml key 与存量 store key 一律 FULL（默认档）。
     *
     * <p>2026-11-21 起改为持有完整策略 {@link McpCredentialPolicy}（口径 + 字段白名单
     * + 命名空间作用域）：出口接线只需要这一个对象就能完成连接行裁剪、配置打码参数
     * 与命名空间判定，散着传三样必有出口漏拼。档位经 {@link #getCredentialScope()}
     * 从 policy 读出——单一事实源，两者不可能不一致。
     */
    private final McpCredentialPolicy credentialPolicy;

    /** 兼容旧签名的构造器：yml bootstrap key 语义（source=config、无白名单、无 keyId）。 */
    public McpPrincipal(String name, Set<String> permissions, boolean allowWrite) {
        this(name, permissions, allowWrite, SOURCE_CONFIG,
                Collections.<String>emptyList(), null);
    }

    public McpPrincipal(String name, Set<String> permissions, boolean allowWrite, String source,
                        List<String> allowedTools, String keyId) {
        // 显式转型消歧：7 参构造有 scope/policy 两个重载，裸 null 会「引用不明确」
        this(name, permissions, allowWrite, source, allowedTools, keyId, (McpCredentialScope) null);
    }

    /** 全参构造（2026-11-20 加 credentialScope；旧签名一律委托到这，默认 full）。 */
    public McpPrincipal(String name, Set<String> permissions, boolean allowWrite, String source,
                        List<String> allowedTools, String keyId, McpCredentialScope credentialScope) {
        this(name, permissions, allowWrite, source, allowedTools, keyId,
                credentialScope == null ? null
                        : new McpCredentialPolicy(credentialScope, null, null));
    }

    /**
     * 策略构造（2026-11-21）：policy=null → FULL_POLICY（yml/存量 key 无字段 = 不限制），
     * 与旧七参构造的「null scope → full」同一回落判例。
     */
    public McpPrincipal(String name, Set<String> permissions, boolean allowWrite, String source,
                        List<String> allowedTools, String keyId, McpCredentialPolicy credentialPolicy) {
        this.name = name;
        this.permissions = permissions == null ? Collections.<String>emptySet() : permissions;
        this.allowWrite = allowWrite;
        this.source = source == null ? SOURCE_CONFIG : source;
        this.allowedTools = allowedTools == null
                ? Collections.<String>emptyList() : allowedTools;
        this.keyId = keyId;
        this.credentialPolicy = credentialPolicy == null
                ? McpCredentialPolicy.FULL_POLICY : credentialPolicy;
    }

    public String getName() {
        return name;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    public boolean isAllowWrite() {
        return allowWrite;
    }

    public String getSource() {
        return source;
    }

    public List<String> getAllowedTools() {
        return allowedTools;
    }

    public String getKeyId() {
        return keyId;
    }

    /** 凭据口径（永不为 null；yml/存量 key = full）——从 policy 读出，单一事实源。 */
    public McpCredentialScope getCredentialScope() {
        return credentialPolicy.getCredentialScope();
    }

    /** 完整凭据策略（永不为 null；yml/存量 key = FULL_POLICY 不限制）。 */
    public McpCredentialPolicy getCredentialPolicy() {
        return credentialPolicy;
    }

    public boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }

    /**
     * 白名单条目解析（2026-11-22 action 级白名单，<b>单点</b>——所有消费方走这里，别处
     * 不得再自写 indexOf(':')，两处解析迟早漂移）。条目两种形态：
     * <ul>
     *   <li>{@code infra_connections} = 该工具<b>全部</b> action；</li>
     *   <li>{@code infra_connections:get} = 仅该 action。</li>
     * </ul>
     * 取首个冒号切分（工具名不含冒号，动作名带冒号的异形条目由签发链 400 拦下，这里只做
     * 结构拆分）；条目本身可为既有纯工具形态（语义不变、大小写敏感）。冒号后为空串时
     * fail-closed：空动作名永不等于真实 action，该条目只让工具在 tools/list 可见、
     * 不放行任何动作。
     *
     * @return 长度 1（纯工具条目）或 2（tool:action 条目）的数组
     */
    public static String[] parseAllowedToolEntry(String entry) {
        int separator = entry.indexOf(':');
        if (separator < 0) {
            return new String[] { entry };
        }
        return new String[] { entry.substring(0, separator), entry.substring(separator + 1) };
    }

    /**
     * 工具白名单判定（工具门）：空清单 = 全部工具（与 yml key 的「不设白名单」语义一致）。
     * 条目「tool」与「tool:action」都算该工具在白名单内——action 级收窄是
     * {@link #allowsAction} 的事，工具门只回答「这个工具面不面给这把 key」
     * （tools/list 可见性与本门同判例：列表层不展示调不动的工具，但 action 级条目
     * 意味着该工具至少有一个动作可调，工具本身必须可见）。
     */
    public boolean allowsTool(String tool) {
        if (allowedTools.isEmpty()) {
            return true;
        }
        if (tool == null) {
            return false;
        }
        for (String entry : allowedTools) {
            if (tool.equals(parseAllowedToolEntry(entry)[0])) {
                return true;
            }
        }
        return false;
    }

    /**
     * action 级白名单判定（2026-11-22，派发门）：空清单 = 不限制；该工具存在
     * <b>纯工具条目</b> → 全部 action 放行（既有语义不变）；只有 {@code tool:action}
     * 条目 → 仅命中条目的 action 放行，非命中 action 由调用方按 -32003 拒绝。
     * 工具本身不在白名单时返回 false（正常链路先过 {@link #allowsTool} 工具门，
     * 这里的 false 只是双保险的又一层 fail-closed）。
     */
    public boolean allowsAction(String tool, String action) {
        if (allowedTools.isEmpty()) {
            return true;
        }
        boolean toolLevelEntry = false;
        boolean actionMatched = false;
        for (String entry : allowedTools) {
            String[] parts = parseAllowedToolEntry(entry);
            if (tool == null || !tool.equals(parts[0])) {
                continue;
            }
            if (parts.length == 1) {
                toolLevelEntry = true;
            } else if (action != null && action.equals(parts[1])) {
                actionMatched = true;
            }
        }
        return toolLevelEntry || actionMatched;
    }

    public boolean isStoreKey() {
        return SOURCE_KEY_STORE.equals(source);
    }
}

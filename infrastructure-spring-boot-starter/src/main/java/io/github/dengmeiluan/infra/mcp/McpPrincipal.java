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
    /** 工具白名单；空 = 不限制（yml key 与「签发时未收窄」的 store key）。 */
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

    /** 工具白名单判定：空清单 = 全部工具（与 yml key 的「不设白名单」语义一致）。 */
    public boolean allowsTool(String tool) {
        return allowedTools.isEmpty() || allowedTools.contains(tool);
    }

    public boolean isStoreKey() {
        return SOURCE_KEY_STORE.equals(source);
    }
}

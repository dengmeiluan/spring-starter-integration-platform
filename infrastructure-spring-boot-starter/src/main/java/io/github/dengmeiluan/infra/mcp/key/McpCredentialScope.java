package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.Collections;

/**
 * 单把 key 在 MCP 连接面上能看到多少「凭据坐标」的口径（2026-11-20，四档）。
 *
 * <p>为什么是 key 维度而不是权限串维度：{@code infra:connection:view} 回答「能不能看
 * 连接目录」，而运维真正要控制的第二层是「看到了目录之后，能顺藤摸瓜摸到多深」——
 * 例如外包接入只该知道有哪些连接（meta），排障工单最多给到连接串/账号
 * （endpoint-account），密码口径的揭示（reveal/copy）一律不出。这层边界跟着 key 走，
 * 签发时一次定死，不改 VO 的共享契约（REST 面不受影响）。
 *
 * <p>四档语义（裁剪只作用于 MCP 出参，REST 面不裁）：
 * <ul>
 *   <li>{@link #FULL}：现状口径，全量字段——<b>默认档</b>。存量 key（无该字段）一律
 *       按本档解释，行为零变化；</li>
 *   <li>{@link #ENDPOINT_ACCOUNT}：endpointSummary（连接串摘要）与 principalSummary
 *       （账号摘要）保留，detailFields 置空、allowedRevealFields/allowedCopyFormats
 *       清空——受限 key 不得再揭示；</li>
 *   <li>{@link #ENDPOINT}：仅 endpointSummary，principalSummary 置 null；</li>
 *   <li>{@link #META}：endpointSummary/principalSummary 皆 null——只剩目录元信息
 *       （名称/环境/健康态等）。</li>
 * </ul>
 *
 * <p>存储形态是 wire 名字符串（{@code full} 等）：{@code McpKeyRecord.credentialScope}
 * 落库/JDBC 列/面板回显都用它。null/空白/未知值一律解析为 {@link #FULL}——存量的
 * 无值 key 必须零变化，而「未知的非空值」只能来自绕过签发链的直接改库，攻击者既然
 * 已能改库，置 null 同样能回到 full，这里不再单独造一条报错路径。
 */
public enum McpCredentialScope {

    FULL("full", true, true),
    ENDPOINT_ACCOUNT("endpoint-account", true, true),
    ENDPOINT("endpoint", true, false),
    META("meta", false, false);

    private final String wireName;
    private final boolean revealsEndpoint;
    private final boolean revealsPrincipal;

    McpCredentialScope(String wireName, boolean revealsEndpoint, boolean revealsPrincipal) {
        this.wireName = wireName;
        this.revealsEndpoint = revealsEndpoint;
        this.revealsPrincipal = revealsPrincipal;
    }

    /** 序列化/落库名（McpKeySpec 入参、JDBC 列、面板回显共用）。 */
    public String wireName() {
        return wireName;
    }

    /** 是否允许透出 endpointSummary（连接串摘要）。 */
    public boolean revealsEndpoint() {
        return revealsEndpoint;
    }

    /** 是否允许透出 principalSummary（账号摘要）。 */
    public boolean revealsPrincipal() {
        return revealsPrincipal;
    }

    /**
     * 解析入参/落库值：null/空白/未知 → {@link #FULL}（理由见类注释）。
     * 签发/改口径链需要「报错而不是回落」时用 {@link #parseStrict}。
     */
    public static McpCredentialScope ofStored(String value) {
        McpCredentialScope parsed = parseStrict(value);
        return parsed == null ? FULL : parsed;
    }

    /** 严格解析：null/空白/未知值返回 null，由调用方决定报错形态（对齐 {@code McpKeyRole.parse}）。 */
    public static McpCredentialScope parseStrict(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        for (McpCredentialScope candidate : values()) {
            if (candidate.wireName.equals(value.trim())) {
                return candidate;
            }
        }
        return null;
    }

    /** 合法值全集（报错消息用，声明序即展示序）。 */
    public static String wireNames() {
        StringBuilder names = new StringBuilder();
        for (McpCredentialScope candidate : values()) {
            if (names.length() > 0) {
                names.append(" / ");
            }
            names.append(candidate.wireName);
        }
        return names.toString();
    }

    /**
     * 按本档裁剪连接行（MCP 出参专用）。
     *
     * <p>{@code InfrastructureConnectionVO} 是三中心共享的不可变 VO（REST 同一形状），
     * 不能原地改——这里用 {@code toBuilder()} 构造<b>裁剪副本</b>：FULL 原样返回同一实例
     * （默认档零开销、零行为变化），其余档只动五个字段
     * （endpointSummary/principalSummary/detailFields/allowedRevealFields/allowedCopyFormats），
     * 目录元信息（名称/环境/健康/配额位）一律保留——口径裁的是「凭据坐标」，不是「目录可见性」。
     */
    public InfrastructureConnectionVO applyTo(InfrastructureConnectionVO row) {
        if (row == null || this == FULL) {
            return row;
        }
        InfrastructureConnectionVO.InfrastructureConnectionVOBuilder builder = row.toBuilder()
                .detailFields(Collections.<String, String>emptyMap())
                .allowedRevealFields(Collections.<String>emptyList())
                .allowedCopyFormats(Collections.<String>emptyList());
        if (!revealsEndpoint) {
            builder.endpointSummary(null);
        }
        if (!revealsPrincipal) {
            builder.principalSummary(null);
        }
        return builder.build();
    }
}

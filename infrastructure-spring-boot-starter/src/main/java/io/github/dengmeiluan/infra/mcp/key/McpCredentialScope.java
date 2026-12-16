package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单把 key 在 MCP 连接面上能看到多少「凭据坐标」的口径（四档）。
 *
 * <p>为什么是 key 维度而不是权限串维度：{@code infra:connection:view} 回答「能不能看
 * 连接目录」，而运维真正要控制的第二层是「看到了目录之后，能顺藤摸瓜摸到多深」——
 * 例如外包接入只该知道有哪些连接（meta），常规排障默认仅给连接坐标（endpoint），
 * 需要账号摘要时显式授予 endpoint-account 或 full，密码口径的揭示（reveal/copy）一律不出。
 * 这层边界跟着 key 走，签发时一次定死，不改 VO 的共享契约（REST 面不受影响）。
 *
 * <p>四档语义（裁剪只作用于 MCP 出参，REST 面不裁）：
 * <ul>
 *   <li>{@link #FULL}：全量字段（显式授予时生效）；</li>
 *   <li>{@link #ENDPOINT_ACCOUNT}：endpointSummary（连接串摘要）与 principalSummary
 *       （账号摘要）保留；detailFields 仅保留 ∩ 档允许族（{@link McpKeyFieldCatalog#ENDPOINT_FIELDS} ∪
 *       {@link McpKeyFieldCatalog#PRINCIPAL_FIELDS}）；allowedRevealFields/allowedCopyFormats 清空
 *       ——受限 key 不得再揭示；</li>
 *   <li>{@link #ENDPOINT}：<b>默认档（{@link #DEFAULT_SCOPE}，secure-by-default）</b>，
 *       仅 endpointSummary，principalSummary 置 null；档允许族 = 连接坐标族；</li>
 *   <li>{@link #META}：endpointSummary/principalSummary 皆 null，档允许族 = 空集
 *       ——只剩目录元信息（名称/环境/健康态等）。</li>
 * </ul>
 *
 * <p><b>档允许族是「只收不放」的上限</b>：fieldAllowlist/scopeOverrides 只能在
 * {@link #allowedDetailFields()} 之上做交集，任何配置不能比所在档更宽；密码类字段
 * 不在三个族的白名单里，档裁剪即结构性排除（{@link McpCredentialPolicy} 出口层
 * 另有运行期双保险）。
 *
 * <p>存储形态是 wire 名字符串（{@code endpoint} 等）：{@code McpKeyRecord.credentialScope}
 * 落库/JDBC 列/面板回显都用它。null/空白解析为 {@link #DEFAULT_SCOPE}（{@link #ENDPOINT}），
 * 未知非空值 fail-closed 回落 {@link #META}（见 {@link #fromWire(String)}），
 * 显式存储的 {@code full} 仍按显式值生效。
 */
public enum McpCredentialScope {

    FULL("full", true, true),
    ENDPOINT_ACCOUNT("endpoint-account", true, true),
    ENDPOINT("endpoint", true, false),
    META("meta", false, false);

    /** 开源默认凭据口径（secure-by-default）：仅连接坐标，不暴露账号与明文口令。 */
    public static final McpCredentialScope DEFAULT_SCOPE = ENDPOINT;

    private final String wireName;
    private final boolean revealsEndpoint;
    private final boolean revealsPrincipal;

    /**
     * endpoint-account 档允许族（坐标族 ∪ 账号族，不可变）。静态预计算而不是
     * {@link #allowedDetailFields()} 里现拼：applyTo 是逐行热路径，族是枚举级常量。
     */
    private static final Set<String> ENDPOINT_ACCOUNT_FIELDS;

    static {
        LinkedHashSet<String> union = new LinkedHashSet<String>(McpKeyFieldCatalog.ENDPOINT_FIELDS);
        union.addAll(McpKeyFieldCatalog.PRINCIPAL_FIELDS);
        ENDPOINT_ACCOUNT_FIELDS = Collections.unmodifiableSet(union);
    }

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
     * 解析存储/缺省口径：null/空白 → {@link #DEFAULT_SCOPE}（{@code endpoint}，不默认暴露明文凭据）；
     * 非空但未知 → {@link #META}（fail-closed，绝不静默放大为 {@code full}）。
     * 签发/改口径链需要「报错而不是回落」时用 {@link #parseStrict}。
     */
    public static McpCredentialScope ofStored(String value) {
        return resolveDefault(value);
    }

    /**
     * 解析全局默认口径配置：null/空白 → {@link #DEFAULT_SCOPE}（{@code endpoint}）；
     * 非空但未知 → {@link #META}（fail-closed 收窄，禁止误配静默放大到明文凭据）。
     */
    public static McpCredentialScope resolveDefault(String value) {
        if (value == null || value.trim().isEmpty()) {
            return DEFAULT_SCOPE;
        }
        McpCredentialScope parsed = parseStrict(value);
        return parsed == null ? META : parsed;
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
     * 档允许的 detailFields 字段族（档内明细语义，2026-11-22）：本档最多能看到的明细键集。
     * <ul>
     *   <li>FULL → null（不限制，即 {@link McpKeyFieldCatalog} 合法全集）；</li>
     *   <li>ENDPOINT_ACCOUNT → 坐标族 ∪ 账号族（连接串+账号）；</li>
     *   <li>ENDPOINT → 坐标族；</li>
     *   <li>META → 空集。</li>
     * </ul>
     * 这是「只收不放」的上限：allowlist/override 交集只能比它更窄。返回的集合不可变，
     * 调用方不得改（改了等于改全 key 的边界）。
     */
    public Set<String> allowedDetailFields() {
        switch (this) {
            case FULL:
                return null;
            case ENDPOINT_ACCOUNT:
                return ENDPOINT_ACCOUNT_FIELDS;
            case ENDPOINT:
                return McpKeyFieldCatalog.ENDPOINT_FIELDS;
            case META:
            default:
                return Collections.emptySet();
        }
    }

    /** 档是否允许该 detailFields 键（FULL 不限制；其余按 {@link #allowedDetailFields()} 成员判定）。 */
    public boolean allowsDetailField(String field) {
        if (field == null) {
            return false;
        }
        Set<String> allowed = allowedDetailFields();
        return allowed == null || allowed.contains(field);
    }

    /**
     * 按本档裁剪连接行（MCP 出参专用）。
     *
     * <p>{@code InfrastructureConnectionVO} 是三中心共享的不可变 VO（REST 同一形状），
     * 不能原地改——这里用 {@code toBuilder()} 构造<b>裁剪副本</b>：FULL 原样返回同一实例
     * （默认档零开销、零行为变化），其余档动五个字段
     * （endpointSummary/principalSummary/detailFields/allowedRevealFields/allowedCopyFormats）
     * 与 observedFieldNames，目录元信息（名称/环境/健康/配额位）一律保留——口径裁的是
     * 「凭据坐标」，不是「目录可见性」。
     *
     * <p><b>档内明细（2026-11-22）</b>：detailFields/observedFieldNames 按
     * {@link #allowedDetailFields()} 族裁剪而不是整档清空——字段名与字段值同口径
     * （保留「观测到 username 但明细里没有」就是自相矛盾）。密码类键不在任何族内，
     * 族裁剪即结构性排除。
     */
    public InfrastructureConnectionVO applyTo(InfrastructureConnectionVO row) {
        if (row == null || this == FULL) {
            return row;
        }
        Set<String> allowed = allowedDetailFields();
        Map<String, String> details = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : row.getDetailFields().entrySet()) {
            if (allowed.contains(entry.getKey())) {
                details.put(entry.getKey(), entry.getValue());
            }
        }
        List<String> observed = new ArrayList<String>();
        for (String name : row.getObservedFieldNames()) {
            if (allowed.contains(name)) {
                observed.add(name);
            }
        }
        InfrastructureConnectionVO.InfrastructureConnectionVOBuilder builder = row.toBuilder()
                .detailFields(details)
                .observedFieldNames(observed)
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

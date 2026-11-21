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
 * 单把 key 的完整凭据策略（2026-11-21）：{@code credentialScope}（四档粗裁）+
 * {@code fieldAllowlist}（字段级白名单）+ {@code namespaces}（命名空间作用域）。
 *
 * <p><b>为什么把三样合成一个对象而不是散着传</b>：三者的语义是同一条判定链
 * （「这把 key 能看到什么」），出口接线（invoker 四出口/连接三点/ResourceReader）
 * 只需要持有一个 policy 就能完成连接行裁剪、配置打码参数与命名空间判定——
 * 散着传意味着每个出口自己拼一遍「先 scope 后 allowlist」，漏拼的出口就是旁路。
 *
 * <h3>语义（只收不放）</h3>
 * <ul>
 *   <li><b>fieldAllowlist</b>：null/空 = 不限制；非空 = 白名单交集——
 *       可见字段 = 档允许 ∩ allowlist，<b>allowlist 永远不能比所在档更宽</b>
 *       （非 full 档先被 {@link McpCredentialScope#applyTo} 清空 detailFields，
 *       交集只能更少）。密码类字段不进目录（校验层 400），这里不再二次防御；</li>
 *   <li><b>namespaces</b>：null/空 = 不限制；非空 = key 只能触达所列 namespaceId。
 *       仅约束连接/配置两面；资源面数据模型无 ns 列，不适用（诚实边界，
 *       见 scope-preview 的 notes）；</li>
 *   <li><b>摘要按族归零</b>：allowlist 交集后，{@code endpointSummary} 在
 *       {@link McpKeyFieldCatalog#ENDPOINT_FIELDS} ∩ allowlist 为空时置 null，
 *       {@code principalSummary} 在 {@link McpKeyFieldCatalog#PRINCIPAL_FIELDS}
 *       ∩ allowlist 为空时置 null——摘要与字段必须同口径，否则「字段都收了、
 *       摘要还躺在第一屏」就是自相矛盾。</li>
 * </ul>
 */
public final class McpCredentialPolicy {

    /** 不限制策略：full 档、无 allowlist、无命名空间（yml/存量 key 的等价物）。 */
    public static final McpCredentialPolicy FULL_POLICY =
            new McpCredentialPolicy(McpCredentialScope.FULL, null, null);

    private final McpCredentialScope credentialScope;
    /** null = 不限制（空集归一为 null，两者语义等价、只留一种表示）。 */
    private final Set<String> fieldAllowlist;
    /** null = 不限制。 */
    private final Set<String> namespaces;

    public McpCredentialPolicy(McpCredentialScope credentialScope,
                               Set<String> fieldAllowlist, Set<String> namespaces) {
        this.credentialScope = credentialScope == null ? McpCredentialScope.FULL : credentialScope;
        this.fieldAllowlist = normalize(fieldAllowlist);
        this.namespaces = normalize(namespaces);
    }

    /** null/空集 → null（不限制）；非空 → 不可变副本。 */
    private static Set<String> normalize(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return Collections.unmodifiableSet(new LinkedHashSet<String>(values));
    }

    /**
     * 从 key 记录装配：yml key 与存量 key（无字段）→ 不限制；
     * 口径 null/未知按 full（与 {@link McpCredentialScope#ofStored} 同判例）。
     */
    public static McpCredentialPolicy fromKey(McpKeyRecord record) {
        if (record == null) {
            return FULL_POLICY;
        }
        return new McpCredentialPolicy(McpCredentialScope.ofStored(record.getCredentialScope()),
                record.getFieldAllowlist() == null ? null
                        : new LinkedHashSet<String>(record.getFieldAllowlist()),
                record.getNamespaces() == null ? null
                        : new LinkedHashSet<String>(record.getNamespaces()));
    }

    /** 档位（永不为 null）。 */
    public McpCredentialScope getCredentialScope() {
        return credentialScope;
    }

    /** 字段白名单（null = 不限制；不可变）。 */
    public Set<String> getFieldAllowlist() {
        return fieldAllowlist;
    }

    /** 命名空间作用域（null = 不限制；不可变）。 */
    public Set<String> getNamespaces() {
        return namespaces;
    }

    /**
     * 裁剪连接行（MCP 出参专用）：先 {@link McpCredentialScope#applyTo} 按档粗裁
     * （full 原样、其余清 detailFields/揭示位并按档置空摘要），再按 allowlist 交集
     * （detailFields / observedFieldNames 过滤 + 两摘要按族归零）。
     * 目录元信息（名称/环境/健康位）不动——口径裁的是凭据坐标，不是目录可见性。
     */
    public InfrastructureConnectionVO applyTo(InfrastructureConnectionVO row) {
        if (row == null) {
            return null;
        }
        InfrastructureConnectionVO scoped = credentialScope.applyTo(row);
        if (fieldAllowlist == null) {
            return scoped;
        }
        Map<String, String> details = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : scoped.getDetailFields().entrySet()) {
            if (fieldAllowlist.contains(entry.getKey())) {
                details.put(entry.getKey(), entry.getValue());
            }
        }
        List<String> observed = new ArrayList<String>();
        for (String name : scoped.getObservedFieldNames()) {
            if (fieldAllowlist.contains(name)) {
                observed.add(name);
            }
        }
        InfrastructureConnectionVO.InfrastructureConnectionVOBuilder builder = scoped.toBuilder()
                .detailFields(details)
                .observedFieldNames(observed);
        if (intersectionEmpty(McpKeyFieldCatalog.ENDPOINT_FIELDS)) {
            builder.endpointSummary(null);
        }
        if (intersectionEmpty(McpKeyFieldCatalog.PRINCIPAL_FIELDS)) {
            builder.principalSummary(null);
        }
        return builder.build();
    }

    /** allowlist 与指定族交集是否为空（allowlist 为 null = 不限制 = 非空语义）。 */
    private boolean intersectionEmpty(Set<String> family) {
        if (fieldAllowlist == null) {
            return false;
        }
        for (String field : fieldAllowlist) {
            if (family.contains(field)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 字段可见性（detailFields 词汇）：档允许 AND（allowlist null 或字段 ∈ allowlist）。
     * 非 full 档一律 false——该档 detailFields 已被清空，allowlist 只能收不能放。
     */
    public boolean fieldVisible(String field) {
        if (field == null || credentialScope != McpCredentialScope.FULL) {
            return false;
        }
        return fieldAllowlist == null || fieldAllowlist.contains(field);
    }

    /**
     * 命名空间判定：作用域 null/空 = 不限制（真）；非空 = namespaceId 必须在所列集合。
     * namespaceId 为 null 的行（非 nacos 类连接无 ns）不属于任何所列命名空间 → false
     * （fail-closed：签发人明确圈了范围，就该把「圈外的一切」挡住）。
     */
    public boolean namespaceAllowed(String namespaceId) {
        if (namespaces == null) {
            return true;
        }
        return namespaceId != null && namespaces.contains(namespaceId);
    }
}

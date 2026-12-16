package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单把 key 的完整凭据策略（2026-11-21）：{@code credentialScope}（四档粗裁）+
 * {@code fieldAllowlist}（字段级白名单）+ {@code namespaces}（命名空间作用域）+
 * {@code scopeOverrides}（按连接粒度的口径覆盖，2026-11-21 波8）。
 *
 * <p><b>为什么把这几样合成一个对象而不是散着传</b>：它们的语义是同一条判定链
 * （「这把 key 能看到什么」），出口接线（invoker 四出口/连接三点/ResourceReader）
 * 只需要持有一个 policy 就能完成连接行裁剪、配置打码参数与命名空间判定——
 * 散着传意味着每个出口自己拼一遍「先 scope 后 allowlist」，漏拼的出口就是旁路。
 *
 * <h3>语义（只收不放）</h3>
 * <ul>
 *   <li><b>档内明细（2026-11-22）</b>：detailFields 可见 = 档允许族 ∩ 有效 allowlist。
 *       档允许族由 {@link McpCredentialScope#allowedDetailFields()} 给出（full=全集、
 *       endpoint-account=坐标∪账号、endpoint=坐标、meta=空）——非 full 档不再整档清空
 *       明细，用户诉求「最多能查到连接串/账号」在 endpoint-account 档可以拿到
 *       url/host/username 等<b>明细字段值</b>（此前只有摘要）；</li>
 *   <li><b>fieldAllowlist</b>：null/空 = 不额外收窄（明细 = 原始 ∩ 档允许族）；
 *       非空 = 白名单再交集——可见字段 = 档允许族 ∩ allowlist，
 *       <b>allowlist 永远不能比所在档更宽</b>（交集只能在档允许族之上更少）。
 *       密码类字段不进目录（签发链 400 是第一道），applyTo 出口层仍按
 *       {@link McpKeyFieldCatalog#isSecretField} 再滤一次（运行期双保险）；</li>
 *   <li><b>namespaces</b>：null/空 = 不限制；非空 = key 只能触达所列 namespaceId。
 *       仅约束连接/配置两面；资源面数据模型无 ns 列，不适用（诚实边界，
 *       见 scope-preview 的 notes）；</li>
 *   <li><b>scopeOverrides（按连接粒度覆盖）</b>：null/空 = 不启用；非空时每条形如
 *       {@code {match:{productType|environment|connectionId|tool|action}, fieldAllowlist:[..],
 *       expiresAt:iso}}——按**连接行上下文**（productType/environment/connectionId）与
 *       **调用上下文**（tool/action，2026-11-22 新增：带这两个键的条目只在
 *       {@link #applyTo(InfrastructureConnectionVO, String, String)} 传入等值工具/动作
 *       上下文时命中）命中后取「基线 allowlist ∩ 命中条目 allowlist」为该行的有效口径。
 *       <b>只收不放</b>：override 不能比基线宽（交集语义钉死；基线 null=不限制时
 *       override 的任何非空清单都是收窄——但仍在档允许族之内，档是上限）。
 *       expiresAt 已过的条目整条忽略（到期=回到基线，不是失效整把 key）。
 *       密码类字段进不了 override 的清单（签发链 400，与基线 allowlist 同一条拒绝链
 *       ——密码红线任何口径/覆盖不可见）；</li>
 *   <li><b>摘要按族归零</b>：allowlist 交集后（含 override 命中行的有效口径），
 *       {@code endpointSummary} 在 {@link McpKeyFieldCatalog#ENDPOINT_FIELDS} ∩
 *       有效 allowlist 为空时置 null，{@code principalSummary} 在
 *       {@link McpKeyFieldCatalog#PRINCIPAL_FIELDS} ∩ 有效 allowlist 为空时置 null
 *       ——摘要与字段必须同口径，否则「字段都收了、摘要还躺在第一屏」就是自相矛盾。
 *       摘要的档位可见性（{@code revealsEndpoint/revealsPrincipal}）先于归零判定，
 *       两层取更严者。</li>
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
    /**
     * 环境作用域（2026-11-24）：null = 不限制；非空（小写归一）= 只能触达所列环境。
     * 与 namespaces 同判例：下推到查询 WHERE，不在拿到结果后滤行（total 必须同口径）。
     */
    private final Set<String> environments;
    /**
     * 已解析的按连接粒度覆盖条目（2026-11-21 波8）：不可变副本，空清单归一为 null
     * （与 allowlist 的「不限制」表示同判例）。解析（match 键/时间戳）在构造期完成，
     * applyTo 热路径只做等值比较——签发链已 400 掉非法形状，这里的解析只做防御性容忍
     * （异形条目按「无此条目」处理，绝不放大）。
     */
    private final List<ScopeOverride> scopeOverrides;

    /**
     * 解析后的覆盖条目：match 五键至少一个（构造期保证）、allowlist null=该条不收窄。
     * tool/action（2026-11-22）是调用上下文键：非 null 时只在
     * {@link #applyTo(InfrastructureConnectionVO, String, String)} 传入等值上下文时命中，
     * 旧出口（单参 applyTo，等价传 null）永不命中这两键——行为向后兼容。
     */
    static final class ScopeOverride {
        final String productType;
        final String environment;
        final String connectionId;
        /** 调用上下文键：当前工具名（如 infra_connections）；null = 不按 tool 匹配。 */
        final String tool;
        /** 调用上下文键：当前动作名（如 get）；null = 不按 action 匹配。 */
        final String action;
        final Set<String> fieldAllowlist;

        ScopeOverride(String productType, String environment, String connectionId,
                      String tool, String action, Set<String> fieldAllowlist) {
            this.productType = productType;
            this.environment = environment;
            this.connectionId = connectionId;
            this.tool = tool;
            this.action = action;
            this.fieldAllowlist = fieldAllowlist;
        }

        /**
         * 行/调用上下文命中判定：已给的 match 键全部等值命中才算（缺省键不参与判定，
         * 大小写敏感——与现有三键同判例）。tool/action 为 null 的上下文（旧出口）
         * 命不中带对应键的条目：签发人圈定了「仅该工具生效」，无上下文就是不在圈内。
         */
        boolean matches(String rowProductType, String rowEnvironment, String rowConnectionId,
                        String tool, String action) {
            if (productType != null && !productType.equals(rowProductType)) {
                return false;
            }
            if (environment != null && !environment.equals(rowEnvironment)) {
                return false;
            }
            if (connectionId != null && !connectionId.equals(rowConnectionId)) {
                return false;
            }
            if (this.tool != null && !this.tool.equals(tool)) {
                return false;
            }
            if (this.action != null && !this.action.equals(action)) {
                return false;
            }
            return true;
        }
    }

    public McpCredentialPolicy(McpCredentialScope credentialScope,
                               Set<String> fieldAllowlist, Set<String> namespaces) {
        // overrides=null → parseOverrides 短路返回 null，now 传 0 不会被读到（防御性占位）
        this(credentialScope, fieldAllowlist, namespaces, null, 0L);
    }

    /**
     * 带按连接粒度覆盖的构造（2026-11-21 波8）：raw 为 wire 形状
     * （List&lt;Map&lt;String,Object&gt;&gt;），构造期解析。now 用于 expiresAt 过期条目
     * 忽略——时钟注入判例同 McpKeyService 的 clock（测试要能「推进时间」）。
     */
    public McpCredentialPolicy(McpCredentialScope credentialScope,
                               Set<String> fieldAllowlist, Set<String> namespaces,
                               List<Map<String, Object>> scopeOverrides, long now) {
        this(credentialScope, fieldAllowlist, namespaces, null, scopeOverrides, now);
    }

    /**
     * 全参构造（2026-11-24 加环境作用域）：{@code environments} 与 namespaces 同判例，
     * 小写归一；null/空 = 不限制。
     */
    public McpCredentialPolicy(McpCredentialScope credentialScope,
                               Set<String> fieldAllowlist, Set<String> namespaces,
                               Set<String> environments,
                               List<Map<String, Object>> scopeOverrides, long now) {
        this.credentialScope = credentialScope == null ? McpCredentialScope.DEFAULT_SCOPE : credentialScope;
        this.fieldAllowlist = normalize(fieldAllowlist);
        this.namespaces = normalize(namespaces);
        this.environments = normalize(environments, true);
        this.scopeOverrides = parseOverrides(scopeOverrides, now);
    }

    private static Set<String> normalize(Set<String> values, boolean lowerCase) {
        Set<String> normalized = normalize(values);
        if (normalized == null || !lowerCase) {
            return normalized;
        }
        Set<String> lowered = new LinkedHashSet<String>();
        for (String value : normalized) {
            lowered.add(value.toLowerCase(java.util.Locale.ROOT));
        }
        return java.util.Collections.unmodifiableSet(lowered);
    }

    /** null/空集 → null（不限制）；非空 → 不可变副本。 */
    private static Set<String> normalize(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return Collections.unmodifiableSet(new LinkedHashSet<String>(values));
    }

    /**
     * wire 形状 → 解析条目（不可变）：过期（expiresAt ≤ now）与异形条目直接丢弃——
     * 运行期不是报错的地方（签发链已 400），这里的丢弃语义是「该条目不生效」而非「整把
     * key 拒绝服务」。fieldAllowlist 缺省/空的条目保留但 allowlist=null（命中也不收窄，
     * 与「match-only 条目无效果」的诚实语义一致，计数/回显仍能看到它）。
     */
    private static List<ScopeOverride> parseOverrides(List<Map<String, Object>> raw, long now) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        List<ScopeOverride> parsed = new ArrayList<ScopeOverride>();
        for (Map<String, Object> entry : raw) {
            if (entry == null) {
                continue;
            }
            Map<?, ?> match = entry.get("match") instanceof Map
                    ? (Map<?, ?>) entry.get("match") : null;
            String productType = matchText(match, "productType");
            String environment = matchText(match, "environment");
            String connectionId = matchText(match, "connectionId");
            String tool = matchText(match, "tool");
            String action = matchText(match, "action");
            if (productType == null && environment == null && connectionId == null
                    && tool == null && action == null) {
                // match 五键全缺 = 永真覆盖（会命中一切行）——签发链 400，这里防御性丢弃
                continue;
            }
            Set<String> allowlist = null;
            if (entry.get("fieldAllowlist") instanceof List) {
                Set<String> candidate = new LinkedHashSet<String>();
                for (Object field : (List<?>) entry.get("fieldAllowlist")) {
                    if (field != null && !String.valueOf(field).trim().isEmpty()) {
                        candidate.add(String.valueOf(field).trim());
                    }
                }
                allowlist = candidate.isEmpty() ? null : candidate;
            }
            Long expiresAt = parseIsoMillis(entry.get("expiresAt"));
            if (expiresAt != null && now >= expiresAt.longValue()) {
                // 已过期：条目整条忽略（到期=回到基线口径，不是把整把 key 打死）
                continue;
            }
            parsed.add(new ScopeOverride(productType, environment, connectionId, tool, action, allowlist));
        }
        return parsed.isEmpty() ? null : Collections.unmodifiableList(parsed);
    }

    /** match 键取值：非空白字符串才有效（空白 match 键按缺省处理）。 */
    private static String matchText(Map<?, ?> match, String key) {
        if (match == null) {
            return null;
        }
        Object value = match.get(key);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    /** ISO-8601（Instant.parse 词汇，如 2026-12-01T00:00:00Z）→ epoch 毫秒；异形返回 null。 */
    private static Long parseIsoMillis(Object value) {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(Instant.parse(((String) value).trim()).toEpochMilli());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /**
     * 从 key 记录装配：yml key 与存量 key（无字段）→ 不限制；
     * 口径 null/未知按 full（与 {@link McpCredentialScope#ofStored} 同判例）。
     * override 的过期评估用系统时钟（认证链逐请求装配，取当下即正确；测试用
     * {@link #fromKey(McpKeyRecord, long)} 注入时钟）。
     */
    public static McpCredentialPolicy fromKey(McpKeyRecord record) {
        return fromKey(record, System.currentTimeMillis());
    }

    /** 同 {@link #fromKey(McpKeyRecord)}，时钟可注入（override expiresAt 判定用）。 */
    public static McpCredentialPolicy fromKey(McpKeyRecord record, long now) {
        if (record == null) {
            return FULL_POLICY;
        }
        return new McpCredentialPolicy(McpCredentialScope.ofStored(record.getCredentialScope()),
                record.getFieldAllowlist() == null ? null
                        : new LinkedHashSet<String>(record.getFieldAllowlist()),
                record.getNamespaces() == null ? null
                        : new LinkedHashSet<String>(record.getNamespaces()),
                normalizeEnvironments(record.getEnvironments()),
                record.getScopeOverrides(), now);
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

    /** 环境作用域（null = 不限制；不可变；小写归一）。 */
    public Set<String> getEnvironments() {
        return environments;
    }

    static Set<String> normalizeEnvironments(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return null;
        }
        Set<String> normalized = new LinkedHashSet<String>();
        for (String item : requested) {
            if (item == null || item.trim().isEmpty()) {
                continue;
            }
            normalized.add(item.trim().toLowerCase(java.util.Locale.ROOT));
        }
        return normalized.isEmpty() ? null : java.util.Collections.unmodifiableSet(normalized);
    }

    /** 已解析的按连接粒度覆盖条目数（0 = 未启用；面板摘要/试算回显用）。 */
    public int getScopeOverrideCount() {
        return scopeOverrides == null ? 0 : scopeOverrides.size();
    }

    /**
     * 裁剪连接行（MCP 出参专用）：先 {@link McpCredentialScope#applyTo} 按档粗裁
     * （full 原样、其余按<b>档允许族</b>裁 detailFields/observedFieldNames、清揭示位并
     * 按档置空摘要），再按**有效 allowlist** 交集（detailFields / observedFieldNames
     * 过滤 + 两摘要按族归零）。目录元信息（名称/环境/健康位）不动——口径裁的是凭据
     * 坐标，不是目录可见性。等价于 {@link #applyTo(InfrastructureConnectionVO, String, String)}
     * 传 {@code (null, null)}（不按 tool/action 匹配 override，兼容既有调用点）。
     */
    public InfrastructureConnectionVO applyTo(InfrastructureConnectionVO row) {
        return applyTo(row, null, null);
    }

    /**
     * 同 {@link #applyTo(InfrastructureConnectionVO)}，带当前 tool/action 调用上下文
     * （2026-11-22）：match 含 tool/action 键的 override 只在等值上下文命中——
     * 例：{@code {match:{tool:"infra_connections", action:"get"}, fieldAllowlist:[url]}}
     * 只在「连接详情 get」这一次出参里收窄，同一行在别的工具/动作下走基线口径。
     * 上下文传 null = 该维度不参与匹配（带键条目不命中，行为与旧出口一致）。
     *
     * <p>2026-11-21 波8：有效 allowlist = 基线 ∩ 命中 override（按行自身的
     * productType/environment/connectionId + 调用上下文 tool/action 匹配；
     * 见 {@link #effectiveAllowlist}）。override 参与的是**这一行**的交集——
     * 同一把 key 不同连接行可以有不同有效口径，这正是「细维度」诉求
     * （例：全量基线，但 productType=MYSQL 的行只露连接串）。
     *
     * <p><b>密码运行期双保险</b>（2026-11-22）：签发链 400 是第一道（allowlist 进不了
     * 密码键），这里在出口层再滤一次 {@link McpKeyFieldCatalog#isSecretField}——
     * 纵深防御：原始 detail 万一混入密码键（直改库、parser 变更），任何配置、任何路径
     * 都放不出去。明细路径在交集循环里显式排除；无收窄快路径（effective==null）走
     * {@link #stripSecretFieldsIfAny}（干净行零开销返回同一实例）。
     */
    public InfrastructureConnectionVO applyTo(InfrastructureConnectionVO row, String tool, String action) {
        if (row == null) {
            return null;
        }
        InfrastructureConnectionVO scoped = credentialScope.applyTo(row);
        Set<String> effective = effectiveAllowlist(scoped.getProductType(),
                scoped.getEnvironment(), scoped.getConnectionId(), tool, action);
        if (effective == null) {
            return stripSecretFieldsIfAny(scoped);
        }
        Map<String, String> details = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : scoped.getDetailFields().entrySet()) {
            if (!McpKeyFieldCatalog.isSecretField(entry.getKey()) && effective.contains(entry.getKey())) {
                details.put(entry.getKey(), entry.getValue());
            }
        }
        List<String> observed = new ArrayList<String>();
        for (String name : scoped.getObservedFieldNames()) {
            if (!McpKeyFieldCatalog.isSecretField(name) && effective.contains(name)) {
                observed.add(name);
            }
        }
        InfrastructureConnectionVO.InfrastructureConnectionVOBuilder builder = scoped.toBuilder()
                .detailFields(details)
                .observedFieldNames(observed);
        if (intersectionEmpty(effective, McpKeyFieldCatalog.ENDPOINT_FIELDS)) {
            builder.endpointSummary(null);
        }
        if (intersectionEmpty(effective, McpKeyFieldCatalog.PRINCIPAL_FIELDS)) {
            builder.principalSummary(null);
        }
        return builder.build();
    }

    /**
     * 行/调用上下文的有效 allowlist：基线 ∩（全部命中条目的 allowlist 交集）。
     *
     * <p><b>只收不放</b>（设计红线，注释钉住）：override 的清单只参与交集——
     * 它永远不能把基线放大（基线 null=不限制时，任何非空 override 清单都是收窄；
     * 基线非空时，交集只能更少）。多条命中时逐条再交（收窄可叠加，仍只收不放）。
     * match-only（无 fieldAllowlist）条目命中也不改变口径。返回 null = 该行不限制
     * （无基线且无收窄性命中）。
     */
    private Set<String> effectiveAllowlist(String productType, String environment,
                                           String connectionId, String tool, String action) {
        if (scopeOverrides == null) {
            return fieldAllowlist;
        }
        Set<String> effective = fieldAllowlist;
        for (ScopeOverride override : scopeOverrides) {
            if (!override.matches(productType, environment, connectionId, tool, action)
                    || override.fieldAllowlist == null) {
                continue;
            }
            if (effective == null) {
                effective = override.fieldAllowlist;
            } else {
                Set<String> narrowed = new LinkedHashSet<String>(effective);
                narrowed.retainAll(override.fieldAllowlist);
                effective = narrowed;
            }
        }
        return effective;
    }

    /**
     * 密码运行期双保险（无字段级收窄时的快路径版本）：detailFields/observedFieldNames
     * 的键命中 {@link McpKeyFieldCatalog#isSecretField} 即剔除。干净行（正常来源不含
     * 密码键）原样返回同一实例——既有「full+不限制零复制」语义与 assertSame 断言不变。
     */
    private static InfrastructureConnectionVO stripSecretFieldsIfAny(InfrastructureConnectionVO row) {
        if (!containsSecretKey(row.getDetailFields().keySet())
                && !containsSecretKey(row.getObservedFieldNames())) {
            return row;
        }
        Map<String, String> details = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : row.getDetailFields().entrySet()) {
            if (!McpKeyFieldCatalog.isSecretField(entry.getKey())) {
                details.put(entry.getKey(), entry.getValue());
            }
        }
        List<String> observed = new ArrayList<String>();
        for (String name : row.getObservedFieldNames()) {
            if (!McpKeyFieldCatalog.isSecretField(name)) {
                observed.add(name);
            }
        }
        return row.toBuilder().detailFields(details).observedFieldNames(observed).build();
    }

    /** 键集合里是否有密码类键（{@link McpKeyFieldCatalog#isSecretField} 判据）。 */
    private static boolean containsSecretKey(Iterable<String> keys) {
        for (String key : keys) {
            if (McpKeyFieldCatalog.isSecretField(key)) {
                return true;
            }
        }
        return false;
    }

    /** 有效 allowlist 与指定族交集是否为空（null = 不限制 = 非空语义）。 */
    private static boolean intersectionEmpty(Set<String> effective, Set<String> family) {
        if (effective == null) {
            return false;
        }
        for (String field : effective) {
            if (family.contains(field)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 字段可见性（detailFields 词汇，2026-11-22 档内明细语义）：
     * 档允许族 AND（allowlist null 或字段 ∈ allowlist）AND 非密码类。
     * 档允许族是上限（只收不放）：endpoint-account 档勾了 database 也看不见
     * （database 不在坐标∪账号族内）；密码类任何档/任何清单恒 false（红线）。
     */
    public boolean fieldVisible(String field) {
        if (field == null || McpKeyFieldCatalog.isSecretField(field)) {
            return false;
        }
        if (!credentialScope.allowsDetailField(field)) {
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

    /**
     * 环境判定：作用域 null/空 = 不限制（真）；非空 = environment 必须在所列集合（小写归一）。
     * environment 为 null/空白的行不属于任何所列环境 → false（fail-closed）。
     */
    public boolean environmentAllowed(String environment) {
        if (environments == null) {
            return true;
        }
        if (environment == null) {
            return false;
        }
        String trimmed = environment.trim().toLowerCase(java.util.Locale.ROOT);
        return !trimmed.isEmpty() && environments.contains(trimmed);
    }

    /** 当前策略是否对连接可见性设置了命名空间或环境约束。 */
    public boolean hasConnectionScopeRestriction() {
        return namespaces != null || environments != null;
    }

    /** 单条连接行是否落在该 key 的命名空间与环境可见域内（用于按 id 点查防旁路）。 */
    public boolean connectionVisible(InfrastructureConnectionVO row) {
        if (row == null) {
            return false;
        }
        String ns = row.getNamespace() == null ? null : row.getNamespace().trim();
        return namespaceAllowed(ns) && environmentAllowed(row.getEnvironment());
    }
}

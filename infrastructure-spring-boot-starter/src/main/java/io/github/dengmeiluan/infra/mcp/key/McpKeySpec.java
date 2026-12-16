package io.github.dengmeiluan.infra.mcp.key;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 签发/编辑请求体（{@code POST /keys}、{@code PUT /keys/{id}} 共用）。
 *
 * <p><b>为什么用「可空 = 未提供」而不是两组 DTO + {@code @Valid}</b>：PUT 是**部分更新**
 * （面板上改一个配额不该被迫重发全部字段），而 {@code @NotNull} 只认识「全量」；
 * 两组 DTO 则会让同一处校验逻辑抄两遍，抄漏的那一份迟早与另一份口径不一致。
 * 这里统一「null 表示不改」，校验一律发生在 service（因为上限依赖调用者角色，
 * 注解表达不了「≤ 签发人档位」这种相对约束）。
 *
 * <p>字段名与 {@code .recon/mcp-alignment.md} §C.2 的请求体一致，前端可以照抄。
 */
public class McpKeySpec {

    /** 显示名，≤80。 */
    private String name;
    /** 被签发人（ADMIN/manage-all 才能填他人）。 */
    private String owner;
    /** VIEWER / OPERATOR / ADMIN；空 = 用签发人自己的档位。 */
    private String role;
    /**
     * 工具白名单；空 = 全部工具（向后兼容 yml key 的「无白名单」语义）。条目两种形态
     * （2026-11-22，解析单点 {@link McpPrincipal#parseAllowedToolEntry}）：「工具名」
     * = 该工具全部 action；「工具名:动作名」（如 infra_connections:get）= 仅该 action
     * （签发链校验工具名/动作名真实性，非法 400）。
     */
    private List<String> allowedTools;
    /** infra:* 权限串。 */
    private List<String> permissions;
    /**
     * 凭据口径（可空）：full / endpoint-account / endpoint / meta，空 = full。
     * 控制 MCP 连接面能看到多少凭据坐标，见 {@link McpCredentialScope}。
     */
    private String credentialScope;
    /**
     * 字段级白名单（2026-11-21，可空）：null/空 = 不限制；非空 = 可见字段 =
     * 档允许族 ∩ 本清单（只收不放）。合法值见 {@link McpKeyFieldCatalog}，
     * 密码类字段校验层直接 400。用户诉求：「最多能查到连接串/账号，暂时不提供密码」
     * ——2026-11-22 档内明细：非 full 档明细不再整档清空，而是 ∩ 档允许族
     * （endpoint-account=连接串+账号、endpoint=连接串、meta=空）。
     */
    private List<String> fieldAllowlist;
    /**
     * 命名空间作用域（可空）：null/空 = 不限制；非空 = key 只能触达所列 namespaceId
     * （仅约束连接/配置两面；资源面数据模型无 ns 列，不适用）。
     */
    private List<String> namespaces;
    /**
     * 按连接粒度的口径覆盖（2026-11-21 波8；2026-11-22 match 增 tool/action，可空）：
     * 条目形状 {@code {match:{productType?|environment?|connectionId?|tool?|action?},
     * fieldAllowlist?:[..], expiresAt?:ISO-8601}}——命中行（已给的 match 键全部等值；
     * tool/action 是调用上下文键，如 {@code tool:"infra_connections" / action:"get"}，
     * 只在等值工具/动作调用时命中）的有效口径 =
     * 基线 allowlist ∩ 条目 allowlist（只收不放，且不超所在档允许族）。null/空清单 =
     * 不启用；更新时空清单 = 清空覆盖。expiresAt 已过的条目运行期忽略（到期回基线）。
     * 用户诉求「细维度」：全量基线之上按连接维度再收（例：仅 MYSQL 行只露连接串，
     * 或仅在 get 动作里收窄）。
     */
    private List<Map<String, Object>> scopeOverrides;
    /**
     * 环境作用域（2026-11-24，可空）：null/空 = 不限制；非空 = key 只能触达所列环境
     * （如 qa/uat）。连接/配置/导出三面下推；生产环境需另持超管权限。
     */
    private List<String> environments;
    private Integer requestsPerMinute;
    private Long dailyQuota;
    private Long monthlyQuota;
    /** 有效期（天）；0 = 不过期；null = 不改。 */
    private Integer expiresInDays;
    /** 显式写操作总闸：null 时签发自动按 permissions 是否含写权限推导，更新时保持原值。 */
    private Boolean allowWrite;

    public Boolean getAllowWrite() {
        return allowWrite;
    }

    public void setAllowWrite(Boolean allowWrite) {
        this.allowWrite = allowWrite;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOwner() {
        return owner;
    }

    public void setOwner(String owner) {
        this.owner = owner;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public List<String> getAllowedTools() {
        return allowedTools;
    }

    public void setAllowedTools(List<String> allowedTools) {
        this.allowedTools = allowedTools;
    }

    public List<String> getPermissions() {
        return permissions;
    }

    public void setPermissions(List<String> permissions) {
        this.permissions = permissions;
    }

    public List<String> getEnvironments() {
        return environments;
    }

    public void setEnvironments(List<String> environments) {
        this.environments = environments;
    }

    public String getCredentialScope() {
        return credentialScope;
    }

    public void setCredentialScope(String credentialScope) {
        this.credentialScope = credentialScope;
    }

    public List<String> getFieldAllowlist() {
        return fieldAllowlist;
    }

    public void setFieldAllowlist(List<String> fieldAllowlist) {
        this.fieldAllowlist = fieldAllowlist;
    }

    public List<String> getNamespaces() {
        return namespaces;
    }

    public void setNamespaces(List<String> namespaces) {
        this.namespaces = namespaces;
    }

    public List<Map<String, Object>> getScopeOverrides() {
        return scopeOverrides;
    }

    public void setScopeOverrides(List<Map<String, Object>> scopeOverrides) {
        this.scopeOverrides = scopeOverrides;
    }

    public Integer getRequestsPerMinute() {
        return requestsPerMinute;
    }

    public void setRequestsPerMinute(Integer requestsPerMinute) {
        this.requestsPerMinute = requestsPerMinute;
    }

    public Long getDailyQuota() {
        return dailyQuota;
    }

    public void setDailyQuota(Long dailyQuota) {
        this.dailyQuota = dailyQuota;
    }

    public Long getMonthlyQuota() {
        return monthlyQuota;
    }

    public void setMonthlyQuota(Long monthlyQuota) {
        this.monthlyQuota = monthlyQuota;
    }

    public Integer getExpiresInDays() {
        return expiresInDays;
    }

    public void setExpiresInDays(Integer expiresInDays) {
        this.expiresInDays = expiresInDays;
    }

    /** 去空去重的权限/工具清单（顺序保留，便于面板稳定显示）。 */
    static List<String> normalize(List<String> values) {
        LinkedHashSet<String> distinct = new LinkedHashSet<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    distinct.add(value.trim());
                }
            }
        }
        return new ArrayList<String>(distinct);
    }
}

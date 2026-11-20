package io.github.dengmeiluan.infra.mcp.key;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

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
    /** 工具白名单；空 = 全部工具（向后兼容 yml key 的「无白名单」语义）。 */
    private List<String> allowedTools;
    /** infra:* 权限串。 */
    private List<String> permissions;
    /**
     * 凭据口径（可空）：full / endpoint-account / endpoint / meta，空 = full。
     * 控制 MCP 连接面能看到多少凭据坐标，见 {@link McpCredentialScope}。
     */
    private String credentialScope;
    private Integer requestsPerMinute;
    private Long dailyQuota;
    private Long monthlyQuota;
    /** 有效期（天）；0 = 不过期；null = 不改。 */
    private Integer expiresInDays;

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

    public String getCredentialScope() {
        return credentialScope;
    }

    public void setCredentialScope(String credentialScope) {
        this.credentialScope = credentialScope;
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

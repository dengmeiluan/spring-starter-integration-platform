package io.github.dengmeiluan.infra.mcp.key;

/**
 * 角色档：签发时校验「不得超过签发人上限」的那张表。
 *
 * <p>取自 {@code .recon/mcp-alignment.md} §C.4，但**砍掉了 rank3 那一档**（REBUILD_OP /
 * CLUSTER_OP / AUDIT_OP 是 ES 工作台的角色，基础设施控制台的 SPI 只给权限串集合，
 * 没有中间角色可解析）。留下三档：VIEWER / OPERATOR / ADMIN。
 *
 * <p>{@link #VIEWER} 在参考实现里没有配额行（它只是「代签时角色解析失败」的兜底）。
 * 这里给它一套保守值而不是「不限」：<b>解析不到角色 = 默认最弱</b>，这是 fail-closed
 * 的那一半；给兜底档配一套比 OPERATOR 更宽的额度，等于给失败路径开后门。
 *
 * <p>有效期上限一并挂在这里：配额可以事后改（PUT），有效期不行——长有效期的 key
 * 意味着「签发那一刻的权限快照」长期有效，而快照不会跟随宿主角色变更（C.3 owner/role
 * 是快照）。所以高档角色的有效期上限反而要更长（否则管理员每周重签一次）。
 */
public enum McpKeyRole {

    VIEWER(30, 2_000L, 50_000L, 7, 0),
    OPERATOR(120, 20_000L, 500_000L, 90, 1),
    ADMIN(600, 200_000L, 5_000_000L, 3650, 2);

    private final int requestsPerMinute;
    private final long dailyQuota;
    private final long monthlyQuota;
    private final int maxExpiresInDays;
    private final int rank;

    McpKeyRole(int requestsPerMinute, long dailyQuota, long monthlyQuota,
               int maxExpiresInDays, int rank) {
        this.requestsPerMinute = requestsPerMinute;
        this.dailyQuota = dailyQuota;
        this.monthlyQuota = monthlyQuota;
        this.maxExpiresInDays = maxExpiresInDays;
        this.rank = rank;
    }

    public int getRequestsPerMinute() {
        return requestsPerMinute;
    }

    public long getDailyQuota() {
        return dailyQuota;
    }

    public long getMonthlyQuota() {
        return monthlyQuota;
    }

    public int getMaxExpiresInDays() {
        return maxExpiresInDays;
    }

    public int getRank() {
        return rank;
    }

    /**
     * 从权限串集合推导角色——这是本 starter 唯一的角色来源。
     *
     * <p>为什么用权限串推导而不是读宿主角色名：{@code InfrastructureSecurityContext}
     * 只承诺 {@code InfraUser(id, username, permissions)}，没有角色字段。凭空要求宿主
     * 再实现一个角色 SPI，会让「只差一个角色接口」的宿主直接放弃接入；而权限串本来
     * 就是宿主的授权真相。推导规则刻意单调（manage-all → ADMIN；issue → OPERATOR；
     * 其余 VIEWER），任何未知形态都落到最弱档。
     */
    public static McpKeyRole of(java.util.Set<String> permissions) {
        if (permissions == null) {
            return VIEWER;
        }
        if (permissions.contains(McpKeyPermissions.KEY_MANAGE_ALL)) {
            return ADMIN;
        }
        if (permissions.contains(McpKeyPermissions.KEY_ISSUE)) {
            return OPERATOR;
        }
        return VIEWER;
    }

    /** 上限比较：请求角色高于签发人 → 拒绝（代签越权的唯一入口）。 */
    public boolean exceeds(McpKeyRole other) {
        return other != null && this.rank > other.rank;
    }

    /** 解析请求里的角色名；未知值返回 null，由调用方决定「报错」还是「回落」。 */
    public static McpKeyRole parse(String role) {
        if (role == null || role.trim().isEmpty()) {
            return null;
        }
        for (McpKeyRole candidate : values()) {
            if (candidate.name().equalsIgnoreCase(role.trim())) {
                return candidate;
            }
        }
        return null;
    }
}

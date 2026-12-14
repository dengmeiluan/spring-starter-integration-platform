package io.github.dengmeiluan.infra.mcp.key;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP API-key 记录（字段与 {@code .recon/mcp-alignment.md} §C.3 一一对应）。
 *
 * <p><b>为什么是两个字段而不是一个</b>：{@code keyHash}（SHA-256）只服务**认证**，
 * {@code secretEncrypted}（AES-256-GCM 密文）只服务**回显**。两者刻意分开：
 * 认证链只需要哈希，回显链只需要密文——把「能不能验证」与「能不能取回」解耦，
 * 才能做到「哈希永不进响应」而「明文可随时取回」同时成立。合成一个字段就必然
 * 在某一端妥协（要么回显不可能，要么哈希可逆）。
 *
 * <p><b>为什么 redacted 是方法而不是另一个类</b>：字段全集只有一份真相；
 * 若另建 {@code McpKeyVO} 逐字段抄一遍，将来加字段必然漏改其中一侧，
 * 而漏改的方向恰好是「新字段没有被排除在 redacted 之外」——那就是一次泄漏。
 * 这里反过来：<b>白名单式</b>组装 redacted，新字段默认不出现，泄漏需要主动加一行。
 *
 * <p>内部计数游标（window/day/month）也落在这里：限流是「按 key 记账」，
 * 记账状态跟着记录走，JDBC 档才能在重启后继续用同一套判据。
 */
public class McpKeyRecord {

    /** key 明文前缀（日志检索用，非完整 key；列表里可直接复制）。 */
    public static final String PLAINTEXT_PREFIX = "infra_mcp_";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private String id;
    private String prefix;
    private String name;
    /** 签发时的身份快照：宿主角色变更后需撤销重签（快照不会自动跟随）。 */
    private String owner;
    private String role;
    /** SHA-256(明文) 小写十六进制——认证唯一依据。 */
    private String keyHash;
    /** {@code v1:} + base64(iv‖ciphertext)；绝不进 redacted。 */
    private String secretEncrypted;

    private List<String> allowedTools = new ArrayList<String>();
    private List<String> permissions = new ArrayList<String>();
    /**
     * 凭据口径（2026-11-20，四档见 {@link McpCredentialScope}）：MCP 连接面按它裁剪
     * endpointSummary/principalSummary/detailFields 与 reveal/copy 能力位。
     * null = 存量 key，按 full 解释（默认档，零行为变化）。
     */
    private String credentialScope;
    /**
     * 字段级白名单（2026-11-21）：null/空 = 不限制；非空 = 可见字段 = 档允许 ∩ 本清单。
     * null 保持 null（存量 key 不改写落库值），读取侧 null → 不限制，见
     * {@link McpCredentialPolicy#fromKey}。密码类字段进不了这里（签发链 400）。
     */
    private List<String> fieldAllowlist;
    /**
     * 命名空间作用域（2026-11-21）：null/空 = 不限制；非空 = key 只能触达所列
     * namespaceId（仅约束连接/配置两面；资源面数据模型无 ns 列，不适用）。
     */
    private List<String> namespaces;
    /**
     * 按连接粒度的口径覆盖（2026-11-21 波8）：条目形状
     * {@code {match:{productType?|environment?|connectionId?}, fieldAllowlist?:[..],
     * expiresAt?:ISO}}，命中行按「基线 ∩ 条目清单」收窄（只收不放）。null/空 = 不启用
     * （存量 key 不改写落库值）。密码类字段进不了条目清单（签发链 400，红线不动）。
     */
    private List<Map<String, Object>> scopeOverrides;
    /**
     * 环境作用域（2026-11-24 用户点名「一键支持环境标识」）：null/空 = 不限制；
     * 非空 = key 只能触达所列环境（大小写不敏感整串相等，与 {@code EnvironmentDomains}
     * 同语义）。连接/配置/导出三面下推过滤；生产环境即使列入也仍需超管权限才能触达
     * 生产写/生产导出（本字段只收窄可见面，绝不放大权限）。
     * 存量 key 为 null → 不限制，零行为变化。
     */
    private List<String> environments;

    private int requestsPerMinute = 60;
    private long dailyQuota = 5000L;
    private long monthlyQuota = 100000L;

    private boolean enabled = true;
    /** 显式写总闸（null 表示由 permissions 派生，持久化落库时恒为明确 true/false）。 */
    private Boolean explicitAllowWrite;
    private long createdAt;
    /** 0 = 永不过期。 */
    private long expiresAt;
    /** 0 = 从未使用。 */
    private long lastUsedAt;
    /** 0 = 未撤销。 */
    private long revokedAt;

    private long requestCount;
    private long errorCount;
    private Map<String, Long> toolCounts = new LinkedHashMap<String, Long>();
    private Map<String, Long> dailyCounts = new LinkedHashMap<String, Long>();
    private List<Map<String, Object>> auditLog = new ArrayList<Map<String, Object>>();
    private List<Map<String, Object>> recentCalls = new ArrayList<Map<String, Object>>();
    private String lastTool;

    /** 固定 60s 窗口起点（毫秒）。 */
    private long windowStart;
    private long windowCount;
    /** UTC 日/月游标：跨日跨月时归零的是这两个键，而不是日历本身。 */
    private String dayKey;
    private long dayCount;
    private String monthKey;
    private long monthCount;

    // ───────────── 派生判定 ─────────────

    public boolean isRevoked() {
        return !enabled || revokedAt > 0L;
    }

    public boolean isExpired(long now) {
        return expiresAt > 0L && now >= expiresAt;
    }

    /** 认证可用性：撤销 / 过期 都不可用（两者报文不同，判定同源）。 */
    public boolean isUsable(long now) {
        return !isRevoked() && !isExpired(now);
    }

    /**
     * 生效写权：key 被授予任一「写权限串」才算可写。
     *
     * <p>为什么需要派生而不是存一个 {@code allowWrite} 布尔：yml bootstrap key 的
     * {@code allow-write} 是手写开关，而 store key 的边界由**签发了哪些权限串**决定。
     * 两套模型最终都落进 {@code McpPrincipal.isAllowWrite()}，写门禁（allow-write + 权限串
     * + confirm）与生产写禁令因此对两种 key 完全同构。
     */
    public boolean allowWrite() {
        if (explicitAllowWrite != null) {
            return explicitAllowWrite.booleanValue();
        }
        for (String permission : permissions) {
            if (McpKeyPermissions.isWritePermission(permission)) {
                return true;
            }
        }
        return false;
    }

    public boolean isAllowWrite() {
        return allowWrite();
    }

    public Boolean getExplicitAllowWrite() {
        return explicitAllowWrite;
    }

    public void setAllowWrite(boolean allowWrite) {
        this.explicitAllowWrite = Boolean.valueOf(allowWrite);
    }

    public void setExplicitAllowWrite(Boolean explicitAllowWrite) {
        this.explicitAllowWrite = explicitAllowWrite;
    }

    /** 今日（UTC）计数：优先取当日游标，其次查日账本。 */
    public long countToday(long now) {
        String key = utcDayKey(now);
        if (key.equals(dayKey)) {
            return dayCount;
        }
        Long stored = dailyCounts.get(key);
        return stored == null ? 0L : stored.longValue();
    }

    /** 本月（UTC）计数。 */
    public long countThisMonth(long now) {
        return utcMonthKey(now).equals(monthKey) ? monthCount : 0L;
    }

    public static String utcDayKey(long now) {
        return DAY.format(Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC));
    }

    public static String utcMonthKey(long now) {
        return MONTH.format(Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC));
    }

    // ───────────── redacted 视图 ─────────────

    public Map<String, Object> redacted() {
        return redacted(System.currentTimeMillis());
    }

    /**
     * 面板视图。
     *
     * <p><b>永不包含</b> {@code keyHash} 与 {@code secretEncrypted}（更不含明文）：
     * 白名单式组装，漏加一个字段只会上不了面板，不会泄出去。
     * 派生 {@code secretSaved / todayCount / monthCount / expired / revoked / allowWrite}
     * 让前端不必自己算时间与账本。
     */
    public Map<String, Object> redacted(long now) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", id);
        view.put("prefix", prefix);
        view.put("name", name);
        view.put("owner", owner);
        view.put("role", role);
        view.put("allowedTools", new ArrayList<String>(allowedTools));
        view.put("permissions", new ArrayList<String>(permissions));
        // 口径永远回显归一后的 wire 名（null/未知 → full）：面板不必自己解释落库空值
        view.put("credentialScope", McpCredentialScope.ofStored(credentialScope).wireName());
        // 字段白名单/命名空间作用域（2026-11-21）：白名单式回显（null → 空清单 =
        // 不限制，与存储形态的语义等价在 policy 侧归一，面板不必区分 null 与空）
        view.put("fieldAllowlist", fieldAllowlist == null
                ? new ArrayList<String>() : new ArrayList<String>(fieldAllowlist));
        view.put("namespaces", namespaces == null
                ? new ArrayList<String>() : new ArrayList<String>(namespaces));
        // 环境作用域（2026-11-24「一键环境标识」）：同白名单式回显（null → 空清单 = 不限制）
        view.put("environments", environments == null
                ? new ArrayList<String>() : new ArrayList<String>(environments));
        // 按连接粒度覆盖（2026-11-21 波8）：白名单式回显（null → 空清单 = 不启用，
        // 与 fieldAllowlist 的归一口径一致；条目 Map 浅拷贝——值是不可变标量/清单）
        view.put("scopeOverrides", copyOverrides());
        view.put("requestsPerMinute", requestsPerMinute);
        view.put("dailyQuota", dailyQuota);
        view.put("monthlyQuota", monthlyQuota);
        view.put("enabled", enabled);
        view.put("createdAt", createdAt);
        view.put("expiresAt", expiresAt);
        view.put("lastUsedAt", lastUsedAt);
        view.put("revokedAt", revokedAt);
        view.put("requestCount", requestCount);
        view.put("errorCount", errorCount);
        view.put("toolCounts", topEntries(toolCounts, 20));
        view.put("dailyCounts", topEntries(dailyCounts, 31));
        view.put("auditLog", new ArrayList<Map<String, Object>>(auditLog));
        view.put("recentCalls", new ArrayList<Map<String, Object>>(recentCalls));
        view.put("lastTool", lastTool);
        // —— 派生位（面板直接读，避免前端各自实现时间/账本口径）——
        view.put("secretSaved", secretEncrypted != null && !secretEncrypted.isEmpty());
        view.put("todayCount", countToday(now));
        view.put("monthCount", countThisMonth(now));
        view.put("expired", isExpired(now));
        view.put("revoked", isRevoked());
        view.put("allowWrite", allowWrite());
        return view;
    }

    /** 覆盖条目的回显/拷贝副本（null 保持 null；条目 Map 浅拷贝，判例同 auditLog）。 */
    private List<Map<String, Object>> copyOverrides() {
        if (scopeOverrides == null) {
            return new ArrayList<Map<String, Object>>();
        }
        return new ArrayList<Map<String, Object>>(scopeOverrides);
    }

    /** 账本类字段只回最近 N 条（C.3：toolCounts 20 / dailyCounts 31 天）。 */
    private static Map<String, Long> topEntries(Map<String, Long> source, int size) {
        Map<String, Long> view = new LinkedHashMap<String, Long>();
        if (source == null || source.isEmpty()) {
            return view;
        }
        List<String> keys = new ArrayList<String>(source.keySet());
        int from = Math.max(0, keys.size() - size);
        for (int index = from; index < keys.size(); index++) {
            String key = keys.get(index);
            view.put(key, source.get(key));
        }
        return view;
    }

    /** 深拷贝：内存档把同一对象交给 store，跨层共享可变计数时必须显式复制。 */
    public McpKeyRecord copy() {
        McpKeyRecord copy = new McpKeyRecord();
        copy.id = id;
        copy.prefix = prefix;
        copy.name = name;
        copy.owner = owner;
        copy.role = role;
        copy.keyHash = keyHash;
        copy.secretEncrypted = secretEncrypted;
        copy.allowedTools = new ArrayList<String>(allowedTools);
        copy.permissions = new ArrayList<String>(permissions);
        copy.credentialScope = credentialScope;
        copy.fieldAllowlist = fieldAllowlist == null
                ? null : new ArrayList<String>(fieldAllowlist);
        copy.namespaces = namespaces == null
                ? null : new ArrayList<String>(namespaces);
        copy.scopeOverrides = scopeOverrides == null
                ? null : new ArrayList<Map<String, Object>>(scopeOverrides);
        copy.requestsPerMinute = requestsPerMinute;
        copy.dailyQuota = dailyQuota;
        copy.monthlyQuota = monthlyQuota;
        copy.enabled = enabled;
        copy.explicitAllowWrite = explicitAllowWrite;
        copy.createdAt = createdAt;
        copy.expiresAt = expiresAt;
        copy.lastUsedAt = lastUsedAt;
        copy.revokedAt = revokedAt;
        copy.requestCount = requestCount;
        copy.errorCount = errorCount;
        copy.toolCounts = new LinkedHashMap<String, Long>(toolCounts);
        copy.dailyCounts = new LinkedHashMap<String, Long>(dailyCounts);
        copy.auditLog = new ArrayList<Map<String, Object>>(auditLog);
        copy.recentCalls = new ArrayList<Map<String, Object>>(recentCalls);
        copy.lastTool = lastTool;
        copy.windowStart = windowStart;
        copy.windowCount = windowCount;
        copy.dayKey = dayKey;
        copy.dayCount = dayCount;
        copy.monthKey = monthKey;
        copy.monthCount = monthCount;
        return copy;
    }

    // ───────────── getters / setters ─────────────

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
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

    public String getKeyHash() {
        return keyHash;
    }

    public void setKeyHash(String keyHash) {
        this.keyHash = keyHash;
    }

    public String getSecretEncrypted() {
        return secretEncrypted;
    }

    public void setSecretEncrypted(String secretEncrypted) {
        this.secretEncrypted = secretEncrypted;
    }

    public List<String> getAllowedTools() {
        return allowedTools;
    }

    public void setAllowedTools(List<String> allowedTools) {
        this.allowedTools = allowedTools == null ? new ArrayList<String>() : allowedTools;
    }

    public List<String> getPermissions() {
        return permissions;
    }

    public void setPermissions(List<String> permissions) {
        this.permissions = permissions == null ? new ArrayList<String>() : permissions;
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

    public List<String> getEnvironments() {
        return environments;
    }

    public void setEnvironments(List<String> environments) {
        this.environments = environments;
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

    public int getRequestsPerMinute() {
        return requestsPerMinute;
    }

    public void setRequestsPerMinute(int requestsPerMinute) {
        this.requestsPerMinute = requestsPerMinute;
    }

    public long getDailyQuota() {
        return dailyQuota;
    }

    public void setDailyQuota(long dailyQuota) {
        this.dailyQuota = dailyQuota;
    }

    public long getMonthlyQuota() {
        return monthlyQuota;
    }

    public void setMonthlyQuota(long monthlyQuota) {
        this.monthlyQuota = monthlyQuota;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public long getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(long lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    public long getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(long revokedAt) {
        this.revokedAt = revokedAt;
    }

    public long getRequestCount() {
        return requestCount;
    }

    public void setRequestCount(long requestCount) {
        this.requestCount = requestCount;
    }

    public long getErrorCount() {
        return errorCount;
    }

    public void setErrorCount(long errorCount) {
        this.errorCount = errorCount;
    }

    public Map<String, Long> getToolCounts() {
        return toolCounts;
    }

    public void setToolCounts(Map<String, Long> toolCounts) {
        this.toolCounts = toolCounts == null ? new LinkedHashMap<String, Long>() : toolCounts;
    }

    public Map<String, Long> getDailyCounts() {
        return dailyCounts;
    }

    public void setDailyCounts(Map<String, Long> dailyCounts) {
        this.dailyCounts = dailyCounts == null ? new LinkedHashMap<String, Long>() : dailyCounts;
    }

    public List<Map<String, Object>> getAuditLog() {
        return auditLog;
    }

    public void setAuditLog(List<Map<String, Object>> auditLog) {
        this.auditLog = auditLog == null ? new ArrayList<Map<String, Object>>() : auditLog;
    }

    public List<Map<String, Object>> getRecentCalls() {
        return recentCalls;
    }

    public void setRecentCalls(List<Map<String, Object>> recentCalls) {
        this.recentCalls = recentCalls == null ? new ArrayList<Map<String, Object>>() : recentCalls;
    }

    public String getLastTool() {
        return lastTool;
    }

    public void setLastTool(String lastTool) {
        this.lastTool = lastTool;
    }

    public long getWindowStart() {
        return windowStart;
    }

    public void setWindowStart(long windowStart) {
        this.windowStart = windowStart;
    }

    public long getWindowCount() {
        return windowCount;
    }

    public void setWindowCount(long windowCount) {
        this.windowCount = windowCount;
    }

    public String getDayKey() {
        return dayKey;
    }

    public void setDayKey(String dayKey) {
        this.dayKey = dayKey;
    }

    public long getDayCount() {
        return dayCount;
    }

    public void setDayCount(long dayCount) {
        this.dayCount = dayCount;
    }

    public String getMonthKey() {
        return monthKey;
    }

    public void setMonthKey(String monthKey) {
        this.monthKey = monthKey;
    }

    public long getMonthCount() {
        return monthCount;
    }

    public void setMonthCount(long monthCount) {
        this.monthCount = monthCount;
    }
}

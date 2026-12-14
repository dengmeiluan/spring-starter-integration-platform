package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpToolDefinition;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditStore;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * MCP 密钥生命周期服务：签发 / 轮换 / 撤销 / 原地改 / 认证 / 配额。
 *
 * <p>契约出处：{@code docs/MCP.md} §8.2 与 {@code .recon/mcp-alignment.md} §C.2–§C.4、§C.6。
 * 本类把那些条目落成可验收的行为，其中三条是**不可谈判**的：
 *
 * <ol>
 *   <li><b>明文只在 create/rotate 响应里出现一次</b>：落库只存 {@code SHA-256}（认证）与
 *       AES-GCM 密文（回显），明文不进记录、不进日志、不进 redacted。</li>
 *   <li><b>轮换让旧明文立即失效</b>：轮换换掉的是 {@code keyHash}，认证只认哈希——
 *       旧 key 下一次请求就 401，不需要任何黑名单/宽限期。</li>
 *   <li><b>配额顺序严格</b>：60s 固定窗口 → UTC 日 → UTC 月。<b>先判三项、再统一记账</b>：
 *       若先自增窗口计数再判日配额，被日配额拒掉的请求会白吃掉本分钟的额度，
 *       调用方在 429 之后换来的还是 429（一个自锁的限流器）。</li>
 * </ol>
 *
 * <h3>为什么配额是「每实例独立」</h3>
 * 与参考实现一致（§C.4 末条、§8.2）：计数在进程内推进，多实例各算各的。
 * 这是**显式部署边界**而不是 bug——伪装成分布式配额（比如每次调用去库里 UPDATE 一行）
 * 只在低并发下看起来对，一旦有热点 key 就会把库变成串行瓶颈，且仍然不是精确的。
 * 需要严格配额的宿主应当换掉 {@link McpKeyStore} 并在自己那一层做限流。
 *
 * <h3>为什么管理动作要留 auditLog</h3>
 * 「谁在什么时候给谁签了一把能写的 key」是这条链路上最该被追问的事实，
 * 而它不属于 {@code InfrastructureAuditLogger} 的一次 tools/call。两者都写：
 * 记录内 30 条尾巴给面板看，SPI 一条给宿主的审计库看（未实现则 no-op + 启动 WARN）。
 */
public class McpKeyService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(McpKeyService.class);

    private static final int AUDIT_LOG_LIMIT = 30;
    private static final int RECENT_CALLS_LIMIT = 100;
    private static final int DAILY_COUNTS_LIMIT = 31;
    private static final long WINDOW_MILLIS = 60_000L;
    private static final long DAY_MILLIS = 86_400_000L;
    /** 认证热路径短缓存（5 秒），任何写操作或原子限流返回 UNUSABLE 时立即驱逐。 */
    private static final long AUTH_CACHE_TTL_MS = 5_000L;
    private static final int AUTH_CACHE_MAX_SIZE = 2048;

    private static final class CachedAuthEntry {
        final McpKeyRecord record;
        final long expiresAtMs;

        CachedAuthEntry(McpKeyRecord record, long expiresAtMs) {
            this.record = record;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final McpProperties properties;
    private final McpKeyStore store;
    private final McpSecretCipher cipher;
    private final McpToolRegistry registry;
    private final InfrastructureAuditLogger auditLogger;
    private final LongSupplier clock;
    private final McpCallAuditRecorder auditRecorder;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, CachedAuthEntry> authCache =
            new ConcurrentHashMap<String, CachedAuthEntry>();
    private final ConcurrentHashMap<String, McpKeyStore.KeyStatDelta> pendingStats =
            new ConcurrentHashMap<String, McpKeyStore.KeyStatDelta>();
    private final ScheduledExecutorService statFlushExecutor;

    public McpKeyService(McpProperties properties, McpKeyStore store, McpSecretCipher cipher,
                         McpToolRegistry registry, InfrastructureAuditLogger auditLogger) {
        this(properties, store, cipher, registry, auditLogger, defaultClock(), null);
    }

    /** 时钟可注入：限流窗口与有效期必须能在测试里「推进时间」，而不是靠 Thread.sleep 撞运气。 */
    public McpKeyService(McpProperties properties, McpKeyStore store, McpSecretCipher cipher,
                         McpToolRegistry registry, InfrastructureAuditLogger auditLogger,
                         LongSupplier clock) {
        this(properties, store, cipher, registry, auditLogger, clock, null);
    }

    /** P2 主构造：带审计存储。 */
    public McpKeyService(McpProperties properties, McpKeyStore store, McpSecretCipher cipher,
                         McpToolRegistry registry, InfrastructureAuditLogger auditLogger,
                         LongSupplier clock, McpCallAuditRecorder auditRecorder) {
        this.properties = properties;
        this.store = store;
        this.cipher = cipher;
        this.registry = registry;
        this.auditLogger = auditLogger;
        this.clock = clock;
        this.auditRecorder = auditRecorder;
        if (store != null && store.prefersStatCoalescing()) {
            this.statFlushExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "infra-mcp-key-stat-flush");
                thread.setDaemon(true);
                return thread;
            });
            this.statFlushExecutor.scheduleWithFixedDelay(
                    this::flushPendingStatsQuietly, 1_000L, 1_000L, TimeUnit.MILLISECONDS);
        } else {
            this.statFlushExecutor = null;
        }
    }

    @Override
    public void destroy() {
        flushPendingStatsQuietly();
        if (statFlushExecutor != null) {
            statFlushExecutor.shutdownNow();
        }
    }

    /** 立即把内存写合并的 Key 运行统计批量刷入存储（测试与优雅停机用）。 */
    public void flushPendingStats() {
        if (pendingStats.isEmpty() || store == null) {
            return;
        }
        Map<String, McpKeyStore.KeyStatDelta> drained = new LinkedHashMap<String, McpKeyStore.KeyStatDelta>();
        for (String keyId : new ArrayList<String>(pendingStats.keySet())) {
            McpKeyStore.KeyStatDelta delta = pendingStats.remove(keyId);
            if (delta != null) {
                drained.put(keyId, delta);
            }
        }
        if (!drained.isEmpty()) {
            store.batchRecordStats(drained);
        }
    }

    private void flushPendingStatsQuietly() {
        try {
            flushPendingStats();
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP Key 批量统计刷盘失败（不影响调用结果）：{}", ex.getMessage());
        }
    }

    private void evictAuthCacheByKeyId(String keyId) {
        if (keyId == null || authCache.isEmpty()) {
            return;
        }
        for (Map.Entry<String, CachedAuthEntry> entry : authCache.entrySet()) {
            if (entry.getValue() != null && entry.getValue().record != null
                    && keyId.equals(entry.getValue().record.getId())) {
                authCache.remove(entry.getKey());
            }
        }
    }

    private static boolean hasWritePermission(List<String> permissions) {
        if (permissions == null) {
            return false;
        }
        for (String permission : permissions) {
            if (McpKeyPermissions.isWritePermission(permission)) {
                return true;
            }
        }
        return false;
    }

    private static LongSupplier defaultClock() {
        return new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        };
    }

    // ───────────────────────── 身份模型 ─────────────────────────

    /**
     * 调用者（面板会话身份）。角色由权限串推导，见 {@link McpKeyRole#of}。
     *
     * <p>{@code canManageAll} 是「跨人可见 + 代签」的唯一开关：它替代了参考实现里的
     * ADMIN 角色名，因为 {@code InfrastructureSecurityContext} 不承诺角色字段。
     */
    public static final class Caller {

        private final String username;
        private final McpKeyRole role;
        private final Set<String> permissions;

        public Caller(String username, Set<String> permissions) {
            this.username = username == null ? "" : username;
            this.permissions = permissions == null ? Collections.<String>emptySet() : permissions;
            this.role = McpKeyRole.of(this.permissions);
        }

        public String getUsername() {
            return username;
        }

        public McpKeyRole getRole() {
            return role;
        }

        public Set<String> getPermissions() {
            return permissions;
        }

        public boolean canManageAll() {
            return permissions.contains(McpKeyPermissions.KEY_MANAGE_ALL);
        }

        public boolean canIssue() {
            return canManageAll() || permissions.contains(McpKeyPermissions.KEY_ISSUE);
        }

        public boolean canRevoke() {
            return canManageAll() || permissions.contains(McpKeyPermissions.KEY_REVOKE);
        }

        public boolean owns(McpKeyRecord record) {
            return record != null && username.equals(record.getOwner());
        }
    }

    /** 签发/轮换结果：明文只在这里出现一次。 */
    public static final class Issued {

        private final McpKeyRecord record;
        private final String secret;

        Issued(McpKeyRecord record, String secret) {
            this.record = record;
            this.secret = secret;
        }

        public McpKeyRecord getRecord() {
            return record;
        }

        /** 完整明文 key（调用方必须一次性交付给用户，不要写日志）。 */
        public String getSecret() {
            return secret;
        }
    }

    // ───────────────────────── 签发 / 轮换 / 撤销 / 更新 ─────────────────────────

    /**
     * 签发。校验顺序刻意是「名称 → 角色 → 越权 → 配额 → 权限 → 工具 → 数量上限」：
     * 先做便宜的、纯本地的判定，最后才碰 store——报文错在最便宜的地方停下。
     */
    public Issued issue(Caller caller, McpKeySpec spec) {
        McpKeySpec request = spec == null ? new McpKeySpec() : spec;
        String name = requireName(request.getName());

        McpKeyRole callerRole = caller.getRole();
        McpKeyRole requestedRole = McpKeyRole.parse(request.getRole());
        if (requestedRole == null && StringUtils.hasText(request.getRole())) {
            throw invalidRole(request.getRole());
        }
        McpKeyRole targetRole = requestedRole == null ? callerRole : requestedRole;
        if (targetRole.exceeds(callerRole)) {
            throw McpKeyException.roleTooHigh(targetRole.name(), callerRole.name());
        }

        String owner = StringUtils.hasText(request.getOwner())
                ? request.getOwner().trim() : caller.getUsername();
        if (!owner.equals(caller.getUsername()) && !caller.canManageAll()) {
            throw McpKeyException.forbidden("代签他人密钥需要权限串 "
                    + McpKeyPermissions.KEY_MANAGE_ALL + "（当前身份：" + caller.getUsername()
                    + "）；请去掉 owner 字段为自己签发，或申请该权限");
        }

        List<String> permissions = normalizePermissions(caller, request.getPermissions());
        List<String> allowedTools = normalizeAllowedTools(request.getAllowedTools());
        // 2026-11-20：凭据口径（四档）。校验在配额/落库之前——口径是凭据边界，
        // 拼错值静默落成默认 full 等于把「最宽档」发给以为自己在收紧的签发人。
        McpCredentialScope credentialScope = requireCredentialScope(request.getCredentialScope());
        // 2026-11-21：字段白名单与命名空间作用域，同判例——校验先于配额/落库，
        // 非法字段（未知键/密码类）必须 400 而不是静默落库成「部分生效」。
        List<String> fieldAllowlist = requireFieldAllowlist(request.getFieldAllowlist());
        List<String> namespaces = requireNamespaces(request.getNamespaces());
        // 2026-11-24：环境作用域（「一键环境标识」）——校验先于落库，空白项 400。
        List<String> environments = requireEnvironments(request.getEnvironments());
        // 2026-11-21 波8：按连接粒度覆盖，同判例——校验先于配额/落库（非法形状当场 400）
        List<Map<String, Object>> scopeOverrides = requireScopeOverrides(request.getScopeOverrides());

        int rpm = request.getRequestsPerMinute() == null
                ? Math.min(60, targetRole.getRequestsPerMinute())
                : (int) clampQuota("requestsPerMinute", request.getRequestsPerMinute().longValue(),
                        targetRole.getRequestsPerMinute(), targetRole);
        long daily = request.getDailyQuota() == null
                ? Math.min(5000L, targetRole.getDailyQuota())
                : clampQuota("dailyQuota", request.getDailyQuota(), targetRole.getDailyQuota(), targetRole);
        long monthly = request.getMonthlyQuota() == null
                ? Math.min(100000L, targetRole.getMonthlyQuota())
                : clampQuota("monthlyQuota", request.getMonthlyQuota(), targetRole.getMonthlyQuota(), targetRole);

        long now = clock.getAsLong();
        long expiresAt = resolveExpiresAt(request.getExpiresInDays(), targetRole, now);
        assertKeyCountWithinLimit(owner, caller.canManageAll());

        String secret = generateSecret();
        McpKeyRecord record = new McpKeyRecord();
        record.setId(generateId());
        record.setPrefix(secret.length() <= 16 ? secret : secret.substring(0, 16));
        record.setName(name);
        record.setOwner(owner);
        record.setRole(targetRole.name());
        record.setKeyHash(sha256Hex(secret));
        // 加密失败 → null（secretSaved=false），绝不退化成存明文
        record.setSecretEncrypted(cipher.encrypt(secret));
        record.setAllowedTools(allowedTools);
        record.setPermissions(permissions);
        record.setAllowWrite(request.getAllowWrite() != null
                ? request.getAllowWrite().booleanValue()
                : hasWritePermission(permissions));
        record.setCredentialScope(credentialScope.wireName());
        record.setFieldAllowlist(fieldAllowlist);
        record.setNamespaces(namespaces);
        record.setEnvironments(environments);
        record.setScopeOverrides(scopeOverrides);
        record.setRequestsPerMinute(rpm);
        record.setDailyQuota(daily);
        record.setMonthlyQuota(monthly);
        record.setEnabled(true);
        record.setCreatedAt(now);
        record.setExpiresAt(expiresAt);

        // 先记账再落库：签发本身也要在 auditLog 里留下「谁发的」，一次写入写完
        // 2026-11-20 G4：create 条目带签出档——「什么时候发了一把什么口径的 key」是追问的起点
        appendAudit(record, "create", caller, now,
                policySnapshot(credentialScope.wireName(), fieldAllowlist, namespaces, environments,
                        scopeOverrides == null ? 0 : scopeOverrides.size()));
        store.create(record);
        evictAuthCacheByKeyId(record.getId());
        audit(caller, "key.create", true, "id=" + record.getId() + " owner=" + owner);
        return new Issued(record, secret);
    }

    /**
     * 原地修改权限/配额/名称/有效期。**保留 id、哈希与全部用量**——改的是边界，不是凭据本身。
     * 已撤销/已过期一律 409（撤销不可逆、过期要续期而不是改别的字段）。
     */
    public McpKeyRecord update(Caller caller, String id, McpKeySpec spec) {
        McpKeyRecord record = requireAccessible(caller, id);
        long now = clock.getAsLong();
        assertUsable(record, now);
        McpKeySpec request = spec == null ? new McpKeySpec() : spec;
        // 2026-11-20 G4：改前口径必须在任何改动之前取走——update 条目要记「改前→改后」，
        // 只记改后无法回答「口径是什么时候从哪档变过来的」
        String scopeBefore = McpCredentialScope.ofStored(record.getCredentialScope()).wireName();
        // 2026-11-21：字段白名单/命名空间的改前值同判例（快照先取，改后值落库前再拼）
        List<String> fieldsBefore = record.getFieldAllowlist() == null
                ? null : new ArrayList<String>(record.getFieldAllowlist());
        List<String> environmentsBefore = record.getEnvironments() == null
                ? null : new ArrayList<String>(record.getEnvironments());
        List<String> namespacesBefore = record.getNamespaces() == null
                ? null : new ArrayList<String>(record.getNamespaces());
        // 覆盖条目改前值同判例（快照先取；计数进 update 条目的「改前->改后」）
        int overridesBefore = record.getScopeOverrides() == null
                ? 0 : record.getScopeOverrides().size();

        McpKeyRole role = McpKeyRole.parse(record.getRole());
        if (role == null) {
            role = McpKeyRole.VIEWER;
        }
        if (StringUtils.hasText(request.getName())) {
            record.setName(requireName(request.getName()));
        }
        if (request.getAllowedTools() != null) {
            record.setAllowedTools(normalizeAllowedTools(request.getAllowedTools()));
        }
        if (request.getPermissions() != null) {
            record.setPermissions(normalizePermissions(caller, request.getPermissions()));
        }
        if (request.getAllowWrite() != null) {
            record.setAllowWrite(request.getAllowWrite().booleanValue());
        }
        // 2026-11-20：口径可原地改（与配额同款「null = 不改」语义）；轮换刻意不碰它
        //（rotate 保留边界，只换凭据本身）
        if (StringUtils.hasText(request.getCredentialScope())) {
            record.setCredentialScope(requireCredentialScope(request.getCredentialScope()).wireName());
        }
        // 2026-11-21：字段白名单/命名空间同款「null = 不改」；传空清单/全空白 = 清空
        // （归一后为空 → 落 null = 不限制），与配额「给了就校验」同判例。
        if (request.getFieldAllowlist() != null) {
            record.setFieldAllowlist(requireFieldAllowlist(request.getFieldAllowlist()));
        }
        if (request.getNamespaces() != null) {
            record.setNamespaces(requireNamespaces(request.getNamespaces()));
        }
        if (request.getEnvironments() != null) {
            record.setEnvironments(requireEnvironments(request.getEnvironments()));
        }
        // 2026-11-21 波8：覆盖条目同款「null = 不改」；传空清单 = 清空（回到无覆盖基线）
        if (request.getScopeOverrides() != null) {
            record.setScopeOverrides(requireScopeOverrides(request.getScopeOverrides()));
        }
        if (request.getRequestsPerMinute() != null) {
            record.setRequestsPerMinute((int) clampQuota("requestsPerMinute",
                    request.getRequestsPerMinute().longValue(), role.getRequestsPerMinute(), role));
        }
        if (request.getDailyQuota() != null) {
            record.setDailyQuota(clampQuota("dailyQuota", request.getDailyQuota(),
                    role.getDailyQuota(), role));
        }
        if (request.getMonthlyQuota() != null) {
            record.setMonthlyQuota(clampQuota("monthlyQuota", request.getMonthlyQuota(),
                    role.getMonthlyQuota(), role));
        }
        if (request.getExpiresInDays() != null) {
            record.setExpiresAt(resolveExpiresAt(request.getExpiresInDays(), role, now));
        }

        appendAudit(record, "update", caller, now,
                policySnapshot(scopeBefore, fieldsBefore, namespacesBefore, environmentsBefore,
                        overridesBefore) + "->"
                        + policySnapshot(McpCredentialScope.ofStored(record.getCredentialScope()).wireName(),
                        record.getFieldAllowlist(), record.getNamespaces(), record.getEnvironments(),
                        record.getScopeOverrides() == null ? 0 : record.getScopeOverrides().size()));
        store.update(record);
        evictAuthCacheByKeyId(record.getId());
        audit(caller, "key.update", true, "id=" + record.getId());
        return record;
    }

    /**
     * 轮换：换明文与哈希，**保留权限、配额与全部用量**。
     *
     * <p>旧明文立即失效的机制就是哈希被替换——没有宽限期，也没有「双 key 并存」，
     * 因为并存期一旦忘记清理，就等于撤销从未发生。
     */
    public Issued rotate(Caller caller, String id) {
        McpKeyRecord record = requireAccessible(caller, id);
        long now = clock.getAsLong();
        assertUsable(record, now);

        String secret = generateSecret();
        record.setPrefix(secret.length() <= 16 ? secret : secret.substring(0, 16));
        record.setKeyHash(sha256Hex(secret));
        record.setSecretEncrypted(cipher.encrypt(secret));

        // 2026-11-20 G4：rotate 明记「口径保留」——轮换换凭据不换边界，留档要说得出来
        appendAudit(record, "rotate", caller, now,
                policySnapshot(McpCredentialScope.ofStored(record.getCredentialScope()).wireName(),
                        record.getFieldAllowlist(), record.getNamespaces(), record.getEnvironments(),
                        record.getScopeOverrides() == null ? 0 : record.getScopeOverrides().size())
                        + "(轮换保留)");
        store.update(record);
        evictAuthCacheByKeyId(record.getId());
        audit(caller, "key.rotate", true, "id=" + record.getId());
        return new Issued(record, secret);
    }

    /** 撤销。幂等：重复撤销不改 {@code revokedAt}（第一次发生的时间才是审计事实）。 */
    public McpKeyRecord revoke(Caller caller, String id) {
        McpKeyRecord record = requireAccessible(caller, id);
        long now = clock.getAsLong();
        if (record.isRevoked()) {
            return record;
        }
        McpKeyRecord revoked = store.revoke(record.getId(), now);
        if (revoked == null) {
            throw McpKeyException.notFound(id);
        }
        appendAudit(revoked, "revoke", caller, now, null);
        store.update(revoked);
        evictAuthCacheByKeyId(revoked.getId());
        audit(caller, "key.revoke", true, "id=" + revoked.getId());
        return revoked;
    }

    /**
     * 口径试算（2026-11-21，POST /keys/scope-preview 的数据面）：对**全合成 fixture**
     * 跑一遍与签发完全相同的校验（同一组 require* 助手）与同一套裁剪代码
     * （{@link McpCredentialPolicy#applyTo} + {@code ConfigSecretMasker} 字段感知
     * overload），输出「前/后对照 + 逐字段裁决」。
     *
     * <p><b>为什么不读真实目录</b>：试算的读者是「还没签发的人」，让他看真实连接
     * 等于在门禁之外先开了一扇展示窗；而合成 fixture 对同一入参产出确定性结果，
     * 也让前后对照可以被断言（读真实数据则每次刷新都可能变）。
     */
    public McpKeyScopePreview previewScope(McpKeySpec spec) {
        McpKeySpec request = spec == null ? new McpKeySpec() : spec;
        // 校验同签发：非法口径/字段/命名空间在试算里就必须 400——
        // 否则「试算通过、签发被拒」两套口径互相打脸。
        McpCredentialScope scope = requireCredentialScope(request.getCredentialScope());
        List<String> fieldAllowlist = requireFieldAllowlist(request.getFieldAllowlist());
        List<String> namespaces = requireNamespaces(request.getNamespaces());
        // 覆盖条目同判例：试算与签发共用同一组校验（否则「试算通过、签发被拒」互相打脸）
        List<Map<String, Object>> scopeOverrides = requireScopeOverrides(request.getScopeOverrides());
        return McpKeyScopePreview.simulate(scope, fieldAllowlist, namespaces, scopeOverrides);
    }

    // ───────────────────────── 读面 ─────────────────────────

    /** 可见范围：manage-all 见全部，其余只见本人（与 §8.2 GET 契约一致）。 */
    public List<McpKeyRecord> list(Caller caller) {
        List<McpKeyRecord> visible = new ArrayList<McpKeyRecord>();
        for (McpKeyRecord record : store.list()) {
            if (caller.canManageAll() || caller.owns(record)) {
                visible.add(record);
            }
        }
        return visible;
    }

    /** 明文取回（owner 或 ADMIN；成功与拒绝/失败均留痕，明文绝不进日志或审计）。 */
    public String revealSecret(Caller caller, String id) {
        if (caller == null) {
            audit(null, "key.reveal", false, "id=" + id, "FORBIDDEN:CALLER_REQUIRED");
            throw McpKeyException.forbidden("取回密钥明文需要认证身份");
        }
        McpKeyRecord record;
        try {
            record = requireAccessible(caller, id);
        } catch (McpKeyException denied) {
            boolean forbidden = denied.getStatus() != null && denied.getStatus().value() == 403;
            audit(caller, "key.reveal", false, "id=" + id,
                    forbidden ? "FORBIDDEN:" + denied.getCode() : denied.getCode());
            throw denied;
        }
        if (!StringUtils.hasText(record.getSecretEncrypted())) {
            audit(caller, "key.reveal", false, "id=" + record.getId() + " owner=" + record.getOwner(),
                    "SECRET_NOT_SAVED");
            throw McpKeyException.secretNotSaved(id);
        }
        String secret = cipher.decrypt(record.getSecretEncrypted());
        if (secret == null) {
            audit(caller, "key.reveal", false, "id=" + record.getId() + " owner=" + record.getOwner(),
                    "SECRET_UNREADABLE");
            throw McpKeyException.secretUnreadable(id);
        }
        audit(caller, "key.reveal", true, "id=" + record.getId() + " owner=" + record.getOwner(), null);
        return secret;
    }

    /**
     * 调用审计预览。
     *
     * <p><b>P2 起改读独立审计存储</b>（{@code McpCallAuditStore}），不再读 key 记录上的
     * {@code recentCalls}。旧实现的 {@code source=key-recent-calls} 只覆盖「每把 key 最近 100 条」
     * 且不含 {@code initialize}/{@code tools/list} 这类无 key 归属的调用——拿它当审计账本
     * 会让面板在 key 被轮换/删除后凭空丢历史。
     *
     * <p>权限口径不变：非 ADMIN 指定他人 key → 403（不是返回空列表）。空列表会让人误以为
     * 「没有调用」，而事实是「你没权看」——那是两个完全不同的事实。
     *
     * <p>{@code recorder} 为 null（宿主未装配审计存储）时回落旧行为并如实标注来源。
     */
    public Map<String, Object> calls(Caller caller, String keyId, Integer limit) {
        return calls(caller, keyId, limit, null);
    }

    /**
     * 带展示层筛选的分页版（keyword / window / status）。
     *
     * <p><b>为什么筛选要下推到服务端</b>：面板默认一次取 500 条、上限 2000，
     * 每行带工具名/IP/UA/requestId，一页接近 800KB。运维常见的动作是「只看今天失败的」，
     * 而原来的做法是把整页都传到浏览器再丢进垃圾桶——网络与前端解析都在为被筛掉的行付费。
     *
     * <p><b>语义不变</b>：筛选仍作用在**已取回的这一页**上（存储 SPI 不支持下推查询语法，
     * 见 {@link McpCallAuditStore} 类注释）。所以 {@code truncated} 继续按取回窗口判定——
     * 筛后条数变少**不代表**账本到头了，这一点必须在响应里分开表达（{@code scanned}）。
     */
    public Map<String, Object> calls(Caller caller, String keyId, Integer limit, Integer offset,
                                     String keyword, String window, String status, Integer minMs) {
        Map<String, Object> view = calls(caller, keyId, limit, offset);
        if (io.github.dengmeiluan.infra.mcp.audit.McpCallFilter.isNoop(keyword, window, status, minMs)) {
            view.put("filtered", Boolean.FALSE);
            return view;
        }
        Object rawRows = view.get("calls");
        java.util.List<?> all = rawRows instanceof java.util.List
                ? (java.util.List<?>) rawRows : java.util.Collections.emptyList();
        java.util.List<java.util.Map<String, Object>> kept = io.github.dengmeiluan.infra.mcp.audit.McpCallFilter
                .apply(all, keyword, window, status, minMs, clock.getAsLong());
        view.put("calls", kept);
        // 汇总跟着筛后的行走：否则「按 key 汇总」与表格会互相矛盾
        view.put("byKey", summarizeByKey(kept));
        view.put("byTool", summarizeByTool(kept));
        view.put("byHour", summarizeByHour(kept));
        view.put("count", Integer.valueOf(kept.size()));
        view.put("scanned", Integer.valueOf(all.size()));
        view.put("filtered", Boolean.TRUE);
        // truncated 保持原值（按取回窗口判定）：筛后变少 ≠ 账本到头
        return view;
    }

    /**
     * 分页版：offset 是「跳过最近多少条」。
     *
     * <p>为什么需要它：只有 limit 时，面板拿到的是「最近 500 条」，更早的留档**翻不到**——
     * 提示条只能建议「收窄筛选」。offset 让「加载更早」成为可能，
     * 而筛选仍然留在展示层（不把查询语法下推给宿主实现）。
     */
    public Map<String, Object> calls(Caller caller, String keyId, Integer limit, Integer offset) {
        int effectiveLimit = limit == null ? 500 : Math.max(1, Math.min(2000, limit.intValue()));
        int effectiveOffset = offset == null ? 0 : Math.max(0, offset.intValue());
        if (keyId != null) {
            // 越权判定必须在读存储之前：先读再过滤仍然会执行查询，而 403 应该是零副作用
            McpKeyRecord record = store.findById(keyId);
            if (record == null) {
                throw McpKeyException.notFound(keyId);
            }
            if (!caller.canManageAll() && !caller.owns(record)) {
                throw McpKeyException.forbidden("查看他人密钥的调用记录需要权限串 "
                        + McpKeyPermissions.KEY_MANAGE_ALL + "（key id=" + keyId + "）");
            }
        }
        if (auditRecorder != null) {
            return auditCalls(caller, keyId, effectiveLimit, effectiveOffset);
        }
        return legacyCalls(caller, keyId, effectiveLimit, effectiveOffset);
    }

    /**
     * 导出留痕（日志 + 宿主审计 SPI）。
     *
     * <p><b>为什么单独一个 action 而不是混进 tools/call 审计</b>：调用审计记的是
     * 「客户端调了什么」，导出记的是「人把哪一批账拿走了」——两者的主体、语义与
     * 合规用途都不同。混在一起会让宿主的审计表出现既不是调用也不是拒绝的第三种行，
     * 事后按 action 过滤就会漏。
     *
     * <p>方法口径取 {@code INTERNAL}：导出由登录态的人在控制台点出来，不是 MCP 协议里的调用。
     *
     * @param filtersSummary 已格式化好的筛选摘要（可为 {@code none}）
     */
    public void recordExport(Caller caller, String keyId, String format,
                             String filtersSummary, int rows, int scanned, boolean truncated) {
        String user = caller == null ? "-" : caller.getUsername();
        log.info("[mcp-export] user={} keyId={} format={} filters={} rows={} scanned={} truncated={} schema={}",
                user, keyId == null ? "-" : keyId, format, filtersSummary,
                Integer.valueOf(rows), Integer.valueOf(scanned), Boolean.valueOf(truncated),
                Integer.valueOf(1));
        if (auditLogger == null) {
            return;
        }
        // resource 是 SAFE-12 摘要：不含秘钥/URL/换行，只留范围与条数
        String resource = "format=" + format + ",filters=" + filtersSummary
                + ",rows=" + rows + ",scanned=" + scanned;
        auditLogger.audit(InfraAuditEvent.builder()
                .module("infrastructure-mcp-key")
                .action("export")
                .username(user)
                .method("INTERNAL")
                .url("/mcp/keys/calls/export#" + format)
                .success(true)
                .resource(resource)
                .build());
    }

    /**
     * 把「这次给了多少、是否可能还有更多」如实写进响应。
     *
     * <p>为什么不能只给 count：默认 limit 是 500、上限 2000，而面板过去拿 count
     * 直接渲染成「共 N 条」——当账本里有 5000 条时，界面说的是「一共 500 条」
     * 而不是「最近 500 条，还有更多」。「截断」被说成「全部」，与「空不等于没有」是同一类谎。
     *
     * <p>truncated 的语义是**可能还有更多**（恰好取满即视为可能截断）：宁可多说一句，
     * 也不要让运维以为翻到最后一页就等于看完了。
     */
    private static void putPaging(Map<String, Object> view, int count, int limit, int offset) {
        view.put("count", Integer.valueOf(count));
        view.put("limit", Integer.valueOf(limit));
        view.put("offset", Integer.valueOf(offset));
        // 取满 limit 即视为「可能还有更多」：宁可多说一句，也不让运维以为翻到底就是全部
        view.put("truncated", Boolean.valueOf(count >= limit));
    }
    /** P2 主路径：读独立审计存储。 */
    private Map<String, Object> auditCalls(Caller caller, String keyId, int limit, int offset) {
        if (keyId == null && !caller.canManageAll()) {
            // 非 ADMIN 只能看自己的 key：把范围收窄到「本人 key 的 id 集合」，
            // 而不是在全量账本上过滤——后者要求存储支持「按多个 keyId 查」，
            // 而那会把 SPI 的形状绑死在宿主实现的查询能力上。
            return ownCalls(caller, limit, offset);
        }
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (McpCallAudit record : auditRecorder.list(keyId, limit, offset)) {
            rows.add(record.toMap());
        }
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("calls", rows);
        view.put("byKey", summarizeByKey(rows));
        view.put("byTool", summarizeByTool(rows));
        view.put("byHour", summarizeByHour(rows));
        view.put("byKeyScope", "window");
        putPaging(view, rows.size(), limit, offset);
        view.put("retentionDays", Integer.valueOf(auditRecorder.retentionDays()));
        view.put("source", auditRecorder.source());
        view.put("durable", Boolean.valueOf(auditRecorder.isDurable()));
        view.put("store", auditRecorder.storeKind());
        return view;
    }

    /**
     * 按**小时**汇总（UTC，窗口内口径）。
     *
     * <p>为什么这条带存在：知道「哪个工具慢」之后，下一个问题必然是「几点开始慢」——
     * 是持续性的，还是某个整点开始的抖动，决定下一步该查容量还是查外部依赖。
     *
     * <p>桶按 **UTC 整点**对齐并显式标注（面板所有时间都按 UTC 说，不猜读者时区）；
     * 只输出**出现过的**小时，不补齐空小时——补空柱会被读成「这些小时有数据且都是 0」，
     * 与「空 ≠ 没有」是同一类谎。按小时升序，方便从左到右读时间走向。
     */
    private static List<Map<String, Object>> summarizeByHour(List<Map<String, Object>> rows) {
        Map<Long, Map<String, Object>> acc = new TreeMap<Long, Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            long at = numberOf(row.get("at"));
            if (at <= 0L) {
                continue;
            }
            long bucketStart = at - (at % HOUR_MILLIS);
            Map<String, Object> bucket = acc.get(Long.valueOf(bucketStart));
            if (bucket == null) {
                bucket = new LinkedHashMap<String, Object>();
                bucket.put("hour", Long.valueOf(bucketStart));
                bucket.put("count", Integer.valueOf(0));
                bucket.put("failed", Integer.valueOf(0));
                bucket.put("totalMs", Long.valueOf(0L));
                bucket.put("maxMs", Long.valueOf(0L));
                acc.put(Long.valueOf(bucketStart), bucket);
            }
            bucket.put("count", Integer.valueOf(((Integer) bucket.get("count")).intValue() + 1));
            if (!Boolean.TRUE.equals(row.get("ok"))) {
                bucket.put("failed", Integer.valueOf(((Integer) bucket.get("failed")).intValue() + 1));
            }
            long ms = numberOf(row.get("ms"));
            bucket.put("totalMs", Long.valueOf(((Long) bucket.get("totalMs")).longValue() + ms));
            bucket.put("maxMs", Long.valueOf(Math.max(((Long) bucket.get("maxMs")).longValue(), ms)));
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> bucket : acc.values()) {
            int count = ((Integer) bucket.get("count")).intValue();
            long total = ((Long) bucket.get("totalMs")).longValue();
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("hour", bucket.get("hour"));
            row.put("count", Integer.valueOf(count));
            row.put("failed", bucket.get("failed"));
            row.put("avgMs", Long.valueOf(count == 0 ? 0L : total / count));
            row.put("maxMs", bucket.get("maxMs"));
            out.add(row);
        }
        return out;
    }

    /** 一小时的毫秒数：整点对齐用，写成常量避免魔数散落。 */
    private static final long HOUR_MILLIS = 3_600_000L;

    /**
     * 按**工具**汇总当前这一页留档（窗口内口径）。
     *
     * <p>为什么与 byKey 并列：byKey 回答「谁在打最多」，而「哪条慢得离谱」的下一步
     * 一定是「哪个工具慢」——两个问题在同一屏上先后出现。放服务端算的理由与 byKey 相同：
     * 前端再算一遍就是第二套口径，一旦与截断不一致，两个数字会互相矛盾。
     *
     * <p>排序按**最大耗时**倒序（不是调用量）：这条带的用途是定位慢工具，
     * 而「调用量大但每次都快」的工具排在最前面只会挡路。
     */
    private static List<Map<String, Object>> summarizeByTool(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> acc = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            String tool = row.get("tool") == null ? "unknown" : String.valueOf(row.get("tool"));
            Map<String, Object> bucket = acc.get(tool);
            if (bucket == null) {
                bucket = new LinkedHashMap<String, Object>();
                bucket.put("tool", tool);
                bucket.put("method", row.get("method"));
                bucket.put("count", Integer.valueOf(0));
                bucket.put("failed", Integer.valueOf(0));
                bucket.put("totalMs", Long.valueOf(0L));
                bucket.put("maxMs", Long.valueOf(0L));
                acc.put(tool, bucket);
            }
            bucket.put("count", Integer.valueOf(((Integer) bucket.get("count")).intValue() + 1));
            if (!Boolean.TRUE.equals(row.get("ok"))) {
                bucket.put("failed", Integer.valueOf(((Integer) bucket.get("failed")).intValue() + 1));
            }
            long ms = numberOf(row.get("ms"));
            bucket.put("totalMs", Long.valueOf(((Long) bucket.get("totalMs")).longValue() + ms));
            bucket.put("maxMs", Long.valueOf(Math.max(((Long) bucket.get("maxMs")).longValue(), ms)));
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> bucket : acc.values()) {
            int count = ((Integer) bucket.get("count")).intValue();
            long total = ((Long) bucket.get("totalMs")).longValue();
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("tool", bucket.get("tool"));
            row.put("method", bucket.get("method"));
            row.put("count", Integer.valueOf(count));
            row.put("failed", bucket.get("failed"));
            row.put("avgMs", Long.valueOf(count == 0 ? 0L : total / count));
            row.put("maxMs", bucket.get("maxMs"));
            out.add(row);
        }
        Collections.sort(out, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> left, Map<String, Object> right) {
                return Long.compare(((Long) right.get("maxMs")).longValue(),
                        ((Long) left.get("maxMs")).longValue());
            }
        });
        return out;
    }

    /**
     * 按 key 汇总当前这一页留档（窗口内口径）。
     *
     * <p>为什么在服务端算：面板把「哪把 key 最慢、失败最多」当作第一眼要看到的判断依据，
     * 而这份聚合如果放前端，就成了「第二套统计口径」——一旦与后端的截断/窗口不一致，
     * 两个数字会互相矛盾。放在这里，天然与 calls 同源。
     *
     * <p>口径说明写进返回值（{@code scope=window}）：它统计的是**本次取回的这些行**，
     * 不是全量账本——面板上必须照此标明，否则又是一个「截断说成全部」。
     */
    private static List<Map<String, Object>> summarizeByKey(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> acc = new LinkedHashMap<String, Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            String keyId = String.valueOf(row.get("keyId"));
            Map<String, Object> bucket = acc.get(keyId);
            if (bucket == null) {
                bucket = new LinkedHashMap<String, Object>();
                bucket.put("keyId", row.get("keyId"));
                bucket.put("keyName", row.get("keyName"));
                bucket.put("count", Integer.valueOf(0));
                bucket.put("failed", Integer.valueOf(0));
                bucket.put("totalMs", Long.valueOf(0L));
                bucket.put("maxMs", Long.valueOf(0L));
                acc.put(keyId, bucket);
            }
            bucket.put("count", Integer.valueOf(((Integer) bucket.get("count")).intValue() + 1));
            if (!Boolean.TRUE.equals(row.get("ok"))) {
                bucket.put("failed", Integer.valueOf(((Integer) bucket.get("failed")).intValue() + 1));
            }
            long ms = numberOf(row.get("ms"));
            bucket.put("totalMs", Long.valueOf(((Long) bucket.get("totalMs")).longValue() + ms));
            bucket.put("maxMs", Long.valueOf(Math.max(((Long) bucket.get("maxMs")).longValue(), ms)));
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> bucket : acc.values()) {
            int count = ((Integer) bucket.get("count")).intValue();
            long total = ((Long) bucket.get("totalMs")).longValue();
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("keyId", bucket.get("keyId"));
            row.put("keyName", bucket.get("keyName"));
            row.put("count", Integer.valueOf(count));
            row.put("failed", bucket.get("failed"));
            row.put("avgMs", Long.valueOf(count == 0 ? 0L : total / count));
            row.put("maxMs", bucket.get("maxMs"));
            out.add(row);
        }
        // 按调用量倒序：第一眼要看的是「谁在打最多」
        Collections.sort(out, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> left, Map<String, Object> right) {
                return Integer.compare(((Integer) right.get("count")).intValue(),
                        ((Integer) left.get("count")).intValue());
            }
        });
        return out;
    }

    /** 非 ADMIN + 未指定 keyId：逐把本人 key 取，再按时间倒序合并。 */
    private Map<String, Object> ownCalls(Caller caller, int limit, int offset) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (McpKeyRecord record : store.list()) {
            if (!caller.owns(record)) {
                continue;
            }
            // 每把 key 各取 limit+offset 条：合并排序后再统一跳过 offset，
            // 这样跨 key 的合并分页与单 key 分页语义一致。
            for (McpCallAudit audit : auditRecorder.list(record.getId(), limit + offset)) {
                rows.add(audit.toMap());
            }
        }
        Collections.sort(rows, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> left, Map<String, Object> right) {
                return Long.compare(numberOf(right.get("at")), numberOf(left.get("at")));
            }
        });
        if (offset >= rows.size()) {
            rows = new ArrayList<Map<String, Object>>();
        } else {
            int end = Math.min(rows.size(), offset + limit);
            rows = new ArrayList<Map<String, Object>>(rows.subList(offset, end));
        }
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("calls", rows);
        view.put("byKey", summarizeByKey(rows));
        view.put("byTool", summarizeByTool(rows));
        view.put("byHour", summarizeByHour(rows));
        view.put("byKeyScope", "window");
        putPaging(view, rows.size(), limit, offset);
        view.put("retentionDays", Integer.valueOf(auditRecorder.retentionDays()));
        view.put("source", auditRecorder.source());
        view.put("durable", Boolean.valueOf(auditRecorder.isDurable()));
        view.put("store", auditRecorder.storeKind());
        return view;
    }

    /** 未装配审计存储时的回落（P1 行为，来源如实标注）。 */
    private Map<String, Object> legacyCalls(Caller caller, String keyId, int limit, int offset) {
        long now = clock.getAsLong();
        long floor = now - Math.max(7, properties.getAuditRetentionDays()) * DAY_MILLIS;

        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        for (McpKeyRecord record : store.list()) {
            boolean visible = caller.canManageAll() || caller.owns(record);
            if (keyId != null && !keyId.equals(record.getId())) {
                continue;
            }
            if (!visible) {
                if (keyId != null) {
                    // 指定了他人 key：明确 403，而不是返回空列表让人以为「没有调用」
                    throw McpKeyException.forbidden("查看他人密钥的调用记录需要权限串 "
                            + McpKeyPermissions.KEY_MANAGE_ALL + "（key id=" + keyId + "）");
                }
                continue;
            }
            for (Map<String, Object> call : record.getRecentCalls()) {
                long at = numberOf(call.get("at"));
                if (at < floor) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<String, Object>(call);
                row.put("keyId", record.getId());
                row.put("keyName", record.getName());
                row.put("owner", record.getOwner());
                // 2026-11-20：回落路径的行也带 argsDigest 键（null）——REST 面的行形状
                // 按同一份 toMap 契约稳定，前端不必按 source 分支取字段。
                row.put("argsDigest", null);
                // 2026-11-20 G4：回落行补口径（归一化 wire 名，存量 null 按 full 解释）。
                // recentCalls 预览没有快照可谈，key 记录就是它唯一的事实源；且该路径
                // 只有 store key 会进来（yml key 不计量），不存在 yml 口径缺失问题。
                row.put("credentialScope", McpCredentialScope.ofStored(record.getCredentialScope()).wireName());
                rows.add(row);
            }
        }
        Collections.sort(rows, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> left, Map<String, Object> right) {
                return Long.compare(numberOf(right.get("at")), numberOf(left.get("at")));
            }
        });
        if (offset >= rows.size()) {
            rows = new ArrayList<Map<String, Object>>();
        } else {
            int end = Math.min(rows.size(), offset + limit);
            rows = new ArrayList<Map<String, Object>>(rows.subList(offset, end));
        }

        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("calls", rows);
        view.put("byKey", summarizeByKey(rows));
        view.put("byTool", summarizeByTool(rows));
        view.put("byHour", summarizeByHour(rows));
        view.put("byKeyScope", "window");
        putPaging(view, rows.size(), limit, offset);
        view.put("retentionDays", Math.max(7, properties.getAuditRetentionDays()));
        view.put("source", "key-recent-calls");
        view.put("durable", Boolean.FALSE);
        view.put("store", "key-recent-calls");
        return view;
    }

    /** GET /keys 的伴生信息（调用者、上限、可签发工具面、保留期）。 */
    public Map<String, Object> envelope(Caller caller) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        Map<String, Object> callerView = new LinkedHashMap<String, Object>();
        callerView.put("username", caller.getUsername());
        callerView.put("role", caller.getRole().name());
        callerView.put("canManageAll", caller.canManageAll());
        callerView.put("canIssue", caller.canIssue());
        callerView.put("canRevoke", caller.canRevoke());
        view.put("caller", callerView);
        view.put("canManageAll", caller.canManageAll());

        Map<String, Object> limits = new LinkedHashMap<String, Object>();
        limits.put("maxKeysPerOwner", properties.getMaxKeysPerOwner());
        limits.put("adminMaxKeysPerOwner", properties.getAdminMaxKeysPerOwner());
        limits.put("roleCaps", roleCaps());
        view.put("limits", limits);

        List<Map<String, Object>> tools = new ArrayList<Map<String, Object>>();
        if (registry != null) {
            for (McpToolDefinition definition : registry.listDefinitions()) {
                Map<String, Object> tool = new LinkedHashMap<String, Object>();
                tool.put("name", definition.getName());
                tool.put("readOnly", definition.isReadOnly());
                tool.put("actions", new ArrayList<String>(definition.getActions()));
                tools.add(tool);
            }
        }
        view.put("availableTools", tools);
        view.put("auditRetentionDays", Math.max(7, properties.getAuditRetentionDays()));
        return view;
    }

    private Map<String, Object> roleCaps() {
        Map<String, Object> caps = new LinkedHashMap<String, Object>();
        for (McpKeyRole role : McpKeyRole.values()) {
            Map<String, Object> cap = new LinkedHashMap<String, Object>();
            cap.put("requestsPerMinute", role.getRequestsPerMinute());
            cap.put("dailyQuota", role.getDailyQuota());
            cap.put("monthlyQuota", role.getMonthlyQuota());
            cap.put("maxExpiresInDays", role.getMaxExpiresInDays());
            caps.put(role.name(), cap);
        }
        return caps;
    }

    // ───────────────────────── 认证 / 计量 ─────────────────────────

    /**
     * 按主键取记录（计量落账用：一次调用结束后才知道结果，此时按 id 重取再记账）。
     * 不做权限裁决——认证链与计量链不需要宿主会话身份。
     */
    public McpKeyRecord findById(String id) {
        return id == null ? null : store.findById(id);
    }

    /**
     * 按明文认证：命中返回记录，未命中/已撤销/已过期返回 null。
     *
     * <p>为什么「已撤销/已过期」也返回 null 而不是各自的异常：外部客户端只应知道
     * 「这把 key 不好使了」——区分过期与撤销等于告诉攻击者这把 key 曾经真实存在过。
     * 管理面要区分，那条链走 {@link #requireAccessible}，两者刻意不同。
     */
    public McpKeyRecord authenticate(String plaintext) {
        if (!StringUtils.hasText(plaintext)) {
            return null;
        }
        String hash = sha256Hex(plaintext);
        long now = clock.getAsLong();
        CachedAuthEntry cached = authCache.get(hash);
        if (cached != null && now < cached.expiresAtMs && cached.record != null) {
            if (cached.record.isUsable(now)) {
                return cached.record;
            }
            authCache.remove(hash);
            return null;
        }
        McpKeyRecord record = store.findByHash(hash);
        if (record == null || !record.isUsable(now)) {
            authCache.remove(hash);
            return null;
        }
        if (authCache.size() >= AUTH_CACHE_MAX_SIZE) {
            authCache.clear();
        }
        authCache.put(hash, new CachedAuthEntry(record, now + AUTH_CACHE_TTL_MS));
        return record;
    }

    /**
     * 原子配额预占（60s 窗口 → UTC 日 → UTC 月 + 撤销/过期强校验，单次原子落账）。
     */
    public void reserveQuota(McpKeyRecord record) {
        if (record == null) {
            return;
        }
        long now = clock.getAsLong();
        String dayKey = McpKeyRecord.utcDayKey(now);
        String monthKey = McpKeyRecord.utcMonthKey(now);
        McpKeyStore.QuotaReservationResult result =
                store.reserveQuotaAtomic(record.getId(), now, dayKey, monthKey);
        if (result == null) {
            throw McpKeyException.revokedOrExpired(record.getId());
        }
        switch (result.getOutcome()) {
            case ALLOWED:
                synchronized (record) {
                    record.setWindowStart(result.getWindowStart());
                    record.setWindowCount(result.getWindowCount());
                    record.setDayKey(result.getDayKey());
                    record.setDayCount(result.getDayCount());
                    record.setMonthKey(result.getMonthKey());
                    record.setMonthCount(result.getMonthCount());
                    record.setRequestCount(result.getRequestCount());
                    record.getDailyCounts().put(dayKey, Long.valueOf(result.getDayCount()));
                    pruneDailyCounts(record);
                }
                return;
            case RATE_LIMITED:
                throw McpKeyException.rateLimited(result.getRetryAfterSeconds(), (int) result.getLimitValue());
            case DAILY_QUOTA_EXCEEDED:
                throw McpKeyException.dailyQuotaExceeded(result.getLimitValue());
            case MONTHLY_QUOTA_EXCEEDED:
                throw McpKeyException.monthlyQuotaExceeded(result.getLimitValue());
            case UNUSABLE:
            default:
                evictAuthCacheByKeyId(record.getId());
                throw McpKeyException.revokedOrExpired(record.getId());
        }
    }

    /**
     * 落一次调用的计量（成功失败都记，失败不影响执行）。
     * JDBC 模式下按 keyId 内存写合并每 1s 批量落盘，避免每次调用重写整行。
     */
    public void recordCall(McpKeyRecord record, String tool, boolean success, long elapsedMillis) {
        if (record == null) {
            return;
        }
        long now = clock.getAsLong();
        try {
            if (store.prefersStatCoalescing()) {
                pendingStats.compute(record.getId(), (k, existing) -> existing == null
                        ? new McpKeyStore.KeyStatDelta(now, tool, success ? 0L : 1L)
                        : existing.merge(now, tool, success));
                synchronized (record) {
                    record.setLastUsedAt(now);
                    record.setLastTool(tool);
                    if (!success) {
                        record.setErrorCount(record.getErrorCount() + 1L);
                    }
                }
                return;
            }
            synchronized (record) {
                record.setLastUsedAt(now);
                record.setLastTool(tool);
                Long previous = record.getToolCounts().get(tool);
                record.getToolCounts().put(tool,
                        Long.valueOf(previous == null ? 1L : previous.longValue() + 1L));
                if (!success) {
                    record.setErrorCount(record.getErrorCount() + 1L);
                }
                Map<String, Object> call = new LinkedHashMap<String, Object>();
                call.put("at", Long.valueOf(now));
                call.put("tool", tool);
                call.put("ok", Boolean.valueOf(success));
                call.put("ms", Long.valueOf(elapsedMillis));
                record.getRecentCalls().add(call);
                trimTail(record.getRecentCalls(), RECENT_CALLS_LIMIT);
                pruneCallsByRetention(record, now);
            }
            store.recordCall(record);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 调用计量写入失败（不影响本次调用结果）：{}", ex.getMessage());
        }
    }

    /** 基于同库 PG infra_mcp_call 覆盖索引直出单 Key 或全局的近 N 天用量趋势与工具分布。 */
    public McpCallAuditStore.KeyUsageSummary usageTrend(Caller caller, String keyId, int days) {
        int clampedDays = Math.max(1, Math.min(31, days));
        String normalizedKeyId = keyId == null || keyId.trim().isEmpty() ? null : keyId.trim();
        if (normalizedKeyId != null) {
            requireAccessible(caller, normalizedKeyId);
        }
        if (auditRecorder == null) {
            return McpCallAuditStore.KeyUsageSummary.empty();
        }
        long now = clock.getAsLong();
        if (normalizedKeyId != null || caller == null || caller.canManageAll()) {
            return auditRecorder.summarizeKeyUsage(normalizedKeyId, clampedDays, 20, now);
        }
        // 非 manage-all 用户请求 keyId=null 时：只聚合本人名下所有 Key，严格属主隔离
        List<McpKeyRecord> ownKeys = list(caller);
        long total = 0L;
        long failed = 0L;
        Map<String, Long> dailyCounts = new LinkedHashMap<String, Long>();
        Map<String, Long> toolCounts = new LinkedHashMap<String, Long>();
        List<Map<String, Object>> recentCalls = new ArrayList<Map<String, Object>>();
        for (McpKeyRecord rec : ownKeys) {
            McpCallAuditStore.KeyUsageSummary part = auditRecorder.summarizeKeyUsage(
                    rec.getId(), clampedDays, 10, now);
            total += part.getTotalCalls();
            failed += part.getFailedCalls();
            for (Map.Entry<String, Long> e : part.getDailyCounts().entrySet()) {
                Long prev = dailyCounts.get(e.getKey());
                dailyCounts.put(e.getKey(), Long.valueOf((prev == null ? 0L : prev.longValue()) + e.getValue().longValue()));
            }
            for (Map.Entry<String, Long> e : part.getToolCounts().entrySet()) {
                Long prev = toolCounts.get(e.getKey());
                toolCounts.put(e.getKey(), Long.valueOf((prev == null ? 0L : prev.longValue()) + e.getValue().longValue()));
            }
            recentCalls.addAll(part.getRecentCalls());
        }
        Collections.sort(recentCalls, new Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                long ta = a.get("at") instanceof Number ? ((Number) a.get("at")).longValue() : 0L;
                long tb = b.get("at") instanceof Number ? ((Number) b.get("at")).longValue() : 0L;
                return Long.compare(tb, ta);
            }
        });
        if (recentCalls.size() > 20) {
            recentCalls = new ArrayList<Map<String, Object>>(recentCalls.subList(0, 20));
        }
        return new McpCallAuditStore.KeyUsageSummary(total, failed, dailyCounts, toolCounts, recentCalls);
    }

    /** 控制台 REST 视图：返回补齐连续 N 天桶（UTC 日期升序）的用量趋势与工具分布。 */
    public Map<String, Object> usageTrendView(Caller caller, String keyId, Integer days) {
        int clampedDays = days == null ? 7 : Math.max(1, Math.min(31, days.intValue()));
        String normalizedKeyId = keyId == null || keyId.trim().isEmpty() ? null : keyId.trim();
        McpCallAuditStore.KeyUsageSummary summary = usageTrend(caller, normalizedKeyId, clampedDays);
        long now = clock.getAsLong();

        List<Map<String, Object>> daily = new ArrayList<Map<String, Object>>(clampedDays);
        Map<String, Long> orderedDailyCounts = new LinkedHashMap<String, Long>(clampedDays);
        for (int i = clampedDays - 1; i >= 0; i--) {
            String dayKey = McpKeyRecord.utcDayKey(now - i * DAY_MILLIS);
            Long raw = summary.getDailyCounts().get(dayKey);
            long count = raw == null ? 0L : raw.longValue();
            orderedDailyCounts.put(dayKey, Long.valueOf(count));
            Map<String, Object> point = new LinkedHashMap<String, Object>();
            point.put("date", dayKey);
            point.put("count", Long.valueOf(count));
            daily.add(point);
        }

        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("days", Integer.valueOf(clampedDays));
        view.put("keyId", normalizedKeyId);
        view.put("scope", normalizedKeyId != null ? "key"
                : (caller != null && caller.canManageAll() ? "global" : "own"));
        view.put("totalCalls", Long.valueOf(summary.getTotalCalls()));
        view.put("failedCalls", Long.valueOf(summary.getFailedCalls()));
        view.put("daily", daily);
        view.put("dailyCounts", orderedDailyCounts);
        view.put("toolCounts", summary.getToolCounts());
        view.put("recentCalls", summary.getRecentCalls());
        view.put("source", auditRecorder == null ? "none" : auditRecorder.source());
        view.put("durable", Boolean.valueOf(auditRecorder != null && auditRecorder.isDurable()));
        return view;
    }

    /** 包内助手：供在线试调服务鉴权并取回记录。 */
    McpKeyRecord requireAccessibleRecord(Caller caller, String id) {
        return requireAccessible(caller, id);
    }

    /** 包内助手：供服务端进程内在线试调瞬时解密明文（不直接暴露到浏览器，不走明文回显审计）。 */
    String decryptSecretForLiveProbe(Caller caller, String id) {
        McpKeyRecord record = requireAccessible(caller, id);
        assertUsable(record, clock.getAsLong());
        if (!StringUtils.hasText(record.getSecretEncrypted())) {
            throw McpKeyException.secretNotSaved(id);
        }
        String secret = cipher.decrypt(record.getSecretEncrypted());
        if (secret == null) {
            throw McpKeyException.secretUnreadable(id);
        }
        return secret;
    }

    void recordLiveProbeAudit(Caller caller, McpKeyRecord record, boolean ok, long totalMs) {
        audit(caller, "key.live-probe", ok,
                "id=" + (record == null ? "-" : record.getId()) + " ms=" + totalMs);
    }

    // ───────────────────────── 内部工具 ─────────────────────────

    private McpKeyRecord requireAccessible(Caller caller, String id) {
        McpKeyRecord record = id == null ? null : store.findById(id);
        if (record == null) {
            throw McpKeyException.notFound(id);
        }
        if (!caller.canManageAll() && !caller.owns(record)) {
            throw McpKeyException.forbidden("只能管理自己签发的密钥（key id=" + id + "，owner="
                    + record.getOwner() + "）；跨人操作需要权限串 "
                    + McpKeyPermissions.KEY_MANAGE_ALL);
        }
        return record;
    }

    private void assertUsable(McpKeyRecord record, long now) {
        if (record.isRevoked()) {
            throw McpKeyException.revoked(record.getId());
        }
        if (record.isExpired(now)) {
            throw McpKeyException.expired(record.getId(), record.getExpiresAt());
        }
    }

    private String requireName(String name) {
        if (!StringUtils.hasText(name)) {
            throw McpKeyException.invalidRequest("name 必填：请给这把 key 一个能认出用途的名字（≤80 字符），"
                    + "例如 \"cursor-readonly\"");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 80) {
            throw McpKeyException.invalidRequest("name 超长（" + trimmed.length()
                    + " > 80）：请缩短到 80 字符以内，例如 \"cursor-readonly\"");
        }
        return trimmed;
    }

    private McpKeyException invalidRole(String role) {
        StringBuilder valid = new StringBuilder();
        for (McpKeyRole candidate : McpKeyRole.values()) {
            if (valid.length() > 0) {
                valid.append(" / ");
            }
            valid.append(candidate.name());
        }
        return McpKeyException.invalidRequest("role=\"" + role + "\" 无法识别：合法值是 " + valid
                + "（留空 = 沿用签发人自己的档位）");
    }

    /**
     * 口径严格校验（签发/改口径链）：空 = 跟走全局默认档（未配置时 full，2026-11-20 G3）；
     * 给了就必须命中四档（报错风格与 {@link #invalidRole} 同款——报文带合法值全集）。
     */
    private McpCredentialScope requireCredentialScope(String raw) {
        if (!StringUtils.hasText(raw)) {
            return defaultCredentialScope();
        }
        McpCredentialScope parsed = McpCredentialScope.parseStrict(raw);
        if (parsed == null) {
            throw McpKeyException.invalidRequest("credentialScope=\"" + raw + "\" 无法识别：合法值是 "
                    + McpCredentialScope.wireNames()
                    + "（留空 = 跟走全局默认档 infrastructure.mcp.default-credential-scope，"
                    + "未配置时为 full）");
        }
        return parsed;
    }

    /**
     * 全局默认口径解析（2026-11-20 G3）：未配置 = full（存量宿主零变化）；
     * 非空但未知 → WARN 后回落 full。
     *
     * <p>为什么 WARN 而不是拒绝签发：默认档是**缺省**不是**入参**，签发人并不知道
     * 宿主配过它——把配置错误报成签发人的 400 会让人摸不着头脑。但静默回落等于
     * 「以为全仓 endpoint、实际签了把 full」，所以日志必须喊出来（判例与 G2 yml key
     * 的 {@code McpAccessService#configKeyScope} 同款：行为回落、日志喊话）。
     */
    private McpCredentialScope defaultCredentialScope() {
        String raw = properties.getDefaultCredentialScope();
        if (!StringUtils.hasText(raw)) {
            return McpCredentialScope.FULL;
        }
        McpCredentialScope parsed = McpCredentialScope.parseStrict(raw);
        if (parsed == null) {
            log.warn("[Infrastructure] infrastructure.mcp.default-credential-scope=\"{}\" 无法识别"
                    + "（合法值：{}），签发缺省回落 full——请改正配置",
                    raw, McpCredentialScope.wireNames());
            return McpCredentialScope.FULL;
        }
        return parsed;
    }

    /**
     * 字段白名单严格校验（2026-11-21）：null/空 = 不限制（落 null）；每一项必须
     * ∈ {@link McpKeyFieldCatalog} 合法全集且非密码类——密码类字段（password/
     * secretKey/token 等）任何档都不可见，收进 allowlist 等于让签发人以为密码
     * 可见性被精确控制了，必须当场 400（报文风格与 {@link #requireCredentialScope} 同款）。
     *
     * @return 归一后的清单（去空去重、顺序保留）；归一后为空 → null（不限制）
     */
    private static List<String> requireFieldAllowlist(List<String> requested) {
        if (requested == null) {
            return null;
        }
        List<String> normalized = McpKeySpec.normalize(requested);
        if (normalized.isEmpty()) {
            return null;
        }
        for (String field : normalized) {
            if (McpKeyFieldCatalog.isSecretField(field)) {
                throw McpKeyException.invalidRequest("fieldAllowlist 含密码类字段 \"" + field
                        + "\"：密码类字段任何口径都不可见（用户诉求：最多查到连接串/账号，"
                        + "暂时不提供密码）；合法字段是 "
                        + McpKeyFieldCatalog.describeAllFields());
            }
            if (!McpKeyFieldCatalog.isAllowableField(field)) {
                throw McpKeyException.invalidRequest("fieldAllowlist 字段 \"" + field
                        + "\" 无法识别：合法字段是 " + McpKeyFieldCatalog.describeAllFields()
                        + "（留空 = 不限制；密码类字段不可选）");
            }
        }
        return normalized;
    }

    /**
     * 命名空间作用域校验（2026-11-21）：null/空 = 不限制；非空时每项必须是
     * 非空白串（空白项 400 而不是静默丢弃——「以为圈了 ns-a、实际圈了个空串」
     * 是作用域错觉）。去重去空格、顺序保留。
     *
     * @return 归一后的清单；归一后为空 → null（不限制）
     */
    /**
     * 环境作用域校验（2026-11-24）：null/空 = 不限制；非空时每项必须非空白。
     * 小写归一（与 EnvironmentDomains 的大小写不敏感同向）；去重保序。
     *
     * @return 归一后的清单；归一后为空 → null（不限制）
     */
    private static List<String> requireEnvironments(List<String> requested) {
        if (requested == null) {
            return null;
        }
        List<String> normalized = new ArrayList<String>();
        for (String item : requested) {
            if (item == null || item.trim().isEmpty()) {
                throw McpKeyException.invalidRequest("environments 含空白项：每一项都必须是"
                        + "非空白环境名（留空清单 = 不限制）");
            }
            String trimmed = item.trim().toLowerCase(java.util.Locale.ROOT);
            if (!normalized.contains(trimmed)) {
                normalized.add(trimmed);
            }
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static List<String> requireNamespaces(List<String> requested) {
        if (requested == null) {
            return null;
        }
        List<String> normalized = new ArrayList<String>();
        for (String item : requested) {
            if (item == null || item.trim().isEmpty()) {
                throw McpKeyException.invalidRequest("namespaces 含空白项：每一项都必须是"
                        + "非空白的 namespaceId（留空清单 = 不限制）");
            }
            String trimmed = item.trim();
            if (!normalized.contains(trimmed)) {
                normalized.add(trimmed);
            }
        }
        return normalized.isEmpty() ? null : normalized;
    }

    /**
     * 审计快照串（2026-11-21）：「档位 [+ fields=[..]] [+ ns=[..]] [+ overrides=N]」
     * ——仍是一个扁平字符串（不新造容器，判例同 credentialScope 快照）；未设置的字段
     * 不拼进去，既有条目（如 {@code full->meta}）形态零变化。覆盖条目只记**计数**
     * 不展开（条目内容多且带 match 坐标，展开会把快照串胀成账本；台账/检查器看全量）。
     */
    private static String policySnapshot(String scopeWireName,
                                         List<String> fieldAllowlist, List<String> namespaces,
                                         List<String> environments, int scopeOverrideCount) {
        StringBuilder snapshot = new StringBuilder(scopeWireName);
        if (fieldAllowlist != null && !fieldAllowlist.isEmpty()) {
            snapshot.append(" fields=").append(fieldAllowlist);
        }
        if (namespaces != null && !namespaces.isEmpty()) {
            snapshot.append(" ns=").append(namespaces);
        }
        if (environments != null && !environments.isEmpty()) {
            snapshot.append(" env=").append(environments);
        }
        if (scopeOverrideCount > 0) {
            snapshot.append(" overrides=").append(scopeOverrideCount);
        }
        return snapshot.toString();
    }

    /**
     * 覆盖条目严格校验（2026-11-21 波8；2026-11-22 match 增 tool/action 键）：
     * null = 不启用（落 null）；每条必须是
     * {@code match:{productType|environment|connectionId|tool|action 至少其一}} 的对象——
     * 五键全缺的条目是「永真覆盖」（命中一切行），静默落库等于给全部连接偷偷收窄，
     * 当场 400。tool/action 是调用上下文键（值如 {@code infra_connections} / {@code get}，
     * 只校验非空白字符串，不校验是否真实存在的工具——工具表是调用方语义），
     * 运行期只在 {@code McpCredentialPolicy#applyTo(row, tool, action)} 传入等值上下文时
     * 命中。条目 fieldAllowlist 走基线同一套拒绝链（未知字段 400、
     * <b>密码类 400——红线：密码任何口径/覆盖都不可见</b>）；match 出现五键之外的
     * 未知键（如 tenant）当场 400、不静默忽略（与 fieldAllowlist 同一纪律，
     * 2026-11-21 R168）；expiresAt 给了就必须是
     * ISO-8601（Instant.parse 词汇），拼错 400（打错时间戳的「临时口径」会永不过期
     * 或立即失效，静默容忍比拒绝危险）。
     *
     * @return 归一后的条目副本（match 键 trim、清单去重序稳、空 match 值剔除）；
     *         归一后为空 → null（不启用）
     */
    private static List<Map<String, Object>> requireScopeOverrides(List<Map<String, Object>> requested) {
        if (requested == null) {
            return null;
        }
        List<Map<String, Object>> normalized = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> entry : requested) {
            if (entry == null) {
                continue;
            }
            Map<String, String> matchIn = entry.get("match") instanceof Map
                    ? asStringMap(entry.get("match")) : null;
            // R168：未知 match 键 400（与 fieldAllowlist「未知字段 400」同一纪律）——
            // 静默忽略会把「以为圈了 tenant、实际圈了个寂寞」的作用域错觉落库。
            if (matchIn != null) {
                for (String key : matchIn.keySet()) {
                    if (!"productType".equals(key) && !"environment".equals(key)
                            && !"connectionId".equals(key) && !"tool".equals(key)
                            && !"action".equals(key)) {
                        throw McpKeyException.invalidRequest("scopeOverrides.match 含未知键 \""
                                + key + "\"：合法键只有 productType / environment / connectionId"
                                + " / tool / action"
                                + "（未知键不静默忽略——与 fieldAllowlist 同一拒绝纪律）");
                    }
                }
            }
            Map<String, String> match = new LinkedHashMap<String, String>();
            for (String key : new String[] {"productType", "environment", "connectionId", "tool", "action"}) {
                String value = matchIn == null ? null : matchIn.get(key);
                if (value != null && value.trim().isEmpty()) {
                    throw McpKeyException.invalidRequest("scopeOverrides.match." + key
                            + " 是空白串：match 值必须是非空白（或整个键不给）");
                }
                if (value != null) {
                    match.put(key, value.trim());
                }
            }
            if (match.isEmpty()) {
                throw McpKeyException.invalidRequest("scopeOverrides 条目缺 match：至少给 "
                        + "productType / environment / connectionId / tool / action 之一"
                        + "（五键全缺 = 永真覆盖，"
                        + "等于给全部连接偷偷收窄，必须显式圈定命中范围）");
            }
            Object rawAllowlist = entry.get("fieldAllowlist");
            if (rawAllowlist != null && !(rawAllowlist instanceof List)) {
                throw McpKeyException.invalidRequest("scopeOverrides.fieldAllowlist 必须是字符串数组"
                        + "（与顶层 fieldAllowlist 同一词汇表，合法字段是 "
                        + McpKeyFieldCatalog.describeAllFields() + "）");
            }
            List<String> allowlist = rawAllowlist == null
                    ? null : requireFieldAllowlist(asStringList(rawAllowlist));
            Object rawExpiresAt = entry.get("expiresAt");
            if (rawExpiresAt != null && !(rawExpiresAt instanceof String)) {
                throw McpKeyException.invalidRequest("scopeOverrides.expiresAt 必须是 ISO-8601 字符串"
                        + "（如 2026-12-01T00:00:00Z），实际类型 " + rawExpiresAt.getClass().getSimpleName());
            }
            if (rawExpiresAt != null) {
                try {
                    java.time.Instant.parse((String) rawExpiresAt);
                } catch (java.time.format.DateTimeParseException ex) {
                    throw McpKeyException.invalidRequest("scopeOverrides.expiresAt=\""
                            + rawExpiresAt + "\" 无法解析：请用 ISO-8601（如 2026-12-01T00:00:00Z）");
                }
            }
            Map<String, Object> clean = new LinkedHashMap<String, Object>();
            clean.put("match", new LinkedHashMap<String, String>(match));
            if (allowlist != null) {
                clean.put("fieldAllowlist", allowlist);
            }
            if (rawExpiresAt != null) {
                clean.put("expiresAt", rawExpiresAt);
            }
            normalized.add(clean);
        }
        return normalized.isEmpty() ? null : normalized;
    }

    /** 自由 Map → 字符串值 Map（非字符串值转 String；键保序）。 */
    private static Map<String, String> asStringMap(Object value) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                out.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return out;
    }

    /** 自由 List → 字符串 List（非字符串值转 String，null 剔除；requireFieldAllowlist 再判合法性）。 */
    private static List<String> asStringList(Object value) {
        List<String> out = new ArrayList<String>();
        for (Object item : (List<?>) value) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }

    /** 权限串：只收 infra:*，且（非 manage-all 时）不得超出签发人自己拥有的集合。 */
    private List<String> normalizePermissions(Caller caller, List<String> requested) {
        if (requested == null) {
            return null;
        }
        List<String> permissions = McpKeySpec.normalize(requested);
        for (String permission : permissions) {
            if (!McpKeyPermissions.isInfraPermission(permission)) {
                throw McpKeyException.invalidRequest("权限串 \"" + permission
                        + "\" 不是 MCP 权限：只接受 infra: 命名空间下的串，例如 "
                        + "infra:resource-locator:view / infra:connection:config");
            }
            if (!caller.canManageAll() && !caller.getPermissions().contains(permission)) {
                throw McpKeyException.forbidden("不能签发超出自身权限的串：\"" + permission
                        + "\" 不在当前身份的权限集里；请去掉该串，或申请 "
                        + McpKeyPermissions.KEY_MANAGE_ALL + " 后由管理员代签");
            }
        }
        return permissions;
    }

    /**
     * 工具白名单条目校验（2026-11-22 起支持 action 级形态）：条目两种形态——
     * {@code "工具名"} = 该工具全部 action；{@code "工具名:动作名"} = 仅该 action
     * （解析单点在 {@link McpPrincipal#parseAllowedToolEntry}）。工具名必须在注册表
     * 工具集、动作名必须在该工具定义的 actions 集合里，非法当场 400（报文带合法形态
     * 说明）——静默落一条永远命不中的条目，签发人会以为已经收窄/放行。
     */
    private List<String> normalizeAllowedTools(List<String> requested) {
        List<String> tools = McpKeySpec.normalize(requested);
        if (tools.isEmpty() || registry == null) {
            return tools;
        }
        List<String> available = new ArrayList<String>();
        for (McpToolDefinition definition : registry.listDefinitions()) {
            available.add(definition.getName());
        }
        for (String entry : tools) {
            String[] parts = McpPrincipal.parseAllowedToolEntry(entry);
            McpToolDefinition definition = registry.find(parts[0]);
            if (definition == null) {
                throw McpKeyException.invalidRequest("工具白名单条目 \"" + entry
                        + "\" 的工具名不在工具面里：可用工具是 " + available
                        + "；条目形态是 \"工具名\"（= 该工具全部 action）或 \"工具名:动作名\""
                        + "（= 仅该 action，如 infra_connections:get）；留空 allowedTools = 全部工具");
            }
            if (parts.length > 1 && !definition.getActions().contains(parts[1])) {
                throw McpKeyException.invalidRequest("工具白名单条目 \"" + entry
                        + "\" 的动作名不在 " + parts[0] + " 的动作集里：合法动作是 "
                        + new ArrayList<String>(definition.getActions())
                        + "；条目形态是 \"工具名\"（= 全部 action）或 \"工具名:动作名\"（= 仅该 action）");
            }
        }
        return tools;
    }

    private long clampQuota(String field, long requested, long max, McpKeyRole role) {
        if (requested <= 0L) {
            throw McpKeyException.invalidRequest(field + "=" + requested
                    + " 不合法：必须 > 0（想「不限」请给一个足够大的正数，本仓不提供无限配额档）");
        }
        if (requested > max) {
            throw McpKeyException.quotaInvalid(field, requested, max, role.name());
        }
        return requested;
    }

    private long resolveExpiresAt(Integer expiresInDays, McpKeyRole role, long now) {
        if (expiresInDays == null || expiresInDays.intValue() == 0) {
            return 0L;
        }
        if (expiresInDays.intValue() < 0) {
            throw McpKeyException.invalidRequest("expiresInDays=" + expiresInDays
                    + " 不合法：0 表示不过期，正数表示多少天后过期");
        }
        if (expiresInDays.intValue() > role.getMaxExpiresInDays()) {
            throw McpKeyException.invalidRequest("expiresInDays=" + expiresInDays + " 超过 "
                    + role.name() + " 档上限 " + role.getMaxExpiresInDays()
                    + " 天；请调小有效期，或改用更高角色档签发");
        }
        return now + expiresInDays.longValue() * DAY_MILLIS;
    }

    /** 每用户活跃 key 数上限（C.4：10 / ADMIN 100）。 */
    private void assertKeyCountWithinLimit(String owner, boolean admin) {
        int limit = admin ? properties.getAdminMaxKeysPerOwner() : properties.getMaxKeysPerOwner();
        long now = clock.getAsLong();
        int active = 0;
        for (McpKeyRecord record : store.list()) {
            if (owner.equals(record.getOwner()) && record.isUsable(now)) {
                active++;
            }
        }
        if (active >= Math.max(1, limit)) {
            throw McpKeyException.keyLimit(Math.max(1, limit), owner, admin);
        }
    }

    private void pruneDailyCounts(McpKeyRecord record) {
        List<String> keys = new ArrayList<String>(record.getDailyCounts().keySet());
        Collections.sort(keys);
        while (keys.size() > DAILY_COUNTS_LIMIT) {
            record.getDailyCounts().remove(keys.remove(0));
        }
    }

    private void pruneCallsByRetention(McpKeyRecord record, long now) {
        long floor = now - Math.max(7, properties.getAuditRetentionDays()) * DAY_MILLIS;
        List<Map<String, Object>> kept = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> call : record.getRecentCalls()) {
            if (numberOf(call.get("at")) >= floor) {
                kept.add(call);
            }
        }
        record.setRecentCalls(kept);
    }

    private static void trimTail(List<Map<String, Object>> rows, int limit) {
        while (rows.size() > limit) {
            rows.remove(0);
        }
    }

    /**
     * 管理动作进记录内 auditLog（30 条尾巴给面板看）。
     *
     * <p>2026-11-20 G4 起 {@code credentialScope} 携带口径事实，仍是一个扁平字符串键
     * （不新造容器）：create 记签出档、update 记「改前-&gt;改后」、rotate 记
     * 「档(轮换保留)」；revoke 不动口径，传 null 即维持既有条目形状。
     * 2026-11-21 起快照串可追加 {@code fields=[..]} / {@code ns=[..]} 摘要
     * （未设置不拼，见 {@link #policySnapshot}）。
     */
    private void appendAudit(McpKeyRecord record, String action, Caller caller, long now,
                             String credentialScope) {
        Map<String, Object> entry = new LinkedHashMap<String, Object>();
        entry.put("action", action);
        entry.put("actor", caller.getUsername());
        entry.put("role", caller.getRole().name());
        entry.put("at", Long.valueOf(now));
        if (credentialScope != null) {
            entry.put("credentialScope", credentialScope);
        }
        record.getAuditLog().add(entry);
        trimTail(record.getAuditLog(), AUDIT_LOG_LIMIT);
    }

    /** 管理动作进宿主审计 SPI（未实现则 no-op）；异常不得改变业务结果。 */
    private void audit(Caller caller, String action, boolean success, String detail) {
        audit(caller, action, success, detail, null);
    }

    private void audit(Caller caller, String action, boolean success, String detail, String errorMsg) {
        if (auditLogger == null) {
            return;
        }
        try {
            auditLogger.audit(InfraAuditEvent.builder()
                    .module("infrastructure-mcp")
                    .action(action)
                    .username(caller == null ? "anonymous" : caller.getUsername())
                    .method("HTTP")
                    .url("/api/infrastructure/mcp/keys")
                    .success(success)
                    .errorMsg(errorMsg)
                    .resource(detail == null ? "" : detail)
                    .build());
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 密钥管理审计写入失败（不改变业务结果）：{}", ex.getMessage());
        }
    }

    private String generateSecret() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return McpKeyRecord.PLAINTEXT_PREFIX
                + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String generateId() {
        byte[] bytes = new byte[12];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 认证唯一依据：SHA-256(明文) 的小写十六进制。 */
    public static String sha256Hex(String plaintext) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(plaintext.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("[Infrastructure] SHA-256 不可用，MCP key 无法认证", ex);
        }
    }

    private static long numberOf(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}

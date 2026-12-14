package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureSafeText;
import io.github.dengmeiluan.infra.mcp.McpCallContext;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraAuditEvent;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditLogger;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.spi.NoOpInfrastructureAuditLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PreDestroy;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基础设施统一安全审计核心服务（UI / REST / WS + AI-Agent MCP 双面闭环底座）。
 *
 * <p>核心不变量：
 * <ol>
 *   <li><b>旁路零故障</b>：持久化异常只 WARN 绝不阻断业务或 MCP 调用；</li>
 *   <li><b>零秘钥留痕</b>：任何文本入库前均过脱敏 + 长度裁剪，绝不落原始密码、令牌、秘钥或配置正文；</li>
 *   <li><b>防篡改封签</b>：当 {@code infrastructure.audit.hmac-key} 已配置时，自动为每条记录写入
 *       HMAC-SHA256 {@code integrityHash}，并支持常量时间验签 {@link #verifyIntegrity}；</li>
 *   <li><b>双向闭环无递归</b>：UI/WS 的 {@link InfraAuditEvent} 经桥接进入本服务；同时 MCP 侧的高危/严重/
 *       写动作/安全拦截事件经 ThreadLocal 递归守卫镜像回宿主 {@link InfrastructureAuditLogger}
 *       （{@code module="基础设施-MCP"}），确保宿主 {@code sys_audit_log} 同步可见；</li>
 *   <li><b>维护与业务解耦</b>：保留期下限 7 天，持久化审计由有界微批通道处理，清理在后台维护路径执行。</li>
 * </ol>
 */
public class InfraSecurityAuditService {

    private static final Logger log = LoggerFactory.getLogger(InfraSecurityAuditService.class);

    /** 请求属性标记：当前 HTTP 请求已写入过至少一条安全审计记录（供 401/403 兜底过滤器防重）。 */
    public static final String ATTR_AUDITED = InfraSecurityAuditService.class.getName() + ".audited";

    public static final String GUARD_WRITABLE_SECRET_UI_FORBIDDEN = "WRITABLE_SECRET_UI_FORBIDDEN";
    public static final String GUARD_PROD_PLATFORM_LINK_SECRET_FORBIDDEN = "PROD_PLATFORM_LINK_SECRET_FORBIDDEN";
    public static final String GUARD_MASKED_CONFIG_WRITE_FORBIDDEN = "MASKED_CONFIG_WRITE_FORBIDDEN";
    public static final String GUARD_MCP_IP_DENIED = "MCP_IP_DENIED";
    public static final String GUARD_INTERNAL_SYNC_IP_DENIED = "INTERNAL_SYNC_IP_DENIED";
    public static final String GUARD_DBX_EXPORT_IP_DENIED = "DBX_EXPORT_IP_DENIED";

    static final int MIN_RETENTION_DAYS = 7;
    static final int DEFAULT_RETENTION_DAYS = 30;
    static final long PRUNE_INTERVAL_MILLIS = 3_600_000L;
    static final long SERVER_ERROR_DEDUP_WINDOW_MILLIS = 60_000L;
    private static final int MAX_SERVER_ERROR_DEDUP_KEYS = 512;
    public static final String GUARD_SERVER_ERROR = "SERVER_ERROR";

    private static final String HOST_MIRROR_MODULE = "基础设施-MCP";

    private static final ThreadLocal<Boolean> MIRRORING_TO_HOST = new ThreadLocal<Boolean>();

    private static final Pattern INLINE_SECRET_PATTERN = Pattern.compile(
            "(?i)((?:password|passwd|pwd|secret|token|apikey|api[_-]?key|access[_-]?key|private[_-]?key|credential|authorization)\\s*[:=]\\s*)([^\\s,;\"'&}\\]]+)");
    private static final Pattern BEARER_PATTERN = Pattern.compile(
            "(?i)(Bearer\\s+)([A-Za-z0-9._~+/=-]+)");
    private static final Pattern IMCP_KEY_PATTERN = Pattern.compile(
            "imcp_[A-Za-z0-9_-]{8,}");
    private static final Pattern ACTION_IN_DIGEST = Pattern.compile(
            "\"action\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ENV_KV_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:env|environment|ns|namespaceId)\\s*[:=]\\s*\"?|\"(?:environment|namespaceId)\"\\s*:\\s*\")([a-zA-Z0-9._-]+)");

    private final InfraSecurityAuditStore store;
    private final InfrastructureAuditDigestService digestService;
    private final McpProperties mcpProperties;
    private final Supplier<InfrastructureAuditLogger> hostLoggerSupplier;
    private final Supplier<InfrastructureSecurityContext> securityContextSupplier;
    private final LongSupplier clock;
    private final boolean durable;
    private final AtomicLong lastPruneAt = new AtomicLong(0L);
    private final Cache<String, Long> serverErrorDedupLastSeen = Caffeine.newBuilder()
            .maximumSize(MAX_SERVER_ERROR_DEDUP_KEYS)
            .expireAfterWrite(java.time.Duration.ofMinutes(1))
            .build();
    private final BlockingQueue<InfraSecurityAuditRecord> pendingWrites = new ArrayBlockingQueue<>(2048);
    private volatile ScheduledExecutorService backgroundExecutor;
    private volatile LockProvider maintenanceLockProvider;
    private volatile boolean backgroundProcessing;
    private volatile boolean mcpRecorderAttached;
    /** 可选 MCP 密钥归属人解析器（keyId / keyPrefix / keyName → 签发人用户名）。 */
    private volatile Function<String, String> keyOwnerResolver;
    /** 抗伪造来源 IP 解析器（默认仅信任本机环回反代 127.0.0.1 / ::1）。 */
    private volatile TrustedClientIpResolver clientIpResolver = TrustedClientIpResolver.defaultLocalProxy();

    public void markMcpRecorderAttached() {
        this.mcpRecorderAttached = true;
    }

    public boolean isMcpRecorderAttached() {
        return mcpRecorderAttached;
    }

    public void setKeyOwnerResolver(Function<String, String> keyOwnerResolver) {
        this.keyOwnerResolver = keyOwnerResolver;
    }

    public void setClientIpResolver(TrustedClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver == null
                ? TrustedClientIpResolver.defaultLocalProxy()
                : clientIpResolver;
    }

    public TrustedClientIpResolver getClientIpResolver() {
        return clientIpResolver;
    }

    public InfraSecurityAuditService(InfraSecurityAuditStore store,
                                     InfrastructureAuditDigestService digestService,
                                     McpProperties mcpProperties,
                                     Supplier<InfrastructureAuditLogger> hostLoggerSupplier) {
        this(store, digestService, mcpProperties, hostLoggerSupplier, null, System::currentTimeMillis, null);
    }

    public InfraSecurityAuditService(InfraSecurityAuditStore store,
                                     InfrastructureAuditDigestService digestService,
                                     McpProperties mcpProperties,
                                     Supplier<InfrastructureAuditLogger> hostLoggerSupplier,
                                     LongSupplier clock) {
        this(store, digestService, mcpProperties, hostLoggerSupplier, null, clock, null);
    }

    public InfraSecurityAuditService(InfraSecurityAuditStore store,
                                     InfrastructureAuditDigestService digestService,
                                     McpProperties mcpProperties,
                                     Supplier<InfrastructureAuditLogger> hostLoggerSupplier,
                                     Supplier<InfrastructureSecurityContext> securityContextSupplier,
                                     LongSupplier clock) {
        this(store, digestService, mcpProperties, hostLoggerSupplier, securityContextSupplier, clock, null);
    }

    public InfraSecurityAuditService(InfraSecurityAuditStore store,
                                     InfrastructureAuditDigestService digestService,
                                     McpProperties mcpProperties,
                                     Supplier<InfrastructureAuditLogger> hostLoggerSupplier,
                                     Supplier<InfrastructureSecurityContext> securityContextSupplier,
                                     LongSupplier clock,
                                     Function<String, String> keyOwnerResolver) {
        this.store = store == null ? new InMemoryInfraSecurityAuditStore() : store;
        this.digestService = digestService;
        this.mcpProperties = mcpProperties;
        this.hostLoggerSupplier = hostLoggerSupplier;
        this.securityContextSupplier = securityContextSupplier;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.durable = this.store instanceof JdbcInfraSecurityAuditStore;
        this.keyOwnerResolver = keyOwnerResolver;
    }

    /** Starts the bounded micro-batch writer used by the auto-configured JDBC store. */
    public synchronized void startBackgroundProcessing(LockProvider lockProvider) {
        if (backgroundProcessing) {
            return;
        }
        this.maintenanceLockProvider = lockProvider;
        this.backgroundProcessing = true;
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "infra-security-audit-writer");
            thread.setDaemon(true);
            return thread;
        });
        this.backgroundExecutor = executor;
        executor.scheduleWithFixedDelay(this::flushPendingWrites, 100L, 100L, TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(this::runMaintenance, 1L, 1L, TimeUnit.HOURS);
    }

    public boolean isBackgroundProcessingEnabled() {
        return backgroundProcessing;
    }

    @PreDestroy
    public synchronized void close() {
        if (!backgroundProcessing) {
            return;
        }
        backgroundProcessing = false;
        ScheduledExecutorService executor = backgroundExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
        flushPendingWrites();
        backgroundExecutor = null;
    }

    /** Performs retention maintenance under the optional cross-instance ShedLock. */
    public void runMaintenance() {
        SimpleLock lock = null;
        try {
            if (maintenanceLockProvider != null) {
                java.util.Optional<SimpleLock> acquired = maintenanceLockProvider.lock(new LockConfiguration(
                        java.time.Instant.now(), "infra-security-audit-prune",
                        java.time.Duration.ofMinutes(30), java.time.Duration.ZERO));
                if (!acquired.isPresent()) {
                    return;
                }
                lock = acquired.get();
            }
            maybePrune();
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计维护失败：{}", ex.getMessage());
        } finally {
            if (lock != null) {
                try {
                    lock.unlock();
                } catch (RuntimeException ex) {
                    log.debug("[Infrastructure] 统一安全审计维护锁释放失败：{}", ex.getMessage());
                }
            }
        }
    }

    private void flushPendingWrites() {
        List<InfraSecurityAuditRecord> batch = new ArrayList<>(128);
        pendingWrites.drainTo(batch, 128);
        if (batch.isEmpty()) {
            return;
        }
        try {
            store.appendBatch(batch, true);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计微批写入失败：{}", ex.getMessage());
            for (InfraSecurityAuditRecord record : batch) {
                try {
                    store.append(record);
                } catch (RuntimeException ignored) {
                    // Audit persistence remains a non-blocking side channel.
                }
            }
        }
    }

    /** 当前线程是否正在执行「MCP 关键事件镜像到宿主审计 SPI」——桥接器据此避免循环回流。 */
    public static boolean isMirroringToHost() {
        return Boolean.TRUE.equals(MIRRORING_TO_HOST.get());
    }

    // ───────────────────────── 写入通道 1：UI / REST / WS / INTERNAL ─────────────────────────

    /**
     * 从既有 {@link InfraAuditEvent} 归一化写入统一安全审计账本，并在存在活跃 HTTP 请求时自动补全
     * {@code clientIp / remoteIp / requestId}。
     */
    public InfraSecurityAuditRecord recordFromInfraEvent(InfraAuditEvent event) {
        if (event == null || isMirroringToHost()) {
            return null;
        }
        HttpServletRequest req = currentHttpRequest();
        if (req != null) {
            req.setAttribute(ATTR_AUDITED, Boolean.TRUE);
        }

        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(clock.getAsLong());

        String method = normalizeMethod(event.getMethod(), req);
        String path = sanitizeText(nonEmpty(event.getUrl(), req == null ? null : stripContextPath(req)), 256);
        String action = sanitizeText(nonEmpty(event.getAction(), "UNKNOWN"), 96);
        String module = sanitizeText(nonEmpty(event.getModule(), "基础设施"), 64);
        String resource = sanitizeText(event.getResource(), 256);
        String errorSummary = sanitizeText(event.getErrorMsg(), 128);
        String errorCode = extractErrorCode(event.getErrorMsg());

        Long userId = event.getUserId();
        String username = event.getUsername();
        if (userId == null && (username == null || username.trim().isEmpty()) && !isInternalPath(path, req)) {
            InfraUser resolved = resolveCurrentUserQuietly(req);
            if (resolved != null) {
                userId = resolved.getId();
                username = resolved.getUsername();
            }
        }

        String channel = classifyChannel(method, path, req, username, userId);

        record.setChannel(channel);
        record.setActorType(classifyActorType(channel, action, username, userId));
        record.setActorId(userId == null ? null : String.valueOf(userId));
        record.setActorName(sanitizeText(nonEmpty(username, "system"), 128));
        record.setDomain(classifyDomain(module, action, path, null));
        record.setModule(module);
        record.setAction(action);
        record.setResource(resource);
        record.setMethod(method);
        record.setPath(path);
        String env = detectEnvironment(resource, path, null);
        if (env == null && req != null) {
            env = detectEnvironmentFromRequest(req, path);
        }
        record.setEnvironment(env);

        String guard = detectGuardFromInfraEvent(event.isSuccess(), action, errorCode, errorSummary, resource);
        record.setGuardTriggered(guard);

        String outcome;
        if (event.isSuccess()) {
            outcome = InfraSecurityAuditRecord.OUTCOME_SUCCESS;
        } else if (guard != null || isDenialToken(errorCode) || isDenialToken(errorSummary)) {
            outcome = InfraSecurityAuditRecord.OUTCOME_DENIED;
        } else {
            outcome = InfraSecurityAuditRecord.OUTCOME_FAILED;
        }
        record.setOutcome(outcome);
        record.setRiskLevel(classifyRisk(record.getDomain(), action, record.getEnvironment(), outcome, guard));
        record.setErrorCode(errorCode);
        record.setErrorSummary(errorSummary);
        record.setDurationMs(0L);

        if (req != null) {
            record.setRequestId(extractRequestId(req));
            applyResolvedClientIp(record, req, null, false);
        }

        sealAndPersist(record);
        return record;
    }

    // ───────────────────────── 写入通道 2：MCP 正常/失败调用 ─────────────────────────

    /**
     * 将一条 {@link McpCallAudit} 转为统一安全审计记录；若是高危/严重/写动作/安全拦截，
     * 同步镜像一条安全事件到宿主 {@link InfrastructureAuditLogger}。
     */
    public InfraSecurityAuditRecord recordFromMcpCall(McpCallAudit audit) {
        if (audit == null) {
            return null;
        }
        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(audit.getAt() > 0L ? audit.getAt() : clock.getAsLong());
        record.setChannel(InfraSecurityAuditRecord.CHANNEL_MCP);
        record.setActorType(InfraSecurityAuditRecord.ACTOR_AI_AGENT);
        record.setActorId(sanitizeText(nonEmpty(audit.getKeyId(), audit.getKeyName()), 64));
        record.setActorName(sanitizeText(nonEmpty(audit.getKeyName(), "anonymous"), 128));
        record.setActorOwner(resolveKeyOwner(audit.getKeyId(), audit.getKeyName()));
        record.setKeyId(sanitizeText(audit.getKeyId(), 64));

        String tool = nonEmpty(audit.getTool(), nonEmpty(audit.getMethod(), "mcp"));
        String subAction = extractActionFromArgsDigest(audit.getArgsDigest());
        String action = sanitizeText(subAction == null ? tool : (tool + "." + subAction), 96);
        String argsDigest = sanitizeText(audit.getArgsDigest(), 512);
        String path = sanitizeText(extractPathFromHttp(audit.getHttp(), "/mcp"), 256);

        record.setDomain(classifyDomain("infrastructure-mcp", action, path, tool));
        record.setModule("infrastructure-mcp");
        record.setAction(action);
        record.setMethod("MCP");
        record.setPath(path);
        record.setResource(sanitizeText(buildMcpResourceSummary(audit.getMethod(), tool, subAction, audit.getCredentialScope()), 256));
        record.setEnvironment(detectEnvironment(null, path, argsDigest));
        record.setClientIp(safeIp(audit.getIp()));
        record.setRemoteIp(safeIp(audit.getRemoteIp()));
        record.setRequestId(sanitizeText(audit.getRequestId(), 128));
        record.setDurationMs(Math.max(0L, audit.getMs()));
        record.setCredentialScope(sanitizeText(audit.getCredentialScope(), 32));
        record.setArgsDigest(argsDigest);

        String guard = null;
        if (!audit.isOk() && isProdWriteAttempt(action, record.getEnvironment(), argsDigest)) {
            guard = "PROD_WRITE_BAN";
        }
        record.setGuardTriggered(guard);
        record.setOutcome(audit.isOk()
                ? InfraSecurityAuditRecord.OUTCOME_SUCCESS
                : (guard != null ? InfraSecurityAuditRecord.OUTCOME_DENIED : InfraSecurityAuditRecord.OUTCOME_FAILED));
        record.setRiskLevel(classifyRisk(record.getDomain(), action, record.getEnvironment(),
                record.getOutcome(), guard));
        if (!audit.isOk()) {
            record.setErrorCode(guard != null ? guard : "MCP_CALL_FAILED");
            record.setErrorSummary(sanitizeText(guard != null ? "MCP 写保护拦截" : "MCP 调用失败", 128));
        }

        sealAndPersist(record);
        if (shouldMirrorMcpToHost(record, action)) {
            mirrorMcpRecordToHost(record);
        }
        return record;
    }

    // ───────────────────────── 写入通道 3：MCP 安全拒绝 ─────────────────────────

    /**
     * 将 {@link McpCallAuditRecorder#logDenied} 的安全拒绝事件持久落盘（不再仅停留于 SLF4J 文本日志），
     * 并镜像回宿主 {@link InfrastructureAuditLogger}。
     */
    public InfraSecurityAuditRecord recordFromMcpDenied(int status,
                                                        int code,
                                                        String keyPrefix,
                                                        McpCallAuditRecorder.McpCallContextView view,
                                                        String method,
                                                        String path) {
        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(clock.getAsLong());
        record.setChannel(InfraSecurityAuditRecord.CHANNEL_MCP);
        record.setActorType(InfraSecurityAuditRecord.ACTOR_AI_AGENT);
        String safeKey = (keyPrefix == null || keyPrefix.trim().isEmpty() || "-".equals(keyPrefix.trim()))
                ? null : sanitizeText(keyPrefix, 64);
        record.setActorId(safeKey);
        record.setActorName(safeKey == null ? "anonymous" : ("key:" + safeKey));
        record.setActorOwner(resolveKeyOwner(safeKey, record.getActorName()));
        record.setKeyId(safeKey);
        record.setDomain(InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS);
        record.setModule("infrastructure-mcp");
        record.setAction(sanitizeText("MCP_DENIED:" + nonEmpty(method, "request"), 96));
        record.setMethod("MCP");
        record.setPath(sanitizeText(extractPathFromHttp(path, "/mcp"), 256));
        record.setOutcome(InfraSecurityAuditRecord.OUTCOME_DENIED);

        String guard = classifyMcpDeniedGuard(status, code);
        record.setGuardTriggered(guard);
        boolean critical = status == 403 && code == -32003
                || "PROD_WRITE_BAN".equals(guard)
                || "IP_NOT_ALLOWED".equals(guard);
        record.setRiskLevel(critical
                ? InfraSecurityAuditRecord.RISK_CRITICAL
                : InfraSecurityAuditRecord.RISK_HIGH);
        record.setErrorCode("MCP_" + status + "_" + code);
        record.setErrorSummary(sanitizeText("status=" + status + ",code=" + code + ",guard=" + guard, 128));
        record.setResource(sanitizeText("method=" + nonEmpty(method, "-")
                + ";status=" + status + ";code=" + code + ";guard=" + guard, 256));
        record.setDurationMs(0L);
        if (view != null) {
            record.setClientIp(safeIp(view.getIp()));
            record.setRequestId(sanitizeText(view.getRequestId(), 128));
        }

        sealAndPersist(record);
        mirrorMcpRecordToHost(record);
        return record;
    }

    // ───────────────────────── 写入通道 4：HTTP 401/403 兜底拦截 ─────────────────────────

    /**
     * 记录被 Spring Security / {@code @PreAuthorize} 拦下的 HTTP 401/403 请求（兜底过滤器调用）。
     */
    public InfraSecurityAuditRecord recordHttpDenial(HttpServletRequest request,
                                                     int status,
                                                     InfraUser user,
                                                     long durationMs) {
        if (request == null) {
            return null;
        }
        request.setAttribute(ATTR_AUDITED, Boolean.TRUE);
        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(clock.getAsLong());
        record.setChannel(InfraSecurityAuditRecord.CHANNEL_UI);
        record.setActorType(InfraSecurityAuditRecord.ACTOR_HUMAN);
        if (user != null) {
            record.setActorId(user.getId() == null ? null : String.valueOf(user.getId()));
            record.setActorName(sanitizeText(nonEmpty(user.getUsername(), "authenticated"), 128));
        } else {
            String principalName = request.getUserPrincipal() == null ? null : request.getUserPrincipal().getName();
            record.setActorName(sanitizeText(nonEmpty(principalName, "anonymous"), 128));
        }

        String path = sanitizeText(stripContextPath(request), 256);
        String method = normalizeMethod(request.getMethod(), request);
        String guard = status == 401 ? "AUTH_FAILED" : "PERMISSION_DENIED";

        record.setDomain(classifyDomain("infrastructure-security", "HTTP_" + status, path, null));
        record.setModule("基础设施安全门禁");
        record.setAction("HTTP_" + status + "_" + method);
        record.setMethod(method);
        record.setPath(path);
        record.setResource(sanitizeText("httpStatus=" + status + ";path=" + nonEmpty(path, "/"), 256));
        record.setEnvironment(detectEnvironmentFromRequest(request, path));
        record.setOutcome(InfraSecurityAuditRecord.OUTCOME_DENIED);
        record.setGuardTriggered(guard);
        record.setRiskLevel(InfraSecurityAuditRecord.RISK_HIGH);
        record.setErrorCode("HTTP_" + status);
        record.setErrorSummary(status == 401 ? "未认证或令牌失效" : "无权访问目标接口");
        record.setRequestId(extractRequestId(request));
        record.setDurationMs(Math.max(0L, durationMs));
        applyResolvedClientIp(record, request, null, false);

        sealAndPersist(record);
        return record;
    }

    // ───────────────────────── 写入通道 5：已认证人类 UI 兜底操作留痕 ─────────────────────────

    /**
     * 记录已认证人类用户在 {@code /api/infrastructure/**} 发起、尚未由业务侧显式留痕的有价值操作
     * （写/变更请求与敏感只读动作），确保安全审计以真实「人」为一等公民。
     */
    public InfraSecurityAuditRecord recordHumanUiAction(HttpServletRequest request,
                                                        int status,
                                                        String semanticAction,
                                                        InfraUser user,
                                                        long durationMs) {
        if (request == null || user == null) {
            return null;
        }
        request.setAttribute(ATTR_AUDITED, Boolean.TRUE);
        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(clock.getAsLong());
        record.setChannel(InfraSecurityAuditRecord.CHANNEL_UI);
        record.setActorType(InfraSecurityAuditRecord.ACTOR_HUMAN);
        record.setActorId(user.getId() == null ? null : String.valueOf(user.getId()));
        record.setActorName(sanitizeText(nonEmpty(user.getUsername(), "authenticated"), 128));

        String path = sanitizeText(stripContextPath(request), 256);
        String method = normalizeMethod(request.getMethod(), request);
        String action = sanitizeText(nonEmpty(semanticAction, "UI_" + method), 96);
        String module = "基础设施控制台";
        String env = detectEnvironmentFromRequest(request, path);
        String outcome = (status >= 200 && status < 400)
                ? InfraSecurityAuditRecord.OUTCOME_SUCCESS
                : InfraSecurityAuditRecord.OUTCOME_FAILED;
        String domain = classifyDomain(module, action, path, null);

        record.setDomain(domain);
        record.setModule(module);
        record.setAction(action);
        record.setMethod(method);
        record.setPath(path);
        record.setEnvironment(env);
        String resource = "httpStatus=" + status + ";path=" + nonEmpty(path, "/")
                + (env != null ? ";env=" + env : "");
        record.setResource(sanitizeText(resource, 256));
        record.setOutcome(outcome);
        record.setRiskLevel(classifyRisk(domain, action, env, outcome, null));
        if (InfraSecurityAuditRecord.OUTCOME_FAILED.equals(outcome)) {
            String enrichedCode = RequestAttributeInfrastructureAuditEnrichment.getErrorCode(request);
            record.setErrorCode(nonEmpty(enrichedCode, "HTTP_" + status));
            record.setErrorSummary(enrichedCode != null ? "HTTP " + status + " " + enrichedCode : "HTTP " + status);
        }
        record.setRequestId(extractRequestId(request));
        record.setDurationMs(Math.max(0L, durationMs));
        applyResolvedClientIp(record, request, null, false);

        sealAndPersist(record);
        return record;
    }

    // ───────────────────────── 写入通道 5b：服务端 5xx 故障（含 DATA_STORE_UNAVAILABLE）留痕 ─────────────────────────

    /**
     * 捕获 {@code /api/infrastructure/**} 服务端 5xx 响应（尤其是 {@code DATA_STORE_UNAVAILABLE}），
     * 按 {@code path + "|" + errorCode} 在 1 分钟窗口内去重，避免连接池抖动或共享库故障时写爆审计表。
     */
    public InfraSecurityAuditRecord recordHttpServerError(HttpServletRequest request,
                                                          int status,
                                                          String errorCode,
                                                          InfraUser user,
                                                          long durationMs) {
        if (request == null || status < 500) {
            return null;
        }
        request.setAttribute(ATTR_AUDITED, Boolean.TRUE);
        long now = clock.getAsLong();
        String path = sanitizeText(stripContextPath(request), 256);
        String resolvedErrorCode = sanitizeText(nonEmpty(errorCode, "HTTP_" + status), 64);
        String dedupKey = nonEmpty(path, "/") + "|" + nonEmpty(resolvedErrorCode, "HTTP_" + status);
        if (!acquireServerErrorDedupSlot(dedupKey, now)) {
            return null;
        }

        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(now);
        record.setChannel(InfraSecurityAuditRecord.CHANNEL_UI);
        if (user != null) {
            record.setActorType(InfraSecurityAuditRecord.ACTOR_HUMAN);
            record.setActorId(user.getId() == null ? null : String.valueOf(user.getId()));
            record.setActorName(sanitizeText(nonEmpty(user.getUsername(), "authenticated"), 128));
        } else {
            String principalName = request.getUserPrincipal() == null ? null : request.getUserPrincipal().getName();
            record.setActorType(principalName != null
                    ? InfraSecurityAuditRecord.ACTOR_HUMAN
                    : InfraSecurityAuditRecord.ACTOR_MACHINE);
            record.setActorName(sanitizeText(nonEmpty(principalName, "system"), 128));
        }

        String method = normalizeMethod(request.getMethod(), request);
        String env = detectEnvironmentFromRequest(request, path);
        String module = "基础设施服务端故障";
        String action = "HTTP_" + status + "_" + method;
        record.setDomain(classifyDomain(module, action, path, null));
        record.setModule(module);
        record.setAction(action);
        record.setMethod(method);
        record.setPath(path);
        String enrichedResource = RequestAttributeInfrastructureAuditEnrichment.getResource(request);
        String resource = enrichedResource != null
                ? enrichedResource
                : "httpStatus=" + status + ";path=" + nonEmpty(path, "/") + ";errorCode=" + resolvedErrorCode;
        record.setResource(sanitizeText(resource, 256));
        record.setEnvironment(env);
        record.setOutcome(InfraSecurityAuditRecord.OUTCOME_FAILED);
        record.setGuardTriggered(GUARD_SERVER_ERROR);
        record.setRiskLevel(InfraSecurityAuditRecord.RISK_HIGH);
        record.setErrorCode(resolvedErrorCode);
        record.setErrorSummary(sanitizeText("HTTP " + status + " " + resolvedErrorCode, 200));
        record.setRequestId(extractRequestId(request));
        record.setDurationMs(Math.max(0L, durationMs));
        applyResolvedClientIp(record, request, null, false);

        sealAndPersist(record);
        return record;
    }

    private boolean acquireServerErrorDedupSlot(String key, long now) {
        final boolean[] acquired = new boolean[] { false };
        serverErrorDedupLastSeen.asMap().compute(key, (k, previous) -> {
            if (previous == null || now - previous.longValue() >= SERVER_ERROR_DEDUP_WINDOW_MILLIS) {
                acquired[0] = true;
                return Long.valueOf(now);
            }
            return previous;
        });
        return acquired[0];
    }

    // ───────────────────────── 写入通道 6：统一安全守卫拒绝落账 ─────────────────────────

    /**
     * 统一安全守卫拒绝落账入口（W2 可写凭据隔离 / W3 脱敏配置写锁 / W4 三通道 IP 白名单）。
     *
     * <p>支持自动从 {@link RequestContextHolder} 补全活跃 {@link HttpServletRequest} 并置位
     * {@link #ATTR_AUDITED}；当 {@code xffSpoofSuspected} 或 {@code resolvedIp.isSpoofSuspected(null)} 为真时，
     * 强制升格风险为 {@link InfraSecurityAuditRecord#RISK_CRITICAL} 并在 {@code argsDigest} 写入
     * {@code xffSpoof=true} 标记（零 DDL 兼容既有表与 HMAC 封签）。</p>
     */
    public void recordGuardDenial(
            String channel,
            String actorType,
            String actorId,
            String actorName,
            String domain,
            String module,
            String action,
            String resource,
            String environment,
            String guardTriggered,
            String riskLevel,
            String errorSummary,
            HttpServletRequest request,
            TrustedClientIpResolver.ResolvedClientIp resolvedIp,
            boolean xffSpoofSuspected) {
        HttpServletRequest effectiveRequest = request != null ? request : currentHttpRequest();
        if (effectiveRequest != null) {
            effectiveRequest.setAttribute(ATTR_AUDITED, Boolean.TRUE);
        }

        String normalizedChannel = sanitizeText(nonEmpty(channel, InfraSecurityAuditRecord.CHANNEL_UI), 16);
        if (normalizedChannel != null) {
            normalizedChannel = normalizedChannel.toUpperCase(Locale.ROOT);
        }

        McpCallContext mcpCtx = InfraSecurityAuditRecord.CHANNEL_MCP.equals(normalizedChannel)
                ? McpCallContext.current() : null;
        String path = effectiveRequest == null
                ? (mcpCtx != null && mcpCtx.getHttp() != null
                        ? sanitizeText(extractPathFromHttp(mcpCtx.getHttp(), "/mcp"), 256) : null)
                : sanitizeText(stripContextPath(effectiveRequest), 256);
        String method = effectiveRequest != null
                ? normalizeMethod(effectiveRequest.getMethod(), effectiveRequest)
                : (InfraSecurityAuditRecord.CHANNEL_MCP.equals(normalizedChannel) ? "MCP" : "INTERNAL");

        String resolvedActorId = actorId;
        String resolvedActorName = actorName;
        if (mcpCtx != null) {
            if (resolvedActorId == null && mcpCtx.getActorKeyId() != null) {
                resolvedActorId = mcpCtx.getActorKeyId();
            }
            if ((resolvedActorName == null || resolvedActorName.trim().isEmpty())
                    && mcpCtx.getActorKeyName() != null) {
                resolvedActorName = mcpCtx.getActorKeyName();
            }
        }
        if ((resolvedActorName == null || resolvedActorName.trim().isEmpty())
                && !InfraSecurityAuditRecord.CHANNEL_MCP.equals(normalizedChannel)
                && !InfraSecurityAuditRecord.CHANNEL_SYSTEM.equals(normalizedChannel)
                && effectiveRequest != null) {
            InfraUser currentUser = resolveCurrentUserQuietly(effectiveRequest);
            if (currentUser != null) {
                if (resolvedActorId == null && currentUser.getId() != null) {
                    resolvedActorId = String.valueOf(currentUser.getId());
                }
                resolvedActorName = currentUser.getUsername();
            } else if (effectiveRequest.getUserPrincipal() != null) {
                resolvedActorName = effectiveRequest.getUserPrincipal().getName();
            }
        }

        String normalizedActorType = sanitizeText(actorType, 16);
        if (normalizedActorType == null || normalizedActorType.isEmpty()) {
            normalizedActorType = classifyActorType(normalizedChannel, action, resolvedActorName, null);
        } else {
            normalizedActorType = normalizedActorType.toUpperCase(Locale.ROOT);
        }

        String defaultActorName = InfraSecurityAuditRecord.CHANNEL_SYSTEM.equals(normalizedChannel)
                ? "system" : "anonymous";
        String safeGuard = sanitizeText(nonEmpty(guardTriggered, "GUARD_DENIED"), 64);
        if (safeGuard != null) {
            safeGuard = safeGuard.toUpperCase(Locale.ROOT);
        }
        String safeAction = sanitizeText(nonEmpty(action, safeGuard), 96);
        String safeModule = sanitizeText(nonEmpty(module, "基础设施安全门禁"), 64);
        String safeDomain = sanitizeText(nonEmpty(domain, classifyDomain(safeModule, safeAction, path, null)), 32);
        if (safeDomain != null) {
            safeDomain = safeDomain.toUpperCase(Locale.ROOT);
        }
        String safeResource = sanitizeText(resource, 256);
        String normEnv = normalizeEnvToken(environment);
        if (normEnv == null && environment != null && !environment.trim().isEmpty()) {
            normEnv = sanitizeText(environment.trim().toLowerCase(Locale.ROOT), 16);
        }
        if (normEnv == null) {
            normEnv = detectEnvironment(safeResource, path, null);
        }
        if (normEnv == null && effectiveRequest != null) {
            normEnv = detectEnvironmentFromRequest(effectiveRequest, path);
        }

        InfraSecurityAuditRecord record = new InfraSecurityAuditRecord();
        record.setId(UUID.randomUUID().toString());
        record.setOccurredAt(clock.getAsLong());
        record.setChannel(normalizedChannel);
        record.setActorType(normalizedActorType);
        record.setActorId(sanitizeText(resolvedActorId, 64));
        record.setActorName(sanitizeText(nonEmpty(resolvedActorName, defaultActorName), 128));
        if (InfraSecurityAuditRecord.CHANNEL_MCP.equals(normalizedChannel) && record.getActorId() != null) {
            record.setKeyId(record.getActorId());
            record.setActorOwner(resolveKeyOwner(record.getKeyId(), record.getActorName()));
        }
        record.setDomain(safeDomain);
        record.setModule(safeModule);
        record.setAction(safeAction);
        record.setResource(safeResource);
        record.setEnvironment(normEnv);
        record.setMethod(method);
        record.setPath(path);
        record.setOutcome(InfraSecurityAuditRecord.OUTCOME_DENIED);
        record.setGuardTriggered(safeGuard);
        record.setErrorCode(safeGuard);
        record.setErrorSummary(sanitizeText(errorSummary, 128));
        record.setDurationMs(0L);
        String resolvedRequestId = effectiveRequest != null ? extractRequestId(effectiveRequest) : null;
        if ((resolvedRequestId == null || resolvedRequestId.isEmpty()) && mcpCtx != null) {
            resolvedRequestId = sanitizeText(mcpCtx.getRequestId(), 128);
        }
        if (resolvedRequestId != null) {
            record.setRequestId(resolvedRequestId);
        }

        String baseRisk = sanitizeText(riskLevel, 16);
        if (baseRisk == null || baseRisk.isEmpty()) {
            baseRisk = classifyRisk(safeDomain, safeAction, normEnv, InfraSecurityAuditRecord.OUTCOME_DENIED, safeGuard);
        } else {
            baseRisk = baseRisk.toUpperCase(Locale.ROOT);
        }
        record.setRiskLevel(baseRisk);

        applyResolvedClientIp(record, effectiveRequest, resolvedIp, xffSpoofSuspected);
        sealAndPersist(record);
    }

    // ───────────────────────── 查询 / 汇总 / 导出 / 验签 ─────────────────────────

    public List<InfraSecurityAuditRecord> query(InfraSecurityAuditFilter filter) {
        try {
            List<InfraSecurityAuditRecord> rows = store.query(filter == null ? new InfraSecurityAuditFilter() : filter);
            return enrichRecordsForRead(rows);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计查询失败（按空列表返回）：{}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    public long count(InfraSecurityAuditFilter filter) {
        try {
            return store.count(filter == null ? new InfraSecurityAuditFilter() : filter);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计计数失败（按 0 返回）：{}", ex.getMessage());
            return 0L;
        }
    }

    public InfraSecurityAuditSummary summary(Long from, Long to) {
        try {
            InfraSecurityAuditSummary s = store.summary(from, to);
            return enrichSummaryForRead(s);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计汇总失败（按空汇总返回）：{}", ex.getMessage());
            return new InfraSecurityAuditSummary();
        }
    }

    public String exportCsv(InfraSecurityAuditFilter filter, int maxRows) {
        InfraSecurityAuditFilter effective = copyFilterForExport(filter, maxRows);
        List<InfraSecurityAuditRecord> rows = query(effective);
        return InfraSecurityAuditCsv.render(rows);
    }

    public List<InfraSecurityAuditRecord> queryForExport(InfraSecurityAuditFilter filter, int maxRows) {
        int capped = Math.max(1, Math.min(5000, maxRows));
        if (capped <= InfraSecurityAuditFilter.MAX_PAGE_SIZE) {
            return query(copyFilterForExport(filter, capped));
        }
        // 分批拉取，保持底层单页上限 200 不被放大
        java.util.ArrayList<InfraSecurityAuditRecord> all = new java.util.ArrayList<InfraSecurityAuditRecord>();
        int pageNum = 1;
        while (all.size() < capped) {
            int remaining = capped - all.size();
            int chunkSize = Math.min(InfraSecurityAuditFilter.MAX_PAGE_SIZE, remaining);
            InfraSecurityAuditFilter chunk = copyFilter(filter);
            chunk.setPageNum(pageNum);
            chunk.setPageSize(chunkSize);
            List<InfraSecurityAuditRecord> batch = query(chunk);
            if (batch.isEmpty()) {
                break;
            }
            all.addAll(batch);
            if (batch.size() < chunkSize) {
                break;
            }
            pageNum++;
        }
        return all;
    }

    /** 校验记录的 HMAC-SHA256 防篡改封签（常量时间比对）。 */
    public boolean verifyIntegrity(InfraSecurityAuditRecord record) {
        if (record == null || !isHmacEnabled() || record.getIntegrityHash() == null) {
            return false;
        }
        String expected = digestService.digest(canonicalSealInput(record));
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                record.getIntegrityHash().getBytes(StandardCharsets.UTF_8));
    }

    public boolean isHmacEnabled() {
        return digestService != null && digestService.isConfigured();
    }

    public boolean isDurable() {
        return durable;
    }

    public String source() {
        return durable ? "persistent" : "memory";
    }

    public int retentionDays() {
        int raw = mcpProperties == null ? DEFAULT_RETENTION_DAYS : mcpProperties.rawAuditRetentionDays();
        return Math.max(MIN_RETENTION_DAYS, raw);
    }

    public InfraSecurityAuditStore getStore() {
        return store;
    }

    public boolean maybePrune() {
        long now = clock.getAsLong();
        long last = lastPruneAt.get();
        if (last > 0L && now - last < PRUNE_INTERVAL_MILLIS) {
            return false;
        }
        if (!lastPruneAt.compareAndSet(last, now)) {
            return false;
        }
        pruneNow(retentionDays());
        return true;
    }

    public int pruneNow(int retentionDays) {
        int effective = Math.max(MIN_RETENTION_DAYS, retentionDays);
        try {
            int removed = store.prune(effective);
            if (removed > 0) {
                log.info("[Infrastructure] 统一安全审计清理：删除 {} 条超过 {} 天的记录",
                        Integer.valueOf(removed), Integer.valueOf(effective));
            }
            return removed;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计清理失败（保留原记录）：{}", ex.getMessage());
            return 0;
        }
    }

    // ───────────────────────── 内部封签 / 落库 / 镜像 ─────────────────────────

    private void sealAndPersist(InfraSecurityAuditRecord record) {
        if (isHmacEnabled()) {
            try {
                record.setIntegrityHash(digestService.digest(canonicalSealInput(record)));
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 安全审计 HMAC 封签计算失败（保留无签记录）：{}", ex.getMessage());
            }
        }
        boolean immediate = !backgroundProcessing
                || InfraSecurityAuditRecord.OUTCOME_DENIED.equals(record.getOutcome())
                || InfraSecurityAuditRecord.RISK_HIGH.equals(record.getRiskLevel())
                || InfraSecurityAuditRecord.RISK_CRITICAL.equals(record.getRiskLevel());
        if (!immediate && pendingWrites.offer(record.copy())) {
            return;
        }
        try {
            store.append(record);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] 统一安全审计写入失败（不影响主控流）：{}", ex.getMessage());
        }
    }

    private boolean shouldMirrorMcpToHost(InfraSecurityAuditRecord record, String action) {
        if (InfraSecurityAuditRecord.OUTCOME_DENIED.equals(record.getOutcome())) {
            return true;
        }
        if (InfraSecurityAuditRecord.RISK_HIGH.equals(record.getRiskLevel())
                || InfraSecurityAuditRecord.RISK_CRITICAL.equals(record.getRiskLevel())) {
            return true;
        }
        return isWriteAction(action);
    }

    private void mirrorMcpRecordToHost(InfraSecurityAuditRecord record) {
        if (hostLoggerSupplier == null) {
            return;
        }
        InfrastructureAuditLogger hostLogger;
        try {
            hostLogger = hostLoggerSupplier.get();
        } catch (RuntimeException ex) {
            return;
        }
        if (hostLogger == null) {
            return;
        }
        // 若被桥接包装，解包到底层宿主实现，避免重复回流；并叠加 ThreadLocal 守卫双保险
        InfrastructureAuditLogger raw = unwrapHostLogger(hostLogger);
        if (raw == null || raw instanceof NoOpInfrastructureAuditLogger) {
            return;
        }
        StringBuilder resource = new StringBuilder();
        resource.append("risk=").append(nonEmpty(record.getRiskLevel(), "HIGH"));
        if (record.getGuardTriggered() != null) {
            resource.append(";guard=").append(record.getGuardTriggered());
        }
        if (record.getEnvironment() != null) {
            resource.append(";env=").append(record.getEnvironment());
        }
        if (record.getRequestId() != null) {
            resource.append(";req=").append(clip(record.getRequestId(), 32));
        }
        InfraAuditEvent mirror = InfraAuditEvent.builder()
                .module(HOST_MIRROR_MODULE)
                .action(clip(record.getAction(), 64))
                .username(clip(nonEmpty(record.getActorName(), "mcp-agent"), 64))
                .method("MCP")
                .url(clip(nonEmpty(record.getPath(), "/mcp"), 256))
                .success(InfraSecurityAuditRecord.OUTCOME_SUCCESS.equals(record.getOutcome()))
                .errorMsg(clip(record.getErrorCode() != null ? record.getErrorCode() : record.getErrorSummary(), 64))
                .resource(clip(resource.toString(), 128))
                .build();
        MIRRORING_TO_HOST.set(Boolean.TRUE);
        try {
            raw.audit(mirror);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 关键安全事件镜像至宿主审计失败（不影响主控流）：{}", ex.getMessage());
        } finally {
            MIRRORING_TO_HOST.remove();
        }
    }

    private static InfrastructureAuditLogger unwrapHostLogger(InfrastructureAuditLogger logger) {
        InfrastructureAuditLogger cursor = logger;
        for (int i = 0; i < 4 && cursor instanceof BridgingInfrastructureAuditLogger; i++) {
            cursor = ((BridgingInfrastructureAuditLogger) cursor).getDelegate();
        }
        if (cursor instanceof BridgingInfrastructureAuditLogger.BridgingNoOp) {
            return ((BridgingInfrastructureAuditLogger.BridgingNoOp) cursor).getDelegate();
        }
        return cursor;
    }

    static String canonicalSealInput(InfraSecurityAuditRecord r) {
        String base = joinPipe(
                r.getId(),
                String.valueOf(r.getOccurredAt()),
                r.getChannel(),
                r.getActorType(),
                r.getActorId(),
                r.getActorName(),
                r.getKeyId(),
                r.getDomain(),
                r.getModule(),
                r.getAction(),
                r.getResource(),
                r.getEnvironment(),
                r.getMethod(),
                r.getPath(),
                r.getOutcome(),
                r.getRiskLevel(),
                r.getGuardTriggered(),
                r.getClientIp(),
                r.getRemoteIp(),
                r.getRequestId(),
                String.valueOf(r.getDurationMs()),
                r.getCredentialScope(),
                r.getArgsDigest(),
                r.getErrorCode(),
                r.getErrorSummary());
        // 向后兼容历史存量记录：仅当落库时自带 actorOwner 才拼入封签；读侧对存量行懒补全不破坏旧封签
        if (r.getActorOwner() != null && !r.isActorOwnerEnriched()) {
            return base + "|owner=" + r.getActorOwner();
        }
        return base;
    }

    private static String joinPipe(String... parts) {
        StringBuilder sb = new StringBuilder(256);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('|');
            }
            if (parts[i] != null) {
                sb.append(parts[i]);
            }
        }
        return sb.toString();
    }

    // ───────────────────────── 分类 / 归一化 / 脱敏 ─────────────────────────

    static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String singleLine = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (singleLine.isEmpty()) {
            return "";
        }
        String masked = IMCP_KEY_PATTERN.matcher(singleLine).replaceAll("imcp_***");
        masked = BEARER_PATTERN.matcher(masked).replaceAll("$1***");
        masked = INLINE_SECRET_PATTERN.matcher(masked).replaceAll("$1***");
        if (InfrastructureSafeText.isCredentialShaped(masked)) {
            masked = "***";
        }
        return clip(masked, maxLen);
    }

    static String classifyChannel(String method, String path, HttpServletRequest req,
                                  String username, Long userId) {
        if ("WS".equalsIgnoreCase(method) || (path != null && path.startsWith("/ws/"))) {
            return InfraSecurityAuditRecord.CHANNEL_WS;
        }
        if ("MCP".equalsIgnoreCase(method) || (path != null && path.startsWith("/mcp"))) {
            return InfraSecurityAuditRecord.CHANNEL_MCP;
        }
        if (isInternalPath(path, req)) {
            return InfraSecurityAuditRecord.CHANNEL_SYSTEM;
        }
        String trimmedUser = username == null ? "" : username.trim();
        if ("internal-sync".equalsIgnoreCase(trimmedUser)) {
            return InfraSecurityAuditRecord.CHANNEL_SYSTEM;
        }
        if ("INTERNAL".equalsIgnoreCase(method)
                && userId == null
                && isSystemActorName(trimmedUser)) {
            return InfraSecurityAuditRecord.CHANNEL_SYSTEM;
        }
        if (req != null
                || "GET".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method) || "HTTP".equalsIgnoreCase(method)
                || (path != null && path.startsWith("/api/infrastructure"))) {
            return InfraSecurityAuditRecord.CHANNEL_UI;
        }
        return InfraSecurityAuditRecord.CHANNEL_SYSTEM;
    }

    static String classifyActorType(String channel, String action, String username, Long userId) {
        if (InfraSecurityAuditRecord.CHANNEL_MCP.equals(channel)) {
            return InfraSecurityAuditRecord.ACTOR_AI_AGENT;
        }
        if (InfraSecurityAuditRecord.CHANNEL_SYSTEM.equals(channel)) {
            return InfraSecurityAuditRecord.ACTOR_MACHINE;
        }
        String actUpper = action == null ? "" : action.toUpperCase(Locale.ROOT);
        if (actUpper.startsWith("DBX_PARTNER_") && userId == null) {
            return InfraSecurityAuditRecord.ACTOR_MACHINE;
        }
        String trimmedUser = username == null ? "" : username.trim();
        if (userId == null && isSystemActorName(trimmedUser)) {
            return InfraSecurityAuditRecord.ACTOR_MACHINE;
        }
        return InfraSecurityAuditRecord.ACTOR_HUMAN;
    }

    private static boolean isSystemActorName(String trimmedUser) {
        return trimmedUser == null
                || trimmedUser.isEmpty()
                || "system".equalsIgnoreCase(trimmedUser)
                || "internal-sync".equalsIgnoreCase(trimmedUser);
    }

    private static boolean isInternalPath(String path, HttpServletRequest req) {
        if (path != null && path.startsWith("/internal/")) {
            return true;
        }
        if (req != null) {
            String reqPath = stripContextPath(req);
            if (reqPath != null && reqPath.startsWith("/internal/")) {
                return true;
            }
        }
        return false;
    }

    private InfraUser resolveCurrentUserQuietly(HttpServletRequest req) {
        if (securityContextSupplier != null) {
            try {
                InfrastructureSecurityContext ctx = securityContextSupplier.get();
                InfraUser current = ctx == null ? null : ctx.currentUser();
                if (current != null) {
                    return current;
                }
            } catch (RuntimeException ignored) {
                // 非请求线程或安全上下文未就绪时保持空
            }
        }
        if (req != null) {
            Object captured = req.getAttribute(InfrastructureSecurityDenialAuditFilter.ATTR_CAPTURED_USER);
            if (captured instanceof InfraUser) {
                return (InfraUser) captured;
            }
        }
        return null;
    }

    String resolveKeyOwner(String keyId, String actorName) {
        Function<String, String> resolver = this.keyOwnerResolver;
        if (resolver == null) {
            return null;
        }
        String owner = tryResolveOwner(resolver, keyId);
        if (owner != null) {
            return owner;
        }
        if (actorName != null) {
            String trimmed = actorName.trim();
            if (trimmed.startsWith("key:") && trimmed.length() > 4) {
                owner = tryResolveOwner(resolver, trimmed.substring(4).trim());
                if (owner != null) {
                    return owner;
                }
            }
            if (!"anonymous".equalsIgnoreCase(trimmed)) {
                owner = tryResolveOwner(resolver, trimmed);
            }
        }
        return owner;
    }

    private static String tryResolveOwner(Function<String, String> resolver, String lookup) {
        if (lookup == null) {
            return null;
        }
        String trimmed = lookup.trim();
        if (trimmed.isEmpty() || "-".equals(trimmed)) {
            return null;
        }
        try {
            String resolved = resolver.apply(trimmed);
            if (resolved == null || resolved.trim().isEmpty()) {
                return null;
            }
            String sanitized = sanitizeText(resolved, 128);
            return sanitized == null || sanitized.isEmpty() ? null : sanitized;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private List<InfraSecurityAuditRecord> enrichRecordsForRead(List<InfraSecurityAuditRecord> rows) {
        if (keyOwnerResolver == null || rows == null || rows.isEmpty()) {
            return rows;
        }
        List<InfraSecurityAuditRecord> result = null;
        for (int i = 0; i < rows.size(); i++) {
            InfraSecurityAuditRecord r = rows.get(i);
            if (r != null
                    && InfraSecurityAuditRecord.CHANNEL_MCP.equals(r.getChannel())
                    && (r.getActorOwner() == null || r.getActorOwner().trim().isEmpty())) {
                String owner = resolveKeyOwner(r.getKeyId(), r.getActorName());
                if (owner != null) {
                    if (result == null) {
                        result = new ArrayList<InfraSecurityAuditRecord>(rows);
                    }
                    InfraSecurityAuditRecord copy = r.copy();
                    copy.setActorOwner(owner);
                    copy.markActorOwnerEnriched();
                    result.set(i, copy);
                }
            }
        }
        return result == null ? rows : result;
    }

    private InfraSecurityAuditSummary enrichSummaryForRead(InfraSecurityAuditSummary summary) {
        if (summary == null || keyOwnerResolver == null) {
            return summary;
        }
        List<InfraSecurityAuditSummary.ActorStat> actors = summary.getTopActors();
        if (actors == null || actors.isEmpty()) {
            return summary;
        }
        for (InfraSecurityAuditSummary.ActorStat stat : actors) {
            if (stat != null
                    && InfraSecurityAuditRecord.ACTOR_AI_AGENT.equals(stat.getActorType())
                    && (stat.getActorOwner() == null || stat.getActorOwner().trim().isEmpty())) {
                String owner = resolveKeyOwner(stat.getSampleKeyId(), stat.getActorName());
                if (owner != null) {
                    stat.setActorOwner(owner);
                    summary.registerEnrichedHumanName(owner);
                }
            }
        }
        return summary;
    }

    private static String detectEnvironmentFromRequest(HttpServletRequest req, String path) {
        if (req != null) {
            String[] paramKeys = {"environment", "env", "namespaceId", "ns", "targetEnv"};
            for (String key : paramKeys) {
                String val = req.getParameter(key);
                String normalized = normalizeEnvToken(val);
                if (normalized != null) {
                    return normalized;
                }
            }
        }
        return detectEnvironment(null, path, null);
    }

    static String classifyDomain(String module, String action, String path, String tool) {
        String combined = (nonEmpty(module, "") + " " + nonEmpty(action, "") + " "
                + nonEmpty(path, "") + " " + nonEmpty(tool, "")).toLowerCase(Locale.ROOT);
        if (combined.contains("dbx") || combined.contains("oauth") || combined.contains("partner")
                || combined.contains("connections/export")) {
            return InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT;
        }
        if (combined.contains("mcp_denied") || combined.contains("mcp/keys") || combined.contains("infra_mcp_admin")
                || combined.contains("infra_session") || combined.contains("infrastructure-mcp-key")) {
            return InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS;
        }
        if (combined.contains("config-center") || combined.contains("config_publish")
                || combined.contains("config_delete") || combined.contains("config_rollback")
                || combined.contains("infra_config_center")) {
            return InfraSecurityAuditRecord.DOMAIN_CONFIG_CENTER;
        }
        if (combined.contains("platform-link") || combined.contains("platform_link")
                || combined.contains("infra_platform_links")) {
            return InfraSecurityAuditRecord.DOMAIN_PLATFORM_LINKS;
        }
        if (combined.contains("resource-locator") || combined.contains("infra_resources")
                || combined.contains("infra_unified_search")
                || combined.contains("cloud/resource-detail") || combined.contains("cloud-detail")
                || combined.contains("cloud_live_detail") || combined.contains("saved-views")
                || combined.contains("saved_view")) {
            return InfraSecurityAuditRecord.DOMAIN_RESOURCES;
        }
        if (combined.contains("connections") || combined.contains("infra_connections")
                || combined.contains("handoff") || combined.contains("reveal") || combined.contains("/ws/infrastructure")) {
            return InfraSecurityAuditRecord.DOMAIN_CONNECTIONS;
        }
        if (combined.contains("mcp")) {
            return InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS;
        }
        return InfraSecurityAuditRecord.DOMAIN_SECURITY;
    }

    static String detectEnvironment(String resource, String path, String argsDigest) {
        Set<String> found = new LinkedHashSet<String>();
        collectEnvs(resource, found);
        collectEnvs(argsDigest, found);
        if (found.isEmpty() && path != null) {
            String lowerPath = path.toLowerCase(Locale.ROOT);
            if (lowerPath.contains("production") || lowerPath.contains("prod")) {
                found.add("prod");
            }
        }
        if (resource != null && resource.toLowerCase(Locale.ROOT).contains("prodro=true")) {
            found.add("prod");
        }
        if (found.isEmpty()) {
            return null;
        }
        return found.size() == 1 ? found.iterator().next() : "multi";
    }

    private static void collectEnvs(String text, Set<String> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Matcher m = ENV_KV_PATTERN.matcher(text);
        while (m.find()) {
            String normalized = normalizeEnvToken(m.group(1));
            if (normalized != null) {
                out.add(normalized);
            }
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("\"environments\"")) {
            if (lower.contains("\"prod\"") || lower.contains("\"prd\"") || lower.contains("\"production\"")) {
                out.add("prod");
            }
            if (lower.contains("\"uat\"") || lower.contains("\"uat2\"")) {
                out.add("uat");
            }
            if (lower.contains("\"qa\"") || lower.contains("\"qa2\"") || lower.contains("\"dev\"")) {
                out.add("qa");
            }
            if (lower.contains("\"staging\"") || lower.contains("\"stage\"")) {
                out.add("staging");
            }
        }
    }

    private static String normalizeEnvToken(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return null;
        }
        if ("prod".equals(t) || "prd".equals(t) || "production".equals(t) || t.endsWith("-prod")) {
            return "prod";
        }
        if ("uat".equals(t) || "uat2".equals(t) || t.endsWith("-uat")) {
            return "uat";
        }
        if ("qa".equals(t) || "qa2".equals(t) || "dev".equals(t) || "intl-qa".equals(t) || "qa-spider".equals(t)
                || t.endsWith("-qa")) {
            return "qa";
        }
        if ("staging".equals(t) || "stage".equals(t) || "pre".equals(t)) {
            return "staging";
        }
        return null;
    }

    private static String detectGuardFromInfraEvent(boolean success, String action, String errorCode,
                                                    String errorSummary, String resource) {
        if (success) {
            return null;
        }
        String hay = (nonEmpty(action, "") + " " + nonEmpty(errorCode, "") + " "
                + nonEmpty(errorSummary, "") + " " + nonEmpty(resource, "")).toUpperCase(Locale.ROOT);
        if (hay.contains("PROD_WRITE") || hay.contains("PRODUCTION_DELETE_FORBIDDEN")
                || hay.contains("PRODUCTION_PUBLISH_FORBIDDEN") || hay.contains("PUBLIC_NAMESPACE")
                || hay.contains("BLOCKED_BY_POLICY")) {
            return "PROD_WRITE_BAN";
        }
        if (hay.contains("IP_NOT_ALLOWED") || hay.contains("CIDR") || hay.contains("IP_FORBIDDEN")) {
            return "IP_NOT_ALLOWED";
        }
        if (hay.contains("EXPORT_TICKET") || hay.contains("EXPORT_DISABLED") || hay.contains("PARTNER_KEY")
                || hay.contains("EXPORT_GUARD") || hay.contains("DBX_PRODUCTION")) {
            return "EXPORT_GUARD";
        }
        if (hay.contains("UNAUTHORIZED") || hay.contains("AUTH_FAILED") || hay.contains("INVALID_TOKEN")
                || hay.contains("SESSION_EXPIRED")) {
            return "AUTH_FAILED";
        }
        if (hay.contains("FORBIDDEN") || hay.contains("PERMISSION") || hay.contains("DENY")
                || hay.contains("DENIED") || hay.contains("SCOPE_FORBIDDEN")) {
            return "PERMISSION_DENIED";
        }
        return null;
    }

    private static String classifyMcpDeniedGuard(int status, int code) {
        if (code == -32001 || status == 401) {
            return "AUTH_FAILED";
        }
        if (code == -32029 || status == 429) {
            return "RATE_LIMITED";
        }
        if (code == -32003 || status == 403) {
            return "PERMISSION_DENIED";
        }
        if (status == 400 || code == -32602 || code == -32700) {
            return "INVALID_REQUEST";
        }
        return "MCP_GUARD";
    }

    static String classifyRisk(String domain, String action, String environment, String outcome, String guard) {
        if ("PROD_WRITE_BAN".equals(guard) || "IP_NOT_ALLOWED".equals(guard)
                || "EXPORT_GUARD".equals(guard) || GUARD_INTERNAL_SYNC_IP_DENIED.equals(guard)) {
            return InfraSecurityAuditRecord.RISK_CRITICAL;
        }
        String actUpper = action == null ? "" : action.toUpperCase(Locale.ROOT);
        if ("DBX_PRODUCTION_EXPORT".equals(actUpper)
                || ("prod".equals(environment) && (actUpper.contains("REVEAL") || actUpper.contains("DELETE")
                || actUpper.contains("显示只读秘密")))) {
            return InfraSecurityAuditRecord.RISK_CRITICAL;
        }
        if (InfraSecurityAuditRecord.OUTCOME_DENIED.equals(outcome)) {
            if (InfraSecurityAuditRecord.DOMAIN_DBX_EXPORT.equals(domain)
                    || InfraSecurityAuditRecord.DOMAIN_MCP_ACCESS.equals(domain)) {
                return InfraSecurityAuditRecord.RISK_HIGH;
            }
            return InfraSecurityAuditRecord.RISK_HIGH;
        }
        if (isWriteAction(action)
                || actUpper.contains("REVEAL")
                || actUpper.contains("HANDOFF")
                || actUpper.contains("显示只读秘密")
                || actUpper.contains("复制只读连接")
                || actUpper.contains("系统自动化凭据拉取")
                || actUpper.contains("PARTNER_KEY")
                || actUpper.contains("OAUTH")
                || actUpper.contains("ROTATE")
                || actUpper.contains("REVOKE")
                || actUpper.contains("ISSUE")) {
            return InfraSecurityAuditRecord.RISK_HIGH;
        }
        if (InfraSecurityAuditRecord.OUTCOME_FAILED.equals(outcome)
                || "prod".equals(environment)
                || actUpper.contains("EXPORT")
                || actUpper.contains("导出凭据")
                || actUpper.contains("DBX")
                || actUpper.contains("VERIFY")) {
            return InfraSecurityAuditRecord.RISK_MEDIUM;
        }
        return InfraSecurityAuditRecord.RISK_LOW;
    }

    private static boolean isWriteAction(String action) {
        if (action == null) {
            return false;
        }
        String lower = action.toLowerCase(Locale.ROOT);
        return lower.contains("publish")
                || lower.contains("delete")
                || lower.contains("rollback")
                || lower.contains("refresh")
                || lower.contains(".create")
                || lower.contains(".update")
                || lower.contains("keys-rotate")
                || lower.contains("keys-revoke")
                || lower.equals("create")
                || lower.equals("update")
                || lower.equals("revoke")
                || lower.equals("rotate");
    }

    private static boolean isProdWriteAttempt(String action, String environment, String argsDigest) {
        if (!isWriteAction(action)) {
            return false;
        }
        if ("prod".equals(environment)) {
            return true;
        }
        return argsDigest != null && argsDigest.toLowerCase(Locale.ROOT).contains("\"prod\"");
    }

    private static boolean isDenialToken(String text) {
        if (text == null) {
            return false;
        }
        String u = text.toUpperCase(Locale.ROOT);
        return u.contains("DENY") || u.contains("DENIED") || u.contains("FORBIDDEN")
                || u.contains("UNAUTHORIZED") || u.contains("NOT_ALLOWED");
    }

    private static String extractActionFromArgsDigest(String argsDigest) {
        if (argsDigest == null || argsDigest.isEmpty()) {
            return null;
        }
        Matcher m = ACTION_IN_DIGEST.matcher(argsDigest);
        return m.find() ? m.group(1) : null;
    }

    private static String buildMcpResourceSummary(String method, String tool, String subAction, String scope) {
        StringBuilder sb = new StringBuilder();
        sb.append("method=").append(nonEmpty(method, "tools/call"));
        sb.append(";tool=").append(nonEmpty(tool, "-"));
        if (subAction != null && !subAction.isEmpty()) {
            sb.append(";action=").append(subAction);
        }
        if (scope != null && !scope.isEmpty()) {
            sb.append(";scope=").append(scope);
        }
        return sb.toString();
    }

    private static String extractPathFromHttp(String http, String fallback) {
        if (http == null || http.trim().isEmpty()) {
            return fallback;
        }
        String trimmed = http.trim();
        int space = trimmed.indexOf(' ');
        if (space > 0 && space + 1 < trimmed.length()) {
            return trimmed.substring(space + 1).trim();
        }
        return trimmed;
    }

    private static String extractErrorCode(String errorMsg) {
        if (errorMsg == null || errorMsg.trim().isEmpty()) {
            return null;
        }
        String trimmed = errorMsg.trim();
        int sep = trimmed.indexOf(':');
        String candidate = sep > 0 ? trimmed.substring(0, sep).trim() : trimmed;
        if (candidate.matches("[A-Z0-9_\\-]{2,64}")) {
            return candidate;
        }
        return null;
    }

    private static String normalizeMethod(String raw, HttpServletRequest req) {
        String candidate = nonEmpty(raw, req == null ? "INTERNAL" : req.getMethod());
        if ("HTTP".equalsIgnoreCase(candidate) && req != null && req.getMethod() != null) {
            candidate = req.getMethod();
        }
        return clip(candidate.toUpperCase(Locale.ROOT), 16);
    }

    private static HttpServletRequest currentHttpRequest() {
        try {
            RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes) {
                return ((ServletRequestAttributes) attrs).getRequest();
            }
        } catch (RuntimeException ignored) {
            // 非 Web 线程或上下文已销毁
        }
        return null;
    }

    private static String stripContextPath(HttpServletRequest req) {
        String uri = req.getRequestURI();
        String ctx = req.getContextPath();
        if (uri != null && ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private TrustedClientIpResolver.ResolvedClientIp resolveClientIp(HttpServletRequest req) {
        TrustedClientIpResolver resolver = this.clientIpResolver;
        if (resolver == null) {
            resolver = TrustedClientIpResolver.defaultLocalProxy();
        }
        return resolver.resolve(req);
    }

    private void applyResolvedClientIp(InfraSecurityAuditRecord record,
                                       HttpServletRequest req,
                                       TrustedClientIpResolver.ResolvedClientIp providedIp,
                                       boolean extraSpoof) {
        TrustedClientIpResolver.ResolvedClientIp effectiveIp = providedIp;
        if (effectiveIp == null && req != null) {
            effectiveIp = resolveClientIp(req);
        }
        boolean spoofSuspected = extraSpoof;
        if (effectiveIp != null) {
            record.setClientIp(safeIp(effectiveIp.getClientIp()));
            record.setRemoteIp(safeIp(effectiveIp.getRemoteIp()));
            if (effectiveIp.isSpoofSuspected(null)) {
                spoofSuspected = true;
            }
        }
        if (spoofSuspected) {
            record.setRiskLevel(InfraSecurityAuditRecord.RISK_CRITICAL);
            String claimed = effectiveIp == null ? null : effectiveIp.getClaimedFirstHop();
            record.setArgsDigest(appendXffSpoofTag(record.getArgsDigest(), claimed));
        }
    }

    private static String appendXffSpoofTag(String existingArgsDigest, String claimedFirstHop) {
        StringBuilder tag = new StringBuilder("xffSpoof=true");
        if (claimedFirstHop != null && !claimedFirstHop.trim().isEmpty()) {
            String safeClaimed = sanitizeText(claimedFirstHop, 64);
            if (safeClaimed != null && !safeClaimed.isEmpty()) {
                safeClaimed = safeClaimed.replace(';', '_');
                if (!safeClaimed.isEmpty()) {
                    tag.append(";claimedXff=").append(clip(safeClaimed, 64));
                }
            }
        }
        String suffix = tag.toString();
        if (existingArgsDigest == null || existingArgsDigest.trim().isEmpty()) {
            return clip(suffix, 512);
        }
        if (existingArgsDigest.contains("xffSpoof=true")) {
            return clip(existingArgsDigest, 512);
        }
        int maxPrefix = 512 - 1 - suffix.length();
        if (maxPrefix <= 0) {
            return clip(suffix, 512);
        }
        return clip(existingArgsDigest, maxPrefix) + ";" + suffix;
    }

    private static String extractRequestId(HttpServletRequest req) {
        String id = req.getHeader("X-Request-Id");
        if (id == null || id.trim().isEmpty()) {
            id = req.getHeader("X-Correlation-Id");
        }
        return sanitizeText(id, 128);
    }

    private static String safeIp(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String trimmed = raw.replaceAll("[\\r\\n\\t ]+", "").trim();
        return clip(trimmed, 64);
    }

    private static InfraSecurityAuditFilter copyFilter(InfraSecurityAuditFilter source) {
        InfraSecurityAuditFilter copy = new InfraSecurityAuditFilter();
        if (source != null) {
            copy.setChannel(source.getChannel());
            copy.setActorType(source.getActorType());
            copy.setDomain(source.getDomain());
            copy.setOutcome(source.getOutcome());
            copy.setRiskLevel(source.getRiskLevel());
            copy.setEnvironment(source.getEnvironment());
            copy.setActor(source.getActor());
            copy.setExactActorName(source.getExactActorName());
            copy.setKeyword(source.getKeyword());
            copy.setGuardOnly(source.isGuardOnly());
            copy.setGuardTriggered(source.getGuardTriggered());
            copy.setXffSpoofOnly(source.isXffSpoofOnly());
            copy.setFrom(source.getFrom());
            copy.setTo(source.getTo());
            copy.setPageNum(source.getPageNum());
            copy.setPageSize(source.getPageSize());
        }
        return copy;
    }

    private static InfraSecurityAuditFilter copyFilterForExport(InfraSecurityAuditFilter source, int limit) {
        InfraSecurityAuditFilter copy = copyFilter(source);
        copy.setPageNum(1);
        copy.setPageSize(Math.max(1, Math.min(InfraSecurityAuditFilter.MAX_PAGE_SIZE, limit)));
        return copy;
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private static String clip(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}

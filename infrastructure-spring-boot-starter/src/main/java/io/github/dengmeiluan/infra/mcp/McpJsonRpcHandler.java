package io.github.dengmeiluan.infra.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;

import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAudit;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder;
import io.github.dengmeiluan.infra.mcp.audit.McpCallAuditRecorder.McpCallContextView;
import io.github.dengmeiluan.infra.mcp.action.McpActionArguments;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * JSON-RPC 2.0 / MCP streamable-HTTP 处理器（不依赖 Spring，便于单测）。
 *
 * <p>协议面（P3 补齐后）：
 * {@code initialize} / {@code ping} / {@code server/discover} / {@code tools/list} /
 * {@code tools/call} / {@code resources/list} / {@code resources/templates/list} /
 * {@code resources/read} / {@code prompts/list} / {@code prompts/get} /
 * {@code completion/complete} / {@code notifications/*}。
 * 2025-03-26 起支持 JSON-RPC <b>批量</b>：POST 体为数组时逐条走单条链路、按序返回
 * 响应数组（批内 notification 无响应项、非法项独立出错不连坐、空数组报 -32600，
 * 见 {@link #handleBatch}——一条调用一条审计的立法在批量下逐条成立，不聚合）。
 * 2026-11-19 R20 增补 {@code logging/setLevel}（会话日志级别，四级枚举）；
 * R26 起过滤点接线（tools/call 派发与 completion 记 debug、拒绝记 warning，
 * 输出前按 setLevel 的动态级别做方法级守卫 {@link #levelEnabled}）；
 * R27 起级别按 keyId 隔离存储（见 {@link #perKeyLevels}）。
 * 认证 fail-closed：除 {@code initialize} / {@code ping} / {@code server/discover} 外，
 * 一律要求有效 Bearer key。
 *
 * <h3>P2：一条 JSON-RPC 调用一条审计</h3>
 * §C.5 要求「每次 JSON-RPC 调用都写一条」，所以审计不是挂在 {@code tools/call} 分支里，
 * 而是包在整个 {@link #handle} 外层——{@code initialize} / {@code ping} / 列表类方法
 * 也留档，只是 {@code billable=false}。计费口径仍然是 §8.2 的两项
 * （{@code tools/call} + {@code resources/read}），在 {@link #isBillable} 里统一判定，
 * 而不是每个分支各写一次（漏一处就是一条白吃额度的路径）。
 *
 * <p>审计写失败绝不影响工具执行：异常在 {@link McpCallAuditRecorder#record} 内被吞掉。
 *
 * <h3>P3 遗产的撤销：{@code resultType} 不再上 wire（2026-11-20）</h3>
 * 2025-06-18 起 MCP 允许「分块/渐进」结果，本服务曾在所有成功 result 统一补
 * {@code resultType:"complete"} 承诺「已完整」。但该字段不在任何 MCP 规范版本的
 * 允许键集里——2026-11-20 zcode（官方 MCP SDK）真机 E2E 实测断连判例：严格模式按
 * unrecognized key 拒收。已在 {@link #withProtocolFields} 收口点统一清除（含
 * McpPromptRegistry 自注的遗留），规范本身没有「缺 resultType=还要等」的语义。
 */
public class McpJsonRpcHandler {

    /** 常规工具同步软预算（12s，足以覆盖 95% 查询，减少不必要异步拆分）。 */
    private static final long STANDARD_BUDGET_MS = 12_000L;
    /** 重型数据面探针同步软预算（25s，覆盖大库 Schema Diff / Topic 健康探测）。 */
    private static final long HEAVY_BUDGET_MS = 25_000L;
    /** 单测专用软预算覆写（0 = 使用分层默认值）。 */
    private volatile long softBudgetOverrideMs = 0L;
    /** 轻量控制面/PG 索引工具：直接绕过 16 槽重任务并发信号量。 */
    private static final Set<String> LIGHTWEIGHT_TOOLS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    McpToolRegistry.TOOL_SESSION,
                    McpToolRegistry.TOOL_SEARCH,
                    McpToolRegistry.TOOL_PLATFORM_LINKS,
                    McpToolRegistry.TOOL_TOPOLOGY,
                    McpToolRegistry.TOOL_TASKS,
                    McpToolRegistry.TOOL_ADMIN_READ)));
    /** 耗时较长的重型动作清单（授予 25s 软预算）。 */
    private static final Set<String> HEAVY_ACTIONS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "table-inspect", "database-inspect", "database-schema-diff", "table-schema-diff",
                    "topic-health", "consumer-group-inspect", "index-inspect", "census",
                    "diff-group", "resource-refresh-stale", "connection-refresh")));
    /** JSON-RPC 批量请求条目上限（防止单次 HTTP 批量请求放大后端并发与连接压力）。 */
    static final int MAX_BATCH_SIZE = 20;
    /** JSON-RPC 批量请求共享截止预算（毫秒）：整批所有请求共享同一截止时间，防止串行拖垮请求线程。 */
    static final long DEFAULT_BATCH_BUDGET_MS = 10_000L;
    /** 跨实例任务取消标志轮询间隔（毫秒）。 */
    private static final long REMOTE_CANCEL_POLL_MS = 150L;
    private static final ThreadLocal<Long> BATCH_DEADLINE_MS = new ThreadLocal<Long>();
    private volatile long batchBudgetMs = DEFAULT_BATCH_BUDGET_MS;
    /**
     * 2026-11-23 v3.3：硬上限 3 分钟——用户明令「请求超过 3 分钟一次，自动掐断，
     * 避免对生产中间件等产生影响」。软预算(2s)超时后请求转异步续传（返回 taskId），
     * 后台工作最多再跑 {@code HARD_CEILING_MS} 就必须被强制取消并中断。
     */
    private static final long HARD_CEILING_MS = McpProtocol.HARD_CEILING_MS;
    /**
     * 实际生效的硬顶（2026-11-25）：默认就是协议常量 180s；仅单测用
     * {@link #useHardCeilingForTest(long)} 缩短到毫秒级，验证「到点强制取消并中断」
     * 这条分支真的可达——否则 3 分钟语义只有常量断言，机制本身从未被执行。
     */
    private volatile long hardCeilingMs = HARD_CEILING_MS;
    /** 在飞请求注册表：让 {@code notifications/cancelled} 真能叫停数据面工作。 */
    private final McpInFlightRegistry inFlight = new McpInFlightRegistry();
    /**
     * 异步续传任务表：软预算超时后把工作转后台，结果落这里供 {@code tasks/get} 取走。
     * 没有它，{@code ASYNC_ACCEPTED} 里的 taskId 是死胡同（客户端拿不回结果）。
     */
    private final McpTaskStore tasks;

    /** 异步任务取消钩子表（taskId → 取消动作，供 tasks/cancel 立即中断工作线程并释放硬顶定时器）。 */
    private final ConcurrentHashMap<String, Runnable> activeTaskCancels =
            new ConcurrentHashMap<String, Runnable>();

    /** 测试探针：硬上限必须可被断言（暴露为只读，不开放修改）。 */
    static long hardCeilingMsForTest() {
        return HARD_CEILING_MS;
    }

    /** 测试探针：验证快速同步调用不持久化任务记录。 */
    int taskStoreSizeForTest() {
        return tasks.size();
    }

    /** 单测专用：缩短软预算以快速验证异步转交信封；生产路径不调用。 */
    McpJsonRpcHandler useSoftBudgetForTest(long millis) {
        this.softBudgetOverrideMs = millis;
        return this;
    }

    /** 单测专用：缩短硬顶以执行「到点强制取消」分支；生产路径不调用。 */
    McpJsonRpcHandler useHardCeilingForTest(long millis) {
        this.hardCeilingMs = millis;
        return this;
    }

    /** 单测专用：缩短批量共享预算以验证批内截止保护；生产路径不调用。 */
    McpJsonRpcHandler useBatchBudgetForTest(long millis) {
        this.batchBudgetMs = millis;
        return this;
    }
    private static final ExecutorService TOOL_EXECUTOR = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("infra-mcp-tool-", 1L).factory());
    /** 共享守护定时器池：替代每异步任务起一条 sleep 180s 的裸线程，任务完成即 cancel ScheduledFuture。 */
    private static final ScheduledExecutorService CEILING_SCHEDULER =
            Executors.newScheduledThreadPool(2, new java.util.concurrent.ThreadFactory() {
                private final java.util.concurrent.atomic.AtomicInteger seq =
                        new java.util.concurrent.atomic.AtomicInteger(1);

                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "infra-mcp-ceiling-" + seq.getAndIncrement());
                    thread.setDaemon(true);
                    return thread;
                }
            });

    /**
     * 异步放在飞上限（2026-11-26 生产实测）：宿主 PG 连接池 8；无上限的异步提交在
     * 数据面打嗝时会全部排在池外等连接，每个请求都吃满 2s 再转异步——越转越堵。
     * 超过上限直接回 429（-32029 + Retry-After）+ 可枚举 SERVER_BUSY，
     * 让客户端等 5s 重发，而不是把压力继续灌进连接池。
     */
    /** 重型数据面并发上限（16 槽；轻量 PG/控制面工具绕过该信号量，不与重任务互相阻塞）。 */
    static final int MAX_INFLIGHT_TOOL_TASKS = 16;
    static final int MAX_TOTAL_INFLIGHT_TOOL_TASKS = 128;
    private static final Bulkhead TOOL_TASK_BULKHEAD = Bulkhead.of("infra-mcp-tools",
            BulkheadConfig.custom().maxConcurrentCalls(MAX_TOTAL_INFLIGHT_TOOL_TASKS)
                    .maxWaitDuration(Duration.ZERO).build());
    private static final Bulkhead HEAVY_TOOL_TASK_BULKHEAD = Bulkhead.of("infra-mcp-heavy-tools",
            BulkheadConfig.custom().maxConcurrentCalls(MAX_INFLIGHT_TOOL_TASKS)
                    .maxWaitDuration(Duration.ZERO).build());

    private static final class TaskPermits {
        private final boolean heavy;
        private final AtomicInteger state = new AtomicInteger();

        private TaskPermits(boolean heavy) {
            this.heavy = heavy;
        }

        private static TaskPermits acquire(boolean heavy) {
            if (!TOOL_TASK_BULKHEAD.tryAcquirePermission()) {
                return null;
            }
            if (heavy && !HEAVY_TOOL_TASK_BULKHEAD.tryAcquirePermission()) {
                TOOL_TASK_BULKHEAD.onComplete();
                return null;
            }
            return new TaskPermits(heavy);
        }

        private boolean markRunning() {
            return state.compareAndSet(0, 1);
        }

        private boolean cancelBeforeStart() {
            if (state.compareAndSet(0, 2)) {
                release();
                return true;
            }
            return false;
        }

        private void finish() {
            if (state.compareAndSet(1, 2)) {
                release();
            }
        }

        private void release() {
            TOOL_TASK_BULKHEAD.onComplete();
            if (heavy) {
                HEAVY_TOOL_TASK_BULKHEAD.onComplete();
            }
        }
    }


    /** 实现基线（协议身份仍以 {@link McpProtocol#BASELINE} 为唯一真相）。 */
    public static final String PROTOCOL_VERSION = McpProtocol.BASELINE;

    /**
     * 2026-11-19 R26：本类的排障日志（三条，不灌水）——tools/call 派发 debug
     * （工具/动作/耗时）、拒绝 warning（原因/主体）、completion debug（候选数）。
     * 输出前一律过 {@link #levelEnabled} 方法级守卫，为什么：slf4j 自身的级配是
     * 静态的（改 logback 配置文件），而 MCP setLevel 是**客户端可在运行期动的**，
     * 两者不是同一维度；守卫点必须看得到「这个客户端设到了哪级」。
     */
    private static final Logger LOG = LoggerFactory.getLogger(McpJsonRpcHandler.class);

    private final McpToolRegistry registry;
    private final McpAccessService accessService;
    private final McpToolDispatcher dispatcher;
    private final ObjectMapper objectMapper;
    /** 审计写入器；null = 未装配（老构造器路径），此时不落审计但仍打日志。 */
    private final McpCallAuditRecorder auditRecorder;
    /** 资源读取器；null = 未装配，{@code resources/read} 报「未装配」。 */
    private final McpResourceReader resourceReader;
    private final McpProperties properties;
    /** 端点路径（服务卡如实回报，不写死 /mcp）。 */
    private final String endpointPath;
    /**
     * 2026-11-19 R27：{@code logging/setLevel} 的级别存储，按 keyId 隔离（桶 → 级别）。
     *
     * <p>为什么不再是 R20 的单个 volatile 字段：传输是无状态 HTTP + 每请求认证
     * （keyId 在 principal 里），多个客户端共享同一个 handler 单例——单字段意味着
     * A 客户端 setLevel 会静默覆盖 B 客户端的设置，谁都不知道是谁改的。按 keyId 分桶后
     * 各客户端互不干扰；桶键见 {@link #levelBucket}（store key 用 keyId，yml bootstrap
     * key 无 keyId，共用固定桶 {@link #BOOTSTRAP_LEVEL_BUCKET}）。
     *
     * <p>跨请求可观测性（MCP 没有 logging/getLevel 反查方法）靠
     * {@link #getLogLevel(String)} 给测试与运维。
     */
    private final ConcurrentHashMap<String, String> perKeyLevels =
            new ConcurrentHashMap<String, String>();

    /** 兼容旧签名（既有测试与宿主自定义装配）：无审计、无资源面。 */
    public McpJsonRpcHandler(McpToolRegistry registry, McpAccessService accessService,
                             McpToolDispatcher dispatcher, ObjectMapper objectMapper) {
        this(registry, accessService, dispatcher, objectMapper, null, null, null, "/mcp");
    }

    public McpJsonRpcHandler(McpToolRegistry registry, McpAccessService accessService,
                             McpToolDispatcher dispatcher, ObjectMapper objectMapper,
                             McpCallAuditRecorder auditRecorder, McpResourceReader resourceReader,
                             McpProperties properties, String endpointPath) {
        this(registry, accessService, dispatcher, objectMapper, auditRecorder, resourceReader,
                properties, endpointPath, null);
    }

    /**
     * 全参构造（2026-11-23 v3.5）：{@code cache} 非空时把异步续传任务写共享 KV，
     * 多实例部署也能「任务在 A、tasks/get 打到 B」——这是跨实例续传的唯一通路。
     * 传 null 时退化为进程内（单实例/未装配），行为与 v3.4 完全一致。
     */
    public McpJsonRpcHandler(McpToolRegistry registry, McpAccessService accessService,
                             McpToolDispatcher dispatcher, ObjectMapper objectMapper,
                             McpCallAuditRecorder auditRecorder, McpResourceReader resourceReader,
                             McpProperties properties, String endpointPath,
                             io.github.dengmeiluan.infra.spi.InfrastructureCache cache) {
        this.tasks = new McpTaskStore(cache, objectMapper);
        this.registry = registry;
        this.accessService = accessService;
        this.dispatcher = dispatcher;
        this.objectMapper = objectMapper;
        this.auditRecorder = auditRecorder;
        this.resourceReader = resourceReader;
        this.properties = properties;
        this.endpointPath = endpointPath == null ? "/mcp" : endpointPath;
    }

    /**
     * 无传输上下文的入口（单测/嵌入调用）：requestId 内部生成，审计照写。
     *
     * <p>2025-03-26 起返回值有三种形态：单条请求 → 响应 {@code Map}（或通知返回 null）；
     * 批量（数组体）→ 响应 {@code List<Map>}（纯通知批次返回 null，HTTP 落 202）。
     * 嵌入方按 {@code instanceof} 分流——批量响应绝不能当 {@code Map} 解析。
     */
    public Object handle(String body, String authorizationHeader) {
        return handle(body, authorizationHeader, null);
    }

    /**
     * 发现类请求的认证（{@code GET /mcp} 服务卡用）：有 key 就解析、没有/无效返回 null。
     *
     * <p>为什么服务卡要「认得出 key」：带白名单的 key 看到的工具面必须收窄，
     * 否则客户端会看到一个自己调不动的工具（然后每次撞 403）。
     * 但发现请求本身允许匿名（先协商再带 key），所以无效 key 不当错误。
     */
    public McpPrincipal authenticateForDiscovery(String authorizationHeader) {
        return accessService.authenticateQuietly(authorizationHeader);
    }

    /** 工具面（服务卡构造用；不暴露给外部客户端，仅同包控制器使用）。 */
    McpToolRegistry getRegistry() {
        return registry;
    }

    /**
     * 主入口。
     *
     * <p>整个方法被一层「调用记录」包围：无论成功、JSON-RPC 错误还是 429，
     * 都会落一条审计 + 一条 {@code [mcp-call]} 或 {@code [mcp-denied]} 日志。
     * 这样做的代价是多一次 try/finally，收益是**不可能漏记**——
     * 而「漏记」在审计系统里是最难被发现的一类缺陷（它表现为「看起来一切正常」）。
     *
     * <p>2025-03-26 批量：体为数组时转 {@link #handleBatch}（逐条递归回本方法，
     * 每条独立记账/独立出错）；返回类型因此放宽为 {@code Object}——
     * 单条是 {@code Map}、批量是 {@code List}、纯通知是 null，这是三种真实形态，
     * 压成一种返回值只能靠伪造（比如把数组包进 Map），那对客户端是协议违约。
     *
     * <p>批内 N 条共享同一个 {@link McpCallContext}（含 requestId）——这是有意
     * 取舍：requestId 的语义是「一次 HTTP 请求」，按它定位到的是「这一批」；
     * 批内单条靠 method/tool/atMs 组合区分。若未来运维需要批内逐条唯一标识，
     * 加批内序号后缀比拆 requestId 更不破坏「一次请求一个 id」的既有语义。
     */
    public Object handle(String body, String authorizationHeader, McpCallContext transport) {
        return handleInternal(body, authorizationHeader, transport, null, false);
    }

    private Object handleInternal(String body, String authorizationHeader, McpCallContext transport,
                                  JsonNode parsedRoot, boolean alreadyParsed) {
        McpCallContext context = transport == null ? new McpCallContext() : transport;
        String requestId = context.ensureRequestId();
        long startedAt = System.currentTimeMillis();
        Object id = null;
        String method = null;
        String tool = null;
        McpPrincipal principal = null;
        Map<String, Object> response;
        try {
            JsonNode root = alreadyParsed ? parsedRoot : objectMapper.readTree(body == null ? "" : body);
            if (root != null && root.isArray()) {
                // 2025-03-26 批量：整个数组的响应不是本方法能表达的形状（List），交专门路径。
                // 批内各项的审计/配额在递归调用本方法时逐条发生——批量不是「一次调用」，
                // 把 N 条压成一条审计等于给配额与账本各开一个 N 倍漏洞。
                return handleBatch(root, authorizationHeader, context);
            }
            if (root == null || !root.isObject()) {
                throw new McpException(-32600, "INVALID_REQUEST: 请求体不是 JSON 对象");
            }
            JsonNode idNode = root.get("id");
            id = idNode == null || idNode.isNull() ? null : objectMapper.convertValue(idNode, Object.class);
            JsonNode methodNode = root.get("method");
            if (methodNode == null || !methodNode.isTextual()) {
                throw new McpException(-32600, "INVALID_REQUEST: method 缺失");
            }
            method = methodNode.asText();
            JsonNode params = root.get("params");

            if (method.startsWith("notifications/")) {
                if ("notifications/cancelled".equals(method)) {
                    // 安全隔离：必须先通过 Key 认证，且仅能取消同一 ownerKeyId 名下的 requestId
                    McpPrincipal cancelPrincipal = accessService.authenticateQuietly(authorizationHeader);
                    if (cancelPrincipal == null) {
                        LOG.warn("[mcp-cancelled-denied] unauthenticated cancel ignored requestId={}",
                                notificationRequestId(params));
                        audit(method, null, false, false, startedAt, context, null);
                        return null;
                    }
                    String ownerKeyId = ownerKeyIdOf(cancelPrincipal);
                    String cancelledId = notificationRequestId(params);
                    String compositeId = McpInFlightRegistry.compositeKey(ownerKeyId, cancelledId);
                    String reason = notificationReason(params);
                    boolean hitCtx = InfrastructureCancelContext.cancelByRequestId(
                            compositeId, reason != null && !reason.isEmpty() ? reason : "mcp-notifications-cancelled");
                    boolean hitInFlight = inFlight.cancel(ownerKeyId, cancelledId);
                    boolean hit = hitCtx || hitInFlight;
                    LOG.info("[mcp-cancelled] owner={} requestId={} hit={} reason={} inFlight={}",
                            ownerKeyId, cancelledId, Boolean.valueOf(hit), reason,
                            Integer.valueOf(inFlight.inFlightCount()));
                    audit(method, null, true, false, startedAt, context, cancelPrincipal);
                    return null;
                }
                audit(method, null, true, false, startedAt, context, null);
                return null;
            }
            if ("initialize".equals(method)) {
                response = success(id, initializeResult(params));
            } else if ("ping".equals(method)) {
                response = success(id, new LinkedHashMap<String, Object>());
            } else if ("server/discover".equals(method)) {
                // 无状态发现（2026 代客户端跳过 initialize 时走这里）：与 GET /mcp 同形
                principal = accessService.authenticateQuietly(authorizationHeader);
                response = success(id, McpServerCard.build(properties, registry, principal,
                        context.isCompact(), endpointPath));
            } else if ("tools/list".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("tools", visibleTools(principal));
                response = success(id, result);
            } else if ("tools/call".equals(method)) {
                tool = toolName(params);
                return toolCall(id, params, authorizationHeader, context, startedAt, requestId);
            } else if ("resources/list".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("resources", visibleResources(principal));
                response = success(id, result);
            } else if ("resources/templates/list".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("resourceTemplates", visibleTemplates(principal));
                response = success(id, result);
            } else if ("resources/read".equals(method)) {
                return resourceRead(id, params, authorizationHeader, context, startedAt, requestId);
            } else if ("tasks/get".equals(method)) {
                // 2026-11-23 v3.4 + P0 属主隔离 + 幂等续传：只允许创建该任务的同一把 key 查询/取走结果，
                // 默认走非破坏读（getForOwner），避免网络重试丢失已完成结果；仅 params.consume=true 时显式清理。
                principal = accessService.authenticate(authorizationHeader);
                String taskId = params == null ? null : text(params, "taskId");
                if (taskId == null || taskId.isEmpty()) {
                    throw McpException.invalidParams("taskId 必填（来自 ASYNC_ACCEPTED 回执）");
                }
                boolean consume = params != null && params.hasNonNull("consume")
                        && params.get("consume").asBoolean(false);
                String ownerKeyId = ownerKeyIdOf(principal);
                McpTaskStore.Task task = consume
                        ? tasks.takeForOwner(taskId, ownerKeyId)
                        : tasks.getForOwner(taskId, ownerKeyId);
                if (task == null) {
                    throw McpException.invalidParams("taskId=\"" + taskId
                            + "\" 不存在或已过期（结果保留 " + (McpTaskStore.RESULT_TTL_MS / 1000L)
                            + " 秒）；请重新发起原请求");
                }
                if (task.status == McpTaskStore.Status.RUNNING) {
                    Map<String, Object> pending = task.snapshot();
                    pending.put("retryAfterMs", Long.valueOf(500L));
                    response = success(id, pending);
                } else if (task.status == McpTaskStore.Status.SUCCEEDED) {
                    Map<String, Object> done = task.snapshot();
                    done.put("result", task.result);
                    response = success(id, done);
                } else if (task.status == McpTaskStore.Status.CANCELLED) {
                    response = success(id, task.snapshot());
                } else {
                    response = success(id, task.snapshot());
                }
            } else if ("tasks/cancel".equals(method)) {
                // P0 属主隔离 + 真取消（本地立即中断 + 写 Redis 取消标志通知跨实例工作线程停机）。
                principal = accessService.authenticate(authorizationHeader);
                String taskId = params == null ? null : text(params, "taskId");
                if (taskId == null || taskId.isEmpty()) {
                    throw McpException.invalidParams("taskId 必填（来自 ASYNC_ACCEPTED 回执）");
                }
                String reason = params == null ? null : text(params, "reason");
                String cancelMsg = (reason == null || reason.trim().isEmpty())
                        ? "客户端已取消" : reason.trim();
                String ownerKeyId = ownerKeyIdOf(principal);
                McpTaskStore.Task task = tasks.cancelForOwner(taskId, ownerKeyId, cancelMsg);
                if (task == null) {
                    throw McpException.invalidParams("taskId=\"" + taskId
                            + "\" 不存在或已过期（结果保留 " + (McpTaskStore.RESULT_TTL_MS / 1000L)
                            + " 秒）；请重新发起原请求");
                }
                InfrastructureCancelContext.cancelByRequestId(taskId, "mcp-tasks-cancel");
                Runnable activeCancel = activeTaskCancels.remove(taskId);
                if (activeCancel != null) {
                    activeCancel.run();
                }
                response = success(id, task.snapshot());
            } else if ("tasks/list".equals(method)) {
                // P0 属主隔离 + 跨实例索引：返回当前 key 在所有实例上的未过期异步任务列表。
                principal = accessService.authenticate(authorizationHeader);
                List<Map<String, Object>> ownTasks = tasks.listByOwner(ownerKeyIdOf(principal));
                Map<String, Object> listResult = new LinkedHashMap<String, Object>();
                listResult.put("tasks", ownTasks);
                listResult.put("count", Integer.valueOf(ownTasks.size()));
                response = success(id, listResult);
            } else if ("prompts/list".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("prompts", McpPromptRegistry.list());
                response = success(id, result);
            } else if ("prompts/get".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                response = success(id, promptGet(params));
            } else if ("completion/complete".equals(method)) {
                principal = accessService.authenticate(authorizationHeader);
                response = success(id, complete(params, principal));
            } else if ("logging/setLevel".equals(method)) {
                // 2026-11-19 R20：会话日志级别（认证后可设；级别校验在 loggingSetLevel 内）；
                // R27：按当前 principal 的 keyId 分桶存储（bootstrap key 落 __bootstrap 桶）
                principal = accessService.authenticate(authorizationHeader);
                response = success(id, loggingSetLevel(params, principal));
            } else {
                throw new McpException(-32601, "METHOD_NOT_FOUND: " + method);
            }
        } catch (McpException ex) {
            response = failureForMcpException(id, ex);
            audit(method, tool, false, false, startedAt, context, principal);
            logDenied(ex, principal, method, context);
            return withProtocolFields(response, context);
        } catch (JsonProcessingException ex) {
            // 2026-11-21 波10 R182：不回显 originalMessage——Jackson 的报错文案会带输入
            // 片段（Unrecognized token 'xxx'），接入方把密钥写进畸形 JSON 时等于回显第二遍；
            // 只留异常类名 + 行列位置（位置只取数字：JsonLocation.toString 会带 sourceRef
            // =原始输入串，同样不能上 wire）
            // 2026-11-21 波10 P2-3：服务端留痕（日志是可信面）——排查「谁发来了畸形 JSON」
            // 需要 originalMessage；requestId 供与 wire 面的固定文案对账
            LOG.warn("[mcp-parse-error] requestId={} parse={}{} originalMessage={}",
                    requestId, ex.getClass().getSimpleName(), parseLocationOf(ex),
                    ex.getOriginalMessage());
            response = failure(id, -32700,
                    "PARSE_ERROR: " + ex.getClass().getSimpleName() + parseLocationOf(ex));
            audit(method, tool, false, false, startedAt, context, principal);
            if (auditRecorder != null) {
                auditRecorder.logDenied(400, -32700, null, view(context), method, context.getHttp());
            }
            return withProtocolFields(response, context);
        } catch (org.springframework.dao.DataAccessException ex) {
            // 2026-11-22 波14 W-J1：数据存储不可用的稳定码分支（对照 REST 面
            // InfrastructureExceptionHandler#handleDataAccess 的 DATA_STORE_UNAVAILABLE 同语义）。
            // code 维持 -32603（JSON-RPC 没有 503 家族），但 message 带固定码——agent 与
            // 排障从此能区分「数据面暂不可用（稍后重试/换来源）」与「服务端代码错误（上报）」，
            // 不再一律落 INTERNAL_ERROR 笼统文案。auth 链（JdbcMcpKeyStore）抛
            // DataAccessException 同落本分支：不得吞成 401——「key 无效」与「key 存储挂了」
            // 是两个事实两个处置（换 key vs 等恢复）。message 不透异常原文（JDBC 报文
            // 含连接坐标/绑定参数，判例同 R182 收口），完整栈在服务端日志。
            LOG.error("[mcp-data-store-unavailable] requestId={} method={} tool={}",
                    requestId, method, tool, ex);
            java.util.Map<String, Object> dataStoreData = new LinkedHashMap<String, Object>();
            dataStoreData.put("reasonCode", "DATA_STORE_UNAVAILABLE");
            dataStoreData.put("retryAfterMs", Long.valueOf(DATA_STORE_RETRY_AFTER_MS));
            response = failure(id, -32603, "INTERNAL_ERROR: DATA_STORE_UNAVAILABLE 数据存储不可用"
                    + "（reasonCode=DATA_STORE_UNAVAILABLE retryAfterMs=" + DATA_STORE_RETRY_AFTER_MS
                    + "；稍后重试同一请求，细节见服务端日志，凭 requestId 对账）：requestId=" + requestId,
                    dataStoreData);
            audit(method, tool, false, false, startedAt, context, principal);
            if (auditRecorder != null) {
                auditRecorder.logDenied(500, -32603, null, view(context), method, context.getHttp());
            }
            return withProtocolFields(response, context);
        } catch (io.github.dengmeiluan.infra.common.BizException ex) {
            // 2026-11-23 v3.3：业务域异常（如 INFRA 快照发布失败）此前落通用兜底，
            // agent 只看到「服务端内部错误」无从行动。按**已知域文案白名单**翻出
            // 固定可行动文案——只映射经过审计的常量，不透异常原文（可能带坐标）。
            LOG.error("[mcp-biz-error] requestId={} method={} tool={}",
                    requestId, method, tool, ex);
            String biz = ex.getMessage() == null ? "" : ex.getMessage();
            String actionable = biz.contains("基础设施快照发布失败")
                    ? "DATA_STORE_UNAVAILABLE 连接目录快照写入失败"
                        + "（宿主 infra 数据面不可写/表缺失）。这是环境侧问题不是参数错误："
                        + "确认 infra flyway 迁移已执行、数据源可用后重试；"
                        + "REST /api/infrastructure/connections 同源，可用于交叉验证。"
                    : "BIZ_ERROR: " + safeBizLabel(biz)
                        + "（细节见服务端日志，凭 requestId 对账）";
            response = failure(id, -32603, actionable + "：requestId=" + requestId);
            audit(method, tool, false, false, startedAt, context, principal);
            if (auditRecorder != null) {
                auditRecorder.logDenied(500, -32603, null, view(context), method, context.getHttp());
            }
            return withProtocolFields(response, context);
        } catch (RuntimeException ex) {
            // 2026-11-21 波10 R182：固定文案 + requestId 对账通道——任意 RuntimeException 的
            // message（可能带数据面坐标/凭据线索，如 Nacos SDK 报文）不再透给调用方；
            // 完整栈打服务端 ERROR 日志，凭 requestId 关联。tools/call 的 rethrow 通道
            //（toolCall 内层记账后上抛）也落本分支，同一款文案。
            LOG.error("[mcp-internal-error] requestId={} method={} tool={}",
                    requestId, method, tool, ex);
            response = failure(id, -32603, "INTERNAL_ERROR: 服务端内部错误"
                    + "（细节见服务端日志，凭 requestId 对账）：requestId=" + requestId);
            audit(method, tool, false, false, startedAt, context, principal);
            if (auditRecorder != null) {
                auditRecorder.logDenied(500, -32603, null, view(context), method, context.getHttp());
            }
            return withProtocolFields(response, context);
        }

        boolean rateLimited = isRateLimited(response);
        audit(method, tool, true, isBillable(method), startedAt, context, principal);
        if (!rateLimited && auditRecorder != null) {
            auditRecorder.logCall(principal == null ? null : principal.getName(), method, tool,
                    view(context), System.currentTimeMillis() - startedAt);
        }
        return withProtocolFields(response, context);
    }

    /**
     * v3.3：把业务异常文案变成**可安全外显**的短标签。
     *
     * <p>只保留前 40 字符并折叠换行——业务常量本身是中文短语（非 JDBC 报文），
     * 但仍按 fail-safe 截断，避免将来有人把坐标拼进 message 时整段外泄。
     */
    private static String safeBizLabel(String message) {
        if (message == null || message.trim().isEmpty()) {
            return "业务处理失败";
        }
        // 用字符常量折叠换行，避免源码里出现真实换行（会截断字符串字面量）
        String flat = message.replace((char) 10, (char) 32).replace((char) 13, (char) 32).trim();
        // 2026-11-26：驱动/ORM 报文（含 SQL 与连接坐标）绝不外传；兜底网，
        // 主路径已在 withBudget 里按 isDataStoreFailure 分流。
        if (isDataStoreFailureText(flat)) {
            return "DATA_STORE_UNAVAILABLE 数据存储暂时不可用（稍后重试）";
        }
        return flat.length() <= 40 ? flat : flat.substring(0, 40) + "…";
    }

    /** 数据面失败的建议重试间隔（与 REST 面 DATA_STORE_UNAVAILABLE 同口径）。 */
    static final long DATA_STORE_RETRY_AFTER_MS = 5_000L;

    private static boolean isDataStoreFailureText(String text) {
        return text.contains("Error querying database")
                || text.contains("statement timeout")
                || text.contains("canceling statement")
                // 2026-11-27：自家诚实文案也算数据面故障——related 等路径把存储故障
                // 翻成 McpException 后 cause 链已断，只有报文还能认出是 DATA_STORE。
                || text.contains("DATA_STORE_UNAVAILABLE")
                || text.contains("连接快照暂不可读");
    }

    /**
     * 共享 RDS 打嗝的判定（按类名/报文，不引编译期依赖）：
     * Spring DataAccess 家族、JDBC/PG 驱动、以及超时/取消语句的既定文案。
     */
    private static boolean isDataStoreFailure(Throwable failure) {
        Throwable cursor = failure;
        for (int depth = 0; cursor != null && depth < 12; depth++) {
            String className = cursor.getClass().getName();
            if (className.startsWith("org.springframework.dao.")
                    || className.equals("java.sql.SQLException")
                    || className.startsWith("org.postgresql.")) {
                return true;
            }
            String message = cursor.getMessage();
            if (message != null && isDataStoreFailureText(message)) {
                return true;
            }
            Throwable cause = cursor.getCause();
            if (cause == cursor) {
                break;
            }
            cursor = cause;
        }
        return false;
    }

    /** 异步任务失败文案：可枚举域码 + 明确「不是参数错误」，不含任何 SQL/栈。 */
    private static String dataStoreTaskMessage(String label) {
        return "DATA_STORE_UNAVAILABLE：数据存储暂时不可用（共享实例查询超时/连接中断），"
                + label + " 未执行完。这是宿主数据面容量问题，不是本次调用参数错误；"
                + "请 " + (DATA_STORE_RETRY_AFTER_MS / 1000L) + " 秒后重试同一请求。";
    }

    // ───────────────────────── 2025-03-26：JSON-RPC 批量 ─────────────────────────

    /**
     * 批量请求（JSON-RPC 2.0 / MCP 2025-03-26）：数组体逐条走**既有单条链路**
     * （{@link #handle} 递归），按入参顺序收集响应数组。
     *
     * <p>实现取舍——为什么逐条递归而不是把单条逻辑抽出来共享：
     * 单条链路上的认证、配额预占、审计包裹、协议净化（{@code resultType} 清除，
     * 2026-11-20 起替代原「补齐」）是一个整体
     * （见 {@link #handle} 的调用记录注释），抽一半出来共享就要在两处维护
     * 「哪些事每条都做」的清单——漏一项就是批量下的旁路。递归复用让批量项与
     * 单条请求**字节级同权**：一条调用一条审计、一次 tools/call 一次配额预占，
     * 立法零改动。代价是每项多一次序列化/解析往返，对批量这种客户端主动节流
     * 的形态（一往返换 N 次握手）可忽略。
     *
     * <p>协议细节（JSON-RPC 2.0 批量章节）：
     * <ul>
     *   <li>批内 notification（无 id 的合法请求项）不产生响应项——但**照常审计**
     *       （通知也是一次调用，只是没有响应可回）；</li>
     *   <li>非法项（非对象 / method 缺失 / 嵌套数组）各自独立出错（id 为 null），
     *       不连坐其它项——批量存在的意义就是省往返，一项错废全批等于没省；</li>
     *   <li>空数组 → **单条** -32600 错误对象（不是错误数组）：JSON-RPC 规范如此，
     *       返回 {@code []} 会被客户端当成「批处理成功且零响应」；</li>
     *   <li>纯通知批次 → 返回 null（HTTP 202，与单条通知同款）——规范禁止回空数组。</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    private Object handleBatch(JsonNode batch, String authorizationHeader, McpCallContext context) {
        if (batch.size() == 0) {
            return withProtocolFields(failure(null, -32600, "INVALID_REQUEST: 批量请求数组为空"), context);
        }
        if (batch.size() > MAX_BATCH_SIZE) {
            return withProtocolFields(failure(null, -32600,
                    "INVALID_REQUEST: 批量请求数量（" + batch.size() + "）超过上限（"
                            + MAX_BATCH_SIZE + "）；请拆分批次后重试"), context);
        }
        long budget = Math.max(batchBudgetMs, 1L);
        long batchDeadline = System.currentTimeMillis() + budget;
        Long previousDeadline = BATCH_DEADLINE_MS.get();
        BATCH_DEADLINE_MS.set(Long.valueOf(batchDeadline));
        List<Map<String, Object>> responses = new ArrayList<Map<String, Object>>();
        try {
            for (JsonNode item : batch) {
                if (item != null && item.isArray()) {
                    // 嵌套批量是 JSON-RPC 明确的非法项（批内只能是单个 Request/Notification）
                    responses.add(failure(null, -32600, "INVALID_REQUEST: 批内项不能是嵌套的批量数组"));
                    continue;
                }
                if (System.currentTimeMillis() >= batchDeadline) {
                    if (!isNotificationItem(item)) {
                        Object itemId = extractBatchItemId(item);
                        Map<String, Object> budgetData = new LinkedHashMap<String, Object>();
                        budgetData.put("reasonCode", "BATCH_BUDGET_EXCEEDED");
                        budgetData.put("batchBudgetMs", Long.valueOf(budget));
                        responses.add(withProtocolFields(failure(itemId, -32603,
                                "BATCH_BUDGET_EXCEEDED: 批量请求共享预算（" + budget
                                        + "ms）已耗尽，本项未执行；请拆分批次或稍后重试", budgetData), context));
                    }
                    continue;
                }
                Object outcome = handleInternal(null, authorizationHeader, context, item, true);
                if (isNotificationItem(item)) {
                    // 通知项：单条链路已留档（不计费），但规范要求它不占响应位
                    continue;
                }
                if (outcome instanceof Map) {
                    responses.add((Map<String, Object>) outcome);
                }
            }
        } finally {
            if (previousDeadline == null) {
                BATCH_DEADLINE_MS.remove();
            } else {
                BATCH_DEADLINE_MS.set(previousDeadline);
            }
        }
        // 全是通知的批次没有响应可回：null → 控制器落 202（规范禁止返回空数组）
        return responses.isEmpty() ? null : responses;
    }

    private Object extractBatchItemId(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        JsonNode idNode = item.get("id");
        if (idNode == null || idNode.isNull()) {
            return null;
        }
        try {
            return objectMapper.convertValue(idNode, Object.class);
        } catch (RuntimeException ignored) {
            return idNode.isTextual() ? idNode.asText() : null;
        }
    }

    /**
     * 批内项是否是 notification：**合法请求形状**且无 id（id 为 null 同缺失）。
     *
     * <p>「合法形状」是关键限定：method 缺失/非文本的项（如 {@code {"foo":"boo"}}，
     * JSON-RPC 批量章节的原例）**不是**通知而是非法项——没有 method 就无从判断
     * 它想干什么，静默吞掉等于让客户端以为它成功了。这类项走单条链路的
     * {@code -32600 method 缺失}，以 id=null 的错误对象占一个响应位。
     */
    private static boolean isNotificationItem(JsonNode item) {
        if (item == null || !item.isObject()) {
            return false;
        }
        JsonNode method = item.get("method");
        if (method == null || !method.isTextual()) {
            return false;
        }
        JsonNode id = item.get("id");
        return id == null || id.isNull();
    }

    /**
     * 解析失败位置的行列描述（2026-11-21 波10 R182，PARSE_ERROR 收口的配套）：
     * 只取数字——{@code JsonLocation.toString()} 会带 {@code sourceRef}（对 String 输入
     * 就是原始请求体），把它拼进错误 message 等于把畸形原文（可能含密钥）回显给调用方。
     */
    private static String parseLocationOf(JsonProcessingException ex) {
        com.fasterxml.jackson.core.JsonLocation location = ex.getLocation();
        if (location == null) {
            return "";
        }
        return " at line " + location.getLineNr() + ", column " + location.getColumnNr();
    }

    // ───────────────────────── tools ─────────────────────────

    /**
     * 工具面按 key 白名单 + 角色收窄（2026-11-19 刀3 起含 ADMIN 位）。
     *
     * <p>「签发的范围 = 执行的边界」（docs/MCP.md §8.1 的信号链）：白名单若只在执行时校验，
     * 客户端 {@code tools/list} 仍会看到自己调不动的工具，于是每次都撞一次 403——
     * 那不是安全，是噪声。列表层直接不展示，执行层再校验一次（fail-closed 双保险）。
     * 判定收敛在 {@link McpToolRegistry#descriptorsVisibleTo}（与服务卡同一处），
     * adminOnly 工具（infra_mcp_admin）对非 ADMIN 角色的 key 在这里就不可见。
     */
    private List<Map<String, Object>> visibleTools(McpPrincipal principal) {
        return registry.descriptorsVisibleTo(principal);
    }

    private Map<String, Object> toolCall(Object id, JsonNode params, String authorizationHeader,
                                         McpCallContext context, long startedAt, String requestId)
            throws JsonProcessingException {
        // 1. 认证优先（不扣配额）：拼错工具名/动作名/无权调写工具不得消耗用户额度
        McpPrincipal principal = accessService.authenticate(authorizationHeader);
        populateActorContext(context, principal);
        if (params == null || !params.hasNonNull("name")) {
            return withProtocolFields(success(id, recoverableErrorResult(null, null, "INVALID_PARAMS",
                    "参数 name 缺失", Collections.<String, Object>emptyMap(), null, null, null)), context);
        }
        String tool = params.get("name").asText();
        Map<String, Object> arguments = params.has("arguments") && params.get("arguments").isObject()
                ? objectMapper.convertValue(params.get("arguments"),
                        new TypeReference<Map<String, Object>>() { })
                : new LinkedHashMap<String, Object>();
        Object actionValue = arguments.get("action");
        String action = actionValue == null ? null : String.valueOf(actionValue).trim();

        String argsDigest = McpCallAuditRecorder.argsDigest(arguments, objectMapper);
        long invokeStartedAt = System.currentTimeMillis();
        McpToolDefinition definition = null;
        Object data;
        boolean quotaReserved = false;
        try {
            definition = registry.find(tool);
            if (definition == null) {
                List<String> availableTools = new ArrayList<String>();
                for (Map<String, Object> d : visibleTools(principal)) {
                    if (d.get("name") != null) {
                        availableTools.add(String.valueOf(d.get("name")));
                    }
                }
                return recordRecoverableToolError(id, principal, tool, action, startedAt, invokeStartedAt,
                        context, argsDigest, quotaReserved, arguments,
                        "TOOL_NOT_FOUND", "未知工具: " + tool, availableTools, null, null);
            }
            if (definition.isAdminOnly() && !McpToolRegistry.visibleTo(definition, principal)) {
                throw McpException.forbidden("当前 Key 无权调用管理面工具 " + tool);
            }
            if (definition.isWriteOnly() && !principal.isAllowWrite()) {
                throw McpException.forbidden("WRITE_FORBIDDEN: 当前 Key 为只读（allowWrite=false），禁止调用写工具 " + tool);
            }
            if (!principal.allowsTool(tool)) {
                throw McpException.forbidden("该 key 的工具白名单不包含 " + tool
                        + "（allowedTools=" + principal.getAllowedTools() + "）");
            }
            if (action == null || action.isEmpty() || !definition.getActions().contains(action)) {
                return recordRecoverableToolError(id, principal, tool, action, startedAt, invokeStartedAt,
                        context, argsDigest, quotaReserved, arguments,
                        "ACTION_UNSUPPORTED", "工具 " + tool + " 不支持动作: " + action,
                        new ArrayList<String>(definition.getActions()), null, null);
            }
            if (!principal.allowsAction(tool, action)) {
                throw McpException.forbidden("该 key 的工具白名单不包含动作 " + tool + ":" + action
                        + "（allowedTools=" + principal.getAllowedTools() + "）");
            }
            if (dispatcher == null) {
                throw McpException.internal("MCP_TOOL_DISPATCHER_ABSENT: 核心数据面未装配"
                        + "（infrastructure.enabled=false）：tools/call 暂不可用。");
            }

            // 2. 权限 / 作用域 / 关键入参前置校验（不通过绝不扣配额）
            preValidateBeforeQuota(principal, tool, action, arguments);

            // 3. 结构/权限/作用域校验全部通过后才预占配额（PG 原子 UPDATE ... RETURNING）
            accessService.reserveQuota(principal);
            quotaReserved = true;

            String cancelRequestId = id == null ? requestId : String.valueOf(id);
            data = withBudget(tool, action, tool + ":" + action,
                    () -> dispatcher.invoke(principal, tool, action, arguments),
                    cancelRequestId, principal, context);
        } catch (McpArgumentValidator.InvalidArgumentException argEx) {
            return recordRecoverableToolError(id, principal, tool, action, startedAt, invokeStartedAt,
                    context, argsDigest, quotaReserved, arguments,
                    argEx.getErrorCode(), argEx.getMessage(), argEx.getValidValues(), null, null);
        } catch (McpException ex) {
            if (ex.getCode() == -32004 && ex.getData() != null && Boolean.TRUE.equals(ex.getData().get("asyncAccepted"))) {
                // 软预算溢出：按 MCP 2025-06-18 输出合规成功信封（isError: false, async: true）
                String taskId = String.valueOf(ex.getData().get("taskId"));
                Map<String, Object> asyncEnvelope = buildAsyncReceiptEnvelope(action, tool + ":" + action, taskId, hardCeilingMs);
                accessService.audit(principal, tool, action, true, "async:" + taskId);
                accessService.recordCall(principal, tool, true, System.currentTimeMillis() - invokeStartedAt);
                audit("tools/call", tool, action, true, true, startedAt, context, principal, argsDigest);
                return withProtocolFields(success(id, contentResult(action, asyncEnvelope, definition, principal, context)), context);
            }
            if (isRecoverableToolException(ex)) {
                String errCode = extractErrorCode(ex);
                List<String> validVals = extractStringList(ex.getData(), "validValues");
                Object candidates = ex.getData() == null ? null : ex.getData().get("candidates");
                @SuppressWarnings("unchecked")
                Map<String, Object> nextCall = ex.getData() != null && ex.getData().get("nextCall") instanceof Map
                        ? (Map<String, Object>) ex.getData().get("nextCall") : null;
                return recordRecoverableToolError(id, principal, tool, action, startedAt, invokeStartedAt,
                        context, argsDigest, quotaReserved, arguments,
                        errCode, ex.getMessage(), validVals, candidates, nextCall);
            }
            accessService.audit(principal, tool, action, false, ex.getMessage());
            if (quotaReserved) {
                accessService.recordCall(principal, tool, false, System.currentTimeMillis() - invokeStartedAt);
            }
            audit("tools/call", tool, action, false, quotaReserved, startedAt, context, principal, argsDigest);
            logDenied(ex, principal, "tools/call", context);
            return withProtocolFields(failureForMcpException(id, ex), context);
        } catch (RuntimeException ex) {
            if (quotaReserved) {
                accessService.recordCall(principal, tool, false, System.currentTimeMillis() - invokeStartedAt);
            }
            audit("tools/call", tool, action, false, quotaReserved, startedAt, context, principal, argsDigest);
            if (auditRecorder != null) {
                auditRecorder.logDenied(500, -32603, keyPrefix(principal), view(context),
                        "tools/call", context.getHttp());
            }
            throw ex;
        }
        accessService.audit(principal, tool, action, true, "ok");
        accessService.recordCall(principal, tool, true, System.currentTimeMillis() - invokeStartedAt);
        audit("tools/call", tool, action, true, true, startedAt, context, principal, argsDigest);
        if (auditRecorder != null) {
            auditRecorder.logCall(principal.getName(), "tools/call", tool, view(context),
                    System.currentTimeMillis() - startedAt);
        }
        if (levelEnabled(sessionLevel(principal), "debug")) {
            LOG.debug("[mcp-call] tools/call key={} tool={} action={} ms={}",
                    keyPrefix(principal), tool, action,
                    Long.valueOf(System.currentTimeMillis() - invokeStartedAt));
        }
        return withProtocolFields(success(id, contentResult(action, data, definition, principal, context)), context);
    }

    /**
     * 配额预占前的轻量守卫：提前拦截权限缺失、作用域越权与明确缺失的单键必填参数，
     * 避免错误调用白白消耗 RPM / 日 / 月配额。
     */
    private static void preValidateBeforeQuota(McpPrincipal principal,
                                               String tool,
                                               String action,
                                               Map<String, Object> arguments) {
        Map<String, Object> safeArgs = arguments == null ? Collections.<String, Object>emptyMap() : arguments;
        if (McpToolRegistry.TOOL_CONNECTIONS.equals(tool) && !principal.hasPermission("infra:connection:view")) {
            throw McpException.forbidden("infra_connections 需要权限 infra:connection:view");
        }
        if (McpToolRegistry.TOOL_CONFIGS.equals(tool) && !principal.hasPermission("infra:config:view")) {
            throw McpException.forbidden("infra_configs 需要权限 infra:config:view");
        }
        if (McpToolRegistry.TOOL_CONFIG_WRITE.equals(tool) && !principal.hasPermission("infra:config:write")) {
            throw McpException.forbidden("infra_config_write 需要权限 infra:config:write");
        }
        if (McpToolRegistry.TOOL_RESOURCES.equals(tool) && !principal.hasPermission("infra:resource-locator:view")) {
            throw McpException.forbidden("infra_resources 需要权限 infra:resource-locator:view");
        }
        if (McpToolRegistry.TOOL_PLATFORM_LINKS.equals(tool) && !principal.hasPermission("infra:resource-locator:view")) {
            throw McpException.forbidden("infra_platform_links 需要权限 infra:resource-locator:view");
        }
        if (McpToolRegistry.TOOL_TOPOLOGY.equals(tool)) {
            if ("connection-impact".equals(action) && !principal.hasPermission("infra:connection:view")) {
                throw McpException.forbidden("infra_topology.connection-impact 需要 infra:connection:view");
            }
            if ("app-dependencies".equals(action)
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:config:view")) {
                throw McpException.forbidden("infra_topology.app-dependencies 需要 infra:connection:view 或 infra:config:view");
            }
        }
        if (McpToolRegistry.TOOL_DIAGNOSE.equals(tool)) {
            if ("service".equals(action)
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:config:view")) {
                throw McpException.forbidden("infra_diagnose.service 需要 infra:connection:view 或 infra:config:view");
            }
            if ("resource".equals(action) && !principal.hasPermission("infra:resource-locator:view")) {
                throw McpException.forbidden("infra_diagnose.resource 需要 infra:resource-locator:view");
            }
            if ("connection".equals(action) && !principal.hasPermission("infra:connection:view")) {
                throw McpException.forbidden("infra_diagnose.connection 需要 infra:connection:view");
            }
            if (("triage".equals(action) || "env-diff".equals(action) || "blast-radius".equals(action))
                    && !principal.hasPermission("infra:connection:view")
                    && !principal.hasPermission("infra:resource-locator:view")
                    && !principal.hasPermission("infra:config:view")) {
                throw McpException.forbidden("infra_diagnose." + action
                        + " 需要至少一个 infra:connection:view、infra:resource-locator:view 或 infra:config:view 权限");
            }
        }

        // 显式环境/命名空间作用域前置校验
        String singleEnv = McpArgumentValidator.string(safeArgs, "environment");
        if (singleEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, singleEnv);
        }
        String leftEnv = McpArgumentValidator.string(safeArgs, "leftEnvironment");
        if (leftEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, leftEnv);
        }
        String rightEnv = McpArgumentValidator.string(safeArgs, "rightEnvironment");
        if (rightEnv != null) {
            McpScopeEnforcer.requireEnvironmentAllowed(principal, rightEnv);
        }
        List<String> envs = McpArgumentValidator.strings(safeArgs, "environments");
        if (!envs.isEmpty()) {
            McpScopeEnforcer.intersectEnvironments(principal, envs);
        }
        String nsId = McpArgumentValidator.string(safeArgs, "namespaceId");
        if (nsId != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, nsId, singleEnv);
        }
        String leftNs = McpArgumentValidator.string(safeArgs, "leftNamespaceId");
        if (leftNs != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, leftNs, leftEnv);
        }
        String rightNs = McpArgumentValidator.string(safeArgs, "rightNamespaceId");
        if (rightNs != null) {
            McpScopeEnforcer.requireNamespaceAllowed(principal, rightNs, rightEnv);
        }
        List<String> namespaces = McpArgumentValidator.strings(safeArgs, "namespaces");
        if (!namespaces.isEmpty()) {
            McpScopeEnforcer.intersectNamespaces(principal, namespaces);
        }

        // 关键单键必填参数前置校验（避免漏参浪费配额）
        if ((McpToolRegistry.TOOL_CONNECTIONS.equals(tool) && "get".equals(action))
                || (McpToolRegistry.TOOL_TOPOLOGY.equals(tool) && "connection-impact".equals(action))) {
            if (McpArgumentValidator.string(safeArgs, "connectionId") == null) {
                throw McpException.invalidParams("参数 connectionId 必填");
            }
        }
        if (McpToolRegistry.TOOL_TOPOLOGY.equals(tool) && "app-dependencies".equals(action)) {
            if (McpArgumentValidator.string(safeArgs, "appName") == null) {
                throw McpException.invalidParams("参数 appName 必填");
            }
        }
        if (McpToolRegistry.TOOL_SEARCH.equals(tool) && "search".equals(action)) {
            if (McpArgumentValidator.keyword(safeArgs) == null) {
                throw McpException.invalidParams("参数 keyword、q 或 query 必填");
            }
        }
    }

    private Map<String, Object> recordRecoverableToolError(Object id, McpPrincipal principal,
                                                           String tool, String action,
                                                           long startedAt, long invokeStartedAt,
                                                           McpCallContext context, String argsDigest,
                                                           boolean billable, Map<String, Object> arguments,
                                                           String errorCode,
                                                           String message, List<String> validValues,
                                                           Object candidates, Map<String, Object> nextCall)
            throws JsonProcessingException {
        accessService.audit(principal, tool, action, false, errorCode + ": " + message);
        if (billable) {
            accessService.recordCall(principal, tool, false, System.currentTimeMillis() - invokeStartedAt);
        }
        audit("tools/call", tool, action, false, billable, startedAt, context, principal, argsDigest);
        if (levelEnabled(sessionLevel(principal), "warning")) {
            LOG.warn("[mcp-tool-error] key={} tool={} action={} errorCode={} message={}",
                    keyPrefix(principal), tool, action, errorCode, message);
        }
        return withProtocolFields(success(id, recoverableErrorResult(tool, action, errorCode, message,
                arguments, validValues, candidates, nextCall)), context);
    }

    private Map<String, Object> recoverableErrorResult(String tool, String action, String errorCode, String message,
                                                       Map<String, Object> arguments,
                                                       List<String> validValues, Object candidates,
                                                       Map<String, Object> nextCall)
            throws JsonProcessingException {
        Map<String, Object> suggestedCall = nextCall == null
                ? recoverableNextCall(tool, action, errorCode, message, arguments, validValues) : nextCall;
        String hint = recoverableHint(errorCode, message, validValues, suggestedCall);
        List<?> candidateList = candidates instanceof List ? (List<?>) candidates : null;
        Map<String, Object> payload = McpStructuredContentNormalizer.buildRecoverableError(
                action, errorCode, message, hint, validValues, candidateList, suggestedCall);
        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("type", "text");
        content.put("text", objectMapper.writeValueAsString(payload));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("content", Collections.singletonList(content));
        result.put("isError", Boolean.TRUE);
        // MCP 2025-06-18 contract: isError=true omits structuredContent so strict clients
        // never validate error envelopes against success outputSchema; structured error JSON
        // (including errorCode, hint, validValues, nextCall) is carried cleanly in content[0].text.
        return result;
    }

    private static Map<String, Object> recoverableNextCall(String tool, String action, String errorCode,
                                                          String message, Map<String, Object> arguments,
                                                          List<String> validValues) {
        String code = errorCode == null ? "INVALID_PARAMS" : errorCode;
        Map<String, Object> args = arguments == null ? Collections.<String, Object>emptyMap() : arguments;
        if ("FORBIDDEN".equals(code)) {
            return nextCall(McpToolRegistry.TOOL_SESSION, Map.of("action", "session"),
                    "查看当前 Key 的权限与作用域");
        }
        if ("TOOL_NOT_FOUND".equals(code)) {
            String unknownTool = tool == null ? "" : tool;
            return nextCall(McpToolRegistry.TOOL_SEARCH,
                    Map.of("action", "search", "keyword", unknownTool), "搜索授权目录中的相关对象");
        }
        if ("NOT_FOUND".equals(code) || "RESOURCE_NOT_FOUND".equals(code)) {
            String keyword = McpArgumentValidator.keyword(args);
            if (keyword == null) {
                for (String key : Arrays.asList("connectionId", "resourceKey", "serviceId", "target", "dataId", "id")) {
                    keyword = McpArgumentValidator.string(args, key);
                    if (keyword != null) {
                        break;
                    }
                }
            }
            if (keyword == null && message != null) {
                java.util.regex.Matcher uriMatcher = java.util.regex.Pattern
                        .compile("infra://[a-zA-Z0-9_-]+/([^\\s\"'：:（）()]+)")
                        .matcher(message);
                if (uriMatcher.find()) {
                    keyword = uriMatcher.group(1);
                }
            }
            String effectiveKeyword = (keyword == null || keyword.trim().isEmpty())
                    ? (tool == null ? "infra" : tool) : keyword.trim();
            return nextCall(McpToolRegistry.TOOL_SEARCH,
                    Map.of("action", "search", "keyword", effectiveKeyword), "先搜索当前授权范围内的精确对象");
        }
        if ("ACTION_UNSUPPORTED".equals(code)) {
            McpToolDefinition definition = tool == null ? null : new McpToolRegistry().find(tool);
            String suggestion = extractSuggestion(message);
            if (suggestion == null && definition != null) {
                suggestion = McpActionArguments.didYouMean(action,
                        new java.util.LinkedHashSet<String>(definition.getActions()));
            }
            if (suggestion == null) {
                return null;
            }
            Map<String, Object> suggestedArgs = new LinkedHashMap<String, Object>();
            suggestedArgs.put("action", suggestion);
            java.util.Set<String> allowed = McpActionArguments.KNOWN_ARGUMENTS.get(tool + "." + suggestion);
            if (allowed != null) {
                for (Map.Entry<String, Object> entry : args.entrySet()) {
                    if (allowed.contains(entry.getKey())) {
                        suggestedArgs.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            return nextCall(tool, suggestedArgs, "重试相近的已支持动作");
        }
        if ("INVALID_PARAMS".equals(code) || "INVALID_ARGUMENT".equals(code)) {
            String suggestion = extractSuggestion(message);
            String invalidKey = extractQuotedValue(message);
            if (suggestion == null || invalidKey == null || !args.containsKey(invalidKey)
                    || tool == null || action == null) {
                return null;
            }
            Map<String, Object> corrected = new LinkedHashMap<String, Object>(args);
            Object invalidValue = corrected.remove(invalidKey);
            corrected.put(suggestion, invalidValue);
            return nextCall(tool, corrected, "按参数名建议修正后重试");
        }
        return null;
    }

    private static Map<String, Object> nextCall(String tool, Map<String, Object> arguments, String reason) {
        Map<String, Object> call = new LinkedHashMap<String, Object>();
        call.put("tool", tool);
        call.put("arguments", arguments);
        call.put("reason", reason);
        return call;
    }

    private static String extractSuggestion(String message) {
        if (message == null) {
            return null;
        }
        String marker = "didYouMean=";
        int start = message.indexOf(marker);
        if (start < 0) {
            return null;
        }
        start += marker.length();
        int end = start;
        while (end < message.length() && Character.isLetterOrDigit(message.charAt(end))
                || end < message.length() && (message.charAt(end) == '-' || message.charAt(end) == '_')) {
            end++;
        }
        return end == start ? null : message.substring(start, end);
    }

    private static String extractQuotedValue(String message) {
        if (message == null) {
            return null;
        }
        int start = message.indexOf('"');
        int end = start < 0 ? -1 : message.indexOf('"', start + 1);
        return end <= start + 1 ? null : message.substring(start + 1, end);
    }

    private static String recoverableHint(String errorCode, String message, List<String> validValues,
                                          Map<String, Object> nextCall) {
        if ("FORBIDDEN".equals(errorCode)) {
            return "调用 infra_session.session 查看 Key 权限与作用域，再使用具备对应权限的 Key 或收窄筛选范围";
        }
        if ("NOT_FOUND".equals(errorCode) || "RESOURCE_NOT_FOUND".equals(errorCode)) {
            return "先在当前授权范围内搜索可见对象，并使用返回的精确 ID 重试";
        }
        if ("TOOL_NOT_FOUND".equals(errorCode)) {
            return "核对工具名称，或先搜索当前授权范围内的相关对象";
        }
        if ("ACTION_UNSUPPORTED".equals(errorCode)) {
            return nextCall == null
                    ? "从 validValues 选择支持的动作后重试"
                    : "按 nextCall 中建议的动作重试";
        }
        return validValues == null || validValues.isEmpty()
                ? "根据 message 检查参数名称、类型与必填项后重试"
                : "从 validValues 选择合法值并修正参数后重试";
    }

    private static boolean isRecoverableToolException(McpException ex) {
        if (ex == null) {
            return false;
        }
        int code = ex.getCode();
        // -32003 (FORBIDDEN) stays on JSON-RPC error channel for fail-closed authz/whitelist contract,
        // enriched with error.data.{errorCode, hint, nextCall} in failure(id, ex).
        return code == -32602 || code == -32002;
    }

    private static String extractErrorCode(McpException ex) {
        if (ex.getData() != null && ex.getData().get("errorCode") != null) {
            return String.valueOf(ex.getData().get("errorCode"));
        }
        String msg = ex.getMessage() == null ? "" : ex.getMessage();
        int colon = msg.indexOf(':');
        if (colon > 0 && colon <= 40) {
            String prefix = msg.substring(0, colon).trim();
            if (prefix.matches("[A-Z0-9_]+")) {
                return "RESOURCE_NOT_FOUND".equals(prefix) ? "NOT_FOUND" : prefix;
            }
        }
        if (ex.getCode() == -32002) {
            return "NOT_FOUND";
        }
        if (ex.getCode() == -32003) {
            return "FORBIDDEN";
        }
        return "INVALID_PARAMS";
    }

    @SuppressWarnings("unchecked")
    private static List<String> extractStringList(Map<String, Object> data, String key) {
        if (data == null || !(data.get(key) instanceof List)) {
            return null;
        }
        List<String> out = new ArrayList<String>();
        for (Object item : (List<?>) data.get(key)) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static Map<String, Object> buildAsyncReceiptEnvelope(String action, String label,
                                                                 String taskId, long ceilingMs) {
        Map<String, Object> nextCallArgs = new LinkedHashMap<String, Object>();
        nextCallArgs.put("action", "get");
        nextCallArgs.put("taskId", taskId);
        Map<String, Object> nextCall = new LinkedHashMap<String, Object>();
        nextCall.put("tool", McpToolRegistry.TOOL_TASKS);
        nextCall.put("arguments", nextCallArgs);

        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("taskId", taskId);
        data.put("status", "RUNNING");
        data.put("label", label);
        data.put("hardCeilingMs", Long.valueOf(ceilingMs));
        data.put("retryAfterMs", Long.valueOf(1000L));
        data.put("nextCall", nextCall);

        Map<String, Object> meta = new LinkedHashMap<String, Object>();
        meta.put("nextHint", "Task promoted to background. Poll via infra_tasks(action=get, taskId="
                + taskId + ") or cancel via infra_tasks(action=cancel, taskId=" + taskId + ").");
        return McpStructuredContentNormalizer.wrapSuccess(action, data, meta, true);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> contentResult(String action, Object rawData,
                                              McpToolDefinition definition, McpPrincipal principal,
                                              McpCallContext context)
            throws JsonProcessingException {
        Map<String, Object> envelope;
        if (rawData instanceof Map && isAlreadyEnvelope((Map<String, Object>) rawData)) {
            envelope = McpStructuredContentNormalizer.stripNullsMap((Map<?, ?>) rawData);
        } else {
            Map<String, Object> meta = new LinkedHashMap<String, Object>();
            if (principal != null) {
                meta.put("scopeSummary", McpScopeEnforcer.scopeSummary(principal));
            }
            envelope = McpStructuredContentNormalizer.wrapSuccess(action, rawData, meta);
        }
        Map<String, Object> guarded = McpPayloadGuard.guard(envelope, McpPayloadGuard.DEFAULT_MAX_SYNC_BYTES);
        if (definition != null && definition.getOutputSchema() != null) {
            registry.validateOutput(definition.getName(), guarded);
        }
        boolean hasStructuredContent = definition != null && definition.getOutputSchema() != null;
        String text = context != null && context.isCompactText() && hasStructuredContent
                ? "[ok] " + definition.getName() + "." + (action == null ? "" : action)
                        + " (summary in structuredContent)"
                : objectMapper.writeValueAsString(guarded);
        Map<String, Object> content = new LinkedHashMap<String, Object>();
        content.put("type", "text");
        content.put("text", text);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("content", Collections.singletonList(content));
        result.put("isError", Boolean.FALSE);
        if (hasStructuredContent) {
            result.put("structuredContent", guarded);
        }
        return result;
    }

    private static boolean isAlreadyEnvelope(Map<String, Object> map) {
        return map.containsKey("action") && map.containsKey("ok")
                && map.get("data") instanceof Map
                && Boolean.TRUE.equals(map.get("ok"));
    }

    // ───────────────────────── resources / prompts ─────────────────────────

    /**
     * {@code resources/list} 按 allowedTools 收窄（2026-11-22 波14 W-J1b）。
     *
     * <p>资源与工具是同一份数据的两个协议面——{@code resources/read} 的工具门
     * （{@link McpResourceReader#read}）已按白名单拒绝，但列表层若回全量
     * {@link McpResourceRegistry#list()}，客户端仍会看到自己读不动的资源、
     * 然后逐个撞 -32003。与 {@code tools/list} 的 {@link #visibleTools} 同一条
     * 判例（「签发的范围 = 执行的边界」，列表层不展示调不动的条目）。
     * 条目 → 工具的归属判定复用 {@link McpResourceReader#toolForUri}（唯一映射，
     * 不在本类复制第二份）；白名单未圈（空清单 = 不限制）时全量返回；
     * 全部圈外时返回空列表（协议合法形态，不是错误）。
     */
    private static List<Map<String, Object>> visibleResources(McpPrincipal principal) {
        List<Map<String, Object>> visible = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : McpResourceRegistry.list()) {
            if (resourceFaceVisible(principal, String.valueOf(row.get("uri")))) {
                visible.add(row);
            }
        }
        return visible;
    }

    /**
     * {@code resources/templates/list} 同款收窄：模板的 URI scheme 决定归属工具——
     * {@code toolForUri} 按前缀匹配，天然认得 RFC 6570 模板形态
     * （{@code infra://connections/{connectionId}} → infra_connections、
     * {@code infra://configs/{namespaceId}/{dataId}{?group}} → infra_configs）。
     */
    private static List<Map<String, Object>> visibleTemplates(McpPrincipal principal) {
        List<Map<String, Object>> visible = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : McpResourceRegistry.templates()) {
            if (resourceFaceVisible(principal, String.valueOf(row.get("uriTemplate")))) {
                visible.add(row);
            }
        }
        return visible;
    }

    /**
     * 单条资源/模板条目对当前 key 是否可见：白名单未圈 = 全可见；圈了则按
     * {@code toolForUri} 的工具归属判定。映射缺席（null 工具）的条目不因白名单被
     * 隐藏——与 {@code resources/read} 的工具门同判（{@code tool == null} 不拦），
     * 两层对同一个 URI 的可见性必须同答案，否则列表藏了能读的、或列了读不动的。
     */
    private static boolean resourceFaceVisible(McpPrincipal principal, String uri) {
        if (principal == null || principal.getAllowedTools().isEmpty()) {
            return true;
        }
        String tool = McpResourceReader.toolForUri(uri);
        return tool == null || principal.allowsTool(tool);
    }

    /**
     * 2 秒预算的受管执行：MCP 面所有可能触达数据面的调用统一走这里。
     * 超时/中断立即取消 Future 并抛可行动 McpException；底层调用被中断后
     * 可能仍占线程，但 daemon + 固定池保证不会无限堆积。
     */
    /**
     * 两段式预算执行（2026-11-23 v3.3，用户明令）。
     *
     * <ol>
     *   <li><b>软预算 {@link #TOOL_BUDGET_MS}</b>：2s 内返回结果或「已转异步」回执。
     *       未超时不阻塞调用方；</li>
     *   <li><b>硬上限 {@link #HARD_CEILING_MS}</b>：软预算超时后不再掐死（会误杀真实长任务，
     *       也让调用方拿不到任何线索），而是**转异步续传**——后台继续跑，同时挂一个
     *       3 分钟截止计时器，到点强制 cancel(true) 并中断阻塞 IO，避免长时间占用
     *       生产中间件连接。回执带 taskId 供客户端轮询。</li>
     *   <li><b>客户端取消</b>：任何时刻收到 {@code notifications/cancelled} 都立即
     *       cancel(true)（见 {@link McpInFlightRegistry}）。</li>
     * </ol>
     */
    private static void populateActorContext(McpCallContext context, McpPrincipal principal) {
        if (context == null || principal == null) {
            return;
        }
        context.setActorKeyId(principal.getKeyId());
        context.setActorKeyName(principal.getName());
    }

    /** 解析调用方任务属主标识（store key 取 keyId，yml bootstrap key 取 config:<name>，永不碰撞）。 */
    static String ownerKeyIdOf(McpPrincipal principal) {
        if (principal == null) {
            return null;
        }
        if (principal.getKeyId() != null && !principal.getKeyId().trim().isEmpty()) {
            return principal.getKeyId().trim();
        }
        if (principal.getName() != null && !principal.getName().trim().isEmpty()) {
            return "config:" + principal.getName().trim();
        }
        return null;
    }

    /**
     * 懒创建异步任务状态槽：2s 同步预算内完成时绝不向 McpTaskStore / Redis 落盘也不常驻大对象；
     * 仅在真正超过 2s 软预算（TimeoutException）时才原子升级为持久化 Task，彻底消除竞态。
     * 同时实现 {@link McpTaskStore.ProgressSink}，承接工作线程的实时进度、断点游标与跨实例取消检测。
     */
    private static final class AsyncTaskSlot implements McpTaskStore.ProgressSink {
        private final McpTaskStore store;
        private McpTaskStore.Task task;
        private boolean completed;
        private boolean succeeded;
        private Object value;
        private boolean failed;
        private int failCode;
        private String failMessage;
        private String failReasonCode;
        private long failRetryAfterMs;
        private boolean cancelled;
        private String cancelMessage;
        private boolean hasProgress;
        private String progressPhase;
        private long progressProcessed;
        private long progressTotal;
        private String progressCursor;
        private Object progressPartial;

        AsyncTaskSlot(McpTaskStore store) {
            this.store = store;
        }

        @Override
        public synchronized void onProgress(String phase, long processed, long total,
                                            String resumeCursor, Object partialResult) {
            if (completed) {
                return;
            }
            if (task != null) {
                store.updateProgress(task, phase, processed, total, resumeCursor, partialResult);
            } else {
                this.hasProgress = true;
                if (phase != null) {
                    this.progressPhase = phase;
                }
                this.progressProcessed = processed;
                this.progressTotal = total;
                if (resumeCursor != null) {
                    this.progressCursor = resumeCursor;
                }
                if (partialResult != null) {
                    this.progressPartial = partialResult;
                }
            }
        }

        @Override
        public boolean isCancelRequested() {
            McpTaskStore.Task currentTask;
            synchronized (this) {
                if (cancelled) {
                    return true;
                }
                currentTask = this.task;
            }
            if (currentTask != null) {
                if (currentTask.cancelRequested || currentTask.status == McpTaskStore.Status.CANCELLED) {
                    return true;
                }
                return store != null && store.isCancelFlagged(currentTask.taskId);
            }
            return false;
        }

        synchronized McpTaskStore.Task promote(McpTaskStore taskStore, String label, String ownerKeyId) {
            if (task != null) {
                return task;
            }
            task = taskStore.create(label, ownerKeyId);
            if (hasProgress) {
                taskStore.updateProgress(task, progressPhase, progressProcessed,
                        progressTotal, progressCursor, progressPartial);
                progressPartial = null;
            }
            if (completed) {
                if (succeeded) {
                    taskStore.succeed(task, value);
                } else if (cancelled) {
                    taskStore.cancel(task, cancelMessage);
                } else if (failed) {
                    taskStore.fail(task, failCode, failMessage, failReasonCode, failRetryAfterMs);
                }
                value = null;
            }
            return task;
        }

        synchronized void onSucceed(McpTaskStore taskStore, Object resultValue) {
            if (completed) {
                return;
            }
            completed = true;
            succeeded = true;
            if (task != null) {
                taskStore.succeed(task, resultValue);
            } else {
                this.value = resultValue;
            }
        }

        synchronized void onFail(McpTaskStore taskStore, int code, String message,
                                 String reasonCode, long retryAfterMs) {
            if (completed) {
                return;
            }
            completed = true;
            failed = true;
            failCode = code;
            failMessage = message;
            failReasonCode = reasonCode;
            failRetryAfterMs = retryAfterMs;
            if (task != null) {
                taskStore.fail(task, code, message, reasonCode, retryAfterMs);
            }
        }

        synchronized void onCancel(McpTaskStore taskStore, String message) {
            if (completed) {
                return;
            }
            completed = true;
            cancelled = true;
            cancelMessage = message;
            if (task != null) {
                taskStore.cancel(task, message);
            }
        }

        synchronized void clearSyncResult() {
            this.value = null;
            this.progressPartial = null;
        }
    }

    private <T> T withBudget(String label, java.util.concurrent.Callable<T> task) {
        return withBudget(label, task, null, null, null);
    }

    private <T> T withBudget(String label, java.util.concurrent.Callable<T> task,
                             String requestId) {
        return withBudget(label, task, requestId, null, null);
    }

    private <T> T withBudget(String label, java.util.concurrent.Callable<T> task,
                             String requestId, McpPrincipal principal, McpCallContext context) {
        return withBudget(null, null, label, task, requestId, principal, context);
    }

    private long resolveSoftBudgetMs(String tool, String action) {
        long override = softBudgetOverrideMs;
        if (override > 0L) {
            return override;
        }
        if (action != null && HEAVY_ACTIONS.contains(action)) {
            return HEAVY_BUDGET_MS;
        }
        return STANDARD_BUDGET_MS;
    }

    private static boolean isLightweightTool(String tool) {
        return tool != null && LIGHTWEIGHT_TOOLS.contains(tool);
    }

    private <T> T withBudget(String tool, String action, String label, java.util.concurrent.Callable<T> task,
                             String requestId, McpPrincipal principal, McpCallContext context) {
        final Long batchDeadline = BATCH_DEADLINE_MS.get();
        if (batchDeadline != null && System.currentTimeMillis() >= batchDeadline.longValue()) {
            Map<String, Object> budgetData = new LinkedHashMap<String, Object>();
            budgetData.put("reasonCode", "BATCH_BUDGET_EXCEEDED");
            budgetData.put("batchBudgetMs", Long.valueOf(batchBudgetMs));
            throw new McpException(-32603,
                    "BATCH_BUDGET_EXCEEDED: 批量请求共享预算（" + batchBudgetMs
                            + "ms）已耗尽，本项未执行；请拆分批次或稍后重试", budgetData);
        }
        final String ownerKeyId = ownerKeyIdOf(principal);
        final String compositeCancelKey = McpInFlightRegistry.compositeKey(ownerKeyId, requestId);
        final McpInFlightRegistry.Entry entry = inFlight.register(ownerKeyId, requestId);
        final AsyncTaskSlot slot = new AsyncTaskSlot(tasks);
        final long effectiveCeilingMs = Math.min(Math.max(hardCeilingMs, 1L),
                InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS);
        final InfrastructureCancelContext.CancelToken cancelToken =
                InfrastructureCancelContext.create(compositeCancelKey, effectiveCeilingMs);
        final String httpRequestId = context == null ? null : context.getRequestId();
        final AtomicReference<String> promotedTaskId = new AtomicReference<String>();
        final AtomicReference<ScheduledFuture<?>> ceilingRef = new AtomicReference<ScheduledFuture<?>>();
        final AtomicReference<ScheduledFuture<?>> remoteCancelRef = new AtomicReference<ScheduledFuture<?>>();
        final boolean countsAgainstHeavyLimit = !isLightweightTool(tool);
        final TaskPermits taskPermits = TaskPermits.acquire(countsAgainstHeavyLimit);

        InfrastructureCancelContext.registerToken(cancelToken);
        if (httpRequestId != null && !httpRequestId.equals(compositeCancelKey)) {
            InfrastructureCancelContext.registerAlias(httpRequestId, cancelToken);
        }

        if (taskPermits == null) {
            inFlight.release(entry);
            InfrastructureCancelContext.unregisterToken(cancelToken);
            if (httpRequestId != null && !httpRequestId.equals(compositeCancelKey)) {
                InfrastructureCancelContext.unregisterAlias(httpRequestId, cancelToken);
            }
            throw McpException.rateLimited("MCP_SERVER_BUSY",
                    "SERVER_BUSY: " + label + " MCP 工具并发读已达上限（总量 "
                            + MAX_TOTAL_INFLIGHT_TOOL_TASKS + "，重型数据面 " + MAX_INFLIGHT_TOOL_TASKS
                            + "），本次未执行；请 " + (DATA_STORE_RETRY_AFTER_MS / 1000L) + " 秒后重试。", 5);
        }

        entry.onCancel(() -> {
            slot.onCancel(tasks, "客户端已取消");
            cancelToken.cancel("mcp-client-cancelled");
            if (taskPermits.cancelBeforeStart()) {
                InfrastructureCancelContext.unregisterToken(cancelToken);
                if (httpRequestId != null && !httpRequestId.equals(compositeCancelKey)) {
                    InfrastructureCancelContext.unregisterAlias(httpRequestId, cancelToken);
                }
                inFlight.release(entry);
            }
        });

        Future<T> future;
        try {
            future = TOOL_EXECUTOR.submit(() -> {
                if (!taskPermits.markRunning()) {
                    throw new java.util.concurrent.CancellationException("MCP task cancelled before start");
                }
                McpCallContext previousCallContext = McpCallContext.enter(context);
                McpTaskStore.ProgressSink previousSink = McpTaskStore.enterActive(slot);
                try (InfrastructureCancelContext.Scope cancelScope =
                             InfrastructureCancelContext.enter(cancelToken)) {
                    if (entry.isCancelled() || cancelToken.isCancelled()
                            || Thread.currentThread().isInterrupted()) {
                        slot.onCancel(tasks, "客户端已取消");
                        throw McpException.cancelled(label);
                    }
                    try {
                        T value = task.call();
                        if (entry.isCancelled() || cancelToken.isCancelled() || slot.isCancelRequested()) {
                            slot.onCancel(tasks, "客户端已取消");
                            throw McpException.cancelled(label);
                        }
                        slot.onSucceed(tasks, value);
                        return value;
                    } catch (RuntimeException failure) {
                        if (entry.isCancelled() || cancelToken.isCancelled()
                                || slot.isCancelRequested()
                                || failure instanceof java.util.concurrent.CancellationException) {
                            slot.onCancel(tasks, "客户端已取消");
                            throw failure;
                        }
                        if (isDataStoreFailure(failure)) {
                            slot.onFail(tasks, -32603, dataStoreTaskMessage(label),
                                    "DATA_STORE_UNAVAILABLE", DATA_STORE_RETRY_AFTER_MS);
                        } else {
                            slot.onFail(tasks, -32603, safeBizLabel(failure.getMessage()),
                                    "TOOL_FAILED", 0L);
                        }
                        throw failure;
                    }
                } finally {
                    McpTaskStore.restoreActive(previousSink);
                    McpCallContext.restore(previousCallContext);
                    ScheduledFuture<?> scheduled = ceilingRef.getAndSet(null);
                    if (scheduled != null) {
                        scheduled.cancel(false);
                    }
                    ScheduledFuture<?> watcher = remoteCancelRef.getAndSet(null);
                    if (watcher != null) {
                        watcher.cancel(false);
                    }
                    String taskId = promotedTaskId.get();
                    if (taskId != null) {
                        activeTaskCancels.remove(taskId);
                        InfrastructureCancelContext.unregisterAlias(taskId, cancelToken);
                    }
                    InfrastructureCancelContext.unregisterToken(cancelToken);
                    if (httpRequestId != null && !httpRequestId.equals(compositeCancelKey)) {
                        InfrastructureCancelContext.unregisterAlias(httpRequestId, cancelToken);
                    }
                    inFlight.release(entry);
                    taskPermits.finish();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            inFlight.release(entry);
            taskPermits.cancelBeforeStart();
            InfrastructureCancelContext.unregisterToken(cancelToken);
            if (httpRequestId != null && !httpRequestId.equals(compositeCancelKey)) {
                InfrastructureCancelContext.unregisterAlias(httpRequestId, cancelToken);
            }
            throw McpException.internal("执行器不可用（正在停机）：" + label);
        }
        entry.attach(future);
        long tierBudgetMs = resolveSoftBudgetMs(tool, action);
        long waitBudgetMs = batchDeadline == null
                ? tierBudgetMs
                : Math.max(1L, Math.min(tierBudgetMs, batchDeadline.longValue() - System.currentTimeMillis()));
        try {
            T value = future.get(waitBudgetMs, TimeUnit.MILLISECONDS);
            slot.clearSyncResult();
            inFlight.release(entry);
            return value;
        } catch (TimeoutException softBudgetExceeded) {
            // 仅在真正超过 2s 软预算时懒创建并持久化异步任务（快速调用零 Redis/堆留存）
            final McpTaskStore.Task asyncTask = slot.promote(tasks, label, ownerKeyId);
            promotedTaskId.set(asyncTask.taskId);
            InfrastructureCancelContext.registerAlias(asyncTask.taskId, cancelToken);
            final Future<T> taskFuture = future;
            final Runnable cancelAction = new Runnable() {
                @Override
                public void run() {
                    String remoteReason = tasks.readCancelFlag(asyncTask.taskId);
                    slot.onCancel(tasks, remoteReason == null ? "客户端已取消" : remoteReason);
                    cancelToken.cancel("mcp-tasks-cancel");
                    entry.markCancelled();
                    taskFuture.cancel(true);
                    ScheduledFuture<?> sf = ceilingRef.getAndSet(null);
                    if (sf != null) {
                        sf.cancel(false);
                    }
                    ScheduledFuture<?> wf = remoteCancelRef.getAndSet(null);
                    if (wf != null) {
                        wf.cancel(false);
                    }
                }
            };
            activeTaskCancels.put(asyncTask.taskId, cancelAction);
            if (future.isDone()) {
                activeTaskCancels.remove(asyncTask.taskId);
                InfrastructureCancelContext.unregisterAlias(asyncTask.taskId, cancelToken);
            } else {
                armHardCeiling(label, entry, future, slot, asyncTask, cancelToken, ceilingRef);
                armRemoteCancelWatcher(asyncTask, future, cancelAction, remoteCancelRef);
            }
            throw McpException.asyncAccepted(label, asyncTask.taskId, HARD_CEILING_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            cancelToken.cancel("server-interrupted");
            entry.markCancelled();
            slot.onCancel(tasks, "服务端处理被中断");
            future.cancel(true);
            taskPermits.cancelBeforeStart();
            inFlight.release(entry);
            throw McpException.cancelled(label);
        } catch (java.util.concurrent.CancellationException cancelled) {
            cancelToken.cancel("mcp-client-cancelled");
            inFlight.release(entry);
            slot.onCancel(tasks, "客户端已取消");
            throw McpException.cancelled(label);
        } catch (ExecutionException execution) {
            slot.clearSyncResult();
            inFlight.release(entry);
            Throwable cause = execution.getCause();
            if (entry.isCancelled() || cancelToken.isCancelled()
                    || cause instanceof java.util.concurrent.CancellationException) {
                slot.onCancel(tasks, "客户端已取消");
                throw McpException.cancelled(label);
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new RuntimeException(cause);
        }
    }

    /** 跨实例取消监听：当共享缓存存在取消标志时，立刻触发本地取消并中断远端工作线程。 */
    private <T> void armRemoteCancelWatcher(final McpTaskStore.Task asyncTask,
                                            final Future<T> future,
                                            final Runnable cancelAction,
                                            final AtomicReference<ScheduledFuture<?>> watcherRef) {
        if (!tasks.hasSharedCache() || asyncTask == null) {
            return;
        }
        ScheduledFuture<?> watcher = CEILING_SCHEDULER.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                if (future.isDone()) {
                    ScheduledFuture<?> self = watcherRef.getAndSet(null);
                    if (self != null) {
                        self.cancel(false);
                    }
                    return;
                }
                if (tasks.readCancelFlag(asyncTask.taskId) != null) {
                    activeTaskCancels.remove(asyncTask.taskId);
                    cancelAction.run();
                }
            }
        }, REMOTE_CANCEL_POLL_MS, REMOTE_CANCEL_POLL_MS, TimeUnit.MILLISECONDS);
        watcherRef.set(watcher);
        if (future.isDone()) {
            ScheduledFuture<?> existing = watcherRef.getAndSet(null);
            if (existing != null) {
                existing.cancel(false);
            }
        }
    }

    /** 挂 3 分钟硬截止（共享守护 ScheduledExecutorService，任务结束立即 cancel 定时器）。 */
    private <T> void armHardCeiling(String label, McpInFlightRegistry.Entry entry, Future<T> future,
                                     AsyncTaskSlot slot, McpTaskStore.Task asyncTask,
                                     InfrastructureCancelContext.CancelToken cancelToken,
                                     AtomicReference<ScheduledFuture<?>> ceilingRef) {
        final long timeout = hardCeilingMs;
        ScheduledFuture<?> scheduled = CEILING_SCHEDULER.schedule(new Runnable() {
            @Override
            public void run() {
                if (!future.isDone()) {
                    LOG.warn("[mcp-hard-ceiling] label={} requestId={} taskId={} 超过 {}ms 仍未完成，强制取消并中断",
                            label, entry.requestId(), asyncTask.taskId, Long.valueOf(timeout));
                    // 先按硬顶原因落终态，再取消 CancelToken（触发 JDBC/HTTP 取消）并中断线程
                    String ceilingMsg = "超过 " + timeout + "ms 硬上限，服务端已强制中断"
                            + "（避免长时间占用生产中间件连接）";
                    slot.onCancel(tasks, ceilingMsg);
                    tasks.cancel(asyncTask, ceilingMsg);
                    cancelToken.cancel("mcp-hard-ceiling");
                    entry.markCancelled();
                    future.cancel(true);
                    activeTaskCancels.remove(asyncTask.taskId);
                }
                inFlight.release(entry);
            }
        }, Math.max(timeout, 1L), TimeUnit.MILLISECONDS);
        ceilingRef.set(scheduled);
        if (future.isDone()) {
            ScheduledFuture<?> existing = ceilingRef.getAndSet(null);
            if (existing != null) {
                existing.cancel(false);
            }
        }
    }

    /** 从 notifications/cancelled 的 params 里取被取消的 requestId（JSON-RPC 允许数字或字符串）。 */
    /** 从 params 取字符串字段（缺省/非文本 → null）。 */
    private static String text(JsonNode params, String field) {
        if (params == null || !params.hasNonNull(field) || !params.get(field).isTextual()) {
            return null;
        }
        return params.get(field).asText();
    }

    private static String notificationRequestId(JsonNode params) {
        if (params == null || !params.hasNonNull("requestId")) {
            return null;
        }
        JsonNode idNode = params.get("requestId");
        return idNode.isTextual() ? idNode.asText() : idNode.toString();
    }

    private static String notificationReason(JsonNode params) {
        if (params == null || !params.hasNonNull("reason")) {
            return null;
        }
        String reason = params.get("reason").asText();
        return reason == null ? null : reason.replace((char) 10, (char) 32);
    }

    private Map<String, Object> resourceRead(Object id, JsonNode params, String authorizationHeader,
                                             McpCallContext context, long startedAt, String requestId) {
        // resources/read 与 tools/call 同为计费口径（§8.2）：先预占配额，再读。
        // 顺序不能反：先读后计费时，被配额拒掉的请求已经读完了数据。
        McpPrincipal principal = accessService.authorizeCall(authorizationHeader);
        populateActorContext(context, principal);
        if (resourceReader == null) {
            throw McpException.forbidden("资源面未装配（McpResourceReader 缺失）");
        }
        if (params == null || !params.hasNonNull("uri")) {
            throw McpException.invalidParams("uri 缺失（形如 infra://connections）");
        }
        String uri = params.get("uri").asText();
        long readStartedAt = System.currentTimeMillis();
        Map<String, Object> result;
        try {
            // 取消键同 tools/call：协议层 requestId = JSON-RPC id，不是传输层 UUID。
            String cancelRequestId = id == null ? requestId : String.valueOf(id);
            result = withBudget("resources/read " + uri, () -> resourceReader.read(principal, uri),
                    cancelRequestId, principal, context);
        } catch (McpException ex) {
            accessService.recordCall(principal, "resources/read", false,
                    System.currentTimeMillis() - readStartedAt);
            audit("resources/read", uri, false, true, startedAt, context, principal);
            // R26：拒绝 warning 收敛在 logDenied（与 tools/call 同一出口，不漏不重）
            logDenied(ex, principal, "resources/read", context);
            return withProtocolFields(failure(id, ex), context);
        }
        accessService.recordCall(principal, "resources/read", true,
                System.currentTimeMillis() - readStartedAt);
        audit("resources/read", uri, true, true, startedAt, context, principal);
        if (auditRecorder != null) {
            auditRecorder.logCall(principal.getName(), "resources/read", uri, view(context),
                    System.currentTimeMillis() - startedAt);
        }
        return withProtocolFields(success(id, result), context);
    }

    private Map<String, Object> promptGet(JsonNode params) {
        if (params == null || !params.hasNonNull("name")) {
            throw McpException.invalidParams("name 缺失（可用提示词：" + McpPromptRegistry.names() + "）");
        }
        String name = params.get("name").asText();
        Map<String, Object> arguments = params.has("arguments") && params.get("arguments").isObject()
                ? objectMapper.convertValue(params.get("arguments"),
                        new TypeReference<Map<String, Object>>() { })
                : new LinkedHashMap<String, Object>();
        Map<String, Object> result = McpPromptRegistry.get(name, arguments);
        if (result == null) {
            throw McpException.promptNotFound(name + "（可用：" + McpPromptRegistry.names() + "）");
        }
        return result;
    }

    /**
     * {@code completion/complete}：提示词/资源/工具参数补全（补全是**尽力而为**语义，
     * 任何认不出的形状都返回空候选数组，绝不报错——客户端把补全失败当错误处理
     * 比没有补全更糟）。
     *
     * <p>2026-11-19 P1 新增第三类：工具参数补全。ref 名以 {@code tool/} 或具名工具开头
     * （形如 {@code tool/infra_connections.list}，分隔符 {@code .} 或 {@code /} 均可）时：
     * <ul>
     * <li>只给到工具名 → 该工具的 action 清单；</li>
     * <li>给了 tool.action 但没给参数名 → 该动作的**参数名**候选（与 invoker 校验白名单
     *     同一份常量，见 {@link McpToolInvoker#completionArgumentNames}——补全绝不建议
     *     一个会被 -32602 拒掉的参数）；</li>
     * <li>给了参数名 → 枚举参数（sortBy/sortOrder/matchMode/productTypes/resourceTypes/
     *     structureStatuses）给合法值；{@code infra_configs.*} 的 namespaceId 类参数
     *     在配置中心可用时回真实命名空间（不可用如实为空）；运行时数据（keyword、连接 id）
     *     依旧不猜——客户端能用 tools/call 自己取。</li>
     * </ul>
     * 候选统一截断到 {@link #COMPLETION_LIMIT} 条（{@code total} 报全量数、
     * {@code hasMore} 如实置位），防止一次补全把整张枚举/命名空间清单倒给客户端。
     */
    private Map<String, Object> complete(JsonNode params, McpPrincipal principal) {
        JsonNode ref = params == null ? null : params.get("ref");
        String type = ref != null && ref.hasNonNull("type") ? ref.get("type").asText() : null;
        JsonNode argumentNode = params == null ? null : params.get("argument");
        String prefix = argumentNode != null && argumentNode.hasNonNull("value")
                ? argumentNode.get("value").asText().trim() : "";
        List<String> candidates = new ArrayList<String>();
        List<String> toolCandidates = toolCompletionCandidates(ref, argumentNode, principal);
        if (toolCandidates != null) {
            candidates.addAll(toolCandidates);
        } else if ("ref/prompt".equals(type)) {
            candidates.addAll(McpPromptRegistry.names());
        } else if ("ref/resource".equals(type)) {
            candidates.add(McpResourceRegistry.CONNECTIONS);
            candidates.add(McpResourceRegistry.RESOURCES);
            candidates.add(McpResourceRegistry.PLATFORM_LINKS);
        }
        if (!prefix.isEmpty()) {
            String lowerPrefix = prefix.toLowerCase(java.util.Locale.ROOT);
            List<String> filtered = new ArrayList<String>();
            for (String item : candidates) {
                if (item != null && item.toLowerCase(java.util.Locale.ROOT).startsWith(lowerPrefix)) {
                    filtered.add(item);
                }
            }
            candidates = filtered;
        }
        boolean hasMore = candidates.size() > COMPLETION_LIMIT;
        Map<String, Object> completion = new LinkedHashMap<String, Object>();
        completion.put("values", hasMore
                ? new ArrayList<String>(candidates.subList(0, COMPLETION_LIMIT)) : candidates);
        completion.put("total", Integer.valueOf(candidates.size()));
        completion.put("hasMore", Boolean.valueOf(hasMore));
        if (levelEnabled(sessionLevel(principal), "debug")) {
            // 2026-11-19 R26：补全是「尽力而为」语义（认不出就静默回空），
            // debug 里留一条候选数线索，否则「为什么补全是空的」无从查起
            LOG.debug("[mcp] completion/complete key={} candidates={}",
                    keyPrefix(principal), Integer.valueOf(candidates.size()));
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("completion", completion);
        return result;
    }

    /** 补全候选上限：与统一搜索 limit 同量级；枚举/命名空间清单再大也不铺满客户端。 */
    private static final int COMPLETION_LIMIT = 20;

    /**
     * 工具参数补全的候选（P1）。返回 null 表示 ref 不是工具约定（走原有提示词/资源两支）；
     * 返回空列表表示「是工具约定但认不出/无候选」——尽力而为语义，空而非报错。
     *
     * <p>ref 名同时看 {@code name} 与 {@code uri} 字段：工具约定是我们自己的扩展
     * （MCP 标准只有 ref/prompt 与 ref/resource），客户端放在哪个字段不该影响行为。
     */
    private List<String> toolCompletionCandidates(JsonNode ref, JsonNode argument,
                                                  McpPrincipal principal) {
        if (ref == null) {
            return null;
        }
        String rawName = ref.hasNonNull("name") ? ref.get("name").asText()
                : (ref.hasNonNull("uri") ? ref.get("uri").asText() : null);
        if (rawName == null || rawName.isEmpty()) {
            return null;
        }
        // 剥掉可选的 "tool/" 前缀；剩下「工具名[.动作名]」按具名工具匹配
        String name = rawName.startsWith("tool/") ? rawName.substring("tool/".length()) : rawName;
        String tool = null;
        String rest = null;
        for (McpToolDefinition definition : registry.listDefinitions()) {
            String candidate = definition.getName();
            if (name.equals(candidate)) {
                tool = candidate;
                rest = "";
                break;
            }
            for (String separator : new String[] {".", "/"}) {
                if (name.startsWith(candidate + separator)) {
                    tool = candidate;
                    rest = name.substring(candidate.length() + separator.length());
                    break;
                }
            }
            if (tool != null) {
                break;
            }
        }
        if (tool == null) {
            // 既不是 tool/ 前缀、也不是具名工具开头：不是工具约定，交回原两支判断
            return rawName.startsWith("tool/") ? new ArrayList<String>() : null;
        }
        McpToolDefinition definition = registry.find(tool);
        if (definition == null) {
            return new ArrayList<String>();
        }
        if (definition.isAdminOnly() && !McpToolRegistry.visibleTo(definition, principal)) {
            return new ArrayList<String>();
        }
        String action = rest == null || rest.isEmpty() ? null : rest;
        if (action == null) {
            return new ArrayList<String>(definition.getActions());
        }
        if (!definition.getActions().contains(action)) {
            return new ArrayList<String>();
        }
        String argumentName = argument != null && argument.hasNonNull("name")
                ? argument.get("name").asText() : null;
        if (argumentName == null || argumentName.isEmpty()) {
            return McpToolInvoker.completionArgumentNames(tool, action);
        }
        List<String> enumValues = McpToolInvoker.completionEnumValues(tool, action, argumentName);
        if (!enumValues.isEmpty()) {
            return enumValues;
        }
        if ((McpToolRegistry.TOOL_CONFIGS.equals(tool) || McpToolRegistry.TOOL_CONFIG_WRITE.equals(tool))
                && Arrays.asList("namespaceId", "leftNamespaceId", "rightNamespaceId")
                        .contains(argumentName)) {
            return dispatcher instanceof McpToolInvoker
                    ? ((McpToolInvoker) dispatcher).completionNamespaceIds(principal)
                    : new ArrayList<String>();
        }
        return new ArrayList<String>();
    }

    // ───────────────────────── logging ─────────────────────────

    /**
     * {@code logging/setLevel} 的合法级别（2026-11-19 R20）。
     *
     * <p>为什么收窄到四级而不是 MCP 规范的七级（debug/info/warning/error/critical/
     * alert/emergency）：后三级本服务没有任何会区分对待的输出点，声明了就等于承诺
     * 「设成 critical 有不同行为」——那是假承诺。客户端设了后三级时按非法值报
     * {@code -32602}（消息里列出合法值），比静默接受一个没有语义的值诚实。
     */
    /** RFC 5424 全 8 级日志枚举（MCP 2025-06-18 规范完整支持）。 */
    private static final Set<String> LOG_LEVELS = new LinkedHashSet<String>(Arrays.asList(
            "debug", "info", "notice", "warning", "error", "critical", "alert", "emergency"));

    static final String BOOTSTRAP_LEVEL_BUCKET = "__bootstrap";
    static final String DEFAULT_LOG_LEVEL = "info";

    static int levelRank(String level) {
        if ("debug".equals(level)) {
            return 0;
        }
        if ("info".equals(level)) {
            return 1;
        }
        if ("notice".equals(level)) {
            return 2;
        }
        if ("warning".equals(level)) {
            return 3;
        }
        if ("error".equals(level)) {
            return 4;
        }
        if ("critical".equals(level)) {
            return 5;
        }
        if ("alert".equals(level)) {
            return 6;
        }
        if ("emergency".equals(level)) {
            return 7;
        }
        return -1;
    }

    /**
     * 2026-11-19 R26 过滤判定（纯函数，测试直测它而不是真日志框架）：
     * {@code configured} 是 logging/setLevel 设的级别，{@code loggerLevel} 是这条日志
     * 想用的级别；日志级别**不低于**设定值才放行——设 error 时 debug/warning 被拦，
     * 设 debug 时全放行。configured 为 null/未知（未设置的 key）按
     * {@link #DEFAULT_LOG_LEVEL} 回落，所以「未设 key」的 debug 日志默认不输出。
     */
    static boolean levelEnabled(String configured, String loggerLevel) {
        int configuredRank = levelRank(configured);
        if (configuredRank < 0) {
            configuredRank = levelRank(DEFAULT_LOG_LEVEL);
        }
        return levelRank(loggerLevel) >= configuredRank;
    }

    /**
     * principal → 级别桶（R27）：store key 用 keyId（面板签发的每把 key 各自独立）；
     * yml bootstrap key 无 keyId，连同匿名请求（拒绝发生在认证前，拿不到主体）一起
     * 落 {@link #BOOTSTRAP_LEVEL_BUCKET}。
     */
    static String levelBucket(McpPrincipal principal) {
        return principal == null || principal.getKeyId() == null
                ? BOOTSTRAP_LEVEL_BUCKET : principal.getKeyId();
    }

    /** 当前主体已设置的级别（null = 未设置，过滤时由 levelEnabled 回落 info）。 */
    private String sessionLevel(McpPrincipal principal) {
        return perKeyLevels.get(levelBucket(principal));
    }

    /**
     * {@code logging/setLevel}：校验并存储级别（R27：按当前 principal 的桶），
     * 返回空 result（MCP 规范的成功形状就是空 {@code {}}；2026-11-20 起
     * {@link #withProtocolFields} 只清非标键、不再补 {@code resultType}，空即空）。
     *
     * <p>非法/缺失 level 报 {@code -32602}（INVALID_PARAMS）并在消息里给出合法值全集
     * ——与 P0 参数严格化同一条判例：静默回落默认值对模型是陷阱。
     */
    private Map<String, Object> loggingSetLevel(JsonNode params, McpPrincipal principal) {
        String level = params != null && params.hasNonNull("level")
                ? params.get("level").asText() : null;
        if (level == null || !LOG_LEVELS.contains(level)) {
            throw McpException.invalidParams("level 缺失或非法：合法值是 "
                    + new ArrayList<String>(LOG_LEVELS) + "，实际收到:\"" + level + "\"");
        }
        perKeyLevels.put(levelBucket(principal), level);
        return new LinkedHashMap<String, Object>();
    }

    /**
     * 观测口径（R27，测试/运维用）：按桶查询已设置的级别，未设置为 null——
     * 与「显式设了 info」可区分；过滤行为上的回落（info）在 {@link #levelEnabled}。
     * MCP 没有反查方法，这个 getter 是唯一的观测面。
     */
    public String getLogLevel(String keyId) {
        return perKeyLevels.get(keyId);
    }

    /**
     * R20 无参版（兼容既有测试与宿主观测）：bootstrap 桶的级别。
     * yml key 是它最自然的服务对象——「没设」返回 null 的语义与 R20 完全一致。
     */
    public String getLogLevel() {
        return getLogLevel(BOOTSTRAP_LEVEL_BUCKET);
    }

    // ───────────────────────── initialize ─────────────────────────

    /**
     * 版本协商（§C.1）：受支持版本原样回显，未知回落 {@link McpProtocol#FALLBACK_VERSION}。
     *
     * <p>回落目标就是**实现基线**（{@code 2024-11-05}），理由见 {@link McpProtocol} 类注释：
     * 未知版本无法判断它期待什么形状，回落到自己真的实现的那版是唯一可预测的选择。
     * 参考实现回落到 2025-06-18，本仓刻意不同——我们没有 tasks/elicitation/sampling，
     * 报新版本等于对客户端承诺不存在的特性。
     */
    private Map<String, Object> initializeResult(JsonNode params) {
        String requested = params != null && params.hasNonNull("protocolVersion")
                ? params.get("protocolVersion").asText() : McpProtocol.BASELINE;
        String negotiated = McpProtocol.negotiate(requested);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("protocolVersion", negotiated);
        result.put("capabilities", McpServerCard.capabilities());
        result.put("serverInfo", McpServerCard.serverInfo(properties));
        result.put("instructions", McpProtocol.INSTRUCTIONS);
        result.put("supportedVersions", McpProtocol.SUPPORTED_VERSIONS);
        if (!negotiated.equals(requested)) {
            // 如实告知回落：客户端据此知道「我以为在用的版本没生效」，
            // 而不是在后续某个方法上报一个无法归因的 -32601
            result.put("requestedProtocolVersion", requested);
            result.put("fallbackReason", "不支持的协议版本，已回落到实现基线 " + negotiated
                    + "（本服务未实现 2025-03-26 / 2025-06-18 之外的新特性）");
        }
        return result;
    }

    // ───────────────────────── 审计 / 日志 ─────────────────────────

    /**
     * 落一条审计（一条 JSON-RPC 调用一条，§C.5）。
     *
     * <p>{@code tool} 为空时回填 {@code method}——见 {@code McpCallAudit} 类注释。
     * {@code billable} 由 {@link #isBillable} 判定，不在这里按 method 猜。
     * 本重载不带参数留档（非 tools/call 调用本来就没有工具参数）。
     */
    private void audit(String method, String tool, boolean ok, boolean billable, long startedAt,
                       McpCallContext context, McpPrincipal principal) {
        audit(method, tool, null, ok, billable, startedAt, context, principal, null);
    }

    private void audit(String method, String tool, String action, boolean ok, boolean billable, long startedAt,
                       McpCallContext context, McpPrincipal principal, String argsDigest) {
        if (auditRecorder == null || method == null) {
            return;
        }
        McpCallAudit record = new McpCallAudit();
        record.setMethod(method);
        record.setTool(tool == null || tool.isEmpty() ? method : tool);
        record.setAction(action);
        record.setAt(System.currentTimeMillis());
        record.setOk(ok);
        record.setMs(Math.max(0L, System.currentTimeMillis() - startedAt));
        record.setBillable(billable);
        record.setRequestId(context.getRequestId());
        record.setIp(context.getIp());
        record.setRemoteIp(context.getRemoteIp());
        record.setUa(context.getUa());
        record.setHttp(context.getHttp());
        record.setOrigin(context.getOrigin());
        record.setTransport(context.getTransport());
        record.setKeyId(principal == null ? null : principal.getKeyId());
        record.setKeyName(principal == null ? null : principal.getName());
        record.setCredentialScope(principal == null ? null : principal.getCredentialScope().wireName());
        record.setArgsDigest(argsDigest);
        auditRecorder.record(record);
    }

    /** 供 infra_tasks 工具复用同一套异步任务表与取消回调。 */
    public McpTaskStore getTaskStore() {
        return tasks;
    }

    public Map<String, Object> getTaskForOwner(McpPrincipal principal, String taskId, boolean consume) {
        if (taskId == null || taskId.trim().isEmpty()) {
            throw McpException.invalidParams("taskId 必填");
        }
        String ownerKeyId = ownerKeyIdOf(principal);
        McpTaskStore.Task task = consume
                ? tasks.takeForOwner(taskId.trim(), ownerKeyId)
                : tasks.getForOwner(taskId.trim(), ownerKeyId);
        if (task == null) {
            throw McpException.resourceNotFound("task:" + taskId);
        }
        Map<String, Object> snapshot = task.snapshot();
        if (task.status == McpTaskStore.Status.RUNNING) {
            snapshot.put("retryAfterMs", Long.valueOf(500L));
        } else if (task.status == McpTaskStore.Status.SUCCEEDED && task.result != null) {
            snapshot.put("result", task.result);
        }
        return snapshot;
    }

    public Map<String, Object> listTasksForOwner(McpPrincipal principal, int limit) {
        List<Map<String, Object>> ownTasks = tasks.listByOwner(ownerKeyIdOf(principal));
        int cap = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 100));
        List<Map<String, Object>> sliced = ownTasks.size() > cap
                ? new ArrayList<Map<String, Object>>(ownTasks.subList(0, cap)) : ownTasks;
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("tasks", sliced);
        out.put("total", Integer.valueOf(ownTasks.size()));
        out.put("returned", Integer.valueOf(sliced.size()));
        return out;
    }

    public Map<String, Object> cancelTaskForOwner(McpPrincipal principal, String taskId, String reason) {
        if (taskId == null || taskId.trim().isEmpty()) {
            throw McpException.invalidParams("taskId 必填");
        }
        String cancelMsg = (reason == null || reason.trim().isEmpty()) ? "客户端已取消" : reason.trim();
        McpTaskStore.Task task = tasks.cancelForOwner(taskId.trim(), ownerKeyIdOf(principal), cancelMsg);
        if (task == null) {
            throw McpException.resourceNotFound("task:" + taskId);
        }
        InfrastructureCancelContext.cancelByRequestId(taskId.trim(), "mcp-tasks-cancel");
        Runnable activeCancel = activeTaskCancels.remove(taskId.trim());
        if (activeCancel != null) {
            activeCancel.run();
        }
        return task.snapshot();
    }

    /**
     * 计量口径（§8.2 / §C.4）：只有 {@code tools/call} 与 {@code resources/read} 计费。
     *
     * <p>列表类（{@code tools/list} / {@code resources/list} / {@code prompts/list}）、
     * 协商类（{@code initialize} / {@code ping} / {@code server/discover}）不计——
     * 把探活变成付费操作会让客户端连一次工具面都不敢刷。
     */
    static boolean isBillable(String method) {
        return "tools/call".equals(method) || "resources/read".equals(method);
    }

    private void logDenied(McpException ex, McpPrincipal principal, String method, McpCallContext context) {
        // 2026-11-19 R26：拒绝 warning 放在 auditRecorder 判空之前——老构造器路径
        // （未装配审计）也要看得到拒绝；401/403/429 的排障入口就是这条。
        // warning 起步：拒绝不是 debug 级噪声，但也不到 error（服务本身没坏）。
        if (levelEnabled(sessionLevel(principal), "warning")) {
            LOG.warn("[mcp-denied] method={} key={} code={} reason={}", method,
                    keyPrefix(principal), Integer.valueOf(ex.getCode()), ex.getMessage());
        }
        if (auditRecorder == null) {
            return;
        }
        auditRecorder.logDenied(httpStatusFor(ex.getCode()), ex.getCode(), keyPrefix(principal),
                view(context), method, context.getHttp());
    }

    private static McpCallContextView view(McpCallContext context) {
        return new McpCallContextView(context.getRequestId(), context.getIp(),
                context.getUa(), context.getHttp());
    }

    /**
     * key 前缀：{@code [mcp-denied]} 里绝不出现完整 key。
     *
     * <p>store key 用记录 id 的前 6 位（能与面板台账对上，又不构成凭据）；
     * yml bootstrap key 没有 id，用名字——它的名字本来就是给运维看的。
     */
    private static String keyPrefix(McpPrincipal principal) {
        if (principal == null) {
            return "-";
        }
        String keyId = principal.getKeyId();
        if (keyId != null) {
            return keyId.length() <= 6 ? keyId : keyId.substring(0, 6);
        }
        return principal.getName();
    }

    /** JSON-RPC 错误码 → 语义 HTTP 状态（只用于日志里的 {@code status=}，不影响响应）。 */
    static int httpStatusFor(int code) {
        if (code == -32001) {
            return 401;
        }
        if (code == -32003) {
            return 403;
        }
        if (code == -32002) {
            return 404;
        }
        if (code == McpException.RATE_LIMITED_CODE) {
            return 429;
        }
        if (code == -32601 || code == -32602) {
            return 400;
        }
        return 500;
    }

    private static String toolName(JsonNode params) {
        if (params == null || !params.hasNonNull("name")) {
            return null;
        }
        return params.get("name").asText();
    }

    // ───────────────────────── 响应封装 ─────────────────────────

    /**
     * 响应收口点（协议净化）：把 result 里的非规范键清出 wire 响应。
     *
     * <p>2026-11-20 协议净化（第二轮）：{@code resultType:"complete"} 不再上 wire。
     * 它是 2025-06-18「渐进结果」时代的自设承诺（P3），但不是任何 MCP 规范版本的
     * 规范字段——zcode（官方 MCP SDK）真机 E2E 实测断连判例：严格模式按
     * unrecognized key 拒收 result 里的非标键（同日 requestId 判例的 result 内版本）。
     * 规范没有「缺省 resultType=还要等更多块」的语义，删除零信息损失；「这次调用
     * 完成」的事实由 JSON-RPC 请求-响应模型本身表达（有 result 就是完了）。
     * McpPromptRegistry#get 仍自注 resultType（P3 遗留），在这里统一剥掉——
     * 收口点比对方法逐个删净更稳（批量项也逐条过这里）。</p>
     *
     * <p>同日第一轮（保留）：requestId 不进 JSON-RPC 响应体。JSON-RPC 2.0 顶层只认
     * jsonrpc/id/result|error，非标键会被严格客户端（http transport）按 unrecognized key
     * 拒收——zcode 实测 86 次连接失败全灭（每次 initialize 响应都被判非法）。id 追踪
     * 走 X-Request-Id 响应头（McpController 每条路径都回写）与审计 requestId 列，三者同源。
     * context 参数保留以维持调用形状稳定。</p>
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> withProtocolFields(Map<String, Object> response, McpCallContext context) {
        if (response == null) {
            return null;
        }
        Object result = response.get("result");
        if (result instanceof Map) {
            ((Map<String, Object>) result).remove("resultType");
        }
        return response;
    }

    private Map<String, Object> success(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private Map<String, Object> failure(Object id, int code, String message) {
        return failure(id, code, message, null);
    }

    /** 2.0.197：同步错误也带机读 data（reasonCode/retryAfterMs），与异步终态契约同口径。 */
    private Map<String, Object> failure(Object id, int code, String message,
                                        Map<String, Object> data) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message);
        if (data != null && !data.isEmpty()) {
            error.put("data", new LinkedHashMap<String, Object>(data));
        }
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }

    /**
     * 2026-11-26：域异常已带 DATA_STORE_x 或 SOURCE_TIMEOUT 语义、但没带机读重试节奏时补齐
     * （reasonCode + retryAfterMs）。AI 客户端据此「等一会儿重发」而不是改参数重试。
     * 不新增错误 code、不改既有文案前缀，只追加一段可解析括注。
     */
    private Map<String, Object> failureForMcpException(Object id, McpException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        boolean dataStore = message.contains("DATA_STORE_UNAVAILABLE")
                || message.contains("SOURCE_TIMEOUT");
        if (dataStore && !message.contains("retryAfterMs=")) {
            String reason = message.contains("SOURCE_TIMEOUT") ? "SOURCE_TIMEOUT" : "DATA_STORE_UNAVAILABLE";
            return failure(id, ex.getCode(), message + "（reasonCode=" + reason
                    + " retryAfterMs=" + DATA_STORE_RETRY_AFTER_MS
                    + "；这是数据面容量问题，稍后重试同一请求，不是参数错误）");
        }
        return failure(id, ex);
    }

    /**
     * 带配额细节的错误响应：{@code data} 里放 {@code quotaCode} 与 {@code retryAfter}，
     * 让客户端与 {@link McpController}（落 HTTP 429 + {@code Retry-After}）都能据实行动，
     * 而不是从一句中文里猜「要等多久」。
     */
    private Map<String, Object> failure(Object id, McpException ex) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", ex.getCode());
        error.put("message", ex.getMessage());
        Map<String, Object> data = ex.getData() == null ? null
                : new LinkedHashMap<String, Object>(ex.getData());
        if (ex.getCode() == McpException.RATE_LIMITED_CODE) {
            if (data == null) {
                data = new LinkedHashMap<String, Object>();
            }
            data.put("quotaCode", ex.getQuotaCode());
            data.put("retryAfter", ex.getRetryAfterSeconds());
        } else if (ex.getCode() == -32003) {
            if (data == null) {
                data = new LinkedHashMap<String, Object>();
            }
            data.putIfAbsent("errorCode", "FORBIDDEN");
            data.putIfAbsent("hint", "当前 Key 缺少权限或超出工具/环境/命名空间作用域，请先调用 infra_session.session 检查身份与允许范围");
            data.putIfAbsent("nextCall", nextCall(McpToolRegistry.TOOL_SESSION,
                    Map.of("action", "session"), "查看当前 Key 的权限与作用域"));
        }
        if (data != null && !data.isEmpty()) {
            error.put("data", data);
        }
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }

    private boolean isRateLimited(Map<String, Object> response) {
        Object error = response == null ? null : response.get("error");
        if (!(error instanceof Map)) {
            return false;
        }
        Object code = ((Map<?, ?>) error).get("code");
        return code instanceof Integer && ((Integer) code).intValue() == McpException.RATE_LIMITED_CODE;
    }
}

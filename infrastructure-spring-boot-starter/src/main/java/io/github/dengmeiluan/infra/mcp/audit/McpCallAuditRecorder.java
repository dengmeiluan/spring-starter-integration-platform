package io.github.dengmeiluan.infra.mcp.audit;

import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureSafeText;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.mcp.McpProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 审计落库的统一入口（P2）：**一条 JSON-RPC 调用写一条**，外加两族日志。
 *
 * <p>本类存在的理由是三条「必须一起成立」的约束，任何一条单独实现都会漏：
 *
 * <ol>
 *   <li><b>写失败绝不影响工具执行</b>（§C.5 末条）：{@link #record} 把 store 的异常全吃掉，
 *       只 WARN。若让异常冒泡，一次审计库抖动会让所有工具调用失败——把「记账」变成单点故障，
 *       是审计系统最常见的自伤。</li>
 *   <li><b>保留期下限 7 天</b>：{@link #retentionDays()} 把配置值抬到 7 并只 WARN 一次
 *       （每次请求都 WARN 会把日志刷成不可读）。下限存在的理由：事故复盘期不够等于没留。</li>
 *   <li><b>prune 每小时最多一次</b>：见 {@link #maybePrune()}。这里**刻意不起后台线程** ——
 *       starter 里藏一个 {@code @Scheduled} 会跟宿主的调度器抢配置（宿主关掉
 *       {@code @EnableScheduling} 就静默不跑，多实例时又是 N 个实例同时 DELETE）。
 *       改成「下一次请求顺带判定」：有请求才有必要维护，没请求时表也不会长。</li>
 * </ol>
 *
 * <h3>为什么 source 是 persistent / memory 两档而不是恒为 persistent</h3>
 * {@code .recon/mcp-alignment.md} §C.2 的响应契约里 {@code source:"persistent"} 意为
 * 「这份数据来自独立审计存储，不是 key 文档上的 100 条预览」。本仓的审计存储有两档：
 * 落主库的 {@link JdbcMcpCallAuditStore}（真持久）与进程内的
 * {@link InMemoryMcpCallAuditStore}（重启即空）。两档都**不是**预览，但只有前者能
 * 承诺「重启后还在」。把它们标成同一个字符串就是在面板上撒谎，所以：
 * {@code source=persistent} + {@code durable=true} 仅当落库；内存档为
 * {@code source=memory} + {@code durable=false}，面板据此显示「进程内，重启清空」。
 */
public class McpCallAuditRecorder implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(McpCallAuditRecorder.class);

    /** prune 的最小间隔：1 小时（§C.5「每小时最多 prune 一次」）。 */
    static final long PRUNE_INTERVAL_MILLIS = 3_600_000L;

    /** 保留期硬下限（天）：低于它一律按它处理。 */
    static final int MIN_RETENTION_DAYS = 7;

    private static final int ASYNC_QUEUE_CAPACITY = 4096;
    private static final int ASYNC_BATCH_MAX = 200;
    private static final long ASYNC_FLUSH_INTERVAL_MS = 250L;

    private final McpCallAuditStore store;
    private final McpProperties properties;
    private final boolean durable;
    private final LongSupplier clock;
    private final AtomicLong lastPruneAt = new AtomicLong(0L);
    private volatile boolean retentionWarned;
    private volatile InfraSecurityAuditService securityAuditService;
    private volatile boolean asyncBatching;
    private final ArrayBlockingQueue<McpCallAudit> buffer =
            new ArrayBlockingQueue<McpCallAudit>(ASYNC_QUEUE_CAPACITY);
    private final Object flushLock = new Object();
    private volatile ScheduledExecutorService flushExecutor;
    private final AtomicLong droppedCount = new AtomicLong(0L);

    public McpCallAuditRecorder(McpCallAuditStore store, McpProperties properties) {
        this(store, properties, new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        });
    }

    /** 时钟可注入：小时级 prune 闸门要能在测试里推进，而不是 {@code Thread.sleep(3_600_000)}。 */
    public McpCallAuditRecorder(McpCallAuditStore store, McpProperties properties, LongSupplier clock) {
        this(store, properties, clock, null);
    }

    /** 统一安全审计闭环构造：挂载后同步推送 MCP 调用与安全拒绝至统一安全审计底座。 */
    public McpCallAuditRecorder(McpCallAuditStore store,
                                McpProperties properties,
                                LongSupplier clock,
                                InfraSecurityAuditService securityAuditService) {
        this.store = store == null ? new InMemoryMcpCallAuditStore() : store;
        this.properties = properties == null ? new McpProperties() : properties;
        this.durable = store instanceof JdbcMcpCallAuditStore;
        this.clock = clock;
        setSecurityAuditService(securityAuditService);
        setAsyncBatching(this.store.prefersAsyncBatch());
        // 构造期就把「配置被夹」喊出来，而不是等到第一条审计写进来：
        // 审计可能一整天都没有（服务刚上线、客户端还没接），而配置错误越早暴露越便宜。
        if (this.properties.rawAuditRetentionDays() < MIN_RETENTION_DAYS) {
            retentionWarned = true;
            log.warn("[Infrastructure] infrastructure.mcp.audit-retention-days={} 低于下限，按 {} 天处理——"
                            + "事故复盘期不够等于没留（改配置到 >= {} 即可消除本告警）",
                    Integer.valueOf(this.properties.rawAuditRetentionDays()),
                    Integer.valueOf(MIN_RETENTION_DAYS), Integer.valueOf(MIN_RETENTION_DAYS));
        }
    }

    /** 挂载统一安全审计服务（向后兼容所有既有构造器；null 表示解绑）。 */
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
        if (securityAuditService != null) {
            securityAuditService.markMcpRecorderAttached();
        }
    }

    public InfraSecurityAuditService getSecurityAuditService() {
        return securityAuditService;
    }

    // ───────────────────────── argsDigest（调用参数留档） ─────────────────────────

    /**
     * 2026-11-20：留档上限。审计行要进面板与 CSV 导出，512 是「排障够用、导出不臃肿」
     * 的折中——JDBC 列宽 {@code VARCHAR(512)} 与它对齐，超长截断而不是拒收
     * （拒收等于「参数最复杂的调用反而没有留档」，恰是排障最需要的那类）。
     */
    public static final int ARGS_DIGEST_MAX_LENGTH = 512;

    /** 截断尾标：读者必须能分辨「JSON 到这就完了」与「被截断了」。 */
    static final String ARGS_TRUNCATED_TAIL = "…(truncated)";

    /** 脱敏掩码：三个星号，与 ConfigSecretMasker 等既有打码形态同观感。 */
    static final String ARGS_MASK = "***";

    /**
     * 敏感键名片段（小写包含即命中）：password/passwd/pwd/secret/token/apikey/
     * authorization/credential/privatekey/accesskey/content。
     * 判定前去掉 {@code - _ . 空格} 分隔符——{@code api_key} / {@code Api-Key} /
     * {@code API KEY} 是同一个键的四种写法，只认一种等于漏掉其余三种。
     *
     * <p>2026-11-21 加 {@code content}：infra_config_center.publish-config 的
     * {@code content} 参数是配置全文——非生产的 {@code *_conn.properties} 里躺着
     * {@code passwd=} 明文，留档串会被它整个带走。REST /config-center/publish 的
     * 审计纪律是「坐标走摘要、content 绝不进任何日志/审计串」，argsDigest 必须同一条线：
     * 键保留（如实记「本次调用带了全文」）但值整码 {@value #ARGS_MASK}——整值打码
     * 后截断无论断在哪都不可能劈出半截配置明文。
     *
     * <p>2026-11-21 波9 对齐 {@link ConfigSecretMasker}：原词表比其 SECRET_KEY 词汇表
     * （passwd/pwd/credential/private[._-]?key/access[._-]?key…）窄——同一把
     * {@code accessKey=}/{@code privateKey=}/{@code pwd=} 参数在配置面被打码、在
     * argsDigest 里明文留档。修法=双保险（见 {@link #isSensitiveArgKey}）：基线判定
     * 直接复用 {@link ConfigSecretMasker#isSecretKey}（单一事实源，那边加词这边自动
     * 跟进，防两表漂移），本地片段兜住基线正则不容忍的<b>空格分隔</b>形态
     * （{@code access key}）与基线 full 档的 {@code ro_} 只读豁免——审计串没有
     * 「经授权的显示」动作，只读口令同样整码，豁免带到这里只会漏不会对。
     */
    private static final String[] SENSITIVE_KEY_PARTS =
            {"password", "passwd", "pwd", "secret", "token", "apikey",
                    "authorization", "credential", "privatekey", "accesskey", "content"};

    /**
     * 把一次 {@code tools/call} 的参数 Map 变成可留档的 JSON 串（脱敏 + 截断）。
     *
     * <p>排障答不了「这次到底传了什么参」是 §C.5 留档口径的实缺口：method/tool 只回答
     * 「调了哪个动作」，动作内部的参数（keyword 拼错、confirm 漏传、id 写错）才是
     * 失败原因的常驻现场。但参数也是凭据泄漏的经典载体（平台链接 create 的 password、
     * 未来的直连类工具），所以留档前过两道：
     * <ol>
     *   <li><b>递归脱敏</b>（{@link #mask}）：键名命中敏感片段的值整体打码为
     *       {@value #ARGS_MASK}，Map/List 逐层下钻——嵌套层级再深也不豁免。敏感值
     *       <b>整值打码</b>而不是按字符截断，因此后续的长度截断无论断在哪里，
     *       都不可能劈出半截敏感明文（截断只可能切到 {@code "***"} 或非敏感内容）。</li>
     *   <li><b>长度截断</b>：序列化后总长（含尾标）≤ {@value #ARGS_DIGEST_MAX_LENGTH}，
     *       超长以 {@value #ARGS_TRUNCATED_TAIL} 结尾，读者不会把截断当完整 JSON。</li>
     * </ol>
     *
     * <p>序列化失败（理论上不可达——参数来自 JSON 反序列化，值域封闭在
     * Map/List/String/Number/Boolean/null；防御未来实现变化）降级 {@code String.valueOf}
     * 再走同一道截断：留一份粗档案好过静默留 null。
     *
     * @param args   invoker 收到的参数 Map（含 action/confirm 在内的全量——审计要完整，
     *               confirm 漏传这类「没确认就写」的排障线索就在这里）；null 按 "{}" 记
     * @param mapper handler 已持有的 ObjectMapper（复用同一实例，不为每条审计新建）
     */
    public static String argsDigest(Map<String, Object> args,
                                    com.fasterxml.jackson.databind.ObjectMapper mapper) {
        Object masked = mask(args == null ? java.util.Collections.emptyMap() : args);
        String json;
        try {
            json = mapper == null
                    ? String.valueOf(masked)
                    : mapper.writeValueAsString(masked);
        } catch (Exception ex) {
            json = String.valueOf(masked);
        }
        if (json.length() <= ARGS_DIGEST_MAX_LENGTH) {
            return json;
        }
        // 截到「上限 - 尾标长度」再拼尾标：总长恰好 ≤ 上限（JDBC 列宽对齐，塞不进就丢数据）
        return json.substring(0, ARGS_DIGEST_MAX_LENGTH - ARGS_TRUNCATED_TAIL.length())
                + ARGS_TRUNCATED_TAIL;
    }

    /**
     * 递归脱敏：Map 按键名判定（命中 → 整值 {@value #ARGS_MASK}，未命中 → 递归下钻），
     * List 逐项递归；String 值追加**值形态兜底**（2026-11-21 波10 R182）——非敏感键名
     * （live-search keyword / 统一搜索 q / redis-key-probe key 等）的值若呈凭据形态
     * （用户把 {@code passwd=xxx} 当关键词传入），同样整值 {@value #ARGS_MASK}——判定复用
     * {@link InfrastructureSafeText#isCredentialShaped}（单一事实源，与 G1 判例同构）。
     * 键名+值形态双保险：键名命中永远整码（不看值），键名未命中但值呈形态同样整码。
     * Number/Boolean/null 原样。返回副本，不改调用方入参——参数 Map 是 invoker 的执行
     * 输入，脱敏绝不能污染它。
     */
    private static Object mask(Object value) {
        if (value instanceof Map) {
            Map<?, ?> source = (Map<?, ?>) value;
            java.util.LinkedHashMap<String, Object> copy = new java.util.LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                String key = String.valueOf(entry.getKey());
                copy.put(key, isSensitiveArgKey(key) ? ARGS_MASK : mask(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List) {
            List<?> source = (List<?>) value;
            List<Object> copy = new java.util.ArrayList<Object>(source.size());
            for (Object item : source) {
                copy.add(mask(item));
            }
            return copy;
        }
        if (value instanceof String
                && InfrastructureSafeText.isCredentialShaped((String) value)) {
            return ARGS_MASK;
        }
        return value;
    }

    /**
     * 敏感键判定：先复用 {@link ConfigSecretMasker#isSecretKey} 基线（防两表漂移），
     * 再按本地去分隔符片段兜底（口径见 {@link #SENSITIVE_KEY_PARTS}）——两者取或，
     * 只收不放：基线将来的新词自动生效，本地片段覆盖基线不容忍的空格分隔形态与
     * ro_ 豁免（审计侧不适用，见 SENSITIVE_KEY_PARTS 注释末段）。
     */
    static boolean isSensitiveArgKey(String key) {
        if (key == null) {
            return false;
        }
        if (ConfigSecretMasker.isSecretKey(key)) {
            return true;
        }
        String normalized = key.toLowerCase(java.util.Locale.ROOT)
                .replace("-", "").replace("_", "").replace(".", "").replace(" ", "");
        for (String part : SENSITIVE_KEY_PARTS) {
            if (normalized.contains(part)) {
                return true;
            }
        }
        return false;
    }

    // ───────────────────────── 写 ─────────────────────────

    /**
     * 落一条审计。**异常一律吞掉**（见类注释第 1 条），并顺带做懒 prune。
     *
     * <p>顺序是先 append 再 prune：反过来时，若 append 抛异常我们就再也不会 prune，
     * 而 append 失败（比如库只读）恰恰是最需要清理的时候。
     */
    public void setAsyncBatching(boolean enabled) {
        this.asyncBatching = enabled;
        if (enabled && flushExecutor == null) {
            synchronized (flushLock) {
                if (flushExecutor == null) {
                    ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(runnable -> {
                        Thread thread = new Thread(runnable, "infra-mcp-call-audit-flush");
                        thread.setDaemon(true);
                        return thread;
                    });
                    exec.scheduleWithFixedDelay(this::flushQuietly,
                            ASYNC_FLUSH_INTERVAL_MS, ASYNC_FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS);
                    flushExecutor = exec;
                }
            }
        }
    }

    public boolean isAsyncBatching() {
        return asyncBatching;
    }

    public long getDroppedCount() {
        return droppedCount.get();
    }

    /** 异步入队（供高并发热路径与测试显式调用），若关闭异步则退化为同步落盘。 */
    public void enqueue(McpCallAudit audit) {
        record(audit);
    }

    /** 立即把内存队列中待落盘的调用审计批量刷入存储（读前一致与优雅停机用）。 */
    public void flushNow() {
        if (buffer.isEmpty()) {
            return;
        }
        synchronized (flushLock) {
            while (!buffer.isEmpty()) {
                List<McpCallAudit> batch = new ArrayList<McpCallAudit>(ASYNC_BATCH_MAX);
                buffer.drainTo(batch, ASYNC_BATCH_MAX);
                if (!batch.isEmpty()) {
                    store.appendBatch(batch);
                }
            }
        }
    }

    private void flushQuietly() {
        try {
            flushNow();
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 调用审计批量刷盘失败（不影响业务调用）：{}", ex.getMessage());
        }
    }

    @Override
    public void destroy() {
        flushQuietly();
        ScheduledExecutorService exec = this.flushExecutor;
        if (exec != null) {
            exec.shutdownNow();
            this.flushExecutor = null;
        }
    }

    public void record(McpCallAudit audit) {
        if (audit == null) {
            return;
        }
        if (asyncBatching) {
            if (!buffer.offer(audit)) {
                buffer.poll();
                droppedCount.incrementAndGet();
                buffer.offer(audit);
            }
            if (buffer.size() >= ASYNC_BATCH_MAX / 2) {
                ScheduledExecutorService exec = this.flushExecutor;
                if (exec != null && !exec.isShutdown()) {
                    exec.execute(this::flushQuietly);
                }
            }
        } else {
            try {
                store.append(audit);
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] MCP 调用审计写入失败（不影响本次调用结果）：{}", ex.getMessage());
            }
        }
        InfraSecurityAuditService unified = this.securityAuditService;
        if (unified != null) {
            try {
                unified.recordFromMcpCall(audit);
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 统一安全审计 MCP 调用写入失败（不影响本次调用结果）：{}", ex.getMessage());
            }
        }
        maybePrune();
    }

    /**
     * 懒 prune：距上次不足 1 小时直接返回 false。
     *
     * <p>多实例下 N 个实例各 prune 一次是**可接受的**：DELETE 带 {@code at < floor} 条件，
     * 重复执行只是删到 0 行。用共享存储做「只会有一个实例 prune」的协调，
     * 收益是省几条 DELETE，代价是给审计链引入一个分布式锁——不值。
     *
     * @return 本次是否真的执行了 prune
     */
    public boolean maybePrune() {
        long now = clock.getAsLong();
        long last = lastPruneAt.get();
        if (last > 0L && now - last < PRUNE_INTERVAL_MILLIS) {
            return false;
        }
        // CAS 而不是直接 set：并发请求下只让一个线程真的去 DELETE
        if (!lastPruneAt.compareAndSet(last, now)) {
            return false;
        }
        pruneNow(retentionDays());
        return true;
    }

    /** 立即 prune（面板「立即清理」/测试用），返回删除条数。 */
    public int pruneNow(int retentionDays) {
        try {
            int removed = store.prune(Math.max(MIN_RETENTION_DAYS, retentionDays));
            if (removed > 0) {
                log.info("[Infrastructure] MCP 调用审计清理：删除 {} 条超过 {} 天的记录",
                        Integer.valueOf(removed), Integer.valueOf(Math.max(MIN_RETENTION_DAYS, retentionDays)));
            }
            return removed;
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 调用审计清理失败（保留原记录）：{}", ex.getMessage());
            return 0;
        }
    }

    // ───────────────────────── 读 ─────────────────────────

    /** 按时间倒序取最近 N 条（读失败不抛：面板显示空列表 + WARN 胜过整页 500）。 */
    /**
     * 分页取（offset 版）。
     *
     * <p>与 {@link #list(String, int)} 同一套夹取与降级：读失败按空结果返回，
     * 不让「审计读不出来」把整个面板打成 500。
     */
    public List<McpCallAudit> list(String keyId, int limit, int offset) {
        int effective = Math.max(1, Math.min(2000, limit));
        int skip = Math.max(0, offset);
        try {
            flushQuietly();
            return store.list(keyId, effective, skip);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 调用审计读取失败（按空结果返回）：{}", ex.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    public List<McpCallAudit> list(String keyId, int limit) {
        int effective = Math.max(1, Math.min(2000, limit));
        try {
            flushQuietly();
            return store.list(keyId, effective);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 调用审计读取失败（按空结果返回）：{}", ex.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    /** 基于同库覆盖索引统计单 Key 或全局的近 N 天趋势与工具分布（读前自动 flush 保证强一致）。 */
    public McpCallAuditStore.KeyUsageSummary summarizeKeyUsage(String keyId, int days, int recentLimit, long nowMs) {
        try {
            flushQuietly();
            return store.summarizeKeyUsage(keyId, days, recentLimit, nowMs);
        } catch (RuntimeException ex) {
            log.warn("[Infrastructure] MCP 用量趋势聚合读取失败（按空返回）：{}", ex.getMessage());
            return McpCallAuditStore.KeyUsageSummary.empty();
        }
    }

    /**
     * 生效保留期（天）：小于 7 抬到 7 并 WARN 一次。
     *
     * <p>夹取放在这一层而不是 {@code McpProperties}：属性类的 getter 静默夹取，
     * 运维永远不会知道自己写了个无效值——这正是「配置错了却没人知道」的经典形态。
     */
    public int retentionDays() {
        int raw = properties.rawAuditRetentionDays();
        if (raw < MIN_RETENTION_DAYS) {
            if (!retentionWarned) {
                retentionWarned = true;
                log.warn("[Infrastructure] infrastructure.mcp.audit-retention-days={} 低于下限，按 {} 天处理——"
                        + "事故复盘期不够等于没留（改配置到 >= {} 即可消除本告警）",
                        Integer.valueOf(raw), Integer.valueOf(MIN_RETENTION_DAYS),
                        Integer.valueOf(MIN_RETENTION_DAYS));
            }
            return MIN_RETENTION_DAYS;
        }
        return raw;
    }

    /** {@code persistent}（落主库）或 {@code memory}（进程内）——见类注释。 */
    public String source() {
        return durable ? "persistent" : "memory";
    }

    public boolean isDurable() {
        return durable;
    }

    /** {@code jdbc} / {@code memory}——给启动日志与面板排障用（source 是契约，store 是事实）。 */
    public String storeKind() {
        return durable ? "jdbc" : "memory";
    }

    public McpCallAuditStore getStore() {
        return store;
    }

    // ───────────────────────── 两族日志 ─────────────────────────

    /**
     * 成功链（§C.5：{@code [mcp-call]}）。
     *
     * <p>格式固定为 {@code key=… method=… tool=… requestId=… ip=… ua=… http=… ms=…}：
     * 字段顺序与名字都别改——运维与日志检索是按位置/键名写的 grep，
     * 改一个字就断掉所有既有看板。
     */
    public void logCall(String keyName, String method, String tool, McpCallContextView view, long ms) {
        log.info("[mcp-call] key={} method={} tool={} requestId={} ip={} ua={} http={} ms={}",
                keyName == null ? "-" : keyName,
                method,
                tool == null || tool.isEmpty() ? method : tool,
                view == null ? "-" : view.requestId,
                view == null ? "-" : view.ip,
                view == null ? "-" : view.ua,
                view == null ? "-" : view.http,
                Long.valueOf(ms));
    }

    /**
     * 拒绝链（§C.5：{@code [mcp-denied]}）。
     *
     * <p>与 {@code [mcp-call]} 共用同一个 {@code requestId}：用户拿着响应头里的
     * {@code X-Request-Id} 来问「这次为什么 403」，一条 grep 就能拿到拒绝原因。
     * {@code keyPrefix} 只放**前缀**（不是完整 key）：日志是会外流的，审计定位又不需要完整值。
     */
    public void logDenied(int status, int code, String keyPrefix, McpCallContextView view,
                          String method, String path) {
        log.warn("[mcp-denied] status={} code={} keyPrefix={} requestId={} ip={} method={} path={} ua={}",
                Integer.valueOf(status),
                Integer.valueOf(code),
                keyPrefix == null ? "-" : keyPrefix,
                view == null ? "-" : view.requestId,
                view == null ? "-" : view.ip,
                method == null ? "-" : method,
                path == null ? "-" : path,
                view == null ? "-" : view.ua);
        InfraSecurityAuditService unified = this.securityAuditService;
        if (unified != null) {
            try {
                unified.recordFromMcpDenied(status, code, keyPrefix, view, method, path);
            } catch (RuntimeException ex) {
                log.warn("[Infrastructure] 统一安全审计 MCP 拒绝记录失败（不影响主控流）：{}", ex.getMessage());
            }
        }
    }

    /**
     * 日志侧只需要三个字段，但 {@code McpCallContext} 在别的包——
     * 用这个最小视图解耦，避免 audit 包反向依赖 mcp 包的传输对象。
     */
    public static final class McpCallContextView {
        private final String requestId;
        private final String ip;
        private final String ua;
        private final String http;

        public McpCallContextView(String requestId, String ip, String ua, String http) {
            this.requestId = requestId;
            this.ip = ip;
            this.ua = ua;
            this.http = http;
        }

        public String getRequestId() {
            return requestId;
        }

        public String getIp() {
            return ip;
        }

        public String getUa() {
            return ua;
        }

        public String getHttp() {
            return http;
        }
    }
}

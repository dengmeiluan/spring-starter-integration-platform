package io.github.dengmeiluan.infra.detail;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureLettuceRedisReadOnlyProbe;
import io.github.dengmeiluan.infra.core.RedisCatalogDataPlane;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import io.lettuce.core.resource.ClientResources;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis 实例元信息面板（2026-09-04）：INFO server/clients/memory/stats/keyspace 分节。
 * 契约同数据面：仅 INFO 读；失败或超过 1,800ms 总预算时降级为少一节，不编造；
 * 底层 Lettuce 客户端统一复用进程级单例 {@link ClientResources}（零每请求线程组重建）。
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（版本/内存/连接数/
 * 键空间统计），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureRedisInstanceDetailPanelProvider implements ResourceDetailPanelProvider, DisposableBean {

    private static final long TTL_SECONDS = 30;
    /** 实例实时面板硬上限：1,800ms 内必须返回（或取消），绝不拖死交互请求。 */
    static final long PANEL_TIMEOUT_MS = 1_800L;
    private static final int PANEL_CORE_THREADS = 4;
    private static final int PANEL_MAX_THREADS = 16;
    private static final int PANEL_QUEUE_CAPACITY = 64;

    private static final AtomicInteger WORKER_SEQ = new AtomicInteger(0);
    private final ExecutorService panelExecutor = createBoundedPanelExecutor();

    private static ExecutorService createBoundedPanelExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                PANEL_CORE_THREADS,
                PANEL_MAX_THREADS,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(PANEL_QUEUE_CAPACITY),
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable, "infra-redis-panel-" + WORKER_SEQ.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                },
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @Override
    public void destroy() {
        panelExecutor.shutdownNow();
    }

    private final RedisCatalogDataPlane dataPlane;
    private final io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver resolver;
    private final io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway cloudGateway;

    public InfrastructureRedisInstanceDetailPanelProvider(
            RedisCatalogDataPlane dataPlane,
            io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver resolver,
            io.github.dengmeiluan.infra.provider.AliyunCloudInventoryGateway cloudGateway) {
        if (dataPlane == null || resolver == null || cloudGateway == null) {
            throw new IllegalArgumentException("Redis panel provider dependencies are required");
        }
        this.dataPlane = dataPlane;
        this.resolver = resolver;
        this.cloudGateway = cloudGateway;
    }

    /** 复用进程级单例 Lettuce ClientResources（与只读探针共享同一套有界 Netty 线程组）。 */
    static ClientResources sharedClientResources() {
        return InfrastructureLettuceRedisReadOnlyProbe.sharedClientResources();
    }

    /** ALIYUN 来源：云清单实例属性直出（INFO 分节不可达，消费组式的诚实降级）。 */
    private InfrastructureResourcePanelVO aliyunPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        InfrastructureCancelContext.checkCancelled();
        java.util.Optional<io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance>
                found;
        try {
            found = cloudGateway.findInstance(
                    source.getEnvironment(), source.getRegionId(),
                    source.getProductType(), source.getInstanceId());
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException exception) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        }
        if (found == null || !found.isPresent()) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND);
        }
        io.github.dengmeiluan.infra.provider.model.CloudInfrastructureInstance instance = found.get();
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entry(entries, "实例", target.getResourceName());
        entry(entries, "显示名", instance.getInstanceName());
        entry(entries, "状态", instance.getStatus());
        entry(entries, "版本", instance.getVersion());
        entry(entries, "规格", instance.getSpecification());
        List<InfrastructureResourcePanelVO.Section> panel = new ArrayList<>();
        panel.add(new InfrastructureResourcePanelVO.Section(
                "instance", "实例元信息（云清单属性）",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
        panel.add(new InfrastructureResourcePanelVO.Section(
                "info", "INFO 实时面",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, java.util.Arrays.asList("分节", "值"),
                java.util.Collections.<List<String>>emptyList(),
                "云端来源暂未接入 INFO 直连通道（凭据在云侧）"));
        return new InfrastructureResourcePanelVO(
                "REDIS_INSTANCE_CLOUD", System.currentTimeMillis(), TTL_SECONDS,
                java.util.Collections.unmodifiableList(panel));
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.REDIS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        return Collections.singleton(InfrastructureResourceType.INSTANCE);
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        InfrastructureCancelContext.checkCancelled();
        if (source == null || target == null
                || target.getResourceType() != InfrastructureResourceType.INSTANCE) {
            throw new UnsupportedOperationException("Redis panels support INSTANCE only");
        }
        // ALIYUN 来源无 connectionLocator（实例凭据在云侧）：INFO 面板不可达，
        // 降级云清单属性面板（与 RocketMQ aliyun 分支同构）；NACOS 来源走 INFO 全量。
        if (source.getProviderType()
                == io.github.dengmeiluan.infra.catalog.InfrastructureProviderType.ALIYUN) {
            return aliyunPanels(source, target);
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(
                source.getConnectionLocator(), connection -> {
                    InfrastructureCancelContext.checkCancelled();
                    if (connection == null) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                    }
                    Map<String, String> fields = connection.getSafeFields();
                    String host = fields.get("host");
                    if (host == null || host.trim().isEmpty()) {
                        throw new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.SOURCE_DISABLED);
                    }
                    int parsedPort = 6379;
                    try {
                        parsedPort = Integer.parseInt(
                                fields.getOrDefault("port", "6379").trim());
                    } catch (NumberFormatException ignored) {
                        // 非法端口按默认 6379，INFO 失败自然降级（与 scanner 同判）
                    }
                    final int port = parsedPort;
                    final boolean ssl = Boolean.parseBoolean(fields.get("ssl"));
                    final String username = fields.get("username");
                    String revealed = connection.supportsReveal("password")
                            ? connection.reveal("password") : null;
                    char[] rawPassword = hasText(revealed) ? revealed.toCharArray() : new char[0];
                    Map<String, Map<String, String>> sections;
                    try {
                        sections = fetchInfoBounded(host, port, ssl, username, rawPassword);
                    } finally {
                        Arrays.fill(rawPassword, '\0');
                    }
                    List<InfrastructureResourcePanelVO.Section> panel = new ArrayList<>();
                    addServer(panel, sections.get("server"), target.getResourceName());
                    addMemoryAndClients(panel, sections.get("memory"),
                            sections.get("clients"));
                    addStats(panel, sections.get("stats"));
                    addKeyspace(panel, sections.get("keyspace"));
                    return new InfrastructureResourcePanelVO(
                            "REDIS_INSTANCE", System.currentTimeMillis(), TTL_SECONDS,
                            Collections.unmodifiableList(panel));
                });
    }

    private Map<String, Map<String, String>> fetchInfoBounded(
            final String host, final int port, final boolean ssl,
            final String username, char[] sourcePassword) {
        InfrastructureCancelContext.checkCancelled();
        long budgetMs = Math.min(PANEL_TIMEOUT_MS, Math.max(1L, InfrastructureCancelContext.remainingMillis()));
        final int timeoutSeconds = Math.max(1, (int) Math.min(2L, (budgetMs + 999L) / 1000L));
        final TaskSecret secret = new TaskSecret(sourcePassword);
        Callable<Map<String, Map<String, String>>> task = InfrastructureCancelContext.wrapCallable(
                new Callable<Map<String, Map<String, String>>>() {
                    @Override
                    public Map<String, Map<String, String>> call() {
                        char[] pwd = secret.acquireForWorker();
                        if (pwd == null) {
                            return Collections.emptyMap();
                        }
                        try {
                            InfrastructureCancelContext.checkCancelled();
                            Map<String, Map<String, String>> fetched = dataPlane.fetchInfoSections(
                                    host, port, ssl, username, pwd, timeoutSeconds, timeoutSeconds);
                            return fetched == null ? Collections.<String, Map<String, String>>emptyMap() : fetched;
                        } finally {
                            secret.releaseAndWipeFromWorker();
                        }
                    }
                });
        Future<Map<String, Map<String, String>>> future;
        try {
            future = panelExecutor.submit(task);
        } catch (RejectedExecutionException rejected) {
            secret.wipeIfNotStarted();
            return Collections.emptyMap();
        }
        try {
            Map<String, Map<String, String>> result = future.get(budgetMs, TimeUnit.MILLISECONDS);
            return result == null ? Collections.<String, Map<String, String>>emptyMap() : result;
        } catch (TimeoutException ex) {
            future.cancel(true);
            InfrastructureCancelContext.checkCancelled();
            return Collections.emptyMap();
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            InfrastructureCancelContext.checkCancelled();
            return Collections.emptyMap();
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof CancellationException) {
                throw (CancellationException) cause;
            }
            if (cause instanceof InfrastructureCatalogException) {
                throw (InfrastructureCatalogException) cause;
            }
            return Collections.emptyMap();
        } catch (CancellationException cancelled) {
            future.cancel(true);
            throw cancelled;
        } finally {
            secret.wipeIfNotStarted();
        }
    }

    /** 每任务独立密码拷贝：工作线程运行中绝不被主线程异步清零，任务取消/未启动时仍确保清零。 */
    private static final class TaskSecret {
        private final char[] copy;
        private boolean inFlight;
        private boolean wiped;

        TaskSecret(char[] source) {
            this.copy = source == null || source.length == 0
                    ? new char[0]
                    : Arrays.copyOf(source, source.length);
        }

        synchronized char[] acquireForWorker() {
            if (wiped) {
                return null;
            }
            inFlight = true;
            return copy;
        }

        synchronized void releaseAndWipeFromWorker() {
            inFlight = false;
            if (!wiped) {
                Arrays.fill(copy, '\0');
                wiped = true;
            }
        }

        synchronized void wipeIfNotStarted() {
            if (!inFlight && !wiped) {
                Arrays.fill(copy, '\0');
                wiped = true;
            }
        }
    }

    private void addServer(
            List<InfrastructureResourcePanelVO.Section> panel,
            Map<String, String> server, String instanceName) {
        if (server == null || server.isEmpty()) {
            return;
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entry(entries, "实例", instanceName);
        entry(entries, "版本", server.get("redis_version"));
        entry(entries, "模式", modeText(server.get("redis_mode")));
        entry(entries, "运行天数", days(server.get("uptime_in_days")));
        entry(entries, "操作系统", server.get("os"));
        panel.add(new InfrastructureResourcePanelVO.Section(
                "server", "服务器", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
    }

    private void addMemoryAndClients(
            List<InfrastructureResourcePanelVO.Section> panel,
            Map<String, String> memory, Map<String, String> clients) {
        if ((memory == null || memory.isEmpty())
                && (clients == null || clients.isEmpty())) {
            return;
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        if (memory != null) {
            entry(entries, "已用内存", memory.get("used_memory_human"));
            entry(entries, "内存上限", maxMemory(memory));
            entry(entries, "淘汰策略", memory.get("maxmemory_policy"));
            entry(entries, "内存碎片率", memory.get("mem_fragmentation_ratio"));
        }
        if (clients != null) {
            entry(entries, "已连接客户端", clients.get("connected_clients"));
            entry(entries, "阻塞客户端", clients.get("blocked_clients"));
        }
        panel.add(new InfrastructureResourcePanelVO.Section(
                "memory", "内存与连接", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
    }

    private void addStats(
            List<InfrastructureResourcePanelVO.Section> panel,
            Map<String, String> stats) {
        if (stats == null || stats.isEmpty()) {
            return;
        }
        List<InfrastructureResourcePanelVO.Entry> entries = new ArrayList<>();
        entry(entries, "每秒操作数", stats.get("instantaneous_ops_per_sec"));
        entry(entries, "键命中率", hitRate(stats));
        entry(entries, "已淘汰键数", stats.get("evicted_keys"));
        entry(entries, "已过期键数", stats.get("expired_keys"));
        entry(entries, "累计连接数", stats.get("total_connections_received"));
        entry(entries, "拒绝连接数", rejected(stats.get("rejected_connections")));
        panel.add(new InfrastructureResourcePanelVO.Section(
                "stats", "实时统计", InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                entries, null, null, null, null));
    }

    private void addKeyspace(
            List<InfrastructureResourcePanelVO.Section> panel,
            Map<String, String> keyspace) {
        List<String> columns = Arrays.asList("库", "键数", "带过期", "平均 TTL(ms)");
        List<List<String>> rows = new ArrayList<>();
        if (keyspace != null) {
            List<String> names = new ArrayList<>(keyspace.keySet());
            Collections.sort(names);
            for (String name : names) {
                if (!name.startsWith("db")) {
                    continue;
                }
                Map<String, String> parsed = parseDbLine(keyspace.get(name));
                rows.add(Arrays.asList(
                        name,
                        parsed.getOrDefault("keys", "—"),
                        parsed.getOrDefault("expires", "—"),
                        parsed.getOrDefault("avg_ttl", "—")));
            }
        }
        panel.add(new InfrastructureResourcePanelVO.Section(
                "keyspace", "键空间", InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows,
                rows.isEmpty() ? "未取得键空间数据（可能库为空或 INFO 不可达）" : null));
    }

    /** db0:keys=12,expires=4,avg_ttl=0 → {keys:12, expires:4, avg_ttl:0}。 */
    static Map<String, String> parseDbLine(String value) {
        Map<String, String> parsed = new java.util.LinkedHashMap<>();
        if (value == null) {
            return parsed;
        }
        for (String pair : value.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                parsed.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return parsed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static void entry(
            List<InfrastructureResourcePanelVO.Entry> entries, String label, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        entries.add(new InfrastructureResourcePanelVO.Entry(
                label, value, null, InfrastructureResourcePanelVO.EntryState.NEUTRAL));
    }

    private static String modeText(String mode) {
        if (mode == null) {
            return null;
        }
        switch (mode) {
            case "standalone": return "单机";
            case "cluster": return "集群";
            case "sentinel": return "哨兵";
            default: return mode;
        }
    }

    private static String days(String value) {
        return value == null ? null : value + " 天";
    }

    private static String maxMemory(Map<String, String> memory) {
        String max = memory.get("maxmemory_human");
        String policy = memory.get("maxmemory_policy");
        if (max == null) {
            return null;
        }
        return "0B".equals(max) && policy != null ? "不设上限（" + policy + "）" : max;
    }

    private static String hitRate(Map<String, String> stats) {
        String hits = stats.get("keyspace_hits");
        String misses = stats.get("keyspace_misses");
        if (hits == null || misses == null
                || !hits.matches("\\d+") || !misses.matches("\\d+")) {
            return null;
        }
        long total = Long.parseLong(hits) + Long.parseLong(misses);
        if (total == 0) {
            return null;
        }
        return String.format(java.util.Locale.ROOT, "%.1f%%",
                Long.parseLong(hits) * 100.0 / total);
    }

    private static String rejected(String value) {
        if (value == null || !value.matches("\\d+")) {
            return null;
        }
        long count = Long.parseLong(value);
        return count == 0 ? "0（无拒绝）" : value;
    }
}

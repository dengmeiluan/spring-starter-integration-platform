package io.github.dengmeiluan.infra.detail;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureProviderType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSource;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerificationTarget;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionResolver;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 第五十六轮（Nacos 立项批次 3）：Nacos 服务实例面板——概览 KV（实例数/健康/
 * 健康率）+ 实例明细子表（实例 ID/IP/端口/健康/权重）。providerType=NACOS
 * 直连；ALIYUN/MSE 来源 fail-closed（与扫描器同纪律）。NamingService 工厂
 * seam 注入（与 InfrastructureNacosServiceResourceScanner 同款，测试传 fake）。
 *
 * <p><b>面板 VO 护栏（2026-11-21 波9）</b>：当前面板条目=结构事实（名称/状态/计数/
 * 实例明细），<b>无凭据字段是契约</b>——host/endpoint/账号/凭据的可见性由 MCP 侧按
 * {@code McpCredentialPolicy} 口径裁剪（对齐 McpToolInvoker 统一搜索投影处的同类注释），
 * 面板不经手那道裁剪；往本 provider 的面板 Entry 加 host/endpoint/账号/凭据类字段前
 * 必须同步评估 MCP 口径裁剪，否则面板就是绕过口径的旁路。
 */
@Component
public class InfrastructureNacosServiceDetailPanelProvider implements ResourceDetailPanelProvider, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureNacosServiceDetailPanelProvider.class);

    private static final long TTL_SECONDS = 60;
    /** Nacos 服务面板硬预算（2,000ms，与取消上下文剩余预算取较小值）。 */
    static final long PANEL_TIMEOUT_MS = 2_000L;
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
                        Thread thread = new Thread(runnable, "infra-nacos-panel-" + WORKER_SEQ.incrementAndGet());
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

    private final InfrastructureConnectionResolver resolver;
    private final InfrastructureModuleProperties properties;

    /** 测试 seam：默认 nacos-client 静态工厂。 */
    private NamingServiceFactory namingServiceFactory = NamingFactory::createNamingService;

    /** NamingService 工厂 seam（包私有，测试覆写）。 */
    interface NamingServiceFactory {
        NamingService create(Properties properties) throws NacosException;
    }

    void setNamingServiceFactory(NamingServiceFactory factory) {
        this.namingServiceFactory = factory;
    }

    public InfrastructureNacosServiceDetailPanelProvider(
            InfrastructureConnectionResolver resolver,
            InfrastructureModuleProperties properties) {
        if (resolver == null || properties == null) {
            throw new IllegalArgumentException("Nacos panel provider dependencies are required");
        }
        this.resolver = resolver;
        this.properties = properties;
    }

    @Override
    public Set<InfrastructureProductType> productTypes() {
        return Collections.singleton(InfrastructureProductType.NACOS);
    }

    @Override
    public Set<InfrastructureResourceType> supportedResourceTypes(
            InfrastructureProductType productType) {
        if (productType == InfrastructureProductType.NACOS) {
            return Collections.unmodifiableSet(EnumSet.of(InfrastructureResourceType.SERVICE));
        }
        return Collections.emptySet();
    }

    @Override
    public InfrastructureResourcePanelVO buildPanels(
            InfrastructureSource source, InfrastructureVerificationTarget target) {
        InfrastructureCancelContext.checkCancelled();
        if (source == null || target == null) {
            throw new UnsupportedOperationException("Nacos panels require a target");
        }
        if (target.getResourceType() != InfrastructureResourceType.SERVICE) {
            throw new UnsupportedOperationException("Nacos panels support SERVICE only");
        }
        if (source.getConnectionLocator() == null) {
            throw new InfrastructureCatalogException(
                    InfrastructureCatalogErrorCode.SOURCE_DISABLED);
        }
        return resolver.withResolvedConnection(source.getConnectionLocator(), connection -> {
            InfrastructureCancelContext.checkCancelled();
            if (connection == null) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            Map<String, String> fields = connection.getSafeFields();
            String host = fields.get("host");
            String port = fields.get("port");
            if (!hasText(host) || !digitsOnly(port)) {
                throw new InfrastructureCatalogException(
                        InfrastructureCatalogErrorCode.SOURCE_DISABLED);
            }
            final String serverAddr = host + ":" + port;
            final String namespace = trimToNull(fields.get("namespace"));
            final String username = trimToNull(fields.get("username"));
            String revealed = connection.supportsReveal("password")
                    ? connection.reveal("password") : null;
            char[] password = hasText(revealed) ? revealed.toCharArray() : new char[0];
            try {
                List<Instance> instances = fetchInstancesBounded(
                        source, target.getResourceName(), serverAddr, namespace, username, password);
                return buildPanel(target.getResourceName(),
                        instances == null ? Collections.<Instance>emptyList() : instances);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private List<Instance> fetchInstancesBounded(
            final InfrastructureSource source,
            final String serviceName,
            final String serverAddr,
            final String namespace,
            final String username,
            char[] sourcePassword) {
        InfrastructureCancelContext.checkCancelled();
        long configuredOpMs = properties.getVerification() == null
                ? PANEL_TIMEOUT_MS
                : Math.max(500L, properties.getVerification().getOperationTimeoutSeconds() * 1000L);
        long budgetMs = Math.min(Math.min(PANEL_TIMEOUT_MS, configuredOpMs),
                Math.max(1L, InfrastructureCancelContext.remainingMillis()));
        final int requestTimeoutMs = (int) Math.min(Integer.MAX_VALUE, Math.max(500L, budgetMs));

        final TaskSecret secret = new TaskSecret(sourcePassword);
        final AtomicReference<NamingService> namingRef = new AtomicReference<NamingService>();
        final AtomicBoolean shutDownOnce = new AtomicBoolean(false);
        final Runnable shutDownNaming = new Runnable() {
            @Override
            public void run() {
                NamingService current = namingRef.get();
                if (current != null && shutDownOnce.compareAndSet(false, true)) {
                    try {
                        current.shutDown();
                    } catch (Throwable ignored) {
                        // 关闭 NamingService 释放后台线程与长连接；清理异常绝不覆盖主返回/异常
                    }
                }
            }
        };

        Callable<List<Instance>> task = InfrastructureCancelContext.wrapCallable(
                new Callable<List<Instance>>() {
                    @Override
                    public List<Instance> call() throws Exception {
                        char[] pwd = secret.acquireForWorker();
                        if (pwd == null) {
                            return Collections.emptyList();
                        }
                        try {
                            InfrastructureCancelContext.checkCancelled();
                            Properties namingProperties = new Properties();
                            namingProperties.setProperty("serverAddr", serverAddr);
                            namingProperties.setProperty("namingRequestTimeout",
                                    String.valueOf(requestTimeoutMs));
                            if (namespace != null) {
                                namingProperties.setProperty("namespace", namespace);
                            }
                            if (username != null) {
                                namingProperties.setProperty("username", username);
                            }
                            if (pwd.length > 0) {
                                namingProperties.setProperty("password", new String(pwd));
                            }
                            NamingService naming = namingServiceFactory.create(namingProperties);
                            namingRef.set(naming);
                            if (InfrastructureCancelContext.isCancelled()) {
                                shutDownNaming.run();
                                InfrastructureCancelContext.checkCancelled();
                            }
                            return naming.getAllInstances(serviceName);
                        } finally {
                            shutDownNaming.run();
                            secret.releaseAndWipeFromWorker();
                        }
                    }
                });

        InfrastructureCancelContext.Scope cancelHook = InfrastructureCancelContext.register(shutDownNaming);
        Future<List<Instance>> future;
        try {
            future = panelExecutor.submit(task);
        } catch (RejectedExecutionException rejected) {
            cancelHook.close();
            shutDownNaming.run();
            secret.wipeIfNotStarted();
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_BUSY);
        }
        try {
            return future.get(budgetMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            shutDownNaming.run();
            InfrastructureCancelContext.checkCancelled();
            log.warn("[NACOS-SERVICE-PANEL] naming API timed out sourceKey={} service={} budgetMs={}",
                    source.getSourceKey(), serviceName, Long.valueOf(budgetMs));
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        } catch (InterruptedException ex) {
            future.cancel(true);
            shutDownNaming.run();
            Thread.currentThread().interrupt();
            InfrastructureCancelContext.checkCancelled();
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        } catch (CancellationException cancelled) {
            future.cancel(true);
            shutDownNaming.run();
            throw cancelled;
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof CancellationException) {
                throw (CancellationException) cause;
            }
            if (cause instanceof InfrastructureCatalogException) {
                throw (InfrastructureCatalogException) cause;
            }
            if (cause instanceof NacosException) {
                NacosException nacosEx = (NacosException) cause;
                log.warn("[NACOS-SERVICE-PANEL] naming API failed sourceKey={} service={} "
                                + "errCode={} msg={}", source.getSourceKey(),
                        serviceName, nacosEx.getErrCode(), nacosEx.getMessage());
                throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL);
        } finally {
            cancelHook.close();
            secret.wipeIfNotStarted();
        }
    }

    /** 每任务独立密码拷贝，避免超时取消时并发清零正在读取的数组。 */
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

    private InfrastructureResourcePanelVO buildPanel(
            String serviceName, List<Instance> instances) {
        int total = instances.size();
        int healthy = 0;
        for (Instance instance : instances) {
            if (instance.isHealthy()) {
                healthy += 1;
            }
        }
        String healthRate = total > 0
                ? Math.round(healthy * 100.0 / total) + "%" : "—";

        List<InfrastructureResourcePanelVO.Entry> overview = new ArrayList<>();
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "服务名", serviceName, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "实例数", String.valueOf(total), null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "健康实例", healthy + " / " + total, null,
                total > 0 && healthy == total
                        ? InfrastructureResourcePanelVO.EntryState.OK
                        : total > 0 ? InfrastructureResourcePanelVO.EntryState.WARN
                            : InfrastructureResourcePanelVO.EntryState.NEUTRAL));
        overview.add(new InfrastructureResourcePanelVO.Entry(
                "健康率", healthRate, null,
                InfrastructureResourcePanelVO.EntryState.NEUTRAL));

        List<String> columns = Arrays.asList("实例 ID", "IP", "端口", "健康", "权重");
        List<List<String>> rows = new ArrayList<>();
        for (Instance instance : instances) {
            rows.add(Arrays.asList(
                    nullSafe(instance.getInstanceId()),
                    nullSafe(instance.getIp()),
                    instance.getPort() > 0 ? String.valueOf(instance.getPort()) : "—",
                    instance.isHealthy() ? "健康" : "不健康",
                    String.valueOf(instance.getWeight())));
        }

        List<InfrastructureResourcePanelVO.Section> sections = new ArrayList<>();
        sections.add(new InfrastructureResourcePanelVO.Section(
                "overview", "服务概览",
                InfrastructureResourcePanelVO.SectionType.KV_TABLE,
                overview, null, null, null, null));
        sections.add(new InfrastructureResourcePanelVO.Section(
                "instances", "实例明细",
                InfrastructureResourcePanelVO.SectionType.CHILD_TABLE,
                null, null, columns, rows,
                instances.isEmpty() ? "服务存在但当前无实例" : null));
        return new InfrastructureResourcePanelVO(
                "NACOS_SERVICE", System.currentTimeMillis(), TTL_SECONDS, sections);
    }

    private static String nullSafe(String value) {
        return value == null || value.trim().isEmpty() ? "—" : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static boolean digitsOnly(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (char c : value.toCharArray()) {
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

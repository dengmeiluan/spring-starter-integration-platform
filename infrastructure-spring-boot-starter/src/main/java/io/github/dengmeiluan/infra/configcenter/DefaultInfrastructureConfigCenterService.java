package io.github.dengmeiluan.infra.configcenter;

import io.github.dengmeiluan.infra.audit.InfraSecurityAuditRecord;
import io.github.dengmeiluan.infra.audit.InfraSecurityAuditService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureSafeText;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureConfigCenterProperties;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.core.EnvironmentDomains;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.MseNacosGateway;
import io.github.dengmeiluan.infra.core.NacosDataPlaneClient;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mcp.McpCallContext;
import io.github.dengmeiluan.infra.model.MseNamespace;
import io.github.dengmeiluan.infra.model.NacosConfigHistoryItem;
import io.github.dengmeiluan.infra.model.NacosConfigListenerItem;
import io.github.dengmeiluan.infra.model.NacosConfigMetadata;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.security.AliyunCredentialDomain;
import io.github.dengmeiluan.infra.security.IpAllowlistMatcher;
import io.github.dengmeiluan.infra.security.TrustedClientIpResolver;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 服务配置中心默认实现。
 *
 * <p>编排纪律（逐条来自失败模式）：
 * <ol>
 *   <li><b>先解析可见命名空间，再碰数据面</b>：未登记的 namespaceId 一律拒绝，
 *       绝不把它拼进数据面 URL——否则入参被当成可信凭据；</li>
 *   <li><b>不解析、不过滤</b>：数据面返回多少 Data ID 就列多少，不认识的格式照样列；</li>
 *   <li><b>失败即异常</b>：数据面超时抛 {@code DATA_PLANE_TIMEOUT}，绝不 catch 成空列表。</li>
 * </ol>
 */
@Slf4j
public class DefaultInfrastructureConfigCenterService implements InfrastructureConfigCenterService {

    /** 分组名等于它即视为 public 分组（大小写不敏感）。 */
    static final String PUBLIC_GROUP = "DEFAULT_GROUP";
    /**
     * 「全分组」通配。客户端（{@code DefaultInfrastructureNacosDataPlaneClient} 的
     * {@code WILDCARD_GROUP}）把它翻译成「请求不带 group 参数」，即 Nacos 的全分组语义。
     *
     * <p>2026-11-17 宿主实测：这里原来在 group 为空时传 {@code null}，而客户端坐标校验
     * 要求 group 必须是合法坐标或该通配符，{@code null} 直接抛
     * {@code SOURCE_REGISTRATION_INVALID}——生产表现是「取配置列表 19ms 就返回 504
     * 数据面超时」，把排查引向完全错误的方向。
     */
    static final String ALL_GROUPS = "*";

    /**
     * 生产域判定统一委托 {@link EnvironmentDomains#isProductionDomain(String)}：
     * 白名单 DEV/QA/UAT 为测试，其余（含 prod/prd/production/intl-prd/spider/staging/pre/gray/未知）
     * 一律 fail-closed 按生产对待。
     */
    private static boolean isProductionEnvironment(String environment) {
        return EnvironmentDomains.isProductionDomain(environment);
    }

    /**
     * 当前环境下读取/对比配置时是否对密钥类键与 URL 内嵌凭据脱敏：
     * 默认仅生产域（{@code maskProductionSecrets=true}）脱敏，显式开启 {@code maskAllSecrets=true} 时扩展至全环境。
     */
    private boolean shouldMaskSecrets(String environment) {
        return properties != null && (properties.isMaskAllSecrets()
                || (properties.isMaskProductionSecrets() && isProductionEnvironment(environment)));
    }

    private static final int MAX_PAGE_SIZE = 200;
    private static final int DEFAULT_PAGE_SIZE = 50;
    /** 历史查询分页：默认 10（一次看十个版本已够排障），上限对齐数据面客户端的硬上限。 */
    private static final int HISTORY_DEFAULT_PAGE_SIZE = 10;
    private static final int HISTORY_MAX_PAGE_SIZE = 100;

    private final InfrastructureConfigCenterProperties properties;
    private final InfrastructureModuleProperties moduleProperties;
    private final MseNacosGateway gateway;
    private final NacosDataPlaneClient dataPlaneClient;
    /**
     * 发布内部审计（2026-11-21 写路径）。可为 null：旧构造器/既有测试替身不带审计，
     * 此时 publish 照常工作、只是不记 INTERNAL 账（HTTP 切面的 enrichment 审计仍在）。
     */
    private final InfrastructureConfigPublishAuditService publishAudit;
    /** 统一安全审计与安全上下文（2026-12-08 W3 可选软注入，不破坏既有构造器）。 */
    private volatile InfraSecurityAuditService securityAuditService;
    private volatile InfrastructureSecurityContext securityContext;

    @Autowired(required = false)
    public void setSecurityAuditService(InfraSecurityAuditService securityAuditService) {
        this.securityAuditService = securityAuditService;
    }

    @Autowired(required = false)
    public void setSecurityContext(InfrastructureSecurityContext securityContext) {
        this.securityContext = securityContext;
    }

    /** 分组索引缓存（单飞构建 + 30s 短 TTL + 有界并行翻页，控延迟在 500ms 内）。 */
    private final Object groupIndexLock = new Object();
    private volatile java.util.List<InfrastructureConfigGroupVO> groupIndexCache;
    private volatile long groupIndexCachedAt;
    private volatile CompletableFuture<java.util.List<InfrastructureConfigGroupVO>> groupIndexInFlight;
    /** 索引 TTL：30s。新建分组最多延迟一个 TTL 出现，VO 里带 staleAfterMillis 如实告知。 */
    private static final long GROUP_INDEX_TTL_MS = 30_000L;
    /** 索引构建时每命名空间最多翻多少页（×200）——防 total 异常时失控。 */
    private static final int GROUP_INDEX_MAX_PAGES = 40;

    /** scope=ALL 时 MSE OpenAPI 命名空间发现短缓存（60s），避免每次请求重复打 MSE OpenAPI。 */
    private static final long NAMESPACE_DISCOVERY_TTL_MS = 60_000L;
    private volatile DiscoveredNamespaces discoveredNamespacesCache;

    /** diff 并发拉取预算（≤1.8s，确保 2s SLA 内有余量给 diff 算法与脱敏）。 */
    private static final long DIFF_FETCH_BUDGET_MS = 1800L;

    /** 有界 I/O 并发池：服务 listGroups 并行翻页与 diff 双侧并发读取（daemon 线程不阻断停机）。 */
    private static final ExecutorService CONFIG_IO_POOL = Executors.newFixedThreadPool(6, new ThreadFactory() {
        private int index = 0;
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "infra-config-io-" + (++index));
            thread.setDaemon(true);
            return thread;
        }
    });

    private static final class DiscoveredNamespaces {
        final long cachedAt;
        final String instanceSignature;
        final List<NamespaceRef> refs;

        DiscoveredNamespaces(long cachedAt, String instanceSignature, List<NamespaceRef> refs) {
            this.cachedAt = cachedAt;
            this.instanceSignature = instanceSignature;
            this.refs = refs;
        }
    }

    /*
     * ── 命名空间配置条数（2026-11-23 v3.2）──────────────────────────────────
     * 前端此前为每个 configCount<0 的空间各发一次 /configs?pageSize=1（N 个 HTTP +
     * N 次数据面往返）。这里改服务端一次并发取 total：固定 4 路、总预算 800ms，
     * 超时/失败项如实 -1（未知，不是 0），成功结果缓存 60s。线程为 daemon——
     * 宿主停机不因计数任务挂住。
     */
    private static final ExecutorService CONFIG_COUNT_POOL = Executors.newFixedThreadPool(4, new ThreadFactory() {
        private int index = 0;
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "infra-config-count-" + (++index));
            thread.setDaemon(true);
            return thread;
        }
    });
    private static final long CONFIG_COUNT_BUDGET_MS = 800L;
    private static final long CONFIG_COUNT_TTL_MS = 60_000L;
    private volatile Map<String, Integer> configCountCache;
    private volatile long configCountCachedAt;

    /*
     * ── 配置→资源位置反查（2026-11-22）────────────────────────────────────────
     *
     * 事实源是资源目录（infra_resource_catalog 位置行），三个协作者（catalog mapper /
     * 授权 policy / 运行时 origin）都属资源域。配置中心可以单独开门
     * （infrastructure.config-center.enabled=true 而资源目录未装配），因此协作者经
     * {@link #setCatalogLookup} 可选注入——任一缺席即整个上下文为 null，反查按
     * 「不可达」诚实降级（accessible=false），不伪造空引用列表。
     */
    /** 反查协作者束（三件全到位才可查；volatile：装配期一次写入，查询路径只读）。 */
    private static final class CatalogLookup {
        final InfrastructureResourceCatalogMapper mapper;
        final InfrastructureResourcePolicy policy;
        final InfrastructureCatalogRuntime runtime;

        CatalogLookup(InfrastructureResourceCatalogMapper mapper,
                      InfrastructureResourcePolicy policy,
                      InfrastructureCatalogRuntime runtime) {
            this.mapper = mapper;
            this.policy = policy;
            this.runtime = runtime;
        }
    }

    private volatile CatalogLookup catalogLookup;
    /** 反查上限护栏：默认 20、上限 50（与 search-content 的 REST 侧同档）。 */
    private static final int REFERENCING_DEFAULT_LIMIT = 20;
    private static final int REFERENCING_MAX_LIMIT = 50;

    /**
     * 注入资源目录反查上下文（自动装配层调用，可缺省）。任一协作者缺席视为目录未装配
     * ——半套装上下文比没有更危险（权限链缺一环就是旁路），整束降级为 null。
     */
    public void setCatalogLookup(InfrastructureResourceCatalogMapper catalogMapper,
                                 InfrastructureResourcePolicy resourcePolicy,
                                 InfrastructureCatalogRuntime catalogRuntime) {
        this.catalogLookup = catalogMapper == null || resourcePolicy == null
                || catalogRuntime == null
                ? null
                : new CatalogLookup(catalogMapper, resourcePolicy, catalogRuntime);
    }

    @Override
    public InfrastructureConfigReferencingResourcesVO listReferencingResources(
            String namespaceId, String group, String dataId, int limit,
            InfrastructureAccessScope access) {
        // 目录上下文未装配（配置中心单独开门 / 宿主替换实现）：不可达，不伪造
        CatalogLookup lookup = catalogLookup;
        if (lookup == null) {
            return InfrastructureConfigReferencingResourcesVO.inaccessible();
        }
        /*
         * 无资源读权限（infra:resource-locator:view 缺失）：空列表 + accessible=false
         * 诚实降级而不是 403——配置查看权（infra:config:view）端点层已过，这里双权缺
         * 资源侧时如实说「无资源读权限」，与「确实没有引用」（accessible=true 空列表）
         * 必须可区分。
         */
        if (access == null || !access.isViewAllowed()) {
            return InfrastructureConfigReferencingResourcesVO.inaccessible();
        }
        int size = limit <= 0 ? REFERENCING_DEFAULT_LIMIT
                : Math.min(limit, REFERENCING_MAX_LIMIT);
        String trimmedDataId = dataId == null ? "" : dataId.trim();
        try {
            /*
             * 授权判据链复用（不自造）：policy.allowedCatalogScope(SEARCH, 全类型) 与
             * locator 服务 options()/search() 同一条链——生产观测开关、provider/product
             * 支持矩阵、位置白名单全部走原有裁决；再经 mapper 的授权来源键预解析
             * （selectAuthorizedSourceKeys，V7 半连接判例）下推到反查 SQL。
             */
            java.util.List<InfrastructureAllowedLocation> allowed =
                    lookup.policy.allowedCatalogScope(
                            access, InfrastructureCatalogAction.SEARCH,
                            java.util.EnumSet.allOf(InfrastructureResourceType.class));
            java.util.List<String> authzSourceKeys = allowed.isEmpty()
                    ? java.util.Collections.<String>emptyList()
                    : lookup.mapper.selectAuthorizedSourceKeys(
                            lookup.runtime.origin(), allowed);
            if (authzSourceKeys == null) {
                return InfrastructureConfigReferencingResourcesVO.failed(
                        InfrastructureConfigReferencingResourcesVO.ERROR_LOOKUP_FAILED);
            }
            java.util.List<String> safeKeys = new java.util.ArrayList<String>(
                    authzSourceKeys.size());
            for (String key : authzSourceKeys) {
                String trimmed = key == null ? null : key.trim();
                if (trimmed != null && !trimmed.isEmpty()) {
                    safeKeys.add(trimmed);
                }
            }
            if (safeKeys.isEmpty()) {
                // 有权限但授权来源集为空：accessible=true 空列表——确实没有可反查的来源
                return new InfrastructureConfigReferencingResourcesVO(
                        true, false, null,
                        java.util.Collections
                                .<InfrastructureConfigReferencingResourcesVO.Item>emptyList());
            }
            // 取 size+1 判 truncated（selectAdoptionGroups 同判例），超限截到 size
            java.util.List<InfrastructureConfigReferencingResourcesVO.Item> rows =
                    lookup.mapper.selectReferencingResources(
                            lookup.runtime.origin(),
                            trimToNull(namespaceId), trimToNull(group), trimmedDataId,
                            java.util.Collections.unmodifiableList(safeKeys), size + 1);
            if (rows == null) {
                return InfrastructureConfigReferencingResourcesVO.failed(
                        InfrastructureConfigReferencingResourcesVO.ERROR_LOOKUP_FAILED);
            }
            boolean truncated = rows.size() > size;
            java.util.List<InfrastructureConfigReferencingResourcesVO.Item> resources =
                    truncated
                            ? rows.subList(0, size)
                            : rows;
            return new InfrastructureConfigReferencingResourcesVO(
                    true, truncated, null,
                    java.util.Collections.unmodifiableList(
                            new java.util.ArrayList<>(resources)));
        } catch (InfrastructureCatalogException ex) {
            // 授权链/目录自身的裁决异常（如 CATALOG_NOT_READY）：目录侧不可达，不 500
            log.warn("[ConfigCenter] 引用资源反查目录不可达 dataIdDigest={} code={}",
                    Integer.toHexString(String.valueOf(trimmedDataId).hashCode()),
                    ex.getErrorCode());
            return InfrastructureConfigReferencingResourcesVO.inaccessible();
        } catch (RuntimeException ex) {
            // fail-closed：查询异常不 500——空列表 + 降级码，文案过脱敏（relatedConnections 判例）
            log.warn("[ConfigCenter] 引用资源反查降级 ex={}: {}",
                    ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            return InfrastructureConfigReferencingResourcesVO.failed(
                    InfrastructureConfigReferencingResourcesVO.ERROR_LOOKUP_FAILED);
        }
    }

    /** 空白串归 null（SQL <if> 按空串跳过过滤维）；非空白 trim 后返回。 */
    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public DefaultInfrastructureConfigCenterService(
            InfrastructureConfigCenterProperties properties,
            InfrastructureModuleProperties moduleProperties,
            MseNacosGateway gateway,
            NacosDataPlaneClient dataPlaneClient) {
        this(properties, moduleProperties, gateway, dataPlaneClient, null);
    }

    public DefaultInfrastructureConfigCenterService(
            InfrastructureConfigCenterProperties properties,
            InfrastructureModuleProperties moduleProperties,
            MseNacosGateway gateway,
            NacosDataPlaneClient dataPlaneClient,
            InfrastructureConfigPublishAuditService publishAudit) {
        this.properties = properties;
        this.moduleProperties = moduleProperties;
        this.gateway = gateway;
        this.dataPlaneClient = dataPlaneClient;
        this.publishAudit = publishAudit;
    }

    @Override
    public List<InfrastructureConfigNamespaceVO> listNamespaces() {
        String scope = properties.getScope() == null
                ? InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED.name()
                : properties.getScope().name();
        Map<String, InfrastructureConfigNamespaceVO> visible = new LinkedHashMap<String, InfrastructureConfigNamespaceVO>();
        for (NamespaceRef ref : resolveVisibleNamespaces()) {
            visible.put(ref.namespaceId, InfrastructureConfigNamespaceVO.builder()
                    .namespaceId(ref.namespaceId)
                    .namespaceName(ref.namespaceName)
                    .environment(ref.environment)
                    // 计数在 Task 4 由 countConfigs 填充；这里先 -1（未知），不是 0
                    .configCount(-1)
                    .scope(scope)
                    .build());
        }
        return new ArrayList<InfrastructureConfigNamespaceVO>(visible.values());
    }

    @Override
    public Map<String, Integer> configCounts() {
        return configCounts(false);
    }

    /**
     * {@code bypassCache=true}（页面「刷新」）：跳过 60s 缓存重取真实条数。
     * 2026-11-24 用户实报「配置中心一直无法刷新最新同步结果」——条数/分组索引
     * 都有 60s 缓存，而刷新按钮此前没有任何穿透手段，按了等于没按。
     */
    @Override
    public Map<String, Integer> configCounts(boolean bypassCache) {
        if (bypassCache) {
            discoveredNamespacesCache = null;
        }
        Map<String, Integer> cached = bypassCache ? null : configCountCache;
        long now = System.currentTimeMillis();
        if (cached != null && now - configCountCachedAt <= CONFIG_COUNT_TTL_MS) {
            return new LinkedHashMap<String, Integer>(cached);
        }
        List<NamespaceRef> refs = resolveVisibleNamespaces();
        List<Callable<Integer>> tasks = new ArrayList<Callable<Integer>>(refs.size());
        for (final NamespaceRef ref : refs) {
            tasks.add(new Callable<Integer>() {
                @Override
                public Integer call() {
                    try {
                        PageFetch page = fetchPage(ref, null, null, 1, 1);
                        if (page == null || page.totalCount < 0) {
                            return Integer.valueOf(-1);
                        }
                        return Integer.valueOf((int) Math.min(Integer.MAX_VALUE, page.totalCount));
                    } catch (RuntimeException ex) {
                        // 计数是增强信息：单个空间失败不连坐，也不把「没拿到」写成 0。
                        log.debug("[config-count] namespace={} 计数不可得: {}", ref.namespaceId, ex.toString());
                        return Integer.valueOf(-1);
                    }
                }
            });
        }
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        try {
            List<Future<Integer>> futures = CONFIG_COUNT_POOL.invokeAll(
                    tasks, CONFIG_COUNT_BUDGET_MS, TimeUnit.MILLISECONDS);
            for (int i = 0; i < refs.size(); i++) {
                int value = -1;
                try {
                    Future<Integer> future = futures.get(i);
                    if (future != null && !future.isCancelled()) {
                        Integer fetched = future.get();
                        value = fetched == null ? -1 : fetched.intValue();
                    }
                } catch (CancellationException ex) {
                    value = -1;
                } catch (ExecutionException ex) {
                    value = -1;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    value = -1;
                }
                counts.put(refs.get(i).namespaceId, Integer.valueOf(value));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            for (NamespaceRef ref : refs) {
                counts.put(ref.namespaceId, Integer.valueOf(-1));
            }
        }
        boolean anyKnown = false;
        for (Integer value : counts.values()) {
            if (value != null && value.intValue() >= 0) {
                anyKnown = true;
                break;
            }
        }
        if (anyKnown) {
            configCountCache = counts;
            configCountCachedAt = System.currentTimeMillis();
        }
        return counts;
    }

    @Override
    public PageResult<InfrastructureConfigEntryVO> listConfigs(
            String namespaceId, String group, String keyword, int pageNum, int pageSize) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (!groupVisible(group)) {
            // 未在 groups 白名单里的分组一律不可见（不是「默认展开」——这是可见性开关，不是排序偏好）
            return new PageResult<InfrastructureConfigEntryVO>(0,
                    Collections.<InfrastructureConfigEntryVO>emptyList());
        }
        int page = pageNum <= 0 ? 1 : pageNum;
        int size = pageSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);

        // keyword 必须下推给数据面（走 browseConfigs 的模糊检索词）：
        // 取页后在内存里过滤会漏掉「第一页没有但后面有」的命中项。
        PageFetch fetched = fetchPage(ref, group, keyword, page, size);
        List<NacosConfigMetadata> metadata = fetched.items;
        List<InfrastructureConfigEntryVO> records = new ArrayList<InfrastructureConfigEntryVO>();
        for (NacosConfigMetadata item : metadata) {
            if (item == null || isBlank(item.getDataId())) {
                continue;
            }
            if (!groupVisible(item.getGroup())) {
                continue;
            }
            records.add(InfrastructureConfigEntryVO.builder()
                    .dataId(item.getDataId())
                    .group(item.getGroup())
                    .format(item.getFormat())
                    .publicGroup(isPublicGroup(item.getGroup()))
                    .sizeBytes(null)
                    // 2026-11-21 最近变更列：数据面 list 回了 md5/mtime 就透传，没给保持 null
                    .md5(item.getMd5())
                    .lastModifiedMillis(item.getLastModifiedMillis())
                    .build());
        }
        // total 用数据面声明的真实总数；数据面没给（-1）时回退本页长度并显式标记不可信——
        // 绝不让一个「猜出来的总数」冒充真值（调用方据此判断还有没有下一页）。
        long total = fetched.totalCount >= 0 ? fetched.totalCount : records.size();
        PageResult<InfrastructureConfigEntryVO> result =
                new PageResult<InfrastructureConfigEntryVO>(total, records);
        result.setTotalReliable(fetched.totalCount >= 0);
        return result;
    }

    private static final class RawConfig {
        final String body;
        final int sizeBytes;
        final boolean truncated;
        final String format;

        RawConfig(String body, int sizeBytes, boolean truncated, String format) {
            this.body = body;
            this.sizeBytes = sizeBytes;
            this.truncated = truncated;
            this.format = format;
        }
    }

    private RawConfig readRawConfig(NamespaceRef ref, String resolvedGroup, String dataId) {
        if (isBlank(dataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (!groupVisible(resolvedGroup)) {
            // 未在白名单的分组连原文都读不到：可见性开关必须同时管住「列表」与「原文」
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String content;
        try {
            // 浏览语义：任意 Data ID 都要能读（连接语义会拒绝非 *_conn.* 的 Data ID）
            content = dataPlaneClient.readConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId, resolvedGroup, dataId);
        } catch (RuntimeException ex) {
            throw translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (content == null) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        int maxChars = properties.getMaxContentChars() <= 0 ? 512 * 1024 : properties.getMaxContentChars();
        boolean truncated = content.length() > maxChars;
        String body = truncated ? content.substring(0, maxChars) : content;
        return new RawConfig(body, content.length(), truncated, formatOf(dataId));
    }

    @Override
    public InfrastructureConfigContentVO getConfig(String namespaceId, String group, String dataId) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        String resolvedGroup = isBlank(group) ? PUBLIC_GROUP : group;
        RawConfig raw = readRawConfig(ref, resolvedGroup, dataId);
        String body = raw.body;
        // 生产命名空间默认脱敏（见 ConfigSecretMasker 的类注释：配置原文不能成为
        // 「凭据不外泄」这条纪律的旁路）。
        boolean masked = false;
        if (shouldMaskSecrets(ref.environment)) {
            String maskedBody = ConfigSecretMasker.mask(body);
            masked = !maskedBody.equals(body);
            body = maskedBody;
        }
        return InfrastructureConfigContentVO.builder()
                .namespaceId(ref.namespaceId)
                .group(resolvedGroup)
                .dataId(dataId)
                .format(raw.format)
                .content(body)
                .sizeBytes(raw.sizeBytes)
                .truncated(raw.truncated)
                .publicGroup(isPublicGroup(resolvedGroup))
                .masked(masked)
                .build();
    }

    // ── 跨环境对比 ──────────────────────────────────────────────────────────

    @Override
    public InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId) {
        // 六参 = 既有口径（两开关全关），委托到九参真实现——默认行为零变化
        return diffConfig(leftNamespaceId, leftGroup, leftDataId,
                rightNamespaceId, rightGroup, rightDataId, false, false);
    }

    @Override
    public InfrastructureConfigDiffVO diffConfig(
            String leftNamespaceId, String leftGroup, String leftDataId,
            String rightNamespaceId, String rightGroup, String rightDataId,
            boolean ignoreWhitespace, boolean ignoreComments) {
        final NamespaceRef leftRef = requireVisibleNamespace(leftNamespaceId);
        final NamespaceRef rightRef = requireVisibleNamespace(rightNamespaceId);
        if (isBlank(leftDataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }

        final Pairing pairing = resolvePairing(leftRef, leftGroup, leftDataId,
                rightRef, rightGroup, rightDataId);
        if (!pairing.paired) {
            // 配不上 ≠ 无差异。这里必须显式返回 paired=false，让页面/MCP 说「未配对」，
            // 而不是返回一个空的 diff 列表让人误以为两边一样。
            return InfrastructureConfigDiffVO.builder()
                    .paired(false)
                    .pairingRule("NONE")
                    .leftNamespaceId(leftRef.namespaceId)
                    .leftEnvironment(leftRef.environment)
                    .leftGroup(pairing.leftGroup)
                    .leftDataId(leftDataId)
                    .rightNamespaceId(rightRef.namespaceId)
                    .rightEnvironment(rightRef.environment)
                    .rightGroup(pairing.rightGroup)
                    .rightDataId(pairing.rightDataId)
                    .lines(Collections.<InfrastructureConfigDiffVO.DiffLineVO>emptyList())
                    .build();
        }

        // 并发拉取左右两侧未脱敏原文（总预算 ≤1.8s），满足 2s 端到端 SLA。
        CompletableFuture<RawConfig> leftFuture = CompletableFuture.supplyAsync(
                () -> readRawConfig(leftRef, pairing.leftGroup, leftDataId), CONFIG_IO_POOL);
        CompletableFuture<RawConfig> rightFuture = CompletableFuture.supplyAsync(
                () -> readRawConfig(rightRef, pairing.rightGroup, pairing.rightDataId), CONFIG_IO_POOL);

        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DIFF_FETCH_BUDGET_MS);
        RawConfig leftRaw = awaitWithinBudget(leftFuture, rightFuture, deadlineNanos);
        RawConfig rightRaw = awaitWithinBudget(rightFuture, leftFuture, deadlineNanos);

        // 先在未脱敏原文上做结构化 KV diff：比较基于原文 SHA-256，但所有出参值强制过 ConfigSecretMasker，
        // 绝不泄露明文凭据，同时用 valueDiffMasked=true 准确报告两侧不同的密文差异。
        InfrastructureConfigDiffVO.KeyDiffVO keyDiff = ConfigDiffEngine.diffKeys(
                leftRaw.format, leftRaw.body, rightRaw.format, rightRaw.body);

        // 对比两侧的凭据口径必须一致：只要任一侧启用脱敏（默认全环境启用），两侧行级展示原文都脱敏。
        String leftContent = leftRaw.body;
        String rightContent = rightRaw.body;
        if (shouldMaskSecrets(leftRef.environment) || shouldMaskSecrets(rightRef.environment)) {
            leftContent = ConfigSecretMasker.mask(leftContent);
            rightContent = ConfigSecretMasker.mask(rightContent);
        }

        // 2026-11-21 R149：开关只影响「算不算差异」；行文本出参仍是两侧原文（引擎语义）
        List<ConfigDiffEngine.DiffLine> raw = ConfigDiffEngine.diff(
                leftContent, rightContent, ignoreWhitespace, ignoreComments);
        ConfigDiffEngine.Summary summary = ConfigDiffEngine.summarize(raw);
        List<InfrastructureConfigDiffVO.DiffLineVO> lines =
                new ArrayList<InfrastructureConfigDiffVO.DiffLineVO>();
        for (ConfigDiffEngine.DiffLine line : raw) {
            lines.add(InfrastructureConfigDiffVO.DiffLineVO.builder()
                    .kind(line.kind.name())
                    .leftNumber(line.leftNumber)
                    .rightNumber(line.rightNumber)
                    .left(line.left)
                    .right(line.right)
                    .build());
        }
        return InfrastructureConfigDiffVO.builder()
                .paired(true)
                .pairingRule(pairing.rule)
                .leftNamespaceId(leftRef.namespaceId)
                .leftEnvironment(leftRef.environment)
                .leftGroup(pairing.leftGroup)
                .leftDataId(leftDataId)
                .rightNamespaceId(rightRef.namespaceId)
                .rightEnvironment(rightRef.environment)
                .rightGroup(pairing.rightGroup)
                .rightDataId(pairing.rightDataId)
                .addedLines(summary.added)
                .removedLines(summary.removed)
                .changedLines(summary.changed)
                .identical(summary.identical())
                .truncated(leftRaw.truncated || rightRaw.truncated)
                .lines(lines)
                .keyDiff(keyDiff)
                .build();
    }

    private <T> T awaitWithinBudget(
            CompletableFuture<T> primary,
            CompletableFuture<?> sibling,
            long deadlineNanos) {
        long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
        try {
            return primary.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            primary.cancel(true);
            if (sibling != null) {
                sibling.cancel(true);
            }
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            primary.cancel(true);
            if (sibling != null) {
                sibling.cancel(true);
            }
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT, ex);
        } catch (ExecutionException ex) {
            if (sibling != null) {
                sibling.cancel(true);
            }
            Throwable cause = ex.getCause();
            if (cause instanceof InfrastructureConfigCenterException) {
                throw (InfrastructureConfigCenterException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw translate((RuntimeException) cause, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
            }
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND, cause);
        }
    }

    /** 配对结果：右侧到底看哪一条、依据什么规则。 */
    private static final class Pairing {
        final boolean paired;
        final String rule;
        final String leftGroup;
        final String rightGroup;
        final String rightDataId;

        Pairing(boolean paired, String rule, String leftGroup, String rightGroup, String rightDataId) {
            this.paired = paired;
            this.rule = rule;
            this.leftGroup = leftGroup;
            this.rightGroup = rightGroup;
            this.rightDataId = rightDataId;
        }
    }

    private Pairing resolvePairing(
            NamespaceRef leftRef, String leftGroup, String leftDataId,
            NamespaceRef rightRef, String rightGroup, String rightDataId) {
        String resolvedLeftGroup = isBlank(leftGroup) ? PUBLIC_GROUP : leftGroup;
        String resolvedRightGroup = isBlank(rightGroup) ? PUBLIC_GROUP : rightGroup;

        if (!isBlank(rightDataId)) {
            // 手动指认：不再猜，用户说了算
            return new Pairing(true, "MANUAL", resolvedLeftGroup, resolvedRightGroup, rightDataId);
        }
        // 自动配对：右侧候选集里找严格同名，再找环境归一化后同名
        /*
         * 2026-11-18 线上修复（两个独立缺陷，都会让「跨环境对比」不可用）：
         * ① **分组用错**：此前配对成功后一律拿 resolvedRightGroup（未指定时 = DEFAULT_GROUP）
         *    去取右侧原文，而数据面返回的真实分组是 `public` 这类名字 → getConfig 必然
         *    CONFIG_NOT_FOUND，用户侧表现为「对比未能完成」（实测 111ms 就失败，不是超时）。
         *    正确做法是**跟着候选取它自己的 group**。
         * ② **候选集只扫第一页**：原实现 `fetchItems(..., 1, MAX_PAGE_SIZE)` 只取 200 条，
         *    而 uat 406 条、prd 443 条，排在后面的配置永远配不上。改为逐页扫到命中或扫尽。
         */
        String normalizedLeft = ConfigDiffEngine.normalizeDataId(leftDataId, leftRef.environment);
        String exact = null;
        String exactGroup = null;
        String normalized = null;
        String normalizedGroup = null;
        for (int page = 1; page <= GROUP_INDEX_MAX_PAGES && exact == null; page++) {
            PageFetch fetched = fetchPage(rightRef, null, null, page, MAX_PAGE_SIZE);
            List<NacosConfigMetadata> candidates = fetched.items;
            if (candidates == null || candidates.isEmpty()) {
                break;
            }
            for (NacosConfigMetadata candidate : candidates) {
                if (candidate == null || isBlank(candidate.getDataId())) {
                    continue;
                }
                if (candidate.getDataId().equals(leftDataId)) {
                    if (exact == null) {
                        exact = candidate.getDataId();
                        exactGroup = candidate.getGroup();
                    }
                    if (resolvedRightGroup.equalsIgnoreCase(candidate.getGroup())) {
                        exactGroup = candidate.getGroup();
                        break;
                    }
                } else if (normalized == null
                        && normalizedLeft.equals(ConfigDiffEngine.normalizeDataId(
                                candidate.getDataId(), rightRef.environment))) {
                    normalized = candidate.getDataId();
                    normalizedGroup = candidate.getGroup();
                }
            }
            if (candidates.size() < MAX_PAGE_SIZE) {
                break;
            }
        }
        if (exact != null) {
            return new Pairing(true, "EXACT", resolvedLeftGroup, exactGroup, exact);
        }
        if (normalized != null) {
            return new Pairing(true, "ENVIRONMENT_NORMALIZED",
                    resolvedLeftGroup, normalizedGroup, normalized);
        }
        return new Pairing(false, "NONE", resolvedLeftGroup, resolvedRightGroup, null);
    }

    // ── 命名空间可见性 ──────────────────────────────────────────────────────

    /** 可见命名空间的内部引用：解析结果 + 数据面寻址所需字段。 */
    static final class NamespaceRef {
        final String namespaceId;
        final String namespaceName;
        final String environment;
        final String serverAddress;
        final String instanceId;
        final AliyunCredentialDomain domain;

        NamespaceRef(String namespaceId, String namespaceName, String environment,
                     String serverAddress, String instanceId, AliyunCredentialDomain domain) {
            this.namespaceId = namespaceId;
            this.namespaceName = namespaceName;
            this.environment = environment;
            this.serverAddress = serverAddress;
            this.instanceId = instanceId;
            this.domain = domain;
        }
    }

    private List<NamespaceRef> resolveVisibleNamespaces() {
        InfrastructureConfigCenterProperties.ConfigCenterScope scope = properties.getScope() == null
                ? InfrastructureConfigCenterProperties.ConfigCenterScope.REGISTERED
                : properties.getScope();

        if (scope == InfrastructureConfigCenterProperties.ConfigCenterScope.ALL) {
            List<DataPlaneInstance> instances = dataPlaneInstances();
            String signature = instancesSignature(instances);
            DiscoveredNamespaces cached = discoveredNamespacesCache;
            long now = System.currentTimeMillis();
            if (cached != null && signature.equals(cached.instanceSignature)
                    && now - cached.cachedAt <= NAMESPACE_DISCOVERY_TTL_MS) {
                return cached.refs;
            }
            List<NamespaceRef> refs = new ArrayList<NamespaceRef>();
            for (DataPlaneInstance instance : instances) {
                for (MseNamespace discovered : discoverNamespaces(instance)) {
                    if (discovered == null || isBlank(discovered.getNamespaceId())) {
                        continue;
                    }
                    refs.add(new NamespaceRef(discovered.getNamespaceId(),
                            discovered.getShowName(), instance.environment,
                            instance.serverAddress, instance.instanceId, instance.domain));
                }
            }
            List<NamespaceRef> snapshot = Collections.unmodifiableList(refs);
            discoveredNamespacesCache = new DiscoveredNamespaces(
                    System.currentTimeMillis(), signature, snapshot);
            return snapshot;
        }

        List<NamespaceRef> refs = new ArrayList<NamespaceRef>();
        for (InfrastructureConfigCenterProperties.Namespace registered : properties.getNamespaces()) {
            if (registered == null || isBlank(registered.getNamespaceId())) {
                continue;
            }
            DataPlaneInstance instance = instanceForEnvironment(registered.getEnvironment());
            if (instance == null) {
                log.warn("[ConfigCenter] 命名空间 {} 登记的环境 {} 没有对应的数据面实例，已跳过",
                        registered.getNamespaceId(), registered.getEnvironment());
                continue;
            }
            refs.add(new NamespaceRef(registered.getNamespaceId(),
                    registered.getNamespaceName(), registered.getEnvironment(),
                    instance.serverAddress, instance.instanceId, instance.domain));
        }
        return refs;
    }

    private static String instancesSignature(List<DataPlaneInstance> instances) {
        StringBuilder sb = new StringBuilder();
        for (DataPlaneInstance inst : instances) {
            sb.append(inst.domain).append('|')
                    .append(inst.regionId).append('|')
                    .append(inst.instanceId).append('|')
                    .append(inst.serverAddress).append('|')
                    .append(inst.environment).append(';');
        }
        return sb.toString();
    }

    private NamespaceRef requireVisibleNamespace(String namespaceId) {
        if (isBlank(namespaceId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE);
        }
        for (NamespaceRef ref : resolveVisibleNamespaces()) {
            if (namespaceId.equals(ref.namespaceId)) {
                return ref;
            }
        }
        // 不存在与存在但未登记返回同一个码：不泄露「存在但你没权限」
        throw new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.NAMESPACE_NOT_VISIBLE);
    }

    private List<MseNamespace> discoverNamespaces(DataPlaneInstance instance) {
        if (isBlank(instance.instanceId)) {
            return Collections.emptyList();
        }
        try {
            List<MseNamespace> found = gateway.listNamespaces(
                    instance.domain, instance.regionId, instance.instanceId);
            return found == null ? Collections.<MseNamespace>emptyList() : found;
        } catch (RuntimeException ex) {
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
    }

    // ── 数据面 ────────────────────────────────────────────────────────────────

    /** 一页配置 + 数据面声明的总数。 */
    private static final class PageFetch {
        final List<NacosConfigMetadata> items;
        final long totalCount;

        PageFetch(List<NacosConfigMetadata> items, long totalCount) {
            this.items = items;
            this.totalCount = totalCount;
        }
    }

    private PageFetch fetchPage(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        // 未指定分组 = 全分组，通配符是**字面 `*`**（客户端原样发给数据面）。
        // 2026-11-17 生产实测：`group=*` 在三个实例上都是 200（prd 443 条 / 约 130 个分组，
        // qa 486，uat 406），空 group 反而会让 prd 403 并漏掉 public 之外的全部配置。
        // 因此这里单一路径直接取全分组——曾有的「先试通配、被拒退回具体分组」的兜底
        // 在通配修复后已无必要，留着只会在失败时多发一次请求并多行误导日志。
        return fetchOnce(ref, isBlank(group) ? ALL_GROUPS : group, keyword, page, size);
    }

    /** 单次数据面取页：group 原样下发（{@code "*"} = 全分组，客户端翻译成「请求不带 group」）。 */
    private PageFetch fetchOnce(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        try {
            // 走**浏览语义**：任意 Data ID、检索词由这里给。连接语义的方法会硬过滤
            // *_conn.*（见 NacosDataPlaneClient 的注释），配置中心用它等于一个文件都看不到。
            NacosDataPlaneClient.ConfigPage pageResult = dataPlaneClient.browseConfigPage(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    group,
                    isBlank(keyword) ? null : keyword,
                    page, size);
            List<NacosConfigMetadata> items = pageResult == null ? null : pageResult.getItems();
            long total = pageResult == null ? -1L : pageResult.getTotalCount();
            return new PageFetch(
                    items == null ? Collections.<NacosConfigMetadata>emptyList() : items, total);
        } catch (RuntimeException ex) {
            // 超时绝不能变成空列表——空列表会被读成「该命名空间没有配置」
            // 2026-11-17（生产实测教训）：这里原来**不留任何痕迹**，于是宿主上只表现为
            // 一律 `DATA_PLANE_TIMEOUT`（19ms 就返回的「超时」，显然不是超时），排查时既看不到
            // 真实异常类型也看不到报文，只能一层层猜。现在把坐标 + 异常类名/报文记下来
            // （不含任何凭据），再按原语义翻译。
            log.warn("[ConfigCenter] 数据面调用失败 instance={} namespace={} group={} domain={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, group, ref.domain,
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
    }

    /** 只要条目、不关心总数的调用点（对比配对时用）。 */
    private List<NacosConfigMetadata> fetchItems(
            NamespaceRef ref, String group, String keyword, int page, int size) {
        return fetchPage(ref, group, keyword, page, size).items;
    }

    private InfrastructureConfigCenterException translate(
            RuntimeException ex, InfrastructureConfigCenterErrorCode fallback) {
        if (ex instanceof InfrastructureConfigCenterException) {
            return (InfrastructureConfigCenterException) ex;
        }
        String message = ex == null ? "" : String.valueOf(ex.getMessage()).toLowerCase();
        if (message.contains("timeout") || message.contains("timed out")) {
            return new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT, ex);
        }
        return new InfrastructureConfigCenterException(fallback, ex);
    }

    // ── 数据面实例解析 ──────────────────────────────────────────────────────

    static final class DataPlaneInstance {
        final String environment;
        final String serverAddress;
        final String instanceId;
        final String regionId;
        final AliyunCredentialDomain domain;

        DataPlaneInstance(String environment, String serverAddress, String instanceId,
                          String regionId, AliyunCredentialDomain domain) {
            this.environment = environment;
            this.serverAddress = serverAddress;
            this.instanceId = instanceId;
            this.regionId = regionId;
            this.domain = domain;
        }
    }

    private List<DataPlaneInstance> dataPlaneInstances() {
        List<DataPlaneInstance> instances = new ArrayList<DataPlaneInstance>();
        for (Map.Entry<String, InfrastructureModuleProperties.NacosDataPlaneInstance> entry
                : moduleProperties.getNacosDataPlaneInstances().entrySet()) {
            InfrastructureModuleProperties.NacosDataPlaneInstance raw = entry.getValue();
            if (raw == null || !raw.isEnabled()) {
                continue;
            }
            instances.add(new DataPlaneInstance(raw.getEnvironment(), raw.getServerAddress(),
                    raw.getInstanceId(), raw.getRegionId(),
                    AliyunCredentialDomain.forEnvironment(raw.getEnvironment())));
        }
        return instances;
    }

    private DataPlaneInstance instanceForEnvironment(String environment) {
        List<DataPlaneInstance> instances = dataPlaneInstances();
        if (instances.isEmpty()) {
            return null;
        }
        if (isBlank(environment)) {
            return instances.get(0);
        }
        for (DataPlaneInstance instance : instances) {
            if (environment.equalsIgnoreCase(instance.environment)) {
                return instance;
            }
        }
        return instances.get(0);
    }

    // ── 纯函数 ────────────────────────────────────────────────────────────────

    static boolean isPublicGroup(String group) {
        return group != null && PUBLIC_GROUP.equalsIgnoreCase(group.trim());
    }

    static boolean matchesKeyword(String dataId, String keyword) {
        if (isBlank(keyword)) {
            return true;
        }
        return dataId != null && dataId.toLowerCase().contains(keyword.trim().toLowerCase());
    }

    static String formatOf(String dataId) {
        if (dataId == null) {
            return "UNKNOWN";
        }
        int dot = dataId.lastIndexOf('.');
        if (dot < 0 || dot == dataId.length() - 1) {
            return "UNKNOWN";
        }
        return dataId.substring(dot + 1).toUpperCase();
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * 分组可见性：白名单为空=不限；否则只允许白名单内的分组。
     *
     * <p>这是**可见性开关**，不是排序偏好：不在白名单的分组，列表里不出现、原文也读不到。
     * 2026-11-13 审查发现这条配置写进了 README 却没人调用——运维以为挡住了敏感分组，
     * 实际全部可见可读。
     */
    boolean groupVisible(String group) {
        Set<String> allowed = allowedGroups();
        if (allowed.isEmpty()) {
            return true;
        }
        if (isBlank(group)) {
            // 「不限分组」的查询本身不违反白名单：具体条目的分组由调用处逐条判定
            return true;
        }
        for (String candidate : allowed) {
            if (candidate.equalsIgnoreCase(group.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 可见分组集合（配置为空表示不限）。 */
    Set<String> allowedGroups() {
        Set<String> groups = new LinkedHashSet<String>();
        for (String group : properties.getGroups()) {
            if (!isBlank(group)) {
                groups.add(group.trim());
            }
        }
        return groups;
    }

    @Override
    public java.util.List<InfrastructureConfigGroupVO> listGroups(String keyword) {
        return listGroups(keyword, false);
    }

    /** {@code bypassCache=true}（页面「刷新」）：强制重建分组索引，不吃 30s 缓存；并发请求单飞复用。 */
    @Override
    public java.util.List<InfrastructureConfigGroupVO> listGroups(
            String keyword, boolean bypassCache) {
        if (bypassCache) {
            discoveredNamespacesCache = null;
        }
        java.util.List<InfrastructureConfigGroupVO> index = resolveGroupIndex(bypassCache);
        String needle = keyword == null ? "" : keyword.trim().toLowerCase();
        if (needle.isEmpty()) {
            return index;
        }
        java.util.List<InfrastructureConfigGroupVO> hits = new ArrayList<InfrastructureConfigGroupVO>();
        for (InfrastructureConfigGroupVO item : index) {
            if (item.getGroup() != null && item.getGroup().toLowerCase().contains(needle)) {
                hits.add(item);
            }
        }
        return hits;
    }

    /** 单飞 + 30s 短 TTL 解析分组索引，消除冷启动/过期瞬间并发击穿数据面。 */
    private java.util.List<InfrastructureConfigGroupVO> resolveGroupIndex(boolean bypassCache) {
        long now = System.currentTimeMillis();
        java.util.List<InfrastructureConfigGroupVO> cached = groupIndexCache;
        if (!bypassCache && cached != null && now - groupIndexCachedAt <= GROUP_INDEX_TTL_MS) {
            return cached;
        }
        CompletableFuture<java.util.List<InfrastructureConfigGroupVO>> flight;
        boolean owner = false;
        synchronized (groupIndexLock) {
            long checkNow = System.currentTimeMillis();
            if (!bypassCache && groupIndexCache != null
                    && checkNow - groupIndexCachedAt <= GROUP_INDEX_TTL_MS) {
                return groupIndexCache;
            }
            if (!bypassCache && groupIndexInFlight != null && !groupIndexInFlight.isDone()) {
                flight = groupIndexInFlight;
            } else {
                flight = new CompletableFuture<java.util.List<InfrastructureConfigGroupVO>>();
                groupIndexInFlight = flight;
                owner = true;
            }
        }
        if (owner) {
            try {
                java.util.List<InfrastructureConfigGroupVO> built = buildGroupIndex();
                groupIndexCache = built;
                groupIndexCachedAt = System.currentTimeMillis();
                flight.complete(built);
                return built;
            } catch (Throwable ex) {
                flight.completeExceptionally(ex);
                if (ex instanceof RuntimeException) {
                    throw (RuntimeException) ex;
                }
                if (ex instanceof Error) {
                    throw (Error) ex;
                }
                throw new IllegalStateException(ex);
            } finally {
                synchronized (groupIndexLock) {
                    if (groupIndexInFlight == flight) {
                        groupIndexInFlight = null;
                    }
                }
            }
        }
        try {
            return flight.join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw ex;
        }
    }

    /**
     * 构建分组索引（两阶段有界并行翻页，零嵌套死锁风险）：
     * 1) 各命名空间并行取第 1 页；
     * 2) 已知 totalCount > MAX_PAGE_SIZE 的后续页扁平并行拉取，未给 totalCount 的按页序兜底；
     * 3) 按原命名空间与分组出现顺序汇总，只统计可见分组。
     */
    private java.util.List<InfrastructureConfigGroupVO> buildGroupIndex() {
        List<NamespaceRef> refs = resolveVisibleNamespaces();
        if (refs.isEmpty()) {
            return Collections.emptyList();
        }
        long builtAt = System.currentTimeMillis();

        // Phase 1: 拉取各命名空间第 1 页（多命名空间并发，单命名空间直调免线程切换）
        List<PageFetch> firstPages = new ArrayList<PageFetch>(refs.size());
        if (refs.size() == 1) {
            firstPages.add(fetchPage(refs.get(0), null, null, 1, MAX_PAGE_SIZE));
        } else {
            List<CompletableFuture<PageFetch>> futures = new ArrayList<CompletableFuture<PageFetch>>(refs.size());
            for (final NamespaceRef ref : refs) {
                futures.add(CompletableFuture.supplyAsync(
                        () -> fetchPage(ref, null, null, 1, MAX_PAGE_SIZE), CONFIG_IO_POOL));
            }
            for (CompletableFuture<PageFetch> future : futures) {
                firstPages.add(unwrapFuture(future));
            }
        }

        // Phase 2: 收集已知总数的后续页（扁平并行提交到同一线程池，无嵌套阻塞）
        final class FollowUpKey {
            final int nsIndex;
            final int pageNum;

            FollowUpKey(int nsIndex, int pageNum) {
                this.nsIndex = nsIndex;
                this.pageNum = pageNum;
            }
        }
        List<FollowUpKey> followUpKeys = new ArrayList<FollowUpKey>();
        List<CompletableFuture<PageFetch>> followUpFutures = new ArrayList<CompletableFuture<PageFetch>>();
        for (int idx = 0; idx < refs.size(); idx++) {
            final NamespaceRef ref = refs.get(idx);
            PageFetch p1 = firstPages.get(idx);
            if (p1 == null || p1.items == null || p1.items.size() < MAX_PAGE_SIZE) {
                continue;
            }
            if (p1.totalCount > MAX_PAGE_SIZE) {
                int totalPages = (int) Math.min(GROUP_INDEX_MAX_PAGES,
                        (p1.totalCount + MAX_PAGE_SIZE - 1L) / MAX_PAGE_SIZE);
                for (int page = 2; page <= totalPages; page++) {
                    final int targetPage = page;
                    followUpKeys.add(new FollowUpKey(idx, targetPage));
                    followUpFutures.add(CompletableFuture.supplyAsync(
                            () -> fetchPage(ref, null, null, targetPage, MAX_PAGE_SIZE), CONFIG_IO_POOL));
                }
            }
        }

        Map<Integer, Map<Integer, PageFetch>> extraPagesByNs = new LinkedHashMap<Integer, Map<Integer, PageFetch>>();
        for (int i = 0; i < followUpKeys.size(); i++) {
            FollowUpKey key = followUpKeys.get(i);
            PageFetch fetched = unwrapFuture(followUpFutures.get(i));
            Map<Integer, PageFetch> pages = extraPagesByNs.get(key.nsIndex);
            if (pages == null) {
                pages = new LinkedHashMap<Integer, PageFetch>();
                extraPagesByNs.put(key.nsIndex, pages);
            }
            pages.put(key.pageNum, fetched);
        }

        // Phase 3: 按命名空间顺序汇总（未知 totalCount 且满页时退回顺序续页）
        java.util.List<InfrastructureConfigGroupVO> all = new ArrayList<InfrastructureConfigGroupVO>();
        for (int idx = 0; idx < refs.size(); idx++) {
            NamespaceRef ref = refs.get(idx);
            java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<String, Integer>();
            PageFetch p1 = firstPages.get(idx);
            accumulateGroupCounts(p1, counts);
            if (p1 != null && p1.items != null && p1.items.size() >= MAX_PAGE_SIZE) {
                if (p1.totalCount > MAX_PAGE_SIZE) {
                    Map<Integer, PageFetch> extras = extraPagesByNs.get(idx);
                    if (extras != null) {
                        for (PageFetch extra : extras.values()) {
                            accumulateGroupCounts(extra, counts);
                        }
                    }
                } else if (p1.totalCount < 0) {
                    for (int page = 2; page <= GROUP_INDEX_MAX_PAGES; page++) {
                        PageFetch fetched = fetchPage(ref, null, null, page, MAX_PAGE_SIZE);
                        if (fetched.items == null || fetched.items.isEmpty()) {
                            break;
                        }
                        accumulateGroupCounts(fetched, counts);
                        if (fetched.items.size() < MAX_PAGE_SIZE) {
                            break;
                        }
                    }
                }
            }
            for (java.util.Map.Entry<String, Integer> entry : counts.entrySet()) {
                all.add(InfrastructureConfigGroupVO.builder()
                        .namespaceId(ref.namespaceId)
                        .group(entry.getKey())
                        .configCount(entry.getValue())
                        .staleAfterMillis(System.currentTimeMillis() - builtAt)
                        .build());
            }
        }
        return all;
    }

    private void accumulateGroupCounts(PageFetch fetched, Map<String, Integer> counts) {
        if (fetched == null || fetched.items == null) {
            return;
        }
        for (NacosConfigMetadata item : fetched.items) {
            if (item == null || isBlank(item.getGroup()) || !groupVisible(item.getGroup())) {
                continue;
            }
            Integer prev = counts.get(item.getGroup());
            counts.put(item.getGroup(), prev == null ? 1 : prev + 1);
        }
    }

    private static <T> T unwrapFuture(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw ex;
        }
    }

    // ── 配置历史（Nacos v1 history 端点，数据面能力不确定 → 诚实降级）─────────

    @Override
    public InfrastructureConfigHistoryVO listHistory(
            String namespaceId, String group, String dataId, int pageNum, int pageSize) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (isBlank(dataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String resolvedGroup = isBlank(group) ? PUBLIC_GROUP : group;
        if (!groupVisible(resolvedGroup)) {
            // 可见性开关必须同时管住「历史列表」与「历史原文」（与 getConfig 同判例）
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        int page = pageNum <= 0 ? 1 : pageNum;
        int size = pageSize <= 0 ? HISTORY_DEFAULT_PAGE_SIZE
                : Math.min(pageSize, HISTORY_MAX_PAGE_SIZE);
        NacosDataPlaneClient.ConfigHistoryPage fetched;
        try {
            fetched = dataPlaneClient.listConfigHistoryPage(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, dataId, page, size);
        } catch (InfrastructureConfigCenterException ex) {
            // HISTORY_NOT_AVAILABLE 原样上抛（REST→409 / MCP→available:false）
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 历史列表数据面调用失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId,
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
        List<InfrastructureConfigHistoryVO.HistoryItemVO> records =
                new ArrayList<InfrastructureConfigHistoryVO.HistoryItemVO>();
        if (fetched != null && fetched.getItems() != null) {
            for (NacosConfigHistoryItem item : fetched.getItems()) {
                if (item == null || item.getNid() <= 0) {
                    continue;
                }
                records.add(new InfrastructureConfigHistoryVO.HistoryItemVO(
                        item.getNid(), item.getLastModifiedAt(), item.getMd5(),
                        // 操作人三件（2026-11-20）：null 诚实保留（数据面没回填就是没记录），
                        // 不伪造占位值——占位值会被下游审计当成事实。
                        item.getSrcUser(), item.getSrcIp(), item.getOpType()));
            }
        }
        return InfrastructureConfigHistoryVO.builder()
                .namespaceId(ref.namespaceId)
                .group(resolvedGroup)
                .dataId(dataId)
                .available(true)
                .pageNum(page)
                .pageSize(size)
                .totalCount(fetched == null ? -1L : fetched.getTotalCount())
                // 数据面没给页数（-1）时置 null：null 是「未提供」，不得当成 0 或 1
                .totalPages(fetched == null || fetched.getPagesAvailable() < 0
                        ? null : fetched.getPagesAvailable())
                .records(records)
                .build();
    }

    @Override
    public InfrastructureConfigHistoryContentVO getHistoryContent(
            String namespaceId, String group, String dataId, long nid) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (isBlank(dataId) || nid <= 0) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String resolvedGroup = isBlank(group) ? PUBLIC_GROUP : group;
        if (!groupVisible(resolvedGroup)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String content;
        try {
            content = dataPlaneClient.getConfigHistoryContent(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, dataId, nid);
        } catch (InfrastructureConfigCenterException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 历史原文数据面调用失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId,
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
        if (content == null) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        // 截断 + 脱敏：与 getConfig 完全同一条链（生产命名空间的旧口令同样是凭据）
        int maxChars = properties.getMaxContentChars() <= 0 ? 512 * 1024 : properties.getMaxContentChars();
        boolean truncated = content.length() > maxChars;
        String body = truncated ? content.substring(0, maxChars) : content;
        boolean masked = false;
        if (shouldMaskSecrets(ref.environment)) {
            String maskedBody = ConfigSecretMasker.mask(body);
            masked = !maskedBody.equals(body);
            body = maskedBody;
        }
        return InfrastructureConfigHistoryContentVO.builder()
                .namespaceId(ref.namespaceId)
                .group(resolvedGroup)
                .dataId(dataId)
                .nid(nid)
                .content(body)
                .masked(masked)
                .truncated(truncated)
                .build();
    }

    // ── 监听者查询（Nacos v1 listener 端点，2026-11-20；判例同 history）────────

    @Override
    public InfrastructureConfigListenersVO listConfigListeners(
            String namespaceId, String group, String dataId) {
        NamespaceRef ref = requireVisibleNamespace(namespaceId);
        if (isBlank(dataId)) {
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        String resolvedGroup = isBlank(group) ? PUBLIC_GROUP : group;
        if (!groupVisible(resolvedGroup)) {
            // 可见性开关必须同时管住「监听者」（与列表/原文/历史同判例）：白名单外的
            // 分组连「谁在监听它」都不该被探到存在性
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        List<NacosConfigListenerItem> listeners;
        try {
            listeners = dataPlaneClient.listConfigListeners(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, dataId);
        } catch (InfrastructureConfigCenterException ex) {
            // LISTENER_NOT_AVAILABLE 原样上抛（REST→409 / MCP→available:false）
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 监听者查询数据面调用失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId,
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            throw translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
        }
        return new InfrastructureConfigListenersVO(
                ref.namespaceId, resolvedGroup, dataId, true, listeners);
    }

    // ── 配置发布（2026-11-21 写路径；乐观锁 baseMd5 → casMd5）─────────────────

    /**
     * 新建哨兵（2026-11-21 写侧闭环）：baseMd5 传 {@code CREATE} = 新建语义——跳过
     * 「远端已存在内容」的 CAS 比对，把内容发布为一份**新**配置。防覆盖语义不丢：
     * 预读确认远端不存在（读不到才放行），且 casMd5 传空内容 MD5——并发窗口内被人
     * 先建时数据面 CAS 不命中回 false → PUBLISH_CONFLICT，fail-closed。
     */
    static final String BASE_MD5_CREATE = "CREATE";

    /**
     * public 命名空间判据（2026-11-21 用户红线，三形态全覆盖）：
     * namespaceId 空串（Nacos 无 tenant 请求默认落 public）、namespaceId 字面 'public'、
     * 命名空间**显示名** 'public'（登记表/scope=ALL 发现的命名空间可能 ID 非字面 public
     * 但显示名是 public——同样按 public 对待）。判据大小写不敏感、忽略首尾空白。
     */
    static boolean isPublicNamespace(String namespaceId, String namespaceName) {
        if (isBlank(namespaceId) || "public".equalsIgnoreCase(namespaceId.trim())) {
            return true;
        }
        return namespaceName != null && "public".equalsIgnoreCase(namespaceName.trim());
    }

    @Override
    public InfrastructureConfigPublishResult publish(InfrastructureConfigPublishRequest request) {
        // public 红线第一道（按 namespaceId 本身判，不需要查登记表——空串与字面 public
        // 在必填守卫之前就拒）：public 是共享命名空间，写入即对所有环境生效，严禁写入。
        // 无任何开关可放行（allow-publish-production 打开也只放行「生产其他命名空间」）。
        if (request != null && isPublicNamespace(request.getNamespaceId(), null)) {
            auditPublish(request.getNamespaceId(),
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        // 必填守卫：content 允许空串（清空配置是合法语义），但 null/baseMd5 空白不行
        if (request == null
                || isBlank(request.getNamespaceId())
                || isBlank(request.getDataId())
                || request.getContent() == null
                || isBlank(request.getBaseMd5())) {
            throw new BizException("publish 请求缺少必填字段（namespaceId/dataId/content/baseMd5）");
        }
        /*
         * 灰度形态守卫（2026-11-22 betaIps 全链，在守卫链最前面——形态非法连 public 红线
         * 审计都不该记）：可空 = 正式发布；非空必须「逗号分隔、逐条 trim 后非空、IPv4 点分
         * 十进制（4 段 0-255、无前导零）、去重后 ≤20 条」。数据面客户端还有同规则的第二
         * 道校验（纵深：绕过本层直调客户端的路径也拦得住），REST/MCP 入口在这里 400。
         */
        String betaIps = normalizeBetaIps(request.getBetaIps());
        NamespaceRef ref = requireVisibleNamespace(request.getNamespaceId());
        // public 红线第二道（显示名形态）：登记表里 namespaceName 叫 'public' 的同样拒
        if (isPublicNamespace(ref.namespaceId, ref.namespaceName)) {
            auditPublish(ref.namespaceId,
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        String resolvedGroup = isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup();
        if (!groupVisible(resolvedGroup)) {
            // 可见性开关必须同时管住「写」（与列表/原文/历史/监听同判例）
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (isProductionEnvironment(ref.environment) && !properties.isAllowPublishProduction()) {
            // 生产默认拒发（fail-closed）：配置写路径对生产命名空间整体禁写，
            // 开关显式打开才放行。决策留 INTERNAL 审计（坐标摘要式，不带原文）
            auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false,
                    InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PRODUCTION_PUBLISH_FORBIDDEN);
        }
        requireNoMaskedSecretPlaceholder(ref, resolvedGroup, request.getDataId(), request.getContent(),
                InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH);
        // ETag 取码通道的引号归一（2026-11-21 波9 兵蚁 P1 实锤）：GET /config 的 ETag 头按
        // RFC 7232 带引号下发（Controller "\"" + etag + "\""），前端取码后原样回传 baseMd5——
        // 不归一则编辑模式 CAS 恒不命中（409 死循环：重新拉取拿到的还是带引号 ETag）。
        // 归一=trim + 剥**成对**首尾引号：裸 hex / "hex" 两形态等价；半截/单侧引号不剥
        // （那不是合法取码形态，CAS 自然不命中，fail-closed 方向安全）。CREATE 哨兵
        // 字面量不含引号，归一无副作用。分层判例：service 测试传裸值、前端契约只断言
        // 透传，「带引号回传→裸值比对」闭环此前无人测（分层缝隙盲区）。
        String baseMd5 = stripPairedQuotes(request.getBaseMd5().trim());
        boolean createMode = BASE_MD5_CREATE.equals(baseMd5);
        String casMd5;
        if (createMode) {
            /*
             * 新建分流（current==null / 读不到 的 CONFIG_NOT_FOUND 分流）：CREATE 哨兵
             * 跳过「远端内容 CAS」——新建语义没有「远端已存在内容」可比。但两条防覆盖
             * 都在：① 预读**读到内容**（current != null）→ 已存在，CREATE 不可当覆盖用，
             * 拒 PUBLISH_CONFLICT；② casMd5 = 空内容 MD5——数据面侧最后一段锁，并发
             * 窗口内被别人先建时 CAS 不命中（fail-closed，宁可建不了也不覆盖别人）。
             * 注：读不到（异常→CONFIG_NOT_FOUND）与真数据面故障不可区分，但发布动作
             * 仍要过数据面 publishConfig——真故障会在那一步以 PUBLISH_REJECTED 浮出，
             * 不会出现「数据面挂了却建成功」的幻象。
             */
            String current = null;
            try {
                current = dataPlaneClient.readConfig(
                        ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                        resolvedGroup, request.getDataId());
            } catch (RuntimeException ex) {
                InfrastructureConfigCenterException translated =
                        translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
                if (translated.getErrorCode()
                        != InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND) {
                    log.warn("[ConfigCenter] 新建预读失败（非「不存在」）instance={} namespace={} ex={}: {}",
                            ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                            InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
                    auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false,
                            translated.getCode());
                    throw translated;
                }
                // 读不到 = 远端无此配置：新建语义成立
            }
            if (current != null) {
                auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false,
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT.getCode());
                throw new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT);
            }
            casMd5 = md5Hex("");
        } else {
            String current;
            try {
                // 重读远端原文（与 getConfig 同一浏览链）：CAS 前置条件必须建立在
                // 「此刻的远端事实」上，不能信任编辑器取码时刻的快照。灰度发布下同样成立：
                // beta 存在时服务端读（readConfig 出网 IP 不在灰度列表内）读到的仍是
                // **正式内容**（Nacos v1 按「请求方 IP ∈ betaIps」分流），baseMd5 比对
                // 锁的始终是正式基线——beta 不引入第二套比对对象。
                current = dataPlaneClient.readConfig(
                        ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                        resolvedGroup, request.getDataId());
            } catch (RuntimeException ex) {
                log.warn("[ConfigCenter] 发布前取远端原文失败 instance={} namespace={} ex={}: {}",
                        ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                        InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
                throw translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
            }
            if (current == null) {
                throw new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
            }
            requireNotMaskedConfigWrite(ref, resolvedGroup, request.getDataId(), current,
                    InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH);
            String currentMd5 = md5Hex(current);
            if (!currentMd5.equalsIgnoreCase(baseMd5)) {
                // 乐观锁不命中：远端内容已被别人修改——语义是「刷新后重试」，不是「发布失败」。
                // 注：生产读侧打码开着时这里恒冲突（打码内容≠远端原文），fail-closed 是有意的
                auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false,
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT.getCode());
                throw new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT);
            }
            casMd5 = currentMd5;
        }
        try {
            // casMd5 = 新建时「空内容 MD5」/ 编辑时「当前远端 MD5」：数据面侧的最后一段锁
            // （本地比对与远端落库之间仍有竞态窗口）。灰度（betaIps 非空）时数据面走 beta
            // 分支（v1 源码：betaIps 请求头非空 → insertOrUpdateBeta，正式内容不动；
            // casMd5 在 beta 分支的行为无文档承诺，本链不依赖它——防覆盖由上方本地比对
            // 对正式基线承担，以数据面实测为准）。正式发布维持 9 参旧签名调用（既有
            // 调用/替身零变化；接口 default 重载只在灰度形态介入）。
            if (betaIps == null) {
                dataPlaneClient.publishConfig(
                        ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                        resolvedGroup, request.getDataId(), request.getContent(),
                        publishTypeOf(request.getDataId()), casMd5);
            } else {
                dataPlaneClient.publishConfig(
                        ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                        resolvedGroup, request.getDataId(), request.getContent(),
                        publishTypeOf(request.getDataId()), casMd5, betaIps);
            }
        } catch (InfrastructureConfigCenterException ex) {
            auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false, ex.getCode());
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 发布数据面调用失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED);
            auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(), false,
                    translated.getCode());
            throw translated;
        }
        String publishedMd5 = md5Hex(request.getContent());
        InfrastructureConfigPublishResult result = new InfrastructureConfigPublishResult(
                ref.namespaceId, resolvedGroup, request.getDataId(),
                publishedMd5, System.currentTimeMillis());
        // 灰度成功行 reason_code 落 PUBLISH_BETA 标记（流水按它显示「灰度」徽标；正式成功
        // 行仍为 null——成功行原本无 reasonCode，读取面透传不破坏旧行）。失败行维持失败
        // 短码（PUBLISH_CONFLICT 等语义优先于灰度标记，「被拒」与「灰度」不该抢同一列）。
        auditPublish(ref.namespaceId, resolvedGroup, request.getDataId(),
                publishedMd5, true, betaIps == null ? null : REASON_CODE_PUBLISH_BETA);
        return result;
    }

    /** 灰度发布成功行的审计标记（内置账 reason_code 列，宽 64 内）。 */
    static final String REASON_CODE_PUBLISH_BETA = "PUBLISH_BETA";

    /**
     * 灰度 IP 列表上限（三处字面量互指：数据面客户端
     * DefaultInfrastructureNacosDataPlaneClient#BETA_IPS_MAX 与前端
     * console configPublishFlow.ts 的 BETA_IPS_MAX 同值钉死——跨语言无法共享常量，
     * 注释互指；v1 协议无上限，护栏防把整网列进来）。
     */
    static final int BETA_IPS_MAX = 20;

    /**
     * betaIps 归一 + 校验（service 层第一道，400 口径）：可空 = 正式发布返回 null；
     * 非空按「逗号分隔、逐条 trim 非空、IPv4 点分十进制（4 段 0-255、无前导零）、
     * 去重后 ≤{@link #BETA_IPS_MAX} 条」裁决，不合形态 {@link BizException}
     * （REST→400 / MCP→-32602 家族）。返回 trim 归一后的逗号连接串（去重保序）。
     */
    static String normalizeBetaIps(String betaIps) {
        if (betaIps == null || betaIps.trim().isEmpty()) {
            return null;
        }
        String[] entries = betaIps.split(",", -1);
        java.util.LinkedHashSet<String> normalized = new java.util.LinkedHashSet<String>();
        for (int index = 0; index < entries.length; index++) {
            String ip = entries[index].trim();
            if (ip.isEmpty() || !isIPv4(ip)) {
                throw new BizException(
                        "betaIps 非法（期望逗号分隔的 IPv4 列表，条目上限 "
                                + BETA_IPS_MAX + "）：第 " + (index + 1) + " 项不是合法 IP");
            }
            normalized.add(ip);
        }
        if (normalized.size() > BETA_IPS_MAX) {
            throw new BizException(
                    "betaIps 超上限（" + normalized.size() + " > " + BETA_IPS_MAX + " 条）");
        }
        return String.join(",", normalized);
    }

    private static boolean isIPv4(String value) {
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        for (String octet : octets) {
            if (octet.isEmpty() || octet.length() > 3 || !isAsciiDigits(octet)) {
                return false;
            }
            if (octet.length() > 1 && octet.charAt(0) == '0') {
                return false;
            }
            if (Integer.parseInt(octet) > 255) {
                return false;
            }
        }
        return true;
    }

    /**
     * ASCII 0-9 判定（2026-11-22 终审 P2：三端口径统一）：此前用
     * {@link Character#isDigit}，它接受 Unicode 数字（如阿拉伯-印度数字 '١'）且
     * {@link Integer#parseInt} 同样认——「١٩٢.168.0.1」会被当成 192.168.0.1 放行。
     * 与数据面客户端（{@code DefaultInfrastructureNacosDataPlaneClient} 的
     * {@code IPV4_OCTET = "^(0|[1-9][0-9]{0,2})$"}）及前端
     * {@code configPublishFlow.isValidIPv4} 的 ASCII 口径钉死一致（跨语言无法共享
     * 判据代码，三处注释互指）。
     */
    private static boolean isAsciiDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    // ── 配置回滚（2026-11-22 一键回滚；守卫链镜像 publish，内容源=历史原文）─────────

    @Override
    public InfrastructureConfigRollbackResult rollback(InfrastructureConfigRollbackRequest request) {
        // public 红线第一道（判据同 publish/delete：回滚就是覆盖写，共享命名空间红线一体，
        // 无任何开关可放行——allow-publish-production 打开也只放行「生产其他命名空间」）
        if (request != null && isPublicNamespace(request.getNamespaceId(), null)) {
            auditRollback(request.getNamespaceId(),
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), nidOf(request), null, false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        // 必填守卫：nid ≤0 无版本语义；expectedMd5 必填——回滚没有 delete 的「可空=无锁」
        // 契约位（无锁删除尚可删后回读兜底发现，无锁回滚的覆盖写没有任何事后校验手段）
        if (request == null
                || isBlank(request.getNamespaceId())
                || isBlank(request.getDataId())
                || request.getNid() == null
                || request.getNid() <= 0
                || isBlank(request.getExpectedMd5())) {
            throw new BizException("rollback 请求缺少必填字段（namespaceId/dataId/nid/expectedMd5）");
        }
        NamespaceRef ref = requireVisibleNamespace(request.getNamespaceId());
        // public 红线第二道（显示名形态）
        if (isPublicNamespace(ref.namespaceId, ref.namespaceName)) {
            auditRollback(ref.namespaceId,
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), request.getNid(), null, false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        String resolvedGroup = isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup();
        if (!groupVisible(resolvedGroup)) {
            // 可见性开关必须同时管住「回滚」（与列表/原文/历史/监听/发布/删除同判例）
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (isProductionEnvironment(ref.environment) && !properties.isAllowPublishProduction()) {
            // 生产默认拒回滚（fail-closed）：与发布同门开关——回滚就是覆盖写，风险同级，
            // 不另设第三开关（敢开发布=敢开回滚，语义上是一体决策）。分码只为审计流水
            // 与报文文案可区分「拒的是回滚」
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false,
                    InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN);
        }
        /*
         * ① 取历史原文——刻意直连数据面（不走本类 getHistoryContent）：那条读链对生产
         * 命名空间做脱敏/截断，把打码后的 ****** 发回数据面等于内容损坏；写路径必须用
         * 未脱敏原文，原文也绝不经手调用方往返（多一跳复制就多一份外泄面）。
         * HISTORY_NOT_AVAILABLE 原样上抛（REST→409，与 /history 端点同语义：该数据面
         * 不具备历史能力时绝不伪造「回滚成功」）。
         */
        String historyContent;
        try {
            historyContent = dataPlaneClient.getConfigHistoryContent(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId(), request.getNid());
        } catch (InfrastructureConfigCenterException ex) {
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, ex.getCode());
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 回滚取历史原文失败 instance={} namespace={} nid={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, request.getNid(),
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.DATA_PLANE_TIMEOUT);
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, translated.getCode());
            throw translated;
        }
        if (historyContent == null) {
            // 形态兜底：null 原文不可发布（发布 null = 清空配置，那不是回滚语义）——
            // 按历史不可用如实报，绝不降级成「发布空内容」
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false,
                    InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.HISTORY_NOT_AVAILABLE);
        }
        /*
         * ② CAS 前置（与 publish 同构）：重读远端当前原文，本地算 MD5 与 expectedMd5
         * 比对（引号归一判例同 publish/delete：ETag 取码通道原样回传 "hex" 形态等价）。
         * 不等 → ROLLBACK_CONFLICT：想覆盖的基线已被别人改，语义是「刷新后重试」，
         * 绝不无锁盲滚盖掉别人的新版本。注：生产读侧打码开着时 expectedMd5 基于打码
         * 内容，恒冲突（fail-closed 是设计：没看到全文就不该能覆盖写，publish 同款）。
         */
        String current;
        try {
            current = dataPlaneClient.readConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId());
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 回滚前取远端原文失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, translated.getCode());
            throw translated;
        }
        if (current == null) {
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        requireNotMaskedConfigWrite(ref, resolvedGroup, request.getDataId(), current,
                InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
        String currentMd5 = md5Hex(current);
        String expectedMd5 = stripPairedQuotes(request.getExpectedMd5().trim());
        if (!currentMd5.equalsIgnoreCase(expectedMd5)) {
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT);
        }
        /*
         * ③ 发布（casMd5=当前远端 MD5：数据面侧最后一段锁，本地比对与远端落库之间的
         * 竞态窗口由它兜住）。数据面失败沿用 PUBLISH_REJECTED——回滚在数据面就是一次
         * publish，该码如实；审计行 opType=ROLLBACK 已把动作语义分开。
         */
        try {
            dataPlaneClient.publishConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId(), historyContent,
                    publishTypeOf(request.getDataId()), currentMd5);
        } catch (InfrastructureConfigCenterException ex) {
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, ex.getCode());
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 回滚发布数据面调用失败 instance={} namespace={} nid={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, request.getNid(),
                    ex.getClass().getName(), InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.PUBLISH_REJECTED);
            auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                    null, false, translated.getCode());
            throw translated;
        }
        String rolledBackMd5 = md5Hex(historyContent);
        InfrastructureConfigRollbackResult result = new InfrastructureConfigRollbackResult(
                ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                rolledBackMd5, System.currentTimeMillis());
        auditRollback(ref.namespaceId, resolvedGroup, request.getDataId(), request.getNid(),
                rolledBackMd5, true, null);
        return result;
    }

    /** 回滚审计的 nid 取值（public 第一道红线在必填守卫之前，nid 可能尚未校验——原样记账）。 */
    private static long nidOf(InfrastructureConfigRollbackRequest request) {
        return request.getNid() == null ? 0L : request.getNid();
    }

    /**
     * 回滚内部审计（opType=ROLLBACK）。成功行 reason_code 落 {@code ROLLBACK_FROM_nid_<nid>}
     * 溯源码——审计表没有 nid 列，「回滚到哪一版」只能记在那里（列宽 64，前缀 18 字符 +
     * 最长 19 位 nid = 37，不会截断）；失败行 reason_code 与 publish/delete 同判例（失败
     * 短码）。contentMd5 只有摘要，原文绝不进账。
     */
    private void auditRollback(
            String namespaceId, String group, String dataId, long nid,
            String contentMd5, boolean success, String reasonCode) {
        if (publishAudit != null) {
            publishAudit.recordPublish(namespaceId, group, dataId, contentMd5, success,
                    success ? "ROLLBACK_FROM_nid_" + nid : reasonCode,
                    InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK);
        }
    }

    // ── 配置删除（2026-11-21 波10 DELETE 链；守卫链镜像 publish，乐观锁=先重读+比对）──

    @Override
    public InfrastructureConfigDeleteResult deleteConfig(InfrastructureConfigDeleteRequest request) {
        // public 红线第一道（判例同 publish：删除就是写入，共享命名空间红线一体，
        // 无任何开关可放行——allow-delete-production 打开也只放行「生产其他命名空间」）
        if (request != null && isPublicNamespace(request.getNamespaceId(), null)) {
            auditDelete(request.getNamespaceId(),
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), null, false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        // 必填守卫：expectedMd5 允许空（无锁删除是契约内的明知而为），坐标不行
        if (request == null
                || isBlank(request.getNamespaceId())
                || isBlank(request.getDataId())) {
            throw new BizException("delete 请求缺少必填字段（namespaceId/dataId）");
        }
        NamespaceRef ref = requireVisibleNamespace(request.getNamespaceId());
        // public 红线第二道（显示名形态）
        if (isPublicNamespace(ref.namespaceId, ref.namespaceName)) {
            auditDelete(ref.namespaceId,
                    isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup(),
                    request.getDataId(), null, false,
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN);
        }
        String resolvedGroup = isBlank(request.getGroup()) ? PUBLIC_GROUP : request.getGroup();
        if (!groupVisible(resolvedGroup)) {
            // 可见性开关必须同时管住「删」（与列表/原文/历史/监听/发布同判例）
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        if (isProductionEnvironment(ref.environment) && !properties.isAllowDeleteProduction()) {
            // 生产默认拒删（fail-closed，独立开关——与 allow-publish-production 刻意分开：
            // 发布误操作可回滚、删除恢复只能去数据面控制台捞 history，风险不同级）
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null, false,
                    InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN);
        }
        /*
         * 乐观锁（Nacos v1 DELETE 无 casMd5 → service 层模拟）：先重读远端原文。
         * 预读读不到 → 如实 CONFIG_NOT_FOUND（不幂等成功：静默「删成功」会把「坐标写错」
         * 藏成「已清理」）。expectedMd5 与远端当前 MD5 比对（引号归一同 publish 判例：
         * ETag 取码通道原样回传 "hex" 形态），不等 → DELETE_CONFLICT，绝不盲删新版本。
         *
         * TOCTOU 窗口（诚实标注）：比对与删除之间远端被并发修改时，删掉的是「别人的
         * 新版本」——协议层无条件删除参数，闭合不了；expectedMd5 比对缩小窗口 +
         * 删后回读兜底事后发现（见下）。无锁删除（expectedMd5 空）= 调用方自担该窗口。
         */
        String current;
        try {
            current = dataPlaneClient.readConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId());
        } catch (RuntimeException ex) {
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
            if (translated.getErrorCode() != InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND) {
                log.warn("[ConfigCenter] 删除前预读失败（非「不存在」）instance={} namespace={} ex={}: {}",
                        ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                        InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
                auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null,
                        false, translated.getCode());
                throw translated;
            }
            // 读不到 = 远端无此配置：没有可删的东西，如实告知（见上）
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null,
                    false, translated.getCode());
            throw translated;
        }
        if (current == null) {
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null, false,
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.CONFIG_NOT_FOUND);
        }
        requireNotMaskedConfigWrite(ref, resolvedGroup, request.getDataId(), current,
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
        String currentMd5 = md5Hex(current);
        if (!isBlank(request.getExpectedMd5())) {
            String expectedMd5 = stripPairedQuotes(request.getExpectedMd5().trim());
            if (!currentMd5.equalsIgnoreCase(expectedMd5)) {
                // 想删的版本已被别人改：刷新后重试（或放弃），语义同 PUBLISH_CONFLICT，
                // 分码只为审计流水里 opType=DELETE 不配 PUBLISH 前缀的码。
                // 注：maskProductionSecrets=true 时 GET 的 md5 基于打码内容，expectedMd5
                // 与远端原文必不等 → 这里恒冲突（fail-closed 是设计，publish 同款）
                auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null, false,
                        InfrastructureConfigCenterErrorCode.DELETE_CONFLICT.getCode());
                throw new InfrastructureConfigCenterException(
                        InfrastructureConfigCenterErrorCode.DELETE_CONFLICT);
            }
        }
        try {
            dataPlaneClient.deleteConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId());
        } catch (InfrastructureConfigCenterException ex) {
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null, false, ex.getCode());
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("[ConfigCenter] 删除数据面调用失败 instance={} namespace={} ex={}: {}",
                    ref.instanceId, ref.namespaceId, ex.getClass().getName(),
                    InfrastructureSafeText.maskCredentialShaped(ex.getMessage()));
            InfrastructureConfigCenterException translated =
                    translate(ex, InfrastructureConfigCenterErrorCode.DELETE_REJECTED);
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null,
                    false, translated.getCode());
            throw translated;
        }
        /*
         * 删后回读 404 校验兜底：回读仍拿得到内容 = 没删掉（或并发被重发）——
         * DELETE_REJECTED，绝不报成功（「没删掉」被读成「删掉了」是事故）。
         * 判例说明：回读时被人重新 publish 也会走到这里被误报失败——方向是 fail-closed
         * （宁可误报失败让人复核，不假成功），与 publish 链「生产打码恒冲突」同哲学。
         */
        String reread;
        try {
            reread = dataPlaneClient.readConfig(
                    ref.domain, ref.serverAddress, ref.instanceId, ref.namespaceId,
                    resolvedGroup, request.getDataId());
        } catch (RuntimeException ex) {
            // 回读写成「读不到」：数据面删除后对不存在的配置回 404/非 2xx，
            // 客户端把它翻译成 CONFIG_NOT_FOUND 类异常——这正是「删掉了」的预期形态
            reread = null;
        }
        if (reread != null) {
            auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(), null, false,
                    InfrastructureConfigCenterErrorCode.DELETE_REJECTED.getCode());
            throw new InfrastructureConfigCenterException(
                    InfrastructureConfigCenterErrorCode.DELETE_REJECTED);
        }
        InfrastructureConfigDeleteResult result = new InfrastructureConfigDeleteResult(
                ref.namespaceId, resolvedGroup, request.getDataId(),
                currentMd5, System.currentTimeMillis());
        // 成功审计带被删内容 MD5：事后对账「删掉的是哪个版本」的第一手事实
        auditDelete(ref.namespaceId, resolvedGroup, request.getDataId(),
                currentMd5, true, null);
        return result;
    }

    /**
     * 含脱敏密钥配置的统一写锁守卫（2026-12-08 W3）：
     * 只要当前环境下远端配置在脱敏策略下实际发生打码，禁止经控制台/MCP 覆盖发布、回滚或删除
     * （无论 expectedMd5 是否为空），并写内部审计与 HIGH 级 HMAC 安全审计。
     */
    private void requireNotMaskedConfigWrite(
            NamespaceRef ref, String resolvedGroup, String dataId, String rawCurrent, String opType) {
        if (ref == null || rawCurrent == null) {
            return;
        }
        requireNoMaskedSecretPlaceholder(ref, resolvedGroup, dataId, rawCurrent, opType);
        if (!shouldMaskSecrets(ref.environment)) {
            return;
        }
        if (ConfigSecretMasker.mask(rawCurrent).equals(rawCurrent)) {
            return;
        }
        rejectMaskedConfigWrite(ref, resolvedGroup, dataId, opType);
    }

    private void requireNoMaskedSecretPlaceholder(
            NamespaceRef ref, String resolvedGroup, String dataId, String content, String opType) {
        if (ref == null || content == null
                || !ConfigSecretMasker.containsMaskedSecretPlaceholder(content)) {
            return;
        }
        rejectMaskedConfigWrite(ref, resolvedGroup, dataId, opType);
    }

    private void rejectMaskedConfigWrite(
            NamespaceRef ref, String resolvedGroup, String dataId, String opType) {
        String code = InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN.getCode();
        if (InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH.equals(opType)) {
            auditPublish(ref.namespaceId, resolvedGroup, dataId, false, code);
        } else if (publishAudit != null) {
            publishAudit.recordPublish(ref.namespaceId, resolvedGroup, dataId, null, false, code, opType);
        }
        recordMaskedConfigWriteDenial(ref, resolvedGroup, dataId, opType);
        throw new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.MASKED_CONFIG_WRITE_FORBIDDEN);
    }

    private void recordMaskedConfigWriteDenial(
            NamespaceRef ref, String resolvedGroup, String dataId, String opType) {
        InfraSecurityAuditService audit = this.securityAuditService;
        if (audit == null) {
            return;
        }
        try {
            McpCallContext mcpContext = McpCallContext.current();
            boolean isMcp = mcpContext != null;
            String channel = isMcp ? InfraSecurityAuditRecord.CHANNEL_MCP : InfraSecurityAuditRecord.CHANNEL_UI;
            String actorType = isMcp ? InfraSecurityAuditRecord.ACTOR_AI_AGENT : InfraSecurityAuditRecord.ACTOR_HUMAN;
            String userId = null;
            String username = null;
            TrustedClientIpResolver.ResolvedClientIp mcpResolvedIp = null;
            if (isMcp) {
                userId = mcpContext.getActorKeyId();
                username = mcpContext.getActorKeyName();
                mcpResolvedIp = resolveMcpClientIp(mcpContext);
            } else if (securityContext != null) {
                try {
                    InfraUser user = securityContext.currentUser();
                    if (user != null) {
                        userId = user.getId() == null ? null : String.valueOf(user.getId());
                        username = user.getUsername();
                    }
                } catch (RuntimeException ignored) {
                    // 安全上下文未就绪时交由 recordGuardDenial 从 HttpServletRequest 兜底提取
                }
            }
            String effectiveOp = opType == null ? InfrastructureConfigPublishAuditService.OP_TYPE_PUBLISH : opType;
            String action = "CONFIG_" + effectiveOp;
            String resource = "namespaceId=" + ref.namespaceId + ";group=" + resolvedGroup + ";dataId=" + dataId;
            String errorSummary = "Config containing masked secrets is read-only from console/MCP (" + effectiveOp + ")";
            audit.recordGuardDenial(
                    channel,
                    actorType,
                    userId,
                    username,
                    InfraSecurityAuditRecord.DOMAIN_CONFIG_CENTER,
                    "infrastructure-config-center",
                    action,
                    resource,
                    ref.environment,
                    InfraSecurityAuditService.GUARD_MASKED_CONFIG_WRITE_FORBIDDEN,
                    InfraSecurityAuditRecord.RISK_HIGH,
                    errorSummary,
                    null,
                    mcpResolvedIp,
                    false);
        } catch (RuntimeException ignored) {
            // 审计落盘异常不得阻断安全拒绝响应
        }
    }

    private TrustedClientIpResolver.ResolvedClientIp resolveMcpClientIp(McpCallContext ctx) {
        if (ctx == null) {
            return null;
        }
        String remoteIp = ctx.getRemoteIp();
        String ip = ctx.getIp();
        boolean hasRemote = !isBlank(remoteIp);
        boolean hasIp = !isBlank(ip);
        if (!hasRemote && !hasIp) {
            return null;
        }
        InfraSecurityAuditService audit = this.securityAuditService;
        TrustedClientIpResolver resolver = audit != null && audit.getClientIpResolver() != null
                ? audit.getClientIpResolver()
                : TrustedClientIpResolver.defaultLocalProxy();
        if (!hasRemote) {
            return resolver.resolve(ip.trim(), null, null);
        }
        String trimmedRemote = remoteIp.trim();
        if (!hasIp) {
            return resolver.resolve(trimmedRemote, null, null);
        }
        String trimmedIp = ip.trim();
        String normRemote = IpAllowlistMatcher.normalizeLiteralIp(trimmedRemote);
        String normIp = IpAllowlistMatcher.normalizeLiteralIp(trimmedIp);
        boolean sameIp = trimmedIp.equals(trimmedRemote)
                || (normRemote != null && normRemote.equals(normIp));
        return resolver.resolve(trimmedRemote, sameIp ? null : trimmedIp, null);
    }

    /** 删除内部审计（opType=DELETE；成功带被删内容 MD5 摘要，原文绝不进账）。 */
    private void auditDelete(
            String namespaceId, String group, String dataId, String contentMd5,
            boolean success, String reasonCode) {
        if (publishAudit != null) {
            publishAudit.recordPublish(namespaceId, group, dataId, contentMd5,
                    success, reasonCode, InfrastructureConfigPublishAuditService.OP_TYPE_DELETE);
        }
    }

    /**
     * 发布内部审计（成功补内容 MD5 摘要）；未接审计服务（旧构造器/测试替身）时静默跳过，
     * 不进业务异常路径。
     */
    private void auditPublish(
            String namespaceId, String group, String dataId,
            boolean success, String reasonCode) {
        auditPublish(namespaceId, group, dataId, null, success, reasonCode);
    }

    private void auditPublish(
            String namespaceId, String group, String dataId, String contentMd5,
            boolean success, String reasonCode) {
        if (publishAudit != null) {
            publishAudit.recordPublish(namespaceId, group, dataId, contentMd5, success, reasonCode);
        }
    }

    /** 发布类型参数：取 Data ID 扩展名小写（properties/yaml/json…）；无扩展名则 null（数据面自推）。 */
    private static String publishTypeOf(String dataId) {
        if (dataId == null) {
            return null;
        }
        int dot = dataId.lastIndexOf('.');
        if (dot < 0 || dot == dataId.length() - 1) {
            return null;
        }
        return dataId.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * 剥成对首尾引号（2026-11-21 波9）：ETag 头按 RFC 7232 形如 {@code "hex"}，前端取码
     * 通道原样回传——baseMd5 归一用。仅剥**成对**引号（长度 ≥2 且首尾同为 {@code "}）；
     * 单侧/半截引号不是合法取码形态，原样返回让 CAS 自然不命中（fail-closed 方向安全）。
     */
    static String stripPairedQuotes(String value) {
        if (value == null || value.length() < 2
                || value.charAt(0) != '"' || value.charAt(value.length() - 1) != '"') {
            return value;
        }
        return value.substring(1, value.length() - 1);
    }

    /** UTF-8 字节的 MD5 十六进制小写（GET /config 的 ETag 与 publish 的 baseMd5 同算法）。 */
    static String md5Hex(String value) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("MD5")
                    .digest((value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(Character.forDigit((item >>> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 is unavailable", ex);
        }
    }
}

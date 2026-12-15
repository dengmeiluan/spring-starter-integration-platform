package io.github.dengmeiluan.infra.core;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogOrigin;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceReadCache;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.McpToolDefinition;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 统一搜索的查询侧编排（Task 8b）——命令面板一次输入拿到多类对象的分组结果。
 *
 * <p>本类是 {@code InfrastructureUnifiedSearchService.groupByObjectType} 的**真实调用方**。
 * 在它出现之前，V11 那张表、它的 entity/mapper/XML、三条维护路径全部只写不读：
 * 账本里记过三次的「死资产累积」，这条链路的最后一环。</p>
 *
 * <h3>权限：按 object_type 下推，不是端点上一刀切</h3>
 * <p>四类对象分属三个权限域（{@code infra:connection:view}、{@code infra:config:view}
 * 与 {@code infra:resource-locator:view}），端点只能做「任一域查看权即可进门」的门禁；
 * 真正的裁剪在这里，由 {@link InfrastructureUnifiedSearchService#searchableObjectTypes}
 * 依调用者权限串产出白名单并下推进 SQL 的 {@code object_type in (...)}。
 * 若沿用单一 {@code @PreAuthorize}，只有资源定位权的用户就能枚举连接清单——
 * 与 Task 7 记录的失效模式同款。</p>
 *
 * <p><b>白名单为空即短路，不触 SQL</b>：空集合会生成 {@code in ()} 的非法 SQL
 * （mapper 的非空契约），且「无权 → 空结果」本就是 fail-closed 的正确语义。</p>
 *
 * <p><b>RESOURCE 已放行（2026-11-21 波8 R166 B4），行级判据是放行的先决条件</b>：
 * V19 给 doc 表 RESOURCE 行物化 {@code source_keys}（该逻辑组全部活跃位置的
 * source_key 集），本类 {@link #resolveResourceAuthz} 按与资源主查询同一链路
 * （allowedCatalogScope → 授权 source_key 集）预解析判据并随检索下推（SQL 侧数组
 * 求交）。判据链缺席/解析失败/为空时 RESOURCE/SOURCE 从下推白名单移除
 * （fail-closed 单组降级，其余分组照常）；判据是行级的，**单行丢弃而非组放行**——
 * 三不变量全文见 {@code searchableObjectTypes} javadoc。</p>
 *
 * <h3>CONFIG 走活桥（2026-11-21 波7）；SOURCE/MCP_TOOL/MCP_KEY 走活桥（波8 R166 B4）</h3>
 * <p>CONFIG 分区不进 doc 表（Lead 裁决：配置坐标在 Nacos 数据面实时存在、starter
 * 本地无配置持久化，物化投影链成本/一致性风险高；配置内容检索另有专职
 * search-content）。本类在 doc 查询之外，对持 {@code infra:config:view} 的调用者
 * 走 {@link #searchConfigObjects} 直查数据面，把命中的配置**坐标**并入 CONFIG 分组。</p>
 * <p>波8 扩列沿用同一裁决三次：SOURCE（源注册表小表且行级可见性与调用者授权强绑定，
 * {@link #searchSourceObjects}）、MCP_TOOL（进程内工具册，{@link #searchMcpObjects}）、
 * MCP_KEY（台账在宿主主库，跨数据源物化=触发点+漂移面）——都不写 doc 表，权限门
 * 分别是 resource-locator:view（行级再收窄）与 infra:mcp:overview。</p>
 *
 * <p><b>不加 {@code @Transactional}</b>：单次只读。本模块 PG 数据源与宿主
 * {@code @Primary} MySQL 事务管理器不同源（{@code InfrastructureConnectionSnapshotStoreImpl}
 * 记着 2.0.5 事故），加了只会得到一个名存实亡的事务。</p>
 *
 * <p>Java 8：无 {@code List.of} / {@code var} / {@code Stream.toList()}。</p>
 */
@Slf4j
@Service
public class InfrastructureUnifiedSearchQueryService {

    public record ConfigSearchScope(List<String> namespaceIds, List<String> environments) {
        public ConfigSearchScope {
            namespaceIds = namespaceIds == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(namespaceIds));
            environments = environments == null ? null
                    : Collections.unmodifiableList(new ArrayList<>(environments));
        }
    }

    private final InfrastructureUnifiedSearchDocMapper docMapper;
    private final InfrastructureSecurityContext securityContext;
    /**
     * CONFIG 活桥的数据面入口。可为 null（{@code infrastructure.config-center.enabled}
     * 缺省 false，starter 合法形态之一）：null 时 CONFIG 分组静默缺席——doc 侧结果
     * 照常返回，不因桥缺席而失败（与 {@code McpToolInvoker#unifiedSearchMapper}
     * 的可缺注入同判例；这里桥只是**加分项**，缺席语义=「该部署没有配置面」）。
     */
    private InfrastructureConfigCenterService configCenterService;

    /** 活桥总预算（毫秒）：跨命名空间遍历的软时限，见 {@link #searchConfigObjects} 的成本模型。 */
    private static final long CONFIG_BRIDGE_BUDGET_MS = 800L;
    /** 可见命名空间短缓存：命令面板逐键触发，15s 内复用上一次 listNamespaces 结果。 */
    private static final long NAMESPACE_CACHE_MS = 15_000L;
    /** 命名空间并发度：并发 listConfigs，让预算覆盖更多命名空间而不是耗在串行队列上。 */
    private static final int CONFIG_BRIDGE_CONCURRENCY = 4;
    /** Daemon 池：命令面板的候选项检索不许拖住进程退出。 */
    private static final ExecutorService CONFIG_BRIDGE_POOL = Executors.newFixedThreadPool(
            CONFIG_BRIDGE_CONCURRENCY, (runnable) -> {
                Thread thread = new Thread(runnable, "infra-unified-search-config");
                thread.setDaemon(true);
                return thread;
            });
    /** listNamespaces 短缓存（仅缓存非 null 结果；null 表示本次数据面不可用，不缓存故障）。 */
    private volatile List<InfrastructureConfigNamespaceVO> cachedNamespaces;
    private volatile long cachedNamespacesAt;

    /**
     * RESOURCE/SOURCE 行级判据的三件套（2026-11-21 波8 R166 B4，可缺注入——判据链
     * 任一件缺席即 fail-closed 丢弃相关分组，理由逐件写死在
     * {@link #resolveResourceAuthz} 的注释里）。
     */
    private InfrastructureResourcePolicy resourcePolicy;
    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureCatalogRuntime catalogRuntime;
    private InfrastructureResourceReadCache resourceReadCache =
            new InfrastructureResourceReadCache();

    /**
     * MCP_TOOL 活桥（可缺）：MCP 未启用的部署是合法形态，缺席即 MCP_TOOL 组静默空。
     * 工具册是进程内静态注册表（无 IO），活桥比物化便宜且永远新鲜——CONFIG 活桥
     * 裁决的同款理由。
     */
    private McpToolRegistry mcpToolRegistry;

    /**
     * MCP_KEY 活桥（可缺）：key 台账在宿主主库（infra_mcp_key，JdbcMcpKeyStore 类注释
     * ——刻意不进 starter 的 PG 迁移链），跨数据源物化进 doc 表 = 引入触发点与漂移面，
     * 而 key 的增删恰是高频管理动作。CONFIG 活桥裁决的同款理由，且更硬。
     */
    private McpKeyService mcpKeyService;

    /** source_key 形状（与 InfrastructureResourceLocatorServiceImpl.LOCATOR_SOURCE_KEY 同一判据：sha256 hex 64）。 */
    private static final Pattern SOURCE_KEY_SHAPE = Pattern.compile("^[0-9a-f]{64}$");

    public InfrastructureUnifiedSearchQueryService(
            InfrastructureUnifiedSearchDocMapper docMapper,
            InfrastructureSecurityContext securityContext) {
        if (docMapper == null) {
            throw new IllegalArgumentException("Unified search doc mapper is required");
        }
        if (securityContext == null) {
            throw new IllegalArgumentException("Security context is required");
        }
        this.docMapper = docMapper;
        this.securityContext = securityContext;
    }

    private io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore configSnapshotStore;

    /** PG 配置快照直查注入（存在且有数据时优先走 PG 毫秒级检索，替代 800ms 实时 Nacos 活桥）。 */
    @Autowired(required = false)
    public void setConfigSnapshotStore(
            io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore configSnapshotStore) {
        this.configSnapshotStore = configSnapshotStore;
    }

    /** 配置中心服务注入（可缺，理由见字段注释）。 */
    @Autowired(required = false)
    public void setConfigCenterService(InfrastructureConfigCenterService configCenterService) {
        this.configCenterService = configCenterService;
    }

    /** RESOURCE/SOURCE 行级判据链注入（可缺，理由见字段注释——判例同 configCenterService）。 */
    @Autowired(required = false)
    public void setResourceAuthzDeps(
            InfrastructureResourcePolicy resourcePolicy,
            InfrastructureResourceCatalogMapper catalogMapper,
            InfrastructureCatalogRuntime catalogRuntime) {
        this.resourcePolicy = resourcePolicy;
        this.catalogMapper = catalogMapper;
        this.catalogRuntime = catalogRuntime;
    }

    @Autowired(required = false)
    public void setResourceReadCache(InfrastructureResourceReadCache resourceReadCache) {
        if (resourceReadCache != null) {
            this.resourceReadCache = resourceReadCache;
        }
    }

    /** MCP 活桥注入（可缺，理由见字段注释）。 */
    @Autowired(required = false)
    public void setMcpBridges(McpToolRegistry mcpToolRegistry, McpKeyService mcpKeyService) {
        this.mcpToolRegistry = mcpToolRegistry;
        this.mcpKeyService = mcpKeyService;
    }

    /**
     * 跨对象检索并按类型分组。
     *
     * @param keyword 用户原始输入；空白/超长/含控制字符降级为空结果（命令面板边敲边搜，
     *                不该在粘贴长文本时弹错误）
     * @param limit   条目总数上限，收敛到 [1, 20]
     * @return 固定序的非空分组；无权限 / 无关键词 / 无命中均返回空列表
     */
    public List<InfrastructureUnifiedSearchGroupVO> search(String keyword, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        InfraUser user = securityContext.currentUser();
        Set<String> permissions = user == null ? null : user.getPermissions();
        List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(permissions);
        if (objectTypes.isEmpty()) {
            // fail-closed：无任何可检索类型就不查库（且空集合会生成 in () 的非法 SQL）
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);
        // RESOURCE/SOURCE 行级判据（2026-11-21 波8 R166 B4）：与资源主查询同一链路
        // （allowedCatalogScope → 授权 source_key 集）预解析。判据解析失败/为空时
        // RESOURCE 从下推白名单移除（fail-closed 降级为该组不可见，其余分组照常），
        // SOURCE 活桥同理拿到空集即空组——**单行级丢弃而非组放行**：判据是行级的，
        // 一行判据失败只丢那一行，组级全放/全禁都会把「部分来源可见」的用户推向
        // 两个错极端之一（判例全文见 searchableObjectTypes javadoc 与 mapper XML 注释）。
        List<String> authzSourceKeys = resolveResourceAuthz(permissions, objectTypes);
        List<String> pushdownTypes = new ArrayList<String>(objectTypes);
        if (authzSourceKeys == null) {
            // 判据链缺席：RESOURCE（doc 行数组求交）与 SOURCE（活桥 IN 过滤）同源同弃——
            // 留在下推列表里只会在 SQL 里拼进被 fail-closed 谓词全数丢弃的类型，
            // 白占 in (...) 名额还误导排障读日志的人。
            pushdownTypes.remove("RESOURCE");
            pushdownTypes.remove("SOURCE");
        }
        if (pushdownTypes.isEmpty()) {
            return Collections.emptyList();
        }
        ConfigSearchScope configScope = null;
        if (pushdownTypes.contains("CONFIG") && hasConfigSnapshotData()) {
            configScope = resolveConfigSearchScope(null, null);
            if (configScope == null || configScope.namespaceIds().isEmpty()) {
                pushdownTypes.remove("CONFIG");
            }
        }
        if (pushdownTypes.isEmpty()) {
            return Collections.emptyList();
        }
        List<InfrastructureUnifiedSearchDoc> docs = UnifiedSearchQueryPlanner.search(
                docMapper,
                normalized,
                InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                pushdownTypes,
                clamped,
                authzSourceKeys,
                null,
                configScope == null ? null : configScope.namespaceIds(),
                configScope == null ? null : configScope.environments());
        List<InfrastructureUnifiedSearchVO> vos = toVos(docs);
        if (pushdownTypes.contains("CONFIG") && !hasConfigSnapshotData()) {
            // 活桥结果并入后统一分组：GROUP_ORDER 里 CONFIG 紧跟 CONNECTION，
            // groupByObjectType 自会把它放进正确的桶。doc 侧与活桥侧各自持 limit 预算
            // （doc 侧是 SQL LIMIT 的全局预算，活桥侧独立），两组分开渲染，互不挤占。
            if (configScope == null) {
                vos.addAll(searchConfigObjects(normalized, permissions, clamped));
            } else {
                vos.addAll(searchConfigObjects(normalized, permissions,
                        configScope.environments(), configScope.namespaceIds(), clamped));
            }
        }
        if (pushdownTypes.contains("SOURCE")) {
            vos.addAll(searchSourceObjects(normalized, authzSourceKeys, clamped));
        }
        if (pushdownTypes.contains("MCP_TOOL") || pushdownTypes.contains("MCP_KEY")) {
            vos.addAll(searchMcpObjects(normalized, user, clamped));
        }
        return toGroups(InfrastructureUnifiedSearchService.groupByObjectType(vos));
    }

    /** True when CONFIG search can be served entirely by the masked PG projection. */
    public boolean hasConfigSnapshotData() {
        return configSnapshotStore != null && configSnapshotStore.hasAnySnapshot();
    }

    /**
     * Intersects requested CONFIG scopes with the configuration center's current visible
     * namespace registry. A missing or unavailable registry fails closed.
     */
    public ConfigSearchScope resolveConfigSearchScope(
            List<String> requestedEnvironments, List<String> requestedNamespaces) {
        if (configCenterService == null) {
            return null;
        }
        List<InfrastructureConfigNamespaceVO> visible = visibleNamespaces();
        if (visible == null) {
            return null;
        }
        Set<String> environmentFilter = normalizedScope(requestedEnvironments);
        Set<String> namespaceFilter = exactScope(requestedNamespaces);
        List<String> namespaceIds = new ArrayList<String>();
        Set<String> environments = new java.util.LinkedHashSet<String>();
        for (InfrastructureConfigNamespaceVO namespace : visible) {
            if (namespace == null || namespace.getNamespaceId() == null
                    || namespace.getNamespaceId().trim().isEmpty()) {
                continue;
            }
            String namespaceId = namespace.getNamespaceId().trim();
            String environment = namespace.getEnvironment() == null
                    ? null : namespace.getEnvironment().trim().toLowerCase(Locale.ROOT);
            if (requestedNamespaces != null && !namespaceFilter.contains(namespaceId)) {
                continue;
            }
            if (requestedEnvironments != null
                    && (environment == null || !environmentFilter.contains(environment))) {
                continue;
            }
            namespaceIds.add(namespaceId);
            if (environment != null && !environment.isEmpty()) {
                environments.add(environment);
            }
        }
        List<String> effectiveEnvironments = requestedEnvironments == null
                ? null : new ArrayList<String>(environments);
        return new ConfigSearchScope(namespaceIds, effectiveEnvironments);
    }

    private static Set<String> normalizedScope(List<String> values) {
        Set<String> normalized = new java.util.LinkedHashSet<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    normalized.add(value.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return normalized;
    }

    private static Set<String> exactScope(List<String> values) {
        Set<String> normalized = new java.util.LinkedHashSet<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    normalized.add(value.trim());
                }
            }
        }
        return normalized;
    }

    /**
     * CONFIG 活桥子检索（2026-11-21 波7）——遍历可见命名空间，按 keyword 检索配置
     * **坐标**并聚合成前 limit 条。REST 链由 {@link #search} 内部调用；MCP 侧
     * （{@code McpToolInvoker} 刻意不经本类的宿主会话）可直接调本方法并把 key 的
     * 权限串显式传入——权限判定收敛在方法内部，两条入口同一份字节。
     *
     * <p><b>语义与形态</b>：</p>
     * <ul>
     *   <li>命中 = Data ID 含 keyword 子串（数据面 {@code search=blur}，检索词由
     *       {@code DefaultInfrastructureNacosDataPlaneClient} 自动补成 {@code *kw*}，
     *       2026-11-17 宿主实测的 contains 语义——不需要 Java 侧再过滤，也不会漏
     *       「第一页没有但后面有」的命中）；整串原词匹配，不切 token（配置定位的
     *       输入习惯是敲 dataId 片段，与配置中心检索框同语义）；</li>
     *   <li>title=dataId、subtitle=namespaceId/group、objectKey={@code ns|group|dataId}
     *       （前端深链 cc-ns/cc-group/cc-kw 已按此形态解析坐标）、objectType=CONFIG；</li>
     *   <li><b>内容零出参</b>：只走 {@code listConfigs}（目录元信息 dataId/group），
     *       结构性不触碰 {@code getConfig}——对齐 invoker 对 CONNECTION 分区的口径
     *       审计注释（目录元信息可出、凭据面为零）。environment/productType/healthState
     *       对 CONFIG 恒 null；</li>
     *   <li>遍历顺序=可见命名空间的登记序，逐 ns 装满即止——「前 limit 条」是
     *       确定性的命名空间顺序优先，不是相关性排序（数据面 blur 无相关性信号）。</li>
     * </ul>
     *
     * <p><b>成本模型与限流语义</b>：命令面板逐键触发，节流依赖前端 debounce（与
     * doc 侧检索同款前提）。活桥每次调用 = listNamespaces 一次（可见集小且有界，
     * REGISTERED 模式就是登记清单）+ 每命名空间一次 {@code listConfigs}（第 1 页、
     * 页大小=limit≤20，轻量目录查询）；总预算
     * {@value #CONFIG_BRIDGE_BUDGET_MS}ms——预算耗尽即停止遍历剩余命名空间并返回
     * 已聚合部分（命令面板是即时补全，迟到比部分结果更差）。单次数据面调用自身受
     * 数据面客户端的 connect/read 超时保护（{@code requestTimeoutSeconds}）；
     * **未在桥内另起线程硬掐 800ms**——那需要常驻线程池，为命令面板候选项引入
     * 并发机器不成比例；最坏情形=首个命名空间顶满数据面超时（预算随后拦住其余）。</p>
     *
     * <p><b>诚实降级</b>（判例沿 HISTORY/LISTENER，但语义不同）：HISTORY/LISTENER 把
     * 「不支持」如实上抛是因为「没有历史」与「查不了」必须可区分；命令面板的 CONFIG
     * 组是**尽力而为的加分项**——单命名空间失败（超时/不可见竞态/任何 RuntimeException）
     * 记 warn 日志跳过，不炸整体搜索、不吞掉 doc 侧其他分组。整组缺席只意味着
     * 「这次没搜到配置」，用户还有配置中心检索框这条专职路径。</p>
     *
     * @param keyword     用户原始输入，服务层内先归一（空白/超长/控制字符 → 空结果）
     * @param permissions 调用者权限串全集（REST=宿主会话 / MCP=key 权限）；null 或
     *                    不含 {@code infra:config:view} 时 fail-closed 返回空列表
     * @param limit       聚合条数上限，收敛到 [1, 20]（默认 8）
     * @return 不可变的 CONFIG 坐标列表；桥未装配 / 无权 / 无关键词 / 零命中均返回空列表
     */
    public List<InfrastructureUnifiedSearchVO> searchConfigObjects(
            String keyword, Set<String> permissions, int limit) {
        return searchConfigObjects(keyword, permissions, null, null, limit);
    }

    /**
     * CONFIG 统一搜索：优先走 PG {@code infra_config_snapshot} 毫秒级检索（下推 environments + namespaces），
     * 仅在 PG 快照尚未装配或冷启动首同步前兜底数据面。
     */
    public List<InfrastructureUnifiedSearchVO> searchConfigObjects(
            String keyword, Set<String> permissions,
            List<String> environments, List<String> allowedNamespaces, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        if (permissions == null
                || !permissions.contains(InfrastructureUnifiedSearchService.PERMISSION_CONFIG_VIEW)) {
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);
        ConfigSearchScope configScope = resolveConfigSearchScope(environments, allowedNamespaces);
        if (configScope == null || configScope.namespaceIds().isEmpty()
                || (configScope.environments() != null
                && configScope.environments().isEmpty())) {
            return Collections.emptyList();
        }
        if (configSnapshotStore != null && configSnapshotStore.hasAnySnapshot()) {
            List<io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore.SnapshotHit> hits =
                    configSnapshotStore.searchConfigCoordinates(normalized,
                            configScope.environments(), configScope.namespaceIds(), clamped);
            List<InfrastructureUnifiedSearchVO> pgHits = new ArrayList<InfrastructureUnifiedSearchVO>(hits.size());
            for (io.github.dengmeiluan.infra.configcenter.InfrastructureConfigSnapshotStore.SnapshotHit hit : hits) {
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType("CONFIG");
                vo.setObjectKey(hit.getNamespaceId() + "|" + hit.getGroupName() + "|" + hit.getDataId());
                vo.setTitle(hit.getDataId());
                vo.setSubtitle(hit.getNamespaceId() + "/" + hit.getGroupName());
                vo.setEnvironment(hit.getEnvironment());
                pgHits.add(vo);
            }
            return Collections.unmodifiableList(pgHits);
        }
        if (configCenterService == null) {
            return Collections.emptyList();
        }

        List<InfrastructureConfigNamespaceVO> namespaces = visibleNamespaces();
        if (namespaces == null || namespaces.isEmpty()) {
            return Collections.emptyList();
        }
        List<InfrastructureConfigNamespaceVO> valid = new ArrayList<InfrastructureConfigNamespaceVO>();
        Set<String> allowedNamespaceIds = new java.util.HashSet<String>(configScope.namespaceIds());
        for (InfrastructureConfigNamespaceVO namespace : namespaces) {
            if (namespace != null && namespace.getNamespaceId() != null
                    && !namespace.getNamespaceId().trim().isEmpty()
                    && allowedNamespaceIds.contains(namespace.getNamespaceId().trim())) {
                valid.add(namespace);
            }
        }
        if (valid.isEmpty()) {
            return Collections.emptyList();
        }
        // 并发 + 总预算：每个 namespace 一次 listConfigs；串行遍历会把预算耗在队列上，
        // 后面的命名空间永远轮不到。invokeAll 按提交序返回 Future，结果仍按命名空间序聚合。
        List<Callable<List<InfrastructureUnifiedSearchVO>>> tasks =
                new ArrayList<Callable<List<InfrastructureUnifiedSearchVO>>>(valid.size());
        for (InfrastructureConfigNamespaceVO namespace : valid) {
            tasks.add(() -> configHitsOf(namespace, normalized, clamped));
        }
        List<Future<List<InfrastructureUnifiedSearchVO>>> futures;
        try {
            futures = CONFIG_BRIDGE_POOL.invokeAll(tasks, CONFIG_BRIDGE_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Collections.emptyList();
        }
        List<InfrastructureUnifiedSearchVO> hits = new ArrayList<InfrastructureUnifiedSearchVO>();
        for (int i = 0; i < futures.size() && hits.size() < clamped; i++) {
            Future<List<InfrastructureUnifiedSearchVO>> future = futures.get(i);
            if (future.isCancelled()) {
                // 预算耗尽：返回已聚合部分（见 javadoc 的成本模型——迟到比部分结果更差）
                log.warn("[UnifiedSearch] 配置活桥预算 {}ms 耗尽，已聚合 {} 条，剩余 {} 个命名空间跳过",
                        CONFIG_BRIDGE_BUDGET_MS, hits.size(), futures.size() - i);
                break;
            }
            try {
                for (InfrastructureUnifiedSearchVO hit : future.get()) {
                    if (hits.size() >= clamped) {
                        break;
                    }
                    hits.add(hit);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (java.util.concurrent.ExecutionException ex) {
                // configHitsOf 内部已按命名空间降级；这里兜底任何意外，不连坐其他分组。
                log.warn("[UnifiedSearch] 配置活桥命名空间任务失败 ex={}: {}",
                        ex.getClass().getName(), ex.getMessage());
            }
        }
        return Collections.unmodifiableList(hits);
    }

    /** 可见命名空间：15s 内复用缓存（命令面板逐键触发，不每键重拉一次目录）。 */
    private List<InfrastructureConfigNamespaceVO> visibleNamespaces() {
        long now = System.currentTimeMillis();
        List<InfrastructureConfigNamespaceVO> cached = cachedNamespaces;
        if (cached != null && now - cachedNamespacesAt < NAMESPACE_CACHE_MS) {
            return cached;
        }
        List<InfrastructureConfigNamespaceVO> fresh;
        try {
            fresh = configCenterService.listNamespaces();
        } catch (RuntimeException ex) {
            // 可见集都拿不到=配置面整体不可用：CONFIG 组缺席，不炸 doc 侧结果
            log.warn("[UnifiedSearch] 配置活桥解析可见命名空间失败 ex={}: {}",
                    ex.getClass().getName(), ex.getMessage());
            return null;
        }
        if (fresh != null) {
            cachedNamespaces = Collections.unmodifiableList(
                    new ArrayList<InfrastructureConfigNamespaceVO>(fresh));
            cachedNamespacesAt = now;
        }
        return fresh;
    }

    /** 单命名空间候选：listConfigs 第 1 页（group=null 由服务侧白名单把关），失败只空该 ns。 */
    private List<InfrastructureUnifiedSearchVO> configHitsOf(
            InfrastructureConfigNamespaceVO namespace, String keyword, int limit) {
        PageResult<InfrastructureConfigEntryVO> page;
        try {
            page = configCenterService.listConfigs(
                    namespace.getNamespaceId(), null, keyword, 1, limit);
        } catch (RuntimeException ex) {
            log.warn("[UnifiedSearch] 配置活桥 namespace={} 检索失败 ex={}: {}",
                    namespace.getNamespaceId(), ex.getClass().getName(), ex.getMessage());
            return Collections.emptyList();
        }
        List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
        if (records == null) {
            return Collections.emptyList();
        }
        List<InfrastructureUnifiedSearchVO> hits =
                new ArrayList<InfrastructureUnifiedSearchVO>(records.size());
        for (InfrastructureConfigEntryVO entry : records) {
            if (entry == null || entry.getDataId() == null || entry.getDataId().isEmpty()) {
                continue;
            }
            String group = entry.getGroup() == null ? "" : entry.getGroup();
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType("CONFIG");
            vo.setTitle(entry.getDataId());
            vo.setSubtitle(namespace.getNamespaceId() + "/" + group);
            vo.setObjectKey(namespace.getNamespaceId() + "|" + group + "|" + entry.getDataId());
            hits.add(vo);
        }
        return hits;
    }

    /**
     * RESOURCE/SOURCE 行级判据预解析（2026-11-21 波8 R166 B4）——与资源主查询
     * {@code InfrastructureResourceLocatorServiceImpl#search} 的链路**逐件同源**：
     * 权限串 → {@code InfrastructureAccessScope}（view/config 两位）→
     * {@code allowedCatalogScope(SEARCH, 全类型)}（含 prod 位置对只 view 用户的
     * SCOPE_FORBIDDEN 收窄，与资源检索同判）→ {@code selectAuthorizedSourceKeys}
     * （V7 源注册表毫秒级预解析）。统一搜索不另造第二套授权语义，照抄这一条。
     *
     * <p><b>返回值三态</b>：null=判据链不可用（依赖缺席/解析异常/无授权位置），
     * 调用侧据此把 RESOURCE 从下推白名单移除（fail-closed，组不出现）；
     * 非空=授权 source_key 集，随检索下推（RESOURCE 行数组求交、SOURCE 活桥 IN）。
     * **降级只影响 RESOURCE/SOURCE 两组**，doc 侧 CONNECTION/PLATFORM_LINK 照常
     * ——那是连接域的既有语义，不该被资源域判据链的故障连坐。</p>
     */
    public List<String> resolveResourceAuthz(
            Set<String> permissions, List<String> objectTypes) {
        if (!objectTypes.contains("RESOURCE") && !objectTypes.contains("SOURCE")) {
            return null;
        }
        if (resourcePolicy == null || catalogMapper == null || catalogRuntime == null) {
            // 判据链不完整（切片装配/测试替身）：不带判据就不放行——mapper 侧对 null
            // 的语义是 RESOURCE/SOURCE 行整段丢弃，这正是我们要的 fail-closed 形态。
            log.warn("[UnifiedSearch] RESOURCE/SOURCE 行级判据链未装配（policy/mapper/runtime 任一缺席），"
                    + "本次该两组按 fail-closed 降级");
            return null;
        }
        try {
            boolean configAllowed = permissions != null
                    && permissions.contains("infra:resource-locator:config");
            List<InfrastructureAllowedLocation> allowed = resourcePolicy.allowedCatalogScope(
                    new InfrastructureAccessScope(true, configAllowed),
                    InfrastructureCatalogAction.SEARCH,
                    EnumSet.allOf(InfrastructureResourceType.class));
            if (allowed == null || allowed.isEmpty()) {
                return null;
            }
            InfrastructureCatalogOrigin origin = catalogRuntime.origin();
            List<String> keys = resourceReadCache.authorizedSourceKeys(
                    origin, allowed,
                    () -> catalogMapper.selectAuthorizedSourceKeys(origin, allowed));
            if (keys.isEmpty()) {
                return null;
            }
            List<String> safe = new ArrayList<String>(keys.size());
            for (String key : keys) {
                String trimmed = key == null ? null : key.trim();
                if (trimmed != null && SOURCE_KEY_SHAPE.matcher(trimmed).matches()) {
                    safe.add(trimmed);
                }
            }
            return safe.isEmpty() ? null : Collections.unmodifiableList(safe);
        } catch (RuntimeException ex) {
            // 目录被禁用（requireCatalogEnabled 抛出）或解析链任何一步失败：判据缺席
            // 即不可见。整组降级而非整次搜索 500——命令面板还有连接/配置等其它分组。
            log.warn("[UnifiedSearch] RESOURCE/SOURCE 行级判据解析失败，本次该两组按 fail-closed 降级 ex={}: {}",
                    ex.getClass().getName(), ex.getMessage());
            return null;
        }
    }

    /**
     * SOURCE 活桥（2026-11-21 波8 R166 B4）：来源（接入与规则页的数据面）不进 doc 表
     * ——来源坐标在源注册表里实时存在且行数是小表（数百行），行级可见性又与调用者
     * 授权强绑定（/sources 端点本就按授权 source_key 集收窄），物化投影只会引入
     * 「注册表已变、投影未刷」的漂移面。判例与 CONFIG 活桥同款（Lead 裁决原文见
     * 类注释），实现改为查 starter 自己的源注册表。
     *
     * <ul>
     *   <li>命中 = 标识串（label/alias/dataId/namespace/instanceId/product/env/provider/
     *       sourceKey）含 keyword 子串，大小写不敏感——来源定位的输入习惯是敲
     *       别名/配置名片段，与 /sources 页检索同语义，不切 token；</li>
     *   <li>title=人读 label（product · env · alias，与
     *       InfrastructureResourceLocatorServiceImpl#sourceLabel 同口径的轻量复刻）、
     *       subtitle=provider · env、objectKey=source_key（前端 /sources?source= 深链
     *       的接收端形状校验恰好覆盖 64 位 hex）、objectType=SOURCE；</li>
     *   <li>authzSourceKeys null/空 = 判据缺席，返回空组（fail-closed，不放大可见性）；
     *       行级收窄与 /sources 端点同一道判据（授权集即过滤器）。</li>
     * </ul>
     */
    public List<InfrastructureUnifiedSearchVO> searchSourceObjects(
            String keyword, List<String> authzSourceKeys, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty() || authzSourceKeys == null || authzSourceKeys.isEmpty()) {
            return Collections.emptyList();
        }
        if (catalogMapper == null || catalogRuntime == null) {
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);
        List<InfrastructureSourceRegistryRow> rows;
        try {
            InfrastructureCatalogOrigin origin = catalogRuntime.origin();
            rows = resourceReadCache.sourceRegistryRows(origin, authzSourceKeys,
                    () -> catalogMapper.selectSourceRegistryRows(origin, authzSourceKeys));
        } catch (RuntimeException ex) {
            // 活桥是加分项：注册表读失败只让 SOURCE 组本次缺席，不炸 doc 侧其它分组
            log.warn("[UnifiedSearch] 来源活桥读注册表失败 ex={}: {}",
                    ex.getClass().getName(), ex.getMessage());
            return Collections.emptyList();
        }
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        String needle = normalized.toLowerCase(Locale.ROOT);
        Map<String, List<InfrastructureSourceRegistryRow>> bySource = new LinkedHashMap<String, List<InfrastructureSourceRegistryRow>>();
        for (InfrastructureSourceRegistryRow row : rows) {
            if (row == null || row.getSourceKey() == null) {
                continue;
            }
            List<InfrastructureSourceRegistryRow> bucket = bySource.get(row.getSourceKey());
            if (bucket == null) {
                bucket = new ArrayList<InfrastructureSourceRegistryRow>();
                bySource.put(row.getSourceKey(), bucket);
            }
            bucket.add(row);
        }
        List<InfrastructureUnifiedSearchVO> hits = new ArrayList<InfrastructureUnifiedSearchVO>();
        for (Map.Entry<String, List<InfrastructureSourceRegistryRow>> entry : bySource.entrySet()) {
            if (hits.size() >= clamped) {
                break;
            }
            List<InfrastructureSourceRegistryRow> bucket = entry.getValue();
            String label = sourceLabelOf(entry.getKey(), bucket);
            String haystack = sourceHaystack(entry.getKey(), bucket);
            if (!haystack.toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            InfrastructureSourceRegistryRow head = bucket.get(0);
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType("SOURCE");
            vo.setObjectKey(entry.getKey());
            vo.setTitle(label);
            vo.setSubtitle(joinNonBlank(" · ",
                    head.getProviderType() == null ? null : head.getProviderType().name(),
                    head.getEnvironment()));
            vo.setEnvironment(head.getEnvironment());
            vo.setProductType(head.getProductType() == null ? null : head.getProductType().name());
            hits.add(vo);
        }
        return Collections.unmodifiableList(hits);
    }

    /**
     * MCP 活桥（2026-11-21 波8 R166 B4）：MCP_TOOL（进程内工具册）+ MCP_KEY（宿主库
     * key 台账）。两桥都以 {@code infra:mcp:overview} 为门（与 McpAdminController 的
     * OVERVIEW_PERMISSION 同串）——权限判定收敛在方法内部，REST 入口与未来的直调
     * 入口同一份字节（searchConfigObjects 同款纪律）。台账可见性与 /keys 端点同判：
     * manage-all 见全部、其余只见本人（McpKeyService.Caller 承载）。
     */
    public List<InfrastructureUnifiedSearchVO> searchMcpObjects(
            String keyword, InfraUser user, int limit) {
        String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
        if (normalized.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> permissions = user == null ? null : user.getPermissions();
        if (permissions == null || !permissions.contains(
                InfrastructureUnifiedSearchService.PERMISSION_MCP_OVERVIEW)) {
            // fail-closed：无 MCP 管理权不进任何 MCP 数据面（与 searchableObjectTypes
            // 同一判定，直调入口也过这道门）
            return Collections.emptyList();
        }
        int clamped = InfrastructureUnifiedSearchService.clampLimit(limit);
        String needle = normalized.toLowerCase(Locale.ROOT);
        List<InfrastructureUnifiedSearchVO> hits = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (mcpToolRegistry != null) {
            for (McpToolDefinition definition : mcpToolRegistry.listDefinitions()) {
                if (hits.size() >= clamped) {
                    break;
                }
                if (definition == null || definition.getName() == null
                        || !definition.getName().toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType("MCP_TOOL");
                // objectKey=工具名：前端 /mcp?mcp-tool= 深链按名定位（consumeMcpDeepLink
                // 的 setSelectedTool 就是吃名字）
                vo.setObjectKey(definition.getName());
                vo.setTitle(definition.getName());
                vo.setSubtitle(definition.getActions() == null ? null
                        : definition.getActions().size() + " 个动作");
                hits.add(vo);
            }
        }
        if (mcpKeyService != null && user != null && hits.size() < clamped) {
            List<McpKeyRecord> visible;
            try {
                visible = mcpKeyService.list(
                        new McpKeyService.Caller(user.getUsername(), permissions));
            } catch (RuntimeException ex) {
                log.warn("[UnifiedSearch] MCP key 活桥读台账失败 ex={}: {}",
                        ex.getClass().getName(), ex.getMessage());
                visible = Collections.emptyList();
            }
            for (McpKeyRecord record : visible) {
                if (hits.size() >= clamped) {
                    break;
                }
                if (record == null || record.getId() == null) {
                    continue;
                }
                String name = record.getName() == null || record.getName().isEmpty()
                        ? record.getId() : record.getName();
                String owner = record.getOwner() == null ? "" : record.getOwner();
                if (!name.toLowerCase(Locale.ROOT).contains(needle)
                        && !owner.toLowerCase(Locale.ROOT).contains(needle)
                        && !record.getId().toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
                vo.setObjectType("MCP_KEY");
                // objectKey=key id：前端 /mcp?mcp-key= 深链按 id 定位（台账守卫吃 id）
                vo.setObjectKey(record.getId());
                vo.setTitle(name);
                vo.setSubtitle(owner.isEmpty() ? "MCP 密钥" : owner + " · MCP 密钥");
                hits.add(vo);
            }
        }
        return Collections.unmodifiableList(hits);
    }

    /**
     * 来源人读 label：与 InfrastructureResourceLocatorServiceImpl#sourceLabel 同口径的
     * 轻量复刻（product · env · alias，全空回 source_key 截断形）——不 import 那个
     * 类的私有方法，判据漂移由两侧同名注释互相锚定。
     */
    private static String sourceLabelOf(
            String sourceKey, List<InfrastructureSourceRegistryRow> rows) {
        StringBuilder label = new StringBuilder();
        InfrastructureSourceRegistryRow head = rows.get(0);
        if (head.getProductType() != null) {
            label.append(head.getProductType().name());
        }
        if (head.getEnvironment() != null) {
            label.append(label.length() > 0 ? " · " : "").append(head.getEnvironment());
        }
        if (head.getRegistrationAlias() != null
                && !head.getRegistrationAlias().trim().isEmpty()) {
            label.append(label.length() > 0 ? " · " : "")
                    .append(head.getRegistrationAlias().trim());
        }
        if (label.length() > 0) {
            return label.toString();
        }
        return sourceKey.length() > 12 ? sourceKey.substring(0, 8) + "…" : sourceKey;
    }

    /** 来源检索正文：全部标识串拼一锅（含跨行资源类型），命中判子串。 */
    private static String sourceHaystack(
            String sourceKey, List<InfrastructureSourceRegistryRow> rows) {
        StringBuilder haystack = new StringBuilder(sourceKey);
        for (InfrastructureSourceRegistryRow row : rows) {
            appendWithSpace(haystack, row.getRegistrationAlias());
            appendWithSpace(haystack, row.getProviderType() == null
                    ? null : row.getProviderType().name());
            appendWithSpace(haystack, row.getEnvironment());
            appendWithSpace(haystack, row.getProductType() == null
                    ? null : row.getProductType().name());
            appendWithSpace(haystack, row.getInstanceId());
            appendWithSpace(haystack, row.getNamespaceId());
            appendWithSpace(haystack, row.getNamespaceName());
            appendWithSpace(haystack, row.getConfigGroup());
            appendWithSpace(haystack, row.getDataId());
            appendWithSpace(haystack, row.getResourceType() == null
                    ? null : row.getResourceType().name());
        }
        return haystack.toString();
    }

    private static void appendWithSpace(StringBuilder sb, String value) {
        if (value != null && !value.isEmpty()) {
            sb.append(' ').append(value);
        }
    }

    private static String joinNonBlank(String separator, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(separator);
                }
                sb.append(part);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 行转 VO。**只搬 VO 上声明的那 7 个字段**——entity 的 {@code searchText} 是拼接出来的
     * 检索正文（连接侧含 connection_id/端点等原始串），{@code id} 是投影表自增主键、
     * 对前端无意义且会诱导它拿去当跳转键（真正的跳转键是 object_key）。两者都不出参。
     */
    private static List<InfrastructureUnifiedSearchVO> toVos(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs == null) {
            // mapper 返回 null 视同无命中：命令面板的空态与「一条没搜到」是同一个界面
            return vos;
        }
        for (InfrastructureUnifiedSearchDoc doc : docs) {
            if (doc == null) {
                continue;
            }
            InfrastructureUnifiedSearchVO vo = new InfrastructureUnifiedSearchVO();
            vo.setObjectType(doc.getObjectType());
            vo.setObjectKey(doc.getObjectKey());
            vo.setTitle(doc.getTitle());
            vo.setSubtitle(doc.getSubtitle());
            vo.setEnvironment(doc.getEnvironment());
            vo.setProductType(doc.getProductType());
            vo.setHealthState(doc.getHealthState());
            vos.add(vo);
        }
        return vos;
    }

    private static List<InfrastructureUnifiedSearchGroupVO> toGroups(
            LinkedHashMap<String, List<InfrastructureUnifiedSearchVO>> grouped) {
        List<InfrastructureUnifiedSearchGroupVO> groups =
                new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry : grouped.entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }
}

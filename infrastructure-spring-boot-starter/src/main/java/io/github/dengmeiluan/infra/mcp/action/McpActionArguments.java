package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAllowedLocation;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogAction;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureConsolePageType;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogRuntime;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.catalog.InfrastructureVerifyScope;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearchResult;
import io.github.dengmeiluan.infra.configcenter.ConfigContentSearcher;
import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigPublishResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureDbxConfigExporter;
import io.github.dengmeiluan.infra.core.InfrastructureRedisKeyProbeService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchQueryService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.core.UnifiedSearchQueryPlanner;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructureConsoleLinkRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceLiveSearchRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceVerifyRequest;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryContentVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceDetailVO;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;

/** Shared MCP argument validation, action allowlists, completion values, and bounded query helpers. */
public final class McpActionArguments {
    private McpActionArguments() { }

// ───────────────────────── 6 个一站式 SRE / AI-Agent 只读动作 ─────────────────────────

    /** 并行扇出专用守护线程池（table-schema-diff / namespace-drift / connection-impact 共用）。 */
    public static final java.util.concurrent.ExecutorService MCP_FANOUT_EXECUTOR =
            java.util.concurrent.Executors.newFixedThreadPool(8,
                    new java.util.concurrent.ThreadFactory() {
                        private final java.util.concurrent.atomic.AtomicInteger seq =
                                new java.util.concurrent.atomic.AtomicInteger(1);

                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "infra-mcp-fanout-" + seq.getAndIncrement());
                            t.setDaemon(true);
                            return t;
                        }
                    });

/** 可空枚举参数：缺省/null 放行（= 不过滤），给了就必须命中白名单（报错带合法值全集）。 */

    public static String requireChoiceOrNull(Map<String, Object> args, String key, Set<String> allowed) {
        String value = str(args, key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        requireChoice(key, value, allowed);
        return value;
    }

/** 可空整数：缺省返回 null；给了但不是整数由 integer 同款判例报 -32602。 */

    public static Integer optionalInteger(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(String.valueOf(value)));
        } catch (NumberFormatException ex) {
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 必须是整数，实际收到:\"" + value + "\"");
        }
    }

/** 必填非空字符串参数：缺失/空白同 -32602（与 get-config 的手写检查同一语义，收敛成一个 helper）。 */

    public static String requireText(Map<String, Object> args, String key) {
        String value = str(args, key);
        if (value == null || value.trim().isEmpty()) {
            throw McpException.invalidParams(key + " 必填");
        }
        return value;
    }


    public static long requireLong(Map<String, Object> args, String key) {
        Object value = args.get(key);
        if (value == null) {
            throw McpException.invalidParams(key + " 必填");
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            throw McpException.invalidParams(key + " 必须是整数");
        }
    }


    public static String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }


    public static int integer(Map<String, Object> args, String key, int fallback) {
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        String raw = String.valueOf(value);
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            // 2026-11-19 P0：解析失败不再静默回落默认值。pageSize:"abc" 悄悄变 20 时，
            // 模型拿到 200 会以为参数生效，后续按「每页 20」翻页数总数——整条推理链
            // 建立在一个没发生过的前提上。报错带上原值与参数名，让它一轮自我纠正。
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 必须是整数，实际收到:\"" + raw + "\"");
        }
    }

/**
     * 可选 boolean 参数解析：bool 形态照收，字符串形态（"true"/"false"，忽略大小写与
     * 首尾空白）容错——MCP 客户端把布尔序列化成字符串并不罕见。无法识别的值按
     * {@link #integer} 同款判例报 -32602 而不是静默回落：模型传 "yes" 被悄悄当 false
     * 时，它以为开关生效了，拿「没过滤注释的 diff」继续推理——比报错危害大。
     */

    public static boolean bool(Map<String, Object> args, String key, boolean fallback) {
        Object value = args.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String raw = String.valueOf(value).trim();
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw McpException.invalidParams(
                "参数 \"" + key + "\" 必须是布尔值（true/false），实际收到:\"" + raw + "\"");
    }

@SuppressWarnings("unchecked")

    public static List<String> strings(Map<String, Object> args, String key) {
        Object value = args.get(key);
        List<String> result = new ArrayList<String>();
        if (value instanceof List) {
            for (Object item : (List<Object>) value) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
        }
        return result;
    }

/**
     * healthState 双形态解析（2026-11-19 R34 多值化）：string（老客户端单值，照收）
     * 或 array（「只看异常」= [DEGRADED, BLOCKED]）。归一口径与 REST
     * QueryNormalizer#normalizeHealthStates 同款——null/空白项跳过（宽松语义：
     * 空项是调用方序列化的边角，不是攻击面）、trim+大写归一（四态封闭枚举，
     * 归一后仍封闭）、未知值 -32602 带合法值全集、LinkedHashSet 去重保序
     * （重复项不给 service 层添无意义的多余 SQL IN 项）。全空数组＝不过滤，
     * 与「不传该参数」等价（REST 侧同款语义）。既不是 string 也不是 array 的
     * 形态（如 number/object）按格式错误 -32602——静默忽略会让模型以为过滤生效。
     */
    @SuppressWarnings("unchecked")

    public static List<String> healthStates(Object raw, String paramName) {
        if (raw == null) {
            return Collections.emptyList();
        }
        List<String> values;
        if (raw instanceof String) {
            values = Collections.singletonList((String) raw);
        } else if (raw instanceof List) {
            values = new ArrayList<String>();
            for (Object item : (List<Object>) raw) {
                values.add(item == null ? null : String.valueOf(item));
            }
        } else {
            throw McpException.invalidParams("参数 \"" + paramName + "\" 必须是字符串或字符串数组，实际收到: "
                    + raw.getClass().getSimpleName());
        }
        Set<String> normalized = new LinkedHashSet<String>();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            String upper = value.trim().toUpperCase(Locale.ROOT);
            // 报错带**原值**而非归一值：模型要能对上是自己写的哪一项坏了
            if (!HEALTH_STATE_VALUES.contains(upper)) {
                throw McpException.invalidParams("参数 \"" + paramName + "\" 的值 \"" + value
                        + "\" 不在合法枚举内：合法值是 " + sortedJoin(HEALTH_STATE_VALUES));
            }
            normalized.add(upper);
        }
        return new ArrayList<String>(normalized);
    }


    public static <E extends Enum<E>> List<E> enums(Class<E> type, Map<String, Object> args, String key) {
        List<E> result = new ArrayList<E>();
        for (String raw : strings(args, key)) {
            result.add(enumValue(type, key, raw));
        }
        return result;
    }


    public static <E extends Enum<E>> E enumValue(Class<E> type, String key, String raw) {
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException ex) {
            throw McpException.invalidParams(key + " 含未知枚举值 " + raw);
        }
    }

// ══════════ 2026-11-19 P0：参数严格化与配额回显的支撑件 ══════════

    /**
     * 连接排序键合法值：与 InfrastructureConnectionQueryNormalizer#sortBy 同集。
     * 2026-11-19 P1 改 LinkedHashSet：校验语义（contains）不变，但补全候选
     * {@link #completionEnumValues} 直接迭代同一份集合——迭代顺序即声明顺序，
     * 不再需要为补全另造一份有序清单（两份清单必然漂移）。
     */

    public static final Set<String> SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("name", "verifiedAt", "latency"));

/** 排序方向合法值：与 normalizer 收敛后的两态一致（不再容忍大小写变体——让模型写对）。 */

    public static final Set<String> SORT_ORDER_VALUES =
            new LinkedHashSet<String>(Arrays.asList("asc", "desc"));

/**
     * 连接健康状态过滤合法值（2026-11-19 R34）：与
     * InfrastructureConnectionQueryNormalizer#HEALTH_STATES 同集——大写四态
     * （落库列 health_state 存大写，见 V8 迁移 CHECK 约束），不引入服务端不认识的值。
     * LinkedHashSet 理由同 {@link #SORT_BY_VALUES}：completion 候选迭代同一份集合，
     * 声明序即候选序。为什么加：AI 排障「只看 DEGRADED 的连接」是真诉求，
     * REST 侧早有该过滤，MCP 工具面此前一直没暴露。
     */

    public static final Set<String> HEALTH_STATE_VALUES =
            new LinkedHashSet<String>(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"));

/**
     * live-search 环境合法值（2026-11-21 波9）：与 REST DTO
     * {@code InfrastructureResourceLiveSearchRequest} 的 {@code @Pattern(dev|qa|uat)}
     * 同集——实时探测是非生产动作，prod 是结构性非法值（不是「写错了环境名」）。
     * service 层 {@code requireLiveSearchEnvironment}（prod → SCOPE_FORBIDDEN）是
     * 第二道兜底；MCP 层先按参数问题 -32602 拒下，报错带合法值全集。
     */

    public static final Set<String> LIVE_SEARCH_ENVIRONMENTS =
            new LinkedHashSet<String>(Arrays.asList("dev", "qa", "uat"));

/**
     * 平台链接排序键白名单（2026-11-19 P1，infra_platform_links.list 强化）：VO 里
     * 语义稳定且可比较的字段。不收 url/account/remark——它们是自由文本，按它排序
     * 没有目录语义；与连接的 {@link #SORT_BY_VALUES} 是**两份不同集合**（同名参数
     * sortBy 在两个工具下合法值不同），completion 候选按工具分家，见
     * {@link #completionEnumValues}。LinkedHashSet 理由同 SORT_BY_VALUES：
     * 声明序即补全候选序。
     */

    public static final Set<String> PLATFORM_LINK_SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("linkName", "platformGroup", "environment", "sortNo"));

/**
     * 资源搜索排序键白名单（2026-11-19，infra_resources.search 补排序）：与服务端
     * InfrastructureResourceLocatorServiceImpl#resourceOrderByOf 的 switch 分支同集
     * （投影表物理列 instance_count/last_seen_at/display_name 的别名），不引入服务端
     * 不认识的值。与连接的 {@link #SORT_BY_VALUES}、平台链接的
     * {@link #PLATFORM_LINK_SORT_BY_VALUES} 是**三份不同集合**——同名参数 sortBy 在
     * 三个工具下合法值不同，completion 候选按工具分家，见 {@link #completionEnumValues}。
     * LinkedHashSet 理由同 SORT_BY_VALUES：声明序即补全候选序。
     */

    public static final Set<String> RESOURCE_SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("instanceCount", "lastSeenAt", "displayName"));

/** 平台链接分页默认每页条数：与连接/资源目录的默认 20 对齐。 */

    public static final int PLATFORM_LINK_DEFAULT_PAGE_SIZE = 20;

/** 平台链接分页每页上限：与 config_center list-configs 的 200 上限同款。 */

    public static final int PLATFORM_LINK_MAX_PAGE_SIZE = 200;

/**
     * 统一搜索取数窗口上限（2026-11-19 offset 翻页）：offset+limit（limit 已收敛
     * [1,20]）之和的硬上限。统一搜索是命令面板语义，200 = 单页 20 × 10 页深度，
     * 再深就该换更精确的检索词或走带分页的专属工具（infra_connections.list /
     * infra_resources.search），而不是继续翻命令面板。防的不只是滥用：投影分区是
     * 整表投影（数千行量级），无界 offset 会把它整表拉回 JVM。
     */

    public static final int UNIFIED_SEARCH_MAX_WINDOW = 200;

/**
     * 各 tool.action 的已知参数白名单。key = "工具名.动作名"。
     *
     * <p>为什么在 invoker 而不是 registry：schema 的 properties 是**全动作并集**的扁平表
     * （additionalProperties:true），按动作收窄只能发生在真正知道 action 的派发层。
     * 白名单必须与本类各分支实际读取的参数保持同步——新增参数时两处一起改，
     * 漏登记的后果是误拒（fail-closed 方向，可接受）；反向（白名单有、代码不读）
     * 是静默忽略，正是本表要消灭的行为，review 时重点看这个方向。</p>
     */

    public static final Map<String, Set<String>> KNOWN_ARGUMENTS;


    static {
        Map<String, Set<String>> known = new LinkedHashMap<String, Set<String>>();
        // 只读动作一概不收 confirm：confirm 是写动作的语义，出现在只读调用里
        // 说明调用端模板拼错了动作——报错比静默忽略更能暴露它。
        // 2026-11-19 P1：list 从零参数（全量倾倒）升级为过滤/分页/排序。注意
        // environment/platformGroup 在这里是**过滤参数**，与 create/update 里的同名
        // **赋值参数**语义不同——参数名同、语义随动作，白名单按动作各自登记。
        registerKnownArguments(known, "infra_platform_links.list",
                "keyword", "environment", "platformGroup", "pageNum", "pageSize",
                "sortBy", "sortOrder");
        // 2026-11-20：单条单查（只读；list 的过滤/排序参数一概不收——单查按 id 定位，
        // 混进 keyword 说明调用端拼错了动作）。
        registerKnownArguments(known, "infra_platform_links.get",
                "id");
        registerKnownArguments(known, "infra_platform_links.create",
                "confirm", "platformGroup", "linkName", "environment", "url",
                "account", "password", "remark", "sortNo");
        registerKnownArguments(known, "infra_platform_links.update",
                "confirm", "id", "platformGroup", "linkName", "environment", "url",
                "account", "password", "remark", "sortNo");
        registerKnownArguments(known, "infra_platform_links.delete",
                "confirm", "id");
        // 2026-11-19 R34：list 补 healthState（AI 排障「只看降级连接」）。refresh 刻意
        // 不加——它是重写动作，排障过滤没有意义，传了会被本表拦下（fail-closed）。
        // 2026-11-19 刀1：list/search 补 cursor（游标续页，与 pageNum 互斥）。
        registerKnownArguments(known, "infra_connections.list",
                "keyword", "pageNum", "pageSize", "sortBy", "sortOrder", "healthState",
                "healthStates", "environments", "productTypes", "categories", "cursor",
                "compact", "fields");
        // 2026-11-25：实例聚合（只读）。参数只有五个；分页用 pageNum/pageSize（无游标）。
        registerKnownArguments(known, "infra_connections.instances",
                "keyword", "pageNum", "pageSize", "environments", "productTypes");
        // 2026-11-25：连接×资源清册（只读）。参数只收过滤与上限；分页/排序由清册内部控制
        // （一次要把全量扫完才有汇总，调用方传 pageNum 会与「截断」语义打架）。
        registerKnownArguments(known, "infra_connections.census",
                "keyword", "environments", "productTypes", "healthState", "maxConnections",
                "freshnessWindowSeconds", "detail", "onlyStale", "limit");
        registerKnownArguments(known, "infra_connections.refresh",
                "confirm", "keyword", "pageNum", "pageSize", "sortBy", "sortOrder",
                "environments", "productTypes");
        // 2026-11-20：单连接校验历史（只读；与 REST /{connectionId}/verification-history 同源）。
        registerKnownArguments(known, "infra_connections.verification-history",
                "connectionId");
        // 2026-11-20：单连接单查（只读；只收 connectionId，其余同上不收）。
        registerKnownArguments(known, "infra_connections.get",
                "connectionId");
        // 2026-11-25：连接→资源/配置反查（只读）。用户问「这条连接生成了哪些资源」。
        registerKnownArguments(known, "infra_connections.related",
                "connectionId", "limit");
        // 2026-11-25：单连接只读校验（生产 fail-closed）。
        registerKnownArguments(known, "infra_connections.verify",
                "connectionId");
        // 2026-11-21 波9：Redis 单 key 探活（只读；与 REST /{connectionId}/redis-key/probe
        // 的路径参数+body 同名同义。confirm 不收：只读动作收 confirm 说明拼错了动作）。
        registerKnownArguments(known, "infra_connections.redis-key-probe",
                "connectionId", "key", "environment", "keyword");
        registerKnownArguments(known, "infra_connections.cloud-api",
                "operation", "provider", "product", "region", "instanceId", "virtualHost",
                "topic", "groupId", "workspace", "namespace", "deploymentId", "jobId",
                "limit", "offset", "environment", "db");
        // 2026-11-24 + P0 加固：DBX 一键导入配置（只读；支持 exportToken 与 encryptForKeyId RSA 加密）。
        registerKnownArguments(known, "infra_connections.dbx-config",
                "exportToken", "encryptForKeyId");
        // 一站式连接逆向影响面分析（托管资源分布 + 定义配置 + 有界脱敏业务 Nacos 引用反查）。
        registerKnownArguments(known, "infra_connections.connection-impact",
                "connectionId", "includeConfigRefs", "limit");
        // 2026-11-19：search 补 sortBy/sortOrder（REST 侧 resourceOrderByOf 早有同款排序，
        // 白名单三份分家见 RESOURCE_SORT_BY_VALUES）。refresh-single 刻意不加——它是
        // 单资源重写动作，排序无意义，传了会被本表拦下（fail-closed）。
        registerKnownArguments(known, "infra_resources.search",
                "keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "pageNum", "pageSize",
                "sortBy", "sortOrder", "cursor", "locationHealth", "compact", "fields");
        registerKnownArguments(known, "infra_resources.refresh-single",
                "confirm", "resourceKey");
        // 2.0.159：陈旧来源定向刷新（测试域限定；dryRun 只给计划不扫）。
        registerKnownArguments(known, "infra_resources.refresh-stale",
                "confirm", "environments", "olderThanSeconds", "maxSources",
                "sourceIds", "dryRun");
        // 2026-11-20：来源声明（只读；sourceId 是 MCP 侧补的精确过滤）。
        registerKnownArguments(known, "infra_resources.sources",
                "sourceId");
        // 2026-11-20：单资源单查（只读；只收 resourceKey——search 的过滤/分页/排序
        // 参数对单查无意义，混进来说明拼错了动作）。
        registerKnownArguments(known, "infra_resources.get",
                "resourceKey");
        // 2026-11-21：资源详情面板族（只读；与 REST 五个懒加载端点同名同义——
        // table-metadata 比 REST 的 @RequestParam 多不了任何参数，其余四个只收
        // resourceKey。confirm 一概不收：只读动作收 confirm 说明调用端拼错了动作）。
        registerKnownArguments(known, "infra_resources.table-metadata",
                "resourceKey", "structureVariantId", "environment");
        registerKnownArguments(known, "infra_resources.table-inspect",
                "resourceKey", "tableName", "environment", "database", "structureVariantId");
        registerKnownArguments(known, "infra_resources.topic-health",
                "resourceKey", "topicName", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.consumer-group-inspect",
                "resourceKey", "groupId", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.table-schema-diff",
                "resourceKey", "tableName", "database",
                "leftEnvironment", "rightEnvironment", "leftVariantId", "rightVariantId");
        registerKnownArguments(known, "infra_resources.database-inspect",
                "resourceKey", "databaseName", "environment", "keyword", "pageNum", "pageSize", "refresh");
        registerKnownArguments(known, "infra_resources.index-inspect",
                "resourceKey", "indexName", "collectionName", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.topic-config",
                "resourceKey");
        registerKnownArguments(known, "infra_resources.consumer-group-detail",
                "resourceKey");
        registerKnownArguments(known, "infra_resources.index-mapping",
                "resourceKey", "environment");
        registerKnownArguments(known, "infra_resources.detail-panels",
                "resourceKey", "environment", "refresh");
        registerKnownArguments(known, "infra_resources.cloud-detail",
                "resourceKey", "operation", "topic", "groupId", "provider", "product", "environment");
        // 2026-11-21 波9 W-J2（registry 欠账回收）：资源只读探针族三支——与 REST
        // POST /resource-locator/{verify,live-search,console-link} 的 body 字段同名同义。
        // 只读动作一概不收 confirm（与详情面板族同款 fail-closed）。
        registerKnownArguments(known, "infra_resources.verify",
                "resourceKey", "scope");
        registerKnownArguments(known, "infra_resources.live-search",
                "keyword", "environment", "productType", "resourceType");
        registerKnownArguments(known, "infra_resources.console-link",
                "resourceKey", "pageType");
        registerKnownArguments(known, "infra_config_center.list-namespaces");
        registerKnownArguments(known, "infra_config_center.list-groups",
                "keyword");
        registerKnownArguments(known, "infra_config_center.list-configs",
                "namespaceId", "group", "keyword", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_config_center.get-config",
                "namespaceId", "dataId", "group");
        // 2026-11-19 刀2：批量取原文（排障对比 5-10 份配置；dataIds 1~10，逐项隔离失败）。
        registerKnownArguments(known, "infra_config_center.get-configs",
                "namespaceId", "dataIds", "group");
        // 2026-11-21 R149：diff 补两个可选 boolean 开关（与 REST /diff 同名同义，缺省 false）。
        registerKnownArguments(known, "infra_config_center.diff",
                "leftNamespaceId", "leftGroup", "leftDataId",
                "rightNamespaceId", "rightGroup", "rightDataId",
                "ignoreWhitespace", "ignoreComments");
        // 2026-11-20：组级对比（四个坐标参数全必填——组级对比的前提是两侧分组都确定）。
        registerKnownArguments(known, "infra_config_center.diff-group",
                "leftNamespaceId", "leftGroup", "rightNamespaceId", "rightGroup");
        // 2026-11-20：内容搜索（keyword 必填；namespaceId/group 可选收窄；pageSize 默认 20 上限 50）。
        registerKnownArguments(known, "infra_config_center.search-content",
                "keyword", "namespaceId", "group", "pageSize");
        // 2026-11-20：配置历史（坐标三件全必填——历史端点按 dataId 精确检索；
        // get-history 的 nid 来自 list-history 的 records；pageNum/pageSize 只属于 list-history）。
        registerKnownArguments(known, "infra_config_center.list-history",
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_config_center.get-history",
                "namespaceId", "group", "dataId", "nid");
        // 2026-11-20：监听者查询（坐标三件全必填——「改了配置哪些实例还没收到」的排障入口）。
        registerKnownArguments(known, "infra_config_center.list-listeners",
                "namespaceId", "group", "dataId");
        // 2026-11-21 配置写路径：发布一份配置全文（坐标三件+全文+乐观锁码+确认，
        // group 可空=public 分组，与 REST POST /config-center/publish 的 body 字段同名同义）。
        // 2026-11-22 betaIps 全链：可选灰度 IP 列表（逗号分隔 IPv4，缺省=正式发布）。
        registerKnownArguments(known, "infra_config_center.publish-config",
                "namespaceId", "group", "dataId", "content", "baseMd5", "betaIps", "confirm");
        // 2026-11-21 波10 DELETE 链：删除一份配置（坐标三件+乐观锁码+确认；expectedMd5
        // 在 MCP 面必传防误删——REST 面可空，见 invoker 分支注释；与 REST POST
        // /config-center/delete 的 body 字段同名同义。content 一概不收：删除没有内容语义，
        // 混进来说明调用端拼错了动作——fail-closed 拦下）。
        registerKnownArguments(known, "infra_config_center.delete-config",
                "namespaceId", "group", "dataId", "expectedMd5", "confirm");
        // 2026-11-22 波14 W-J3：一键回滚（写动作——坐标三件+回滚源 nid+乐观锁码+确认，
        // 与 REST POST /config-center/rollback 的 body 字段同名同义；expectedMd5 与
        // delete-config 同判例必传，content/baseMd5 一概不收：回滚没有「新内容」语义，
        // 内容源在服务端内部直达数据面 history，混进来说明调用端拼错了动作——fail-closed 拦下）。
        registerKnownArguments(known, "infra_config_center.rollback-config",
                "namespaceId", "group", "dataId", "nid", "expectedMd5", "confirm");
        // 2026-11-22 波14 W-J3：发布审计流水查询（只读；三个坐标参数全部可选过滤，
        // 分页照 list-history 形态——confirm 不收：只读动作收 confirm 说明拼错了动作）。
        registerKnownArguments(known, "infra_config_center.publish-audit",
                "namespaceId", "group", "dataId", "pageNum", "pageSize");
        // 2026-11-22 波14 W-J3：配置→资源位置反查（只读；dataId 必填=精确匹配坐标，
        // namespaceId/group 可选收窄，limit 默认 20 上限 50——超限 -32602）。
        registerKnownArguments(known, "infra_config_center.referencing-resources",
                "namespaceId", "group", "dataId", "limit");
        // 跨命名空间配置漂移扫描（只读；并行对比两侧目录存在性与 MD5，零明文凭据）。
        registerKnownArguments(known, "infra_config_center.namespace-drift",
                "leftNamespaceId", "rightNamespaceId", "group", "keyword", "limit");
        registerKnownArguments(known, "infra_session.session");
        registerKnownArguments(known, "infra_session.security-audit",
                "channel", "domain", "outcome", "riskLevel", "environment", "actor",
                "keyword", "guardOnly", "limit", "pageNum", "pageSize");
        // 2026-11-19：search 补 offset（翻页：此前只有 limit≤20，模型拿到第一页就停）。
        registerKnownArguments(known, "infra_unified_search.search",
                "q", "limit", "offset", "environments", "namespaces", "types");
        registerKnownArguments(known, "infra_search.search",
                "keyword", "q", "query", "limit", "offset", "environments", "namespaces", "types");
        // 2026-11-19 刀3：审计查询（与 REST /keys/calls 的查询参数同名同义，四同步之一）。
        registerKnownArguments(known, "infra_mcp_admin.calls",
                "keyId", "window", "status", "minMs", "keyword", "limit", "offset");
        // 2026-11-20：三份聚合。白名单只收五个筛选位（与 calls 同名同义），刻意不收
        // limit/offset——call-stats 不翻页（聚合窗口由服务端取最宽 ADMIN_STATS_WINDOW），
        // 传了会被本表拦下，报错消息引导去用 calls（fail-closed）。
        registerKnownArguments(known, "infra_mcp_admin.call-stats",
                "keyId", "window", "status", "minMs", "keyword");
        // 2026-11-20：密钥台账四动作。keys-list 是分页台账（keyword 三路子串 + pageNum/pageSize，
        // 默认/上限与 calls 同一副）；get/rotate/revoke 只收 keyId（写动作加 confirm）。
        // 与 REST /keys 同一条 McpKeyService 链，参数语义同名同义（四同步）。
        registerKnownArguments(known, "infra_mcp_admin.keys-list",
                "keyword", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_mcp_admin.keys-get",
                "keyId");
        registerKnownArguments(known, "infra_mcp_admin.keys-rotate",
                "keyId", "confirm");
        registerKnownArguments(known, "infra_mcp_admin.keys-revoke",
                "keyId", "confirm");
        registerKnownArguments(known, "infra_diagnose.diagnose", "action", "serviceId", "resourceKey", "connectionId",
                "target", "name", "host", "query", "clue", "leftEnvironment", "rightEnvironment",
                "serviceId", "environment", "depth");
        KNOWN_ARGUMENTS = Collections.unmodifiableMap(known);
    }


    public static void registerKnownArguments(Map<String, Set<String>> known,
                                               String toolAction, String... params) {
        Set<String> allowed = new HashSet<String>(Arrays.asList(params));
        if (allowed.contains("keyword") || allowed.contains("q")) {
            allowed.add("query");
        }
        known.put(toolAction, Collections.unmodifiableSet(allowed));
    }

/**
     * 未知参数拦截：消息列出非法参数名与该动作的合法参数全集。
     * 未登记的 tool.action 组合直接放行——后续 actionUnsupported/toolNotFound 的
     * 报错更准确，这里不抢（也避免未来新增动作时忘了同步白名单被误拦）。
     *
     * <p>"action" 一律放行：它是 JSON-RPC 派发的路由参数（真实调用形态就是
     * {@code arguments: {"action": "list", ...}}，见 McpProductionWriteE2ETest），
     * 属于所有动作共用的协议参数，不属于任何单个动作的业务参数——拦它等于拦掉
     * 每一次合法调用。</p>
     */

    public static void requireKnownArguments(String tool, String action, Map<String, Object> args) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null || args.isEmpty()) {
            return;
        }
        for (String key : args.keySet()) {
            if ("action".equals(key)) {
                continue;
            }
            if (!known.contains(key)) {
                String suggestion = didYouMean(key, known);
                throw McpException.invalidParams(
                        "参数 \"" + key + "\" 不是 " + tool + "." + action
                                + " 认识的参数：该动作的合法参数是 "
                                + (known.isEmpty() ? "（无——不接受任何参数）" : sortedJoin(known))
                                + (suggestion == null ? "" : "；didYouMean=" + suggestion));
            }
        }
    }


    public static String sortedJoin(Set<String> values) {
        List<String> sorted = new ArrayList<String>(values);
        java.util.Collections.sort(sorted);
        return sorted.toString();
    }

    public static String didYouMean(String value, Set<String> candidates) {
        if (value == null || candidates == null || candidates.isEmpty()) {
            return null;
        }
        String best = null;
        int distance = Integer.MAX_VALUE;
        for (String candidate : candidates) {
            int d = editDistance(value.toLowerCase(java.util.Locale.ROOT), candidate.toLowerCase(java.util.Locale.ROOT));
            if (d < distance) {
                distance = d;
                best = candidate;
            }
        }
        return distance <= Math.max(2, value.length() / 2) ? best : null;
    }

    private static int editDistance(String left, String right) {
        int[] row = new int[right.length() + 1];
        for (int i = 0; i <= right.length(); i++) row[i] = i;
        for (int i = 1; i <= left.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int prior = row[j];
                row[j] = Math.min(Math.min(row[j] + 1, row[j - 1] + 1),
                        diagonal + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1));
                diagonal = prior;
            }
        }
        return row[right.length()];
    }


    public static void requireChoice(String key, String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw McpException.invalidParams("参数 \"" + key + "\" 的值 \"" + value
                    + "\" 不在合法枚举内：合法值是 " + sortedJoin(allowed));
        }
    }

// ══════════ 2026-11-19 P1：completion 候选（与校验白名单同源） ══════════

    /**
     * {@code completion/complete} 的工具参数名候选：直接读 {@link #KNOWN_ARGUMENTS}。
     *
     * <p>2026-11-19 P1：补全建议了一个 invoker 会拒绝的参数，比不补全更糟——
     * 模型照建议填参，下一轮就撞 INVALID_PARAMS。所以候选必须与校验白名单**同一份**
     * 常量（抽出来共享，绝不复制第二份清单）。「action」是路由参数（ref 里已含
     * tool.action），不出现在参数名候选里。
     */

    public static String mapToLegacyCompletionTool(String tool) {
        if (McpToolRegistry.TOOL_CONFIGS.equals(tool) || McpToolRegistry.TOOL_CONFIG_WRITE.equals(tool)) {
            return "infra_config_center";
        }
        if (McpToolRegistry.TOOL_SEARCH.equals(tool)) {
            return "infra_unified_search";
        }
        if (McpToolRegistry.TOOL_ADMIN_READ.equals(tool) || McpToolRegistry.TOOL_ADMIN_WRITE.equals(tool)) {
            return "infra_mcp_admin";
        }
        return tool;
    }


    public static List<String> completionArgumentNames(String tool, String action) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null) {
            known = KNOWN_ARGUMENTS.get(mapToLegacyCompletionTool(tool) + "." + action);
        }
        if (known == null) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<String>();
        for (String name : known) {
            if (!"action".equals(name)) {
                names.add(name);
            }
        }
        Collections.sort(names);
        return names;
    }

/**
     * {@code completion/complete} 的枚举值候选：只对**该校验白名单里真实存在**的参数给值，
     * 值来自 invoker 校验时用的同一份来源（sortBy/sortOrder 是常量集，枚举参数是同一个
     * enum 类）——白名单外的参数返回空，运行时数据（keyword/namespaceId 等）不猜。
     */

    public static List<String> completionEnumValues(String tool, String action, String argument) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null) {
            known = KNOWN_ARGUMENTS.get(mapToLegacyCompletionTool(tool) + "." + action);
        }
        if (known == null || !known.contains(argument)) {
            return Collections.emptyList();
        }
        if ("sortBy".equals(argument)) {
            // 2026-11-19 P1：sortBy 白名单按工具分家——连接（name/verifiedAt/latency）、
            // 平台链接（linkName/platformGroup/environment/sortNo）、资源（instanceCount/
            // lastSeenAt/displayName）不是同一份。若此处不分家，任一工具的补全会建议
            // 别的工具的排序键，模型照候选填参下一轮必撞 -32602——违反
            // 「补全永不建议一个 invoker 会拒绝的值」。
            if ("infra_platform_links".equals(tool)) {
                return new ArrayList<String>(PLATFORM_LINK_SORT_BY_VALUES);
            }
            if ("infra_resources".equals(tool)) {
                return new ArrayList<String>(RESOURCE_SORT_BY_VALUES);
            }
            return new ArrayList<String>(SORT_BY_VALUES);
        }
        if ("sortOrder".equals(argument)) {
            return new ArrayList<String>(SORT_ORDER_VALUES);
        }
        if ("healthState".equals(argument)) {
            return new ArrayList<String>(HEALTH_STATE_VALUES);
        }
        if ("matchMode".equals(argument)) {
            return enumNames(InfrastructureMatchMode.values());
        }
        if ("productTypes".equals(argument)) {
            return enumNames(InfrastructureProductType.values());
        }
        if ("resourceTypes".equals(argument)) {
            return enumNames(InfrastructureResourceType.values());
        }
        if ("structureStatuses".equals(argument)) {
            return enumNames(InfrastructureStructureStatus.values());
        }
        /*
         * 2026-11-21 波9 W-J2：只读探针族的枚举候选（与校验白名单同源）。单数形态的
         * productType/resourceType 只有 live-search 收，跨工具不歧义；environment
         * 刻意限定 infra_resources——平台链接的 environment 是开放字符串过滤域
         * （qa≠QA、可自定义环境名），给它建议三值枚举会建议一个 service 不认识的值。
         */
        if ("scope".equals(argument)) {
            return enumNames(InfrastructureVerifyScope.values());
        }
        if ("pageType".equals(argument)) {
            return enumNames(InfrastructureConsolePageType.values());
        }
        if ("productType".equals(argument)) {
            return enumNames(InfrastructureProductType.values());
        }
        if ("resourceType".equals(argument)) {
            return enumNames(InfrastructureResourceType.values());
        }
        if ("environment".equals(argument) && "infra_resources".equals(tool)) {
            return new ArrayList<String>(LIVE_SEARCH_ENVIRONMENTS);
        }
        return Collections.emptyList();
    }


    public static List<String> enumNames(Enum<?>[] values) {
        List<String> names = new ArrayList<String>(values.length);
        for (Enum<?> value : values) {
            names.add(value.name());
        }
        return names;
    }

// ───────────────────────── 新增动作私有辅助方法 ─────────────────────────

    public static String trimToNullText(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }


    public static int boundedIntArg(Map<String, Object> args, String key, int fallback, int min, int max) {
        int val = integer(args, key, fallback);
        if (val < min || val > max) {
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 超出范围 [" + min + ", " + max + "]，实际收到: " + val);
        }
        return val;
    }


    public static <T> List<T> runParallelPair(
            java.util.concurrent.Callable<T> leftTask,
            java.util.concurrent.Callable<T> rightTask) {
        java.util.concurrent.Future<T> leftFuture = MCP_FANOUT_EXECUTOR.submit(leftTask);
        java.util.concurrent.Future<T> rightFuture = MCP_FANOUT_EXECUTOR.submit(rightTask);
        long deadline = io.github.dengmeiluan.infra.core.InfrastructureCancelContext.deadlineMillis();
        try {
            long rem1 = Math.max(1L, deadline - System.currentTimeMillis());
            T leftVal = leftFuture.get(rem1, java.util.concurrent.TimeUnit.MILLISECONDS);
            long rem2 = Math.max(1L, deadline - System.currentTimeMillis());
            T rightVal = rightFuture.get(rem2, java.util.concurrent.TimeUnit.MILLISECONDS);
            List<T> pair = new ArrayList<T>(2);
            pair.add(leftVal);
            pair.add(rightVal);
            return pair;
        } catch (java.util.concurrent.ExecutionException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw McpException.internal("并行查询失败：" + (cause == null ? ex.getMessage() : cause.getMessage()));
        } catch (java.util.concurrent.TimeoutException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            throw new java.util.concurrent.CancellationException("并行查询超过取消上下文截止时间");
        } catch (InterruptedException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("并行查询被中断");
        } catch (RuntimeException ex) {
            leftFuture.cancel(true);
            rightFuture.cancel(true);
            throw ex;
        }
    }
}

package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把 MCP 工具调用派发到后端服务（三中心 + 统一搜索 + 会话）。
 *
 * <p>连接/资源只读查询：连接 list 不吃宿主会话（服务内部不依赖 currentUser）；
 * 资源 search 显式构造 {@link InfrastructureAccessScope}——viewAllowed 恒真（已前置校验权限），
 * configAllowed 取 API-key 权限集，避免外部接入借 MCP 越权到写域。
 * 权限按工具/动作粒度 fail-closed：认证通过 ≠ 有权看全部。
 *
 * <p>2026-11-19 P0 强化（对 LLM 调用方）：① 参数严格化——整数/枚举/参数名拼错一律
 * 返回 JSON-RPC INVALID_PARAMS 而不是静默回落默认值。静默回落对人是宽容，
 * 对模型是陷阱：它看到 200 会以为 pageSize:"abc" 生效了，然后在「为什么每页还是 20 条」
 * 上浪费整轮上下文。inputSchema 是 additionalProperties:true 的扁平表（全动作共用），
 * schema 层拦不住拼错，只能在 invoker 层按动作白名单拦。
 * ② infra_session 回显三档配额余量（60s/日/月），让模型撞 429 之前能预判、能节流。
 *
 * <p>2026-11-19 P1：{@code completion/complete} 的工具参数候选也从本类出
 * （completionArgumentNames / completionEnumValues / completionNamespaceIds）——候选与
 * 校验白名单是**同一份**常量，补全永远不会建议一个 invoker 会拒绝的参数。
 */
public class McpToolInvoker implements McpToolDispatcher {

    static final String CONNECTION_VIEW = "infra:connection:view";
    static final String CONNECTION_REFRESH = "infra:connection:refresh";
    static final String RESOURCE_VIEW = "infra:resource-locator:view";
    static final String RESOURCE_CONFIG = "infra:resource-locator:config";
    static final String CONFIG_CENTER_VIEW = "infra:config:view";

    private final InfrastructurePlatformLinkService platformLinkService;
    private final InfrastructureConnectionService connectionService;
    private final InfrastructureResourceLocatorService resourceLocatorService;
    private final InfrastructureConfigCenterService configCenterService;
    /**
     * 2026-11-19 P0：统一搜索数据面（infra_unified_search）。可为 null（宿主未装配
     * PG 投影面/MCP 独立开门），null 时该工具明确拒绝而不是返回空结果——
     * 「空结果」会被模型当成「真没有」，误导方向。
     */
    private final InfrastructureUnifiedSearchDocMapper unifiedSearchMapper;
    /**
     * 2026-11-19 P0：session 动作回显配额余量用的查询面。可为 null（未装配密钥面），
     * null 时配额块如实标 enforced=false，不影响身份/权限回显。
     */
    private final McpKeyService keyService;

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService) {
        this(platformLinkService, connectionService, resourceLocatorService, null);
    }

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService,
                          InfrastructureConfigCenterService configCenterService) {
        this(platformLinkService, connectionService, resourceLocatorService, configCenterService,
                null, null);
    }

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService,
                          InfrastructureConfigCenterService configCenterService,
                          InfrastructureUnifiedSearchDocMapper unifiedSearchMapper,
                          McpKeyService keyService) {
        this.platformLinkService = platformLinkService;
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.configCenterService = configCenterService;
        this.unifiedSearchMapper = unifiedSearchMapper;
        this.keyService = keyService;
    }

    @Override
    public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;
        // 2026-11-19 P0：未知参数在分派前拦截。schema 是 additionalProperties:true 的
        // 扁平表，拼错的参数名（page_Size / keywork）schema 层不报错、服务层读不到
        // 只能静默忽略——模型以为过滤生效了，实际拿到的是全量第一页。
        requireKnownArguments(tool, action, args);

        if ("infra_platform_links".equals(tool)) {
            if (platformLinkService == null) {
                // 与 infra_config_center 的 null 检查同理：不能报「action 不支持」——
                // 那会把「宿主只开 MCP、核心未装配」误导成「工具没实现」。明说缺什么。
                // （2026-11-16 真实宿主 boot 实证：MCP 独立开门是合法形态，本依赖必须可缺。）
                throw McpException.forbidden(
                        "平台链接模块未装配：infrastructure.enabled=false 时核心组件不装配，"
                                + "平台链接工具不可用；如需使用请开启基础设施核心装配");
            }
            if ("list".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return platformLinkService.list();
            }
            if ("create".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
                // 生产写禁令：MCP 永不得在生产建档
                McpProductionGuard.requireNonProductionPlatformLinkWrite(request);
                return platformLinkService.create(request);
            }
            if ("update".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
                Long id = requireLong(args, "id");
                // 生产写禁令：既有行与目标环境两侧都查（改到 qa 也是对生产行的写）
                McpProductionGuard.requireNonProductionPlatformLinkMutation(
                        platformLinkService, id, request);
                return platformLinkService.update(id, request);
            }
            if ("delete".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                long id = requireLong(args, "id");
                // 生产写禁令：删生产链接等同删除生产入口
                McpProductionGuard.requireNonProductionPlatformLinkMutation(
                        platformLinkService, id, null);
                platformLinkService.delete(id);
                Map<String, Object> deleted = new LinkedHashMap<String, Object>();
                deleted.put("deleted", id);
                return deleted;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_connections".equals(tool)) {
            if ("list".equals(action)) {
                requirePermission(principal, CONNECTION_VIEW);
                return connectionService.list(connectionQuery(args));
            }
            if ("refresh".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, CONNECTION_VIEW);
                requirePermission(principal, CONNECTION_REFRESH);
                requireConfirm(args);
                InfrastructureConnectionQuery query = connectionQuery(args);
                // 生产写禁令（硬不变量）：environments 为空=全环境含生产，一律拒绝。
                McpProductionGuard.requireNonProductionConnectionRefresh(query);
                return connectionService.refresh(query);
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_resources".equals(tool)) {
            if ("search".equals(action)) {
                requirePermission(principal, RESOURCE_VIEW);
                return resourceLocatorService.search(resourceQuery(args), resourceScope(principal));
            }
            if ("refresh-single".equals(action)) {
                requireWrite(principal);
                requirePermission(principal, RESOURCE_CONFIG);
                requireConfirm(args);
                String resourceKey = str(args, "resourceKey");
                if (resourceKey == null || resourceKey.isEmpty()) {
                    throw McpException.invalidParams("resourceKey 必填");
                }
                // 生产写禁令：以资源实际位置判定（不信调用方自报环境），查不到也拒绝。
                McpProductionGuard.requireNonProductionResourceRefresh(
                        resourceLocatorService, resourceKey, resourceScope(principal));
                return resourceLocatorService.refreshSingleResource(resourceKey, resourceScope(principal));
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_config_center".equals(tool)) {
            // 服务配置中心：三个只读 action，全部要求 infra:config:view。
            // 本工具没有任何写动作——注册表里也不许出现（只登记已实现 action）。
            if (configCenterService == null) {
                // 不能报「action 不支持」——那会把「运维忘开配置中心」误导成「工具没实现」，
                // 排查方向直接跑偏。明说是未启用。
                throw McpException.forbidden(
                        "服务配置中心未启用：请在宿主配置 infrastructure.config-center.enabled=true");
            }
            if ("list-namespaces".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterService.listNamespaces();
            }
            if ("list-groups".equals(action)) {
                /*
                 * 2026-11-19：跨命名空间的分组索引（服务端 60s TTL 缓存）。
                 * 为什么单独给这个 action：外部调用方最常问「有哪些分组 / 某关键字下有哪些分组」，
                 * 而 list-configs 需要先知道 namespaceId 且只返回 Data ID——两者不能互相替代。
                 */
                requirePermission(principal, CONFIG_CENTER_VIEW);
                return configCenterService.listGroups(str(args, "keyword"));
            }
            if ("list-configs".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String namespaceId = str(args, "namespaceId");
                if (namespaceId == null || namespaceId.isEmpty()) {
                    throw McpException.invalidParams("namespaceId 必填");
                }
                return configCenterService.listConfigs(namespaceId, str(args, "group"),
                        str(args, "keyword"), integer(args, "pageNum", 1),
                        integer(args, "pageSize", 50));
            }
            if ("get-config".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String namespaceId = str(args, "namespaceId");
                String dataId = str(args, "dataId");
                if (namespaceId == null || namespaceId.isEmpty()) {
                    throw McpException.invalidParams("namespaceId 必填");
                }
                if (dataId == null || dataId.isEmpty()) {
                    throw McpException.invalidParams("dataId 必填");
                }
                return configCenterService.getConfig(namespaceId, str(args, "group"), dataId);
            }
            if ("diff".equals(action)) {
                requirePermission(principal, CONFIG_CENTER_VIEW);
                String leftNamespaceId = str(args, "leftNamespaceId");
                String leftDataId = str(args, "leftDataId");
                String rightNamespaceId = str(args, "rightNamespaceId");
                if (leftNamespaceId == null || leftNamespaceId.isEmpty()) {
                    throw McpException.invalidParams("leftNamespaceId 必填");
                }
                if (leftDataId == null || leftDataId.isEmpty()) {
                    throw McpException.invalidParams("leftDataId 必填");
                }
                if (rightNamespaceId == null || rightNamespaceId.isEmpty()) {
                    throw McpException.invalidParams("rightNamespaceId 必填");
                }
                // rightDataId 可空＝自动配对；配不上时返回 paired=false，调用方必须读这个字段，
                // 不能把空 diff 当成「两边一样」。
                return configCenterService.diffConfig(leftNamespaceId, str(args, "leftGroup"),
                        leftDataId, rightNamespaceId, str(args, "rightGroup"),
                        str(args, "rightDataId"));
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_unified_search".equals(tool)) {
            /*
             * 2026-11-19 P0：REST /api/infrastructure/search 的 MCP 暴露（复用同一张
             * V11 投影表与同一套静态编排）。权限与 REST 同构：门禁是「两权之一」，
             * 裁剪按 key 权限下推 object_type——这里刻意不走 InfrastructureUnifiedSearchQueryService：
             * 它内部用宿主会话（securityContext.currentUser()）裁剪，而 MCP 调用是
             * API-key 认证、无宿主会话，直接复用会把所有 key 都裁成空结果
             * （与资源 search 显式构造 AccessScope 而不吃宿主会话是同一条判例）。
             */
            if (unifiedSearchMapper == null) {
                // 与 infra_config_center 的 null 检查同理：不能把「投影面未装配」
                // 报成「工具没实现」，排查方向会跑偏。
                throw McpException.forbidden(
                        "统一搜索未装配：依赖 PG 投影表 infra_unified_search_doc（宿主未提供"
                                + "对应数据源或 MyBatis 装配）；如需使用请检查基础设施核心装配");
            }
            if ("search".equals(action)) {
                requireAnyViewPermission(principal);
                String keyword = str(args, "q");
                int limit = integer(args, "limit", 8);
                String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
                List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                        principal.getPermissions());
                // 与 QueryService 同款短路：无关键词（空白/超长/控制字符按命令面板语义
                // 降级为空而非报错）或无可检索类型都不触 SQL——空 objectTypes 会拼出
                // in () 的非法 SQL，且「无权 → 空结果」本就是 fail-closed 的正确语义。
                if (normalized.isEmpty() || objectTypes.isEmpty()) {
                    return Collections.emptyList();
                }
                List<InfrastructureUnifiedSearchDoc> docs = unifiedSearchMapper.search(
                        normalized,
                        InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                        objectTypes,
                        InfrastructureUnifiedSearchService.clampLimit(limit));
                return unifiedSearchGroups(docs);
            }
            throw McpException.actionUnsupported(tool, action);
        }
        if ("infra_session".equals(tool)) {
            if ("session".equals(action)) {
                Map<String, Object> session = new LinkedHashMap<String, Object>();
                session.put("name", principal.getName());
                session.put("permissions", new ArrayList<String>(principal.getPermissions()));
                session.put("allowWrite", principal.isAllowWrite());
                // P1：标注 key 来源（store=面板签发 / config=宿主 yml bootstrap）。
                // 两者配额语义不同（yml key 不受配额、不可撤销），混成一个数字会让接入方
                // 以为「面板里没有这把 key」；allowedTools 空表示不限制。
                session.put("source", principal.getSource());
                session.put("allowedTools", new ArrayList<String>(principal.getAllowedTools()));
                session.put("keyId", principal.getKeyId());
                // 2026-11-19 P0：补三档配额余量。只回身份不回配额时，模型只能靠
                // 撞 429 才知道额度紧张——那一次失败调用本身就消耗了配额外的重试轮次。
                session.put("quota", quotaView(principal));
                return session;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        throw McpException.toolNotFound(tool);
    }

    private InfrastructureConnectionQuery connectionQuery(Map<String, Object> args) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        String keyword = str(args, "keyword");
        if (keyword != null) {
            query.setKeyword(keyword);
        }
        query.setPageNum(integer(args, "pageNum", 1));
        query.setPageSize(integer(args, "pageSize", 20));
        String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            // 2026-11-19 P0：排序键白名单。服务端 normalizer 对非法值静默回退 name——
            // 对人宽容，对模型是陷阱：它传 sortBy="latencyMs"（不存在）会拿到 200 与
            // name 序，还以为排序生效。MCP 层必须报错，消息里给出合法值。
            // 白名单与 InfrastructureConnectionQueryNormalizer#sortBy 完全同集，不引入
            // 服务端不认识的新值。
            requireChoice("sortBy", sortBy, SORT_BY_VALUES);
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
            query.setSortOrder(sortOrder);
        }
        /*
         * 2026-11-19 R34：healthState 过滤透传。AI 排障「只看 DEGRADED 的连接」是
         * 真诉求——REST 侧早有（QueryNormalizer#normalizeHealthStates），MCP 工具面
         * 此前没暴露。单值严格匹配大写四态（与 sortBy 同款 fail-fast：非法值报
         * INVALID_PARAMS 带合法值全集；不做小写归一——sortOrder 同判例，让模型写对，
         * 分不清「大小写随便」和「枚举名要对」比一次报错更费上下文）。透传时包成
         * 单元素列表交给 service——DTO 字段是复数 healthStates（REST 是多选），
         * MCP 暴露单值足够覆盖「只看降级」的排障形态，语义与 REST 同源。
         */
        String healthState = str(args, "healthState");
        if (healthState != null) {
            requireChoice("healthState", healthState, HEALTH_STATE_VALUES);
            query.setHealthStates(Collections.singletonList(healthState));
        }
        query.setEnvironments(strings(args, "environments"));
        query.setProductTypes(strings(args, "productTypes"));
        return query;
    }

    private InfrastructureResourceQuery resourceQuery(Map<String, Object> args) {
        InfrastructureResourceQuery query = new InfrastructureResourceQuery();
        String keyword = str(args, "keyword");
        if (keyword != null) {
            query.setKeyword(keyword);
        }
        String parentPath = str(args, "parentPath");
        if (parentPath != null) {
            query.setParentPath(parentPath);
        }
        String matchMode = str(args, "matchMode");
        if (matchMode != null && !matchMode.isEmpty()) {
            query.setMatchMode(enumValue(InfrastructureMatchMode.class, "matchMode", matchMode));
        }
        query.setEnvironments(strings(args, "environments"));
        query.setProductTypes(enums(InfrastructureProductType.class, args, "productTypes"));
        query.setResourceTypes(enums(InfrastructureResourceType.class, args, "resourceTypes"));
        query.setStructureStatuses(enums(InfrastructureStructureStatus.class, args, "structureStatuses"));
        query.setPageNum(integer(args, "pageNum", 1));
        query.setPageSize(integer(args, "pageSize", 20));
        return query;
    }

    private InfrastructureAccessScope resourceScope(McpPrincipal principal) {
        return new InfrastructureAccessScope(true, principal.hasPermission(RESOURCE_CONFIG));
    }

    private InfrastructurePlatformLinkSaveRequest platformLinkRequest(Map<String, Object> args) {
        InfrastructurePlatformLinkSaveRequest request = new InfrastructurePlatformLinkSaveRequest();
        request.setPlatformGroup(str(args, "platformGroup"));
        request.setLinkName(str(args, "linkName"));
        request.setEnvironment(str(args, "environment"));
        request.setUrl(str(args, "url"));
        request.setAccount(str(args, "account"));
        String password = str(args, "password");
        if (password != null) {
            request.setPassword(password);
        }
        request.setRemark(str(args, "remark"));
        Object sortNo = args.get("sortNo");
        if (sortNo != null) {
            try {
                request.setSortNo(Integer.valueOf(String.valueOf(sortNo)));
            } catch (NumberFormatException ex) {
                throw McpException.invalidParams("sortNo 必须是整数");
            }
        }
        return request;
    }

    private static long requireLong(Map<String, Object> args, String key) {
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

    private void requirePermission(McpPrincipal principal, String permission) {
        if (!principal.hasPermission(permission)) {
            throw McpException.forbidden("缺少权限 " + permission);
        }
    }

    /** 写操作总闸：API-key 必须显式 allow-write（默认 false，fail-closed）。 */
    private void requireWrite(McpPrincipal principal) {
        if (!principal.isAllowWrite()) {
            throw McpException.forbidden("写操作未授权（该 API-key allow-write=false）");
        }
    }

    /** 破坏性动作需调用方显式 confirm=true——对齐 ES 工作台的 elicitation 确认语义。 */
    private void requireConfirm(Map<String, Object> args) {
        Object confirm = args.get("confirm");
        if (!(confirm instanceof Boolean) || !((Boolean) confirm)) {
            throw McpException.invalidParams("写操作需 confirm=true 显式确认");
        }
    }

    private static String str(Map<String, Object> args, String key) {
        Object value = args.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int integer(Map<String, Object> args, String key, int fallback) {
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
            // 建在一个没发生过的前提上。报错带上原值与参数名，让它一轮自我纠正。
            throw McpException.invalidParams(
                    "参数 \"" + key + "\" 必须是整数，实际收到:\"" + raw + "\"");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Map<String, Object> args, String key) {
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

    private static <E extends Enum<E>> List<E> enums(Class<E> type, Map<String, Object> args, String key) {
        List<E> result = new ArrayList<E>();
        for (String raw : strings(args, key)) {
            result.add(enumValue(type, key, raw));
        }
        return result;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String key, String raw) {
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
    private static final Set<String> SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("name", "verifiedAt", "latency"));
    /** 排序方向合法值：与 normalizer 收敛后的两态一致（不再容忍大小写变体——让模型写对）。 */
    private static final Set<String> SORT_ORDER_VALUES =
            new LinkedHashSet<String>(Arrays.asList("asc", "desc"));

    /**
     * 连接健康状态过滤合法值（2026-11-19 R34）：与
     * InfrastructureConnectionQueryNormalizer#HEALTH_STATES 同集——大写四态
     * （落库列 health_state 存大写，见 V8 迁移 CHECK 约束），不引入服务端不认识的值。
     * LinkedHashSet 理由同 {@link #SORT_BY_VALUES}：completion 候选迭代同一份集合，
     * 声明序即候选序。为什么加：AI 排障「只看 DEGRADED 的连接」是真诉求，
     * REST 侧早有该过滤，MCP 工具面此前一直没暴露。
     */
    private static final Set<String> HEALTH_STATE_VALUES =
            new LinkedHashSet<String>(Arrays.asList("HEALTHY", "DEGRADED", "BLOCKED", "UNKNOWN"));

    /**
     * 各 tool.action 的已知参数白名单。key = "工具名.动作名"。
     *
     * <p>为什么在 invoker 而不是 registry：schema 的 properties 是**全动作并集**的扁平表
     * （additionalProperties:true），按动作收窄只能发生在真正知道 action 的派发层。
     * 白名单必须与本类各分支实际读取的参数保持同步——新增参数时两处一起改，
     * 漏登记的后果是误拒（fail-closed 方向，可接受）；反向（白名单有、代码不读）
     * 是静默忽略，正是本表要消灭的行为，review 时重点看这个方向。</p>
     */
    private static final Map<String, Set<String>> KNOWN_ARGUMENTS;

    static {
        Map<String, Set<String>> known = new LinkedHashMap<String, Set<String>>();
        // 只读动作一概不收 confirm：confirm 是写动作的语义，出现在只读调用里
        // 说明调用端模板拼错了动作——报错比静默忽略更能暴露它。
        registerKnownArguments(known, "infra_platform_links.list");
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
        registerKnownArguments(known, "infra_connections.list",
                "keyword", "pageNum", "pageSize", "sortBy", "sortOrder", "healthState",
                "environments", "productTypes");
        registerKnownArguments(known, "infra_connections.refresh",
                "confirm", "keyword", "pageNum", "pageSize", "sortBy", "sortOrder",
                "environments", "productTypes");
        registerKnownArguments(known, "infra_resources.search",
                "keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_resources.refresh-single",
                "confirm", "resourceKey");
        registerKnownArguments(known, "infra_config_center.list-namespaces");
        registerKnownArguments(known, "infra_config_center.list-groups",
                "keyword");
        registerKnownArguments(known, "infra_config_center.list-configs",
                "namespaceId", "group", "keyword", "pageNum", "pageSize");
        registerKnownArguments(known, "infra_config_center.get-config",
                "namespaceId", "dataId", "group");
        registerKnownArguments(known, "infra_config_center.diff",
                "leftNamespaceId", "leftGroup", "leftDataId",
                "rightNamespaceId", "rightGroup", "rightDataId");
        registerKnownArguments(known, "infra_session.session");
        registerKnownArguments(known, "infra_unified_search.search",
                "q", "limit");
        KNOWN_ARGUMENTS = Collections.unmodifiableMap(known);
    }

    private static void registerKnownArguments(Map<String, Set<String>> known,
                                               String toolAction, String... params) {
        known.put(toolAction, Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(params))));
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
    private static void requireKnownArguments(String tool, String action, Map<String, Object> args) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null || args.isEmpty()) {
            return;
        }
        for (String key : args.keySet()) {
            if ("action".equals(key)) {
                continue;
            }
            if (!known.contains(key)) {
                throw McpException.invalidParams(
                        "参数 \"" + key + "\" 不是 " + tool + "." + action
                                + " 认识的参数（可能是参数名拼错，它会被静默忽略）：该动作的合法参数是 "
                                + (known.isEmpty() ? "（无——不接受任何参数）" : sortedJoin(known)));
            }
        }
    }

    private static String sortedJoin(Set<String> values) {
        List<String> sorted = new ArrayList<String>(values);
        java.util.Collections.sort(sorted);
        return sorted.toString();
    }

    private static void requireChoice(String key, String value, Set<String> allowed) {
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
    static List<String> completionArgumentNames(String tool, String action) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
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
    static List<String> completionEnumValues(String tool, String action, String argument) {
        Set<String> known = KNOWN_ARGUMENTS.get(tool + "." + action);
        if (known == null || !known.contains(argument)) {
            return Collections.emptyList();
        }
        if ("sortBy".equals(argument)) {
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
        return Collections.emptyList();
    }

    private static List<String> enumNames(Enum<?>[] values) {
        List<String> names = new ArrayList<String>(values.length);
        for (Enum<?> value : values) {
            names.add(value.name());
        }
        return names;
    }

    /**
     * {@code completion/complete} 的 namespaceId 动态候选（仅 {@code infra_config_center.*}）。
     *
     * <p>为什么是实例方法且落在本类：只有 invoker 持有 {@code configCenterService}；
     * handler 通过它已持有的 dispatcher 字段 {@code instanceof} 回到这里——刻意**不**给
     * {@code McpToolDispatcher} 加补全方法：那是宿主可实现的 SPI，为一个尽力而为的
     * 补全面扩大 SPI 不值。未装配 configCenterService / dispatcher 不是本类（测试替身、
     * 宿主自定义派发）/ 缺 {@code infra:config:view} 权限，一律返回空——补全是尽力而为
     * 语义，如实为空好过报错（权限边界与 list-namespaces 同门：签发的范围=执行的边界）。
     * 数据面异常也吞成空：补全失败绝不能让 JSON-RPC 层报错。
     */
    List<String> completionNamespaceIds(McpPrincipal principal) {
        if (configCenterService == null || principal == null
                || !principal.hasPermission(CONFIG_CENTER_VIEW)) {
            return Collections.emptyList();
        }
        try {
            List<InfrastructureConfigNamespaceVO> namespaces = configCenterService.listNamespaces();
            List<String> ids = new ArrayList<String>();
            if (namespaces != null) {
                for (InfrastructureConfigNamespaceVO namespace : namespaces) {
                    if (namespace != null && namespace.getNamespaceId() != null) {
                        ids.add(namespace.getNamespaceId());
                    }
                }
            }
            return ids;
        } catch (RuntimeException ex) {
            return Collections.emptyList();
        }
    }

    /**
     * 2026-11-19 P0：session 动作的配额块。三档（60s 窗口 / UTC 日 / UTC 月）各回
     * limit/used/remaining；查询全部复用既有方法（McpKeyService#findById +
     * McpKeyRecord#countToday/#countThisMonth），不新造查询路径。
     *
     * <p>不可得的三种形态（未装配 keyService / yml bootstrap key / 记录刚被删）都如实
     * 标 enforced=false 并说明原因——「少一块信息」远好于编一个 0 或漏掉整个字段
     * 让模型猜。yml key 本就不受配额（见 McpAccessService 的认证顺序注释），回显
     * enforced=false 是在告诉模型「不用省着用」，这本身就是决策输入。</p>
     */
    private Map<String, Object> quotaView(McpPrincipal principal) {
        Map<String, Object> quota = new LinkedHashMap<String, Object>();
        if (keyService == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "宿主未装配 MCP 密钥面，配额信息不可用");
            return quota;
        }
        if (!principal.isStoreKey() || principal.getKeyId() == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "config（宿主 yml bootstrap）key 不受配额约束");
            return quota;
        }
        McpKeyRecord record = keyService.findById(principal.getKeyId());
        if (record == null) {
            quota.put("enforced", Boolean.FALSE);
            quota.put("note", "key 记录不存在（可能刚被删除或轮换）");
            return quota;
        }
        long now = System.currentTimeMillis();
        quota.put("enforced", Boolean.TRUE);
        quota.put("minute", quotaUsage(record.getRequestsPerMinute(), windowUsed(record, now)));
        quota.put("day", quotaUsage(record.getDailyQuota(), record.countToday(now)));
        quota.put("month", quotaUsage(record.getMonthlyQuota(), record.countThisMonth(now)));
        return quota;
    }

    /**
     * 当前 60s 窗口已用。与 McpKeyService#reserveQuota 同一重置判据（窗口过期即视为 0）：
     * 过期窗口里的旧计数直接回显会虚报「已用满」，模型看到 remaining=0 会不必要地节流。
     * 60_000L 与 McpKeyService.WINDOW_MILLIS 同值（那是 private 常量，此处只能复制字面量）。
     */
    private static long windowUsed(McpKeyRecord record, long now) {
        return now - record.getWindowStart() < 60_000L ? record.getWindowCount() : 0L;
    }

    private static Map<String, Object> quotaUsage(long limit, long used) {
        Map<String, Object> usage = new LinkedHashMap<String, Object>();
        usage.put("limit", Long.valueOf(limit));
        usage.put("used", Long.valueOf(used));
        usage.put("remaining", Long.valueOf(Math.max(0L, limit - used)));
        return usage;
    }

    /** 统一搜索的门禁：两域查看权任一即可（与 REST 控制器的 @PreAuthorize「或」同构）。 */
    private void requireAnyViewPermission(McpPrincipal principal) {
        if (!principal.hasPermission(CONNECTION_VIEW) && !principal.hasPermission(RESOURCE_VIEW)) {
            throw McpException.forbidden(
                    "缺少权限 " + CONNECTION_VIEW + " 或 " + RESOURCE_VIEW + "（任一即可）");
        }
    }

    /**
     * entity → 分组 VO。与 {@code InfrastructureUnifiedSearchQueryService#toVos/toGroups}
     * 同款（它们是 private static，无法直接复用；只搬 VO 声明的 7 个字段，searchText
     * 与投影表自增 id 刻意不出参——理由见那边的 javadoc，两处若加字段必须同步）。
     */
    private static List<InfrastructureUnifiedSearchGroupVO> unifiedSearchGroups(
            List<InfrastructureUnifiedSearchDoc> docs) {
        List<InfrastructureUnifiedSearchVO> vos = new ArrayList<InfrastructureUnifiedSearchVO>();
        if (docs != null) {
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
        }
        List<InfrastructureUnifiedSearchGroupVO> groups = new ArrayList<InfrastructureUnifiedSearchGroupVO>();
        for (Map.Entry<String, List<InfrastructureUnifiedSearchVO>> entry
                : InfrastructureUnifiedSearchService.groupByObjectType(vos).entrySet()) {
            InfrastructureUnifiedSearchGroupVO group = new InfrastructureUnifiedSearchGroupVO();
            group.setObjectType(entry.getKey());
            group.setLabel(InfrastructureUnifiedSearchService.objectTypeLabel(entry.getKey()));
            group.setItems(entry.getValue());
            groups.add(group);
        }
        return groups;
    }
}

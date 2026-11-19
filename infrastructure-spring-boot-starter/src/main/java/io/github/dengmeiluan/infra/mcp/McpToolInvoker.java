package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.InfrastructureUnifiedSearchService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.key.McpKeyException;
import io.github.dengmeiluan.infra.mcp.key.McpKeyPermissions;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRecord;
import io.github.dengmeiluan.infra.mcp.key.McpKeyRole;
import io.github.dengmeiluan.infra.mcp.key.McpKeyService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchGroupVO;
import io.github.dengmeiluan.infra.vo.InfrastructureUnifiedSearchVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
                return platformLinkPage(args);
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
                /*
                 * 2026-11-19：补 offset 翻页（此前只有 limit≤20，命中多于 20 条时模型
                 * 拿到第一页就停，「翻不了页」是审计缺口）。语义=先按既有全序（title
                 * 精确置顶 → pdb.score → title asc，见 mapper XML）取满 offset+limit 的
                 * 取数窗口，再在窗口内切片——排序/置顶逻辑零改动，offset 只是后移起点。
                 * offset<0 是格式错误 -32602（integer() 已对非整数 fail-fast）；offset
                 * 超过实际命中数返回空分组而非报错（「翻完了」不是「出错了」）。
                 * 取数窗口 offset+limit 有硬上限 UNIFIED_SEARCH_MAX_WINDOW=200：统一搜索
                 * 是命令面板语义（单页 ≤20），窗口越界报 -32602 而非静默收敛——对齐
                 * 连接侧「超界 pageNum 拒绝」判例：收敛 offset 等于静默把模型翻到的页
                 * 换成另一页，比报错更误导。mapper 不改（LIMIT 参数本就是自由整数，
                 * 收敛责任在调用侧；SQL 无 OFFSET 子句，切片在 Java 侧做）。
                 * 不加 nextOffset 提示字段：①「还有更多」只能按取数窗口满载**推断**
                 * （窗口满≠一定还有，边界处会误导模型多打一轮空调用）；② 返回形状要从
                 * 分组数组包一层对象，对既有调用方是破坏性变更。判断「翻完」用
                 * 「本页条目数 < limit」即可（窗口语义下该推断精确成立）。
                 */
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                String normalized = InfrastructureUnifiedSearchService.normalizeKeyword(keyword);
                List<String> objectTypes = InfrastructureUnifiedSearchService.searchableObjectTypes(
                        principal.getPermissions());
                // 与 QueryService 同款短路：无关键词（空白/超长/控制字符按命令面板语义
                // 降级为空而非报错）或无可检索类型都不触 SQL——空 objectTypes 会拼出
                // in () 的非法 SQL，且「无权 → 空结果」本就是 fail-closed 的正确语义。
                if (normalized.isEmpty() || objectTypes.isEmpty()) {
                    return Collections.emptyList();
                }
                int window = offset + InfrastructureUnifiedSearchService.clampLimit(limit);
                if (window > UNIFIED_SEARCH_MAX_WINDOW) {
                    throw McpException.invalidParams("offset+limit 超出单次可翻页窗口上限 "
                            + UNIFIED_SEARCH_MAX_WINDOW + "（limit 已收敛到 [1,20]）：请缩小 offset 或收窄检索词");
                }
                List<InfrastructureUnifiedSearchDoc> docs = unifiedSearchMapper.search(
                        normalized,
                        InfrastructureUnifiedSearchService.phrasePrefixTokens(normalized),
                        objectTypes,
                        window);
                return unifiedSearchGroups(slice(docs, offset, window));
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
        if ("infra_mcp_admin".equals(tool)) {
            // 2026-11-19 刀3：ADMIN 审计查询（只读）。与 REST /keys/calls 同源同语义——
            // 筛选/越权/分页判定全部复用 McpKeyService#calls（其内部就是 McpCallFilter），
            // 本分支只做角色门 + 参数严格化 + 形状裁剪，绝不复制第二套筛选口径。
            if ("calls".equals(action)) {
                requireAdminRole(principal);
                if (keyService == null) {
                    // 与 infra_config_center 的 null 检查同判例：不能把「宿主未装配密钥面」
                    // 报成「工具没实现」——排查方向会跑偏
                    throw McpException.forbidden(
                            "MCP 密钥面未装配（infrastructure.mcp.enabled=true 时自动装配；"
                                    + "自定义 McpToolDispatcher 接入方需传入 McpKeyService）："
                                    + "infra_mcp_admin.calls 不可用");
                }
                String keyId = str(args, "keyId");
                String window = requireChoiceOrNull(args, "window", ADMIN_WINDOW_VALUES);
                String status = requireChoiceOrNull(args, "status", ADMIN_STATUS_VALUES);
                String keyword = str(args, "keyword");
                Integer minMs = optionalInteger(args, "minMs");
                if (minMs != null && minMs.intValue() < 0) {
                    throw McpException.invalidParams(
                            "参数 \"minMs\" 必须 ≥ 0，实际收到:" + minMs);
                }
                int limit = integer(args, "limit", ADMIN_DEFAULT_LIMIT);
                if (limit < 1 || limit > ADMIN_MAX_LIMIT) {
                    throw McpException.invalidParams("参数 \"limit\" 必须在 [1," + ADMIN_MAX_LIMIT
                            + "]（默认 " + ADMIN_DEFAULT_LIMIT + "，比 REST 面板的 2000 收紧："
                            + "超限直接报错而不是静默收敛，审计导出是典型滥用面）");
                }
                int offset = integer(args, "offset", 0);
                if (offset < 0) {
                    throw McpException.invalidParams("参数 \"offset\" 必须 ≥ 0，实际收到:" + offset);
                }
                Map<String, Object> view;
                try {
                    // Caller 由 key 的权限串推导角色（McpKeyRole.of 是唯一角色来源）：
                    // ADMIN（含 infra:mcp:key:manage-all）走全量账本分支。非 ADMIN 在
                    // requireAdminRole 已被拦，ownCalls（按 owner 收窄）分支到不了——
                    // MCP key 的 name 是 key 名不是 owner 用户名，靠 owner 过滤本来就是
                    // 错语义（那是「登录的人」的概念，不是「持有 key」的概念）。
                    view = keyService.calls(new McpKeyService.Caller(
                            principal.getName(), principal.getPermissions()),
                            keyId, Integer.valueOf(limit), Integer.valueOf(offset),
                            keyword, window, status, minMs);
                } catch (McpKeyException ex) {
                    // 密钥面异常（keyId 不存在/越权）是调用方的参数或权限问题，
                    // 翻译成 MCP 错误而不是让它以 -32603 内部错误出账
                    throw ex.getStatus().value() == 404
                            ? McpException.invalidParams(ex.getMessage())
                            : McpException.forbidden(ex.getMessage());
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("records", view.get("calls"));
                // total 用「本页条数」（REST 的 count 同款口径）：存储 SPI 不支持全量计数，
                // 编一个「账本总数」就是说谎；「还有没有更多」由 truncated 表达
                result.put("total", view.get("count"));
                result.put("truncated", view.get("truncated"));
                result.put("limit", Integer.valueOf(limit));
                result.put("offset", Integer.valueOf(offset));
                result.put("source", view.get("source"));
                result.put("durable", view.get("durable"));
                return result;
            }
            throw McpException.actionUnsupported(tool, action);
        }
        throw McpException.toolNotFound(tool);
    }

    // ═══ 2026-11-19 刀3：infra_mcp_admin 的角色门与参数白名单 ═══

    /** 时间窗合法值：与 REST 面板下拉框逐字一致（McpCallFilter 的取值域）。 */
    private static final Set<String> ADMIN_WINDOW_VALUES =
            new LinkedHashSet<String>(Arrays.asList("all", "1h", "24h", "7d"));
    /** 状态合法值：与 McpCallFilter 同源（all 是缺省「不过滤」）。 */
    private static final Set<String> ADMIN_STATUS_VALUES =
            new LinkedHashSet<String>(Arrays.asList("ok", "fail", "all"));
    /** 本页条数默认/上限：比 REST 的 2000 收紧（模型一页消费不了更多）。 */
    private static final int ADMIN_DEFAULT_LIMIT = 20;
    private static final int ADMIN_MAX_LIMIT = 200;

    /**
     * 执行层角色门（列表层收窄之外的**第二道**保险）：非 ADMIN 角色 key 调
     * infra_mcp_admin → -32003。
     *
     * <p>为什么列表层已收窄还要再判：白名单可以显式把工具名加进某把 key
     * （normalizeAllowedTools 只校验工具存在，不懂角色）；列表层判定若被宿主自定义
     * 装配绕过（如自定义 visibleTools），这里仍是硬门。「签发的范围 = 执行的边界」
     * 的另一半就是：执行层的判定独立存在，不信任列表层。
     */
    private static void requireAdminRole(McpPrincipal principal) {
        if (McpKeyRole.of(principal == null ? null : principal.getPermissions()) != McpKeyRole.ADMIN) {
            throw McpException.forbidden("infra_mcp_admin 仅对 ADMIN 角色 key 开放"
                    + "（判定口径：权限串含 " + McpKeyPermissions.KEY_MANAGE_ALL
                    + "，McpKeyRole.of 是本仓唯一角色来源）；当前 key 不满足。"
                    + "审计请走 REST 面板 /api/infrastructure/mcp/keys/calls（宿主会话权限门）");
        }
    }

    /** 可空枚举参数：缺省/null 放行（= 不过滤），给了就必须命中白名单（报错带合法值全集）。 */
    private static String requireChoiceOrNull(Map<String, Object> args, String key, Set<String> allowed) {
        String value = str(args, key);
        if (value == null || value.isEmpty()) {
            return null;
        }
        requireChoice(key, value, allowed);
        return value;
    }

    /** 可空整数：缺省返回 null；给了但不是整数由 integer 同款判例报 -32602。 */
    private static Integer optionalInteger(Map<String, Object> args, String key) {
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
         * 2026-11-19 R34 首开 healthState 过滤（单值），同日多值化：参数收 string 或
         * array 双形态（老客户端单值照用），归一后按大写四态白名单校验。为什么归一
         * 大写而 sortBy/sortOrder 不归一：四态是**封闭枚举**且落库列存大写（V8 CHECK
         * 约束），trim+toUpperCase 后取值域仍封闭，归一无歧义；sortBy 是开放字段名域，
         * 无「归一后仍封闭」的性质。归一口径与 REST QueryNormalizer#normalizeHealthStates
         * 逐条同款：空白项跳过、大写归一、未知值报错、LinkedHashSet 去重保序——
         * 非法值报 INVALID_PARAMS（-32602）带合法值全集（R34 判例），一轮自我纠正。
         */
        List<String> healthStates = healthStates(args.get("healthState"));
        if (!healthStates.isEmpty()) {
            query.setHealthStates(healthStates);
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
        /*
         * 2026-11-19：资源搜索补排序（此前工具面完全没有排序参数，REST 侧早有——
         * InfrastructureResourceQuery.sortBy + 服务端 resourceOrderByOf 白名单）。
         * 白名单与 resourceOrderByOf 的 switch 分支**同集**（instanceCount/lastSeenAt/
         * displayName），不引入服务端不认识的值。服务端对未知键是「静默回退既有排序」
         * ——对人是宽容，对模型是陷阱（它以为排了，实际还是 BM25 序），MCP 层照
         * sortBy 判例 -32602 带合法值全集。sortOrder 服务端大小写不敏感收敛，MCP 层
         * 沿用既有 SORT_ORDER_VALUES 严格 asc/desc（与连接/平台链接两个工具同款，
         * 跨工具同参数同口径）。不传时 sortBy=null → 服务端回退既有 BM25 序，默认序
         * 完全不变。显式排序会覆盖 BM25 打分序——用户点列头的意图优先，这是服务端
         * resourceOrderByOf 注释里的既定取舍，MCP 只是暴露同一能力。
         */
        String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            requireChoice("sortBy", sortBy, RESOURCE_SORT_BY_VALUES);
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
            query.setSortOrder(sortOrder);
        }
        return query;
    }

    private InfrastructureAccessScope resourceScope(McpPrincipal principal) {
        return new InfrastructureAccessScope(true, principal.hasPermission(RESOURCE_CONFIG));
    }

    /**
     * 统一搜索取数窗口内的 offset 切片（2026-11-19）：docs 是 mapper 按 LIMIT window
     * 取回的头部（≤window 条），返回其中 [offset, window) 段。offset 超过实际命中数
     * （翻完了）返回空列表而非报错——「没有更多」是正常结果不是错误。subList 视图
     * 即可：调用方 {@link #unifiedSearchGroups} 只读遍历，不保留引用。
     */
    private static List<InfrastructureUnifiedSearchDoc> slice(
            List<InfrastructureUnifiedSearchDoc> docs, int offset, int window) {
        if (docs == null || offset >= docs.size()) {
            return Collections.emptyList();
        }
        return docs.subList(offset, Math.min(window, docs.size()));
    }

    /**
     * infra_platform_links.list 的过滤/排序/分页（2026-11-19 P1：此前该动作全量倾倒，
     * 是工具矩阵里唯一没有过滤/分页/排序的只读动作——几十行 JSON 让模型自行翻找，
     * 白白烧上下文）。
     *
     * <p>为什么在 invoker 层内存过滤而不是下沉 service：REST 侧 list 同样是全量
     * （表格量级小、前端本地过滤），service 没有查询参数形态；为 MCP 单独扩接口会让
     * REST 与 MCP 两条读路径分叉。平台链接是小表（mapper 全量 selectAllActive，
     * 统一搜索维护方也按「几十行量级」整段重算），内存过滤分页成本可忽略，total 是
     * 全量计数的真值（totalReliable 恒 true）——量级前提下诚实可用。若未来链接表
     * 涨到千行以上，应下沉 SQL（WHERE/LIMIT + COUNT），此处的取舍注释同步迁移。</p>
     *
     * <p>语义：keyword 对 linkName/platformGroup/url 子串匹配（大小写不敏感，与
     * 连接 keyword 的服务端语义同款）；environment/platformGroup 精确相等且**大小写
     * 敏感**（环境名 qa≠QA——环境是开放字符串域，没有可归一的封闭枚举；healthState
     * 能归一是四态白名单封闭，此处不具该性质，让模型写对，分不清
     * 「大小写随便」和「值要写对」比一次报错更费上下文）；空/空白参数＝不过滤。
     * sortBy 白名单校验（非法值 -32602 带合法值全集），未传时保持 service 顺序
     * （mapper 的 platform_group asc, sort_no asc, id asc 稳定全序）。分页范围收敛
     * 而非报错：integer() 已对非整数 fail-fast，剩下的只是调优——pageSize=500 收敛
     * 成 200、pageNum=0 收敛成 1，比拒掉整次调用更符合「格式严格、边界宽容」的分工
     * （与 config_center list-configs 的 pageSize 上限同款）。</p>
     */
    private PageResult<InfrastructurePlatformLinkVO> platformLinkPage(Map<String, Object> args) {
        final String sortBy = str(args, "sortBy");
        if (sortBy != null) {
            requireChoice("sortBy", sortBy, PLATFORM_LINK_SORT_BY_VALUES);
        }
        final String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
        }
        String keyword = str(args, "keyword");
        String environment = str(args, "environment");
        String platformGroup = str(args, "platformGroup");
        int pageNum = Math.max(1, integer(args, "pageNum", 1));
        int pageSize = Math.min(PLATFORM_LINK_MAX_PAGE_SIZE,
                Math.max(1, integer(args, "pageSize", PLATFORM_LINK_DEFAULT_PAGE_SIZE)));

        List<InfrastructurePlatformLinkVO> matched = new ArrayList<InfrastructurePlatformLinkVO>();
        List<InfrastructurePlatformLinkVO> all = platformLinkService.list();
        if (all != null) {
            for (InfrastructurePlatformLinkVO row : all) {
                if (row != null && keywordMatches(keyword, row)
                        && exactMatches(environment, row.getEnvironment())
                        && exactMatches(platformGroup, row.getPlatformGroup())) {
                    matched.add(row);
                }
            }
        }
        if (sortBy != null) {
            // Collections.sort 保证稳定：排序键同值的行保持 service 顺序，分页翻页不跳变。
            Collections.sort(matched, new Comparator<InfrastructurePlatformLinkVO>() {
                @Override
                public int compare(InfrastructurePlatformLinkVO left, InfrastructurePlatformLinkVO right) {
                    int cmp = "sortNo".equals(sortBy)
                            ? Integer.compare(sortNoOf(left), sortNoOf(right))
                            : String.CASE_INSENSITIVE_ORDER.compare(
                                    textOf(left, sortBy), textOf(right, sortBy));
                    return "desc".equals(sortOrder) ? -cmp : cmp;
                }
            });
        }
        // from 用 long：pageNum 极大时 (pageNum-1)*pageSize 会 int 溢出成负数，
        // subList 会抛 IndexOutOfBoundsException——越界页应返回空页而非报错。
        long from = (long) (pageNum - 1) * pageSize;
        List<InfrastructurePlatformLinkVO> records;
        if (from >= matched.size()) {
            records = Collections.emptyList();
        } else {
            records = new ArrayList<InfrastructurePlatformLinkVO>(matched.subList((int) from,
                    (int) Math.min(from + pageSize, matched.size())));
        }
        // totalReliable 恒 true（PageResult 默认）：内存里拿到的是全量行，计数不是估算。
        return new PageResult<InfrastructurePlatformLinkVO>(matched.size(), records);
    }

    /** keyword 命中：linkName/platformGroup/url 三路子串、大小写不敏感；空/空白＝不过滤。 */
    private static boolean keywordMatches(String keyword, InfrastructurePlatformLinkVO row) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return true;
        }
        String needle = keyword.trim().toLowerCase(Locale.ROOT);
        return containsIgnoreCase(row.getLinkName(), needle)
                || containsIgnoreCase(row.getPlatformGroup(), needle)
                || containsIgnoreCase(row.getUrl(), needle);
    }

    private static boolean containsIgnoreCase(String value, String loweredNeedle) {
        // Locale.ROOT 而非无参 toLowerCase()：土耳其语 locale 下 "I" 会变成点下 i，
        // 检索行为不应取决于部署环境的 JVM locale（与统一搜索 normalizeKeyword 同判例）。
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredNeedle);
    }

    /** environment/platformGroup 精确过滤：null/空串＝不过滤（传入空等于没传）。 */
    private static boolean exactMatches(String expected, String actual) {
        return expected == null || expected.isEmpty() || expected.equals(actual);
    }

    /** 排序取值：sortNo 的 null 视同 0——与服务端保存时「未填默认 0」同一兜底口径。 */
    private static int sortNoOf(InfrastructurePlatformLinkVO row) {
        Integer sortNo = row.getSortNo();
        return sortNo == null ? 0 : sortNo.intValue();
    }

    /** 排序取值：字符串字段（linkName/platformGroup/environment）的 null 视同空串。 */
    private static String textOf(InfrastructurePlatformLinkVO row, String sortBy) {
        String value;
        if ("linkName".equals(sortBy)) {
            value = row.getLinkName();
        } else if ("platformGroup".equals(sortBy)) {
            value = row.getPlatformGroup();
        } else {
            value = row.getEnvironment();
        }
        return value == null ? "" : value;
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
    private static List<String> healthStates(Object raw) {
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
            throw McpException.invalidParams("参数 \"healthState\" 必须是字符串或字符串数组，实际收到: "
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
                throw McpException.invalidParams("参数 \"healthState\" 的值 \"" + value
                        + "\" 不在合法枚举内：合法值是 " + sortedJoin(HEALTH_STATE_VALUES));
            }
            normalized.add(upper);
        }
        return new ArrayList<String>(normalized);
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
     * 平台链接排序键白名单（2026-11-19 P1，infra_platform_links.list 强化）：VO 里
     * 语义稳定且可比较的字段。不收 url/account/remark——它们是自由文本，按它排序
     * 没有目录语义；与连接的 {@link #SORT_BY_VALUES} 是**两份不同集合**（同名参数
     * sortBy 在两个工具下合法值不同），completion 候选按工具分家，见
     * {@link #completionEnumValues}。LinkedHashSet 理由同 SORT_BY_VALUES：
     * 声明序即补全候选序。
     */
    private static final Set<String> PLATFORM_LINK_SORT_BY_VALUES =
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
    private static final Set<String> RESOURCE_SORT_BY_VALUES =
            new LinkedHashSet<String>(Arrays.asList("instanceCount", "lastSeenAt", "displayName"));
    /** 平台链接分页默认每页条数：与连接/资源目录的默认 20 对齐。 */
    private static final int PLATFORM_LINK_DEFAULT_PAGE_SIZE = 20;
    /** 平台链接分页每页上限：与 config_center list-configs 的 200 上限同款。 */
    private static final int PLATFORM_LINK_MAX_PAGE_SIZE = 200;

    /**
     * 统一搜索取数窗口上限（2026-11-19 offset 翻页）：offset+limit（limit 已收敛
     * [1,20]）之和的硬上限。统一搜索是命令面板语义，200 = 单页 20 × 10 页深度，
     * 再深就该换更精确的检索词或走带分页的专属工具（infra_connections.list /
     * infra_resources.search），而不是继续翻命令面板。防的不只是滥用：投影分区是
     * 整表投影（数千行量级），无界 offset 会把它整表拉回 JVM。
     */
    private static final int UNIFIED_SEARCH_MAX_WINDOW = 200;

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
        // 2026-11-19 P1：list 从零参数（全量倾倒）升级为过滤/分页/排序。注意
        // environment/platformGroup 在这里是**过滤参数**，与 create/update 里的同名
        // **赋值参数**语义不同——参数名同、语义随动作，白名单按动作各自登记。
        registerKnownArguments(known, "infra_platform_links.list",
                "keyword", "environment", "platformGroup", "pageNum", "pageSize",
                "sortBy", "sortOrder");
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
        // 2026-11-19：search 补 sortBy/sortOrder（REST 侧 resourceOrderByOf 早有同款排序，
        // 白名单三份分家见 RESOURCE_SORT_BY_VALUES）。refresh-single 刻意不加——它是
        // 单资源重写动作，排序无意义，传了会被本表拦下（fail-closed）。
        registerKnownArguments(known, "infra_resources.search",
                "keyword", "matchMode", "parentPath", "environments", "productTypes",
                "resourceTypes", "structureStatuses", "pageNum", "pageSize",
                "sortBy", "sortOrder");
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
        // 2026-11-19：search 补 offset（翻页：此前只有 limit≤20，模型拿到第一页就停）。
        registerKnownArguments(known, "infra_unified_search.search",
                "q", "limit", "offset");
        // 2026-11-19 刀3：审计查询（与 REST /keys/calls 的查询参数同名同义，四同步之一）。
        registerKnownArguments(known, "infra_mcp_admin.calls",
                "keyId", "window", "status", "minMs", "keyword", "limit", "offset");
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

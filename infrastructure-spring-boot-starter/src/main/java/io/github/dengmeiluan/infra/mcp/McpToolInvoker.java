package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureMatchMode;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.catalog.InfrastructureStructureStatus;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureResourceQuery;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 MCP 工具调用派发到后端服务（三中心 + 会话）。
 *
 * <p>连接/资源只读查询：连接 list 不吃宿主会话（服务内部不依赖 currentUser）；
 * 资源 search 显式构造 {@link InfrastructureAccessScope}——viewAllowed 恒真（已前置校验权限），
 * configAllowed 取 API-key 权限集，避免外部接入借 MCP 越权到写域。
 * 权限按工具/动作粒度 fail-closed：认证通过 ≠ 有权看全部。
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

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService) {
        this(platformLinkService, connectionService, resourceLocatorService, null);
    }

    public McpToolInvoker(InfrastructurePlatformLinkService platformLinkService,
                          InfrastructureConnectionService connectionService,
                          InfrastructureResourceLocatorService resourceLocatorService,
                          InfrastructureConfigCenterService configCenterService) {
        this.platformLinkService = platformLinkService;
        this.connectionService = connectionService;
        this.resourceLocatorService = resourceLocatorService;
        this.configCenterService = configCenterService;
    }

    @Override
    public Object invoke(McpPrincipal principal, String tool, String action, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? new LinkedHashMap<String, Object>() : arguments;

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
            query.setSortBy(sortBy);
        }
        String sortOrder = str(args, "sortOrder");
        if (sortOrder != null) {
            query.setSortOrder(sortOrder);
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
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return fallback;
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
}

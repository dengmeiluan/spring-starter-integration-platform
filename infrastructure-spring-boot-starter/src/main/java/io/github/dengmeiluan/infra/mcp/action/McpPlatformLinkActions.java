package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkSaveRequest;
import io.github.dengmeiluan.infra.mcp.McpArgumentValidator;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpProductionGuard;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpToolRegistry;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkVO;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** MCP platform-link reads and guarded writes. */
public final class McpPlatformLinkActions {

    private static final String RESOURCE_VIEW = "infra:resource-locator:view";
    private static final String RESOURCE_CONFIG = "infra:resource-locator:config";
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 200;
    private static final Set<String> SORT_BY_VALUES = new LinkedHashSet<String>(List.of(
            "linkName", "platformGroup", "environment", "sortNo"));
    private static final Set<String> SORT_ORDER_VALUES = new LinkedHashSet<String>(List.of("asc", "desc"));

    private final McpActionServices services;

    public McpPlatformLinkActions(McpActionServices services) {
        this.services = services;
    }

    public Object invoke(McpPrincipal principal, String action, Map<String, Object> args) {
        if (services.platformLinkService == null) {
            throw McpException.forbidden(
                    "平台链接模块未装配：infrastructure.enabled=false 时核心组件不装配，"
                            + "平台链接工具不可用；如需使用请开启基础设施核心装配");
        }
        if ("list".equals(action)) {
            McpWriteActionGuard.requirePermission(principal, RESOURCE_VIEW);
            return platformLinkPage(principal, args);
        }
        if ("get".equals(action)) {
            McpWriteActionGuard.requirePermission(principal, RESOURCE_VIEW);
            long id = McpActionArguments.requireLong(args, "id");
            for (InfrastructurePlatformLinkVO row : services.platformLinkService.list()) {
                if (row != null && row.getId() != null && row.getId().longValue() == id) {
                    return scopedPlatformLink(principal, row);
                }
            }
            throw McpException.invalidParams("id=" + id + " 不存在（已删除或从未创建）；"
                    + "可先用 infra_platform_links.list 按 keyword 过滤拿到正确的 id");
        }
        if ("create".equals(action)) {
            McpWriteActionGuard.requireWrite(principal);
            McpWriteActionGuard.requirePermission(principal, RESOURCE_CONFIG);
            McpWriteActionGuard.requireConfirm(args);
            InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
            McpProductionGuard.requireNonProductionPlatformLinkWrite(request);
            return services.platformLinkService.create(request);
        }
        if ("update".equals(action)) {
            McpWriteActionGuard.requireWrite(principal);
            McpWriteActionGuard.requirePermission(principal, RESOURCE_CONFIG);
            McpWriteActionGuard.requireConfirm(args);
            InfrastructurePlatformLinkSaveRequest request = platformLinkRequest(args);
            Long id = Long.valueOf(McpActionArguments.requireLong(args, "id"));
            McpProductionGuard.requireNonProductionPlatformLinkMutation(
                    services.platformLinkService, id, request);
            return services.platformLinkService.update(id, request);
        }
        if ("delete".equals(action)) {
            McpWriteActionGuard.requireWrite(principal);
            McpWriteActionGuard.requirePermission(principal, RESOURCE_CONFIG);
            McpWriteActionGuard.requireConfirm(args);
            long id = McpActionArguments.requireLong(args, "id");
            McpProductionGuard.requireNonProductionPlatformLinkMutation(
                    services.platformLinkService, Long.valueOf(id), null);
            services.platformLinkService.delete(id);
            Map<String, Object> deleted = new LinkedHashMap<String, Object>();
            deleted.put("deleted", Long.valueOf(id));
            return deleted;
        }
        throw McpException.actionUnsupported(McpToolRegistry.TOOL_PLATFORM_LINKS, action);
    }

    private PageResult<InfrastructurePlatformLinkVO> platformLinkPage(
            McpPrincipal principal, Map<String, Object> args) {
        String sortBy = McpActionArguments.str(args, "sortBy");
        if (sortBy != null) {
            McpActionArguments.requireChoice("sortBy", sortBy, SORT_BY_VALUES);
        }
        String sortOrder = McpActionArguments.str(args, "sortOrder");
        if (sortOrder != null) {
            McpActionArguments.requireChoice("sortOrder", sortOrder, SORT_ORDER_VALUES);
        }
        String keyword = McpActionArguments.str(args, "keyword");
        String environment = McpActionArguments.str(args, "environment");
        String platformGroup = McpActionArguments.str(args, "platformGroup");
        int pageNum = Math.max(1, McpActionArguments.integer(args, "pageNum", 1));
        int pageSize = Math.min(MAX_PAGE_SIZE,
                Math.max(1, McpActionArguments.integer(args, "pageSize", DEFAULT_PAGE_SIZE)));

        List<InfrastructurePlatformLinkVO> matched = new ArrayList<InfrastructurePlatformLinkVO>();
        List<InfrastructurePlatformLinkVO> all = services.platformLinkService.list();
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
            Collections.sort(matched, new Comparator<InfrastructurePlatformLinkVO>() {
                @Override
                public int compare(InfrastructurePlatformLinkVO left, InfrastructurePlatformLinkVO right) {
                    int cmp = "sortNo".equals(sortBy)
                            ? Integer.compare(sortNoOf(left), sortNoOf(right))
                            : String.CASE_INSENSITIVE_ORDER.compare(textOf(left, sortBy), textOf(right, sortBy));
                    return "desc".equals(sortOrder) ? -cmp : cmp;
                }
            });
        }
        long from = (long) (pageNum - 1) * pageSize;
        List<InfrastructurePlatformLinkVO> records;
        if (from >= matched.size()) {
            records = Collections.emptyList();
        } else {
            List<InfrastructurePlatformLinkVO> page = matched.subList((int) from,
                    (int) Math.min(from + pageSize, matched.size()));
            records = new ArrayList<InfrastructurePlatformLinkVO>(page.size());
            for (InfrastructurePlatformLinkVO row : page) {
                records.add(scopedPlatformLink(principal, row));
            }
        }
        return new PageResult<InfrastructurePlatformLinkVO>(matched.size(), records);
    }

    /** Applies the same credential-scope pruning used by platform-link MCP reads. */
    public static InfrastructurePlatformLinkVO scopedPlatformLink(
            McpPrincipal principal, InfrastructurePlatformLinkVO row) {
        if (row == null || principal.getCredentialPolicy().getCredentialScope().revealsPrincipal()) {
            return row;
        }
        return new InfrastructurePlatformLinkVO(row.getId(), row.getPlatformGroup(),
                row.getLinkName(), row.getEnvironment(), row.getUrl(), null,
                row.isHasSecret(), row.getRemark(), row.getSortNo(), row.getUpdatedBy(), row.getUpdatedAt());
    }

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
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredNeedle);
    }

    private static boolean exactMatches(String expected, String actual) {
        return expected == null || expected.isEmpty() || expected.equals(actual);
    }

    private static int sortNoOf(InfrastructurePlatformLinkVO row) {
        Integer sortNo = row.getSortNo();
        return sortNo == null ? 0 : sortNo.intValue();
    }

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

    private static InfrastructurePlatformLinkSaveRequest platformLinkRequest(Map<String, Object> args) {
        InfrastructurePlatformLinkSaveRequest request = new InfrastructurePlatformLinkSaveRequest();
        request.setPlatformGroup(McpActionArguments.str(args, "platformGroup"));
        request.setLinkName(McpActionArguments.str(args, "linkName"));
        request.setEnvironment(McpActionArguments.str(args, "environment"));
        request.setUrl(McpActionArguments.str(args, "url"));
        request.setAccount(McpActionArguments.str(args, "account"));
        String password = McpActionArguments.str(args, "password");
        if (password != null) {
            request.setPassword(password);
        }
        request.setRemark(McpActionArguments.str(args, "remark"));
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
}

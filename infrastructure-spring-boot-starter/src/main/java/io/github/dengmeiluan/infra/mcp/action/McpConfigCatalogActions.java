package io.github.dengmeiluan.infra.mcp.action;


import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigEntryVO;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import io.github.dengmeiluan.infra.mcp.McpException;
import io.github.dengmeiluan.infra.mcp.McpPrincipal;
import io.github.dengmeiluan.infra.mcp.McpTaskStore;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;

/** Bounded configuration catalog pairing and cross-namespace drift comparison. */
public final class McpConfigCatalogActions {

    private final McpActionServices services;

    public McpConfigCatalogActions(McpActionServices services) {
        this.services = services;
    }

    public static final int CONFIG_LIST_PAGE_SIZE = 200;
    private static final int CONFIG_LIST_MAX_PAGES = 10;
    private static final int GROUP_DIFF_MAX_ENTRIES = 30;
    private static final int NAMESPACE_DRIFT_DEFAULT_LIMIT = 100;
    private static final int NAMESPACE_DRIFT_MAX_LIMIT = 200;
    private static final class ConfigCatalog {
        final List<InfrastructureConfigEntryVO> entries = new ArrayList<InfrastructureConfigEntryVO>();
        boolean complete = true;
    }

    public Object invoke(McpPrincipal principal, String action, Map<String, Object> args) {
        if ("diff-group".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return configCenterDiffGroup(principal, args);
        }
        if ("namespace-drift".equals(action)) {
            requirePermission(principal, CONFIG_CENTER_VIEW);
            return invokeNamespaceDrift(principal, args);
        }
        throw McpException.actionUnsupported("infra_configs", action);
    }
    private ConfigCatalog listConfigCatalog(String namespaceId, String group) {
        ConfigCatalog catalog = new ConfigCatalog();
        int pageNum = 1;
        while (true) {
            PageResult<InfrastructureConfigEntryVO> page = services.configCenterService.listConfigs(
                    namespaceId, group, null, pageNum, CONFIG_LIST_PAGE_SIZE);
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null || records.isEmpty()) {
                return catalog;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (entry != null && entry.getDataId() != null) {
                    catalog.entries.add(entry);
                }
            }
            if (records.size() < CONFIG_LIST_PAGE_SIZE) {
                return catalog;
            }
            if (pageNum >= CONFIG_LIST_MAX_PAGES) {
                catalog.complete = false;
                return catalog;
            }
            pageNum++;
        }
    }

    private Object configCenterDiffGroup(McpPrincipal principal, Map<String, Object> args) {
        String leftNamespaceId = requireText(args, "leftNamespaceId");
        String leftGroup = requireText(args, "leftGroup");
        String rightNamespaceId = requireText(args, "rightNamespaceId");
        String rightGroup = requireText(args, "rightGroup");
        // per-key ns 作用域：组级对比两侧命名空间都在作用域内才放行（分派前判定的
        // helper 落在参数解析后，与本类其它 ns action 同一口径）。
        requireConfigNamespaceAllowed(principal, leftNamespaceId);
        requireConfigNamespaceAllowed(principal, rightNamespaceId);

        ConfigCatalog left = listConfigCatalog(leftNamespaceId, leftGroup);
        ConfigCatalog right = listConfigCatalog(rightNamespaceId, rightGroup);
        // LinkedHashSet 去重：目录理论上无重复，去重是防御数据面异常时同名行被配对两次
        Set<String> leftIds = new LinkedHashSet<String>();
        for (InfrastructureConfigEntryVO entry : left.entries) {
            leftIds.add(entry.getDataId());
        }
        Set<String> rightIds = new LinkedHashSet<String>();
        for (InfrastructureConfigEntryVO entry : right.entries) {
            rightIds.add(entry.getDataId());
        }
        List<String> both = new ArrayList<String>();
        List<String> leftOnly = new ArrayList<String>();
        for (String dataId : leftIds) {
            if (rightIds.contains(dataId)) {
                both.add(dataId);
            } else {
                leftOnly.add(dataId);
            }
        }
        List<String> rightOnly = new ArrayList<String>();
        for (String dataId : rightIds) {
            if (!leftIds.contains(dataId)) {
                rightOnly.add(dataId);
            }
        }
        Collections.sort(both);
        Collections.sort(leftOnly);
        Collections.sort(rightOnly);

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("leftNamespaceId", leftNamespaceId);
        result.put("leftGroup", leftGroup);
        result.put("rightNamespaceId", rightNamespaceId);
        result.put("rightGroup", rightGroup);
        result.put("bothCount", Integer.valueOf(both.size()));
        result.put("leftOnlyCount", Integer.valueOf(leftOnly.size()));
        result.put("rightOnlyCount", Integer.valueOf(rightOnly.size()));
        result.put("both", dataIdRows(capped(both)));
        result.put("leftOnly", dataIdRows(capped(leftOnly)));
        result.put("rightOnly", dataIdRows(capped(rightOnly)));
        StringBuilder hint = new StringBuilder();
        if (both.size() > GROUP_DIFF_MAX_ENTRIES || leftOnly.size() > GROUP_DIFF_MAX_ENTRIES
                || rightOnly.size() > GROUP_DIFF_MAX_ENTRIES) {
            hint.append("清单各组只保留字典序前 ").append(GROUP_DIFF_MAX_ENTRIES)
                    .append(" 条（计数是真值）；双侧都在的用 get-configs + diff 逐份对比。");
        }
        if (!left.complete || !right.complete) {
            hint.append("某侧目录超过分页护栏（").append(CONFIG_LIST_MAX_PAGES).append("×")
                    .append(CONFIG_LIST_PAGE_SIZE).append(" 条），清单不完整，计数与配对结论仅对已拉回部分成立。");
        }
        boolean truncated = hint.length() > 0;
        result.put("truncated", Boolean.valueOf(truncated));
        if (truncated) {
            result.put("hint", hint.toString().trim());
        }
        return result;
    }

    private static List<String> capped(List<String> dataIds) {
        return dataIds.size() > GROUP_DIFF_MAX_ENTRIES
                ? new ArrayList<String>(dataIds.subList(0, GROUP_DIFF_MAX_ENTRIES))
                : dataIds;
    }

    private static List<Map<String, Object>> dataIdRows(List<String> dataIds) {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>(dataIds.size());
        for (String dataId : dataIds) {
            Map<String, Object> row = new LinkedHashMap<String, Object>();
            row.put("dataId", dataId);
            rows.add(row);
        }
        return rows;
    }

    private Object invokeNamespaceDrift(McpPrincipal principal, Map<String, Object> args) {
        final String leftNs = requireText(args, "leftNamespaceId");
        final String rightNs = requireText(args, "rightNamespaceId");
        requireConfigNamespaceAllowed(principal, leftNs);
        requireConfigNamespaceAllowed(principal, rightNs);
        if (leftNs.equals(rightNs)) {
            throw McpException.invalidParams("leftNamespaceId 与 rightNamespaceId 不能相同");
        }
        final String group = trimToNullText(str(args, "group"));
        final String keyword = trimToNullText(str(args, "keyword"));
        final int limit = boundedIntArg(args, "limit", NAMESPACE_DRIFT_DEFAULT_LIMIT, 1, NAMESPACE_DRIFT_MAX_LIMIT);

        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
        McpTaskStore.reportProgress("listing_namespaces", 0, 2, null, null);
        final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();

        java.util.concurrent.Callable<ConfigCatalog> leftTask = new java.util.concurrent.Callable<ConfigCatalog>() {
            @Override
            public ConfigCatalog call() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                try {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                    return listConfigCatalogFiltered(leftNs, group, keyword);
                } finally {
                    s.close();
                }
            }
        };
        java.util.concurrent.Callable<ConfigCatalog> rightTask = new java.util.concurrent.Callable<ConfigCatalog>() {
            @Override
            public ConfigCatalog call() {
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                        io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                try {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
                    return listConfigCatalogFiltered(rightNs, group, keyword);
                } finally {
                    s.close();
                }
            }
        };

        List<ConfigCatalog> catalogs = runParallelPair(leftTask, rightTask);
        ConfigCatalog leftCatalog = catalogs.get(0);
        ConfigCatalog rightCatalog = catalogs.get(1);
        McpTaskStore.reportProgress("comparing_md5", 2, 2, null, null);

        Map<String, InfrastructureConfigEntryVO> leftMap = indexConfigCatalog(leftCatalog);
        Map<String, InfrastructureConfigEntryVO> rightMap = indexConfigCatalog(rightCatalog);

        Set<String> allKeys = new LinkedHashSet<String>();
        allKeys.addAll(leftMap.keySet());
        allKeys.addAll(rightMap.keySet());
        List<String> sortedKeys = new ArrayList<String>(allKeys);
        Collections.sort(sortedKeys);

        List<Map<String, Object>> onlyInLeftAll = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> onlyInRightAll = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> contentChangedAll = new ArrayList<Map<String, Object>>();
        int identicalCount = 0;
        int md5UnknownCount = 0;

        for (String key : sortedKeys) {
            InfrastructureConfigEntryVO l = leftMap.get(key);
            InfrastructureConfigEntryVO r = rightMap.get(key);
            if (l != null && r == null) {
                onlyInLeftAll.add(driftSideEntry(l));
            } else if (l == null && r != null) {
                onlyInRightAll.add(driftSideEntry(r));
            } else if (l != null && r != null) {
                String lMd5 = trimToNullText(l.getMd5());
                String rMd5 = trimToNullText(r.getMd5());
                if (lMd5 != null && rMd5 != null) {
                    if (lMd5.equalsIgnoreCase(rMd5)) {
                        identicalCount++;
                    } else {
                        contentChangedAll.add(driftChangedEntry(l, r, "MD5"));
                    }
                } else if (l.getSizeBytes() != null && r.getSizeBytes() != null
                        && !l.getSizeBytes().equals(r.getSizeBytes())) {
                    contentChangedAll.add(driftChangedEntry(l, r, "SIZE_BYTES"));
                } else {
                    md5UnknownCount++;
                }
            }
        }

        List<Map<String, Object>> onlyInLeft = capList(onlyInLeftAll, limit);
        List<Map<String, Object>> onlyInRight = capList(onlyInRightAll, limit);
        List<Map<String, Object>> contentChanged = capList(contentChangedAll, limit);

        boolean truncated = !leftCatalog.complete || !rightCatalog.complete
                || onlyInLeftAll.size() > limit
                || onlyInRightAll.size() > limit
                || contentChangedAll.size() > limit;

        StringBuilder hint = new StringBuilder();
        if (onlyInLeftAll.size() > limit || onlyInRightAll.size() > limit || contentChangedAll.size() > limit) {
            hint.append("各差异列表已按字典序截断至前 ").append(limit).append(" 条（计数为全量真值），可用 group/keyword 收窄范围。");
        }
        if (!leftCatalog.complete || !rightCatalog.complete) {
            hint.append("某侧目录超过分页护栏（").append(CONFIG_LIST_MAX_PAGES).append("×")
                    .append(CONFIG_LIST_PAGE_SIZE).append("），漂移结论仅对已拉回目录成立。");
        }
        if (md5UnknownCount > 0) {
            hint.append("有 ").append(md5UnknownCount)
                    .append(" 份双侧同名配置未返回 MD5，未计入 identicalCount，可按需用 diff 逐份核对。");
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("leftNamespaceId", leftNs);
        out.put("rightNamespaceId", rightNs);
        if (group != null) {
            out.put("group", group);
        }
        if (keyword != null) {
            out.put("keyword", keyword);
        }
        out.put("limit", Integer.valueOf(limit));
        out.put("leftTotal", Integer.valueOf(leftMap.size()));
        out.put("rightTotal", Integer.valueOf(rightMap.size()));
        out.put("onlyInLeftCount", Integer.valueOf(onlyInLeftAll.size()));
        out.put("onlyInRightCount", Integer.valueOf(onlyInRightAll.size()));
        out.put("contentChangedCount", Integer.valueOf(contentChangedAll.size()));
        out.put("identicalCount", Integer.valueOf(identicalCount));
        out.put("md5UnknownCount", Integer.valueOf(md5UnknownCount));
        out.put("onlyInLeft", onlyInLeft);
        out.put("onlyInRight", onlyInRight);
        out.put("contentChanged", contentChanged);
        out.put("drifted", Boolean.valueOf(
                !onlyInLeftAll.isEmpty() || !onlyInRightAll.isEmpty() || !contentChangedAll.isEmpty()));
        out.put("truncated", Boolean.valueOf(truncated));
        if (hint.length() > 0) {
            out.put("hint", hint.toString().trim());
        }
        return out;
    }

    private ConfigCatalog listConfigCatalogFiltered(String namespaceId, String group, String keyword) {
        ConfigCatalog catalog = new ConfigCatalog();
        String lowerKw = keyword == null ? null : keyword.toLowerCase(Locale.ROOT);
        int pageNum = 1;
        while (true) {
            io.github.dengmeiluan.infra.core.InfrastructureCancelContext.checkCancelled();
            PageResult<InfrastructureConfigEntryVO> page = services.configCenterService.listConfigs(
                    namespaceId, group, keyword, pageNum, CONFIG_LIST_PAGE_SIZE);
            List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
            if (records == null || records.isEmpty()) {
                return catalog;
            }
            for (InfrastructureConfigEntryVO entry : records) {
                if (entry == null || entry.getDataId() == null) {
                    continue;
                }
                if (lowerKw != null) {
                    String did = entry.getDataId().toLowerCase(Locale.ROOT);
                    String grp = entry.getGroup() == null ? "" : entry.getGroup().toLowerCase(Locale.ROOT);
                    if (!did.contains(lowerKw) && !grp.contains(lowerKw)) {
                        continue;
                    }
                }
                catalog.entries.add(entry);
            }
            if (records.size() < CONFIG_LIST_PAGE_SIZE) {
                return catalog;
            }
            if (pageNum >= CONFIG_LIST_MAX_PAGES) {
                catalog.complete = false;
                return catalog;
            }
            pageNum++;
        }
    }

    private static Map<String, InfrastructureConfigEntryVO> indexConfigCatalog(ConfigCatalog catalog) {
        Map<String, InfrastructureConfigEntryVO> map = new LinkedHashMap<String, InfrastructureConfigEntryVO>();
        if (catalog == null) {
            return map;
        }
        for (InfrastructureConfigEntryVO e : catalog.entries) {
            if (e == null || e.getDataId() == null) {
                continue;
            }
            String grp = trimToNullText(e.getGroup());
            String key = (grp == null ? "DEFAULT_GROUP" : grp) + "\0" + e.getDataId();
            if (!map.containsKey(key)) {
                map.put(key, e);
            }
        }
        return map;
    }

    private static Map<String, Object> driftSideEntry(InfrastructureConfigEntryVO e) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("group", trimToNullText(e.getGroup()) == null ? "DEFAULT_GROUP" : e.getGroup());
        row.put("dataId", e.getDataId());
        if (e.getFormat() != null) {
            row.put("format", e.getFormat());
        }
        if (e.getMd5() != null) {
            row.put("md5", e.getMd5());
        }
        if (e.getSizeBytes() != null) {
            row.put("sizeBytes", e.getSizeBytes());
        }
        if (e.getLastModifiedMillis() != null) {
            row.put("lastModifiedMillis", e.getLastModifiedMillis());
        }
        return row;
    }

    private static Map<String, Object> driftChangedEntry(
            InfrastructureConfigEntryVO left, InfrastructureConfigEntryVO right, String basis) {
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("group", trimToNullText(left.getGroup()) == null ? "DEFAULT_GROUP" : left.getGroup());
        row.put("dataId", left.getDataId());
        row.put("comparisonBasis", basis);
        row.put("leftMd5", left.getMd5());
        row.put("rightMd5", right.getMd5());
        if (left.getSizeBytes() != null) {
            row.put("leftSizeBytes", left.getSizeBytes());
        }
        if (right.getSizeBytes() != null) {
            row.put("rightSizeBytes", right.getSizeBytes());
        }
        if (left.getLastModifiedMillis() != null) {
            row.put("leftLastModifiedMillis", left.getLastModifiedMillis());
        }
        if (right.getLastModifiedMillis() != null) {
            row.put("rightLastModifiedMillis", right.getLastModifiedMillis());
        }
        return row;
    }

    private static List<Map<String, Object>> capList(List<Map<String, Object>> list, int limit) {
        if (list.size() <= limit) {
            return list;
        }
        return new ArrayList<Map<String, Object>>(list.subList(0, limit));
    }
}

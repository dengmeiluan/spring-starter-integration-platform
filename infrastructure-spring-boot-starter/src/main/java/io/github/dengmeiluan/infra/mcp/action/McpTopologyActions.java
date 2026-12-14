package io.github.dengmeiluan.infra.mcp.action;

import io.github.dengmeiluan.infra.catalog.*;
import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.configcenter.*;
import io.github.dengmeiluan.infra.core.*;
import io.github.dengmeiluan.infra.dto.*;
import io.github.dengmeiluan.infra.entity.InfrastructureUnifiedSearchDoc;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureUnifiedSearchDocMapper;
import io.github.dengmeiluan.infra.mcp.*;
import io.github.dengmeiluan.infra.mcp.key.*;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.vo.*;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static io.github.dengmeiluan.infra.mcp.action.McpActionArguments.*;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.scopeFingerprint;
import static io.github.dengmeiluan.infra.mcp.action.McpActionCache.sorted;
import static io.github.dengmeiluan.infra.mcp.action.McpResponseEnvelopeFactory.*;
import static io.github.dengmeiluan.infra.mcp.action.McpWriteActionGuard.*;

/** Connection reverse impact analysis & bounded business config reference scanner. */
public final class McpTopologyActions {

    public static final long CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS = 1_500L;
    private static final int CONNECTION_IMPACT_MAX_SCAN_CONFIGS = 120;
    private static final int CONNECTION_IMPACT_SNIPPET_CHARS = 40;
    private static final int CONFIG_LIST_PAGE_SIZE = McpConfigCatalogActions.CONFIG_LIST_PAGE_SIZE;
    private static final List<String> IMPACT_SECRET_MARKERS = Collections.unmodifiableList(
            Arrays.asList("password", "passwd", "pwd", "secret", "token", "tokenkey",
                    "apikey", "api-key", "api_key", "accesskey", "access-key", "access_key",
                    "credential", "credentials", "authorization", "privatekey",
                    "private-key", "private_key"));

    private static void incrementCounter(Map<String, Integer> map, String key) {
        if (key == null || key.isEmpty()) {
            return;
        }
        Integer cur = map.get(key);
        map.put(key, Integer.valueOf(cur == null ? 1 : cur.intValue() + 1));
    }

    private static String configCoordKey(String ns, String grp, String dataId) {
        return (ns == null ? "" : ns) + "|" + (grp == null ? "" : grp) + "|" + (dataId == null ? "" : dataId);
    }

    private static String firstNonBlankString(String... values) {
        return McpTopicAndConsumerInspectActions.firstNonBlankString(values);
    }

    private final McpActionServices services;
    private final McpConnectionSupportActions connectionSupport;

    public McpTopologyActions(McpActionServices services, McpConnectionSupportActions connectionSupport) {
        this.services = services;
        this.connectionSupport = connectionSupport;
    }

    private static final class ConfigCatalog {
        final List<InfrastructureConfigEntryVO> entries;
        final boolean truncated;
        ConfigCatalog(List<InfrastructureConfigEntryVO> entries, boolean truncated) {
            this.entries = entries;
            this.truncated = truncated;
        }
    }

    private ConfigCatalog listConfigCatalogLocal(String namespaceId, String group) {
        if (services.configCenterService == null) {
            return new ConfigCatalog(Collections.emptyList(), false);
        }
        List<InfrastructureConfigEntryVO> collected = new ArrayList<InfrastructureConfigEntryVO>();
        boolean truncated = false;
        int pageSize = 200;
        for (int page = 1; page <= 10; page++) {
            PageResult<InfrastructureConfigEntryVO> p =
                    services.configCenterService.listConfigs(namespaceId, group, null, page, pageSize);
            if (p == null || p.getRecords() == null || p.getRecords().isEmpty()) {
                break;
            }
            collected.addAll(p.getRecords());
            if (collected.size() >= p.getTotal()) {
                break;
            }
            if (page == 10 && collected.size() < p.getTotal()) {
                truncated = true;
            }
        }
        return new ConfigCatalog(collected, truncated);
    }

    public Object invokeConnectionImpact(McpPrincipal principal, Map<String, Object> args) {
        String connectionId = requireText(args, "connectionId");
        boolean includeConfigRefs = bool(args, "includeConfigRefs", true);
        int limit = boundedIntArg(args, "limit", 50, 1, 200);

        InfrastructureConnectionVO rawConn = connectionSupport.findConnectionRow(principal, connectionId);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        InfrastructureConnectionVO redactedConn =
                policy.applyTo(rawConn, "infra_connections", "connection-impact");

        // Part A: 托管资源分布 + 定义配置坐标
        boolean relationAvailable = false;
        boolean resourcesAccessible = principal.hasPermission(RESOURCE_VIEW);
        int resourcesTotal = 0;
        boolean resourcesTruncated = false;
        List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO> relatedResources = null;
        List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> definingConfigs = null;
        List<String> notes = new ArrayList<String>();

        if (services.relationService != null) {
            try {
                if (resourcesAccessible) {
                    io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO pageVo =
                            services.relationService.relatedResourcesPage(connectionId, limit, true);
                    if (pageVo != null) {
                        relatedResources = pageVo.getRows();
                        resourcesTotal = pageVo.getTotal();
                        resourcesTruncated = pageVo.isTruncated();
                    }
                } else {
                    notes.add("当前 API-key 缺少 " + RESOURCE_VIEW + "，托管资源明细未返回");
                }
                definingConfigs = services.relationService.relatedConfigs(connectionId);
                relationAvailable = true;
            } catch (io.github.dengmeiluan.infra.common.BizException biz) {
                if (io.github.dengmeiluan.infra.core.InfrastructureConnectionServiceImpl.isStoreFailure(biz)) {
                    throw McpException.internal("DATA_STORE_UNAVAILABLE 连接影响面依赖的快照存储暂不可用");
                }
                throw McpException.invalidParams("connectionId 不存在或已过期：" + connectionId);
            }
        } else {
            notes.add("关系反查服务未装配（services.relationService=null）");
        }

        Map<String, Integer> byProductType = new LinkedHashMap<String, Integer>();
        Map<String, Integer> byEnvironment = new LinkedHashMap<String, Integer>();
        List<Map<String, Object>> resourceItems = new ArrayList<Map<String, Object>>();
        if (relatedResources != null) {
            int count = 0;
            for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO r : relatedResources) {
                if (r == null) {
                    continue;
                }
                String pt = trimToNullText(r.getProductType());
                if (pt == null) {
                    pt = "UNKNOWN";
                }
                incrementCounter(byProductType, pt);
                if (r.getEnvironments() != null && !r.getEnvironments().isEmpty()) {
                    for (String env : r.getEnvironments()) {
                        if (trimToNullText(env) != null) {
                            incrementCounter(byEnvironment, env.trim());
                        }
                    }
                }
                if (count < limit) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("resourceKey", r.getResourceKey());
                    item.put("displayName", firstNonBlankString(r.getDisplayName(), r.getLogicalResourceName()));
                    item.put("productType", r.getProductType());
                    item.put("environments", r.getEnvironments());
                    item.put("locationCount", Integer.valueOf(r.getLocationCount()));
                    resourceItems.add(item);
                    count++;
                }
            }
        }

        Map<String, Object> hostedResources = new LinkedHashMap<String, Object>();
        hostedResources.put("accessible", Boolean.valueOf(relationAvailable && resourcesAccessible));
        hostedResources.put("total", Integer.valueOf(resourcesTotal));
        hostedResources.put("returned", Integer.valueOf(resourceItems.size()));
        hostedResources.put("truncated", Boolean.valueOf(resourcesTruncated));
        hostedResources.put("byProductType", byProductType);
        hostedResources.put("byEnvironment", byEnvironment);
        hostedResources.put("items", resourceItems);

        // Part B: 1,500ms 有界脱敏业务 Nacos DataId 引用反查
        Map<String, Object> businessConfigRefs;
        if (!includeConfigRefs) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "SKIPPED");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else if (services.configCenterService == null) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "CONFIG_CENTER_NOT_ENABLED");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else if (!principal.hasPermission(CONFIG_CENTER_VIEW)) {
            businessConfigRefs = new LinkedHashMap<String, Object>();
            businessConfigRefs.put("status", "PERMISSION_DENIED");
            businessConfigRefs.put("hint", "需要 " + CONFIG_CENTER_VIEW + " 权限才可反查业务 Nacos 配置引用");
            businessConfigRefs.put("items", Collections.<Object>emptyList());
            businessConfigRefs.put("matchedCount", Integer.valueOf(0));
            businessConfigRefs.put("truncated", Boolean.FALSE);
        } else {
            businessConfigRefs = scanBusinessConfigRefsBounded(
                    principal, rawConn, redactedConn, definingConfigs, Math.min(limit, 50));
        }

        boolean isProd = McpProductionGuard.isProduction(redactedConn.getEnvironment());
        Map<String, Object> connSummary = new LinkedHashMap<String, Object>();
        connSummary.put("connectionId", redactedConn.getConnectionId());
        connSummary.put("displayName", redactedConn.getDisplayName());
        connSummary.put("productType", redactedConn.getProductType());
        connSummary.put("environment", redactedConn.getEnvironment());
        connSummary.put("endpointSummary", redactedConn.getEndpointSummary());
        connSummary.put("healthState", redactedConn.getHealthState());
        connSummary.put("connectivityStatus", redactedConn.getConnectivityStatus());
        connSummary.put("readOnly", Boolean.valueOf(isProd || "READ_ONLY".equalsIgnoreCase(redactedConn.getAccessMode())));

        int refCount = businessConfigRefs.get("matchedCount") instanceof Number
                ? ((Number) businessConfigRefs.get("matchedCount")).intValue() : 0;
        String impactLevel;
        if (isProd && (resourcesTotal > 0 || refCount > 0)) {
            impactLevel = "HIGH";
        } else if (isProd || resourcesTotal >= 10 || refCount >= 5) {
            impactLevel = "HIGH";
        } else if (resourcesTotal > 0 || refCount > 0) {
            impactLevel = "MEDIUM";
        } else if (!relationAvailable) {
            impactLevel = "UNKNOWN";
        } else {
            impactLevel = "LOW";
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("connectionId", connectionId);
        out.put("connection", connSummary);
        out.put("credentialScope", policy.getCredentialScope().wireName());
        out.put("relationAvailable", Boolean.valueOf(relationAvailable));
        out.put("impactLevel", impactLevel);
        out.put("hostedResources", hostedResources);
        out.put("definingConfigs", definingConfigs == null ? Collections.<Object>emptyList() : definingConfigs);
        out.put("businessConfigRefs", businessConfigRefs);
        if (!notes.isEmpty()) {
            out.put("notes", notes);
        }
        return out;
    }

    /**
     * 6) 跨命名空间配置漂移扫描（infra_config_center.namespace-drift）：
     * 并行拉取左右命名空间目录，基于存在性与 MD5 对比输出 onlyInLeft / onlyInRight / contentChanged /
     * identicalCount / truncated，严格只读且零明文凭据。
     */

    private Map<String, Object> scanBusinessConfigRefsBounded(
            McpPrincipal principal,
            InfrastructureConnectionVO rawConn,
            InfrastructureConnectionVO redactedConn,
            List<io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO> definingConfigs,
            int maxMatches) {
        long startMs = System.currentTimeMillis();
        long budgetMs = Math.min(
                CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS,
                Math.max(1L, io.github.dengmeiluan.infra.core.InfrastructureCancelContext.remainingMillis()));
        final long deadlineMs = startMs + budgetMs;

        // 收集定义配置坐标（既作搜索词也作 isDefiningConfig 标记）
        Set<String> definingCoordSet = new HashSet<String>();
        Set<String> termsSet = new LinkedHashSet<String>();
        if (definingConfigs != null) {
            for (io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO cfg : definingConfigs) {
                if (cfg == null) {
                    continue;
                }
                if (trimToNullText(cfg.getDataId()) != null) {
                    String dataId = cfg.getDataId().trim();
                    definingCoordSet.add(configCoordKey(cfg.getNamespaceId(), cfg.getGroup(), dataId));
                    if (dataId.length() >= 4 && termsSet.size() < 3) {
                        termsSet.add(dataId);
                    }
                }
            }
        }
        // 仅从脱敏后的 redactedConn 提取 host（META 档 redactedConn.endpointSummary==null，零隐藏端点泄露）
        if (redactedConn.getEndpointSummary() != null) {
            for (String host : extractSafeHostTokens(redactedConn.getEndpointSummary())) {
                if (termsSet.size() < 3) {
                    termsSet.add(host);
                }
            }
        }
        if (termsSet.size() < 3 && trimToNullText(redactedConn.getDisplayName()) != null
                && redactedConn.getDisplayName().trim().length() >= 6) {
            termsSet.add(redactedConn.getDisplayName().trim());
        }
        if (termsSet.isEmpty() && trimToNullText(rawConn.getConnectionId()) != null
                && rawConn.getConnectionId().trim().length() >= 4) {
            termsSet.add(rawConn.getConnectionId().trim());
        }
        final List<String> searchTerms = new ArrayList<String>(termsSet);
        final List<String> lowerTerms = new ArrayList<String>(searchTerms.size());
        for (String t : searchTerms) {
            lowerTerms.add(t.toLowerCase(Locale.ROOT));
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("searchTerms", searchTerms);
        if (searchTerms.isEmpty()) {
            result.put("status", "NO_SAFE_SEARCH_TERMS");
            result.put("scannedConfigs", Integer.valueOf(0));
            result.put("matchedCount", Integer.valueOf(0));
            result.put("truncated", Boolean.FALSE);
            result.put("budgetExhausted", Boolean.FALSE);
            result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
            result.put("items", Collections.<Object>emptyList());
            return result;
        }

        final McpCredentialPolicy policy = principal.getCredentialPolicy();
        List<String> targetNamespaces = new ArrayList<String>();
        try {
            List<InfrastructureConfigNamespaceVO> nsList = services.configCenterService.listNamespaces();
            if (nsList != null) {
                for (InfrastructureConfigNamespaceVO ns : nsList) {
                    if (ns != null && trimToNullText(ns.getNamespaceId()) != null
                            && policy.namespaceAllowed(ns.getNamespaceId().trim())) {
                        targetNamespaces.add(ns.getNamespaceId().trim());
                    }
                }
            }
        } catch (RuntimeException ex) {
            result.put("status", "SCAN_ERROR");
            result.put("hint", "列举命名空间失败：" + ex.getClass().getSimpleName());
            result.put("scannedConfigs", Integer.valueOf(0));
            result.put("matchedCount", Integer.valueOf(0));
            result.put("truncated", Boolean.TRUE);
            result.put("budgetExhausted", Boolean.FALSE);
            result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
            result.put("items", Collections.<Object>emptyList());
            return result;
        }

        // 收集候选配置坐标（上限 CONNECTION_IMPACT_MAX_SCAN_CONFIGS）
        List<String[]> candidates = new ArrayList<String[]>();
        boolean truncated = false;
        boolean budgetExhausted = false;
        outerNs:
        for (String ns : targetNamespaces) {
            if (System.currentTimeMillis() >= deadlineMs
                    || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            try {
                PageResult<InfrastructureConfigEntryVO> page =
                        services.configCenterService.listConfigs(ns, null, null, 1, CONFIG_LIST_PAGE_SIZE);
                List<InfrastructureConfigEntryVO> records = page == null ? null : page.getRecords();
                if (records == null) {
                    continue;
                }
                for (InfrastructureConfigEntryVO entry : records) {
                    if (entry == null || trimToNullText(entry.getDataId()) == null) {
                        continue;
                    }
                    if (candidates.size() >= CONNECTION_IMPACT_MAX_SCAN_CONFIGS) {
                        truncated = true;
                        break outerNs;
                    }
                    String grp = trimToNullText(entry.getGroup());
                    candidates.add(new String[]{ns, grp == null ? "DEFAULT_GROUP" : grp, entry.getDataId().trim()});
                }
                if (records.size() >= CONFIG_LIST_PAGE_SIZE) {
                    truncated = true;
                }
            } catch (RuntimeException ignored) {
                // 单命名空间列表失败跳过，不阻断其余空间
            }
        }

        final io.github.dengmeiluan.infra.core.InfrastructureCancelContext.CancelToken cancelToken =
                io.github.dengmeiluan.infra.core.InfrastructureCancelContext.current();
        java.util.concurrent.CompletionService<Map<String, Object>> cs =
                new java.util.concurrent.ExecutorCompletionService<Map<String, Object>>(McpActionArguments.MCP_FANOUT_EXECUTOR);
        List<java.util.concurrent.Future<Map<String, Object>>> submitted =
                new ArrayList<java.util.concurrent.Future<Map<String, Object>>>(candidates.size());

        for (final String[] coord : candidates) {
            if (System.currentTimeMillis() >= deadlineMs) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            submitted.add(cs.submit(new java.util.concurrent.Callable<Map<String, Object>>() {
                @Override
                public Map<String, Object> call() {
                    io.github.dengmeiluan.infra.core.InfrastructureCancelContext.Scope s =
                            io.github.dengmeiluan.infra.core.InfrastructureCancelContext.enter(cancelToken);
                    try {
                        if (System.currentTimeMillis() >= deadlineMs
                                || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                            return null;
                        }
                        InfrastructureConfigContentVO contentVo =
                                services.configCenterService.getConfig(coord[0], coord[1], coord[2]);
                        if (contentVo == null || contentVo.getContent() == null) {
                            return null;
                        }
                        return matchConnectionRefInContent(
                                coord[0], coord[1], coord[2], contentVo.getContent(),
                                searchTerms, lowerTerms, policy, definingCoordSet);
                    } catch (RuntimeException ignored) {
                        return null;
                    } finally {
                        s.close();
                    }
                }
            }));
        }

        List<Map<String, Object>> matches = new ArrayList<Map<String, Object>>();
        int scanned = 0;
        for (int i = 0; i < submitted.size(); i++) {
            long rem = deadlineMs - System.currentTimeMillis();
            if (rem <= 0L || io.github.dengmeiluan.infra.core.InfrastructureCancelContext.isCancelled()) {
                budgetExhausted = true;
                truncated = true;
                break;
            }
            try {
                java.util.concurrent.Future<Map<String, Object>> done =
                        cs.poll(rem, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (done == null) {
                    budgetExhausted = true;
                    truncated = true;
                    break;
                }
                scanned++;
                Map<String, Object> hit = done.get();
                if (hit != null) {
                    if (matches.size() < maxMatches) {
                        matches.add(hit);
                    } else {
                        truncated = true;
                        break;
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                budgetExhausted = true;
                truncated = true;
                break;
            } catch (java.util.concurrent.ExecutionException ignored) {
                scanned++;
            }
        }
        for (java.util.concurrent.Future<Map<String, Object>> f : submitted) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }

        result.put("status", budgetExhausted ? "PARTIAL_TIMEOUT" : "OK");
        result.put("scannedConfigs", Integer.valueOf(scanned));
        result.put("matchedCount", Integer.valueOf(matches.size()));
        result.put("truncated", Boolean.valueOf(truncated));
        result.put("budgetExhausted", Boolean.valueOf(budgetExhausted));
        result.put("budgetMs", Long.valueOf(CONNECTION_IMPACT_CONFIG_REF_BUDGET_MS));
        result.put("durationMs", Long.valueOf(System.currentTimeMillis() - startMs));
        result.put("items", matches);
        return result;
    }

    private static Map<String, Object> matchConnectionRefInContent(
            String namespaceId, String group, String dataId, String content,
            List<String> searchTerms, List<String> lowerTerms,
            McpCredentialPolicy policy, Set<String> definingCoordSet) {
        String[] lines = content.split("\\r?\\n", -1);
        for (int idx = 0; idx < lines.length; idx++) {
            String line = lines[idx];
            if (line == null || line.isEmpty()) {
                continue;
            }
            String lowerLine = line.toLowerCase(Locale.ROOT);
            for (int t = 0; t < lowerTerms.size(); t++) {
                int pos = lowerLine.indexOf(lowerTerms.get(t));
                if (pos < 0) {
                    continue;
                }
                Map<String, Object> hit = new LinkedHashMap<String, Object>();
                hit.put("namespaceId", namespaceId);
                hit.put("group", group);
                hit.put("dataId", dataId);
                hit.put("matchedTerm", searchTerms.get(t));
                hit.put("lineNumber", Integer.valueOf(idx + 1));
                hit.put("isDefiningConfig", Boolean.valueOf(
                        definingCoordSet.contains(configCoordKey(namespaceId, group, dataId))));
                if (isSecretConfigLine(line)) {
                    hit.put("redacted", Boolean.TRUE);
                    hit.put("snippet", null);
                } else {
                    String maskedLine = ConfigSecretMasker.mask(
                            line, policy.getCredentialScope(), policy.getFieldAllowlist());
                    boolean wasMasked = !maskedLine.equals(line);
                    int start = Math.max(0, Math.min(pos, maskedLine.length()) - CONNECTION_IMPACT_SNIPPET_CHARS);
                    int end = Math.min(maskedLine.length(),
                            Math.min(pos + searchTerms.get(t).length(), maskedLine.length()) + CONNECTION_IMPACT_SNIPPET_CHARS);
                    String snippet = maskedLine.substring(start, end).trim();
                    hit.put("redacted", Boolean.valueOf(wasMasked));
                    hit.put("snippet", snippet);
                }
                return hit;
            }
        }
        return null;
    }

    private static boolean isSecretConfigLine(String line) {
        if (line == null) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String marker : IMPACT_SECRET_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> extractSafeHostTokens(String endpointSummary) {
        List<String> hosts = new ArrayList<String>();
        if (endpointSummary == null || endpointSummary.trim().isEmpty()) {
            return hosts;
        }
        String cleaned = endpointSummary
                .replaceAll("^[a-zA-Z][a-zA-Z0-9+.-]*://", "")
                .replaceAll("[^@\\s]+@", "");
        for (String seg : cleaned.split("[,;\\s]+")) {
            String s = seg.trim();
            int slash = s.indexOf('/');
            if (slash > 0) {
                s = s.substring(0, slash);
            }
            int colon = s.indexOf(':');
            if (colon > 0) {
                s = s.substring(0, colon);
            }
            if (s.length() >= 4 && !"localhost".equalsIgnoreCase(s) && !"127.0.0.1".equals(s)
                    && !hosts.contains(s)) {
                hosts.add(s);
            }
        }
        return hosts;
    }

}

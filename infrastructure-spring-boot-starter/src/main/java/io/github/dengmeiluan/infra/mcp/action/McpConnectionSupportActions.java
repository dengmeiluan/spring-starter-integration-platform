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

/** Connection directory query, census cache, Redis probe & DBX export support actions. */
public final class McpConnectionSupportActions {

    private final McpActionServices services;

    public McpConnectionSupportActions(McpActionServices services) {
        this.services = services;
    }

    public void invalidateCache() {
        services.cache.invalidateAll();
    }

    public InfrastructureConnectionQuery connectionQuery(Map<String, Object> args) {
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
        List<String> healthStates = healthStates(args.get("healthState"), "healthState");
        if (!healthStates.isEmpty()) {
            query.setHealthStates(healthStates);
        }
        query.setEnvironments(strings(args, "environments"));
        query.setCategories(strings(args, "categories"));
        query.setProductTypes(strings(args, "productTypes"));
        return query;
    }


    public static void applyConnectionNamespaceScope(
            McpPrincipal principal, InfrastructureConnectionQuery query) {
        Set<String> allowed = principal.getCredentialPolicy().getNamespaces();
        if (allowed != null && !allowed.isEmpty()) {
            List<String> requested = query.getNamespaces();
            List<String> effective = new ArrayList<String>();
            if (requested == null || requested.isEmpty()) {
                effective.addAll(allowed);
            } else {
                for (String namespace : requested) {
                    if (allowed.contains(namespace)) {
                        effective.add(namespace);
                    }
                }
                if (effective.isEmpty()) {
                    throw McpException.invalidParams("namespaces 超出本 key 的命名空间作用域：请求="
                            + requested + "，允许=" + new ArrayList<String>(allowed)
                            + "（作用域是硬边界，不会降级为不过滤）");
                }
            }
            query.setNamespaces(effective);
        }
        applyConnectionEnvironmentScope(principal, query);
    }

    /**
     * 连接目录的 per-key **环境**作用域下推（2026-11-24「一键环境标识」）：
     * key 圈了 environments 时写进 query.environments（服务端 WHERE 过滤）。
     * 与 ns 同判例——**下推不后滤**（total 必须同口径）；调用方显式环境与 policy 求交。
     *
     * <p><b>空交集报 -32602，不下推空集</b>（2026-11-25 生产实测修正）：服务端
     * {@code matches()} 对空列表的语义是「不过滤」——早前注释写的「空集一页翻不到」
     * 与实现相反。实测：qa/uat 作用域 key 传 {@code environments:["prod"]} 时，
     * census 回了 **329 行（含生产）**而不是 0 行。作用域是硬边界：请求超出范围时
     * 直接拒绝，并回允许集，让模型一轮自我纠正。</p>
     */
    public static void applyConnectionEnvironmentScope(
            McpPrincipal principal, InfrastructureConnectionQuery query) {
        Set<String> allowed = principal.getCredentialPolicy().getEnvironments();
        if (allowed == null || allowed.isEmpty()) {
            return;
        }
        List<String> requested = query.getEnvironments();
        List<String> effective = new ArrayList<String>();
        if (requested == null || requested.isEmpty()) {
            effective.addAll(allowed);
        } else {
            for (String environment : requested) {
                if (environment != null
                        && allowed.contains(environment.trim().toLowerCase(java.util.Locale.ROOT))) {
                    effective.add(environment);
                }
            }
            if (effective.isEmpty()) {
                throw McpException.invalidParams("environments 超出本 key 的环境作用域：请求="
                        + requested + "，允许=" + new ArrayList<String>(allowed)
                        + "（环境作用域是硬边界，不会降级为不过滤；生产是否可见由签发 key 时决定）");
            }
        }
        query.setEnvironments(effective);
    }

    /**
     * 详情面板族共用的 resourceKey 必填检查（与 get 分支的消息/语义逐字同款——
     * 同一个参数在七个 action 下报错口径必须一致，多写一份措辞就会漂移）。
     */

    public Object connectionCensusCached(McpPrincipal principal, Map<String, Object> args) {
        final String key = censusCacheKey(principal, args);
        McpActionCache.Value cached =
                services.cache.get(McpActionCache.Region.CENSUS, key);
        long now = System.currentTimeMillis();
        if (cached != null && cached.expiresAt > now) {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) cached.payload;
            return withCensusCacheMeta(payload, true, false, now - cached.createdAt);
        }
        if (cached != null && now - cached.createdAt <= McpToolInvoker.censusCacheStaleMs()) {
            scheduleCensusRefresh(key, principal, args);
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) cached.payload;
            return withCensusCacheMeta(payload, true, true, now - cached.createdAt);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) services.cache.getOrLoad(
                McpActionCache.Region.CENSUS,
                key, McpToolInvoker.censusCacheTtlMs(), () -> connectionCensus(principal, args)).payload;
        if (isEmptyCensus(payload)) {
            services.cache.invalidate(
                    McpActionCache.Region.CENSUS, key);
        }
        return withCensusCacheMeta(payload, false, false, 0L);
    }


    /** key 身份 + 生效权限 + 作用域 + 影响取数的全部参数；列表参数排序后入键。 */
    private static String censusCacheKey(McpPrincipal principal, Map<String, Object> args) {
        StringBuilder builder = new StringBuilder(192);
        builder.append(scopeFingerprint(principal));
        String[] keys = {"keyword", "environments", "productTypes", "healthState",
                "maxConnections", "freshnessWindowSeconds", "detail", "onlyStale", "limit"};
        for (String argKey : keys) {
            Object value = args.get(argKey);
            builder.append('|').append(argKey).append('=')
                    .append(value instanceof java.util.Collection
                            ? sorted((java.util.Collection<?>) value) : String.valueOf(value));
        }
        return builder.toString();
    }

    /** 空清册（0 连接且未截断）= 疑似快照发布窗口的瞬时形态，不作为可缓存结果。 */
    private static boolean isEmptyCensus(Map<String, Object> payload) {
        Object summary = payload == null ? null : payload.get("summary");
        if (!(summary instanceof Map)) {
            return false;
        }
        Map<?, ?> values = (Map<?, ?>) summary;
        Object total = values.get("totalConnections");
        Object truncated = values.get("truncated");
        return total instanceof Number && ((Number) total).longValue() == 0L
                && !Boolean.TRUE.equals(truncated);
    }


    /**
     * 后台刷新：同一 key 只在途一次。计算失败保留旧值——下一次过期窗口继续提供旧值并重试，
     * 不把「刷新失败」变成「接口失败」。
     */
    private void scheduleCensusRefresh(final String key, final McpPrincipal principal,
                                       final Map<String, Object> args) {
        final String refreshKey = "census|" + key;
        if (!services.cache.beginRefresh(refreshKey)) {
            return;
        }
        services.cache.submitRefresh(() -> {
            try {
                Object refreshed = connectionCensus(principal, args);
                if (refreshed instanceof Map && !isEmptyCensus((Map<String, Object>) refreshed)) {
                    services.cache.put(
                            McpActionCache.Region.CENSUS,
                            key, refreshed, McpToolInvoker.censusCacheTtlMs());
                }
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(McpConnectionSupportActions.class).warn(
                        "census 后台刷新失败，继续保留旧值：key={} msg={}", key,
                        io.github.dengmeiluan.infra.catalog.InfrastructureSafeText
                                .maskCredentialShaped(failure.getMessage()));
            } finally {
                services.cache.endRefresh(refreshKey);
            }
        });
    }

    private static Object withCensusCacheMeta(Map<String, Object> payload, boolean hit,
                                              boolean stale, long ageMs) {
        return withCacheMeta(payload, hit, stale, ageMs);
    }

    /** 通用缓存元信息（census / search 共用）；始终返回独立副本。 */
    public static Object withCacheMeta(Map<String, Object> payload, boolean hit,
                                        boolean stale, long ageMs) {
        // 必须复制外壳：缓存里的是「无 cache 元信息」的原件，命中/未命中都返回独立副本——
        // 直接改共享 payload 会让先返回的调用方在第二次调用后看到 hit=true（单测已钉）。
        Map<String, Object> copy = new LinkedHashMap<String, Object>(payload);
        Map<String, Object> meta = new LinkedHashMap<String, Object>();
        meta.put("hit", Boolean.valueOf(hit));
        meta.put("stale", Boolean.valueOf(stale));
        meta.put("ageMs", Long.valueOf(ageMs));
        meta.put("ttlSeconds", Long.valueOf(McpToolInvoker.censusCacheTtlMs() / 1000L));
        meta.put("staleMaxSeconds", Long.valueOf(McpToolInvoker.censusCacheStaleMs() / 1000L));
        copy.put("cache", meta);
        return copy;
    }


    /**
     * infra_connections.census（2026-11-25）：连接 × 资源生成 × 目录状态清册。
     *
     * <p>逐条 {@code related} 是 N 次往返（329 连接 ≈ 329 次调用），清册按页 200 条
     * 批量取物化计数（一次 {@code in (...)}），一次调用给出有界行集 + 按环境/产品汇总
     * ——用户要的「逐连接核对资源是否正常生成」由它原样回答。</p>
     *
     * <p>三态不合并：{@code resourceStatus}=GENERATED（count>0）/ ZERO（count==0）/
     * UNKNOWN（无资源读权、计数服务未装配、或该源尚未入物化表）。{@code reachable}
     * 只在真校验过时有值，与 related 同判例（healthState 是目录健康，不是可达性）。
     * 行只含元数据，不含任何凭据字段——census 不需要过 applyTo。</p>
     */
    private Object connectionCensus(McpPrincipal principal, Map<String, Object> args) {
        String detail = str(args, "detail");
        if (detail == null) {
            detail = "summary";
        }
        if (!"summary".equalsIgnoreCase(detail) && !"full".equalsIgnoreCase(detail)) {
            throw McpException.invalidParams("detail 仅支持 summary | full");
        }
        int requestedLimit = Math.min(Math.max(integer(args, "limit", 15), 1), 100);
        int max = Math.min(Math.max(integer(args, "maxConnections", 500), 1), 2000);
        boolean onlyStale = bool(args, "onlyStale", false);
        int freshnessWindowSeconds = Math.min(
                Math.max(integer(args, "freshnessWindowSeconds", 1800), 60), 86_400);
        boolean maySeeResources = principal.hasPermission(RESOURCE_VIEW) && services.resourceCountService != null;
        boolean maySeeFreshness = principal.hasPermission(RESOURCE_VIEW) && services.scanFreshnessService != null;
        InfrastructureConnectionQuery query = connectionQuery(args);
        applyConnectionNamespaceScope(principal, query);
        query.setPageSize(200);

        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        Map<String, Map<String, Integer>> byEnvironment = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Integer> byProductType = new LinkedHashMap<String, Integer>();
        Map<String, Integer> unknownByProduct = new LinkedHashMap<String, Integer>();
        List<String> zeroResourceIds = new ArrayList<String>();
        List<String> unknownResourceIds = new ArrayList<String>();
        long total = 0L;
        String snapshotVersion = null;
        int scanned = 0;
        int withResources = 0;
        int zeroResources = 0;
        int unknownResources = 0;
        long resourceRows = 0L;
        int reachable = 0;
        int unreachable = 0;
        int neverVerified = 0;
        int compositionFull = 0;
        int compositionPartial = 0;
        Map<String, Integer> compositionMissingByGroup = new LinkedHashMap<String, Integer>();
        int freshScans = 0;
        int staleScans = 0;
        int neverScannedScans = 0;
        int failingScans = 0;
        int partialScans = 0;
        int failedScans = 0;
        long oldestScanAgeSeconds = -1L;
        long maxScanDurationMillis = -1L;
        boolean freshnessUnavailable = false;

        for (int pageNum = 1; scanned < max; pageNum += 1) {
            query.setPageNum(pageNum);
            InfrastructureConnectionListVO page = services.connectionService.list(query);
            if (page == null || page.getRecords() == null || page.getRecords().isEmpty()) {
                break;
            }
            if (snapshotVersion == null) {
                snapshotVersion = page.getSnapshotVersion();
            }
            total = page.getTotal();
            List<InfrastructureConnectionVO> records = page.getRecords();
            List<String> ids = new ArrayList<String>(records.size());
            for (InfrastructureConnectionVO record : records) {
                ids.add(record.getConnectionId());
            }
            Map<String, Long> counts = maySeeResources
                    ? services.resourceCountService.countsByConnectionId(snapshotVersion, ids, true)
                    : Collections.<String, Long>emptyMap();
            Map<String, Map<String, Object>> scanFreshness =
                    Collections.<String, Map<String, Object>>emptyMap();
            if (maySeeFreshness) {
                Map<String, Map<String, Object>> fetched =
                        services.scanFreshnessService.freshnessByConnectionId(snapshotVersion, ids, true);
                if (fetched == null) {
                    // null = 查询不可用（缺代际/失败）：整页不标 neverScanned，如实报不可得。
                    freshnessUnavailable = true;
                } else {
                    scanFreshness = fetched;
                }
            }
            for (InfrastructureConnectionVO record : records) {
                if (scanned >= max) {
                    break;
                }
                scanned += 1;
                Long count = counts.get(record.getConnectionId());
                String product = record.getProductType() == null ? "unknown" : record.getProductType();
                String status = count == null ? "UNKNOWN"
                        : (count.longValue() > 0L ? "GENERATED" : "ZERO");
                if (count == null) {
                    unknownResources += 1;
                    unknownResourceIds.add(record.getConnectionId());
                    // 「未入物化表」按产品聚合：生产实测 14 条全是无扫描器产品（CANAL/DINGTALK/
                    // KETTLEPACK/ORACLE/OSS/SQLSERVER）——给调用方一眼看出是「模型缺失」而非漏扫。
                    bump(unknownByProduct, product);
                } else if (count.longValue() > 0L) {
                    withResources += 1;
                    resourceRows += count.longValue();
                } else {
                    zeroResources += 1;
                    zeroResourceIds.add(record.getConnectionId());
                }
                Boolean reach = reachableOf(record);
                if (record.getLastVerifiedAt() == null) {
                    neverVerified += 1;
                } else if (Boolean.TRUE.equals(reach)) {
                    reachable += 1;
                } else if (Boolean.FALSE.equals(reach)) {
                    unreachable += 1;
                } else {
                    neverVerified += 1;
                }
                String environment = record.getEnvironment() == null ? "unknown" : record.getEnvironment();
                Map<String, Integer> envStats = byEnvironment.get(environment);
                if (envStats == null) {
                    envStats = new LinkedHashMap<String, Integer>();
                    envStats.put("connections", Integer.valueOf(0));
                    envStats.put("withResources", Integer.valueOf(0));
                    envStats.put("zeroResources", Integer.valueOf(0));
                    envStats.put("unknownResources", Integer.valueOf(0));
                    byEnvironment.put(environment, envStats);
                }
                bump(envStats, "connections");
                bump(envStats, count == null ? "unknownResources"
                        : (count.longValue() > 0L ? "withResources" : "zeroResources"));
                Integer productSeen = byProductType.get(product);
                byProductType.put(product, Integer.valueOf(productSeen == null ? 1 : productSeen.intValue() + 1));

                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("connectionId", record.getConnectionId());
                row.put("name", record.getDisplayName());
                row.put("productType", record.getProductType());
                // 实例坐标是「这条连接属于哪个实例」的答案（非凭据字段，不过 applyTo）
                row.put("instanceId", record.getInstanceId());
                row.put("instanceName", record.getInstanceName());
                row.put("environment", record.getEnvironment());
                row.put("namespace", firstNonBlank(record.getNamespaceId(), record.getNamespaceName()));
                row.put("healthState", record.getHealthState());
                row.put("connectivityStatus", record.getConnectivityStatus());
                row.put("lastVerifiedAt", record.getLastVerifiedAt());
                row.put("reachable", reach);
                row.put("resourceCount", count);
                row.put("resourceStatus", status);
                /*
                 * 2.0.157：逐连接「元数据组成」七个组的存在位（只有布尔，不含任何值）——
                 * 回答「这条连接的元数据到底齐不齐」。口径与清册 Excel 的七组一致：
                 * 身份/配置坐标/环境来源/端点/健康验证/凭据态/资源反查。端点/凭据只报
                 * 「有没有」，值仍不出回包（census 原判例：行只含元数据，不过 applyTo）。
                 */
                Map<String, Boolean> groups = connectionMetadataGroups(record, count);
                int groupCount = 0;
                for (Boolean present : groups.values()) {
                    if (Boolean.TRUE.equals(present)) {
                        groupCount += 1;
                    }
                }
                row.put("metadataGroups", groups);
                row.put("metadataGroupCount", Integer.valueOf(groupCount));
                /*
                 * 2.0.158：最近一次扫描事实（读目录，不触达中间件）。fresh = 最近成功且
                 * 年龄 ≤ freshnessWindowSeconds；NEVER_SCANNED 不等于「刚扫过」。
                 */
                if (maySeeFreshness && !freshnessUnavailable) {
                    Map<String, Object> scan = scanFreshness.get(record.getConnectionId());
                    if (scan == null) {
                        scan = new LinkedHashMap<String, Object>();
                        scan.put("scanStatus", null);
                        scan.put("lastAttemptAt", null);
                        scan.put("lastSuccessAt", null);
                        scan.put("scanAgeSeconds", null);
                        scan.put("nextAttemptAfter", null);
                        scan.put("retryDueInSeconds", null);
                        scan.put("durationMillis", null);
                        scan.put("consecutiveFailures", null);
                        scan.put("errorCode", null);
                        scan.put("structureInspectedAt", null);
                        scan.put("structureAgeSeconds", null);
                        scan.put("neverScanned", Boolean.TRUE);
                        scan.put("fresh", Boolean.FALSE);
                        neverScannedScans += 1;
                    } else {
                        scan.put("neverScanned", Boolean.FALSE);
                        Object age = scan.get("scanAgeSeconds");
                        /*
                         * 2.0.167：PARTIAL 也是「数据已刷新」——扫描器把能读的读了，
                         * 只是部分子步骤失败；写入侧 only-SUCCESS 才更新 last_success_at，
                         * 若读取侧也要求 last_success_at 非空，权限受限/部分失败的源会
                         * 永远显示「旧」（实测生产 10 条 fail 中多数是 PARTIAL）。
                         * fresh 口径改为 SUCCESS 或 PARTIAL 且年龄 ≤ 窗口；status 仍如实回 PARTIAL，
                         * freshBasis 标明依据（SUCCESS/PARTIAL/RETRY），不把失败藏掉。
                         */
                        boolean partial = "PARTIAL".equals(scan.get("scanStatus"));
                        boolean hasSuccess = scan.get("lastSuccessAt") != null;
                        boolean fresh = (hasSuccess || partial)
                                && age instanceof Long
                                && ((Long) age).longValue() <= freshnessWindowSeconds;
                        scan.put("freshBasis", hasSuccess ? "SUCCESS"
                                : (partial ? "PARTIAL" : "RETRY"));
                        scan.put("fresh", Boolean.valueOf(fresh));
                        if (fresh) {
                            freshScans += 1;
                        } else {
                            staleScans += 1;
                        }
                        if ("PARTIAL".equals(scan.get("scanStatus"))) {
                            partialScans += 1;
                        } else if ("FAILED".equals(scan.get("scanStatus"))) {
                            failedScans += 1;
                        }
                        if ("FAILED".equals(scan.get("scanStatus"))
                                || "PARTIAL".equals(scan.get("scanStatus"))) {
                            failingScans += 1;
                        }
                        if (age instanceof Long
                                && (((Long) age).longValue() > oldestScanAgeSeconds)) {
                            oldestScanAgeSeconds = ((Long) age).longValue();
                        }
                        Object duration = scan.get("durationMillis");
                        if (duration instanceof Long
                                && ((Long) duration).longValue() > maxScanDurationMillis) {
                            maxScanDurationMillis = ((Long) duration).longValue();
                        }
                    }
                    row.put("scan", scan);
                }
                if (groupCount == 7) {
                    compositionFull += 1;
                } else {
                    compositionPartial += 1;
                }
                for (Map.Entry<String, Boolean> entry : groups.entrySet()) {
                    if (!Boolean.TRUE.equals(entry.getValue())) {
                        bump(compositionMissingByGroup, entry.getKey());
                    }
                }
                rows.add(row);
            }
            if (records.size() < 200) {
                break;
            }
        }

        Map<String, Object> summary = new LinkedHashMap<String, Object>();
        summary.put("totalConnections", Long.valueOf(total));
        summary.put("scanned", Integer.valueOf(scanned));
        summary.put("truncated", Boolean.valueOf(total > scanned));
        summary.put("maxConnections", Integer.valueOf(max));
        summary.put("resourceAccessible", Boolean.valueOf(maySeeResources));
        summary.put("withResources", Integer.valueOf(withResources));
        summary.put("zeroResources", Integer.valueOf(zeroResources));
        summary.put("unknownResources", Integer.valueOf(unknownResources));
        summary.put("resourceRows", Long.valueOf(resourceRows));
        summary.put("reachable", Integer.valueOf(reachable));
        summary.put("unreachable", Integer.valueOf(unreachable));
        summary.put("neverVerified", Integer.valueOf(neverVerified));
        summary.put("byEnvironment", byEnvironment);
        summary.put("byProductType", byProductType);
        summary.put("unknownByProduct", unknownByProduct);
        Map<String, Integer> byHealthState = new LinkedHashMap<String, Integer>();
        Map<String, Integer> byFreshness = new LinkedHashMap<String, Integer>();
        for (Map<String, Object> row : rows) {
            bump(byHealthState, String.valueOf(row.get("healthState")));
            Object scan = row.get("scan");
            String freshness = scan instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) scan).get("fresh"))
                    ? "FRESH" : "STALE";
            bump(byFreshness, freshness);
        }
        summary.put("byHealthState", byHealthState);
        summary.put("byFreshness", byFreshness);
        summary.put("summary", "连接清册摘要，topIssues/topStale 提供有限下钻入口");
        Map<String, Object> composition = new LinkedHashMap<String, Object>();
        composition.put("full7", Integer.valueOf(compositionFull));
        composition.put("partial", Integer.valueOf(compositionPartial));
        composition.put("missingByGroup", compositionMissingByGroup);
        composition.put("groups", Arrays.asList("identity", "coordinates", "environment",
                "endpoint", "health", "credential", "resource"));
        summary.put("composition", composition);
        if (maySeeFreshness && !freshnessUnavailable) {
            Map<String, Object> freshness = new LinkedHashMap<String, Object>();
            freshness.put("windowSeconds", Integer.valueOf(freshnessWindowSeconds));
            freshness.put("fresh", Integer.valueOf(freshScans));
            freshness.put("stale", Integer.valueOf(staleScans));
            freshness.put("neverScanned", Integer.valueOf(neverScannedScans));
            freshness.put("failing", Integer.valueOf(failingScans));
            freshness.put("partial", Integer.valueOf(partialScans));
            freshness.put("failed", Integer.valueOf(failedScans));
            freshness.put("oldestScanAgeSeconds", oldestScanAgeSeconds < 0L
                    ? null : Long.valueOf(oldestScanAgeSeconds));
            freshness.put("maxScanDurationMillis", maxScanDurationMillis < 0L
                    ? null : Long.valueOf(maxScanDurationMillis));
            summary.put("freshness", freshness);
        } else {
            Map<String, Object> freshness = new LinkedHashMap<String, Object>();
            freshness.put("available", Boolean.FALSE);
            freshness.put("note", maySeeFreshness
                    ? "扫描新鲜度查询不可用（缺快照代际或查询失败）——不可见 ≠ 从未扫描"
                    : "本 key 无 infra:resource-locator:view：扫描新鲜度不可见（不是「从未扫描」）");
            summary.put("freshness", freshness);
        }

        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("summary", summary);
        List<Map<String, Object>> staleRows = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> staleFullRows = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> issueRows = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            if (isCensusStale(row)) {
                staleRows.add(summaryRow(row));
                staleFullRows.add(row);
            }
            if (isCensusIssue(row)) {
                issueRows.add(summaryRow(row));
            }
        }
        java.util.Comparator<Map<String, Object>> issueOrder = java.util.Comparator.comparing(
                row -> String.valueOf(row.get("healthState")) + String.valueOf(row.get("resourceStatus")));
        staleRows.sort(issueOrder);
        issueRows.sort(issueOrder);
        if ("full".equalsIgnoreCase(detail)) {
            List<Map<String, Object>> outputRows = onlyStale ? staleFullRows : rows;
            payload.put("rows", outputRows.size() > max ? new ArrayList<Map<String, Object>>(outputRows.subList(0, max)) : outputRows);
            payload.put("zeroResourceConnectionIds", zeroResourceIds);
            payload.put("unknownResourceConnectionIds", unknownResourceIds);
        } else {
            payload.put("topIssues", issueRows.subList(0, Math.min(requestedLimit, issueRows.size())));
            payload.put("topStale", staleRows.subList(0, Math.min(requestedLimit, staleRows.size())));
            payload.put("zeroResourceConnectionIds",
                    zeroResourceIds.subList(0, Math.min(requestedLimit, zeroResourceIds.size())));
            payload.put("unknownResourceConnectionIds",
                    unknownResourceIds.subList(0, Math.min(requestedLimit, unknownResourceIds.size())));
            Map<String, Object> nextArgs = new LinkedHashMap<String, Object>();
            nextArgs.put("action", "census");
            nextArgs.put("detail", "full");
            nextArgs.put("limit", Integer.valueOf(Math.min(100, requestedLimit)));
            Map<String, Object> nextCall = new LinkedHashMap<String, Object>();
            nextCall.put("tool", McpToolRegistry.TOOL_CONNECTIONS);
            nextCall.put("arguments", nextArgs);
            nextCall.put("reason", "摘要已限制为异常与陈旧连接，按需下钻完整清册");
            payload.put("nextCall", nextCall);
        }
        payload.put("snapshotVersion", snapshotVersion);
        payload.put("note", maySeeResources
                ? "resourceCount=null 即 UNKNOWN（该源尚未入物化计数表），不是 0；"
                        + "reachable 仅在真实校验过时有值（verify 只对测试域连接开放），"
                        + "healthState 是目录健康，不代表连接可达；"
                        + "metadataGroups 只报七组元数据的存在位（identity/coordinates/environment/"
                        + "endpoint/health/credential/resource，不含任何值）；"
                        + "scan 为最近一次扫描事实（读目录、不触达中间件）：fresh=最近成功（或 PARTIAL，"
                        + "freshBasis 标明依据）且年龄 ≤ freshnessWindowSeconds；PARTIAL 仍计入 failing，"
                        + "neverScanned 与「刚扫过」是两件事"
                : "本 key 无 infra:resource-locator:view：resourceCount 全为 null（看不见 ≠ 没有）；"
                        + "连接与目录状态照常返回。reachable 语义同上；metadataGroups.resource 亦为 false");
        return payload;
    }

    private static boolean isCensusStale(Map<String, Object> row) {
        Object scan = row.get("scan");
        return row.get("lastVerifiedAt") == null
                || "UNREACHABLE".equals(String.valueOf(row.get("connectivityStatus")))
                || (scan instanceof Map && Boolean.FALSE.equals(((Map<?, ?>) scan).get("fresh")));
    }

    private static boolean isCensusIssue(Map<String, Object> row) {
        String health = String.valueOf(row.get("healthState"));
        String status = String.valueOf(row.get("resourceStatus"));
        return !"HEALTHY".equalsIgnoreCase(health) || "ZERO".equals(status) || "UNKNOWN".equals(status)
                || isCensusStale(row);
    }

    private static Map<String, Object> summaryRow(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (String key : Arrays.asList("connectionId", "name", "productType", "environment",
                "healthState", "connectivityStatus", "resourceCount", "resourceStatus", "lastVerifiedAt")) {
            Object value = row.get(key);
            if (value != null) {
                out.put(key, value);
            }
        }
        return out;
    }

    /** 计数累加（census 的 byEnvironment/分档汇总用；键必须已初始化）。 */
    private static void bump(Map<String, Integer> stats, String key) {
        Integer current = stats.get(key);
        stats.put(key, Integer.valueOf(current == null ? 1 : current.intValue() + 1));
    }

    /**
     * 逐连接元数据七组的存在位（2.0.157，census 用）——只有布尔，不含任何值。
     *
     * <p>口径与清册 Excel 一致：身份（id+产品+实例）/ 配置坐标（ns+group+dataId+format）/
     * 环境来源（env+provider+region 或实例名）/ 端点（摘要或 detailFields 非空）/ 健康
     * （healthState+connectivityStatus）/ 凭据态（secretState 非空）/ 资源反查（count 可得）。
     * 端点与凭据只报「有没有」：值仍不出回包（凭据口径裁剪的前提不因本方法变化）。</p>
     */
    private static Map<String, Boolean> connectionMetadataGroups(
            InfrastructureConnectionVO record, Long resourceCount) {
        Map<String, Boolean> groups = new LinkedHashMap<String, Boolean>();
        boolean identity = notBlank(record.getConnectionId()) && notBlank(record.getProductType())
                && (notBlank(record.getInstanceId()) || notBlank(record.getInstanceName()));
        boolean coordinates = (notBlank(record.getNamespaceId()) || notBlank(record.getNamespaceName()))
                && notBlank(record.getGroup()) && notBlank(record.getDataId())
                && notBlank(record.getConfigFormat());
        boolean environment = notBlank(record.getEnvironment()) && notBlank(record.getProviderType())
                && (notBlank(record.getRegionId()) || notBlank(record.getInstanceName()));
        boolean endpoint = notBlank(record.getEndpointSummary())
                || (record.getDetailFields() != null && !record.getDetailFields().isEmpty());
        boolean health = notBlank(record.getHealthState()) && notBlank(record.getConnectivityStatus());
        boolean credential = record.getSecretState() != null;
        groups.put("identity", Boolean.valueOf(identity));
        groups.put("coordinates", Boolean.valueOf(coordinates));
        groups.put("environment", Boolean.valueOf(environment));
        groups.put("endpoint", Boolean.valueOf(endpoint));
        groups.put("health", Boolean.valueOf(health));
        groups.put("credential", Boolean.valueOf(credential));
        groups.put("resource", Boolean.valueOf(resourceCount != null));
        return groups;
    }

    public static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    public static String firstNonBlank(String first, String second) {
        if (first != null && !first.trim().isEmpty()) {
            return first;
        }
        return second == null || second.trim().isEmpty() ? null : second;
    }

    /**
     * 可达性三态（related / census 共用，2026-11-25）：true/false 只在最近一次连通
     * 校验有结论时成立；从未校验=null（不是「不可达」）。语义锚点见 related 分支注释。
     */
    public static Boolean reachableOf(InfrastructureConnectionVO row) {
        if (row.getLastVerifiedAt() == null || row.getConnectivityStatus() == null) {
            return null;
        }
        String normalized = row.getConnectivityStatus().trim().toUpperCase(java.util.Locale.ROOT);
        if ("AVAILABLE".equals(normalized) || "REACHABLE".equals(normalized)) {
            return Boolean.TRUE;
        }
        if ("UNREACHABLE".equals(normalized) || "FAILED".equals(normalized)
                || "BLOCKED".equals(normalized)) {
            return Boolean.FALSE;
        }
        return null;
    }

    public Object connectionsListResult(McpPrincipal principal, Map<String, Object> args) {
        McpListCursor.Decoded cursor = McpListCursor.take(args, "infra_connections");
        // 2026-11-21 策略化：整份 policy（口径+allowlist+ns）下传信封——applyTo 在 policy
        // 上是唯一裁剪实现（档粗裁 ∩ allowlist 交集），出口不再散拼 scope+allowlist 两步。
        final McpCredentialPolicy credentialPolicy = principal.getCredentialPolicy();
        String argSortBy = str(args, "sortBy");
        if (argSortBy != null) {
            requireChoice("sortBy", argSortBy, SORT_BY_VALUES);
        }
        String argSortOrder = str(args, "sortOrder");
        if (argSortOrder != null) {
            requireChoice("sortOrder", argSortOrder, SORT_ORDER_VALUES);
        }
        int pageSize = integer(args, "pageSize", 20);
        int pageNum = integer(args, "pageNum", 1);
        String[] sort = alignSortContext(cursor, argSortBy, argSortOrder);
        String sortBy = sort[0];
        String sortOrder = sort[1];
        if (cursor != null && cursor.pageSize != pageSize) {
            throw McpException.invalidParams("续页 pageSize 必须与首页一致（游标内=" + cursor.pageSize
                    + "，本次=" + pageSize + "）：改窗口会让页码算术失去意义，请翻完本轮或从头翻");
        }
        InfrastructureConnectionQuery query = connectionQuery(args);
        // per-key ns 作用域（2026-11-21）：policy 圈了 namespaces 时下推进 query——
        // 下推不后滤（S2 判例）：后滤会让 total（服务端计数）保持未过滤口径而谎报命中数。
        applyConnectionNamespaceScope(principal, query);
        query.setSortBy(sortBy);
        // page 模式首页保持旧口径：sortOrder 只透传调用方原值（缺省 null=服务端默认序），
        // 「生效 asc」只是游标编码的占位语义，不得下推成查询参数——默认序不变有测试钉住
        // （resourcesSearchDefaultOrderUntouchedWhenSortAbsent）。key 模式与续页才推生效值。
        query.setSortOrder(sortBy == null && cursor == null ? argSortOrder : sortOrder);
        final InfrastructureConnectionListVO[] lastVo = new InfrastructureConnectionListVO[1];
        final String effectiveSortBy = sortBy;
        McpListCursor.PageSource<InfrastructureConnectionVO> source =
                new McpListCursor.PageSource<InfrastructureConnectionVO>() {
                    @Override
                    public List<InfrastructureConnectionVO> fetch(int page) {
                        query.setPageNum(page);
                        lastVo[0] = services.connectionService.list(query);
                        return lastVo[0] == null ? null : lastVo[0].getRecords();
                    }
                };
        McpListCursor.ValueOf<InfrastructureConnectionVO> valueOf =
                new McpListCursor.ValueOf<InfrastructureConnectionVO>() {
                    @Override
                    public String value(InfrastructureConnectionVO row) {
                        return connectionSortValue(row, effectiveSortBy);
                    }
                };
        McpListCursor.KeyOf<InfrastructureConnectionVO> keyOf =
                new McpListCursor.KeyOf<InfrastructureConnectionVO>() {
                    @Override
                    public String key(InfrastructureConnectionVO row) {
                        // connectionId 而非 displayName：displayName 不唯一（qa/uat/prod
                        // 同名连接存在，见 orderByOf 的 2.0.50 注释），稳定键必须唯一
                        return row.getConnectionId();
                    }
                };
        if (sortBy == null) {
            return pageModeResult("infra_connections", cursor, source, keyOf, sortOrder, pageNum, pageSize,
                    new TotalSupplier() {
                        @Override
                        public long total() {
                            return lastVo[0] == null ? 0L : lastVo[0].getTotal();
                        }
                    },
                    new EnvelopeSupplier<InfrastructureConnectionVO>() {
                        @Override
                        public Object envelope(List<InfrastructureConnectionVO> records, String nextCursor) {
                            return connectionEnvelope(lastVo[0], records, nextCursor,
                                    credentialPolicy, "infra_connections", "list");
                        }
                    });
        }
        return keyModeResult("infra_connections", cursor, source, valueOf, keyOf, sortBy, sortOrder,
                pageNum, pageSize, connectionSortNumeric(sortBy),
                new EnvelopeSupplier<InfrastructureConnectionVO>() {
                    @Override
                    public Object envelope(List<InfrastructureConnectionVO> records, String nextCursor) {
                        return connectionEnvelope(lastVo[0], records, nextCursor,
                                credentialPolicy, "infra_connections", "list");
                    }
                });
    }

    /**
     * infra_connections.get 的取数与装配（2026-11-20）。
     *
     * <p>取数走资源面 {@code McpResourceReader#connection} 同款「先搜后精确匹配」：
     * {@code InfrastructureConnectionService} 没有按 id 取单条的方法，keyword 检索
     * {@link McpResourceReader#LOOKUP_PAGE_SIZE} 条候选再逐行比对 connectionId——
     * 命中不了就报不存在，绝不猜（猜错会把 A 连接的详情当 B 返回，比 404 严重得多）。
     *
     * <p>行必须过 {@link McpCredentialScope#applyTo}（与 connectionEnvelope 同款裁剪，
     * 这是生产红线：单查绕过口径 = list 之外的后门），回包回显 credentialScope——
     * 受限档行内 endpointSummary/principalSummary 的 null 是「本 key 无权看」，
     * 不是「该连接没有」，不回显口径调用方无从分辨这两个事实。
     */
    /**
     * 按 connectionId 取单行（get / related 共用）：keyword 检索一页再逐行比对。
     *
     * <p>per-key ns 作用域**下推**（S2 判例）：单查缺这一步时，圈了 ns 的 key 按
     * connectionId 仍可单查圈外连接——get/related 就成了 list 口径的旁路（P0）。</p>
     */
    public InfrastructureConnectionListVO findConnectionPage(
            McpPrincipal principal, String connectionId) {
        /*
         * 2026-11-27：按 id 打开连接走 uk(catalog_origin, connection_id) 单行点查（<50ms 量级）。
         * 两条老路都被实测判死：关键词模糊匹配对 70 字符哈希恒 0 命中（BM25 不切词元）；
         * 「扫 1000 行/页精确比对」单次 2.1s（列表装配带 count/facets/resourceCounts）。
         * 点查 miss 时仍退回关键词路径——按名字找连接是既有合法用法。
         */
        InfrastructureConnectionVO direct = services.connectionService.findById(connectionId);
        if (direct != null) {
            // P0 防旁路：点查命中后必须按调用方 namespace/environment 策略校验可见性，
            // 越权一律返回与「不存在」完全相同的报文（零存在性侧信道）。
            if (!principal.getCredentialPolicy().connectionVisible(direct)) {
                throw McpException.invalidParams("connectionId=\"" + connectionId
                        + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                        + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
            }
            java.util.List<InfrastructureConnectionVO> single =
                    new java.util.ArrayList<InfrastructureConnectionVO>();
            single.add(direct);
            return new InfrastructureConnectionListVO(single, null,
                    java.util.Collections.<String>emptyList(), null, true,
                    direct.getSnapshotVersion(), null, null,
                    java.util.Collections.<io.github.dengmeiluan.infra.vo
                            .InfrastructureConnectionSourceStatusVO>emptyList());
        }
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setKeyword(connectionId);
        query.setPageNum(1);
        query.setPageSize(200);
        applyConnectionNamespaceScope(principal, query);
        InfrastructureConnectionListVO page = services.connectionService.list(query);
        if (page != null && page.getRecords() != null) {
            McpCredentialPolicy policy = principal.getCredentialPolicy();
            for (InfrastructureConnectionVO record : page.getRecords()) {
                if (!connectionId.equals(record.getConnectionId())) {
                    continue;
                }
                // list(query) 已通过 applyConnectionNamespaceScope 下推命名空间与环境；
                // 若返回行携带明确 namespace / environment，再做纵深防御复核。
                if (record.getNamespace() != null
                        && !policy.namespaceAllowed(record.getNamespace().trim())) {
                    continue;
                }
                if (record.getEnvironment() != null
                        && !policy.environmentAllowed(record.getEnvironment())) {
                    continue;
                }
                return page;
            }
        }
        throw McpException.invalidParams("connectionId=\"" + connectionId
                + "\" 不存在（已下线、尚未发现，或 connectionId 拼写有误）；"
                + "可先用 infra_connections.list 按 keyword 检索拿到正确的 connectionId");
    }

    public InfrastructureConnectionVO findConnectionRow(McpPrincipal principal, String connectionId) {
        InfrastructureConnectionListVO page = findConnectionPage(principal, connectionId);
        for (InfrastructureConnectionVO record : page.getRecords()) {
            if (connectionId.equals(record.getConnectionId())) {
                return record;
            }
        }
        throw McpException.invalidParams("connectionId 不存在");
    }

    public Map<String, Object> connectionGetResult(McpPrincipal principal, String connectionId) {
        InfrastructureConnectionVO matched = findConnectionRow(principal, connectionId);
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        // 2026-11-22 波11 R192：applyTo 带当前调用上下文（本分支字面量 get）——
        // scopeOverride 的 match 带 tool/action 键时只在等值上下文命中（如
        // {match:{tool:"infra_connections",action:"get"}, fieldAllowlist:[url]} 只收窄
        // 单查这一次出参，同一行在 list/refresh 走基线口径）。
        result.put("connection", policy.applyTo(matched, "infra_connections", "get"));
        result.put("credentialScope", policy.getCredentialScope().wireName());
        return result;
    }

    /**
     * refresh 结果按调用方口径裁剪（2026-11-20）：list/refresh 同源同裁——VO 是 @Value
     * 不可变，这里用同构构造重建（records 换裁剪副本，其余字段原样搬运）。
     * 结果为 null（未装配/替身）时原样返回 null，保持旧「数据面缺席」语义。
     * 2026-11-21 策略化：裁剪走 {@link McpCredentialPolicy#applyTo}（档 ∩ allowlist，
     * 与 list 同一实现）；「无裁剪力」短路从「full 档」放宽为「full 档且无 allowlist」
     * ——full+allowlist 的 key 在 list 侧行内被交集收窄，refresh 若短路就是绕过口径的后门。
     * 2026-11-21 波9 W-J1 补刀：短路再补「且无 scopeOverrides」（与 {@link #restrictedConfigScope}
     * 同一判定面）——full+无基线 allowlist+启用 override 的 key，list/get 按 override 收窄行，
     * refresh 短路却回未收窄全量行，同一把 key 两条路两个口径。
     */
    public static InfrastructureConnectionListVO trimmedRefreshResult(
            McpPrincipal principal, InfrastructureConnectionListVO refreshed,
            String tool, String action) {
        if (refreshed == null) {
            return refreshed;
        }
        McpCredentialPolicy policy = principal.getCredentialPolicy();
        if (policy.getCredentialScope() == McpCredentialScope.FULL
                && policy.getFieldAllowlist() == null
                && policy.getScopeOverrideCount() == 0) {
            return refreshed;
        }
        List<InfrastructureConnectionVO> trimmed = new ArrayList<InfrastructureConnectionVO>();
        for (InfrastructureConnectionVO row : refreshed.getRecords()) {
            // 2026-11-22 波11 R192：上下文透传到最终 applyTo（复用通道的信封逐行裁剪），
            // refresh 分支的 tool/action 由调用点字面量传入——带 tool/action 键的
            // override 在本通道同样按等值上下文命中，不因复用而丢上下文。
            trimmed.add(policy.applyTo(row, tool, action));
        }
        return new InfrastructureConnectionListVO(trimmed, refreshed.getOptions(),
                refreshed.getWarnings(), refreshed.getCacheExpiresAt(), refreshed.isFromCache(),
                refreshed.getSnapshotVersion(), refreshed.getLastAttemptAt(),
                refreshed.getLastSuccessfulRefreshAt(), refreshed.getSourceStatuses(),
                refreshed.getTotal(), refreshed.getFacets(), refreshed.getScopeSummary());
    }

    /** 资源检索的同款装配（与 connectionsListResult 对称，差异只在取数面与信封形状）。 */

    /** 便捷查找可见 Redis 连接并探活：唯一命中即探活，多条命中返回安全候选列表（不含凭据）。 */
    public Object probeRedisByLookup(McpPrincipal principal, String key,
                                      String environment, String keyword) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        query.setProductTypes(Collections.singletonList("REDIS"));
        if (environment != null && !environment.trim().isEmpty()) {
            query.setEnvironments(Collections.singletonList(environment.trim()));
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            query.setKeyword(keyword.trim());
        }
        query.setPageNum(1);
        query.setPageSize(20);
        applyConnectionNamespaceScope(principal, query);
        InfrastructureConnectionListVO listVo = services.connectionService.list(query);
        List<InfrastructureConnectionVO> visible = new ArrayList<InfrastructureConnectionVO>();
        if (listVo != null && listVo.getRecords() != null) {
            for (InfrastructureConnectionVO row : listVo.getRecords()) {
                if (row == null) {
                    continue;
                }
                if (!principal.getCredentialPolicy().connectionVisible(row)) {
                    continue;
                }
                if (row.getProductType() != null
                        && !"REDIS".equalsIgnoreCase(row.getProductType().trim())) {
                    continue;
                }
                visible.add(row);
            }
        }
        if (visible.isEmpty()) {
            throw McpException.invalidParams(
                    "未找到匹配的可见 Redis 连接（environment=" + environment + ", keyword=" + keyword
                            + "）；请显式传入 connectionId 或调整筛选条件");
        }
        if (visible.size() == 1) {
            return services.redisKeyProbeService.probe(visible.get(0).getConnectionId(), key).toVO();
        }
        List<Map<String, Object>> candidates = new ArrayList<Map<String, Object>>(visible.size());
        for (InfrastructureConnectionVO row : visible) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("connectionId", row.getConnectionId());
            item.put("displayName", row.getDisplayName());
            item.put("environment", row.getEnvironment());
            item.put("productType", row.getProductType());
            item.put("namespace", row.getNamespace());
            candidates.add(item);
        }
        Map<String, Object> ambiguous = new LinkedHashMap<String, Object>();
        ambiguous.put("outcome", "AMBIGUOUS_CONNECTION");
        ambiguous.put("key", key);
        ambiguous.put("candidateCount", Integer.valueOf(candidates.size()));
        ambiguous.put("candidates", candidates);
        ambiguous.put("message", "匹配到 " + candidates.size()
                + " 条可见 Redis 连接，请指定 connectionId 或补充 environment/keyword 缩小范围");
        return ambiguous;
    }

    /** DBX 导出全链：ProductionExportGuard.enabled + CIDR 白名单 + 可选 RSA 混合加密 + 审计落账。 */
    public Object invokeDbxConfig(McpPrincipal principal, String tool, String action,
                                   Map<String, Object> args) {
        InfrastructureConnectionQuery query = new InfrastructureConnectionQuery();
        applyConnectionNamespaceScope(principal, query);
        query.setPageSize(200);
        List<InfrastructureConnectionVO> all = new ArrayList<InfrastructureConnectionVO>();
        long total = 0;
        for (int page = 1; page <= 25; page++) {
            query.setPageNum(page);
            InfrastructureConnectionListVO voPage = services.connectionService.list(query);
            if (voPage == null || voPage.getRecords() == null || voPage.getRecords().isEmpty()) {
                break;
            }
            for (InfrastructureConnectionVO row : voPage.getRecords()) {
                all.add(principal.getCredentialPolicy().applyTo(row, tool, action));
            }
            total = Math.max(total, voPage.getTotal());
            if (all.size() >= total) {
                break;
            }
        }
        List<InfrastructureConnectionVO> testOnly = new ArrayList<InfrastructureConnectionVO>();
        int omittedProduction = 0;
        for (InfrastructureConnectionVO row : all) {
            if (io.github.dengmeiluan.infra.core.EnvironmentDomains.isTestEnvironment(row.getEnvironment())) {
                testOnly.add(row);
            } else {
                omittedProduction++;
            }
        }
        String exportToken = str(args, "exportToken");
        String encryptForKeyId = str(args, "encryptForKeyId");
        boolean hasExportToken = exportToken != null && !exportToken.trim().isEmpty();
        boolean hasEncryptKey = encryptForKeyId != null && !encryptForKeyId.trim().isEmpty();
        io.github.dengmeiluan.infra.export.ProductionExportProperties effectiveProps =
                services.productionExportGuard != null ? services.productionExportGuard.getProperties() : services.productionExportProperties;
        boolean trustForwarded = effectiveProps != null && effectiveProps.isTrustForwardedFor();
        McpCallContext callContext = McpCallContext.current();
        String clientIp = callContext == null ? null : callContext.effectiveClientIp(trustForwarded);

        boolean superAdmin = principal.hasPermission(
                io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION);
        boolean contractRequested = effectiveProps != null && effectiveProps.isAllowMcpProductionExport();
        boolean allowProduction = omittedProduction == 0;
        String denyReason = null;

        if (!allowProduction) {
            boolean attemptedProduction = hasExportToken || (superAdmin && contractRequested);
            if (!superAdmin) {
                if (hasExportToken) {
                    denyReason = "PERMISSION_DENIED";
                }
            } else if (attemptedProduction) {
                if (services.productionExportGuard == null
                        || services.productionExportGuard.getProperties() == null
                        || !services.productionExportGuard.getProperties().isEnabled()) {
                    denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_DISABLED;
                } else {
                    boolean hasClientIp = clientIp != null && !clientIp.isEmpty();
                    boolean httpTransport = callContext != null && callContext.getHttp() != null;
                    boolean ipOk = httpTransport
                            ? (hasClientIp && services.productionExportGuard.ipAllowed(clientIp))
                            : (!hasClientIp || services.productionExportGuard.ipAllowed(clientIp));
                    if (!ipOk) {
                        denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_IP_NOT_ALLOWED;
                    } else {
                        boolean ticketAccepted = hasExportToken
                                && services.exportAuthorizationService != null
                                && services.exportAuthorizationService.consumeMachineTicket(exportToken.trim());
                        boolean contractAccepted = contractRequested && hasClientIp && ipOk;
                        if (ticketAccepted || contractAccepted) {
                            allowProduction = true;
                        } else if (contractRequested && !hasClientIp) {
                            denyReason = io.github.dengmeiluan.infra.export.ProductionExportGuard.REASON_IP_NOT_ALLOWED;
                        } else if (hasExportToken) {
                            denyReason = "EXPORT_TICKET_INVALID";
                        }
                    }
                }
            }
            if (!allowProduction && denyReason != null) {
                auditMcpDbxProductionExport(principal, clientIp, false, denyReason,
                        hasEncryptKey ? encryptForKeyId.trim() : null, 0);
            }
        }

        List<InfrastructureConnectionVO> exportRows = allowProduction ? all : testOnly;
        String note = null;
        if (!allowProduction) {
            String baseNote = "本次导出仅含测试域连接：另有 " + omittedProduction
                    + " 条生产/未标环境连接未导出。需要生产坐标：需开启 production-export.enabled 且命中 IP 白名单，"
                    + "由超级管理员签发一次性导出令牌（audience=mcp，120s）作为 exportToken 传入，或开启 allow-mcp-production-export"
                    + " 并授予 " + io.github.dengmeiluan.infra.export.ProductionExportProperties.PERMISSION + "。";
            note = denyReason == null ? baseNote : baseNote + "（拒绝原因=" + denyReason + "）";
        }
        Map<String, Object> payload = io.github.dengmeiluan.infra.export.DbxExportPayloads.payload(
                InfrastructureDbxConfigExporter.export(exportRows, null),
                allowProduction ? "all" : "non-production",
                allowProduction ? 0 : omittedProduction, note);

        if (hasEncryptKey) {
            String keyId = encryptForKeyId.trim();
            if (services.productionExportGuard == null) {
                auditMcpDbxProductionExport(principal, clientIp, false, "EXPORT_GUARD_UNAVAILABLE", keyId, 0);
                throw McpException.forbidden(
                        "生产导出加密守卫未装配（encryptForKeyId 不可用），按 fail-closed 拒绝返回明文");
            }
            byte[] jsonBytes;
            try {
                jsonBytes = services.objectMapper.writeValueAsBytes(payload);
            } catch (Exception ex) {
                throw McpException.internal("DBX 导出载荷序列化失败");
            }
            try {
                Map<String, Object> envelope = services.productionExportGuard.encryptForPartner(keyId, jsonBytes);
                if (omittedProduction > 0 && allowProduction) {
                    auditMcpDbxProductionExport(principal, clientIp, true, null, keyId, exportRows.size());
                }
                return envelope;
            } catch (io.github.dengmeiluan.infra.export.ProductionExportGuard.PartnerKeyNotFoundException ex) {
                auditMcpDbxProductionExport(principal, clientIp, false, "PARTNER_KEY_NOT_FOUND", keyId, 0);
                throw McpException.invalidParams("PARTNER_KEY_NOT_FOUND: " + ex.getMessage());
            }
        }

        if (omittedProduction > 0 && allowProduction) {
            auditMcpDbxProductionExport(principal, clientIp, true, null, null, exportRows.size());
        }
        return payload;
    }

    private void auditMcpDbxProductionExport(McpPrincipal principal, String clientIp, boolean success,
                                             String errorCode, String keyId, int rowCount) {
        if (services.auditLogger == null) {
            return;
        }
        try {
            StringBuilder resource = new StringBuilder();
            resource.append("encrypted=").append(keyId != null);
            if (keyId != null) {
                resource.append(",keyId=").append(keyId);
            }
            if (clientIp != null && !clientIp.isEmpty()) {
                resource.append(",ip=").append(clientIp);
            }
            resource.append(",rows=").append(rowCount);
            services.auditLogger.audit(io.github.dengmeiluan.infra.spi.InfraAuditEvent.builder()
                    .module("infrastructure-mcp")
                    .action("DBX_PRODUCTION_EXPORT")
                    .username(principal == null ? "anonymous" : principal.getName())
                    .method("MCP")
                    .url("/mcp#infra_connections.dbx-config")
                    .success(success)
                    .errorMsg(errorCode)
                    .resource(resource.toString())
                    .build());
        } catch (RuntimeException ignored) {
            // 审计失败不改变业务结果
        }
    }

}

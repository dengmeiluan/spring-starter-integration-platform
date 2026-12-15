package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionResourceCountService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接×资源清册（{@code infra_connections.census}，2026-11-25）。
 *
 * <p>这条动作是「逐连接核对资源是否正常生成」的可复现入口。三态必须分开：
 * GENERATED / ZERO / UNKNOWN（无资源读权 / 未入物化表 / 计数服务未装配）——
 * 把 UNKNOWN 折成 0 会让清册谎报「这条连接没有资源」。</p>
 */
class McpConnectionCensusActionTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
    private final InfrastructureConnectionResourceCountService counts =
            mock(InfrastructureConnectionResourceCountService.class);

    private McpToolInvoker invoker() {
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        invoker.setResourceCountService(counts);
        return invoker;
    }

    private void stubRows(InfrastructureConnectionVO... rows) {
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(rows), null, Collections.<String>emptyList(), null, true));
    }

    private static InfrastructureConnectionVO row(String id, String env, String product,
                                                  String connectivity, Instant verifiedAt) {
        return InfrastructureConnectionVO.builder()
                .connectionId(id)
                .displayName("conn-" + id)
                .instanceId("inst-" + id)
                .instanceName("instance-" + id)
                .environment(env)
                .productType(product)
                .namespaceId("ns-" + env)
                .healthState("HEALTHY")
                .connectivityStatus(connectivity)
                .lastVerifiedAt(verifiedAt)
                .build();
    }

    @Test
    void keyWithoutResourceViewGetsUnknownNotZero() {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null),
                row("c2", "qa", "MYSQL", "NOT_VERIFIED", null));

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker()
                .invoke(principal("infra:connection:view"), "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        assertEquals(Boolean.FALSE, summary.get("resourceAccessible"));
        assertEquals(2, summary.get("unknownResources"));
        assertEquals(0, summary.get("zeroResources"));
        assertTrue(String.valueOf(payload.get("note")).contains("看不见"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        assertNull(rows.get(0).get("resourceCount"), "看不见 ≠ 0：不能兜 0");
        assertEquals("UNKNOWN", rows.get(0).get("resourceStatus"));
        assertEquals("instance-c1", rows.get(0).get("instanceName"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> unknownByProduct = (Map<String, Integer>) summary.get("unknownByProduct");
        assertEquals(2, unknownByProduct.get("MYSQL"));
        verify(counts, never()).countsByConnectionId(anyString(), anyCollection(), eq(true));
    }

    @Test
    void countsReachabilityAndAggregatesAreReportedPerRow() {
        Instant verifiedAt = Instant.parse("2026-11-25T09:00:00Z");
        stubRows(row("c1", "qa", "MYSQL", "AVAILABLE", verifiedAt),
                row("c2", "qa", "MYSQL", "NOT_VERIFIED", null),
                row("c3", "uat", "REDIS", "NOT_VERIFIED", null));
        Map<String, Long> countsById = new HashMap<String, Long>();
        countsById.put("c1", 5L);
        countsById.put("c2", 0L);
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true))).thenReturn(countsById);

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker()
                .invoke(principal("infra:connection:view", "infra:resource-locator:view"),
                        "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        assertEquals(Boolean.TRUE, summary.get("resourceAccessible"));
        assertEquals(1, summary.get("withResources"));
        assertEquals(1, summary.get("zeroResources"));
        assertEquals(1, summary.get("unknownResources"));
        assertEquals(5L, summary.get("resourceRows"));
        assertEquals(1, summary.get("reachable"));
        assertEquals(2, summary.get("neverVerified"));
        assertEquals(0, summary.get("unreachable"));
        // 3 行全部扫完（scanned 每行递增，不是按页）
        assertEquals(3, summary.get("scanned"));
        assertEquals(Boolean.FALSE, summary.get("truncated"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        assertEquals(3, rows.size());
        assertEquals("GENERATED", rows.get(0).get("resourceStatus"));
        assertEquals(5L, rows.get(0).get("resourceCount"));
        assertEquals(Boolean.TRUE, rows.get(0).get("reachable"));
        assertEquals("ZERO", rows.get(1).get("resourceStatus"));
        assertEquals("UNKNOWN", rows.get(2).get("resourceStatus"));
        assertNull(rows.get(1).get("reachable"), "从未校验 = null，不是 false");
        assertEquals("instance-c1", rows.get(0).get("instanceName"));
        assertEquals("inst-c2", rows.get(1).get("instanceId"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> unknownByProduct = (Map<String, Integer>) summary.get("unknownByProduct");
        assertEquals(1, unknownByProduct.get("REDIS"), "未入表按产品聚合，实际=" + unknownByProduct);
        assertNull(unknownByProduct.get("MYSQL"), "已入表的连接不得计入 unknownByProduct");

        @SuppressWarnings("unchecked")
        Map<String, Map<String, Integer>> byEnv =
                (Map<String, Map<String, Integer>>) summary.get("byEnvironment");
        assertEquals(2, byEnv.get("qa").get("connections"));
        assertEquals(1, byEnv.get("qa").get("withResources"));
        assertEquals(1, byEnv.get("qa").get("zeroResources"));
        assertEquals(0, byEnv.get("qa").get("unknownResources"));
        assertEquals(1, byEnv.get("uat").get("connections"));
        assertEquals(1, byEnv.get("uat").get("unknownResources"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> byProduct = (Map<String, Integer>) summary.get("byProductType");
        assertEquals(2, byProduct.get("MYSQL"));

        @SuppressWarnings("unchecked")
        List<String> zeroIds = (List<String>) payload.get("zeroResourceConnectionIds");
        assertEquals(Collections.singletonList("c2"), zeroIds);
        @SuppressWarnings("unchecked")
        List<String> unknownIds = (List<String>) payload.get("unknownResourceConnectionIds");
        assertEquals(Collections.singletonList("c3"), unknownIds);
    }

    @Test
    void maxConnectionsCapsRowsAndMarksTruncated() {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null),
                row("c2", "qa", "MYSQL", "NOT_VERIFIED", null),
                row("c3", "qa", "MYSQL", "NOT_VERIFIED", null));

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker()
                .invoke(principal("infra:connection:view"), "infra_connections", "census",
                        args("maxConnections", 2));

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        assertEquals(2, summary.get("scanned"));
        assertEquals(Boolean.TRUE, summary.get("truncated"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        assertEquals(2, rows.size());
    }

    @Test
    void unassembledCountServiceIsUnknownNotZero() {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null));
        McpToolInvoker withoutCounts = new McpToolInvoker(platform, connections, resources);

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) withoutCounts
                .invoke(principal("infra:connection:view", "infra:resource-locator:view"),
                        "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        assertEquals(Boolean.FALSE, summary.get("resourceAccessible"));
        assertEquals(1, summary.get("unknownResources"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        assertNull(rows.get(0).get("resourceCount"));
    }

    /**
     * 2.0.158：行内 scan 给最近一次扫描事实 + summary.freshness 计数。
     *
     * <p>口径：有状态且最近成功、年龄 ≤ 窗口 = fresh；无状态行 = neverScanned（不是刚扫过）；
     * 计数与清册其余字段并存。窗口默认 1800s，60s 前扫过 → fresh。</p>
     */
    @Test
    void censusExposesScanFreshnessAndFreshWindow() {
        stubRows(row("c1", "qa", "MYSQL", "AVAILABLE", Instant.parse("2026-11-25T09:00:00Z")),
                row("c2", "qa", "MYSQL", "NOT_VERIFIED", null));
        Map<String, Long> countsById = new HashMap<String, Long>();
        countsById.put("c1", 5L);
        countsById.put("c2", 0L);
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true))).thenReturn(countsById);
        io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService freshness =
                mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService.class);
        Map<String, Object> freshRow = new HashMap<String, Object>();
        freshRow.put("scanStatus", "SUCCESS");
        freshRow.put("lastSuccessAt", Instant.now().minusSeconds(60));
        freshRow.put("scanAgeSeconds", Long.valueOf(60L));
        freshRow.put("durationMillis", Long.valueOf(900L));
        Map<String, Map<String, Object>> byId = new HashMap<String, Map<String, Object>>();
        byId.put("c1", freshRow);
        when(freshness.freshnessByConnectionId(any(), anyCollection(), eq(true))).thenReturn(byId);
        McpToolInvoker invoker = invoker();
        invoker.setScanFreshnessService(freshness);

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view", "infra:resource-locator:view"),
                "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        @SuppressWarnings("unchecked")
        Map<String, Object> scan1 = (Map<String, Object>) rows.get(0).get("scan");
        assertEquals(Boolean.TRUE, scan1.get("fresh"));
        assertEquals(Boolean.FALSE, scan1.get("neverScanned"));
        assertEquals("SUCCESS", scan1.get("scanStatus"));
        @SuppressWarnings("unchecked")
        Map<String, Object> scan2 = (Map<String, Object>) rows.get(1).get("scan");
        assertEquals(Boolean.TRUE, scan2.get("neverScanned"), "无状态行 = 从未扫描");
        assertEquals(Boolean.FALSE, scan2.get("fresh"));

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> freshnessSummary = (Map<String, Object>) summary.get("freshness");
        assertEquals(1800, freshnessSummary.get("windowSeconds"));
        assertEquals(1, freshnessSummary.get("fresh"));
        assertEquals(0, freshnessSummary.get("stale"));
        assertEquals(1, freshnessSummary.get("neverScanned"));
        assertEquals(0, freshnessSummary.get("failing"));
        assertEquals(60L, freshnessSummary.get("oldestScanAgeSeconds"));
    }

    /**
     * 2.0.167：PARTIAL 也算「数据已刷新」——写入侧只有 SUCCESS 更新 last_success_at，
     * 读取侧若也要求它非空，权限受限/部分失败的源会永远显示旧。status 仍如实回 PARTIAL。
     */
    @Test
    void partialScanCountsAsFreshButStaysVisibleAsPartial() {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null));
        Map<String, Long> countsById = new HashMap<String, Long>();
        countsById.put("c1", 0L);
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true))).thenReturn(countsById);
        io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService freshness =
                mock(io.github.dengmeiluan.infra.core.InfrastructureConnectionScanFreshnessService.class);
        Map<String, Object> partialRow = new HashMap<String, Object>();
        partialRow.put("scanStatus", "PARTIAL");
        partialRow.put("lastSuccessAt", null);
        partialRow.put("scanAgeSeconds", Long.valueOf(60L));
        Map<String, Map<String, Object>> byId = new HashMap<String, Map<String, Object>>();
        byId.put("c1", partialRow);
        when(freshness.freshnessByConnectionId(any(), anyCollection(), eq(true))).thenReturn(byId);
        McpToolInvoker invoker = invoker();
        invoker.setScanFreshnessService(freshness);

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view", "infra:resource-locator:view"),
                "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        @SuppressWarnings("unchecked")
        Map<String, Object> scan = (Map<String, Object>) rows.get(0).get("scan");
        assertEquals(Boolean.TRUE, scan.get("fresh"));
        assertEquals("PARTIAL", scan.get("freshBasis"));
        assertEquals("PARTIAL", scan.get("scanStatus"), "失败面仍如实可见");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> freshnessSummary = (Map<String, Object>) summary.get("freshness");
        assertEquals(1, freshnessSummary.get("fresh"));
        assertEquals(1, freshnessSummary.get("failing"), "PARTIAL 仍计入 failing，不被新鲜掩盖");
        assertEquals(1, freshnessSummary.get("partial"), "PARTIAL 单列计数");
        assertEquals(0, freshnessSummary.get("failed"));
        assertEquals(0, freshnessSummary.get("stale"));
    }

    /**
     * 2.0.170：15s 短缓存——扫描并发期重复 census 容易超 2s；
     * 同 key/作用域/参数的重复调用命中缓存并如实回显 cache 元信息。
     */
    @Test
    void repeatedCensusHitsShortLivedCache() {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null));
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true)))
                .thenReturn(Collections.<String, Long>emptyMap());
        McpToolInvoker invoker = invoker();

        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view", "infra:resource-locator:view"),
                "infra_connections", "census", args());
        @SuppressWarnings("unchecked")
        Map<String, Object> second = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view", "infra:resource-locator:view"),
                "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        Map<String, Object> firstMeta = (Map<String, Object>) first.get("cache");
        assertEquals(Boolean.FALSE, firstMeta.get("hit"));
        @SuppressWarnings("unchecked")
        Map<String, Object> secondMeta = (Map<String, Object>) second.get("cache");
        assertEquals(Boolean.TRUE, secondMeta.get("hit"), "15s 内重复调用应命中");
        assertTrue(((Long) secondMeta.get("ageMs")).longValue() >= 0L);
        assertEquals(15L, secondMeta.get("ttlSeconds"));

        // 参数不同 → 不同缓存桶，必须真算
        @SuppressWarnings("unchecked")
        Map<String, Object> other = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view", "infra:resource-locator:view"),
                "infra_connections", "census", args("maxConnections", 3));
        @SuppressWarnings("unchecked")
        Map<String, Object> otherMeta = (Map<String, Object>) other.get("cache");
        assertEquals(Boolean.FALSE, otherMeta.get("hit"));
    }

    /**
     * 2.0.176：过期旧值先毫秒返回（cache.stale=true），后台补新——
     * 扫描全量重写窗口内 census 不得再被拖过 2s。
     */
    @Test
    void expiredCacheServesStaleWhileRefreshing() throws Exception {
        stubRows(row("c1", "qa", "MYSQL", "NOT_VERIFIED", null));
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true)))
                .thenReturn(Collections.<String, Long>emptyMap());
        McpToolInvoker invoker = invoker();
        long oldTtl = McpToolInvoker.censusCacheTtlMs;
        long oldStale = McpToolInvoker.censusCacheStaleMs;
        McpToolInvoker.censusCacheTtlMs = 0L;
        McpToolInvoker.censusCacheStaleMs = 60_000L;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> first = (Map<String, Object>) invoker.invoke(
                    principal("infra:connection:view", "infra:resource-locator:view"),
                    "infra_connections", "census", args());
            @SuppressWarnings("unchecked")
            Map<String, Object> second = (Map<String, Object>) invoker.invoke(
                    principal("infra:connection:view", "infra:resource-locator:view"),
                    "infra_connections", "census", args());
            @SuppressWarnings("unchecked")
            Map<String, Object> firstMeta = (Map<String, Object>) first.get("cache");
            assertEquals(Boolean.FALSE, firstMeta.get("stale"), "首算不是旧值");
            @SuppressWarnings("unchecked")
            Map<String, Object> secondMeta = (Map<String, Object>) second.get("cache");
            assertEquals(Boolean.TRUE, secondMeta.get("hit"));
            assertEquals(Boolean.TRUE, secondMeta.get("stale"), "TTL=0 时过期旧值必须先回");
            assertEquals(60L, secondMeta.get("staleMaxSeconds"));
        } finally {
            McpToolInvoker.censusCacheTtlMs = oldTtl;
            McpToolInvoker.censusCacheStaleMs = oldStale;
        }
    }

    /**
     * 2.0.188：快照发布窗口内 connections.list 会瞬时看到 0 行——这种「假空清册」
     * 不得入 15s/5min 缓存（生产实测曾把 0 行旧值端给调用方 5 分钟）。
     */
    @Test
    void emptyCensusIsNotCached() {
        stubRows();
        McpToolInvoker invoker = invoker();
        @SuppressWarnings("unchecked")
        Map<String, Object> first = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view"), "infra_connections", "census", args());
        @SuppressWarnings("unchecked")
        Map<String, Object> second = (Map<String, Object>) invoker.invoke(
                principal("infra:connection:view"), "infra_connections", "census", args());

        verify(connections, times(2)).list(any());
        @SuppressWarnings("unchecked")
        Map<String, Object> meta = (Map<String, Object>) second.get("cache");
        assertEquals(Boolean.FALSE, meta.get("hit"), "空清册不得命中缓存");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) first.get("summary");
        assertEquals(0L, ((Number) summary.get("totalConnections")).longValue());
    }

    @Test
    void unknownArgumentIsRejected() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker().invoke(principal("infra:connection:view"), "infra_connections", "census",
                        args("pageSize", 10)));
        assertEquals(-32602, ex.getCode());
    }

    /**
     * 2.0.157：逐连接元数据七组存在位 + summary.composition。
     *
     * <p>只报「有没有」，不报值：full 行七组齐全；sparse 行只有连接 id + 产品 + 环境 + 计数，
     * groups 全 false 除 resource。summary 汇总 full7/partial 与逐组缺失计数。</p>
     */
    @Test
    void metadataGroupsReportCompositionWithoutValues() {
        InfrastructureConnectionVO full = InfrastructureConnectionVO.builder()
                .connectionId("full")
                .displayName("full")
                .productType("MYSQL")
                .instanceId("i1")
                .instanceName("n1")
                .environment("qa")
                .providerType("ALIYUN")
                .regionId("cn-shanghai")
                .namespaceId("qa")
                .group("public")
                .dataId("app.properties")
                .configFormat("properties")
                .endpointSummary("10.0.0.1:3306")
                .healthState("HEALTHY")
                .connectivityStatus("NOT_VERIFIED")
                .secretState(io.github.dengmeiluan.infra.model.SecretState.AVAILABLE)
                .build();
        InfrastructureConnectionVO sparse = InfrastructureConnectionVO.builder()
                .connectionId("sparse")
                .displayName("sparse")
                .productType("OSS")
                .environment("prod")
                .build();
        stubRows(full, sparse);
        Map<String, Long> countsById = new HashMap<String, Long>();
        countsById.put("full", 3L);
        countsById.put("sparse", 0L);
        when(counts.countsByConnectionId(any(), anyCollection(), eq(true))).thenReturn(countsById);

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker()
                .invoke(principal("infra:connection:view", "infra:resource-locator:view"),
                        "infra_connections", "census", args());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) payload.get("rows");
        @SuppressWarnings("unchecked")
        Map<String, Boolean> fullGroups = (Map<String, Boolean>) rows.get(0).get("metadataGroups");
        assertEquals(7, fullGroups.size());
        for (Map.Entry<String, Boolean> entry : fullGroups.entrySet()) {
            assertEquals(Boolean.TRUE, entry.getValue(), "full 行应齐全：" + entry.getKey());
        }
        assertEquals(7, rows.get(0).get("metadataGroupCount"));
        @SuppressWarnings("unchecked")
        Map<String, Boolean> sparseGroups = (Map<String, Boolean>) rows.get(1).get("metadataGroups");
        assertEquals(Boolean.FALSE, sparseGroups.get("identity"));
        assertEquals(Boolean.FALSE, sparseGroups.get("coordinates"));
        assertEquals(Boolean.FALSE, sparseGroups.get("environment"));
        assertEquals(Boolean.FALSE, sparseGroups.get("endpoint"));
        assertEquals(Boolean.FALSE, sparseGroups.get("health"));
        assertEquals(Boolean.FALSE, sparseGroups.get("credential"));
        assertEquals(Boolean.TRUE, sparseGroups.get("resource"), "计数可得（0）也算反查组存在");
        assertEquals(1, rows.get(1).get("metadataGroupCount"));

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) payload.get("summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> composition = (Map<String, Object>) summary.get("composition");
        assertEquals(1, composition.get("full7"));
        assertEquals(1, composition.get("partial"));
        @SuppressWarnings("unchecked")
        Map<String, Integer> missing = (Map<String, Integer>) composition.get("missingByGroup");
        assertEquals(1, missing.get("identity"));
        assertEquals(1, missing.get("endpoint"));
        assertEquals(1, missing.get("credential"));
        assertNull(missing.get("resource"), "资源反查两组都可得到 → 不应出现缺失计数");
    }

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        map.put("detail", "full");
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}

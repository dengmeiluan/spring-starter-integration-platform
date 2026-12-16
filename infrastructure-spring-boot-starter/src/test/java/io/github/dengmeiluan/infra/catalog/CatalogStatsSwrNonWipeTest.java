package io.github.dengmeiluan.infra.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.config.InfrastructureModuleProperties;
import io.github.dengmeiluan.infra.entity.InfrastructureSourceRegistryRow;
import io.github.dengmeiluan.infra.link.InfrastructureAliyunConsoleLinkBuilder;
import io.github.dengmeiluan.infra.link.InfrastructureSelfHostedConsoleLinkBuilder;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceCatalogMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceLogicalGroupMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceScanStateMapper;
import io.github.dengmeiluan.infra.mapper.InfrastructureResourceSearchDocMapper;
import io.github.dengmeiluan.infra.provider.InfrastructureResourcePolicy;
import io.github.dengmeiluan.infra.provider.InfrastructureSourceProviderRegistry;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsAggregateVO;
import io.github.dengmeiluan.infra.vo.InfrastructureCatalogStatsVO;
import io.github.dengmeiluan.infra.vo.InfrastructureFacetCountVO;
import io.github.dengmeiluan.infra.vo.InfrastructureMemberHistogramRow;
import io.github.dengmeiluan.infra.vo.InfrastructureScanCountReconcileRow;
import io.github.dengmeiluan.infra.vo.InfrastructureSourceDescriptorVO;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import io.github.dengmeiluan.infra.web.ws.InfraEventType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CatalogStatsSwrNonWipeTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final InfrastructureAccessScope VIEW = new InfrastructureAccessScope(true, false);
    private static final InfrastructureAccessScope ALL = new InfrastructureAccessScope(true, true);
    private static final String SOURCE_KEY = repeat('1', 64);

    private InfrastructureResourceCatalogMapper catalogMapper;
    private InfrastructureResourceScanStateMapper scanStateMapper;
    private InfrastructureResourceSearchDocMapper docMapper;
    private InfrastructureResourceLogicalGroupMapper groupMapper;
    private InfrastructureResourcePolicy policy;
    private InfrastructureStatusSseHub sseHub;
    private InfrastructureResourceLocatorServiceImpl service;

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static List<InfrastructureCatalogStatsAggregateVO> totalRow(long logical, long physical) {
        InfrastructureCatalogStatsAggregateVO row = new InfrastructureCatalogStatsAggregateVO();
        row.setLogicalCount(logical);
        row.setMemberSum(physical);
        return Collections.singletonList(row);
    }

    private static InfrastructureAllowedLocation allowedLocation() {
        return InfrastructureAllowedLocation.builder()
                .providerType(InfrastructureProviderType.NACOS)
                .environment("qa")
                .regionId("cn-shanghai")
                .productType(InfrastructureProductType.MYSQL)
                .registrationAlias("mysql-qa")
                .instanceId("mysql-1")
                .namespaceId("ns-qa")
                .namespaceName("qa")
                .group("DEFAULT_GROUP")
                .dataId("db.properties")
                .allowedResourceTypes(Collections.singleton(InfrastructureResourceType.TABLE))
                .build();
    }

    @BeforeEach
    void setUp() {
        catalogMapper = mock(InfrastructureResourceCatalogMapper.class);
        scanStateMapper = mock(InfrastructureResourceScanStateMapper.class);
        docMapper = mock(InfrastructureResourceSearchDocMapper.class);
        groupMapper = mock(InfrastructureResourceLogicalGroupMapper.class);
        policy = mock(InfrastructureResourcePolicy.class);
        sseHub = mock(InfrastructureStatusSseHub.class);
        InfrastructureCatalogRuntime runtime = mock(InfrastructureCatalogRuntime.class);
        when(runtime.origin()).thenReturn(InfrastructureCatalogOrigin.REAL);

        service = new InfrastructureResourceLocatorServiceImpl(
                catalogMapper,
                scanStateMapper,
                policy,
                mock(InfrastructureSourceProviderRegistry.class),
                mock(InfrastructureResourceScannerRegistry.class),
                mock(InfrastructureResourceScanCoordinator.class),
                mock(InfrastructureResourceCatalogService.class),
                mock(InfrastructureAliyunConsoleLinkBuilder.class),
                mock(InfrastructureSelfHostedConsoleLinkBuilder.class),
                new InfrastructureModuleProperties(),
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                20, 4, 50L, 300L, runtime);
        service.setSearchDocMapper(docMapper);
        service.setLogicalGroupMapper(groupMapper);
        service.setStatusSseHub(sseHub);

        when(policy.allowedCatalogScope(any(), any(), anySet()))
                .thenReturn(Collections.singletonList(allowedLocation()));
        when(catalogMapper.selectAuthorizedSourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(SOURCE_KEY));

        InfrastructureFacetCountVO envFacet = new InfrastructureFacetCountVO();
        envFacet.setFacetValue("qa");
        envFacet.setFacetCount(10L);
        when(groupMapper.selectEnvironmentGroupCounts(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(envFacet));
        InfrastructureMemberHistogramRow bucket = new InfrastructureMemberHistogramRow();
        bucket.setBucket(1);
        bucket.setGroupCount(10L);
        bucket.setMemberSum(10L);
        when(groupMapper.selectMemberHistogram(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(bucket));
        InfrastructureFacetCountVO providerFacet = new InfrastructureFacetCountVO();
        providerFacet.setFacetValue("NACOS");
        providerFacet.setFacetCount(10L);
        when(groupMapper.selectProviderGroupCounts(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(providerFacet));
        when(catalogMapper.selectAdoptedGroupTotal(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(3L);
        InfrastructureScanCountReconcileRow rec = new InfrastructureScanCountReconcileRow();
        rec.setSourceKey(SOURCE_KEY);
        rec.setProviderType("NACOS");
        rec.setEnvironment("qa");
        rec.setScannedCount(10L);
        rec.setCatalogActiveCount(10L);
        when(scanStateMapper.selectCountReconciliation(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(rec));
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @Test
    void invalidateAggregatesMarksStaleInsteadOfWipingAndServesSwrImmediately() throws Exception {
        CountDownLatch slowRefreshStarted = new CountDownLatch(1);
        CountDownLatch allowRefreshFinish = new CountDownLatch(1);
        CountDownLatch refreshCompleted = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger(0);

        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(invocation -> {
                    int c = calls.incrementAndGet();
                    if (c == 1) {
                        return totalRow(123L, 456L);
                    }
                    slowRefreshStarted.countDown();
                    allowRefreshFinish.await(2, TimeUnit.SECONDS);
                    try {
                        return totalRow(999L, 1888L);
                    } finally {
                        refreshCompleted.countDown();
                    }
                });

        // 1) 首次冷加载
        InfrastructureCatalogStatsVO warm = service.catalogStats(VIEW);
        assertEquals(123L, warm.getLogicalCount());
        assertEquals(456L, warm.getPhysicalCount());

        // 2) 模拟 5 分钟后台扫描结束触发 invalidateAggregates()：只能 markStale，不能清空缓存
        service.invalidateAggregates();

        // 3) 紧随其后的首访用户必须 < 5ms 直接命中陈旧热值，并在后台单飞刷新
        long startNanos = System.nanoTime();
        InfrastructureCatalogStatsVO swr = service.catalogStats(VIEW);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertEquals(123L, swr.getLogicalCount(), "invalidateAggregates 不得清空热缓存，必须立即返回旧值");
        assertTrue(elapsedMs < 50L, "SWR 陈旧热值返回必须远小于慢查询耗时（实际=" + elapsedMs + "ms）");
        assertTrue(slowRefreshStarted.await(2, TimeUnit.SECONDS), "必须触发后台异步刷新");

        // 4) 后台刷新完成后缓存切换新值并向 SSE 广播 CATALOG_STATS_UPDATED
        allowRefreshFinish.countDown();
        assertTrue(refreshCompleted.await(2, TimeUnit.SECONDS));

        long deadline = System.currentTimeMillis() + 2000L;
        InfrastructureCatalogStatsVO updated = service.catalogStats(VIEW);
        while (updated.getLogicalCount() != 999L && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
            updated = service.catalogStats(VIEW);
        }
        assertEquals(999L, updated.getLogicalCount());
        assertEquals(1888L, updated.getPhysicalCount());
        verify(sseHub, atLeast(1)).publish(eq(InfraEventType.CATALOG_STATS_UPDATED), any());
    }

    @Test
    void degradedRefreshNeverWipesPreviouslyHealthyCatalogStatsCache() throws Exception {
        CountDownLatch degradedRefreshInvoked = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger(0);
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(invocation -> {
                    if (calls.incrementAndGet() == 1) {
                        return totalRow(500L, 1200L);
                    }
                    degradedRefreshInvoked.countDown();
                    throw new RuntimeException("canceling statement due to statement timeout");
                });

        // 1) 预热健康缓存
        InfrastructureCatalogStatsVO healthy = service.catalogStats(VIEW);
        assertEquals(500L, healthy.getLogicalCount());
        assertNotNull(healthy.getEnvironmentCounts());

        // 2) 标记陈旧并触发后台刷新（后台刷新降级超时）
        service.invalidateAggregates();
        InfrastructureCatalogStatsVO duringStale = service.catalogStats(VIEW);
        assertEquals(500L, duringStale.getLogicalCount());
        assertTrue(degradedRefreshInvoked.await(2, TimeUnit.SECONDS));

        // 稍等后台刷新写回分支收尾
        Thread.sleep(150L);

        // 3) 降级结果绝不能覆盖硬 TTL 内已有的健康缓存
        InfrastructureCatalogStatsVO afterDegraded = service.catalogStats(VIEW);
        assertEquals(500L, afterDegraded.getLogicalCount(), "降级刷新绝不能把健康缓存覆写成 0");
        assertEquals(1200L, afterDegraded.getPhysicalCount());
        assertNotNull(afterDegraded.getEnvironmentCounts());
    }

    @Test
    void sourcesServesStaleImmediatelyAfterInvalidateAggregatesAndRefreshesAsync() throws Exception {
        InfrastructureSourceRegistryRow row1 = new InfrastructureSourceRegistryRow();
        row1.setSourceKey(SOURCE_KEY);
        row1.setProviderType(InfrastructureProviderType.NACOS);
        row1.setEnvironment("qa");
        row1.setProductType(InfrastructureProductType.MYSQL);
        row1.setRegistrationAlias("mysql-qa");
        row1.setInstanceId("mysql-1");
        row1.setResourceType(InfrastructureResourceType.TABLE);

        CountDownLatch secondCallStarted = new CountDownLatch(1);
        CountDownLatch allowSecondFinish = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger(0);

        when(catalogMapper.selectSourceRegistryRows(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(invocation -> {
                    if (calls.incrementAndGet() == 1) {
                        return Collections.singletonList(row1);
                    }
                    secondCallStarted.countDown();
                    allowSecondFinish.await(2, TimeUnit.SECONDS);
                    return Collections.singletonList(row1);
                });
        when(scanStateMapper.selectBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.emptyList());
        Map<String, Object> instRow = new LinkedHashMap<String, Object>();
        instRow.put("sourceKey", SOURCE_KEY);
        instRow.put("instanceName", "qa-mysql");
        when(catalogMapper.selectInstanceNamesBySourceKeys(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenReturn(Collections.singletonList(instRow));

        List<InfrastructureSourceDescriptorVO> warm = service.sources(VIEW);
        assertEquals(1, warm.size());

        service.invalidateAggregates();

        long startNanos = System.nanoTime();
        List<InfrastructureSourceDescriptorVO> swr = service.sources(VIEW);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertEquals(1, swr.size());
        assertTrue(elapsedMs < 50L, "sources SWR 必须立刻返回旧值，实际=" + elapsedMs + "ms");
        assertTrue(secondCallStarted.await(2, TimeUnit.SECONDS), "sources 陈旧命中必须触发后台单飞刷新");
        allowSecondFinish.countDown();
    }

    @Test
    void refreshDefaultCatalogStatsAsyncRefreshesAndBroadcastsSseUpdate() throws Exception {
        CountDownLatch refreshed = new CountDownLatch(1);
        when(docMapper.statsAggregate(eq(InfrastructureCatalogOrigin.REAL), anyList()))
                .thenAnswer(invocation -> {
                    try {
                        return totalRow(77L, 154L);
                    } finally {
                        refreshed.countDown();
                    }
                });

        service.refreshDefaultCatalogStatsAsync();

        assertTrue(refreshed.await(2, TimeUnit.SECONDS));
        long deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                verify(sseHub, atLeast(1)).publish(eq(InfraEventType.CATALOG_STATS_UPDATED), any());
                break;
            } catch (AssertionError notYet) {
                Thread.sleep(20L);
            }
        }
        verify(sseHub, atLeast(1)).publish(eq(InfraEventType.CATALOG_STATS_UPDATED), any());
        assertEquals(77L, service.catalogStats(ALL).getLogicalCount());
    }
}

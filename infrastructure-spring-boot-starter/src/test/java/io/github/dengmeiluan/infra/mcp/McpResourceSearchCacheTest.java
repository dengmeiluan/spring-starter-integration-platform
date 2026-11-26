package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.common.PageResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.catalog.InfrastructureProductType;
import io.github.dengmeiluan.infra.catalog.InfrastructureResourceType;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourceGroupVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 资源检索短缓存（2.0.183）：扫描写窗口内 search 不再被拖过 2s。
 *
 * <p>键按「权限作用域 + 参数」分桶（不含 key 身份）：同参二次调用命中；参数不同不命中；
 * TTL=0 时先回旧值（stale=true）再后台补新。</p>
 */
class McpResourceSearchCacheTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);

    private McpToolInvoker invokerWithRows() {
        InfrastructureResourceGroupVO group = new InfrastructureResourceGroupVO(
                "MYSQL/qa/app.users", "app.users", InfrastructureProductType.MYSQL,
                InfrastructureResourceType.TABLE, Collections.singletonList("qa"), 1,
                "ACTIVE", null);
        when(resources.search(any(), any())).thenReturn(
                new PageResult<InfrastructureResourceGroupVO>(1L,
                        Collections.singletonList(group)));
        return new McpToolInvoker(platform, connections, resources);
    }

    @Test
    void resourceTypeFiltersDoNotShareCache() {
        McpToolInvoker invoker = invokerWithRows();

        Map<String, Object> first = search(invoker, args(
                "keyword", "",
                "environments", Collections.singletonList("qa"),
                "productTypes", Collections.singletonList("KAFKA"),
                "resourceTypes", Collections.singletonList("TOPIC"),
                "pageSize", 1));
        Map<String, Object> second = search(invoker, args(
                "keyword", "",
                "environments", Collections.singletonList("qa"),
                "productTypes", Collections.singletonList("KAFKA"),
                "resourceTypes", Collections.singletonList("CONSUMER_GROUP"),
                "pageSize", 1));

        assertEquals(Boolean.FALSE, cacheMeta(first).get("hit"));
        assertEquals(Boolean.FALSE, cacheMeta(second).get("hit"),
                "仅资源类型不同的两问不得串用缓存（2.0.231 生产缺陷回归）");
        verify(resources, times(2)).search(any(), any());
    }

    @Test
    void sameArgumentsHitCacheAndDifferentArgumentsMiss() {
        McpToolInvoker invoker = invokerWithRows();

        Map<String, Object> first = search(invoker, args("keyword", "users"));
        Map<String, Object> second = search(invoker, args("keyword", "users"));

        assertEquals(Boolean.FALSE, cacheMeta(first).get("hit"));
        assertEquals(Boolean.TRUE, cacheMeta(second).get("hit"));
        assertEquals(Boolean.FALSE, cacheMeta(second).get("stale"));
        assertEquals(15L, cacheMeta(second).get("ttlSeconds"));
        verify(resources, times(1)).search(any(), any());

        Map<String, Object> other = search(invoker, args("keyword", "orders"));
        assertEquals(Boolean.FALSE, cacheMeta(other).get("hit"), "参数不同不得串用缓存");
        verify(resources, times(2)).search(any(), any());
        // 首算返回的原件不被后续命中污染：first 的 cache 元信息必须仍是未命中。
        assertEquals(Boolean.FALSE, cacheMeta(first).get("hit"));
    }

    @Test
    void expiredCacheServesStaleWhileRefreshing() throws Exception {
        McpToolInvoker invoker = invokerWithRows();
        long oldTtl = McpToolInvoker.censusCacheTtlMs;
        long oldStale = McpToolInvoker.censusCacheStaleMs;
        McpToolInvoker.censusCacheTtlMs = 0L;
        McpToolInvoker.censusCacheStaleMs = 60_000L;
        try {
            Map<String, Object> first = search(invoker, args("keyword", "users"));
            assertEquals(Boolean.FALSE, cacheMeta(first).get("stale"), "首算不是旧值");

            Map<String, Object> second = search(invoker, args("keyword", "users"));
            assertEquals(Boolean.TRUE, cacheMeta(second).get("hit"));
            assertEquals(Boolean.TRUE, cacheMeta(second).get("stale"), "TTL=0 时过期旧值必须先回");
            assertEquals(60L, cacheMeta(second).get("staleMaxSeconds"));

            long deadline = System.currentTimeMillis() + 5_000L;
            while (System.currentTimeMillis() < deadline) {
                try {
                    verify(resources, times(2)).search(any(), any());
                    break;
                } catch (AssertionError notYet) {
                    Thread.sleep(20L);
                }
            }
            verify(resources, times(2)).search(any(), any());
        } finally {
            McpToolInvoker.censusCacheTtlMs = oldTtl;
            McpToolInvoker.censusCacheStaleMs = oldStale;
        }
    }

    @Test
    void equivalentScopeSharesCacheAcrossKeys() {
        McpToolInvoker invoker = invokerWithRows();
        McpPrincipal keyA = new McpPrincipal("a", new HashSet<String>(Arrays.asList(
                McpToolInvoker.RESOURCE_VIEW)), false, McpPrincipal.SOURCE_CONFIG,
                Collections.<String>emptyList(), "key-a");
        McpPrincipal keyB = new McpPrincipal("b", new HashSet<String>(Arrays.asList(
                McpToolInvoker.RESOURCE_VIEW)), false, McpPrincipal.SOURCE_CONFIG,
                Collections.<String>emptyList(), "key-b");

        search(invoker, keyA, args("keyword", "users"));
        Map<String, Object> second = search(invoker, keyB, args("keyword", "users"));

        assertEquals(Boolean.TRUE, cacheMeta(second).get("hit"), "同权限作用域的两把 key 应共享结果");
        verify(resources, times(1)).search(any(), any());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cacheMeta(Map<String, Object> payload) {
        return (Map<String, Object>) payload.get("cache");
    }

    private static Map<String, Object> search(McpToolInvoker invoker, Map<String, Object> args) {
        return search(invoker, principal(), args);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> search(McpToolInvoker invoker, McpPrincipal principal,
                                              Map<String, Object> args) {
        return (Map<String, Object>) invoker.invoke(principal, "infra_resources", "search", args);
    }

    private static McpPrincipal principal() {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(
                McpToolInvoker.RESOURCE_VIEW)), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}

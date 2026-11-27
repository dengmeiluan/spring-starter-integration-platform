package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureResourcePanelVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * detail-panels 短 TTL 复用（2026-11-27）：该动作每次实时读中间件（生产实测 1.2–1.3s），
 * 多 agent 轮询会把代价乘以请求数。这里钉住四条不变量：
 *
 * <ol>
 *   <li>同 key 同资源在 TTL 内只真读一次（对中间件的压力直接减半以上）；</li>
 *   <li>不同 resourceKey / 不同 key 作用域绝不串用（可见位置不同）；</li>
 *   <li>失败结果**不入缓存**——下一次必须立刻重试，不能被「雪藏」成永久失败；</li>
 *   <li>TTL=0 时完全关闭缓存（每次真读），属性可关。</li>
 * </ol>
 */
class McpDetailPanelCacheTest {

    private static final String RESOURCE_KEY = "rk-0123456789abcdef";

    private final InfrastructurePlatformLinkService platform =
            mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections =
            mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources =
            mock(InfrastructureResourceLocatorService.class);

    private final long originalTtl = McpToolInvoker.detailPanelCacheTtlMs;

    @AfterEach
    void restoreTtl() {
        McpToolInvoker.detailPanelCacheTtlMs = originalTtl;
    }

    @Test
    void sameResourceWithinTtlReadsMiddlewareOnce() {
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        McpToolInvoker invoker = invokerReturning(panel());

        panels(invoker, principal("p:view"), RESOURCE_KEY);
        panels(invoker, principal("p:view"), RESOURCE_KEY);

        verify(resources, times(1)).detailPanels(anyString(), any(), any());
    }

    @Test
    void differentResourceKeysDoNotShareCache() {
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        McpToolInvoker invoker = invokerReturning(panel());

        panels(invoker, principal("p:view"), RESOURCE_KEY);
        panels(invoker, principal("p:view"), "rk-another");

        verify(resources, times(2)).detailPanels(anyString(), any(), any());
    }

    @Test
    void differentScopesDoNotShareCache() {
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        McpToolInvoker invoker = invokerReturning(panel());

        // 同一权限、但环境作用域不同（可见位置不同）——绝不能复用同一份面板。
        panels(invoker, principal("p:view", "qa"), RESOURCE_KEY);
        panels(invoker, principal("p:view", "uat"), RESOURCE_KEY);

        verify(resources, times(2)).detailPanels(anyString(), any(), any());
    }

    @Test
    void failuresAreNotCachedAndRetryImmediately() {
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        McpToolInvoker invoker = invokerThrowing(
                new InfrastructureCatalogException(InfrastructureCatalogErrorCode.SOURCE_PARTIAL));

        assertThrows(RuntimeException.class,
                () -> panels(invoker, principal("p:view"), RESOURCE_KEY));
        assertThrows(RuntimeException.class,
                () -> panels(invoker, principal("p:view"), RESOURCE_KEY));

        verify(resources, times(2)).detailPanels(anyString(), any(), any());
    }

    @Test
    void definitionEndpointsReuseWithinTtlAndDoNotMixKinds() {
        // 定义端点（topic-config / index-mapping / consumer-group-detail）同样真实读中间件，
        // 生产实测 topic-config 可到 2086ms 触发异步——复用窗口把它拉回同步。
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO vo =
                new io.github.dengmeiluan.infra.vo.InfrastructureResourceDefinitionVO("state = Stable");
        when(resources.topicConfigs(anyString(), any())).thenReturn(vo);
        when(resources.indexMapping(anyString(), any())).thenReturn(vo);
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);

        Object first = definition(invoker, "topic-config");
        Object second = definition(invoker, "topic-config");
        assertSame(first, second, "同一 key 同一类型在 TTL 内应复用同一载荷");
        verify(resources, times(1)).topicConfigs(anyString(), any());

        definition(invoker, "index-mapping");
        verify(resources, times(1)).indexMapping(anyString(), any());
    }

    private static Object definition(McpToolInvoker invoker, String action) {
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("resourceKey", RESOURCE_KEY);
        return invoker.invoke(principal("p:view"), "infra_resources", action, args);
    }

    @Test
    void zeroTtlDisablesCache() {
        McpToolInvoker.detailPanelCacheTtlMs = 0L;
        McpToolInvoker invoker = invokerReturning(panel());

        panels(invoker, principal("p:view"), RESOURCE_KEY);
        panels(invoker, principal("p:view"), RESOURCE_KEY);

        verify(resources, times(2)).detailPanels(anyString(), any(), any());
    }

    @Test
    void differentEnvironmentsDoNotShareCache() {
        // 2.0.232 同类教训：键漏了环境维会让「指定 qa」与「指定 prod」串用同一份面板。
        McpToolInvoker.detailPanelCacheTtlMs = 60_000L;
        McpToolInvoker invoker = invokerReturning(panel());

        panels(invoker, principal("p:view"), RESOURCE_KEY, "qa");
        panels(invoker, principal("p:view"), RESOURCE_KEY, "prod");
        panels(invoker, principal("p:view"), RESOURCE_KEY, "qa"); // 命中 qa 桶
        panels(invoker, principal("p:view"), RESOURCE_KEY);        // 无环境桶另算

        verify(resources, times(3)).detailPanels(anyString(), any(), any());
    }

    @Test
    void propertyAboveCeilingIsClampedToRefreshCycle() {
        // 复用窗口必须短于 provider 下发的 ttlSeconds(60s)，否则「近实时」承诺被缓存吃掉。
        // 配超了钳制（而不是让宿主起不来，也不是静默越界）。
        io.github.dengmeiluan.infra.config.InfrastructureModuleProperties properties =
                new io.github.dengmeiluan.infra.config.InfrastructureModuleProperties();
        properties.getResourceCatalog().setDetailPanelCacheSeconds(9999);

        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        invoker.setModuleProperties(properties);

        assertEquals(60_000L, McpToolInvoker.detailPanelCacheTtlMs);
        assertEquals(60, McpToolInvoker.DETAIL_PANEL_CACHE_MAX_SECONDS);
    }

    // ───────────────────────── 夹具 ─────────────────────────

    private McpToolInvoker invokerReturning(InfrastructureResourcePanelVO payload) {
        when(resources.detailPanels(anyString(), any(), any())).thenReturn(payload);
        return new McpToolInvoker(platform, connections, resources);
    }

    private McpToolInvoker invokerThrowing(RuntimeException failure) {
        when(resources.detailPanels(anyString(), any(), any())).thenThrow(failure);
        return new McpToolInvoker(platform, connections, resources);
    }

    private static InfrastructureResourcePanelVO panel() {
        return new InfrastructureResourcePanelVO("KAFKA_TOPIC", 0L, 60L,
                Collections.<InfrastructureResourcePanelVO.Section>emptyList());
    }

    private static Object panels(McpToolInvoker invoker, McpPrincipal principal, String resourceKey) {
        return panels(invoker, principal, resourceKey, null);
    }

    private static Object panels(McpToolInvoker invoker, McpPrincipal principal,
                                 String resourceKey, String environment) {
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("resourceKey", resourceKey);
        if (environment != null) {
            args.put("environment", environment);
        }
        return invoker.invoke(principal, "infra_resources", "detail-panels", args);
    }

    private static McpPrincipal principal(String ignore) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(
                McpToolInvoker.RESOURCE_VIEW)), false);
    }

    private static McpPrincipal principal(String ignore, String environment) {
        McpCredentialPolicy policy = new McpCredentialPolicy(
                (io.github.dengmeiluan.infra.mcp.key.McpCredentialScope) null,
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.singleton(environment), null, 0L);
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(
                McpToolInvoker.RESOURCE_VIEW)), false, McpPrincipal.SOURCE_CONFIG,
                Collections.<String>emptyList(), "key-" + environment, policy);
    }
}
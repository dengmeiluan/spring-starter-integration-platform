package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionQuery;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * per-key 环境作用域是<b>硬边界</b>（2026-11-25 生产实测修正）。
 *
 * <p>回归的是这次实测抓到的 P0：qa/uat 作用域 key 传 {@code environments:["prod"]}
 * 时，早前实现把「空交集」下推成空列表，而服务端对空列表的语义是「不过滤」——
 * 生产实测 census 回了 329 行（含生产）。正确行为是 -32602 并回允许集。</p>
 */
class McpScopeIntersectionTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);

    private static McpPrincipal scopedTo(String... environments) {
        Set<String> envs = new HashSet<String>(Arrays.asList(environments));
        McpCredentialPolicy policy = new McpCredentialPolicy(
                McpCredentialScope.ENDPOINT, null, null, envs, null, 0L);
        return new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList("infra:connection:view", "infra:resource-locator:view")),
                false, "managed", Collections.<String>emptyList(), "k-1", policy);
    }

    private McpToolInvoker invoker() {
        return new McpToolInvoker(platform, connections, resources);
    }

    @Test
    void censusRejectsEnvironmentOutsideScopeInsteadOfLeakingEverything() {
        McpException ex = assertThrows(McpException.class, () -> invoker()
                .invoke(scopedTo("qa", "uat"), "infra_connections", "census",
                        args("environments", Collections.singletonList("prod"))));
        assertEquals(-32003, ex.getCode());
        String message = String.valueOf(ex.getMessage());
        assertTrue(message.contains("环境作用域"), "实际=" + message);
        assertTrue(message.contains("qa"), "错误信息必须回允许集，实际=" + message);
        // 拒绝发生在取数之前：绝不能先查全量再报错
        verify(connections, never()).list(any());
    }

    @Test
    void listRejectsEnvironmentOutsideScopeToo() {
        McpException ex = assertThrows(McpException.class, () -> invoker()
                .invoke(scopedTo("qa", "uat"), "infra_connections", "list",
                        args("environments", Collections.singletonList("prod"))));
        assertEquals(-32003, ex.getCode());
        verify(connections, never()).list(any());
    }

    @Test
    void scopedKeyWithoutExplicitEnvironmentPushesItsScopeDown() {
        org.mockito.Mockito.when(connections.list(any())).thenReturn(null);
        invoker().invoke(scopedTo("qa", "uat"), "infra_connections", "census", args());
        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(connections).list(captor.capture());
        assertEquals(new HashSet<String>(Arrays.asList("qa", "uat")),
                new HashSet<String>(captor.getValue().getEnvironments()));
    }

    @Test
    void inScopeSubsetIsKeptAsRequested() {
        org.mockito.Mockito.when(connections.list(any())).thenReturn(null);
        invoker().invoke(scopedTo("qa", "uat"), "infra_connections", "census",
                args("environments", Collections.singletonList("uat")));
        ArgumentCaptor<InfrastructureConnectionQuery> captor =
                ArgumentCaptor.forClass(InfrastructureConnectionQuery.class);
        verify(connections).list(captor.capture());
        assertEquals(Collections.singletonList("uat"), captor.getValue().getEnvironments());
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}

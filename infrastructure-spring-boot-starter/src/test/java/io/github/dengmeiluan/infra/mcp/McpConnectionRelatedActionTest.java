package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.InfrastructureConnectionRelationService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionListVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedConfigVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourceVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;
import org.junit.jupiter.api.Test;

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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/**
 * 连接→资源/配置反查动作（{@code infra_connections.related}，2026-11-25）。
 *
 * <p>用户要「逐连接核对资源是否正常生成」，这条动作就是口径来源。本测试钉住三件
 * <b>不许被折成 0 条</b>的语义：缺 connectionId → -32602；key 无资源读权限 →
 * {@code resourceAccessible=false}；反查未装配 → {@code relationAvailable=false} + note。</p>
 */
class McpConnectionRelatedActionTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);

    private McpToolInvoker invoker(InfrastructureConnectionRelationService relation) {
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        if (relation != null) {
            invoker.setRelationService(relation);
        }
        return invoker;
    }


    /** related/get 共用「按 id 取行」：mock 里必须给一行，否则 -32602（连接不存在）。 */
    private void stubRow(String connectionId, String connectivityStatus, java.time.Instant lastVerifiedAt) {
        InfrastructureConnectionVO row = InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .connectivityStatus(connectivityStatus)
                .lastVerifiedAt(lastVerifiedAt)
                .healthState("HEALTHY")
                .build();
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(row), null, Collections.<String>emptyList(), null, true));
    }

    @Test
    void missingConnectionIdIsAnInvalidParameter() {
        McpException ex = assertThrows(McpException.class, () ->
                invoker(mock(InfrastructureConnectionRelationService.class))
                        .invoke(principal("infra:connection:view"), "infra_connections", "related", args()));
        assertEquals(-32602, ex.getCode());
        assertTrue(String.valueOf(ex.getMessage()).contains("connectionId"), "实际=" + ex.getMessage());
    }

    @Test
    void keyWithoutResourceViewReportsInaccessibleInsteadOfZeroResources() {
        stubRow("c1", "NOT_VERIFIED", null);
        InfrastructureConnectionRelationService relation = mock(InfrastructureConnectionRelationService.class);
        when(relation.relatedConfigs("c1")).thenReturn(Collections.singletonList(
                new InfrastructureConnectionRelatedConfigVO("qa", "qa", "DEFAULT_GROUP", "app.properties",
                        "properties", "qa")));

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker(relation)
                .invoke(principal("infra:connection:view"), "infra_connections", "related", args("connectionId", "c1"));

        assertEquals(Boolean.FALSE, payload.get("resourceAccessible"), "没有资源读权限必须如实说不");
        assertNull(payload.get("resources"), "看不见 ≠ 没有：不能返回空清单");
        assertEquals(-1, payload.get("resourceCount"), "-1 = 不可得，不是 0");
        assertEquals(1, payload.get("configCount"));
        verify(relation, never()).relatedResourcesPage(anyString(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyBoolean());
        verify(relation, never()).relatedResources(anyString(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void unassembledRelationIsHonestNotZero() {
        stubRow("c1", "NOT_VERIFIED", null);
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker(null)
                .invoke(principal("infra:connection:view", "infra:resource-locator:view"),
                        "infra_connections", "related", args("connectionId", "c1"));
        assertEquals(Boolean.FALSE, payload.get("relationAvailable"));
        assertTrue(String.valueOf(payload.get("note")).contains("未装配"));
        assertEquals(-1, payload.get("resourceCount"));
    }

    @Test
    void happyPathReturnsBothDirections() {
        stubRow("c1", "NOT_VERIFIED", null);
        InfrastructureConnectionRelationService relation = mock(InfrastructureConnectionRelationService.class);
        List<InfrastructureConnectionRelatedResourceVO> res = Arrays.asList(
                new InfrastructureConnectionRelatedResourceVO("rk1", "quote_core", "quote_trade_order",
                        "MYSQL", Collections.singletonList("qa"), 2),
                new InfrastructureConnectionRelatedResourceVO("rk2", null, "quote_audit",
                        "MYSQL", Arrays.asList("qa", "uat"), 3));
        // 走 SQL LIMIT 下推的 relatedResourcesPage（三参重载，allowResourceDetails=true）
        when(relation.relatedResources("c1")).thenReturn(null);
        when(relation.relatedResourcesPage("c1", 200, true)).thenReturn(
                new io.github.dengmeiluan.infra.vo.InfrastructureConnectionRelatedResourcesVO(2, false, res));
        when(relation.relatedConfigs("c1")).thenReturn(Collections.<InfrastructureConnectionRelatedConfigVO>emptyList());

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker(relation)
                .invoke(principal("infra:connection:view", "infra:resource-locator:view"),
                        "infra_connections", "related", args("connectionId", "c1"));

        assertEquals(2, payload.get("resourceCount"));
        assertEquals(2, payload.get("resourcesTotal"));
        assertEquals(0, payload.get("configCount"));
        assertEquals(Boolean.TRUE, payload.get("resourcesComplete"));
        verify(relation).relatedResourcesPage("c1", 200, true);
        // 从未校验过 → reachable=null（不是 false），并带可行动说明
        assertEquals(null, payload.get("reachable"));
        assertTrue(String.valueOf(payload.get("reachabilityNote")).contains("从未执行"));
        assertEquals(Boolean.TRUE, payload.get("configsComplete"));
    }

    private static McpPrincipal principal(String... permissions) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }
}

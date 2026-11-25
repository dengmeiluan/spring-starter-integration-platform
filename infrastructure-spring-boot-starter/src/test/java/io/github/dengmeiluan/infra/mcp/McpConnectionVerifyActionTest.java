package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.core.ConnectionVerificationResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单连接只读校验 {@code infra_connections.verify}（2026-11-25）。
 *
 * <p>钉住三件：① 生产/未知环境 fail-closed（用户口径「验证只能拿测试环境连接」）；
 * ② 缺 config 权限必须拒（与页面 WS VERIFY 的 requireConfig 同源）；
 * ③ 未装配校验能力时诚实报 VERIFY_NOT_AVAILABLE，而不是假装「不可达」。</p>
 */
class McpConnectionVerifyActionTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
    private final InfrastructureConnectionCoordinator coordinator = mock(InfrastructureConnectionCoordinator.class);

    private void stubRow(String connectionId, String environment) {
        InfrastructureConnectionVO row = InfrastructureConnectionVO.builder()
                .connectionId(connectionId)
                .environment(environment)
                .connectivityStatus("NOT_VERIFIED")
                .build();
        when(connections.list(any())).thenReturn(new InfrastructureConnectionListVO(
                Arrays.asList(row), null, Collections.<String>emptyList(), null, true,
                "snap-1", null, null,
                Collections.<io.github.dengmeiluan.infra.vo.InfrastructureConnectionSourceStatusVO>emptyList()));
    }

    private McpToolInvoker invoker() {
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        invoker.setConnectionCoordinator(coordinator);
        return invoker;
    }

    @Test
    void productionConnectionIsRejectedBeforeAnyProbe() {
        stubRow("c1", "prod");
        McpException ex = assertThrows(McpException.class, () ->
                invoker().invoke(principal("infra:connection:view", "infra:connection:config"),
                        "infra_connections", "verify", args("connectionId", "c1")));
        assertEquals(-32602, ex.getCode());
        assertTrue(String.valueOf(ex.getMessage()).contains("生产"), "实际=" + ex.getMessage());
        verify(coordinator, never()).verifySingle(anyString(), anyString(), anyString());
    }

    @Test
    void unknownEnvironmentIsTreatedAsProduction() {
        stubRow("c1", "staging01");
        McpException ex = assertThrows(McpException.class, () ->
                invoker().invoke(principal("infra:connection:view", "infra:connection:config"),
                        "infra_connections", "verify", args("connectionId", "c1")));
        assertTrue(String.valueOf(ex.getMessage()).contains("生产"), "实际=" + ex.getMessage());
        verify(coordinator, never()).verifySingle(anyString(), anyString(), anyString());
    }

    @Test
    void missingConfigPermissionIsRejected() {
        stubRow("c1", "qa");
        McpException ex = assertThrows(McpException.class, () ->
                invoker().invoke(principal("infra:connection:view"),
                        "infra_connections", "verify", args("connectionId", "c1")));
        assertTrue(String.valueOf(ex.getMessage()).contains("infra:connection:config"), "实际=" + ex.getMessage());
    }

    @Test
    void qaConnectionProbesAndReportsReachable() {
        stubRow("c1", "qa");
        when(coordinator.verifySingle(anyString(), eq("c1"), anyString())).thenReturn(
                ConnectionVerificationResult.builder()
                        .connectivityStatus("AVAILABLE")
                        .reasonCode(null)
                        .message("reachable")
                        .latencyMs(12L)
                        .verifiedAt(Instant.parse("2026-11-25T09:00:00Z"))
                        .build());

        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) invoker()
                .invoke(principal("infra:connection:view", "infra:connection:config"),
                        "infra_connections", "verify", args("connectionId", "c1"));

        assertEquals("AVAILABLE", payload.get("connectivityStatus"));
        assertEquals(Boolean.TRUE, payload.get("reachable"));
        assertEquals(12L, payload.get("latencyMs"));
        assertEquals("qa", payload.get("environment"));
        verify(coordinator).verifySingle(anyString(), eq("c1"), eq("snap-1"));
    }

    @Test
    void unassembledCoordinatorIsHonest() {
        stubRow("c1", "qa");
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        McpException ex = assertThrows(McpException.class, () ->
                invoker.invoke(principal("infra:connection:view", "infra:connection:config"),
                        "infra_connections", "verify", args("connectionId", "c1")));
        assertTrue(String.valueOf(ex.getMessage()).contains("VERIFY_NOT_AVAILABLE"), "实际=" + ex.getMessage());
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

package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureResourceScanScheduler;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureStaleRefreshVO;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP {@code infra_resources.refresh-stale} 门禁与透传（2.0.159）。
 *
 * <p>钉住：prod 环境在 MCP 层就被拒且不触达调度器；dryRun 只读但不降权（仍要 config）；
 * 真实执行必须 allow-write + confirm；调度器未装配时明确拒绝而不是「没有陈旧来源」。</p>
 */
class McpRefreshStaleActionTest {

    private final InfrastructurePlatformLinkService platform =
            mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections =
            mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources =
            mock(InfrastructureResourceLocatorService.class);
    private final InfrastructureResourceScanScheduler scheduler =
            mock(InfrastructureResourceScanScheduler.class);

    private McpToolInvoker invoker() {
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        invoker.setScanScheduler(scheduler);
        return invoker;
    }

    private static McpPrincipal principal(boolean allowWrite, String... permissions) {
        return new McpPrincipal("key", new HashSet<String>(Arrays.asList(permissions)), allowWrite);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new HashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void dryRunIsReadOnlyButStillRequiresConfigPermission() {
        InfrastructureStaleRefreshVO vo = new InfrastructureStaleRefreshVO(
                1800, Collections.singletonList("qa"), true,
                1, 1, false, 0, 0, 0, 0, 0,
                Collections.<InfrastructureStaleRefreshVO.Row>emptyList());
        when(scheduler.refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean()))
                .thenReturn(vo);
        McpToolInvoker invoker = invoker();

        Object result = invoker.invoke(
                principal(false, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("dryRun", Boolean.TRUE, "environments", Collections.singletonList("qa")));

        assertSame(vo, result);
        verify(scheduler).refreshStaleSources(
                org.mockito.ArgumentMatchers.eq(
                        new java.util.LinkedHashSet<String>(Collections.singletonList("qa"))),
                anyInt(), anyInt(), isNull(), anyBoolean());
    }

    @Test
    void writePathRequiresAllowWriteAndConfirm() {
        McpToolInvoker invoker = invoker();
        McpException noWrite = assertThrows(McpException.class, () -> invoker.invoke(
                principal(false, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("environments", Collections.singletonList("qa"))));
        assertEquals(-32003, noWrite.getCode());

        McpException noConfirm = assertThrows(McpException.class, () -> invoker.invoke(
                principal(true, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("environments", Collections.singletonList("qa"))));
        assertEquals(-32602, noConfirm.getCode());
        verify(scheduler, never()).refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean());
    }

    @Test
    void productionEnvironmentIsForbiddenBeforeScheduler() {
        McpToolInvoker invoker = invoker();
        McpException failure = assertThrows(McpException.class, () -> invoker.invoke(
                principal(true, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("confirm", Boolean.TRUE, "environments", Collections.singletonList("prod"))));

        assertEquals(-32003, failure.getCode());
        verify(scheduler, never()).refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean());
    }

    @Test
    void missingAndEmptyEnvironmentsAreRejectedBeforeScheduler() {
        McpToolInvoker invoker = invoker();
        for (boolean dryRun : new boolean[]{false, true}) {
            for (Map<String, Object> arguments : Arrays.asList(
                    args("confirm", true, "dryRun", dryRun),
                    args("confirm", true, "dryRun", dryRun, "environments", Collections.emptyList()),
                    args("confirm", true, "dryRun", dryRun, "environments", null))) {
                McpException failure = assertThrows(McpException.class, () -> invoker.invoke(
                        principal(true, "infra:resource-locator:view", "infra:resource-locator:config"),
                        "infra_ops_write", "resource-refresh-stale", arguments));
                assertEquals(-32003, failure.getCode());
            }
        }
        verify(scheduler, never()).refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean());
    }

    @Test
    void explicitDevEnvironmentIsPassedToScheduler() {
        InfrastructureStaleRefreshVO vo = new InfrastructureStaleRefreshVO(
                1800, Collections.singletonList("dev"), false,
                0, 0, false, 0, 0, 0, 0, 0, Collections.emptyList());
        when(scheduler.refreshStaleSources(any(), anyInt(), anyInt(), any(), anyBoolean())).thenReturn(vo);
        Object result = invoker().invoke(
                principal(true, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("confirm", true, "environments", Collections.singletonList("dev")));
        assertSame(vo, result);
        verify(scheduler).refreshStaleSources(
                org.mockito.ArgumentMatchers.eq(Collections.singleton("dev")),
                anyInt(), anyInt(), isNull(), org.mockito.ArgumentMatchers.eq(false));
    }

    @Test
    void missingSchedulerIsExplicitlyRejected() {
        McpToolInvoker invoker = new McpToolInvoker(platform, connections, resources);
        McpException failure = assertThrows(McpException.class, () -> invoker.invoke(
                principal(false, "infra:resource-locator:view", "infra:resource-locator:config"),
                "infra_ops_write", "resource-refresh-stale",
                args("dryRun", Boolean.TRUE, "environments", Collections.singletonList("qa"))));
        assertEquals(-32003, failure.getCode());
    }
}

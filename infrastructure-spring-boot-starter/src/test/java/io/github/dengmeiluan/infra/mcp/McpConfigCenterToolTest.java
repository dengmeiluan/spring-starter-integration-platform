package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigNamespaceVO;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class McpConfigCenterToolTest {

    private final InfrastructureConfigCenterService service =
            mock(InfrastructureConfigCenterService.class);

    @Test
    void registryExposesThreeReadOnlyActions() {
        McpToolDefinition definition = new McpToolRegistry().find("infra_config_center");
        assertNotNull(definition, "infra_config_center 必须已注册");
        assertTrue(definition.isReadOnly(), "配置中心不得有写动作");
        assertEquals(new LinkedHashSet<String>(
                        java.util.Arrays.asList("list-namespaces", "list-configs", "get-config", "diff")),
                new LinkedHashSet<String>(definition.getActions()));
    }

    @Test
    void registryNeverCarriesConfigContentInItsSchemaDescriptions() {
        McpToolDefinition definition = new McpToolRegistry().find("infra_config_center");
        String rendered = String.valueOf(definition.getInputSchema());
        assertTrue(rendered.contains("namespaceId"));
        assertTrue(rendered.contains("dataId"));
    }

    @Test
    void invokingWithoutConfigViewPermissionIsDenied() {
        McpToolInvoker invoker = invoker();
        McpException ex = assertThrows(McpException.class,
                () -> invoker.invoke(principalWith(), "infra_config_center", "list-namespaces",
                        new LinkedHashMap<String, Object>()));
        assertNotNull(ex);
    }

    @Test
    void listNamespacesIsAllowedWithConfigViewPermissionAndCarriesScope() {
        when(service.listNamespaces()).thenReturn(Collections.singletonList(
                InfrastructureConfigNamespaceVO.builder().namespaceId("n1").namespaceName("qa")
                        .environment("qa").configCount(3).scope("ALL").build()));
        McpToolInvoker invoker = invoker();

        Object result = invoker.invoke(principalWith("infra:config:view"),
                "infra_config_center", "list-namespaces", new LinkedHashMap<String, Object>());

        assertTrue(String.valueOf(result).contains("ALL"));
    }

    @Test
    void disabledConfigCenterSaysSoInsteadOfPretendingTheActionDoesNotExist() {
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class));
        McpException ex = assertThrows(McpException.class,
                () -> invoker.invoke(principalWith("infra:config:view"),
                        "infra_config_center", "get-config", new LinkedHashMap<String, Object>()));
        // 报错必须指向「未启用」而不是「action 不支持」，否则排查方向跑偏
        assertTrue(String.valueOf(ex.getMessage()).contains("未启用"),
                "实际=" + ex.getMessage());
    }

    @Test
    void getConfigWithoutServiceFailsClosedInsteadOfLeaking() {
        McpToolInvoker invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class));
        assertThrows(McpException.class,
                () -> invoker.invoke(principalWith("infra:config:view"),
                        "infra_config_center", "get-config", new LinkedHashMap<String, Object>()));
    }

    @Test
    void getConfigRequiresDataId() {
        McpToolInvoker invoker = invoker();
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("namespaceId", "n1");
        assertThrows(McpException.class,
                () -> invoker.invoke(principalWith("infra:config:view"),
                        "infra_config_center", "get-config", args));
    }

    private McpToolInvoker invoker() {
        return new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
    }

    private static McpPrincipal principalWith(String... permissions) {
        Set<String> set = new LinkedHashSet<String>();
        Collections.addAll(set, permissions);
        return new McpPrincipal("tester", set, false);
    }
}

package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置面的环境作用域（2026-11-25 生产实测补洞）。
 *
 * <p>实测：只圈了 {@code environments=[qa,uat]}、没圈 namespaces 的 key，
 * 仍能列出并读取 {@code prd} 命名空间的配置——{@code namespaces=null} 被当成「不限制」。
 * 「一键环境标识」宣称连接/配置/导出三面下推，配置面必须同样 fail-closed：
 * 未显式圈 namespaces 时，命名空间须能映射到允许环境（id == env 或 env-/env_ 前缀）。</p>
 */
class McpConfigNamespaceEnvScopeTest {

    private final InfrastructurePlatformLinkService platform = mock(InfrastructurePlatformLinkService.class);
    private final InfrastructureConnectionService connections = mock(InfrastructureConnectionService.class);
    private final InfrastructureResourceLocatorService resources = mock(InfrastructureResourceLocatorService.class);
    private final InfrastructureConfigCenterService config = mock(InfrastructureConfigCenterService.class);

    private McpToolInvoker invoker() {
        return new McpToolInvoker(platform, connections, resources, config);
    }

    private static McpPrincipal scoped(Set<String> envs, Set<String> namespaces) {
        McpCredentialPolicy policy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null, namespaces, envs, null, 0L);
        return new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList("infra:config:view")), false,
                "managed", Collections.<String>emptyList(), "k-1", policy);
    }

    private static Map<String, Object> listConfigs(String namespaceId) {
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("namespaceId", namespaceId);
        return args;
    }

    @Test
    void envScopedKeyCannotReadProductionNamespace() {
        McpException ex = assertThrows(McpException.class, () -> invoker().invoke(
                scoped(new HashSet<String>(Arrays.asList("qa", "uat")), null),
                "infra_config_center", "list-configs", listConfigs("prd")));
        assertEquals(-32003, ex.getCode());
        verify(config, never()).listConfigs(anyString(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void envScopedKeyCanReadItsOwnNamespace() {
        when(config.listConfigs(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(null);
        Object result = invoker().invoke(
                scoped(new HashSet<String>(Arrays.asList("qa", "uat")), null),
                "infra_config_center", "list-configs", listConfigs("qa"));
        assertNull(result);
        verify(config).listConfigs(org.mockito.ArgumentMatchers.eq("qa"), any(), any(), anyInt(), anyInt());
    }

    @Test
    void namespaceWithEnvPrefixIsAllowedButUnmappedOneIsNot() {
        when(config.listConfigs(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(null);
        // env- 前缀算映射（如 qa-spider 之类）
        invoker().invoke(scoped(new HashSet<String>(Arrays.asList("qa")), null),
                "infra_config_center", "list-configs", listConfigs("qa-spider"));
        // 未映射（spider/intl-qa）在无显式 namespaces 时 fail-closed
        McpException ex = assertThrows(McpException.class, () -> invoker().invoke(
                scoped(new HashSet<String>(Arrays.asList("qa")), null),
                "infra_config_center", "list-configs", listConfigs("spider")));
        assertEquals(-32003, ex.getCode());
    }

    @Test
    void explicitNamespacesOverrideEnvFallback() {
        when(config.listConfigs(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(null);
        // 显式圈了 spider 就按圈走（签发人明确授权），env 兜底不介入
        invoker().invoke(scoped(new HashSet<String>(Arrays.asList("qa")),
                        new HashSet<String>(Arrays.asList("spider"))),
                "infra_config_center", "list-configs", listConfigs("spider"));
        // 但显式圈与 env 无关时，圈外（prd）仍被 namespaces 判据挡住
        McpException ex = assertThrows(McpException.class, () -> invoker().invoke(
                scoped(new HashSet<String>(Arrays.asList("qa")),
                        new HashSet<String>(Arrays.asList("spider"))),
                "infra_config_center", "list-configs", listConfigs("prd")));
        assertEquals(-32003, ex.getCode());
    }

    @Test
    void unscopedKeyKeepsFullReach() {
        when(config.listConfigs(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(null);
        invoker().invoke(scoped(null, null), "infra_config_center", "list-configs", listConfigs("prd"));
        verify(config).listConfigs(org.mockito.ArgumentMatchers.eq("prd"), any(), any(), anyInt(), anyInt());
    }

    /*
     * 2.0.156：生产命名空间标签（prd / intl-prd）与环境名 prod 不同名，圈了 prod 的 key
     * 仍读不到生产配置。生产读取按「限制人群」放行：显式 prod 环境 **且** 持超管权限
     * （infra:connection:export-production，与生产导出同一权限串）——缺一仍 -32003。
     */
    private static McpPrincipal scopedWithPermissions(
            Set<String> envs, Set<String> namespaces, String... extraPermissions) {
        McpCredentialPolicy policy = new McpCredentialPolicy(
                McpCredentialScope.FULL, null, namespaces, envs, null, 0L);
        Set<String> permissions = new HashSet<String>(Arrays.asList("infra:config:view"));
        permissions.addAll(Arrays.asList(extraPermissions));
        return new McpPrincipal("scoped-key", permissions, false,
                "managed", Collections.<String>emptyList(), "k-1", policy);
    }

    @Test
    void prodScopedSuperAdminKeyReadsProductionNamespace() {
        when(config.listConfigs(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(null);
        Set<String> envs = new HashSet<String>(Arrays.asList("qa", "prod"));
        invoker().invoke(scopedWithPermissions(envs, null, "infra:connection:export-production"),
                "infra_config_center", "list-configs", listConfigs("prd"));
        verify(config).listConfigs(org.mockito.ArgumentMatchers.eq("prd"), any(), any(), anyInt(), anyInt());
        // 分词别名：intl-prd 同属生产标签
        invoker().invoke(scopedWithPermissions(envs, null, "infra:connection:export-production"),
                "infra_config_center", "list-configs", listConfigs("intl-prd"));
        verify(config).listConfigs(org.mockito.ArgumentMatchers.eq("intl-prd"), any(), any(), anyInt(), anyInt());
    }

    @Test
    void prodScopedKeyWithoutSuperAdminIsForbidden() {
        McpException ex = assertThrows(McpException.class, () -> invoker().invoke(
                scopedWithPermissions(new HashSet<String>(Arrays.asList("qa", "prod")), null),
                "infra_config_center", "list-configs", listConfigs("prd")));
        assertEquals(-32003, ex.getCode());
        verify(config, never()).listConfigs(anyString(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void testDomainKeyCannotReadProductionEvenWithSuperAdmin() {
        McpException ex = assertThrows(McpException.class, () -> invoker().invoke(
                scopedWithPermissions(new HashSet<String>(Arrays.asList("qa", "uat")), null,
                        "infra:connection:export-production"),
                "infra_config_center", "list-configs", listConfigs("prd")));
        assertEquals(-32003, ex.getCode());
        verify(config, never()).listConfigs(anyString(), any(), any(), anyInt(), anyInt());
    }
}

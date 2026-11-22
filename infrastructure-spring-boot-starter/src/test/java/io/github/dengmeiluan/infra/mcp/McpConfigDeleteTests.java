package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * delete-config 的行为锁（2026-11-21 波10 DELETE 链）：四道门禁（allow-write / 双权 /
 * per-key ns / confirm）逐道 fail-closed、expectedMd5 <b>必传</b>（MCP 面防误删——
 * REST 面可空是 UI 流程的明知而为，模型调用没有这个语境）、成功链回执形状（R143 Map）、
 * DELETE_CONFLICT→-32603 如实带码、生产拒删/public 红线→-32003（服务层承担）、
 * KNOWN_ARGUMENTS 白名单/completion 候选/Registry actions/outputSchema/isWriteAction 五面同步。
 */
public class McpConfigDeleteTests {

    private InfrastructureConfigCenterService service;
    private McpToolInvoker invoker;

    @Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
    }

    /** 合法写者：allow-write + 双权（与 publish-config/REST /delete 同构）。 */
    private static McpPrincipal writer() {
        return new McpPrincipal("delete-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), true);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    /** delete-config 的标准入参（坐标三件 + 乐观锁码 + 确认）。 */
    private static Map<String, Object> deleteArgs() {
        return args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml",
                "expectedMd5", "0123abcd", "confirm", Boolean.TRUE);
    }

    @Test
    public void withoutAllowWriteKeyIsRejectedBeforeTouchingTheService() {
        McpPrincipal readOnlyKey = new McpPrincipal("ro-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), false);
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(readOnlyKey, "infra_config_center", "delete-config", deleteArgs());
            }
        });
        assertEquals(-32003, ex.getCode());
        verify(service, never()).deleteConfig(any());
    }

    @Test
    public void withoutConfigWritePermissionIsRejectedEvenWithAllowWrite() {
        McpPrincipal viewer = new McpPrincipal("view-key",
                new HashSet<String>(Collections.singletonList("infra:config:view")), true);
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer, "infra_config_center", "delete-config", deleteArgs());
            }
        });
        assertEquals(-32003, ex.getCode());
        assertTrue("报错要点名缺的权限串，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("infra:config:write"));
        verify(service, never()).deleteConfig(any());
    }

    @Test
    public void missingConfirmIsRejectedAsInvalidParams() {
        Map<String, Object> noConfirm = deleteArgs();
        noConfirm.remove("confirm");
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "delete-config", noConfirm);
            }
        });
        assertEquals(-32602, ex.getCode());
        assertTrue("报错要说明缺 confirm，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("confirm"));
        verify(service, never()).deleteConfig(any());
    }

    @Test
    public void missingCoordinatesOrExpectedMd5IsRejectedAsInvalidParams() {
        // expectedMd5 与坐标同列必填：MCP 面模型调用没有「明知无锁删除」的语境，
        // 少这一道就等于允许模型盲删任意版本
        for (final String missing : Arrays.asList("namespaceId", "dataId", "expectedMd5")) {
            Map<String, Object> incomplete = deleteArgs();
            incomplete.remove(missing);
            McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
                @Override
                public void run() {
                    invoker.invoke(writer(), "infra_config_center", "delete-config", incomplete);
                }
            });
            assertEquals(missing + " 缺失应 -32602", -32602, ex.getCode());
        }
        verify(service, never()).deleteConfig(any());
    }

    @Test
    public void unknownArgumentIsRejectedByWhitelist() {
        Map<String, Object> poisoned = deleteArgs();
        poisoned.put("content", "k: v");
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "delete-config", poisoned);
            }
        });
        assertEquals("白名单三面同步：delete-config 不认识 content（删除没有内容语义）",
                -32602, ex.getCode());
        verify(service, never()).deleteConfig(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void happyPathPassesRequestThroughAndReturnsReceiptMap() {
        when(service.deleteConfig(any())).thenReturn(new InfrastructureConfigDeleteResult(
                "ns-qa", "DEFAULT_GROUP", "app.yaml", "9a8b7c", 1732200000000L));

        Object result = invoker.invoke(writer(), "infra_config_center", "delete-config",
                deleteArgs());

        assertTrue("回执必须是 Map（R143），实际=" + result, result instanceof Map);
        Map<String, Object> receipt = (Map<String, Object>) result;
        assertEquals("回执字段必须恰为坐标三件 + 被删内容 md5 + 时刻",
                new LinkedHashSet<String>(Arrays.asList(
                        "namespaceId", "group", "dataId", "deletedMd5", "deletedAtEpochMs")),
                receipt.keySet());
        assertEquals("9a8b7c", receipt.get("deletedMd5"));
        assertEquals(1732200000000L, ((Number) receipt.get("deletedAtEpochMs")).longValue());
        assertFalse("content 绝不回显（删除链本就没有内容语义）", receipt.containsKey("content"));

        ArgumentCaptor<InfrastructureConfigDeleteRequest> captor =
                ArgumentCaptor.forClass(InfrastructureConfigDeleteRequest.class);
        verify(service).deleteConfig(captor.capture());
        InfrastructureConfigDeleteRequest request = captor.getValue();
        assertEquals("ns-qa", request.getNamespaceId());
        assertEquals("DEFAULT_GROUP", request.getGroup());
        assertEquals("app.yaml", request.getDataId());
        assertEquals("0123abcd", request.getExpectedMd5());
    }

    @Test
    public void deleteConflictMapsToInternalCarryingTheStableCode() {
        when(service.deleteConfig(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.DELETE_CONFLICT));
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "delete-config", deleteArgs());
            }
        });
        assertEquals("-32603 家族如实带码（JSON-RPC 无 409 家族）", -32603, ex.getCode());
        assertTrue("报错要带稳定码 DELETE_CONFLICT，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("DELETE_CONFLICT"));
        assertTrue("报错要给出「重取 md5 再试」指引，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("md5"));
    }

    @Test
    public void productionDeleteForbiddenMapsToForbiddenBecauseServiceOwnsTheBan() {
        when(service.deleteConfig(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PRODUCTION_DELETE_FORBIDDEN));
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "delete-config", deleteArgs());
            }
        });
        assertEquals("生产拒删是策略拒绝（REST 403 语义）→ -32003", -32003, ex.getCode());
        assertTrue("实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("PRODUCTION_DELETE_FORBIDDEN"));
    }

    @Test
    public void publicWriteForbiddenMapsToForbiddenWithNoSwitchHint() {
        when(service.deleteConfig(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN));
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "delete-config", deleteArgs());
            }
        });
        assertEquals("public 禁删与禁发同一条红线（删除就是写入）→ -32003",
                -32003, ex.getCode());
        assertTrue("实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("PUBLIC_WRITE_FORBIDDEN"));
    }

    @Test
    public void namespaceScopeRejectsNamespacesOutsideTheKeyPolicy() {
        McpPrincipal scoped = new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), true,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "kid-del",
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new LinkedHashSet<String>(Collections.singletonList("ns-qa"))));
        Map<String, Object> outOfScope = deleteArgs();
        outOfScope.put("namespaceId", "ns-prod");
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(scoped, "infra_config_center", "delete-config", outOfScope);
            }
        });
        assertEquals(-32003, ex.getCode());
        assertTrue("报错要点名被拒的命名空间，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("ns-prod"));
        verify(service, never()).deleteConfig(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void outputSchemaDeclaresDeleteBranchWithExactlyTheReceiptFields() {
        List<Map<String, Object>> variants = (List<Map<String, Object>>)
                new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
        Map<String, Object> branch = null;
        for (Map<String, Object> variant : variants) {
            if (String.valueOf(variant.get("description")).contains("delete-config")) {
                branch = variant;
            }
        }
        assertNotNull("outputSchema 必须声明 delete-config 分支", branch);
        assertEquals("oneOf 变体必须是 object 形（判例同 publish-config）",
                "object", String.valueOf(branch.get("type")));
        Map<String, Object> properties = (Map<String, Object>) branch.get("properties");
        assertEquals("回执五键与 schema 声明同集",
                new LinkedHashSet<String>(Arrays.asList(
                        "namespaceId", "group", "dataId", "deletedMd5", "deletedAtEpochMs")),
                properties.keySet());
    }

    @Test
    public void registryActionsIncludeDeleteConfigAsTheThirteenthAction() {
        McpToolDefinition definition = new McpToolRegistry().find("infra_config_center");
        assertNotNull(definition);
        assertEquals("actions 全集 = 十三个只读 + publish-config/delete-config/rollback-config（16 个，2026-11-22 波14 补 rollback-config/publish-audit/referencing-resources）",
                new LinkedHashSet<String>(Arrays.asList(
                        "list-namespaces", "list-groups", "list-configs", "get-config",
                        "get-configs", "diff", "diff-group", "search-content",
                        "list-history", "get-history", "list-listeners",
                        "publish-config", "delete-config", "rollback-config",
                        "publish-audit", "referencing-resources")),
                new LinkedHashSet<String>(definition.getActions()));
        assertFalse("delete-config 是写动作，readOnly 必须如实 false",
                definition.isReadOnly());
    }

    @Test
    public void completionCandidatesComeFromTheSameWhitelist() {
        // completion 三面同步：参数名候选与 KNOWN_ARGUMENTS 同一份（建议了会被拒的参数比不建议更糟）
        List<String> candidates = McpToolInvoker.completionArgumentNames(
                "infra_config_center", "delete-config");
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                "namespaceId", "group", "dataId", "expectedMd5", "confirm")),
                new LinkedHashSet<String>(candidates));
    }

    @Test
    public void deleteConfigIsRegisteredAsAWriteActionForTheConsoleOverview() {
        // 面板如实：写动作清单漏标会让「能删生产配置的入口」被显示成只读——
        // 比 publish-config 漏标更严重（删除不可逆）
        assertTrue("delete-config 必须标成写动作（McpAdminOverview 白名单）",
                McpAdminOverview.isWriteAction("delete-config"));
    }
}

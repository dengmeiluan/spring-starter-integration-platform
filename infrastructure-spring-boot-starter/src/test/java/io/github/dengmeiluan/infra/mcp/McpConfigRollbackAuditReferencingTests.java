package io.github.dengmeiluan.infra.mcp;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionService;
import io.github.dengmeiluan.infra.core.InfrastructureResourceLocatorService;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialPolicy;
import io.github.dengmeiluan.infra.mcp.key.McpCredentialScope;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 2026-11-22 波14 W-J3 三支新 action 的行为锁：
 * <ul>
 *   <li><b>rollback-config</b>（写）：门禁四道（allow-write / 双权 / per-key ns / confirm）
 *       逐道 fail-closed、expectedMd5+nid 必传、成功链回执形状（R143 Map：坐标+nid+md5+时刻）、
 *       ROLLBACK_CONFLICT→-32603 带码、生产拒滚/public 红线→-32003（服务层承担）、
 *       白名单 fail-closed（content 不收——回滚没有新内容语义）；</li>
 *   <li><b>publish-audit</b>（只读）：复用 REST /publish-audit 的审计查询面——
 *       未装配/无内置表结构化 available:false（与「没有流水」可区分）、行字段照 REST 契约
 *       逐字段同名、分页超限 -32602、显式 namespaceId 过 per-key ns 作用域；</li>
 *   <li><b>referencing-resources</b>（只读）：出参照 REST VO（accessible 三态不掩盖）、
 *       资源侧读权限按 key 是否持 infra:resource-locator:view 装配 AccessScope（REST
 *       accessScope 同构）、dataId 必填、limit 超限 -32602。</li>
 * </ul>
 * KNOWN_ARGUMENTS 白名单 / Registry actions / outputSchema 三面同步一并钉住
 * （判例同 McpConfigDeleteTests）。
 */
public class McpConfigRollbackAuditReferencingTests {

    private InfrastructureConfigCenterService service;
    private InfrastructureConfigPublishAuditService publishAudit;
    private McpToolInvoker invoker;

    @Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        publishAudit = mock(InfrastructureConfigPublishAuditService.class);
        invoker = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);
        invoker.setPublishAuditService(publishAudit);
    }

    /** 合法写者：allow-write + 双权（与 publish-config/delete-config/REST /rollback 同构）。 */
    private static McpPrincipal writer() {
        return new McpPrincipal("rollback-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), true);
    }

    /** 只读查看者（infra:config:view，无写权无 allow-write）。 */
    private static McpPrincipal viewer() {
        return new McpPrincipal("view-key",
                new HashSet<String>(Collections.singletonList("infra:config:view")), false);
    }

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    // ── rollback-config（写动作）────────────────────────────────────────────

    private static Map<String, Object> rollbackArgs() {
        return args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml",
                "nid", Integer.valueOf(101), "expectedMd5", "0123abcd",
                "confirm", Boolean.TRUE);
    }

    @Test
    public void rollbackWithoutAllowWriteIsRejectedBeforeTouchingTheService() {
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "rollback-config", rollbackArgs());
            }
        });
        assertEquals(-32003, ex.getCode());
        verify(service, never()).rollback(any());
    }

    @Test
    public void rollbackWithoutConfigWritePermissionIsRejectedEvenWithAllowWrite() {
        McpPrincipal noWritePerm = new McpPrincipal("no-write",
                new HashSet<String>(Collections.singletonList("infra:config:view")), true);
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(noWritePerm, "infra_config_center", "rollback-config", rollbackArgs());
            }
        });
        assertEquals(-32003, ex.getCode());
        assertTrue("报错要点名缺的权限串，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("infra:config:write"));
        verify(service, never()).rollback(any());
    }

    @Test
    public void rollbackMissingConfirmOrRequiredParamsIsRejectedAsInvalidParams() {
        for (final String missing : Arrays.asList("namespaceId", "dataId", "nid", "expectedMd5",
                "confirm")) {
            Map<String, Object> incomplete = rollbackArgs();
            incomplete.remove(missing);
            McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
                @Override
                public void run() {
                    invoker.invoke(writer(), "infra_config_center", "rollback-config", incomplete);
                }
            });
            assertEquals(missing + " 缺失应 -32602", -32602, ex.getCode());
        }
        verify(service, never()).rollback(any());
    }

    @Test
    public void rollbackNonPositiveNidIsRejectedAsInvalidParams() {
        Map<String, Object> zeroNid = rollbackArgs();
        zeroNid.put("nid", Integer.valueOf(0));
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "rollback-config", zeroNid);
            }
        });
        assertEquals("nid ≤ 0 无版本语义 → -32602", -32602, ex.getCode());
        verify(service, never()).rollback(any());
    }

    @Test
    public void rollbackUnknownArgumentIsRejectedByWhitelist() {
        Map<String, Object> poisoned = rollbackArgs();
        poisoned.put("content", "k: v");
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "rollback-config", poisoned);
            }
        });
        assertEquals("白名单 fail-closed：rollback-config 不认识 content（回滚没有新内容语义）",
                -32602, ex.getCode());
        verify(service, never()).rollback(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void rollbackHappyPathPassesRequestThroughAndReturnsReceiptMap() {
        when(service.rollback(any())).thenReturn(new InfrastructureConfigRollbackResult(
                "ns-qa", "DEFAULT_GROUP", "app.yaml", 101L, "9a8b7c", 1732200000000L));

        Object result = invoker.invoke(writer(), "infra_config_center", "rollback-config",
                rollbackArgs());

        assertTrue("回执必须是 Map（R143），实际=" + result, result instanceof Map);
        Map<String, Object> receipt = (Map<String, Object>) result;
        assertEquals("回执字段必须恰为坐标三件 + 回滚源 nid + 新 md5 + 时刻",
                new LinkedHashSet<String>(Arrays.asList(
                        "namespaceId", "group", "dataId", "nid", "md5", "rolledBackAtEpochMs")),
                receipt.keySet());
        assertEquals(101L, ((Number) receipt.get("nid")).longValue());
        assertEquals("9a8b7c", receipt.get("md5"));
        assertFalse("历史原文绝不回显（内容源在服务端直达数据面）",
                receipt.containsKey("content"));

        ArgumentCaptor<InfrastructureConfigRollbackRequest> captor =
                ArgumentCaptor.forClass(InfrastructureConfigRollbackRequest.class);
        verify(service).rollback(captor.capture());
        InfrastructureConfigRollbackRequest request = captor.getValue();
        assertEquals("ns-qa", request.getNamespaceId());
        assertEquals("DEFAULT_GROUP", request.getGroup());
        assertEquals("app.yaml", request.getDataId());
        assertEquals(Long.valueOf(101L), request.getNid());
        assertEquals("0123abcd", request.getExpectedMd5());
    }

    @Test
    public void rollbackConflictMapsToInternalCarryingTheStableCode() {
        when(service.rollback(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.ROLLBACK_CONFLICT));
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "rollback-config", rollbackArgs());
            }
        });
        assertEquals("-32603 家族如实带码（JSON-RPC 无 409 家族）", -32603, ex.getCode());
        assertTrue("报错要带稳定码 ROLLBACK_CONFLICT，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("ROLLBACK_CONFLICT"));
        assertTrue("报错要给出「重取 md5 再试」指引，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("md5"));
    }

    @Test
    public void rollbackProductionForbiddenMapsToForbidden() {
        when(service.rollback(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PRODUCTION_ROLLBACK_FORBIDDEN));
        McpException production = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "rollback-config", rollbackArgs());
            }
        });
        assertEquals("生产拒滚是策略拒绝（REST 403 语义）→ -32003", -32003, production.getCode());
        assertTrue(String.valueOf(production.getMessage()),
                String.valueOf(production.getMessage()).contains("PRODUCTION_ROLLBACK_FORBIDDEN"));
    }

    @Test
    public void rollbackPublicWriteForbiddenMapsToForbidden() {
        when(service.rollback(any())).thenThrow(new InfrastructureConfigCenterException(
                InfrastructureConfigCenterErrorCode.PUBLIC_WRITE_FORBIDDEN));
        McpException publicNs = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(writer(), "infra_config_center", "rollback-config", rollbackArgs());
            }
        });
        assertEquals("public 红线与发布/删除一体（回滚就是覆盖写）→ -32003",
                -32003, publicNs.getCode());
        assertTrue(String.valueOf(publicNs.getMessage()),
                String.valueOf(publicNs.getMessage()).contains("PUBLIC_WRITE_FORBIDDEN"));
    }

    @Test
    public void rollbackNamespaceScopeRejectsNamespacesOutsideTheKeyPolicy() {
        McpPrincipal scoped = new McpPrincipal("scoped-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:config:write")), true,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "kid-rb",
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new LinkedHashSet<String>(Collections.singletonList("ns-qa"))));
        Map<String, Object> outOfScope = rollbackArgs();
        outOfScope.put("namespaceId", "ns-prod");
        McpException ex = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(scoped, "infra_config_center", "rollback-config", outOfScope);
            }
        });
        assertEquals(-32003, ex.getCode());
        assertTrue("报错要点名被拒的命名空间，实际=" + ex.getMessage(),
                String.valueOf(ex.getMessage()).contains("ns-prod"));
        verify(service, never()).rollback(any());
    }

    // ── publish-audit（只读）───────────────────────────────────────────────

    @Test
    @SuppressWarnings("unchecked")
    public void publishAuditWithoutInternalStoreReturnsStructuredUnavailableNotAnError() {
        when(publishAudit.hasInternalStore()).thenReturn(false);

        Object result = invoker.invoke(viewer(), "infra_config_center", "publish-audit",
                args("namespaceId", "ns-qa"));

        assertTrue(result instanceof Map);
        Map<String, Object> body = (Map<String, Object>) result;
        assertEquals("无内置审计表必须结构化 available:false——「查不了」绝不冒充「没有流水」",
                Boolean.FALSE, body.get("available"));
        assertTrue(((List<?>) body.get("records")).isEmpty());
        assertEquals(Integer.valueOf(1), body.get("pageNum"));
        assertEquals(Integer.valueOf(10), body.get("pageSize"));
        verify(publishAudit, never()).listPublishAudit(anyString(), anyString(), anyString(),
                anyInt(), anyInt());
    }

    @Test
    public void publishAuditWithoutAuditFaceInjectedIsAlsoStructuredUnavailable() {
        McpToolInvoker bare = new McpToolInvoker(
                mock(InfrastructurePlatformLinkService.class),
                mock(InfrastructureConnectionService.class),
                mock(InfrastructureResourceLocatorService.class),
                service);

        Object result = bare.invoke(viewer(), "infra_config_center", "publish-audit", args());

        assertTrue(result instanceof Map);
        assertEquals(Boolean.FALSE, ((Map<?, ?>) result).get("available"));
        assertEquals("未装配（核心未开门）与无内置表同语义——不报「工具没实现」",
                Collections.emptyList(), ((Map<?, ?>) result).get("records"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void publishAuditHappyPathProjectsRestContractRowsAndPagination() {
        when(publishAudit.hasInternalStore()).thenReturn(true);
        when(publishAudit.listPublishAudit(eq("ns-qa"), eq("DEFAULT_GROUP"), eq("app.yaml"),
                eq(10), eq(0))).thenReturn(Collections.singletonList(
                new JdbcConfigPublishAuditStore.PublishAuditRecord(
                        1732200000000L, "ns-qa", "DEFAULT_GROUP", "app.yaml",
                        "0a1b2c3d4e5f60718293a4b5c6d7e8f9", "deploy-bot", true,
                        "ROLLBACK_FROM_nid_101",
                        InfrastructureConfigPublishAuditService.OP_TYPE_ROLLBACK)));

        Object result = invoker.invoke(viewer(), "infra_config_center", "publish-audit",
                args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml"));

        Map<String, Object> body = (Map<String, Object>) result;
        assertEquals(Boolean.TRUE, body.get("available"));
        List<Map<String, Object>> records = (List<Map<String, Object>>) body.get("records");
        assertEquals(1, records.size());
        Map<String, Object> row = records.get(0);
        assertEquals("行字段照 REST /publish-audit 响应契约逐字段同名同义",
                new LinkedHashSet<String>(Arrays.asList(
                        "atEpochMs", "namespaceId", "group", "dataId", "contentMd5",
                        "operator", "success", "reasonCode", "opType")),
                row.keySet());
        assertEquals(1732200000000L, ((Number) row.get("atEpochMs")).longValue());
        assertEquals(Boolean.TRUE, row.get("success"));
        assertEquals("ROLLBACK", row.get("opType"));
        assertEquals("ROLLBACK_FROM_nid_101", row.get("reasonCode"));
        // 分页照 list-history 形态（pageNum/pageSize 出参回显）
        assertEquals(Integer.valueOf(1), body.get("pageNum"));
        assertEquals(Integer.valueOf(10), body.get("pageSize"));
    }

    @Test
    public void publishAuditGuardsPageSizeScopeAndViewPermission() {
        // 超限 -32602（照 search-content 判例：收敛等于把模型要的页换成另一页）
        Map<String, Object> tooBig = args("pageSize", Integer.valueOf(101));
        McpException size = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "publish-audit", tooBig);
            }
        });
        assertEquals(-32602, size.getCode());

        // pageNum < 1 同码
        Map<String, Object> zeroPage = args("pageNum", Integer.valueOf(0));
        McpException page = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "publish-audit", zeroPage);
            }
        });
        assertEquals(-32602, page.getCode());

        // 显式 namespaceId 过 per-key ns 作用域（判例同 search-content）
        McpPrincipal scoped = new McpPrincipal("scoped-key",
                new HashSet<String>(Collections.singletonList("infra:config:view")), false,
                McpPrincipal.SOURCE_KEY_STORE, Collections.<String>emptyList(), "kid-au",
                new McpCredentialPolicy(McpCredentialScope.FULL, null,
                        new LinkedHashSet<String>(Collections.singletonList("ns-qa"))));
        Map<String, Object> outOfScope = args("namespaceId", "ns-prod");
        McpException scope = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(scoped, "infra_config_center", "publish-audit", outOfScope);
            }
        });
        assertEquals(-32003, scope.getCode());

        // 无 config:view 权限 → -32003
        McpPrincipal noView = new McpPrincipal("no-view",
                new HashSet<String>(Collections.singletonList("infra:connection:view")), false);
        McpException denied = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(noView, "infra_config_center", "publish-audit", args());
            }
        });
        assertEquals(-32003, denied.getCode());
    }

    // ── referencing-resources（只读）───────────────────────────────────────

    @Test
    public void referencingResourcesReturnsRestVoAsIsWithRestShapedAccessScope() {
        McpPrincipal resourceViewer = new McpPrincipal("res-key",
                new HashSet<String>(Arrays.asList(
                        "infra:config:view", "infra:resource-locator:view",
                        "infra:resource-locator:config")), false);
        InfrastructureConfigReferencingResourcesVO vo =
                new InfrastructureConfigReferencingResourcesVO(true, false, null,
                        Collections.<InfrastructureConfigReferencingResourcesVO.Item>emptyList());
        when(service.listReferencingResources(eq("ns-qa"), eq("DEFAULT_GROUP"), eq("app.yaml"),
                eq(Integer.valueOf(20).intValue()), any(InfrastructureAccessScope.class)))
                .thenReturn(vo);

        Object result = invoker.invoke(resourceViewer, "infra_config_center",
                "referencing-resources",
                args("namespaceId", "ns-qa", "group", "DEFAULT_GROUP", "dataId", "app.yaml"));

        assertEquals("出参参照 REST VO（accessible/truncated/errorCode 三态由调用方原样渲染）",
                vo, result);
        ArgumentCaptor<InfrastructureAccessScope> captor =
                ArgumentCaptor.forClass(InfrastructureAccessScope.class);
        verify(service).listReferencingResources(eq("ns-qa"), eq("DEFAULT_GROUP"), eq("app.yaml"),
                eq(20), captor.capture());
        assertTrue("资源侧读权限按 key 权限装配（REST accessScope 同构）",
                captor.getValue().isViewAllowed());
        assertTrue(captor.getValue().isConfigAllowed());
    }

    @Test
    public void referencingResourcesDegradesAccessScopeWhenKeyLacksResourceView() {
        // 只有 config:view：access.viewAllowed=false → VO accessible=false（诚实降级由
        // 服务层承担——「看不了资源目录」≠「没有引用」）
        when(service.listReferencingResources(any(), any(), any(), anyInt(),
                any(InfrastructureAccessScope.class)))
                .thenReturn(InfrastructureConfigReferencingResourcesVO.inaccessible());

        Object result = invoker.invoke(viewer(), "infra_config_center",
                "referencing-resources", args("dataId", "app.yaml"));

        assertEquals(Boolean.FALSE, ((InfrastructureConfigReferencingResourcesVO) result)
                .isAccessible());
        ArgumentCaptor<InfrastructureAccessScope> captor =
                ArgumentCaptor.forClass(InfrastructureAccessScope.class);
        verify(service).listReferencingResources(isNull(), isNull(),
                eq("app.yaml"), eq(20), captor.capture());
        assertFalse(captor.getValue().isViewAllowed());
    }

    @Test
    public void referencingResourcesGuardsDataIdLimitAndConfirmShape() {
        Map<String, Object> noDataId = args("namespaceId", "ns-qa");
        McpException missing = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "referencing-resources", noDataId);
            }
        });
        assertEquals("dataId 必填（精确匹配坐标）→ -32602", -32602, missing.getCode());

        Map<String, Object> tooBig = args("dataId", "app.yaml", "limit", Integer.valueOf(51));
        McpException size = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "referencing-resources", tooBig);
            }
        });
        assertEquals("limit 超上限 -32602（照 search-content 判例）", -32602, size.getCode());

        Map<String, Object> poisoned = args("dataId", "app.yaml", "confirm", Boolean.TRUE);
        McpException confirm = assertThrows(McpException.class, new org.junit.function.ThrowingRunnable() {
            @Override
            public void run() {
                invoker.invoke(viewer(), "infra_config_center", "referencing-resources", poisoned);
            }
        });
        assertEquals("只读动作不收 confirm（拼错动作 fail-closed）→ -32602",
                -32602, confirm.getCode());

        verify(service, never()).listReferencingResources(any(), any(), any(), anyInt(),
                any(InfrastructureAccessScope.class));
    }

    // ── Registry / KNOWN_ARGUMENTS / completion 三面同步 ──────────────────

    @Test
    @SuppressWarnings("unchecked")
    public void outputSchemaDeclaresAllThreeNewBranches() {
        List<Map<String, Object>> variants = (List<Map<String, Object>>)
                new McpToolRegistry().find("infra_config_center").getOutputSchema().get("oneOf");
        for (String action : Arrays.asList("rollback-config", "publish-audit",
                "referencing-resources")) {
            Map<String, Object> branch = null;
            for (Map<String, Object> variant : variants) {
                if (String.valueOf(variant.get("description")).contains("action=" + action)) {
                    branch = variant;
                }
            }
            assertNotNull("outputSchema 必须声明 " + action + " 分支", branch);
            assertEquals("oneOf 变体必须是 object 形（判例同 publish-config/delete-config）",
                    "object", String.valueOf(branch.get("type")));
        }
        assertEquals("十七个变体（14 只读 + 3 写各一支，含 namespace-drift）", 17, variants.size());
    }

    @Test
    public void completionCandidatesComeFromTheSameWhitelist() {
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                "namespaceId", "group", "dataId", "nid", "expectedMd5", "confirm")),
                new LinkedHashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_config_center", "rollback-config")));
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                "namespaceId", "group", "dataId", "pageNum", "pageSize")),
                new LinkedHashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_config_center", "publish-audit")));
        assertEquals(new LinkedHashSet<String>(Arrays.asList(
                "namespaceId", "group", "dataId", "limit")),
                new LinkedHashSet<String>(McpToolInvoker.completionArgumentNames(
                        "infra_config_center", "referencing-resources")));
    }

    /**
     * 2026-11-22 波14 W-J1b：控制台总览的写动作白名单补 rollback-config——漏标会把
     * 「能把历史版本滚回生产」的入口显示成只读（判例同 publish-config/delete-config，
     * McpToolingTests/McpConfigDeleteTests 各自钉住）。同批两个只读 action 一并钉在
     * 只读侧：误标会让面板显示不存在的写入口。
     */
    @Test
    public void rollbackConfigIsRegisteredAsAWriteActionForTheConsoleOverview() {
        assertTrue("rollback-config 必须标成写动作（McpAdminOverview 白名单）",
                McpAdminOverview.isWriteAction("rollback-config"));
        assertFalse("publish-audit 是只读审计查询，不得标成写",
                McpAdminOverview.isWriteAction("publish-audit"));
        assertFalse("referencing-resources 是只读反查，不得标成写",
                McpAdminOverview.isWriteAction("referencing-resources"));
    }
}

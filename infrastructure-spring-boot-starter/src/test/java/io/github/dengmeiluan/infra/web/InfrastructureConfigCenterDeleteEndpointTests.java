package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.core.JdbcConfigPublishAuditStore;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * POST /api/infrastructure/config-center/delete（2026-11-21 波10 DELETE 链）的端点行为锁：
 * <ul>
 *   <li>与 /publish 完全对称：POST 动词 + 双权（view AND write——删的人必须先能看）；
 *   <li>body 守卫：namespaceId/dataId 必填 400，expectedMd5 可空（无锁删除契约位）；
 *   <li>审计串 CONFIG_DELETE、坐标走摘要，expectedMd5 不进审计串；
 *   <li>GET /publish-audit 出参补 opType 字段（W-F3 前端契约：PUBLISH/DELETE）。</li>
 * </ul>
 * 直接调 controller 方法（判例同 WebControllerTests 的 InfrastructureConfigCenterControllerTest）。
 */
public class InfrastructureConfigCenterDeleteEndpointTests {

    private InfrastructureConfigCenterService service;
    private InfrastructureAuditEnrichment enrichment;
    private InfrastructureAuditDigestService digestService;
    private InfrastructureConfigPublishAuditService publishAuditService;
    private InfrastructureConfigCenterController controller;

    @Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        enrichment = mock(InfrastructureAuditEnrichment.class);
        digestService = mock(InfrastructureAuditDigestService.class);
        publishAuditService = mock(InfrastructureConfigPublishAuditService.class);
        controller = new InfrastructureConfigCenterController(
                service, enrichment, digestService, publishAuditService);
    }

    @Test
    public void deleteEndpointIsPostWithBothViewAndWriteAuthorities() throws Exception {
        Method delete = InfrastructureConfigCenterController.class
                .getDeclaredMethod("delete",
                        InfrastructureConfigDeleteRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        PostMapping post = delete.getAnnotation(PostMapping.class);
        assertNotNull("delete 必须是 POST（写动作不得挂在 GET/DELETE 动词上——REST 面与 /publish 对称）",
                post);
        assertEquals("/delete", post.value()[0]);
        PreAuthorize guard = delete.getAnnotation(PreAuthorize.class);
        assertNotNull("delete 缺少权限注解", guard);
        assertTrue("删的人必须先能看（取不到原文与 ETag 构造不出 expectedMd5）",
                guard.value().contains("infra:config:view"));
        assertTrue("写权限点必须是独立的 infra:config:write",
                guard.value().contains("infra:config:write"));
    }

    @Test
    public void deleteDelegatesToServiceAndAuditCarriesActionWithoutMd5Leak() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        InfrastructureConfigDeleteResult outcome = new InfrastructureConfigDeleteResult(
                "n-qa", "DEFAULT_GROUP", "a.properties",
                "0a1b2c3d4e5f60718293a4b5c6d7e8f9", 123L);
        when(service.deleteConfig(any(InfrastructureConfigDeleteRequest.class))).thenReturn(outcome);
        InfrastructureConfigDeleteRequest body = new InfrastructureConfigDeleteRequest();
        body.setNamespaceId("n-qa");
        body.setGroup("DEFAULT_GROUP");
        body.setDataId("a.properties");
        body.setExpectedMd5("d41d8cd98f00b204e9800998ecf8427e");

        ResponseEntity<Result<InfrastructureConfigDeleteResult>> response =
                controller.delete(body, request());

        assertEquals("结果原样进 Result 信封（与 publish 同信封风格）",
                outcome, response.getBody().getData());
        verify(service).deleteConfig(body);
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(captor.capture());
        boolean sawDeleteAction = false;
        for (String resource : captor.getAllValues()) {
            if (resource.contains("CONFIG_DELETE")) {
                sawDeleteAction = true;
            }
            assertFalse("Data ID 走摘要，不进审计串原文", resource.contains("a.properties"));
            assertFalse("expectedMd5 不进审计串（可被用于内容指纹比对）",
                    resource.contains("d41d8cd98f00b204e9800998ecf8427e"));
        }
        assertTrue("审计串应标记动作类型 CONFIG_DELETE，实际=" + captor.getAllValues(),
                sawDeleteAction);
    }

    @Test
    public void deleteRejectsBlankRequiredFieldsAsBadRequest() {
        InfrastructureConfigDeleteRequest body = new InfrastructureConfigDeleteRequest();
        body.setNamespaceId("n-qa");
        body.setDataId("a.properties");
        body.setExpectedMd5(null);
        // expectedMd5 可空=无锁删除（契约位），namespaceId/dataId 缺失才是 400
        try {
            controller.delete(body, request());
        } catch (BizException expectedNullMd5IsLegal) {
            throw new AssertionError("expectedMd5=null 是契约内形态，不该 400", expectedNullMd5IsLegal);
        } catch (Exception ex) {
            // service mock 未 stub 时返回 null 也算走通——关键是不因缺 expectedMd5 拒绝
        }

        assertThrows("缺 dataId → 400", BizException.class,
                () -> controller.delete(bodyOf("n-qa", "G", " "), request()));
        assertThrows("缺 namespaceId → 400", BizException.class,
                () -> controller.delete(bodyOf(" ", "G", "a.properties"), request()));
        assertThrows("body 缺失 → 400", BizException.class,
                () -> controller.delete(null, request()));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void publishAuditRowsNowCarryOpTypeForTheConsoleContract() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        when(publishAuditService.hasInternalStore()).thenReturn(true);
        when(publishAuditService.listPublishAudit(anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(Collections.singletonList(
                        new JdbcConfigPublishAuditStore.PublishAuditRecord(
                                1000L, "n-qa", "G1", "app.properties", "md5-1", "alice",
                                true, null,
                                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE)));

        ResponseEntity<Result<Map<String, Object>>> response =
                controller.publishAudit("n-qa", "G1", "app.properties", 1, 10, request());

        List<Map<String, Object>> records =
                (List<Map<String, Object>>) response.getBody().getData().get("records");
        assertEquals("opType 字段必须在出参（W-F3 前端契约：PUBLISH/DELETE 二值）",
                InfrastructureConfigPublishAuditService.OP_TYPE_DELETE,
                records.get(0).get("opType"));
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private static InfrastructureConfigDeleteRequest bodyOf(
            String namespaceId, String group, String dataId) {
        InfrastructureConfigDeleteRequest body = new InfrastructureConfigDeleteRequest();
        body.setNamespaceId(namespaceId);
        body.setGroup(group);
        body.setDataId(dataId);
        return body;
    }

    private static jakarta.servlet.http.HttpServletRequest request() {
        return new InfrastructureRequestFieldGuardTestsFakeRequest();
    }

    /** 最小假请求（字段守卫只查参数名集合）。 */
    private static final class InfrastructureRequestFieldGuardTestsFakeRequest
            extends org.springframework.mock.web.MockHttpServletRequest {
        private InfrastructureRequestFieldGuardTestsFakeRequest() {
            super("POST", "/api/infrastructure/config-center/delete");
        }
    }
}

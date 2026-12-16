package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigRollbackResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigRollbackRequest;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;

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
 * POST /api/infrastructure/config-center/rollback（2026-11-22 一键回滚）的端点行为锁：
 * <ul>
 *   <li>与 /publish、/delete 完全对称：POST 动词 + 双权（view AND write——滚的人必须先能看，
 *       取不到原文与 ETag 构造不出合法的 expectedMd5）；</li>
 *   <li>body 守卫：namespaceId/dataId/nid/expectedMd5 必填 400（回滚是覆盖写，
 *       expectedMd5 没有 delete 的「可空=无锁」契约位）；</li>
 *   <li>审计串 CONFIG_ROLLBACK、坐标走摘要 + nid（版本号可进审计串），
 *       expectedMd5 不进审计串。</li>
 * </ul>
 * 直接调 controller 方法（判例同 InfrastructureConfigCenterDeleteEndpointTests）。
 */
public class InfrastructureConfigCenterRollbackEndpointTest {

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
    public void rollbackEndpointIsPostWithBothViewAndWriteAuthorities() throws Exception {
        Method rollback = InfrastructureConfigCenterController.class
                .getDeclaredMethod("rollback",
                        InfrastructureConfigRollbackRequest.class, jakarta.servlet.http.HttpServletRequest.class);
        PostMapping post = rollback.getAnnotation(PostMapping.class);
        assertNotNull("rollback 必须是 POST（写动作不得挂在 GET/DELETE 动词上——与 /publish、/delete 对称）",
                post);
        assertEquals("/rollback", post.value()[0]);
        PreAuthorize guard = rollback.getAnnotation(PreAuthorize.class);
        assertNotNull("rollback 缺少权限注解", guard);
        assertTrue("滚的人必须先能看（取不到原文与 ETag 构造不出 expectedMd5）",
                guard.value().contains("infra:config:view"));
        assertTrue("写权限点必须是独立的 infra:config:write（与 publish/delete 同权）",
                guard.value().contains("infra:config:write"));
    }

    @Test
    public void rollbackDelegatesToServiceAndAuditCarriesActionWithoutMd5Leak() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        InfrastructureConfigRollbackResult outcome = new InfrastructureConfigRollbackResult(
                "n-qa", "DEFAULT_GROUP", "a.properties", 101L,
                "0a1b2c3d4e5f60718293a4b5c6d7e8f9", 123L);
        when(service.rollback(any(InfrastructureConfigRollbackRequest.class))).thenReturn(outcome);
        InfrastructureConfigRollbackRequest body = new InfrastructureConfigRollbackRequest();
        body.setNamespaceId("n-qa");
        body.setGroup("DEFAULT_GROUP");
        body.setDataId("a.properties");
        body.setNid(101L);
        body.setExpectedMd5("d41d8cd98f00b204e9800998ecf8427e");

        ResponseEntity<Result<InfrastructureConfigRollbackResult>> response =
                controller.rollback(body, request());

        assertEquals("结果原样进 Result 信封（与 publish/delete 同信封风格）",
                outcome, response.getBody().getData());
        verify(service).rollback(body);
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(captor.capture());
        boolean sawRollbackAction = false;
        boolean sawNid = false;
        for (String resource : captor.getAllValues()) {
            if (resource.contains("CONFIG_ROLLBACK")) {
                sawRollbackAction = true;
            }
            if (resource.contains("nid=101")) {
                sawNid = true;
            }
            assertFalse("Data ID 走摘要，不进审计串原文", resource.contains("a.properties"));
            assertFalse("expectedMd5 不进审计串（可被用于内容指纹比对）",
                    resource.contains("d41d8cd98f00b204e9800998ecf8427e"));
        }
        assertTrue("审计串应标记动作类型 CONFIG_ROLLBACK，实际=" + captor.getAllValues(),
                sawRollbackAction);
        assertTrue("nid 是版本号（非凭据/非原文），应进审计串供对账", sawNid);
    }

    @Test
    public void rollbackRejectsBlankRequiredFieldsAsBadRequest() {
        assertThrows("缺 nid → 400（无版本语义）", BizException.class,
                () -> controller.rollback(bodyOf("n-qa", "G", "a.properties", null,
                        "d41d8cd98f00b204e9800998ecf8427e"), request()));
        assertThrows("nid ≤ 0 → 400", BizException.class,
                () -> controller.rollback(bodyOf("n-qa", "G", "a.properties", 0L,
                        "d41d8cd98f00b204e9800998ecf8427e"), request()));
        assertThrows("缺 expectedMd5 → 400（回滚无「可空=无锁」契约位）", BizException.class,
                () -> controller.rollback(bodyOf("n-qa", "G", "a.properties", 101L,
                        " "), request()));
        assertThrows("缺 dataId → 400", BizException.class,
                () -> controller.rollback(bodyOf("n-qa", "G", " ", 101L,
                        "d41d8cd98f00b204e9800998ecf8427e"), request()));
        assertThrows("缺 namespaceId → 400", BizException.class,
                () -> controller.rollback(bodyOf(" ", "G", "a.properties", 101L,
                        "d41d8cd98f00b204e9800998ecf8427e"), request()));
        assertThrows("body 缺失 → 400", BizException.class,
                () -> controller.rollback(null, request()));
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private static InfrastructureConfigRollbackRequest bodyOf(
            String namespaceId, String group, String dataId, Long nid, String expectedMd5) {
        InfrastructureConfigRollbackRequest body = new InfrastructureConfigRollbackRequest();
        body.setNamespaceId(namespaceId);
        body.setGroup(group);
        body.setDataId(dataId);
        body.setNid(nid);
        body.setExpectedMd5(expectedMd5);
        return body;
    }

    private static jakarta.servlet.http.HttpServletRequest request() {
        return new InfrastructureRequestFieldGuardTestsFakeRequest();
    }

    /** 最小假请求（字段守卫只查参数名集合）。 */
    private static final class InfrastructureRequestFieldGuardTestsFakeRequest
            extends org.springframework.mock.web.MockHttpServletRequest {
        private InfrastructureRequestFieldGuardTestsFakeRequest() {
            super("POST", "/api/infrastructure/config-center/rollback");
        }
    }
}

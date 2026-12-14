package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAccessScope;
import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigReferencingResourcesVO;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GET /api/infrastructure/config-center/referencing-resources（2026-11-22 配置→资源反查）
 * 的端点行为锁（判例同 InfrastructureConfigCenterRollbackEndpointTest，直接调方法）：
 * <ul>
 *   <li>GET 动词 + infra:config:view 权限点（本控制器读路径一致；资源侧读权限经
 *       AccessScope 双判下沉服务层——控制器只负责装判据，不在此判 403）；</li>
 *   <li>dataId 缺/空白 → 400；limit 钳制（≤0 回落 20、超 50 收敛 50）；</li>
 *   <li>坐标（dataId 原文）绝不进审计串——走 digestKeyword 摘要；</li>
 *   <li>安全上下文的资源读权限串如实装进 AccessScope 透传服务层。</li>
 * </ul>
 */
public class InfrastructureConfigCenterReferencingResourcesEndpointTest {

    private InfrastructureConfigCenterService service;
    private InfrastructureAuditEnrichment enrichment;
    private InfrastructureAuditDigestService digestService;
    private InfrastructureConfigPublishAuditService publishAuditService;
    private InfrastructureConfigCenterController controller;

    @org.junit.Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        enrichment = mock(InfrastructureAuditEnrichment.class);
        digestService = mock(InfrastructureAuditDigestService.class);
        publishAuditService = mock(InfrastructureConfigPublishAuditService.class);
        controller = new InfrastructureConfigCenterController(
                service, enrichment, digestService, publishAuditService);
    }

    @Test
    public void endpointIsGetWithConfigViewAuthority() throws Exception {
        Method method = InfrastructureConfigCenterController.class.getDeclaredMethod(
                "referencingResources", String.class, String.class, String.class,
                int.class, jakarta.servlet.http.HttpServletRequest.class);
        GetMapping get = method.getAnnotation(GetMapping.class);
        assertNotNull("referencing-resources 必须是 GET（只读反查）", get);
        assertEquals("/referencing-resources", get.value()[0]);
        PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
        assertNotNull("缺权限注解", guard);
        assertTrue("权限点必须钉 infra:config:view（资源侧读权限经 AccessScope 双判下沉服务层）",
                guard.value().contains("infra:config:view"));
    }

    @Test
    public void blankDataIdIsRejectedAsBadRequest() {
        assertThrows("空白 dataId → 400（没有精确匹配语义）", BizException.class,
                () -> controller.referencingResources(
                        "n-qa", "G", " ", 20, request()));
        verify(service, org.mockito.Mockito.never()).listReferencingResources(
                any(), any(), any(), anyInt(), any());
    }

    @Test
    public void clampsLimitAndDelegatesWithAccessScopeFromSecurityContext() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        InfrastructureConfigReferencingResourcesVO outcome =
                InfrastructureConfigReferencingResourcesVO.inaccessible();
        when(service.listReferencingResources(any(), any(), any(), anyInt(), any()))
                .thenReturn(outcome);
        withAuthorities("infra:config:view", "infra:resource-locator:view");

        ResponseEntity<Result<InfrastructureConfigReferencingResourcesVO>> response =
                controller.referencingResources(
                        "n-qa", "DEFAULT_GROUP", "a.properties", 500, request());

        assertEquals("结果原样进 Result 信封", outcome, response.getBody().getData());
        ArgumentCaptor<Integer> limitCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<InfrastructureAccessScope> scopeCaptor =
                ArgumentCaptor.forClass(InfrastructureAccessScope.class);
        verify(service).listReferencingResources(
                eq("n-qa"), eq("DEFAULT_GROUP"), eq("a.properties"),
                limitCaptor.capture(), scopeCaptor.capture());
        assertEquals("limit 超 50 收敛到 50（REST 侧收敛不 400，search-content 同档）",
                Integer.valueOf(50), limitCaptor.getValue());
        assertTrue("安全上下文的资源读权限串必须装进 AccessScope（资源侧双判判据）",
                scopeCaptor.getValue().isViewAllowed());
    }

    @Test
    public void auditCarriesActionWithDigestInsteadOfRawDataId() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        when(service.listReferencingResources(any(), any(), any(), anyInt(), any()))
                .thenReturn(InfrastructureConfigReferencingResourcesVO.inaccessible());

        controller.referencingResources("n-qa", "G", "a.properties", 20, request());

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(captor.capture());
        boolean sawAction = false;
        for (String resource : captor.getAllValues()) {
            if (resource.contains("CONFIG_REFERENCING_RESOURCES")) {
                sawAction = true;
            }
            assertFalse("Data ID 走摘要，不进审计串原文", resource.contains("a.properties"));
        }
        assertTrue("审计串应标记动作类型 CONFIG_REFERENCING_RESOURCES，实际=" + captor.getAllValues(),
                sawAction);
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    /** 往安全上下文塞权限串（accessScope 的取数源；用完清理防串台）。 */
    private static void withAuthorities(String... authorities) {
        java.util.List<GrantedAuthority> granted = new java.util.ArrayList<>();
        for (String authority : authorities) {
            granted.add(new SimpleGrantedAuthority(authority));
        }
        Authentication authentication = mock(Authentication.class);
        when(authentication.getAuthorities()).thenAnswer(invocation -> granted);
        SecurityContext context = new SecurityContextImpl();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }

    @org.junit.After
    public void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static jakarta.servlet.http.HttpServletRequest request() {
        return new FakeRequest();
    }

    /** 最小假请求（字段守卫只查参数名集合）。 */
    private static final class FakeRequest
            extends org.springframework.mock.web.MockHttpServletRequest {
        private FakeRequest() {
            super("GET", "/api/infrastructure/config-center/referencing-resources");
        }
    }
}

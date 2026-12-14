package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureConfigHistoryDiffVO;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * GET /api/infrastructure/config-center/diff-history（2026-11-22 回滚安全链最后一块）
 * 的端点行为锁：
 * <ul>
 *   <li>GET 动词 + 只读权限点 {@code infra:config:view}（与其余读路径 /diff、/history、
 *       /history-content 一致——能看配置原文才谈得上比对历史版本）；</li>
 *   <li>fromNid/toNid 必填（数字 nid 或 {@code current} 哨兵），空白 400；
 *       非法形态由 service 归一裁决（BizException→400）；</li>
 *   <li>审计串 CONFIG_DIFF_HISTORY：坐标走摘要，fromNid/toNid 是版本号可进审计串
 *       （与 /history-content 的 nid 同判例），diff 行文本绝不进审计串。</li>
 * </ul>
 * 直接调 controller 方法（判例同 InfrastructureConfigCenterRollbackEndpointTest）。
 */
public class InfrastructureConfigCenterDiffHistoryEndpointTest {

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
    public void diffHistoryEndpointIsGetWithViewAuthorityOnly() throws Exception {
        Method diffHistory = InfrastructureConfigCenterController.class
                .getDeclaredMethod("diffHistory",
                        String.class, String.class, String.class, String.class, String.class,
                        jakarta.servlet.http.HttpServletRequest.class);
        GetMapping get = diffHistory.getAnnotation(GetMapping.class);
        assertNotNull("diff-history 必须是 GET（只读比对，不挂在写动词上）", get);
        assertEquals("/diff-history", get.value()[0]);
        PreAuthorize guard = diffHistory.getAnnotation(PreAuthorize.class);
        assertNotNull("diff-history 缺少权限注解", guard);
        assertTrue("读路径与其余配置读端点同权（infra:config:view）",
                guard.value().contains("infra:config:view"));
        assertFalse("只读端点不得要求写权限（写权限是 /rollback 的事——先看清再滚是两步）",
                guard.value().contains("infra:config:write"));
    }

    @Test
    public void diffHistoryDelegatesToServiceWithCurrentSentinelAndAuditsCoordinatesOnly() {
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=abc");
        InfrastructureConfigHistoryDiffVO outcome = InfrastructureConfigHistoryDiffVO.builder()
                .namespaceId("n-qa").group("DEFAULT_GROUP").dataId("a.properties")
                .fromNid("current").toNid("101")
                .fromMd5("aaa").toMd5("bbb")
                .fromSizeBytes(10L).toSizeBytes(12L)
                .addedLines(1).removedLines(0).changedLines(2)
                .identical(false).truncated(false).masked(false)
                .lines(java.util.Collections.<io.github.dengmeiluan.infra.vo.InfrastructureConfigDiffVO.DiffLineVO>emptyList())
                .build();
        when(service.diffHistory(eq("n-qa"), eq("DEFAULT_GROUP"), eq("a.properties"),
                eq("current"), eq("101"))).thenReturn(outcome);

        ResponseEntity<Result<InfrastructureConfigHistoryDiffVO>> response =
                controller.diffHistory("n-qa", "DEFAULT_GROUP", "a.properties",
                        "current", "101", request());

        assertEquals("结果原样进 Result 信封（与 /history-content 同信封风格）",
                outcome, response.getBody().getData());
        verify(service).diffHistory("n-qa", "DEFAULT_GROUP", "a.properties", "current", "101");
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(captor.capture());
        boolean sawAction = false;
        boolean sawNids = false;
        for (String resource : captor.getAllValues()) {
            if (resource.contains("CONFIG_DIFF_HISTORY")) {
                sawAction = true;
            }
            if (resource.contains("fromNid=current") && resource.contains("toNid=101")) {
                sawNids = true;
            }
            assertFalse("Data ID 走摘要，不进审计串原文", resource.contains("a.properties"));
        }
        assertTrue("审计串应标记动作类型 CONFIG_DIFF_HISTORY，实际=" + captor.getAllValues(),
                sawAction);
        assertTrue("fromNid/toNid 是版本号（非凭据/非原文），应进审计串供对账", sawNids);
    }

    @Test
    public void diffHistoryRejectsBlankNidsAsBadRequest() {
        assertThrows("fromNid 空白 → 400（无版本语义）", BizException.class,
                () -> controller.diffHistory("n-qa", "G", "a.properties", " ", "101", request()));
        assertThrows("toNid 空白 → 400", BizException.class,
                () -> controller.diffHistory("n-qa", "G", "a.properties", "101", null, request()));
    }

    @Test
    public void diffHistoryPassesMalformedNidsThroughToServiceNormalizer() {
        // 非法形态（非数字非哨兵）的裁决收敛在 service 的归一器（BizException→400）——
        // 端点只兜「空白」这一层，两层同码不同责
        when(service.diffHistory(any(), any(), any(), any(), any()))
                .thenThrow(new BizException("fromNid 非法"));
        assertThrows(BizException.class,
                () -> controller.diffHistory("n-qa", "G", "a.properties", "abc", "101", request()));
    }

    // ── 夹具 ──────────────────────────────────────────────────────────────

    private static jakarta.servlet.http.HttpServletRequest request() {
        return new DiffHistoryFakeRequest();
    }

    /** 最小假请求（字段守卫只查参数名集合；直接方法调用不走参数绑定）。 */
    private static final class DiffHistoryFakeRequest
            extends org.springframework.mock.web.MockHttpServletRequest {
        private DiffHistoryFakeRequest() {
            super("GET", "/api/infrastructure/config-center/diff-history");
        }
    }
}

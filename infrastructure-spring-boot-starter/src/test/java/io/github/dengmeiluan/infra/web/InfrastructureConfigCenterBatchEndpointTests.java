package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureAuditDigestService;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigBatchResult;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigCenterService;
import io.github.dengmeiluan.infra.configcenter.InfrastructureConfigDeleteResult;
import io.github.dengmeiluan.infra.core.InfrastructureConfigPublishAuditService;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigBatchPublishRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigDeleteRequest;
import io.github.dengmeiluan.infra.dto.InfrastructureConfigPublishRequest;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置批量写端点（2026-11-23）：POST + 双权、空/超限 400、逐条 CAS 结果对账、
 * 审计只留动作与计数（Data ID 摘要，绝不回显全文）。
 */
public class InfrastructureConfigCenterBatchEndpointTests {

    private InfrastructureConfigCenterService service;
    private InfrastructureAuditEnrichment enrichment;
    private InfrastructureConfigCenterController controller;

    @Before
    public void setUp() {
        service = mock(InfrastructureConfigCenterService.class);
        enrichment = mock(InfrastructureAuditEnrichment.class);
        InfrastructureAuditDigestService digestService = mock(InfrastructureAuditDigestService.class);
        when(digestService.digestKeyword(anyString())).thenReturn("c-q=digest");
        controller = new InfrastructureConfigCenterController(
                service, enrichment, digestService, mock(InfrastructureConfigPublishAuditService.class));
    }

    @Test
    public void batchEndpointsArePostWithViewAndWriteAuthorities() throws Exception {
        for (String name : new String[]{"batchDelete", "batchPublish"}) {
            Method method = null;
            for (Method candidate : InfrastructureConfigCenterController.class.getDeclaredMethods()) {
                if (candidate.getName().equals(name)) {
                    method = candidate;
                    break;
                }
            }
            assertNotNull(name + " 端点缺失", method);
            PostMapping post = method.getAnnotation(PostMapping.class);
            assertNotNull(name + " 必须 POST", post);
            assertTrue(name + " 路径必须是 /" + (name.equals("batchDelete") ? "batch-delete" : "batch-publish"),
                    String.valueOf(post.value()[0]).contains(name.equals("batchDelete") ? "batch-delete" : "batch-publish"));
            PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
            assertNotNull(name + " 缺权限注解", guard);
            assertTrue(name + " 必须 view AND write", guard.value().contains("infra:config:view")
                    && guard.value().contains("infra:config:write"));
        }
    }

    @Test
    public void batchDeleteReportsPartialSuccessPerItemWithoutLeakingContent() {
        InfrastructureConfigBatchDeleteRequest body = new InfrastructureConfigBatchDeleteRequest();
        List<InfrastructureConfigDeleteRequest> items = new ArrayList<InfrastructureConfigDeleteRequest>();
        items.add(deleteItem("n", "G", "ok.properties", "m1"));
        items.add(deleteItem("n", "G", "conflict.properties", "m2"));
        items.add(deleteItem(" ", "G", "bad.properties", null));
        body.setItems(items);
        when(service.deleteConfig(any(InfrastructureConfigDeleteRequest.class)))
                .thenReturn(new InfrastructureConfigDeleteResult("n", "G", "ok.properties", "md5", 1L))
                .thenThrow(new InfrastructureConfigCenterException(InfrastructureConfigCenterErrorCode.DELETE_CONFLICT));

        ResponseEntity<Result<InfrastructureConfigBatchResult>> response =
                controller.batchDelete(body, request());

        InfrastructureConfigBatchResult result = response.getBody().getData();
        assertEquals(3, result.getTotal());
        assertEquals(1, result.getSucceeded());
        assertEquals(2, result.getFailed());
        assertTrue("第一条成功", result.getResults().get(0).isSuccess());
        assertNull("成功条不带错误码", result.getResults().get(0).getCode());
        assertTrue("第二条应是 DELETE_CONFLICT",
                result.getResults().get(1).getCode().contains("CONFLICT"));
        assertTrue("第三条缺 namespaceId 是 INVALID_REQUEST",
                result.getResults().get(2).getCode().contains("INVALID"));
        verify(service, times(2)).deleteConfig(any(InfrastructureConfigDeleteRequest.class));

        ArgumentCaptor<String> audits = ArgumentCaptor.forClass(String.class);
        verify(enrichment, atLeastOnce()).setResource(audits.capture());
        for (String audit : audits.getAllValues()) {
            assertFalse("批量审计不得回显 Data ID 原文", audit.contains("ok.properties"));
            assertFalse("批量审计不得回显原文/内容", audit.contains("secret-content"));
        }
        assertTrue("批量动作名 CONFIG_BATCH_DELETE",
                audits.getAllValues().toString().contains("CONFIG_BATCH_DELETE"));
    }

    @Test
    public void batchPublishRejectsEmptyOrOverLimitAndReportsItems() {
        assertThrows("空 items → 400", BizException.class,
                () -> controller.batchPublish(new InfrastructureConfigBatchPublishRequest(), request()));

        InfrastructureConfigBatchPublishRequest tooMany = new InfrastructureConfigBatchPublishRequest();
        List<InfrastructureConfigPublishRequest> many = new ArrayList<InfrastructureConfigPublishRequest>();
        for (int i = 0; i < 21; i++) {
            InfrastructureConfigPublishRequest item = new InfrastructureConfigPublishRequest();
            item.setNamespaceId("n");
            item.setDataId("d" + i);
            item.setContent("c");
            item.setBaseMd5("m");
            many.add(item);
        }
        tooMany.setItems(many);
        assertThrows("超 20 条 → 400", BizException.class,
                () -> controller.batchPublish(tooMany, request()));

        InfrastructureConfigBatchPublishRequest body = new InfrastructureConfigBatchPublishRequest();
        List<InfrastructureConfigPublishRequest> items = new ArrayList<InfrastructureConfigPublishRequest>();
        InfrastructureConfigPublishRequest ok = new InfrastructureConfigPublishRequest();
        ok.setNamespaceId("n");
        ok.setGroup("G");
        ok.setDataId("ok.properties");
        ok.setContent("content");
        ok.setBaseMd5("m");
        items.add(ok);
        InfrastructureConfigPublishRequest conflict = new InfrastructureConfigPublishRequest();
        conflict.setNamespaceId("n");
        conflict.setGroup("G");
        conflict.setDataId("conflict.properties");
        conflict.setContent("content");
        conflict.setBaseMd5("m");
        items.add(conflict);
        body.setItems(items);
        when(service.publish(any(InfrastructureConfigPublishRequest.class)))
                .thenReturn(null)
                .thenThrow(new InfrastructureConfigCenterException(InfrastructureConfigCenterErrorCode.PUBLISH_CONFLICT));

        InfrastructureConfigBatchResult result = controller.batchPublish(body, request()).getBody().getData();
        assertEquals(2, result.getTotal());
        assertEquals(1, result.getSucceeded());
        assertEquals(1, result.getFailed());
        assertTrue(result.getResults().get(1).getCode().contains("CONFLICT"));
    }

    private static InfrastructureConfigDeleteRequest deleteItem(
            String namespaceId, String group, String dataId, String expectedMd5) {
        InfrastructureConfigDeleteRequest item = new InfrastructureConfigDeleteRequest();
        item.setNamespaceId(namespaceId);
        item.setGroup(group);
        item.setDataId(dataId);
        item.setExpectedMd5(expectedMd5);
        return item;
    }

    private static jakarta.servlet.http.HttpServletRequest request() {
        return new org.springframework.mock.web.MockHttpServletRequest(
                "POST", "/api/infrastructure/config-center/batch-delete");
    }
}

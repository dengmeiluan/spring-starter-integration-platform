package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.dto.InfrastructurePlatformLinkBatchDeleteRequest;
import io.github.dengmeiluan.infra.platform.InfrastructurePlatformLinkService;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructurePlatformLinkBatchDeleteVO;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** 平台链接批量删除：POST + config 权限、逐条结果、部分失败不连坐。 */
public class InfrastructurePlatformLinkBatchEndpointTests {

    private InfrastructurePlatformLinkService service;
    private InfrastructurePlatformLinkController controller;

    @Before
    public void setUp() {
        service = mock(InfrastructurePlatformLinkService.class);
        controller = new InfrastructurePlatformLinkController(service, mock(InfrastructureAuditEnrichment.class));
    }

    @Test
    public void batchDeleteIsPostWithConfigAuthority() throws Exception {
        Method method = null;
        for (Method candidate : InfrastructurePlatformLinkController.class.getDeclaredMethods()) {
            if (candidate.getName().equals("batchDelete")) {
                method = candidate;
                break;
            }
        }
        assertNotNull("batchDelete 端点缺失", method);
        PostMapping post = method.getAnnotation(PostMapping.class);
        assertNotNull("批量删除必须 POST", post);
        assertTrue(String.valueOf(post.value()[0]).contains("batch-delete"));
        PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
        assertNotNull("缺权限注解", guard);
        assertTrue(guard.value().contains("infra:resource-locator:config"));
    }

    @Test
    public void batchDeleteReportsPartialSuccessPerId() {
        InfrastructurePlatformLinkBatchDeleteRequest body = new InfrastructurePlatformLinkBatchDeleteRequest();
        body.setIds(Arrays.asList(1L, 2L, null));
        doThrow(new BizException("平台链接不存在")).when(service).delete(2L);

        ResponseEntity<Result<InfrastructurePlatformLinkBatchDeleteVO>> response =
                controller.batchDelete(body, new org.springframework.mock.web.MockHttpServletRequest(
                        "POST", "/api/infrastructure/platform-links/batch-delete"));
        InfrastructurePlatformLinkBatchDeleteVO result = response.getBody().getData();

        assertEquals(3, result.getTotal());
        assertEquals(1, result.getSucceeded());
        assertEquals(2, result.getFailed());
        assertTrue(result.getResults().get(0).isSuccess());
        assertTrue(result.getResults().get(1).getCode().contains("不存在"));
        assertTrue(result.getResults().get(2).getCode().contains("INVALID"));
        verify(service, times(2)).delete(anyLong());
    }

    @Test
    public void batchDeleteRejectsEmptyAndOverLimit() {
        assertThrows(BizException.class, () -> controller.batchDelete(
                new InfrastructurePlatformLinkBatchDeleteRequest(),
                new org.springframework.mock.web.MockHttpServletRequest("POST", "/x")));
        InfrastructurePlatformLinkBatchDeleteRequest tooMany =
                new InfrastructurePlatformLinkBatchDeleteRequest();
        Long[] ids = new Long[21];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = (long) i;
        }
        tooMany.setIds(Arrays.asList(ids));
        assertThrows(BizException.class, () -> controller.batchDelete(
                tooMany, new org.springframework.mock.web.MockHttpServletRequest("POST", "/x")));
    }
}

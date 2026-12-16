package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 异常文案透传（2026-11-28）：handler 此前固定用 {@code code.getSafeMessage()}，
 * 把异常里追加的上下文（「是哪一项没登记」）整段丢掉——前端永远只看到笼统提示。
 * 这条测试钉住「detail 必须出现在 HTTP 响应体」。
 */
class InfrastructureExceptionHandlerMessageTest {

    private static InfrastructureExceptionHandler handler() {
        return new InfrastructureExceptionHandler(
                org.mockito.Mockito.mock(
                        io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment.class));
    }

    @Test
    void detailReachesResponseBodyWithSameCodeAndStatus() {
        InfrastructureCatalogException ex = new InfrastructureCatalogException(
                InfrastructureCatalogErrorCode.SOURCE_DISABLED,
                "未找到可刷新的来源（provider=ALIYUN, product=ROCKETMQ）");

        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler().handleInfrastructureCatalogException(ex);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode(),
                "状态码由错误码决定，不因附加说明变化");
        Result<InfrastructureErrorVO> body = response.getBody();
        assertNotNull(body);
        InfrastructureErrorVO vo = body.getData();
        assertEquals("SOURCE_DISABLED", vo.getErrorCode(), "码不变，前端判据不受影响");
        assertTrue(vo.getMessage().contains("provider=ALIYUN"),
                "上下文必须到达前端，实际=" + vo.getMessage());
        assertTrue(body.getMessage().contains("provider=ALIYUN"),
                "外层 Result.message 同源，避免两处不一致");
    }

    @Test
    void legacyExceptionWithoutDetailKeepsSafeMessage() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler().handleInfrastructureCatalogException(
                        new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));

        InfrastructureErrorVO vo = response.getBody().getData();
        assertEquals(InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND.getSafeMessage(),
                vo.getMessage(), "没有上下文时保持原样，既有调用方不受影响");
        assertFalse(vo.getMessage().contains("："), "不得凭空追加分隔符");
    }
}

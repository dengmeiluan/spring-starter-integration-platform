package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * F3 enrichment errorCode 通道：starter 自带 Advice 接管 infra 异常后，宿主
 * GlobalExceptionHandler 的 AuditContext.setErrorCode 喂码点经
 * InfrastructureAuditEnrichment.setErrorCode 续接（CatalogException →
 * errorCode.name()；AccessDeniedException → SCOPE_FORBIDDEN；BizException
 * 按其错误码形态即 message；Spring MVC 绑定异常（含 @Valid 校验失败）
 * → INVALID_REQUEST），且响应契约不变。注意与
 * InfrastructureErrorCodeExtractorImpl 分工不同而非映射一致：extractor 供宿主
 * 审计切面兜底提取、对 BizException 返回 null；本 Advice 在异常处理点直写
 * 审计上下文。
 */
class InfrastructureExceptionHandlerTest {

    private final InfrastructureAuditEnrichment enrichment =
            mock(InfrastructureAuditEnrichment.class);
    private final InfrastructureExceptionHandler handler =
            new InfrastructureExceptionHandler(enrichment);

    @Test
    void catalogExceptionFeedsCatalogErrorCodeName() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInfrastructureCatalogException(
                        new InfrastructureCatalogException(
                                InfrastructureCatalogErrorCode.RESOURCE_NOT_FOUND));

        verify(enrichment).setErrorCode("RESOURCE_NOT_FOUND");
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("RESOURCE_NOT_FOUND", response.getBody().getData().getErrorCode());
    }

    @Test
    void bizExceptionFeedsItsMessageAsErrorCode() {
        Result<Void> result =
                handler.handleBizException(new BizException("PERMISSION_DENIED"));

        verify(enrichment).setErrorCode("PERMISSION_DENIED");
        assertEquals(400, result.getCode());
        assertEquals("PERMISSION_DENIED", result.getMessage());
    }

    @Test
    void accessDeniedFeedsScopeForbidden() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleAccessDenied(new AccessDeniedException("denied"));

        verify(enrichment).setErrorCode("SCOPE_FORBIDDEN");
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals("SCOPE_FORBIDDEN", response.getBody().getData().getErrorCode());
    }

    @Test
    void missingParameterFeedsInvalidRequest() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInvalidRequestBinding(
                        new MissingServletRequestParameterException(
                                "structureStatuses", "java.util.List"));

        verify(enrichment).setErrorCode("INVALID_REQUEST");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
    }

    @Test
    void typeMismatchFeedsInvalidRequestWithoutEchoingRawValue() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInvalidRequestBinding(
                        new MethodArgumentTypeMismatchException(
                                "STRUCTURE_CONSISTENT", String.class, "structureStatuses",
                                null, new IllegalArgumentException("mismatch")));

        verify(enrichment).setErrorCode("INVALID_REQUEST");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
        // 安全文案不回显非法值原文（Lombok @Value 访问器为 getMessage()）
        assertFalse(response.getBody().getData().getMessage()
                .contains("STRUCTURE_CONSISTENT"));
    }

    @Test
    void beanValidationFailureFeedsInvalidRequest() {
        ResponseEntity<Result<InfrastructureErrorVO>> response =
                handler.handleInvalidRequestBinding(
                        new MethodArgumentNotValidException(
                                null, new BeanPropertyBindingResult(new Object(), "request")));

        verify(enrichment).setErrorCode("INVALID_REQUEST");
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("INVALID_REQUEST", response.getBody().getData().getErrorCode());
    }

    @Test
    void adviceOrderBeatsHostCatchAll() {
        // 1.0.6：宿主裸 catch-all @ExceptionHandler(Exception.class) 注册序先于本 advice 时，
        // 域码分层整体失效（响应体无 data.errorCode，前端无码可归因——quotehub 本地实测：
        // ROCKETMQ topic-config 的 UNSUPPORTED_RESOURCE_TYPE 被包成 HTTP 200 + code=500）。
        // 钉死：本 advice 必须显式 @Order 且优先级高于 Spring 默认（LOWEST_PRECEDENCE）。
        org.springframework.core.annotation.Order order =
                InfrastructureExceptionHandler.class.getAnnotation(
                        org.springframework.core.annotation.Order.class);
        assertNotNull(order, "advice must declare @Order to beat host catch-all");
        assertTrue(order.value() < org.springframework.core.Ordered.LOWEST_PRECEDENCE,
                "advice order must precede host default");
    }
}

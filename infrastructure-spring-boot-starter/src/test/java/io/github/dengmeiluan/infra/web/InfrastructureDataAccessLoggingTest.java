package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.testing.LogCapture;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ResponseEntity;

import jakarta.servlet.http.HttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 数据层异常的留痕与响应契约（2026-11-19）。
 *
 * <p>背景：资源检索的 BM25 索引损坏时，接口 500 但**日志里一条都没有**——
 * 生产上只能靠用户反馈才发现。同时响应体把 `### Error querying database ...`
 * 原文回给了前端（泄露内部结构）。
 *
 * <p>这两条都要被钉住：日志必须有；响应必须是结构化错误码，且**不得**包含 SQL 原文。
 */
class InfrastructureDataAccessLoggingTest {

    private static final String SQL_LEAK = "### Error querying database. Cause: "
            + "org.postgresql.util.PSQLException: ERROR: could not open file \"/43183161-1/data/base/17574/x.1\"";

    @Test
    void dataAccessFailureIsLoggedAndReturnsStructuredCode() {
        InfrastructureAuditEnrichment enrichment = mock(InfrastructureAuditEnrichment.class);
        InfrastructureExceptionHandler handler = new InfrastructureExceptionHandler(enrichment);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/infrastructure/resource-locator/search");

        // 用共享 LogCapture：它管粒级别与 additivity，并保证 close 幂等（见 ciContractTests 的守卫）。
        try (LogCapture capture = LogCapture.of(InfrastructureExceptionHandler.class)) {
            ResponseEntity<Result<InfrastructureErrorVO>> response = handler.handleDataAccess(
                    new DataAccessResourceFailureException(SQL_LEAK), request);

            assertEquals(500, response.getStatusCodeValue(), "数据层异常应为 500");
            InfrastructureErrorVO data = response.getBody() == null ? null : response.getBody().getData();
            assertTrue(data != null, "响应必须带结构化错误体");
            assertEquals(InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE.name(), data.getErrorCode(),
                    "必须给出可归因的错误码");
            assertFalse(String.valueOf(data.getMessage()).contains("could not open file"),
                    "响应不得回显 SQL/存储层原文");

            assertFalse(capture.events().isEmpty(), "数据层异常必须落日志——否则出事后只能从接口反推");
            String formatted = capture.messages().get(0);
            assertTrue(formatted.contains("数据访问失败"), "日志文案应能一眼看出来是哪类失败");
            assertTrue(formatted.contains("/resource-locator/search"), "日志必须带请求路径");
            assertTrue(formatted.contains("DataAccessResourceFailureException"), "日志必须带异常类型");
            // 日志**要**保留技术细节（否则无法判断是存储层损坏还是 SQL 写错），
            // 但只留首行且截断——不把多行报文/堆栈整段写进单条日志。
            assertTrue(formatted.length() < 400, "单条日志应被截断，而不是整段报文");
            assertFalse(formatted.contains("\n"), "不应把多行报文塞进一条日志");

            verify(enrichment).setErrorCode(InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE.name());
        }
    }
}

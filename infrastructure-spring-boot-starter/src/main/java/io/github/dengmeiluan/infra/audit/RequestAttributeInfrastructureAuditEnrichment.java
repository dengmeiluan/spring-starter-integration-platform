package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Starter 默认的请求级审计增强实现：将 resource / outcomeCounts / errorCode 写入当前
 * {@link HttpServletRequest} attribute，供 {@link InfrastructureSecurityDenialAuditFilter}
 * 与 {@link InfraSecurityAuditService} 在响应收口阶段（尤其是 5xx {@code DATA_STORE_UNAVAILABLE}
 * 捕获场景）读取真实领域错误码与资源摘要，避免宿主未自定义 Bean 时静默丢弃并打印启动 WARN。
 */
public class RequestAttributeInfrastructureAuditEnrichment implements InfrastructureAuditEnrichment {

    public static final String ATTR_AUDIT_RESOURCE =
            RequestAttributeInfrastructureAuditEnrichment.class.getName() + ".resource";
    public static final String ATTR_AUDIT_OUTCOME_COUNTS =
            RequestAttributeInfrastructureAuditEnrichment.class.getName() + ".outcomeCounts";
    public static final String ATTR_AUDIT_ERROR_CODE =
            RequestAttributeInfrastructureAuditEnrichment.class.getName() + ".errorCode";

    private static final int MAX_TEXT_LENGTH = 256;

    @Override
    public void setResource(String resource) {
        HttpServletRequest request = currentRequest();
        if (request == null || resource == null) {
            return;
        }
        String sanitized = sanitize(resource);
        if (sanitized != null) {
            request.setAttribute(ATTR_AUDIT_RESOURCE, sanitized);
        }
    }

    @Override
    public void setOutcomeCounts(int candidateCount, int successCount, int failureCount, int timeoutCount) {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return;
        }
        String summary = "candidates=" + candidateCount
                + ";success=" + successCount
                + ";failure=" + failureCount
                + ";timeout=" + timeoutCount;
        request.setAttribute(ATTR_AUDIT_OUTCOME_COUNTS, summary);
    }

    @Override
    public void setErrorCode(String errorCode) {
        recordErrorCode(currentRequest(), errorCode);
    }

    /** 直接向指定 request 写入领域错误码（即使宿主覆写了自定义 Enrichment，也能确保 5xx 审计过滤器读到真实码）。 */
    public static void recordErrorCode(HttpServletRequest request, String errorCode) {
        if (request == null || errorCode == null) {
            return;
        }
        String sanitized = sanitize(errorCode);
        if (sanitized != null) {
            request.setAttribute(ATTR_AUDIT_ERROR_CODE, sanitized);
        }
    }

    public static String getErrorCode(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object attr = request.getAttribute(ATTR_AUDIT_ERROR_CODE);
        return attr instanceof String ? sanitize((String) attr) : null;
    }

    public static String getResource(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object attr = request.getAttribute(ATTR_AUDIT_RESOURCE);
        return attr instanceof String ? sanitize((String) attr) : null;
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes) {
            return ((ServletRequestAttributes) attrs).getRequest();
        }
        return null;
    }

    private static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.length() > MAX_TEXT_LENGTH ? cleaned.substring(0, MAX_TEXT_LENGTH) : cleaned;
    }
}

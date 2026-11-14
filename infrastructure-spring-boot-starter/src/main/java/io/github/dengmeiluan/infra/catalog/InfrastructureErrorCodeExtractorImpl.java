package io.github.dengmeiluan.infra.catalog;

import io.github.dengmeiluan.infra.spi.InfraErrorCodeExtractor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * 宿主审计切面的 errorCode 提取实现：
 * InfrastructureCatalogException → errorCode.name()；AccessDeniedException → SCOPE_FORBIDDEN；其余 null。
 * 与宿主 GlobalExceptionHandler 的 AuditContext.setErrorCode 赋值点一一对应。
 */
@Component
public class InfrastructureErrorCodeExtractorImpl implements InfraErrorCodeExtractor {

    @Override
    public String extractErrorCode(Throwable t) {
        if (t instanceof InfrastructureCatalogException) {
            return ((InfrastructureCatalogException) t).getErrorCode().name();
        }
        if (t instanceof AccessDeniedException) {
            return InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN.name();
        }
        return null;
    }
}

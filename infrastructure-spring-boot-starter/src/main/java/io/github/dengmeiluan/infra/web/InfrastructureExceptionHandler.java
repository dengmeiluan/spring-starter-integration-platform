package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * starter 自带异常 Advice，仅覆盖 io.github.dengmeiluan.infra.web 下的 controller。
 * 四个 handler 的响应体形状（code/msg/httpStatus/字段名）逐字段平移自宿主
 * GlobalExceptionHandler，JSON 契约不变：basePackages 已限定 infra web 包，
 * 等价于宿主 InfrastructureRequestPath.matches(request) 恒为 true 的分支。
 * 宿主 handler 内的 AuditContext.setErrorCode 喂码点经
 * InfrastructureAuditEnrichment.setErrorCode 续接（F3，构造器注入）：
 * CatalogException → errorCode.name()；BizException → 其 message
 * （错误码形态字符串，如 PERMISSION_DENIED）；AccessDeniedException →
 * SCOPE_FORBIDDEN；Spring MVC 绑定异常（含 @Valid 校验失败）→
 * INVALID_REQUEST。注意与 InfrastructureErrorCodeExtractorImpl 分工不同而非
 * 映射一致：extractor 供宿主审计切面兜底提取（不识别 BizException，返回 null），
 * 本 Advice 在异常处理点直写审计上下文（BizException 喂其 message）。
 * 1.0.6：显式 @Order(HIGHEST_PRECEDENCE)——宿主若注册裸 catch-all
 * @ExceptionHandler(Exception.class)（quotehub 实证），默认同序竞争不定，域码分层会
 * 被遮蔽成 HTTP 200 + code=500 + 无 data.errorCode；钉死后 infra 包异常恒走本 Advice。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "io.github.dengmeiluan.infra.web")
public class InfrastructureExceptionHandler {

    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructureExceptionHandler(InfrastructureAuditEnrichment auditEnrichment) {
        this.auditEnrichment = auditEnrichment;
    }

    @ExceptionHandler(InfrastructureCatalogException.class)
    public ResponseEntity<Result<InfrastructureErrorVO>> handleInfrastructureCatalogException(
            InfrastructureCatalogException ex) {
        auditEnrichment.setErrorCode(ex.getErrorCode().name());
        return infrastructureFailure(ex.getErrorCode());
    }

    @ExceptionHandler(InfrastructureConfigCenterException.class)
    public ResponseEntity<Result<InfrastructureErrorVO>> handleConfigCenterException(
            InfrastructureConfigCenterException ex) {
        // 三个码各自对应一种必须区分的失败；落到通用 BizException 分支会全部变成 400，
        // 前端拿不到稳定码，规格承诺的 404/504 就不成立
        InfrastructureConfigCenterErrorCode code = ex.getErrorCode();
        auditEnrichment.setErrorCode(code.getCode());
        HttpStatus status;
        switch (code) {
            case NAMESPACE_NOT_VISIBLE:
            case CONFIG_NOT_FOUND:
                status = HttpStatus.NOT_FOUND;
                break;
            case DATA_PLANE_TIMEOUT:
                status = HttpStatus.GATEWAY_TIMEOUT;
                break;
            default:
                status = HttpStatus.INTERNAL_SERVER_ERROR;
                break;
        }
        InfrastructureErrorVO data = new InfrastructureErrorVO(code.getCode(), safeMessageOf(code));
        return ResponseEntity.status(status)
                .body(new Result<>(status.value(), data.getMessage(), data));
    }

    /** 安全文案：不带数据面内部异常文本（原始 message 可能含内部地址/凭据线索）。 */
    private static String safeMessageOf(InfrastructureConfigCenterErrorCode code) {
        switch (code) {
            case NAMESPACE_NOT_VISIBLE:
                return "The namespace is not visible";
            case DATA_PLANE_TIMEOUT:
                return "The config data plane timed out";
            case CONFIG_NOT_FOUND:
                return "The config was not found";
            default:
                return "The config center request failed";
        }
    }

    @ExceptionHandler(BizException.class)
    public Result<Void> handleBizException(BizException ex) {
        // BizException 无独立错误码字段，message 即其错误码形态（如 PERMISSION_DENIED）
        auditEnrichment.setErrorCode(ex.getMessage());
        return Result.fail(400, ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Result<InfrastructureErrorVO>> handleAccessDenied(
            AccessDeniedException ex) {
        auditEnrichment.setErrorCode(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN.name());
        return infrastructureFailure(InfrastructureCatalogErrorCode.SCOPE_FORBIDDEN);
    }

    // L3 治本：Spring MVC 绑定异常（非法枚举值/缺参/消息不可读）此前落容器默认
    // 400、无 data.errorCode，前端无码可归因只能走假空态。统一既有 INVALID_REQUEST
    // 码 + 安全文案（infrastructureFailure 不回显非法值原文）；
    // @Valid @RequestBody 校验失败（MethodArgumentNotValidException）亦归此。
    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            BindException.class,
            MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class})
    public ResponseEntity<Result<InfrastructureErrorVO>> handleInvalidRequestBinding(
            Exception ex) {
        auditEnrichment.setErrorCode(InfrastructureCatalogErrorCode.INVALID_REQUEST.name());
        return infrastructureFailure(InfrastructureCatalogErrorCode.INVALID_REQUEST);
    }

    private ResponseEntity<Result<InfrastructureErrorVO>> infrastructureFailure(
            InfrastructureCatalogErrorCode code) {
        HttpStatus status = statusFor(code);
        InfrastructureErrorVO data = new InfrastructureErrorVO(
                code.name(), code.getSafeMessage());
        return ResponseEntity.status(status)
                .body(new Result<>(status.value(), code.getSafeMessage(), data));
    }

    private HttpStatus statusFor(InfrastructureCatalogErrorCode code) {
        switch (code) {
            case INVALID_REQUEST:
            case UNSUPPORTED_RESOURCE_TYPE:
            case SOURCE_REGISTRATION_INVALID:
            case PLATFORM_LINK_INVALID_URL:
                return HttpStatus.BAD_REQUEST;
            case SCOPE_FORBIDDEN:
                return HttpStatus.FORBIDDEN;
            case RESOURCE_NOT_FOUND:
            case PLATFORM_LINK_NOT_FOUND:
            case PLATFORM_LINK_NO_SECRET:
                return HttpStatus.NOT_FOUND;
            case RATE_LIMITED:
                return HttpStatus.TOO_MANY_REQUESTS;
            case CATALOG_NOT_READY:
            case SOURCE_DISABLED:
            case SOURCE_PARTIAL:
            case SOURCE_TIMEOUT:
            case SOURCE_BUSY:
            case SOURCE_DISCOVERY_FAILED:
            case READONLY_CREDENTIAL_REQUIRED:
            case READONLY_VERIFICATION_FAILED:
            case CONSOLE_LINK_UNAVAILABLE:
            case PLATFORM_LINK_SECRET_NOT_CONFIGURED:
                return HttpStatus.SERVICE_UNAVAILABLE;
            default:
                return HttpStatus.INTERNAL_SERVER_ERROR;
        }
    }
}

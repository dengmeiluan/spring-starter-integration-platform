package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.audit.RequestAttributeInfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterErrorCode;
import io.github.dengmeiluan.infra.catalog.InfrastructureConfigCenterException;
import io.github.dengmeiluan.infra.catalog.InfrastructureCatalogException;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.common.Result;
import io.github.dengmeiluan.infra.core.WritableSecretAccessDeniedException;
import io.github.dengmeiluan.infra.spi.InfrastructureAuditEnrichment;
import io.github.dengmeiluan.infra.vo.InfrastructureErrorVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import jakarta.servlet.http.HttpServletRequest;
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

    private static final Logger log = LoggerFactory.getLogger(InfrastructureExceptionHandler.class);

    private final InfrastructureAuditEnrichment auditEnrichment;

    public InfrastructureExceptionHandler(InfrastructureAuditEnrichment auditEnrichment) {
        this.auditEnrichment = auditEnrichment;
    }

    @ExceptionHandler(InfrastructureCatalogException.class)
    public ResponseEntity<Result<InfrastructureErrorVO>> handleInfrastructureCatalogException(
            InfrastructureCatalogException ex) {
        auditEnrichment.setErrorCode(ex.getErrorCode().name());
        // 2026-11-28：此前固定用 code.getSafeMessage()，异常里追加的上下文（如「是哪一项没登记」）
        // 被丢弃，前端永远只看到一句笼统提示。异常 message 由我们自己的代码构造（不含外部输入），
        // 回显它是安全的；为空时回落固定文案。
        String message = ex.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = ex.getErrorCode().getSafeMessage();
        }
        HttpStatus status = statusFor(ex.getErrorCode());
        InfrastructureErrorVO data = new InfrastructureErrorVO(ex.getErrorCode().name(), message);
        return ResponseEntity.status(status).body(new Result<>(status.value(), message, data));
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
            case HISTORY_NOT_AVAILABLE:
                // 409：请求本身没错、资源也存在——是**当前数据面不具备**历史查询能力，
                // 与「没有历史」（404）和「数据面超时」（504）都必须可区分
                status = HttpStatus.CONFLICT;
                break;
            case PUBLISH_CONFLICT:
                // 409：乐观锁冲突——远端内容在「取码」与「发布」之间已被修改，
                // 与 502（数据面拒发）/ 403（生产拒发）都必须可区分，前端据此提示「刷新后重试」
                status = HttpStatus.CONFLICT;
                break;
            case PRODUCTION_PUBLISH_FORBIDDEN:
                // 403：本地策略拒发（生产命名空间默认禁写）——不是数据面的问题
                status = HttpStatus.FORBIDDEN;
                break;
            case PUBLIC_WRITE_FORBIDDEN:
                // 403（2026-11-21 用户红线）：public 共享命名空间无条件禁写——
                // 与 PRODUCTION_PUBLISH_FORBIDDEN 同为本地策略拒绝，且无开关可放行
                status = HttpStatus.FORBIDDEN;
                break;
            case PUBLISH_REJECTED:
                // 502：数据面拒发/发布失败（响应 false 之外的一切失败形态，含 400=CAS 不支持）
                status = HttpStatus.BAD_GATEWAY;
                break;
            case DELETE_CONFLICT:
                // 409（2026-11-21 波10 DELETE 链）：删除的乐观锁冲突——expectedMd5 与远端
                // 当前内容不符，语义同 PUBLISH_CONFLICT（刷新后重试），与 502（拒删）分码
                status = HttpStatus.CONFLICT;
                break;
            case PRODUCTION_DELETE_FORBIDDEN:
                // 403：本地策略拒删（生产命名空间默认禁删，独立开关 allow-delete-production）
                status = HttpStatus.FORBIDDEN;
                break;
            case DELETE_REJECTED:
                // 502：数据面拒删/删除失败（含删后回读兜底发现内容仍在）
                status = HttpStatus.BAD_GATEWAY;
                break;
            case ROLLBACK_CONFLICT:
                // 409（2026-11-22 一键回滚）：回滚的乐观锁冲突——expectedMd5 与远端当前
                // 内容不符，语义同 PUBLISH_CONFLICT（刷新后重试）；分码判例同 DELETE_CONFLICT
                status = HttpStatus.CONFLICT;
                break;
            case PRODUCTION_ROLLBACK_FORBIDDEN:
                // 403：本地策略拒回滚（生产命名空间默认禁写，与发布同门开关
                // allow-publish-production——回滚就是覆盖写，不另设第三开关）
                status = HttpStatus.FORBIDDEN;
                break;
            case MASKED_CONFIG_WRITE_FORBIDDEN:
                // 403（2026-12-08 W3）：含脱敏密钥的配置文件在控制台与 MCP 面只读，
                // 防止使用脱敏内容覆盖真实凭据或误删凭据文件
                status = HttpStatus.FORBIDDEN;
                break;
            default:
                status = HttpStatus.INTERNAL_SERVER_ERROR;
                break;
        }
        InfrastructureErrorVO data = new InfrastructureErrorVO(code.getCode(), safeMessageOf(code));
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (status == HttpStatus.FORBIDDEN) {
            builder.cacheControl(CacheControl.noStore())
                    .header("Pragma", "no-cache");
        }
        return builder.body(new Result<>(status.value(), data.getMessage(), data));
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
            case HISTORY_NOT_AVAILABLE:
                return "Config history is not available on this data plane";
            case PUBLISH_CONFLICT:
                // 语义契约：远端内容已被修改，正确动作是「刷新后重试」而非重发
                return "The remote config has been modified, please refresh and retry";
            case PRODUCTION_PUBLISH_FORBIDDEN:
                return "Publishing to the production namespace is forbidden";
            case PUBLIC_WRITE_FORBIDDEN:
                return "Writing to the public namespace is strictly forbidden";
            case PUBLISH_REJECTED:
                return "The config data plane rejected the publish";
            case DELETE_CONFLICT:
                return "The remote config has been modified, please refresh and retry the delete";
            case PRODUCTION_DELETE_FORBIDDEN:
                return "Deleting from the production namespace is forbidden";
            case DELETE_REJECTED:
                return "The config data plane rejected the delete";
            case ROLLBACK_CONFLICT:
                // 语义契约：远端内容已被修改，正确动作是「刷新后重试」而非重滚
                return "The remote config has been modified, please refresh and retry the rollback";
            case PRODUCTION_ROLLBACK_FORBIDDEN:
                return "Rolling back in the production namespace is forbidden";
            case MASKED_CONFIG_WRITE_FORBIDDEN:
                return "Config containing masked secrets is read-only from console/MCP to prevent overwriting or deleting real credentials";
            default:
                return "The config center request failed";
        }
    }

    @ExceptionHandler(WritableSecretAccessDeniedException.class)
    public ResponseEntity<Result<Void>> handleWritableSecretAccessDenied(
            WritableSecretAccessDeniedException ex) {
        String code = ex.getErrorCode();
        if (code == null || code.trim().isEmpty()) {
            code = WritableSecretAccessDeniedException.CODE_WRITABLE_SECRET_UI_FORBIDDEN;
        }
        if (auditEnrichment != null) {
            auditEnrichment.setErrorCode(code);
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .cacheControl(CacheControl.noStore())
                .header("Pragma", "no-cache")
                .body(Result.fail(HttpStatus.FORBIDDEN.value(), ex.getMessage()));
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Void>> handleBizException(BizException ex) {
        // BizException 无独立错误码字段，message 即其错误码形态（如 PERMISSION_DENIED）。
        // 2026-11-23（全栈审计 P0）：此前返回 HTTP 200 + 信封 code=400，axios 的
        // .catch 不触发，调用方只能靠信封判错——导出过期快照曾因此把 53 字节 JSON
        // 当 zip 保存。业务错必须用真实 4xx 状态码，与 CatalogException /
        // ConfigCenterException 分支对齐；响应体形状不变，前端既有信封解析零改动。
        auditEnrichment.setErrorCode(ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Result.fail(HttpStatus.BAD_REQUEST.value(), ex.getMessage()));
    }

    /*
     * 2026-11-19：数据层异常的**唯一**留痕点。
     * 背景：资源检索的 BM25 索引损坏时，接口 500 但日志里一条都没有，只能靠用户反馈才发现。
     * 这里记 ERROR（含请求路径、异常类、**摘要后**的消息），并返回结构化错误码，
     * 不再把 `### Error querying database ...` 原文回给前端——那既泄露内部结构，也误导调用方。
     * 只记摘要不记全栈：绑定参数可能含凭据；需要堆栈时看 debug 级。
     */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Result<InfrastructureErrorVO>> handleDataAccess(
            DataAccessException ex, jakarta.servlet.http.HttpServletRequest request) {
        log.error("[Infrastructure] 数据访问失败 path={} type={} msg={}",
                request == null ? "-" : request.getRequestURI(),
                ex.getClass().getSimpleName(),
                summarizeForLog(ex));
        if (log.isDebugEnabled()) {
            log.debug("[Infrastructure] 数据访问异常堆栈", ex);
        }
        auditEnrichment.setErrorCode(InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE.name());
        RequestAttributeInfrastructureAuditEnrichment.recordErrorCode(
                request, InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE.name());
        return infrastructureFailure(InfrastructureCatalogErrorCode.DATA_STORE_UNAVAILABLE);
    }

    /** 只取第一行、截断到 200 字符：日志要能定位，但不该被整段 SQL 报文淹没。 */
    private static String summarizeForLog(Throwable ex) {
        String msg = ex.getMessage();
        if (msg == null) {
            return "-";
        }
        String firstLine = msg.trim().split("\\R", 2)[0];
        return firstLine.length() > 200 ? firstLine.substring(0, 200) + "…" : firstLine;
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

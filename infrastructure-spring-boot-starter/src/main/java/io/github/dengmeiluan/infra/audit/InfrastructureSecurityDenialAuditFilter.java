package io.github.dengmeiluan.infra.audit;

import io.github.dengmeiluan.infra.common.InfrastructureRequestPath;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * 基础设施 HTTP 安全门禁兜底与人类 UI 操作审计过滤器（作用于 {@code /api/infrastructure/**}）。
 *
 * <p>双层协同设计（彻底适配 Spring Security {@code SecurityContextPersistenceFilter} 生命周期）：</p>
 * <ol>
 *   <li><b>外层过滤器（本类，order = {@code SecurityProperties.DEFAULT_FILTER_ORDER - 2}）</b>：
 *       位于 {@code springSecurityFilterChain} 之前，确保 100% 兜住所有 URL 级与方法级 401/403 拒绝；
 *       优先读取由内层过滤器在认证态内捕获并挂到 request 的 {@link #ATTR_CAPTURED_USER}，
 *       避免 {@code SecurityContextPersistenceFilter.finally} 清空线程上下文后丢失真实操作人；</li>
 *   <li><b>内层过滤器（{@link HumanActivityAuditFilter}，order = {@code SecurityProperties.DEFAULT_FILTER_ORDER + 10}）</b>：
 *       位于 {@code springSecurityFilterChain} 之后、{@code DispatcherServlet} 之前，在
 *       {@code SecurityContextHolder} 持有真实已认证 {@link InfraUser} 时立即捕获并写入
 *       {@link #ATTR_CAPTURED_USER}；当请求结束时尚未被业务侧写入审计（{@code !ATTR_AUDITED}）、
 *       状态非 401/403 且属于有审计价值的写/变更或敏感只读动作时，自动记录真实人类 UI 审计行。</li>
 * </ol>
 */
public final class InfrastructureSecurityDenialAuditFilter extends OncePerRequestFilter {

    /** 请求属性：认证链路内捕获的真实已登录人类用户（供外层 403 兜底与晚触发审计复用）。 */
    public static final String ATTR_CAPTURED_USER =
            InfrastructureSecurityDenialAuditFilter.class.getName() + ".capturedUser";

    private static final String ATTR_POST_AUTH_HANDLED =
            InfrastructureSecurityDenialAuditFilter.class.getName() + ".postAuthHandled";

    private static final String ATTR_STARTED_AT =
            InfrastructureSecurityDenialAuditFilter.class.getName() + ".startedAt";

    private final Supplier<InfraSecurityAuditService> auditServiceSupplier;
    private final Supplier<InfrastructureSecurityContext> securityContextSupplier;

    public InfrastructureSecurityDenialAuditFilter(
            Supplier<InfraSecurityAuditService> auditServiceSupplier,
            Supplier<InfrastructureSecurityContext> securityContextSupplier) {
        this.auditServiceSupplier = auditServiceSupplier;
        this.securityContextSupplier = securityContextSupplier;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!InfrastructureRequestPath.matches(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        long startedAt = System.currentTimeMillis();
        request.setAttribute(ATTR_STARTED_AT, Long.valueOf(startedAt));
        try {
            filterChain.doFilter(request, response);
        } finally {
            int status = response.getStatus();
            long durationMs = Math.max(0L, System.currentTimeMillis() - startedAt);
            boolean alreadyAudited = Boolean.TRUE.equals(request.getAttribute(InfraSecurityAuditService.ATTR_AUDITED));
            if ((status == HttpServletResponse.SC_UNAUTHORIZED || status == HttpServletResponse.SC_FORBIDDEN)
                    && !alreadyAudited) {
                InfraSecurityAuditService service = auditServiceSupplier == null ? null : auditServiceSupplier.get();
                if (service != null) {
                    InfraUser user = resolveCapturedOrCurrentUser(request, securityContextSupplier);
                    service.recordHttpDenial(request, status, user, durationMs);
                }
            } else if (!alreadyAudited
                    && !Boolean.TRUE.equals(request.getAttribute(ATTR_POST_AUTH_HANDLED))
                    && status != HttpServletResponse.SC_UNAUTHORIZED
                    && status != HttpServletResponse.SC_FORBIDDEN) {
                InfraSecurityAuditService service = auditServiceSupplier == null ? null : auditServiceSupplier.get();
                if (service != null) {
                    InfraUser user = resolveCapturedOrCurrentUser(request, securityContextSupplier);
                    if (user != null && shouldAuditHumanUiRequest(request)) {
                        String action = resolveSemanticAction(request.getMethod(), stripContextPath(request));
                        service.recordHumanUiAction(request, status, action, user, durationMs);
                    } else if (status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
                        String errorCode = RequestAttributeInfrastructureAuditEnrichment.getErrorCode(request);
                        service.recordHttpServerError(request, status, errorCode, user, durationMs);
                    }
                }
            } else if (status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR && !alreadyAudited) {
                InfraSecurityAuditService service = auditServiceSupplier == null ? null : auditServiceSupplier.get();
                if (service != null) {
                    InfraUser user = resolveCapturedOrCurrentUser(request, securityContextSupplier);
                    String errorCode = RequestAttributeInfrastructureAuditEnrichment.getErrorCode(request);
                    service.recordHttpServerError(request, status, errorCode, user, durationMs);
                }
            }
        }
    }

    /**
     * 位于 Spring Security 认证链之后（{@code DEFAULT_FILTER_ORDER + 10}）的真实操作人捕获与 UI 活动审计过滤器。
     */
    public static final class HumanActivityAuditFilter extends OncePerRequestFilter {

        private final Supplier<InfraSecurityAuditService> auditServiceSupplier;
        private final Supplier<InfrastructureSecurityContext> securityContextSupplier;

        public HumanActivityAuditFilter(
                Supplier<InfraSecurityAuditService> auditServiceSupplier,
                Supplier<InfrastructureSecurityContext> securityContextSupplier) {
            this.auditServiceSupplier = auditServiceSupplier;
            this.securityContextSupplier = securityContextSupplier;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request,
                                        HttpServletResponse response,
                                        FilterChain filterChain) throws ServletException, IOException {
            if (!InfrastructureRequestPath.matches(request)) {
                filterChain.doFilter(request, response);
                return;
            }
            request.setAttribute(ATTR_POST_AUTH_HANDLED, Boolean.TRUE);
            long startedAt = extractStartedAt(request);
            InfraUser captured = resolveUserQuietly(securityContextSupplier);
            if (captured != null) {
                request.setAttribute(ATTR_CAPTURED_USER, captured);
            }
            Throwable thrown = null;
            try {
                filterChain.doFilter(request, response);
            } catch (Throwable ex) {
                thrown = ex;
                if (ex instanceof ServletException) {
                    throw (ServletException) ex;
                }
                if (ex instanceof IOException) {
                    throw (IOException) ex;
                }
                if (ex instanceof RuntimeException) {
                    throw (RuntimeException) ex;
                }
                if (ex instanceof Error) {
                    throw (Error) ex;
                }
                throw new ServletException(ex);
            } finally {
                if (captured == null) {
                    captured = resolveCapturedOrCurrentUser(request, securityContextSupplier);
                    if (captured != null) {
                        request.setAttribute(ATTR_CAPTURED_USER, captured);
                    }
                }
                // 认证/鉴权异常交由 ExceptionTranslationFilter 写出 401/403 后，由外层过滤器统一记为 DENIED（切忌在 finally 中 return 吞异常）
                if (thrown == null || !isSecurityDenialException(thrown)) {
                    int status = thrown != null ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus();
                    boolean alreadyAudited = Boolean.TRUE.equals(
                            request.getAttribute(InfraSecurityAuditService.ATTR_AUDITED));
                    if (status != HttpServletResponse.SC_UNAUTHORIZED
                            && status != HttpServletResponse.SC_FORBIDDEN
                            && !alreadyAudited) {
                        InfraSecurityAuditService service = auditServiceSupplier == null ? null : auditServiceSupplier.get();
                        if (service != null) {
                            long durationMs = Math.max(0L, System.currentTimeMillis() - startedAt);
                            if (captured != null && shouldAuditHumanUiRequest(request)) {
                                String action = resolveSemanticAction(request.getMethod(), stripContextPath(request));
                                service.recordHumanUiAction(request, status, action, captured, durationMs);
                            } else if (status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
                                String errorCode = RequestAttributeInfrastructureAuditEnrichment.getErrorCode(request);
                                service.recordHttpServerError(request, status, errorCode, captured, durationMs);
                            }
                        }
                    }
                }
            }
        }
    }

    private static long extractStartedAt(HttpServletRequest request) {
        Object attr = request.getAttribute(ATTR_STARTED_AT);
        if (attr instanceof Long) {
            return ((Long) attr).longValue();
        }
        return System.currentTimeMillis();
    }

    private static InfraUser resolveCapturedOrCurrentUser(
            HttpServletRequest request,
            Supplier<InfrastructureSecurityContext> securityContextSupplier) {
        Object attr = request == null ? null : request.getAttribute(ATTR_CAPTURED_USER);
        if (attr instanceof InfraUser) {
            return (InfraUser) attr;
        }
        return resolveUserQuietly(securityContextSupplier);
    }

    private static InfraUser resolveUserQuietly(Supplier<InfrastructureSecurityContext> securityContextSupplier) {
        if (securityContextSupplier == null) {
            return null;
        }
        try {
            InfrastructureSecurityContext ctx = securityContextSupplier.get();
            return ctx == null ? null : ctx.currentUser();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isSecurityDenialException(Throwable ex) {
        Throwable cursor = ex;
        for (int depth = 0; depth < 8 && cursor != null; depth++) {
            if (cursor instanceof AccessDeniedException || cursor instanceof AuthenticationException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    /**
     * 判断当前 {@code /api/infrastructure/**} 人类 UI 请求是否具备安全审计价值：
     * <ul>
     *   <li>严禁审计高频轮询/噪音端点（{@code /audit/events}、{@code /audit/summary}、{@code /status}、
     *       {@code /health}、{@code /options}、{@code /stats}、{@code /stream}、{@code /sse} 等）；</li>
     *   <li>所有写/变更请求（POST/PUT/DELETE/PATCH）纳入审计，排除纯查询双轨 POST
     *       （如 {@code POST /connections}、{@code POST /resource-locator/search}、{@code /recents/**}、{@code /scope-preview}）；</li>
     *   <li>敏感或核心只读 GET 纳入审计（路径含 {@code /reveal}、{@code /handoff}、{@code /export}、{@code /dbx}、
     *       {@code /diff}、{@code -diff}、{@code /cloud-detail}、{@code /cloud/resource-detail}、
     *       {@code /verify}、{@code /refresh}、{@code /secret}、{@code /plaintext}）。</li>
     * </ul>
     */
    static boolean shouldAuditHumanUiRequest(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String path = normalizePath(stripContextPath(request));
        if (path == null || path.isEmpty()) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (isNoiseEndpoint(lower)) {
            return false;
        }
        String method = request.getMethod() == null ? "" : request.getMethod().toUpperCase(Locale.ROOT);
        if ("POST".equals(method) || "PUT".equals(method) || "DELETE".equals(method) || "PATCH".equals(method)) {
            return !isExcludedPureQueryPost(lower);
        }
        if ("GET".equals(method)) {
            return isSensitiveGetPath(lower);
        }
        return false;
    }

    private static boolean isNoiseEndpoint(String lower) {
        if ("/api/infrastructure/audit/events".equals(lower)
                || "/api/infrastructure/audit/summary".equals(lower)
                || "/api/infrastructure/events/stream".equals(lower)
                || "/api/infrastructure/session".equals(lower)
                || "/api/infrastructure/search".equals(lower)
                || "/api/infrastructure/recents".equals(lower)
                || lower.startsWith("/api/infrastructure/recents/")
                || "/api/infrastructure/cloud/availability".equals(lower)
                || "/api/infrastructure/cloud/query".equals(lower)) {
            return true;
        }
        return hasPathSegment(lower, "/audit/events")
                || hasPathSegment(lower, "/audit/summary")
                || hasPathSegment(lower, "/status")
                || hasPathSegment(lower, "/health")
                || hasPathSegment(lower, "/options")
                || hasPathSegment(lower, "/stats")
                || hasPathSegment(lower, "/catalog-stats")
                || hasPathSegment(lower, "/stream")
                || hasPathSegment(lower, "/sse");
    }

    private static boolean isExcludedPureQueryPost(String lower) {
        return "/api/infrastructure/connections".equals(lower)
                || "/api/infrastructure/connections/query".equals(lower)
                || "/api/infrastructure/resource-locator/search".equals(lower)
                || "/api/infrastructure/resource-locator/query".equals(lower)
                || "/api/infrastructure/mcp/keys/scope-preview".equals(lower);
    }

    private static boolean isSensitiveGetPath(String lower) {
        return lower.contains("/reveal")
                || lower.contains("/handoff")
                || lower.contains("/export")
                || lower.contains("/dbx")
                || lower.contains("/diff")
                || lower.contains("-diff")
                || lower.contains("/cloud-detail")
                || lower.contains("/cloud/resource-detail")
                || lower.contains("/verify")
                || lower.contains("/refresh")
                || lower.contains("/secret")
                || lower.contains("/plaintext");
    }

    private static boolean hasPathSegment(String lower, String segment) {
        return lower.endsWith(segment) || lower.contains(segment + "/");
    }

    /** 将 {@code /api/infrastructure/**} 路由翻译为稳定语义化动作码。 */
    static String resolveSemanticAction(String rawMethod, String rawPath) {
        String method = rawMethod == null ? "GET" : rawMethod.toUpperCase(Locale.ROOT);
        String path = normalizePath(rawPath);
        if (path == null) {
            return "UI_" + method;
        }
        String lower = path.toLowerCase(Locale.ROOT);

        // 连接中心 & DBX 导出
        if (lower.startsWith("/api/infrastructure/connections")) {
            if (lower.contains("/dbx-config/authorize")) {
                return "DBX_OAUTH_AUTHORIZE";
            }
            if (lower.contains("/dbx-config/token")) {
                return "DBX_OAUTH_TOKEN";
            }
            if (lower.contains("/dbx-config/authorization")) {
                return "DBX_AUTH_STATUS_VIEW";
            }
            if (lower.contains("/dbx-config/partners")) {
                if ("DELETE".equals(method)) {
                    return "DBX_PARTNER_DELETE";
                }
                if ("POST".equals(method)) {
                    return "DBX_PARTNER_CREATE";
                }
                return "DBX_PARTNERS_VIEW";
            }
            if (lower.contains("/dbx-config") || lower.contains("/dbx")) {
                return "DBX_CONFIG_EXPORT";
            }
            if (lower.endsWith("/secret/reveal") || lower.contains("/reveal")) {
                return "CONNECTION_SECRET_REVEAL";
            }
            if (lower.endsWith("/secret/copy")) {
                return "CONNECTION_SECRET_COPY";
            }
            if (lower.contains("/redis-key/probe")) {
                return "REDIS_KEY_PROBE";
            }
            if (lower.contains("/template-preview")) {
                return "CONNECTION_TEMPLATE_PREVIEW";
            }
            if (lower.endsWith("/refresh")) {
                return "CONNECTION_REFRESH";
            }
            if (lower.endsWith("/export")) {
                return "CONNECTION_BATCH_EXPORT";
            }
            if (lower.contains("/test") || lower.contains("/verify")) {
                return "CONNECTION_TEST";
            }
        }

        // 资源定位器
        if (lower.startsWith("/api/infrastructure/resource-locator")) {
            if (lower.endsWith("/note")) {
                return "RESOURCE_NOTE_SAVE";
            }
            if (lower.endsWith("/match-enabled")) {
                return "RESOURCE_SOURCE_TOGGLE";
            }
            if (lower.endsWith("/refresh-single")) {
                return "RESOURCE_REFRESH_SINGLE";
            }
            if (lower.endsWith("/refresh-all")) {
                return "RESOURCE_REFRESH_ALL";
            }
            if (lower.endsWith("/refresh-stale")) {
                return "RESOURCE_REFRESH_STALE";
            }
            if (lower.endsWith("/refresh")) {
                return "RESOURCE_REFRESH";
            }
            if (lower.endsWith("/verify")) {
                return "RESOURCE_VERIFY";
            }
            if (lower.endsWith("/live-search")) {
                return "RESOURCE_LIVE_SEARCH";
            }
            if (lower.endsWith("/console-link")) {
                return "CLOUD_CONSOLE_LINK_OPEN";
            }
            if (lower.contains("table-schema-diff")) {
                return "TABLE_SCHEMA_DIFF_VIEW";
            }
        }

        // 云端实时详情
        if (lower.startsWith("/api/infrastructure/cloud") || lower.contains("/cloud-detail")) {
            return "CLOUD_LIVE_DETAIL_QUERY";
        }

        // 配置中心
        if (lower.startsWith("/api/infrastructure/config-center")) {
            if (lower.endsWith("/batch-publish")) {
                return "CONFIG_BATCH_PUBLISH";
            }
            if (lower.endsWith("/publish")) {
                return "CONFIG_PUBLISH";
            }
            if (lower.endsWith("/batch-delete")) {
                return "CONFIG_BATCH_DELETE";
            }
            if (lower.endsWith("/delete")) {
                return "CONFIG_DELETE";
            }
            if (lower.endsWith("/rollback")) {
                return "CONFIG_ROLLBACK";
            }
            if (lower.endsWith("/diff-history")) {
                return "CONFIG_DIFF_HISTORY_VIEW";
            }
            if (lower.endsWith("/diff") || lower.contains("/diff")) {
                return "CONFIG_DIFF_VIEW";
            }
        }

        // 平台链接
        if (lower.startsWith("/api/infrastructure/platform-links")) {
            if (lower.endsWith("/secret/reveal") || lower.contains("/reveal")) {
                return "PLATFORM_LINK_SECRET_REVEAL";
            }
            if (lower.endsWith("/secret/copy")) {
                return "PLATFORM_LINK_SECRET_COPY";
            }
            if (lower.endsWith("/batch-delete")) {
                return "PLATFORM_LINK_BATCH_DELETE";
            }
            if ("POST".equals(method)) {
                return "PLATFORM_LINK_CREATE";
            }
            if ("PUT".equals(method) || "PATCH".equals(method)) {
                return "PLATFORM_LINK_UPDATE";
            }
            if ("DELETE".equals(method)) {
                return "PLATFORM_LINK_DELETE";
            }
        }

        // MCP 密钥管理
        if (lower.startsWith("/api/infrastructure/mcp/keys")) {
            if (lower.endsWith("/secret")) {
                return "MCP_KEY_SECRET_REVEAL";
            }
            if (lower.contains("/calls/export")) {
                return "MCP_CALLS_EXPORT";
            }
            if (lower.endsWith("/rotate")) {
                return "MCP_KEY_ROTATE";
            }
            if (lower.endsWith("/revoke")) {
                return "MCP_KEY_REVOKE";
            }
            if ("POST".equals(method)) {
                return "MCP_KEY_ISSUE";
            }
            if ("PUT".equals(method) || "PATCH".equals(method)) {
                return "MCP_KEY_UPDATE";
            }
            if ("DELETE".equals(method)) {
                return "MCP_KEY_DELETE";
            }
        }

        // 保存视图
        if (lower.startsWith("/api/infrastructure/saved-views")) {
            if ("DELETE".equals(method)) {
                return "SAVED_VIEW_DELETE";
            }
            return "SAVED_VIEW_CREATE";
        }

        // 审计导出
        if (lower.startsWith("/api/infrastructure/audit") && lower.contains("/export")) {
            return "SECURITY_AUDIT_EXPORT";
        }

        // 兜底语义拼接：抽取 /api/infrastructure/ 后的静态段
        String suffix = lower.startsWith("/api/infrastructure/")
                ? lower.substring("/api/infrastructure/".length()) : lower;
        StringBuilder sb = new StringBuilder("UI_").append(method);
        int appended = 0;
        for (String seg : suffix.split("/")) {
            if (seg == null || seg.isEmpty() || isLikelyDynamicId(seg)) {
                continue;
            }
            sb.append('_').append(seg.replaceAll("[^a-z0-9]+", "_").toUpperCase(Locale.ROOT));
            appended++;
            if (appended >= 3) {
                break;
            }
        }
        return sb.toString();
    }

    private static boolean isLikelyDynamicId(String seg) {
        if (seg.matches("\\d+")) {
            return true;
        }
        if (seg.length() >= 16 && seg.matches("[a-f0-9-]+")) {
            return true;
        }
        return false;
    }

    private static String stripContextPath(HttpServletRequest req) {
        String uri = req.getRequestURI();
        String ctx = req.getContextPath();
        if (uri != null && ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }

    private static String normalizePath(String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String trimmed = rawPath.trim();
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}

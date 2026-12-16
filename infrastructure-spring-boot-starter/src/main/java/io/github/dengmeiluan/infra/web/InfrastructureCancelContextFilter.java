package io.github.dengmeiluan.infra.web;

import io.github.dengmeiluan.infra.core.InfrastructureCancelContext;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.EOFException;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

/**
 * REST 请求级真取消上下文过滤器（挂载在 {@code /api/infrastructure/**}）。
 *
 * <p>每个进入基础设施 REST API 的请求自动绑定 {@link InfrastructureCancelContext}（默认 180s 硬上限）：
 * <ul>
 *   <li>优先复用 {@code X-Infra-Request-Id} / {@code X-Request-Id} / {@code X-Correlation-Id}
 *       作为取消注册键，便于前端/代理按 requestId 主动取消；</li>
 *   <li>客户端提前断连（{@code ClientAbortException} / {@code Broken pipe} / {@code Connection reset}）
 *       或 Servlet 异步请求超时/报错时立即触发 {@link InfrastructureCancelContext.CancelToken#cancel(String)}，
 *       级联打断下游 JDBC/HTTP/探针/面板执行；</li>
 *   <li>同步请求退出 {@code finally} 必然清理 {@code ThreadLocal} 与注册表，绝不跨请求泄漏。</li>
 * </ul>
 */
public class InfrastructureCancelContextFilter extends OncePerRequestFilter {

    /** 暴露给下游控制器/异步监听器的当前请求取消令牌属性键。 */
    public static final String ATTR_CANCEL_TOKEN =
            InfrastructureCancelContextFilter.class.getName() + ".cancelToken";

    private final long maxDurationMillis;

    public InfrastructureCancelContextFilter() {
        this(InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS);
    }

    public InfrastructureCancelContextFilter(long maxDurationMillis) {
        this.maxDurationMillis = maxDurationMillis > 0L
                ? Math.min(maxDurationMillis, InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS)
                : InfrastructureCancelContext.DEFAULT_MAX_DURATION_MS;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolveRequestId(request);
        InfrastructureCancelContext.Scope scope =
                InfrastructureCancelContext.enterNew(requestId, maxDurationMillis);
        final InfrastructureCancelContext.CancelToken token = InfrastructureCancelContext.current();
        if (token != null) {
            request.setAttribute(ATTR_CANCEL_TOKEN, token);
        }
        try {
            filterChain.doFilter(request, response);
        } catch (IOException ex) {
            if (token != null && isClientAbort(ex)) {
                token.cancel("client aborted: " + ex.getClass().getSimpleName());
            }
            throw ex;
        } catch (RuntimeException ex) {
            if (token != null && isClientAbort(ex)) {
                token.cancel("client aborted: " + ex.getClass().getSimpleName());
            }
            throw ex;
        } catch (Error err) {
            if (token != null) {
                token.cancel("request error: " + err.getClass().getSimpleName());
            }
            throw err;
        } finally {
            boolean asyncStarted = false;
            try {
                asyncStarted = request.isAsyncStarted();
            } catch (RuntimeException ignored) {
                // 部分 mock request 未实现 isAsyncStarted
            }
            scope.close();
            if (asyncStarted && token != null) {
                attachAsyncCancellation(request, token);
            }
        }
    }

    private static void attachAsyncCancellation(HttpServletRequest request,
                                                final InfrastructureCancelContext.CancelToken token) {
        try {
            AsyncContext asyncContext = request.getAsyncContext();
            if (asyncContext == null) {
                return;
            }
            // scope.close() 已从全局注册表移出：异步周期内重新登记，终态自动注销
            InfrastructureCancelContext.registerToken(token);
            asyncContext.addListener(new AsyncListener() {
                @Override
                public void onComplete(AsyncEvent event) {
                    InfrastructureCancelContext.unregisterToken(token);
                }

                @Override
                public void onTimeout(AsyncEvent event) {
                    try {
                        token.cancel("servlet async timeout");
                    } finally {
                        InfrastructureCancelContext.unregisterToken(token);
                    }
                }

                @Override
                public void onError(AsyncEvent event) {
                    try {
                        String reason = event != null && event.getThrowable() != null
                                ? "servlet async error: " + event.getThrowable().getClass().getSimpleName()
                                : "servlet async error";
                        token.cancel(reason);
                    } finally {
                        InfrastructureCancelContext.unregisterToken(token);
                    }
                }

                @Override
                public void onStartAsync(AsyncEvent event) {
                    // no-op
                }
            });
        } catch (RuntimeException ignored) {
            // 异步上下文不可附加时回退安全注销
            InfrastructureCancelContext.unregisterToken(token);
        }
    }

    static String resolveRequestId(HttpServletRequest request) {
        if (request != null) {
            for (String header : new String[]{"X-Infra-Request-Id", "X-Request-Id", "X-Correlation-Id"}) {
                String value = sanitizeRequestId(request.getHeader(header));
                if (value != null) {
                    return value;
                }
            }
        }
        return "http-" + UUID.randomUUID().toString();
    }

    private static String sanitizeRequestId(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.replace('\r', ' ').replace('\n', ' ').trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    static boolean isClientAbort(Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth < 12) {
            String name = cursor.getClass().getName();
            if (name.contains("ClientAbortException")
                    || name.contains("AsyncRequestNotUsableException")
                    || name.contains("EofException")
                    || cursor instanceof EOFException) {
                return true;
            }
            String message = cursor.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("broken pipe")
                        || lower.contains("connection reset")
                        || lower.contains("client abort")
                        || lower.contains("stream closed")
                        || lower.contains("aborted by the software")) {
                    return true;
                }
            }
            cursor = cursor.getCause();
            depth++;
        }
        return false;
    }
}

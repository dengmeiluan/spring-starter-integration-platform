package io.github.dengmeiluan.infra.web.ws;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.dto.InfrastructureConnectionWebSocketRequest;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionProgressVO;
import io.github.dengmeiluan.infra.web.sse.InfrastructureStatusSseHub;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 基础设施连接 WebSocket 真端点（/ws/infrastructure）。
 * 握手时从 URI query 的 token 参数（UriComponentsBuilder 解析并 URL-decode，F4）
 * 经 SPI 完成认证，token 字符串一并存会话属性；消息信封与宿主 /ws/events 的
 * INFRA_CONNECTION_* 协议完全一致（前端零改动）。原宿主 UserEventWebSocketHandler
 * 的路由分支逻辑平移至本类 handleTextMessage。
 *
 * <p>F1 安全姿态保真：对齐宿主原版 resolveCurrentUser 的 per-message 重认证语义——
 * 每条 INFRA_CONNECTION_REQUEST 消息以会话内 token 经 SPI authenticateToken 现取
 * 用户（宿主实现内含黑名单/在线会话/禁用态/userId 一致性校验），连接存活期内令牌
 * 吊销对下一条消息即时生效；认证成功即刷新会话内 InfraUser（权限调整实时生效）；
 * 认证失败抛 BizException("SESSION_INVALID") 走统一错误响应分支
 * （success=false + error=SESSION_INVALID + 回显 requestId/action），拒绝形状与
 * 原版逐字段一致（原版无额外 close 行为，本类同）。
 */
@Component
public class InfrastructureConnectionWebSocketHandler extends TextWebSocketHandler {

    private static final String ATTR_USER = "infraUser";
    private static final String ATTR_TOKEN = "infraToken";
    private static final String VIEW_PERMISSION = "infra:connection:view";
    private static final String CONFIG_PERMISSION = "infra:connection:config";
    private static final String REFRESH_PERMISSION = "infra:connection:refresh";
    private static final String RESOURCE_VIEW_PERMISSION =
            "infra:resource-locator:view";
    private static final String RESOURCE_CONFIG_PERMISSION =
            "infra:resource-locator:config";
    private static final String RESOURCE_REFRESH_PERMISSION =
            "infra:resource-locator:refresh";
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<Map<String, Object>>() { };
    // 256KB：500 条 connectionId 全量选择 payload ≈ 40KB 的 6 倍余量，仍是防滥用上限；
    // 业务容量语义（JOB_CAPACITY_EXCEEDED）继续由业务层裁决，两者不冲突。
    private static final int MAX_TEXT_MESSAGE_SIZE = 256 * 1024;

    private final ObjectMapper objectMapper;
    private final InfrastructureSecurityContext securityContext;
    private final InfrastructureConnectionCoordinator coordinator;
    private final InfrastructureConnectionAuditService auditService;
    private final InfrastructureStatusSseHub statusSseHub;

    public InfrastructureConnectionWebSocketHandler(
            ObjectMapper objectMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureConnectionCoordinator coordinator,
            InfrastructureConnectionAuditService auditService) {
        this(objectMapper, securityContext, coordinator, auditService, (InfrastructureStatusSseHub) null);
    }

    public InfrastructureConnectionWebSocketHandler(
            ObjectMapper objectMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureConnectionCoordinator coordinator,
            InfrastructureConnectionAuditService auditService,
            InfrastructureStatusSseHub statusSseHub) {
        this.objectMapper = objectMapper;
        this.securityContext = securityContext;
        this.coordinator = coordinator;
        this.auditService = auditService;
        this.statusSseHub = statusSseHub;
    }

    @Autowired
    public InfrastructureConnectionWebSocketHandler(
            ObjectMapper objectMapper,
            InfrastructureSecurityContext securityContext,
            InfrastructureConnectionCoordinator coordinator,
            InfrastructureConnectionAuditService auditService,
            ObjectProvider<InfrastructureStatusSseHub> statusSseHubProvider) {
        this(objectMapper, securityContext, coordinator, auditService,
                statusSseHubProvider == null ? null : statusSseHubProvider.getIfAvailable());
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String token = resolveToken(session);
        InfraUser user = token == null ? null : securityContext.authenticateToken(token);
        if (user == null) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        // Tomcat 默认 textMessageSizeLimit=8KB（经 Spring 透传容器值），全选批量动作（188 条
        // connectionId payload ≈ 14KB）超限时容器层在 handler 读取前直接断连，任务静默丢失；
        // 认证通过后按 session 提升上限（per-session 而非全局 ServletServerContainerFactoryBean：
        // starter 自治、不动宿主其他 WS 端点；未认证会话不配浪费缓冲）。
        session.setTextMessageSizeLimit(MAX_TEXT_MESSAGE_SIZE);
        // token 一并入会话属性：消息路径 per-message 重认证（F1）以此为凭据。
        session.getAttributes().put(ATTR_TOKEN, token);
        session.getAttributes().put(ATTR_USER, user);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        // 在途 job 的进度推送随 send() 的 isOpen() 检查自然终止；清理会话级认证态
        session.getAttributes().remove(ATTR_USER);
        session.getAttributes().remove(ATTR_TOKEN);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        InfraEventMessage incoming;
        try {
            incoming = objectMapper.readValue(message.getPayload(), InfraEventMessage.class);
        } catch (IOException exception) {
            return;
        }
        if (incoming == null
                || !InfraEventType.INFRA_CONNECTION_REQUEST.equals(incoming.getType())) {
            return;
        }
        handle(session, incoming);
    }

    private void handle(WebSocketSession session, InfraEventMessage incoming) {
        InfrastructureConnectionWebSocketRequest request = null;
        InfraUser user = null;
        String receiptId = auditService.newReceiptId();
        String jobId = null;
        List<InfrastructureConnectionProgressVO> bufferedProgress = new ArrayList<>();
        boolean[] responseDelivered = {false};
        Consumer<InfrastructureConnectionProgressVO> progressSink = progress -> {
            synchronized (bufferedProgress) {
                if (!responseDelivered[0]) {
                    bufferedProgress.add(progress);
                    return;
                }
                sendProgress(session, progress);
            }
        };
        try {
            request = objectMapper.convertValue(
                    incoming == null ? null : incoming.getData(),
                    InfrastructureConnectionWebSocketRequest.class);
            validate(request);
            user = resolveCurrentUser(session);
            Object payload;
            if ("REFRESH".equals(request.getAction())) {
                requireConnectionRefresh(user);
                InfrastructureConnectionJobVO job = coordinator.startRefresh(
                        request.getRequestId(), safePayload(request), userId(user),
                        receiptId, progressSink);
                jobId = job.getJobId();
                payload = job;
            } else if ("RESOURCE_REFRESH".equals(request.getAction())) {
                requireResourceRefresh(user);
                InfrastructureConnectionJobVO job = coordinator.startResourceRefresh(
                        request.getRequestId(), safePayload(request), userId(user),
                        receiptId, progressSink);
                jobId = job.getJobId();
                payload = job;
            } else if ("VERIFY".equals(request.getAction())) {
                requireConfig(user);
                InfrastructureConnectionJobVO job = coordinator.startVerification(
                        request.getRequestId(), safePayload(request), userId(user),
                        receiptId, progressSink);
                jobId = job.getJobId();
                payload = job;
            } else if ("EXPORT_PREFLIGHT".equals(request.getAction())) {
                requireConfig(user);
                payload = coordinator.preflight(
                        request.getRequestId(), safePayload(request), user);
            } else if ("CANCEL_JOB".equals(request.getAction())) {
                requireRead(user);
                Object requestedJobId = safePayload(request).get("jobId");
                InfrastructureConnectionJobVO job = coordinator.cancel(
                        requestedJobId == null ? null : String.valueOf(requestedJobId),
                        userId(user));
                jobId = job.getJobId();
                payload = job;
            } else if ("JOB_STATUS".equals(request.getAction())) {
                requireAnyRead(user);
                Object requestedJobId = safePayload(request).get("jobId");
                InfrastructureConnectionJobVO job = coordinator.jobStatus(
                        requestedJobId == null ? null : String.valueOf(requestedJobId),
                        userId(user));
                jobId = job.getJobId();
                payload = job;
            } else {
                throw new BizException("ACTION_UNSUPPORTED");
            }
            sendResponse(session, request, true, payload, null);
            synchronized (bufferedProgress) {
                responseDelivered[0] = true;
                bufferedProgress.forEach(progress -> sendProgress(session, progress));
                bufferedProgress.clear();
            }
            auditService.recordWebSocket(
                    receiptId, user, request.getAction(), request.getRequestId(),
                    jobId, null, true);
        } catch (RuntimeException exception) {
            String reasonCode = safeReason(exception);
            sendResponse(session, request, false, null, reasonCode);
            auditService.recordWebSocket(
                    receiptId, user,
                    request == null ? "UNKNOWN" : request.getAction(),
                    request == null ? null : request.getRequestId(),
                    jobId, reasonCode, false);
        }
    }

    private String resolveToken(WebSocketSession session) {
        if (session.getUri() == null) {
            return null;
        }
        // F4：UriComponentsBuilder 在原始（未解码）query 上切对（getRawQuery 口径），
        // 值再经 UriUtils 做 URL-decode（Spring 5.2/5.3 的 getQueryParams() 不解码，
        // 必须显式 decode）；旧手工 split("&") 在 URI.getQuery() 已解码的文本上二次
        // 切分，token 值内含编码分隔符（%26/%3D）时被截断。
        String token = UriComponentsBuilder.fromUri(session.getUri())
                .build()
                .getQueryParams()
                .getFirst("token");
        if (token == null) {
            return null;
        }
        // 复审 Minor 兜底：非法 % 序列（如 token=%zz）时 UriUtils.decode 抛
        // IllegalArgumentException；按 token 无效处理（返回 null），握手走既有
        // 「token 缺失/无效 → POLICY_VIOLATION」路径干净关闭，而非以未捕获异常失败。
        try {
            token = UriUtils.decode(token, StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return token.isEmpty() ? null : token;
    }

    private InfraUser resolveCurrentUser(WebSocketSession session) {
        // F1 per-message 重认证（对齐宿主原版每条消息重查黑名单/重载用户语义）：
        // 会话内仅存 token，用户态每条消息经 SPI 现取，吊销/禁用/权限调整对下一条
        // 消息即时生效；认证成功刷新会话内 InfraUser。认证失败的拒绝形状与原版
        // 一致：BizException("SESSION_INVALID") → success=false + error=SESSION_INVALID。
        Object token = session.getAttributes().get(ATTR_TOKEN);
        InfraUser user = token == null ? null
                : securityContext.authenticateToken(String.valueOf(token));
        if (user == null) {
            throw new BizException("SESSION_INVALID");
        }
        session.getAttributes().put(ATTR_USER, user);
        return user;
    }

    private void validate(InfrastructureConnectionWebSocketRequest request) {
        if (request == null || !hasText(request.getRequestId())) {
            throw new BizException("REQUEST_ID_REQUIRED");
        }
        if (!hasText(request.getAction())) {
            throw new BizException("ACTION_REQUIRED");
        }
    }

    private void requireRead(InfraUser user) {
        if (!user.hasPermission(VIEW_PERMISSION)
                && !user.hasPermission(CONFIG_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    private void requireAnyRead(InfraUser user) {
        if (!user.hasPermission(VIEW_PERMISSION)
                && !user.hasPermission(CONFIG_PERMISSION)
                && !user.hasPermission(RESOURCE_VIEW_PERMISSION)
                && !user.hasPermission(RESOURCE_CONFIG_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    private void requireConfig(InfraUser user) {
        if (!user.hasPermission(CONFIG_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    private void requireResourceConfig(InfraUser user) {
        if (!user.hasPermission(RESOURCE_VIEW_PERMISSION)
                || !user.hasPermission(RESOURCE_CONFIG_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    /**
     * 2.0.51：刷新类重动作与 HTTP 端点同口径收紧——连接 REFRESH 需 view+refresh，
     * 资源 RESOURCE_REFRESH 需 resource view+refresh（不再借用 config；宿主将
     * refresh 权限仅授超级管理员）。拒绝语义与既有守卫一致（PERMISSION_DENIED）。
     */
    private void requireConnectionRefresh(InfraUser user) {
        if (!user.hasPermission(VIEW_PERMISSION)
                || !user.hasPermission(REFRESH_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    private void requireResourceRefresh(InfraUser user) {
        if (!user.hasPermission(RESOURCE_VIEW_PERMISSION)
                || !user.hasPermission(RESOURCE_REFRESH_PERMISSION)) {
            throw new BizException("PERMISSION_DENIED");
        }
    }

    private Map<String, Object> safePayload(
            InfrastructureConnectionWebSocketRequest request) {
        return request.getPayload() == null
                ? Collections.emptyMap() : request.getPayload();
    }

    private void sendProgress(
            WebSocketSession session,
            InfrastructureConnectionProgressVO progress) {
        InfraEventMessage event = new InfraEventMessage(
                InfraEventType.INFRA_CONNECTION_PROGRESS, null, null,
                objectMapper.convertValue(progress, MAP_TYPE));
        send(session, event);
        publishToSse(event);
    }

    private void sendResponse(
            WebSocketSession session,
            InfrastructureConnectionWebSocketRequest request,
            boolean success,
            Object payload,
            String error) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("requestId", request == null ? null : request.getRequestId());
        data.put("action", request == null ? null : request.getAction());
        data.put("success", success);
        data.put("payload", payload);
        data.put("error", error);
        InfraEventMessage event = new InfraEventMessage(
                InfraEventType.INFRA_CONNECTION_RESPONSE, null, null, data);
        send(session, event);
        if (success && request != null && isBroadcastableJobAction(request.getAction())) {
            publishToSse(event);
        }
    }

    private static boolean isBroadcastableJobAction(String action) {
        return "REFRESH".equals(action)
                || "RESOURCE_REFRESH".equals(action)
                || "VERIFY".equals(action)
                || "CANCEL_JOB".equals(action);
    }

    private void publishToSse(InfraEventMessage event) {
        if (statusSseHub == null || event == null || event.getType() == null) {
            return;
        }
        statusSseHub.publish(event.getType(), event);
    }

    private void send(WebSocketSession session, InfraEventMessage event) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            synchronized (session) {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(event)));
            }
        } catch (IOException ignored) {
            closeQuietly(session);
        }
    }

    private void closeQuietly(WebSocketSession session) {
        try {
            if (session != null && session.isOpen()) {
                session.close();
            }
        } catch (IOException ignored) {
        }
    }

    private String safeReason(RuntimeException exception) {
        if (exception instanceof BizException && hasText(exception.getMessage())) {
            String message = exception.getMessage().trim();
            if (message.matches("[A-Z0-9_]{3,64}")) {
                return message;
            }
        }
        return "INFRA_REQUEST_FAILED";
    }

    private Long userId(InfraUser user) {
        return user.getId();
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}

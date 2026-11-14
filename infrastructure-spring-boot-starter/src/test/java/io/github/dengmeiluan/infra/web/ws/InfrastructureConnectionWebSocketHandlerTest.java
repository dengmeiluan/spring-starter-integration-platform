package io.github.dengmeiluan.infra.web.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.dengmeiluan.infra.common.BizException;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionAuditService;
import io.github.dengmeiluan.infra.core.InfrastructureConnectionCoordinator;
import io.github.dengmeiluan.infra.spi.InfraUser;
import io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionJobVO;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionProgressVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.lang.reflect.Field;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 与宿主 InfrastructureConnectionWebSocketHandlerTest 用例一一平移：
 * 宿主链路 UserDetailsServiceImpl+TokenBlacklistService 三角校验 → SPI authenticateToken；
 * handle(session, event, sender) → afterConnectionEstablished + handleTextMessage 真端点链路；
 * UserEventMessage/UserEventType → InfraEventMessage/InfraEventType（字符串值不变）。
 *
 * <p>F1 per-message 重认证（对齐宿主原版 resolveCurrentUser 每条消息重查黑名单/重载
 * 用户语义）：握手成功存 token 入会话属性，消息路径以 token 经 SPI 现取用户——
 * 调用序列变为握手 1 次 + 每条 INFRA_CONNECTION_REQUEST 1 次；吊销/权限调整对
 * 下一条消息即时生效，拒绝形状与原版一致（success=false + error=SESSION_INVALID）。
 */
class InfrastructureConnectionWebSocketHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private InfrastructureSecurityContext securityContext;
    private InfrastructureConnectionCoordinator coordinator;
    private InfrastructureConnectionAuditService auditService;
    private InfrastructureConnectionWebSocketHandler handler;
    private WebSocketSession session;
    private Map<String, Object> attributes;
    private List<InfraEventMessage> sent;

    @BeforeEach
    void setUp() throws Exception {
        securityContext = mock(InfrastructureSecurityContext.class);
        coordinator = mock(InfrastructureConnectionCoordinator.class);
        auditService = mock(InfrastructureConnectionAuditService.class);
        handler = new InfrastructureConnectionWebSocketHandler(
                objectMapper, securityContext, coordinator, auditService);
        session = mock(WebSocketSession.class);
        attributes = new LinkedHashMap<>();
        when(session.getAttributes()).thenReturn(attributes);
        when(session.getUri()).thenReturn(
                URI.create("ws://localhost/ws/infrastructure?token=token-7"));
        when(session.isOpen()).thenReturn(true);
        sent = new ArrayList<>();
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            sent.add(objectMapper.readValue(message.getPayload(), InfraEventMessage.class));
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
    }

    @Test
    void refreshAuthenticatesTokenAndEchoesRequestAndJob() throws Exception {
        InfraUser current = establish(infraUser("infra:connection:view", "infra:connection:refresh"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-1");
        when(coordinator.startRefresh(
                eq("request-1"), any(), eq(7L), eq("infra-receipt-1"), any()))
                .thenReturn(job("job-1", "request-1", "REFRESH", "QUEUED"));

        send("request-1", "REFRESH", Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        InfraEventMessage response = sent.get(0);
        assertEquals(InfraEventType.INFRA_CONNECTION_RESPONSE, response.getType());
        assertEquals("request-1", response.getData().get("requestId"));
        assertEquals("REFRESH", response.getData().get("action"));
        assertEquals(true, response.getData().get("success"));
        InfrastructureConnectionJobVO payload = objectMapper.convertValue(
                response.getData().get("payload"), InfrastructureConnectionJobVO.class);
        assertEquals("job-1", payload.getJobId());
        // F1 新调用序列：握手 1 次 + 消息路径 per-message 重认证 1 次
        verify(securityContext, times(2)).authenticateToken("token-7");
        verify(auditService).recordWebSocket(
                "infra-receipt-1", current, "REFRESH", "request-1",
                "job-1", null, true);
    }

    @Test
    void configActionRejectsFreshViewOnlyPermission() throws Exception {
        InfraUser current = establish(infraUser("infra:connection:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-2");

        send("request-2", "EXPORT_PREFLIGHT", Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("request-2", sent.get(0).getData().get("requestId"));
        verify(coordinator, never()).preflight(anyString(), any(), any());
        verify(auditService).recordWebSocket(
                "infra-receipt-2", current, "EXPORT_PREFLIGHT", "request-2",
                null, "PERMISSION_DENIED", false);
    }

    @Test
    void refreshActionRejectsViewOnlyPermission() throws Exception {
        // 2.0.51：REFRESH 从 requireRead 收紧为 view+refresh——纯 view（含 config）
        // 不可再触发全量刷新
        establish(infraUser("infra:connection:view", "infra:connection:config"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-refresh-denied");

        send("request-refresh-denied", "REFRESH", Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("PERMISSION_DENIED", sent.get(0).getData().get("error"));
        verify(coordinator, never()).startRefresh(anyString(), any(), anyLong(), anyString(), any());
    }

    @Test
    void resourceRefreshRejectsConfigWithoutRefreshPermission() throws Exception {
        // 2.0.51：resource view+config（旧口径）不再放行 RESOURCE_REFRESH
        establish(infraUser(
                "infra:resource-locator:view", "infra:resource-locator:config"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-rr-denied");

        send("request-rr-denied", "RESOURCE_REFRESH", Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("PERMISSION_DENIED", sent.get(0).getData().get("error"));
        verify(coordinator, never()).startResourceRefresh(anyString(), any(), anyLong(), anyString(), any());
    }

    @Test
    void resourceRefreshRequiresFreshResourceViewAndRefreshPermissions() throws Exception {
        // 2.0.51：刷新与 config 分权——view+refresh（宿主仅超管授 refresh）
        InfraUser current = establish(infraUser(
                "infra:resource-locator:view", "infra:resource-locator:refresh"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-resource");
        when(coordinator.startResourceRefresh(
                eq("request-resource"), any(), eq(7L),
                eq("infra-receipt-resource"), any()))
                .thenReturn(job(
                        "job-resource", "request-resource",
                        "RESOURCE_REFRESH", "QUEUED"));

        send("request-resource", "RESOURCE_REFRESH",
                Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        assertEquals(true, sent.get(0).getData().get("success"));
        InfrastructureConnectionJobVO payload = objectMapper.convertValue(
                sent.get(0).getData().get("payload"), InfrastructureConnectionJobVO.class);
        assertEquals("job-resource", payload.getJobId());
        verify(coordinator).startResourceRefresh(
                eq("request-resource"), any(), eq(7L),
                eq("infra-receipt-resource"), any());
        verify(auditService).recordWebSocket(
                "infra-receipt-resource", current, "RESOURCE_REFRESH",
                "request-resource", "job-resource", null, true);
    }

    @Test
    void resourceRefreshRejectsResourceViewWithoutConfigPermission() throws Exception {
        establish(infraUser("infra:resource-locator:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-resource-denied");

        send("request-resource-denied", "RESOURCE_REFRESH",
                Collections.<String, Object>emptyMap());

        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("PERMISSION_DENIED", sent.get(0).getData().get("error"));
        verify(coordinator, never()).startResourceRefresh(
                anyString(), any(), any(), any(), any());
    }

    @Test
    void invalidTokenIsRejectedAtHandshakeBeforeAnyAction() throws Exception {
        when(securityContext.authenticateToken("token-7")).thenReturn(null);

        handler.afterConnectionEstablished(session);

        verify(session).close(CloseStatus.POLICY_VIOLATION);
        assertFalse(attributes.containsKey("infraUser"));

        // 握手被拒的会话即使注入消息，也在 action 分发前被 SESSION_INVALID 拒绝
        when(auditService.newReceiptId()).thenReturn("infra-receipt-3");
        send("request-3", "REFRESH", Collections.<String, Object>emptyMap());
        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("SESSION_INVALID", sent.get(0).getData().get("error"));
        verify(coordinator, never()).startRefresh(anyString(), any(), any(), any(), any());
    }

    @Test
    void messagePathReAuthenticatesAndBlacklistRevocationRejectsNextMessage()
            throws Exception {
        // F1 保真用例：对齐宿主原版 resolveCurrentUser 每条消息重查黑名单语义。
        // 握手成功后令牌被吊销（authenticateToken 转 null），下一条消息必须以
        // 原版拒绝形状（success=false + error=SESSION_INVALID + 回显 requestId/action）
        // 被拒，且不进任何 action 分发、审计行 user 为 null。
        establish(infraUser("infra:connection:view"));
        when(securityContext.authenticateToken("token-7")).thenReturn(null);
        when(auditService.newReceiptId()).thenReturn("infra-receipt-revoked");

        send("request-revoked", "REFRESH", Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        InfraEventMessage response = sent.get(0);
        assertEquals(InfraEventType.INFRA_CONNECTION_RESPONSE, response.getType());
        assertEquals(false, response.getData().get("success"));
        assertEquals("SESSION_INVALID", response.getData().get("error"));
        assertEquals("request-revoked", response.getData().get("requestId"));
        assertEquals("REFRESH", response.getData().get("action"));
        assertNull(response.getData().get("payload"));
        // 握手 1 次 + 吊销消息重认证 1 次
        verify(securityContext, times(2)).authenticateToken("token-7");
        verify(coordinator, never()).startRefresh(anyString(), any(), any(), any(), any());
        verify(auditService).recordWebSocket(
                "infra-receipt-revoked", null, "REFRESH", "request-revoked",
                null, "SESSION_INVALID", false);
    }

    @Test
    void messagePathReAuthenticationRefreshesUserAndPermissions() throws Exception {
        // F1 保真用例：对齐宿主原版每条消息重载用户语义——消息路径以重认证返回的
        // InfraUser 为准（权限实时生效），不沿用握手时刻快照。握手时仅 view 权限；
        // 重认证返回 config 权限用户后，EXPORT_PREFLIGHT 必须放行且以新用户身份调用。
        establish(infraUser("infra:connection:view"));
        InfraUser upgraded = infraUser("infra:connection:config");
        when(securityContext.authenticateToken("token-7")).thenReturn(upgraded);
        when(auditService.newReceiptId()).thenReturn("infra-receipt-upgrade");

        send("request-upgrade", "EXPORT_PREFLIGHT",
                Collections.<String, Object>emptyMap());

        assertEquals(1, sent.size());
        assertEquals(true, sent.get(0).getData().get("success"));
        verify(coordinator).preflight(eq("request-upgrade"), any(), eq(upgraded));
    }

    @Test
    void handshakeRejectsUriWithoutQuery() throws Exception {
        // F4 回归锁：URI 无 query 时 token 解析返回 null，握手按 POLICY_VIOLATION 关闭。
        when(session.getUri()).thenReturn(URI.create("ws://localhost/ws/infrastructure"));

        handler.afterConnectionEstablished(session);

        verify(session).close(CloseStatus.POLICY_VIOLATION);
        assertFalse(attributes.containsKey("infraUser"));
    }

    @Test
    void handshakeUrlDecodesTokenValue() throws Exception {
        // F4：token 值含编码分隔符（%26 即 &）时，旧手工 split("&") 会在
        // URI.getQuery() 已解码的文本上二次切分而截断 token；UriComponentsBuilder
        // 在原始 query 上切对 + UriUtils 显式 URL-decode，完整 token 交给 SPI 认证。
        when(session.getUri()).thenReturn(
                URI.create("ws://localhost/ws/infrastructure?token=tok%267x"));
        InfraUser user = infraUser("infra:connection:view");
        when(securityContext.authenticateToken("tok&7x")).thenReturn(user);

        handler.afterConnectionEstablished(session);

        verify(session, never()).close(any(CloseStatus.class));
        assertEquals(user, attributes.get("infraUser"));
    }

    @Test
    void handshakeRejectsTokenWithIllegalPercentEncoding() throws Exception {
        // 复审 Minor：token 值含非法 % 序列（%zz）时 UriUtils.decode 抛
        // IllegalArgumentException；握手必须兜底按 token 无效处理——走既有
        // 「token 缺失/无效 → POLICY_VIOLATION」路径干净关闭，且不以未捕获
        // 异常失败、不触碰 SPI 认证。
        when(session.getUri()).thenReturn(uriWithRawQuery("token=%zz"));

        handler.afterConnectionEstablished(session);

        verify(session).close(CloseStatus.POLICY_VIOLATION);
        assertFalse(attributes.containsKey("infraUser"));
        verify(securityContext, never()).authenticateToken(anyString());
    }

    @Test
    void establishedSessionRaisesTextMessageSizeLimit() throws Exception {
        // 全选批量动作（188 条 connectionId 的只读验证 payload ≈ 14KB）超过
        // Tomcat 默认 8KB 文本消息上限（经 Spring 透传容器值），容器层会在 handler 读取前直接断连；
        // 握手认证通过后必须把 per-session 上限提升到 256KB（相对 500 条 ≈40KB 的估算上限约 6 倍余量）。
        establish(infraUser("infra:connection:view"));

        verify(session).setTextMessageSizeLimit(256 * 1024);
    }

    @Test
    void unauthenticatedSessionKeepsDefaultTextMessageSizeLimit() throws Exception {
        // 未认证会话直接 POLICY_VIOLATION 关闭，不配浪费 256KB 缓冲上限。
        when(securityContext.authenticateToken("token-7")).thenReturn(null);

        handler.afterConnectionEstablished(session);

        verify(session, never()).setTextMessageSizeLimit(anyInt());
        verify(session).close(CloseStatus.POLICY_VIOLATION);
    }

    @SuppressWarnings("unchecked")
    @Test
    void progressContainsOnlyTheSafeIncrementalContract() throws Exception {
        establish(infraUser("infra:connection:view", "infra:connection:refresh"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-4");
        ArgumentCaptor<Consumer<InfrastructureConnectionProgressVO>> sink =
                ArgumentCaptor.forClass(Consumer.class);
        when(coordinator.startRefresh(
                eq("request-4"), any(), eq(7L), eq("infra-receipt-4"), sink.capture()))
                .thenReturn(job("job-4", "request-4", "REFRESH", "QUEUED"));

        send("request-4", "REFRESH", Collections.<String, Object>emptyMap());
        sink.getValue().accept(new InfrastructureConnectionProgressVO(
                "request-4", "job-4", "READ_CONTENT", "RUNNING",
                2, 5, "source-key", "Synthetic source", 25L,
                null, "Reading allowed source", 250, 1042));

        InfraEventMessage progress = sent.get(1);
        assertEquals(InfraEventType.INFRA_CONNECTION_PROGRESS, progress.getType());
        Set<String> allowed = new LinkedHashSet<>(Arrays.asList(
                "requestId", "jobId", "stage", "status", "completed", "total",
                "sourceKey", "sourceDisplayName", "elapsedMs", "reasonCode", "message",
                "processedResources", "totalResources"));
        assertEquals(allowed, progress.getData().keySet());
        assertEquals(250, progress.getData().get("processedResources"));
        assertEquals(1042, progress.getData().get("totalResources"));
        String json = objectMapper.writeValueAsString(progress);
        for (String forbidden : Arrays.asList(
                "password", "token", "accessKey", "rawConfig", "renderedTemplate",
                "connectionList")) {
            assertFalse(json.contains(forbidden));
        }
    }

    @Test
    void refreshAcknowledgementIsSentBeforeProgressFromAFastExecutor() throws Exception {
        establish(infraUser("infra:connection:view", "infra:connection:refresh"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-order");
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Consumer<InfrastructureConnectionProgressVO> sink = invocation.getArgument(4);
            sink.accept(new InfrastructureConnectionProgressVO(
                    "request-order", "job-order", "DISCOVER_SOURCES", "COMPLETED",
                    1, 5, null, null, 1L, null, "Allowed sources discovered"));
            return job("job-order", "request-order", "REFRESH", "RUNNING");
        }).when(coordinator).startRefresh(
                eq("request-order"), any(), eq(7L), eq("infra-receipt-order"), any());

        send("request-order", "REFRESH", Collections.<String, Object>emptyMap());

        assertEquals(2, sent.size());
        assertEquals(InfraEventType.INFRA_CONNECTION_RESPONSE, sent.get(0).getType());
        assertEquals(InfraEventType.INFRA_CONNECTION_PROGRESS, sent.get(1).getType());
    }

    @Test
    void cancellationUsesOnlyTheFreshUserIdentityAndRequestedJobId() throws Exception {
        establish(infraUser("infra:connection:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-5");
        when(coordinator.cancel("job-owned", 7L))
                .thenReturn(job("job-owned", "request-original", "REFRESH", "CANCELLING"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-owned");

        send("request-5", "CANCEL_JOB", payload);

        assertEquals(true, sent.get(0).getData().get("success"));
        verify(coordinator).cancel("job-owned", 7L);
    }

    @Test
    void jobStatusAllowsUserWithOnlyResourceLocatorViewPermission() throws Exception {
        establish(infraUser("infra:resource-locator:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-1");
        when(coordinator.jobStatus("job-owned", 7L))
                .thenReturn(job("job-owned", "request-original", "REFRESH", "RUNNING"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-owned");

        send("request-js-1", "JOB_STATUS", payload);

        assertEquals(true, sent.get(0).getData().get("success"));
        verify(coordinator).jobStatus("job-owned", 7L);
    }

    @Test
    void jobStatusRejectsUserWithoutAnyReadPermission() throws Exception {
        establish(infraUser("quotehub:unrelated"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-2");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-owned");

        send("request-js-2", "JOB_STATUS", payload);

        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("PERMISSION_DENIED", sent.get(0).getData().get("error"));
        verify(coordinator, never()).jobStatus(anyString(), anyLong());
    }

    @Test
    void jobStatusPassesThroughJobNotFound() throws Exception {
        establish(infraUser("infra:connection:view"));
        when(auditService.newReceiptId()).thenReturn("infra-receipt-js-3");
        when(coordinator.jobStatus("job-gone", 7L))
                .thenThrow(new BizException("JOB_NOT_FOUND"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", "job-gone");

        send("request-js-3", "JOB_STATUS", payload);

        assertEquals(false, sent.get(0).getData().get("success"));
        assertEquals("JOB_NOT_FOUND", sent.get(0).getData().get("error"));
    }

    private InfraUser establish(InfraUser user) throws Exception {
        when(securityContext.authenticateToken("token-7")).thenReturn(user);
        handler.afterConnectionEstablished(session);
        return user;
    }

    private void send(String requestId,
                      String action,
                      Map<String, Object> payload) throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("requestId", requestId);
        data.put("action", action);
        data.put("payload", payload);
        handler.handleTextMessage(session, new TextMessage(objectMapper.writeValueAsString(
                new InfraEventMessage(InfraEventType.INFRA_CONNECTION_REQUEST, null, null, data))));
    }

    private InfraUser infraUser(String... permissions) {
        return new InfraUser(7L, "synthetic-user",
                new LinkedHashSet<>(Arrays.asList(permissions)));
    }

    private InfrastructureConnectionJobVO job(
            String jobId, String requestId, String action, String status) {
        return new InfrastructureConnectionJobVO(
                jobId, requestId, action, status,
                Instant.parse("2026-07-28T02:00:00Z"), null,
                0, 5, null, "infra-receipt-1");
    }

    /**
     * 构造 rawQuery 原样含非法 % 序列（如 token=%zz）的握手 URI。java.net.URI 的
     * 公共构造无法表达该形态：单参构造对非法转义对直接抛 URISyntaxException，
     * 多参构造把 % 重编码为 %25；而真实容器可按原始请求行宽松构造出此类 URI，
     * 故此处以 Unsafe 分配实例后直写字段还原容器行为（仅测试用途，JDK 8）。
     */
    private static URI uriWithRawQuery(String rawQuery) throws Exception {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Unsafe unsafe = (Unsafe) theUnsafe.get(null);
        URI uri = (URI) unsafe.allocateInstance(URI.class);
        setUriField(uri, "scheme", "ws");
        setUriField(uri, "host", "localhost");
        setUriIntField(uri, "port", -1);
        setUriField(uri, "path", "/ws/infrastructure");
        setUriField(uri, "query", rawQuery);
        setUriField(uri, "string", "ws://localhost/ws/infrastructure?" + rawQuery);
        return uri;
    }

    private static void setUriField(URI uri, String name, Object value) throws Exception {
        Field field = URI.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(uri, value);
    }

    private static void setUriIntField(URI uri, String name, int value) throws Exception {
        Field field = URI.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(uri, value);
    }
}
